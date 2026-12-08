-- Day 31: 交易延期、协商申请及取消记录

ALTER TABLE trades

    ADD COLUMN extended_at DATETIME(3) NULL,

    ADD COLUMN pending_request_type VARCHAR(16) NULL,

    ADD COLUMN pending_request_by BIGINT NULL,

    ADD COLUMN pending_requested_at DATETIME(3) NULL,

    ADD COLUMN pending_request_version INT NULL,

    ADD COLUMN cancelled_at DATETIME(3) NULL,

    ADD COLUMN cancellation_reason VARCHAR(32) NULL,

    ADD COLUMN cancellation_detail VARCHAR(255) NULL,


    ADD CONSTRAINT chk_trade_extended_at
        CHECK (
            extended_at IS NULL
            OR extended_at >= created_at
        ),


    ADD CONSTRAINT chk_trade_pending_request
        CHECK (
            (
                pending_request_type IS NULL
                AND pending_request_by IS NULL
                AND pending_requested_at IS NULL
                AND pending_request_version IS NULL
            )
            OR
            (
                status = 'IN_PROGRESS'

                AND pending_request_type IS NOT NULL
                AND pending_request_type IN (
                    'EXTENSION',
                    'CANCELLATION'
                )

                AND pending_request_by IS NOT NULL
                AND pending_request_by IN (
                    seller_id,
                    buyer_id
                )

                AND pending_requested_at IS NOT NULL
                AND pending_requested_at >= created_at
                AND pending_requested_at < fulfillment_deadline

                AND pending_request_version IS NOT NULL
                AND pending_request_version > 0
                AND pending_request_version <= version

                AND (
                    pending_request_type <> 'EXTENSION'
                    OR extended_at IS NULL
                )
            )
        ),


    ADD CONSTRAINT chk_trade_cancellation
        CHECK (
            (
                status <> 'CANCELLED'
                AND cancelled_at IS NULL
                AND cancellation_reason IS NULL
                AND cancellation_detail IS NULL
            )
            OR
            (
                status = 'CANCELLED'

                AND cancelled_at IS NOT NULL
                AND cancelled_at >= created_at

                AND cancellation_reason IS NOT NULL
                AND cancellation_reason IN (
                    'MUTUAL_AGREEMENT',
                    'TIMEOUT',
                    'ADMIN_CANCELLED',
                    'ADMIN_OFF_SHELF',
                    'ACCOUNT_BANNED'
                )
            )
        ),


    ADD CONSTRAINT chk_trade_cancellation_detail
        CHECK (
            cancellation_detail IS NULL
            OR CHAR_LENGTH(TRIM(cancellation_detail)) > 0
        );