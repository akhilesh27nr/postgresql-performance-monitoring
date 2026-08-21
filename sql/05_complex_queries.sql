-- =============================================================================
-- 05_complex_queries.sql — DBA Reporting Queries
-- PostgreSQL Database Performance & Monitoring System
-- =============================================================================
-- Contains 10 production-style reporting queries demonstrating:
--   - Multi-table JOINs
--   - Aggregation (SUM, COUNT, AVG)
--   - Date functions
--   - LEFT JOIN for missing data
--   - CTEs (Common Table Expressions)
--   - Window functions
--   - Subqueries
--
-- SQL style:
--   - Explicit JOIN syntax (never implicit comma joins)
--   - Named aliases consistently applied
--   - No SELECT * in reporting queries
--   - Parameterizable WHERE clauses noted where applicable
-- =============================================================================

-- =============================================================================
-- Query 1 — Customer Order History
-- =============================================================================
-- Returns the complete order history for a specific customer, showing each
-- ordered product with quantity, price at time of order, and order total.
-- JOINs: customers → orders → order_items → products
-- =============================================================================

SELECT
    c.customer_id,
    c.first_name || ' ' || c.last_name   AS customer_name,
    c.email,
    o.order_id,
    o.order_date,
    o.order_status,
    p.product_name,
    p.sku,
    oi.quantity,
    oi.unit_price,
    oi.subtotal,
    o.total_amount                        AS order_total
FROM customers c
JOIN orders o
    ON o.customer_id = c.customer_id
JOIN order_items oi
    ON oi.order_id = o.order_id
JOIN products p
    ON p.product_id = oi.product_id
WHERE c.customer_id = 1                   -- Replace with target customer_id
ORDER BY o.order_date DESC, oi.order_item_id;

-- =============================================================================
-- Query 2 — Top Customers by Revenue
-- =============================================================================
-- Ranks customers by their lifetime spending.
-- Useful for VIP identification, churn risk analysis, loyalty programs.
-- Uses: GROUP BY, SUM, ORDER BY, LIMIT
-- =============================================================================

SELECT
    c.customer_id,
    c.first_name || ' ' || c.last_name   AS customer_name,
    c.email,
    c.status                              AS account_status,
    COUNT(DISTINCT o.order_id)            AS total_orders,
    SUM(o.total_amount)                   AS lifetime_revenue,
    AVG(o.total_amount)                   AS avg_order_value,
    MAX(o.order_date)                     AS last_order_date
FROM customers c
JOIN orders o
    ON o.customer_id = c.customer_id
WHERE o.order_status NOT IN ('cancelled', 'refunded')
GROUP BY
    c.customer_id,
    c.first_name,
    c.last_name,
    c.email,
    c.status
ORDER BY lifetime_revenue DESC
LIMIT 20;

-- =============================================================================
-- Query 3 — Best-Selling Products
-- =============================================================================
-- Ranks products by units sold and revenue generated.
-- Useful for inventory planning, marketing prioritization.
-- =============================================================================

SELECT
    p.product_id,
    p.product_name,
    p.sku,
    cat.category_name,
    COUNT(DISTINCT oi.order_id)           AS number_of_orders,
    SUM(oi.quantity)                      AS total_units_sold,
    SUM(oi.subtotal)                      AS total_revenue,
    AVG(oi.unit_price)                    AS avg_selling_price,
    p.stock_quantity                      AS current_stock
FROM products p
JOIN categories cat
    ON cat.category_id = p.category_id
JOIN order_items oi
    ON oi.product_id = p.product_id
JOIN orders o
    ON o.order_id = oi.order_id
WHERE o.order_status NOT IN ('cancelled', 'refunded')
GROUP BY
    p.product_id,
    p.product_name,
    p.sku,
    cat.category_name,
    p.stock_quantity
ORDER BY total_units_sold DESC
LIMIT 20;

-- =============================================================================
-- Query 4 — Monthly Revenue Report
-- =============================================================================
-- Aggregates revenue by calendar month.
-- Demonstrates PostgreSQL date_trunc() for time-series grouping.
-- Useful for: trend analysis, financial reporting, seasonality detection.
-- =============================================================================

SELECT
    date_trunc('month', o.order_date)     AS revenue_month,
    TO_CHAR(o.order_date, 'YYYY-MM')      AS month_label,
    COUNT(DISTINCT o.order_id)            AS total_orders,
    COUNT(DISTINCT o.customer_id)         AS unique_customers,
    SUM(o.total_amount)                   AS gross_revenue,
    AVG(o.total_amount)                   AS avg_order_value,
    SUM(SUM(o.total_amount)) OVER (
        ORDER BY date_trunc('month', o.order_date)
    )                                     AS cumulative_revenue
FROM orders o
WHERE o.order_status NOT IN ('cancelled', 'refunded')
  AND o.order_date >= date_trunc('year', NOW() - INTERVAL '1 year')
GROUP BY date_trunc('month', o.order_date), TO_CHAR(o.order_date, 'YYYY-MM')
ORDER BY revenue_month;

-- =============================================================================
-- Query 5 — Customers With No Orders
-- =============================================================================
-- Identifies customers who have never placed an order.
-- Useful for: re-engagement campaigns, churn analysis, data cleanup.
-- Demonstrates LEFT JOIN with IS NULL pattern.
-- Alternative: NOT EXISTS subquery — often similar performance.
-- =============================================================================

SELECT
    c.customer_id,
    c.first_name || ' ' || c.last_name   AS customer_name,
    c.email,
    c.status,
    c.created_at                          AS registered_at,
    NOW() - c.created_at                  AS account_age
FROM customers c
LEFT JOIN orders o
    ON o.customer_id = c.customer_id
WHERE o.order_id IS NULL                  -- No matching order found
  AND c.status = 'active'
ORDER BY c.created_at DESC;

-- =============================================================================
-- Query 6 — Failed Payments Analysis
-- =============================================================================
-- Lists orders where payment failed, with customer and order context.
-- Critical for: revenue recovery, payment provider debugging.
-- =============================================================================

SELECT
    c.customer_id,
    c.first_name || ' ' || c.last_name   AS customer_name,
    c.email,
    o.order_id,
    o.order_date,
    o.order_status,
    o.total_amount,
    pay.payment_id,
    pay.payment_date,
    pay.payment_method,
    pay.payment_status,
    pay.amount                            AS payment_amount,
    pay.transaction_reference
FROM payments pay
JOIN orders o
    ON o.order_id = pay.order_id
JOIN customers c
    ON c.customer_id = o.customer_id
WHERE pay.payment_status = 'failed'
ORDER BY pay.payment_date DESC;

-- =============================================================================
-- Query 7 — Average Order Value by Month
-- =============================================================================
-- Tracks how average order value changes over time.
-- Useful for pricing strategy analysis.
-- =============================================================================

SELECT
    TO_CHAR(o.order_date, 'YYYY-MM')      AS month,
    COUNT(o.order_id)                     AS order_count,
    ROUND(AVG(o.total_amount), 2)         AS avg_order_value,
    ROUND(MIN(o.total_amount), 2)         AS min_order_value,
    ROUND(MAX(o.total_amount), 2)         AS max_order_value,
    ROUND(STDDEV(o.total_amount), 2)      AS stddev_order_value
FROM orders o
WHERE o.order_status NOT IN ('cancelled', 'refunded')
GROUP BY TO_CHAR(o.order_date, 'YYYY-MM')
ORDER BY month;

-- =============================================================================
-- Query 8 — Product Inventory Risk (Low Stock)
-- =============================================================================
-- Identifies products at risk of stockout.
-- stock_quantity < 50 is the configurable threshold.
-- =============================================================================

SELECT
    p.product_id,
    p.product_name,
    p.sku,
    cat.category_name,
    p.stock_quantity,
    p.status,
    CASE
        WHEN p.stock_quantity = 0          THEN 'OUT_OF_STOCK'
        WHEN p.stock_quantity < 10         THEN 'CRITICAL'
        WHEN p.stock_quantity < 50         THEN 'LOW'
        ELSE 'OK'
    END                                   AS stock_risk_level
FROM products p
JOIN categories cat
    ON cat.category_id = p.category_id
WHERE p.stock_quantity < 50               -- Threshold: change per business needs
  AND p.status = 'active'
ORDER BY p.stock_quantity ASC, p.product_name;

-- =============================================================================
-- Query 9 — High-Value Customers (Lifetime Spending Threshold)
-- =============================================================================
-- Finds customers whose total spending exceeds a configurable threshold.
-- Used for loyalty tier classification, account management prioritization.
-- =============================================================================

SELECT
    c.customer_id,
    c.first_name || ' ' || c.last_name   AS customer_name,
    c.email,
    c.status,
    COUNT(DISTINCT o.order_id)            AS total_orders,
    SUM(o.total_amount)                   AS lifetime_spend,
    MIN(o.order_date)                     AS first_order,
    MAX(o.order_date)                     AS last_order,
    EXTRACT(DAY FROM NOW() - MIN(o.order_date))  AS customer_age_days
FROM customers c
JOIN orders o
    ON o.customer_id = c.customer_id
WHERE o.order_status NOT IN ('cancelled', 'refunded')
GROUP BY
    c.customer_id,
    c.first_name,
    c.last_name,
    c.email,
    c.status
HAVING SUM(o.total_amount) > 5000         -- Threshold: $5,000 lifetime spend
ORDER BY lifetime_spend DESC;

-- =============================================================================
-- Query 10 — Complex Analytical Query (CTE + Window Functions)
-- =============================================================================
-- Computes per-category performance metrics including:
--   - Revenue rank within category
--   - Running revenue total
--   - Product contribution percentage
--   - Customer reach per product
-- Demonstrates: CTE, multiple JOINs, aggregation, RANK(), SUM() OVER()
-- =============================================================================

WITH product_revenue AS (
    -- Step 1: Calculate total revenue and order count per product
    SELECT
        p.product_id,
        p.product_name,
        p.sku,
        p.category_id,
        COUNT(DISTINCT oi.order_id)                 AS order_count,
        COUNT(DISTINCT o.customer_id)               AS unique_customers,
        SUM(oi.quantity)                            AS total_units_sold,
        SUM(oi.subtotal)                            AS total_revenue
    FROM products p
    JOIN order_items oi
        ON oi.product_id = p.product_id
    JOIN orders o
        ON o.order_id = oi.order_id
    WHERE o.order_status NOT IN ('cancelled', 'refunded')
    GROUP BY p.product_id, p.product_name, p.sku, p.category_id
),
category_totals AS (
    -- Step 2: Aggregate revenue per category for percentage calculation
    SELECT
        category_id,
        SUM(total_revenue)  AS category_total_revenue,
        COUNT(product_id)   AS products_with_sales
    FROM product_revenue
    GROUP BY category_id
)
-- Step 3: Join everything and apply window functions
SELECT
    cat.category_name,
    pr.product_name,
    pr.sku,
    pr.total_units_sold,
    pr.unique_customers,
    pr.order_count,
    ROUND(pr.total_revenue, 2)                      AS product_revenue,
    ROUND(ct.category_total_revenue, 2)             AS category_revenue,
    ROUND(
        (pr.total_revenue / NULLIF(ct.category_total_revenue, 0)) * 100,
        1
    )                                               AS pct_of_category_revenue,

    -- RANK() within category by revenue (window function)
    RANK() OVER (
        PARTITION BY pr.category_id
        ORDER BY pr.total_revenue DESC
    )                                               AS rank_in_category,

    -- Running total within category (window function)
    ROUND(
        SUM(pr.total_revenue) OVER (
            PARTITION BY pr.category_id
            ORDER BY pr.total_revenue DESC
            ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
        ),
        2
    )                                               AS running_category_revenue

FROM product_revenue pr
JOIN category_totals ct
    ON ct.category_id = pr.category_id
JOIN categories cat
    ON cat.category_id = pr.category_id
ORDER BY
    cat.category_name,
    rank_in_category
LIMIT 100;
