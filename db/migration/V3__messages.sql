-- What each message said, once per message id. The ledger is rebuilt from this,
-- so reading the same corpus again changes nothing.
CREATE TABLE IF NOT EXISTS message (
    message_id     VARCHAR(64)    PRIMARY KEY,
    account_last4  VARCHAR(4)     NOT NULL,
    occurred_at    VARCHAR(40)    NOT NULL,
    direction      VARCHAR(6)     NOT NULL,
    amount         DECIMAL(14, 2) NOT NULL,
    merchant       VARCHAR(500)   NOT NULL,
    stated_balance DECIMAL(14, 2)
);

-- Rows built from messages carry a txn_key and it must be unique.
-- Old rows have no key (NULL). They are kept exactly as production left them.
ALTER TABLE ledger ADD COLUMN IF NOT EXISTS txn_key VARCHAR(64);
CREATE UNIQUE INDEX IF NOT EXISTS idx_ledger_txn_key ON ledger (txn_key);

-- One transaction can be uploaded many times, so leave room for its ids.
ALTER TABLE ledger ALTER COLUMN source_message_ids SET DATA TYPE VARCHAR(100000);
ALTER TABLE ledger ALTER COLUMN merchant SET DATA TYPE VARCHAR(500);
