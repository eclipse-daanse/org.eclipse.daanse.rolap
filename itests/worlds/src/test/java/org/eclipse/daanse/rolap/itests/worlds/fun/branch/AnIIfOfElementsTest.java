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
package org.eclipse.daanse.rolap.itests.worlds.fun.branch;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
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
 * IIf over members, levels, hierarchies and sets gives the element of the branch taken, and what follows it resolves
 * on it: the name Germany, the six cities of a level, the hierarchy's name, a set whole and in its order (Munich, Jena;
 * their average 55).
 */
@NoQuestion("constant conditions: checks IIf over places, levels, hierarchies and sets")
class AnIIfOfElementsTest {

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
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** IIf over members, levels, hierarchies and sets gives the element of the branch taken: the name Germany,
     * the six cities of the City level, the hierarchy name Geo, and the average of Munich 80 and Jena 30 = 55. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyKind(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Member] AS IIf(1 = 1, [Geo].[Geo].[Germany],"
                + " [Geo].[Geo].[France]).Name"
                + " MEMBER [Measures].[Level] AS Count(IIf(1 = 0, [Geo].[Geo].[Country], [Geo].[Geo].[City]).Members)"
                + " MEMBER [Measures].[Hierarchy] AS IIf(1 = 1, [Geo].[Geo], [Measures]).Name"
                + " MEMBER [Measures].[Mean] AS Avg(IIf(1 = 1, {[Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena]}, {}), [Measures].[Amount])"
                + " SELECT {[Measures].[Member], [Measures].[Level], [Measures].[Hierarchy], [Measures].[Mean]} ON 0"
                + " FROM [Sales]");
        assertThat(SmallWorld.value(result, 0)).isEqualTo("Germany");
        assertThat(SmallWorld.number(result, 1)).isEqualTo(6.0);
        assertThat(SmallWorld.value(result, 2)).isEqualTo("Geo");
        assertThat(SmallWorld.number(result, 3)).isEqualTo(55.0);
    }

    /** An IIf that takes a set branch gives that set whole and in its order (Munich, Jena); when the condition is
     * false it gives the other branch, Germany's children Bavaria and Thuringia. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aSetWholeAndInOrder(Art art) throws Exception {
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount]} ON 0, IIf(1 = 1,"
                + " {[Geo].[Geo].[Germany].[Bavaria].[Munich], [Geo].[Geo].[Germany].[Thuringia].[Jena]},"
                + " [Geo].[Geo].[City].Members) ON 1 FROM [Sales]"), 1)).containsExactly("Munich", "Jena");
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount]} ON 0, IIf(1 = 0,"
                + " {[Geo].[Geo].[Germany].[Bavaria].[Munich], [Geo].[Geo].[Germany].[Thuringia].[Jena]},"
                + " [Geo].[Geo].[Germany].Children) ON 1 FROM [Sales]"), 1)).containsExactly("Bavaria", "Thuringia");
    }
}
