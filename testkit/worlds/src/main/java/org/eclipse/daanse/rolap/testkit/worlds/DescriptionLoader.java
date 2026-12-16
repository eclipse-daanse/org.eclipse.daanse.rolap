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
package org.eclipse.daanse.rolap.testkit.worlds;

import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.DimensionUsageDef;
import org.eclipse.daanse.olap.metadata.model.ExplicitHierarchyDef;
import org.eclipse.daanse.olap.metadata.model.HierarchyDef;
import org.eclipse.daanse.olap.metadata.model.LevelDef;
import org.eclipse.daanse.olap.metadata.model.MeasureDef;
import org.eclipse.daanse.olap.metadata.model.MemberPropertyDef;
import org.eclipse.daanse.olap.metadata.model.ParentChildHierarchyDef;
import org.eclipse.daanse.olap.metadata.model.PhysicalCubeDef;
import org.eclipse.daanse.olap.metadata.relational.ColumnDef;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.SqlExpressionColumnDef;
import org.eclipse.daanse.olap.provider.api.spi.MemberKeys;
import org.eclipse.daanse.olap.provider.api.spi.MemberSpec;
import org.eclipse.daanse.olap.provider.memory.MemoryStore;

/**
 * Fills a memory store from the relational half of a description and the CSV data of its tables, reading the bindings
 * the relational art reads. Tables, joins and inline tables only; SQL text and SQL expressions are refused by name.
 */
final class DescriptionLoader {

    /** The word a CSV of this testkit writes where a column holds no value. */
    private static final String NULL_IN_CSV = "NULL";

    private final Map<String, URL> csvResources;
    /** Rows held in memory by table, read like the rows of a CSV: a value as its text, {@code NULL} for none. */
    private final Map<String, List<Map<String, String>>> heldRows;
    private final Map<String, List<Map<String, String>>> tables = new LinkedHashMap<>();

    DescriptionLoader(Map<String, URL> csvResources) {
        this(csvResources, Map.of());
    }

    DescriptionLoader(Map<String, URL> csvResources, Map<String, List<Map<String, String>>> heldRows) {
        this.csvResources = csvResources;
        this.heldRows = heldRows;
    }

    /** The store over {@code catalog}, filled from the CSV tables its cubes and hierarchies are bound to. */
    MemoryStore store(CatalogDef catalog) {
        MemoryStore store = MemoryStore.of(catalog);
        for (var cube : catalog.cubes()) {
            if (cube instanceof PhysicalCubeDef physical) {
                fill(store, physical);
            }
        }
        return store;
    }

    private void fill(MemoryStore store, PhysicalCubeDef cube) {
        RelationalSource facts = cube.facts()
                .orElseThrow(() -> unsupported("cube " + cube.name() + " names no fact table")).source();
        List<Map<String, String>> factRows = rows(facts, "cube " + cube.name());
        // the members: every row of what a hierarchy reads, with or without facts
        for (DimensionUsageDef usage : cube.dimensions()) {
            for (HierarchyDef hierarchy : usage.dimension().hierarchies()) {
                MemoryStore.Members members = store.members(usage.dimension().name(), hierarchy.name());
                // ROLAP reads the members of a level ordered by key; the store keeps the order it is given
                List<MemberSpec[]> paths = new ArrayList<>();
                for (Map<String, String> row : hierarchyRows(hierarchy, facts, cube)) {
                    MemberSpec[] path = path(hierarchy, row, facts, cube);
                    if (path.length > 0) {
                        paths.add(path);
                    }
                }
                paths.sort(DescriptionLoader::compareByKeys);
                paths.forEach(members::addPath);
            }
        }
        // the facts
        for (Map<String, String> row : factRows) {
            MemoryStore.FactBuilder fact = store.fact(cube.name());
            for (DimensionUsageDef usage : cube.dimensions()) {
                for (HierarchyDef hierarchy : usage.dimension().hierarchies()) {
                    Map<String, String> dimensionRow = dimensionRow(usage, hierarchy, facts, cube, row);
                    if (dimensionRow == null) {
                        // a foreign key that finds no row: the join drops the fact under every member of
                        // this hierarchy, only the All member still sees it. An empty path says just that.
                        fact.atHierarchy(usage.name(), hierarchy.name());
                        continue;
                    }
                    MemberSpec[] path = path(hierarchy, dimensionRow, facts, cube);
                    // a usage may join the facts to a level above the leaves; the fact then ends there
                    int joinedAt = joinedLevel(usage, hierarchy);
                    if (joinedAt >= 0 && hierarchy instanceof ExplicitHierarchyDef) {
                        path = Arrays.copyOf(path, Math.min(path.length, joinedAt + 1));
                    }
                    Object[] keys = new Object[path.length];
                    for (int k = 0; k < path.length; k++) {
                        keys[k] = path[k].key();
                    }
                    fact.atHierarchy(usage.name(), hierarchy.name(), keys);
                }
            }
            for (MeasureDef measure : cube.measures()) {
                Object value = measureValue(measure, row);
                if (value != null) {
                    fact.value(measure.name(), value);
                }
                // the fields an ordered aggregator sorts by, named as the store reads them (the column's qualified
                // name); an empty cell orders first, as the relational loader's ''
                if (measure.aggregator() instanceof AggregatorDef.OverOrderedValues ordered) {
                    for (var column : ordered.orderBy()) {
                        String cell = value(row, column.column());
                        fact.value(column.column().toString(), orderKey(cell == null ? "" : cell));
                    }
                }
            }
            fact.add();
        }
    }

    /** The index of the level a usage joins the facts to; -1 for the leaves or a level the hierarchy lacks. */
    private static int joinedLevel(DimensionUsageDef usage, HierarchyDef hierarchy) {
        if (usage.join() == null || usage.join().level() == null) {
            return -1;
        }
        for (int i = 0; i < hierarchy.levels().size(); i++) {
            if (hierarchy.levels().get(i).name().equals(usage.join().level())) {
                return i;
            }
        }
        return -1;
    }

    /** The rows a hierarchy reads; without a source of its own it reads the facts of the cube. */
    private List<Map<String, String>> hierarchyRows(HierarchyDef hierarchy, RelationalSource facts, PhysicalCubeDef cube) {
        var own = hierarchy.rows().flatMap(r -> r.ownSource());
        return own.isPresent() ? rows(own.get(), "hierarchy " + hierarchy.name()) : rows(facts, "cube " + cube.name());
    }

    /** The row of what a hierarchy reads that a fact row points at. */
    private Map<String, String> dimensionRow(DimensionUsageDef usage, HierarchyDef hierarchy, RelationalSource facts,
            PhysicalCubeDef cube, Map<String, String> factRow) {
        var own = hierarchy.rows().flatMap(r -> r.ownSource());
        if (usage.join() == null || usage.join().foreignKey() == null || own.isEmpty()
                || sameTable(own.get(), facts)) {
            return factRow; // the levels are columns of the fact table
        }
        // the foreign key points at the key of the joined level, or else at the primary key
        int joinedAt = joinedLevel(usage, hierarchy);
        ColumnDef joinKey = joinedAt >= 0 && hierarchy.levels().get(joinedAt).columns().isPresent()
                ? hierarchy.levels().get(joinedAt).columns().get().firstKey()
                : hierarchy.rows().map(r -> r.primaryKey()).orElse(null);
        if (joinKey == null) {
            throw unsupported("hierarchy " + hierarchy.name() + " is joined but has no primary key");
        }
        String foreignKey = value(factRow, usage.join().foreignKey());
        if (foreignKey == null) {
            return null;
        }
        for (Map<String, String> row : hierarchyRows(hierarchy, facts, cube)) {
            if (foreignKey.equals(value(row, joinKey))) {
                return row;
            }
        }
        return null;
    }

    private static boolean sameTable(RelationalSource a, RelationalSource b) {
        return a instanceof RelationalSource.Table x && b instanceof RelationalSource.Table y && x.table() == y.table();
    }

    /**
     * The members from the top down that a row stands for. In an explicit hierarchy that is one per level, ending
     * where a level has no value; in a parent-child hierarchy it is the row's ancestors, found by following the
     * parent column, and then the row itself.
     */
    private MemberSpec[] path(HierarchyDef hierarchy, Map<String, String> row, RelationalSource facts,
            PhysicalCubeDef cube) {
        if (hierarchy instanceof ParentChildHierarchyDef parentChild) {
            LevelDef level = parentChild.level();
            var parentColumns = parentChild.columns();
            List<MemberSpec> chain = new ArrayList<>();
            Map<String, String> current = row;
            while (current != null && chain.size() < 64) {
                MemberSpec[] self = path(List.of(level), current);
                if (self.length == 0) {
                    break;
                }
                chain.add(0, self[0]);
                String parentKey = parentColumns.isEmpty() ? null : value(current, parentColumns.get().parent());
                if (parentKey == null || parentKey.equalsIgnoreCase(NULL_IN_CSV)
                        || parentKey.equals(parentColumns.get().nullParentValue())) {
                    break;
                }
                Map<String, String> parent = null;
                ColumnDef key = keyColumns(level).firstKey();
                for (Map<String, String> candidate : hierarchyRows(hierarchy, facts, cube)) {
                    if (parentKey.equals(value(candidate, key))) {
                        parent = candidate;
                        break;
                    }
                }
                current = parent;
            }
            return chain.toArray(new MemberSpec[0]);
        }
        return path(hierarchy.levels(), row);
    }

    private static LevelColumns keyColumns(LevelDef level) {
        LevelColumns columns = level.columns()
                .orElseThrow(() -> unsupported("level " + level.name() + " has no key column"));
        // a level over SQL expressions (key, name or caption) is read by the database; the provider evaluates no SQL
        List<ColumnDef> reads = new ArrayList<>(columns.keys());
        reads.add(columns.name());
        reads.add(columns.caption());
        for (ColumnDef read : reads) {
            if (read instanceof SqlExpressionColumnDef) {
                throw unsupported("level " + level.name() + " reads a SQL expression");
            }
        }
        return columns;
    }

    private static MemberSpec[] path(List<LevelDef> levels, Map<String, String> row) {
        List<MemberSpec> path = new ArrayList<>();
        for (LevelDef level : levels) {
            LevelColumns columns = keyColumns(level);
            String key = valueOfLevel(columns, columns.firstKey(), row);
            if (key == null) {
                break;
            }
            String name = columns.name() == null ? null : value(row, columns.name());
            // What the CSV writes for a SQL NULL, as the importer of the relational way reads it too: a name that is
            // not there is blank -- which is what a level hiding blank names looks for -- and a key that is not
            // there is the stand-in for a coordinate the data leaves open.
            if (NULL_IN_CSV.equals(name)) {
                name = "";
            }
            Object memberKey = NULL_IN_CSV.equals(key) ? MemberKeys.MISSING : key;
            MemberSpec spec = name == null ? MemberSpec.of(memberKey) : MemberSpec.of(memberKey, name);
            if (columns.caption() != null && value(row, columns.caption()) != null) {
                spec = spec.caption(value(row, columns.caption()));
            }
            // ROLAP orders by the first ordinal column only
            if (!columns.ordinals().isEmpty()) {
                String ordinal = value(row, columns.ordinals().get(0).column());
                if (ordinal != null) {
                    spec = spec.orderKey(orderKey(ordinal));
                }
            }
            if (!level.properties().isEmpty()) {
                Map<String, Object> properties = new LinkedHashMap<>();
                for (MemberPropertyDef property : level.properties()) {
                    if (property.column() != null && value(row, property.column()) != null) {
                        properties.put(property.name(), value(row, property.column()));
                    }
                }
                spec = spec.properties(properties);
            }
            path.add(spec);
        }
        return path.toArray(new MemberSpec[0]);
    }

    /** The value of a level's column, read under the alias of the source the level names, if it names one. */
    private static String valueOfLevel(LevelColumns columns, ColumnDef column, Map<String, String> row) {
        if (columns.sourceAlias() != null) {
            String aliased = row.get(columns.sourceAlias() + "." + column.name());
            if (aliased != null) {
                return aliased;
            }
        }
        return value(row, column);
    }

    /** The value of a column in a row; a row names its columns with their table, as a join has several. */
    private static String value(Map<String, String> row, ColumnDef column) {
        if (column instanceof SqlExpressionColumnDef) {
            throw unsupported("a column is a SQL expression: " + column.name());
        }
        PhysicalColumnDef physical = (PhysicalColumnDef) column;
        if (physical.table() == null) {
            // a column named without its table (an order-by column of an aggregate, say): the relational way finds
            // it in the one table the query reads, so does this
            String suffix = "." + physical.name();
            return row.entrySet().stream().filter(e -> e.getKey().endsWith(suffix)).map(Map.Entry::getValue)
                    .filter(Objects::nonNull).findFirst().orElse(null);
        }
        return row.get(physical.table().name() + "." + physical.name());
    }

    /** Key by key from the top; numbers as numbers, everything else as text. */
    private static int compareByKeys(MemberSpec[] a, MemberSpec[] b) {
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            String x = String.valueOf(a[i].key());
            String y = String.valueOf(b[i].key());
            int order;
            try {
                order = Double.compare(Double.parseDouble(x), Double.parseDouble(y));
            } catch (NumberFormatException e) {
                order = x.compareTo(y);
            }
            if (order != 0) {
                return order;
            }
        }
        return Integer.compare(a.length, b.length);
    }

    /** The fact value of a measure from a fact row, typed as the relational way types it. */
    private static Object measureValue(MeasureDef measure, Map<String, String> row) {
        AggregatorDef aggregator = measure.aggregator();
        if (aggregator instanceof AggregatorDef.Percentile percentile) {
            return percentile.column() == null ? null : typed(value(row, percentile.column().column()));
        }
        ColumnDef column = measure.column().orElse(null);
        if (column instanceof SqlExpressionColumnDef) {
            throw unsupported("measure " + measure.name() + " aggregates a SQL expression");
        }
        if (aggregator instanceof AggregatorDef.TextAgg) {
            // an empty cell is the empty text the relational loader stores, which STRING_AGG keeps; only NULL is none
            String cell = column == null ? null : value(row, column);
            return cell == null ? "" : NULL_IN_CSV.equals(cell) ? null : cell;
        }
        if (aggregator instanceof AggregatorDef.NthValue || aggregator instanceof AggregatorDef.BitAgg) {
            return column == null ? null : typed(value(row, column));
        }
        boolean count = aggregator == AggregatorDef.Standard.COUNT;
        if (column == null) {
            return count ? 1 : null; // count(*)
        }
        String text = value(row, column);
        if (text == null) {
            return null;
        }
        if (count) {
            return 1;
        }
        // whole numbers stay whole: ROLAP answers the minimum of an integer column as an integer
        try {
            if (text.matches("-?\\d{1,9}")) {
                return Integer.valueOf(text);
            }
            return Double.valueOf(text);
        } catch (NumberFormatException e) {
            return text;
        }
    }

    /** An ordinal as the database orders it: a whole number as a number, so 10 comes after 9. */
    private static Comparable<?> orderKey(String text) {
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException notWhole) {
            return text;
        }
    }

    /** A text as the database types it: whole numbers as integers, other numbers as doubles, else text. */
    private static Object typed(String text) {
        if (text == null || NULL_IN_CSV.equals(text)) {
            return null;
        }
        try {
            if (text.matches("-?\\d{1,18}")) {
                return Long.valueOf(text);
            }
            return Double.valueOf(text);
        } catch (NumberFormatException e) {
            return text;
        }
    }

    /** The rows of a source: of a table, an inline table, or of two sources joined on their keys. */
    private List<Map<String, String>> rows(RelationalSource source, String owner) {
        switch (source) {
        case RelationalSource.Table t -> {
            String table = t.table().name();
            String alias = t.givenAlias();
            // a table read under an alias names its columns both ways: by the table for the plain lookups, by the
            // alias for what reads that alias -- a table joined to itself is told apart only by its aliases
            return tables.computeIfAbsent(alias == null ? table : table + "@" + alias, k -> {
                List<Map<String, String>> read = heldRows.get(table);
                if (read == null) {
                    URL csv = csvResources.get(table);
                    if (csv == null) {
                        throw new IllegalStateException("No CSV data for table " + table + "; there is "
                                + csvResources.keySet() + heldRows.keySet());
                    }
                    read = CsvTable.read(csv);
                }
                List<Map<String, String>> qualified = new ArrayList<>();
                for (Map<String, String> row : read) {
                    Map<String, String> q = new LinkedHashMap<>();
                    row.forEach((column, value) -> q.put(table + "." + column, value));
                    if (alias != null) {
                        row.forEach((column, value) -> q.put(alias + "." + column, value));
                    }
                    qualified.add(q);
                }
                return qualified;
            });
        }
        case RelationalSource.Inline i -> {
            // the rows the catalog carries itself, read as the relational way reads them (RolapUtil)
            String table = i.table().table().name();
            List<Map<String, String>> qualified = new ArrayList<>();
            for (List<Object> values : i.table().rows()) {
                Map<String, String> q = new LinkedHashMap<>();
                for (int c = 0; c < values.size(); c++) {
                    q.put(table + "." + i.table().table().columns().get(c).name(),
                            values.get(c) == null ? null : String.valueOf(values.get(c)));
                }
                qualified.add(q);
            }
            return qualified;
        }
        case RelationalSource.Join join -> {
            List<Map<String, String>> joined = new ArrayList<>();
            List<Map<String, String>> right = rows(join.right().source(), owner);
            for (Map<String, String> leftRow : rows(join.left().source(), owner)) {
                String key = value(leftRow, join.left().key());
                for (Map<String, String> rightRow : right) {
                    if (key != null && key.equals(value(rightRow, join.right().key()))) {
                        Map<String, String> row = new LinkedHashMap<>(leftRow);
                        // the left side keeps its columns where both sides are one table under two aliases
                        rightRow.forEach(row::putIfAbsent);
                        joined.add(row);
                    }
                }
            }
            return joined;
        }
        case RelationalSource.SqlSelect s -> throw unsupported(owner + " reads neither a table nor a join of tables");
        }
    }

    private static UnsupportedOperationException unsupported(String what) {
        return new UnsupportedOperationException("The cross-check does not translate this yet: " + what);
    }
}
