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

import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.BusinessDomain;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.BusinessnomenclatureFactory;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Concept;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Glossary;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Taxonomy;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Term;
import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.BusinessinformationFactory;
import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.Description;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.CoreFactory;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.ModelElement;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.TaggedValue;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.util.Packages;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ContainerKind;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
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
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.junit.jupiter.api.Test;

/**
 * A catalog's CWM model tells its knowledge, and the same records fed by hand are the same knowledge: the CWM way and
 * the API way meet in {@link CatalogKnowledge}.
 *
 * <pre>
 * catalog Harbour, schema harbour: table crossing (lake, passengers "Counted at the gangway.")
 *   cube Ferries: dimension Route (level Lake), measure Passengers
 *   domain Shipping
 *     taxonomy Travel: concept crossing (about Ferries)
 *       taxonomy Lakes: concept lake (about the level Lake)
 *   glossary Harbour words (en): passenger (about Passengers, names crossing), pax (abbreviation of passenger)
 *   description about-ferries (about Ferries) with the section timetable
 *   the caption Fähren of Ferries, which is no knowledge
 * </pre>
 */
class MappingKnowledgeTest {

    private static final BusinessnomenclatureFactory WORDS = BusinessnomenclatureFactory.eINSTANCE;
    private static final BusinessinformationFactory INFO = BusinessinformationFactory.eINSTANCE;

    private static final Target HARBOUR = Target.catalog("Harbour");
    private static final Target FERRIES = Target.cube("Ferries");
    private static final Target PASSENGERS = Target.in("Ferries", ElementType.MEASURE, "[Measures].[Passengers]");
    private static final Target LAKE = Target.in("Ferries", ElementType.LEVEL, "[Route].[Route].[Lake]");

    @Test
    void theCwmWayAndTheApiWayGiveTheSameKnowledge() {
        CatalogKnowledge read = MappingKnowledge.of(harbour());

        assertThat(read).as("the knowledge read from the CWM model against the same records fed by hand")
                .usingRecursiveComparison().ignoringCollectionOrder().isEqualTo(byHand());
    }

    @Test
    void theConnectorDescribesTheCatalogWithItsKnowledge() {
        Catalog harbour = harbour();

        assertThat(MappingConnector.describe(harbour).knowledge())
                .as("the knowledge of the catalog the connector describes").usingRecursiveComparison()
                .ignoringCollectionOrder().isEqualTo(MappingKnowledge.of(harbour));
    }

    @Test
    void aCaptionIsTheNameOfAnElementAndNoKnowledge() {
        assertThat(MappingKnowledge.of(harbour()).descriptions()).as("the descriptions read")
                .extracting(CatalogKnowledge.Description::type).doesNotContain(CwmHelper.TYPE_CAPTION);
    }

    @Test
    void aTermInAGlossaryOfAbbreviationsIsAnAbbreviation() {
        Catalog harbour = harbour();
        Glossary abbreviations = glossary("Abbreviations", "en");
        Term pier = term("pier", "A landing stage.");
        Term pr = term("pr.", null);
        pr.setPreferredTerm(pier);
        abbreviations.getOwnedElement().addAll(List.of(pier, pr));
        harbour.getOwnedElement().add(abbreviations);

        assertThat(MappingKnowledge.of(harbour).terms()).as("the terms of the glossary Abbreviations")
                .filteredOn(term -> "Abbreviations".equals(term.glossary()))
                .extracting(CatalogKnowledge.Term::id, CatalogKnowledge.Term::abbreviation)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("pier", true),
                        org.assertj.core.groups.Tuple.tuple("pr.", true));
    }

    @Test
    void aRemarkOnAColumnOfAnImportedSchemaIsFoundWithoutAFile() {
        Catalog harbour = harbour();
        harbour.eResource().getContents().clear();

        assertThat(MappingKnowledge.of(harbour).about(PASSENGERS)).as("what is said about the measure Passengers")
                .extracting(CatalogKnowledge.Found::id).contains("gangway");
    }

    @Test
    void descriptionsOfOneNameOrOfNoNameEachKeepAnIdOfTheirOwn() {
        Catalog harbour = harbour();
        PhysicalCube ferries = Packages.available(harbour, PhysicalCube.class).get(0);
        harbour.getOwnedElement().addAll(List.of(description("note", "remark", "First.", ferries),
                description("note", "remark", "Second.", ferries), description(null, "remark", "Third.", ferries)));

        CatalogKnowledge read = MappingKnowledge.of(harbour);

        assertThat(read.problems()).as("what the knowledge reports: only the containers nothing binds")
                .extracting(CatalogKnowledge.Problem::code).containsOnly("K15");
        assertThat(read.descriptions()).as("the remarks about the ferries")
                .filteredOn(d -> "remark".equals(d.type()) && !"harbour-note".equals(d.id()))
                .extracting(CatalogKnowledge.Description::body).containsExactly("First.", "Second.", "Third.");
        assertThat(MappingConnector.describe(harbour).knowledge().descriptions())
                .as("the descriptions of the catalog the connector describes").hasSize(read.descriptions().size());
    }

    @Test
    void aTermNamesOnlyTermsAndConceptsThatAreRead() {
        Catalog harbour = harbour();
        Glossary words = Packages.available(harbour, Glossary.class).get(0);
        Term passenger = (Term) words.getOwnedElement().get(0);
        passenger.getRelatedTerm().add(term("stowaway", "One on board who did not pay."));
        passenger.getConcept().add(concept("voyage", "A long trip.", harbour));

        CatalogKnowledge read = MappingKnowledge.of(harbour);

        assertThat(read.problems()).as("what the knowledge reports: only the containers nothing binds")
                .extracting(CatalogKnowledge.Problem::code).containsOnly("K15");
        assertThat(read.terms()).as("the term passenger").filteredOn(t -> "passenger".equals(t.id()))
                .singleElement().satisfies(t -> {
                    assertThat(t.related()).as("its related terms").isEmpty();
                    assertThat(t.concepts()).as("its concepts").containsExactly("crossing");
                });
    }

    @Test
    void aSynonymOfASynonymStandsForTheTermAtTheEndOfTheChain() {
        Catalog harbour = harbour();
        Glossary words = Packages.available(harbour, Glossary.class).get(0);
        Term pax = (Term) words.getOwnedElement().get(1);
        Term px = term("px", null);
        px.setPreferredTerm(pax);
        words.getOwnedElement().add(px);

        CatalogKnowledge read = MappingKnowledge.of(harbour);

        assertThat(read.problems()).as("what the knowledge reports: only the containers nothing binds")
                .extracting(CatalogKnowledge.Problem::code).containsOnly("K15");
        assertThat(read.terms()).as("the synonyms and what they stand for")
                .filteredOn(t -> t.preferred() != null)
                .extracting(CatalogKnowledge.Term::id, CatalogKnowledge.Term::preferred)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("pax", "passenger"),
                        org.assertj.core.groups.Tuple.tuple("px", "passenger"));
    }

    @Test
    void theCatalogSaysWhatAContainerNothingBindsCountsAs() {
        Catalog harbour = harbour();
        harbour.getTaggedValue().add(tagged(MappingKnowledge.UNBOUND, "hidden"));

        assertThat(MappingKnowledge.of(harbour).unbound()).as("the setting of the catalog")
                .isEqualTo(CatalogKnowledge.Unbound.HIDDEN);
    }

    /** The knowledge of the harbour, record by record, as a caller feeds it when it creates the catalog. */
    private static CatalogKnowledge byHand() {
        CatalogKnowledge.Builder knowledge = new CatalogKnowledge.Builder();
        knowledge.container(new CatalogKnowledge.Container("businessdomain:Shipping", ContainerKind.DOMAIN,
                "Shipping", null, null, List.of()));
        knowledge.container(new CatalogKnowledge.Container("taxonomy:Travel", ContainerKind.TAXONOMY, "Travel", null,
                "businessdomain:Shipping", List.of("crossing")));
        knowledge.concept(new CatalogKnowledge.Concept("crossing", "crossing", "A trip from one shore to the other.",
                null, null, "Travel", List.of()), FERRIES);
        knowledge.container(new CatalogKnowledge.Container("taxonomy:Lakes", ContainerKind.TAXONOMY, "Lakes", null,
                "taxonomy:Travel", List.of("lake")));
        knowledge.concept(new CatalogKnowledge.Concept("lake", "lake", "Water with a shore all around.", null, null,
                "Travel/Lakes", List.of()), LAKE);
        knowledge.container(new CatalogKnowledge.Container("glossary:Harbour words:en", ContainerKind.GLOSSARY,
                "Harbour words", "en", null, List.of("passenger", "pax")));
        knowledge.term(new CatalogKnowledge.Term("passenger", "passenger", "en", "Harbour words",
                "Someone who goes on board.", null, null, null, false, List.of(), List.of(), List.of("crossing")),
                PASSENGERS);
        knowledge.term(new CatalogKnowledge.Term("pax", "pax", "en", "Harbour words", null, null, null, "passenger",
                true, List.of(), List.of(), List.of()));
        knowledge.description(new CatalogKnowledge.Description("about-ferries", null, 0, "about-ferries",
                CwmHelper.TYPE_DOCUMENTATION, "en", "The ferries cross the lakes.", List.of()), FERRIES);
        knowledge.description(new CatalogKnowledge.Description("timetable", "about-ferries", 1, "timetable",
                CwmHelper.TYPE_DOCUMENTATION, "en", "They run from April to October.", List.of()));
        knowledge.description(new CatalogKnowledge.Description("gangway", null, 0, "gangway", "JDBC-REMARKS", "en",
                "Counted at the gangway.", List.of()));
        knowledge.throughItsMapping("gangway", PASSENGERS);
        knowledge.description(new CatalogKnowledge.Description("harbour-note", null, 0, "harbour-note", "remark",
                "en", "Ferries and nothing else.", List.of()), HARBOUR);
        return knowledge.build();
    }

    /** The harbour as its CWM model holds it, the catalog and its schema in one file. */
    private static Catalog harbour() {
        Column lake = column("lake");
        Column passengers = column("passengers");
        Table crossing = RelationalFactory.eINSTANCE.createTable();
        crossing.setName("crossing");
        crossing.getFeature().addAll(List.of(lake, passengers));
        Schema schema = RelationalFactory.eINSTANCE.createSchema();
        schema.setName("harbour");
        schema.getOwnedElement().add(crossing);
        schema.getOwnedElement().add(description("gangway", "JDBC-REMARKS", "Counted at the gangway.", passengers));
        TableSource source = SourceFactory.eINSTANCE.createTableSource();
        source.setTable(crossing);

        Level lakeLevel = LevelFactory.eINSTANCE.createLevel();
        lakeLevel.setName("Lake");
        lakeLevel.setColumn(lake);
        var hierarchy = HierarchyFactory.eINSTANCE.createExplicitHierarchy();
        hierarchy.setHasAll(true);
        hierarchy.setSource(source);
        hierarchy.getLevels().add(lakeLevel);
        var route = DimensionFactory.eINSTANCE.createStandardDimension();
        route.setName("Route");
        route.getHierarchies().add(hierarchy);
        SumMeasure measure = MeasureFactory.eINSTANCE.createSumMeasure();
        measure.setName("Passengers");
        measure.setColumn(passengers);
        MeasureGroup group = CubeFactory.eINSTANCE.createMeasureGroup();
        group.getMeasures().add(measure);
        PhysicalCube ferries = CubeFactory.eINSTANCE.createPhysicalCube();
        ferries.setName("Ferries");
        ferries.setSource(source);
        ferries.getMeasureGroups().add(group);
        var connector = DimensionFactory.eINSTANCE.createDimensionConnector();
        connector.setDimension(route);
        connector.setForeignKey(lake);
        ferries.getDimensionConnectors().add(connector);

        Catalog harbour = CatalogFactory.eINSTANCE.createCatalog();
        harbour.setName("Harbour");
        harbour.getImportedElement().add(schema);
        harbour.getOwnedElement().addAll(List.of(source, lakeLevel, hierarchy, route, ferries));

        Concept crossingConcept = concept("crossing", "A trip from one shore to the other.", ferries);
        Concept lakeConcept = concept("lake", "Water with a shore all around.", lakeLevel);
        Taxonomy lakes = WORDS.createTaxonomy();
        lakes.setName("Lakes");
        lakes.getOwnedElement().add(lakeConcept);
        Taxonomy travel = WORDS.createTaxonomy();
        travel.setName("Travel");
        travel.getOwnedElement().add(crossingConcept);
        travel.getSubtaxonomy().add(lakes);
        BusinessDomain shipping = WORDS.createBusinessDomain();
        shipping.setName("Shipping");
        shipping.getOwnedElement().add(travel);

        Glossary words = glossary("Harbour words", "en");
        Term passenger = term("passenger", "Someone who goes on board.");
        passenger.getModelElement().add(measure);
        passenger.getConcept().add(crossingConcept);
        Term pax = term("pax", null);
        pax.setPreferredTerm(passenger);
        pax.getTaggedValue().add(tagged(MappingKnowledge.KIND, MappingKnowledge.ABBREVIATION));
        words.getOwnedElement().addAll(List.of(passenger, pax));

        Description aboutFerries = description("about-ferries", CwmHelper.TYPE_DOCUMENTATION,
                "The ferries cross the lakes.", ferries);
        aboutFerries.getOwnedElement().add(description("timetable", CwmHelper.TYPE_DOCUMENTATION,
                "They run from April to October."));
        Description caption = description("ferries-de", CwmHelper.TYPE_CAPTION, "Fähren", ferries);
        caption.setLanguage("de");
        harbour.getOwnedElement().addAll(List.of(shipping, words, aboutFerries, caption,
                description("harbour-note", "remark", "Ferries and nothing else.", harbour)));

        XMIResourceImpl file = new XMIResourceImpl(URI.createURI("harbour.xmi"));
        file.getContents().addAll(List.of(harbour, schema));
        return harbour;
    }

    private static Column column(String name) {
        Column column = RelationalFactory.eINSTANCE.createColumn();
        column.setName(name);
        column.setType(SQLSimpleTypes.Sql99.integerType());
        return column;
    }

    private static Glossary glossary(String name, String language) {
        Glossary glossary = WORDS.createGlossary();
        glossary.setName(name);
        glossary.setLanguage(language);
        return glossary;
    }

    private static Term term(String name, String definition) {
        Term term = WORDS.createTerm();
        term.setName(name);
        term.setDefinition(definition);
        return term;
    }

    private static Concept concept(String name, String definition, ModelElement about) {
        Concept concept = WORDS.createConcept();
        concept.setName(name);
        concept.setDefinition(definition);
        concept.getModelElement().add(about);
        return concept;
    }

    private static Description description(String name, String type, String body, ModelElement... about) {
        Description description = INFO.createDescription();
        description.setName(name);
        description.setType(type);
        description.setLanguage("en");
        description.setBody(body);
        description.getModelElement().addAll(List.of(about));
        return description;
    }

    private static TaggedValue tagged(String tag, String value) {
        TaggedValue tagged = CoreFactory.eINSTANCE.createTaggedValue();
        tagged.setTag(tag);
        tagged.setValue(value);
        return tagged;
    }
}
