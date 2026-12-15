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
package org.eclipse.daanse.rolap.connector.mapping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.CubeUsageDef;
import org.eclipse.daanse.olap.metadata.model.VirtualCubeDef;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.VirtualCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.junit.jupiter.api.Test;

/**
 * A virtual cube that names no cube usage draws on the base cube of each dimension it takes from one. Its measures
 * leave no unrelated dimension standing, as Mondrian reads a virtual cube without a CubeUsage: the description says
 * ignoreUnrelatedDimensions false for that cube.
 */
class AVirtualCubeWithoutCubeUsagesTest {

    @Test
    void theBaseCubeOfADimensionLeavesNoUnrelatedDimensionStanding() {
        CatalogDef described = MappingConnector.describe(catalogWithAVirtualCubeWithoutUsages());

        VirtualCubeDef shop = described.cubes().stream().filter(VirtualCubeDef.class::isInstance)
                .map(VirtualCubeDef.class::cast).findFirst().orElseThrow();
        List<CubeUsageDef> usages = shop.cubes();
        assertEquals(List.of("Sales"), usages.stream().map(u -> u.cube().name()).toList());
        assertFalse(usages.get(0).ignoreUnrelatedDimensions());
    }

    /** A cube Sales over one fact table with one dimension, and a virtual cube Shop that takes both, no usage named. */
    private static Catalog catalogWithAVirtualCubeWithoutUsages() {
        Column key = column("TYPE_ID");
        Column value = column("VALUE");
        Table fact = RelationalFactory.eINSTANCE.createTable();
        fact.setName("Fact");
        fact.getFeature().addAll(List.of(key, value));
        Schema schema = RelationalFactory.eINSTANCE.createSchema();
        schema.setName("S");
        schema.getOwnedElement().add(fact);
        TableSource source = SourceFactory.eINSTANCE.createTableSource();
        source.setTable(fact);

        var level = org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory.eINSTANCE
                .createLevel();
        level.setName("Type");
        level.setColumn(key);
        var hierarchy = org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyFactory.eINSTANCE
                .createExplicitHierarchy();
        hierarchy.setHasAll(true);
        hierarchy.setSource(source);
        hierarchy.getLevels().add(level);
        var dimension = org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory.eINSTANCE
                .createStandardDimension();
        dimension.setName("Type");
        dimension.getHierarchies().add(hierarchy);

        SumMeasure measure = MeasureFactory.eINSTANCE.createSumMeasure();
        measure.setName("Amount");
        measure.setColumn(value);
        MeasureGroup group = CubeFactory.eINSTANCE.createMeasureGroup();
        group.getMeasures().add(measure);

        PhysicalCube sales = CubeFactory.eINSTANCE.createPhysicalCube();
        sales.setName("Sales");
        sales.setSource(source);
        sales.getMeasureGroups().add(group);
        var salesType = org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory.eINSTANCE
                .createDimensionConnector();
        salesType.setDimension(dimension);
        salesType.setForeignKey(key);
        sales.getDimensionConnectors().add(salesType);

        VirtualCube shop = CubeFactory.eINSTANCE.createVirtualCube();
        shop.setName("Shop");
        var shopType = org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory.eINSTANCE
                .createDimensionConnector();
        shopType.setDimension(dimension);
        shopType.setPhysicalCube(sales);
        shop.getDimensionConnectors().add(shopType);
        shop.getReferencedMeasures().add(measure);

        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("C");
        catalog.getImportedElement().add(schema);
        catalog.getOwnedElement().addAll(List.of(source, level, hierarchy, dimension, sales, shop));
        return catalog;
    }

    private static Column column(String name) {
        Column column = RelationalFactory.eINSTANCE.createColumn();
        column.setName(name);
        column.setType(SQLSimpleTypes.Sql99.integerType());
        return column;
    }
}
