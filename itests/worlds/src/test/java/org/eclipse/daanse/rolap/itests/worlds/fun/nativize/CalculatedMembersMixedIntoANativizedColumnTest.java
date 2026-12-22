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
package org.eclipse.daanse.rolap.itests.worlds.fun.nativize;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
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
 * A cube Sales with a Geo dimension (Country, State, City) and a Genre dimension, and the measure Amount: Jena sold
 * Rock 10 and Pop 20, Erfurt Jazz 40, Munich Rock 80, Weimar nothing. Calculated members are defined: Loud as the
 * Aggregate of Rock and Pop, East as the Aggregate of Jena and Erfurt. Calculated members mixed with real members in
 * a NON EMPTY set give the same rows and cells under NativizeSet as without it, and each stands where it was
 * written: Jena crossed with Loud and the genres gives Loud 30, Pop 20, Rock 10 (Jazz is empty and left out), and East
 * and the cities crossed with Loud and Jazz give East Loud 30, East Jazz 40, Munich Loud 80, Erfurt Jazz 40, Jena
 * Loud 30.
 */
@NoQuestion("checks whether the statement is answered natively, an inside of the engine")
class CalculatedMembersMixedIntoANativizedColumnTest {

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
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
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
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The query asked with the context set as given (key, value, ...). */
    private static Result ask(Art art, String mdx, Object... settings) throws Exception {
        SmallWorld world = world();
        for (int i = 0; i < settings.length; i += 2) {
            world.config((String) settings[i], settings[i + 1]);
        }
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /**
     * The rows and cells with NativizeSet around the rows equal those without, at the given threshold; the result with
     * NativizeSet is returned for what a case pins on top. The rows are NON EMPTY: NativizeSet reads its set
     * non-empty on both its ways (NativeListCalc), as Mondrian's own tests ask with EnableNonEmptyOnAllAxis; without
     * NON EMPTY the arts part, ROLAP reads only the pairs with sales, the provider only drops members without any (as
     * fun.menge.kreuz/004).
     */
    private static Result sameAsWithout(Art art, String with, String rows, int threshold) throws Exception {
        String query = with + "SELECT {[Measures].[Amount]} ON 0, NON EMPTY %s ON 1 FROM [Sales]";
        Result nativized = ask(art, query.formatted("NativizeSet(" + rows + ")"), "nativizeMinThreshold", threshold);
        Result plain = ask(art, query.formatted(rows));
        assertThat(SmallWorld.tuples(nativized, 1)).isEqualTo(SmallWorld.tuples(plain, 1));
        assertThat(column(nativized)).isEqualTo(column(plain));
        return nativized;
    }

    /** The numbers of the first column down the rows. */
    private static List<Double> column(Result result) {
        List<Double> values = new ArrayList<>();
        for (int row = 0; row < result.getAxes()[1].getPositions().size(); row++) {
            values.add(SmallWorld.number(result, 0, row));
        }
        return values;
    }

    /** A calculated member (Loud) written first, between or last among real members and the All member of a
     * column stays at its place under NativizeSet: same tuples as without it. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void loudAtEveryPlace(Art art) throws Exception {
        for (String genres : List.of("{[Genre].[Genre].[Loud], [Genre].[Genre].[Genre].Members}",
                "{[Genre].[Genre].[Jazz], [Genre].[Genre].[Loud], [Genre].[Genre].[All Genres]}",
                "{[Genre].[Genre].[Genre].Members, [Genre].[Genre].[Loud]}")) {
            sameAsWithout(art, "WITH MEMBER [Genre].[Genre].[Loud] AS Aggregate({[Genre].[Genre].[Rock],"
                    + " [Genre].[Genre].[Pop]}) ", "CrossJoin([Geo].[Geo].[City].Members, " + genres + ")", 1);
        }
    }

    /** Under NativizeSet Jena by Loud and the genres gives Loud 30 (Rock 10 + Pop 20), Pop 20 and Rock 10, as
     * without it. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void loudOfJena(Art art) throws Exception {
        Result result = sameAsWithout(art, "WITH MEMBER [Genre].[Genre].[Loud] AS"
                + " Aggregate({[Genre].[Genre].[Rock], [Genre].[Genre].[Pop]})"
                + " ", "CrossJoin({[Geo].[Geo].[Germany].[Thuringia].[Jena]}, {[Genre].[Genre].[Loud],"
                + " [Genre].[Genre].[Genre].Members})", 1);
        assertThat(SmallWorld.names(result, 1)).containsExactly("Loud", "Pop", "Rock");
        assertThat(column(result)).containsExactly(30.0, 20.0, 10.0);
    }

}
