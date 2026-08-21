-- =============================================================================
-- 06_transactions.sql — Transaction and Concurrency Demonstrations
-- PostgreSQL Database Performance & Monitoring System
-- =============================================================================
-- Demonstrates:
--   1. Complete order creation transaction (ACID properties)
--   2. Explicit ROLLBACK on failure
--   3. Concurrency: SELECT ... FOR UPDATE (row-level locking)
--   4. Why row-level locking prevents lost updates
--
-- ACID Properties:
--   A — Atomicity:   All operations in a transaction succeed, or none do.
--   C — Consistency: The database moves from one valid state to another.
--   I — Isolation:   Concurrent transactions don't interfere with each other.
--   D — Durability:  Committed changes survive crashes (written to WAL).
-- =============================================================================

-- =============================================================================
-- EXAMPLE 1: Successful Order Creation Transaction
-- =============================================================================
-- This transaction simulates a customer completing checkout:
--   1. Create the order header
--   2. Insert line items
--   3. Decrease product inventory
--   4. Create a payment record
--   5. COMMIT only if ALL steps succeed
--
-- If any step fails (e.g., insufficient stock), the ENTIRE transaction rolls
-- back — no partial order, no orphaned payment, no incorrect inventory.
-- =============================================================================

BEGIN;

    -- Step 1: Create the order
    -- Using a DO block to capture the generated order_id for subsequent steps
    DO $$
    DECLARE
        v_order_id      INT;
        v_customer_id   INT := 1;       -- Replace with actual customer_id
        v_product_id_1  INT := 1;       -- First product
        v_product_id_2  INT := 2;       -- Second product
        v_qty_1         INT := 2;
        v_qty_2         INT := 1;
        v_price_1       NUMERIC(12,2);
        v_price_2       NUMERIC(12,2);
        v_subtotal_1    NUMERIC(14,2);
        v_subtotal_2    NUMERIC(14,2);
        v_total         NUMERIC(14,2);
        v_stock_1       INT;
        v_stock_2       INT;
    BEGIN
        -- Step 1a: Check stock availability (lock rows for the duration)
        SELECT price, stock_quantity
        INTO v_price_1, v_stock_1
        FROM products
        WHERE product_id = v_product_id_1
        FOR UPDATE;  -- Lock this product row to prevent concurrent stock changes

        SELECT price, stock_quantity
        INTO v_price_2, v_stock_2
        FROM products
        WHERE product_id = v_product_id_2
        FOR UPDATE;

        -- Step 1b: Validate stock before proceeding
        IF v_stock_1 < v_qty_1 THEN
            RAISE EXCEPTION 'Insufficient stock for product %: available=%, requested=%',
                v_product_id_1, v_stock_1, v_qty_1;
        END IF;

        IF v_stock_2 < v_qty_2 THEN
            RAISE EXCEPTION 'Insufficient stock for product %: available=%, requested=%',
                v_product_id_2, v_stock_2, v_qty_2;
        END IF;

        -- Step 1c: Calculate totals
        v_subtotal_1 := v_price_1 * v_qty_1;
        v_subtotal_2 := v_price_2 * v_qty_2;
        v_total      := v_subtotal_1 + v_subtotal_2;

        -- Step 2: Insert the order header
        INSERT INTO orders (customer_id, order_status, total_amount, shipping_address)
        VALUES (v_customer_id, 'confirmed', v_total, '123 Example Street, Mumbai, India')
        RETURNING order_id INTO v_order_id;

        RAISE NOTICE 'Order created: order_id=%', v_order_id;

        -- Step 3: Insert line items
        INSERT INTO order_items (order_id, product_id, quantity, unit_price, subtotal)
        VALUES
            (v_order_id, v_product_id_1, v_qty_1, v_price_1, v_subtotal_1),
            (v_order_id, v_product_id_2, v_qty_2, v_price_2, v_subtotal_2);

        RAISE NOTICE 'Order items inserted: % line items', 2;

        -- Step 4: Decrease product inventory
        UPDATE products
        SET stock_quantity = stock_quantity - v_qty_1
        WHERE product_id = v_product_id_1;

        UPDATE products
        SET stock_quantity = stock_quantity - v_qty_2
        WHERE product_id = v_product_id_2;

        RAISE NOTICE 'Inventory updated.';

        -- Step 5: Create payment record
        INSERT INTO payments (order_id, payment_method, payment_status, amount, transaction_reference)
        VALUES (
            v_order_id,
            'credit_card',
            'completed',
            v_total,
            'TXN-' || v_order_id || '-' || extract(epoch from NOW())::bigint
        );

        RAISE NOTICE 'Payment recorded. Total: %', v_total;

    EXCEPTION
        WHEN OTHERS THEN
            -- Any exception causes the entire block to abort.
            -- The outer BEGIN...ROLLBACK will undo all changes.
            RAISE EXCEPTION 'Order transaction failed: %', SQLERRM;
    END;
    $$;

COMMIT;
-- If any step raised an exception, PostgreSQL auto-ABORTs the transaction.
-- The COMMIT above only executes if no exception was raised.


-- =============================================================================
-- EXAMPLE 2: Rollback Demonstration
-- =============================================================================
-- Shows that a failed step causes ALL preceding steps to be undone.
-- After this block, NO changes should exist in the database.
-- =============================================================================

BEGIN;
    -- This insert will succeed:
    INSERT INTO orders (customer_id, order_status, total_amount)
    VALUES (1, 'pending', 99.99);

    RAISE NOTICE 'Order inserted (not yet committed)...';

    -- This insert will FAIL (product_id = -999 does not exist):
    INSERT INTO order_items (order_id, product_id, quantity, unit_price, subtotal)
    VALUES (currval('orders_order_id_seq'), -999, 1, 99.99, 99.99);
    -- ↑ FK violation → exception raised → transaction aborted

ROLLBACK;
-- Even if PostgreSQL auto-aborts, explicit ROLLBACK makes intent clear.
-- Result: zero rows inserted. The order that "succeeded" above is gone.


-- =============================================================================
-- EXAMPLE 3: Concurrency — SELECT FOR UPDATE (Row-Level Locking)
-- =============================================================================
-- PROBLEM: Two concurrent sessions try to buy the last unit of a product.
-- Without locking, both sessions read stock_quantity=1 and both proceed,
-- resulting in stock_quantity going negative (lost update).
--
-- SOLUTION: SELECT ... FOR UPDATE locks the product row in Transaction 1.
-- Transaction 2 blocks on its own FOR UPDATE until Transaction 1 commits/rolls back.
-- This serializes access to the inventory and prevents the race condition.
--
-- Run this in TWO separate psql sessions simultaneously to observe blocking.
-- =============================================================================

-- === SESSION 1 (run first) ===
/*
BEGIN;
    -- Lock the product row
    SELECT product_id, product_name, stock_quantity
    FROM products
    WHERE product_id = 1
    FOR UPDATE;  -- Session 2 will BLOCK here until this transaction ends

    -- Simulate some processing time (in real app, this is checkout logic)
    -- SELECT pg_sleep(10);  -- Uncomment to observe Session 2 blocking

    -- Decrement stock
    UPDATE products
    SET stock_quantity = stock_quantity - 1
    WHERE product_id = 1
      AND stock_quantity > 0;  -- Safety check

    -- Check if update succeeded (stock was available)
    DO $$
    DECLARE
        v_stock INT;
    BEGIN
        SELECT stock_quantity INTO v_stock FROM products WHERE product_id = 1;
        IF v_stock < 0 THEN
            RAISE EXCEPTION 'Stock went negative — logic error!';
        END IF;
        RAISE NOTICE 'Session 1: Purchase successful. Remaining stock: %', v_stock;
    END $$;

COMMIT;  -- Now Session 2 unblocks and sees updated stock_quantity
*/

-- === SESSION 2 (run while Session 1 is active) ===
/*
BEGIN;
    -- This BLOCKS until Session 1 commits or rolls back
    SELECT product_id, product_name, stock_quantity
    FROM products
    WHERE product_id = 1
    FOR UPDATE;  -- Waits here...

    -- After Session 1 commits, Session 2 reads the NEW stock_quantity
    UPDATE products
    SET stock_quantity = stock_quantity - 1
    WHERE product_id = 1
      AND stock_quantity > 0;

    -- If Session 1 bought the last unit, stock is now 0 and this UPDATE
    -- affects 0 rows — Session 2 can detect this and handle appropriately
    DO $$
    DECLARE
        v_stock INT;
    BEGIN
        SELECT stock_quantity INTO v_stock FROM products WHERE product_id = 1;
        IF v_stock < 0 THEN
            RAISE EXCEPTION 'Out of stock!';
        END IF;
        RAISE NOTICE 'Session 2: Purchase successful. Remaining stock: %', v_stock;
    END $$;

COMMIT;
*/

-- =============================================================================
-- ISOLATION LEVELS (Reference)
-- =============================================================================
-- PostgreSQL supports four isolation levels:
--
-- READ COMMITTED (default):
--   Each statement sees only committed data at the time it executes.
--   Two reads in the same transaction may see different data (non-repeatable read).
--
-- REPEATABLE READ:
--   All reads in a transaction see a consistent snapshot from its start.
--   No non-repeatable reads; serialization failures possible for write conflicts.
--
-- SERIALIZABLE:
--   Full transaction serialization. Detects and aborts serialization anomalies.
--   Highest consistency, highest overhead.
--
-- Set isolation level:
--   BEGIN ISOLATION LEVEL REPEATABLE READ;
--   BEGIN ISOLATION LEVEL SERIALIZABLE;
-- =============================================================================
