/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.itests.worlds.ragged;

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
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.util.ArrayList;

/**
 * Cube Sales in which the shared Geo dimension is used twice, once under its own name and once as Ship over the same
 * key, together with a Genre dimension (Rock, Pop) and the measure Amount: Jena Rock 30, Erfurt Pop 40, Munich Rock 80,
 * Los Angeles Pop 160. NON EMPTY CrossJoin of the cities of Ship with the genres gives exactly the tuples and values
 * that the same crossing of Geo gives, four tuples with four values.
 */
@NoQuestion("compares a crossing over a staff tree or a second use with the same over fixed levels")
class AUseUnderAnotherNameCrossesAsTheDimensionTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena Rock 30, Erfurt Pop 40, Munich Rock 80, Los Angeles Pop 160. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,30
            2,2,40
            4,1,80
            6,2,160
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES).csv("genre", GENRE);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c.dimension("Geo").dimension("Ship", "Geo")
                .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.columns(new LevelColumns(List.of(genre.columnNamed("genre_id")),
                                genre.columnNamed("genre"), null, null, List.of(), null)))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Ship", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The messages of the failure, cause after cause, or "ran" when the statement ran. */
    private static String failure(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            open.execute(mdx);
            return "ran";
        } catch (RuntimeException e) {
            StringBuilder messages = new StringBuilder();
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                messages.append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage()).append('\n');
            }
            return messages.toString();
        }
    }


    /** The tuples and values of a NON EMPTY crossing on rows. */
    private static List<Object> crossing(SmallWorld.Opened open, String set) {
        Result result = open.execute("SELECT {[Measures].[Amount]} ON 0, NON EMPTY " + set + " ON 1 FROM [Sales]");
        List<Object> seen = new ArrayList<>(SmallWorld.tuples(result, 1));
        for (int row = 0; row < result.getAxes()[1].getPositions().size(); row++) {
            seen.add(SmallWorld.value(result, 0, row));
        }
        return seen;
    }

    /** The Ship use of the Geo dimension, crossed with the genres by city, gives the same four non-empty tuples
     * and values as Geo itself.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theSameTuples(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            List<Object> ship = crossing(open,
                    "CrossJoin([Ship].[Geo].[City].Members, [Genre].[Genre].[Genre].Members)");
            List<Object> geo = crossing(open,
                    "CrossJoin([Geo].[Geo].[City].Members, [Genre].[Genre].[Genre].Members)");
            assertThat(ship).isEqualTo(geo).hasSize(8);
        }
    }
}
