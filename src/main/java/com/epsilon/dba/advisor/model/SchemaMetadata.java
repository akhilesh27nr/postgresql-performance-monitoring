package com.epsilon.dba.advisor.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * SchemaMetadata — Schema objects (tables, columns, indexes, keys) relevant to
 * the SQL query being analyzed.
 *
 * <p>Populated by SchemaInspector from actual PostgreSQL system catalogs.
 * Never hardcoded.</p>
 */
public class SchemaMetadata {

    /** One column's metadata. */
    public static class ColumnInfo {
        public String name;
        public String dataType;
        public String udtName;       // underlying type for user-defined types
        public boolean isNullable;
        public String defaultValue;
        public int ordinalPosition;
    }

    /** One index's metadata. */
    public static class IndexInfo {
        public String indexName;
        public String tableName;
        public List<String> columns   = new ArrayList<>();
        public boolean isUnique;
        public boolean isPrimary;
        public boolean isPartial;
        public String partialCondition;  // from pg_get_expr(indpred, ...)
        public String indexType;         // btree, hash, gin, gist, brin
        public String fullDefinition;    // from pg_get_indexdef()
        public String sizePretty;
        public long   sizeBytes;
        public boolean isExpression;     // expression index (e.g. LOWER(col))
        public String expressionDef;     // expression text if isExpression

        /** True if this index covers the given column list as a prefix. */
        public boolean coversPrefixOf(List<String> queryColumns) {
            if (columns.isEmpty() || queryColumns.isEmpty()) return false;
            for (int i = 0; i < queryColumns.size() && i < columns.size(); i++) {
                if (!columns.get(i).equalsIgnoreCase(queryColumns.get(i))) return false;
            }
            return true;
        }

        /** True if this index covers all given columns (in any order). */
        public boolean coversAllColumns(List<String> queryColumns) {
            for (String qc : queryColumns) {
                boolean found = columns.stream().anyMatch(ic -> ic.equalsIgnoreCase(qc));
                if (!found) return false;
            }
            return true;
        }
    }

    /** One foreign key constraint. */
    public static class ForeignKeyInfo {
        public String constraintName;
        public List<String> localColumns   = new ArrayList<>();
        public String referencedTable;
        public List<String> referencedColumns = new ArrayList<>();
    }

    /** All metadata for one table. */
    public static class TableInfo {
        public String tableName;
        public String schemaName = "public";
        public double estimatedRows;   // from pg_class.reltuples — labeled clearly
        public long   sizeBytes;
        public String sizePretty;
        public List<ColumnInfo>      columns     = new ArrayList<>();
        public List<String>          primaryKey  = new ArrayList<>();
        public List<ForeignKeyInfo>  foreignKeys = new ArrayList<>();
        public List<IndexInfo>       indexes     = new ArrayList<>();

        /** Returns all index names on this table. */
        public List<String> indexNames() {
            List<String> names = new ArrayList<>();
            for (IndexInfo i : indexes) names.add(i.indexName);
            return names;
        }

        /** Finds an index that covers the given column (single column, any position). */
        public IndexInfo findIndexOnColumn(String column) {
            for (IndexInfo idx : indexes) {
                if (idx.isExpression) continue;
                for (String col : idx.columns) {
                    if (col.equalsIgnoreCase(column)) return idx;
                }
            }
            return null;
        }

        /** Finds an index that covers a list of columns as a prefix. */
        public IndexInfo findIndexCoveringPrefix(List<String> columns) {
            for (IndexInfo idx : indexes) {
                if (!idx.isExpression && idx.coversPrefixOf(columns)) return idx;
            }
            return null;
        }

        /** Finds any index covering all the given columns. */
        public IndexInfo findIndexCoveringAll(List<String> cols) {
            for (IndexInfo idx : indexes) {
                if (!idx.isExpression && idx.coversAllColumns(cols)) return idx;
            }
            return null;
        }
    }

    // ─── Root container ───────────────────────────────────────────────────
    public Map<String, TableInfo> tables = new HashMap<>();

    public TableInfo getTable(String name) {
        return tables.get(name.toLowerCase());
    }

    public boolean hasTable(String name) {
        return tables.containsKey(name.toLowerCase());
    }
}
