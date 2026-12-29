package in.simplifymoney.ledgersync.parse;

import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.RawMessage;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ICICI Bank SMS.
 *
 * shape. There is at least one other ICICI format in the corpus that falls
 * straight through and is lost. Finish this.
 */
public final class IciciSmsParser implements MessageParser {

    public static final String SENDER = "VM-ICICIB-T";

    private static final Pattern V1 = Pattern.compile(
            "Acct XX(?<acct>\\d{4}) is (?<dir>debited|credited) with .*? "
                    + "on (?<when>\\d{2}/\\d{2}/\\d{4} \\d{2}:\\d{2})\\. "
                    + "Info: (?<merchant>[^.]+)\\.");

    private static final Pattern V2 = Pattern.compile(
            "Acct XX(?<acct>\\d{4}) (?<dir>Dr|Cr) .*? "
                    + "on (?<when>\\d{2}-\\w{3}-\\d{4} \\d{2}:\\d{2}); "
                    + "(?<merchant>.+?) ref no");

    @Override
    public boolean supports(RawMessage m) {
        return "sms".equals(m.channel()) && SENDER.equals(m.sender());
    }

    @Override
    public Optional<ParsedTxn> parse(RawMessage m) {
        Matcher v1 = V1.matcher(m.body());
        if (v1.find()) {
            return build(m, v1, "debited".equals(v1.group("dir")));
        }

        Matcher v2 = V2.matcher(m.body());
        if (v2.find()) {
            return build(m, v2, "Dr".equals(v2.group("dir")));
        }

        return Optional.empty();
    }

    private Optional<ParsedTxn> build(RawMessage m, Matcher found, boolean isDebit) {
        BigDecimal amount = Amounts.first(m.body());
        OffsetDateTime at = Dates.ist(found.group("when"));
        if (amount == null || at == null) return Optional.empty();

        Direction direction = isDebit ? Direction.DEBIT : Direction.CREDIT;
        return Optional.of(new ParsedTxn(found.group("acct"), at, direction, amount,
                found.group("merchant").trim(), Amounts.statedBalance(m.body()),
                m.messageId()));
    }
}
