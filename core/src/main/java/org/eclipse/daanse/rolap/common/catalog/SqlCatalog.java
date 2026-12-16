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

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.access.Role;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.metadata.relational.ColumnDef;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.util.ByteString;
import org.eclipse.daanse.rolap.common.aggmatcher.AggTableManager;
import org.eclipse.daanse.rolap.common.binding.StarCatalogBinding;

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

    /**
     * The description of a mapping relation: what a catalog built from the mapping answers while the star is
     * still built from its element tree; the catalog built from the description has nothing to translate and refuses.
     */
    RelationalSource describe(
            org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource relation);

    /** The description of a mapping column, as {@link #describe}. */
    ColumnDef describeColumn(
            Column column);

    /** The database schemas of the catalog as its description has them: the tables the aggregates are found among. */
    List<DatabaseSchemaDef> describedSchemas();

    void finalCleanUp();

    void finalCleanUpKeepingSegments();
}
