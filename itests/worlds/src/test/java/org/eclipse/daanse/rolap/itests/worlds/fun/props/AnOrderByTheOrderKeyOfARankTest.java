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

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.OrderedColumnDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Order by the order key follows the rank of the cities, not their names, where siblings are compared by their order
 * keys: Weimar, Erfurt, Jena ascending (by name Erfurt, Jena, Weimar), the other way round descending; on the
 * hierarchy the key is that of its current member.
 */
@NoQuestion("checks the order key of places ordered by a rank")
class AnOrderByTheOrderKeyOfARankTest {

    /** Thuringia's cities ranked Weimar 1, Erfurt 2, Jena 3; Munich 1 in Bavaria. */
    static final String GEO = """
            geo_id,country,state,city,rank
            1,Germany,Thuringia,Jena,3
            2,Germany,Thuringia,Erfurt,2
            3,Germany,Thuringia,Weimar,1
            4,Germany,Bavaria,Munich,1
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("rank", ValueKind.INTEGER))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    /** The cities ordered by their rank, a column apart from their name. */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.columns(new LevelColumns(List.of(geo.columnNamed("city")),
                                geo.columnNamed("city"), null, null, List.of(new OrderedColumnDef(
                                        geo.columnNamed("rank"), OrderedColumnDef.Direction.ASC)), null)))))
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

    /** The query asked with the context comparing siblings by their order keys or not. */
    private static Result ask(Art art, String mdx, boolean orderKeys) throws Exception {
        SmallWorld world = world().config("compareSiblingsByOrderKey", orderKeys);
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    private static final String THREE = "Order({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
            + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Thuringia].[Weimar]}, %s)";

    /** Order by the order key follows the rank, not the names: Weimar, Erfurt, Jena ascending, Jena, Erfurt,
     * Weimar descending; by name it would be Erfurt, Jena, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void byTheRank(Art art) throws Exception {
        String query = "SELECT {[Measures].[Amount]} ON 0, " + THREE + " ON 1 FROM [Sales]";
        assertThat(SmallWorld.names(ask(art, query.formatted("[Geo].[Geo].CurrentMember.OrderKey, BASC"), true), 1))
                .containsExactly("Weimar", "Erfurt", "Jena");
        assertThat(SmallWorld.names(ask(art, query.formatted("[Geo].[Geo].CurrentMember.OrderKey, BDESC"), true), 1))
                .containsExactly("Jena", "Erfurt", "Weimar");
        assertThat(SmallWorld.names(ask(art, query.formatted("[Geo].[Geo].CurrentMember.Name, BASC"), true), 1))
                .containsExactly("Erfurt", "Jena", "Weimar");
    }

    /** OrderKey of the hierarchy is that of its current member: ascending gives Weimar, Erfurt, Jena. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void onTheHierarchy(Art art) throws Exception {
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount]} ON 0, " + THREE.formatted(
                "[Geo].[Geo].OrderKey, BASC") + " ON 1 FROM [Sales]", true), 1))
                .containsExactly("Weimar", "Erfurt", "Jena");
    }

    /**
     * Without the switch the SQL family reads no order key and compares the key, the name here, as Mondrian does; the
     * provider keeps the order of its store (the switch is a question of reading the source).
     */
    @ParameterizedTest
    @EnumSource(value = Art.class, names = "ROLAP")
    void withoutTheSwitchTheSqlFamilyComparesTheKey(Art art) throws Exception {
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount]} ON 0, " + THREE.formatted(
                "[Geo].[Geo].CurrentMember.OrderKey, BASC") + " ON 1 FROM [Sales]", false), 1))
                .containsExactly("Erfurt", "Jena", "Weimar");
    }

    /** With the switch off the order by the rank key still gives Weimar, Erfurt, Jena. */
    @ParameterizedTest
    @EnumSource(value = Art.class, names = "PROVIDER")
    void withoutTheSwitchTheProviderKeepsTheRank(Art art) throws Exception {
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount]} ON 0, " + THREE.formatted(
                "[Geo].[Geo].CurrentMember.OrderKey, BASC") + " ON 1 FROM [Sales]", false), 1))
                .containsExactly("Weimar", "Erfurt", "Jena");
    }
}
