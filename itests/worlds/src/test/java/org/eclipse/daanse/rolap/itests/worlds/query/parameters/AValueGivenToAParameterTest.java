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
package org.eclipse.daanse.rolap.itests.worlds.query.parameters;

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
import org.eclipse.daanse.olap.api.query.component.Query;
import org.eclipse.daanse.olap.api.Parameter;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A value given to a parameter from outside: a NUMERIC parameter takes numbers of any Java kind and a number written
 * as text and refuses a date with its name; a STRING parameter takes anything; a member parameter takes a member of
 * its hierarchy by unique name, also with the All member in the path, and refuses a number and a member of another
 * hierarchy; a set parameter takes an empty list and a set written as text.
 */
@NoQuestion("checks a parameter of a query or a catalog")
class AValueGivenToAParameterTest {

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
                .dimension("Geo", d -> d
                        .hierarchy("Geo", h -> h.allMember("All Geo")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("Country", l -> l.column(geo.columnNamed("country")))
                                .level("State", l -> l.column(geo.columnNamed("state")))
                                .level("City", l -> l.column(geo.columnNamed("city"))))
                        .hierarchy("States", h -> h.allMember("All States")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("State", l -> l.column(geo.columnNamed("state")))))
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

    private static void runs(SmallWorld.Opened open, Query query) {
        open.connection().execute(query);
    }

    private static Query parse(SmallWorld.Opened open, String parameter) {
        return open.connection().parseQuery("WITH MEMBER [Measures].[X] AS " + parameter
                + " SELECT {[Measures].[X]} ON 0 FROM [Sales]");
    }

    /** A NUMERIC parameter takes numbers of any Java kind and a number written as text, and refuses a date
     * with a message naming the parameter and NUMERIC. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aNumber(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Query query = parse(open, "Parameter(\"x\", NUMERIC, 1)");
            Parameter x = query.getParameters()[0];
            for (Object value : List.of(5, 5L, new BigDecimal("2.5"), 2.5f, "7")) {
                x.setValue(value);
                runs(open, query);
            }
            assertThatThrownBy(() -> {
                x.setValue(LocalDate.of(2024, 3, 5));
                runs(open, query);
            }).hasMessageContaining("x").hasMessageContaining("NUMERIC");
        }
    }

    /** A STRING parameter takes anything: a text, a number and a date. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aText(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Query query = parse(open, "Parameter(\"t\", STRING, \"a\")");
            for (Object value : List.of("b", 5, LocalDate.of(2024, 3, 5))) {
                query.getParameters()[0].setValue(value);
                runs(open, query);
            }
        }
    }

    /** A member parameter takes a member of its hierarchy by unique name with the All member in the path
     * (France), and refuses a number and a member of another hierarchy. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aMember(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Query query = parse(open,
                    "Parameter(\"m\", [Geo].[Geo], [Geo].[Geo].[Germany]).Name");
            Parameter m = query.getParameters()[0];
            m.setValue("[Geo].[Geo].[All Geo].[France]");
            assertThat(SmallWorld.value(open.connection().execute(query), 0)).isEqualTo("France");
            assertThatThrownBy(() -> {
                m.setValue(8);
                runs(open, query);
            }).isNotNull();
            assertThatThrownBy(() -> {
                m.setValue("[Geo].[States].[Thuringia]");
                runs(open, query);
            }).isNotNull();
        }
    }

    /** A set parameter takes an empty list (count 0) and a set written as text (count 2). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aSet(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Query query = parse(open,
                    "Count(Parameter(\"s\", [Geo].[Geo], {[Geo].[Geo].[Germany]}))");
            Parameter s = query.getParameters()[0];
            s.setValue(List.of());
            assertThat(SmallWorld.number(open.connection().execute(query), 0)).isEqualTo(0.0);
            s.setValue("{[Geo].[Geo].[France], [Geo].[Geo].[USA]}");
            assertThat(SmallWorld.number(open.connection().execute(query), 0)).isEqualTo(2.0);
        }
    }
}
