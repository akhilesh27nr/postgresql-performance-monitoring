# Monitoring Guide
## PostgreSQL Database Performance & Monitoring System

---

## Overview

The monitoring system collects live metrics from PostgreSQL statistics views
via JDBC and produces a formatted health report. All values come from the
actual database — nothing is hardcoded.

Run: `mvn exec:java -Dexec.mainClass=com.epsilon.dba.PerformanceMonitor`

---

## Statistics Views Used

| View | Purpose |
|------|---------|
| `pg_stat_activity` | Active sessions, queries, state, wait events |
| `pg_stat_database` | Per-database cache hits, transactions, deadlocks |
| `pg_stat_user_tables` | Table-level seq scans, dead tuples, vacuum stats |
| `pg_stat_user_indexes` | Index usage counts, idle indexes |
| `pg_statio_user_tables` | Buffer hits vs disk reads per table |
| `pg_locks` | Current locks and blocking relationships |
| `pg_stat_statements` | Per-query execution statistics (requires extension) |

---

## Key Metrics Explained

### Cache Hit Ratio

```sql
SELECT ROUND(blks_hit::NUMERIC / (blks_hit + blks_read) * 100, 2) AS cache_hit_pct
FROM pg_stat_database WHERE datname = current_database();
```

| Ratio | Assessment |
|-------|-----------|
| ≥ 99% | Excellent — data is well-cached |
| 95–99% | Good |
| 90–95% | Fair — investigate sequential scans |
| < 90% | Poor — check shared_buffers and index usage |

### Dead Tuples

Dead tuples accumulate from `UPDATE` and `DELETE` operations (MVCC mechanism).
Autovacuum reclaims them automatically. High counts indicate:
- Autovacuum running less frequently than needed
- A long-running transaction preventing cleanup

Monitor with: `SELECT relname, n_dead_tup, last_autovacuum FROM pg_stat_user_tables`

### Long-Running Queries

Configurable via `SLOW_QUERY_THRESHOLD_SECONDS` env var (default: 5 seconds).

```sql
SELECT pid, query, NOW() - query_start AS duration
FROM pg_stat_activity
WHERE state <> 'idle'
  AND NOW() - query_start > INTERVAL '5 seconds';
```

### pg_stat_statements

Requires `shared_preload_libraries = 'pg_stat_statements'` (configured in postgresql.conf).
Tracks cumulative execution stats for every distinct query pattern.

High `total_exec_time` = most CPU-consuming queries → optimize these first.
High `mean_exec_time` = individually slow queries → often have missing indexes.

---

## Sample Health Report

```
════════════════════════════════════════════════════════════
  POSTGRESQL DATABASE HEALTH REPORT
  Database:  ecommerce_db
  Generated: 2026-08-20 16:45:00
════════════════════════════════════════════════════════════

  CONNECTIONS
  ────────────────────────────────────────────────────────
  Active:       4
  Idle:         8
  Total:        12 / 100

  DATABASE SIZE
  ────────────────────────────────────────────────────────
  Total:        1.8 GB

  CACHE HIT RATIO
  ────────────────────────────────────────────────────────
  Cache Hit:    98.73%  [GOOD]
  Buffer Hits:  4,234,891
  Disk Reads:   54,892

  LONG-RUNNING QUERIES
  ────────────────────────────────────────────────────────
  None (threshold: 5s)

  BLOCKING SESSIONS
  ────────────────────────────────────────────────────────
  None (no blocking sessions detected)

  OVERALL HEALTH: ✓ GOOD
════════════════════════════════════════════════════════════
```

---

## Lock Monitoring Workflow

When blocking is detected:
```
1. Identify blocked PID and blocking PID
2. Examine what the blocking query is doing
3. Determine if it's a legitimate long operation or a stuck transaction
4. Contact application team (preferred resolution)
5. If necessary: pg_cancel_backend() or pg_terminate_backend()
6. Verify system recovery
```

**Never automatically terminate sessions.**
