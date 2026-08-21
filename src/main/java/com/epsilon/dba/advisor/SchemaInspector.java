package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.model.SchemaMetadata;
import com.epsilon.dba.advisor.model.SchemaMetadata.*;

import java.sql.*;
import java.util.*;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SchemaInspector — Step 2 of the Query Advisor pipeline.
 *
 * <p>Queries PostgreSQL system catalogs to retrieve schema metadata
 * (tables, columns, indexes, primary keys, foreign keys) for the tables
 * referenced by the SQL query. All queries are strictly read-only.</p>
 *
 * <p>Never assumes a specific database schema — all metadata is derived
 * from the actual connected database.</p>
 */
public class SchemaInspector {

    private static final Logger log = Logger.getLogger(SchemaInspector.class.getName());

    // Patterns to extract table names after FROM/JOIN/UPDATE/INTO keywords
    private static final Pattern TABLE_REF_PATTERN = Pattern.compile(
        "(?:FROM|JOIN|UPDATE|INTO)\\s+([a-zA-Z_][a-zA-Z0-9_.]*)",
        Pattern.CASE_INSENSITIVE
    );

    /**
     * Extracts table names referenced in the SQL query (simple token-based approach).
     * Strips schema qualifiers (e.g., "public.orders" → "orders").
     */
    public static Set<String> extractTableNames(String sql) {
        Set<String> tables = new LinkedHashSet<>();
        Matcher m = TABLE_REF_PATTERN.matcher(sql);
        while (m.find()) {
            String ref = m.group(1).trim();
            // Strip schema prefix (e.g. public.orders → orders)
            if (ref.contains(".")) {
                ref = ref.substring(ref.lastIndexOf('.') + 1);
            }
            // Strip aliases: table names are single tokens — stop at space
            tables.add(ref.toLowerCase());
        }
        return tables;
    }

    /**
     * Inspects the given tables in the active database and returns SchemaMetadata.
     *
     * @param conn   Active JDBC connection
     * @param tables Set of table names to inspect
     * @return Populated SchemaMetadata
     */
    public static SchemaMetadata inspect(Connection conn, Set<String> tables) {
        SchemaMetadata meta = new SchemaMetadata();
        for (String table : tables) {
            try {
                TableInfo info = inspectTable(conn, table);
                if (info != null) {
                    meta.tables.put(table.toLowerCase(), info);
                }
            } catch (SQLException e) {
                log.warning("Failed to inspect table '" + table + "': " + e.getMessage());
            }
        }
        return meta;
    }

    private static TableInfo inspectTable(Connection conn, String tableName) throws SQLException {
        TableInfo info = new TableInfo();
        info.tableName = tableName;

        // ── Estimated row count + size from pg_class ──────────────────────
        String classSql = """
            SELECT c.reltuples::bigint,
                   pg_relation_size(c.oid),
                   pg_size_pretty(pg_relation_size(c.oid))
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE c.relname = ? AND n.nspname = 'public' AND c.relkind = 'r'
            """;
        try (PreparedStatement ps = conn.prepareStatement(classSql)) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    info.estimatedRows = rs.getLong(1);
                    info.sizeBytes     = rs.getLong(2);
                    info.sizePretty    = rs.getString(3);
                } else {
                    return null; // Table does not exist in public schema
                }
            }
        }

        // ── Columns ───────────────────────────────────────────────────────
        String colSql = """
            SELECT column_name, data_type, udt_name, is_nullable, column_default, ordinal_position
            FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = ?
            ORDER BY ordinal_position
            """;
        try (PreparedStatement ps = conn.prepareStatement(colSql)) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ColumnInfo col = new ColumnInfo();
                    col.name            = rs.getString("column_name");
                    col.dataType        = rs.getString("data_type");
                    col.udtName         = rs.getString("udt_name");
                    col.isNullable      = "YES".equals(rs.getString("is_nullable"));
                    col.defaultValue    = rs.getString("column_default");
                    col.ordinalPosition = rs.getInt("ordinal_position");
                    info.columns.add(col);
                }
            }
        }

        // ── Primary key ───────────────────────────────────────────────────
        String pkSql = """
            SELECT kcu.column_name
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kcu
              ON tc.constraint_name = kcu.constraint_name
             AND tc.table_schema    = kcu.table_schema
            WHERE tc.constraint_type = 'PRIMARY KEY'
              AND tc.table_schema    = 'public'
              AND tc.table_name      = ?
            ORDER BY kcu.ordinal_position
            """;
        try (PreparedStatement ps = conn.prepareStatement(pkSql)) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    info.primaryKey.add(rs.getString(1));
                }
            }
        }

        // ── Foreign keys ──────────────────────────────────────────────────
        String fkSql = """
            SELECT tc.constraint_name,
                   kcu.column_name AS local_col,
                   ccu.table_name  AS ref_table,
                   ccu.column_name AS ref_col
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kcu
              ON tc.constraint_name = kcu.constraint_name AND tc.table_schema = kcu.table_schema
            JOIN information_schema.constraint_column_usage ccu
              ON ccu.constraint_name = tc.constraint_name AND ccu.table_schema = tc.table_schema
            WHERE tc.constraint_type = 'FOREIGN KEY'
              AND tc.table_schema    = 'public'
              AND tc.table_name      = ?
            ORDER BY tc.constraint_name, kcu.ordinal_position
            """;
        try (PreparedStatement ps = conn.prepareStatement(fkSql)) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                Map<String, ForeignKeyInfo> fkMap = new LinkedHashMap<>();
                while (rs.next()) {
                    String name     = rs.getString("constraint_name");
                    String refTable = rs.getString("ref_table");
                    ForeignKeyInfo fk = fkMap.computeIfAbsent(name, k -> {
                        ForeignKeyInfo f = new ForeignKeyInfo();
                        f.constraintName = k;
                        f.referencedTable = refTable;
                        return f;
                    });
                    fk.localColumns.add(rs.getString("local_col"));
                    fk.referencedColumns.add(rs.getString("ref_col"));
                }
                info.foreignKeys.addAll(fkMap.values());
            }
        }

        // ── Indexes ───────────────────────────────────────────────────────
        String idxSql = """
            SELECT
                i.relname           AS index_name,
                ix.indisunique      AS is_unique,
                ix.indisprimary     AS is_primary,
                pg_get_indexdef(ix.indexrelid) AS full_def,
                pg_size_pretty(pg_relation_size(i.oid)) AS size_pretty,
                pg_relation_size(i.oid)                 AS size_bytes,
                am.amname           AS index_type,
                pg_get_expr(ix.indpred, ix.indrelid)    AS partial_condition,
                ix.indexprs IS NOT NULL                  AS is_expression
            FROM pg_index ix
            JOIN pg_class i  ON i.oid  = ix.indexrelid
            JOIN pg_class t  ON t.oid  = ix.indrelid
            JOIN pg_am    am ON am.oid = i.relam
            JOIN pg_namespace n ON n.oid = t.relnamespace
            WHERE t.relname = ? AND n.nspname = 'public'
            ORDER BY i.relname
            """;
        try (PreparedStatement ps = conn.prepareStatement(idxSql)) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    IndexInfo idx = new IndexInfo();
                    idx.indexName       = rs.getString("index_name");
                    idx.tableName       = tableName;
                    idx.isUnique        = rs.getBoolean("is_unique");
                    idx.isPrimary       = rs.getBoolean("is_primary");
                    idx.fullDefinition  = rs.getString("full_def");
                    idx.sizePretty      = rs.getString("size_pretty");
                    idx.sizeBytes       = rs.getLong("size_bytes");
                    idx.indexType       = rs.getString("index_type");
                    idx.partialCondition= rs.getString("partial_condition");
                    idx.isPartial       = idx.partialCondition != null && !idx.partialCondition.isBlank();
                    idx.isExpression    = rs.getBoolean("is_expression");

                    // Extract column names from the index definition
                    idx.columns = extractIndexColumns(conn, ix -> {}, idx.indexName, tableName);
                    info.indexes.add(idx);
                }
            }
        }

        return info;
    }

    /** Extracts ordered column names from pg_index attribute list. */
    private static List<String> extractIndexColumns(Connection conn, java.util.function.Consumer<Void> ignored,
                                                     String indexName, String tableName) {
        List<String> cols = new ArrayList<>();
        String sql = """
            SELECT a.attname
            FROM pg_index ix
            JOIN pg_class  i ON i.oid = ix.indexrelid
            JOIN pg_class  t ON t.oid = ix.indrelid
            JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY(ix.indkey)
            WHERE i.relname = ?
            ORDER BY array_position(ix.indkey, a.attnum::smallint)
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, indexName);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    cols.add(rs.getString(1));
                }
            }
        } catch (SQLException e) {
            log.fine("Could not extract columns for index " + indexName + ": " + e.getMessage());
        }
        return cols;
    }
}
