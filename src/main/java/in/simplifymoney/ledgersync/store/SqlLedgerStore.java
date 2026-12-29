package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The store this service has used since it was written: a single relational
 * table, reached over plain JDBC.
 *
 * The driver is a runtime dependency (see build.gradle) - this class compiles
 * against the JDK alone.
 */
public final class SqlLedgerStore implements LedgerStore, AutoCloseable {

    private static final String URL_PREFIX = "jdbc:h2:";
    private final Connection conn;

    public SqlLedgerStore(Path dbFile) {
        try {
            this.conn = DriverManager.getConnection(
                    URL_PREFIX + dbFile.toAbsolutePath() + ";MODE=PostgreSQL", "sa", "");
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "could not open the ledger database at " + dbFile
                            + " (is the H2 driver on the runtime classpath?)", e);
        }
    }

    /** Applies every db/migration/V*.sql in filename order. */
    public void migrate(Path migrationDir) {
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS schema_history ("
                    + "  filename VARCHAR(200) PRIMARY KEY,"
                    + "  applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");

            List<Path> files;
            try (var s = Files.list(migrationDir)) {
                files = s.filter(p -> p.getFileName().toString().endsWith(".sql")).sorted().toList();
            }
            for (Path f : files) {
                String name = f.getFileName().toString();
                try (PreparedStatement q = conn.prepareStatement(
                        "SELECT 1 FROM schema_history WHERE filename = ?")) {
                    q.setString(1, name);
                    try (ResultSet rs = q.executeQuery()) {
                        if (rs.next()) continue;
                    }
                }
                String sql = Files.readString(f);
                for (String stmt : sql.split(";")) {
                    if (!stmt.isBlank()) st.execute(stmt);
                }
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO schema_history(filename) VALUES (?)")) {
                    ins.setString(1, name);
                    ins.executeUpdate();
                }
                System.out.println("applied " + name);
            }
        } catch (Exception e) {
            throw new IllegalStateException("migration failed", e);
        }
    }

    @Override
    public void saveMessages(List<ParsedTxn> messages) {
        inTransaction("could not save messages", () -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "MERGE INTO message(message_id, account_last4, occurred_at, direction,"
                            + " amount, merchant, stated_balance) KEY(message_id)"
                            + " VALUES (?,?,?,?,?,?,?)")) {
                for (ParsedTxn m : messages) {
                    ps.setString(1, m.sourceMessageId());
                    ps.setString(2, m.accountLast4());
                    ps.setString(3, m.occurredAt().toString());
                    ps.setString(4, m.direction().name());
                    ps.setBigDecimal(5, m.amount());
                    ps.setString(6, m.merchant());
                    ps.setBigDecimal(7, m.statedBalance());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        });
    }

    @Override
    public List<ParsedTxn> messages() {
        List<ParsedTxn> out = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT account_last4, occurred_at, direction, amount, merchant,"
                             + " stated_balance, message_id FROM message ORDER BY message_id")) {
            while (rs.next()) {
                BigDecimal balance = rs.getBigDecimal(6);
                out.add(new ParsedTxn(rs.getString(1), OffsetDateTime.parse(rs.getString(2)),
                        Direction.valueOf(rs.getString(3)), rs.getBigDecimal(4).setScale(2),
                        rs.getString(5), balance == null ? null : balance.setScale(2),
                        rs.getString(7)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("could not read messages", e);
        }
        return out;
    }

    /** Old rows (no txn_key) are never touched here. */
    @Override
    public void replaceBuilt(List<NormalizedTxn> ledger) {
        inTransaction("could not replace the ledger", () -> {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM ledger WHERE txn_key IS NOT NULL");
            }
            for (NormalizedTxn t : ledger) insert(t, t.sourceMessageIds().get(0));
        });
    }

    @Override
    public void save(NormalizedTxn t) {
        try {
            insert(t, null);
        } catch (SQLException e) {
            throw new IllegalStateException("could not save " + t, e);
        }
    }

    private void insert(NormalizedTxn t, String key) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO ledger(account_last4, occurred_at, direction, amount,"
                        + " category, merchant, source_message_ids, txn_key)"
                        + " VALUES (?,?,?,?,?,?,?,?)")) {
            ps.setString(1, t.accountLast4());
            ps.setString(2, t.occurredAt().toString());
            ps.setString(3, t.direction().name());
            ps.setBigDecimal(4, t.amount());
            ps.setString(5, t.category().name());
            ps.setString(6, t.merchant());
            ps.setString(7, String.join(",", t.sourceMessageIds()));
            ps.setString(8, key);
            ps.executeUpdate();
        }
    }

    private interface SqlWork {
        void run() throws SQLException;
    }

    /** Everything in the block is saved, or none of it is. */
    private void inTransaction(String problem, SqlWork work) {
        try {
            conn.setAutoCommit(false);
            try {
                work.run();
                conn.commit();
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(problem, e);
        }
    }

    @Override
    public List<NormalizedTxn> all() {
        return read("");
    }

    @Override
    public List<NormalizedTxn> built() {
        return read(" WHERE txn_key IS NOT NULL");
    }

    /** Old rows that no message we hold can explain. They can contain repeats. */
    public List<NormalizedTxn> legacy() {
        return read(" WHERE txn_key IS NULL");
    }

    private List<NormalizedTxn> read(String where) {
        List<NormalizedTxn> out = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT account_last4, occurred_at, direction, amount, category,"
                             + " merchant, source_message_ids FROM ledger" + where
                             + " ORDER BY occurred_at, id")) {
            while (rs.next()) {
                out.add(new NormalizedTxn(
                        rs.getString(1),
                        OffsetDateTime.parse(rs.getString(2)),
                        Direction.valueOf(rs.getString(3)),
                        rs.getBigDecimal(4).setScale(2),
                        Category.valueOf(rs.getString(5)),
                        rs.getString(6),
                        Arrays.stream(rs.getString(7).split(","))
                                .filter(s -> !s.isBlank()).toList()));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("could not read the ledger", e);
        }
        return out;
    }

    @Override
    public long count() {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM ledger")) {
            return rs.next() ? rs.getLong(1) : 0L;
        } catch (SQLException e) {
            throw new IllegalStateException("could not count the ledger", e);
        }
    }

    public BigDecimal sumAmounts() {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT SUM(amount) FROM ledger")) {
            return rs.next() && rs.getBigDecimal(1) != null
                    ? rs.getBigDecimal(1).setScale(2) : BigDecimal.ZERO.setScale(2);
        } catch (SQLException e) {
            throw new IllegalStateException("could not total the ledger", e);
        }
    }

    @Override
    public void close() {
        try { conn.close(); } catch (SQLException ignored) { }
    }
}
