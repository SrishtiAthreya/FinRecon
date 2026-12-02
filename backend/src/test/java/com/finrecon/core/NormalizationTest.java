package com.finrecon.core;

import com.finrecon.core.normalize.AmountParser;
import com.finrecon.core.normalize.AmountParser.Indicator;
import com.finrecon.core.normalize.DateParser;
import com.finrecon.core.normalize.Similarity;
import com.finrecon.core.normalize.TextNormalizer;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NormalizationTest {

    private static BigDecimal amt(String s) {
        return AmountParser.parse(s).value();
    }

    @Test
    void parsesRealWorldAmounts() {
        assertEquals(new BigDecimal("100000.50"), amt("₹1,00,000.50"));
        assertEquals(new BigDecimal("1234.56"), amt("$1,234.56"));
        assertEquals(new BigDecimal("-1234.56"), amt("(1,234.56)"));
        assertEquals(new BigDecimal("-1234.00"), amt("1234-"));
        assertEquals(new BigDecimal("1234.56"), amt("1.234,56"));
        assertEquals(new BigDecimal("2500.00"), amt("INR 2,500"));
        assertEquals(new BigDecimal("12.50"), amt("12,5"));
        assertNull(AmountParser.parse(""));
        assertNull(AmountParser.parse("-"));
        assertNull(AmountParser.parse("abc"));
    }

    @Test
    void readsDebitCreditMarkersInsideAmount() {
        assertEquals(Indicator.DEBIT, AmountParser.parse("500.00 Dr").indicator());
        assertEquals(Indicator.CREDIT, AmountParser.parse("INR 2,500 CR").indicator());
        assertEquals(Indicator.DEBIT, AmountParser.parseIndicator("Withdrawal"));
        assertEquals(Indicator.CREDIT, AmountParser.parseIndicator("C"));
        assertEquals(Indicator.NONE, AmountParser.parseIndicator("UPI"));
    }

    @Test
    void parsesDatesAndResolvesDayMonthOrderPerColumn() {
        assertEquals(LocalDate.of(2026, 1, 31), DateParser.parse("2026-01-31", true));
        assertEquals(LocalDate.of(2026, 1, 31), DateParser.parse("31/01/2026", false)); // forced: 31 can't be a month
        assertEquals(LocalDate.of(2026, 4, 3), DateParser.parse("03/04/2026", true));
        assertEquals(LocalDate.of(2026, 3, 4), DateParser.parse("03/04/2026", false));
        assertEquals(LocalDate.of(2026, 1, 5), DateParser.parse("05-Jan-2026", true));
        assertEquals(LocalDate.of(2026, 1, 5), DateParser.parse("Jan 5, 2026", true));
        assertEquals(LocalDate.of(2026, 1, 5), DateParser.parse("05 Jan 26", true));
        assertEquals(LocalDate.of(2026, 1, 5), DateParser.parse("2026-01-05T10:15:00Z", true));
        assertEquals(LocalDate.of(2026, 1, 5), DateParser.parse("20260105", true));
        assertNull(DateParser.parse("Opening balance", true));
        assertFalse(DateParser.detectDayFirst(List.of("01/02/2026", "01/13/2026"), true));
        assertTrue(DateParser.detectDayFirst(List.of("01/02/2026", "13/01/2026"), false));
    }

    @Test
    void normalizesCounterpartiesAcrossSources() {
        assertEquals("ACME SUPPLIES", TextNormalizer.normalizeName("Acme Supplies Pvt. Ltd."));
        assertEquals("SWIGGY", TextNormalizer.counterpartyFromDescription("UPI/412233445566/SWIGGY LIMITED/okaxis"));
        assertEquals("ACME SUPPLIES", TextNormalizer.counterpartyFromDescription("NEFT-HDFC0001234-ACME SUPPLIES PVT LTD-INV1043"));
        assertEquals("INV-1043", TextNormalizer.extractInvoiceNumber("NEFT ACME INV-1043 payment"));
        assertEquals("INV-1043", TextNormalizer.extractInvoiceNumber("Invoice No: 1043"));
        assertEquals("INV-S-221", TextNormalizer.extractInvoiceNumber("PAYMENT FOR INV-S-221"));
        assertTrue(TextNormalizer.referenceTokens("paid inv 1043").contains("1043"));
        assertTrue(TextNormalizer.referenceTokens("NEFT/UTR123456789/ACME").contains("UTR123456789"));
        assertTrue(Similarity.names("AMAZON", "AMAZON SELLER SERVICES") >= 0.85);
        assertTrue(Similarity.names("ACME SUPPLIES", "ZENITH TRAVELS") < 0.6);
    }
}
