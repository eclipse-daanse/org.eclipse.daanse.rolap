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
package org.eclipse.daanse.rolap.itests.worlds.fun.props;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Caption gives the caption set and else the name; Name always the name: the city level captioned Town is named
 * City, Jena without a caption of its own is captioned Jena, the hierarchy and the dimension are Geo.
 */
class ACaptionAndANameTest {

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
                .description("Sales, one record per sale, by place from country down to city.")
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.caption("Town").column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                        .column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Caption gives the caption set and else the name: the City level is captioned "Town" but named "City", Jena
     * is captioned "Jena", and the hierarchy and the dimension are both named "Geo". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void levelMemberHierarchyDimension(Art art) throws Exception {
        String shortQuestion = "Captions and names of the city level, Jena, the hierarchy and the dimension";
        String longQuestion = """
                Show five calculated values: LC, the caption of the city level; LN, the name of the city level; MC, the
                caption of Jena; HN, the name of the geography hierarchy; and DN, the name of the geography dimension.
                """;
        String typedQuestion = "caption and name: city level, jena, geo hierarchy, geo dim";
        String mdx = """
                WITH
                    MEMBER [Measures].[LC] AS
                        [Geo].[Geo].[City].Caption
                    MEMBER [Measures].[LN] AS
                        [Geo].[Geo].[City].Name
                    MEMBER [Measures].[MC] AS
                        [Geo].[Geo].[Germany].[Thuringia].[Jena].Caption
                    MEMBER [Measures].[HN] AS
                        [Geo].[Geo].Name
                    MEMBER [Measures].[DN] AS
                        [Geo].Name
                SELECT {[Measures].[LC], [Measures].[LN], [Measures].[MC], [Measures].[HN], [Measures].[DN]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        List<Object> values = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            values.add(SmallWorld.value(result, i));
        }
        assertThat(values).containsExactly("Town", "City", "Jena", "Geo", "Geo");
    }
}
