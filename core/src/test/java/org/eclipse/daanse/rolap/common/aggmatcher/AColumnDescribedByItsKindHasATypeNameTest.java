/*********************************************************************
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 **********************************************************************/
package org.eclipse.daanse.rolap.common.aggmatcher;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.junit.jupiter.api.Test;

/**
 * A description may name the SQL type of a column or its kind alone. The scripts for aggregate tables print a type
 * name either way: the one named, or the standard one of the kind.
 */
class AColumnDescribedByItsKindHasATypeNameTest {

    private static final DatabaseSchemaDef SCHEMA = DatabaseSchemaDef.build(null, s -> s
            .table("tide", t -> t.column("harbour", ValueKind.STRING).column("height", ValueKind.NUMERIC)
                    .column("ebb", ValueKind.INTEGER, null, null, true, "SMALLINT")));

    private static String typeName(String column) {
        return new JdbcSchema(SCHEMA).getTable("tide").getColumn(column).getTypeName();
    }

    @Test
    void theStandardTypeOfTheKind() {
        assertThat(typeName("harbour")).as("a text").isEqualTo("VARCHAR");
        assertThat(typeName("height")).as("a number").isEqualTo("NUMERIC");
    }

    @Test
    void theTypeTheColumnNames() {
        assertThat(typeName("ebb")).as("the type the description names").isEqualTo("SMALLINT");
    }
}
