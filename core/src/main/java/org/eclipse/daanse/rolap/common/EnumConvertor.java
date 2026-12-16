/*
 * Copyright (c) 2025 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   SmartCity Jena, Stefan Bischof - initial
 *
 */
package org.eclipse.daanse.rolap.common;

import java.util.AbstractMap;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

import org.eclipse.daanse.sql.model.type.Datatype;
import org.eclipse.daanse.olap.api.DataTypeJdbc;

public class EnumConvertor {

    public static List<Map<String, Entry<Datatype, Object>>> convertSessionValues(
            List<Map<String, Entry<DataTypeJdbc, Object>>> sessionValues) {
        if (sessionValues != null) {
            return sessionValues.stream().map(e -> convertMap(e)).toList();
        }
        return List.of();
    }

    private static Map<String, Entry<Datatype, Object>> convertMap(Map<String, Entry<DataTypeJdbc, Object>> map) {
    	Map<String, Entry<Datatype, Object>> result = new LinkedHashMap<>();
    	for (Map.Entry<String, Entry<DataTypeJdbc, Object>> e :  map.entrySet()) {
    		result.put(e.getKey(), toEntry(e.getValue()));
    	}
        return result;
    }

    private static Entry<Datatype, Object> toEntry(Entry<DataTypeJdbc, Object> e) {
        // SimpleEntry — not Map.entry — because writeback session-value rows
        // legitimately carry null for "other" measure columns (typed-NULL bind
        // for measures the current writeback isn't targeting). Map.entry(...)
        // rejects null values via Objects.requireNonNull.
        return new AbstractMap.SimpleEntry<>(Datatype.fromValue(e.getKey().getValue()), e.getValue());
    }

    private static final Map<Datatype, DataTypeJdbc> DATATYPE_JDBC =
        new EnumMap<>(Datatype.class);
    static {
        for (Datatype type : Datatype.values()) {
            DATATYPE_JDBC.put(type, DataTypeJdbc.fromValue(type.getValue()));
        }
    }

    public static DataTypeJdbc toDataTypeJdbc(Datatype type) {
        return type != null ? DATATYPE_JDBC.get(type) : null;
    }
}
