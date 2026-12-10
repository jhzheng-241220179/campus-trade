-- CampusTrade V1: 基础用户表与商品表

CREATE TABLE users (
    id BIGINT NOT NULL AUTO_INCREMENT,

    school_id VARCHAR(32) NOT NULL,

    nickname VARCHAR(64) NOT NULL,

    role VARCHAR(20) NOT NULL DEFAULT 'USER',

    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    created_at DATETIME NOT NULL
        DEFAULT CURRENT_TIMESTAMP,

    updated_at DATETIME NOT NULL
        DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP,

    PRIMARY KEY (id),

    UNIQUE KEY school_id (school_id)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;


CREATE TABLE products (
    id BIGINT NOT NULL AUTO_INCREMENT,

    seller_id BIGINT NOT NULL,

    title VARCHAR(100) NOT NULL,

    price DECIMAL(10, 2) NOT NULL,

    category VARCHAR(50) NOT NULL,

    description TEXT,

    condition_level VARCHAR(20) NOT NULL,

    contact VARCHAR(100) DEFAULT NULL,

    status VARCHAR(30) NOT NULL DEFAULT 'DRAFT',

    version INT NOT NULL DEFAULT 0,

    created_at DATETIME NOT NULL
        DEFAULT CURRENT_TIMESTAMP,

    updated_at DATETIME NOT NULL
        DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP,

    PRIMARY KEY (id),

    KEY idx_products_status_created (
        status,
        created_at
    ),

    KEY idx_products_seller (
        seller_id
    ),

    CONSTRAINT fk_product_seller
        FOREIGN KEY (seller_id)
        REFERENCES users(id),

    CONSTRAINT chk_product_price
        CHECK (price > 0)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;