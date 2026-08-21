package com.epsilon.dba.advisor.model;

import java.util.List;
import java.util.stream.Collectors;

/**
 * AdvisorPlanAnalysis — The complete parsed result of an EXPLAIN or
 * EXPLAIN ANALYZE (BUFFERS, FORMAT JSON) execution.
 *
 * <p>Wraps the root plan node tree with top-level metrics and provides
 * convenience query methods across the full tree.</p>
 */
public class AdvisorPlanAnalysis {

    public double planningTimeMs  = 0;
    public double executionTimeMs = 0;
    public String rawJson         = "";
    public boolean isAnalyze      = false;  // true if EXPLAIN ANALYZE was used

    public AdvisorPlanNode rootNode;

    // ─── Aggregate buffer totals across the full tree ──────────────────
    public long totalSharedHitBlocks   = 0;
    public long totalSharedReadBlocks  = 0;
    public long totalTempReadBlocks    = 0;
    public long totalTempWrittenBlocks = 0;

    // ─── Convenience tree-query methods ────────────────────────────────

    public List<AdvisorPlanNode> allNodes() {
        return rootNode != null ? rootNode.flatten() : List.of();
    }

    public boolean containsSeqScan() {
        return allNodes().stream().anyMatch(AdvisorPlanNode::isSeqScan);
    }

    public boolean containsIndexScan() {
        return allNodes().stream().anyMatch(AdvisorPlanNode::isIndexScan);
    }

    public boolean containsBitmapScan() {
        return allNodes().stream().anyMatch(AdvisorPlanNode::isBitmapScan);
    }

    public boolean containsSortNode() {
        return allNodes().stream().anyMatch(AdvisorPlanNode::isSortNode);
    }

    public boolean containsAggregateNode() {
        return allNodes().stream().anyMatch(AdvisorPlanNode::isAggregateNode);
    }

    public boolean containsJoin() {
        return allNodes().stream().anyMatch(AdvisorPlanNode::isJoinNode);
    }

    public boolean hasExternalSort() {
        return allNodes().stream().anyMatch(AdvisorPlanNode::hasExternalSort);
    }

    /** Returns the first seq scan node found (for targeted issue reporting). */
    public AdvisorPlanNode firstSeqScanNode() {
        return allNodes().stream().filter(AdvisorPlanNode::isSeqScan).findFirst().orElse(null);
    }

    /** Returns all seq scan nodes (for multi-table queries). */
    public List<AdvisorPlanNode> seqScanNodes() {
        return allNodes().stream().filter(AdvisorPlanNode::isSeqScan).collect(Collectors.toList());
    }

    /** Returns all sort nodes. */
    public List<AdvisorPlanNode> sortNodes() {
        return allNodes().stream().filter(AdvisorPlanNode::isSortNode).collect(Collectors.toList());
    }

    /** Computes total actual rows returned (from root node). */
    public double totalActualRows() {
        return rootNode != null ? rootNode.totalActualRows : 0;
    }

    /** Returns a human-readable summary scan type for display. */
    public String primaryScanType() {
        if (rootNode == null) return "Unknown";
        // Walk to find the most informative leaf-level scan
        List<AdvisorPlanNode> nodes = allNodes();
        for (AdvisorPlanNode n : nodes) {
            if (n.isIndexScan()) return n.nodeType + (n.indexName != null && !"None".equals(n.indexName) ? " on " + n.indexName : "");
            if (n.isBitmapScan()) return n.nodeType;
        }
        for (AdvisorPlanNode n : nodes) {
            if (n.isSeqScan()) return "Seq Scan on " + (n.relationName.isEmpty() ? "table" : n.relationName);
        }
        return rootNode.nodeType;
    }

    /** Aggregate totals from the full node tree. Call after building rootNode. */
    public void aggregateBuffers() {
        for (AdvisorPlanNode n : allNodes()) {
            totalSharedHitBlocks   += n.sharedHitBlocks;
            totalSharedReadBlocks  += n.sharedReadBlocks;
            totalTempReadBlocks    += n.tempReadBlocks;
            totalTempWrittenBlocks += n.tempWrittenBlocks;
        }
    }

    // ─── Factory ─────────────────────────────────────────────────────────
    public static AdvisorPlanAnalysis empty() {
        AdvisorPlanAnalysis a = new AdvisorPlanAnalysis();
        a.rootNode = new AdvisorPlanNode();
        return a;
    }
}
