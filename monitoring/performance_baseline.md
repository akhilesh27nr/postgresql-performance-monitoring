# Performance Baseline

This file is auto-populated by `PerformanceMonitor.java`.

## How to Generate

```bash
mvn exec:java -Dexec.mainClass=com.epsilon.dba.PerformanceMonitor
```

The report will be saved to `monitoring/sample_reports/health_report_TIMESTAMP.txt`.

## Key Metrics to Capture

| Metric | Target | Notes |
|--------|--------|-------|
| Cache Hit Ratio | ≥ 99% | Below 95% = investigate |
| Active Connections | < max_connections | Alert at 80% capacity |
| Long-Running Queries | 0 | Configure threshold via SLOW_QUERY_THRESHOLD_SECONDS |
| Dead Tuple % | < 10% per table | Autovacuum should keep this low |
| Unused Indexes | 0 | After representative workload period |

## Baseline Procedure

1. Start PostgreSQL: `docker compose up -d`
2. Generate data: `mvn exec:java -Dexec.mainClass=com.epsilon.dba.GenerateData`
3. Run a representative workload (the queries in `sql/05_complex_queries.sql`)
4. Capture baseline: `mvn exec:java -Dexec.mainClass=com.epsilon.dba.PerformanceMonitor`
5. Save the output as your baseline
6. After optimization (indexes added), run again and compare
