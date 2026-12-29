package in.simplifymoney.ledgersync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import in.simplifymoney.ledgersync.ingest.LedgerBuilder;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import in.simplifymoney.ledgersync.report.Reconciler;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReconcilerTest {

    private static ParsedTxn debit(String id, String time, String amount, String balance) {
        return new ParsedTxn("4821", OffsetDateTime.parse("2026-07-29T" + time + ":00+05:30"),
                Direction.DEBIT, new BigDecimal(amount), "DMART",
                balance == null ? null : new BigDecimal(balance), id);
    }

    private static List<Reconciler.Gap> check(ParsedTxn... messages) {
        List<ParsedTxn> all = List.of(messages);
        return Reconciler.check(LedgerBuilder.build(all), all);
    }

    @Test
    void aMissingDebitIsReportedOnce() {
        List<Reconciler.Gap> gaps = check(
                debit("m-1", "10:00", "100.00", "900.00"),
                debit("m-2", "11:00", "50.00", "350.00"),     // 500 left without a message
                debit("m-3", "12:00", "50.00", "300.00"));

        assertEquals(1, gaps.size());
        assertEquals(new BigDecimal("500.00"), gaps.get(0).amount());
    }

    @Test
    void anEmailWithoutABalanceIsStillCounted() {
        assertTrue(check(
                debit("m-1", "10:00", "100.00", "900.00"),
                debit("m-2", "11:00", "50.00", null),
                debit("m-3", "12:00", "50.00", "800.00")).isEmpty());
    }

    @Test
    void orderInsideOneMinuteDoesNotCreateAFalseGap() {
        assertTrue(check(
                debit("m-1", "10:00", "100.00", "900.00"),
                debit("m-2", "11:00", "30.00", "850.00"),
                debit("m-3", "11:00", "20.00", "880.00")).isEmpty());
    }
}
