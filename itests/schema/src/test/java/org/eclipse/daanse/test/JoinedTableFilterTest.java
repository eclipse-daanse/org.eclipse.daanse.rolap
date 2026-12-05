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
package org.eclipse.daanse.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.util.Packages;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.itests.utils.EmfUtil;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.CatalogSupplier;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartDatabaseSupplier;
import org.eclipse.daanse.rolap.mapping.model.catalog.impl.CatalogImpl;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinedQueryElement;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.StandardDimension;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ExplicitHierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.Test;

/**
 * A where clause on a table of a joined dimension keeps its rows filtered when the cube joins the dimension under a
 * new alias (Mondrian MONDRIAN-1499: the table's own where clause belongs to every read of it).
 *
 * <p>The filtered dimension comes first in HR; the later dimensions over {@code employee} (Store, Pay Type) are
 * compatible with its join to the fact and take its {@code employee} table ({@code RolapStar.getUniqueRelation}), and
 * rebuilding their joins copied that table. The mapping copy moved the where clause into the copy (EMF containment:
 * a statement has one container, {@code PojoUtil.getSql} handed over the same one), so the dimension it was written
 * for read its members unfiltered.
 */
class JoinedTableFilterTest {

    @Test
    @RolapContextTest(catalog = { CatalogSupplier.class, ManagementRoleOfSeniorsOnly.class },
        database = FoodmartDatabaseSupplier.class, data = FoodmartData.class)
    void theTableFilterOfAReAliasedJoinStays(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(
            "select {[Measures].[Org Salary]} on columns,"
                + " {[Management Role].[Management Role].[Role].Members} on rows from [HR]"));
        List<String> roles = result.getAxes()[1].getPositions().stream()
            .map((Position position) -> position.get(0).getName()).toList();
        assertThat(roles).containsExactly("Senior Management");
    }

    /** HR with a dimension over employee joined to position, the position table filtered to one role. */
    public static class ManagementRoleOfSeniorsOnly implements CatalogMappingSupplier {
        private final CatalogImpl catalog;

        public ManagementRoleOfSeniorsOnly(org.eclipse.daanse.rolap.mapping.model.catalog.Catalog original) {
            EcoreUtil.Copier copier = EmfUtil.copier((CatalogImpl) original);
            this.catalog = (CatalogImpl) copier.get(original);

            SqlStatement seniorsOnly = SourceFactory.eINSTANCE.createSqlStatement();
            seniorsOnly.setBody("\"employee\".\"management_role\" = 'Senior Management'");
            seniorsOnly.getDialects().add("generic");

            TableSource employee = SourceFactory.eINSTANCE.createTableSource();
            employee.setTable(CatalogSupplier.TABLE_EMPLOYEE);
            employee.setSqlWhereExpression(seniorsOnly);
            TableSource position = SourceFactory.eINSTANCE.createTableSource();
            position.setTable(CatalogSupplier.TABLE_POSITION);

            JoinedQueryElement left = SourceFactory.eINSTANCE.createJoinedQueryElement();
            left.setKey(CatalogSupplier.COLUMN_POSITION_ID_EMPLOYEE);
            left.setSource(employee);
            JoinedQueryElement right = SourceFactory.eINSTANCE.createJoinedQueryElement();
            right.setKey(CatalogSupplier.COLUMN_POSITION_ID_POSITION);
            right.setSource(position);
            JoinSource join = SourceFactory.eINSTANCE.createJoinSource();
            join.setLeft(left);
            join.setRight(right);

            Level role = LevelFactory.eINSTANCE.createLevel();
            role.setName("Role");
            role.setColumn(CatalogSupplier.COLUMN_MANAGEMENT_ROLE_POSITION);
            role.setUniqueMembers(true);

            ExplicitHierarchy hierarchy = HierarchyFactory.eINSTANCE.createExplicitHierarchy();
            hierarchy.setName("Management Role");
            hierarchy.setHasAll(true);
            hierarchy.setPrimaryKey(CatalogSupplier.COLUMN_EMPLOYEE_ID_EMPLOYEE);
            hierarchy.setSource(join);
            hierarchy.getLevels().add(role);

            StandardDimension dimension = DimensionFactory.eINSTANCE.createStandardDimension();
            dimension.setName("Management Role");
            dimension.getHierarchies().add(hierarchy);

            DimensionConnector connector = DimensionFactory.eINSTANCE.createDimensionConnector();
            connector.setOverrideDimensionName("Management Role");
            connector.setForeignKey(CatalogSupplier.COLUMN_EMPLOYEE_ID_SALARY);
            connector.setDimension(dimension);

            PhysicalCube hr = (PhysicalCube) Packages.available(catalog,
                    org.eclipse.daanse.rolap.mapping.model.olap.cube.Cube.class).stream()
                .filter(c -> "HR".equals(c.getName())).findAny().orElseThrow();
            // first, so the later dimensions over employee find this one's table and join it again
            hr.getDimensionConnectors().add(0, connector);
        }

        @Override
        public org.eclipse.daanse.rolap.mapping.model.catalog.Catalog get() {
            return catalog;
        }
    }
}
