package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.Dates;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Proves the two stores agree, and says precisely where they do not.
 *
 *   1. Every document against SQL, field by field: changed, missing, extra.
 *   2. The three real queries, because a document can be right while the month,
 *      the totals or the message lookup that finds it is wrong.
 *
 * It only reads. It never repairs anything.
 */
public final class ConsistencyChecker {

    private static final String NONE = "(none)";

    private final SqlLedgerStore sql;
    private final DocumentStore documents;

    public ConsistencyChecker(SqlLedgerStore sql, DocumentStore documents) {
        this.sql = sql;
        this.documents = documents;
    }

    public List<Divergence> check() {
        List<Divergence> out = new ArrayList<>();
        List<NormalizedTxn> expected = CleanLedger.from(sql);

        Map<AccountMonth, List<NormalizedTxn>> months = new TreeMap<>();
        for (NormalizedTxn t : expected) {
            months.computeIfAbsent(AccountMonth.of(t), k -> new ArrayList<>()).add(t);
        }

        // Transactions already reported, so one change is not reported many times.
        Set<NormalizedTxn> reported = new HashSet<>();
        compareDocuments(expected, months, reported, out);
        compareMonths(months, reported, out);
        compareTotals(expected, out);
        compareMessageLookups(expected, reported, out);
        return out;
    }

    // ------------------------------------------------------ 1. every document

    private void compareDocuments(List<NormalizedTxn> expected,
                                  Map<AccountMonth, List<NormalizedTxn>> months,
                                  Set<NormalizedTxn> reported, List<Divergence> out) {
        Map<String, NormalizedTxn> byMessage = new HashMap<>();
        for (NormalizedTxn t : expected) {
            for (String id : t.sourceMessageIds()) byMessage.put(id, t);
        }

        Set<NormalizedTxn> found = new HashSet<>();
        for (DocumentStore.Stored s : documents.scan().orElseGet(() -> readByMonth(months.keySet()))) {
            if (s.txn() == null) {
                NormalizedTxn want = byMessage.get(s.id());
                out.add(new Divergence("unreadable document " + s.id(),
                        want == null ? NONE : describe(want), s.problem()));
                if (want != null) {
                    found.add(want);
                    reported.add(want);
                }
                continue;
            }
            NormalizedTxn got = s.txn();
            NormalizedTxn want = got.sourceMessageIds().stream().map(byMessage::get)
                    .filter(Objects::nonNull).findFirst().orElse(byMessage.get(s.id()));
            if (want == null) {
                out.add(new Divergence("extra transaction " + s.id(), NONE, describe(got)));
                reported.add(got);
            } else if (!found.add(want)) {
                out.add(new Divergence("transaction stored twice " + s.id(),
                        describe(want), describe(got)));
                reported.add(want);
                reported.add(got);
            } else if (!want.equals(got)) {
                compareFields(want, got, out);
                reported.add(want);
                reported.add(got);
            }
        }
        for (NormalizedTxn t : expected) {
            if (!found.contains(t)) {
                out.add(new Divergence("missing transaction " + key(t), describe(t), NONE));
                reported.add(t);
            }
        }
    }

    private List<DocumentStore.Stored> readByMonth(Set<AccountMonth> months) {
        List<DocumentStore.Stored> all = new ArrayList<>();
        for (AccountMonth m : months) {
            try {
                for (NormalizedTxn t : documents.forAccountMonth(m.account(), m.month())) {
                    all.add(new DocumentStore.Stored(key(t), t, null));
                }
            } catch (RuntimeException e) {
                // compareMonths runs the same query and reports the failure
            }
        }
        return all;
    }

    private static void compareFields(NormalizedTxn want, NormalizedTxn got, List<Divergence> out) {
        field("account", want, want.accountLast4(), got.accountLast4(), out);
        field("time", want, want.occurredAt(), got.occurredAt(), out);
        field("direction", want, want.direction(), got.direction(), out);
        field("amount", want, want.amount(), got.amount(), out);
        field("category", want, want.category(), got.category(), out);
        field("merchant", want, want.merchant(), got.merchant(), out);
        field("message ids", want, want.sourceMessageIds(), got.sourceMessageIds(), out);
    }

    private static void field(String name, NormalizedTxn t, Object inSql, Object inDocuments,
                              List<Divergence> out) {
        if (!inSql.equals(inDocuments)) {
            out.add(new Divergence(name + " of transaction " + key(t),
                    inSql.toString(), inDocuments.toString()));
        }
    }

    // ----------------------------------------------------- 2. the real queries

    private void compareMonths(Map<AccountMonth, List<NormalizedTxn>> months,
                               Set<NormalizedTxn> reported, List<Divergence> out) {
        months.forEach((m, want) -> {
            String name = "month query " + m.account() + " " + m.month();
            List<NormalizedTxn> got;
            try {
                got = documents.forAccountMonth(m.account(), m.month());
            } catch (RuntimeException e) {
                out.add(new Divergence(name, want.size() + " transactions", "failed: " + e.getMessage()));
                return;
            }
            Set<NormalizedTxn> wantSet = new HashSet<>(want);
            Set<NormalizedTxn> gotSet = new HashSet<>(got);
            for (NormalizedTxn t : want) {
                if (!gotSet.contains(t) && !reported.contains(t)) {
                    out.add(new Divergence(name + " does not return " + key(t), describe(t), NONE));
                }
            }
            for (NormalizedTxn t : got) {
                if (!wantSet.contains(t) && !reported.contains(t)) {
                    out.add(new Divergence(name + " wrongly returns " + key(t), NONE, describe(t)));
                }
            }
            for (int i = 1; i < got.size(); i++) {
                if (got.get(i).occurredAt().isAfter(got.get(i - 1).occurredAt())) {
                    out.add(new Divergence(name + " order", "newest first",
                            key(got.get(i)) + " comes after an older transaction"));
                    break;
                }
            }
        });
    }

    private void compareTotals(List<NormalizedTxn> expected, List<Divergence> out) {
        Map<String, Map<Category, BigDecimal>> want = new TreeMap<>();
        for (NormalizedTxn t : expected) {
            want.computeIfAbsent(t.accountLast4(), a -> new HashMap<>())
                    .merge(t.category(), t.amount(), BigDecimal::add);
        }
        want.forEach((account, totals) -> {
            try {
                Map<Category, BigDecimal> got = documents.categoryTotals(account);
                for (Category c : Category.values()) {
                    BigDecimal a = totals.getOrDefault(c, BigDecimal.ZERO);
                    BigDecimal b = got.getOrDefault(c, BigDecimal.ZERO);
                    if (a.compareTo(b) != 0) {
                        out.add(new Divergence(c + " total of account " + account,
                                a.toPlainString(), b.toPlainString()));
                    }
                }
            } catch (RuntimeException e) {
                out.add(new Divergence("totals of account " + account, totals.toString(),
                        "failed: " + e.getMessage()));
            }
        });
    }

    private void compareMessageLookups(List<NormalizedTxn> expected, Set<NormalizedTxn> reported,
                                       List<Divergence> out) {
        for (NormalizedTxn t : expected) {
            if (reported.contains(t)) continue;
            for (String id : t.sourceMessageIds()) {
                String got;
                try {
                    Optional<NormalizedTxn> found = documents.byMessageId(id);
                    if (found.filter(t::equals).isPresent()) continue;
                    got = found.map(ConsistencyChecker::describe).orElse(NONE);
                } catch (RuntimeException e) {
                    got = "failed: " + e.getMessage();
                }
                out.add(new Divergence("message lookup " + id, describe(t), got));
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    private record AccountMonth(String account, YearMonth month) implements Comparable<AccountMonth> {
        static AccountMonth of(NormalizedTxn t) {
            return new AccountMonth(t.accountLast4(),
                    YearMonth.from(t.occurredAt().withOffsetSameInstant(Dates.IST)));
        }

        @Override public int compareTo(AccountMonth o) {
            int byAccount = account.compareTo(o.account);
            return byAccount != 0 ? byAccount : month.compareTo(o.month);
        }
    }

    private static String key(NormalizedTxn t) {
        return t.sourceMessageIds().get(0);
    }

    private static String describe(NormalizedTxn t) {
        return t.accountLast4() + " " + t.occurredAt() + " " + t.direction() + " "
                + t.amount().toPlainString() + " " + t.category() + " " + t.merchant();
    }

    /** One place the two stores disagree. */
    public record Divergence(String what, String inSql, String inDocuments) {}
}
