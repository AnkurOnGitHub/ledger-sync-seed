package in.simplifymoney.ledgersync;

import static org.junit.jupiter.api.Assertions.assertEquals;

import in.simplifymoney.ledgersync.parse.Amounts;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class WholeRupeeAmountTest {

    @Test
    void wholeRupeeAmountIsNotReplacedByTheBalance() {
        String sms = "Rs.5 debited from a/c **4821 on 04-07-26 at 07:19 "
                + "to UPI/WATER CAN. Avl Bal: Rs.92,213.10. Not you? Call 18002586161";

        assertEquals(new BigDecimal("5.00"), Amounts.first(sms));
        assertEquals(new BigDecimal("92213.10"), Amounts.statedBalance(sms));
    }
}