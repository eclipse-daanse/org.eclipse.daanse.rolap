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
package org.eclipse.daanse.rolap.itests.worlds.query.axes;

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
 * A query of seven axes, named by number, by AXIS(n) and by name, with axis 6 written before axis 5: the result has
 * seven axes, and the fifth holds the member of hierarchy H5, the sixth that of H6.
 */
@NoQuestion("checks how the axes of a statement are written and read: seven axes in any order")
class SevenAxesInAnyOrderTest {

    static final String DIMS = """
            dim_id,h0,h1,h2,h3,h4,h5,h6
            1,a0,a1,a2,a3,a4,a5,a6
            2,b0,b1,b2,b3,b4,b5,b6
            """;

    /** the row of the a-members 10, of the b-members 20. */
    static final String SALES = """
            dim_id,amount
            1,10
            2,20
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("dims", t -> t.column("dim_id", ValueKind.INTEGER)
                        .column("h0", ValueKind.STRING)
                        .column("h1", ValueKind.STRING)
                        .column("h2", ValueKind.STRING)
                        .column("h3", ValueKind.STRING)
                        .column("h4", ValueKind.STRING)
                        .column("h5", ValueKind.STRING)
                        .column("h6", ValueKind.STRING))
                .table("sales", t -> t.column("dim_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("dims", DIMS).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef dims = world.table("dims");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("H0", d -> d.hierarchy(h -> h.allMember("All H0")
                        .rows(RelationalSource.Table.of(dims), dims.columnNamed("dim_id"))
                        .level("L0", l -> l.column(dims.columnNamed("h0")))))
                .dimension("H1", d -> d.hierarchy(h -> h.allMember("All H1")
                        .rows(RelationalSource.Table.of(dims), dims.columnNamed("dim_id"))
                        .level("L1", l -> l.column(dims.columnNamed("h1")))))
                .dimension("H2", d -> d.hierarchy(h -> h.allMember("All H2")
                        .rows(RelationalSource.Table.of(dims), dims.columnNamed("dim_id"))
                        .level("L2", l -> l.column(dims.columnNamed("h2")))))
                .dimension("H3", d -> d.hierarchy(h -> h.allMember("All H3")
                        .rows(RelationalSource.Table.of(dims), dims.columnNamed("dim_id"))
                        .level("L3", l -> l.column(dims.columnNamed("h3")))))
                .dimension("H4", d -> d.hierarchy(h -> h.allMember("All H4")
                        .rows(RelationalSource.Table.of(dims), dims.columnNamed("dim_id"))
                        .level("L4", l -> l.column(dims.columnNamed("h4")))))
                .dimension("H5", d -> d.hierarchy(h -> h.allMember("All H5")
                        .rows(RelationalSource.Table.of(dims), dims.columnNamed("dim_id"))
                        .level("L5", l -> l.column(dims.columnNamed("h5")))))
                .dimension("H6", d -> d.hierarchy(h -> h.allMember("All H6")
                        .rows(RelationalSource.Table.of(dims), dims.columnNamed("dim_id"))
                        .level("L6", l -> l.column(dims.columnNamed("h6")))))
                .facts(RelationalSource.Table.of(sales))
                .join("H0", UsageJoin.by(sales.columnNamed("dim_id")))
                .join("H1", UsageJoin.by(sales.columnNamed("dim_id")))
                .join("H2", UsageJoin.by(sales.columnNamed("dim_id")))
                .join("H3", UsageJoin.by(sales.columnNamed("dim_id")))
                .join("H4", UsageJoin.by(sales.columnNamed("dim_id")))
                .join("H5", UsageJoin.by(sales.columnNamed("dim_id")))
                .join("H6", UsageJoin.by(sales.columnNamed("dim_id")))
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

    /** A query of seven axes, named by number, AXIS(n) or name, with axis 6 written before axis 5, has
     * seven axes; the fifth holds a5, the sixth a6, and the cell is 10. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theFifthAxisHoldsH5(Art art) throws Exception {
        Result result = ask(world(), art, "SELECT {[H0].[H0].[a0]} ON COLUMNS, {[H1].[H1].[a1]} ON ROWS,"
                + " {[H2].[H2].[a2]} ON PAGES, {[H3].[H3].[a3]} ON 3, {[H4].[H4].[a4]} ON AXIS(4),"
                + " {[H6].[H6].[a6]} ON AXIS(6), {[H5].[H5].[a5]} ON 5 FROM [Sales]");
        assertThat(result.getAxes()).hasSize(7);
        assertThat(SmallWorld.names(result, 5)).containsExactly("a5");
        assertThat(SmallWorld.names(result, 6)).containsExactly("a6");
        assertThat(SmallWorld.number(result, 0, 0, 0, 0, 0, 0, 0)).isEqualTo(10.0);
    }
}
