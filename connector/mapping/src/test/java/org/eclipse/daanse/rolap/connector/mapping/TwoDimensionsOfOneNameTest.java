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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.olap.metadata.model.DimensionDef;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.StandardDimension;
import org.junit.jupiter.api.Test;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyFactory;

/**
 * Two dimensions of a mapping with one name are two shared dimensions of the description: the second numbered as
 * Analysis Services numbers a second object of one name -- an apostrophe is a character a dimension's name may not
 * carry there. The connector reports the change; the description holds everything, so it is no gap.
 */
class TwoDimensionsOfOneNameTest {

    @Test
    void theSecondIsNumberedAndTheChangeIsReported() {
        MappingConnector connector = new MappingConnector(catalogWithTwoDimensionsNamed("Region"));

        assertThat(connector.catalog().sharedDimensions()).extracting(DimensionDef::name)
                .containsExactly("Region", "Region 2");
        assertThat(connector.changes()).containsExactly("dimension Region: another dimension of the mapping has the"
                + " name, this one is the shared dimension Region 2");
    }

    /** Two cubes over one fact table, each with a dimension of its own named {@code name}. */
    private static Catalog catalogWithTwoDimensionsNamed(String name) {
        Column type = column("TYPE");
        Column value = column("VALUE");
        Table fact = RelationalFactory.eINSTANCE.createTable();
        fact.setName("Fact");
        fact.getFeature().addAll(List.of(type, value));
        Schema schema = RelationalFactory.eINSTANCE.createSchema();
        schema.setName("S");
        schema.getOwnedElement().add(fact);
        TableSource source = SourceFactory.eINSTANCE.createTableSource();
        source.setTable(fact);

        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("C");
        catalog.getImportedElement().add(schema);
        catalog.getOwnedElement().add(source);
        for (String cubeName : List.of("First", "Second")) {
            var level = LevelFactory.eINSTANCE
                    .createLevel();
            level.setName("Type");
            level.setColumn(type);
            var hierarchy = HierarchyFactory.eINSTANCE
                    .createExplicitHierarchy();
            hierarchy.setHasAll(true);
            hierarchy.setSource(source);
            hierarchy.getLevels().add(level);
            StandardDimension dimension = DimensionFactory.eINSTANCE.createStandardDimension();
            dimension.setName(name);
            dimension.getHierarchies().add(hierarchy);

            SumMeasure measure = MeasureFactory.eINSTANCE.createSumMeasure();
            measure.setName("Amount");
            measure.setColumn(value);
            MeasureGroup group = CubeFactory.eINSTANCE.createMeasureGroup();
            group.getMeasures().add(measure);
            PhysicalCube cube = CubeFactory.eINSTANCE.createPhysicalCube();
            cube.setName(cubeName);
            cube.setSource(source);
            cube.getMeasureGroups().add(group);
            var connector = DimensionFactory.eINSTANCE.createDimensionConnector();
            connector.setDimension(dimension);
            cube.getDimensionConnectors().add(connector);
            catalog.getOwnedElement().addAll(List.of(level, hierarchy, dimension, cube));
        }
        return catalog;
    }

    private static Column column(String name) {
        Column column = RelationalFactory.eINSTANCE.createColumn();
        column.setName(name);
        column.setType(SQLSimpleTypes.Sql99.integerType());
        return column;
    }
}
