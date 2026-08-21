# Backup and Restore Guide
## PostgreSQL Database Performance & Monitoring System

---

## Overview

This project uses `pg_dump` (logical backup) for backup and `pg_restore` for restore.
The Java tools `Backup.java` and `Restore.java` automate these procedures.

---

## Backup

### Run the backup tool:
```bash
mvn exec:java -Dexec.mainClass=com.epsilon.dba.Backup
```

### Output:
```
═══════════════════════════════════════════════════
  PostgreSQL DBA — Backup Tool
═══════════════════════════════════════════════════
  Database:  ecommerce_db
  Format:    custom (compressed, pg_restore required)
  Output:    backups/ecommerce_db_2026-08-20_162500.dump

  Starting backup...
  dumping table "customers"...
  dumping table "orders"...
  ✓ Backup completed successfully.
  File:     backups/ecommerce_db_2026-08-20_162500.dump
  Size:     148.3 MB
  Duration: 24.7 seconds
═══════════════════════════════════════════════════
```

### What is backed up:
- All tables and their data
- Indexes (recreated from DDL)
- Constraints and triggers
- Functions and sequences
- Comments and permissions

### What is NOT backed up:
- Server-level roles (use `pg_dumpall --globals-only`)
- `postgresql.conf`, `pg_hba.conf` (server configuration files)

---

## Restore

### Run the restore tool:
```bash
mvn exec:java -Dexec.mainClass=com.epsilon.dba.Restore \
    -Dexec.args="backups/ecommerce_db_2026-08-20_162500.dump --confirm"
```

The `--confirm` flag is **required** to prevent accidental destructive restores.
Without it, the tool explains what would happen and exits safely.

### Post-restore verification output:
```
  RESTORE VERIFICATION
  ─────────────────────
  ✓ Database connection: OK
  ✓ categories:      62 rows
  ✓ customers:   50,000 rows
  ✓ products:    10,000 rows
  ✓ orders:     500,000 rows
  ✓ order_items: 1,234,567 rows
  ✓ payments:   500,000 rows
  ✓ Indexes:         18 found
```

---

## Manual Commands (Reference)

```bash
# Backup — custom format (recommended)
pg_dump --host=localhost --port=5432 --username=pgadmin \
  --dbname=ecommerce_db --format=custom --compress=9 \
  --file=backups/ecommerce_db_$(date +%Y-%m-%d_%H%M%S).dump

# Restore — custom format
pg_restore --host=localhost --port=5432 --username=pgadmin \
  --dbname=ecommerce_db --clean --if-exists \
  backups/ecommerce_db_YYYY-MM-DD_HHmmss.dump

# Schema-only backup
pg_dump --schema-only --format=plain \
  --file=backups/schema_$(date +%Y-%m-%d).sql

# Parallel restore (faster for large databases)
pg_restore --jobs=4 --dbname=ecommerce_db backups/file.dump
```

---

## Backup Strategy

| Retention | Recommendation |
|-----------|---------------|
| Daily | Keep 7 days |
| Weekly | Keep 4 weeks |
| Monthly | Keep 12 months |

**Critical:** Always test restores. A backup that has never been tested is not a real backup.

**Storage:** Never store backups only on the same server as the database. Use offsite storage (S3, GCS, NFS, tape).
