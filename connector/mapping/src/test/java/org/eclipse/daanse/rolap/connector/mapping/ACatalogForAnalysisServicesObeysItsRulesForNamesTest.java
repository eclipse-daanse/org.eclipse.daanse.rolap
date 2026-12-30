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
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.util.List;

import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.CoreFactory;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.TaggedValue;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.olap.findings.FindingException;
import org.eclipse.daanse.olap.metadata.DescriptionRules;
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
 * A mapping catalog that says it is meant for Analysis Services multidimensional -- the tagged value
 * daanse:compatibility -- obeys that server's rules for names: a measure named with a dot is refused, in AMO's words.
 * Without the tag the same name is valid.
 */
class ACatalogForAnalysisServicesObeysItsRulesForNamesTest {

    @Test
    void underTheTagAMeasureWithADotIsRefused() {
        Catalog mapping = catalogWithAMeasureNamed("Percentile disc 0.25");
        TaggedValue tag = CoreFactory.eINSTANCE.createTaggedValue();
        tag.setTag("daanse:compatibility");
        tag.setValue("ssas-multidimensional");
        mapping.getTaggedValue().add(tag);

        FindingException blamed = catchThrowableOfType(FindingException.class,
                () -> MappingConnector.describe(mapping));

        assertThat(blamed).as("the refusal").isNotNull();
        assertThat(blamed.findings()).as("the findings").anyMatch(finding -> finding.rule()
                .equals(DescriptionRules.M006.id()) && finding.place().text().endsWith("/ measure Percentile disc 0.25")
                && finding.message().startsWith("The 'Name' property cannot contain any of the following characters"));
    }

    @Test
    void withoutTheTagTheNameIsValid() {
        assertThat(MappingConnector.describe(catalogWithAMeasureNamed("Percentile disc 0.25")).cubes().get(0)
                .measureNames()).contains("Percentile disc 0.25");
    }

    /** A cube over one fact table with one measure of that name. */
    private static Catalog catalogWithAMeasureNamed(String name) {
        Column value = RelationalFactory.eINSTANCE.createColumn();
        value.setName("VALUE");
        value.setType(SQLSimpleTypes.Sql99.integerType());
        Table fact = RelationalFactory.eINSTANCE.createTable();
        fact.setName("Fact");
        fact.getFeature().addAll(List.of(value));
        Schema schema = RelationalFactory.eINSTANCE.createSchema();
        schema.setName("S");
        schema.getOwnedElement().add(fact);
        TableSource source = SourceFactory.eINSTANCE.createTableSource();
        source.setTable(fact);

        SumMeasure measure = MeasureFactory.eINSTANCE.createSumMeasure();
        measure.setName(name);
        measure.setColumn(value);
        MeasureGroup group = CubeFactory.eINSTANCE.createMeasureGroup();
        group.getMeasures().add(measure);
        PhysicalCube cube = CubeFactory.eINSTANCE.createPhysicalCube();
        cube.setName("Sales");
        cube.setSource(source);
        cube.getMeasureGroups().add(group);

        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("C");
        catalog.getImportedElement().add(schema);
        catalog.getOwnedElement().addAll(List.of(source, cube));
        return catalog;
    }
}
