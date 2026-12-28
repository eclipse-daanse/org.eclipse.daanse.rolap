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
package org.eclipse.daanse.rolap.itests.worlds.structure;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.HierarchyRows;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A hierarchy over a snowflake: the cities in one table, their states and countries in another, joined. The levels
 * read their columns where they lie, and the facts reach the hierarchy by the city.
 */
class ASnowflakeReadsTheStateFromItsOwnTableTest {

    static final String STATE = """
            state_id,state,country
            1,Thuringia,Germany
            2,Bavaria,Germany
            3,California,USA
            """;

    static final String CITY = """
            city_id,city,state_id
            1,Jena,1
            2,Erfurt,1
            3,Weimar,1
            4,Munich,2
            5,Los Angeles,3
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160. */
    static final String SALES = """
            city_id,amount
            1,30
            2,40
            3,5
            4,80
            5,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("state", t -> t.column("state_id", ValueKind.INTEGER).column("state", ValueKind.STRING)
                        .column("country", ValueKind.STRING))
                .table("city", t -> t.column("city_id", ValueKind.INTEGER).column("city", ValueKind.STRING)
                        .column("state_id", ValueKind.INTEGER))
                .table("sales", t -> t.column("city_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("state", STATE).csv("city", CITY).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef state = world.table("state");
        TableDef city = world.table("city");
        TableDef sales = world.table("sales");
        // the city's rows joined to their state: the city on the left, as a connector joins a key table upwards
        RelationalSource rows = new RelationalSource.Join(
                new RelationalSource.Element("city", city.columnNamed("state_id"), RelationalSource.Table.of(city)),
                new RelationalSource.Element(null, state.columnNamed("state_id"), RelationalSource.Table.of(state)));
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(new HierarchyRows(rows, city.columnNamed("city_id"), "city"))
                        .level("Country", l -> l.column(state.columnNamed("country")))
                        .level("State", l -> l.column(state.columnNamed("state")))
                        .level("City", l -> l.column(city.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("city_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** In a snowflake hierarchy Germany's children come from the state table, Bavaria and Thuringia, and
     * Thuringia sums its cities: 30 + 40 + 5 = 75.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void germanysStatesFromTheStateTable(Art art) throws Exception {
        String shortQuestion = "Amount of the states of Germany";
        String longQuestion = """
                Show the Amount of the states of Germany, in the order of the geography.
                """;
        String typedQuestion = "amount per german state";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       [Geo].[Geo].[Germany].Children ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Bavaria", "Thuringia");
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(75.0);
    }

    /** Thuringia's children come from the city table: Erfurt, Jena and Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void thuringiasCitiesFromTheCityTable(Art art) throws Exception {
        String shortQuestion = "The cities of Thuringia, names only";
        String longQuestion = """
                List the cities of Thuringia, in the order of the geography. Show only the names, no values.
                """;
        String typedQuestion = "cities in thuringia";
        String mdx = """
                SELECT {} ON COLUMNS,
                       [Geo].[Geo].[Germany].[Thuringia].Children ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Jena", "Weimar");
    }
}
