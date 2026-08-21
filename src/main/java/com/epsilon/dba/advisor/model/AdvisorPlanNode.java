package com.epsilon.dba.advisor.model;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * AdvisorPlanNode — A single node in a PostgreSQL EXPLAIN plan tree.
 *
 * <p>Unlike the flat ExplainPlan in QueryBenchmark, this model is a full
 * recursive tree, enabling detection of deeply-nested plan issues (e.g.
 * nested loop joins on large outer sets, external sort spill, etc.).</p>
 */
public class AdvisorPlanNode {

    public String nodeType          = "";
    public String relationName      = "";    // Table being scanned
    public String alias             = "";
    public String indexName         = "None";
    public String scanDirection     = "";
    public String joinType          = "None";
    public String sortMethod        = "";
    public String filter            = "";
    public String joinFilter        = "";
    public String indexCondition    = "";
    public String hashCondition     = "";
    public String mergeCond         = "";
    public String repartitionKey    = "";

    public double estimatedCost     = 0;
    public double estimatedRows     = 0;
    public double actualRows        = 0;
    public double actualLoops       = 1;
    public double totalActualRows   = 0;     // actualRows × actualLoops

    public long rowsRemovedByFilter = 0;
    public long rowsRemovedByJoinFilter = 0;
    public long sharedHitBlocks     = 0;
    public long sharedReadBlocks    = 0;
    public long sharedDirtiedBlocks = 0;
    public long sharedWrittenBlocks = 0;
    public long localHitBlocks      = 0;
    public long tempReadBlocks      = 0;
    public long tempWrittenBlocks   = 0;
    public long sortSpaceUsedKb     = 0;
    public int  parallelWorkersPlanned  = 0;
    public int  parallelWorkersLaunched = 0;
    public long heapFetches         = 0;

    public List<AdvisorPlanNode> children = new ArrayList<>();

    // ─── Factory ─────────────────────────────────────────────────────────

    public static AdvisorPlanNode fromJson(JsonNode node) {
        if (node == null || node.isMissingNode()) return new AdvisorPlanNode();

        AdvisorPlanNode n = new AdvisorPlanNode();
        n.nodeType          = node.path("Node Type").asText("");
        n.relationName      = node.path("Relation Name").asText("");
        n.alias             = node.path("Alias").asText("");
        n.indexName         = node.path("Index Name").asText("None");
        n.scanDirection     = node.path("Scan Direction").asText("");
        n.joinType          = node.path("Join Type").asText("None");
        n.sortMethod        = node.path("Sort Method").asText("");
        n.filter            = node.path("Filter").asText("");
        n.joinFilter        = node.path("Join Filter").asText("");
        n.indexCondition    = node.path("Index Cond").asText("");
        n.hashCondition     = node.path("Hash Cond").asText("");
        n.mergeCond         = node.path("Merge Cond").asText("");

        n.estimatedCost     = node.path("Total Cost").asDouble(0);
        n.estimatedRows     = node.path("Plan Rows").asDouble(0);
        n.actualRows        = node.path("Actual Rows").asDouble(0);
        n.actualLoops       = node.path("Actual Loops").asDouble(1);
        n.totalActualRows   = n.actualRows * n.actualLoops;

        n.rowsRemovedByFilter     = node.path("Rows Removed by Filter").asLong(0);
        n.rowsRemovedByJoinFilter = node.path("Rows Removed by Join Filter").asLong(0);
        n.sharedHitBlocks         = node.path("Shared Hit Blocks").asLong(0);
        n.sharedReadBlocks        = node.path("Shared Read Blocks").asLong(0);
        n.sharedDirtiedBlocks     = node.path("Shared Dirtied Blocks").asLong(0);
        n.sharedWrittenBlocks     = node.path("Shared Written Blocks").asLong(0);
        n.localHitBlocks          = node.path("Local Hit Blocks").asLong(0);
        n.tempReadBlocks          = node.path("Temp Read Blocks").asLong(0);
        n.tempWrittenBlocks       = node.path("Temp Written Blocks").asLong(0);
        n.heapFetches             = node.path("Heap Fetches").asLong(0);
        n.parallelWorkersPlanned  = node.path("Workers Planned").asInt(0);
        n.parallelWorkersLaunched = node.path("Workers Launched").asInt(0);

        // Sort space
        if (node.has("Sort Space Used")) {
            n.sortSpaceUsedKb = node.path("Sort Space Used").asLong(0);
        }

        // Recurse into children
        JsonNode plans = node.path("Plans");
        if (plans.isArray()) {
            for (JsonNode child : plans) {
                n.children.add(AdvisorPlanNode.fromJson(child));
            }
        }

        return n;
    }

    // ─── Convenience tree-walk helpers ───────────────────────────────────

    public boolean isSeqScan()       { return nodeType.contains("Seq Scan"); }
    public boolean isIndexScan()     { return nodeType.contains("Index Scan") || nodeType.contains("Index Only Scan"); }
    public boolean isBitmapScan()    { return nodeType.contains("Bitmap"); }
    public boolean isSortNode()      { return "Sort".equals(nodeType) || "Incremental Sort".equals(nodeType); }
    public boolean isAggregateNode() { return nodeType.contains("Aggregate"); }
    public boolean isJoinNode()      { return nodeType.contains("Join") || nodeType.contains("Nested Loop"); }
    public boolean hasExternalSort() { return sortMethod != null && sortMethod.toLowerCase().contains("external"); }

    /** Recursively collect all nodes in the tree. */
    public List<AdvisorPlanNode> flatten() {
        List<AdvisorPlanNode> all = new ArrayList<>();
        all.add(this);
        for (AdvisorPlanNode child : children) {
            all.addAll(child.flatten());
        }
        return all;
    }
}
