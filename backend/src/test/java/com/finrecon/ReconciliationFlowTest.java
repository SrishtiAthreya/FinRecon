package com.finrecon;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end through the HTTP API on an in-memory database:
 * register → upload bank CSV (auto-mapped) → upload ledger (needs mapping) → map → re-upload (idempotent)
 * → reconcile → explain the leftover → tally.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReconciliationFlowTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper om;

    private static final String BANK = """
            Date,Narration,Chq./Ref.No.,Withdrawal Amt.,Deposit Amt.,Closing Balance
            02/01/2026,NEFT-ACME SUPPLIES PVT LTD-INV1043,UTR0001,"1,18,000.00",,"8,82,000.00"
            05/01/2026,UPI/4122334455/SWIGGY/okaxis,4122334455,450.00,,"8,81,550.00"
            15/01/2026,NEFT CR-GLOBEX CORP-INV-S-221,UTR0002,,"2,50,000.00","11,31,550.00"
            31/01/2026,BANK CHARGES JAN,,236.00,,"11,31,314.00"
            """;

    private static final String LEDGER = """
            Voucher Date,Voucher No,Party Name,Narration,Payment,Receipt,Ref/Invoice No
            2026-01-01,PV-001,Acme Supplies Pvt Ltd,Office furniture,118000.00,,INV-1043
            2026-01-05,PV-002,Swiggy,Team lunch,450.00,,
            2026-01-14,RV-001,Globex Corporation,Receipt against invoice,,250000.00,INV-S-221
            """;

    @Test
    void fullFlow() throws Exception {
        String token = register();

        // 1. bank statement: recognised headers -> imported immediately
        JsonNode bank = upload(token, "bank.csv", BANK, sourceId(token, "Bank - Primary Account"));
        assertEquals("COMPLETED", bank.at("/batch/status").asText());
        assertEquals(4, bank.at("/batch/importedRows").asInt());

        // 2. ledger: "Payment"/"Receipt" are unknown -> waits for mapping
        long ledgerSource = sourceId(token, "Books - General Ledger");
        JsonNode ledger = upload(token, "ledger.csv", LEDGER, ledgerSource);
        assertEquals("NEEDS_MAPPING", ledger.at("/batch/status").asText());
        long batchId = ledger.at("/batch/id").asLong();
        String mapping = """
                {"mapping": {"TXN_DATE": "Voucher Date", "REFERENCE": "Voucher No", "COUNTERPARTY": "Party Name",
                 "DESCRIPTION": "Narration", "DEBIT": "Payment", "CREDIT": "Receipt", "INVOICE_NUMBER": "Ref/Invoice No"},
                 "saveTemplate": true}
                """;
        JsonNode processed = json(mvc.perform(post("/api/ingestion/batches/" + batchId + "/process")
                .header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(mapping))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(3, processed.at("/batch/importedRows").asInt());

        // 3. same file again: idempotent, nothing re-imported
        JsonNode again = upload(token, "ledger-copy.csv", LEDGER, ledgerSource);
        assertTrue(again.get("duplicateFile").asBoolean());

        // 4. reconcile January
        String runBody = "{\"periodKey\":\"2026-01\",\"sourceAId\":" + sourceId(token, "Bank - Primary Account")
                + ",\"sourceBId\":" + ledgerSource + "}";
        JsonNode run = json(mvc.perform(post("/api/recon/runs").header("Authorization", token)
                        .header("Idempotency-Key", "jan-run-1").contentType(MediaType.APPLICATION_JSON).content(runBody))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(3, run.get("autoMatched").asInt() + run.get("suggested").asInt());
        assertEquals(1, run.get("unmatchedA").asInt(), "bank charges have no ledger entry");
        assertEquals("NOT_TALLIED", run.get("tallyStatus").asText());

        // idempotent retry returns the same run
        JsonNode retry = json(mvc.perform(post("/api/recon/runs").header("Authorization", token)
                        .header("Idempotency-Key", "jan-run-1").contentType(MediaType.APPLICATION_JSON).content(runBody))
                .andReturn().getResponse().getContentAsString());
        assertEquals(run.get("id").asLong(), retry.get("id").asLong());

        // 5. confirm any suggestions, explain the bank charge, and the period tallies
        long runId = run.get("id").asLong();
        JsonNode detail = json(mvc.perform(get("/api/recon/runs/" + runId).header("Authorization", token))
                .andReturn().getResponse().getContentAsString());
        for (JsonNode m : detail.get("matches")) {
            if ("SUGGESTED".equals(m.at("/match/status").asText())) {
                mvc.perform(post("/api/recon/matches/" + m.at("/match/id").asLong() + "/confirm").header("Authorization", token))
                        .andExpect(status().isOk());
            }
        }
        JsonNode open = json(mvc.perform(get("/api/exceptions?openOnly=true&runId=" + runId).header("Authorization", token))
                .andReturn().getResponse().getContentAsString());
        for (JsonNode e : open.get("content")) {
            if (e.get("type").asText().startsWith("MISSING")) {
                mvc.perform(post("/api/exceptions/" + e.get("id").asLong() + "/resolve").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolution\":\"TIMING_DIFFERENCE\",\"note\":\"Bank charge to be booked in Feb\"}"))
                        .andExpect(status().isOk());
            }
        }
        JsonNode tally = json(mvc.perform(get("/api/reports/runs/" + runId + "/tally").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals("TALLIED", tally.get("status").asText(), tally.toPrettyString());

        // 6. audit chain is intact
        JsonNode verify = json(mvc.perform(get("/api/audit/verify").header("Authorization", token))
                .andReturn().getResponse().getContentAsString());
        assertTrue(verify.get("valid").asBoolean());

        // 7. dashboard counts the bank only (no double counting with the ledger)
        JsonNode dash = json(mvc.perform(get("/api/dashboard?from=2026-01&to=2026-01").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(0, dash.at("/kpis/outflow").decimalValue().compareTo(new java.math.BigDecimal("118686.00")));
    }

    private String register() throws Exception {
        String body = """
                {"organizationName":"Demo Co","fullName":"Demo Admin","email":"admin-%d@demo.test","password":"password123"}
                """.formatted(System.nanoTime());
        JsonNode r = json(mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        return "Bearer " + r.get("token").asText();
    }

    private long sourceId(String token, String name) throws Exception {
        JsonNode list = json(mvc.perform(get("/api/sources").header("Authorization", token))
                .andReturn().getResponse().getContentAsString());
        for (JsonNode s : list) {
            if (name.equals(s.get("name").asText())) {
                return s.get("id").asLong();
            }
        }
        throw new AssertionError("no source " + name);
    }

    private JsonNode upload(String token, String name, String content, long sourceId) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", name, "text/csv", content.getBytes(StandardCharsets.UTF_8));
        return json(mvc.perform(multipart("/api/ingestion/upload").file(file).param("sourceId", String.valueOf(sourceId))
                .header("Authorization", token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode json(String s) throws Exception {
        return om.readTree(s);
    }
}
