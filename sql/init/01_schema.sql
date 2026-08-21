-- =============================================================================
-- 01_schema.sql — Core Database Schema
-- PostgreSQL Database Performance & Monitoring System
-- =============================================================================
-- Execution order matters. Tables are created dependency-first:
--   categories → customers → products → orders → order_items → payments
--
-- Constraints live in 02_constraints.sql (applied after schema creation).
-- Indexes live in 03_indexes.sql.
-- Seed data lives in 04_seed_data.sql.
-- =============================================================================

-- Enable pg_stat_statements for query performance analysis
-- This must be in shared_preload_libraries (see postgresql.conf)
CREATE EXTENSION IF NOT EXISTS pg_stat_statements;

-- =============================================================================
-- ROLES AND PERMISSIONS
-- Demonstrates least-privilege database security (Section 48-49)
-- =============================================================================

-- Application role: only needs to read/write business tables
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'app_user') THEN
        CREATE ROLE app_user LOGIN PASSWORD 'app_pass_change_me';
    END IF;
END
$$;

-- Monitoring role: read-only access to pg_stat_* views and business tables
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'monitoring_user') THEN
        CREATE ROLE monitoring_user LOGIN PASSWORD 'monitor_pass_change_me';
    END IF;
END
$$;

-- Backup role: needs CONNECT + SELECT on all tables for logical backup
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'backup_user') THEN
        CREATE ROLE backup_user LOGIN PASSWORD 'backup_pass_change_me';
    END IF;
END
$$;

-- Grant monitoring role access to statistics views
GRANT pg_monitor TO monitoring_user;
GRANT pg_read_all_stats TO monitoring_user;

-- =============================================================================
-- TABLE: categories
-- Lookup table for product classification.
-- Separating categories into its own table (instead of storing a string in
-- products) achieves 3NF and eliminates update anomalies: renaming a category
-- requires changing exactly one row, not potentially thousands of product rows.
-- =============================================================================
CREATE TABLE IF NOT EXISTS categories (
    category_id   SERIAL          PRIMARY KEY,
    category_name VARCHAR(100)    NOT NULL,
    description   TEXT,
    created_at    TIMESTAMPTZ     NOT NULL DEFAULT NOW(),

    -- Unique category names prevent duplicates like "Electronics" vs "electronics"
    CONSTRAINT uq_categories_name UNIQUE (category_name)
);

COMMENT ON TABLE  categories              IS 'Product category lookup table. Normalized to 3NF — category data lives here, not repeated in products.';
COMMENT ON COLUMN categories.category_id IS 'Surrogate primary key.';

-- =============================================================================
-- TABLE: customers
-- Core customer entity. Stores identity and contact information only.
-- Order history is in the orders table (not here) — avoids insert/delete
-- anomalies and repeating groups.
-- =============================================================================
CREATE TABLE IF NOT EXISTS customers (
    customer_id   SERIAL          PRIMARY KEY,
    first_name    VARCHAR(100)    NOT NULL,
    last_name     VARCHAR(100)    NOT NULL,
    email         VARCHAR(255)    NOT NULL,
    phone         VARCHAR(30),
    date_of_birth DATE,
    created_at    TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ     NOT NULL DEFAULT NOW(),

    -- Valid lifecycle statuses for a customer account
    status        VARCHAR(20)     NOT NULL DEFAULT 'active',

    CONSTRAINT uq_customers_email UNIQUE (email),
    CONSTRAINT chk_customers_status CHECK (status IN ('active', 'inactive', 'suspended', 'deleted'))
);

COMMENT ON TABLE  customers             IS 'Customer entity. One row per customer. Email must be globally unique.';
COMMENT ON COLUMN customers.status      IS 'Account lifecycle status. Soft deletes use status=deleted to preserve FK references.';
COMMENT ON COLUMN customers.updated_at IS 'Application must update this on every write. See trigger for automatic maintenance.';

-- Automatically maintain updated_at timestamp (avoids application-level bugs)
CREATE OR REPLACE FUNCTION update_updated_at_column()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = NOW();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_customers_updated_at
    BEFORE UPDATE ON customers
    FOR EACH ROW
    EXECUTE FUNCTION update_updated_at_column();

-- =============================================================================
-- TABLE: products
-- Product catalog. References categories via FK.
-- Price and inventory stored here; pricing history would require a separate
-- price_history table in a more complex design.
-- =============================================================================
CREATE TABLE IF NOT EXISTS products (
    product_id     SERIAL          PRIMARY KEY,
    category_id    INT             NOT NULL,
    product_name   VARCHAR(255)    NOT NULL,

    -- SKU (Stock Keeping Unit): unique human-readable product identifier
    sku            VARCHAR(100)    NOT NULL,
    description    TEXT,

    -- Price in the application's base currency (e.g., USD cents or decimal)
    price          NUMERIC(12, 2)  NOT NULL,

    stock_quantity INT             NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    status         VARCHAR(20)     NOT NULL DEFAULT 'active',

    CONSTRAINT uq_products_sku     UNIQUE (sku),
    CONSTRAINT fk_products_category
        FOREIGN KEY (category_id) REFERENCES categories(category_id)
        ON DELETE RESTRICT
        -- ON DELETE RESTRICT: prevents deleting a category that has products
        -- This forces explicit cleanup and avoids orphaned products
        ON UPDATE CASCADE,
    CONSTRAINT chk_products_price          CHECK (price >= 0),
    CONSTRAINT chk_products_stock          CHECK (stock_quantity >= 0),
    CONSTRAINT chk_products_status         CHECK (status IN ('active', 'inactive', 'discontinued'))
);

COMMENT ON TABLE  products                IS 'Product catalog. References categories. SKU is unique business identifier.';
COMMENT ON COLUMN products.price          IS 'Must be non-negative. Use NUMERIC(12,2) for exact decimal arithmetic (never FLOAT for money).';
COMMENT ON COLUMN products.stock_quantity IS 'Current inventory. Decremented by order transactions.';

CREATE TRIGGER trg_products_updated_at
    BEFORE UPDATE ON products
    FOR EACH ROW
    EXECUTE FUNCTION update_updated_at_column();

-- =============================================================================
-- TABLE: orders
-- One row per customer order (shopping cart checkout).
-- Does NOT contain product details — those go in order_items (normalization).
-- Denormalized design anti-pattern: storing products as columns (product1,
-- product2, product3...) violates 1NF and is demonstrated in normalization.md.
-- =============================================================================
CREATE TABLE IF NOT EXISTS orders (
    order_id         SERIAL          PRIMARY KEY,
    customer_id      INT             NOT NULL,
    order_date       TIMESTAMPTZ     NOT NULL DEFAULT NOW(),

    -- Possible lifecycle states for an order
    order_status     VARCHAR(30)     NOT NULL DEFAULT 'pending',

    -- Denormalized total for fast reporting; must stay consistent with order_items
    -- Validated by Java ValidateData tool
    total_amount     NUMERIC(14, 2)  NOT NULL DEFAULT 0,

    -- Shipping address stored as text for simplicity; a production system might
    -- reference a separate addresses table
    shipping_address TEXT,
    created_at       TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ     NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_orders_customer
        FOREIGN KEY (customer_id) REFERENCES customers(customer_id)
        ON DELETE RESTRICT
        ON UPDATE CASCADE,
    CONSTRAINT chk_orders_status CHECK (
        order_status IN ('pending', 'confirmed', 'processing', 'shipped', 'delivered', 'cancelled', 'refunded')
    ),
    CONSTRAINT chk_orders_total CHECK (total_amount >= 0)
);

COMMENT ON TABLE  orders              IS 'One row per checkout event. Line items stored in order_items (3NF).';
COMMENT ON COLUMN orders.total_amount IS 'Denormalized for fast reporting. Must equal SUM(order_items.subtotal) for this order_id.';

CREATE TRIGGER trg_orders_updated_at
    BEFORE UPDATE ON orders
    FOR EACH ROW
    EXECUTE FUNCTION update_updated_at_column();

-- =============================================================================
-- TABLE: order_items
-- WHY THIS TABLE EXISTS (Normalization):
-- Without order_items, you would need repeating columns in orders:
--   product1_id, product1_qty, product1_price, product2_id, ...
-- That violates 1NF (no repeating groups) and has severe limitations:
--   - Maximum product count is hard-coded in the schema
--   - Adding products requires ALTER TABLE (downtime)
--   - Querying "all orders containing product X" becomes impossible
--
-- order_items is the resolution table (junction/bridge table) that correctly
-- models a many-to-many relationship between orders and products.
-- Each row = one line item = one product within one order.
-- =============================================================================
CREATE TABLE IF NOT EXISTS order_items (
    order_item_id  SERIAL          PRIMARY KEY,
    order_id       INT             NOT NULL,
    product_id     INT             NOT NULL,
    quantity       INT             NOT NULL,

    -- unit_price captured at order time — products.price may change later
    -- This is intentional denormalization for historical accuracy
    unit_price     NUMERIC(12, 2)  NOT NULL,

    -- subtotal = quantity * unit_price (computed at insert for performance)
    subtotal       NUMERIC(14, 2)  NOT NULL,

    CONSTRAINT fk_order_items_order
        FOREIGN KEY (order_id) REFERENCES orders(order_id)
        ON DELETE CASCADE,
        -- ON DELETE CASCADE: deleting an order removes its items (logical)
    CONSTRAINT fk_order_items_product
        FOREIGN KEY (product_id) REFERENCES products(product_id)
        ON DELETE RESTRICT,
        -- ON DELETE RESTRICT: can't delete a product that appears in orders
    CONSTRAINT uq_order_items_order_product
        UNIQUE (order_id, product_id),
        -- One line item per product per order; to increase qty, update quantity
    CONSTRAINT chk_order_items_quantity  CHECK (quantity > 0),
    CONSTRAINT chk_order_items_price     CHECK (unit_price >= 0),
    CONSTRAINT chk_order_items_subtotal  CHECK (subtotal >= 0)
);

COMMENT ON TABLE  order_items            IS 'Line items. Resolves many-to-many between orders and products. Core of normalization.';
COMMENT ON COLUMN order_items.unit_price IS 'Price at time of order — immutable historical record. Not joined from products.price.';
COMMENT ON COLUMN order_items.subtotal   IS 'quantity * unit_price. Stored for query performance; validated by data tools.';

-- =============================================================================
-- TABLE: payments
-- One payment per order (simplification; multi-payment would need a different
-- design). Records payment method, status, and transaction reference.
-- =============================================================================
CREATE TABLE IF NOT EXISTS payments (
    payment_id            SERIAL          PRIMARY KEY,
    order_id              INT             NOT NULL,
    payment_date          TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    payment_method        VARCHAR(50)     NOT NULL,
    payment_status        VARCHAR(30)     NOT NULL DEFAULT 'pending',
    amount                NUMERIC(14, 2)  NOT NULL,

    -- External payment gateway reference (Stripe charge ID, PayPal txn ID, etc.)
    transaction_reference VARCHAR(255),

    CONSTRAINT fk_payments_order
        FOREIGN KEY (order_id) REFERENCES orders(order_id)
        ON DELETE RESTRICT,
    CONSTRAINT uq_payments_transaction_ref
        UNIQUE (transaction_reference),
    CONSTRAINT chk_payments_method CHECK (
        payment_method IN ('credit_card', 'debit_card', 'paypal', 'bank_transfer', 'crypto', 'gift_card')
    ),
    CONSTRAINT chk_payments_status CHECK (
        payment_status IN ('pending', 'completed', 'failed', 'refunded', 'chargeback')
    ),
    CONSTRAINT chk_payments_amount CHECK (amount > 0)
);

COMMENT ON TABLE  payments                      IS 'Payment records. One payment per order in this simplified design.';
COMMENT ON COLUMN payments.transaction_reference IS 'External gateway reference. Unique across all payments for idempotency.';

-- =============================================================================
-- GRANT PERMISSIONS
-- =============================================================================

-- app_user: full DML on business tables, no admin
GRANT CONNECT ON DATABASE ecommerce_db TO app_user;
GRANT USAGE ON SCHEMA public TO app_user;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO app_user;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO app_user;

-- monitoring_user: read-only on business tables + pg_stat views (via pg_monitor)
GRANT CONNECT ON DATABASE ecommerce_db TO monitoring_user;
GRANT USAGE ON SCHEMA public TO monitoring_user;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO monitoring_user;

-- backup_user: read-only on all tables for pg_dump
GRANT CONNECT ON DATABASE ecommerce_db TO backup_user;
GRANT USAGE ON SCHEMA public TO backup_user;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO backup_user;

-- Future tables automatically get the same grants
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app_user;
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT ON TABLES TO monitoring_user;
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT ON TABLES TO backup_user;
