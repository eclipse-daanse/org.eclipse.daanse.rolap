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
package org.eclipse.daanse.rolap.itests.worlds.meta;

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
import org.eclipse.daanse.olap.api.element.Cube;
import java.util.ArrayList;
import java.util.Optional;
import java.sql.ResultSet;
import java.util.List;

/**
 * A cube keeps all its drill-through actions with name and order, exactly the marked one is its default, and a cube
 * that marks none has none. A DRILLTHROUGH without RETURN gives exactly the columns of the default action -- City and
 * Amount, not the genre of the second action -- and exactly the facts of the cell: Jena's two sales.
 */
@NoQuestion("checks the metadata of the catalog")
class TheDefaultDrillThroughActionTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            3,Jazz
            """;

    /** Jena Rock 10 and Pop 20, Erfurt Jazz 40, Munich Rock 80; Weimar nothing. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,10
            1,2,20
            2,3,40
            4,1,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .description("Sales, one record per sale, by place and genre.")
                .dimension("Geo", d -> d
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.description("The genre of what was sold.")
                        .hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                        .column(sales.columnNamed("amount")))
                .drillThrough("By genre", false, "[Genre].[Genre].[Genre]", "[Measures].[Amount]")
                .drillThrough("By city", true, "[Geo].[Geo].[City]", "[Measures].[Amount]"))
                .cube("Plain", c -> c.description("The same sales, one record per sale, by place only.")
                .dimension("Geo", d -> d
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                        .column(sales.columnNamed("amount")))
                .drillThrough("Everything", false))
                .build();
    }

    /** The rows of a DRILLTHROUGH statement, with its column labels as the first row. */
    private static List<List<Object>> drill(Art art, String statement) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world));
                ResultSet found = open.connection().createStatement().executeQuery(
                        open.connection().parseStatement(statement), Optional.empty(), null)) {
            List<List<Object>> rows = new ArrayList<>();
            int columns = found.getMetaData().getColumnCount();
            List<Object> labels = new ArrayList<>();
            for (int i = 1; i <= columns; i++) {
                labels.add(found.getMetaData().getColumnLabel(i));
            }
            rows.add(labels);
            while (found.next()) {
                List<Object> row = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    Object value = found.getObject(i);
                    row.add(value instanceof Number number ? (Object) number.doubleValue() : value);
                }
                rows.add(row);
            }
            return rows;
        }
    }

    private static Cube cube(SmallWorld.Opened open, String name) {
        return open.connection().getCatalog().getCubes().stream().filter(c -> c.getName().equals(name)).findFirst()
                .orElseThrow();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** A cube keeps all its drill-through actions in order ("By genre", "By city") with the one marked default,
     * "By city"; a cube whose only action is not marked has no default. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void allKeptOneDefault(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            var sales = cube(open, "Sales");
            assertThat(sales.getDrillThroughActions()).extracting(a -> a.getName()).containsExactly("By genre",
                    "By city");
            assertThat(sales.getDefaultDrillThroughAction().getName()).isEqualTo("By city");
            assertThat(cube(open, "Plain").getDrillThroughActions()).extracting(a -> a.getName())
                    .containsExactly("Everything");
            assertThat(cube(open, "Plain").getDefaultDrillThroughAction()).isNull();
        }
    }

    /** A DRILLTHROUGH without a RETURN clause uses the default action's columns, City and Amount: Jena's two
     * sales rows come out as 10 and 20. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void withoutReturnTheDefaultsColumns(Art art) throws Exception {
        List<List<Object>> rows = drill(art, "DRILLTHROUGH SELECT {[Measures].[Amount]} ON 0"
                + " FROM [Sales] WHERE [Geo].[Geo].[Germany].[Thuringia].[Jena]");
        assertThat(rows.get(0)).isEqualTo(List.of("City", "Amount"));
        assertThat(rows.subList(1, rows.size())).containsExactlyInAnyOrder(List.of("Jena", 10.0),
                List.of("Jena", 20.0));
    }
}
