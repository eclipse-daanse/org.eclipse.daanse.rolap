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
package org.eclipse.daanse.rolap.itests.worlds.query.validation;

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

/**
 * NULL is a word of MDX, not a name to look for: Saxony has a city called NULL, which [NULL] in brackets finds, while
 * the bare NULL in Amount + NULL is the empty value; an argument left out, as in UCase(, ), is refused with a message,
 * not a NullPointerException.
 */
@NoQuestion("checks how a statement is checked before it runs")
class NullIsAWordNotAMemberTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160, the city NULL 7; Paris nothing. */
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
                .csv("geo", GEO).csv("sales", SALES).row("geo", 7L, "Germany", "Saxony", "NULL", null)
                .row("sales", 7L, 7L);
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

    /**
     * Only the relational art: the provider's world takes its rows as CSV text, where the word NULL stands for no
     * value, so a city of that name cannot be written for it (SmallWorld#text).
     */
    @ParameterizedTest
    @EnumSource(value = Art.class, names = "ROLAP")
    void theBracketedNameIsTheCity(Art art) throws Exception {
        Result result = ask(world(), art, "SELECT {[Geo].[Geo].[Germany].[Saxony].[NULL]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.names(result, 0)).containsExactly("NULL");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(7.0);
    }

    /** The bare NULL in Amount + NULL is the empty value, not the city called NULL, so the sum is the
     * Amount, 322. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theBareWordIsEmpty(Art art) throws Exception {
        Result result = ask(world(), art, "WITH MEMBER [Measures].[Plus] AS [Measures].[Amount] + NULL"
                + " SELECT {[Measures].[Plus]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(322.0);
    }

    /** An argument left out, as in UCase(, ), is refused with a message, not a NullPointerException. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void anArgumentLeftOutIsRefused(Art art) throws Exception {
        assertThat(failure(world(), art, "WITH MEMBER [Measures].[U] AS UCase(, )"
                + " SELECT {[Measures].[U]} ON 0 FROM [Sales]")).isNotEqualTo("ran")
                .doesNotContain("NullPointerException");
    }
}
