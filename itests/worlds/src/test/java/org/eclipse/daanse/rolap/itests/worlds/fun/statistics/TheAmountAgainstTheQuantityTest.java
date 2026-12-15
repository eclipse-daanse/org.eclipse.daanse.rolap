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
package org.eclipse.daanse.rolap.itests.worlds.fun.statistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Over Germany's four cities the amount against the quantity: the least-squares line rises 21.5 a piece from -15,
 * the covariance is 26.875 divided by n and 35.83 divided by n - 1.
 */
class TheAmountAgainstTheQuantityTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            """;

    /** Amount and quantity: Jena 30 for 3, Erfurt 40 for 2, Weimar 5 for 1, Munich 80 for 4. */
    static final String SALES = """
            geo_id,amount,quantity
            1,30,3
            2,40,2
            3,5,1
            4,80,4
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)
                        .column("quantity", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop of a small world that sold in a few cities.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place.")
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount")))
                .measure("Quantity", m -> m.description("How many pieces a sale held.")
                        .column(sales.columnNamed("quantity"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Over Germany's four cities, Amount against Quantity has slope 21.5, intercept -15, Covariance 26.875
     * (divided by n - 1) and CovarianceN 107.5 / 3 (divided by n). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theLineAndTheCovariance(Art art) throws Exception {
        String shortQuestion = "Regression line and covariance of Amount against Quantity in Germany";
        String longQuestion = """
                Show four calculated values: Slope, the slope of the least-squares line of the Amount against the
                Quantity over the cities of Germany; Intercept, the intercept of that line; Cov, the covariance of the
                Amount and the Quantity over the cities of Germany, divided by n; and CovN, the same covariance divided
                by n - 1.
                """;
        String typedQuestion = "germany amount vs quantity: regression and covariance";
        String mdx = """
                WITH
                    MEMBER [Measures].[Slope] AS
                        LinRegSlope(Descendants([Geo].[Geo].[Germany], [Geo].[Geo].[City]), [Measures].[Amount],
                                    [Measures].[Quantity])
                    MEMBER [Measures].[Intercept] AS
                        LinRegIntercept(Descendants([Geo].[Geo].[Germany], [Geo].[Geo].[City]), [Measures].[Amount],
                                        [Measures].[Quantity])
                    MEMBER [Measures].[Cov] AS
                        Covariance(Descendants([Geo].[Geo].[Germany], [Geo].[Geo].[City]), [Measures].[Amount],
                                   [Measures].[Quantity])
                    MEMBER [Measures].[CovN] AS
                        CovarianceN(Descendants([Geo].[Geo].[Germany], [Geo].[Geo].[City]), [Measures].[Amount],
                                    [Measures].[Quantity])
                SELECT {[Measures].[Slope], [Measures].[Intercept], [Measures].[Cov], [Measures].[CovN]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isCloseTo(21.5, within(1e-9));
        assertThat(SmallWorld.number(result, 1)).isCloseTo(-15.0, within(1e-9));
        assertThat(SmallWorld.number(result, 2)).isCloseTo(26.875, within(1e-9));
        assertThat(SmallWorld.number(result, 3)).isCloseTo(107.5 / 3, within(1e-9));
    }
}
