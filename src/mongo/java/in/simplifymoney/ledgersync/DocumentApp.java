package in.simplifymoney.ledgersync;

import in.simplifymoney.ledgersync.store.Backfill;
import in.simplifymoney.ledgersync.store.ConsistencyChecker;
import in.simplifymoney.ledgersync.store.MeasureQueries;
import in.simplifymoney.ledgersync.store.MongoDocumentStore;
import in.simplifymoney.ledgersync.store.SqlLedgerStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Everything App does, plus the commands that need MongoDB.
 *
 *   backfill   copy the SQL ledger into MongoDB, safe to run again
 *   check      compare the two stores and name every difference
 *   measure    documents examined and returned, at 100,000 transactions
 *   all        ingest, report, backfill and check, for docker compose up
 */
public final class DocumentApp {

    private static final Path DB = Path.of("data", "ledger");
    private static final Path MIGRATIONS = Path.of("db", "migration");

    public static void main(String[] args) throws Exception {
        String command = args.length == 0 ? "" : args[0];
        switch (command) {
            case "backfill" -> backfill();
            case "check" -> check();
            case "measure" -> MeasureQueries.run(uri());
            case "all" -> {
                App.main(new String[] {"ingest", "fixtures/corpus-a.jsonl"});
                App.main(new String[] {"report", "submission"});
                backfill();
                check();
            }
            default -> {
                if (command.isEmpty()) {
                    System.err.println("with MongoDB: backfill | check | measure | all");
                }
                App.main(args);
            }
        }
    }

    private static String uri() {
        return System.getenv().getOrDefault("MONGO_URI", "mongodb://localhost:27017");
    }

    private static SqlLedgerStore openSql() throws Exception {
        Files.createDirectories(DB.getParent());
        SqlLedgerStore sql = new SqlLedgerStore(DB);
        sql.migrate(MIGRATIONS);
        return sql;
    }

    private static void backfill() throws Exception {
        try (SqlLedgerStore sql = openSql();
             MongoDocumentStore mongo = new MongoDocumentStore(uri(), "ledger")) {
            System.out.println("backfill: " + new Backfill(sql, mongo).run());
        }
    }

    private static void check() throws Exception {
        try (SqlLedgerStore sql = openSql();
             MongoDocumentStore mongo = new MongoDocumentStore(uri(), "ledger")) {
            List<ConsistencyChecker.Divergence> found = new ConsistencyChecker(sql, mongo).check();
            System.out.println("check: " + found.size() + " differences");
            for (ConsistencyChecker.Divergence d : found) {
                System.out.println("  " + d.what());
                System.out.println("      SQL:     " + d.inSql());
                System.out.println("      MongoDB: " + d.inDocuments());
            }
        }
    }
}
