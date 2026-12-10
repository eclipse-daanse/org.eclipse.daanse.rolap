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
package org.eclipse.daanse.rolap;

import java.net.URL;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.BusinessnomenclatureFactory;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Concept;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Glossary;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Taxonomy;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Term;
import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.BusinessinformationFactory;
import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.Description;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.ModelElement;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.util.Packages;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.olap.check.runtime.api.OlapCheckSuiteSupplier;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
import org.eclipse.daanse.rolap.mapping.instance.api.CatalogTestInstance;
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessRole;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.ColumnBaseMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ExplicitHierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;
import org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper;

/**
 * The two stores of {@link DefaultAccessRoleCatalog} with what their model writes about them:
 *
 * <pre>
 * remark       shop-note      about the catalog      "Two stores, one in Jena and one in Munich."
 * documentation about-sales   about the cube Sales   "What the stores sold."  with the section till
 * JDBC-REMARKS till-amount    about the column sales.amount, so through the mapping about [Measures].[Amount]
 * glossary Shop words (en)    turnover about [Measures].[Amount], town about [Store].[Store].[City],
 *                             takings, a synonym of turnover
 * taxonomy Retail             sale about the cube Sales
 * </pre>
 */
final class KnowledgeCatalog {

    static final Target CATALOG = Target.catalog("DefaultAccessRole");
    static final Target SALES = Target.cube(DefaultAccessRoleCatalog.CUBE);
    static final Target AMOUNT = Target.in(DefaultAccessRoleCatalog.CUBE, ElementType.MEASURE,
            "[Measures].[Amount]");
    static final Target CITY = Target.in(DefaultAccessRoleCatalog.CUBE, ElementType.LEVEL,
            "[Store].[Store].[City]");

    private KnowledgeCatalog() {
    }

    /** {@code Guest}, who sees no cube, is the default role; {@code Analyst} sees all. */
    public static final class GuestByDefault extends Base {
        @Override
        public String name() {
            return "KnowledgeCatalog.GuestByDefault";
        }

        @Override
        public CatalogMappingSupplier mappingSupplier() {
            return () -> {
                Catalog catalog = written(DefaultAccessRoleCatalog.catalog());
                catalog.setDefaultAccessRole(catalog.getOwnedElement().stream().filter(AccessRole.class::isInstance)
                        .map(AccessRole.class::cast).filter(r -> DefaultAccessRoleCatalog.GUEST.equals(r.getName()))
                        .findFirst().orElseThrow());
                return catalog;
            };
        }
    }

    /** A catalog without roles, as a server without security serves it: every caller sees all. */
    public static final class WithoutRoles extends Base {
        @Override
        public String name() {
            return "KnowledgeCatalog.WithoutRoles";
        }

        @Override
        public CatalogMappingSupplier mappingSupplier() {
            return () -> {
                Catalog catalog = written(DefaultAccessRoleCatalog.catalog());
                catalog.getOwnedElement().removeIf(AccessRole.class::isInstance);
                return catalog;
            };
        }
    }

    private abstract static class Base implements CatalogTestInstance {
        @Override
        public OlapCheckSuiteSupplier checkSuiteSupplier() {
            return null;
        }

        @Override
        public Map<String, URL> csvResources() {
            Map<String, URL> csv = new LinkedHashMap<>();
            csv.put("store", DefaultAccessRoleCatalog.class.getResource("defaultaccessroletest/data/store.csv"));
            csv.put("sales", DefaultAccessRoleCatalog.class.getResource("defaultaccessroletest/data/sales.csv"));
            return csv;
        }
    }

    /** The catalog with what its model writes about it, as listed above. */
    private static Catalog written(Catalog catalog) {
        PhysicalCube sales = Packages.available(catalog, PhysicalCube.class).get(0);
        ColumnBaseMeasure amount = (ColumnBaseMeasure) sales.getMeasureGroups().get(0).getMeasures().get(0);
        Level city = ((ExplicitHierarchy) sales.getDimensionConnectors().get(0).getDimension().getHierarchies()
                .get(0)).getLevels().get(0);
        Schema schema = Packages.available(catalog, Schema.class).get(0);

        Description aboutSales = description("about-sales", CwmHelper.TYPE_DOCUMENTATION, "What the stores sold.",
                sales);
        aboutSales.getOwnedElement().add(description("till", CwmHelper.TYPE_DOCUMENTATION,
                "Each sale is counted at the till."));
        schema.getOwnedElement().add(description("till-amount", "JDBC-REMARKS", "Amount at the till, in euros.",
                amount.getColumn()));

        BusinessnomenclatureFactory words = BusinessnomenclatureFactory.eINSTANCE;
        Glossary shopWords = words.createGlossary();
        shopWords.setName("Shop words");
        shopWords.setLanguage("en");
        Term turnover = term("turnover", "What the stores take in.", amount);
        Term takings = term("takings", null);
        takings.setPreferredTerm(turnover);
        shopWords.getOwnedElement().addAll(List.of(turnover, term("town", "The place a store stands in.", city),
                takings));
        Taxonomy retail = words.createTaxonomy();
        retail.setName("Retail");
        Concept sale = words.createConcept();
        sale.setName("sale");
        sale.setDefinition("Goods given for money.");
        sale.getModelElement().add(sales);
        retail.getOwnedElement().add(sale);

        catalog.getOwnedElement().addAll(List.of(description("shop-note", "remark",
                "Two stores, one in Jena and one in Munich.", catalog), aboutSales, shopWords, retail));
        return catalog;
    }

    private static Term term(String name, String definition, ModelElement... about) {
        Term term = BusinessnomenclatureFactory.eINSTANCE.createTerm();
        term.setName(name);
        term.setDefinition(definition);
        term.getModelElement().addAll(List.of(about));
        return term;
    }

    private static Description description(String name, String type, String body, ModelElement... about) {
        Description description = BusinessinformationFactory.eINSTANCE.createDescription();
        description.setName(name);
        description.setType(type);
        description.setLanguage("en");
        description.setBody(body);
        description.getModelElement().addAll(List.of(about));
        return description;
    }
}
