package in.simplifymoney.ledgersync.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.mongodb.MongoException;
import in.simplifymoney.ledgersync.ingest.IngestService;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.Parsers;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.Test;

/** Needs MongoDB running (docker compose up -d mongo). Skipped when it is not. */
class MongoStoreTest {

    private interface Check {
        void run(SqlLedgerStore sql, MongoDocumentStore mongo) throws Exception;
    }

    private static void withStores(Check check) throws Exception {
        MongoDocumentStore mongo = null;
        try {
            mongo = new MongoDocumentStore(System.getenv().getOrDefault(
                    "MONGO_URI", "mongodb://localhost:27017"), "ledger_test");
        } catch (MongoException notRunning) {
            // handled by the next line
        }
        assumeTrue(mongo != null);
        try (SqlLedgerStore sql = new SqlLedgerStore(
                Files.createTempDirectory("mongo-test").resolve("ledger"))) {
            sql.migrate(Path.of("db", "migration"));
            new IngestService(new Parsers(), sql).ingestFile(Path.of("fixtures", "corpus-a.jsonl"));
            mongo.clear();
            check.run(sql, mongo);
        } finally {
            mongo.close();
        }
    }

    @Test
    void backfillMergesRepeatsAndCanRunAgain() throws Exception {
        withStores((sql, mongo) -> {
            Backfill.Result first = new Backfill(sql, mongo).run();
            assertEquals(new Backfill.Result(271, 266, 5), first);
            assertEquals(new Backfill.Result(271, 0, 271), new Backfill(sql, mongo).run());
            assertEquals(List.of(), new ConsistencyChecker(sql, mongo).check());
        });
    }

    @Test
    void backfillFinishesTheJobAfterStoppingHalfway() throws Exception {
        withStores((sql, mongo) -> {
            for (NormalizedTxn t : CleanLedger.from(sql).subList(0, 100)) mongo.save(t);
            mongo.rawTotals().deleteMany(new Document());       // totals never got written

            assertEquals(166L, new Backfill(sql, mongo).run().written());
            assertEquals(List.of(), new ConsistencyChecker(sql, mongo).check());
        });
    }

    @Test
    void aMessageThatJoinsLaterDoesNotCreateASecondTransaction() throws Exception {
        withStores((sql, mongo) -> {
            NormalizedTxn t = sql.built().get(0);
            mongo.save(new NormalizedTxn(t.accountLast4(), t.occurredAt(), t.direction(),
                    t.amount(), t.category(), t.merchant(), List.of("m-zzz")));
            NormalizedTxn joined = new NormalizedTxn(t.accountLast4(), t.occurredAt(),
                    t.direction(), t.amount(), t.category(), t.merchant(), List.of("m-aaa", "m-zzz"));
            mongo.save(joined);
            mongo.save(joined);

            assertEquals(1L, mongo.rawTransactions().countDocuments());
            assertEquals(joined, mongo.byMessageId("m-zzz").orElseThrow());
            assertEquals(t.amount(), mongo.categoryTotals(t.accountLast4()).get(t.category()));
        });
    }

    @Test
    void theCheckerNamesEveryKindOfChange() throws Exception {
        expectFound("amount of transaction m-00130-a9be28",
                set("amount", new Decimal128(new BigDecimal("999.00"))));
        expectFound("merchant", set("merchant", "SOMEONE ELSE"));
        expectFound("category", set("category", "INCOME"));
        expectFound("account", set("account", "1111"));
        expectFound("message ids", set("messageIds", List.of("m-00130-a9be28")));
        expectFound("unreadable", set("month", "2020-01"));
        expectFound("unreadable", set("amount", "412.67"));
        expectFound("missing", m -> m.rawTransactions().deleteOne(ONE));
        expectFound("extra", m -> {
            Document copy = m.rawTransactions().find(ONE).first();
            copy.put("_id", "m-fake");
            copy.put("messageIds", List.of("m-fake"));
            m.rawTransactions().insertOne(copy);
        });
        expectFound("SPEND total", m -> m.rawTotals().updateOne(
                new Document("_id", "4821"), new Document("$set", new Document("totals.SPEND",
                        new Decimal128(new BigDecimal("1.00"))))));
    }

    private static final Document ONE = new Document("_id", "m-00130-a9be28");

    private static Consumer<MongoDocumentStore> set(String field, Object value) {
        return m -> m.rawTransactions().updateOne(ONE,
                new Document("$set", new Document(field, value)));
    }

    private static void expectFound(String word, Consumer<MongoDocumentStore> change)
            throws Exception {
        withStores((sql, mongo) -> {
            new Backfill(sql, mongo).run();
            change.accept(mongo);
            List<ConsistencyChecker.Divergence> found = new ConsistencyChecker(sql, mongo).check();
            assertTrue(found.stream().anyMatch(d -> d.what().contains(word)));
        });
    }
}
