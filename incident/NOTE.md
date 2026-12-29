# Incident Note
## 1. Whole-Rupee Amount Parsing Issue
The issue was that some transactions were being recorded with the available account balance instead of the actual transaction amount. For example, a rupees 5 water can payment was recorded as rupee 92,213.10. After investigating, I found that the problem was in the **Amounts.java** file. The AMOUNT pattern was expecting amounts with two decimal places, so it was not properly recognizing whole-rupee amounts without paise.
I found the issue by testing the parser with the customer's water can SMS. It returned ₹92,213.10 instead of the actual transaction amount of ₹5.00. The issue affected 28 messages containing 19 transactions across accounts ending in 4821 and 9075. Messages with whole-rupee transaction amounts were at risk because the parser could pick up the available balance instead.
To prevent this from happening again, I added a new test case for transaction amounts without paise. The existing tests did not catch this issue because all their transaction examples contained decimal values, such as rupees 2,499.50 and rupees 333.33. There was no test for a whole-rupee amount like rupees 5.00, which is why the bug went unnoticed.


## 2. ICICI SMS Parser – Second Format

While working on the ICICI SMS parser, I found that the application was reading only one format of ICICI transaction messages. The bank was sending another format in which the transaction details were written differently. Because the parser did not support this format, some messages were not being processed.

The issue was in **IciciSmsParser.java**. The existing code was handling messages containing words like "debited" and "credited", but it was not recognizing the shorter format where the bank uses "Dr" for debit and "Cr" for credit. I added a new pattern to recognize this format and extract the account number, transaction direction, date, time and merchant details.

Before changing the code, I created test cases for the new format. I tested a debit transaction of Rs. 45.50 and a credit transaction of Rs. 4,200. I also added a test to make sure that loan advertisement messages are ignored and are not treated as transactions.

After implementing the changes, All messages successfully read. This means the parser was able to read those messages that were not being processed early.

## 3. Email Parser

While working on the emails, I found that all the bank emails were being dropped because the email parser was not written. Because of this, some transactions were missing. For example, the Netflix payment of Rs. 649 came only by email.

The changes are in **EmailParser.java**. I added the code to read the account number, transaction direction, amount, date, time and merchant from the email. Only emails from the two bank addresses are accepted. The time is taken from the Date line inside the email, because an email can arrive some days late. One email had its time in UTC, so every email time is converted to Indian time.

I added test cases for the UTC time, for a whole-rupee amount and for a fake sender address. All of them passed.

## 4. Duplicate Messages

After reading all the formats, the number of transactions was too high because the same transaction was coming more than one time. It can come as an SMS, as an email, and again when the phone uploads old messages with a new message id.

This is handled in **LedgerBuilder.java**. Messages with the same account, minute, direction and amount are joined into one transaction, and all their message ids are kept. If the balance after the payment is different, they are kept as two separate transactions, because a user can make two same payments in one minute.

After this change, the count came down to 256 transactions.

## 5. Categories and Summary

Earlier, every debit was counted as spending and every credit was counted as income. Now each transaction gets only one category. A UPI debit of Rs. 100 or less is MICRO. A transfer needs both sides, one debit and one credit, between two accounts of the same user.

For example, Rs. 12,000 sent to PARAG KAPOOR also came into account 9075, so it is a transfer. Rs. 12,000 sent to RAHUL SHARMA did not come into any account of the user, so it is spending.

The summary in **Reports.java** now adds each category separately. All the totals of account 9075 are matching with the expected totals file. For account 4821, only the spend is different, and the reason is explained in point 7.

## 6. SQL Store and Database Setup

While running the application with the database, I found that the setup was failing. The issue was in **V1__initial.sql**, where the IDENTITY type is not accepted by the H2 version used in the project. This was fixed first.

After that, each message is saved only once by its message id, and the ledger is built again from all the saved messages. I ran the same corpus two times and both times the result was 256 transactions, so running it again does not change anything.

## 7. Reconciliation

Most bank SMS contain the balance after the transaction. **Reconciler.java** uses this to check our ledger. The last balance, plus or minus our transactions, should be equal to the next balance.

It found one difference. The balance of account 4821 is Rs. 7,500 lower than our transactions explain, between 11:53 and 17:06 on 29 July 2026. There is no message for this, so I have reported it in reconciliation.json and did not add any transaction. This is why the ledger has 256 transactions and the totals file expects 257.

## 8. MongoDB, Backfill and Consistency Checker

The ledger is moved from SQL to MongoDB using the backfill command. The first run read 271 rows, wrote 266 transactions and skipped 5 repeated rows. The second run wrote 0, because everything was already there.

The check command compares SQL and MongoDB. To test it, I changed one amount in MongoDB from Rs. 412.67 to Rs. 999.00. The checker found that transaction and showed both amounts. After running backfill again, only that transaction was corrected and the check showed 0 differences.

I also measured the three queries with 100,000 transactions. The month query examined 2,976 documents and returned 2,976. The totals query and the message id query examined 1 and returned 1.

## 9. Docker

The full application can be started with one command, docker compose up --build. It starts MongoDB, reads the corpus, creates the three files, runs the backfill and then runs the check. I ran it and the check showed 0 differences.
