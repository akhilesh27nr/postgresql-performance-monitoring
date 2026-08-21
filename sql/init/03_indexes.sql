-- =============================================================================
-- 03_indexes.sql — Indexing Strategy
-- PostgreSQL Database Performance & Monitoring System
-- =============================================================================
-- INDEXING PHILOSOPHY
-- =============================================================================
-- An index is a trade-off: faster reads, slower writes, more storage.
-- Bad indexing strategies:
--   ✗ Indexing every column "just in case"
--   ✗ Indexing low-cardinality columns (e.g., status with 3 values)
--   ✗ Creating duplicate or redundant indexes
--
-- Good indexing strategy:
--   ✓ Index columns used in WHERE, JOIN ON, ORDER BY, GROUP BY
--   ✓ Index FK columns (PostgreSQL does NOT auto-index FK columns)
--   ✓ Use composite indexes for multi-column filter patterns
--   ✓ Use partial indexes for high-frequency filtered subsets
--   ✓ Measure before and after (see query_benchmark.py and benchmarks/)
--
-- WRITE OVERHEAD:
-- Each index must be updated on every INSERT, UPDATE, DELETE.
-- A table with 10 indexes incurs 10x the index maintenance cost per write.
-- For write-heavy workloads, fewer, targeted indexes outperform many indexes.
--
-- SELECTIVITY:
-- An index is most useful when it is highly selective — i.e., it returns
-- a small fraction of the total rows. A column with 3 distinct values
-- (e.g., status='active'/'inactive'/'suspended') has low selectivity.
-- PostgreSQL will often choose a sequential scan over such an index.
-- =============================================================================

-- =============================================================================
-- FOREIGN KEY INDEXES
-- =============================================================================
-- PostgreSQL automatically creates an index for PRIMARY KEY columns but
-- NOT for foreign key columns. Without these indexes, queries joining parent
-- and child tables will perform sequential scans on the child table.

-- customers referenced by orders (most critical FK — orders is the largest table)
CREATE INDEX IF NOT EXISTS idx_orders_customer_id
    ON orders(customer_id);
-- Selectivity: high (500K orders / 50K customers ≈ 10 orders per customer)
-- Supports: ORDER BY c JOIN orders o ON o.customer_id = c.customer_id
-- Used in: Query 1 (customer order history), Query 2 (top customers), Query 6

-- orders referenced by order_items
CREATE INDEX IF NOT EXISTS idx_order_items_order_id
    ON order_items(order_id);
-- Essential: order_items is the largest table (1M+ rows).
-- Without this, fetching items for any order requires a full table scan.

-- products referenced by order_items
CREATE INDEX IF NOT EXISTS idx_order_items_product_id
    ON order_items(product_id);
-- Supports: "which orders contain product X?" and product sales reports
-- Used in: Query 3 (best-selling products)

-- orders referenced by payments
CREATE INDEX IF NOT EXISTS idx_payments_order_id
    ON payments(order_id);
-- Supports joins from payments to orders

-- products referenced by categories
CREATE INDEX IF NOT EXISTS idx_products_category_id
    ON products(category_id);
-- Supports category-level filtering of products

-- =============================================================================
-- PERFORMANCE INDEXES (query-driven)
-- =============================================================================
-- These indexes were designed based on the actual query patterns in
-- 05_complex_queries.sql and measured using 07_slow_queries.sql.
-- Each index was validated with EXPLAIN ANALYZE before and after.

-- Date range filtering on orders (Query 4: monthly revenue, Query 7: avg order value)
CREATE INDEX IF NOT EXISTS idx_orders_order_date
    ON orders(order_date);
-- Supports: WHERE order_date >= '2024-01-01' AND order_date < '2025-01-01'
-- Also supports: ORDER BY order_date (covers sort for time-series reports)

-- Payment status filtering (Query 6: failed payments)
-- NOTE: payment_status has low cardinality (5 values) — a partial index is
-- more efficient than a full index here.
CREATE INDEX IF NOT EXISTS idx_payments_failed
    ON payments(order_id, payment_date)
    WHERE payment_status = 'failed';
-- Partial index explanation:
--   A full index on payment_status would have poor selectivity (only 5 values).
--   A partial index WHERE payment_status = 'failed' covers only the subset
--   we actually filter on, making it smaller and faster.
-- Used in: Query 6 (failed payments)

-- Customer email lookup (authentication, account lookup)
-- UNIQUE constraint already creates an index on email; no additional index needed.
-- Demonstrated here for documentation:
-- ALREADY EXISTS: uq_customers_email → implicit B-tree index on customers(email)

-- =============================================================================
-- COMPOSITE INDEXES (multi-column queries)
-- =============================================================================
-- Case Study 3 (see 08_optimization.sql): A query filters on BOTH customer_id
-- AND order_date. A composite index is more efficient than two separate indexes
-- because PostgreSQL can satisfy both filter conditions from a single index scan.
--
-- Column ordering in composite indexes:
--   1. Equality conditions first (customer_id = ?)
--   2. Range conditions last (order_date >= ?)
-- This order allows the index to use the equality condition to narrow down rows
-- before applying the range filter.

CREATE INDEX IF NOT EXISTS idx_orders_customer_date
    ON orders(customer_id, order_date);
-- Supports: WHERE customer_id = ? AND order_date >= ?
-- Also supports: WHERE customer_id = ? (prefix of composite index is usable)
-- Does NOT support: WHERE order_date >= ? alone (non-prefix — requires idx_orders_order_date)

-- Product name search (full-text would be better for production, but B-tree helps prefix searches)
CREATE INDEX IF NOT EXISTS idx_products_name
    ON products(product_name);

-- =============================================================================
-- INDEX USAGE ANALYSIS
-- =============================================================================
-- After running workloads, check which indexes are being used:
-- (also available in 09_monitoring.sql)

/*
SELECT
    schemaname,
    tablename,
    indexname,
    idx_scan        AS times_used,
    idx_tup_read    AS tuples_read,
    idx_tup_fetch   AS tuples_fetched,
    pg_size_pretty(pg_relation_size(indexrelid)) AS index_size
FROM pg_stat_user_indexes
ORDER BY idx_scan ASC;  -- Lowest usage first — candidates for removal
*/

-- UNUSED INDEXES (zero scans) consume storage and slow down writes.
-- Identify and drop them after a representative workload period.

-- =============================================================================
-- INDEX SIZE REPORT
-- =============================================================================
/*
SELECT
    tablename,
    indexname,
    pg_size_pretty(pg_relation_size(indexrelid)) AS index_size,
    idx_scan AS scans
FROM pg_stat_user_indexes
ORDER BY pg_relation_size(indexrelid) DESC;
*/
