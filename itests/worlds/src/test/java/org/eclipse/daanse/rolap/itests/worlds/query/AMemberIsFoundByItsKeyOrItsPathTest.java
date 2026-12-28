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
package org.eclipse.daanse.rolap.itests.worlds.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Cube Sales with a Geo hierarchy of Country, State and City over three places (Jena 30, Erfurt 40, Munich 80), where
 * the City level is keyed by the number geo_id and named by the city name. A member can be written by the path of its
 * names, [Germany].[Thuringia].[Jena], or by its key segment under its level, [City].&[1]: both read Jena's 30.
 * The property KEY of Jena is 1.
 */
class AMemberIsFoundByItsKeyOrItsPathTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    /** Jena 30, Erfurt 40, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,80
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
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        // a city keyed by its number and named by its name
                        .level("City", l -> l.columns(new LevelColumns(List.of(geo.columnNamed("geo_id")),
                                geo.columnNamed("city"), null, null, List.of(), null)))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** The key segment &[1] under the level City finds Jena, whose amount is 30. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void byKey(Art art) throws Exception {
        String shortQuestion = "Amount of the city with the key 1";
        String longQuestion = """
                For the city with the key 1, show the Amount.
                """;
        String typedQuestion = "amount for city id 1";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[City].&[1]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(30.0);
    }

    /** The path Germany, Thuringia, Jena finds the same Jena, with the amount 30. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void byName(Art art) throws Exception {
        String shortQuestion = "Amount of Jena";
        String longQuestion = """
                For Jena, show the Amount.
                """;
        String typedQuestion = "jena amount?";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Germany].[Thuringia].[Jena]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(30.0);
    }

    /** The property KEY of Jena is "1". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theKeyOfJena(Art art) throws Exception {
        String shortQuestion = "The key of Jena";
        String longQuestion = """
                Show a calculated value named Key: the key of Jena.
                """;
        String typedQuestion = "jena key";
        String mdx = """
                WITH
                    MEMBER [Measures].[Key] AS
                        [Geo].[Geo].[Germany].[Thuringia].[Jena].Properties("KEY")
                SELECT {[Measures].[Key]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(String.valueOf(SmallWorld.value(result, 0))).isEqualTo("1");
    }
}
