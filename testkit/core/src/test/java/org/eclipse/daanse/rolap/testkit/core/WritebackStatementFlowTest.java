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
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.testkit.core;

import org.eclipse.daanse.rolap.common.binding.Star;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.cwm.testkit.database.DatabaseLayer;
import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.olap.api.Command;
import org.eclipse.daanse.olap.api.DataTypeJdbc;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.query.component.QueryComponent;
import org.eclipse.daanse.olap.api.query.component.TransactionCommand;
import org.eclipse.daanse.olap.api.query.component.Update;
import org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.writeback.table.CatalogSupplier;
import org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.writeback.table.TableDatabaseSupplier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The statements a writeback conversation is made of, against a catalog that
 * actually declares a writeback table.
 * <p>
 * Every client that writes back - Excel, ADOMD, Flexmonster - sends the same
 * four: {@code BEGIN TRANSACTION}, one or more {@code UPDATE CUBE}, and
 * {@code COMMIT} or {@code ROLLBACK}, each as the text of an XMLA
 * {@code Statement}. They have to survive the whole way from the parser to a
 * {@link QueryComponent} the connector can act on, because the transaction is
 * what opens the scenario the updates accumulate into: without it the very
 * first request of a writeback fails and nothing else is ever reached.
 */
class WritebackStatementFlowTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    private static Connection connection;
    private static Cube cube;

    @BeforeAll
    static void openCatalog() throws Exception {
        ActiveDatabase db = DATABASES.activate("WritebackStatementFlow");
        TableDatabaseSupplier database = new TableDatabaseSupplier();
        DatabaseLayer.apply(db.dataSource(), db.dialect(), database.schema());

        TestContext context = new TestContext(db.dataSource(), db.dialect(), new CatalogSupplier());
        connection = context.getConnectionWithDefaultRole();
        cube = connection.getCatalog().lookupCube("C").orElseThrow();
    }

    @Test
    void beginBecomesATransactionCommand() {
        QueryComponent component = connection.parseStatement("BEGIN TRANSACTION");

        assertThat(component).isInstanceOf(TransactionCommand.class);
        assertThat(((TransactionCommand) component).getCommand()).isEqualTo(Command.BEGIN);
    }

    @Test
    void commitAndRollbackDoToo() {
        assertThat(((TransactionCommand) connection.parseStatement("COMMIT TRANSACTION")).getCommand())
                .isEqualTo(Command.COMMIT);
        assertThat(((TransactionCommand) connection.parseStatement("ROLLBACK TRANSACTION")).getCommand())
                .isEqualTo(Command.ROLLBACK);
    }

    @Test
    void updateCubeBecomesAnUpdate() {
        QueryComponent component = connection
                .parseStatement("UPDATE CUBE [C] SET ([Measures].[Measure1]) = 42 USE_EQUAL_ALLOCATION");

        assertThat(component).isInstanceOf(Update.class);
        assertThat(((Update) component).getCubeName()).isEqualTo("C");
        assertThat(((Update) component).getUpdateClauses()).hasSize(1);
    }

    /**
     * The {@code BY} weight is optional, and the statement every real client sends
     * leaves it out. Taking it unconditionally made the ordinary form fail to
     * convert after it had parsed - which is the form in every recorded writeback.
     */
    @Test
    void theAllocationWeightIsOptionalAndReadWhenGiven() {
        Update without = (Update) connection
                .parseStatement("UPDATE CUBE [C] SET ([Measures].[Measure1]) = 42 USE_EQUAL_ALLOCATION");
        assertThat(without.getUpdateClauses().get(0).getWeight()).isNull();

        Update with = (Update) connection.parseStatement(
                "UPDATE CUBE [C] SET ([Measures].[Measure1]) = 42 USE_WEIGHTED_ALLOCATION BY [Measures].[Measure2]");
        assertThat(with.getUpdateClauses().get(0).getWeight()).isNotNull();
    }

    /** The column a client reads before it offers writeback at all. */
    @Test
    void theCubeSaysItCanBeWrittenTo() {
        assertThat(cube.isWriteEnabled()).isTrue();
    }

    /**
     * The bracket every query of this cube runs in: the fact is rewritten to carry
     * the writeback table and the session's rows, and is the same object again
     * afterwards. A cube left rewritten would answer the next session with values
     * it never wrote.
     */
    @Test
    void pendingRowsAreBracketedAndTheFactComesBack() {
        // the star the cube reads its cells from: the ROLAP cube's star over its rewritten fact, the bound tree's star
        // rebound over the writeback view; either way another one inside, the same one again afterwards
        Object before = Star.of(cube).star();

        Object during = cube.withPendingRows(List.of(), () -> Star.of(cube).star());

        assertThat(during).isNotSameAs(before);
        assertThat(Star.of(cube).star()).isSameAs(before);
    }

    /**
     * Native tuple lists computed while the fact unions in a session's
     * UNCOMMITTED literal rows are session-private: the cube raises its
     * veto flag for the whole bracket (RolapNativeSet refuses the put)
     * and drops it at exit. Committed-only brackets (no literals) carry
     * shared state and are not vetoed.
     */
    @Test
    void sessionLiteralRowsRaiseTheNativeCacheVetoForTheBracket() {
        var rolapCube = Star.of(cube);
        var row = new LinkedHashMap<String,
                Map.Entry<DataTypeJdbc, Object>>();
        for (var writebackColumn : rolapCube.writebackTable().orElseThrow().getColumns()) {
            var column = writebackColumn.getColumn();
            Object value = switch (column.getType()) {
                case VARCHAR -> "x";
                default -> 1;
            };
            row.put(column.getName(), Map.entry(column.getType(), value));
        }
        boolean[] activeDuring = new boolean[1];

        cube.withPendingRows(List.of(row), () -> {
            activeDuring[0] = rolapCube.sessionRowsActive();
            return null;
        });

        assertThat(activeDuring[0]).as("veto flag inside the bracket").isTrue();
        assertThat(rolapCube.sessionRowsActive()).as("dropped at bracket exit").isFalse();

        cube.withPendingRows(List.of(), () -> {
            activeDuring[0] = rolapCube.sessionRowsActive();
            return null;
        });
        assertThat(activeDuring[0]).as("committed-only bracket is shared state").isFalse();
    }
}
