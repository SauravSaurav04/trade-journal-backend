-- V4: Relax optional trade fields and lifecycle constraints for simplified manual trade logging.
-- Preserves account_id NOT NULL, quantity NOT NULL (> 0), status NOT NULL, trade_number uniqueness,
-- account ownership composite FK, strategy FK, asset_class, side, and all indexes/screenshots.

ALTER TABLE trades
    ALTER COLUMN entry_price DROP NOT NULL;

ALTER TABLE trades
    ALTER COLUMN opened_at DROP NOT NULL;

ALTER TABLE trades
    ALTER COLUMN fees DROP NOT NULL;

ALTER TABLE trades
    ALTER COLUMN fees DROP DEFAULT;

ALTER TABLE trades
    ALTER COLUMN swap_fee DROP NOT NULL;

ALTER TABLE trades
    ALTER COLUMN swap_fee DROP DEFAULT;

ALTER TABLE trades
    DROP CONSTRAINT chk_trades_entry_price_positive;

ALTER TABLE trades
    ADD CONSTRAINT chk_trades_entry_price_positive CHECK (
        entry_price IS NULL OR entry_price > 0
    );

ALTER TABLE trades
    DROP CONSTRAINT chk_trades_fees_non_negative;

ALTER TABLE trades
    ADD CONSTRAINT chk_trades_fees_non_negative CHECK (
        fees IS NULL OR fees >= 0
    );

ALTER TABLE trades
    DROP CONSTRAINT chk_trades_closed_at_gte_opened_at;

ALTER TABLE trades
    ADD CONSTRAINT chk_trades_closed_at_gte_opened_at CHECK (
        opened_at IS NULL OR closed_at IS NULL OR closed_at >= opened_at
    );

ALTER TABLE trades
    DROP CONSTRAINT chk_trades_status_lifecycle;

ALTER TABLE trades
    ADD CONSTRAINT chk_trades_status_lifecycle CHECK (
        (
            status = 'OPEN'
            AND exit_price IS NULL
            AND closed_at IS NULL
            AND gross_pnl IS NULL
            AND net_pnl IS NULL
            AND r_multiple IS NULL
        )
        OR
        (
            status = 'CLOSED'
        )
    );
