package in.simplifymoney.ledgersync.report;

import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Checks the ledger against the bank's own balances.
 *
 * Most bank SMS say the balance after the transaction. So:
 *     last balance, plus or minus our transactions = next balance
 * If that is not true, money moved and we have no message for it. We report the
 * gap. We never add a transaction to hide it.
 *
 * Cards are not checked, because they quote a limit and not a balance.
 */
public final class Reconciler {

    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    private Reconciler() {}

    public record Gap(String accountLast4, OffsetDateTime seenAt, BigDecimal amount, String note) {}

    public static List<Gap> check(List<NormalizedTxn> ledger, List<ParsedTxn> messages) {
        Map<String, BigDecimal> balanceByMessage = new HashMap<>();
        for (ParsedTxn m : messages) {
            if (m.statedBalance() != null) {
                balanceByMessage.put(m.sourceMessageId(), m.statedBalance());
            }
        }
        Map<String, List<NormalizedTxn>> byAccount = new TreeMap<>();
        for (NormalizedTxn t : ledger) {
            byAccount.computeIfAbsent(t.accountLast4(), a -> new ArrayList<>()).add(t);
        }
        List<Gap> gaps = new ArrayList<>();
        byAccount.forEach((account, txns) -> gaps.addAll(
                checkAccount(account, txns, balanceByMessage)));
        return gaps;
    }

    private static List<Gap> checkAccount(String account, List<NormalizedTxn> txns,
                                          Map<String, BigDecimal> balanceByMessage) {
        List<NormalizedTxn> waiting = new ArrayList<>(txns);
        waiting.sort(Comparator.comparing(NormalizedTxn::occurredAt)
                .thenComparing(t -> t.sourceMessageIds().get(0)));

        List<Gap> gaps = new ArrayList<>();
        BigDecimal running = null;          // unknown until the bank first states a balance
        OffsetDateTime lastMatch = null;
        while (!waiting.isEmpty()) {
            NormalizedTxn t = takeNext(waiting, running, balanceByMessage);
            BigDecimal stated = stated(t, balanceByMessage);
            if (running != null) running = apply(running, t);
            if (stated == null) continue;

            if (running != null && running.compareTo(stated) != 0) {
                BigDecimal difference = stated.subtract(running);
                String way = difference.signum() < 0 ? "lower" : "higher";
                gaps.add(new Gap(account, t.occurredAt(), difference.abs(),
                        "Bank balance is " + difference.abs().toPlainString() + " " + way
                                + " than our ledger explains. It changed between "
                                + lastMatch.format(TIME) + " and " + t.occurredAt().format(TIME)
                                + " IST. No message explains it, so no transaction was added."));
            }
            running = stated;
            lastMatch = t.occurredAt();
        }
        return gaps;
    }

    /** SMS times have no seconds, so inside one minute follow the balances. */
    private static NormalizedTxn takeNext(List<NormalizedTxn> waiting, BigDecimal running,
                                          Map<String, BigDecimal> balanceByMessage) {
        OffsetDateTime minute = waiting.get(0).occurredAt();
        for (int i = 0; running != null && i < waiting.size()
                && waiting.get(i).occurredAt().equals(minute); i++) {
            BigDecimal stated = stated(waiting.get(i), balanceByMessage);
            if (stated != null && apply(running, waiting.get(i)).compareTo(stated) == 0) {
                return waiting.remove(i);
            }
        }
        return waiting.remove(0);
    }

    private static BigDecimal stated(NormalizedTxn t, Map<String, BigDecimal> balanceByMessage) {
        for (String id : t.sourceMessageIds()) {
            BigDecimal b = balanceByMessage.get(id);
            if (b != null) return b;
        }
        return null;
    }

    private static BigDecimal apply(BigDecimal balance, NormalizedTxn t) {
        return t.direction() == Direction.DEBIT
                ? balance.subtract(t.amount()) : balance.add(t.amount());
    }
}
