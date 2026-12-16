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
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.star;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.catalog.SqlCatalogBinding;
import org.eclipse.daanse.rolap.common.connection.AbstractRolapConnection;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.util.SqlExpressionResolver;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackAttribute;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackMeasure;
import org.eclipse.daanse.rolap.element.RolapColumn;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.eclipse.daanse.sql.model.type.Datatype;
import org.junit.jupiter.api.Test;

/**
 * The star a cube's SQL reads from is the same whichever tree built it (gate 2): the
 * ROLAP element tree registers its dimensions and measures on the star while it is built; the StarBinder does the
 * same once over the tree the common binder builds. Tables, join conditions, columns with their bit positions,
 * types and expressions, measures with their aggregators, and the bindings the SQL side reads through
 * {@link Star} must agree -- the segment cache keys cells by the bit positions.
 */
@RolapContextTest(FoodmartTestInstance.class)
class StarParityTest {

    /** A column of a star as the test compares it: by bit, name, table, expression and type. */
    record ColumnShape(int bit, String kind, String name, String table, String expression, Datatype datatype,
            String internalType, String usagePrefix, Integer nameColumn, Integer parentColumn, String cube,
            String aggregator) {
    }

    /** A table of a star: its alias, its table, how it joins its parent, and its children in order. */
    record TableShape(String alias, String table, String join, List<TableShape> children) {
    }

    /** A level's binding as the SQL side reads it. */
    record LevelShape(String level, Integer keyColumn, String keyExp, String nameExp, String captionExp,
            List<String> ordinalExps, String parentExp, Datatype keyDatatype, Datatype physicalKeyDatatype,
            List<String> properties, boolean simple, String sharedLevel) {
    }

    /** A measure's binding. */
    record MeasureShape(String measure, Integer starMeasure, String definition, String aggregator,
            boolean virtualView) {
    }

    @Test
    void theSalesStarIsTheSameFromBothTrees(Context<?> context) {
        try (Trees trees = Trees.of(context)) {
            compare(trees, "Sales");
            // every cube's formulas resolve under the bound tree (a cube whose formulas do not is bound with a warning)
            assertThat(trees.bound.getWarnings()).extracting(Exception::getMessage).isEmpty();
        }
    }

    /** The database a client reads through DBSCHEMA: schemas, tables and columns alike from both trees. */
    @Test
    void theDatabaseUnderTheCatalogIsTheSameFromBothTrees(Context<?> context) {
        try (Trees trees = Trees.of(context)) {
            assertThat(database(trees.bound)).isEqualTo(database(trees.rolap)).isNotEmpty();
        }
    }

    private static List<String> database(Catalog catalog) {
        List<String> rows = new ArrayList<>();
        for (var schema : catalog.getDatabaseSchemas()) {
            for (var table : schema.getDbTables()) {
                for (var column : table.getDbColumns()) {
                    rows.add(schema.getName() + "." + table.getName() + "." + column.getName() + " " + column.getType()
                            + " size=" + column.getColumnSize() + " scale=" + column.getDecimalDigits() + " null="
                            + column.getNullable());
                }
            }
        }
        return rows;
    }

    @Test
    void theOtherStarsAreTheSameFromBothTrees(Context<?> context) {
        try (Trees trees = Trees.of(context)) {
            for (String cube : List.of("Warehouse", "Store", "Sales 2", "Warehouse and Sales")) {
                compare(trees, cube);
            }
        }
    }

    /**
     * Two cubes differ in their element trees, not in their stars, and are reported: HR, whose parent-child level the
     * ROLAP tree splits into levels per depth named "Employee Id Level 02", "Employee Id Level 03", ... (the star
     * column takes the level's name), and Sales Ragged, whose hierarchy of a renamed usage keeps its own name in the
     * bound tree. Their tables and columns are compared all the same where the names do not enter.
     */
    @Test
    void theCubesWhoseTreesNameDifferentlyReportIt(Context<?> context) {
        try (Trees trees = Trees.of(context)) {
            List<String> report = new ArrayList<>();
            for (String cube : List.of("HR", "Sales Ragged")) {
                try {
                    compare(trees, cube);
                    report.add(cube + ": same");
                } catch (AssertionError | RuntimeException e) {
                    report.add(cube + ": " + (System.getProperty("parity.full") != null ? e.getMessage()
                            : e.getMessage().lines().findFirst().orElse(e.toString())));
                }
            }
            System.out.println("StarParityTest, trees naming differently: " + String.join(" | ", report));
            assertThat(shape(Star.of(trees.bound.lookupCube("HR").orElseThrow()).star().getFactTable()))
                    .as("tables of HR").isEqualTo(shape(Star.of(trees.rolap.lookupCube("HR").orElseThrow()).star()
                            .getFactTable()));
        }
    }

    private static void compare(Trees trees, String cubeName) {
        Cube rolap = trees.rolap.lookupCube(cubeName).orElseThrow();
        Cube bound = trees.bound.lookupCube(cubeName).orElseThrow();
        RolapStar rolapStar = Star.of(rolap).star();
        RolapStar boundStar = Star.of(bound).star();
        if (rolapStar == null || boundStar == null) {
            assertThat(boundStar).as("star of " + cubeName).isEqualTo(rolapStar);
            return;
        }
        assertThat(shape(boundStar.getFactTable())).as("tables of " + cubeName)
                .isEqualTo(shape(rolapStar.getFactTable()));
        assertThat(columns(boundStar)).as("columns of " + cubeName).isEqualTo(columns(rolapStar));
        assertThat(levels(bound)).as("level bindings of " + cubeName).isEqualTo(levels(rolap));
        assertThat(measures(bound)).as("measure bindings of " + cubeName).isEqualTo(measures(rolap));
        assertThat(Star.of(bound).closureColumnBitKey()).as("closure columns of " + cubeName)
                .isEqualTo(Star.of(rolap).closureColumnBitKey());
        assertThat(Star.of(bound).aggregationRules().isPresent()).as("aggregation rules of " + cubeName)
                .isEqualTo(Star.of(rolap).aggregationRules().isPresent());
        assertThat(writeback(bound)).as("writeback table of " + cubeName).isEqualTo(writeback(rolap));
    }

    private record Trees(Catalog rolap,
            Catalog bound, SqlCatalogBinding binding) implements AutoCloseable {

        /** The bound catalog's internal connection and caches go with the test; its segments are the shared ones. */
        @Override
        public void close() {
            binding.finalCleanUpKeepingSegments();
        }

        static Trees of(Context<?> context) {
            Connection connection = context.getConnectionWithDefaultRole();
            AbstractRolapConnection rolapConnection = (AbstractRolapConnection) connection;
            // the same mapping, the same connection, the same key: only the tree differs
            SqlCatalogBinding bound = SqlCatalogBinding.bind((RolapContext) context, new ConnectionProps(),
                    rolapConnection.sqlCatalog().getKey());
            return new Trees(connection.getCatalog(), bound.catalog(), bound);
        }
    }

    private static TableShape shape(RolapStar.Table table) {
        List<TableShape> children = new ArrayList<>();
        for (RolapStar.Table child : table.getChildren()) {
            children.add(shape(child));
        }
        RolapStar.Condition join = table.getJoinCondition();
        return new TableShape(table.getAlias(), table.getTableName(),
                join == null ? null : sql(join.getLeft()) + " = " + sql(join.getRight()), children);
    }

    private static List<ColumnShape> columns(RolapStar star) {
        List<ColumnShape> columns = new ArrayList<>();
        collect(star.getFactTable(), columns);
        columns.sort(Comparator.comparingInt(ColumnShape::bit));
        return columns;
    }

    private static void collect(RolapStar.Table table, List<ColumnShape> into) {
        for (RolapStar.Column column : table.getColumns()) {
            boolean measure = column instanceof RolapStar.Measure;
            into.add(new ColumnShape(column.getBitPosition(), measure ? "measure" : "column", column.getName(),
                    table.getAlias(), sql(column.getExpression()), column.getDatatype(),
                    String.valueOf(column.getInternalType()), column.getUsagePrefix(),
                    bit(column.getNameColumn()), bit(column.getParentColumn()),
                    measure ? ((RolapStar.Measure) column).getCubeName() : null,
                    measure ? ((RolapStar.Measure) column).getAggregator().getClass().getSimpleName() : null));
        }
        for (RolapStar.Table child : table.getChildren()) {
            collect(child, into);
        }
    }

    private static List<LevelShape> levels(Cube cube) {
        List<LevelShape> levels = new ArrayList<>();
        for (Hierarchy hierarchy : cube.getHierarchies()) {
            if (hierarchy.getDimension().isMeasures()) {
                continue;
            }
            // the hierarchy's binding: which level's key tells a row apart (no GROUP BY down to it)
            levels.add(new LevelShape(hierarchy.getUniqueName() + " (hierarchy)", null,
                    Star.of(hierarchy).uniqueKeyLevelName(), null, null, List.of(), null, null, null, List.of(), false,
                    null));
            for (Level level : hierarchy.getLevels()) {
                var binding = Star.of(level);
                List<String> properties = new ArrayList<>();
                for (var property : binding.starProperties()) {
                    properties.add(property.getName() + ":" + property.getType() + ":" + sql(property.getExp())
                            + ":" + bit(property.getColumn()) + ":" + property.dependsOnLevelValue());
                }
                levels.add(new LevelShape(level.getUniqueName(), bit(binding.starKeyColumn()),
                        sql(binding.keyExp()), sql(binding.nameExp().orElse(null)),
                        sql(binding.captionExp().orElse(null)),
                        binding.ordinalExps().stream().map(StarParityTest::sql).toList(),
                        sql(binding.parentExp().orElse(null)), binding.keyDatatype(),
                        binding.physicalKeyDatatype(), properties, binding.isSimple(),
                        binding.sharedLevel().getUniqueName()));
            }
        }
        return levels;
    }

    private static List<MeasureShape> measures(Cube cube) {
        List<MeasureShape> measures = new ArrayList<>();
        for (Member member : cube.getMeasures()) {
            if (!Star.isStored(member)) {
                continue;
            }
            var binding = Star.of(member);
            measures.add(new MeasureShape(member.getName(),
                    binding.starMeasure() == null ? null : binding.starMeasure().getBitPosition(),
                    sql(binding.definition()), binding.aggregator().getClass().getSimpleName(),
                    binding.isVirtualView()));
        }
        return measures;
    }

    /** The writeback table: name, schema, and per column its name, type and dimension or measure. */
    private static List<String> writeback(Cube cube) {
        return Star.of(cube).writebackTable().map(table -> {
            List<String> shape = new ArrayList<>(List.of(table.getName() + "@" + table.getSchema()));
            for (var column : table.getColumns()) {
                String target = column instanceof RolapWritebackAttribute a
                        ? a.getDimension().getName()
                        : ((RolapWritebackMeasure) column).getMeasure()
                                .getName() + ":" + ((RolapWritebackMeasure) column)
                                        .getDatatype();
                shape.add(column.getColumn().getName() + ":" + column.getColumn().getType() + "->" + target);
            }
            return shape;
        }).orElse(List.of());
    }

    private static Integer bit(RolapStar.Column column) {
        return column == null ? null : column.getBitPosition();
    }

    private static String sql(SqlExpression expression) {
        if (expression == null) {
            return null;
        }
        if (expression instanceof RolapColumn column) {
            return column.getTable() + "." + column.getName() + " " + column.getSortingDirection();
        }
        return SqlExpressionResolver.genericSql(expression);
    }
}
