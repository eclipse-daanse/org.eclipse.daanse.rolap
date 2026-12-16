/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.daanse.rolap.testkit.core;

import java.net.URL;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Map;
import java.util.Locale;

import org.eclipse.daanse.cwm.testkit.api.DataSupplier;
import org.eclipse.daanse.cwm.testkit.api.DatabaseSupplier;
import org.eclipse.daanse.cwm.testkit.data.DataLayer;
import org.eclipse.daanse.cwm.testkit.database.DatabaseLayer;
import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.cube.measure.multiple.MeasureMultipleTestInstance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Diagnostic: dumps the H2 catalog after loading
 * tutorial.cube.measure.multiple's Fact.csv via the CWM-driven DataLayer.
 */
class MeasureMultipleIsolatedTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    @Test
    void inspectMeasureMultipleCsvLoad() throws Exception {
        ActiveDatabase db = DATABASES.activate("MeasureMultipleIsolatedTest");

        MeasureMultipleTestInstance instance = new MeasureMultipleTestInstance();
        DatabaseSupplier dbSupplier = instance.databaseSupplier();
        DataSupplier dataSupplier = new DataSupplier() {
            @Override
            public Map<String, URL> csvResources() {
                return instance.csvResources();
            }
        };

        DatabaseLayer.apply(db.dataSource(), db.dialect(), dbSupplier.schema());
        DataLayer.apply(db.dataSource(), db.dialect(), dbSupplier.schema(), dataSupplier);

        System.out.println("=== catalog after measure.multiple load ===");
        try (Connection c = db.dataSource().getConnection()) {
            // the catalog through JDBC metadata: INFORMATION_SCHEMA and its PUBLIC schema are H2's
            DatabaseMetaData meta = c.getMetaData();
            try (ResultSet rs = meta.getTables(null, null, "%", new String[] { "TABLE" })) {
                while (rs.next()) {
                    System.out.println("  table: " + rs.getString("TABLE_SCHEM") + "." + rs.getString("TABLE_NAME"));
                }
            }
            try (ResultSet rs = meta.getColumns(null, null, "%", "%")) {
                while (rs.next()) {
                    if (rs.getString("TABLE_NAME").toUpperCase(Locale.ROOT).contains("FACT")) {
                        System.out.printf("  column: %s.%s (%s)%n", rs.getString("TABLE_NAME"),
                                rs.getString("COLUMN_NAME"), rs.getString("TYPE_NAME"));
                    }
                }
            }
            // no AS before a table alias: Oracle refuses it
            String sql = "select sum(\"Fact\".\"VALUE1\") as \"m0\" from \"Fact\" \"Fact\"";
            System.out.println("Probe SQL: " + sql);
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(FixtureSql.quoted(s, sql))) {
                if (rs.next()) {
                    System.out.println("  result: " + rs.getObject(1));
                }
            } catch (Exception ex) {
                System.out.println("  threw: " + ex.getClass().getSimpleName() + " — " + ex.getMessage());
            }
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("select sum(VALUE1) from Fact")) {
                if (rs.next()) {
                    System.out.println("  unquoted result: " + rs.getObject(1));
                }
            } catch (Exception ex) {
                System.out.println("  unquoted threw: " + ex.getClass().getSimpleName() + " — " + ex.getMessage());
            }
        }
    }
}
