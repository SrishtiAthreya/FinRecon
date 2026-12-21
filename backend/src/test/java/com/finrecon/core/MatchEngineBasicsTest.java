package com.finrecon.core;

import com.finrecon.core.match.*;
import com.finrecon.core.model.Direction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MatchEngineBasicsTest {

    private final MatchEngine engine = new MatchEngine(MatchConfig.defaults());

    // helper so each test reads clearly
    private static MatchItem txn(long id, String date, String amount, String party, String... refs) {
        return new MatchItem(id, LocalDate.parse(date), new BigDecimal(amount),
                Direction.OUTFLOW, "INR", party, party, Set.of(refs));
    }

    @Test
    void exactMatchIsAutoAccepted() {
        // Arrange
        var bank = List.of(txn(1, "2026-01-10", "5000.00", "ACME SUPPLIES", "INV1001"));
        var ledger = List.of(txn(101, "2026-01-10", "5000.00", "ACME SUPPLIES", "INV1001"));

        // Act
        MatchOutcome out = engine.reconcile(bank, ledger);

        // Assert
        assertThat(out.matches()).hasSize(1);
        ProposedMatch m = out.matches().get(0);
        assertThat(m.status()).isEqualTo(ProposedMatch.Status.AUTO);
        assertThat(m.score()).isEqualTo(100.0);
        assertThat(out.unmatchedLeft()).isEmpty();
        assertThat(out.unmatchedRight()).isEmpty();
    }
    @Test
    void amountMismatchWithSharedReferenceIsOnlySuggested() {
        //Arrange
            var bank   = List.of(txn(2,   "2026-02-11", "1180.00", "ACME SUPPLIES", "INV1001"));
            var ledger = List.of(txn(100, "2026-02-11", "1000.00", "ACME SUPPLIES", "INV1001"));
        //Act
        MatchOutcome out = engine.reconcile(bank,ledger);

        //Assert
        assertThat(out.matches()).hasSize(1);
        ProposedMatch m = out.matches().get(0);
        assertThat(m.status()).isEqualTo(ProposedMatch.Status.SUGGESTED);
        assertThat(m.amountDifference()).isEqualByComparingTo("180.0");
        assertThat(out.unmatchedLeft()).isEmpty();
        assertThat(out.unmatchedRight()).isEmpty();
    }

    @Test
    void missingReferenceStillMatchesOnAmountDatePartyAlone() {
        //Arrange
        var bank   = List.of(txn(2,   "2026-02-11", "1000.00", "ACME SUPPLIES"));
        var ledger = List.of(txn(100, "2026-02-11", "1000.00", "ACME SUPPLIES"));

        //Act
        MatchOutcome out = engine.reconcile(bank,ledger);

        //Assert
        assertThat(out.matches()).hasSize(1);
        ProposedMatch m = out.matches().get(0);
        assertThat(m.status()).isEqualTo(ProposedMatch.Status.AUTO);
        assertThat(m.score()).isEqualTo(100);
        assertThat(out.unmatchedLeft()).isEmpty();
        assertThat(out.unmatchedRight()).isEmpty();
    }

    @Test
    void duplicateBankRowMatchesOnlyOnce() {
        //Arrange
        var bank = List.of(
                txn(1, "2026-01-10", "5000.00", "ACME SUPPLIES", "INV1001"),
                txn(2, "2026-01-10", "5000.00", "ACME SUPPLIES", "INV1001"));
        var ledger = List.of(txn(101, "2026-01-10", "5000.00", "ACME SUPPLIES", "INV1001"));

        //Act
        MatchOutcome out = engine.reconcile(bank,ledger);

        //Assert
        assertThat(out.matches()).hasSize(1);
        ProposedMatch m = out.matches().get(0);
        assertThat(m.rightIds()).containsExactly(101L);
        assertThat(out.unmatchedRight()).isEmpty();
        assertThat(out.unmatchedLeft()).hasSize(1);


        var bankIds = new java.util.HashSet<Long>(m.leftIds());
        bankIds.addAll(out.unmatchedLeft());
        assertThat(bankIds).containsExactlyInAnyOrder(1L,2L);

    }

    @Test
    void datesWithinToleranceAreMatched() {
        //Arrange
        var bank = List.of(txn(1, "2026-01-13", "5000.00", "ACME SUPPLIES", "INV1001"));
        var ledger = List.of(txn(101, "2026-01-10", "5000.00", "ACME SUPPLIES", "INV1001"));

        //Act
        MatchOutcome out = engine.reconcile(bank,ledger);

        //Assert
        assertThat(out.matches()).hasSize(1);
        assertThat(out.matches().get(0).dateDifferenceDays()).isEqualTo(3);
        assertThat(out.unmatchedLeft()).isEmpty();
        assertThat(out.unmatchedRight()).isEmpty();

    }

    @Test
    void datesBeyondToleranceAreNotMatched() {
        //Arrange
        var bank = List.of(txn(1, "2026-01-15", "5000.00", "ACME SUPPLIES"));
        var ledger = List.of(txn(101, "2026-01-10", "5000.00", "ACME SUPPLIES"));

        //Act
        MatchOutcome out = engine.reconcile(bank,ledger);

        //Assert
        assertThat(out.matches()).isEmpty();
        assertThat(out.unmatchedLeft()).containsExactly(1L);
        assertThat(out.unmatchedRight()).containsExactly(101L);
    }

    @Test
    void sharedReferenceStillSuggestsPairBeyondDateTolerance() {
        //Arrange
        var bank   = List.of(txn(1,   "2026-01-15", "5000.00", "ACME SUPPLIES", "INV1001"));
        var ledger = List.of(txn(101, "2026-01-10", "5000.00", "ACME SUPPLIES", "INV1001"));

        //Act
        MatchOutcome out = engine.reconcile(bank,ledger);

        //Assert
        assertThat(out.matches()).hasSize(1);
        assertThat(out.matches().get(0).status()).isEqualTo(ProposedMatch.Status.SUGGESTED);
        assertThat(out.matches().get(0).dateDifferenceDays()).isEqualTo(5);
    }
}