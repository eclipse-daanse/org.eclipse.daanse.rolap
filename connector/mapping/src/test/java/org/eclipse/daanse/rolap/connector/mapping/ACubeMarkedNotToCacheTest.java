/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.connector.mapping;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.olap.metadata.model.CachePolicyDef;
import org.eclipse.daanse.olap.metadata.model.PhysicalCubeDef;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.junit.jupiter.api.Test;

/**
 * {@code PhysicalCube.cache=false} keeps no cells: the mapping's flag is the alias for {@code daanse:cache.cells=off},
 * so the description says it in the cube's {@link CachePolicyDef}. Members stay kept -- the flag has meant aggregated
 * values since Mondrian 3. The alias went with RolapCube and a catalog with {@code cache="false"} cached again.
 */
class ACubeMarkedNotToCacheTest {

    @Test
    void aCubeMarkedNotToCacheKeepsNoCellsButItsMembers() {
        PhysicalCubeDef described = (PhysicalCubeDef) MappingConnector.describe(catalog(false)).cubes().get(0);

        assertEquals(new CachePolicyDef(true, false), described.cachePolicy());
    }

    @Test
    void aCubeThatCachesKeepsBoth() {
        PhysicalCubeDef described = (PhysicalCubeDef) MappingConnector.describe(catalog(true)).cubes().get(0);

        assertEquals(CachePolicyDef.DEFAULT, described.cachePolicy());
    }

    private static Catalog catalog(boolean cache) {
        Column value = RelationalFactory.eINSTANCE.createColumn();
        value.setName("VALUE");
        value.setType(SQLSimpleTypes.Sql99.integerType());
        Table fact = RelationalFactory.eINSTANCE.createTable();
        fact.setName("Fact");
        fact.getFeature().add(value);
        Schema schema = RelationalFactory.eINSTANCE.createSchema();
        schema.setName("S");
        schema.getOwnedElement().add(fact);
        TableSource source = SourceFactory.eINSTANCE.createTableSource();
        source.setTable(fact);

        SumMeasure measure = MeasureFactory.eINSTANCE.createSumMeasure();
        measure.setName("Amount");
        measure.setColumn(value);
        MeasureGroup group = CubeFactory.eINSTANCE.createMeasureGroup();
        group.getMeasures().add(measure);
        PhysicalCube cube = CubeFactory.eINSTANCE.createPhysicalCube();
        cube.setName("Sales");
        cube.setSource(source);
        cube.setCache(cache);
        cube.getMeasureGroups().add(group);

        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("C");
        catalog.getImportedElement().add(schema);
        catalog.getOwnedElement().addAll(List.of(source, cube));
        return catalog;
    }
}
