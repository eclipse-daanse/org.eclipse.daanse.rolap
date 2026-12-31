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

/**
 * A parameter of the catalog whose default is MDX gives the default worked out (Factor 2, Label Jena); a default that
 * does not resolve lets the catalog load, and only a query naming the parameter fails with its message.
 */
@NoQuestion("checks a parameter of a query or a catalog")
class AParameterOfTheCatalogWithAnMdxDefaultTest {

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

    /** A catalog parameter whose default is MDX gives the default worked out: Factor 2 and Label "Jena". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theDefaultWorkedOut(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[F] AS ParamRef(\"Factor\")"
                + " MEMBER [Measures].[L] AS ParamRef(\"Label\") SELECT {[Measures].[F], [Measures].[L]} ON 0"
                + " FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(2.0);
        assertThat(SmallWorld.value(result, 1)).isEqualTo("Jena");
    }

    /** A default that does not resolve lets the catalog load and a query run (150), and only a query naming
     * the parameter fails with the message "No function matches signature 'NoSuchFunction(". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aDefaultThatDoesNotResolve(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "SELECT {[Measures].[Amount]} ON 0 FROM [Sales]"), 0)).isEqualTo(150.0);
        Assertions.assertThatThrownBy(() -> ask(art, "WITH MEMBER [Measures].[B] AS"
                + " ParamRef(\"Broken\") SELECT {[Measures].[B]} ON 0"
                + " FROM [Sales]")).hasStackTraceContaining("No function matches signature 'NoSuchFunction(");
    }
}
