import json
from typing import Dict, Any, List

def parse_plan(plan_node: Dict[str, Any]) -> Dict[str, Any]:
    """
    Traverses a PostgreSQL EXPLAIN JSON plan node and extracts key metrics.
    """
    metrics = {
        "has_seq_scan": False,
        "has_nested_loop": False,
        "max_cost": plan_node.get("Total Cost", 0.0),
        "actual_time": plan_node.get("Actual Total Time", 0.0),
        "actual_rows": plan_node.get("Actual Rows", 0),
        "plan_rows": plan_node.get("Plan Rows", 0),
        "seq_scan_tables": [],
        "nested_loop_outer_rows": 0
    }
    
    _traverse_node(plan_node, metrics)
    return metrics

def _traverse_node(node: Dict[str, Any], metrics: Dict[str, Any]):
    node_type = node.get("Node Type", "")
    
    if node_type == "Seq Scan":
        metrics["has_seq_scan"] = True
        metrics["seq_scan_tables"].append(node.get("Relation Name", "unknown"))
        
    if node_type == "Nested Loop":
        metrics["has_nested_loop"] = True
        # The first child plan is usually the outer driving table in a nested loop
        plans = node.get("Plans", [])
        if plans:
            metrics["nested_loop_outer_rows"] = max(metrics["nested_loop_outer_rows"], plans[0].get("Plan Rows", 0))
            
    for child in node.get("Plans", []):
        _traverse_node(child, metrics)
