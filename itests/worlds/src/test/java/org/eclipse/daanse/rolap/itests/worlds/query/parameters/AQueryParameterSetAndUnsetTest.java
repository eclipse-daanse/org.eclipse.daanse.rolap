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

/**
 * A parameter of a parsed query is unset, set to Munich by its unique name, set to null and unset again; each run of
 * the same query takes its state then -- Jena by default, then Munich, then the default again -- and isSet holds
 * from a set, null included, until unset. A text parameter set to null under StrToMember fails with a message.
 */
@NoQuestion("checks a parameter of a query or a catalog")
class AQueryParameterSetAndUnsetTest {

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

    /** Each run takes the state of the parameter: Jena by default, Munich once set by its unique name, set
     * also when null, and Jena again after unsetting. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void eachRunTakesTheStateOfTheParameter(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Query query = open.connection().parseQuery(
                    "SELECT {[Measures].[Amount]} ON 0,"
                            + " {Parameter(\"P\", [Geo].[Geo],"
                            + " [Geo].[Geo].[Germany].[Thuringia].[Jena])} ON 1 FROM [Sales]");
            Parameter p = query.getParameters()[0];
            assertThat(p.isSet()).isFalse();
            assertThat(SmallWorld.names(open.connection().execute(query), 1)).containsExactly("Jena");
            p.setValue("[Geo].[Geo].[Germany].[Bavaria].[Munich]");
            assertThat(p.isSet()).isTrue();
            assertThat(SmallWorld.names(open.connection().execute(query), 1)).containsExactly("Munich");
            p.setValue(null);
            assertThat(p.isSet()).isTrue();
            p.unsetValue();
            assertThat(p.isSet()).isFalse();
            assertThat(SmallWorld.names(open.connection().execute(query), 1)).containsExactly("Jena");
        }
    }

    /** A text parameter set to null under StrToMember fails the query with a message other than a
     * NullPointerException. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aTextParameterSetToNullUnderStrToMember(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Query query = open.connection().parseQuery(
                    "SELECT {StrToMember(Parameter(\"T\", STRING, \"[Geo].[Geo].[Germany]\"))} ON 0"
                            + " FROM [Sales]");
            query.getParameters()[0].setValue(null);
            assertThatThrownBy(() -> open.connection().execute(query)).satisfies(e -> assertThat(String.valueOf(e))
                    .doesNotContain("NullPointerException"));
        }
    }
}
