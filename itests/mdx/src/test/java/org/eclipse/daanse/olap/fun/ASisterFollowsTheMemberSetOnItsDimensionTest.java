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
package org.eclipse.daanse.olap.fun;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * CurrentMember of one of FoodMart's two Time hierarchies follows the member set on the other, as far as the rows of
 * time_by_day determine it (7a, q78b): a week lies in one year, so under a week
 * of 1998 the Time hierarchy, which has no All member and stands at 1997 by default, is at 1998; a week does not lie
 * in one quarter (week 15 of 1997 spans Q1 and Q2), so it follows no further. A quarter lies in one year, not in one
 * week: under Q2 the Weekly hierarchy stands at 1997.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ASisterFollowsTheMemberSetOnItsDimensionTest {

    private static String here(Context<?> context, String hierarchy, String where) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("WITH MEMBER [Measures].[Here] AS " + hierarchy
                + ".CurrentMember.UniqueName SELECT {[Measures].[Here]} ON 0 FROM [Sales] WHERE " + where));
        return (String) result.getCell(new int[] { 0 }).getValue();
    }

    @Test
    void underAWeekTheTimeHierarchyStandsAtItsYear(Context<?> context) {
        assertEquals("[Time].[Time].[1998]", here(context, "[Time].[Time]", "[Time].[Weekly].[1998].[20]"));
    }

    @Test
    void underAQuarterTheWeeklyHierarchyStandsAtItsYear(Context<?> context) {
        assertEquals("[Time].[Weekly].[1997]", here(context, "[Time].[Weekly]", "[Time].[Time].[1997].[Q2]"));
    }

    /** With the switch off the hierarchies stand at their defaults, as Mondrian answers. */
    @Test
    void withTheSwitchOffNothingFollows(Context<?> context) {
        AbstractBasicContext<?> basic = (AbstractBasicContext<?>) context;
        basic.putConfigValue(ConfigConstants.AUTO_EXISTS, false);
        try {
            assertEquals("[Time].[Time].[1997]", here(context, "[Time].[Time]", "[Time].[Weekly].[1998].[20]"));
        } finally {
            basic.removeConfigValue(ConfigConstants.AUTO_EXISTS);
        }
    }
}
