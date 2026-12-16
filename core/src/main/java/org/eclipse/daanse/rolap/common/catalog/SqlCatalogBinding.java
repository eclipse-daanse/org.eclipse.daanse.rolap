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
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.olap.api.aggregator.Aggregator;
import org.eclipse.daanse.olap.api.cache.CacheControl;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.DataTypeJdbc;
import org.eclipse.daanse.olap.api.access.Role;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.db.DatabaseColumn;
import org.eclipse.daanse.olap.api.element.db.DatabaseSchema;
import org.eclipse.daanse.olap.api.element.db.DatabaseTable;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.api.formatter.CellFormatter;
import org.eclipse.daanse.olap.api.formatter.MemberFormatter;
import org.eclipse.daanse.olap.api.formatter.MemberPropertyFormatter;
import org.eclipse.daanse.olap.api.relational.RelationalContext;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.olap.element.db.DatabaseColumnImpl;
import org.eclipse.daanse.olap.element.db.DatabaseSchemaImpl;
import org.eclipse.daanse.olap.element.db.DatabaseTableImpl;
import org.eclipse.daanse.olap.findings.FindingException;
import org.eclipse.daanse.olap.format.FormatterCreateContext;
import org.eclipse.daanse.olap.format.FormatterFactory;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.relational.ColumnDef;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.provider.api.spi.QueryContext;
import org.eclipse.daanse.olap.runtime.RuntimeCatalog;
import org.eclipse.daanse.olap.runtime.RuntimeCube;
import org.eclipse.daanse.olap.runtime.RuntimeBinder;
import org.eclipse.daanse.olap.util.ByteString;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.eclipse.daanse.rolap.common.aggmatcher.AggTableManager;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.binding.WritebackSupport;
import org.eclipse.daanse.rolap.common.connection.InternalRolapConnection;
import org.eclipse.daanse.rolap.common.nativize.RolapNativeRegistry;
import org.eclipse.daanse.rolap.common.source.StarMemberSource;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.star.RolapStarRegistry;
import org.eclipse.daanse.rolap.connector.mapping.MappingConnector;
import org.eclipse.daanse.rolap.connector.mapping.RelationalHalf;
import org.eclipse.daanse.sql.dialect.api.Dialect;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The SQL family's catalog over the tree the common binder builds: the element tree is
 * a {@link RuntimeCatalog} bound from the description the mapping connector makes; this binding keeps what
 * {@code RolapCatalog} keeps beside its elements -- the star registry, the content identity, the internal
 * connection, the aggregate-table manager, the native registry -- and the family's bindings of every element in
 * their {@code family()}. The members come through {@link StarMemberSource}; the stars the {@link StarBinder}
 * builds from the relational half.
 *
 * <p>The pool builds this instead of a {@code RolapCatalog} when the switch {@code daanse.rolap.tree} says
 * {@code provider} ({@link RolapCatalogCache}); a test builds it directly to compare both trees.
 */
public final class SqlCatalogBinding implements SqlCatalog {

    private static final Logger LOGGER = LoggerFactory.getLogger(SqlCatalogBinding.class);

    private final RolapCatalogKey key;
    private final RolapContext context;
    /** The description the tree was bound from, with the identities of the mapping's relations and columns. */
    private final Translation translation;
    private final org.eclipse.daanse.rolap.mapping.model.catalog.Catalog mapping;
    private final RuntimeCatalog catalog;
    private final RolapStarRegistry starRegistry;
    private final ByteString checksum;
    private final Connection internalConnection;
    private final AggTableManager aggTableManager;
    private final RolapNativeRegistry nativeRegistry;
    private final Instant loadDate;
    private final StarMemberSource memberSource;
    private StarBinder starBinder;
    private final AtomicBoolean finalCleanUpDone = new AtomicBoolean();

    /**
     * The catalog of a context, bound and its stars built; what the pool makes under its key. The context serves a
     * mapping, which the mapping connector translates here, or a description.
     */
    public static SqlCatalogBinding bind(RolapContext context, ConnectionProps connectionProps, RolapCatalogKey key) {
        return new SqlCatalogBinding(context, connectionProps, key);
    }

    private SqlCatalogBinding(RolapContext context, ConnectionProps connectionProps, RolapCatalogKey key) {
        this.key = key;
        this.context = context;
        this.mapping = context.getCatalogMapping();
        // a description the model refuses is the engine's runtime error, as ROLAP raises a bad catalog (the findings
        // depend on nothing, so they know no engine exception)
        try {
            if (mapping != null) {
                MappingConnector connector = new MappingConnector(mapping);
                CatalogDef described = connector.catalog();
                this.translation = new Translation(described, connector.relational());
            } else {
                // a description written without a mapping: there is no mapping relation to translate
                this.translation = new Translation(context.getCatalogDescriptionSupplier().orElseThrow().get(), null);
            }
        } catch (FindingException e) {
            throw new OlapRuntimeException(e.getMessage(), e);
        }
        this.checksum = new ByteString(HexFormat.of().parseHex(key.catalogContentKey().contentFingerprint()));
        this.starRegistry = new RolapStarRegistry(this, context);
        // the members are read over SQL by the family's source; the loader asks it once the tree stands
        StarMemberSource source = new StarMemberSource(context, this::catalog);
        this.memberSource = source;
        // the tree's measures aggregate with the family's aggregators, the ones that render SQL, as the star does
        RuntimeBinder binder = new RuntimeBinder(translation.catalog(), source, () -> QueryContext.UNBOUNDED) {
            @Override
            protected Aggregator aggregator(
                    AggregatorDef def) {
                return SqlAggregators.standard(def).orElseGet(() -> super.aggregator(def));
            }

            // a formatter named by its class is loaded as ROLAP loads it (FormatterFactory), with its message when
            // the class does not load (SchemaTest#testPropertyFormatter)
            @Override
            protected CellFormatter cellFormatterNamed(String className,
                    String measureName) {
                return FormatterFactory.instance().createCellFormatter(
                        new FormatterCreateContext.Builder(measureName)
                                .formatterDef(className).build());
            }

            @Override
            protected MemberFormatter memberFormatterNamed(String className,
                    String levelName) {
                return FormatterFactory.instance().createRolapMemberFormatter(
                        new FormatterCreateContext.Builder(levelName)
                                .formatterDef(className).build());
            }

            @Override
            protected MemberPropertyFormatter propertyFormatterNamed(
                    String className, String propertyName) {
                return FormatterFactory.instance().createPropertyFormatter(
                        new FormatterCreateContext.Builder(propertyName)
                                .formatterDef(className).build());
            }

            @Override
            protected void compileCubes(RuntimeCatalog bound, Connection c) {
                // cube by cube, so one cube whose formulas do not resolve under this tree yet (a virtual cube's
                // imported formula naming a base cube's calculated member the description does not carry along)
                // leaves the others bound
                for (Cube cube : bound.getCubes()) {
                    compileCube((RuntimeCube) cube, cubeDef(cube.getName()), c);
                }
            }
        };
        this.catalog = binder.bind();
        catalog.family(this);
        catalog.context(context);
        catalog.readers((c, role, ctx, cube) -> new SqlCatalogReader(this, c, role, ctx, cube));
        // the catalog's own connection reads with the root role, whatever the default role grants
        this.internalConnection = new InternalRolapConnection(context, this, connectionProps, catalog.rootRole());
        context.removeConnection(internalConnection);
        context.removeStatement(internalConnection.getInternalStatement());
        catalog.internalConnection(internalConnection);
        this.aggTableManager = new AggTableManager(catalog, context, this::describedSchemas);
        this.nativeRegistry = new RolapNativeRegistry(context.getConfig(),
                context.getConfig().nativeTupleCacheMaxTuples());
        // the database under the catalog, for DBSCHEMA: from the description's schemas (point 9); before the
        // roles are bound, whose database grants name these schemas (RoleBinder)
        List<DatabaseSchema> databaseSchemas = databaseSchemas(
                translation.catalog().schemas());
        catalog.databaseSchemas(() -> databaseSchemas);
        this.starBinder = new StarBinder(this, catalog);
        starBinder.bind();
        binder.compile(catalog, internalConnection);
        // a grant naming a missing member passes over it as the load switch says (OlapProvider, RolapCatalog)
        binder.bindRoles(catalog, context.getConfig().ignoreInvalidMembers());
        // from now on a name is read under the query's switch, not the load's (RuntimeCube.isLoadInProgress)
        for (Cube cube : catalog.getCubes()) {
            if (cube instanceof RuntimeCube own) {
                own.loaded();
            }
        }
        aggTableManager.initialize(connectionProps, context.getConfig().useAggregates());
        this.loadDate = Instant.now();
        LOGGER.debug("bound catalog {} over the binder's tree: {} cubes, {} stars", catalog.getName(),
                catalog.getCubes().size(), starRegistry.getStars().size());
    }

    /**
     * The database schemas a client reads through DBSCHEMA, as RolapCatalog lists them from the mapping: per schema its
     * tables, per table its columns with the type the database declares, size, scale and whether NULL is allowed.
     */
    private static List<DatabaseSchema> databaseSchemas(
            List<DatabaseSchemaDef> described) {
        List<DatabaseSchema> schemas = new ArrayList<>();
        for (var schemaDef : described) {
            var schema = new DatabaseSchemaImpl();
            schema.setName(schemaDef.name());
            List<DatabaseTable> tables = new ArrayList<>();
            for (var tableDef : schemaDef.tables()) {
                var table = new DatabaseTableImpl();
                table.setName(tableDef.name());
                List<DatabaseColumn> columns = new ArrayList<>();
                for (var columnDef : tableDef.columns()) {
                    var column = new DatabaseColumnImpl();
                    column.setName(columnDef.name());
                    column.setType(columnDef.sqlType().map(DataTypeJdbc::fromValue)
                            .orElse(null));
                    column.setColumnSize(columnDef.size().orElse(null));
                    column.setDecimalDigits(columnDef.scale().orElse(null));
                    column.setNullable(columnDef.nullable());
                    columns.add(column);
                }
                table.setDbColumns(columns);
                tables.add(table);
            }
            schema.setDbTables(tables);
            schemas.add(schema);
        }
        return List.copyOf(schemas);
    }

    /**
     * What a cube binding needs to keep written values: the star rebound over the writeback view (through the binder
     * that built it, which keeps the shared levels and expressions of the catalog), the internal connection, the
     * native registry, the dialect.
     */
    WritebackSupport writebackSupport() {
        SqlCatalogBinding self = this;
        return new WritebackSupport() {
            @Override
            public Runnable rebindOver(Cube cube,
                    RelationalSource fact) {
                return self.starBinder.rebindOver((RuntimeCube) cube, fact);
            }

            @Override
            public Connection internalConnection() {
                return self.internalConnection;
            }

            @Override
            public void flushNativeSetCaches() {
                self.nativeRegistry.flushNativeSetCaches();
            }

            @Override
            public Dialect dialect() {
                return RelationalContext.of(self.context).getDialect();
            }
        };
    }

    /** The family's member source, which also reads the children a context constraint lets through. */
    public StarMemberSource memberSource() {
        return memberSource;
    }

    public Translation translation() {
        return translation;
    }

    /**
     * A catalog description and the relational half its connector met, which share their objects; {@code null} for a
     * description written without a mapping.
     */
    public record Translation(CatalogDef catalog,
            RelationalHalf relational) {
    }

    @Override
    public Catalog catalog() {
        return catalog;
    }

    @Override
    public RolapCatalogKey getKey() {
        return key;
    }

    @Override
    public String getName() {
        return catalog.getName();
    }

    @Override
    public List<? extends Cube> getCubes() {
        return catalog.getCubes();
    }

    @Override
    public Role getDefaultRole() {
        return catalog.getDefaultRole();
    }

    @Override
    public Role lookupRole(String roleName) {
        return catalog.lookupRole(roleName);
    }

    @Override
    public Set<String> roleNames() {
        return Set.copyOf(catalog.roleNames());
    }

    @Override
    public Connection getInternalConnection() {
        return internalConnection;
    }

    @Override
    public ByteString getChecksum() {
        return checksum;
    }

    @Override
    public ByteString checksum() {
        return checksum;
    }

    @Override
    public CatalogReader getCatalogReaderWithDefaultRole() {
        return catalog.getCatalogReaderWithDefaultRole();
    }

    @Override
    public CatalogReader reader(Context<?> context, Role role) {
        return new SqlCatalogReader(this, catalog, role, context, null);
    }

    @Override
    public boolean isCellCachingEnabled(String cubeName) {
        return catalog.lookupCube(cubeName).map(cube -> Star.of(cube).cachePolicy().cells()).orElse(true);
    }

    @Override
    public AggTableManager getAggTableManager() {
        return aggTableManager;
    }

    @Override
    public Instant getCatalogLoadDate() {
        return loadDate;
    }

    @Override
    public RelationalSource describe(
            org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource relation) {
        if (relation == null) {
            return null;
        }
        synchronized (relational()) {
            return relational().source(relation);
        }
    }

    @Override
    public ColumnDef describeColumn(
            Column column) {
        synchronized (relational()) {
            return relational().column(column);
        }
    }

    /** The relational half the mapping connector met; a catalog described without a mapping has none to translate. */
    private RelationalHalf relational() {
        if (translation.relational() == null) {
            throw new IllegalStateException("the catalog " + catalog.getName() + " is described without a mapping");
        }
        return translation.relational();
    }

    @Override
    public List<DatabaseSchemaDef> describedSchemas() {
        return translation.catalog().schemas();
    }

    @Override
    public RolapStarRegistry starRegistry() {
        return starRegistry;
    }

    @Override
    public List<? extends Cube> cubesWithStar(RolapStar star) {
        List<Cube> list = new ArrayList<>();
        for (Cube cube : catalog.getCubes()) {
            if (Star.of(cube).star() == star) {
                list.add(cube);
            }
        }
        return list;
    }

    @Override
    public RolapNativeRegistry nativeRegistry() {
        return nativeRegistry;
    }

    @Override
    public void finalCleanUp() {
        if (!finalCleanUpDone.compareAndSet(false, true)) {
            return;
        }
        flushSegments();
        releaseInstanceResources();
    }

    @Override
    public void finalCleanUpKeepingSegments() {
        if (!finalCleanUpDone.compareAndSet(false, true)) {
            return;
        }
        releaseInstanceResources();
    }

    private void flushSegments() {
        final CacheControl cc;
        try {
            cc = internalConnection.getCacheControl(null);
        } catch (OlapRuntimeException e) {
            if (!AbstractBasicContext.SERVER_ALREADY_SHUTDOWN.equals(e.getMessage())) {
                throw e;
            }
            // the context stops serving before it tears its catalog pool down (RolapCatalog.flushSegments)
            LOGGER.debug("context already shut down; leaving the segments of catalog '{}' alone", getName());
            return;
        }
        for (Cube cube : catalog.getCubes()) {
            cc.flush(cc.createMeasuresRegion(cube));
        }
    }

    private void releaseInstanceResources() {
        nativeRegistry.flushNativeSetCaches();
        for (RolapStar star : starRegistry.getStars()) {
            star.getStatisticsCache().clear();
        }
        internalConnection.close();
    }

    @Override
    public String toString() {
        return "SqlCatalogBinding(" + getName() + ", " + key + ")";
    }
}
