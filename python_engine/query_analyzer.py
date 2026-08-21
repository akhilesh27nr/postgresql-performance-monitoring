from typing import Dict, Any, List

def analyze(metrics: Dict[str, Any], schema: Dict[str, Any]) -> tuple[List[Dict[str, Any]], List[Dict[str, Any]]]:
    issues = []
    recommendations = []
    
    # Check for cardinality misestimation (heuristic: ratio > 10 or < 0.1 on large plans)
    plan_rows = metrics.get("plan_rows", 0)
    actual_rows = metrics.get("actual_rows", 0)
    
    # We only flag if plan_rows and actual_rows differ significantly and one is reasonably large
    if plan_rows > 1000 and actual_rows > 0:
        ratio = plan_rows / actual_rows
        if ratio > 10 or ratio < 0.1:
            issues.append({
                "severity": "MEDIUM",
                "title": "Cardinality Misestimation",
                "description": f"PostgreSQL estimated {plan_rows} rows but actually processed {actual_rows} rows. This can cause suboptimal join strategies and plan choices.",
                "evidence": f"Estimated: {plan_rows} | Actual: {actual_rows}"
            })
            recommendations.append({
                "title": "Update Statistics",
                "description": "Statistics appear stale. Running ANALYZE will refresh the planner's row estimates.",
                "sql": "ANALYZE;" # We'd ideally target the specific table, but generic ANALYZE works for now.
            })
            
    # Check for inefficient nested loops
    if metrics.get("has_nested_loop") and metrics.get("nested_loop_outer_rows", 0) > 10000:
        issues.append({
            "severity": "MEDIUM",
            "title": "Potentially Inefficient Join Strategy",
            "description": f"A Nested Loop is being used with an estimated {metrics['nested_loop_outer_rows']} outer rows. This may indicate missing join indexes or suboptimal join ordering.",
            "evidence": f"Join type: Nested Loop | Outer rows: {metrics['nested_loop_outer_rows']}"
        })
        
    # Check for seq scans on large tables
    for table_name in metrics.get("seq_scan_tables", []):
        table_info = schema.get("tables", {}).get(table_name)
        if table_info and table_info.get("estimatedRows", 0) > 10000:
            issues.append({
                "severity": "LOW",
                "title": f"Sequential Scan on Large Table: {table_name}",
                "description": f"A sequential scan is being performed on {table_name}, which has over 10,000 rows. Consider adding an index if the query uses highly selective filters.",
                "evidence": f"Table: {table_name} | Est Rows: {table_info.get('estimatedRows')}"
            })
            
    return issues, recommendations
