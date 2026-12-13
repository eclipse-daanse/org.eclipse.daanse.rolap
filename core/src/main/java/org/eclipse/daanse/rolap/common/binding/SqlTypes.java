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
package org.eclipse.daanse.rolap.common.binding;

import java.sql.Types;

import org.eclipse.daanse.olap.api.element.Property;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.ColumnDef;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;
import org.eclipse.daanse.sql.model.type.Datatype;

/**
 * The SQL family's types for what the description declares: the rules {@code RolapLevel} and
 * {@code RolapBaseCubeMeasure} apply to the mapping, applied to the description.
 */
public final class SqlTypes {

    private SqlTypes() {
    }

    /** The SQL type of a declared kind: the mapping's columnType, as RolapLevel.getType reads it. */
    public static Datatype ofKind(ValueKind kind) {
        return switch (kind) {
        case STRING -> Datatype.VARCHAR;
        case INTEGER -> Datatype.INTEGER;
        case NUMERIC -> Datatype.NUMERIC;
        case BOOLEAN -> Datatype.BOOLEAN;
        case DATE -> Datatype.DATE;
        case TIME -> Datatype.TIME;
        case TIMESTAMP -> Datatype.TIMESTAMP;
        };
    }

    /**
     * The SQL type of a JDBC type code (RolapLevel.jdbcTypeToDatatype): names vary between SQL-99 and a database,
     * the code is stable.
     */
    public static Datatype ofJdbc(int jdbcType) {
        return switch (jdbcType) {
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR,
                 Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR,
                 Types.CLOB, Types.NCLOB -> Datatype.VARCHAR;
            case Types.TINYINT, Types.SMALLINT -> Datatype.SMALLINT;
            case Types.INTEGER -> Datatype.INTEGER;
            case Types.BIGINT -> Datatype.BIGINT;
            case Types.NUMERIC -> Datatype.NUMERIC;
            case Types.DECIMAL -> Datatype.DECIMAL;
            case Types.FLOAT -> Datatype.FLOAT;
            case Types.REAL -> Datatype.REAL;
            case Types.DOUBLE -> Datatype.DOUBLE;
            case Types.BOOLEAN, Types.BIT -> Datatype.BOOLEAN;
            case Types.DATE -> Datatype.DATE;
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> Datatype.TIME;
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> Datatype.TIMESTAMP;
            default -> Datatype.NUMERIC;
        };
    }

    /** The type the database reports for a column, where the description says; {@code null} otherwise. */
    public static Datatype physical(ColumnDef column) {
        return column instanceof PhysicalColumnDef physical && physical.jdbcType().isPresent()
                ? ofJdbc(physical.jdbcType().get()) : null;
    }

    /**
     * The type of a level's key (RolapLevel.getType): the kind the catalog declares, else the key column's own type --
     * as the database reported it, else as the description gives it --, else text, as Mondrian's String level type.
     */
    public static Datatype keyDatatype(ValueKind declared, ColumnDef key) {
        if (declared != null) {
            return ofKind(declared);
        }
        Datatype physical = physical(key);
        if (physical != null) {
            return physical;
        }
        // a catalog built in code types its columns itself and no database reported a JDBC type: a text key read as
        // numeric was compared unquoted (store_country = USA), SQL the database refused
        if (key instanceof PhysicalColumnDef described && described.type() != null) {
            return ofKind(described.type());
        }
        // a key column of no type holds string keys: read as numeric, a key such as G100 went into the member SQL
        // unquoted and the database took it for a column
        return Datatype.VARCHAR;
    }

    /** The type of a member property, as RolapLevel.convertPropertyTypeNameToCode reads the mapping's. */
    public static Property.Datatype propertyType(ValueKind kind) {
        if (kind == null) {
            return Property.Datatype.TYPE_STRING;
        }
        return switch (kind) {
        case STRING -> Property.Datatype.TYPE_STRING;
        case NUMERIC -> Property.Datatype.TYPE_NUMERIC;
        case INTEGER -> Property.Datatype.TYPE_INTEGER;
        case BOOLEAN -> Property.Datatype.TYPE_BOOLEAN;
        case DATE -> Property.Datatype.TYPE_DATE;
        case TIME -> Property.Datatype.TYPE_TIME;
        case TIMESTAMP -> Property.Datatype.TYPE_TIMESTAMP;
        };
    }
}
