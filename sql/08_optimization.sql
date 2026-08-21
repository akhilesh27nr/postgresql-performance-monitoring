-- =============================================================================
-- 08_optimization.sql — Query Optimization Case Studies
-- PostgreSQL Database Performance & Monitoring System
-- =============================================================================
-- Five optimization case studies demonstrating real PostgreSQL query tuning.
-- Each case study includes:
--   Problem description
--   Slow/baseline query
--   EXPLAIN ANALYZE (before)
--   Optimization applied
--   EXPLAIN ANALYZE (after)
--   Explanation of improvement
--   Trade-offs
-- =============================================================================

-- =============================================================================
-- CASE STUDY 1 — Missing Index on Foreign Key Column
-- =============================================================================
-- Problem:
--   Fetching all orders for a customer performs a full sequential scan of the
--   orders table (500K+ rows) because there is no index on orders.customer_id.
--   PostgreSQL must read every row to find the handful belonging to customer 10500.
--
-- Symptoms in EXPLAIN ANALYZE:
--   Seq Scan on orders  (cost=0.00..VERY_HIGH rows=... width=...)
--   Buffers: shared read=<large number>
--
-- Observation: "Seq Scan" means every row is examined.
-- =============================================================================

-- STEP 1: Baseline (run BEFORE creating the index)
-- Force sequential scan to demonstrate baseline even if index exists:
SET enable_indexscan    = OFF;
SET enable_bitmapscan   = OFF;
SET enable_indexonlyscan = OFF;

EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
SELECT
    o.order_id,
    o.order_date,
    o.order_status,
    o.total_amount
FROM orders o
WHERE o.customer_id = 10500;

-- Save this output to benchmarks/before/case1_customer_lookup.txt

-- Reset planner settings
SET enable_indexscan    = ON;
SET enable_bitmapscan   = ON;
SET enable_indexonlyscan = ON;

-- STEP 2: Apply optimization — create the missing index
CREATE INDEX IF NOT EXISTS idx_orders_customer_id
    ON orders(customer_id);
-- Note: CONCURRENTLY option available for production (no table lock):
-- CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_orders_customer_id ON orders(customer_id);

-- STEP 3: Update planner statistics
ANALYZE orders;

-- STEP 4: Optimized query (run AFTER creating the index)
EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
SELECT
    o.order_id,
    o.order_date,
    o.order_status,
    o.total_amount
FROM orders o
WHERE o.customer_id = 10500;

-- Save this output to benchmarks/after/case1_customer_lookup.txt

-- EXPECTED IMPROVEMENT:
-- Before: Seq Scan  → reads all 500K+ rows
-- After:  Index Scan or Bitmap Index Scan → reads only rows for customer 10500
-- Typical improvement: 95-99% reduction in execution time

-- WHY IT WORKS:
-- The B-tree index on customer_id creates a sorted lookup structure.
-- PostgreSQL can jump directly to customer 10500's entries in O(log N) time
-- instead of scanning all N rows linearly.

-- TRADE-OFFS:
-- + Dramatic read speedup for customer lookup queries
-- - Adds ~3-8 MB index storage (varies with data volume)
-- - Every INSERT/UPDATE/DELETE on orders must also update this index
-- - For very write-heavy workloads, evaluate whether the read benefit justifies the write cost

-- =============================================================================
-- CASE STUDY 2 — Filtering Before Joining (Query Rewrite)
-- =============================================================================
-- Problem:
--   A poorly written query joins ALL orders to ALL customers and THEN filters.
--   An improved version filters early (in a subquery or CTE) before joining.
--
-- Note: PostgreSQL's query planner often rewrites simple cases automatically,
-- but complex queries with multiple levels of nesting can benefit from
-- explicit pre-filtering.
-- =============================================================================

-- BAD: Join everything, filter after (planner may optimize, but intent is unclear)
EXPLAIN (ANALYZE, BUFFERS)
SELECT
    c.first_name,
    c.last_name,
    o.order_id,
    o.total_amount
FROM customers c
JOIN orders o
    ON o.customer_id = c.customer_id
WHERE o.order_date >= '2024-06-01'
  AND o.total_amount > 500
  AND c.status = 'active';

-- IMPROVED: Filter orders before joining (explicit intent, helps planner)
EXPLAIN (ANALYZE, BUFFERS)
SELECT
    c.first_name,
    c.last_name,
    filtered_orders.order_id,
    filtered_orders.total_amount
FROM (
    SELECT order_id, customer_id, total_amount
    FROM orders
    WHERE order_date >= '2024-06-01'
      AND total_amount > 500
) AS filtered_orders
JOIN customers c
    ON c.customer_id = filtered_orders.customer_id
WHERE c.status = 'active';

-- =============================================================================
-- CASE STUDY 3 — Composite Index for Multi-Column Predicate
-- =============================================================================
-- Problem:
--   Queries filtering on BOTH customer_id AND order_date are common.
--   A single-column index on customer_id helps find the customer's orders,
--   but still requires filtering by date in memory (extra work).
--   A composite index on (customer_id, order_date) covers BOTH conditions.
--
-- Column ordering rule:
--   1. Equality condition column FIRST  (customer_id = ?)
--   2. Range condition column SECOND    (order_date >= ?)
-- This allows PostgreSQL to use the equality condition to narrow the index
-- scan, then apply the range filter within that narrow set.
-- =============================================================================

-- Baseline with single-column index only
EXPLAIN (ANALYZE, BUFFERS)
SELECT
    o.order_id,
    o.order_date,
    o.total_amount
FROM orders o
WHERE o.customer_id = 5000
  AND o.order_date >= '2024-01-01';

-- Create composite index
CREATE INDEX IF NOT EXISTS idx_orders_customer_date
    ON orders(customer_id, order_date);

ANALYZE orders;

-- Optimized with composite index
EXPLAIN (ANALYZE, BUFFERS)
SELECT
    o.order_id,
    o.order_date,
    o.total_amount
FROM orders o
WHERE o.customer_id = 5000
  AND o.order_date >= '2024-01-01';

-- WHY (customer_id, order_date) NOT (order_date, customer_id):
-- If order_date were first, a query for customer_id alone could NOT use
-- this composite index (non-leading column problem).
-- With customer_id first, a query for ONLY customer_id can still use
-- the index (leading prefix is always usable).

-- TRADE-OFFS:
-- + Faster multi-column lookups
-- - Larger index than single-column alternative
-- - Does NOT help queries that filter only on order_date (without customer_id)
-- - idx_orders_order_date is still needed for date-only range queries

-- =============================================================================
-- CASE STUDY 4 — Sort Optimization with Index
-- =============================================================================
-- Problem:
--   ORDER BY operations on large result sets require an in-memory sort
--   (or disk-based sort if work_mem is exceeded). An index on the sort column
--   allows PostgreSQL to use an Index Scan (already sorted) — eliminating sort.
-- =============================================================================

-- Without order_date index: explicit sort step appears in EXPLAIN
EXPLAIN (ANALYZE, BUFFERS)
SELECT
    o.order_id,
    o.customer_id,
    o.order_date,
    o.total_amount
FROM orders o
ORDER BY o.order_date DESC
LIMIT 50;

-- After idx_orders_order_date exists, PostgreSQL reads in order from the index
-- (Index Scan Backward) — no Sort node appears in the plan.

-- Check if sort disappears:
EXPLAIN (ANALYZE, BUFFERS)
SELECT
    o.order_id,
    o.customer_id,
    o.order_date,
    o.total_amount
FROM orders o
ORDER BY o.order_date DESC
LIMIT 50;

-- WHY IT WORKS:
-- B-tree indexes store data in sorted order.
-- ORDER BY desc_column can use the index scan in reverse (Index Scan Backward).
-- With LIMIT, PostgreSQL stops scanning after finding N rows — very efficient.

-- =============================================================================
-- CASE STUDY 5 — Aggregation Query Analysis
-- =============================================================================
-- Problem:
--   Large aggregation (total revenue per customer) requires reading many rows.
--   Understanding the bottleneck helps determine whether an index can help.
-- =============================================================================

-- Aggregation on full orders table — unavoidably large
EXPLAIN (ANALYZE, BUFFERS)
SELECT
    o.customer_id,
    COUNT(o.order_id)       AS order_count,
    SUM(o.total_amount)     AS total_revenue
FROM orders o
WHERE o.order_status = 'delivered'
GROUP BY o.customer_id
ORDER BY total_revenue DESC
LIMIT 100;

-- Analysis:
-- Aggregations that scan large fractions of a table cannot avoid reading many rows.
-- Indexes help when the WHERE clause is highly selective (filters most rows out).
-- If 80% of orders are 'delivered', an index on order_status won't help much.
-- A partial index might help if we frequently query 'failed' orders (small subset).

-- Partial index for high-selectivity status:
CREATE INDEX IF NOT EXISTS idx_orders_failed_status
    ON orders(customer_id, order_date)
    WHERE order_status = 'cancelled';
-- Only stores cancelled orders — small index, fast for cancelled order reports.

-- ANALYZE to update statistics
ANALYZE orders;
ANALYZE order_items;
ANALYZE payments;
ANALYZE customers;
ANALYZE products;
