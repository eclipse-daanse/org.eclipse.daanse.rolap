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
package org.eclipse.daanse.rolap.itests.worlds.nonempty;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource.Element;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource.Join;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Places whose rows are the gauge readings joined to the places: the hierarchy reads the fact table too. A filter on
 * the readings over the places names the places that have readings.
 */
class AFilterOverPlacesJoinedToTheirFactsTest {

    static final String PLACE = """
            place_id,name,latitude
            1,Jena,50.93
            2,Erfurt,50.98
            3,Weimar,50.98
            """;

    /** Jena 12.5 and 7.5, Erfurt 4; Weimar has none. */
    static final String READING = """
            place_id,amount
            1,12.5
            1,7.5
            2,4
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("place", t -> t.column("place_id", ValueKind.INTEGER).column("name", ValueKind.STRING)
                        .column("latitude", ValueKind.NUMERIC))
                .table("reading", t -> t.column("place_id", ValueKind.INTEGER).column("amount", ValueKind.NUMERIC)))
                .csv("place", PLACE).csv("reading", READING);
    }

    private static CatalogDef gauges(SmallWorld world) {
        TableDef place = world.table("place");
        TableDef reading = world.table("reading");
        RelationalSource readingsAndPlaces = new Join(
                new Element(null, reading.columnNamed("place_id"), RelationalSource.Table.of(reading)),
                new Element(null, place.columnNamed("place_id"), RelationalSource.Table.of(place)));
        return Olap.catalog("Gauges").schema(world.schema()).cube("Readings", c -> c
                .dimension("Place", d -> d.hierarchy("Places", h -> h
                        .rows(readingsAndPlaces, place.columnNamed("place_id"))
                        .level("Place", l -> l.columns(LevelColumns.of(place.columnNamed("place_id"),
                                place.columnNamed("name"), null, List.of(), null))
                                .property("Latitude", ValueKind.NUMERIC, place.columnNamed("latitude")))))
                .facts(RelationalSource.Table.of(reading))
                .join("Place", UsageJoin.by(reading.columnNamed("place_id")))
                .measure("Amount", m -> m.column(reading.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, gauges(world))) {
            return open.execute(query);
        }
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void theFilterKeepsThePlacesWithReadings(Art art) throws Exception {
        String shortQuestion = "Which places have readings, with their amount";
        String longQuestion = """
                List the places that have any reading at all, each with the sum of its readings.
                """;
        String typedQuestion = "places with readings";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Filter([Place].[Places].[Place].Members, NOT IsEmpty([Measures].[Amount])) ON ROWS
                FROM [Readings]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Jena", "Erfurt");
        List<Object> amounts = new ArrayList<>();
        for (int row = 0; row < 2; row++) {
            amounts.add(((Number) result.getCell(new int[] { 0, row }).getValue()).doubleValue());
        }
        assertThat(amounts).containsExactly(20.0, 4.0);
    }
}
