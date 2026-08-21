# Architecture
## PostgreSQL Database Performance & Monitoring System

---

## System Architecture

```
┌─────────────────────────────────────────────────────┐
│                Java DBA Tools (JDBC)                │
│                                                     │
│  GenerateData    → Bulk data loading via COPY       │
│  ValidateData    → Integrity checks                 │
│  PerformanceMonitor → Health reports                │
│  QueryBenchmark  → Before/after timing              │
│  Backup          → pg_dump automation               │
│  Restore         → pg_restore with safety guard     │
└──────────────────────┬──────────────────────────────┘
                       │ JDBC (TCP 5432)
                       ▼
┌─────────────────────────────────────────────────────┐
│              PostgreSQL 16 (Docker)                 │
│                                                     │
│  Schema:  categories, customers, products           │
│           orders, order_items, payments             │
│                                                     │
│  Extensions: pg_stat_statements                     │
│  Config:     postgresql.conf (tuned)                │
└──────────────────────┬──────────────────────────────┘
                       │ Volume mount
                       ▼
┌─────────────────────────────────────────────────────┐
│         Docker Named Volume (pgdata)                │
│         Persistent across container restarts        │
└─────────────────────────────────────────────────────┘
```

---

## Component Roles

| Component | Technology | Role |
|-----------|-----------|------|
| PostgreSQL 16 | Docker container | Database engine |
| `01_schema.sql` | SQL | Table definitions, roles, triggers |
| `02_constraints.sql` | SQL | Constraint documentation and tests |
| `03_indexes.sql` | SQL | Performance index strategy |
| `04_seed_data.sql` | SQL | Static reference data |
| `05_complex_queries.sql` | SQL | 10 DBA reporting queries |
| `06_transactions.sql` | SQL | ACID + concurrency demos |
| `07_slow_queries.sql` | SQL | Baseline measurements |
| `08_optimization.sql` | SQL | 5 optimization case studies |
| `09_monitoring.sql` | SQL | pg_stat_* view queries |
| `10_backup_restore.sql` | SQL | Backup/restore reference |
| `GenerateData.java` | Java + JDBC | Bulk data via COPY FROM STDIN |
| `ValidateData.java` | Java + JDBC | 17 integrity checks |
| `PerformanceMonitor.java` | Java + JDBC | Live health reports |
| `QueryBenchmark.java` | Java + JDBC | Before/after timing |
| `Backup.java` | Java + ProcessBuilder | pg_dump automation |
| `Restore.java` | Java + ProcessBuilder | pg_restore with safety |
| `DatabaseIntegrationTest.java` | Java + JUnit 5 | Automated test suite |

---

## Data Flow

```
docker compose up -d
        ↓
PostgreSQL starts → runs sql/01-04 as init scripts
        ↓
mvn exec:java GenerateData
        ↓ (JDBC CopyManager — bulk COPY FROM STDIN)
PostgreSQL → 50K customers, 500K orders, 1M+ items
        ↓
mvn exec:java ValidateData
        ↓ (17 integrity checks via JDBC queries)
Validation report (exit 0 = PASS)
        ↓
mvn exec:java QueryBenchmark
        ↓ (EXPLAIN ANALYZE captured, times measured)
benchmarks/before/*.txt + benchmarks/after/*.txt
        ↓
mvn exec:java PerformanceMonitor
        ↓ (pg_stat_* views queried via JDBC)
monitoring/sample_reports/health_report_*.txt
        ↓
mvn exec:java Backup
        ↓ (ProcessBuilder → pg_dump)
backups/ecommerce_db_YYYY-MM-DD_HHmmss.dump
```
