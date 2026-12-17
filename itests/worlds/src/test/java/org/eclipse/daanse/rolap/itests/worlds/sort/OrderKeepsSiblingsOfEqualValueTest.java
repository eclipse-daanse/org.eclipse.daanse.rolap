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
package org.eclipse.daanse.rolap.itests.worlds.sort;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Order over two states and their cities, Erfurt and Weimar both 3, Dresden without facts: a state stands before its
 * cities, siblings go by value and siblings of equal value keep their natural order (Erfurt before Weimar) also
 * descending; BASC and BDESC order by value alone; the empty Dresden comes first ascending and last descending.
 */
@NoQuestion("checks the order of siblings of equal value")
class OrderKeepsSiblingsOfEqualValueTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Saxony,Leipzig,L
            5,Germany,Saxony,Dresden,DD
            6,Germany,Saxony,Chemnitz,C
            """;

    /** Jena 1, Erfurt 3, Weimar 3, Leipzig 2, Chemnitz 4; Dresden nothing. Thuringia 7, Saxony 6. */
    static final String SALES = """
            geo_id,amount
            1,1
            2,3
            3,3
            4,2
            6,4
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

    private static List<String> order(Art art, String flag) throws Exception {
        return SmallWorld.names(ask(world(), art, "SELECT {} ON 0, Order({[Geo].[Geo].[Germany].[Saxony],"
                + " [Geo].[Geo].[Germany].[Thuringia], [Geo].[Geo].[City].Members}, [Measures].[Amount], " + flag
                + ") ON 1 FROM [Sales]"), 1);
    }

    /** Order ASC keeps the hierarchy and sorts siblings by value, the empty Dresden first, Erfurt before Weimar
     * of equal value: Saxony, Dresden, Leipzig, Chemnitz, Thuringia, Jena, Erfurt, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void ascending(Art art) throws Exception {
        assertThat(order(art, "ASC")).containsExactly("Saxony", "Dresden", "Leipzig", "Chemnitz", "Thuringia", "Jena",
                "Erfurt", "Weimar");
    }

    /** Order DESC keeps the hierarchy, a state before its cities, the empty Dresden last, and siblings of equal
     * value keep their natural order, Erfurt before Weimar: Thuringia, Erfurt, Weimar, Jena, Saxony, Chemnitz,
     * Leipzig, Dresden. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void descending(Art art) throws Exception {
        assertThat(order(art, "DESC")).containsExactly("Thuringia", "Erfurt", "Weimar", "Jena", "Saxony", "Chemnitz",
                "Leipzig", "Dresden");
    }

    /** BASC orders by value alone, the empty Dresden first and Erfurt before Weimar of equal value: Dresden,
     * Jena, Leipzig, Erfurt, Weimar, Chemnitz, Saxony, Thuringia. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void ascendingBreakingTheHierarchy(Art art) throws Exception {
        assertThat(order(art, "BASC")).containsExactly("Dresden", "Jena", "Leipzig", "Erfurt", "Weimar", "Chemnitz",
                "Saxony", "Thuringia");
    }

    /** BDESC orders by value alone, the empty Dresden last and Erfurt before Weimar of equal value: Thuringia,
     * Saxony, Chemnitz, Erfurt, Weimar, Leipzig, Jena, Dresden. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void descendingBreakingTheHierarchy(Art art) throws Exception {
        assertThat(order(art, "BDESC")).containsExactly("Thuringia", "Saxony", "Chemnitz", "Erfurt", "Weimar",
                "Leipzig", "Jena", "Dresden");
    }
}
