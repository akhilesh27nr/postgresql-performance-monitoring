# DBA Performance Benchmarking Methodology

This document outlines the methodology used by the `QueryBenchmark` tool to evaluate PostgreSQL performance. This ensures that the benchmarking represents realistic, DBA-grade performance analysis rather than simplistic, unscientific timing.

## 1. Why the Original Benchmark was Too Small
Originally, the project ran benchmarks against a very small dataset (~5,000 customers). When queries return in `< 2.0 ms`, the execution time is completely dominated by network latency, JVM overhead, and JDBC parsing rather than actual database work.

To accurately measure the effectiveness of indexing and optimization, we must stress PostgreSQL. Therefore, the dataset scale was increased significantly (e.g. 50,000+ customers, 500,000+ orders, 1M+ order items). At this scale, a full table scan becomes a measurable bottleneck, making optimization strategies tangible.

## 2. JDBC Timing vs. PostgreSQL Execution Timing
- **JDBC Timing (Wall-Clock):** The total time taken from the moment Java issues the query until the final row is parsed. This includes network round-trips, driver overhead, and JVM garbage collection.
- **PostgreSQL Execution Time:** The actual time PostgreSQL spent executing the query engine, entirely isolated from network latency. 

*Our benchmark prioritizes PostgreSQL's native `Execution Time` over JDBC timing because it measures the database engine's true efficiency.*

## 3. Understanding `EXPLAIN ANALYZE`
Instead of guessing why a query is slow, we use `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)`. This executes the query and returns actual runtime statistics:
- **Planning Time:** How long the PostgreSQL query planner took to parse the SQL and choose an execution path.
- **Execution Time:** How long it took to execute that path.
- **Node Type:** The strategy chosen (e.g., `Seq Scan`, `Index Scan`).
- **Buffers (Shared Hits/Reads):** The number of 8KB memory blocks PostgreSQL had to touch to find the data.

## 4. Sequential Scan vs. Index Scan
- **Sequential Scan (`Seq Scan`):** PostgreSQL reads every single row in the table, checking if it matches the `WHERE` clause. This is incredibly slow for large tables (high `Shared Reads/Hits`).
- **Index Scan (`Index Scan`):** PostgreSQL uses a B-Tree index to jump directly to the memory blocks containing the relevant data. This drastically reduces execution time and buffer reads.

## 5. What are `BUFFERS`?
Databases don't read rows individually; they read memory pages called blocks (typically 8KB). 
- **Shared Hit Blocks:** Blocks that were already loaded into PostgreSQL's RAM cache (`shared_buffers`).
- **Shared Read Blocks:** Blocks that PostgreSQL had to fetch from the physical disk.

*The goal of an index is to reduce the total number of blocks (Buffers) PostgreSQL must touch.*

## 6. Honest Benchmarking: Indexes Aren't Magic
You may notice cases where adding an index results in **no improvement** or where PostgreSQL still chooses a `Seq Scan`. This is honest benchmarking:
- If a query returns a large percentage of the table, a `Seq Scan` is actually faster than jumping back and forth via an index.
- Too many indexes hurt write performance (every `INSERT/UPDATE` must update the indexes).
- Our tool honestly reports when an index is "Not Justified" based on the results.

## 7. The DBA Optimization Loop
Our experiments follow the fundamental DBA optimization loop:
**Measure** (Baseline) → **Explain** (Identify bottleneck) → **Diagnose** (Plan index) → **Optimize** (Create index) → **Measure Again** (Compare metrics).
