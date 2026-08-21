-- =============================================================================
-- 10_backup_restore.sql — Backup and Restore Reference
-- PostgreSQL Database Performance & Monitoring System
-- =============================================================================
-- This file documents and demonstrates PostgreSQL backup/restore procedures.
-- Actual execution is handled by Backup.java and Restore.java using
-- ProcessBuilder to invoke pg_dump / pg_restore.
--
-- Run these commands from a shell (outside psql).
-- =============================================================================

-- =============================================================================
-- SECTION 1: pg_dump — Logical Backup
-- =============================================================================
-- pg_dump creates a logical backup of the database.
-- It is NOT a physical backup (pg_basebackup is used for physical backups).
--
-- Logical backup characteristics:
--   + Works across PostgreSQL versions (useful for upgrades)
--   + Can backup individual tables, schemas, or the whole database
--   + Human-readable (plain SQL format) or binary (custom/directory format)
--   - Does NOT backup server-level settings (pg_hba.conf, postgresql.conf)
--   - Does NOT backup server-level roles (use pg_dumpall for those)
--   - Slower to restore than physical backup for very large databases
-- =============================================================================

-- ─── Custom format backup (recommended for pg_restore) ─────────────────────
-- Custom format is compressed, parallel-restorable, and filterable.
-- Use this for routine backups.
/*
pg_dump \
  --host=localhost \
  --port=5432 \
  --username=pgadmin \
  --dbname=ecommerce_db \
  --format=custom \
  --compress=9 \
  --file=backups/ecommerce_db_$(date +%Y-%m-%d_%H%M%S).dump \
  --verbose
*/

-- ─── Plain SQL format backup (human-readable, for inspection/archival) ──────
-- Plain format creates a SQL script that can be run with psql.
-- Useful for inspecting backup content, but slower to restore.
/*
pg_dump \
  --host=localhost \
  --port=5432 \
  --username=pgadmin \
  --dbname=ecommerce_db \
  --format=plain \
  --file=backups/ecommerce_db_$(date +%Y-%m-%d_%H%M%S).sql \
  --verbose
*/

-- ─── Backup specific tables only ────────────────────────────────────────────
/*
pg_dump \
  --host=localhost \
  --port=5432 \
  --username=pgadmin \
  --dbname=ecommerce_db \
  --format=custom \
  --table=customers \
  --table=orders \
  --file=backups/customers_orders_$(date +%Y-%m-%d_%H%M%S).dump
*/

-- ─── Schema-only backup (no data) ───────────────────────────────────────────
/*
pg_dump \
  --host=localhost \
  --port=5432 \
  --username=pgadmin \
  --dbname=ecommerce_db \
  --schema-only \
  --format=plain \
  --file=backups/schema_only_$(date +%Y-%m-%d_%H%M%S).sql
*/

-- =============================================================================
-- SECTION 2: pg_restore — Restore from Backup
-- =============================================================================
-- pg_restore works with custom, directory, and tar format backups.
-- For plain SQL format, use psql instead.
-- =============================================================================

-- ─── Full restore to an existing (empty) database ───────────────────────────
/*
pg_restore \
  --host=localhost \
  --port=5432 \
  --username=pgadmin \
  --dbname=ecommerce_db_restored \
  --verbose \
  --clean \                     # Drop objects before creating (idempotent)
  --if-exists \                 # Don't error if objects don't exist during clean
  backups/ecommerce_db_YYYYMMDD.dump
*/

-- ─── Parallel restore (faster for large databases) ──────────────────────────
/*
pg_restore \
  --host=localhost \
  --port=5432 \
  --username=pgadmin \
  --dbname=ecommerce_db_restored \
  --jobs=4 \                    # Use 4 parallel workers
  --verbose \
  backups/ecommerce_db_YYYYMMDD.dump
*/

-- ─── Restore plain SQL backup via psql ──────────────────────────────────────
/*
psql \
  --host=localhost \
  --port=5432 \
  --username=pgadmin \
  --dbname=ecommerce_db_restored \
  --file=backups/ecommerce_db_YYYYMMDD.sql
*/

-- =============================================================================
-- SECTION 3: Restore Verification Queries
-- =============================================================================
-- Run these AFTER restore to verify the database is complete and consistent.

-- Row counts (compare with original database)
SELECT
    'categories'  AS table_name, COUNT(*) AS row_count FROM categories
UNION ALL
SELECT 'customers',  COUNT(*) FROM customers
UNION ALL
SELECT 'products',   COUNT(*) FROM products
UNION ALL
SELECT 'orders',     COUNT(*) FROM orders
UNION ALL
SELECT 'order_items',COUNT(*) FROM order_items
UNION ALL
SELECT 'payments',   COUNT(*) FROM payments
ORDER BY table_name;

-- Verify foreign key integrity post-restore
SELECT
    COUNT(*) AS orphaned_order_items_no_order
FROM order_items oi
LEFT JOIN orders o ON o.order_id = oi.order_id
WHERE o.order_id IS NULL;

SELECT
    COUNT(*) AS orphaned_payments_no_order
FROM payments p
LEFT JOIN orders o ON o.order_id = p.order_id
WHERE o.order_id IS NULL;

-- Verify indexes exist
SELECT
    tablename,
    indexname,
    indexdef
FROM pg_indexes
WHERE schemaname = 'public'
ORDER BY tablename, indexname;

-- Verify extensions
SELECT extname, extversion FROM pg_extension;

-- =============================================================================
-- SECTION 4: Backup Strategy Documentation
-- =============================================================================

/*
WHAT IS BACKED UP:
  - All tables and their data
  - Indexes (recreated from DDL, not raw pages)
  - Constraints
  - Functions and triggers
  - Sequences (and their current values)
  - Comments

WHAT IS NOT BACKED UP by pg_dump (database-level):
  - Server roles (use pg_dumpall --globals-only)
  - Server configuration (postgresql.conf, pg_hba.conf)
  - Tablespace definitions

WHERE BACKUPS ARE STORED:
  - Local: backups/ directory (configured by BACKUP_DIR env var)
  - Production recommendation: offsite storage (S3, GCS, Azure Blob, tape)
  - Never store backups only on the same server as the database

BACKUP TESTING:
  - A backup that has never been tested is not a backup.
  - Restore procedure: monthly practice restore to a test database
  - Verify row counts, FK integrity, and application functionality
  - Document restore time for RTO (Recovery Time Objective) planning

BACKUP RETENTION:
  - Keep daily backups for 7 days
  - Keep weekly backups for 4 weeks
  - Keep monthly backups for 12 months
  - Adjust based on data change rate and compliance requirements

WHY BACKUPS SHOULD BE TESTED:
  - Backup files can become corrupted silently
  - pg_restore version compatibility must be verified
  - Restore time must be known before a real incident occurs
  - Application behavior with restored data must be verified
*/
