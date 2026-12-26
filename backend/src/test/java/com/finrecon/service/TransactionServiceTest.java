package com.finrecon.service;

import com.finrecon.core.model.Direction;
import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import com.finrecon.domain.ReconException;
import com.finrecon.repo.ExceptionRepository;
import com.finrecon.repo.MatchItemRepository;
import com.finrecon.repo.MatchRepository;
import com.finrecon.repo.TransactionRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.web.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Tests TransactionService WITHOUT a database.
 * Every helper the service needs is replaced by a fake ("mock") that we script.
 */
@ExtendWith(MockitoExtension.class)   // switch Mockito on for this class
class TransactionServiceTest {

    // ---- fakes: one for every constructor parameter of TransactionService ----
    @Mock TransactionRepository repo;        // fake database access for transactions
    @Mock MatchItemRepository matchItems;    // not used here, but the constructor needs it
    @Mock MatchRepository matches;           // not used here, but the constructor needs it
    @Mock ExceptionRepository exceptions;    // fake database access for exceptions
    @Mock LearningService learning;          // fake "remember this category" helper
    @Mock AuditService audit;                // fake audit log
    @Mock JdbcTemplate jdbc;                 // not used here, but the constructor needs it

    // ---- the REAL class we are testing; Mockito hands it the fakes above ----
    @InjectMocks TransactionService service;

    // a pretend logged-in user: user id 1, company (org) id 10
    private final AuthUser analyst = new AuthUser(1L, 10L, "analyst@demo.co", Enums.Role.ANALYST);

    // builds a sample transaction belonging to company 10
    private static FinTransaction txn(long id, Enums.TxnStatus status) {
        FinTransaction t = new FinTransaction();
        t.setId(id);
        t.setOrgId(10L);
        t.setTxnDate(LocalDate.of(2026, 1, 12));
        t.setAmount(new BigDecimal("500.00"));
        t.setDirection(Direction.OUTFLOW);
        t.setCurrency("INR");
        t.setNormCounterparty("UBER");
        t.setStatus(status);
        return t;
    }

    /*
     * STORY: a user sets the category of transaction #5 to "Travel".
     * EXPECT: category saved (trimmed), marked MANUAL, the learning helper is told, and it is audited.
     * PROTECTS AGAINST: someone deleting the learning call -> FinRecon silently stops learning.
     */
    @Test
    void settingCategorySavesItAndTeachesTheLearner() {
        // Arrange: script the fake database -> "transaction 5 of company 10 is this one"
        FinTransaction t = txn(5L, Enums.TxnStatus.UNRECONCILED);
        when(repo.findByIdAndOrgId(5L, 10L)).thenReturn(Optional.of(t));

        // Act
        FinTransaction result = service.setCategory(analyst, 5L, "  Travel ");

        // Assert
        assertThat(result.getCategory()).isEqualTo("Travel");                       // spaces trimmed
        assertThat(result.getCategorySource()).isEqualTo(Enums.CategorySource.MANUAL);
        verify(learning).learnCategory(10L, t, "Travel");                           // learner was told
        verify(audit).log(eq(analyst), eq("CATEGORY_SET"), eq("Transaction"), eq(5L), anyMap()); // audited
    }

    /*
     * STORY: someone asks for transaction #999, which doesn't exist (or belongs to another company).
     * EXPECT: a "not found" error, and nothing is learned or logged.
     * PROTECTS AGAINST: crashes, or one company touching another company's data.
     */
    @Test
    void unknownTransactionGivesNotFoundAndChangesNothing() {
        // Arrange: the fake database finds nothing
        when(repo.findByIdAndOrgId(999L, 10L)).thenReturn(Optional.empty());

        // Act + Assert (combined, because we expect an error)
        assertThatThrownBy(() -> service.setCategory(analyst, 999L, "Travel"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("not found");

        verifyNoInteractions(learning, audit);   // neither fake was touched
    }

    /*
     * STORY: a user tries to exclude a transaction that is already MATCHED to the books.
     * EXPECT: refused with an error; the transaction stays MATCHED.
     * PROTECTS AGAINST: breaking a match, which would make the month stop tallying.
     */
    @Test
    void excludingAMatchedTransactionIsRefused() {
        // Arrange
        FinTransaction t = txn(5L, Enums.TxnStatus.MATCHED);
        when(repo.findByIdAndOrgId(5L, 10L)).thenReturn(Optional.of(t));

        // Act + Assert
        assertThatThrownBy(() -> service.exclude(analyst, 5L, "not needed"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Unmatch");

        assertThat(t.getStatus()).isEqualTo(Enums.TxnStatus.MATCHED);   // unchanged
        verifyNoInteractions(audit);                                    // nothing logged
    }

    /*
     * STORY: a user excludes an ordinary, unmatched transaction that has one open problem (exception).
     * EXPECT: transaction becomes EXCLUDED, and its open exception is closed automatically.
     * PROTECTS AGAINST: leftover exceptions sitting in the work queue forever.
     */
    @Test
    void excludingClosesTheTransactionsOpenExceptions() {
        // Arrange: script TWO fakes
        FinTransaction t = txn(5L, Enums.TxnStatus.UNRECONCILED);
        when(repo.findByIdAndOrgId(5L, 10L)).thenReturn(Optional.of(t));

        ReconException openProblem = new ReconException();
        openProblem.setStatus(Enums.ExceptionStatus.OPEN);
        // "when asked for company 10's open exceptions (for any txn ids / statuses), return this one"
        when(exceptions.findByOrgIdAndTransactionIdInAndStatusIn(eq(10L), anyCollection(), anyCollection()))
                .thenReturn(List.of(openProblem));

        // Act
        service.exclude(analyst, 5L, "duplicate entry");

        // Assert
        assertThat(t.getStatus()).isEqualTo(Enums.TxnStatus.EXCLUDED);
        assertThat(openProblem.getStatus()).isEqualTo(Enums.ExceptionStatus.RESOLVED);
        assertThat(openProblem.getResolvedBy()).isEqualTo(1L);          // closed by our analyst
        verify(audit).log(eq(analyst), eq("TXN_EXCLUDED"), eq("Transaction"), eq(5L), anyMap());
    }

    /*
     * STORY: someone clicks "restore" on a transaction that was never excluded.
     * EXPECT: an error; status unchanged.
     * PROTECTS AGAINST: "restoring" a MATCHED transaction and silently breaking its match.
     */
    @Test
    void restoreOnlyWorksOnExcludedTransactions() {
        // Arrange
        FinTransaction t = txn(5L, Enums.TxnStatus.UNRECONCILED);
        when(repo.findByIdAndOrgId(5L, 10L)).thenReturn(Optional.of(t));

        // Act + Assert
        assertThatThrownBy(() -> service.restore(analyst, 5L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Only excluded");

        assertThat(t.getStatus()).isEqualTo(Enums.TxnStatus.UNRECONCILED);
    }
}
