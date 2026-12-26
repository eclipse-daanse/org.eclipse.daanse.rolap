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
package org.eclipse.daanse.rolap.itests.worlds.access;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.Access;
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
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Member;
import java.util.function.BiConsumer;
import java.util.TreeMap;
import java.util.List;
import java.util.Map;

/**
 * The reader of a role with a partial rollup gives every member of a result its parent and children without failing:
 * the root has no parent, a city's children are an empty list, not null, and the children with details carry the
 * access of the role -- Thuringia's Erfurt and Jena ALL, Weimar missing; Germany's only child Thuringia CUSTOM.
 */
@NoQuestion("checks what a role lets through")
class TheReaderOfAPartialRoleTest {

    /** Bavaria 100 (Munich 80, Nuremberg 20), Thuringia 75 (Erfurt 40, Jena 30, Weimar 5), Saxony 40. */
    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,Germany,Bavaria,Nuremberg
            6,Germany,Saxony,Leipzig
            7,Germany,Saxony,Dresden
            """;

    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            5,20
            6,25
            7,15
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
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .role("Thuringia", r -> r.cube("Sales", Access.Cube.ALL, c -> c
                        .hierarchy("[Geo].[Geo]", Access.Hierarchy.CUSTOM, h -> h.rollup(Access.Rollup.PARTIAL)
                                .member("[Geo].[Geo].[Germany].[Thuringia]", Access.Member.ALL)
                                .member("[Geo].[Geo].[Germany].[Thuringia].[Weimar]", Access.Member.NONE))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The reader of the role, and the members of the rows of {@code mdx} as the role sees them. */
    private static void read(Art art, String mdx, BiConsumer<
            CatalogReader,
            List<Member>> check) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Connection connection = open.context().getConnection(
                    new ConnectionProps(List.of("Thuringia")));
            Result result = connection.execute(connection.parseQuery(mdx));
            check.accept(connection.getCatalogReader(),
                    result.getAxes()[1].getPositions().stream().map(p -> p.get(0)).toList());
        }
    }

    /** The reader of the partial role walks All Geo, Germany, Thuringia, Erfurt and Jena: All Geo has no parent,
     * Erfurt's is Thuringia, a city has no children, and Thuringia's children are Erfurt and Jena. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void parentsAndChildrenOfEveryRow(Art art) throws Exception {
        read(art, "SELECT {[Measures].[Amount]} ON 0, Descendants([Geo].[Geo].[All Geo], [Geo].[Geo].[City],"
                + " SELF_AND_BEFORE) ON 1 FROM [Sales]", (reader, members) -> {
            assertThat(members).extracting(m -> m.getName())
                    .containsExactly("All Geo", "Germany", "Thuringia", "Erfurt", "Jena");
            assertThat(reader.getMemberParent(members.get(0))).isNull();
            assertThat(reader.getMemberParent(members.get(3)).getName()).isEqualTo("Thuringia");
            for (Member member : members) {
                assertThat(reader.getMemberChildren(member)).as(member.getName()).isNotNull();
            }
            assertThat(reader.getMemberChildren(members.get(3))).isEmpty();
            assertThat(reader.getMemberChildren(members.get(2))).extracting(m -> m.getName())
                    .containsExactly("Erfurt", "Jena");
        });
    }

    /** The reader gives Germany only the child Thuringia, with access CUSTOM, and Thuringia the children Erfurt and
     * Jena, with access ALL, but not the denied Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void childrenWithTheAccessOfTheRole(Art art) throws Exception {
        read(art, "SELECT {[Measures].[Amount]} ON 0, {[Geo].[Geo].[Germany], [Geo].[Geo].[Germany].[Thuringia]}"
                + " ON 1 FROM [Sales]", (reader, members) -> {
            Map<String, String> germany = new TreeMap<>();
            reader.getMemberChildrenWithDetails(members.get(0), null)
                    .forEach((m, access) -> germany.put(m.getName(), access.name()));
            assertThat(germany).containsExactly(Map.entry("Thuringia", "CUSTOM"));
            Map<String, String> thuringia = new TreeMap<>();
            reader.getMemberChildrenWithDetails(members.get(1), null)
                    .forEach((m, access) -> thuringia.put(m.getName(), access.name()));
            assertThat(thuringia).containsExactly(Map.entry("Erfurt", "ALL"),
                    Map.entry("Jena", "ALL"));
        });
    }
}
