-- =============================================================================
-- 07_slow_queries.sql — Deliberate Slow Query Baselines
-- PostgreSQL Database Performance & Monitoring System
-- =============================================================================
-- PURPOSE:
-- These queries are intentionally unoptimized to create measurable baselines
-- BEFORE index optimization. They are used by QueryBenchmark.java to capture
-- "before" metrics that demonstrate real sequential scan costs.
--
-- HOW TO USE:
-- 1. Run QueryBenchmark before creating optimization indexes
-- 2. Capture EXPLAIN ANALYZE output saved to benchmarks/before/
-- 3. Then run 08_optimization.sql to apply fixes
-- 4. Run QueryBenchmark again → benchmarks/after/
-- 5. Compare results in benchmarks/comparison.md
--
-- To force sequential scans for demonstration even when indexes exist:
--   SET enable_indexscan = OFF;
--   SET enable_bitmapscan = OFF;
--   -- Run query
--   SET enable_indexscan = ON;
--   SET enable_bitmapscan = ON;
-- =============================================================================

-- =============================================================================
-- Slow Query 1 — Customer order lookup WITHOUT appropriate index
-- =============================================================================
-- Without idx_orders_customer_id, this performs a full sequential scan
-- on the orders table (500K+ rows) to find a single customer's orders.
-- =============================================================================

EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
SELECT
    o.order_id,
    o.order_date,
    o.order_status,
    o.total_amount
FROM orders o
WHERE o.customer_id = 10500
ORDER BY o.order_date DESC;

-- =============================================================================
-- Slow Query 2 — Date range filter WITHOUT date index
-- =============================================================================
-- Large date range scan on 500K+ order rows.
-- =============================================================================

EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
SELECT
    o.order_id,
    o.customer_id,
    o.order_date,
    o.total_amount
FROM orders o
WHERE o.order_date >= '2024-01-01'
  AND o.order_date <  '2024-04-01';

-- =============================================================================
-- Slow Query 3 — Multi-column filter (customer_id AND order_date)
-- =============================================================================
-- Without a composite index on (customer_id, order_date), PostgreSQL must
-- either scan all orders for the customer (using customer_id index) and then
-- filter by date, or scan the date range and filter by customer.
-- =============================================================================

EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
SELECT
    o.order_id,
    o.order_date,
    o.order_status,
    o.total_amount
FROM orders o
WHERE o.customer_id = 5000
  AND o.order_date >= '2024-01-01';

-- =============================================================================
-- Slow Query 4 — Order items join without product index
-- =============================================================================
-- Finding all order items for a specific product requires scanning order_items
-- (1M+ rows) without idx_order_items_product_id.
-- =============================================================================

EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
SELECT
    oi.order_id,
    oi.quantity,
    oi.unit_price,
    oi.subtotal
FROM order_items oi
WHERE oi.product_id = 500;

-- =============================================================================
-- Slow Query 5 — Large aggregation (sequential scan is unavoidable here,
-- but demonstrates EXPLAIN ANALYZE interpretation for aggregations)
-- =============================================================================

EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
SELECT
    o.customer_id,
    COUNT(o.order_id)       AS order_count,
    SUM(o.total_amount)     AS total_spent
FROM orders o
GROUP BY o.customer_id
ORDER BY total_spent DESC
LIMIT 100;

-- =============================================================================
-- SEQUENTIAL SCAN FORCE (for baseline demonstration)
-- =============================================================================
-- Forces a sequential scan even if indexes exist (for controlled experiment):
/*
SET enable_indexscan  = OFF;
SET enable_bitmapscan = OFF;
SET enable_indexonlyscan = OFF;

EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM orders WHERE customer_id = 10500;

-- Reset
SET enable_indexscan  = ON;
SET enable_bitmapscan = ON;
SET enable_indexonlyscan = ON;
*/
