package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Used by SelfCheck and by tests. */
public final class InMemoryLedgerStore implements LedgerStore {

    private final Map<String, ParsedTxn> messages = new TreeMap<>();
    private final List<NormalizedTxn> appended = new ArrayList<>();
    private List<NormalizedTxn> built = List.of();

    @Override public void saveMessages(List<ParsedTxn> incoming) {
        incoming.forEach(m -> messages.put(m.sourceMessageId(), m));
    }

    @Override public List<ParsedTxn> messages() { return List.copyOf(messages.values()); }

    @Override public void replaceBuilt(List<NormalizedTxn> ledger) { built = List.copyOf(ledger); }

    @Override public List<NormalizedTxn> built() { return built; }

    @Override public void save(NormalizedTxn txn) { appended.add(txn); }

    @Override public List<NormalizedTxn> all() {
        List<NormalizedTxn> out = new ArrayList<>(appended);
        out.addAll(built);
        return out;
    }

    @Override public long count() { return appended.size() + built.size(); }
}
