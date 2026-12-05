/*
 * Copyright (c) 2024 Contributors to the Eclipse Foundation.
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
package org.eclipse.daanse.rolap.common.util;

import static org.eclipse.daanse.rolap.common.util.JoinUtil.getLeftAlias;
import static org.eclipse.daanse.rolap.common.util.JoinUtil.getRightAlias;
import static org.eclipse.daanse.rolap.common.util.JoinUtil.left;
import static org.eclipse.daanse.rolap.common.util.JoinUtil.right;

import java.util.List;

import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.RolapMappingFactory;

import org.eclipse.daanse.rolap.mapping.model.database.aggregation.AggregationFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
public class PojoUtil {
	public static final String BAD_RELATION_TYPE = "bad relation type ";
	private PojoUtil() {
        // constructor
    }

//	public static SqlViewMapping getSql(SqlViewMapping s) {
//		if (s != null) {
//			return ((SqlViewMappingImpl.Builder) SqlViewMappingImpl.builder()
//					.withsSchema(getDatabaseSchema(s.getSchema()))
//					.withColumns(getColumns(s.getColumns()))
//					.withName(s.getName()))
//					.withSqlStatements(getSqlStatements(s.getDialectStatements()))
//					.build();
//		}
//		return null;
//	}


//    private static List<SqlStatementMappingImpl> getSqlStatements(List<? extends SqlStatementMapping> sqlStatements) {
//   		if (sqlStatements != null) {
//   			sqlStatements.stream().map(s -> getSqlStatement(s)).toList();
//   		}
//   		return List.of();
//	}

//    public static SqlStatementMappingImpl getSqlStatement(SqlStatementMapping s) {
//    	List<String> dialects = getDialects(s.getDialects());
//    	return SqlStatementMappingImpl.builder().withDialects(dialects).withSql(s.getBody()).build();
//    }

//	private static List<String> getDialects(List<String> dialects) {
//		if (dialects != null) {
//			dialects.stream().map(String::new).toList();
//		}
//		return List.of();
//	}






	public static List<? extends org.eclipse.daanse.rolap.mapping.model.database.source.TableQueryOptimizationHint> getOptimizationHints(
			List<? extends org.eclipse.daanse.rolap.mapping.model.database.source.TableQueryOptimizationHint> optimizationHints) {
		if (optimizationHints != null) {
			//return optimizationHints.stream().map(c -> TableQueryOptimizationHintMappingImpl.builder()
			//		.withValue(c.getValue())
			//		.withType(c.getType())
			//		.build()).toList();
			return optimizationHints;
		}
		return List.of();
	}





	private static org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema getDatabaseSchema(org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema schema) {
        if (schema != null) {
            return schema; //TODO remove
        }
        return null;
	}

	private static List<org.eclipse.daanse.cwm.model.cwm.resource.relational.Column> getColumns(List<? extends org.eclipse.daanse.cwm.model.cwm.resource.relational.Column> columns) {
		if (columns != null) {
            return columns.stream().map(c -> getColumn(c)).toList();
        }
        return List.of();
	}

	// TODO: migrate to util.Converter
	public static org.eclipse.daanse.cwm.model.cwm.resource.relational.Column getColumn(org.eclipse.daanse.cwm.model.cwm.resource.relational.Column column) {
        if (column != null) {
            /*
            String name = column.getName();
            ColumnType type = column.getType();
            Integer columnSize = (column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType _sst ? _sst.getCharacterMaximumLength() : null);
            Integer decimalDigits = (column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType _sst2 ? _sst2.getNumericScale() : null);
            Integer numPrecRadix = (column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType _sst3 ? _sst3.getNumericPrecisionRadix() : null);
            Integer charOctetLength = (column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType _sst4 ? _sst4.getCharacterOctetLength() : null);
            Boolean nullable = (column.getIsNullable() != null ? column.getIsNullable().getValue() == 1 : null);
            String description = column.getDescription();
            org.eclipse.daanse.cwm.model.cwm.resource.relational.Column c = PhysicalColumnMappingImpl.builder().withName(name).withDataType(type)
                    .withColumnSize(orZero(columnSize))
                    .withDecimalDigits(orZero(decimalDigits))
                    .withNumPrecRadix(orZero(numPrecRadix))
                    .withCharOctetLength(orZero(charOctetLength ))
                    .withNullable(nullable == null ? false : nullable)
                    .build();
            c.setDescription(description);
            return c; */
            return column;
        }
        return null;
	}
	private static int orZero(Integer val) {
        return val == null ? 0 : val;
    }

    // TODO: migrate to util.Converter
	public static org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet getPhysicalTable(org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet table) {
		if (table != null) {
            //String name = table.getName();
            //List<org.eclipse.daanse.cwm.model.cwm.resource.relational.Column> columns = getColumns(table.getFeature().stream().filter(org.eclipse.daanse.cwm.model.cwm.resource.relational.Column.class::isInstance).map(org.eclipse.daanse.cwm.model.cwm.resource.relational.Column.class::cast).toList());
            //org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema schema = getDatabaseSchema(table.getSchema());
            //String description = table.getDescription();
            //org.eclipse.daanse.cwm.model.cwm.resource.relational.Table t = ((PhysicalTableMappingImpl.Builder) PhysicalTableMappingImpl.builder()
            //        .withName(name).withColumns(columns).withsSchema(schema).withsDdescription(description)).build();
            //if (t.getColumns() != null) {
            //    t.getColumns().forEach(c -> ((org.eclipse.daanse.cwm.model.cwm.resource.relational.Column)c).setTable(table));
            //}
            //return t;
			return table;
        }
        return null;
	}
}
