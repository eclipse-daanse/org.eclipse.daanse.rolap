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
package org.eclipse.daanse.rolap.itests.worlds.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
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
 * Setting a member overwrites the other hierarchies of its dimension when the switch attributeOverwrite is on, as
 * Analysis Services overwrites related attributes: the Country
 * hierarchy at France becomes Germany when Germany is set on Geo, the City hierarchy at Jena goes to All, the Size
 * hierarchy, related to neither, stays. Off, as Mondrian, every hierarchy keeps its member and the cell is their
 * intersection. Two members of one tuple worked out one after another overwrite as they go, unlike Analysis Services,
 * which keeps both; that part is not pinned.
 *
 * <p>Geo: Germany (Thuringia: Jena 30, Erfurt 40, Weimar 5; Bavaria: Munich 80), France (Paris 20), USA (Los Angeles
 * 160); Munich, Paris and Los Angeles are big, the others small.
 */
@NoQuestion("checks the switch attributeOverwrite")
class SettingAMemberOverwritesRelatedHierarchiesTest {

    static final String GEO = """
            geo_id,country,state,city,size
            1,Germany,Thuringia,Jena,small
            2,Germany,Thuringia,Erfurt,small
            3,Germany,Thuringia,Weimar,small
            4,Germany,Bavaria,Munich,big
            5,France,Ile-de-France,Paris,big
            6,USA,California,Los Angeles,big
            """;

    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            5,20
            6,160
            """;

    private static SmallWorld world(boolean overwrite) {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("size", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES).config(ConfigConstants.ATTRIBUTE_OVERWRITE, overwrite);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d
                        .hierarchy("Geo", h -> h.allMember("All Geo")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("Country", l -> l.column(geo.columnNamed("country")))
                                .level("State", l -> l.column(geo.columnNamed("state")))
                                .level("City", l -> l.column(geo.columnNamed("city"))))
                        .hierarchy("Country", h -> h.allMember("All Countries")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("Country", l -> l.column(geo.columnNamed("country"))))
                        .hierarchy("City", h -> h.allMember("All Cities")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("City", l -> l.column(geo.columnNamed("city"))))
                        .hierarchy("Size", h -> h.allMember("All Sizes")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("Size", l -> l.column(geo.columnNamed("size")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    /** The value of a formula setting the tuple, under the slicer; an empty cell as null. */
    private static Object value(Art art, boolean overwrite, String tuple, String slicer) throws Exception {
        SmallWorld world = world(overwrite);
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute("WITH MEMBER [Measures].[X] AS (" + tuple + ", [Measures].[Amount])"
                    + " SELECT {[Measures].[X]} ON 0 FROM [Sales] WHERE " + slicer);
            return SmallWorld.plainValue(result, 0);
        }
    }

    /** With attributeOverwrite on, a member set on Geo replaces the coarser hierarchy (Germany over France
     * gives 155, Bavaria over France 80), sends the finer one to All (Jena beside Germany 155, France
     * beside Jena 20), and leaves the unrelated Size alone (Germany among big cities 80). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void onAsAnalysisServices(Art art) throws Exception {
        // a coarser hierarchy at a member takes the one the set member determines: France becomes Germany
        assertThat(value(art, true, "[Geo].[Geo].[Germany]", "[Geo].[Country].[France]")).isEqualTo(155.0);
        // so does it for a member further down: Bavaria determines Germany
        assertThat(value(art, true, "[Geo].[Geo].[Germany].[Bavaria]", "[Geo].[Country].[France]")).isEqualTo(80.0);
        // a finer hierarchy goes to All: Jena does not narrow Germany
        assertThat(value(art, true, "[Geo].[Geo].[Germany]", "[Geo].[City].[Jena]")).isEqualTo(155.0);
        // from one attribute hierarchy to another: France set, the City at Jena goes to All
        assertThat(value(art, true, "[Geo].[Country].[France]", "[Geo].[City].[Jena]")).isEqualTo(20.0);
        // a hierarchy related to neither stays: Germany among the big cities is Munich
        assertThat(value(art, true, "[Geo].[Geo].[Germany]", "[Geo].[Size].[big]")).isEqualTo(80.0);
    }

    /** With attributeOverwrite off every hierarchy keeps its member and the cell is their intersection:
     * Germany with France and Bavaria with France are empty, Germany with Jena is Jena's 30, and Germany
     * among big cities is 80. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void offAsMondrian(Art art) throws Exception {
        assertThat(value(art, false, "[Geo].[Geo].[Germany]", "[Geo].[Country].[France]")).isNull();
        assertThat(value(art, false, "[Geo].[Geo].[Germany].[Bavaria]", "[Geo].[Country].[France]")).isNull();
        assertThat(value(art, false, "[Geo].[Geo].[Germany]", "[Geo].[City].[Jena]")).isEqualTo(30.0);
        assertThat(value(art, false, "[Geo].[Country].[France]", "[Geo].[City].[Jena]")).isNull();
        assertThat(value(art, false, "[Geo].[Geo].[Germany]", "[Geo].[Size].[big]")).isEqualTo(80.0);
    }

    /** With attributeOverwrite on, setting the All member of Geo sends the related City to All: under the
     * slicer Jena the cell is 335, and under the unrelated big cities 260. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theAllMemberSendsARelatedHierarchyToAll(Art art) throws Exception {
        SmallWorld world = world(true);
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute("WITH MEMBER [Measures].[X] AS ([Geo].[Geo].[All Geo], [Measures].[Amount])"
                    + " SELECT {[Measures].[X]} ON 0 FROM [Sales] WHERE [Geo].[City].[Jena]");
            assertThat(SmallWorld.plainValue(result, 0)).isEqualTo(335.0);
            List<Object> unrelated = List.of(SmallWorld.plainValue(open.execute("WITH MEMBER [Measures].[X] AS"
                    + " ([Geo].[Geo].[All Geo], [Measures].[Amount]) SELECT {[Measures].[X]} ON 0 FROM [Sales]"
                    + " WHERE [Geo].[Size].[big]"), 0));
            assertThat(unrelated).containsExactly(260.0);
        }
    }

    /**
     * Filter over the cities reads the Country hierarchy at the country each city determines: the German cities are
     * Jena, Erfurt, Weimar and Munich. That is not the overwrite but CurrentMember's own rule: a hierarchy left at its
     * default follows a sister hierarchy that is set, as far as the rows determine it (auto-exists), so the answer is
     * the same with the switch off. A count of nothing divides to infinity, not to an empty cell. Analysis Services
     * answers both so on both public servers, over the days of a month and their weekday (five Mondays; 10 / 0 = INF).
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aFilterOverTheCitiesReadsTheCountryEachCitySets(Art art) throws Exception {
        String mdx = "WITH MEMBER [Measures].[German] AS Count(Filter([Geo].[Geo].[City].Members,"
                + " [Geo].[Country].CurrentMember.Name = \"Germany\"))"
                + " MEMBER [Measures].[Spanish] AS Count(Filter([Geo].[Geo].[City].Members,"
                + " [Geo].[Country].CurrentMember.Name = \"Spain\"))"
                + " MEMBER [Measures].[PerSpanish] AS 10 / [Measures].[Spanish]"
                + " SELECT {[Measures].[German], [Measures].[Spanish], [Measures].[PerSpanish]} ON 0 FROM [Sales]";
        SmallWorld on = world(true);
        try (SmallWorld.Opened open = on.open(art, shop(on))) {
            Result result = open.execute(mdx);
            assertThat(SmallWorld.number(result, 0)).isEqualTo(4.0);
            assertThat(SmallWorld.number(result, 1)).isEqualTo(0.0);
            assertThat(SmallWorld.number(result, 2)).isEqualTo(Double.POSITIVE_INFINITY);
        }
        SmallWorld off = world(false);
        try (SmallWorld.Opened open = off.open(art, shop(off))) {
            assertThat(SmallWorld.number(open.execute(mdx), 0)).as("auto-exists, not the overwrite").isEqualTo(4.0);
        }
    }

    /**
     * TopCount of five cities under a slicer of the small size takes the small cities only -- the size narrows the
     * cities the rows hold -- and completes the count with none of the big ones.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aTopCountUnderASizeTakesItsCitiesOnly(Art art) throws Exception {
        SmallWorld world = world(true);
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute("SELECT {[Measures].[Amount]} ON 0,"
                    + " TopCount([Geo].[Geo].[City].Members, 5, [Measures].[Amount]) ON 1 FROM [Sales]"
                    + " WHERE [Geo].[Size].[small]");
            assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Jena", "Weimar");
        }
    }

    /**
     * A filter of the cities by their amount in a formula, under a slicer of a country: each city sets the Country
     * hierarchy to its own, so all six cities with sales count; off, as Mondrian, a city counts where it meets France,
     * Paris alone. The relational art does not read such a filter natively while the switch is on, since the native read
     * keeps the context's country.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aFilterOfTheCitiesByTheirAmountUnderACountry(Art art) throws Exception {
        String mdx = "WITH MEMBER [Measures].[Selling] AS Count(Filter([Geo].[Geo].[City].Members,"
                + " [Measures].[Amount] > 0)) SELECT {[Measures].[Selling]} ON 0 FROM [Sales]"
                + " WHERE [Geo].[Country].[France]";
        SmallWorld on = world(true);
        try (SmallWorld.Opened open = on.open(art, shop(on))) {
            assertThat(SmallWorld.number(open.execute(mdx), 0)).isEqualTo(6.0);
        }
        SmallWorld off = world(false);
        try (SmallWorld.Opened open = off.open(art, shop(off))) {
            assertThat(SmallWorld.number(open.execute(mdx), 0)).isEqualTo(1.0);
        }
    }

    /**
     * An Aggregate in a calculated member of the dimension overwrites nothing there -- Germany crossed with France is
     * empty --, in a calculated measure it overwrites: Germany's 155. Analysis Services answers so on both public servers
     * (b2 and b3).
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void anAggregateOverwritesInAMeasureNotInAMemberOfTheDimension(Art art) throws Exception {
        SmallWorld world = world(true);
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result member = open.execute("WITH MEMBER [Geo].[Geo].[DE] AS Aggregate({[Geo].[Geo].[Germany]})"
                    + " SELECT {[Measures].[Amount]} ON 0 FROM [Sales] WHERE ([Geo].[Geo].[DE], [Geo].[Country].[France])");
            assertThat(SmallWorld.value(member, 0)).isNull();
            Result measure = open.execute("WITH MEMBER [Measures].[X] AS Aggregate({[Geo].[Geo].[Germany]},"
                    + " [Measures].[Amount]) SELECT {[Measures].[X]} ON 0 FROM [Sales] WHERE [Geo].[Country].[France]");
            assertThat(SmallWorld.value(measure, 0)).isEqualTo(155.0);
        }
    }
}
