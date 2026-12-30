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
package org.eclipse.daanse.rolap.testkit.core;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.Olap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * A ROLAP context holds a catalog that names no compatibility to the one it has in force (catalogCompatibility): under
 * ssas-multidimensional a measure named with a dot is the context's error as soon as it reads the catalog, as Analysis
 * Services refuses the name.
 */
class AContextHoldsItsCatalogsToACompatibilityTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    @Test
    void aCatalogThatNamesNoneIsHeldToTheContexts() throws Exception {
        ActiveDatabase db = DATABASES.activate("rolap-catalog-compatibility");
        TestContext context = new TestContext(db.connectionPool(), db.dialect(), CatalogDescriptionSupplier.of(
                Olap.catalog("Shop").cube("Sales", c -> c.dimension("Geo", d -> d.hierarchy(h -> h.level("City")))
                        .measure("Percentile disc 0.25")).build()));
        try {
            context.putConfigValue(ConfigConstants.CATALOG_COMPATIBILITY, "ssas-multidimensional");
            assertThatThrownBy(context::getCatalogDescription).isInstanceOf(OlapRuntimeException.class)
                    .hasMessageContaining("measure Percentile disc 0.25")
                    .hasMessageContaining("cannot contain any of the following characters");
        } finally {
            context.deactivate(Map.of());
        }
    }
}
