package com.epsilon.dba;

import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;
import org.postgresql.copy.CopyManager;
import org.postgresql.core.BaseConnection;

import java.io.IOException;
import java.io.StringReader;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.*;

/**
 * GenerateData — Bulk data generator for the e-commerce PostgreSQL database.
 *
 * <p>Generates realistic test data using PostgreSQL COPY FROM STDIN (via
 * the JDBC CopyManager API). COPY is orders of magnitude faster than
 * individual INSERT statements for large data volumes.</p>
 *
 * <p>WHY COPY IS PREFERRED OVER INSERT:
 * <ul>
 *   <li>INSERT: parses SQL, plans, executes, logs WAL — one round trip per row</li>
 *   <li>COPY: streams raw data, bypasses the SQL parser per row, minimal WAL</li>
 *   <li>For 500K rows: INSERT ≈ 5–30 minutes, COPY ≈ 10–60 seconds</li>
 *   <li>Batched prepared statements are a middle ground (used for small tables)</li>
 * </ul>
 * </p>
 *
 * <p>Data scales (configurable via DATA_SCALE env var):
 * <ul>
 *   <li>small  — 5K customers, 50K orders, 100K items (fast testing)</li>
 *   <li>medium — 20K customers, 200K orders, 400K items</li>
 *   <li>large  — 50K customers, 500K orders, 1M+ items (full demo)</li>
 * </ul>
 * </p>
 *
 * <p>Run: {@code mvn exec:java -Dexec.mainClass=com.epsilon.dba.GenerateData}</p>
 */
public class GenerateData {

    private static final Logger log = Logger.getLogger(GenerateData.class.getName());

    // ─── Data scale configuration ──────────────────────────────────────────
    private final int numCustomers;
    private final int numProducts;
    private final int numOrders;

    // ─── Random data pools ────────────────────────────────────────────────
    private static final String[] FIRST_NAMES = {
        "Aarav","Aditya","Akash","Amit","Ananya","Arjun","Aryan","Ayesha","Bhavya","Chandan",
        "Deepa","Divya","Emma","Ethan","Fatima","Gaurav","Harini","Ishaan","James","Kavya",
        "Kiran","Lena","Manish","Maya","Meera","Mohammed","Neha","Noah","Olivia","Pooja",
        "Priya","Rahul","Rajesh","Ravi","Rohit","Saanvi","Sanjay","Sara","Siddharth","Sneha",
        "Sofia","Suresh","Tanvi","Uday","Vikram","Vishal","Vivek","Yash","Zara","Arjuna"
    };

    private static final String[] LAST_NAMES = {
        "Agarwal","Banerjee","Bose","Chakraborty","Chaudhary","Chen","Choudhary","Das",
        "Deshpande","Desai","Dube","Fernandez","Ghosh","Goel","Gupta","Iyer","Jain",
        "Joshi","Kapoor","Kaur","Khan","Khanna","Kim","Kumar","Lal","Malhotra","Mehta",
        "Mishra","Murthy","Nair","Narayanan","Patel","Pillai","Raj","Reddy","Roy","Saha",
        "Sharma","Shah","Singh","Sinha","Srivastava","Thakur","Trivedi","Varma","Verma",
        "Williams","Yadav","Zhang","Pandey"
    };

    private static final String[] DOMAINS = {
        "gmail.com","yahoo.com","outlook.com","hotmail.com","icloud.com",
        "protonmail.com","rediffmail.com","company.com","work.in","example.org"
    };

    private static final String[] PAYMENT_METHODS = {
        "credit_card","debit_card","paypal","bank_transfer","credit_card","credit_card"
    };

    private static final String[] ORDER_STATUSES = {
        "delivered","delivered","delivered","shipped","processing","confirmed","cancelled","refunded"
    };

    private static final String[] PAYMENT_STATUSES = {
        "completed","completed","completed","completed","failed","refunded","pending"
    };

    private static final String[] CITIES = {
        "Mumbai","Delhi","Bengaluru","Chennai","Hyderabad","Kolkata","Pune","Ahmedabad",
        "Jaipur","Surat","Lucknow","Kanpur","Nagpur","Indore","Bhopal","Visakhapatnam"
    };

    private static final String[] PRODUCT_ADJECTIVES = {
        "Premium","Pro","Ultra","Elite","Essential","Advanced","Basic","Plus",
        "Max","Mini","Lite","Smart","Digital","Wireless","Portable"
    };

    private static final String[] PRODUCT_NOUNS = {
        "Widget","Device","Gadget","Module","Kit","System","Pack","Set",
        "Solution","Component","Tool","Unit","Accessory","Bundle","Series"
    };

    // ─── Constructor ──────────────────────────────────────────────────────
    public GenerateData(String scale) {
        switch (scale.toLowerCase()) {
            case "small":
                numCustomers = 5_000;
                numProducts  = 1_000;
                numOrders    = 50_000;
                break;
            case "medium":
                numCustomers = 20_000;
                numProducts  = 5_000;
                numOrders    = 200_000;
                break;
            case "large":
            default:
                numCustomers = 50_000;
                numProducts  = 10_000;
                numOrders    = 500_000;
                break;
        }
        log.info(String.format("Scale=%s → customers=%,d, products=%,d, orders=%,d",
            scale, numCustomers, numProducts, numOrders));
    }

    // ─── Main entry point ─────────────────────────────────────────────────
    public static void main(String[] args) {
        EnvLoader.load();
        configureLogging();

        String scale = EnvLoader.get("DATA_SCALE", "large");
        GenerateData gen = new GenerateData(scale);

        System.out.println("═══════════════════════════════════════════════════");
        System.out.println("  PostgreSQL DBA — Data Generator");
        System.out.println("═══════════════════════════════════════════════════");
        System.out.printf("  Scale:    %s%n", scale.toUpperCase());
        System.out.printf("  Customers: %,d%n", gen.numCustomers);
        System.out.printf("  Products:  %,d%n", gen.numProducts);
        System.out.printf("  Orders:    %,d%n", gen.numOrders);
        System.out.println("───────────────────────────────────────────────────");

        try {
            gen.run();
            System.out.println("\n✓ Data generation completed successfully.");
            System.exit(0);
        } catch (Exception e) {
            System.err.println("\n✗ Data generation failed: " + e.getMessage());
            log.severe("Data generation failed: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }

    // ─── Orchestrator ─────────────────────────────────────────────────────
    private void run() throws SQLException, IOException {
        try (Connection conn = DbConnection.getConnection()) {
            checkIfDataExists(conn);
            generateCustomers(conn);
            generateProducts(conn);
            generateOrders(conn);
            resyncSequences(conn);
            printFinalCounts(conn);
        }
    }

    /**
     * Checks if data already exists to avoid duplicate generation.
     * Idempotent: exits cleanly if data is present.
     */
    private void checkIfDataExists(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM customers")) {
            rs.next();
            long count = rs.getLong(1);
            if (count >= numCustomers / 2) {
                System.out.printf("%n  Data already exists (%,d customers found).%n", count);
                System.out.println("  To regenerate: TRUNCATE all tables first.");
                System.out.println("  Exiting — no changes made.");
                System.exit(0);
            }
        }
    }

    // ─── Customer Generation ──────────────────────────────────────────────
    private void generateCustomers(Connection conn) throws SQLException, IOException {
        System.out.printf("%n[1/3] Generating %,d customers via COPY...%n", numCustomers);
        long start = System.currentTimeMillis();

        String copySQL = "COPY customers (first_name, last_name, email, phone, date_of_birth, status, created_at, updated_at) FROM STDIN WITH (FORMAT csv)";

        StringBuilder sb = new StringBuilder();
        Random rnd = ThreadLocalRandom.current();
        Set<String> usedEmails = new HashSet<>();

        for (int i = 1; i <= numCustomers; i++) {
            String firstName = FIRST_NAMES[rnd.nextInt(FIRST_NAMES.length)];
            String lastName  = LAST_NAMES[rnd.nextInt(LAST_NAMES.length)];
            String email     = generateUniqueEmail(firstName, lastName, i, usedEmails, rnd);
            String phone     = generatePhone(rnd);
            LocalDate dob    = LocalDate.of(1960 + rnd.nextInt(45), 1 + rnd.nextInt(12), 1 + rnd.nextInt(28));
            String status    = rnd.nextInt(100) < 90 ? "active" : (rnd.nextBoolean() ? "inactive" : "suspended");
            LocalDateTime ts = randomTimestamp(rnd, 36);

            sb.append(escapeCsv(firstName)).append(',')
              .append(escapeCsv(lastName)).append(',')
              .append(escapeCsv(email)).append(',')
              .append(escapeCsv(phone)).append(',')
              .append(dob).append(',')
              .append(status).append(',')
              .append(ts).append(',')
              .append(ts).append('\n');

            // Flush every 5000 rows
            if (i % 5000 == 0 || i == numCustomers) {
                executeCopy(conn, copySQL, sb.toString());
                sb.setLength(0);
                System.out.printf("  → %,d / %,d%n", i, numCustomers);
            }
        }

        long elapsed = System.currentTimeMillis() - start;
        System.out.printf("  ✓ Customers loaded in %.1f seconds%n", elapsed / 1000.0);
    }

    // ─── Product Generation ───────────────────────────────────────────────
    private void generateProducts(Connection conn) throws SQLException, IOException {
        System.out.printf("%n[2/3] Generating %,d products via COPY...%n", numProducts);
        long start = System.currentTimeMillis();

        // Get category count
        int catCount;
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM categories")) {
            rs.next();
            catCount = rs.getInt(1);
        }
        if (catCount == 0) throw new IllegalStateException("No categories found. Run 04_seed_data.sql first.");

        String copySQL = "COPY products (category_id, product_name, sku, description, price, stock_quantity, status, created_at, updated_at) FROM STDIN WITH (FORMAT csv)";

        StringBuilder sb = new StringBuilder();
        Random rnd = ThreadLocalRandom.current();

        for (int i = 1; i <= numProducts; i++) {
            int catId   = 1 + rnd.nextInt(catCount);
            String adj  = PRODUCT_ADJECTIVES[rnd.nextInt(PRODUCT_ADJECTIVES.length)];
            String noun = PRODUCT_NOUNS[rnd.nextInt(PRODUCT_NOUNS.length)];
            String name = adj + " " + noun + " " + (char)('A' + rnd.nextInt(26)) + "-" + (1000 + i);
            String sku  = String.format("SKU-%06d", i);
            double price = 5.0 + rnd.nextInt(9995) + rnd.nextDouble();
            int stock    = rnd.nextInt(1000);
            String status = rnd.nextInt(100) < 85 ? "active" : (rnd.nextBoolean() ? "inactive" : "discontinued");
            LocalDateTime ts = randomTimestamp(rnd, 24);

            sb.append(catId).append(',')
              .append(escapeCsv(name)).append(',')
              .append(escapeCsv(sku)).append(',')
              .append(escapeCsv("Description for " + name)).append(',')
              .append(String.format("%.2f", price)).append(',')
              .append(stock).append(',')
              .append(status).append(',')
              .append(ts).append(',')
              .append(ts).append('\n');

            if (i % 2000 == 0 || i == numProducts) {
                executeCopy(conn, copySQL, sb.toString());
                sb.setLength(0);
                System.out.printf("  → %,d / %,d%n", i, numProducts);
            }
        }

        long elapsed = System.currentTimeMillis() - start;
        System.out.printf("  ✓ Products loaded in %.1f seconds%n", elapsed / 1000.0);
    }

    // ─── Order Generation ─────────────────────────────────────────────────
    private void generateOrders(Connection conn) throws SQLException, IOException {
        System.out.printf("%n[3/3] Generating %,d orders + items + payments...%n", numOrders);
        long start = System.currentTimeMillis();

        // Get actual customer and product IDs
        List<Integer> customerIds = fetchIds(conn, "SELECT customer_id FROM customers ORDER BY customer_id");
        List<Integer> productIds  = fetchIds(conn, "SELECT product_id FROM products ORDER BY product_id");
        Map<Integer, Double> productPrices = fetchProductPrices(conn);

        if (customerIds.isEmpty()) throw new IllegalStateException("No customers found.");
        if (productIds.isEmpty())  throw new IllegalStateException("No products found.");

        Random rnd = ThreadLocalRandom.current();

        String orderCopySQL  = "COPY orders (order_id, customer_id, order_date, order_status, total_amount, shipping_address, created_at, updated_at) FROM STDIN WITH (FORMAT csv)";
        String itemsCopySQL  = "COPY order_items (order_id, product_id, quantity, unit_price, subtotal) FROM STDIN WITH (FORMAT csv)";
        String paymentCopySQL = "COPY payments (order_id, payment_date, payment_method, payment_status, amount, transaction_reference) FROM STDIN WITH (FORMAT csv)";

        // Fetch the current max order_id to compute the next IDs
        int startOrderId = getMaxId(conn, "orders", "order_id") + 1;

        StringBuilder ordersBuf   = new StringBuilder();
        StringBuilder itemsBuf    = new StringBuilder();
        StringBuilder paymentsBuf = new StringBuilder();

        int batchSize = 10_000;
        int currentOrderId = startOrderId;

        for (int batch = 0; batch < numOrders; batch += batchSize) {
            int batchEnd = Math.min(batch + batchSize, numOrders);

            for (int i = batch; i < batchEnd; i++) {
                int customerId = customerIds.get(rnd.nextInt(customerIds.size()));
                String status  = ORDER_STATUSES[rnd.nextInt(ORDER_STATUSES.length)];
                LocalDateTime orderDate = randomTimestamp(rnd, 24);
                String city    = CITIES[rnd.nextInt(CITIES.length)];
                String address = (100 + rnd.nextInt(900)) + " Main St, " + city;

                // Generate 1–5 line items per order
                int itemCount = 1 + rnd.nextInt(5);
                double orderTotal = 0;

                // Build order row (order_id not yet committed — we know what it will be)
                // Items reference currentOrderId
                List<String[]> items = new ArrayList<>();
                Set<Integer> usedProductIds = new HashSet<>();

                for (int j = 0; j < itemCount; j++) {
                    int productId;
                    int attempts = 0;
                    do {
                        productId = productIds.get(rnd.nextInt(productIds.size()));
                        attempts++;
                    } while (usedProductIds.contains(productId) && attempts < 20);
                    usedProductIds.add(productId);

                    int qty = 1 + rnd.nextInt(5);
                    double price = productPrices.getOrDefault(productId, 10.0);
                    // Slight price variation (sales, etc.)
                    price = price * (0.9 + rnd.nextDouble() * 0.2);
                    double subtotal = qty * price;
                    orderTotal += subtotal;

                    items.add(new String[]{
                        String.valueOf(currentOrderId),
                        String.valueOf(productId),
                        String.valueOf(qty),
                        String.format("%.2f", price),
                        String.format("%.2f", subtotal)
                    });
                }

                // Order row
                ordersBuf.append(currentOrderId).append(',')
                         .append(customerId).append(',')
                         .append(orderDate).append(',')
                         .append(status).append(',')
                         .append(String.format("%.2f", orderTotal)).append(',')
                         .append(escapeCsv(address)).append(',')
                         .append(orderDate).append(',')
                         .append(orderDate).append('\n');

                // Item rows
                for (String[] item : items) {
                    itemsBuf.append(item[0]).append(',')
                            .append(item[1]).append(',')
                            .append(item[2]).append(',')
                            .append(item[3]).append(',')
                            .append(item[4]).append('\n');
                }

                // Payment row
                String payStatus = PAYMENT_STATUSES[rnd.nextInt(PAYMENT_STATUSES.length)];
                String payMethod = PAYMENT_METHODS[rnd.nextInt(PAYMENT_METHODS.length)];
                String txnRef    = "TXN-" + currentOrderId + "-" + System.nanoTime();
                LocalDateTime payDate = orderDate.plusMinutes(rnd.nextInt(60));

                paymentsBuf.append(currentOrderId).append(',')
                           .append(payDate).append(',')
                           .append(payMethod).append(',')
                           .append(payStatus).append(',')
                           .append(String.format("%.2f", orderTotal)).append(',')
                           .append(txnRef).append('\n');

                currentOrderId++;
            }

            // Flush batch: orders first (FK parents), then items, then payments
            executeCopy(conn, orderCopySQL,   ordersBuf.toString());
            executeCopy(conn, itemsCopySQL,   itemsBuf.toString());
            executeCopy(conn, paymentCopySQL, paymentsBuf.toString());

            ordersBuf.setLength(0);
            itemsBuf.setLength(0);
            paymentsBuf.setLength(0);

            System.out.printf("  → Orders %,d / %,d%n", batchEnd, numOrders);
        }

        long elapsed = System.currentTimeMillis() - start;
        System.out.printf("  ✓ Orders + items + payments loaded in %.1f seconds%n", elapsed / 1000.0);
    }

    // ─── Helper Methods ───────────────────────────────────────────────────

    private void executeCopy(Connection conn, String sql, String data) throws SQLException, IOException {
        if (data.isEmpty()) return;
        CopyManager copyManager = new CopyManager((BaseConnection) conn);
        copyManager.copyIn(sql, new StringReader(data));
    }

    private String generateUniqueEmail(String first, String last, int i, Set<String> used, Random rnd) {
        String base = (first + "." + last + i).toLowerCase().replace(" ", "");
        String domain = DOMAINS[rnd.nextInt(DOMAINS.length)];
        String email = base + "@" + domain;
        int attempt = 0;
        while (used.contains(email)) {
            email = base + (attempt++) + "@" + domain;
        }
        used.add(email);
        return email;
    }

    private String generatePhone(Random rnd) {
        return String.format("+91-%05d-%05d", rnd.nextInt(100000), rnd.nextInt(100000));
    }

    private LocalDateTime randomTimestamp(Random rnd, int monthsBack) {
        long secondsBack = (long) monthsBack * 30 * 24 * 3600;
        long offsetSeconds = (long)(rnd.nextDouble() * secondsBack);
        return LocalDateTime.now().minusSeconds(offsetSeconds);
    }

    private String escapeCsv(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private List<Integer> fetchIds(Connection conn, String sql) throws SQLException {
        List<Integer> ids = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) ids.add(rs.getInt(1));
        }
        return ids;
    }

    private Map<Integer, Double> fetchProductPrices(Connection conn) throws SQLException {
        Map<Integer, Double> prices = new HashMap<>();
        String sql = "SELECT product_id, price FROM products";
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) prices.put(rs.getInt(1), rs.getDouble(2));
        }
        return prices;
    }

    private int getMaxId(Connection conn, String table, String column) throws SQLException {
        String sql = "SELECT COALESCE(MAX(" + column + "), 0) FROM " + table;
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private void printFinalCounts(Connection conn) throws SQLException {
        System.out.println("\n────────────────────────────────");
        System.out.println("  FINAL ROW COUNTS");
        System.out.println("────────────────────────────────");
        String[] tables = {"categories","customers","products","orders","order_items","payments"};
        for (String t : tables) {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + t)) {
                rs.next();
                System.out.printf("  %-15s %,10d rows%n", t, rs.getLong(1));
            }
        }
        System.out.println("────────────────────────────────");
    }

    private void resyncSequences(Connection conn) throws SQLException {
        System.out.println("  Resyncing sequences...");
        String[] sequences = {
            "customers_customer_id_seq", "customers", "customer_id",
            "products_product_id_seq", "products", "product_id",
            "orders_order_id_seq", "orders", "order_id",
            "order_items_order_item_id_seq", "order_items", "order_item_id",
            "payments_payment_id_seq", "payments", "payment_id"
        };
        try (Statement st = conn.createStatement()) {
            for (int i = 0; i < sequences.length; i += 3) {
                String seq = sequences[i];
                String table = sequences[i + 1];
                String col = sequences[i + 2];
                st.execute("SELECT setval('" + seq + "', COALESCE((SELECT MAX(" + col + ") FROM " + table + "), 1))");
            }
        }
    }

    private static void configureLogging() {
        Logger root = Logger.getLogger("");
        root.setLevel(Level.WARNING);
        Logger.getLogger("com.epsilon.dba").setLevel(Level.INFO);
        for (Handler h : root.getHandlers()) {
            h.setLevel(Level.WARNING);
            h.setFormatter(new SimpleFormatter());
        }
    }
}
