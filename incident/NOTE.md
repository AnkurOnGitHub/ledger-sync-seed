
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
