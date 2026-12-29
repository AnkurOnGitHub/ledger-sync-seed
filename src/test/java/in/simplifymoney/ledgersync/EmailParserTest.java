package in.simplifymoney.ledgersync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import in.simplifymoney.ledgersync.model.RawMessage;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import in.simplifymoney.ledgersync.parse.Parsers;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class EmailParserTest {

    private RawMessage email(String sender, String date, String amount) {
        return new RawMessage("m-1", "email", sender,
                OffsetDateTime.parse("2026-07-30T10:00:00+05:30"), "dev-1",
                "Date: " + date + "\nSubject: Transaction alert on your account\n\n"
                        + "Dear Customer,\n\nYour account ending 4821 has been debited with "
                        + amount + ".\nMerchant / Remarks: UBER INDIA\n"
                        + "Transaction reference: 4190129089\n");
    }

    @Test
    void utcTimeIsConvertedToIst() {
        ParsedTxn t = new Parsers().parse(email("alerts@hdfcbank.net",
                "Sat, 18 Jul 2026 18:50:00 +0000", "INR 412.67")).orElseThrow();

        assertEquals(OffsetDateTime.parse("2026-07-19T00:20:00+05:30"), t.occurredAt());
        assertEquals(new BigDecimal("412.67"), t.amount());
        assertEquals("UBER INDIA", t.merchant());
    }

    @Test
    void readsAWholeRupeeAmount() {
        ParsedTxn t = new Parsers().parse(email("alerts@hdfcbank.net",
                "Wed, 01 Jul 2026 09:02:00 +0530", "Rs.2,750")).orElseThrow();
        assertEquals(new BigDecimal("2750.00"), t.amount());
    }

    @Test
    void aLookAlikeSenderIsIgnored() {
        assertTrue(new Parsers().parse(email("alerts@hdfcbank.net.co",
                "Wed, 01 Jul 2026 09:02:00 +0530", "INR 412.67")).isEmpty());
    }
}
