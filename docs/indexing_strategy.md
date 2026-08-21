# Indexing Strategy
## PostgreSQL Database Performance & Monitoring System

---

## Indexing Philosophy

> "An index is a trade-off: faster reads at the cost of slower writes and more storage."

The worst indexing strategy is indexing every column "just in case."
The best indexing strategy is indexing specifically for measured query patterns.

### Costs of Unnecessary Indexes

| Cost | Impact |
|------|--------|
| Write overhead | Every INSERT, UPDATE, DELETE must maintain ALL indexes on the table |
| Storage | Each index consumes disk space proportional to the indexed column(s) |
| Maintenance | VACUUM must clean up dead index entries |
| Planner confusion | Too many indexes can confuse the query planner |
| Cache pressure | Index pages compete with table pages for shared_buffers space |

### When Indexes Help

An index is beneficial when:
1. The query returns a **small fraction** of the table (high selectivity)
2. The column appears in `WHERE`, `JOIN ON`, `ORDER BY`, or `GROUP BY`
3. The benefit to read performance outweighs the write overhead

---

## Selectivity

**Selectivity** measures how many rows an index scan will skip.

A highly selective index narrows the result set dramatically:
- `WHERE customer_id = 10500` on 500K orders → returns ~10 rows → **high selectivity**
- `WHERE order_status = 'delivered'` → returns 60% of rows → **low selectivity**

Low-selectivity indexes are often ignored by the PostgreSQL planner in favor of sequential scans.

---

## Index Types Used in This Project

### B-tree Index (default)
Standard index for equality, range, and ORDER BY queries.
```sql
CREATE INDEX idx_orders_customer_id ON orders(customer_id);
```

### Composite Index
Index on multiple columns for queries that filter on both:
```sql
CREATE INDEX idx_orders_customer_date ON orders(customer_id, order_date);
```
**Column ordering rule:**
- Equality columns FIRST (`customer_id = ?`)
- Range columns LAST (`order_date >= ?`)
- The leading prefix is always usable; non-leading columns are not

### Partial Index
Index only a subset of rows — more efficient for high-frequency filtered subsets:
```sql
CREATE INDEX idx_payments_failed ON payments(order_id, payment_date)
WHERE payment_status = 'failed';
```
This index is smaller than a full index on `payment_status` and is used only
for queries that filter on `payment_status = 'failed'`.

---

## Index Inventory

| Index | Table | Columns | Type | Purpose |
|-------|-------|---------|------|---------|
| `idx_orders_customer_id` | orders | customer_id | B-tree | FK join, customer lookup |
| `idx_orders_order_date` | orders | order_date | B-tree | Date range queries, sort |
| `idx_orders_customer_date` | orders | (customer_id, order_date) | Composite | Multi-column filter queries |
| `idx_order_items_order_id` | order_items | order_id | B-tree | FK join (critical for 1M+ row table) |
| `idx_order_items_product_id` | order_items | product_id | B-tree | Product sales analysis |
| `idx_payments_order_id` | payments | order_id | B-tree | FK join |
| `idx_payments_failed` | payments | (order_id, payment_date) WHERE status='failed' | Partial | Failed payment reports |
| `idx_products_category_id` | products | category_id | B-tree | Category filtering |
| `idx_products_name` | products | product_name | B-tree | Name searches |

**Automatically created by PostgreSQL:**
- `customers_pkey` (customer_id) — implicit B-tree on PK
- `uq_customers_email` (email) — implicit B-tree on UNIQUE constraint
- Similar for all other PKs and UNIQUE constraints

---

## Why No Index on `order_status`?

`order_status` has only 7 possible values ('pending', 'confirmed', etc.).
Even if 10% of orders are 'cancelled', that's 50,000 rows in a 500K table.
PostgreSQL would often prefer a sequential scan for such low selectivity.

However, a **partial index** on a specific status value can help for very rare statuses:
```sql
CREATE INDEX idx_orders_failed_status
    ON orders(customer_id, order_date)
    WHERE order_status = 'cancelled';
-- Only cancelled orders — small index, useful for cancellation reports
```

---

## Index Monitoring

After running workloads, identify unused indexes:
```sql
SELECT indexname, tablename, idx_scan, pg_size_pretty(pg_relation_size(indexrelid))
FROM pg_stat_user_indexes
WHERE idx_scan = 0
ORDER BY pg_relation_size(indexrelid) DESC;
```

Indexes with `idx_scan = 0` after representative workload are candidates for removal.

---

## Index vs Sequential Scan Decision

PostgreSQL chooses between index scan and sequential scan based on:
1. **Cost estimate** — calculated using statistics from `pg_statistic`
2. **Selectivity** — how many rows the index predicate will return
3. **Buffer I/O cost** — `random_page_cost` vs `seq_page_cost`
4. **Cache state** — if data is already in `shared_buffers`, sequential scan cost drops

For small tables, PostgreSQL may always choose sequential scan regardless of indexes —
this is correct behavior (scanning 100 rows sequentially is faster than an index lookup).

---

## Creating Indexes in Production

For large tables in production environments, use `CONCURRENTLY` to avoid table locks:
```sql
-- Does NOT block reads or writes during index creation
-- Takes longer, but safe for production
CREATE INDEX CONCURRENTLY idx_orders_customer_id ON orders(customer_id);
```

Without `CONCURRENTLY`, `CREATE INDEX` takes a `ShareLock` that blocks all writes
to the table for the duration of the index build.
