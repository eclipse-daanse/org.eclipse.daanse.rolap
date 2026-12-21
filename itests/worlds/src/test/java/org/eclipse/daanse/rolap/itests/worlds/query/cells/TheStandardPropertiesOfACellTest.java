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
package org.eclipse.daanse.rolap.itests.worlds.query.cells;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Cell;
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
 * A cell answers its standard properties: Germany's cell, the second row of one column, has the ordinal 1, the value
 * 150, the formatted value 150.00 and the format string of the measure, also under its synonym FORMAT; colour sections
 * of a format string come out as BACK_COLOR and FORE_COLOR while the number is formatted by the first section.
 */
@NoQuestion("checks the standard properties of a cell")
class TheStandardPropertiesOfACellTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30, Erfurt 40, Munich 80, Paris 20, Los Angeles 160. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            4,80
            5,20
            6,160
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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")).formatString("#,##0.00")))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** Germany's cell, the second row, has CELL_ORDINAL 1, the value 150, the formatted value 150.00 and
     * the format string #,##0.00, also under its synonym FORMAT. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theStandardProperties(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, [Geo].[Geo].[Country].Members ON 1 FROM [Sales]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("France", "Germany", "USA");
        Cell germany = result.getCell(new int[] { 0, 1 });
        assertThat(germany.getPropertyValue("CELL_ORDINAL")).isEqualTo(1);
        assertThat(((Number) germany.getPropertyValue("VALUE")).doubleValue()).isEqualTo(150.0);
        assertThat(germany.getPropertyValue("FORMATTED_VALUE")).isEqualTo("150.00");
        assertThat(germany.getPropertyValue("FORMAT_STRING")).isEqualTo("#,##0.00");
        assertThat(germany.getPropertyValue("FORMAT")).isEqualTo("#,##0.00");
    }

    /** The properties a cell has no own answer for: font flags and solve order are 0, a font or a colour nothing. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void thePropertiesWithoutAnOwnAnswer(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, [Geo].[Geo].[Country].Members ON 1 FROM [Sales]");
        Cell germany = result.getCell(new int[] { 0, 1 });
        assertThat(germany.getPropertyValue("FONT_FLAGS")).isEqualTo(0);
        assertThat(germany.getPropertyValue("SOLVE_ORDER")).isEqualTo(0);
        assertThat(germany.getPropertyValue("FONT_NAME")).isNull();
        assertThat(germany.getPropertyValue("FONT_SIZE")).isNull();
        assertThat(germany.getPropertyValue("CELL_EVALUATION_LIST")).isNull();
        assertThat(germany.getPropertyValue("BACK_COLOR")).isNull();
        assertThat(germany.getPropertyValue("FORE_COLOR")).isNull();
    }

    /** A cell finds its properties in small letters too, as names are not case sensitive by default. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void smallLettersFindTheProperties(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, [Geo].[Geo].[Country].Members ON 1 FROM [Sales]");
        Cell germany = result.getCell(new int[] { 0, 1 });
        assertThat(germany.getPropertyValue("cell_ordinal")).isEqualTo(1);
        assertThat(((Number) germany.getPropertyValue("value")).doubleValue()).isEqualTo(150.0);
        assertThat(germany.getPropertyValue("format_string")).isEqualTo("#,##0.00");
        assertThat(germany.getPropertyValue("font_flags")).isEqualTo(0);
    }

    /** Colour sections of a format string come out as BACK_COLOR 255 and FORE_COLOR 65280 while the value
     * 330 is formatted by the first section. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void colourSections(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Painted] AS [Measures].[Amount],"
                + " FORMAT_STRING = '#,##0;BACK_COLOR=255;FORE_COLOR=65280'"
                + " SELECT {[Measures].[Painted]} ON 0 FROM [Sales] CELL PROPERTIES VALUE, FORMATTED_VALUE, BACK_COLOR,"
                + " FORE_COLOR");
        Cell cell = result.getCell(new int[] { 0 });
        assertThat(String.valueOf(cell.getPropertyValue("BACK_COLOR"))).isEqualTo("255");
        assertThat(String.valueOf(cell.getPropertyValue("FORE_COLOR"))).isEqualTo("65280");
        assertThat(cell.getFormattedValue()).isEqualTo("330");
    }
}
