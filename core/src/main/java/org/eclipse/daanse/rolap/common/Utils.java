/*
 * Copyright (c) 2022 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * History:
 *  This files came from the mondrian project. Some of the Flies
 *  (mostly the Tests) did not have License Header.
 *  But the Project is EPL Header. 2002-2022 Hitachi Vantara.
 *
 * Contributors:
 *   Hitachi Vantara.
 *   SmartCity Jena - initial  Java 8, Junit5
 */
package org.eclipse.daanse.rolap.common;

import java.util.List;
import java.util.Objects;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.rolap.mapping.model.database.source.InlineTableSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.SqlSelectSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;


public class Utils {

    private Utils() {
    }

    public static boolean equalsQuery(RelationalSource relation, RelationalSource q2) {
        if (relation instanceof TableSource t1 && q2 instanceof TableSource t2) {
            return t1.getTable() != null && t2.getTable() != null &&  t1.getTable().getName().equals(t2.getTable().getName()) &&
                Objects.equals(t1.getAlias(), t2.getAlias()) &&
                equalsSchema((Schema) t1.getTable().getNamespace(), (Schema) t2.getTable().getNamespace());
        }
        if (relation instanceof SqlSelectSource s1 && q2 instanceof SqlSelectSource s2) {
            if (!Objects.equals(s1.getAlias(), s2.getAlias())) {
                return false;
            }
            if (s1.getSql() == null || s2.getSql() == null ||
            	s1.getSql().getDialectStatements() == null || s2.getSql().getDialectStatements() == null ||
                s1.getSql().getDialectStatements().size() != s2.getSql().getDialectStatements().size()) {
                return false;
            }
            for (int i = 0; i < s1.getSql().getDialectStatements().size(); i++) {
                String statement1 = s1.getSql().getDialectStatements().get(i).getBody();
                String statement2 = s2.getSql().getDialectStatements().get(i).getBody();
                List<String> dialects1 = s1.getSql().getDialectStatements().get(i).getDialects();
                List<String> dialects2 = s2.getSql().getDialectStatements().get(i).getDialects();

                if (!Objects.equals(statement1, statement2)) {
                    return false;
                }
                if (dialects1 == null || dialects2 == null ||
                    dialects1.size() != dialects2.size()) {
                    return false;
                }
                for (int ii = 0; ii < dialects1.size(); ii++) {
                    if (!dialects1.get(ii).equals(dialects2.get(ii))) {
                        return false;
                    }
                }
            }
            return true;
        }
        if (relation instanceof InlineTableSource it1 && q2 instanceof InlineTableSource it2) {
            return it1.getAlias() != null && it1.getAlias().equals(it2.getAlias()); //old implementation
        }
        return false;
    }

	private static boolean equalsSchema(Schema schema1, Schema schema2) {
        if (schema1 == null && schema2 == null) {
            return true;
        }
        return schema1 != null && schema2 != null && Objects.equals(schema1.getName(), schema2.getName());
	}
}
