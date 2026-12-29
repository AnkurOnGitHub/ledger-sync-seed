package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The document store the ledger is moving to. See MongoDocumentStore.
 *
 * The first three methods are the only queries this service makes. The last two
 * are for the backfill and the consistency checker.
 */
public interface DocumentStore {

    /** Q1: one account's transactions for one month, newest first. */
    List<NormalizedTxn> forAccountMonth(String accountLast4, YearMonth month);

    /** Q2: running totals per category for an account, for its whole history. */
    Map<Category, BigDecimal> categoryTotals(String accountLast4);

    /** Q3: which transaction, if any, did this message produce? */
    Optional<NormalizedTxn> byMessageId(String messageId);

    /** Saving the same transaction again changes nothing. */
    void save(NormalizedTxn txn);

    /** Work the category totals out again from the transactions. */
    default void rebuildTotals() {}

    /** Every document as it is stored, or empty if this store cannot list them. */
    default Optional<List<Stored>> scan() {
        return Optional.empty();
    }

    /** One stored document. If it cannot be read, txn is null and problem says why. */
    record Stored(String id, NormalizedTxn txn, String problem) {}
}
