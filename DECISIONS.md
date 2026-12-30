# Decision log

## 1. Report the missing 7,500 and do not add it

The totals file expects 257 transactions and my ledger has 256. The bank balance of account 4821 falls by an extra 7,500.00 on 29 July, but no message explains it. If I add one spend of 7,500, all the numbers match. I rejected this because I would only be guessing. I do not know the exact time, the merchant, or if it was one payment or two. It is in `reconciliation.json`.

## 2. When two messages are the same transaction

I join messages when the account, minute, direction and amount are the same. The problem is that a user can buy two teas of rupees 10 in the same minute. So I also look at the balance. If the balance after the payment is different, it is a different transaction. I rejected using the message id, because the same SMS gets a new id each time it is uploaded.

## 3. A transfer needs both sides

There were two payments of 12,000 from account 4821 on the same day. One went to PARAG KAPOOR and also came into account 9075. The other went to RAHUL SHARMA and did not come into any account of the user. So matching only the amount can pick the wrong one. I need the same amount and the same name on both sides, within 5 minutes. NEFT INWARD SELF looks like a transfer from its name, but there is no other side in the data, so it is INCOME. I did not write any person's name in the code, because the hidden corpus can have other names.

## 4. Keep every message and rebuild the ledger

The simple way was to add a unique rule on the ledger table. I rejected it because a transfer is known only when both sides have come, and an email can arrive days after the SMS. Now each message is saved once and the ledger is built again from all of them. It does more work each time, but the result does not depend on the order of the files.

## 5. Fix the old migration file

Normally an old migration should not be changed, and a new one should be added. But `V1__initial.sql` could never run on the H2 version in `build.gradle`, because the `IDENTITY` type is rejected. A new migration after it would never be reached. So I changed that one line in the old file.

## 6. MongoDB and not DynamoDB

DynamoDB was preferred. I chose MongoDB because it was quicker for me to learn in 48 hours, and it runs in Docker with one official image. One index on the list of message ids also answers the third query directly. In DynamoDB I would need extra items for this. What I give up is the store that the team prefers.

## 7. Totals in their own document

Adding up all the transactions for every totals request means reading thousands of documents. So each account has one totals document, and MongoDB reads only 1. The price is that a save now writes in two places. If it stops in the middle, the totals can be wrong. The checker reports this, and running backfill again corrects it. MongoDB transactions can also solve this, but they need a replica set, which makes the setup bigger.

## 8. Do not change the old SQL rows

The old 92,213.10 water can row is still in the SQL data. It looks like the same bug, and it is easy to change it to 5. But its original message is not in the data, so I cannot prove the amount. I copied the old rows as they are and wrote this in the README. I only join the repeated ones, so 15 old rows become 10.

## 9. The report leaves out the old rows

The old rows are from June and have no messages behind them. The totals file starts from the July balance. So the three files contain only transactions that can be traced to a message we have. The old rows are still copied to MongoDB.

# What the data made me decide

| What I saw | What I chose | With more time |
|---|---|---|
| One email had its time in UTC. 18 July 18:50 is really 19 July 00:20 in India | Convert every email time to IST | Test more time zones |
| One email arrived 9 days after the payment | Use the time inside the email, not the received time | |
| Many old SMS were uploaded again on 15 August with new ids | Join them and keep all the ids | |
| The Netflix SMS says money "will be deducted". The real debit came only by email | Ignore the SMS and count the email | Warn if the debit never comes |
| VK-ICICIB sends fake messages with a link and an amount | Trust only the exact sender names | A list of senders that can be changed without code |
| The card message shows a limit, not a balance | Do not check the card in reconciliation | Check it with the card statement |
| A failed ATM withdrawal of 3,000 came back the next day as REVERSAL | Count it as SPEND and INCOME, which matches the totals file | Link the two together |
| SMS times have no seconds | Inside the same minute, follow the balances to find the order | |

# AI disclosure

**Tool used:** Claude

**Used for:**
- Understanding the starter repository and the message data
- Discussing the design and the decisions in this file
- Writing tests
- Drafting the README.

**Done by me:**
- Set up the project and ran every step on my own computer
- Reproduced the incident with a failing test, applied the fix and ran the test again
- Checked the results: the same corpus two times, the backfill, the 100,000 transaction measurement, and changing one amount in MongoDB to test the checker
- Writing code and tests: the parsers, joining of messages, categories, reconciliation, SQL changes, MongoDB store, backfill, consistency checker and Docker files

## One case where the AI was wrong

| | Claude's first answer | Correct answer |
|---|---|---|
| How many transactions the incident affected | about 25 | 19 transactions, from 28 messages |
| How it was counted | All transactions with a whole-rupee amount in the corpus | Old code and fixed code were run on the same 522 messages and the results were compared |

The first number looked correct, but it was wrong. It also counted messages that the old code could not read at all, like emails and the second ICICI format. Those messages were lost, they were not shown with a wrong amount. Counting from the data was not enough. The old code had to be run.
