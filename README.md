# ledger-sync

Reads bank SMS and emails, and turns them into a ledger the user can trust.
Built on the Simplify Money starter repository.

## Run it

You need Docker. One command starts MongoDB, reads corpus-a, writes the three
files, copies the ledger to MongoDB and checks that both stores agree:

```bash
docker compose up --build
```

The three files appear in `submission/`.

To run it on another corpus, use Java 17 or 21:

```bash
docker compose up -d mongo
./gradlew run --args="ingest path/to/corpus.jsonl"
./gradlew run --args="report submission/"
```

The ledger keeps every message it has read. To start again with an empty ledger,
delete the `data` folder and run `docker compose down -v`.

| Command | What it does |
|---|---|
| `./gradlew test` | All tests. MongoDB tests are skipped if MongoDB is not running |
| `./verify.sh` | Compile and check totals with only a JDK (`bash verify.sh` if it says permission denied) |
| `./gradlew run --args="ingest <file>"` | Read a corpus. Safe to repeat |
| `./gradlew run --args="report <dir>"` | Write the three files |
| `./gradlew run --args="trace <message-id>"` | Show which transaction a message produced |
| `./gradlew run --args="backfill"` | Copy SQL to MongoDB. Safe to repeat |
| `./gradlew run --args="check"` | Name every difference between SQL and MongoDB |
| `./gradlew run --args="measure"` | The examined and returned numbers below |

On Windows use `gradlew.bat`.

## Does it reconcile?

Not fully, and this is on purpose.

| | Expected | Produced |
|---|---|---|
| Transactions | 257 | 256 |
| 4821 spend | 87068.38 | 79568.38 |
| All other totals of 4821 | match | match |
| All totals of 9075 | match | match |

The difference is 7500.00 on account 4821. The bank balance is 7500.00 lower than
our transactions explain, between 11:53 and 17:06 on 29 July 2026. No message in
the corpus explains it. It is in `reconciliation.json`. I did not add a
transaction for it, because no message proves what it was.

The card 3310 is not checked, because its messages show a limit, not a balance.

## How it works

1. **Parse.** Each message is read alone: account, time, direction, amount, balance.
2. **Keep.** What it said is saved once per message id.
3. **Build.** The ledger is rebuilt from all saved messages. The same messages
   always give the same ledger, in any order.
4. **Report and reconcile.** Totals, and every balance the bank stated.

## Document model

MongoDB, database `ledger`.

`transactions`, one document per transaction:

```
{ _id: "<first message id>", account: "4821", month: "2026-07", occurredAt: <date>,
  direction: "DEBIT", amount: Decimal128, category: "SPEND", merchant: "...",
  messageIds: ["...", "..."] }
```

- Index `account, month, occurredAt (newest first)` serves query 1, already sorted.
- Unique index `messageIds` serves query 3. It also stops one message from
  belonging to two transactions.

`account_totals`, one document per account, serves query 2:

```
{ _id: "4821", totals: { SPEND: ..., INCOME: ..., MICRO: ..., TRANSFER: ... } }
```

### Examined and returned, at 100,000 transactions

| Query | Examined | Returned |
|---|---|---|
| 1. One account, one month | 2976 | 2976 |
| 2. Category totals of an account | 1 | 1 |
| 3. Message id to transaction | 1 | 1 |

These are `totalDocsExamined` and `nReturned` from MongoDB.

## Unfinished and known limits

- Old SQL rows are copied with the amount and category they already had. The old
  92,213.10 water can row is one of them. Its message is not in the data, so the
  right amount cannot be proved. Some small old UPI rows are still SPEND, not MICRO.
- Old rows with the same account, minute, direction, amount and merchant are merged.
  Two real payments like that would become one, because old rows have no balance.
- A transfer is found only when both halves are in the data, with the same amount
  and name, within 5 minutes. If one half is missing, it stays SPEND or INCOME.
- A transaction and its totals are saved in two steps. If the process stops between
  them, the totals are wrong until `backfill` runs again. `check` reports this.
- `backfill` does not delete extra documents. `check` names them.

See also [DECISIONS.md](DECISIONS.md) and [incident/NOTE.md](incident/NOTE.md).
