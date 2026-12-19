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
package org.eclipse.daanse.rolap.itests.worlds.reader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.query.Segment;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.Util;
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
 * The reader of a cube resolves names: a member by its unique name, a calculated member under its parent, the named
 * set and the catalog's parameter; a name that is not there is null, or, asked to fail, a failure that names it. MDX
 * finds the calculated member among the children of Germany and the named set by its name.
 */
@NoQuestion("checks how members and cells are read")
class TheReaderResolvesNamesTest {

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
                .parameter("Threshold", ValueKind.NUMERIC, "100", true)
                .cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .namedSet("Best", "TopCount([Geo].[Geo].[City].Members, 2, [Measures].[Amount])")
                .calculatedMember("Both", "[Geo].[Geo].[Germany].[Thuringia] + [Geo].[Geo].[Germany].[Bavaria]",
                        m -> m.hierarchy("[Geo].[Geo]").parent("[Geo].[Geo].[Germany]")))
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

    private static List<Segment> path(String name) {
        return Util.parseIdentifier(name);
    }

    /** The reader resolves Jena and the calculated member Both under Germany and the parameter Threshold; the
     * missing Saxony is null, or an error naming it when required, and AddCalculatedMembers adds Both after
     * Bavaria and Thuringia.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void membersSetsAndParameters(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Cube sales = open.connection().getCatalogReader().withLocus().getCubes().get(0);
            CatalogReader reader = sales.getCatalogReader(open.connection().getRole()).withLocus();
            assertThat(reader.getMemberByUniqueName(path("[Geo].[Geo].[Germany].[Thuringia].[Jena]"), true).getName())
                    .isEqualTo("Jena");
            assertThat(reader.getCalculatedMember(path("[Geo].[Geo].[Germany].[Both]")).getName()).isEqualTo("Both");
            assertThat(reader.getParameter("Threshold").getName()).isEqualTo("Threshold");
            assertThat(reader.getMemberByUniqueName(path("[Geo].[Geo].[Germany].[Saxony]"), false)).isNull();
            assertThatThrownBy(() -> reader.getMemberByUniqueName(path("[Geo].[Geo].[Germany].[Saxony]"), true))
                    .hasMessageContaining("Saxony");
            assertThat(SmallWorld.names(open.execute(
                    "SELECT AddCalculatedMembers([Geo].[Geo].[Germany].Children) ON 0 FROM [Sales]"), 0))
                    .containsExactly("Bavaria", "Thuringia", "Both");
            assertThat(SmallWorld.number(open.execute(
                    "WITH MEMBER [Measures].[N] AS Count([Best]) SELECT {[Measures].[N]} ON 0 FROM [Sales]"), 0))
                    .isEqualTo(2.0);
        }
    }
}
