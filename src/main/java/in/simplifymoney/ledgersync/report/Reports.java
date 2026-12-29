package in.simplifymoney.ledgersync.report;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * The two reports the assignment asks for.
 *
 * summary() adds up each category separately, so transfers never count as
 * spending or income, and micro spends are rolled up into one line.
 *
 * reconciliation() checks our ledger against the balances the bank stated.
 */
public final class Reports {

    private Reports() {}

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    public static Map<String, Object> summary(List<NormalizedTxn> ledger) {
        Map<String, Object> accounts = new LinkedHashMap<>();
        for (String acct : new TreeSet<>(ledger.stream()
                .map(NormalizedTxn::accountLast4).toList())) {

            Map<String, Object> a = new LinkedHashMap<>();
            a.put("spend", total(ledger, acct, Category.SPEND, Direction.DEBIT));
            a.put("income", total(ledger, acct, Category.INCOME, Direction.CREDIT));
            a.put("micro_count", (int) ledger.stream()
                    .filter(t -> t.accountLast4().equals(acct))
                    .filter(t -> t.category() == Category.MICRO)
                    .count());
            a.put("micro_total", total(ledger, acct, Category.MICRO, Direction.DEBIT));
            a.put("transferred_out", total(ledger, acct, Category.TRANSFER, Direction.DEBIT));
            a.put("transferred_in", total(ledger, acct, Category.TRANSFER, Direction.CREDIT));
            accounts.put(acct, a);
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("accounts", accounts);
        return doc;
    }

    private static String total(List<NormalizedTxn> ledger, String acct,
                                Category category, Direction direction) {
        return ledger.stream()
                .filter(t -> t.accountLast4().equals(acct))
                .filter(t -> t.category() == category && t.direction() == direction)
                .map(NormalizedTxn::amount)
                .reduce(ZERO, BigDecimal::add)
                .toPlainString();
    }

    public static Map<String, Object> ledgerDocument(List<NormalizedTxn> ledger) {
        List<Object> rows = ledger.stream().map(t -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("account_last4", t.accountLast4());
            r.put("occurred_at", t.occurredAt().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
            r.put("direction", t.direction().name().toLowerCase());
            r.put("amount", t.amount().toPlainString());
            r.put("category", t.category().name());
            r.put("merchant", t.merchant());
            r.put("source_message_ids", t.sourceMessageIds());
            return (Object) r;
        }).toList();
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("transactions", rows);
        return doc;
    }

    public static Map<String, Object> reconciliation(List<NormalizedTxn> ledger,
                                                     List<ParsedTxn> messages) {
        List<Object> rows = Reconciler.check(ledger, messages).stream().map(g -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("account_last4", g.accountLast4());
            r.put("occurred_at", g.seenAt().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
            r.put("amount", g.amount().toPlainString());
            r.put("note", g.note());
            return (Object) r;
        }).toList();
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("discrepancies", rows);
        return doc;
    }

    public static Map<Category, BigDecimal> byCategory(List<NormalizedTxn> ledger) {
        Map<Category, BigDecimal> out = new LinkedHashMap<>();
        for (Category c : Category.values()) out.put(c, ZERO);
        for (NormalizedTxn t : ledger) {
            out.put(t.category(), out.get(t.category()).add(t.amount()));
        }
        return out;
    }
}
