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
package org.eclipse.daanse.rolap.common.binding;

import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.sql.dialect.api.Dialect;

/**
 * What a cube binding of the bound tree needs from its catalog to keep written values: the catalog rebinds
 * the cube's star over another fact source -- the writeback view -- as ROLAP's cube re-registers its dimensions and
 * measures over its rewritten fact, and it holds the connection a commit writes through.
 */
public interface WritebackSupport {

    /** Binds the cube over {@code fact}; the returned action puts the bindings it had back. */
    Runnable rebindOver(Cube cube, RelationalSource fact);

    /** The catalog's internal connection, which a commit writes and flushes through. */
    Connection internalConnection();

    /** Drops the native tuple lists computed while a session's own rows were in the facts. */
    void flushNativeSetCaches();

    /** The dialect the writeback view is rendered for. */
    Dialect dialect();
}
