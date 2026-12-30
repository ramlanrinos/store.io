-- M5 (refunds, ADR-0009): a payment has one CHARGE and, because only full refunds exist, at most one REFUND.
-- The application already makes sure of that (a conditional UPDATE decides who refunds). This constraint is the
-- safety net: even a bug in the code cannot make MySQL store a second refund for the same payment.
ALTER TABLE transactions
    ADD CONSTRAINT uq_transactions_payment_type UNIQUE (payment_id, type);
