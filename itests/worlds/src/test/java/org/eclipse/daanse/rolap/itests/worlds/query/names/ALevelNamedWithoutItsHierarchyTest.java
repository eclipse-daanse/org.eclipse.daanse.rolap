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
package org.eclipse.daanse.rolap.itests.worlds.query.names;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A level named without its hierarchy, [Geo].[State], is the level of the first hierarchy that has a level of that
 * name -- the geography's, whose states are the four.
 */
@NoQuestion("checks how a name is resolved")
class ALevelNamedWithoutItsHierarchyTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop whose places are seen by country, state and city, and by state alone.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place.")
                .dimension("Geo", d -> d.description("Where a sale was made.")
                        .hierarchy("Geo", h -> h.description("Country, state and city.").allMember("All Geo")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("Country", l -> l.column(geo.columnNamed("country")))
                                .level("State", l -> l.column(geo.columnNamed("state")))
                                .level("City", l -> l.column(geo.columnNamed("city"))))
                        .hierarchy("States", h -> h.description("The states alone.").allMember("All States")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("State", l -> l.column(geo.columnNamed("state")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** [Geo].[State] is the level of the first hierarchy with such a level, [Geo].[Geo].[State], whose
     * states are Ile-de-France, Bavaria, Thuringia and California. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theFirstHierarchysLevel(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Level] AS [Geo].[State].UniqueName"
                + " SELECT {[Measures].[Level]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.value(result, 0)).isEqualTo("[Geo].[Geo].[State]");
        assertThat(SmallWorld.names(ask(art, "SELECT {} ON 0, [Geo].[State].Members ON 1 FROM [Sales]"), 1))
                .containsExactly("Ile-de-France", "Bavaria", "Thuringia", "California");
    }
}
