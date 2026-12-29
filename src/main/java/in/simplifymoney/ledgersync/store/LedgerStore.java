package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import java.util.List;

/**
 * Where transactions live.
 *
 * Messages are the evidence and are kept once per message id. The ledger is
 * built from all of them, so it can be rebuilt at any time with the same result.
 */
public interface LedgerStore {

    /** Remember what these messages said. A message id already held is replaced. */
    void saveMessages(List<ParsedTxn> messages);

    /** Every message held so far. */
    List<ParsedTxn> messages();

    /** Swap the built ledger for this one, all or nothing. */
    void replaceBuilt(List<NormalizedTxn> ledger);

    /** Only the transactions built from messages we hold. */
    List<NormalizedTxn> built();

    /** Appends one row and does not check for duplicates. Not used by ingest. */
    void save(NormalizedTxn txn);

    /** Every row, including old ones that were never cleaned up. */
    List<NormalizedTxn> all();

    long count();
}
