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
package org.eclipse.daanse.rolap.itests.worlds.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import org.eclipse.daanse.olap.api.cache.CacheControl;
import org.eclipse.daanse.olap.api.element.Member;

/**
 * Editing members through the cache control -- adding, deleting, moving, setting a property, all at once -- is
 * refused with a message, and the cities stay as they were; a command for no member is refused when it is made.
 */
@NoQuestion("checks the caches of members and cells")
class AMemberEditIsRefusedTest {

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
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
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

    private static List<Member> cities(SmallWorld.Opened open) {
        Result result = open.execute("SELECT {} ON 0, [Geo].[Geo].[Germany].[Thuringia].Children ON 1 FROM [Sales]");
        return result.getAxes()[1].getPositions().stream().map(position -> position.get(0)).toList();
    }

    /**
     * Deleting, moving, setting a property and a compound command through the cache control are each refused with a
     * message, and the cities stay Erfurt, Jena and Weimar.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyEditIsRefusedAndNothingMoves(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            CacheControl control = open.connection().getCacheControl(null);
            List<Member> before = cities(open);
            Member jena = before.stream()
                    .filter(m -> m.getName().equals("Jena")).findFirst().orElseThrow();
            Member erfurt = before.stream()
                    .filter(m -> m.getName().equals("Erfurt")).findFirst().orElseThrow();
            List<Runnable> edits = List.of(
                    () -> control.execute(control.createDeleteCommand(jena)),
                    () -> control.execute(control.createMoveCommand(jena, erfurt.getParentMember())),
                    () -> control.execute(control.createSetPropertyCommand(jena, "Plate", "X")),
                    () -> control.execute(control.createCompoundCommand(control.createDeleteCommand(erfurt))));
            for (Runnable edit : edits) {
                assertThatThrownBy(edit::run).satisfies(e -> assertThat(e.getMessage()).isNotBlank());
            }
            assertThat(cities(open)).extracting(Member::getName)
                    .containsExactly("Erfurt", "Jena", "Weimar");
        }
    }

    /** A delete command for no member (null) is refused with an IllegalArgumentException as soon as it is made. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void noMemberIsRefusedWhenTheCommandIsMade(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            CacheControl control = open.connection().getCacheControl(null);
            assertThatThrownBy(() -> control.createDeleteCommand((Member) null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
