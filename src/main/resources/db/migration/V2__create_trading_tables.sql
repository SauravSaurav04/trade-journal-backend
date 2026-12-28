CREATE TABLE trading_accounts (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    name VARCHAR(100) NOT NULL,
    broker VARCHAR(100),
    account_type VARCHAR(32) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
    initial_balance NUMERIC(19,4) NOT NULL DEFAULT 0,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_trading_accounts_id_user UNIQUE (id, user_id),
    CONSTRAINT fk_trading_accounts_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT chk_trading_accounts_account_type CHECK (
        account_type IN ('LIVE', 'PAPER', 'FUNDED', 'BACKTEST')
    ),
    CONSTRAINT chk_trading_accounts_currency CHECK (
        CHAR_LENGTH(currency) = 3 AND currency = UPPER(currency)
    ),
    CONSTRAINT chk_trading_accounts_initial_balance_non_negative CHECK (initial_balance >= 0)
);

CREATE INDEX idx_trading_accounts_user_archived
    ON trading_accounts (user_id, archived);

CREATE TABLE strategies (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    name VARCHAR(100) NOT NULL,
    description TEXT,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_strategies_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT uk_strategies_user_name UNIQUE (user_id, name)
);

CREATE TABLE trades (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    account_id UUID NOT NULL,
    strategy_id UUID,
    symbol VARCHAR(32) NOT NULL,
    asset_class VARCHAR(32) NOT NULL,
    direction VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL,
    entry_price NUMERIC(19,8) NOT NULL,
    exit_price NUMERIC(19,8),
    quantity NUMERIC(19,8) NOT NULL,
    contract_multiplier NUMERIC(19,8) NOT NULL,
    quote_currency VARCHAR(3) NOT NULL,
    -- Conversion rate from quote_currency into the trading account's currency.
    -- Same-currency trades (quote_currency = trading_accounts.currency) must use 1.
    pnl_conversion_rate NUMERIC(19,8) NOT NULL,
    stop_loss NUMERIC(19,8),
    take_profit NUMERIC(19,8),
    fees NUMERIC(19,4) NOT NULL DEFAULT 0,
    gross_pnl NUMERIC(19,4),
    net_pnl NUMERIC(19,4),
    initial_risk_amount NUMERIC(19,4),
    r_multiple NUMERIC(10,4),
    opened_at TIMESTAMP WITH TIME ZONE NOT NULL,
    closed_at TIMESTAMP WITH TIME ZONE,
    notes TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_trades_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    -- Enforce account ownership at database level and prevent deleting accounts with historical trades.
    -- Accounts should be archived (archived = TRUE) instead of deleted.
    -- Note: because ON DELETE RESTRICT is enforced immediately, removing a user with historical trades
    -- requires deleting those trades explicitly before deleting the user row.
    CONSTRAINT fk_trades_account_owner FOREIGN KEY (account_id, user_id)
        REFERENCES trading_accounts (id, user_id) ON DELETE RESTRICT,
    -- Keep single-column ON DELETE SET NULL for cross-version PostgreSQL and H2 safety:
    -- composite ON DELETE SET NULL without a column list would attempt to null user_id (NOT NULL),
    -- and PostgreSQL 15+ ON DELETE SET NULL (strategy_id) is not portable to PostgreSQL <= 14 or H2.
    -- Required future service-layer rule: validate strategy.user_id == trade.user_id whenever strategy_id is set.
    CONSTRAINT fk_trades_strategy FOREIGN KEY (strategy_id)
        REFERENCES strategies (id) ON DELETE SET NULL,
    CONSTRAINT chk_trades_asset_class CHECK (
        asset_class IN ('STOCK', 'OPTIONS', 'FOREX', 'CRYPTO', 'FUTURES', 'OTHER')
    ),
    CONSTRAINT chk_trades_direction CHECK (direction IN ('LONG', 'SHORT')),
    CONSTRAINT chk_trades_status CHECK (status IN ('OPEN', 'CLOSED')),
    CONSTRAINT chk_trades_quote_currency CHECK (
        CHAR_LENGTH(quote_currency) = 3 AND quote_currency = UPPER(quote_currency)
    ),
    CONSTRAINT chk_trades_entry_price_positive CHECK (entry_price > 0),
    CONSTRAINT chk_trades_exit_price_positive CHECK (exit_price IS NULL OR exit_price > 0),
    CONSTRAINT chk_trades_stop_loss_positive CHECK (stop_loss IS NULL OR stop_loss > 0),
    CONSTRAINT chk_trades_take_profit_positive CHECK (take_profit IS NULL OR take_profit > 0),
    CONSTRAINT chk_trades_quantity_positive CHECK (quantity > 0),
    CONSTRAINT chk_trades_contract_multiplier_positive CHECK (contract_multiplier > 0),
    CONSTRAINT chk_trades_pnl_conversion_rate_positive CHECK (pnl_conversion_rate > 0),
    CONSTRAINT chk_trades_fees_non_negative CHECK (fees >= 0),
    CONSTRAINT chk_trades_initial_risk_non_negative CHECK (
        initial_risk_amount IS NULL OR initial_risk_amount >= 0
    ),
    CONSTRAINT chk_trades_closed_at_gte_opened_at CHECK (
        closed_at IS NULL OR closed_at >= opened_at
    ),
    CONSTRAINT chk_trades_status_lifecycle CHECK (
        (
            status = 'OPEN'
            AND exit_price IS NULL
            AND closed_at IS NULL
            AND gross_pnl IS NULL
            AND net_pnl IS NULL
        )
        OR
        (
            status = 'CLOSED'
            AND exit_price IS NOT NULL
            AND closed_at IS NOT NULL
            AND gross_pnl IS NOT NULL
            AND net_pnl IS NOT NULL
        )
    )
);

CREATE INDEX idx_trades_user_status_closed_at
    ON trades (user_id, status, closed_at);
CREATE INDEX idx_trades_user_account_closed_at
    ON trades (user_id, account_id, closed_at);
CREATE INDEX idx_trades_user_opened_at
    ON trades (user_id, opened_at);
CREATE INDEX idx_trades_strategy_id
    ON trades (strategy_id);
