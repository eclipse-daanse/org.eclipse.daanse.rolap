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
package org.eclipse.daanse.rolap.itests.worlds.fun.logic;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;

import java.util.List;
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
 * A cube Sales with a Geo dimension (Country, State, City) and the measure Amount: Jena sold 30, Paris sold nothing.
 * IsEmpty(Amount) and the postfix form Amount IS EMPTY answer alike: both are true for Paris and false for Jena, so
 * IIf on either gives 1 for Paris and 0 for Jena. IIf(IsEmpty(Amount), 5, Amount) replaces exactly the empty cell:
 * Paris shows 5, Jena keeps its 30.
 */
@NoQuestion("checks IS, IsEmpty and the VBA checks at their edges")
class IsEmptyInBothFormsTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            6,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop of a small world that sold in a few cities.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place.")
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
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

    /** IsEmpty(x) and x IS EMPTY answer alike: both are 1 for Paris and 0 for Jena, and IIf(IsEmpty(m), 5, m)
     * gives Paris 5 and Jena 30. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void functionAndPostfix(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[F] AS IIf(IsEmpty([Measures].[Amount]), 1, 0)"
                + " MEMBER [Measures].[P] AS IIf([Measures].[Amount] IS EMPTY, 1, 0)"
                + " MEMBER [Measures].[Five] AS IIf(IsEmpty([Measures].[Amount]), 5, [Measures].[Amount])"
                + " SELECT {[Measures].[F], [Measures].[P], [Measures].[Five]} ON 0,"
                + " {[Geo].[Geo].[France].[Ile-de-France].[Paris], [Geo].[Geo].[Germany].[Thuringia].[Jena]}"
                + " ON 1 FROM [Sales]");
        assertThat(List.of(SmallWorld.number(result, 0, 0), SmallWorld.number(result, 1, 0),
                SmallWorld.number(result, 2, 0))).as("Paris").containsExactly(1.0, 1.0, 5.0);
        assertThat(List.of(SmallWorld.number(result, 0, 1), SmallWorld.number(result, 1, 1),
                SmallWorld.number(result, 2, 1))).as("Jena").containsExactly(0.0, 0.0, 30.0);
    }
}
