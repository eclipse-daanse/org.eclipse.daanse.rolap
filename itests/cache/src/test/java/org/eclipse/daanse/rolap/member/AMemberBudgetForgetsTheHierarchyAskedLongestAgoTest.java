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
package org.eclipse.daanse.rolap.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.daanse.rolap.testkit.assertions.Mdx.executeQuery;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.runtime.MemberBudget;
import org.eclipse.daanse.olap.runtime.RuntimeCatalog;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapConfig;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * The SQL family keeps the member budget of the runtime catalog: with a limit of three members, Gender (F, M)
 * and Marital Status (M, S) do not fit together, so the query on Marital Status ends with Gender forgotten; the next
 * query on Gender reads it again, and a member a result held is {@code equals} to the one read again.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AMemberBudgetForgetsTheHierarchyAskedLongestAgoTest {

    private static final String GENDERS = "select [Gender].[Gender].Children on 0 from [Sales]";
    private static final String MARITAL = "select [Marital Status].[Marital Status].Children on 0 from [Sales]";

    @Test
    @RolapConfig(key = ConfigConstants.MEMBER_LIST_CACHE_MAX_WEIGHT, value = "3", type = Integer.class)
    void theHierarchyAskedLongestAgoIsReadAgain(Context<?> foodMartContext) {
        Connection connection = foodMartContext.getConnectionWithDefaultRole();
        Result genders = executeQuery(connection, GENDERS);
        Member female = genders.getAxes()[0].getPositions().get(0).get(0);
        MemberBudget budget = ((RuntimeCatalog) connection.getCatalog()).memberBudget();
        long before = budget.forgottenByBudget();

        executeQuery(connection, MARITAL);
        assertThat(budget.forgottenByBudget()).as("Gender, asked longer ago, is forgotten").isGreaterThan(before);
        assertThat(budget.loaded()).isLessThanOrEqualTo(3);

        Member femaleAgain = executeQuery(connection, GENDERS).getAxes()[0].getPositions().get(0).get(0);
        assertThat(femaleAgain.getName()).isEqualTo("F");
        assertThat(femaleAgain).isNotSameAs(female).isEqualTo(female);
    }

    @Test
    void withTheDefaultLimitNothingIsForgotten(Context<?> foodMartContext) {
        Connection connection = foodMartContext.getConnectionWithDefaultRole();
        // the catalog may be pooled across tests: count what these queries forget
        MemberBudget budget = ((RuntimeCatalog) connection.getCatalog()).memberBudget();
        long before = budget.forgottenByBudget();
        executeQuery(connection, GENDERS);
        executeQuery(connection, MARITAL);
        assertThat(budget.forgottenByBudget()).isEqualTo(before);
    }
}
