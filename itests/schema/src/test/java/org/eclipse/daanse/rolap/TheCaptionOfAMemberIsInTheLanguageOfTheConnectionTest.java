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

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Locale;

import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.util.Descriptions;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.ModelElement;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.itests.utils.EmfUtil;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.CatalogSupplier;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartDatabaseSupplier;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.impl.CatalogImpl;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;
import org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper;
import org.eclipse.daanse.rolap.testkit.junit.api.DbScope;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.eclipse.daanse.test.FoodmartData;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.Test;

/**
 * FoodMart's Unit Sales with a French caption, as a mapping says one -- a CWM description of the caption type in the
 * language fr, which the connector reads as the measure's translation: under a French connection Member_Caption is
 * the French caption, the name stays Unit Sales, as Analysis Services answers.
 */
class TheCaptionOfAMemberIsInTheLanguageOfTheConnectionTest {

    /** FoodMart with a French caption at the Unit Sales of Sales. */
    public static class FrenchUnitSales implements CatalogMappingSupplier {

        private final CatalogImpl catalog;

        public FrenchUnitSales(Catalog given) {
            EcoreUtil.Copier copier = EmfUtil.copier((CatalogImpl) given);
            this.catalog = (CatalogImpl) copier.get(given);
            Descriptions.describe((ModelElement) copier.get(CatalogSupplier.MEASURE_UNIT_SALES), CwmHelper.TYPE_CAPTION,
                    "fr", "Ventes en unit\u00e9s");
        }

        @Override
        public Catalog get() {
            return catalog;
        }
    }

    private static Result run(Context<?> context, Locale locale) {
        Connection connection = context.getConnection(new ConnectionProps(List.of("Administrator"), locale));
        return connection.execute(connection.parseQuery("WITH MEMBER [Measures].[C] AS [Measures].[Unit Sales]"
                + ".Member_Caption MEMBER [Measures].[N] AS [Measures].[Unit Sales].Name"
                + " SELECT {[Measures].[C], [Measures].[N]} ON 0 FROM [Sales]"));
    }

    @Test
    @RolapContextTest(catalog = { CatalogSupplier.class, FrenchUnitSales.class },
            database = FoodmartDatabaseSupplier.class, data = FoodmartData.class, dbScope = DbScope.PER_TEST)
    void theCaptionIsFrenchUnderAFrenchConnectionTheNameIsNot(Context<?> context) {
        Result french = run(context, Locale.CANADA_FRENCH);
        assertEquals("Ventes en unit\u00e9s", french.getCell(new int[] { 0 }).getValue());
        assertEquals("Unit Sales", french.getCell(new int[] { 1 }).getValue());
        assertEquals("Unit Sales", run(context, Locale.ENGLISH).getCell(new int[] { 0 }).getValue());
    }
}
