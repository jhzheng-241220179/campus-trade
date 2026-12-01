
-- Day 28: 正式交易及履约基础数据模型

CREATE TABLE trades (
    id BIGINT NOT NULL AUTO_INCREMENT,

    product_id BIGINT NOT NULL,
    round_id BIGINT NOT NULL,
    reservation_id BIGINT NOT NULL,

    seller_id BIGINT NOT NULL,
    buyer_id BIGINT NOT NULL,

    price DECIMAL(10, 2) NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'IN_PROGRESS',

    fulfillment_deadline DATETIME(3) NOT NULL,

    version INT NOT NULL DEFAULT 0,

    created_at DATETIME(3) NOT NULL
        DEFAULT CURRENT_TIMESTAMP(3),

    updated_at DATETIME(3) NOT NULL
        DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),

    active_product_id BIGINT GENERATED ALWAYS AS (
        CASE
            WHEN status = 'IN_PROGRESS'
            THEN product_id
            ELSE NULL
        END
    ) STORED,

    PRIMARY KEY (id),

    UNIQUE KEY uk_trade_active_product (
        active_product_id
    ),

    UNIQUE KEY uk_trade_round (
        round_id
    ),

    UNIQUE KEY uk_trade_reservation (
        reservation_id
    ),

    KEY idx_trade_product (
        product_id,
        created_at
    ),

    KEY idx_trade_seller (
        seller_id,
        status
    ),

    KEY idx_trade_buyer (
        buyer_id,
        status
    ),

    KEY idx_trade_fulfillment_deadline (
        status,
        fulfillment_deadline
    ),

    CONSTRAINT fk_trade_product
        FOREIGN KEY (product_id)
        REFERENCES products(id),

    CONSTRAINT fk_trade_round
        FOREIGN KEY (round_id)
        REFERENCES reservation_rounds(id),

    CONSTRAINT fk_trade_reservation
        FOREIGN KEY (reservation_id)
        REFERENCES product_reservations(id),

    CONSTRAINT fk_trade_seller
        FOREIGN KEY (seller_id)
        REFERENCES users(id),

    CONSTRAINT fk_trade_buyer
        FOREIGN KEY (buyer_id)
        REFERENCES users(id),

    CONSTRAINT chk_trade_price
        CHECK (price > 0),

    CONSTRAINT chk_trade_status
        CHECK (
            status IN (
                'IN_PROGRESS',
                'COMPLETED',
                'CANCELLED'
            )
        ),

    CONSTRAINT chk_trade_participants
        CHECK (seller_id <> buyer_id),

    CONSTRAINT chk_trade_version
        CHECK (version >= 0),

    CONSTRAINT chk_trade_deadline
        CHECK (fulfillment_deadline > created_at)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;
