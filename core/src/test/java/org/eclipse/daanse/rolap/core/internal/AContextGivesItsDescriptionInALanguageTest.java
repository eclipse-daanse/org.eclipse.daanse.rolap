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
*   SmartCity Jena - initial
*   Stefan Bischof (bipolis.org) - initial
*/
package org.eclipse.daanse.rolap.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;

import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.util.Descriptions;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper;
import org.junit.jupiter.api.Test;

/** A context gives its catalog's description in the language asked for, from a description or from a mapping. */
class AContextGivesItsDescriptionInALanguageTest {

    @Test
    void fromADescription() {
        BasicContext context = new BasicContext();
        context.setCatalogDescriptionSupplier(CatalogDescriptionSupplier.of(Olap.catalog("Shop")
                .description("What a shop sold.").description(Locale.GERMAN, "Was ein Laden verkaufte.").build()));

        assertThat(context.getDescription(Locale.GERMANY)).as("asked in German, as in Germany")
                .contains("Was ein Laden verkaufte.");
        assertThat(context.getDescription(Locale.FRENCH)).as("asked in a language it has no text in")
                .contains("What a shop sold.");
    }

    @Test
    void fromAMapping() {
        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("Shop");
        Descriptions.describe(catalog, CwmHelper.TYPE_DOCUMENTATION, CwmHelper.LANGUAGE_NEUTRAL, "What a shop sold.");
        Descriptions.describe(catalog, CwmHelper.TYPE_DOCUMENTATION, "de", "Was ein Laden verkaufte.");
        BasicContext context = new BasicContext();
        context.setCatalogMappingSupplier(() -> catalog);

        assertThat(context.getDescription(Locale.GERMANY)).as("asked in German, as in Germany")
                .contains("Was ein Laden verkaufte.");
        assertThat(context.getDescription(Locale.FRENCH)).as("asked in a language it has no text in")
                .contains("What a shop sold.");
        assertThat(context.getDescription()).as("asked without a language").contains("What a shop sold.");
    }
}
