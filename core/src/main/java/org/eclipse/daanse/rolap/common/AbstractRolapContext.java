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

import java.util.List;

import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.query.StatementLanguage;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.eclipse.daanse.rolap.sql.language.SqlStatementLanguage;

public abstract class AbstractRolapContext extends AbstractBasicContext<Connection> implements RolapContext {

    private final StatementLanguage sql = new SqlStatementLanguage(this);

    /** SQL, where the context has a guard for it. */
    @Override
    public List<StatementLanguage> getStatementLanguages() {
        return getSqlGuardFactory().isPresent() ? List.of(sql) : List.of();
    }
}
