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
package org.eclipse.daanse.rolap.diagnosis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.daanse.rolap.testkit.assertions.Mdx.executeQuery;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.cache.CacheControl;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.metadata.model.PhysicalCubeDef;
import org.eclipse.daanse.olap.metadata.relational.AggregationExcludeDef;
import org.eclipse.daanse.olap.metadata.relational.AggregationTableDef;
import org.eclipse.daanse.olap.metadata.relational.CubeFacts;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.eclipse.daanse.rolap.common.aggmatcher.ExplicitRules;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapConfig;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * What the cache tells a reader who asks: {@link CacheControl#printCacheState} lists the segments a query left
 * behind with their measure and columns, and a star describes its fact table and columns -- the diagnosis behind
 * CacheControl's public print and behind every log line that names a star -- and the explicit aggregate rules describe
 * their tables (the DEBUG line of the rule loader). Checked by parts, not as text.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ADiagnosisDescribesTheCacheTest {

    @Test
    void theCacheStateNamesTheSegmentsAQueryLeft(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        CacheControl cacheControl = connection.getCacheControl(null);
        Cube sales = connection.getCatalog().lookupCube("Sales").orElseThrow();
        cacheControl.flush(cacheControl.createMeasuresRegion(sales));
        executeQuery(connection, "select {[Measures].[Unit Sales]} on 0, [Gender].[Gender].Children on 1 from [Sales]");

        StringWriter out = new StringWriter();
        try (PrintWriter pw = new PrintWriter(out)) {
            cacheControl.printCacheState(pw, cacheControl.createMeasuresRegion(sales));
        }
        assertThat(out.toString()).contains("Unit Sales").containsIgnoringCase("gender");
    }

    @Test
    void aStarDescribesItsFactTableAndColumns(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Cube sales = connection.getCatalog().lookupCube("Sales").orElseThrow();
        String described = Star.of(sales).star().toString();
        assertThat(described).contains("RolapStar:").contains("sales_fact_1997").contains("unit_sales");
    }

    /** The explicit aggregate rules of a cube describe their tables; the rule loader logs this at DEBUG. */
    @Test
    void theExplicitAggregateRulesDescribeTheirTables(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Cube sales = connection.getCatalog().lookupCube("Sales").orElseThrow();
        String described = Star.of(sales).aggregationRules().orElseThrow().toString();
        assertThat(described).contains("ExplicitRules.Group").contains("agg_c_special_sales_fact_1997");
    }

    /**
     * With aggregate tables read, the star describes each of them too (AggStar.print and its tables, columns and join
     * conditions) -- what AggTableManager.printResults writes at DEBUG after loading them.
     */
    @Test
    @RolapConfig(key = ConfigConstants.USE_AGGREGATES, value = "true", type = Boolean.class)
    @RolapConfig(key = ConfigConstants.READ_AGGREGATES, value = "true", type = Boolean.class)
    void aStarWithAggregateTablesDescribesThem(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Cube sales = connection.getCatalog().lookupCube("Sales").orElseThrow();
        String described = Star.of(sales).star().toString();
        assertThat(described).contains("AggStar:").contains("agg_c_special_sales_fact_1997");
    }

    /**
     * A pattern rule for aggregate tables describes itself with its pattern and the tables it excludes, by name and by
     * pattern (ExplicitRules.PatternTableDef, ExcludeName, ExcludePattern). The group is built from the description's
     * records over the Sales cube, with the columns of its named aggregate table.
     */
    @Test
    void aPatternRuleDescribesItsPatternAndExcludes(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Cube sales = connection.getCatalog().lookupCube("Sales").orElseThrow();
        CubeFacts facts =
            ((PhysicalCubeDef) ((RolapContext) context)
                .getCatalogDescription().cubes().stream().filter(c -> c.name().equals("Sales")).findFirst().orElseThrow())
                .facts().orElseThrow();
        var pattern = new AggregationTableDef.ByPattern(
            "agg_.+_sales_fact_1997",
            List.of(AggregationExcludeDef.named("agg_c_14_sales_fact_1997"),
                new AggregationExcludeDef(null, "agg_l_.*", true)),
            facts.aggregationTables().getFirst().columns(), true);
        var rules = ExplicitRules.Group.make(sales,
            new CubeFacts(facts.source(), List.of(pattern),
                List.of(), null));

        assertThat(rules.toString()).contains("ExplicitRules.PatternTableDef:").contains("agg_.+_sales_fact_1997")
            .contains("ExcludeName:").contains("agg_c_14_sales_fact_1997")
            .contains("ExcludePattern:").contains("agg_l_.*");
    }

    /** A hierarchy's use in a cube describes itself (the internal error of the star binder names it). */
    @Test
    void aHierarchyUsageDescribesItself(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Cube sales = connection.getCatalog().lookupCube("Sales").orElseThrow();
        var store = sales.getHierarchies().stream().filter(h -> h.getName().equals("Store")).findFirst().orElseThrow();
        var usages = Star.of(sales).usages(store);
        assertThat(usages).isNotEmpty();
        assertThat(usages[0].toString()).startsWith("usage Store of hierarchy").contains("foreign key");
    }
}
