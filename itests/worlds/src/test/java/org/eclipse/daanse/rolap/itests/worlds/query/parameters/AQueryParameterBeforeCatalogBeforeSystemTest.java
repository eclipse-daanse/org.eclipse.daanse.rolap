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
package org.eclipse.daanse.rolap.itests.worlds.query.parameters;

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
 * One name, three kinds of parameter: a parameter the query defines wins over the catalog's (Threshold 50, not
 * 100), the catalog's over the configuration's (queryLimit 7, not 10), and a key of the configuration the catalog does
 * not define is read as a system parameter, as its text (resultLimit "500"), the engine's last step.
 */
@NoQuestion("checks a parameter of a query or a catalog")
class AQueryParameterBeforeCatalogBeforeSystemTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            3,Jazz
            """;

    /** Jena Rock 10 and Pop 20, Erfurt Jazz 40, Munich Rock 80; Weimar nothing. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,10
            1,2,20
            2,3,40
            4,1,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .parameter("Threshold", ValueKind.NUMERIC, "100", false)
                .parameter("queryLimit", ValueKind.NUMERIC, "7", false)
                .cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world().config("queryLimit", 10).config("resultLimit", 500);
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** A parameter the query defines wins over the catalog's (50, not 100), the catalog's over the
     * configuration's (queryLimit 7), and a configuration key the catalog does not define is read as a
     * system parameter, resultLimit "500". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theNearestWins(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "WITH MEMBER [Measures].[P] AS ParamRef(\"Threshold\") SELECT"
                + " {[Measures].[P]} ON 0 FROM [Sales]"), 0)).isEqualTo(100.0);
        assertThat(SmallWorld.number(ask(art, "WITH MEMBER [Measures].[P] AS Parameter(\"Threshold\", NUMERIC, 50)"
                + " SELECT {[Measures].[P]} ON 0 FROM [Sales]"), 0)).isEqualTo(50.0);
        assertThat(SmallWorld.number(ask(art, "WITH MEMBER [Measures].[P] AS ParamRef(\"queryLimit\") SELECT"
                + " {[Measures].[P]} ON 0 FROM [Sales]"), 0)).isEqualTo(7.0);
        assertThat(SmallWorld.value(ask(art, "WITH MEMBER [Measures].[P] AS ParamRef(\"resultLimit\")"
                + " SELECT {[Measures].[P]} ON 0 FROM [Sales]"), 0)).isEqualTo("500");
    }
}
