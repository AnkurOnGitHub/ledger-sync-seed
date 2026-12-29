package in.simplifymoney.ledgersync;

import static org.junit.jupiter.api.Assertions.assertEquals;

import in.simplifymoney.ledgersync.ingest.LedgerBuilder;
import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class LedgerBuilderTest {

    private static ParsedTxn txn(String id, String account, String time, Direction direction,
                                 String amount, String merchant, String balance) {
        return new ParsedTxn(account, OffsetDateTime.parse("2026-07-21T" + time + ":00+05:30"),
                direction, new BigDecimal(amount), merchant,
                balance == null ? null : new BigDecimal(balance), id);
    }

    @Test
    void sameSmsTwiceAndItsEmailAreOneTransaction() {
        List<NormalizedTxn> ledger = LedgerBuilder.build(List.of(
                txn("m-3", "4821", "10:00", Direction.DEBIT, "500.00", "DMART", null),
                txn("m-2", "4821", "10:00", Direction.DEBIT, "500.00", "DMART", "900.00"),
                txn("m-1", "4821", "10:00", Direction.DEBIT, "500.00", "DMART", "900.00")));

        assertEquals(1, ledger.size());
        assertEquals(List.of("m-1", "m-2", "m-3"), ledger.get(0).sourceMessageIds());
    }

    @Test
    void twoTeasInTheSameMinuteAreTwoTransactions() {
        assertEquals(2, LedgerBuilder.build(List.of(
                txn("m-1", "4821", "10:00", Direction.DEBIT, "10.00", "UPI/TEA", "990.00"),
                txn("m-2", "4821", "10:00", Direction.DEBIT, "10.00", "UPI/TEA", "980.00")))
                .size());
    }

    @Test
    void onlyAMatchedPairIsATransfer() {
        List<NormalizedTxn> ledger = LedgerBuilder.build(List.of(
                txn("m-1", "4821", "13:14", Direction.DEBIT, "12000.00", "IMPS/ME", "50.00"),
                txn("m-2", "9075", "13:16", Direction.CREDIT, "12000.00", "IMPS/ME", "60.00"),
                txn("m-3", "4821", "18:40", Direction.DEBIT, "12000.00", "IMPS/FRIEND", "10.00")));

        assertEquals(List.of(Category.TRANSFER, Category.TRANSFER, Category.SPEND),
                ledger.stream().map(NormalizedTxn::category).toList());
    }

    @Test
    void microIsAUpiDebitOfHundredOrLess() {
        List<NormalizedTxn> ledger = LedgerBuilder.build(List.of(
                txn("m-1", "4821", "10:00", Direction.DEBIT, "100.00", "UPI/TEA", "900.00"),
                txn("m-2", "4821", "10:01", Direction.DEBIT, "100.01", "UPI/TEA", "799.99"),
                txn("m-3", "4821", "10:02", Direction.DEBIT, "50.00", "DMART", "749.99")));

        assertEquals(List.of(Category.MICRO, Category.SPEND, Category.SPEND),
                ledger.stream().map(NormalizedTxn::category).toList());
    }
}
