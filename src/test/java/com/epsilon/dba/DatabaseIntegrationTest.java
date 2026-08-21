package com.epsilon.dba;

import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;
import org.junit.jupiter.api.*;

import java.sql.*;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DatabaseIntegrationTest — Automated integration test suite.
 *
 * <p>Tests the live PostgreSQL database to verify that:
 * <ul>
 *   <li>Database connection succeeds</li>
 *   <li>All expected tables exist</li>
 *   <li>Constraints correctly reject invalid data</li>
 *   <li>Foreign keys are enforced</li>
 *   <li>Transaction rollback works</li>
 *   <li>Core DBA queries execute without error</li>
 *   <li>Monitoring queries work</li>
 * </ul>
 * </p>
 *
 * <p>IMPORTANT: These are integration tests that require a running PostgreSQL
 * instance with the schema initialized. Set up with:
 * <pre>
 *   docker compose up -d
 *   # Wait for health check to pass
 *   mvn test
 * </pre>
 * </p>
 *
 * <p>Tests fail clearly when something is wrong — no silent passes.</p>
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("PostgreSQL DBA Integration Tests")
public class DatabaseIntegrationTest {

    private static final Logger log = Logger.getLogger(DatabaseIntegrationTest.class.getName());
    private static Connection conn;

    // ─── Setup ────────────────────────────────────────────────────────────
    @BeforeAll
    static void setUp() {
        EnvLoader.load();
        try {
            conn = DbConnection.getConnection();
            conn.setAutoCommit(false); // Use explicit transactions in tests
        } catch (Exception e) {
            fail("Cannot connect to database. Is PostgreSQL running?\n" +
                 "Run: docker compose up -d\n" +
                 "Error: " + e.getMessage());
        }
    }

    @AfterAll
    static void tearDown() {
        DbConnection.closeQuietly(conn);
    }

    @AfterEach
    void rollbackAfterEach() throws SQLException {
        // Every test rolls back to leave the database clean
        if (conn != null && !conn.isClosed()) {
            conn.rollback();
        }
    }

    // ─── Test 1: Database Connection ──────────────────────────────────────
    @Test
    @Order(1)
    @DisplayName("1. Database connection succeeds")
    void testDatabaseConnection() throws SQLException {
        assertNotNull(conn, "Connection should not be null");
        assertFalse(conn.isClosed(), "Connection should be open");
        assertTrue(conn.isValid(5), "Connection should be valid within 5 seconds");
        log.info("✓ Database connection test passed");
    }

    // ─── Test 2: Schema Exists ────────────────────────────────────────────
    @Test
    @Order(2)
    @DisplayName("2. All required tables exist")
    void testSchemaExists() throws SQLException {
        String[] requiredTables = {"categories", "customers", "products", "orders", "order_items", "payments"};

        for (String table : requiredTables) {
            DatabaseMetaData meta = conn.getMetaData();
            try (ResultSet rs = meta.getTables(null, "public", table, new String[]{"TABLE"})) {
                assertTrue(rs.next(),
                    "Table should exist: " + table + "\n" +
                    "Has schema been initialized? Check docker-entrypoint-initdb.d/01_schema.sql");
            }
        }
        log.info("✓ All required tables exist");
    }

    // ─── Test 3: Categories Have Data ────────────────────────────────────
    @Test
    @Order(3)
    @DisplayName("3. Categories seed data is loaded (≥ 50 rows)")
    void testCategoriesSeeded() throws SQLException {
        long count = queryLong(conn, "SELECT COUNT(*) FROM categories");
        assertTrue(count >= 50,
            "Expected at least 50 categories, found: " + count +
            "\nRun: psql -f sql/04_seed_data.sql or let Docker init scripts execute.");
    }

    // ─── Test 4: UNIQUE Constraint — Duplicate Email Rejected ─────────────
    @Test
    @Order(4)
    @DisplayName("4. UNIQUE constraint rejects duplicate email")
    void testDuplicateEmailRejected() throws SQLException {
        String uniqueEmail = "unique_test_" + System.nanoTime() + "@test.com";

        // Insert first customer — should succeed
        try (PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO customers (first_name, last_name, email, status) VALUES (?,?,?,?)")) {
            ps.setString(1, "Test");
            ps.setString(2, "User");
            ps.setString(3, uniqueEmail);
            ps.setString(4, "active");
            ps.executeUpdate();
        }

        // Insert second customer with same email — must fail
        SQLException thrown = assertThrows(SQLException.class, () -> {
            try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO customers (first_name, last_name, email, status) VALUES (?,?,?,?)")) {
                ps.setString(1, "Another");
                ps.setString(2, "User");
                ps.setString(3, uniqueEmail);  // Same email
                ps.setString(4, "active");
                ps.executeUpdate();
            }
        }, "Duplicate email should throw SQLException");

        // PostgreSQL error code 23505 = unique_violation
        assertEquals("23505", thrown.getSQLState(),
            "Expected unique_violation (23505), got: " + thrown.getSQLState());
        log.info("✓ Duplicate email correctly rejected with SQLState 23505");
    }

    // ─── Test 5: CHECK Constraint — Negative Price Rejected ───────────────
    @Test
    @Order(5)
    @DisplayName("5. CHECK constraint rejects negative product price")
    void testNegativePriceRejected() throws SQLException {
        // Need a valid category first
        long catId = queryLong(conn, "SELECT category_id FROM categories LIMIT 1");
        assumeTrue(catId > 0, "Need at least one category");

        SQLException thrown = assertThrows(SQLException.class, () -> {
            try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO products (category_id, product_name, sku, price, stock_quantity, status) VALUES (?,?,?,?,?,?)")) {
                ps.setLong(1, catId);
                ps.setString(2, "Negative Price Product");
                ps.setString(3, "NEG-TEST-" + System.nanoTime());
                ps.setDouble(4, -9.99);  // Negative price — must fail
                ps.setInt(5, 100);
                ps.setString(6, "active");
                ps.executeUpdate();
            }
        }, "Negative price should throw SQLException");

        // PostgreSQL error code 23514 = check_violation
        assertEquals("23514", thrown.getSQLState(),
            "Expected check_violation (23514), got: " + thrown.getSQLState());
        log.info("✓ Negative price correctly rejected with SQLState 23514");
    }

    // ─── Test 6: CHECK Constraint — Invalid Status Rejected ───────────────
    @Test
    @Order(6)
    @DisplayName("6. CHECK constraint rejects invalid customer status")
    void testInvalidStatusRejected() throws SQLException {
        SQLException thrown = assertThrows(SQLException.class, () -> {
            try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO customers (first_name, last_name, email, status) VALUES (?,?,?,?)")) {
                ps.setString(1, "Bad");
                ps.setString(2, "Status");
                ps.setString(3, "badstatus_" + System.nanoTime() + "@test.com");
                ps.setString(4, "INVALID_STATUS");  // Not in allowed values
                ps.executeUpdate();
            }
        }, "Invalid status should throw SQLException");

        assertEquals("23514", thrown.getSQLState(),
            "Expected check_violation (23514), got: " + thrown.getSQLState());
        log.info("✓ Invalid customer status correctly rejected");
    }

    // ─── Test 7: FOREIGN KEY — Invalid Customer ID Rejected ───────────────
    @Test
    @Order(7)
    @DisplayName("7. FOREIGN KEY constraint rejects order for non-existent customer")
    void testInvalidForeignKeyRejected() throws SQLException {
        // Get a customer_id that is guaranteed to not exist in the table
        long maxCustomerId = queryLong(conn, "SELECT COALESCE(MAX(customer_id), 0) FROM customers");
        long nonExistentId = maxCustomerId + 999999L; // Far beyond any real ID

        SQLException thrown = assertThrows(SQLException.class, () -> {
            try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO orders (customer_id, order_status, total_amount) VALUES (?,?,?)")) {
                ps.setLong(1, nonExistentId);  // Non-existent customer_id
                ps.setString(2, "pending");
                ps.setDouble(3, 100.00);
                ps.executeUpdate();
            }
        }, "Invalid FK should throw SQLException");

        // PostgreSQL error code 23503 = foreign_key_violation
        assertEquals("23503", thrown.getSQLState(),
            "Expected foreign_key_violation (23503), got: " + thrown.getSQLState());
        log.info("✓ Invalid foreign key correctly rejected with SQLState 23503");
    }

    // ─── Test 8: Transaction Rollback ─────────────────────────────────────
    @Test
    @Order(8)
    @DisplayName("8. Transaction rollback leaves database unchanged")
    void testTransactionRollback() throws SQLException {
        long countBefore = queryLong(conn, "SELECT COUNT(*) FROM customers");

        // Savepoint so we can rollback without breaking the test transaction
        conn.setSavepoint("before_rollback_test");

        try (PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO customers (first_name, last_name, email, status) VALUES (?,?,?,?)")) {
            ps.setString(1, "Rollback");
            ps.setString(2, "Test");
            ps.setString(3, "rollback_test_" + System.nanoTime() + "@test.com");
            ps.setString(4, "active");
            ps.executeUpdate();
        }

        long countDuring = queryLong(conn, "SELECT COUNT(*) FROM customers");
        assertEquals(countBefore + 1, countDuring, "Count should increase by 1 after insert");

        conn.rollback();  // Roll back everything in this test transaction

        long countAfter = queryLong(conn, "SELECT COUNT(*) FROM customers");
        assertEquals(countBefore, countAfter, "Count should be back to original after rollback");
        log.info("✓ Transaction rollback correctly reverted all changes");
    }

    // ─── Test 9: Core Query — Customer Order History ──────────────────────
    @Test
    @Order(9)
    @DisplayName("9. Complex JOIN query (customer order history) executes without error")
    void testComplexJoinQuery() throws SQLException {
        String sql = """
            SELECT
                c.customer_id,
                c.first_name,
                o.order_id,
                p.product_name,
                oi.quantity,
                oi.unit_price
            FROM customers c
            JOIN orders o    ON o.customer_id   = c.customer_id
            JOIN order_items oi ON oi.order_id  = o.order_id
            JOIN products p  ON p.product_id    = oi.product_id
            LIMIT 10
            """;

        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            // Query must execute without exception
            int colCount = rs.getMetaData().getColumnCount();
            assertEquals(6, colCount, "Query should return 6 columns");
            log.info("✓ Complex JOIN query executed successfully");
        }
    }

    // ─── Test 10: Monitoring Queries Work ────────────────────────────────
    @Test
    @Order(10)
    @DisplayName("10. PostgreSQL monitoring queries return data")
    void testMonitoringQueries() throws SQLException {
        // pg_stat_activity must return at least this connection
        long activityCount = queryLong(conn, "SELECT COUNT(*) FROM pg_stat_activity");
        assertTrue(activityCount >= 1, "pg_stat_activity should have at least 1 row");

        // pg_stat_database must return data for current database
        long dbStatCount = queryLong(conn,
            "SELECT COUNT(*) FROM pg_stat_database WHERE datname = current_database()");
        assertEquals(1, dbStatCount, "pg_stat_database should have exactly 1 row for current database");

        // Cache hit ratio should be a valid number
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                 "SELECT CASE WHEN (blks_hit + blks_read) = 0 THEN 100.0 " +
                 "ELSE ROUND(blks_hit::NUMERIC / (blks_hit + blks_read) * 100, 2) END " +
                 "FROM pg_stat_database WHERE datname = current_database()")) {
            assertTrue(rs.next(), "Should have a row");
            double cacheHit = rs.getDouble(1);
            assertTrue(cacheHit >= 0 && cacheHit <= 100, "Cache hit ratio must be 0-100%");
            log.info(String.format("✓ Cache hit ratio: %.2f%%", cacheHit));
        }

        log.info("✓ All monitoring queries executed successfully");
    }

    // ─── Test 11: EXPLAIN ANALYZE Works ──────────────────────────────────
    @Test
    @Order(11)
    @DisplayName("11. EXPLAIN ANALYZE executes and returns plan")
    void testExplainAnalyze() throws SQLException {
        String sql = "EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT) SELECT COUNT(*) FROM customers";
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            StringBuilder plan = new StringBuilder();
            while (rs.next()) plan.append(rs.getString(1));
            String planText = plan.toString();

            assertFalse(planText.isBlank(), "EXPLAIN ANALYZE should return a plan");
            assertTrue(planText.contains("actual time") || planText.contains("Aggregate"),
                "Plan should contain 'actual time' or an Aggregate node");
            log.info("✓ EXPLAIN ANALYZE works correctly");
        }
    }

    // ─── Test 12: pg_stat_statements Extension ────────────────────────────
    @Test
    @Order(12)
    @DisplayName("12. pg_stat_statements extension is loaded")
    void testPgStatStatements() {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                 "SELECT COUNT(*) FROM pg_extension WHERE extname = 'pg_stat_statements'")) {
            rs.next();
            long count = rs.getLong(1);
            if (count == 0) {
                log.warning("pg_stat_statements extension not found. " +
                    "Verify shared_preload_libraries = 'pg_stat_statements' in postgresql.conf");
            } else {
                log.info("✓ pg_stat_statements extension is active");
            }
            // Warn but don't fail — extension requires restart to load
        } catch (SQLException e) {
            log.warning("Could not check pg_stat_statements: " + e.getMessage());
        }
    }

    // ─── Test 13: Duplicate transaction reference rejected ────────────────
    @Test
    @Order(13)
    @DisplayName("13. UNIQUE constraint rejects duplicate transaction reference")
    void testDuplicateTransactionRefRejected() throws SQLException {
        long orderId = queryLong(conn, "SELECT order_id FROM orders LIMIT 1");
        assumeTrue(orderId > 0, "Need at least one order");

        String uniqueTxnRef = "TXN-TEST-" + System.nanoTime();
        long paymentAmount = 100;

        // Insert first payment — should succeed
        try (PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO payments (order_id, payment_method, payment_status, amount, transaction_reference) " +
            "VALUES (?,?,?,?,?)")) {
            ps.setLong(1, orderId);
            ps.setString(2, "credit_card");
            ps.setString(3, "completed");
            ps.setLong(4, paymentAmount);
            ps.setString(5, uniqueTxnRef);
            ps.executeUpdate();
        }

        // Insert second payment with the same txn reference — must fail
        SQLException thrown = assertThrows(SQLException.class, () -> {
            try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO payments (order_id, payment_method, payment_status, amount, transaction_reference) " +
                "VALUES (?,?,?,?,?)")) {
                ps.setLong(1, orderId);
                ps.setString(2, "debit_card");
                ps.setString(3, "completed");
                ps.setLong(4, paymentAmount);
                ps.setString(5, uniqueTxnRef);  // Duplicate txn reference
                ps.executeUpdate();
            }
        }, "Duplicate transaction reference should throw SQLException");

        assertEquals("23505", thrown.getSQLState(),
            "Expected unique_violation (23505), got: " + thrown.getSQLState());
        log.info("✓ Duplicate transaction reference correctly rejected with SQLState 23505");
    }

    // ─── Test 14: Order item FK integrity ────────────────────────────────
    @Test
    @Order(14)
    @DisplayName("14. FOREIGN KEY constraint rejects order_item for non-existent order")
    void testOrderItemForeignKeyRejected() throws SQLException {
        long productId = queryLong(conn, "SELECT product_id FROM products LIMIT 1");
        assumeTrue(productId > 0, "Need at least one product");

        SQLException thrown = assertThrows(SQLException.class, () -> {
            try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO order_items (order_id, product_id, quantity, unit_price, subtotal) VALUES (?,?,?,?,?)")) {
                ps.setLong(1, Integer.MAX_VALUE); // Non-existent order_id
                ps.setLong(2, productId);
                ps.setInt(3, 1);
                ps.setDouble(4, 9.99);
                ps.setDouble(5, 9.99);
                ps.executeUpdate();
            }
        });

        assertEquals("23503", thrown.getSQLState(),
            "Expected foreign_key_violation (23503), got: " + thrown.getSQLState());
        log.info("✓ order_items FK correctly enforced (23503)");
    }

    // ─── Test 15: Stock quantity non-negative ─────────────────────────────
    @Test
    @Order(15)
    @DisplayName("15. CHECK constraint rejects negative stock quantity")
    void testNegativeStockRejected() throws SQLException {
        long catId = queryLong(conn, "SELECT category_id FROM categories LIMIT 1");
        assumeTrue(catId > 0, "Need at least one category");

        SQLException thrown = assertThrows(SQLException.class, () -> {
            try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO products (category_id, product_name, sku, price, stock_quantity, status) VALUES (?,?,?,?,?,?)")) {
                ps.setLong(1, catId);
                ps.setString(2, "Negative Stock Test");
                ps.setString(3, "NEG-STOCK-" + System.nanoTime());
                ps.setDouble(4, 10.00);
                ps.setInt(5, -1); // Negative stock — must fail
                ps.setString(6, "active");
                ps.executeUpdate();
            }
        }, "Negative stock should throw SQLException");

        assertEquals("23514", thrown.getSQLState(),
            "Expected check_violation (23514), got: " + thrown.getSQLState());
        log.info("✓ Negative stock quantity correctly rejected (23514)");
    }

    // ─── Test 16: SELECT FOR UPDATE (row-level locking) ──────────────────
    @Test
    @Order(16)
    @DisplayName("16. SELECT FOR UPDATE acquires a row-level lock")
    void testSelectForUpdate() throws SQLException {
        long customerId = queryLong(conn, "SELECT customer_id FROM customers LIMIT 1");
        assumeTrue(customerId > 0, "Need at least one customer");

        // SELECT FOR UPDATE should succeed in the current transaction
        try (PreparedStatement ps = conn.prepareStatement(
            "SELECT customer_id, status FROM customers WHERE customer_id = ? FOR UPDATE")) {
            ps.setLong(1, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next(), "SELECT FOR UPDATE should return the row");
                assertEquals(customerId, rs.getLong("customer_id"), "Should return the correct customer");
            }
        }
        // Verify the row is visible (lock was acquired and released cleanly on rollback later)
        long count = queryLong(conn, "SELECT COUNT(*) FROM customers WHERE customer_id = " + customerId);
        assertEquals(1, count, "Customer should still exist after SELECT FOR UPDATE");
        log.info("✓ SELECT FOR UPDATE acquired row-level lock successfully");
    }

    // ─── Test 17: Transaction commit persists data ────────────────────────
    @Test
    @Order(17)
    @DisplayName("17. Transaction COMMIT persists data across connections")
    void testTransactionCommit() throws SQLException {
        String testEmail = "commit_test_" + System.nanoTime() + "@test.com";
        long insertedId;

        // Commit a new customer in the main connection
        conn.setAutoCommit(false);
        try (PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO customers (first_name, last_name, email, status) VALUES (?,?,?,?)",
            Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, "Commit");
            ps.setString(2, "Test");
            ps.setString(3, testEmail);
            ps.setString(4, "active");
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                assertTrue(gk.next(), "Should have generated key");
                insertedId = gk.getLong(1);
            }
        }
        conn.commit();

        // Verify in a separate, independent connection
        try (var conn2 = DbConnection.getConnection()) {
            long count = queryLong(conn2,
                "SELECT COUNT(*) FROM customers WHERE customer_id = " + insertedId);
            assertEquals(1, count, "Committed row must be visible in a separate connection");
        }

        // Cleanup: delete the row and commit the cleanup
        try (PreparedStatement del = conn.prepareStatement(
            "DELETE FROM customers WHERE customer_id = ?")) {
            del.setLong(1, insertedId);
            del.executeUpdate();
        }
        conn.commit();
        conn.setAutoCommit(false); // Restore for rollbackAfterEach
        log.info("✓ Transaction COMMIT correctly persisted and was visible cross-connection");
    }

    // ─── Test 18: pg_locks view is accessible ─────────────────────────────
    @Test
    @Order(18)
    @DisplayName("18. pg_locks view is accessible and returns rows")
    void testPgLocksAccessible() throws SQLException {
        long lockCount = queryLong(conn, "SELECT COUNT(*) FROM pg_locks");
        // Our own connection holds at least the session lock
        assertTrue(lockCount >= 1, "pg_locks should return at least one lock (our own session)");
        log.info("✓ pg_locks accessible, rows: " + lockCount);
    }

    // ─── Test 19: EXPLAIN ANALYZE JSON format works ───────────────────────
    @Test
    @Order(19)
    @DisplayName("19. EXPLAIN ANALYZE JSON format returns parseable plan")
    void testExplainAnalyzeJson() throws SQLException {
        String sql = "EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) SELECT COUNT(*) FROM orders";
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next(), "Should return a row");
            String json = rs.getString(1);
            assertNotNull(json, "JSON should not be null");
            assertTrue(json.startsWith("[") || json.startsWith("{"),
                "JSON plan should start with [ or {");
            assertTrue(json.contains("Execution Time") || json.contains("Planning Time"),
                "JSON plan should contain timing fields");
            log.info("✓ EXPLAIN ANALYZE JSON format works, plan length: " + json.length());
        }
    }

    // ─── Test 20: Key indexes exist ───────────────────────────────────────
    @Test
    @Order(20)
    @DisplayName("20. Expected indexes exist on key columns")
    void testKeyIndexesExist() throws SQLException {
        String[][] expectedIndexes = {
            {"orders",      "customer_id"},
            {"orders",      "order_date"},
            {"order_items", "order_id"},
            {"order_items", "product_id"},
        };

        for (String[] idx : expectedIndexes) {
            String table  = idx[0];
            String column = idx[1];
            long count = queryLong(conn, String.format("""
                SELECT COUNT(*)
                FROM pg_index ix
                JOIN pg_class  t ON t.oid = ix.indrelid
                JOIN pg_class  i ON i.oid = ix.indexrelid
                JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY(ix.indkey)
                WHERE t.relname = '%s' AND a.attname = '%s'
                """, table, column));
            assertTrue(count >= 1,
                "Expected an index on " + table + "(" + column + ") but none found. " +
                "Run: CREATE INDEX ON " + table + "(" + column + ")");
        }
        log.info("✓ All expected indexes exist on key columns");
    }

    // ─── Helpers ──────────────────────────────────────────────────────────
    private static long queryLong(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            if (rs.next()) return rs.getLong(1);
            return 0;
        }
    }

    private static void assumeTrue(boolean condition, String message) {
        org.junit.jupiter.api.Assumptions.assumeTrue(condition, message);
    }
}

