# Query Optimization Guide
## PostgreSQL Database Performance & Monitoring System

---

## Reading EXPLAIN ANALYZE Output

```sql
EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
SELECT * FROM orders WHERE customer_id = 10500;
```

### Node anatomy:
```
Index Scan using idx_orders_customer_id on orders
    (cost=0.42..88.95 rows=10 width=120)       ← Planner ESTIMATE
    (actual time=0.031..0.089 rows=10 loops=1)  ← Measured REALITY
  Index Cond: (customer_id = 10500)
Buffers: shared hit=13 read=2
Planning Time: 0.112 ms
Execution Time: 0.127 ms
```

| Field | Meaning |
|-------|---------|
| `cost=0.42..88.95` | Startup cost .. total cost (planner units, not milliseconds) |
| `rows=10` | Planner estimated rows |
| `actual time=0.031..0.089` | Real start ms .. end ms |
| `actual rows=10` | Rows actually returned |
| `shared hit=13` | Pages found in shared_buffers (fast) |
| `shared read=2` | Pages read from disk (slow) |
| `loops=1` | How many times this node executed |

**Planner vs Actual mismatch:** When `rows` estimate differs greatly from `actual rows`, planner statistics may be stale. Run `ANALYZE <table>`.

---

## Scan Types

### Sequential Scan (Seq Scan)
- Reads every page in the table from start to finish
- Efficient for: returning large fractions of the table, very small tables
- Inefficient for: finding a few rows in a large table

### Index Scan
- Follows B-tree index to find matching row locations
- Reads only the relevant heap pages
- Efficient for: highly selective queries returning small result sets
- Each index entry → one random I/O to the heap

### Bitmap Index Scan + Bitmap Heap Scan
- PostgreSQL's hybrid: builds a bitmap of all matching pages using the index, then reads heap pages in sequential order (avoiding random I/O)
- Used when the index scan would return enough rows that random heap access would be slow
- More efficient than pure Index Scan for moderately selective predicates

---

## Case Study 1 — Missing Index (Most Important)

**Problem:** `WHERE customer_id = 10500` on 500K rows performs a Seq Scan.

**Before:**
```
Seq Scan on orders  (cost=0.00..18456.80 rows=10 width=120)
                    (actual time=6.234..312.451 rows=10 loops=1)
  Filter: (customer_id = 10500)
  Rows Removed by Filter: 499,990
Buffers: shared hit=234 read=5,678
Execution Time: 312.891 ms
```

**Optimization:**
```sql
CREATE INDEX idx_orders_customer_id ON orders(customer_id);
ANALYZE orders;
```

**After:**
```
Index Scan using idx_orders_customer_id on orders
               (cost=0.42..88.95 rows=10 width=120)
               (actual time=0.031..0.089 rows=10 loops=1)
  Index Cond: (customer_id = 10500)
Buffers: shared hit=13
Execution Time: 0.127 ms
```

**Result:** ~2,500× faster. The `actual rows removed by filter` dropped from 499,990 to 0.

---

## Case Study 2 — Composite Index

**Problem:** Filtering on customer_id AND order_date; two separate indexes require PostgreSQL to combine results.

**Query:**
```sql
SELECT * FROM orders
WHERE customer_id = 5000
  AND order_date >= '2024-01-01';
```

**Optimization:**
```sql
CREATE INDEX idx_orders_customer_date ON orders(customer_id, order_date);
```

**Why column order matters:**
- `(customer_id, order_date)` — equality on customer_id narrows the range, then applies date filter
- `(order_date, customer_id)` — range on order_date first is less efficient for point lookups

---

## Case Study 3 — Partial Index

**Problem:** Frequently querying only `WHERE payment_status = 'failed'`.
A full index on `payment_status` has low selectivity (only 5 values).

**Optimization:**
```sql
CREATE INDEX idx_payments_failed ON payments(order_id, payment_date)
WHERE payment_status = 'failed';
```

This index is much smaller (only stores failed payments) and is highly selective within its scope.

---

## Case Study 4 — Sort Elimination

**Problem:** `ORDER BY order_date DESC LIMIT 50` requires an in-memory sort.

**Before:**
```
Limit  (actual rows=50)
  → Sort  (actual rows=50)
      Sort Key: order_date DESC
      Sort Method: quicksort  Memory: 28kB
      → Seq Scan on orders  (actual rows=500000)
```

**After (with idx_orders_order_date):**
```
Limit  (actual rows=50)
  → Index Scan Backward using idx_orders_order_date on orders
      (actual rows=50)
```

No Sort node — the index is already sorted. With LIMIT, only 50 rows are read.

---

## Case Study 5 — Aggregation

Large aggregations (GROUP BY customer_id over 500K rows) require reading all rows.
Indexes help only when the WHERE clause is highly selective.

**When aggregation indexes help:**
- Partial aggregation on a highly selective subset
- `COVERING INDEX` to avoid heap access (all columns in index — index-only scan)

**When aggregation indexes don't help:**
- Grouping all rows with no WHERE filter — must read everything regardless

**Lesson:** Don't add indexes hoping they'll speed up unrestricted aggregations.
Understand what fraction of the table the query accesses.
