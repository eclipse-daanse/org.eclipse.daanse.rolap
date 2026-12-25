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
package org.eclipse.daanse.rolap.itests.worlds.cache.rollup;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.metadata.model.HideMember;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.util.ArrayList;
import java.util.List;

/**
 * A ragged hierarchy: country A reaches North over a hidden region named like itself, B its one city b1 over a hidden
 * region and a district without a name, C has no facts. A shows 30, B the 40 of b1 it reaches only over hidden members,
 * the All member 70 -- also when the cities were asked before.
 */
@NoQuestion("checks a value rolled up from cached cells")
class AParentOverHiddenStepsTest {

    static final String PLACE = """
            place_id,country,region,district,city
            1,A,A,North,a1
            2,A,A,North,a2
            3,B,B,NULL,b1
            4,C,Cx,Cd,c1
            """;

    /** a1 10, a2 20, b1 40; c1 nothing. */
    static final String SALES = """
            place_id,amount
            1,10
            2,20
            3,40
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("place", t -> t.column("place_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("region", ValueKind.STRING).column("district", ValueKind.STRING)
                        .column("city", ValueKind.STRING))
                .table("sales", t -> t.column("place_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("place", PLACE).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef place = world.table("place");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Place", d -> d.hierarchy(h -> h.allMember("All Places")
                        .rows(RelationalSource.Table.of(place), place.columnNamed("place_id"))
                        .level("Country", l -> l.column(place.columnNamed("country")))
                        .level("Region", l -> l.column(place.columnNamed("region"))
                                .hideMemberIf(HideMember.IF_PARENTS_NAME))
                        .level("District", l -> l.column(place.columnNamed("district"))
                                .hideMemberIf(HideMember.IF_BLANK_NAME))
                        .level("City", l -> l.column(place.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Place", UsageJoin.by(sales.columnNamed("place_id")))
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


    private static List<Double> countries(Art art, boolean citiesFirst) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            if (citiesFirst) {
                open.execute("SELECT {[Measures].[Amount]} ON 0, [Place].[Place].[City].Members ON 1 FROM [Sales]");
            }
            Result result = open.execute("SELECT {[Measures].[Amount]} ON 0, {[Place].[Place].[All Places],"
                    + " [Place].[Place].[Country].Members} ON 1 FROM [Sales]");
            List<Double> amounts = new ArrayList<>();
            for (int row = 0; row < result.getAxes()[1].getPositions().size(); row++) {
                amounts.add(SmallWorld.number(result, 0, row));
            }
            return amounts;
        }
    }

    /**
     * In a ragged hierarchy the All member shows 70, country A 30 and B the 40 of b1 reached only over hidden
     * members, and C without facts is empty, also after the cities were asked first.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theVisibleSums(Art art) throws Exception {
        assertThat(countries(art, false)).containsExactly(70.0, 30.0, 40.0, null);
        assertThat(countries(art, true)).containsExactly(70.0, 30.0, 40.0, null);
    }
}
