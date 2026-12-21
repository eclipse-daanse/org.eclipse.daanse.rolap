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
package org.eclipse.daanse.rolap.source;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.execution.ExecutionContext;
import org.eclipse.daanse.olap.provider.api.spi.HierarchyRef;
import org.eclipse.daanse.olap.provider.api.spi.LevelRef;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.eclipse.daanse.rolap.common.catalog.SqlCatalogBinding;
import org.eclipse.daanse.rolap.common.connection.AbstractRolapConnection;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A client's metadata request (DISCOVER_CSDL_METADATA of Power BI) asks how many members a level has while no query
 * runs. The star's member source counts them under an execution of the catalog's own, as it reads a level's members:
 * the countries of FoodMart's stores are three.
 */
@RolapContextTest(FoodmartTestInstance.class)
class TheMembersOfALevelAreCountedOutsideAQueryTest {

    @Test
    void theCountriesOfTheStoresAreCountedWithoutAQuery(Context<?> context) {
        AbstractRolapConnection connection = (AbstractRolapConnection) context.getConnectionWithDefaultRole();
        SqlCatalogBinding bound = SqlCatalogBinding.bind((RolapContext) context, new ConnectionProps(),
                connection.sqlCatalog().getKey());
        try {
            assertThat(ExecutionContext.currentOrNull()).as("the execution of a query").isNull();
            LevelRef countries = new LevelRef(new HierarchyRef("Sales", "Store", "Store"), "Store Country");
            assertThat(bound.memberSource().levelCardinality(countries)).as("the countries of the stores")
                    .hasValue(3);
        } finally {
            bound.finalCleanUpKeepingSegments();
        }
    }
}
