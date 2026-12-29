package in.simplifymoney.ledgersync.ingest;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.Dates;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Turns "what each message says" into "what really happened".
 *
 *   1. Messages about the same transaction become one transaction.
 *   2. Each transaction gets exactly one category.
 *
 * The result depends only on the set of messages, not on their order.
 */
public final class LedgerBuilder {

    private static final BigDecimal MICRO_LIMIT = new BigDecimal("100.00");
    private static final Duration TRANSFER_WINDOW = Duration.ofMinutes(5);

    private LedgerBuilder() {}

    public static List<NormalizedTxn> build(List<ParsedTxn> parsed) {
        List<Txn> txns = merge(parsed);
        markTransfers(txns);
        return txns.stream().map(Txn::toNormalized).toList();
    }

    // ---------------------------------------------------------------- merging

    private record Key(String account, OffsetDateTime minute,
                       Direction direction, BigDecimal amount) {}

    private static List<Txn> merge(List<ParsedTxn> parsed) {
        List<ParsedTxn> sorted = new ArrayList<>(parsed);
        sorted.sort(Comparator.comparing(ParsedTxn::occurredAt)
                .thenComparing(ParsedTxn::accountLast4)
                .thenComparing(ParsedTxn::sourceMessageId));

        Map<Key, List<ParsedTxn>> groups = new LinkedHashMap<>();
        for (ParsedTxn p : sorted) {
            OffsetDateTime minute = p.occurredAt().withOffsetSameInstant(Dates.IST)
                    .truncatedTo(ChronoUnit.MINUTES);
            groups.computeIfAbsent(new Key(p.accountLast4(), minute, p.direction(),
                    p.amount()), k -> new ArrayList<>()).add(p);
        }

        List<Txn> out = new ArrayList<>();
        groups.forEach((key, messages) -> out.addAll(split(key, messages)));
        return out;
    }

    /**
     * Two real payments can share account, minute and amount (two teas, one
     * after the other). The balance after each one is different, so a different
     * balance means a different transaction.
     */
    private static List<Txn> split(Key key, List<ParsedTxn> messages) {
        List<Txn> found = new ArrayList<>();
        for (ParsedTxn p : messages) {
            if (p.statedBalance() == null) continue;
            Txn same = null;
            for (Txn t : found) {
                if (t.balance.equals(p.statedBalance()) && t.sameMerchant(p)) same = t;
            }
            if (same == null) {
                same = new Txn(key, p.merchant(), p.statedBalance());
                found.add(same);
            }
            same.messageIds.add(p.sourceMessageId());
        }

        // Emails carry no balance, so they join the SMS transaction they match.
        for (ParsedTxn p : messages) {
            if (p.statedBalance() != null) continue;
            Txn home = null;
            for (Txn t : found) {
                if (home == null && t.sameMerchant(p)) home = t;
            }
            if (home == null && found.size() == 1) home = found.get(0);
            if (home == null) {
                home = new Txn(key, p.merchant(), null);
                found.add(home);
            }
            home.messageIds.add(p.sourceMessageId());
        }
        return found;
    }

    // ------------------------------------------------------------- categories

    /**
     * A transfer needs both halves: a debit on one of the user's accounts and a
     * credit on another, same amount, same name on both, minutes apart. The
     * amount alone is not enough, and a name alone is not enough.
     */
    private static void markTransfers(List<Txn> txns) {
        for (Txn debit : txns) {
            if (debit.key.direction() != Direction.DEBIT) continue;
            Txn best = null;
            Duration bestGap = null;
            for (Txn credit : txns) {
                if (credit.key.direction() != Direction.CREDIT || credit.transfer) continue;
                if (credit.key.account().equals(debit.key.account())) continue;
                if (!credit.key.amount().equals(debit.key.amount())) continue;
                if (!credit.merchant.equalsIgnoreCase(debit.merchant)) continue;
                Duration gap = Duration.between(debit.key.minute(), credit.key.minute()).abs();
                if (gap.compareTo(TRANSFER_WINDOW) > 0) continue;
                if (bestGap == null || gap.compareTo(bestGap) < 0) {
                    best = credit;
                    bestGap = gap;
                }
            }
            if (best != null) {
                debit.transfer = true;
                best.transfer = true;
            }
        }
    }

    private static final class Txn {
        private final Key key;
        private final String merchant;
        private final BigDecimal balance;
        private final TreeSet<String> messageIds = new TreeSet<>();
        private boolean transfer;

        private Txn(Key key, String merchant, BigDecimal balance) {
            this.key = key;
            this.merchant = merchant;
            this.balance = balance;
        }

        private boolean sameMerchant(ParsedTxn p) {
            return merchant.equalsIgnoreCase(p.merchant());
        }

        private Category category() {
            if (transfer) return Category.TRANSFER;
            if (key.direction() == Direction.CREDIT) return Category.INCOME;
            boolean upi = merchant.toUpperCase().startsWith("UPI");
            return upi && key.amount().compareTo(MICRO_LIMIT) <= 0
                    ? Category.MICRO : Category.SPEND;
        }

        private NormalizedTxn toNormalized() {
            return new NormalizedTxn(key.account(), key.minute(), key.direction(),
                    key.amount(), category(), merchant, List.copyOf(messageIds));
        }
    }
}
