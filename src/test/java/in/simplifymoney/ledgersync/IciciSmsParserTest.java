package in.simplifymoney.ledgersync;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.RawMessage;
import in.simplifymoney.ledgersync.parse.IciciSmsParser;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class IciciSmsParserTest {

    private final IciciSmsParser parser = new IciciSmsParser();

    private RawMessage sms(String body) {
        return new RawMessage("m-1", "sms", "VM-ICICIB-T",
                OffsetDateTime.parse("2026-08-09T20:46:00+05:30"), "dev-1", body);
    }

    @Test
    void readsTheShortDebitFormat() {
        ParsedTxn t = parser.parse(sms("ICICI Bank Acct XX9075 Dr INR 45.50 on "
                + "09-Aug-2026 20:44; UPI/XEROX ref no 717759511856. "
                + "BalAvl Rs 55,038.31")).orElseThrow();

        assertEquals("9075", t.accountLast4());
        assertEquals(Direction.DEBIT, t.direction());
        assertEquals(new BigDecimal("45.50"), t.amount());
        assertEquals("UPI/XEROX", t.merchant());
        assertEquals(OffsetDateTime.parse("2026-08-09T20:44:00+05:30"), t.occurredAt());
        assertEquals(new BigDecimal("55038.31"), t.statedBalance());
    }

    @Test
    void readsTheShortCreditFormatWithAWholeRupeeAmount() {
        ParsedTxn t = parser.parse(sms("ICICI Bank Acct XX9075 Cr INR 4,200 on "
                + "27-Jul-2026 13:05; MYNTRA REFUND ref no 501111458099. "
                + "BalAvl Rs 52,005.13")).orElseThrow();

        assertEquals(Direction.CREDIT, t.direction());
        assertEquals(new BigDecimal("4200.00"), t.amount());
    }

    @Test
    void ignoresALoanAdvert() {
        assertTrue(parser.parse(sms("Get a pre-approved Personal Loan of upto "
                + "Rs.5,00,000 at 10.5% p.a. Click to know more. T&C apply. "
                + "-ICICI Bank")).isEmpty());
    }
}
