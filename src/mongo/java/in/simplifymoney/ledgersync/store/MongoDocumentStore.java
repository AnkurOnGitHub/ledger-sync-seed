package in.simplifymoney.ledgersync.store;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.in;
import static com.mongodb.client.model.Filters.ne;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Indexes.compoundIndex;
import static com.mongodb.client.model.Indexes.descending;

import com.mongodb.ConnectionString;
import com.mongodb.ExplainVerbosity;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Accumulators;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.FindOneAndReplaceOptions;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.Dates;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.Decimal128;

/**
 * The ledger in MongoDB. Two collections, shaped for the three queries:
 *
 * transactions - one document per transaction
 *   { _id: first message id, account, month: "2026-07", occurredAt, direction,
 *     amount: Decimal128, category, merchant, messageIds: [...] }
 *   index (account, month, occurredAt desc)  -> Q1, already in the right order
 *   unique index (messageIds)                -> Q3, and one message can never
 *                                               belong to two transactions
 *
 * account_totals - one document per account
 *   { _id: account, totals: { SPEND: ..., INCOME: ... } }  -> Q2 reads one document
 */
public final class MongoDocumentStore implements DocumentStore, AutoCloseable {

    private final MongoClient client;
    private final MongoDatabase database;
    private final MongoCollection<Document> transactions;
    private final MongoCollection<Document> totals;

    public MongoDocumentStore(String uri, String databaseName) {
        client = MongoClients.create(MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(uri))
                .applyToClusterSettings(b -> b.serverSelectionTimeout(5, TimeUnit.SECONDS))
                .build());
        database = client.getDatabase(databaseName);
        transactions = database.getCollection("transactions");
        totals = database.getCollection("account_totals");
        createIndexes();
    }

    private void createIndexes() {
        transactions.createIndex(compoundIndex(
                ascending("account", "month"), descending("occurredAt")));
        transactions.createIndex(ascending("messageIds"), new IndexOptions().unique(true));
    }

    // ------------------------------------------------------- the three queries

    @Override
    public List<NormalizedTxn> forAccountMonth(String accountLast4, YearMonth month) {
        List<NormalizedTxn> out = new ArrayList<>();
        for (Document d : monthQuery(accountLast4, month)) out.add(toTxn(d));
        return out;
    }

    @Override
    public Map<Category, BigDecimal> categoryTotals(String accountLast4) {
        Map<Category, BigDecimal> out = new EnumMap<>(Category.class);
        for (Category c : Category.values()) out.put(c, new BigDecimal("0.00"));
        Document d = totalsQuery(accountLast4).first();
        if (d != null) {
            d.get("totals", Document.class).forEach((category, amount) ->
                    out.put(Category.valueOf(category), money(amount)));
        }
        return out;
    }

    @Override
    public Optional<NormalizedTxn> byMessageId(String messageId) {
        return Optional.ofNullable(messageQuery(messageId).first()).map(MongoDocumentStore::toTxn);
    }

    private FindIterable<Document> monthQuery(String account, YearMonth month) {
        return transactions.find(and(eq("account", account), eq("month", month.toString())))
                .sort(descending("occurredAt"));
    }

    private FindIterable<Document> totalsQuery(String account) {
        return totals.find(eq("_id", account));
    }

    private FindIterable<Document> messageQuery(String messageId) {
        return transactions.find(eq("messageIds", messageId));
    }

    // ----------------------------------------------------------------- writing

    /**
     * The _id is the first message id, so saving again replaces the same document.
     *
     * If a new upload with a smaller id joins this transaction, its _id changes.
     * The old document is removed first, so the transaction is never there twice.
     */
    @Override
    public void save(NormalizedTxn txn) {
        Document next = toDocument(txn);
        List<String> ids = next.getList("messageIds", String.class);

        Document old;
        while ((old = transactions.findOneAndDelete(
                and(in("messageIds", ids), ne("_id", next.getString("_id"))))) != null) {
            addToTotals(old, false);
        }
        old = transactions.findOneAndReplace(eq("_id", next.getString("_id")), next,
                new FindOneAndReplaceOptions().upsert(true));
        if (old != null) addToTotals(old, false);
        addToTotals(next, true);
    }

    private void addToTotals(Document d, boolean add) {
        // A damaged document cannot be added up. rebuildTotals() puts it right.
        if (!(d.get("amount") instanceof Decimal128 stored)) return;
        BigDecimal amount = stored.bigDecimalValue();
        totals.updateOne(eq("_id", d.get("account")),
                Updates.inc("totals." + d.get("category"),
                        new Decimal128(add ? amount : amount.negate())),
                new UpdateOptions().upsert(true));
    }

    @Override
    public void rebuildTotals() {
        Map<String, Document> fresh = new TreeMap<>();
        for (Document row : transactions.aggregate(List.of(Aggregates.group(
                new Document("account", "$account").append("category", "$category"),
                Accumulators.sum("sum", "$amount"))))) {
            Document group = row.get("_id", Document.class);
            fresh.computeIfAbsent(group.getString("account"), a -> new Document())
                    .append(group.getString("category"), row.get("sum"));
        }
        fresh.forEach((account, sums) -> totals.replaceOne(eq("_id", account),
                new Document("_id", account).append("totals", sums),
                new ReplaceOptions().upsert(true)));
        totals.deleteMany(new Document("_id",
                new Document("$nin", new ArrayList<>(fresh.keySet()))));
    }

    // ---------------------------------------------------------------- checking

    @Override
    public Optional<List<Stored>> scan() {
        List<Stored> out = new ArrayList<>();
        for (Document d : transactions.find()) {
            String id = String.valueOf(d.get("_id"));
            try {
                out.add(new Stored(id, toTxn(d), null));
            } catch (IllegalStateException e) {
                out.add(new Stored(id, null, e.getMessage()));
            }
        }
        return Optional.of(out);
    }

    /** What MongoDB says it did for one query. */
    record Work(String query, int examined, int returned) {}

    List<Work> measure(String account, YearMonth month, String messageId) {
        return List.of(
                work("Q1 one account, one month", monthQuery(account, month)),
                work("Q2 category totals", totalsQuery(account)),
                work("Q3 message to transaction", messageQuery(messageId)));
    }

    private static Work work(String name, FindIterable<Document> query) {
        Document stats = query.explain(ExplainVerbosity.EXECUTION_STATS)
                .get("executionStats", Document.class);
        return new Work(name, ((Number) stats.get("totalDocsExamined")).intValue(),
                ((Number) stats.get("nReturned")).intValue());
    }

    /** Fast load for the measurement. Expects an empty database. */
    void bulkLoad(List<NormalizedTxn> txns) {
        for (int i = 0; i < txns.size(); i += 5000) {
            transactions.insertMany(txns.subList(i, Math.min(i + 5000, txns.size()))
                    .stream().map(MongoDocumentStore::toDocument).toList());
        }
        rebuildTotals();
    }

    void clear() {
        database.drop();
        createIndexes();
    }

    MongoCollection<Document> rawTransactions() { return transactions; }

    MongoCollection<Document> rawTotals() { return totals; }

    @Override
    public void close() {
        client.close();
    }

    // -------------------------------------------------------------- converting

    private static Document toDocument(NormalizedTxn t) {
        List<String> ids = t.sourceMessageIds().stream().sorted().distinct().toList();
        return new Document("_id", ids.get(0))
                .append("account", t.accountLast4())
                .append("month", monthOf(t.occurredAt()))
                .append("occurredAt", Date.from(t.occurredAt().toInstant()))
                .append("direction", t.direction().name())
                .append("amount", new Decimal128(t.amount()))
                .append("category", t.category().name())
                .append("merchant", t.merchant())
                .append("messageIds", ids);
    }

    private static NormalizedTxn toTxn(Document d) {
        try {
            NormalizedTxn t = new NormalizedTxn(d.getString("account"),
                    d.getDate("occurredAt").toInstant().atOffset(Dates.IST),
                    Direction.valueOf(d.getString("direction")),
                    money(d.get("amount")),
                    Category.valueOf(d.getString("category")),
                    d.getString("merchant"),
                    d.getList("messageIds", String.class));
            if (!monthOf(t.occurredAt()).equals(d.getString("month"))) {
                throw new IllegalArgumentException("month is " + d.get("month")
                        + " but occurredAt is in " + monthOf(t.occurredAt()));
            }
            return t;
        } catch (RuntimeException e) {
            throw new IllegalStateException(
                    "document " + d.get("_id") + " is damaged: " + e.getMessage(), e);
        }
    }

    /** Fails if there are more than two decimal places. It never rounds money. */
    private static BigDecimal money(Object stored) {
        return ((Decimal128) stored).bigDecimalValue().setScale(2);
    }

    private static String monthOf(OffsetDateTime at) {
        return YearMonth.from(at.withOffsetSameInstant(Dates.IST)).toString();
    }
}
