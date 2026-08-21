-- =============================================================================
-- 02_constraints.sql — Constraint Verification & Data Integrity Tests
-- PostgreSQL Database Performance & Monitoring System
-- =============================================================================
-- Most constraints are defined inline in 01_schema.sql (co-located with tables).
-- This file documents and TESTS all constraints by:
--   1. Attempting invalid operations (which MUST fail)
--   2. Verifying that valid operations succeed
--
-- Run this file to validate that all constraints are correctly installed.
-- Expected: all invalid operations below should raise constraint violations.
-- =============================================================================

-- =============================================================================
-- SECTION 1: DOCUMENT ALL ACTIVE CONSTRAINTS
-- =============================================================================

-- Query all check constraints in the public schema
SELECT
    tc.table_name,
    tc.constraint_name,
    tc.constraint_type,
    cc.check_clause
FROM information_schema.table_constraints tc
LEFT JOIN information_schema.check_constraints cc
    ON tc.constraint_name = cc.constraint_name
WHERE tc.table_schema = 'public'
  AND tc.constraint_type IN ('CHECK', 'UNIQUE', 'PRIMARY KEY', 'FOREIGN KEY')
ORDER BY tc.table_name, tc.constraint_type, tc.constraint_name;

-- =============================================================================
-- SECTION 2: CONSTRAINT VIOLATION TESTS (Data Integrity Tests)
-- =============================================================================
-- Each test uses a transaction that is deliberately ROLLED BACK after the
-- expected failure is caught. In a psql session you can run each block
-- individually. In CI/testing, the Java test suite covers these.
-- =============================================================================

-- ─── Test 1: Duplicate Email (UNIQUE constraint) ───────────────────────────
-- Expected: ERROR: duplicate key value violates unique constraint "uq_customers_email"
/*
BEGIN;
    INSERT INTO customers (first_name, last_name, email, status)
    VALUES ('Test', 'User', 'test@example.com', 'active');

    -- Second insert with same email should FAIL:
    INSERT INTO customers (first_name, last_name, email, status)
    VALUES ('Another', 'User', 'test@example.com', 'active');
    -- ↑ This line should raise: ERROR 23505 unique_violation
ROLLBACK;
*/

-- ─── Test 2: Invalid Customer Status (CHECK constraint) ───────────────────
-- Expected: ERROR: new row for relation "customers" violates check constraint "chk_customers_status"
/*
BEGIN;
    INSERT INTO customers (first_name, last_name, email, status)
    VALUES ('Bad', 'Status', 'badstatus@example.com', 'UNKNOWN_STATUS');
    -- ↑ Should fail: status must be in ('active','inactive','suspended','deleted')
ROLLBACK;
*/

-- ─── Test 3: Negative Product Price (CHECK constraint) ─────────────────────
-- Expected: ERROR: new row for relation "products" violates check constraint "chk_products_price"
/*
BEGIN;
    INSERT INTO products (category_id, product_name, sku, price, stock_quantity, status)
    VALUES (1, 'Negative Price Product', 'TEST-NEG-001', -9.99, 100, 'active');
    -- ↑ Should fail: price >= 0
ROLLBACK;
*/

-- ─── Test 4: Zero Quantity Order Item (CHECK constraint) ───────────────────
-- Expected: ERROR: new row for relation "order_items" violates check constraint "chk_order_items_quantity"
/*
BEGIN;
    -- Assumes order_id=1 and product_id=1 exist
    INSERT INTO order_items (order_id, product_id, quantity, unit_price, subtotal)
    VALUES (1, 1, 0, 10.00, 0.00);
    -- ↑ Should fail: quantity > 0
ROLLBACK;
*/

-- ─── Test 5: Invalid Foreign Key — Order for Non-existent Customer ─────────
-- Expected: ERROR: insert or update on table "orders" violates foreign key constraint
/*
BEGIN;
    INSERT INTO orders (customer_id, order_status, total_amount)
    VALUES (999999999, 'pending', 0.00);
    -- ↑ Should fail: customer_id=999999999 does not exist in customers
ROLLBACK;
*/

-- ─── Test 6: Duplicate Transaction Reference (UNIQUE constraint) ───────────
-- Expected: ERROR: duplicate key value violates unique constraint "uq_payments_transaction_ref"
/*
BEGIN;
    -- Assumes order_id=1 exists
    INSERT INTO payments (order_id, payment_method, payment_status, amount, transaction_reference)
    VALUES (1, 'credit_card', 'completed', 100.00, 'TXN-DUPLICATE-001');

    INSERT INTO payments (order_id, payment_method, payment_status, amount, transaction_reference)
    VALUES (1, 'credit_card', 'completed', 100.00, 'TXN-DUPLICATE-001');
    -- ↑ Should fail: transaction_reference must be unique
ROLLBACK;
*/

-- ─── Test 7: Invalid Payment Method (CHECK constraint) ─────────────────────
-- Expected: ERROR: check constraint "chk_payments_method" violated
/*
BEGIN;
    INSERT INTO payments (order_id, payment_method, payment_status, amount)
    VALUES (1, 'cash_in_hand', 'completed', 50.00);
    -- ↑ Should fail: payment_method not in allowed list
ROLLBACK;
*/

-- ─── Test 8: Cascade Delete — Delete order removes order_items ─────────────
-- ON DELETE CASCADE on order_items means deleting an order removes its items.
-- This is correct behavior — order_items without an order are meaningless.
/*
BEGIN;
    -- Check items exist before delete
    SELECT COUNT(*) FROM order_items WHERE order_id = 1;
    -- Delete the parent order
    DELETE FROM orders WHERE order_id = 1;
    -- Verify items were cascaded away
    SELECT COUNT(*) FROM order_items WHERE order_id = 1;
    -- Should return 0
ROLLBACK;
*/

-- ─── Test 9: RESTRICT Delete — Cannot delete a category with products ───────
-- ON DELETE RESTRICT prevents deleting a category if products reference it.
/*
BEGIN;
    DELETE FROM categories WHERE category_id = 1;
    -- ↑ Should fail if any products reference category_id=1:
    -- ERROR: update or delete on table "categories" violates foreign key constraint
ROLLBACK;
*/

-- =============================================================================
-- SECTION 3: VALID OPERATIONS (Positive Tests)
-- =============================================================================

-- These demonstrate that correctly formed data IS accepted.
-- Run with psql after data generation to spot-check constraint logic.

-- Valid customer insert
/*
BEGIN;
    INSERT INTO customers (first_name, last_name, email, status)
    VALUES ('Valid', 'Customer', 'valid_unique_' || extract(epoch from now())::bigint || '@test.com', 'active')
    RETURNING customer_id, email, status;
ROLLBACK;
*/

-- Valid product with non-negative price
/*
BEGIN;
    INSERT INTO products (category_id, product_name, sku, price, stock_quantity, status)
    VALUES (1, 'Valid Product', 'VALID-SKU-' || extract(epoch from now())::bigint, 29.99, 100, 'active')
    RETURNING product_id, sku, price;
ROLLBACK;
*/
