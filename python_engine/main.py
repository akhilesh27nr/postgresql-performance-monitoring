import sys
import json
from plan_parser import parse_plan
from query_analyzer import analyze
from sql_rewriter import attempt_rewrite

def main():
    if len(sys.argv) < 2:
        print("Usage: python main.py <input_json_file>", file=sys.stderr)
        sys.exit(1)
        
    input_file = sys.argv[1]
    
    with open(input_file, "r") as f:
        data = json.load(f)
        
    query = data.get("query", "")
    plan_json = data.get("planJson", [])
    schema = data.get("schema", {})
    
    # 1. Parse JSON Plan
    metrics = {}
    if plan_json and len(plan_json) > 0 and "Plan" in plan_json[0]:
        metrics = parse_plan(plan_json[0]["Plan"])
        
    # 2. Analyze
    issues, recommendations = analyze(metrics, schema)
    
    # 3. Rewrite
    rewritten_sql, rewrite_reason = attempt_rewrite(query, issues)
    
    # 4. Output Result
    result = {
        "issues": issues,
        "recommendations": recommendations,
        "rewrittenSql": rewritten_sql,
        "rewriteReason": rewrite_reason
    }
    
    print(json.dumps(result))

if __name__ == "__main__":
    main()
