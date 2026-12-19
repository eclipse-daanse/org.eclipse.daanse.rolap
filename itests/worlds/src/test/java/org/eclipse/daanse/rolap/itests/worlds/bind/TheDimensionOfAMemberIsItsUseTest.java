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
package org.eclipse.daanse.rolap.itests.worlds.bind;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.element.Member;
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
 * Each use of the shared Geo carries a caption and a visibility of its own: a member on the axis belongs to its use,
 * Ship shown as Shipped to and visible, Bill as Billed to and hidden -- not to the shared dimension captioned Place.
 */
@NoQuestion("checks how a description binds")
class TheDimensionOfAMemberIsItsUseTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Shipped from Jena billed to Munich 10, from Erfurt billed to Jena 20. */
    static final String SALES = """
            ship_geo,bill_geo,amount
            1,4,10
            2,1,20
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t
                        .column("ship_geo", ValueKind.INTEGER)
                        .column("bill_geo", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.caption("Place").hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c
                .dimension("Ship", "Geo", u -> u.caption("Shipped to"))
                .dimension("Bill", "Geo", u -> u.caption("Billed to").hidden())
                .facts(RelationalSource.Table.of(sales))
                .join("Ship", UsageJoin.by(sales.columnNamed("ship_geo")))
                .join("Bill", UsageJoin.by(sales.columnNamed("bill_geo")))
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

    /**
     * A member on the axis belongs to its use, not to the shared dimension captioned Place: Ship is captioned
     * Shipped to and visible, Bill is captioned Billed to and hidden, and Germany's amount is 30.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void captionAndVisibilityOfTheUse(Art art) throws Exception {
        Result result = ask(world(), art, "SELECT {[Measures].[Amount]} ON 0,"
                + " {([Ship].[Geo].[Germany], [Bill].[Geo].[Germany])} ON 1 FROM [Sales]");
        List<Member> pair = result.getAxes()[1].getPositions().get(0);
        assertThat(pair).extracting(m -> m.getDimension().getName()).containsExactly("Ship", "Bill");
        assertThat(pair).extracting(m -> m.getDimension().getCaption()).containsExactly("Shipped to", "Billed to");
        assertThat(pair).extracting(m -> m.getDimension().isVisible()).containsExactly(true, false);
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(30.0);
    }
}
