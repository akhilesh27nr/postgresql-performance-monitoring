# PostgreSQL Database Performance & Monitoring System

## 1. What is this project?
This project is a command-line PostgreSQL DBA assistant and performance benchmarking toolkit. It generates a realistic large-scale e-commerce database, validates data integrity, monitors database health, identifies slow queries, tests index optimizations using controlled before/after experiments, parses execution plans, inspects locks, and provides automated backup and restore capabilities.

## 2. Why was it built?
It was built to demonstrate production-oriented Database Administration (DBA) skills, specifically focusing on advanced PostgreSQL performance tuning, buffer cache analysis, and evidence-based query optimization.

## 3. What real-world DBA problem does it solve?
In production, blindly adding indexes based on slow query logs can lead to index bloat, degraded write performance, and cache pollution. This tool solves this by providing a scientifically sound, isolated benchmarking framework to *prove* whether an index materially improves a workload using real execution metrics, not just client-side timing.

## 4. Architecture
The project operates as a Java 21 CLI application connecting to a PostgreSQL 16 database via JDBC. It uses a modular design separating data generation, health monitoring, performance benchmarking, and backup management. 

## 5. Technologies
- **Java 21**: Core application logic.
- **PostgreSQL 16**: Relational database engine.
- **JDBC**: Database connectivity.
- **Docker & Docker Compose**: Isolated environment provisioning.
- **Maven**: Build and dependency management.
- **JUnit 5**: Integration testing.

## 6. PostgreSQL Components Used
- `pg_stat_activity`
- `pg_stat_database`
- `pg_stat_user_tables`
- `pg_stat_user_indexes`
- `pg_stat_statements`
- `pg_locks`
- `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)`
- `pg_dump` and `pg_restore`

## 7. Database Schema
A normalized e-commerce schema consisting of:
- `customers`
- `products`
- `orders`
- `order_items`
- `payments`

## 8. Dataset Scale
The system generates a realistic dataset to ensure optimizer behavior matches production:
- Customers: 50,000
- Products: 10,000
- Orders: 500,000
- Order Items: ~1,500,000
- Payments: 500,000

## 9. Data Validation
Includes automated checks to verify data integrity, foreign key constraints, and expected data distributions after generation.

## 10. Health Monitoring
Monitors cache hit ratios, active connections, dead tuples (vacuum health), deadlocks, and transaction commit/rollback rates.

## 11. Performance Monitoring
Tracks aggregate sequence scans, index scans, rows fetched via indexes, and identifies slow or blocking queries using `pg_stat_activity`.

## 12. Query Benchmarking
The core feature: a framework that runs specific workload queries in a controlled loop, capturing detailed PostgreSQL execution metrics before and after an index is created.

## 13. EXPLAIN ANALYZE
Relies entirely on `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` for its performance evidence. It parses JSON plans to extract true PostgreSQL Planning Time, Execution Time, scan types, join types, and buffer usage.

## 14. Index Optimization
Automatically classifies optimizations into four categories based on PostgreSQL execution time and structural plan changes:
- `OPTIMIZED`
- `NO MATERIAL CHANGE`
- `REGRESSED`
- `INCONCLUSIVE`

## 15. Buffer Hits vs Reads
A **buffer hit** means PostgreSQL found the required data page already present in its shared buffer cache, so it did not need to read that page from disk.
Important: Buffer hits do not directly equal "rows returned", and fewer buffer hits is not automatically better if total execution time worsens.

## 16. Planning vs Execution Time
The toolkit strictly separates **Planning Time** (the time PostgreSQL takes to generate the optimal execution plan) from **Execution Time** (the time spent executing that plan). Optimizations target execution time.

## 17. Benchmark Methodology
1. Fresh Docker database.
2. Generate deterministic large dataset.
3. `ANALYZE` to refresh statistics.
4. Establish baseline (backup and drop conflicting indexes).
5. Warm-up iterations (to populate cache).
6. Measure repeated executions.
7. Create optimization index & `ANALYZE`.
8. Warm-up again.
9. Measure again.
10. Compare structural plans, execution times, and buffers.
11. Generate evidence-based recommendation.
12. Clean up (restore exact original indexes).

## 18. Baseline Isolation
Before every experiment, the `BenchmarkIndexManager` backs up existing conflicting indexes using PostgreSQL metadata, drops them to establish a clean baseline, and restores them perfectly in a `finally` block.

## 19. Failure Isolation
If one benchmark experiment encounters a SQL error, it is gracefully caught, marked as `FAILED`, cleanup is performed, and the suite continues. One bad query does not crash the toolkit.

## 20. Index Analysis
Identifies potentially low-usage indexes. It uses safe terminology ("Potentially unused index") and recommends investigation via `EXPLAIN ANALYZE` rather than blind removal, recognizing that usage statistics can be workload-dependent.

## 21. Lock Analysis
Inspects `pg_locks` and `pg_stat_activity` to find blocking PIDs and long-running queries causing contention.

## 22. Backup and Restore
Provides wrapper commands for `pg_dump` (custom format) and `pg_restore`. Restore operations require explicit confirmation to prevent accidental data destruction.

## 23. Security
- No real credentials are committed to version control.
- `.env.example` provides template configurations.
- JDBC URLs and environment variables are used to inject credentials dynamically.

## 24. Testing
Contains 20 integration tests verifying the core logic, classification rules (e.g., distinguishing `OPTIMIZED` from `NO MATERIAL CHANGE`), sub-millisecond query handling, and baseline isolation.

## 25. How to Run the Project
1. Copy `.env.example` to `.env` and set local passwords.
2. `docker compose up -d`
3. `.\mvnw.cmd clean compile exec:java`
4. Follow the interactive CLI menu to generate data, run benchmarks, or monitor health.

## 26. Known Limitations (Production-Oriented vs Production-Ready)
This is a **Production-oriented PostgreSQL DBA toolkit**, not a fully production-ready deployment.
Missing production elements include:
- High Availability (HA) / Failover
- Connection pooling (PgBouncer)
- TLS/SSL enforced connections
- Secret management systems (e.g., HashiCorp Vault)
- External alerting integrations (Prometheus/Grafana)

## 27. Interview Talking Points
- **Evidence-Based Optimization**: I don't just rely on JDBC timing; I parse the actual PostgreSQL execution plan.
- **State Management**: I built a robust `BenchmarkIndexManager` to guarantee isolated, reproducible experiments without cross-contamination.
- **Nuanced Analysis**: The tool understands that sometimes an index causes a `REGRESSION`, or provides `NO MATERIAL CHANGE`, and honestly reports it.
