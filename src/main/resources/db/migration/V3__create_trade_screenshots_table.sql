CREATE TABLE trade_screenshots (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    trade_id UUID NOT NULL,
    category VARCHAR(16) NOT NULL,
    timeframe VARCHAR(8) NOT NULL,
    storage_path VARCHAR(512) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    content_type VARCHAR(32) NOT NULL,
    file_size BIGINT NOT NULL,
    image_width INTEGER,
    image_height INTEGER,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_trade_screenshots_storage_path UNIQUE (storage_path),
    CONSTRAINT fk_trade_screenshots_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_trade_screenshots_trade FOREIGN KEY (trade_id) REFERENCES trades (id) ON DELETE CASCADE,
    CONSTRAINT chk_trade_screenshots_category CHECK (
        category IN ('ENTRY', 'EXIT')
    ),
    CONSTRAINT chk_trade_screenshots_timeframe CHECK (
        timeframe IN ('1m', '3m', '5m', '15m', '30m', '1H', '4H', '1D')
    ),
    CONSTRAINT chk_trade_screenshots_content_type CHECK (
        content_type IN ('image/png', 'image/jpeg')
    ),
    CONSTRAINT chk_trade_screenshots_file_size CHECK (
        file_size > 0 AND file_size <= 10485760
    ),
    CONSTRAINT chk_trade_screenshots_image_width CHECK (
        image_width IS NULL OR image_width > 0
    ),
    CONSTRAINT chk_trade_screenshots_image_height CHECK (
        image_height IS NULL OR image_height > 0
    )
);

CREATE INDEX idx_trade_screenshots_trade_category_tf
    ON trade_screenshots (trade_id, category, timeframe, created_at);
CREATE INDEX idx_trade_screenshots_user_trade
    ON trade_screenshots (user_id, trade_id);
