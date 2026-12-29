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
import org.eclipse.daanse.olap.api.element.OlapElement;
import org.eclipse.daanse.olap.api.element.KPI;
import java.util.Locale;

/**
 * A KPI keeps the caption and description it is given, and their translations: Revenue reads "Revenue in euros" and
 * "What the shops took", in German "Umsatz" and "Was die Läden einnahmen"; a language it has no text in reads the own
 * text.
 */
@NoQuestion("checks the metadata of the catalog")
class TheTextsOfAKpiTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30, Erfurt 40, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .kpi("Revenue", k -> k.value("[Measures].[Amount]").goal("100").caption("Revenue in euros")
                        .caption(Locale.GERMAN, "Umsatz").description("What the shops took")
                        .description(Locale.GERMAN, "Was die Läden einnahmen")))
                .build();
    }

    private static KPI revenue(SmallWorld.Opened open) {
        return open.connection().getCatalog().getCubes().stream().filter(c -> c.getName().equals("Sales"))
                .findFirst().orElseThrow().getKPIs().stream().filter(k -> k.getName().equals("Revenue")).findFirst()
                .orElseThrow();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** A KPI has a caption and description plus German translations ("Umsatz", "Was die Läden einnahmen"); a
     * language without a translation, French, falls back to "Revenue in euros". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void captionDescriptionTranslations(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            var kpi = revenue(open);
            var caption = OlapElement.LocalizedProperty.CAPTION;
            var description = OlapElement.LocalizedProperty.DESCRIPTION;
            assertThat(kpi.getCaption()).isEqualTo("Revenue in euros");
            assertThat(kpi.getDescription()).isEqualTo("What the shops took");
            assertThat(kpi.getLocalized(caption, Locale.GERMAN)).isEqualTo("Umsatz");
            assertThat(kpi.getLocalized(description, Locale.GERMAN)).isEqualTo("Was die Läden einnahmen");
            assertThat(kpi.getLocalized(caption, Locale.FRENCH)).isEqualTo("Revenue in euros");
        }
    }
}
