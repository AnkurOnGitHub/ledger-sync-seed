package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads 100,000 made-up transactions into a separate database and asks MongoDB
 * how many documents it examined and returned for each of the three queries.
 */
public final class MeasureQueries {

    private static final int COUNT = 100_000;
    private static final String[] ACCOUNTS = {"4821", "9075", "3310"};

    private MeasureQueries() {}

    public static void run(String uri) {
        try (MongoDocumentStore store = new MongoDocumentStore(uri, "ledger_measure")) {
            store.clear();
            store.bulkLoad(sample());
            System.out.printf("%-28s %10s %10s%n", "At " + COUNT + " transactions",
                    "examined", "returned");
            for (MongoDocumentStore.Work w : store.measure(
                    "4821", YearMonth.of(2026, 7), "m-050000-b")) {
                System.out.printf("%-28s %10d %10d%n", w.query(), w.examined(), w.returned());
            }
            store.clear();
        }
    }

    /** One year, three accounts, two messages for each transaction. */
    private static List<NormalizedTxn> sample() {
        OffsetDateTime start = OffsetDateTime.parse("2026-01-01T00:00:00+05:30");
        List<NormalizedTxn> out = new ArrayList<>(COUNT);
        for (int i = 0; i < COUNT; i++) {
            Category category = Category.values()[(i / 3) % 4];
            String id = String.format("m-%06d", i);
            out.add(new NormalizedTxn(ACCOUNTS[i % 3], start.plusMinutes(i * 5L),
                    category == Category.INCOME ? Direction.CREDIT : Direction.DEBIT,
                    BigDecimal.valueOf(100 + i % 90_000, 2), category, "SAMPLE",
                    List.of(id + "-a", id + "-b")));
        }
        return out;
    }
}
