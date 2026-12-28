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
package org.eclipse.daanse.rolap.itests.worlds.meta;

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
import org.eclipse.daanse.olap.api.element.Member;
import java.util.List;

/**
 * The caption of a dimension reaches every use of it: the shared Geo is Place under Ship, a use with a caption of its
 * own (Bill, Billed to) shows that one, the cube's own Genre is Kind, and a dimension without any caption shows its
 * name. A hierarchy without a name and caption of its own shows the name of its use, not the caption of the dimension.
 */
@NoQuestion("checks the metadata of the catalog")
class ADimensionCaptionForEveryUseTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Bavaria,Munich
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Jazz
            """;

    /** Shipped from Jena, billed to Munich, Rock, 10. */
    static final String SALES = """
            ship_geo,bill_geo,genre_id,amount
            1,2,1,10
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("ship_geo", ValueKind.INTEGER).column("bill_geo", ValueKind.INTEGER)
                        .column("genre_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("sales", SALES);
    }

    /**
     * The shared Geo carries the caption Place, its hierarchy none; Ship uses it as it is, Bill with the caption Billed
     * to. The cube's own Genre carries Kind; the cube's own Plain dimension carries no caption at all.
     */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.caption("Place").hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c.dimension("Ship", "Geo").dimension("Bill", "Geo", u -> u.caption("Billed to"))
                        .dimension("Genre", d -> d.caption("Kind").hierarchy(h -> h.allMember("All Genres")
                                .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                                .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                        .dimension("Plain", d -> d.hierarchy(h -> h.allMember("All Plain")
                                .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                                .level("Plain", l -> l.column(genre.columnNamed("genre")))))
                        .facts(RelationalSource.Table.of(sales))
                        .join("Ship", UsageJoin.by(sales.columnNamed("ship_geo")))
                        .join("Bill", UsageJoin.by(sales.columnNamed("bill_geo")))
                        .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                        .join("Plain", UsageJoin.by(sales.columnNamed("genre_id")))
                        .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    /** The member of each use on the rows: Ship, Bill, Genre and Plain, in that order. */
    private static List<Member> uses(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute("SELECT {[Measures].[Amount]} ON 0, {([Ship].[Geo].[Germany],"
                    + " [Bill].[Geo].[Germany], [Genre].[Genre].[Rock], [Plain].[Plain].[Rock])} ON 1 FROM [Sales]");
            return result.getAxes()[1].getPositions().get(0);
        }
    }

    /** A dimension used twice takes its caption from the shared dimension (Ship: "Place") or from the use (Bill:
     * "Billed to"); a cube's own dimension has its own caption ("Kind") or falls back to its name ("Plain"). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void captionsOfTheUses(Art art) throws Exception {
        List<Member> uses = uses(art);
        assertThat(uses).extracting(m -> m.getDimension().getCaption())
                .containsExactly("Place", "Billed to", "Kind", "Plain");
        assertThat(uses).extracting(m -> m.getHierarchy().getCaption())
                .containsExactly("Ship", "Bill", "Genre", "Plain");
    }
}
