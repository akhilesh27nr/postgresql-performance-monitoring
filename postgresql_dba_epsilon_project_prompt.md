# Production-Ready Project Prompt — PostgreSQL Database Performance & Monitoring System

## Role

Act as a **senior PostgreSQL DBA, database performance engineer, backend engineer, DevOps engineer, and technical interviewer**.

Build a **complete, production-oriented PostgreSQL Database Performance & Monitoring System** designed specifically to demonstrate the practical skills expected from a **DBA / Database Engineer candidate applying to Epsilon**.

The project must NOT be a generic CRUD application. Its primary purpose is to demonstrate:

- PostgreSQL database design
- SQL proficiency
- Database normalization
- Data integrity and constraints
- Index design
- Complex SQL and JOINs
- Transactions and concurrency concepts
- Query performance analysis
- `EXPLAIN` / `EXPLAIN ANALYZE`
- Query optimization
- Data validation
- Large-volume test data
- Backup and restore
- Database monitoring
- Python-based database administration/automation
- Dockerized PostgreSQL environment
- Production-oriented documentation
- DBA troubleshooting and performance investigation

The final project should look like something a junior/entry-level DBA or database performance engineer could realistically present in an interview.

---

# 1. Project Name

Use the project name:

**PostgreSQL Database Performance & Monitoring System**

Suggested repository name:

`postgresql-performance-monitoring-system`

---

# 2. Core Technology Stack

Use ONLY the following primary technologies unless a supporting dependency is genuinely required:

- **PostgreSQL** — primary database
- **SQL** — schema, queries, optimization, administration
- **Python** — monitoring, automation, reporting, validation, backup/restore helpers
- **Docker / Docker Compose** — reproducible environment

Recommended Python libraries:

- `psycopg`
- `psutil`
- `python-dotenv`
- `tabulate` or another lightweight reporting library

Do not introduce unnecessary frameworks such as Django, Flask, Spring Boot, React, Angular, Kubernetes, Redis, Kafka, etc. The project is about **PostgreSQL DBA and database performance**, not application development.

---

# 3. Main Objective

Create a realistic e-commerce-style database containing at minimum:

- `customers`
- `products`
- `orders`
- `order_items`
- `payments`

You may add useful supporting tables such as:

- `categories`
- `addresses`
- `audit_logs`

The database should contain enough realistic data to make performance analysis meaningful.

The project must demonstrate the complete lifecycle:

**Design → Populate → Query → Measure → Diagnose → Optimize → Monitor → Backup → Restore → Document**

---

# 4. Architecture

Use a simple Docker-based architecture:

```text
                    +-----------------------------+
                    |       Python DBA Tools      |
                    |                             |
                    | Monitoring / Validation     |
                    | Performance Reports         |
                    | Backup / Restore Helpers    |
                    +-------------+---------------+
                                  |
                                  | PostgreSQL connection
                                  v
                    +-----------------------------+
                    |        PostgreSQL           |
                    |                             |
                    | customers                   |
                    | products                    |
                    | categories                  |
                    | orders                      |
                    | order_items                 |
                    | payments                    |
                    +-------------+---------------+
                                  |
                                  v
                    +-----------------------------+
                    |       Docker Volume         |
                    |     Persistent DB Data      |
                    +-----------------------------+
```

Use Docker Compose so that the entire project can be started with:

```bash
docker compose up -d
```

---

# 5. Repository Structure

Create a clean repository structure similar to:

```text
postgresql-performance-monitoring-system/
│
├── docker-compose.yml
├── Dockerfile
├── .env.example
├── .gitignore
├── README.md
├── requirements.txt
│
├── sql/
│   ├── 01_schema.sql
│   ├── 02_constraints.sql
│   ├── 03_indexes.sql
│   ├── 04_seed_data.sql
│   ├── 05_complex_queries.sql
│   ├── 06_transactions.sql
│   ├── 07_slow_queries.sql
│   ├── 08_optimization.sql
│   ├── 09_monitoring.sql
│   └── 10_backup_restore.sql
│
├── python/
│   ├── db_connection.py
│   ├── generate_data.py
│   ├── validate_data.py
│   ├── performance_monitor.py
│   ├── query_benchmark.py
│   ├── backup.py
│   └── restore.py
│
├── monitoring/
│   ├── sample_reports/
│   └── performance_baseline.md
│
├── benchmarks/
│   ├── before/
│   ├── after/
│   └── comparison.md
│
├── backups/
│   └── .gitkeep
│
└── docs/
    ├── architecture.md
    ├── database_design.md
    ├── normalization.md
    ├── indexing_strategy.md
    ├── query_optimization.md
    ├── backup_restore.md
    ├── monitoring.md
    └── troubleshooting.md
```

Keep the repository organized and professional.

---

# 6. Database Design

Design a normalized relational database.

## Customers

Include fields such as:

```text
customer_id
first_name
last_name
email
phone
date_of_birth
created_at
updated_at
status
```

Requirements:

- Primary key
- Unique email
- Appropriate `NOT NULL`
- Valid status constraint
- Timestamp defaults

---

# 7. Products

Include:

```text
product_id
category_id
product_name
sku
description
price
stock_quantity
created_at
updated_at
status
```

Requirements:

- Primary key
- Unique SKU
- Positive price constraint
- Non-negative stock constraint
- Foreign key to category

---

# 8. Categories

Include:

```text
category_id
category_name
description
created_at
```

Requirements:

- Primary key
- Unique category name

---

# 9. Orders

Include:

```text
order_id
customer_id
order_date
order_status
total_amount
shipping_address
created_at
updated_at
```

Requirements:

- Primary key
- Foreign key to customers
- Valid order status
- Positive/non-negative amount constraints
- Appropriate timestamps

---

# 10. Order Items

Use a separate table instead of storing multiple products inside `orders`.

Include:

```text
order_item_id
order_id
product_id
quantity
unit_price
subtotal
```

Requirements:

- Primary key
- Foreign key to orders
- Foreign key to products
- Positive quantity
- Non-negative price
- Appropriate uniqueness where useful

Explain why this table is necessary for normalization.

---

# 11. Payments

Include:

```text
payment_id
order_id
payment_date
payment_method
payment_status
amount
transaction_reference
```

Requirements:

- Primary key
- Foreign key to orders
- Unique transaction reference
- Valid payment status
- Valid payment method
- Positive amount

---

# 12. Normalization

Explicitly demonstrate database normalization.

Document:

- First Normal Form
- Second Normal Form
- Third Normal Form

Explain how the design avoids:

- Repeating groups
- Duplicate customer information
- Duplicate product information
- Update anomalies
- Insert anomalies
- Delete anomalies

Provide examples of a poorly designed table and how it was normalized.

For example, demonstrate why this is bad:

```text
order_id
customer_name
customer_email
product1
product2
product3
product1_price
product2_price
...
```

Then show the normalized design using:

```text
customers
orders
order_items
products
```

---

# 13. Constraints

Implement meaningful PostgreSQL constraints.

At minimum demonstrate:

- `PRIMARY KEY`
- `FOREIGN KEY`
- `UNIQUE`
- `NOT NULL`
- `CHECK`
- `DEFAULT`

Examples:

```sql
CHECK (price >= 0)
```

```sql
CHECK (quantity > 0)
```

```sql
UNIQUE (email)
```

Use appropriate `ON DELETE` / `ON UPDATE` behavior and explain the design decisions.

---

# 14. Data Generation

Generate realistic test data.

The database must contain enough rows to make performance testing meaningful.

Target approximately:

```text
customers       → 50,000+
categories      → 50+
products        → 10,000+
orders          → 500,000+
order_items     → 1,000,000+
payments        → 500,000+
```

The exact numbers can be configurable through environment variables.

Use Python to generate data efficiently.

Do NOT insert hundreds of thousands of rows using one slow Python `INSERT` statement at a time.

Prefer efficient techniques such as:

- PostgreSQL `COPY`
- batched inserts
- transactions
- generated SQL data
- efficient bulk loading

Document why bulk loading is preferable.

---

# 15. Data Validation

Create a Python validation tool.

Example:

```bash
python python/validate_data.py
```

It should validate:

- Null violations
- Duplicate emails
- Duplicate SKUs
- Invalid foreign keys
- Negative prices
- Invalid quantities
- Invalid statuses
- Orphaned records
- Payment/order consistency
- Order total consistency

Produce a readable validation report.

Example:

```text
DATABASE VALIDATION REPORT
--------------------------
Customers checked: 50,000
Products checked: 10,000
Orders checked: 500,000

Duplicate emails: 0
Invalid foreign keys: 0
Negative prices: 0
Invalid quantities: 0
Orphaned records: 0

STATUS: PASS
```

---

# 16. Complex SQL Queries

Create a SQL file containing realistic DBA/reporting queries.

At minimum include:

## Query 1 — Customer order history

Join:

```text
customers
orders
order_items
products
```

Return:

```text
customer
order
product
quantity
price
order total
```

## Query 2 — Top customers by revenue

Calculate total revenue per customer.

Use:

```sql
GROUP BY
ORDER BY
SUM()
```

## Query 3 — Best-selling products

Calculate:

- Units sold
- Revenue
- Number of orders

## Query 4 — Monthly revenue

Use PostgreSQL date functions.

## Query 5 — Customers with no orders

Demonstrate an appropriate `LEFT JOIN`.

## Query 6 — Failed payments

Join payments with orders and customers.

## Query 7 — Average order value

Calculate average order value by month.

## Query 8 — Product inventory risk

Find products where:

```text
stock_quantity < threshold
```

## Query 9 — High-value customers

Find customers whose lifetime spending exceeds a configurable threshold.

## Query 10 — Complex analytical query

Create at least one query using:

- CTE
- multiple JOINs
- aggregation
- window function

Demonstrate PostgreSQL-specific SQL capabilities.

---

# 17. Transactions

Demonstrate real PostgreSQL transactions.

Create examples such as:

## Order creation transaction

One transaction should:

1. Create an order
2. Insert order items
3. Decrease product inventory
4. Create payment
5. Commit only if every operation succeeds

If any operation fails:

```sql
ROLLBACK;
```

Demonstrate:

```sql
BEGIN;
...
COMMIT;
```

and:

```sql
BEGIN;
...
ROLLBACK;
```

Document ACID properties:

- Atomicity
- Consistency
- Isolation
- Durability

Also demonstrate why transactions prevent partial updates.

---

# 18. Concurrency

Add a small demonstration of concurrent transactions.

Explain:

- Row-level locking
- `SELECT ... FOR UPDATE`
- Lost updates
- Race conditions
- Transaction isolation

Example scenario:

Two transactions attempt to purchase the last available product.

Use:

```sql
SELECT stock_quantity
FROM products
WHERE product_id = ?
FOR UPDATE;
```

Explain why row-level locking is useful.

---

# 19. Indexing Strategy

Do NOT simply create indexes on every column.

Explain why excessive indexes are harmful.

Discuss:

- Read performance
- Write overhead
- Storage overhead
- Index maintenance
- Selectivity
- Composite indexes
- Partial indexes
- Covering/index-only scans where applicable

Start with a baseline schema containing only essential indexes.

Then create performance-focused indexes based on measured query behavior.

Examples:

```sql
CREATE INDEX idx_orders_customer_id
ON orders(customer_id);
```

```sql
CREATE INDEX idx_orders_order_date
ON orders(order_date);
```

```sql
CREATE INDEX idx_order_items_product_id
ON order_items(product_id);
```

Use indexes intentionally.

---

# 20. Mandatory Performance Demonstration

This is the most important part of the project.

Create a clearly documented **before vs after query optimization experiment**.

Use this query:

```sql
SELECT *
FROM orders
WHERE customer_id = 10500;
```

First run:

```sql
EXPLAIN ANALYZE
SELECT *
FROM orders
WHERE customer_id = 10500;
```

Record:

- Execution time
- Planning time
- Scan type
- Rows examined
- Rows returned
- Cost
- Buffers where useful

If the initial database design does not naturally produce a meaningful sequential scan, configure the experiment so the optimization comparison is still valid and honest.

Then create:

```sql
CREATE INDEX idx_orders_customer_id
ON orders(customer_id);
```

Run again:

```sql
EXPLAIN ANALYZE
SELECT *
FROM orders
WHERE customer_id = 10500;
```

Compare the plans.

The documentation must explain the difference between:

```text
Seq Scan
```

and:

```text
Index Scan
```

or:

```text
Bitmap Index Scan
Bitmap Heap Scan
```

depending on what PostgreSQL actually chooses.

Do NOT fake execution times or plans.

---

# 21. Advanced EXPLAIN ANALYZE

Demonstrate:

```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT ...
```

Explain:

- Cost
- Actual time
- Rows
- Loops
- Shared hit blocks
- Shared read blocks
- Planning time
- Execution time

Show how buffer statistics help determine whether a query is CPU-bound or doing significant disk reads.

---

# 22. Query Optimization Experiments

Create at least 5 optimization case studies.

Examples:

### Case Study 1 — Missing index

Before:

```text
Sequential Scan
```

After:

```text
Index Scan / Bitmap Scan
```

### Case Study 2 — Filtering before joining

Demonstrate a poorly written analytical query and an improved version.

### Case Study 3 — Composite index

Demonstrate a query such as:

```sql
WHERE customer_id = ?
AND order_date >= ?
```

Then compare:

```sql
CREATE INDEX ...
ON orders(customer_id, order_date);
```

Explain column ordering.

### Case Study 4 — Sorting

Demonstrate a query using:

```sql
ORDER BY
```

and investigate whether an appropriate index helps.

### Case Study 5 — Aggregation

Analyze a large aggregation query and identify bottlenecks.

For every case study include:

```text
Problem
Baseline query
EXPLAIN ANALYZE
Diagnosis
Optimization
Optimized EXPLAIN ANALYZE
Performance comparison
Why the optimization works
Trade-offs
```

---

# 23. Benchmarking

Create a Python benchmarking tool:

```bash
python python/query_benchmark.py
```

It should:

- Execute a query multiple times
- Record execution duration
- Calculate average
- Calculate minimum
- Calculate maximum
- Optionally calculate median
- Save results to a report

Example:

```text
QUERY PERFORMANCE REPORT
------------------------

Query: Customer order lookup

Before index:
Average: 42.7 ms
Minimum: 39.8 ms
Maximum: 51.2 ms

After index:
Average: 1.8 ms
Minimum: 1.4 ms
Maximum: 2.5 ms

Improvement: 95.8%
```

Do not hard-code these numbers. Generate real measurements.

Account for PostgreSQL caching and explain why repeated benchmark results can differ.

---

# 24. PostgreSQL Monitoring

Build a Python monitoring utility.

Example:

```bash
python python/performance_monitor.py
```

Collect useful PostgreSQL statistics using system views such as:

- `pg_stat_activity`
- `pg_stat_database`
- `pg_stat_user_tables`
- `pg_stat_user_indexes`
- `pg_locks`

Where available, demonstrate `pg_stat_statements`.

Monitor:

- Active connections
- Idle connections
- Long-running queries
- Blocked queries
- Locks
- Database size
- Table sizes
- Index sizes
- Cache hit ratio
- Sequential scans
- Index scans
- Dead tuples
- Autovacuum-related statistics
- Transaction activity

---

# 25. Monitoring Report

Generate a readable report.

Example:

```text
POSTGRESQL DATABASE HEALTH REPORT
=================================

Database:
    ecommerce_db

Connections:
    Active: 4
    Idle: 8
    Maximum: 100

Database Size:
    1.8 GB

Cache Hit Ratio:
    98.7%

Long Running Queries:
    1

Blocked Queries:
    0

Tables With High Dead Tuples:
    orders

Indexes:
    Total: 18
    Unused: 2

Overall Health:
    GOOD
```

The exact values must be generated from the live database.

---

# 26. Long-Running Query Detection

Implement a Python query that detects queries running longer than a configurable threshold.

Example:

```sql
SELECT
    pid,
    usename,
    state,
    query_start,
    now() - query_start AS duration,
    query
FROM pg_stat_activity
WHERE state <> 'idle'
AND now() - query_start > INTERVAL '5 seconds';
```

Make the threshold configurable.

Explain how a DBA would investigate such a query.

---

# 27. Blocking / Lock Monitoring

Create SQL to identify:

- Blocking sessions
- Blocked sessions
- Lock type
- PID
- Query
- Duration

Explain a basic DBA workflow:

```text
Detect blocked query
        ↓
Identify blocking PID
        ↓
Inspect blocking query
        ↓
Determine root cause
        ↓
Resolve safely
        ↓
Verify system recovery
```

Do not automatically terminate database sessions without an explicit safety mechanism.

---

# 28. PostgreSQL Statistics

Use PostgreSQL catalog/statistics views where appropriate.

Demonstrate how to investigate:

```text
pg_stat_user_tables
pg_stat_user_indexes
pg_stat_activity
pg_stat_database
pg_locks
```

If `pg_stat_statements` is enabled, demonstrate:

```sql
SELECT
    query,
    calls,
    total_exec_time,
    mean_exec_time,
    rows
FROM pg_stat_statements
ORDER BY total_exec_time DESC
LIMIT 10;
```

Explain why identifying high-total-time queries is useful.

---

# 29. Database Size Analysis

Create SQL/Python reports showing:

- Database size
- Schema size
- Table size
- Index size
- Largest tables
- Largest indexes

Use PostgreSQL functions such as:

```sql
pg_database_size()
pg_total_relation_size()
pg_relation_size()
pg_indexes_size()
```

---

# 30. Backup and Restore

Implement PostgreSQL backup and restore.

Use PostgreSQL-native tools:

```bash
pg_dump
pg_restore
```

Demonstrate:

### Logical backup

```bash
pg_dump
```

### Restore

```bash
pg_restore
```

Also demonstrate a plain SQL dump if useful:

```bash
pg_dump -Fp
```

Document:

- What is backed up
- Where the backup is stored
- How to restore it
- How to verify the restored database
- Why backups should be tested

---

# 31. Python Backup Automation

Create:

```bash
python python/backup.py
```

It should:

- Create a timestamped backup
- Store it in the configured backup directory
- Log success/failure
- Return a useful exit code
- Avoid silently overwriting previous backups

Example:

```text
Backup started...
Database: ecommerce_db
Output: backups/ecommerce_db_2026-08-20_162500.dump

Backup completed successfully.
```

---

# 32. Restore Automation

Create:

```bash
python python/restore.py <backup-file>
```

It should:

- Validate the backup path
- Display the target database
- Require an explicit confirmation flag before destructive restore operations
- Execute restore
- Verify connectivity afterward
- Report success/failure

Never make a destructive restore operation happen accidentally.

---

# 33. Docker Configuration

Create a production-oriented development Docker Compose configuration.

Requirements:

- PostgreSQL container
- Persistent named volume
- Environment variables
- Health check
- Restart policy
- Non-hardcoded secrets
- Initialization scripts

Example health check concept:

```text
pg_isready
```

Do not commit real passwords.

Provide:

```text
.env.example
```

and document:

```text
.env
```

should remain local and be added to `.gitignore`.

---

# 34. PostgreSQL Configuration

Use a sensible PostgreSQL configuration for the project.

Where appropriate, demonstrate configuration of:

- `shared_buffers`
- `work_mem`
- `maintenance_work_mem`
- `effective_cache_size`
- `max_connections`
- logging settings
- `shared_preload_libraries` if required for `pg_stat_statements`

Do NOT blindly recommend production values.

Explain that PostgreSQL tuning depends on:

- RAM
- CPU
- workload
- concurrency
- storage
- query patterns

---

# 35. Logging

Configure useful PostgreSQL logging where practical.

Demonstrate:

- Connection logging
- Error logging
- Slow query logging
- Duration logging where appropriate

Explain why excessive logging can also create overhead.

---

# 36. Autovacuum

Explain PostgreSQL MVCC and why vacuum matters.

Document:

- Dead tuples
- Autovacuum
- `VACUUM`
- `ANALYZE`
- `VACUUM ANALYZE`
- Table bloat concept

Use monitoring queries to identify tables that may require attention.

Do not recommend disabling autovacuum as a generic solution.

---

# 37. Statistics and ANALYZE

Demonstrate:

```sql
ANALYZE orders;
```

Explain how PostgreSQL statistics influence the query planner.

Show an example where stale statistics can contribute to poor query planning.

Explain:

```text
Planner estimates
vs.
Actual rows
```

using `EXPLAIN ANALYZE`.

---

# 38. Data Integrity Tests

Create tests that intentionally attempt invalid operations.

Examples:

### Duplicate email

```sql
INSERT INTO customers (...)
VALUES (...);
```

Verify the `UNIQUE` constraint rejects it.

### Invalid foreign key

Attempt to insert an order for a nonexistent customer.

### Negative product price

Verify:

```sql
CHECK (price >= 0)
```

rejects the data.

### Invalid quantity

Verify:

```sql
CHECK (quantity > 0)
```

rejects invalid data.

Document expected behavior.

---

# 39. DBA Troubleshooting Scenarios

Create a troubleshooting guide containing realistic scenarios.

At minimum:

## Scenario 1 — Slow customer lookup

Symptoms:

```text
Customer order lookup is slow.
```

Investigate:

```text
EXPLAIN ANALYZE
```

Then optimize with an index.

---

## Scenario 2 — High CPU query

Identify:

```text
Top queries by total execution time
```

Investigate execution plans.

---

## Scenario 3 — Blocked transaction

Identify:

```text
blocked PID
blocking PID
```

Investigate the blocking query.

---

## Scenario 4 — High dead tuples

Use:

```text
pg_stat_user_tables
```

Investigate autovacuum activity.

---

## Scenario 5 — Low cache hit ratio

Investigate:

- Working set
- Memory configuration
- Query behavior
- Sequential scans
- Index usage

Do not jump immediately to changing memory settings.

---

# 40. Production Readiness

The project must demonstrate good engineering practices.

Include:

- Environment variables
- Secure credential handling
- Input validation
- Error handling
- Logging
- Idempotent initialization where practical
- Health checks
- Backup strategy
- Restore testing
- Database constraints
- Index strategy
- Monitoring
- Documentation
- Reproducibility
- Clear separation of SQL and Python tooling

Do not claim the project is production-ready merely because it runs in Docker.

The README should explicitly distinguish:

```text
Production-oriented
```

from:

```text
Production deployment
```

and explain what additional controls would be required for a real enterprise environment.

---

# 41. Testing

Create a basic automated test suite.

Test:

- Database connection
- Schema exists
- Constraints work
- Foreign keys work
- Data validation
- Core queries
- Transaction rollback
- Backup creation
- Monitoring queries

Tests should fail clearly when something is wrong.

---

# 42. Performance Baseline

Before optimization, establish a baseline.

Record:

```text
Query
Rows
Execution time
Planning time
Scan type
Cost
Buffers
```

After optimization, record the same metrics.

Create a comparison document:

```text
Metric                 Before       After
------------------------------------------------
Execution time         ... ms       ... ms
Planning time          ... ms       ... ms
Scan type              Seq Scan     Index Scan
Rows                   ...          ...
Shared reads           ...          ...
Shared hits            ...          ...
```

Use actual results generated by the project.

---

# 43. Interview-Focused Demonstration

Create a section in the README called:

## "How I Would Explain This Project in an Epsilon DBA Interview"

Explain the project in a concise, technically strong manner.

Cover:

1. Why PostgreSQL?
2. Why this schema?
3. How did you normalize the database?
4. How did you choose indexes?
5. How did you identify slow queries?
6. What does `EXPLAIN ANALYZE` tell you?
7. What is the difference between sequential and index scans?
8. Why can too many indexes be harmful?
9. How do transactions protect consistency?
10. How do you detect blocked queries?
11. How do you monitor PostgreSQL?
12. How do you back up and restore the database?
13. What happens when statistics are stale?
14. What is autovacuum?
15. How did you validate your optimization results?

The answers must be based on the actual implementation rather than generic textbook statements.

---

# 44. Interview Demo Script

Create a 5–10 minute demonstration flow.

Recommended sequence:

```text
1. Show architecture
2. Show normalized schema
3. Show constraints
4. Show sample complex SQL query
5. Demonstrate slow query
6. Run EXPLAIN ANALYZE
7. Create index
8. Run EXPLAIN ANALYZE again
9. Compare before/after
10. Show monitoring report
11. Show backup
12. Explain restore process
```

The demo should focus heavily on:

**Problem → Measurement → Diagnosis → Optimization → Verification**

---

# 45. README Requirements

Create a professional README containing:

## Project Overview

Explain the project in 5–8 lines.

## Features

List the major DBA features.

## Technology Stack

List:

```text
PostgreSQL
SQL
Python
Docker
```

## Architecture

Include an ASCII architecture diagram.

## Database Schema

Explain each table.

## Normalization

Explain 1NF, 2NF, 3NF.

## Indexing

Explain the indexing strategy.

## Query Optimization

Show before/after `EXPLAIN ANALYZE`.

## Monitoring

Explain the Python monitoring tool.

## Backup and Restore

Explain the commands.

## Installation

Provide exact steps.

Example:

```bash
git clone <repository>
cd postgresql-performance-monitoring-system
cp .env.example .env
docker compose up -d
```

## Database Initialization

Provide exact commands.

## Data Generation

Provide exact commands.

## Monitoring

Provide exact commands.

## Backup

Provide exact commands.

## Restore

Provide exact commands.

## Testing

Provide exact commands.

## Troubleshooting

Provide common problems and solutions.

---

# 46. SQL Quality Requirements

SQL must be:

- Readable
- Properly formatted
- Commented where necessary
- PostgreSQL-compatible
- Safe
- Explicit about transaction boundaries
- Free from unnecessary `SELECT *` in production-style reporting queries where specific columns are preferable

Use aliases consistently.

Prefer explicit JOIN syntax:

```sql
FROM customers c
JOIN orders o
    ON o.customer_id = c.customer_id
```

instead of implicit joins.

---

# 47. Python Quality Requirements

Python code must:

- Use functions
- Use clear naming
- Use environment variables
- Handle database errors
- Close connections/cursors safely
- Use parameterized SQL
- Avoid SQL injection
- Use logging
- Return meaningful exit codes
- Be easy to execute from the repository root

Do not hard-code credentials.

---

# 48. Security Requirements

Demonstrate basic database security practices.

Include:

- Environment variables for credentials
- Least-privilege discussion
- Separate application/monitoring roles where practical
- Parameterized SQL
- No passwords committed to Git
- `.gitignore`
- Restricted database permissions

Create example roles such as:

```text
app_user
monitoring_user
backup_user
```

where practical.

Do not grant superuser privileges unnecessarily.

Explain why.

---

# 49. Database Roles and Permissions

Demonstrate PostgreSQL role management.

Include examples of:

```sql
CREATE ROLE ...
GRANT ...
REVOKE ...
```

Explain:

- Login roles
- Permissions
- Schema privileges
- Table privileges
- Least privilege

The monitoring user should have only the permissions needed for monitoring.

---

# 50. Deliverables

The final repository must contain:

```text
1. Docker Compose environment
2. PostgreSQL schema
3. Constraints
4. Indexes
5. Realistic large dataset
6. Normalization documentation
7. Complex SQL queries
8. Transaction examples
9. Concurrency example
10. EXPLAIN ANALYZE experiments
11. Query optimization case studies
12. Before/after benchmark results
13. Python validation tool
14. Python monitoring tool
15. Python benchmark tool
16. Python backup tool
17. Python restore tool
18. PostgreSQL monitoring queries
19. Database size reports
20. Lock/blocking reports
21. Backup and restore demonstration
22. Automated tests
23. Troubleshooting guide
24. Production-readiness discussion
25. Professional README
```

---

# 51. Important Anti-Patterns to Avoid

Do NOT:

- Build only CRUD APIs
- Create a frontend just for appearance
- Add unnecessary frameworks
- Create indexes on every column
- Fake benchmark numbers
- Fake `EXPLAIN ANALYZE` output
- Claim an index improved performance without measuring it
- Hard-code passwords
- Use one giant SQL file for everything
- Store multiple products in one order column
- Ignore foreign keys
- Ignore transaction boundaries
- Disable constraints for convenience
- Disable autovacuum without a justified reason
- Automatically kill long-running queries
- Use SQL string concatenation with user input
- Commit generated backup files to Git
- Overcomplicate the architecture

The project should prioritize **database engineering depth over UI complexity**.

---

# 52. Final Quality Gate

Before declaring the project complete, verify all of the following:

```text
[ ] Docker starts successfully
[ ] PostgreSQL starts successfully
[ ] Health check works
[ ] Schema initializes correctly
[ ] All foreign keys work
[ ] All important constraints work
[ ] Data generation works
[ ] Large dataset is created
[ ] Data validation passes
[ ] Complex queries execute correctly
[ ] Transactions work
[ ] Rollback demonstration works
[ ] Concurrency demonstration works
[ ] Baseline performance is measured
[ ] EXPLAIN ANALYZE output is captured
[ ] Index optimization is measured
[ ] Before/after results are real
[ ] Monitoring script works
[ ] Long-running query detection works
[ ] Lock detection works
[ ] Database size monitoring works
[ ] Backup works
[ ] Restore works
[ ] Restore verification works
[ ] Tests pass
[ ] No secrets are committed
[ ] README is complete
[ ] Troubleshooting guide exists
[ ] Interview explanation exists
```

---

# 53. Expected Final Result

The completed project should allow an interviewer to see that the candidate understands PostgreSQL beyond basic SQL CRUD.

The strongest demonstration should be:

```text
Large PostgreSQL Dataset
          ↓
Slow Query
          ↓
EXPLAIN ANALYZE
          ↓
Identify Sequential Scan / Bottleneck
          ↓
Design Appropriate Index
          ↓
Run EXPLAIN ANALYZE Again
          ↓
Compare Actual Metrics
          ↓
Verify Improvement
          ↓
Monitor Database Health
          ↓
Back Up Database
          ↓
Restore and Verify
```

The project should communicate:

> "I can design a relational database, protect its data integrity, write complex SQL, investigate PostgreSQL performance problems, use execution plans to identify bottlenecks, optimize queries using evidence, monitor database health, and perform backup/restore operations."

That is the central goal of the project.

---

# 54. Final Instruction to the AI Building This Project

Build the project **end-to-end**, not as a collection of disconnected examples.

Every major feature must be executable.

Every performance claim must be backed by an actual measurement.

Every optimization must have a before/after comparison.

Every monitoring metric must come from the live PostgreSQL instance.

Every backup/restore procedure must be testable.

Every database design decision must be documented.

Prefer a smaller number of **deep, realistic DBA demonstrations** over a large number of superficial features.

The final result should be clean enough to publish on GitHub and strong enough to use as a portfolio project for a **PostgreSQL/DBA-focused Epsilon interview**.
