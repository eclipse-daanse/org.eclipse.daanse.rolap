/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.olap.evaluator.NativeEvaluatorFactory;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.nativize.RolapNativeRegistry;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/**
 * NON EMPTY crossjoins that run natively, and give what the interpreter gives. Each case runs the
 * query natively and with native crossjoins switched off, and compares the axes and the cells.
 */
@RolapContextTest(FoodmartTestInstance.class)
class NativeNonEmptyCrossJoinTest {

    static final String NAMES = "[Customers].[Customers].[Name]";
    static final String EDUCATION = "[Education Level].[Education Level].[Education Level]";

    /** What a result shows: per row the unique names of its members, then the values of its cells. */
    record Shown(List<List<String>> rows, List<Object> cells) {
    }

    static Shown shown(Result result) {
        List<List<String>> rows = new ArrayList<>();
        List<Object> cells = new ArrayList<>();
        int columns = result.getAxes()[0].getPositions().size();
        int r = 0;
        for (Position position : result.getAxes()[1].getPositions()) {
            List<String> names = new ArrayList<>();
            for (Member member : position) {
                names.add(member.getUniqueName());
            }
            rows.add(names);
            for (int c = 0; c < columns; c++) {
                cells.add(result.getCell(new int[] { c, r }).getValue());
            }
            r++;
        }
        return new Shown(rows, cells);
    }

    /** Runs the query natively and interpreted; answers whether the native run found a native evaluator. */
    static boolean nativeAndAsInterpreted(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        RolapNativeRegistry registry = Star.of(connection.getCatalog()).nativeRegistry();
        AtomicInteger found = new AtomicInteger();
        registry.setListener(new NativeEvaluatorFactory.Listener() {
            @Override
            public void foundEvaluator(NativeEvaluatorFactory.NativeEvent e) {
                found.incrementAndGet();
            }

            @Override
            public void foundInCache(NativeEvaluatorFactory.TupleEvent e) {
            }

            @Override
            public void executingSql(NativeEvaluatorFactory.TupleEvent e) {
            }
        });
        Shown asNative;
        try {
            asNative = shown(connection.execute(connection.parseQuery(mdx)));
        } finally {
            registry.setListener(null);
        }
        AbstractBasicContext<?> basic = (AbstractBasicContext<?>) context;
        basic.putConfigValue(ConfigConstants.ENABLE_NATIVE_CROSS_JOIN, false);
        Shown interpreted;
        try {
            interpreted = shown(connection.execute(connection.parseQuery(mdx)));
        } finally {
            basic.removeConfigValue(ConfigConstants.ENABLE_NATIVE_CROSS_JOIN);
        }
        assertThat(asNative.rows()).as("the rows of " + mdx).isEqualTo(interpreted.rows());
        assertThat(asNative.cells()).as("the cells of " + mdx).isEqualTo(interpreted.cells());
        assertThat(asNative.rows()).as("a case with rows").isNotEmpty();
        return found.get() > 0;
    }

    // ---- S1: the operator * is a crossjoin -------------------------------------------------------------------

    @Test
    void theStarOfTwoLevelsRunsNatively(Context<?> context) {
        assertThat(nativeAndAsInterpreted(context, "SELECT {[Measures].[Store Sales]} ON 0, NON EMPTY {" + NAMES
                + ".Members * " + EDUCATION + ".Members} ON 1 FROM [Sales]")).isTrue();
    }

    @Test
    void theStarOfThreeLevelsRunsNatively(Context<?> context) {
        assertThat(nativeAndAsInterpreted(context, "SELECT {[Measures].[Unit Sales]} ON 0, NON EMPTY"
                + " [Gender].[Gender].[Gender].Members * [Marital Status].[Marital Status].[Marital Status].Members * "
                + EDUCATION + ".Members ON 1 FROM [Sales]")).isTrue();
    }

    /** The operator takes a member for a set; whatever runs, it gives what the interpreter gives. */
    @Test
    void aMemberOnOneSideOfTheStarGivesWhatTheInterpreterGives(Context<?> context) {
        nativeAndAsInterpreted(context, "SELECT {[Measures].[Unit Sales]} ON 0, NON EMPTY"
                + " [Gender].[Gender].[F] * " + EDUCATION + ".Members ON 1 FROM [Sales]");
    }

    // ---- S2: ALLMEMBERS of a level without calculated members is its Members -----------------------------------

    @Test
    void allMembersOfTwoLevelsRunNatively(Context<?> context) {
        assertThat(nativeAndAsInterpreted(context, "SELECT {[Measures].[Store Sales]} ON 0, NON EMPTY NonEmptyCrossJoin("
                + NAMES + ".ALLMEMBERS, " + EDUCATION + ".ALLMEMBERS) ON 1 FROM [Sales]")).isTrue();
        assertThat(nativeAndAsInterpreted(context, "SELECT {[Measures].[Store Sales]} ON 0, NON EMPTY {" + NAMES
                + ".ALLMEMBERS * " + EDUCATION + ".ALLMEMBERS} ON 1 FROM [Sales]")).isTrue();
    }

    /** A calculated member on the level is in ALLMEMBERS; SQL cannot give it, so the interpreter does. */
    @Test
    void allMembersOfALevelWithACalculatedMemberStayWithTheInterpreter(Context<?> context) {
        // under the All member: a calculated member of the level Education Level, so in its ALLMEMBERS
        String mdx = "WITH MEMBER [Education Level].[Education Level].[All Education Levels].[Some College or More] AS"
                + " Aggregate({[Education Level].[Education Level].[Partial College],"
                + " [Education Level].[Education Level].[Bachelors Degree]})"
                + " SELECT {[Measures].[Unit Sales]} ON 0, NON EMPTY {[Gender].[Gender].[Gender].Members * "
                + EDUCATION + ".ALLMEMBERS} ON 1 FROM [Sales]";
        assertThat(nativeAndAsInterpreted(context, mdx)).isFalse();
        Connection connection = context.getConnectionWithDefaultRole();
        assertThat(shown(connection.execute(connection.parseQuery(mdx))).rows())
                .anySatisfy(row -> assertThat(row.get(1)).endsWith("[Some College or More]"));
    }

    // ---- S3: a measure that navigates a hierarchy reads natively over it, and the cells check the tuples ----------

    static final String PROFIT = "{[Measures].[Profit], [Measures].[Profit Growth]}";

    /**
     * Profit Growth reads Profit at Time.PrevMember: the native read leaves Time open and the cells decide. The
     * navigation stays inside what is read, so the measure is empty where the read finds no facts.
     */
    @Test
    void aMeasureOverThePreviousPeriodRunsNativelyAndKeepsItsRows(Context<?> context) {
        assertThat(nativeAndAsInterpreted(context, "SELECT " + PROFIT + " ON 0, NON EMPTY {" + NAMES + ".Members * "
                + EDUCATION + ".Members} ON 1 FROM [Sales]")).isTrue();
    }

    /**
     * A literal beside the measure over the previous period has a value outside every read: with it the interpreter
     * decides, though Time is read whole; without it the same rows are read natively.
     */
    @Test
    void aLiteralBesideTheMeasureOverThePreviousPeriodStaysWithTheInterpreter(Context<?> context) {
        String rows = " ON 0, NON EMPTY {[Gender].[Gender].[Gender].Members * " + EDUCATION + ".Members} ON 1 FROM [Sales]";
        assertThat(nativeAndAsInterpreted(context, "SELECT " + PROFIT + rows)).isTrue();
        assertThat(nativeAndAsInterpreted(context, "WITH MEMBER [Measures].[One] AS 1"
                + " SELECT {[Measures].[Profit], [Measures].[Profit Growth], [Measures].[One]}" + rows)).isFalse();
    }

    /**
     * In 1998 FoodMart has no facts; Profit Growth is (empty - Profit 1997) / Profit 1997 = -1 for every customer who
     * bought in 1997. A read restricted to 1998 finds no row -- the native read must leave Time open.
     */
    @Test
    void aYearWithoutFactsStillShowsTheRowsThePreviousYearGivesAValue(Context<?> context) {
        nativeAndAsInterpreted(context, "SELECT " + PROFIT + " ON 0, NON EMPTY {" + NAMES + ".Members * " + EDUCATION
                + ".Members} ON 1 FROM [Sales] WHERE [Time].[Time].[1998]");
    }

    /**
     * Outside an axis there is no filter after the cells: the native set, checked against the cells, has to be exact.
     * Without a member of another hierarchy in the cell's context, so that both readings of that context agree.
     */
    @Test
    void aCountOverANonEmptyCrossJoinGivesWhatTheInterpreterGives(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        String mdx = "WITH MEMBER [Measures].[Pairs] AS Count(NonEmptyCrossJoin(" + NAMES + ".Members, " + EDUCATION
                + ".Members)) SELECT {[Measures].[Pairs], [Measures].[Profit Growth]} ON 0 FROM [Sales]";
        Object asNative = connection.execute(connection.parseQuery(mdx)).getCell(new int[] { 0 }).getValue();
        AbstractBasicContext<?> basic = (AbstractBasicContext<?>) context;
        basic.putConfigValue(ConfigConstants.ENABLE_NATIVE_CROSS_JOIN, false);
        try {
            Object interpreted = connection.execute(connection.parseQuery(mdx)).getCell(new int[] { 0 }).getValue();
            assertThat(asNative).isEqualTo(interpreted).isEqualTo(5581);
        } finally {
            basic.removeConfigValue(ConfigConstants.ENABLE_NATIVE_CROSS_JOIN);
        }
    }

    /**
     * Open: NonEmptyCrossJoin inside a cell's formula under a member of another hierarchy (Gender F on the
     * rows). The interpreter replaces that member by All (CrossJoinFunDef.nonEmptyList, Mondrian's table) and counts
     * 5 581 pairs in every row; the native read restricts to the cell's context and counts 2 755 for F. The same split
     * stands without the measure over the previous period, with Store Sales as the measure.
     */
    @Disabled("NonEmptyCrossJoin in a cell -- the cell's context or All")
    @Test
    void aNonEmptyCrossJoinInACellReadsTheContextOfTheCellTheSameWayBothWays(Context<?> context) {
        nativeAndAsInterpreted(context, "WITH MEMBER [Measures].[Pairs] AS Count(NonEmptyCrossJoin(" + NAMES
                + ".Members, " + EDUCATION + ".Members))"
                + " SELECT {[Measures].[Pairs], [Measures].[Store Sales]} ON 0,"
                + " NON EMPTY [Gender].[Gender].[Gender].Members ON 1 FROM [Sales]");
    }

    /**
     * A measure that navigates a hierarchy the crossjoin enumerates: January 1998 has no facts, but its previous month
     * gives it a value. A read joined to the facts misses it, so this stays with the interpreter.
     */
    @Test
    void aMeasureNavigatingAnEnumeratedHierarchyStaysWithTheInterpreter(Context<?> context) {
        assertThat(nativeAndAsInterpreted(context, "WITH MEMBER [Measures].[Last Month] AS"
                + " ([Measures].[Unit Sales], [Time].[Time].PrevMember)"
                + " SELECT {[Measures].[Last Month]} ON 0, NON EMPTY {[Time].[Time].[Month].Members * " + EDUCATION
                + ".Members} ON 1 FROM [Sales]")).isFalse();
    }

    /** A measure that names a fixed member of another hierarchy stays with the interpreter. */
    @Test
    void aMeasureOverAFixedYearStaysWithTheInterpreter(Context<?> context) {
        assertThat(nativeAndAsInterpreted(context, "WITH MEMBER [Measures].[Profit 1997] AS"
                + " ([Measures].[Profit], [Time].[Time].[1997])"
                + " SELECT {[Measures].[Profit 1997]} ON 0, NON EMPTY {" + NAMES + ".Members * " + EDUCATION
                + ".Members} ON 1 FROM [Sales] WHERE [Time].[Time].[1998]")).isFalse();
    }
}
