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
 * IIf whose branches mix tuples and members is a tuple: the cell shows the value of the branch taken, in the context
 * it sets, the rest from the cell. Under a slicer of such a member Munich (80 in all) and Jena (30) read Munich Rock 80
 * and Jena Rock 10 (tuple first), Munich Rock 80 and Jena Pop 20 (member first), Jena Rock 10 and Jena Pop 20 (a tuple
 * of two hierarchies).
 */
@NoQuestion("checks IIf whose branches mix pairs and places, in the slicer")
class AnIIfOfTuplesAndMembersTest {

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
                .description("A record shop of a small world that sold in a few cities.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "genre", Target.in("Sales", ElementType.DIMENSION, "[Genre]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place and genre.")
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.description("The genre of the record sold.")
                        .hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** An IIf mixing tuples and members is a tuple whose cell comes from the branch taken: under a slicer of
     * Munich and Jena it reads Rock 80 and Rock 10, Rock 80 and Pop 20, or Jena Rock 10 and Jena Pop 20, by the
     * branches. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void sixForms(Art art) throws Exception {
        assertThat(picked(art, "IIf(([Genre].[Genre].[All Genres], [Measures].[Amount]) > 25,"
                + " ([Genre].[Genre].[Rock], [Measures].[Amount]), [Genre].[Genre].[Pop])"))
                .containsExactly(80.0, 10.0);
        assertThat(picked(art, "IIf(([Genre].[Genre].[All Genres], [Measures].[Amount]) < 50,"
                + " [Genre].[Genre].[Pop], ([Genre].[Genre].[Rock]))")).containsExactly(80.0, 20.0);
        assertThat(picked(art, "IIf(([Genre].[Genre].[All Genres], [Measures].[Amount]) > 50,"
                + " ([Genre].[Genre].[Rock], [Geo].[Geo].[Germany].[Thuringia].[Jena]),"
                + " [Genre].[Genre].[Pop])")).containsExactly(10.0, 20.0);
    }

    /** Munich's and Jena's Amount under a slicer of a genre made of {@code formula}. */
    private static List<Double> picked(Art art, String formula) throws Exception {
        Result result = ask(art, "WITH MEMBER [Genre].[Genre].[Pick] AS " + formula + " SELECT"
                + " {[Measures].[Amount]} ON 0,"
                + " {[Geo].[Geo].[Germany].[Bavaria].[Munich], [Geo].[Geo].[Germany].[Thuringia].[Jena]} ON 1"
                + " FROM [Sales] WHERE [Genre].[Genre].[Pick]");
        return List.of(SmallWorld.number(result, 0, 0), SmallWorld.number(result, 0, 1));
    }
}
