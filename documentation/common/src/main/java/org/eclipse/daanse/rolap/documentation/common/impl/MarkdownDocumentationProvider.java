/*
 * Copyright (c) 2022 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   SmartCity Jena - initial
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.documentation.common.impl;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.eclipse.daanse.sql.jdbc.api.DatabaseService;
import org.eclipse.daanse.sql.jdbc.api.meta.IndexInfo;
import org.eclipse.daanse.sql.jdbc.api.meta.IndexInfoItem;
import org.eclipse.daanse.sql.jdbc.api.meta.MetaInfo;
import org.eclipse.daanse.sql.model.schema.ColumnDefinition;
import org.eclipse.daanse.sql.model.schema.ColumnMetaData;
import org.eclipse.daanse.sql.model.schema.SchemaReference;
import org.eclipse.daanse.sql.jdbc.api.schema.TableDefinition;
import org.eclipse.daanse.sql.model.schema.TableReference;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.SqlStatement;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.KPI;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.NamedSet;
import org.eclipse.daanse.olap.api.element.db.DatabaseColumn;
import org.eclipse.daanse.olap.api.element.db.DatabaseSchema;
import org.eclipse.daanse.olap.api.element.db.DatabaseTable;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.eclipse.daanse.rolap.documentation.api.ContextDocumentationProvider;
import org.eclipse.daanse.rolap.documentation.common.api.Constants;
import org.eclipse.daanse.rolap.element.RolapColumn;
import org.eclipse.daanse.rolap.element.RolapCube;
import org.eclipse.daanse.rolap.element.RolapCubeDimension;
import org.eclipse.daanse.rolap.element.RolapHierarchy;
import org.eclipse.daanse.rolap.element.RolapLevel;
import org.eclipse.daanse.rolap.mapping.verifyer.api.CheckService;
import org.eclipse.daanse.rolap.mapping.verifyer.api.Level;
import org.eclipse.daanse.rolap.mapping.verifyer.api.VerificationResult;
import org.eclipse.daanse.rolap.mapping.verifyer.api.Verifyer;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.ColumnSets;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.util.Packages;
@Designate(ocd = DocumentationProviderConfig.class, factory = true)
@Component(service = ContextDocumentationProvider.class, immediate = true, configurationPid = Constants.DOC_PROVIDER_MARKDOWN_PID)
public class MarkdownDocumentationProvider extends AbstractContextDocumentationProvider {

    private static final Logger LOGGER = LoggerFactory.getLogger(MarkdownDocumentationProvider.class);
    private static final String underline = "_";
    public static final String REF_NAME_VERIFIERS = "verifyer";
    public static final String REF_NAME_CHECK_SERVICE = "checkService";
    public static final String EMPTY_STRING = "";
    public static final String NEGATIVE_FLAG = "❌";
    public static final String POSITIVE_FLAG = "✔";
    double MAX_ROW = 10000.00;
    double MAX_LEVEL = 20.00;
    private static final long CARDINALITY_UNKNOWN = -1;

    private static String ENTER = System.lineSeparator();
    private List<Verifyer> verifyers = new CopyOnWriteArrayList<>();
    private List<CheckService> checkServices = new CopyOnWriteArrayList<>();
    private DocumentationProviderConfig config;
    private MetaInfo metaInfo;

    @Reference
    DatabaseService databaseService;

    @Activate
    public void activate(DocumentationProviderConfig config) {
        this.config = config;
    }

    @Deactivate
    public void deactivate() {
        config = null;
    }

    @Override
    public void createDocumentation(Context<?> ctx, Path outputFolder) throws Exception {
        Files.createDirectories(outputFolder);

        RolapContext context = (RolapContext) ctx;
        metaInfo = databaseService.createMetaInfo(context.getDataSource());
        List<String> roles = ctx.getAccessRoles();
        if (roles != null) {
            for (String role : roles) {
                writeCatalog(context, outputFolder, role);
            }
        }
        writeCatalog(context, outputFolder, null);
    }

    private void writeCatalog(RolapContext context, Path catPath, String role) throws Exception {
    	org.eclipse.daanse.olap.api.connection.Connection connection = role != null
                ? (org.eclipse.daanse.olap.api.connection.Connection) context.getConnection(new ConnectionProps(List.of(role)))
                : (org.eclipse.daanse.olap.api.connection.Connection) context.getConnectionWithDefaultRole();
        CatalogReader catalogReader = connection.getCatalogReader();
        String fileName = "DOCUMENTATION" + (role != null ? ("_" + role) : "") + ".MD";
        Path path = catPath.resolve(fileName);
        File file = path.toFile();

        if (file.exists()) {
            Files.delete(path);
        }
        Catalog catalog = catalogReader.getCatalog();
        String dbName = getCatalogName(catalog.getName());
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("# Documentation");
            writer.write(ENTER);
            writer.write("### CatalogName : " + dbName);
            writer.write(ENTER);
            if (config.writeSchemasDescribing()) {
                writeSchema(writer, catalogReader);
                if (role == null) {
                    writeRoles(writer, catalogReader.getContext().getAccessRoles());
                } else {
                    writeRoles(writer, List.of(role));
                }

            }
            if (config.writeSchemasAsXML()) {
                writeSchemasAsXML(writer, context);
            }

            if (config.writeCubsDiagrams()) {
                writeSchemaDiagram(writer, context, catalogReader);
            }
            if (config.writeCubeMatrixDiagram()) {
                writeCubeMatrixDiagram(writer, context);
            }
            if (config.writeDatabaseInfoDiagrams()) {
                writeDatabaseInfo(writer, context, catalogReader);
            }
            if (config.writeVerifierResult()) {
                writeVerifyer(writer, context);
            }
        }

    }

    private void writeCubeMatrixDiagram(FileWriter writer, RolapContext context) {
        writeCubeMatrixDiagram(writer, context, context.getCatalogMapping());
    }

    private void writeCubeMatrixDiagram(FileWriter writer, Context context, org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog) {
        try {
            String catalogName = catalog.getName();
            writer.write("### Cube Matrix for ");
            writer.write(catalogName);
            writer.write(":");
            writer.write("""

                    ```mermaid
                    quadrantChart
                    title Cube Matrix
                    x-axis small level number --> high level number
                    y-axis Low row count --> High row count
                    quadrant-1 Complex
                    quadrant-2 Deep
                    quadrant-3 Simple
                    quadrant-4 Wide
                    """);
            writer.write(ENTER);
            for (org.eclipse.daanse.rolap.mapping.model.olap.cube.Cube cube : org.eclipse.daanse.cwm.model.cwm.objectmodel.core.util.Packages.available(catalog, org.eclipse.daanse.rolap.mapping.model.olap.cube.Cube.class)) {
                if (cube instanceof org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube c) {
                    String cubeName = prepare(c.getName());
                    double x = getLevelsCount(catalog, c) / MAX_LEVEL;
                    double y = getFactCount(c) / MAX_ROW;
                    x = x > 1 ? 1 : x;
                    y = y > 1 ? 1 : y;
                    y = y < 0 ? (-1) * y : y;
                    String sx = quadrantChartFormat(x);
                    String sy = quadrantChartFormat(y);
                    writer.write("Cube ");
                    writer.write(cubeName);
                    writer.write(": [");
                    writer.write(sx);
                    writer.write(", ");
                    writer.write(sy);
                    writer.write("]");
                    writer.write(ENTER);
                }
            }
            writer.write("```");
            writer.write(ENTER);
            writer.write("---");
            writer.write(ENTER);
        } catch (IOException e) {
            LOGGER.error("Error writing cube matrix diagram", e);
        }
    }

    private String quadrantChartFormat(double x) {
        return x < 1 ? "%,.4f".formatted(x) : "1";
    }

    private long getFactCount(org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube c) {
        long result = 0l;
        try {
        	org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource relation = c.getSource();
            if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.TableSource mt) {
                TableReference tableReference = new TableReference(mt.getTable().getName());
                return getTableCardinality(tableReference);
            }
            if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.InlineTableSource it) {
                result = (it.getTable() == null || it.getTable().getExtent() == null) ? 0L
                    : it.getTable().getExtent().getOwnedElement().stream()
                        .filter(org.eclipse.daanse.cwm.model.cwm.resource.relational.Row.class::isInstance).count();
            }
            if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.SqlSelectSource) {
                return 0L;
            }
            if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource mj) {
                Optional<String> tableName = getFactTableName(mj);
                if (tableName.isPresent()) {
                    TableReference tableReference = new TableReference(tableName.get());
                    return getTableCardinality(tableReference);
                }
            }
        } catch (Exception throwables) {
            LOGGER.error("Error getting fact count for cube", throwables);
        }

        return result;
    }

    private long getTableCardinality(TableReference tableReference) {
        Optional<IndexInfo> oIndexInfo = metaInfo.indexInfos().stream()
                .filter(i -> i.tableReference().name().equals(tableReference.name())).findAny();
        long maxNonUnique = CARDINALITY_UNKNOWN;
        if (oIndexInfo.isPresent()) {
            if (oIndexInfo.get().indexInfoItems() != null) {
                for (IndexInfoItem indexInfoItem : oIndexInfo.get().indexInfoItems()) {
                    final int type = indexInfoItem.type().getValue();
                    final long cardinality = indexInfoItem.cardinality();
                    final boolean unique = !indexInfoItem.unique();
                    if (type != DatabaseMetaData.tableIndexStatistic) {
                        return cardinality;
                    }
                    if (!unique) {
                        maxNonUnique = Math.max(maxNonUnique, cardinality);
                    }
                }
                return maxNonUnique;
            }
        }
        return maxNonUnique;
    }

    private int getLevelsCount(org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog, org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube c) {
        int res = 0;
        for (org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector d : c.getDimensionConnectors()) {
            res = res + getLevelsCount1(catalog, d);
        }
        return res;
    }

    private int getLevelsCount1(org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog, org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector d) {
        int res = 0;
        if (d.getDimension() != null && d.getDimension().getHierarchies() != null) {
            for (org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.Hierarchy h : d.getDimension().getHierarchies()) {
                if (h instanceof org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ExplicitHierarchy eh) {
                    if (eh.getLevels() != null) {
                        res = res + eh.getLevels().size();
                    }
                }
                if (h instanceof org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ParentChildHierarchy pch) {
                    if (pch.getLevel() != null) {
                        res = res + 1;
                    }
                }
            }
        }
        return res;
    }

    @Reference(name = REF_NAME_VERIFIERS, cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC)
    public void bindVerifiers(Verifyer verifyer) {
        verifyers.add(verifyer);
    }

    public void unbindVerifiers(Verifyer verifyer) {
        verifyers.remove(verifyer);
    }

    @Reference(name = REF_NAME_CHECK_SERVICE, cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC)
    public void bindCheckServices(CheckService checkService) {
        checkServices.add(checkService);
    }

    public void unbindCheckServices(CheckService checkService) {
        checkServices.remove(checkService);
    }

    private List<String> schemaTablesConnections(RolapContext context, List<String> missedTableNames) {
        List<String> result = new ArrayList<>();
        org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog = context.getCatalogMapping();
        result.addAll(org.eclipse.daanse.cwm.model.cwm.objectmodel.core.util.Packages.available(catalog, org.eclipse.daanse.rolap.mapping.model.olap.cube.Cube.class).stream()
                .flatMap(c -> cubeTablesConnections(catalog, c, missedTableNames).stream()).toList());
        return result;
    }

    private List<String> cubeTablesConnections(org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog, org.eclipse.daanse.rolap.mapping.model.olap.cube.Cube cube,
            List<String> missedTableNames) {

        List<String> result = new ArrayList<>();
        if (cube instanceof org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube c) {
            Optional<String> optionalFactTable = getFactTableName(c.getSource());
            if (optionalFactTable.isPresent()) {
                result.addAll(getFactTableConnections(c.getSource(), missedTableNames));
                result.addAll(dimensionsTablesConnections(catalog, c.getDimensionConnectors(), optionalFactTable.get(),
                        missedTableNames));
            }
        }

        return result;
    }

    private List<String> cubeDimensionConnections(CatalogReader catalogReader, Cube c, int cubeIndex) {
        List<String> result = new ArrayList<>();
        String cubeName = "c" + cubeIndex;
        result.addAll(
                dimensionsConnections(catalogReader, catalogReader.getCubeDimensions(c), cubeName, cubeIndex));
        return result;
    }

    private List<String> dimensionsConnections(CatalogReader catalogReader, List<Dimension> dimensionUsageOrDimensions,
            String cubeName, int cubeIndex) {
        List<String> result = new ArrayList<>();
        if (dimensionUsageOrDimensions != null) {
            int i = 0;
            for (Dimension d : dimensionUsageOrDimensions) {
                if (d instanceof RolapCubeDimension rcd) {
                    result.addAll(dimensionConnections(catalogReader, rcd, cubeName, cubeIndex, i));
                }
                i++;
            }
        }
        return result;
    }

    private List<String> dimensionConnections(CatalogReader catalogReader, RolapCubeDimension d, String cubeName,
            int cubeIndex, int dimensionIndex) {
        List<String> result = new ArrayList<>();

        result.addAll(hierarchyConnections(catalogReader, cubeName, d.getDimension(),
                getColumnName(d.getDimensionConnector().getForeignKey()), cubeIndex, dimensionIndex));
        /*
         * if (d instanceof MappingVirtualCubeDimension vcd) { String cubeN =
         * vcd.cubeName(); String name = vcd.name(); if (cubeN != null && name != null)
         * { Optional<MappingCube> oCube = schema.cubes().stream().filter(c ->
         * cubeN.equals(c.name())).findFirst(); if (oCube.isPresent()) {
         * Optional<MappingCubeDimension> od =
         * oCube.get().dimensionUsageOrDimensions().stream() .filter(dim ->
         * name.equals(dim.name())).findFirst(); if (od.isPresent()) {
         * result.addAll(dimensionConnections( schema, od.get(), cubeName, cubeIndex,
         * dimensionIndex)); } } } }
         */
        return result;
    }

    private List<String> hierarchyConnections(CatalogReader catalogReader, String cubeName, Dimension d,
            String foreignKey, int cubeIndex, int dimensionIndex) {
        List<Hierarchy> hList = catalogReader.getDimensionHierarchies(d);
        List<String> result = new ArrayList<>();
        int i = 0;
        String dName = new StringBuilder("d").append(cubeIndex).append(dimensionIndex).toString();
        for (Hierarchy h : hList) {
        	org.eclipse.daanse.cwm.model.cwm.resource.relational.Column primaryKey = ((RolapHierarchy) h).getHierarchyMapping().getPrimaryKey();
            result.add(connection1(cubeName, dName, foreignKey, getColumnName(primaryKey)));
            for (org.eclipse.daanse.olap.api.element.Level l : catalogReader.getHierarchyLevels(h)) {
                result.add(connection1(dName,
                        new StringBuilder("h").append(cubeIndex).append(dimensionIndex).append(i).toString(),
                        getColumnName(primaryKey), getColumnName(((RolapLevel) l).getKeyExp())));
            }
            i++;
        }
        return result;
    }

    private List<String> dimensionsTablesConnections(org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog,
            List<? extends org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector> dimensionUsageOrDimensions, String fact,
            List<String> missedTableNames) {
        if (dimensionUsageOrDimensions != null) {
            return dimensionUsageOrDimensions.stream()
                    .flatMap(d -> dimensionTablesConnections(catalog, d, fact, missedTableNames).stream()).toList();
        }
        return List.of();
    }

    private List<String> dimensionTablesConnections(org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog, org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector d, String fact,
            List<String> missedTableNames) {

        return hierarchiesTablesConnections(catalog, d.getDimension().getHierarchies(), fact,
                getColumnName(d.getForeignKey()), missedTableNames);

    }

    private List<String> hierarchiesTablesConnections(org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog,
            List<? extends org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.Hierarchy> hierarchies, String fact, String foreignKey,
            List<String> missedTableNames) {
        if (hierarchies != null) {
            return hierarchies.stream()
                    .flatMap(h -> hierarchyTablesConnections(catalog, h, fact, foreignKey, missedTableNames).stream())
                    .toList();
        }
        return List.of();
    }

    private List<String> hierarchyTablesConnections(org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog, org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.Hierarchy h, String fact,
            String foreignKey, List<String> missedTableNames) {
        List<String> result = new ArrayList<>();
        String primaryKeyTable = getTableName(((org.eclipse.daanse.cwm.model.cwm.resource.relational.Table) h.getPrimaryKey().getOwner()));
        if (primaryKeyTable == null) {
            Optional<String> optionalTable = getFactTableName(h.getSource());
            if (optionalTable.isPresent()) {
                primaryKeyTable = optionalTable.get();
            }
        }
        if (primaryKeyTable != null) {
            if (fact != null && !fact.equals(primaryKeyTable)) {
                String flag1 = missedTableNames.contains(fact) ? NEGATIVE_FLAG : POSITIVE_FLAG;
                String flag2 = missedTableNames.contains(primaryKeyTable) ? NEGATIVE_FLAG : POSITIVE_FLAG;
                result.add(
                        connection(fact, primaryKeyTable, flag1, flag2, foreignKey, getColumnName(h.getPrimaryKey())));
            }
        }
        result.addAll(getFactTableConnections(h.getSource(), missedTableNames));
        return result;
    }

    private String getColumnName(org.eclipse.daanse.cwm.model.cwm.resource.relational.Column column) {
        if (column != null) {
            return column.getName();
        }
        return null;
    }

    private String getColumnName(SqlExpression expression) {
        if (expression != null) {
            if (expression instanceof RolapColumn column) {
                return column.getName();
            } else {
                Optional<SqlStatement> oSqlStatement = expression.getSqls().stream()
                        .filter(s -> s.getDialects().contains("generic")).findFirst();
                if (oSqlStatement.isPresent()) {
                    return oSqlStatement.get().getSql();
                }
            }

        }
        return null;
    }

    private void writeVerifyer(FileWriter writer, RolapContext context) {
        writeSchemaVerifyer(writer, context.getCatalogMapping(), context);

    }

    private void writeSchemaVerifyer(FileWriter writer, org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog, RolapContext context) {
        try {
            List<VerificationResult> verifyResult = new ArrayList<>();
            List<VerificationResult> dbVerifyResult = new ArrayList<>();
            for (Verifyer verifyer : verifyers) {
                verifyResult.addAll(verifyer.verify(catalog));
            }
            for (CheckService checkService : checkServices) {
                dbVerifyResult.addAll(checkService.verify(catalog, context.getDataSource()));
            }
            if (!verifyResult.isEmpty() || !dbVerifyResult.isEmpty()) {
                writer.write("## Validation result for catalog " + catalog.getName());
                writer.write(ENTER);
                for (Level l : Level.values()) {
                    Map<String, VerificationResult> map = getVerificationResultMap(verifyResult, l.name());
                    Map<String, VerificationResult> dbMap = getDBVerificationResultMap(dbVerifyResult, l.name());
                    if (!map.values().isEmpty() || !dbMap.values().isEmpty()) {
                        String levelName = getColoredLevel(l);
                        writer.write("## ");
                        writer.write(levelName);
                        writer.write(" : ");
                        writer.write(ENTER);
                        writer.write("|Type|   |");
                        writer.write(ENTER);
                        writer.write("|----|---|");
                        writer.write(ENTER);
                        map.values().stream().sorted((r1, r2) -> r1.cause().compareTo(r2.cause())).forEach(r -> {
                            writeVerifyResult(writer, r);
                        });
                        dbMap.values().stream().sorted((r1, r2) -> r1.cause().compareTo(r2.cause())).forEach(r -> {
                            writeDbVerifyResult(writer, r);
                        });

                    }
                }
            }
        } catch (IOException e) {
            LOGGER.error("Error writing schema verification result", e);
        }
    }

    private String getColoredLevel(Level level) {
        switch (level) {
        case ERROR:
            return "<span style='color: red;'>" + level.name() + "</span>";
        case WARNING:
            return "<span style='color: blue;'>" + level.name() + "</span>";
        case INFO:
            return "<span style='color: yellow;'>" + level.name() + "</span>";
        case QUALITY:
            return "<span style='green: yellow;'>" + level.name() + "</span>";
        default:
            return "<span style='color: red;'>" + level.name() + "</span>";
        }
    }

    private Map<String, VerificationResult> getVerificationResultMap(List<VerificationResult> verifyResult, String l) {
        return verifyResult.stream().filter(r -> l.equals(r.level().name()))
                .collect(Collectors.toMap(VerificationResult::description, Function.identity(), (o1, o2) -> o1));
    }

    private Map<String, VerificationResult> getDBVerificationResultMap(List<VerificationResult> verifyResult,
            String l) {
        return verifyResult.stream().filter(r -> l.equals(r.level().name()))
                .collect(Collectors.toMap(VerificationResult::description, Function.identity(), (o1, o2) -> o1));
    }

    private void writeVerifyResult(FileWriter writer, VerificationResult r) {
        try {
            writer.write("|" + r.cause().name() + "|" + r.description() + "|");
            writer.write(ENTER);
        } catch (IOException e) {
            LOGGER.error("Error writing verification result", e);
        }
    }

    private void writeDbVerifyResult(FileWriter writer, VerificationResult r) {
        try {
            writer.write("|" + r.cause().name() + "|" + r.description() + "|");
            writer.write(ENTER);
        } catch (IOException e) {
            LOGGER.error("Error writing database verification result", e);
        }
    }

    private String getCatalogName(String path) {
        int index = path.lastIndexOf(File.separator);
        if (path.length() > index) {
            return path.substring(index + 1);
        }
        return path;
    }

    private void writeSchemasAsXML(FileWriter writer, RolapContext context) {
        writeSchemaAsXML(writer, context.getCatalogMapping());
    }

    private void writeSchemaDiagram(FileWriter writer, RolapContext context, CatalogReader catalogReader) {
        List<Cube> cubes = catalogReader.getCubes();
        int i = 0;
        if (cubes != null && !cubes.isEmpty()) {
            for (Cube c : cubes) {

                writeCubeDiagram(writer, c, i, context, catalogReader);
                i++;
            }
        }
    }

    private void writeSchemaAsXML(FileWriter writer, org.eclipse.daanse.rolap.mapping.model.catalog.Catalog catalog) {
        try {
            String catalogName = catalog.getName();
            writer.write("### Schema ");
            writer.write(catalogName);
            writer.write(" as XML: ");
            writer.write(ENTER);
            // TODO
            // SerializerModifier serializerModifier = new SerializerModifier(catalog);
            // writer.write(serializerModifier.getXML());
            writer.write(ENTER);
        } catch (IOException e) {
            LOGGER.error("Error writing schema as XML for catalog: {}", catalog.getName(), e);
        }
    }

    private void writeSchema(FileWriter writer, CatalogReader catalogReader) {
        try {
            String catalogName = catalogReader.getCatalog().getName();
            writer.write("### Schema ");
            writer.write(catalogName);
            writer.write(" : ");
            writer.write(ENTER);
            String cubes = catalogReader.getCubes().stream().map(c -> c.getName()).collect(Collectors.joining(", "));
            writer.write("---");
            writer.write(ENTER);
            writer.write("### Cubes :");
            writer.write(ENTER);
            writer.write(ENTER);
            writer.write("    ");
            writer.write(cubes);
            writer.write(ENTER);
            writer.write(ENTER);
            writeCubeList(writer,
                    catalogReader.getCubes().stream().sorted(Comparator.comparing(Cube::getName)).toList(),
                    catalogReader);
            // write database

        } catch (IOException e) {
            LOGGER.error("Error writing schema", e);
        }
    }

    private void writeCubeList(FileWriter writer, List<Cube> cubes, CatalogReader catalogReader) {
        if (cubes != null && !cubes.isEmpty()) {
            cubes.forEach(c -> writeCube(writer, c, catalogReader));
        }
    }

    private void writeRoles(FileWriter writer, List<String> roles) {
        try {
            if (roles != null && !roles.isEmpty()) {
                writer.write("### Roles :");
                writer.write(ENTER);
                writeList(writer, roles, this::writeRole);
            }
        } catch (IOException e) {
            LOGGER.error("Error writing roles", e);
        }
    }

    private void writeRole(FileWriter writer, String role) {
        try {
            String name = role;
            writer.write("##### Role: \"");
            writer.write(name);
            writer.write("\"");
            writer.write(ENTER);
            writer.write(ENTER);
        } catch (IOException e) {
            LOGGER.error("Error writing role: {}", role, e);
        }

    }

    private void writeCube(FileWriter writer, Cube cube, CatalogReader catalogReader) {
        try {
            if (cube instanceof org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube pc) {
                String description = cube.getDescription() != null ? cube.getDescription() : EMPTY_STRING;
                String name = cube.getName() != null ? cube.getName() : "";
                String table = getTable(pc.getSource());
                writer.write("---");
                writer.write(ENTER);
                writer.write("#### Cube \"");
                writer.write(name);
                writer.write("\":");
                writer.write(ENTER);
                writer.write(ENTER);
                writer.write("    ");
                writer.write(description);
                writer.write(ENTER);
                writer.write(ENTER);
                writer.write("##### Table: \"");
                writer.write(table);
                writer.write("\"");
                writer.write(ENTER);
                writer.write(ENTER);
                writeCubeDimensions(writer, catalogReader.getCubeDimensions(cube), catalogReader);
            }
        } catch (IOException e) {
            LOGGER.error("Error writing cube: {}", cube.getName(), e);
        }
    }

    private void writeCubeDiagram(FileWriter writer, Cube cube, int index, RolapContext context,
            CatalogReader catalogReader) {
        try {
            List<String> connections = cubeDimensionConnections(catalogReader, cube, index);
            if (cube.getName() != null) {
                String tableName = new StringBuilder("c").append(index).append("[\"").append(cube.getName())
                        .append("\"]").toString();
                String cubeName = cube.getName();
                writer.write("### Cube \"");
                writer.write(cubeName);
                writer.write("\" diagram:");
                writer.write(ENTER);
                writer.write(ENTER);
                writer.write("""
                        ---

                        ```mermaid
                        %%{init: {
                        "theme": "default",
                        "themeCSS": [
                            ".er.entityBox {stroke: black;}",
                            ".er.attributeBoxEven {stroke: black;}",
                            ".er.attributeBoxOdd {stroke: black;}",
                            "[id^=entity-c] .er.entityBox { fill: lightgreen;} ",
                            "[id^=entity-d] .er.entityBox { fill: powderblue;} ",
                            "[id^=entity-h] .er.entityBox { fill: pink;} "
                        ]
                        }}%%
                        erDiagram
                        """);
                writer.write(tableName);
                writer.write("{");
                writer.write(ENTER);
                for (Member m : cube.getMeasures()) {
                    String description = m.getDescription() == null ? EMPTY_STRING : m.getDescription();
                    String measureName = prepare(m.getName());
                    writer.write("M ");
                    writer.write(prepare(measureName));
                    writer.write(" \"");
                    writer.write(description);
                    writer.write("\"");
                    writer.write(ENTER);
                }
                for (Dimension d : catalogReader.getCubeDimensions(cube)) {
                    String description = d.getDescription() == null ? EMPTY_STRING : d.getDescription();
                    String dimensionName = d.getName();
                    writer.write("D ");
                    writer.write(dimensionName);
                    writer.write(" \"");
                    writer.write(description);
                    writer.write("\"");
                    writer.write(ENTER);
                }
                for (NamedSet ns : cube.getNamedSets()) {
                    String description = ns.getDescription() == null ? EMPTY_STRING : ns.getDescription();
                    String namedSetName = prepare(ns.getName());
                    writer.write("NS ");
                    writer.write(namedSetName);
                    writer.write(" \"");
                    writer.write(description);
                    writer.write("\"");
                    writer.write(ENTER);
                }
                for (Member cm : catalogReader.getCalculatedMembers()) {
                    String description = cm.getDescription() == null ? EMPTY_STRING : cm.getDescription();
                    String calculatedMemberName = prepare(cm.getName());
                    writer.write("CM ");
                    writer.write(calculatedMemberName);
                    writer.write(" \"");
                    writer.write(description);
                    writer.write("\"");
                    writer.write(ENTER);
                }
                for (KPI cm : cube.getKPIs()) {
                    String description = cm.getDescription() == null ? EMPTY_STRING : cm.getDescription();
                    String kpiName = prepare(cm.getName());
                    writer.write("KPI ");
                    writer.write(kpiName);
                    writer.write(" \"");
                    writer.write(description);
                    writer.write("\"");
                    writer.write(ENTER);
                }
                writer.write("}");
                writer.write(ENTER);

                writeDimensionPartDiagram(writer, catalogReader, cube, index);

                for (String c : connections) {
                    writer.write(c);
                    writer.write(ENTER);
                }
                writer.write("```");
                writer.write(ENTER);
                writer.write("---");
                writer.write(ENTER);

                writeAggregationSection(writer, catalogReader, cube, context);
            }
        } catch (IOException e) {
            LOGGER.error("Error writing cube diagram: {}", cube.getName(), e);
        }
    }

    private void writeAggregationSection(FileWriter writer, CatalogReader catalogReader, Cube cube,
            RolapContext context) {
        Optional<org.eclipse.daanse.rolap.mapping.model.database.source.TableSource> tableQuery = getFactTableQuery((RolapCube) cube);
        if (tableQuery.isPresent() && tableQuery.get().getAggregationTables() != null) {
            try (Connection connection = context.getDataSource().getConnection()) {
                List<? extends org.eclipse.daanse.rolap.mapping.model.database.aggregation.AggregationTable> aggregationTables = tableQuery.get().getAggregationTables();
                DatabaseMetaData databaseMetaData = connection.getMetaData();
                List<? extends DatabaseSchema> dbschemas = catalogReader.getDatabaseSchemas();
                SchemaReference schemaReference = new SchemaReference(connection.getSchema());
                List<TableDefinition> tables = databaseService.getTableDefinitions(connection,
                        org.eclipse.daanse.sql.jdbc.api.MetadataProvider.EMPTY, schemaReference);

                writeTables(writer, context, tables, databaseMetaData, dbschemas);

                writer.write("\" Aggregation section:");
                writer.write(ENTER);
                writer.write(ENTER);
                writer.write("""
                        ---
                        ```mermaid
                           erDiagram
                           """);
                org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet factTable = tableQuery.get().getTable();
                Optional<TableReference> oTableReference = tables.stream()
                        .filter(t -> (t.table() != null && t.table().name().equals(factTable.getName())))
                        .map(t -> t.table()).findAny();
                List<String> mt = new ArrayList<>();
                List<String> tablesConnections = new ArrayList<>();
                if (oTableReference.isPresent()) {
                    writeTablesDiagram(writer, oTableReference.get(), databaseMetaData, dbschemas, mt);
                } else {
                    writeTablesDiagram(writer, factTable);
                }
                for (org.eclipse.daanse.rolap.mapping.model.database.aggregation.AggregationTable aggregationTable : aggregationTables) {
                    if (aggregationTable instanceof org.eclipse.daanse.rolap.mapping.model.database.aggregation.ExplicitAggregationTable aggregationName
                            && aggregationName.getTable() != null) {
                    	org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet aggTable = aggregationName.getTable();
                        oTableReference = tables.stream()
                                .filter(t -> (t.table() != null && t.table().name().equals(factTable.getName())))
                                .map(t -> t.table()).findAny();
                        if (oTableReference.isPresent()) {
                            writeTablesDiagram(writer, oTableReference.get(), databaseMetaData, dbschemas, mt);
                        } else {
                            writeTablesDiagram(writer, aggTable);
                        }
                        tablesConnections.addAll(aggregationConnections(aggregationName, mt));
                    }
                }
                if (tableQuery.get().getAggregationExcludes() != null
                        && !tableQuery.get().getAggregationExcludes().isEmpty()) {
                    String tableFlag = NEGATIVE_FLAG;
                    writer.write("\"");
                    writer.write("excludes");
                    writer.write(tableFlag);
                    writer.write("\"{");
                    writer.write(ENTER);
                    for (org.eclipse.daanse.rolap.mapping.model.database.aggregation.AggregationExclude aggregationExclude : tableQuery.get().getAggregationExcludes()) {
                        writer.write("x ");
                        writer.write(aggregationExclude.getName());
                        writer.write(ENTER);
                    }
                    writer.write("}");
                    writer.write(ENTER);
                }
                for (String c : tablesConnections) {
                    writer.write(c);
                    writer.write(ENTER);
                }
                writer.write("""
                        ```
                        ---
                        """);

            } catch (IOException | SQLException e) {
                LOGGER.error("Error writing aggregation section", e);
            }
        }
    }

    private Collection<? extends String> aggregationConnections(org.eclipse.daanse.rolap.mapping.model.database.aggregation.ExplicitAggregationTable aggregationName,
            List<String> mt) {
        List<String> tablesConnections = new ArrayList<>();
        if (aggregationName.getAggregationForeignKeys() != null) {
            for (org.eclipse.daanse.rolap.mapping.model.database.aggregation.AggregationForeignKey aggregationForeignKey : aggregationName.getAggregationForeignKeys()) {
                if (aggregationForeignKey.getFactColumn() != null
                        && ((org.eclipse.daanse.cwm.model.cwm.resource.relational.Table) aggregationForeignKey.getFactColumn().getOwner()) != null
                        && aggregationForeignKey.getAggregationColumn() != null
                        && ((org.eclipse.daanse.cwm.model.cwm.resource.relational.Table) aggregationForeignKey.getAggregationColumn().getOwner()) != null) {
                    tablesConnections.add(connection1(((org.eclipse.daanse.cwm.model.cwm.resource.relational.Table) aggregationForeignKey.getFactColumn().getOwner()).getName(),
                            ((org.eclipse.daanse.cwm.model.cwm.resource.relational.Table) aggregationForeignKey.getAggregationColumn().getOwner()).getName(),
                            aggregationForeignKey.getFactColumn().getName(),
                            aggregationForeignKey.getAggregationColumn().getName()));
                }
            }
        }
        if (aggregationName.getAggregationMeasureFactCounts() != null) {
            for (org.eclipse.daanse.rolap.mapping.model.database.aggregation.AggregationMeasureFactCount aggregationMeasureFactCount : aggregationName
                    .getAggregationMeasureFactCounts()) {
                if (aggregationMeasureFactCount.getFactColumn() != null
                        && ((org.eclipse.daanse.cwm.model.cwm.resource.relational.Table) aggregationMeasureFactCount.getFactColumn().getOwner()) != null
                        && aggregationMeasureFactCount.getColumn() != null
                        && ((org.eclipse.daanse.cwm.model.cwm.resource.relational.Table) aggregationMeasureFactCount.getColumn().getOwner()) != null) {
                    tablesConnections.add(connection1(((org.eclipse.daanse.cwm.model.cwm.resource.relational.Table) aggregationMeasureFactCount.getFactColumn().getOwner()).getName(),
                            ((org.eclipse.daanse.cwm.model.cwm.resource.relational.Table) aggregationMeasureFactCount.getColumn().getOwner()).getName(),
                            aggregationMeasureFactCount.getFactColumn().getName(),
                            aggregationMeasureFactCount.getColumn().getName()));
                }
            }
        }
        return tablesConnections;
    }

    private Optional<org.eclipse.daanse.rolap.mapping.model.database.source.TableSource> getFactTableQuery(RolapCube cube) {
        if (cube.getFact() != null && cube.getFact() instanceof org.eclipse.daanse.rolap.mapping.model.database.source.TableSource tableQuery) {
            return Optional.of(tableQuery);
        }
        return Optional.empty();
    }

    private String prepare(String name) {
        if (name != null && !name.isEmpty()) {
            return name.replace("ü", "ue").replace("ö", "oe").replace("ä", "ae").replace(" ", underline)
                    .replace(":", underline).replace("(", underline).replace(")", underline).replace(".", underline)
                    .replace("[", "").replace("]", "").replace("#", "x").replace(",", "_");

        }
        return underline;
    }

    private void writeDimensionPartDiagram(FileWriter writer, CatalogReader catalogReader, Cube cube, int cubeIndex) {
        int i = 0;
        for (Dimension d : catalogReader.getCubeDimensions(cube)) {
            writeDimensionPartDiagram(writer, catalogReader, d, cubeIndex, i);
            i++;
        }
    }

    private void writeDimensionPartDiagram(FileWriter writer, CatalogReader catalogReader, Dimension d, int cubeIndex,
            int dimIndex) {
        writeDimensionPartDiagram1(writer, catalogReader, d, cubeIndex, dimIndex);
    }

    private void writeDimensionPartDiagram1(FileWriter writer, CatalogReader catalogReader, Dimension pd, int cubeIndex,
            int dimensionIndex) {
        try {
            String name = pd.getName();
            writer.write("d");
            writer.write("" + cubeIndex);
            writer.write("" + dimensionIndex);
            writer.write("[\"");
            writer.write(name);
            writer.write("\"] {");
            writer.write(ENTER);
            for (Hierarchy h : catalogReader.getDimensionHierarchies(pd)) {
                String description = h.getDescription() == null ? EMPTY_STRING : h.getDescription();
                String hierarchyName = prepare(h.getName());
                writer.write("H ");
                writer.write(hierarchyName);
                writer.write(" \"");
                writer.write(description);
                writer.write("\"");
                writer.write(ENTER);
            }
            writer.write("}");
            writer.write(ENTER);
            int hIndex = 0;
            for (Hierarchy h : catalogReader.getDimensionHierarchies(pd)) {
                String hierarchyName = prepare(h.getName());
                writer.write("h");
                writer.write("" + cubeIndex);
                writer.write("" + dimensionIndex);
                writer.write("" + hIndex);
                writer.write("[\"");
                writer.write(hierarchyName);
                writer.write("\"] {");
                writer.write(ENTER);
                for (org.eclipse.daanse.olap.api.element.Level l : catalogReader.getHierarchyLevels(h)) {
                    String description = l.getDescription() == null ? EMPTY_STRING : l.getDescription();
                    String levelNmae = prepare(l.getName());
                    writer.write("L ");
                    writer.write(levelNmae);
                    writer.write(" \"");
                    writer.write(description);
                    writer.write("\"");
                    writer.write(ENTER);
                }
                writer.write("}");
                writer.write(ENTER);
                hIndex++;
            }
        } catch (IOException e) {
            LOGGER.error("Error writing dimension part diagram", e);
        }
    }

    private void writeCubeDimensions(FileWriter writer, List<Dimension> dimensionUsageOrDimensions,
            CatalogReader catalogReader) {
        try {
            if (!dimensionUsageOrDimensions.isEmpty()) {
                writer.write("##### Dimensions:");
                writer.write(ENTER);
                writer.write("");
                if (dimensionUsageOrDimensions != null) {
                    dimensionUsageOrDimensions.forEach(d -> this.writeCubeDimension(writer, d, catalogReader));
                }
            }
        } catch (IOException e) {
            LOGGER.error("Error writing cube dimensions", e);
        }
    }

    private void writeCubeDimension(FileWriter writer, Dimension d, CatalogReader catalogReader) {
        try {
            String dimension = d.getName() != null ? d.getName() : "";
            String description = d.getDimension().getDescription() != null ? d.getDimension().getDescription() : "";
            AtomicInteger index = new AtomicInteger();
            String hierarchies = catalogReader.getDimensionHierarchies(d).stream()
                    .map(h -> h.getName() == null ? "Hierarchy" + index.getAndIncrement() : h.getName())
                    .collect(Collectors.joining(", "));
            writer.write("##### Dimension \"");
            writer.write(dimension);
            writer.write("\":");
            writer.write(ENTER);
            writer.write(ENTER);
            writer.write("Hierarchies:");
            writer.write(ENTER);
            writer.write(ENTER);
            writer.write("    ");
            writer.write(hierarchies);
            writer.write(ENTER);
            writer.write(ENTER);
            writeHierarchies(writer, catalogReader.getDimensionHierarchies(d), catalogReader);
        } catch (IOException e) {
            LOGGER.error("Error writing cube dimension: {}", d.getName(), e);
        }
    }

    private void writeHierarchies(FileWriter writer, List<Hierarchy> hierarchies, CatalogReader catalogReader) {
        if (hierarchies != null) {
            AtomicInteger index = new AtomicInteger();
            hierarchies.forEach(h -> writeHierarchy(writer, index.getAndIncrement(), h, catalogReader));
        }
    }

    private void writeHierarchy(FileWriter writer, int index, Hierarchy h, CatalogReader catalogReader) {
        try {
            String name = h.getName() == null ? "Hierarchy" + index : h.getName();
            String tables = getTable(((RolapHierarchy) h).getDescribedRelation());
            String levels = h.getLevels() != null ? catalogReader.getHierarchyLevels(h).stream().map(l -> l.getName())
                    .collect(Collectors.joining(", ")) : EMPTY_STRING;
            writer.write("##### Hierarchy ");
            writer.write(name);
            writer.write(":");
            writer.write(ENTER);
            writer.write(ENTER);
            writer.write("Tables: \"");
            writer.write(tables);
            writer.write("\"");
            writer.write(ENTER);
            writer.write(ENTER);
            writer.write("Levels: \"");
            writer.write(levels);
            writer.write("\"");
            writer.write(ENTER);
            writer.write(ENTER);
            writeList(writer, catalogReader.getHierarchyLevels(h), this::writeLevel);
        } catch (IOException e) {
            LOGGER.error("Error writing hierarchy: {}", h.getName(), e);
        }
    }

    private void writeLevel(FileWriter writer, org.eclipse.daanse.olap.api.element.Level level) {
        try {
            String name = level.getName();
            String description = level.getDescription();
            String columns = getColumnName(((RolapLevel) level).getKeyExp());
            writer.write("###### Level \"");
            writer.write(name);
            writer.write("\" :");
            writer.write(ENTER);
            writer.write(ENTER);
            writer.write("    column(s): ");
            if (columns != null) {
                writer.write(columns);
            }
            writer.write(ENTER);
            writer.write(ENTER);
        } catch (IOException e) {
            LOGGER.error("Error writing level: {}", level.getName(), e);
        }

    }

    private <T> void writeList(FileWriter writer, List<T> list, BiConsumer<FileWriter, T> consumer) {
        if (list != null) {
            list.forEach(h -> consumer.accept(writer, h));
        }
    }

    private Optional<String> getFactTableName(org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource relation) {
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.TableSource mt) {
            return Optional.ofNullable(getTableName(mt.getTable()));
        }
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.InlineTableSource it) {
            return Optional.ofNullable(it.getAlias());
        }
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.SqlSelectSource mv) {
            return Optional.ofNullable(mv.getAlias());
        }
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource mj) {
            if (mj.getLeft() != null && mj.getLeft().getSource() != null) {
                return getFactTableName(mj.getLeft().getSource());
            }
        }
        return Optional.empty();
    }

    private String getTableName(org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet table) {
        if (table != null) {
            return table.getName();
        }
        return null;
    }

    private List<String> getFactTableConnections(org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource relation, List<String> missedTableNames) {
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.TableSource mt) {
            return List.of();
        }
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.InlineTableSource it) {
            return List.of();
        }
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.SqlSelectSource mv) {
            return List.of();
        }
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource mj) {
            if (mj.getLeft() != null && mj.getRight() != null && mj.getLeft().getSource() != null
                    && mj.getRight().getSource() != null) {
                ArrayList<String> res = new ArrayList<>();
                String t1 = getFirstTable(mj.getLeft().getSource());
                String flag1 = missedTableNames.contains(t1) ? NEGATIVE_FLAG : POSITIVE_FLAG;
                String t2 = getFirstTable(mj.getRight().getSource());
                String flag2 = missedTableNames.contains(t2) ? NEGATIVE_FLAG : POSITIVE_FLAG;
                if (t1 != null && !t1.equals(t2)) {
                    res.add(connection(t1, t2, flag1, flag2, getColumnName(mj.getLeft().getKey()),
                            getColumnName(mj.getRight().getKey())));
                }
                res.addAll(getFactTableConnections(mj.getRight().getSource(), missedTableNames));
                return res;
            }
        }
        return List.of();
    }

    private String connection(String t1, String t2, String f1, String f2, String key1, String key2) {
        String k1 = key1 == null ? EMPTY_STRING : key1 + "-";
        String k2 = key2 == null ? EMPTY_STRING : key2;
        return "\"" + t1 + f1 + "\" ||--o{ \"" + t2 + f2 + "\" : \"" + k1 + k2 + "\"";
    }

    private String connection1(String t1, String t2, String key1, String key2) {
        String k1 = key1 == null ? EMPTY_STRING : key1 + "-";
        String k2 = key2 == null ? EMPTY_STRING : key2;
        return "\"" + t1 + "\" ||--|| \"" + t2 + "\" : \"" + k1 + k2 + "\"";
    }

    private String getFirstTable(org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource relation) {
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.TableSource mt) {
            return getTableName(mt.getTable());
        }
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource mj) {
            if (mj.getLeft() != null && mj.getLeft().getSource() != null) {
                return getFirstTable(mj.getLeft().getSource());
            }
        }
        return null;
    }

    /** The tables of a described relation, as {@link #getTable} names those of a mapping relation. */
    private String getTable(org.eclipse.daanse.olap.metadata.relational.RelationalSource relation) {
        return switch (relation) {
        case org.eclipse.daanse.olap.metadata.relational.RelationalSource.Table table -> table.table() != null ? table.table().name() : null;
        case org.eclipse.daanse.olap.metadata.relational.RelationalSource.Inline inline -> "";
        case org.eclipse.daanse.olap.metadata.relational.RelationalSource.SqlSelect view -> view.sql().stream()
                .filter(s -> s.dialects().contains("generic")).findFirst()
                .map(org.eclipse.daanse.olap.metadata.relational.SqlStatement::sql).orElse("");
        case org.eclipse.daanse.olap.metadata.relational.RelationalSource.Join join -> getTable(join.left().source()) + "," + getTable(join.right().source());
        case null -> "";
        };
    }

    private String getTable(org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource relation) {
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.TableSource mt) {
            return getTableName(mt.getTable());
        }
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.InlineTableSource) {
            // InlineTableQuery not yet supported for table extraction
        }
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.SqlSelectSource mv) {
            StringBuilder sb = new StringBuilder();
            if (mv.getSql() != null && mv.getSql().getDialectStatements() != null) {
                mv.getSql().getDialectStatements().stream()
                        .filter(s -> s.getDialects().stream().anyMatch(d -> "generic".equals(d))).findFirst()
                        .ifPresent(s -> sb.append(s.getBody()));
            }
            return sb.toString();
        }
        if (relation instanceof org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource mj) {
            StringBuilder sb = new StringBuilder();
            if (mj.getLeft() != null && mj.getRight() != null && mj.getLeft().getSource() != null
                    && mj.getRight().getSource() != null) {
                sb.append(getTable(mj.getLeft().getSource())).append(",").append(getTable(mj.getRight().getSource()));
                return sb.toString();
            }
        }
        return "";
    }

    private void writeDatabaseInfo(FileWriter writer, RolapContext context, CatalogReader catalogReader) {
        try (Connection connection = context.getDataSource().getConnection()) {
            DatabaseMetaData databaseMetaData = connection.getMetaData();
            List<? extends DatabaseSchema> dbschemas = catalogReader.getDatabaseSchemas();
            SchemaReference schemaReference = new SchemaReference(connection.getSchema());
            List<TableDefinition> tables = databaseService.getTableDefinitions(connection,
                    org.eclipse.daanse.sql.jdbc.api.MetadataProvider.EMPTY, schemaReference);
            writeTables(writer, context, tables, databaseMetaData, dbschemas);
        } catch (SQLException e) {
            LOGGER.error("Error writing database info", e);
        }
    }

    private void writeTables(final FileWriter writer, final RolapContext context, final List<TableDefinition> tables,
            final DatabaseMetaData databaseMetaData, List<? extends DatabaseSchema> dbschemas) {
        try {
            if (tables != null && !tables.isEmpty()) {
                writer.write("### Database :");
                writer.write(ENTER);
                writer.write("""
                        ---
                        ```mermaid
                        ---
                        title: Diagram;
                        ---
                        erDiagram
                        """);
                List<DatabaseTable> missedTables = getMissedTablesFromDbStructureFromSchema(dbschemas, tables);
                List<DatabaseTable> availableTables = dbschemas.parallelStream().flatMap(d -> d.getDbTables().stream())
                        .toList();
                List<String> missedTableNames = new ArrayList<>();
                missedTableNames.addAll(missedTables.stream().map(t -> t.getName()).toList());
                availableTables.forEach(t -> writeTablesDiagram(writer, t, getTableDefinition(tables, t),
                        databaseMetaData, dbschemas, missedTableNames));
                missedTables.forEach(t -> writeTablesDiagram(writer, t));
                writer.write(ENTER);
                List<String> tablesConnections = schemaTablesConnections(context, missedTableNames);
                for (String c : tablesConnections) {
                    writer.write(c);
                    writer.write(ENTER);
                }
                writer.write("""
                        ```
                        ---
                        """);
            }
        } catch (IOException e) {
            LOGGER.error("Error writing tables diagram", e);
        }
    }

    private Optional<TableReference> getTableDefinition(List<TableDefinition> tables, DatabaseTable t) {
        if (tables != null) {
            return tables.stream().filter(td -> td.table().name().equals(t.getName())).map(td -> td.table())
                    .findFirst();
        }
        return Optional.empty();
    }

    private void writeTablesDiagram(FileWriter writer, org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet table) {
        try {
            List<? extends org.eclipse.daanse.cwm.model.cwm.resource.relational.Column> columnList = ColumnSets.columns(table);
            String name = table.getName();
            String tableFlag = NEGATIVE_FLAG;
            writer.write("\"");
            writer.write(name);
            writer.write(tableFlag);
            writer.write("\"{");
            writer.write(ENTER);
            if (columnList != null) {
                for (org.eclipse.daanse.cwm.model.cwm.resource.relational.Column c : columnList) {
                    String columnName = c.getName();
                    String type = c.getType() != null ? c.getType().getName() : "";
                    String flag = NEGATIVE_FLAG;
                    writer.write(type);
                    writer.write(" ");
                    writer.write(columnName);
                    writer.write(" \"");
                    writer.write(getNullable(c));
                    writer.write(getSize(c));
                    writer.write(flag);
                    writer.write("\"");
                    writer.write(ENTER);
                }
            }
            writer.write("}");
            writer.write(ENTER);
        } catch (IOException e) {
            LOGGER.error("Error writing table diagram for mapping table: {}", table.getName(), e);
        }
    }

    private void writeTablesDiagram(FileWriter writer, DatabaseTable table) {
        try {
            List<DatabaseColumn> columnList = table.getDbColumns();
            String name = table.getName();
            String tableFlag = NEGATIVE_FLAG;
            writer.write("\"");
            writer.write(name);
            writer.write(tableFlag);
            writer.write("\"{");
            writer.write(ENTER);
            if (columnList != null) {
                for (DatabaseColumn c : columnList) {
                    String columnName = c.getName();
                    String type = c.getType() != null ? c.getType().getValue() : "";
                    String flag = NEGATIVE_FLAG;
                    writer.write(type);
                    writer.write(" ");
                    writer.write(columnName);
                    writer.write(" \"");
                    writer.write(getNullable(c));
                    writer.write(getSize(c));
                    writer.write(flag);
                    writer.write("\"");
                    writer.write(ENTER);
                }
            }
            writer.write("}");
            writer.write(ENTER);
        } catch (IOException e) {
            LOGGER.error("Error writing table diagram for database table: {}", table.getName(), e);
        }
    }

    private void writeTablesDiagram(FileWriter writer, DatabaseTable table, Optional<TableReference> tableReference,
            DatabaseMetaData databaseMetaData, List<? extends DatabaseSchema> databaseSchemaList,
            List<String> missedTableNames) {
        try {
            List<ColumnDefinition> columnList = tableReference.isPresent()
                    ? databaseService.getColumnDefinitions(databaseMetaData.getConnection(),
                            org.eclipse.daanse.sql.jdbc.api.MetadataProvider.EMPTY, tableReference.get())
                    : List.of();
            String name = table.getName();
            List<DatabaseColumn> missedColumns = getMissedColumnsFromDbStructureFromSchema(databaseSchemaList, name,
                    columnList);
            String tableFlag = POSITIVE_FLAG;
            if (!missedColumns.isEmpty()) {
                tableFlag = NEGATIVE_FLAG;
                missedTableNames.add(name);
            }
            if (table.getDbColumns() != null) {
                writer.write("\"");
                writer.write(name);
                writer.write(tableFlag);
                writer.write("\"{");
                writer.write(ENTER);
                for (DatabaseColumn c : table.getDbColumns()) {
                    String columnName = c.getName();
                    String type = c.getType().getValue();
                    String flag = POSITIVE_FLAG;
                    if (type != null) {
                        writer.write(type);
                    }
                    writer.write(" ");
                    writer.write(columnName);
                    writer.write(" \"");
                    writer.write(getNullable(c));
                    writer.write(getSize(c));
                    writer.write(flag);
                    writer.write("\"");
                    writer.write(ENTER);
                }
                for (DatabaseColumn c : missedColumns) {
                    String columnName = c.getName();
                    String type = c.getType() != null ? c.getType().getValue() : "";
                    String flag = NEGATIVE_FLAG;
                    writer.write(type);
                    writer.write(" ");
                    writer.write(columnName);
                    writer.write(" \"");
                    writer.write(getNullable(c));
                    writer.write(getSize(c));
                    writer.write(flag);
                    writer.write("\"");
                    writer.write(ENTER);
                }
                writer.write("}");
                writer.write(ENTER);
            }

        } catch (IOException | SQLException e) {
            LOGGER.error("Error writing table diagram with metadata: {}", table.getName(), e);
        }
    }

    private void writeTablesDiagram(FileWriter writer, TableReference tableReference, DatabaseMetaData databaseMetaData,
            List<? extends DatabaseSchema> databaseSchemaList, List<String> missedTableNames) {
        try {
            List<ColumnDefinition> columnList = databaseService.getColumnDefinitions(databaseMetaData.getConnection(),
                    org.eclipse.daanse.sql.jdbc.api.MetadataProvider.EMPTY, tableReference);
            String name = tableReference.name();
            List<DatabaseColumn> missedColumns = getMissedColumnsFromDbStructureFromSchema(databaseSchemaList, name,
                    columnList);
            String tableFlag = POSITIVE_FLAG;
            if (!missedColumns.isEmpty()) {
                tableFlag = NEGATIVE_FLAG;
                missedTableNames.add(name);
            }
            if (columnList != null) {
                writer.write("\"");
                writer.write(name);
                writer.write(tableFlag);
                writer.write("\"{");
                writer.write(ENTER);
                for (ColumnDefinition c : columnList) {
                    String columnName = c.column().name();
                    String type = TYPE_MAP.get(c.columnMetaData().dataType().getVendorTypeNumber());
                    String flag = POSITIVE_FLAG;
                    if (type != null) {
                        writer.write(type);
                    }
                    writer.write(" ");
                    writer.write(columnName);
                    writer.write(" \"");
                    writer.write(getNullable(c.columnMetaData()));
                    writer.write(getSize(c.columnMetaData()));
                    writer.write(flag);
                    writer.write("\"");
                    writer.write(ENTER);
                }
                for (DatabaseColumn c : missedColumns) {
                    String columnName = c.getName();
                    String type = c.getType() != null ? c.getType().getValue() : "";
                    String flag = NEGATIVE_FLAG;
                    writer.write(type);
                    writer.write(" ");
                    writer.write(columnName);
                    writer.write(" \"");
                    writer.write(getNullable(c));
                    writer.write(getSize(c));
                    writer.write(flag);
                    writer.write("\"");
                    writer.write(ENTER);
                }
                writer.write("}");
                writer.write(ENTER);
            }

        } catch (IOException | SQLException e) {
            LOGGER.error("Error writing table diagram for table reference: {}", tableReference.name(), e);
        }
    }

    private String getSize(org.eclipse.daanse.cwm.model.cwm.resource.relational.Column column) {
        if ((column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType _sst ? _sst.getCharacterMaximumLength() : null) != null && (column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType _sst ? _sst.getCharacterMaximumLength() : null) > 0) {
            StringBuilder r = new StringBuilder();
            r.append("(");
            r.append((column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType _sst ? _sst.getCharacterMaximumLength() : null));
            if ((column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType _sst2 ? _sst2.getNumericScale() : null) != null && (column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType _sst2 ? _sst2.getNumericScale() : null) > 0) {
                r.append(".").append((column.getType() instanceof org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType _sst2 ? _sst2.getNumericScale() : null));
            }
            r.append(") ");
            return r.toString();
        }
        return "";
    }

    private String getSize(DatabaseColumn column) {
        if (column.getColumnSize() != null && column.getColumnSize() > 0) {
            StringBuilder r = new StringBuilder();
            r.append("(");
            r.append(column.getColumnSize());
            if (column.getDecimalDigits() != null && column.getDecimalDigits() > 0) {
                r.append(".").append(column.getDecimalDigits());
            }
            r.append(") ");
            return r.toString();
        }
        return "";
    }

    private String getSize(ColumnMetaData columnMetaData) {
        if (columnMetaData.columnSize().isPresent()) {
            StringBuilder r = new StringBuilder();
            r.append("(");
            r.append(columnMetaData.columnSize().getAsInt());
            if (columnMetaData.decimalDigits().isPresent()) {
                r.append(".").append(columnMetaData.decimalDigits().getAsInt());
            }
            r.append(") ");
            return r.toString();
        }
        return "";
    }

    private String getNullable(ColumnMetaData columnMetaData) {
        return columnMetaData.nullability() == ColumnMetaData.Nullability.NULLABLE ? "is null "
                : "not null ";
    }

    private String getNullable(org.eclipse.daanse.cwm.model.cwm.resource.relational.Column column) {

        if ((column.getIsNullable() != null ? column.getIsNullable().getValue() == 1 : null) != null) {
            return (column.getIsNullable() != null ? column.getIsNullable().getValue() == 1 : null) ? "is null " : "not null ";
        } else {
            return "is null ";
        }
    }

    private String getNullable(DatabaseColumn column) {

        if (column.getNullable() != null) {
            return column.getNullable() ? "is null " : "not null ";
        } else {
            return "is null ";
        }
    }

    private List<DatabaseColumn> getMissedColumnsFromDbStructureFromSchema(
            List<? extends DatabaseSchema> databaseSchemaList, String tableName, List<ColumnDefinition> columnList) {
        List<DatabaseTable> ts = databaseSchemaList.parallelStream()
                .flatMap(d -> d.getDbTables().stream().filter(t -> tableName.equals(t.getName()))).toList();
        if (!ts.isEmpty()) {
            List<DatabaseColumn> columns = ts.stream().flatMap(t -> t.getDbColumns().stream()).toList();
            return columns.stream()
                    .filter(c -> columnList.stream().noneMatch(cd -> cd.column().name().equals(c.getName()))).toList();
        }
        return List.of();
    }

    private List<DatabaseTable> getMissedTablesFromDbStructureFromSchema(
            List<? extends DatabaseSchema> databaseSchemaList, List<TableDefinition> tables) {
        return databaseSchemaList.parallelStream().flatMap(d -> d.getDbTables().stream())
                .filter(t -> !tables.stream().anyMatch(td -> td.table().name().equals(t.getName()))).toList();
    }

    /*
     * # General
     *
     * Name: ${ContextName}
     *
     * Description: ${ContextDescription}
     *
     * # Olap Context Details:
     *
     * ## Schemas
     *
     * Overview Table on Schemas (with count of cubes and dimension)
     *
     * ### Schema ${SchemaName}
     *
     * Description: ${SchemaDescription}
     *
     * Overview Table on Public Dimensions
     *
     * Overview Table on Cubes
     *
     * Overview Table on Roles
     *
     *
     * #### Public Dimensions
     *
     * Overview Table on Public Dimensions
     *
     * ##### Public Dimension { DimName}
     *
     * Description: ${CubeDescription}
     *
     * ... Hierarchies
     *
     * #### Cubes
     *
     * Overview Table on Cubes
     *
     * #### Cubes ${CubeName} #### Cubes ${CubeName}
     *
     * Description: ${CubeDescription}
     *
     * .... Publi
     *
     * #### Roles
     *
     * # SQL Context Details:
     *
     *
     * List of all Tables that are used in Olap with column and type and description
     * in database.
     *
     *
     * PRINT_FIRST_N_ROWS
     *
     *
     *
     * # Checks:
     *
     * errors in Mapping all errors we have in the verifyer
     *
     *
     *
     */

    /**
     * Step 2
     *
     *
     *
     *
     * # class diagram for lebel properties
     * https://mermaid.js.org/syntax/classDiagram.html
     *
     * #use ERD Diagrams for sql Table and the joins defines ion olapmapping
     * https://mermaid.js.org/syntax/entityRelationshipDiagram.html
     *
     * #use class Diagrams for olap Cubes -> Dimensions -> Hirarchies -> levels ->
     * private Dim
     *
     * each type a custom color https://mermaid.js.org/syntax/classDiagram.html
     *
     * # Analyses Cubes
     *
     * Y-AXIS : rows in fact table
     *
     * X-Axis : number of hierarchies
     *
     * https://mermaid.js.org/syntax/quadrantChart.html
     *
     *
     */

}
