-- =============================================================================
-- 09_monitoring.sql — PostgreSQL Database Monitoring Queries
-- PostgreSQL Database Performance & Monitoring System
-- =============================================================================
-- These queries are used by PerformanceMonitor.java to generate health reports.
-- They can also be run directly in psql for ad-hoc DBA investigation.
--
-- Views used:
--   pg_stat_activity        — running sessions and queries
--   pg_stat_database        — database-level statistics
--   pg_stat_user_tables     — table-level access and maintenance stats
--   pg_stat_user_indexes    — index usage statistics
--   pg_locks                — lock information
--   pg_stat_statements      — per-query execution statistics (requires extension)
-- =============================================================================

-- =============================================================================
-- SECTION 1: CONNECTION MONITORING
-- =============================================================================

-- Active connections summary by state
SELECT
    state,
    COUNT(*)                                        AS connection_count,
    MAX(NOW() - state_change)                       AS longest_in_state
FROM pg_stat_activity
WHERE datname = current_database()
GROUP BY state
ORDER BY connection_count DESC;

-- Detailed view of non-idle connections
SELECT
    pid,
    usename                                         AS username,
    application_name,
    client_addr,
    state,
    wait_event_type,
    wait_event,
    NOW() - query_start                             AS query_duration,
    LEFT(query, 120)                                AS query_preview
FROM pg_stat_activity
WHERE datname = current_database()
  AND state <> 'idle'
  AND pid <> pg_backend_pid()        -- Exclude this monitoring query itself
ORDER BY query_duration DESC NULLS LAST;

-- =============================================================================
-- SECTION 2: LONG-RUNNING QUERY DETECTION
-- =============================================================================
-- Configurable threshold: change INTERVAL '5 seconds' as needed.
-- Long-running queries are a common source of lock contention and CPU spikes.

SELECT
    pid,
    usename                                         AS username,
    state,
    wait_event_type,
    wait_event,
    query_start,
    NOW() - query_start                             AS duration,
    LEFT(query, 200)                                AS query_text
FROM pg_stat_activity
WHERE datname = current_database()
  AND state <> 'idle'
  AND NOW() - query_start > INTERVAL '5 seconds'
  AND pid <> pg_backend_pid()
ORDER BY duration DESC;

-- =============================================================================
-- SECTION 3: LOCK AND BLOCKING DETECTION
-- =============================================================================
-- Identifies which sessions are blocking which other sessions.
-- A blocking session holds a lock that a blocked session is waiting for.

SELECT
    blocked.pid                                     AS blocked_pid,
    blocked.usename                                 AS blocked_user,
    blocked.query_start                             AS blocked_query_start,
    NOW() - blocked.query_start                     AS blocked_duration,
    LEFT(blocked.query, 120)                        AS blocked_query,

    blocking.pid                                    AS blocking_pid,
    blocking.usename                                AS blocking_user,
    blocking.query_start                            AS blocking_query_start,
    LEFT(blocking.query, 120)                       AS blocking_query,

    lock_info.locktype,
    lock_info.mode                                  AS lock_mode
FROM pg_stat_activity AS blocked
JOIN pg_locks AS blocked_lock
    ON blocked_lock.pid = blocked.pid
    AND NOT blocked_lock.granted           -- This lock is being waited for
JOIN pg_locks AS blocking_lock
    ON blocking_lock.locktype = blocked_lock.locktype
    AND blocking_lock.database IS NOT DISTINCT FROM blocked_lock.database
    AND blocking_lock.relation IS NOT DISTINCT FROM blocked_lock.relation
    AND blocking_lock.page IS NOT DISTINCT FROM blocked_lock.page
    AND blocking_lock.tuple IS NOT DISTINCT FROM blocked_lock.tuple
    AND blocking_lock.virtualxid IS NOT DISTINCT FROM blocked_lock.virtualxid
    AND blocking_lock.transactionid IS NOT DISTINCT FROM blocked_lock.transactionid
    AND blocking_lock.classid IS NOT DISTINCT FROM blocked_lock.classid
    AND blocking_lock.objid IS NOT DISTINCT FROM blocked_lock.objid
    AND blocking_lock.objsubid IS NOT DISTINCT FROM blocked_lock.objsubid
    AND blocking_lock.granted               -- Blocking session HAS the lock
    AND blocking_lock.pid <> blocked_lock.pid
JOIN pg_stat_activity AS blocking
    ON blocking.pid = blocking_lock.pid
JOIN pg_locks AS lock_info
    ON lock_info.pid = blocked.pid
    AND NOT lock_info.granted
WHERE blocked.datname = current_database()
ORDER BY blocked_duration DESC NULLS LAST;

-- =============================================================================
-- SECTION 4: DATABASE SIZE
-- =============================================================================

-- Database size
SELECT
    datname                                         AS database_name,
    pg_size_pretty(pg_database_size(datname))       AS database_size,
    pg_database_size(datname)                       AS size_bytes
FROM pg_database
WHERE datname = current_database();

-- Table sizes (top 20 by total size)
SELECT
    schemaname,
    tablename,
    pg_size_pretty(pg_total_relation_size(schemaname||'.'||tablename))  AS total_size,
    pg_size_pretty(pg_relation_size(schemaname||'.'||tablename))        AS table_size,
    pg_size_pretty(pg_indexes_size(schemaname||'.'||tablename))         AS index_size,
    pg_total_relation_size(schemaname||'.'||tablename)                  AS total_bytes
FROM pg_tables
WHERE schemaname = 'public'
ORDER BY total_bytes DESC
LIMIT 20;

-- Index sizes
SELECT
    schemaname,
    tablename,
    indexname,
    pg_size_pretty(pg_relation_size(indexrelid))    AS index_size,
    pg_relation_size(indexrelid)                    AS size_bytes
FROM pg_stat_user_indexes
ORDER BY size_bytes DESC;

-- =============================================================================
-- SECTION 5: CACHE HIT RATIO
-- =============================================================================
-- Cache hit ratio measures how often PostgreSQL finds data in shared_buffers
-- (in memory) vs reading from disk.
-- Target: >= 99% for an OLTP workload with properly sized shared_buffers.
-- Below 95%: investigate shared_buffers sizing and sequential scans.

SELECT
    datname                                         AS database_name,
    blks_hit                                        AS cache_hits,
    blks_read                                       AS disk_reads,
    CASE
        WHEN (blks_hit + blks_read) = 0 THEN NULL
        ELSE ROUND(blks_hit::NUMERIC / (blks_hit + blks_read) * 100, 2)
    END                                             AS cache_hit_ratio_pct,
    xact_commit                                     AS committed_transactions,
    xact_rollback                                   AS rolled_back_transactions,
    deadlocks
FROM pg_stat_database
WHERE datname = current_database();

-- Per-table cache hit ratio
SELECT
    relname                                         AS table_name,
    heap_blks_hit                                   AS cache_hits,
    heap_blks_read                                  AS disk_reads,
    CASE
        WHEN (heap_blks_hit + heap_blks_read) = 0 THEN NULL
        ELSE ROUND(heap_blks_hit::NUMERIC / (heap_blks_hit + heap_blks_read) * 100, 2)
    END                                             AS cache_hit_ratio_pct
FROM pg_statio_user_tables
WHERE (heap_blks_hit + heap_blks_read) > 0
ORDER BY disk_reads DESC;

-- =============================================================================
-- SECTION 6: TABLE STATISTICS (Autovacuum and Dead Tuples)
-- =============================================================================
-- Dead tuples accumulate from UPDATE and DELETE operations (MVCC).
-- Autovacuum reclaims dead tuple space. High dead tuple counts indicate:
--   1. Autovacuum is not keeping up with the write rate
--   2. autovacuum settings may need tuning
--   3. Manual VACUUM may be appropriate during a maintenance window

SELECT
    relname                                         AS table_name,
    n_live_tup                                      AS live_tuples,
    n_dead_tup                                      AS dead_tuples,
    CASE
        WHEN (n_live_tup + n_dead_tup) = 0 THEN 0
        ELSE ROUND(n_dead_tup::NUMERIC / (n_live_tup + n_dead_tup) * 100, 2)
    END                                             AS dead_tuple_pct,
    last_vacuum,
    last_autovacuum,
    last_analyze,
    last_autoanalyze,
    n_mod_since_analyze                             AS rows_changed_since_analyze,
    seq_scan,
    seq_tup_read                                    AS seq_rows_read,
    idx_scan,
    idx_tup_fetch                                   AS idx_rows_fetched
FROM pg_stat_user_tables
ORDER BY n_dead_tup DESC;

-- =============================================================================
-- SECTION 7: INDEX USAGE STATISTICS
-- =============================================================================
-- Identifies unused and low-usage indexes — candidates for removal.
-- Indexes with idx_scan = 0 (after the database has been running under load)
-- are consuming storage and write overhead with no read benefit.

SELECT
    schemaname,
    tablename,
    indexname,
    idx_scan                                        AS times_scanned,
    idx_tup_read                                    AS tuples_read,
    idx_tup_fetch                                   AS tuples_fetched,
    pg_size_pretty(pg_relation_size(indexrelid))    AS index_size
FROM pg_stat_user_indexes
ORDER BY idx_scan ASC, pg_relation_size(indexrelid) DESC;

-- =============================================================================
-- SECTION 8: SEQUENTIAL SCAN ANALYSIS
-- =============================================================================
-- Tables with high seq_scan counts and high seq_tup_read may benefit from
-- indexes (if the queries are selective) or may indicate appropriate full
-- table scans (for low-selectivity analytical queries).

SELECT
    relname                                         AS table_name,
    seq_scan,
    seq_tup_read,
    idx_scan,
    idx_tup_fetch,
    CASE
        WHEN seq_scan = 0 THEN 'No sequential scans'
        ELSE ROUND(seq_tup_read::NUMERIC / seq_scan, 0)::TEXT || ' avg rows per seq scan'
    END                                             AS seq_scan_analysis
FROM pg_stat_user_tables
ORDER BY seq_scan DESC;

-- =============================================================================
-- SECTION 9: pg_stat_statements — Top Slow Queries
-- =============================================================================
-- Requires: shared_preload_libraries = 'pg_stat_statements' (see postgresql.conf)
-- Tracks cumulative execution statistics for every distinct query pattern.
-- High total_exec_time = queries consuming the most total CPU/IO.
-- High mean_exec_time  = individually slow queries.

SELECT
    calls,
    ROUND(total_exec_time::NUMERIC, 2)              AS total_exec_ms,
    ROUND(mean_exec_time::NUMERIC, 2)               AS mean_exec_ms,
    ROUND(min_exec_time::NUMERIC, 2)                AS min_exec_ms,
    ROUND(max_exec_time::NUMERIC, 2)                AS max_exec_ms,
    rows,
    ROUND(stddev_exec_time::NUMERIC, 2)             AS stddev_ms,
    LEFT(query, 150)                                AS query_text
FROM pg_stat_statements
WHERE dbid = (SELECT oid FROM pg_database WHERE datname = current_database())
ORDER BY total_exec_time DESC
LIMIT 20;

-- Reset statistics (use sparingly — wipes accumulated data):
-- SELECT pg_stat_statements_reset();

-- =============================================================================
-- SECTION 10: VACUUM AND AUTOVACUUM STATUS
-- =============================================================================

SELECT
    schemaname,
    tablename,
    last_vacuum,
    last_autovacuum,
    vacuum_count,
    autovacuum_count,
    last_analyze,
    last_autoanalyze,
    analyze_count,
    autoanalyze_count
FROM pg_stat_user_tables
ORDER BY last_autovacuum ASC NULLS FIRST;
