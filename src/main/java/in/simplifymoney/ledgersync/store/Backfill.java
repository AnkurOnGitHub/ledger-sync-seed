package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.NormalizedTxn;
import java.util.List;

/**
 * Moves everything already in the SQL store into the document store.
 *
 * Safe to run again at any time. Repeated SQL rows are merged first, and a
 * transaction that is already there and correct is left alone. After a crash,
 * run it again: it writes what is missing and works out the totals again.
 */
public final class Backfill {

    private final SqlLedgerStore source;
    private final DocumentStore target;

    public Backfill(SqlLedgerStore source, DocumentStore target) {
        this.source = source;
        this.target = target;
    }

    public Result run() {
        long read = source.count();
        List<NormalizedTxn> clean = CleanLedger.from(source);
        long written = 0;
        for (NormalizedTxn t : clean) {
            if (alreadyThere(t)) continue;
            target.save(t);
            written++;
        }
        target.rebuildTotals();
        return new Result(read, written, read - written);
    }

    private boolean alreadyThere(NormalizedTxn t) {
        try {
            return target.byMessageId(t.sourceMessageIds().get(0)).filter(t::equals).isPresent();
        } catch (IllegalStateException unreadable) {
            return false;       // the stored document is damaged, so write it again
        }
    }

    /** skipped = repeated SQL rows + transactions that were already correct. */
    public record Result(long read, long written, long skipped) {}
}
