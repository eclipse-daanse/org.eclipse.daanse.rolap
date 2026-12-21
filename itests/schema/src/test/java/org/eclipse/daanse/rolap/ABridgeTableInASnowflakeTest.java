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
package org.eclipse.daanse.rolap;

import static org.eclipse.daanse.rolap.testkit.assertions.MdxAssert.assertThatExpr;

import org.eclipse.daanse.cwm.model.cwm.objectmodel.instance.DataSlot;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.instance.InstanceFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Row;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.rolap.itests.utils.EmfUtil;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.CatalogSupplier;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartDatabaseSupplier;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.impl.CatalogImpl;
import org.eclipse.daanse.rolap.mapping.model.database.relational.InlineTable;
import org.eclipse.daanse.rolap.mapping.model.database.source.InlineTableSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinedQueryElement;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.StandardDimension;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ExplicitHierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapConfig;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.eclipse.daanse.test.FoodmartData;
import org.junit.jupiter.api.Test;

/**
 * A snowflake of three tables whose middle one carries no level: {@code product ⋈ (product_class ⋈ family_group)}, the
 * levels "Group" on the inline table {@code family_group} and "Product" on {@code product}; {@code product_class} only
 * links them (a bridge). A member query of "Product" under a group needs {@code family_group} and {@code product} --
 * and the bridge between them.
 *
 * <p>With {@code filterChildlessSnowflakeMembers = false} only the tables of the levels are read (so a group without
 * classes stays a member); the bridge must still be joined. Mondrian 3 added it with {@code SqlQuery.addJoinBetween}
 * (MONDRIAN-931); in Daanse the builder decides the FROM ({@code DescribedRelations.memberFromTables}).
 *
 * <pre>
 * family_group: Drink -> Liquids, Food -> Solids, Non-Consumable -> Goods, Toys -> Fun (no class has family Toys)
 * FoodMart 1997: Drink = 145 products, 24,597 unit sales
 * </pre>
 */
class ABridgeTableInASnowflakeTest {

    private static final String CUBE = "Bridged";

    @Test
    @RolapContextTest(catalog = { CatalogSupplier.class, BridgedSnowflake.class },
            database = FoodmartDatabaseSupplier.class, data = FoodmartData.class)
    @RolapConfig(key = ConfigConstants.FILTER_CHILDLESS_SNOWFLAKE_MEMBERS, value = "false", type = Boolean.class)
    void theChildrenOfAGroupAreReachedThroughTheBridge(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        assertThatExpr(connection, CUBE, "Count([Grouped Product].[Liquids].Children)").returns("145");
        assertThatExpr(connection, CUBE, "([Grouped Product].[Liquids], [Measures].[Unit Sales])").returns("24,597");
    }

    /**
     * The switch off keeps a group without classes as a member, also when the snowflake holds an inline table: the
     * level reads its own table, not the whole join.
     */
    @Test
    @RolapContextTest(catalog = { CatalogSupplier.class, BridgedSnowflake.class },
            database = FoodmartDatabaseSupplier.class, data = FoodmartData.class)
    @RolapConfig(key = ConfigConstants.FILTER_CHILDLESS_SNOWFLAKE_MEMBERS, value = "false", type = Boolean.class)
    void aGroupWithoutClassesStaysAMemberWhenTheSwitchIsOff(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        assertThatExpr(connection, CUBE, "Count([Grouped Product].[Group].Members)").returns("4");
        assertThatExpr(connection, CUBE, "Count([Grouped Product].[Fun].Children)").returns("0");
    }

    @Test
    @RolapContextTest(catalog = { CatalogSupplier.class, BridgedSnowflake.class },
            database = FoodmartDatabaseSupplier.class, data = FoodmartData.class)
    void underTheDefaultTheGroupWithoutClassesIsFiltered(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        assertThatExpr(connection, CUBE, "Count([Grouped Product].[Group].Members)").returns("3");
        assertThatExpr(connection, CUBE, "Count([Grouped Product].[Liquids].Children)").returns("145");
    }

    /** FoodMart plus the cube "Bridged" over sales_fact_1997 with the three-table snowflake "Grouped Product". */
    public static class BridgedSnowflake implements CatalogMappingSupplier {

        private final CatalogImpl catalog;

        public BridgedSnowflake(Catalog base) {
            catalog = EmfUtil.copy((CatalogImpl) base);

            Column family = column("family");
            Column label = column("label");
            InlineTable groups = org.eclipse.daanse.rolap.mapping.model.database.relational.RelationalFactory.eINSTANCE
                    .createInlineTable();
            groups.setExtent(RelationalFactory.eINSTANCE.createRowSet());
            groups.setName("family_group");
            groups.getFeature().add(family);
            groups.getFeature().add(label);
            for (String[] values : new String[][] { { "Drink", "Liquids" }, { "Food", "Solids" },
                    { "Non-Consumable", "Goods" }, { "Toys", "Fun" } }) {
                Row row = RelationalFactory.eINSTANCE.createRow();
                row.getSlot().add(slot(family, values[0]));
                row.getSlot().add(slot(label, values[1]));
                groups.getExtent().getOwnedElement().add(row);
            }
            InlineTableSource groupSource = SourceFactory.eINSTANCE.createInlineTableSource();
            groupSource.setAlias("family_group");
            groupSource.setTable(groups);

            TableSource classSource = SourceFactory.eINSTANCE.createTableSource();
            classSource.setTable(CatalogSupplier.TABLE_PRODUCT_CLASS);
            TableSource productSource = SourceFactory.eINSTANCE.createTableSource();
            productSource.setTable(CatalogSupplier.TABLE_PRODUCT);

            // product_class ⋈ family_group (the bridge on the left of the inner join)
            JoinSource inner = join(classSource, CatalogSupplier.COLUMN_PRODUCT_FAMILY_PRODUCT_CLASS, groupSource, family);
            // product ⋈ (product_class ⋈ family_group): the table the facts join stands left at the top, as in FoodMart
            JoinSource outer = join(productSource, CatalogSupplier.COLUMN_PRODUCT_CLASS_ID_PRODUCT, inner,
                    CatalogSupplier.COLUMN_PRODUCT_CLASS_ID_PRODUCT_CLASS);

            Level group = LevelFactory.eINSTANCE.createLevel();
            group.setName("Group");
            group.setColumn(label);
            group.setUniqueMembers(true);
            Level product = LevelFactory.eINSTANCE.createLevel();
            product.setName("Product");
            product.setColumn(CatalogSupplier.COLUMN_PRODUCT_ID_PRODUCT);
            product.setNameColumn(CatalogSupplier.COLUMN_PRODUCT_NAME_PRODUCT);
            product.setUniqueMembers(true);

            ExplicitHierarchy hierarchy = HierarchyFactory.eINSTANCE.createExplicitHierarchy();
            hierarchy.setHasAll(true);
            hierarchy.setPrimaryKey(CatalogSupplier.COLUMN_PRODUCT_ID_PRODUCT);
            hierarchy.setSource(outer);
            hierarchy.getLevels().add(group);
            hierarchy.getLevels().add(product);

            StandardDimension dimension = DimensionFactory.eINSTANCE.createStandardDimension();
            dimension.setName("Grouped Product");
            dimension.getHierarchies().add(hierarchy);

            DimensionConnector connector = DimensionFactory.eINSTANCE.createDimensionConnector();
            connector.setOverrideDimensionName("Grouped Product");
            connector.setForeignKey(CatalogSupplier.COLUMN_PRODUCT_ID_SALESFACT);
            connector.setDimension(dimension);

            SumMeasure unitSales = MeasureFactory.eINSTANCE.createSumMeasure();
            unitSales.setName("Unit Sales");
            unitSales.setColumn(CatalogSupplier.COLUMN_UNIT_SALES_SALESFACT);
            unitSales.setFormatString("Standard");
            MeasureGroup measures = CubeFactory.eINSTANCE.createMeasureGroup();
            measures.getMeasures().add(unitSales);

            TableSource fact = SourceFactory.eINSTANCE.createTableSource();
            fact.setTable(CatalogSupplier.TABLE_SALES_FACT);
            PhysicalCube cube = CubeFactory.eINSTANCE.createPhysicalCube();
            cube.setName(CUBE);
            cube.setSource(fact);
            cube.getDimensionConnectors().add(connector);
            cube.getMeasureGroups().add(measures);
            catalog.getImportedElement().add(cube);
        }

        private static Column column(String name) {
            Column column = RelationalFactory.eINSTANCE.createColumn();
            column.setName(name);
            column.setType(SQLSimpleTypes.varcharType(255));
            return column;
        }

        private static DataSlot slot(Column column, String value) {
            DataSlot slot = InstanceFactory.eINSTANCE.createDataSlot();
            slot.setFeature(column);
            slot.setDataValue(value);
            return slot;
        }

        private static JoinSource join(RelationalSource left, Column leftKey,
                RelationalSource right, Column rightKey) {
            JoinedQueryElement l = SourceFactory.eINSTANCE.createJoinedQueryElement();
            l.setKey(leftKey);
            l.setSource(left);
            JoinedQueryElement r = SourceFactory.eINSTANCE.createJoinedQueryElement();
            r.setKey(rightKey);
            r.setSource(right);
            JoinSource join = SourceFactory.eINSTANCE.createJoinSource();
            join.setLeft(l);
            join.setRight(r);
            return join;
        }

        @Override
        public Catalog get() {
            return catalog;
        }
    }
}
