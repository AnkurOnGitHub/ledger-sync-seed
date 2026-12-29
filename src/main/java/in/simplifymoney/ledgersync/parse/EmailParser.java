package in.simplifymoney.ledgersync.parse;

import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.RawMessage;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bank transaction alert emails.
 *
 * The time comes from the Date line inside the email, not from received_at: an
 * email can arrive days late. Some Date lines are in UTC, so every time is
 * converted to IST.
 */
public final class EmailParser implements MessageParser {

    /** Exact addresses only, so a look-alike sender is never trusted. */
    private static final Set<String> SENDERS =
            Set.of("alerts@hdfcbank.net", "alerts@icicibank.com");

    private static final Pattern DATE = Pattern.compile("(?m)^Date: (?<when>.+)$");

    private static final Pattern BODY = Pattern.compile(
            "account ending (?<acct>\\d{4}) has been (?<dir>debited|credited) with ");

    private static final Pattern MERCHANT =
            Pattern.compile("(?m)^Merchant / Remarks: (?<merchant>.+)$");

    @Override
    public boolean supports(RawMessage m) {
        return "email".equals(m.channel()) && SENDERS.contains(m.sender());
    }

    @Override
    public Optional<ParsedTxn> parse(RawMessage m) {
        Matcher date = DATE.matcher(m.body());
        Matcher body = BODY.matcher(m.body());
        if (!date.find() || !body.find()) return Optional.empty();

        OffsetDateTime at = toIst(date.group("when"));
        BigDecimal amount = Amounts.first(m.body().substring(body.end()));
        if (at == null || amount == null) return Optional.empty();

        Matcher merchant = MERCHANT.matcher(m.body());
        String name = merchant.find() ? merchant.group("merchant").trim() : "";
        Direction direction = "debited".equals(body.group("dir"))
                ? Direction.DEBIT : Direction.CREDIT;

        return Optional.of(new ParsedTxn(body.group("acct"), at, direction, amount,
                name, null, m.messageId()));
    }

    private static OffsetDateTime toIst(String when) {
        try {
            return OffsetDateTime.parse(when.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
                    .withOffsetSameInstant(Dates.IST);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
