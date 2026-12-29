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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.Perspective;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ElementInfo;
import org.eclipse.daanse.olap.metadata.model.PerspectiveDef;
import org.eclipse.daanse.olap.metadata.model.PerspectiveMeasureGroupDef;
import org.eclipse.daanse.olap.metadata.model.PhysicalCubeDef;
import org.eclipse.daanse.rolap.core.internal.BasicContext;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A perspective over FoodMart's Sales, described beside the cube, is queried by its name and reads the cube's tables:
 * the cells are the cube's, the measures default to the perspective's default measure, and a stored measure it does not
 * show falls off the axes. The relational family sees only the cube -- the perspective is a mask of the query.
 */
@RolapContextTest(FoodmartTestInstance.class)
class APerspectiveOfFoodMartIsQueriedLikeItsCubeTest {

    /** FoodMart as its context describes it, with Sales Lite: Unit Sales and Store Sales, defaulting to Store Sales. */
    private static CatalogDef withSalesLite(Context<?> foodmart) {
        CatalogDef described = ((BasicContext) foodmart).getCatalogDescription();
        PhysicalCubeDef sales = (PhysicalCubeDef) described.cube("Sales").orElseThrow();
        String group = sales.measureGroups().stream()
                .filter(g -> g.measures().stream().anyMatch(m -> m.name().equals("Unit Sales"))).findFirst()
                .orElseThrow().name();
        PerspectiveDef lite = new PerspectiveDef("Sales Lite", "Sales", ElementInfo.DEFAULT, "Store Sales", List.of(),
                List.of(new PerspectiveMeasureGroupDef(group, List.of("Unit Sales", "Store Sales"))), List.of(),
                List.of(), List.of(), List.of());
        return new CatalogDef(described.name(), described.sharedDimensions(), described.cubes(),
                described.namedSets(), described.roles(), described.defaultRole(), described.parameters(),
                described.functions(), described.info(), described.schemas(), List.of(lite));
    }

    private static <T> T overSalesLite(Context<?> foodmart, Function<Connection, T> work) throws Exception {
        BasicContext over = (BasicContext) foodmart;
        TestContext lite = new TestContext(over.getConnectionPool(), over.getDialect(),
                CatalogDescriptionSupplier.of(withSalesLite(foodmart)));
        try {
            return work.apply(lite.getConnectionWithDefaultRole());
        } finally {
            lite.deactivate(Map.of());
        }
    }

    private static Result run(Connection connection, String mdx) {
        return connection.execute(connection.parseQuery(mdx));
    }

    private static List<String> columns(Result result) {
        List<String> names = new ArrayList<>();
        for (Position position : result.getAxes()[0].getPositions()) {
            names.add(position.get(0).getName());
        }
        return names;
    }

    @Test
    void thePerspectiveAnswersWithTheCellsOfItsCube(Context<?> foodmart) throws Exception {
        String rows = " [Store].[Store].[Store Country].Members ON 1 FROM ";
        Object cube = run(foodmart.getConnectionWithDefaultRole(), "SELECT {[Measures].[Unit Sales]} ON 0," + rows
                + "[Sales]").getCell(new int[] { 0, 2 }).getValue();

        Object lite = overSalesLite(foodmart, connection -> run(connection, "SELECT {[Measures].[Unit Sales]} ON 0,"
                + rows + "[Sales Lite]").getCell(new int[] { 0, 2 }).getValue());

        assertThat(lite).isEqualTo(cube);
    }

    @Test
    void theMeasuresDefaultToThePerspectivesAndAHiddenStoredMeasureFallsOffTheAxis(Context<?> foodmart)
            throws Exception {
        List<String> defaulted = overSalesLite(foodmart,
                connection -> columns(run(connection, "SELECT {[Measures].DefaultMember} ON 0 FROM [Sales Lite]")));
        List<String> shown = overSalesLite(foodmart, connection -> columns(run(connection,
                "SELECT {[Measures].[Unit Sales], [Measures].[Store Cost], [Measures].[Store Sales]} ON 0"
                        + " FROM [Sales Lite]")));

        assertThat(defaulted).containsExactly("Store Sales");
        assertThat(shown).containsExactly("Unit Sales", "Store Sales");
    }

    /**
     * The reader lists the perspective of the cube with its mask, the one the metadata rowsets list by: a client asking
     * MDSCHEMA_MEASURES of Sales Lite is shown the two stored measures it shows and no calculated one: it names none,
     * and a perspective shows a calculated member only where it names it, as Analysis Services does.
     */
    @Test
    void theReaderListsThePerspectiveWithTheMaskTheRowsetsListBy(Context<?> foodmart) throws Exception {
        List<List<String>> shown = overSalesLite(foodmart, connection -> {
            Perspective lite = connection.getCatalogReader().getPerspectives().stream()
                    .filter(perspective -> perspective.getName().equals("Sales Lite")).findFirst().orElseThrow();
            assertThat(lite.getCube().getName()).isEqualTo("Sales");
            List<Member> measures = lite.getCube().getMeasures();
            return List.of(
                    measures.stream().filter(m -> !m.isCalculated()).filter(lite::shows).map(Member::getName).toList(),
                    measures.stream().filter(Member::isCalculated).filter(lite::shows).map(Member::getName)
                            .toList());
        });

        assertThat(shown.get(0)).containsExactlyInAnyOrder("Unit Sales", "Store Sales");
        assertThat(shown.get(1)).as("calculated measures it shows").isEmpty();
    }
}
