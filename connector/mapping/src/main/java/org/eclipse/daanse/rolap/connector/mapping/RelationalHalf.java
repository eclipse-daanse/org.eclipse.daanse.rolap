/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   SmartCity Jena - initial
 */
package org.eclipse.daanse.rolap.connector.mapping;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.ModelElement;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.olap.metadata.relational.ColumnDef;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.eclipse.daanse.olap.metadata.relational.InlineTableDef;
import org.eclipse.daanse.olap.metadata.relational.OrderedColumnDef;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.SqlExpressionColumnDef;
import org.eclipse.daanse.olap.metadata.relational.SqlStatement;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.rolap.mapping.model.database.relational.ExpressionColumn;
import org.eclipse.daanse.rolap.mapping.model.database.relational.InlineTable;
import org.eclipse.daanse.rolap.mapping.model.database.relational.OrderedColumn;
import org.eclipse.daanse.rolap.mapping.model.database.relational.SortingDirection;
import org.eclipse.daanse.rolap.mapping.model.database.source.InlineTableSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.SqlSelectSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;

/**
 * The relational half of a mapping as the description's own types: each schema, table and column of the
 * mapping becomes one identity of the description, found again by the mapping object (an identity map, as the
 * mapping's objects compare by identity); a source becomes a value that names those identities.
 *
 * <p>A table is built with all its columns the first time anything names it, and a table in a schema builds the
 * whole schema, since a schema and a table are complete once handed out. CWM stays at this seam: nothing behind it
 * sees a CWM object.
 */
public final class RelationalHalf {

    private final Map<Schema, DatabaseSchemaDef> schemas = new LinkedHashMap<>();
    private final Map<Object, TableDef> tables = new IdentityHashMap<>();
    private final Map<Column, ColumnDef> columns = new IdentityHashMap<>();

    /** The schemas met so far, in the order they were met. */
    public List<DatabaseSchemaDef> schemas() {
        // copies of a schema share its description (schema(...)): each description once
        return schemas.values().stream().distinct().toList();
    }

    /** The description's column for a mapping column; {@code null} for none. */
    public ColumnDef column(Column column) {
        if (column == null) {
            return null;
        }
        ColumnDef known = columns.get(column);
        if (known != null) {
            return known;
        }
        if (column instanceof ExpressionColumn expression) {
            ColumnDef def = new SqlExpressionColumnDef(column.getName(), null, statements(expression.getSqls()));
            columns.put(column, def);
            return def;
        }
        if (column.getOwner() instanceof NamedColumnSet owner) {
            table(owner);
        } else if (column.getOwner() instanceof InlineTable inline) {
            inlineTable(inline);
        }
        // a column no table of the mapping owns is named by itself; the validator cannot place it
        return columns.computeIfAbsent(column, c -> typed(c, null));
    }

    /** The description's table for a mapping table, built with its schema on first sight. */
    public TableDef table(NamedColumnSet table) {
        TableDef known = tables.get(table);
        if (known != null) {
            return known;
        }
        if (table.getNamespace() instanceof Schema schema && !schemas.containsKey(schema)) {
            schema(schema);
            known = tables.get(table);
            if (known != null) {
                return known;
            }
        }
        // a table that names its schema without being listed in it (a partial model) keeps the schema for SQL
        TableDef alone = table.getNamespace() instanceof Schema named
                ? DatabaseSchemaDef.build(named.getName(), s -> s.table(table.getName(), t -> columnsOf(table, t)))
                        .table(table.getName()).orElseThrow()
                : TableDef.build(table.getName(), t -> columnsOf(table, t));
        register(table, alone);
        return alone;
    }

    /** The description's schema for a mapping schema, built with all its tables on first sight. */
    public DatabaseSchemaDef schema(Schema schema) {
        DatabaseSchemaDef known = schemas.get(schema);
        if (known != null) {
            return known;
        }
        // a second schema object of a name met before is a copy of the same database schema (a test copies the
        // catalog and still names columns of the original): its tables and columns are those of that name, as
        // ROLAP reads them by name -- one database, one description
        for (Map.Entry<Schema, DatabaseSchemaDef> met : schemas.entrySet()) {
            if (java.util.Objects.equals(met.getKey().getName(), schema.getName())) {
                DatabaseSchemaDef same = met.getValue();
                schemas.put(schema, same);
                for (ModelElement element : schema.getOwnedElement() == null ? List.<ModelElement>of()
                        : schema.getOwnedElement()) {
                    if (element instanceof NamedColumnSet member) {
                        // a table only the copy has is described on its own when met (table(...))
                        same.table(member.getName()).ifPresent(table -> register(member, table));
                    }
                }
                return same;
            }
        }
        // a mapping may hold two tables of one name in a schema (tests add the same aggregation table again);
        // the database knows one, and ROLAP finds the first by name -- so does the description
        java.util.Set<String> seen = new java.util.HashSet<>();
        DatabaseSchemaDef built = DatabaseSchemaDef.build(schema.getName(), s -> {
            for (ModelElement element : schema.getOwnedElement() == null ? List.<ModelElement>of() : schema.getOwnedElement()) {
                if (element instanceof NamedColumnSet member
                        && seen.add(member.getName().toLowerCase(java.util.Locale.ROOT))) {
                    s.add(member.getName(), member instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.View
                            ? TableDef.Kind.VIEW : TableDef.Kind.TABLE, null, t -> columnsOf(member, t));
                }
            }
        });
        schemas.put(schema, built);
        for (ModelElement element : schema.getOwnedElement() == null ? List.<ModelElement>of() : schema.getOwnedElement()) {
            if (element instanceof NamedColumnSet member) {
                register(member, built.table(member.getName()).orElseThrow());
            }
        }
        return built;
    }

    /**
     * A cube's facts: its source, the aggregation tables and excludes the mapping keeps on the fact table, and the
     * writeback table. The description hangs them on the cube (CubeFacts), not on the source, which is a value.
     */
    public org.eclipse.daanse.olap.metadata.relational.CubeFacts facts(org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube cube,
            java.util.function.Function<org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector, String> usageName) {
        List<org.eclipse.daanse.olap.metadata.relational.AggregationTableDef> aggregationTables = new ArrayList<>();
        List<org.eclipse.daanse.olap.metadata.relational.AggregationExcludeDef> excludes = new ArrayList<>();
        if (cube.getSource() instanceof TableSource facts) {
            for (var table : facts.getAggregationTables()) {
                aggregationTables.add(aggregationTable(table));
            }
            excludes.addAll(excludes(facts.getAggregationExcludes()));
        }
        var writeback = cube.getWritebackTable();
        return new org.eclipse.daanse.olap.metadata.relational.CubeFacts(source(cube.getSource()), aggregationTables, excludes, writeback == null ? null
                : new org.eclipse.daanse.olap.metadata.relational.WritebackTableDef(writeback.getName(), writeback.getSchema(),
                        writeback.getWritebackAttribute().stream().map(a -> new org.eclipse.daanse.olap.metadata.relational.WritebackTableDef.Attribute(
                                usageName.apply(a.getDimensionConnector()), column(a.getColumn()))).toList(),
                        writeback.getWritebackMeasure().stream().map(m -> new org.eclipse.daanse.olap.metadata.relational.WritebackTableDef.Measure(
                                m.getName(), column(m.getColumn()), m.isEditable())).toList()));
    }

    private org.eclipse.daanse.olap.metadata.relational.AggregationTableDef aggregationTable(org.eclipse.daanse.rolap.mapping.model.database.aggregation.AggregationTable table) {
        var columns = new org.eclipse.daanse.olap.metadata.relational.AggregationTableDef.Columns(
                table.getAggregationFactCount() == null ? null : column(table.getAggregationFactCount().getColumn()),
                table.getAggregationIgnoreColumns().stream().map(c -> column(c.getColumn())).toList(),
                table.getAggregationForeignKeys().stream().map(k -> new org.eclipse.daanse.olap.metadata.relational.AggregationTableDef.ForeignKey(
                        column(k.getFactColumn()), column(k.getAggregationColumn()))).toList(),
                table.getAggregationMeasures().stream().map(m -> new org.eclipse.daanse.olap.metadata.relational.AggregationTableDef.Measure(m.getName(),
                        column(m.getColumn()), m.getRollupType())).toList(),
                table.getAggregationLevels().stream().map(l -> new org.eclipse.daanse.olap.metadata.relational.AggregationTableDef.Level(l.getName(),
                        column(l.getColumn()), column(l.getNameColumn()), column(l.getCaptionColumn()),
                        l.getOrdinalColumns().stream().map(this::column).toList(), l.isCollapsed(),
                        l.getAggregationLevelProperties().stream().map(p -> new org.eclipse.daanse.olap.metadata.relational.AggregationTableDef.LevelProperty(
                                p.getName(), column(p.getColumn()))).toList())).toList(),
                table.getAggregationMeasureFactCounts().stream().map(f -> new org.eclipse.daanse.olap.metadata.relational.AggregationTableDef.MeasureFactCount(
                        column(f.getFactColumn()), column(f.getColumn()))).toList());
        return switch (table) {
        case org.eclipse.daanse.rolap.mapping.model.database.aggregation.ExplicitAggregationTable named -> new org.eclipse.daanse.olap.metadata.relational.AggregationTableDef.ByName(
                named.getTable() == null ? null : table(named.getTable()), rowCount(named.getApproxRowCount()), columns, named.isIgnorecase());
        case org.eclipse.daanse.rolap.mapping.model.database.aggregation.PatternAggregationTable pattern -> new org.eclipse.daanse.olap.metadata.relational.AggregationTableDef.ByPattern(
                pattern.getPattern(), excludes(pattern.getExcludes()), columns, pattern.isIgnorecase());
        default -> throw new UnsupportedOperationException(
                "The mapping connector does not translate this yet: an aggregation table " + table.eClass().getName());
        };
    }

    private static List<org.eclipse.daanse.olap.metadata.relational.AggregationExcludeDef> excludes(List<org.eclipse.daanse.rolap.mapping.model.database.aggregation.AggregationExclude> excludes) {
        return excludes.stream().map(e -> new org.eclipse.daanse.olap.metadata.relational.AggregationExcludeDef(e.getName(), e.getPattern(), e.isIgnorecase()))
                .toList();
    }

    private static Integer rowCount(String text) {
        try {
            return text == null || text.isBlank() ? null : Integer.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private TableDef inlineTable(InlineTable inline) {
        TableDef known = tables.get(inline);
        if (known != null) {
            return known;
        }
        TableDef table = TableDef.build(inline.getName(), t -> columnsOf(inline, t));
        register(inline, table);
        return table;
    }

    private static void columnsOf(org.eclipse.daanse.cwm.model.cwm.objectmodel.core.Classifier owner,
            DatabaseSchemaDef.TableBuilder table) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        // a partial model (a test double of a table) may hold no feature list at all
        for (var feature : owner.getFeature() == null ? List.<org.eclipse.daanse.cwm.model.cwm.objectmodel.core.Feature>of() : owner.getFeature()) {
            // a column named twice is one column of the database, the first
            if (feature instanceof Column column && !(column instanceof ExpressionColumn)
                    && seen.add(column.getName().toLowerCase(java.util.Locale.ROOT))) {
                // the type the database declares, as SQL names it (an inline table hands it to its VALUES SQL) and as
                // JDBC codes it (the SQL family types a level's key by it, as RolapLevel does from the CWM type)
                // its size, scale and whether it takes NULL, as DBSCHEMA_COLUMNS shows them (RolapCatalog)
                var simple = column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType st
                        ? st : null;
                table.column(column.getName(), null,
                        simple == null ? null : (int) simple.getCharacterMaximumLength(),
                        simple == null ? null : (int) simple.getNumericScale(),
                        column.getIsNullable() == null || column.getIsNullable().getValue() == 1,
                        column.getType() == null ? null : column.getType().getName(),
                        column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType st
                                ? org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes.jdbcType(st)
                                : null);
            }
        }
    }

    /**
     * A description of a mapping column that no described table holds under its name, with the type the column
     * itself declares: ROLAP types a level's key by the level's own column (RolapLevel.getType), so a column of
     * another copy of a table keys its level as that column says.
     */
    private static PhysicalColumnDef typed(Column column, TableDef table) {
        return new PhysicalColumnDef(column.getName(), table, null, null, null, true,
                column.getType() == null ? null : column.getType().getName(),
                column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType st
                        ? org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes.jdbcType(st)
                        : null);
    }

    private void register(org.eclipse.daanse.cwm.model.cwm.objectmodel.core.Classifier owner, TableDef table) {
        tables.put(owner, table);
        // a partial model (a test double of a table) may hold no feature list at all
        for (var feature : owner.getFeature() == null ? List.<org.eclipse.daanse.cwm.model.cwm.objectmodel.core.Feature>of() : owner.getFeature()) {
            if (feature instanceof Column column && !(column instanceof ExpressionColumn)) {
                // a table of a name met before maps onto the first; a column only it names stands beside it
                ColumnDef described = table.column(column.getName()).<ColumnDef>map(c -> c).orElse(null);
                // a column that names its type where the described one of that name does not keeps it (a copied
                // catalog loses the type references of its columns; the level of the original column is typed)
                if (described == null || (column.getType() != null && described instanceof PhysicalColumnDef p
                        && p.jdbcType().isEmpty() && p.sqlType().isEmpty())) {
                    described = typed(column, table);
                }
                columns.put(column, described);
            }
        }
    }

    /** One description per mapping source node, so that a node and the same node inside a join stay one object. */
    private final Map<Object, RelationalSource> sources = new IdentityHashMap<>();

    /**
     * The description's source for a mapping source; {@code null} for none. The same mapping node gives the same
     * description object, also as the side of a join: an art that compares relations by identity (ROLAP's query
     * recorder) keeps doing so on the description.
     */
    public RelationalSource source(org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource source) {
        if (source == null) {
            return null;
        }
        RelationalSource known = sources.get(source);
        if (known == null) {
            known = describe(source);
            sources.put(source, known);
        }
        return known;
    }

    private RelationalSource describe(org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource source) {
        return switch (source) {
        case null -> null;
        case TableSource t -> new RelationalSource.Table(t.getAlias(), table(t.getTable()),
                t.getSqlWhereExpression() == null ? null : statement(t.getSqlWhereExpression()),
                t.getOptimizationHints() == null ? List.of() : t.getOptimizationHints().stream()
                        .map(h -> new RelationalSource.OptimizationHint(h.getType(), h.getValue())).toList());
        case JoinSource j -> new RelationalSource.Join(
                new RelationalSource.Element(j.getLeft().getAlias(), column(j.getLeft().getKey()),
                        source(j.getLeft().getSource())),
                new RelationalSource.Element(j.getRight().getAlias(), column(j.getRight().getKey()),
                        source(j.getRight().getSource())));
        case SqlSelectSource s -> new RelationalSource.SqlSelect(s.getAlias(),
                s.getSql() == null ? List.of() : statements(s.getSql().getDialectStatements()));
        case InlineTableSource i -> new RelationalSource.Inline(i.getAlias(), inline(i.getTable()));
        default -> throw new UnsupportedOperationException(
                "The mapping connector does not translate this yet: a source " + source.eClass().getName());
        };
    }

    /** An inline table with its rows, each value in the order of the table's columns. */
    private InlineTableDef inline(InlineTable inline) {
        TableDef table = inlineTable(inline);
        List<List<Object>> rows = new ArrayList<>();
        if (inline.getExtent() != null) {
            for (var row : org.eclipse.daanse.cwm.model.cwm.resource.relational.util.RowSets.rows(inline.getExtent())) {
                Map<String, Object> byName = new LinkedHashMap<>();
                for (var slot : org.eclipse.daanse.cwm.model.cwm.resource.relational.util.Rows.slots(row)) {
                    byName.put(((Column) slot.getFeature()).getName(), slot.getDataValue());
                }
                List<Object> values = new ArrayList<>();
                for (PhysicalColumnDef column : table.columns()) {
                    values.add(byName.get(column.name()));
                }
                rows.add(values);
            }
        }
        return new InlineTableDef(table, rows);
    }

    public List<OrderedColumnDef> ordered(List<OrderedColumn> columns) {
        List<OrderedColumnDef> out = new ArrayList<>();
        for (OrderedColumn column : columns) {
            out.add(new OrderedColumnDef(column(column.getColumn()), column.getDirection() == SortingDirection.DESC
                    ? OrderedColumnDef.Direction.DESC : OrderedColumnDef.Direction.ASC));
        }
        return out;
    }

    private static List<SqlStatement> statements(
            List<org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement> statements) {
        return statements.stream().map(RelationalHalf::statement).toList();
    }

    private static SqlStatement statement(org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement statement) {
        return new SqlStatement(statement.getDialects() == null ? List.of() : List.copyOf(statement.getDialects()),
                statement.getBody());
    }
}
