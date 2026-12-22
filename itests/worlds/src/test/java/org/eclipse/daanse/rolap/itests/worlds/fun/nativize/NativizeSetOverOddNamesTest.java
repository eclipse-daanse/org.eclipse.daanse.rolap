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
 * NativizeSet over levels whose dimension, hierarchy or level names carry an underscore, a dot or brackets gives the
 * same rows below and above the threshold as without: Jena Rock 10, Jena Pop 20, Erfurt Rock 40.
 */
@NoQuestion("checks whether the statement is answered natively, an inside of the engine")
class NativizeSetOverOddNamesTest {

    static final String GEO = """
            geo_id,city
            1,Jena
            2,Erfurt
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            """;

    /** Jena Rock 10 and Pop 20, Erfurt Rock 40. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,10
            1,2,20
            2,1,40
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("sales", SALES);
    }

    /** A dimension Sales_Region with the hierarchy Geo.Place and the level City (Town), and the dimension Genre. */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Sales_Region", d -> d.hierarchy("Geo.Place", h -> h.allMember("All Places")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("City (Town)", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Sales_Region", UsageJoin.by(sales.columnNamed("geo_id")))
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
     * NON EMPTY the arts part, ROLAP reads only the pairs with sales, the provider only drops members without any.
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

    /** Level, hierarchy and dimension names with an underscore, a dot or brackets give Jena Rock 10, Jena Pop 20,
     * Erfurt Rock 40 with NativizeSet, below and above the threshold. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void belowAndAbove(Art art) throws Exception {
        for (int threshold : new int[] { 100, 1 }) {
            Result result = sameAsWithout(art, "",
                    "CrossJoin([Sales_Region].[Geo.Place].[City (Town)].Members, [Genre].[Genre].[Genre].Members)",
                    threshold);
            assertThat(column(result)).containsExactlyInAnyOrder(10.0, 20.0, 40.0);
        }
    }
}
