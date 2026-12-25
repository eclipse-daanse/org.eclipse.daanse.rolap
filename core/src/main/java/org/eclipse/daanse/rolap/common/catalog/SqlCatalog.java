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
package org.eclipse.daanse.rolap.common.catalog;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.access.Role;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.eclipse.daanse.olap.util.ByteString;
import org.eclipse.daanse.rolap.common.aggmatcher.AggTableManager;
import org.eclipse.daanse.rolap.common.binding.StarCatalogBinding;
import org.eclipse.daanse.olap.api.query.component.Query;
import org.eclipse.daanse.olap.runtime.RuntimeHierarchy;

/**
 * A catalog in the SQL family, as the stars, the pool and the connections see it:
 * what the family keeps beside the element tree -- the star registry, the content identity, the internal
 * connection, the aggregate-table manager, the native registry -- and the tree itself behind {@link #catalog()}.
 *
 * <p>Two trees stand behind this seam while they run side by side: {@code RolapCatalog} is its own tree and its
 * own binding; {@code SqlCatalogBinding} binds the tree the common binder builds ({@code RuntimeCatalog}). The pool
 * holds either under the same key; a connection reads elements through {@link #catalog()} and the family through
 * the rest.
 */
public interface SqlCatalog extends StarCatalogBinding {

    /** The element tree: this one for a catalog that is its own tree, the bound one otherwise. */
    Catalog catalog();

    RolapCatalogKey getKey();

    String getName();

    List<? extends Cube> getCubes();

    Role getDefaultRole();

    Role lookupRole(String roleName);

    /** The names of the roles the catalog declares. */
    Set<String> roleNames();

    Connection getInternalConnection();

    /** The content identity the catalog was pooled by; {@link #checksum()} answers the same. */
    ByteString getChecksum();

    CatalogReader getCatalogReaderWithDefaultRole();

    /** The reader a connection reads this catalog through under its role. */
    CatalogReader reader(Context<?> context, Role role);

    boolean isCellCachingEnabled(String cubeName);

    AggTableManager getAggTableManager();

    Instant getCatalogLoadDate();

    /** The database schemas of the catalog as its description has them: the tables the aggregates are found among. */
    List<DatabaseSchemaDef> describedSchemas();

    void finalCleanUp();

    /**
     * Forgets the members of a hierarchy and of every hierarchy over the same shared one, with the rows read for
     * them: a member flush, so the next question reads the database again.
     */
    void forgetMembers(RuntimeHierarchy hierarchy);

    /**
     * When a query has ended: the loaders of the hierarchies its cube keeps no members of forget, and so do the rows
     * below them where no cube that uses the hierarchy keeps its members (CubeCachePolicies).
     */
    void forgetMembersNotKept(Query query);

    void finalCleanUpKeepingSegments();
}
