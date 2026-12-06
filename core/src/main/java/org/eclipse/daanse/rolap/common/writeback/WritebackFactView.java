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
package org.eclipse.daanse.rolap.common.writeback;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.sql.dialect.api.Dialect;
import org.eclipse.daanse.sql.model.type.Datatype;
import org.eclipse.daanse.sql.statement.api.Expressions;
import org.eclipse.daanse.sql.statement.api.From;
import org.eclipse.daanse.sql.statement.api.SelectStatementBuilder;
import org.eclipse.daanse.sql.statement.api.model.ColumnAlias;
import org.eclipse.daanse.sql.statement.api.model.SetOperation;
import org.eclipse.daanse.sql.statement.api.model.Statement;
import org.eclipse.daanse.sql.statement.api.model.TableAlias;

/**
 * The fact a cube with a writeback table reads while a write is in effect: the fact table's writeback columns, union
 * all the writeback table, union all one literal row per value of the session (the legacy {@code generateUnionAllSql}
 * shape). Both trees build it here: the ROLAP cube as the body of its rewritten fact, the SQL family's cube binding as
 * the source it rebinds the star to.
 */
public final class WritebackFactView {

    private WritebackFactView() {
    }

    /**
     * One {@code select <writeback columns> from <table>} arm -- schema-qualified when the table carries one;
     * the alias stays the bare table name. Every column keeps its own name: the cube reads the view by the
     * names of its columns ({@code "FACT"."VAL"}), and an arm whose columns the renderer named
     * {@code c0, c1, ...} would answer nothing to them.
     */
    public static Statement columnsArm(RolapWritebackTable writebackTable, String schema, String table) {
        SelectStatementBuilder q = SelectStatementBuilder.create();
        for (RolapWritebackColumn c : writebackTable.getColumns()) {
            String name = c.getColumn().getName();
            q.project(Expressions.column(name), null, ColumnAlias.of(name));
        }
        q.from(From.table(From.tableRef(schema, table), TableAlias.of(table)));
        return q.build();
    }

    /** The writeback-table arm plus one FROM-less literal SELECT per session-value row, dialect-free. */
    public static List<Statement> unionArms(RolapWritebackTable writebackTable,
            List<Map<String, Map.Entry<Datatype, Object>>> sessionValues) {
        List<Statement> arms = new ArrayList<>();
        arms.add(columnsArm(writebackTable, writebackTable.getSchema(), writebackTable.getName()));
        if (sessionValues != null) {
            for (Map<String, Map.Entry<Datatype, Object>> row : sessionValues) {
                SelectStatementBuilder q = SelectStatementBuilder.create();
                for (Map.Entry<String, Map.Entry<Datatype, Object>> en : row.entrySet()) {
                    q.project(Expressions.literal(en.getValue().getValue(), en.getValue().getKey()), null,
                            ColumnAlias.of(en.getKey()));
                }
                arms.add(q.build());
            }
        }
        return arms;
    }

    /** The whole view over a fact table: its columns arm, union all {@link #unionArms}, rendered for the dialect. */
    public static String over(RolapWritebackTable writebackTable, String factSchema, String factTable,
            List<Map<String, Map.Entry<Datatype, Object>>> sessionValues, Dialect dialect) {
        List<Statement> arms = new ArrayList<>();
        arms.add(columnsArm(writebackTable, factSchema, factTable));
        arms.addAll(unionArms(writebackTable, sessionValues));
        return org.eclipse.daanse.rolap.common.SqlRender.render(SetOperation.unionAll(arms), dialect).sql();
    }

    /** The rendered {@code " union all ..."} tail appended to an existing view-fact body. */
    public static String unionTail(Dialect dialect, RolapWritebackTable writebackTable,
            List<Map<String, Map.Entry<Datatype, Object>>> sessionValues) {
        List<Statement> arms = unionArms(writebackTable, sessionValues);
        String rendered = arms.size() == 1 ? org.eclipse.daanse.rolap.common.SqlRender.render(arms.get(0), dialect).sql()
                : org.eclipse.daanse.rolap.common.SqlRender.render(SetOperation.unionAll(arms), dialect).sql();
        return " union all " + rendered;
    }
}
