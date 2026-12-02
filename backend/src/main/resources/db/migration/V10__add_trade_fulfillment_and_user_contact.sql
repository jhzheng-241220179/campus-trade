-- Day 30: 用户联系方式及正式交易履约确认

-- ==================================================
-- 1. 用户联系方式
-- ==================================================

ALTER TABLE users
    ADD COLUMN contact_type VARCHAR(16) NULL,
    ADD COLUMN contact_value VARCHAR(254) NULL,

    ADD CONSTRAINT chk_users_contact
        CHECK (
            (
                contact_type IS NULL
                AND contact_value IS NULL
            )
            OR
            (
                contact_type IS NOT NULL
                AND contact_value IS NOT NULL
                AND contact_type IN (
                    'QQ',
                    'WECHAT',
                    'EMAIL'
                )
                AND CHAR_LENGTH(TRIM(contact_value)) > 0
            )
        );


-- ==================================================
-- 2. 正式交易履约确认
-- ==================================================

ALTER TABLE trades
    ADD COLUMN seller_confirmed_at DATETIME(3) NULL,
    ADD COLUMN buyer_confirmed_at DATETIME(3) NULL,
    ADD COLUMN completed_at DATETIME(3) NULL,

    ADD CONSTRAINT chk_trade_seller_confirmed_at
        CHECK (
            seller_confirmed_at IS NULL
            OR seller_confirmed_at >= created_at
        ),

    ADD CONSTRAINT chk_trade_buyer_confirmed_at
        CHECK (
            buyer_confirmed_at IS NULL
            OR buyer_confirmed_at >= created_at
        ),

    ADD CONSTRAINT chk_trade_completion
        CHECK (
            (
                status <> 'COMPLETED'
                AND completed_at IS NULL
            )
            OR
            (
                status = 'COMPLETED'
                AND seller_confirmed_at IS NOT NULL
                AND buyer_confirmed_at IS NOT NULL
                AND completed_at IS NOT NULL
                AND completed_at >= seller_confirmed_at
                AND completed_at >= buyer_confirmed_at
            )
        );