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
package org.eclipse.daanse.rolap.common.sqlbuild.route;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.olap.runtime.RuntimeMember;
import org.eclipse.daanse.rolap.common.binding.Bound;
import org.eclipse.daanse.rolap.common.binding.BoundLevels;
import org.eclipse.daanse.rolap.common.constraint.DefaultMemberChildrenConstraint;
import org.eclipse.daanse.rolap.common.sql.ContributionResult;
import org.eclipse.daanse.rolap.common.sql.MemberChildrenConstraint;
import org.eclipse.daanse.rolap.common.sqlbuild.DescribedForTests;
import org.eclipse.daanse.rolap.element.RolapColumn;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.sql.dialect.db.common.AnsiDialect;
import org.eclipse.daanse.sql.model.type.Datatype;
import org.eclipse.daanse.sql.statement.render.DialectSqlRenderer;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * Pins the member-children routing decisions: a mapper-supported level with a translating,
 * dimension-only constraint routes to the authoritative build (whose rendered SQL is pinned); a
 * constraint that does not translate routes to the defensive {@link
 * MemberChildrenRouter.Route.Throw} carrying the reason.
 */
class MemberChildrenRouterTest {

    /** (all) &gt; Country &gt; State Province (unique) &gt; City on the single table customer. */
    private static List<Bound.BoundLevel> customerLevels() {
        TableSource customerSource =
            mock(TableSource.class);
        when(customerSource.getAlias()).thenReturn("customer");
        NamedColumnSet ncs =
            mock(NamedColumnSet.class);
        when(ncs.getName()).thenReturn("customer");
        when(customerSource.getTable()).thenReturn(ncs);

        Bound.BoundHierarchy hierarchy = Bound.hierarchy();
        { var described = DescribedForTests.of(customerSource); Mockito.lenient().when(hierarchy.relation()).thenReturn(described); Mockito.lenient().when(hierarchy.relation()).thenReturn(described); }
        when(hierarchy.getUniqueName()).thenReturn("[Customer]");
        when(hierarchy.getDimension()).thenReturn(mock(Dimension.class));
        List<Bound.BoundLevel> levels = new ArrayList<>();
        doReturn(levels).when(hierarchy).getLevels();
        levels.add(level(hierarchy, "(All)", 0, null,
            BoundLevels.ALL | BoundLevels.UNIQUE));
        levels.add(level(hierarchy, "Country", 1, new RolapColumn("customer", "country"),
            BoundLevels.UNIQUE));
        levels.add(level(hierarchy, "State Province", 2,
            new RolapColumn("customer", "state_province"), BoundLevels.UNIQUE));
        levels.add(level(hierarchy, "City", 3, new RolapColumn("customer", "city"), 0));
        return levels;
    }

    private static Bound.BoundLevel level(Bound.BoundHierarchy hierarchy, String name, int depth,
            SqlExpression keyExp, int flags) {
        Bound.BoundLevel level =
            BoundLevels.level(hierarchy, name, depth, keyExp, null, flags);
        Mockito.lenient().when(level.keyDatatype()).thenReturn(Datatype.VARCHAR);
        return level;
    }

    /** A [State Province] parent whose children ([City]) are read. */
    private static RuntimeMember stateParent(List<Bound.BoundLevel> levels) {
        RuntimeMember parent = mock(RuntimeMember.class);
        doReturn(levels.get(2)).when(parent).getLevel();
        when(parent.getKey()).thenReturn("CA");
        when(parent.isAll()).thenReturn(false);
        when(parent.isNull()).thenReturn(false);
        when(parent.getParentMember()).thenReturn(null);
        return parent;
    }

    @Test
    void dimensionOnlyConstraintRoutesToAuthoritativeBuild() {
        List<Bound.BoundLevel> levels = customerLevels();
        Bound.BoundHierarchy hierarchy = (Bound.BoundHierarchy) levels.get(0).getHierarchy();
        MemberChildrenRouter.Route route = MemberChildrenRouter.route(
            hierarchy, stateParent(levels), null, DefaultMemberChildrenConstraint.instance());
        assertThat(route).isInstanceOf(MemberChildrenRouter.Route.Builder.class);
        String sql = new DialectSqlRenderer(new AnsiDialect())
            .render(((MemberChildrenRouter.Route.Builder) route).statement().get()).sql();
        assertThat(sql)
            .contains("select \"customer\".\"city\" as \"c0\"")
            .contains("from \"customer\" as \"customer\"")
            .contains("\"customer\".\"state_province\" =");
    }

    @Test
    void nonTranslatingConstraintRoutesToThrowWithReason() {
        List<Bound.BoundLevel> levels = customerLevels();
        Bound.BoundHierarchy hierarchy = (Bound.BoundHierarchy) levels.get(0).getHierarchy();
        MemberChildrenConstraint opaque = new MemberChildrenConstraint() {
            @Override
            public Object getCacheKey() {
                return this;
            }
        };
        MemberChildrenRouter.Route route =
            MemberChildrenRouter.route(hierarchy, stateParent(levels), null, opaque);
        assertThat(route).isInstanceOf(MemberChildrenRouter.Route.Throw.class);
        assertThat(((MemberChildrenRouter.Route.Throw) route).reason())
            .contains("member children read not modellable");
    }

    @Test
    void defaultToContributionCarriesItsReason() {
        MemberChildrenConstraint opaque = new MemberChildrenConstraint() {
            @Override
            public Object getCacheKey() {
                return this;
            }
        };
        ContributionResult r = opaque.toContribution(null, null, null);
        assertThat(r.isSupported()).isFalse();
        assertThat(r.reason()).contains("not expressible as a contribution");
    }
}
