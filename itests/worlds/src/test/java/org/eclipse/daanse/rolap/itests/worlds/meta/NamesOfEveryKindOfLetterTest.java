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

/**
 * Cube Sales with a Geo hierarchy of Country, State and City over four places whose names use many kinds of letters:
 * Görlitz (umlaut), Halle (Saale) (parentheses and a space), Москва (Cyrillic) and Saint-Étienne (hyphen and accent),
 * with the amounts 10, 20, 40 and 80. Such names are found by their paths exactly as written and read their own sales:
 * Москва reads 40, Saint-Étienne 80.
 */
@NoQuestion("checks the metadata of the catalog")
class NamesOfEveryKindOfLetterTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Saxony,Görlitz
            2,Germany,Saxony-Anhalt,Halle (Saale)
            3,Russia,Moscow Oblast,Москва
            4,France,Auvergne,Saint-Étienne
            """;

    /** Görlitz 10, Halle 20, Moscow 40, Saint-Étienne 80. */
    static final String SALES = """
            geo_id,amount
            1,10
            2,20
            3,40
            4,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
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
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** Member names with umlauts, Cyrillic letters, accents and parentheses (Görlitz, Halle (Saale), Москва,
     * Saint-Étienne) are found by name and keep their spelling; Москва gives 40 and Saint-Étienne 80. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void fourCities(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, {[Geo].[Geo].[Germany].[Saxony].[Görlitz],"
                + " [Geo].[Geo].[Germany].[Saxony-Anhalt].[Halle (Saale)], [Geo].[Geo].[Russia].[Moscow"
                + " Oblast].[Москва],"
                + " [Geo].[Geo].[France].[Auvergne].[Saint-Étienne]} ON 1 FROM [Sales]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("Görlitz", "Halle (Saale)", "Москва", "Saint-Étienne");
        assertThat(SmallWorld.number(result, 0, 2)).isEqualTo(40.0);
        assertThat(SmallWorld.number(result, 0, 3)).isEqualTo(80.0);
    }
}
