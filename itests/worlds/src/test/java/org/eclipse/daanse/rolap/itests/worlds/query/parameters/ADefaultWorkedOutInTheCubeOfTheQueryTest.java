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
package org.eclipse.daanse.rolap.itests.worlds.query.parameters;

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
import org.assertj.core.api.Assertions;
import java.util.List;

/**
 * A parameter whose default names a hierarchy or a measure is worked out in the cube and cell of each query: Place is
 * Thuringia in Sales (70), not found in Plain, which has no Geo; Twice is twice the Amount of each row (Jena 60, Munich
 * 160).
 */
@NoQuestion("checks a parameter of a query or a catalog")
class ADefaultWorkedOutInTheCubeOfTheQueryTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    /** Jena 30, Erfurt 40, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    /** Parameters of the catalog; Sales reaches Geo, Plain reaches no dimension. */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .parameter("Factor", ValueKind.NUMERIC, "1 + 1", false)
                .parameter("Label", ValueKind.STRING, "'Jena'", true)
                .parameter("Broken", ValueKind.NUMERIC, "NoSuchFunction(1)", false)
                .parameter("Twice", ValueKind.NUMERIC, "[Measures].[Amount] * 2", false)
                .memberParameter("Place", "[Geo].[Geo]", "[Geo].[Geo].[Germany].[Thuringia]", false)
                .dimension("Geo", d -> d
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c.description("Sales, one record per sale, by place from country down to city.")
                        .dimension("Geo").facts(RelationalSource.Table.of(sales))
                        .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                        .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                                .column(sales.columnNamed("amount"))))
                .cube("Plain", c -> c.description("The same sales as one total, with no breakdown by place.")
                        .facts(RelationalSource.Table.of(sales))
                        .measure("Amount", m -> m.description("Amount sold, summed over all sales as one total.")
                                .column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** A default naming a member is worked out in the cube of the query: Place is Thuringia in Sales (70)
     * and is not found in Plain, which has no Geo. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aMemberInTheCube(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "SELECT {[Measures].[Amount]} ON 0 FROM [Sales]"
                + " WHERE ParamRef(\"Place\")"), 0)).isEqualTo(70.0);
        Assertions.assertThatThrownBy(() -> ask(art, "SELECT {[Measures].[Amount]} ON 0"
                + " FROM [Plain] WHERE ParamRef(\"Place\")"))
                .hasStackTraceContaining(
                        "MDX object '[Geo].[Geo].[Germany].[Thuringia]' not found in cube 'Plain'");
    }

    /** A default naming a measure is worked out in the cell of each row: Twice is twice the Amount, Jena 60
     * and Munich 160. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aMeasurePerRow(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[T] AS ParamRef(\"Twice\") SELECT {[Measures].[T]} ON 0,"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Bavaria].[Munich]} ON 1"
                + " FROM [Sales]");
        assertThat(List.of(SmallWorld.number(result, 0, 0), SmallWorld.number(result, 0, 1)))
                .containsExactly(60.0, 160.0);
    }
}
