package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * What the SQL store really says once its repeated rows are merged.
 *
 * Backfill copies this, and ConsistencyChecker compares against this, so both
 * use the same rules:
 *   - One message can only produce one transaction. If an old row disagrees with
 *     a row built from the message itself, the built row wins.
 *   - Old rows with the same account, time, direction, amount and merchant are
 *     the same transaction. Their message ids are joined.
 *
 * Amounts and categories of old rows are copied as they are, never guessed.
 */
final class CleanLedger {

    private CleanLedger() {}

    private record Identity(String account, OffsetDateTime at, Direction direction,
                            BigDecimal amount, String merchant) {
        static Identity of(NormalizedTxn t) {
            return new Identity(t.accountLast4(), t.occurredAt(), t.direction(), t.amount(),
                    t.merchant().toUpperCase());
        }
    }

    private static final class Entry {
        private final NormalizedTxn first;
        private final TreeSet<String> ids;

        private Entry(NormalizedTxn t) {
            first = t;
            ids = new TreeSet<>(t.sourceMessageIds());
        }

        private NormalizedTxn toTxn() {
            return new NormalizedTxn(first.accountLast4(), first.occurredAt(), first.direction(),
                    first.amount(), first.category(), first.merchant(), List.copyOf(ids));
        }
    }

    static List<NormalizedTxn> from(SqlLedgerStore sql) {
        List<Entry> entries = new ArrayList<>();
        Map<String, Entry> byMessage = new HashMap<>();
        Map<Identity, Entry> byIdentity = new HashMap<>();

        for (NormalizedTxn t : sql.built()) add(t, entries, byMessage, byIdentity);

        for (NormalizedTxn t : sql.legacy()) {
            Entry same = byIdentity.get(Identity.of(t));
            if (same != null) {
                for (String id : t.sourceMessageIds()) {
                    if (byMessage.putIfAbsent(id, same) == null) same.ids.add(id);
                }
            } else if (t.sourceMessageIds().stream().noneMatch(byMessage::containsKey)) {
                add(t, entries, byMessage, byIdentity);
            }
        }
        return entries.stream().map(Entry::toTxn)
                .sorted(Comparator.comparing(NormalizedTxn::occurredAt)
                        .thenComparing(t -> t.sourceMessageIds().get(0)))
                .toList();
    }

    private static void add(NormalizedTxn t, List<Entry> entries,
                            Map<String, Entry> byMessage, Map<Identity, Entry> byIdentity) {
        Entry e = new Entry(t);
        entries.add(e);
        e.ids.forEach(id -> byMessage.putIfAbsent(id, e));
        byIdentity.putIfAbsent(Identity.of(t), e);
    }
}
