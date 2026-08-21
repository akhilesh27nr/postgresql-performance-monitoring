# DBA Troubleshooting Guide
## PostgreSQL Database Performance & Monitoring System

---

## Overview

This guide describes real DBA investigation workflows using the monitoring
queries in `sql/09_monitoring.sql` and the Java `PerformanceMonitor` tool.

---

## Scenario 1 — Slow Customer Order Lookup

### Symptoms
A customer service application is slow when looking up a customer's order history.
Response times exceed 5 seconds.

### Investigation

**Step 1: Identify the slow query**
```sql
SELECT pid, query_start, NOW() - query_start AS duration, query
FROM pg_stat_activity
WHERE state <> 'idle'
  AND NOW() - query_start > INTERVAL '2 seconds';
```

**Step 2: Run EXPLAIN ANALYZE on the problematic query**
```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT o.order_id, o.order_date, o.total_amount
FROM orders o
WHERE o.customer_id = 10500;
```

**Expected output before optimization:**
```
Seq Scan on orders  (cost=0.00..18456.80 rows=10 width=32)
                    (actual time=8.342..312.451 rows=10 loops=1)
  Filter: (customer_id = 10500)
  Rows Removed by Filter: 499990
Buffers: shared hit=234 read=5678
Planning Time: 0.089 ms
Execution Time: 312.891 ms
```

**Reading the plan:**
- `Seq Scan` = ALL rows read (500,000 rows examined for 10 results)
- `Rows Removed by Filter: 499990` = 99.998% of work was wasted
- `Buffers: shared read=5678` = significant disk I/O

**Step 3: Create the missing index**
```sql
CREATE INDEX CONCURRENTLY idx_orders_customer_id ON orders(customer_id);
ANALYZE orders;
```

**Step 4: Verify with EXPLAIN ANALYZE again**
```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT o.order_id, o.order_date, o.total_amount
FROM orders o
WHERE o.customer_id = 10500;
```

**Expected output after optimization:**
```
Index Scan using idx_orders_customer_id on orders
        (cost=0.42..88.95 rows=10 width=32)
        (actual time=0.031..0.089 rows=10 loops=1)
  Index Cond: (customer_id = 10500)
Buffers: shared hit=13 read=2
Planning Time: 0.112 ms
Execution Time: 0.127 ms
```

**Result:** ~2,500× faster. Index Scan reads only 13 buffers instead of 5,912.

**Lesson learned:** PostgreSQL does NOT automatically index FK columns.
Always index FK columns on large tables.

---

## Scenario 2 — High CPU Query

### Symptoms
Database CPU is elevated. Application reports are slow.

### Investigation

**Step 1: Identify top queries by total CPU consumption**
```sql
SELECT
    calls,
    ROUND(total_exec_time::NUMERIC, 0) AS total_ms,
    ROUND(mean_exec_time::NUMERIC, 0) AS mean_ms,
    LEFT(query, 100) AS query_text
FROM pg_stat_statements
ORDER BY total_exec_time DESC
LIMIT 10;
```

**Why total_exec_time, not mean_exec_time?**
A query that takes 1ms each time but runs 1 million times contributes
1,000,000ms of total CPU — far more than a 5-second query running once.
Optimizing high-total-time queries reduces overall database load.

**Step 2: Investigate the highest-total-time query**
```sql
EXPLAIN (ANALYZE, BUFFERS)
<paste the query from pg_stat_statements>;
```

**Step 3: Look for:**
- Sequential scans on large tables
- Sort operations without supporting indexes
- Large in-memory hash joins (high `work_mem` usage)
- Nested loops on large datasets

**Step 4: Optimize with appropriate indexes, query rewrites, or statistics updates**
```sql
ANALYZE <table_name>;  -- Refresh planner statistics first
```

---

## Scenario 3 — Blocked Transaction

### Symptoms
Application connections time out. Requests stack up.

### Investigation

**Step 1: Identify blocked sessions**
```sql
SELECT
    blocked.pid         AS blocked_pid,
    blocked.query       AS blocked_query,
    blocking.pid        AS blocking_pid,
    blocking.query      AS blocking_query,
    NOW() - blocked.query_start AS waiting_duration
FROM pg_stat_activity blocked
JOIN pg_locks bl ON bl.pid = blocked.pid AND NOT bl.granted
JOIN pg_locks kl ON kl.locktype = bl.locktype
    AND kl.granted AND kl.pid <> bl.pid
    AND kl.relation IS NOT DISTINCT FROM bl.relation
JOIN pg_stat_activity blocking ON blocking.pid = kl.pid
WHERE blocked.datname = current_database();
```

**Step 2: Understand the blocking query**
Examine what the blocking session is doing and why it holds a lock.

```sql
SELECT pid, state, query_start, query
FROM pg_stat_activity
WHERE pid = <blocking_pid>;
```

**Step 3: Determine the root cause**
Common causes:
- Long-running transaction left open by application bug
- Forgotten BEGIN; (transaction not committed or rolled back)
- Deadlock (both sessions waiting for each other)

**Step 4: Resolution workflow**
```text
Detect blocked query
        ↓
Identify blocking PID
        ↓
Inspect blocking query (is it legitimate or stuck?)
        ↓
Contact the application team (preferred) OR terminate carefully
        ↓
Verify system recovery
```

**IMPORTANT:** Do NOT automatically terminate sessions without investigation.
Terminating a legitimate long-running import or report may cause data loss.

If escalation is required and the session is truly stuck:
```sql
-- Soft cancel (tries to cancel the current query, not the connection)
SELECT pg_cancel_backend(<blocking_pid>);

-- Hard terminate (closes the connection — use only as last resort)
SELECT pg_terminate_backend(<blocking_pid>);
```

**Prevention:**
- Set `statement_timeout` to catch runaway queries
- Set `lock_timeout` to fail fast on lock waits
- Ensure application code always commits or rolls back transactions

---

## Scenario 4 — High Dead Tuples

### Symptoms
Table sizes grow unexpectedly. Queries become slower over time.

### Investigation

**Step 1: Check dead tuple counts**
```sql
SELECT
    relname,
    n_live_tup,
    n_dead_tup,
    ROUND(n_dead_tup::NUMERIC / NULLIF(n_live_tup + n_dead_tup, 0) * 100, 1) AS dead_pct,
    last_autovacuum,
    last_autoanalyze
FROM pg_stat_user_tables
ORDER BY n_dead_tup DESC;
```

**What are dead tuples?**
PostgreSQL uses MVCC (Multi-Version Concurrency Control) for transaction isolation.
When a row is updated or deleted, the old version is not immediately removed —
it is marked as "dead" and remains until VACUUM reclaims the space.

High dead tuple counts indicate:
1. Autovacuum is not running frequently enough for this table's update rate
2. A long-running transaction is preventing VACUUM from removing old versions

**Step 2: Check autovacuum is running**
```sql
SELECT relname, last_autovacuum, autovacuum_count
FROM pg_stat_user_tables
WHERE relname = 'orders'
ORDER BY last_autovacuum DESC NULLS LAST;
```

**Step 3: Manual vacuum if needed (for immediate relief)**
```sql
-- Manual vacuum — runs outside autovacuum schedule
VACUUM ANALYZE orders;

-- Aggressive vacuum — reclaims more space (blocks briefly)
VACUUM (VERBOSE, ANALYZE) orders;
```

**NEVER do this as a fix:** `ALTER TABLE orders SET (autovacuum_enabled = false);`
Disabling autovacuum causes dead tuples to accumulate indefinitely.

**Prevention:**
- Tune `autovacuum_vacuum_scale_factor` for high-update tables
- Monitor dead tuple ratio regularly (should stay below 10%)

---

## Scenario 5 — Low Cache Hit Ratio

### Symptoms
Database I/O is high. Queries are slower than expected even with indexes.

### Investigation

**Step 1: Check the cache hit ratio**
```sql
SELECT
    datname,
    blks_hit,
    blks_read,
    ROUND(blks_hit::NUMERIC / NULLIF(blks_hit + blks_read, 0) * 100, 2) AS cache_hit_pct
FROM pg_stat_database
WHERE datname = current_database();
```

**Target:** ≥ 99% for OLTP workloads. Below 90% is a red flag.

**Step 2: Identify tables causing most disk reads**
```sql
SELECT relname, heap_blks_read, heap_blks_hit,
    ROUND(heap_blks_hit::NUMERIC / NULLIF(heap_blks_read + heap_blks_hit, 0) * 100, 2) AS cache_pct
FROM pg_statio_user_tables
ORDER BY heap_blks_read DESC;
```

**Step 3: Diagnose the root cause**

| Cause | Symptom | Solution |
|-------|---------|----------|
| Working set larger than shared_buffers | All tables show low cache_pct | Increase shared_buffers (needs restart) |
| Sequential scans on large tables | Specific tables show high heap_blks_read | Add indexes, or partition large tables |
| One-time bulk load | Low cache_pct immediately after data load | Normal — cache warms up over time |
| Insufficient OS page cache | System-level disk I/O high | More RAM |

**Step 4: Check for sequential scans driving cache pressure**
```sql
SELECT relname, seq_scan, seq_tup_read,
    ROUND(seq_tup_read::NUMERIC / NULLIF(seq_scan, 0), 0) AS avg_rows_per_scan
FROM pg_stat_user_tables
ORDER BY seq_tup_read DESC;
```

Large `seq_tup_read` values indicate tables being fully scanned frequently.
Each sequential scan evicts index pages from shared_buffers — hurting other queries.

**Important:** Do NOT immediately tune `shared_buffers` without investigation.
The underlying issue may be missing indexes causing unnecessary sequential scans.
Fix the query patterns first, then tune memory if the ratio is still low.

**Step 5: Memory tuning (only after Step 4)**

If the working set genuinely exceeds `shared_buffers`:
```sql
-- Check current shared_buffers setting
SHOW shared_buffers;
SHOW effective_cache_size;
```

Consider increasing `shared_buffers` to 25–40% of available RAM.
This requires a PostgreSQL restart.
