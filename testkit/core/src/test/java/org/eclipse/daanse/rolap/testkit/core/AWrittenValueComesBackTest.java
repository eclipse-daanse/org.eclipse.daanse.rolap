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
 *   SmartCity Jena - initial
 */
package org.eclipse.daanse.rolap.testkit.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.cwm.testkit.database.DatabaseLayer;
import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.olap.api.DataTypeJdbc;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackColumn;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackMeasure;
import org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.writeback.table.CatalogSupplier;
import org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.writeback.table.TableDatabaseSupplier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * A value written and committed comes back: the commit puts a row into the cube's writeback table, and a read in the
 * cube's writeback bracket (what XMLA runs every query of a scenario in) sums it with the facts.
 */
class AWrittenValueComesBackTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    private static Connection connection;
    private static Cube cube;

    @BeforeAll
    static void openCatalog() throws Exception {
        ActiveDatabase db = DATABASES.activate("AWrittenValueComesBack");
        TableDatabaseSupplier database = new TableDatabaseSupplier();
        DatabaseLayer.apply(db.dataSource(), db.dialect(), database.schema());
        TestContext context = new TestContext(db.dataSource(), db.dialect(), new CatalogSupplier());
        connection = context.getConnectionWithDefaultRole();
        cube = connection.getCatalog().lookupCube("C").orElseThrow();
    }

    private static double total(String measure) {
        return cube.withPendingRows(List.of(), () -> {
            Object value = connection.execute(connection.parseQuery(
                    "SELECT {[Measures].[" + measure + "]} ON 0 FROM [C]")).getCell(new int[] { 0 }).getValue();
            return value == null ? 0d : ((Number) value).doubleValue();
        });
    }

    @Test
    void aCommittedRowAddsToTheTotal() {
        assertThat(cube.takesWrites()).isTrue();
        List<RolapWritebackColumn> columns = Star.of(cube).writebackTable().orElseThrow().getColumns();
        String measure = columns.stream().filter(c -> c instanceof RolapWritebackMeasure)
                .map(c -> ((RolapWritebackMeasure) c).getMeasure().getName()).findFirst().orElseThrow();
        double before = total(measure);

        Map<String, Map.Entry<DataTypeJdbc, Object>> row = new LinkedHashMap<>();
        for (RolapWritebackColumn writebackColumn : columns) {
            var column = writebackColumn.getColumn();
            Object value = switch (column.getType()) {
            case VARCHAR -> "x";
            default -> 1;
            };
            row.put(column.getName(), Map.entry(column.getType(), value));
        }
        cube.commit(List.of(row), "tester");

        assertThat(total(measure)).isEqualTo(before + 1);
    }
}
