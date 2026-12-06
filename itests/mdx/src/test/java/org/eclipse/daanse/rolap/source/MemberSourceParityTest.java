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
package org.eclipse.daanse.rolap.source;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.provider.api.spi.ContextHint;
import org.eclipse.daanse.olap.provider.api.spi.HierarchyRef;
import org.eclipse.daanse.olap.provider.api.spi.MemberKeys;
import org.eclipse.daanse.olap.provider.api.spi.MemberSource.PlacedMember;
import org.eclipse.daanse.olap.provider.api.spi.QueryContext;
import org.eclipse.daanse.rolap.api.element.RolapMember;
import org.eclipse.daanse.rolap.common.source.StarMemberSource;
import org.eclipse.daanse.rolap.element.RolapHierarchy;
import org.eclipse.daanse.rolap.element.RolapLevel;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * The SQL family's member source reads the same members as the member reader it replaces: for every level of every hierarchy of every FoodMart cube the key path, name, caption and order of
 * {@link StarMemberSource#levelMembers} against {@code RolapHierarchy.getMemberReader().getMembersInLevel}.
 * Levels the source declines (parent-child, ragged) are counted, not compared.
 */
@org.junit.jupiter.api.condition.DisabledIfSystemProperty(named = "daanse.rolap.tree", matches = "provider",
    disabledReason = "compares the SQL family's member source with the ROLAP member reader, which the bound tree has not")
@RolapContextTest(FoodmartTestInstance.class)
class MemberSourceParityTest {

    @Test
    void everyLevelReadsTheMembersOfTheMemberReader(Context<?> context) {
        // reads run under an execution, as the member readers' own do (CacheControlImpl.flush binds one the same way)
        var connection = context.getConnectionWithDefaultRole();
        var execution = new org.eclipse.daanse.olap.execution.ExecutionImpl(connection.getInternalStatement(),
                org.eclipse.daanse.olap.common.ExecuteDurationUtil.executeDurationValue(context));
        org.eclipse.daanse.olap.api.execution.ExecutionContext.where(execution.asContext(),
                () -> compareAll(context, connection.getCatalog()));
    }

    private void compareAll(Context<?> context, Catalog catalog) {
        StarMemberSource source = new StarMemberSource(context, catalog);
        List<String> findings = new ArrayList<>();
        int compared = 0;
        int declined = 0;
        for (Cube cube : catalog.getCubes()) {
            for (Hierarchy hierarchy : cube.getHierarchies()) {
                if (hierarchy.getDimension().isMeasures()) {
                    continue;
                }
                HierarchyRef ref = new HierarchyRef(cube.getName(), hierarchy.getDimension().getName(),
                        hierarchy.getName());
                for (Level level : hierarchy.getLevels()) {
                    if (level.isAll()) {
                        continue;
                    }
                    var read = source.levelMembers(ref.level(level.getName()), ContextHint.NONE,
                            QueryContext.UNBOUNDED);
                    if (read.isEmpty()) {
                        declined++;
                        continue;
                    }
                    compared++;
                    List<RolapMember> expected = ((RolapHierarchy) hierarchy).getMemberReader()
                            .getMembersInLevel((RolapLevel) level);
                    String finding = compare(read.get(), expected);
                    if (finding != null) {
                        findings.add(level.getUniqueName() + " in " + cube.getName() + ": " + finding);
                    }
                    // the children of the first three parents, read one parent a query, against the reader
                    if (level.getParentLevel() != null && !level.getParentLevel().isAll()) {
                        List<RolapMember> parents = ((RolapHierarchy) hierarchy).getMemberReader()
                                .getMembersInLevel((RolapLevel) level.getParentLevel());
                        for (RolapMember parent : parents.subList(0, Math.min(3, parents.size()))) {
                            var parentRef = ref.level(parent.getLevel().getName()).member(keyPath(parent).toArray());
                            StarMemberSource fresh = new StarMemberSource(context, catalog);
                            var got = fresh.children(List.of(parentRef), ContextHint.NONE, QueryContext.UNBOUNDED)
                                    .get(parentRef);
                            String childFinding = compareSpecs(got, children(((RolapHierarchy) hierarchy)
                                    .getMemberReader(), parent));
                            if (childFinding != null) {
                                findings.add(parent.getUniqueName() + " in " + cube.getName() + " children: "
                                        + childFinding);
                            }
                        }
                    }
                    // the count of a level and the member by its names, against the reader
                    var count = source.levelCardinality(ref.level(level.getName()));
                    int readerCount = ((RolapHierarchy) hierarchy).getMemberReader()
                            .getLevelMemberCount((RolapLevel) level);
                    if (count.isPresent() && count.getAsLong() != readerCount) {
                        findings.add(level.getUniqueName() + " in " + cube.getName() + ": cardinality "
                                + count.getAsLong() + " vs " + readerCount);
                    }
                    if (!expected.isEmpty()) {
                        RolapMember last = expected.get(expected.size() - 1);
                        List<String> names = new ArrayList<>();
                        for (RolapMember m = last; m != null && !m.isAll(); m = m.getParentMember()) {
                            names.add(0, m.getName());
                        }
                        var byName = source.byNamePath(ref, names, QueryContext.UNBOUNDED);
                        List<Object> wantPath = keyPath(last);
                        List<Object> gotPath = byName.map(p -> {
                            List<Object> path = new ArrayList<>(p.parentKeyPath());
                            path.add(p.member().key());
                            return path;
                        }).orElse(null);
                        if (!wantPath.equals(gotPath)) {
                            findings.add(level.getUniqueName() + " in " + cube.getName() + ": by names " + names
                                    + " got " + gotPath + " vs " + wantPath);
                        }
                    }
                }
            }
        }
        System.out.println("MemberSourceParity: compared " + compared + " levels, declined " + declined
                + ", differing " + findings.size());
        assertThat(compared).isPositive();
        assertThat(findings).isEmpty();
    }

    @Test
    void parentChildRootsAndChildrenAreTheMemberReadersOnes(Context<?> context) {
        var connection = context.getConnectionWithDefaultRole();
        var execution = new org.eclipse.daanse.olap.execution.ExecutionImpl(connection.getInternalStatement(),
                org.eclipse.daanse.olap.common.ExecuteDurationUtil.executeDurationValue(context));
        org.eclipse.daanse.olap.api.execution.ExecutionContext.where(execution.asContext(),
                () -> compareParentChild(context, connection.getCatalog()));
    }

    private void compareParentChild(Context<?> context, Catalog catalog) {
        StarMemberSource source = new StarMemberSource(context, catalog);
        List<String> findings = new ArrayList<>();
        int hierarchies = 0;
        int parents = 0;
        for (Cube cube : catalog.getCubes()) {
            for (Hierarchy hierarchy : cube.getHierarchies()) {
                Level first = hierarchy.getLevels().stream().filter(l -> !l.isAll()).findFirst().orElse(null);
                if (first == null || !first.isParentChild()) {
                    continue;
                }
                hierarchies++;
                HierarchyRef ref = new HierarchyRef(cube.getName(), hierarchy.getDimension().getName(),
                        hierarchy.getName());
                var reader = ((RolapHierarchy) hierarchy).getMemberReader();
                List<RolapMember> top = reader.getRootMembers();
                if (!top.isEmpty() && top.get(0).isAll()) {
                    top = children(reader, top.get(0));
                }
                String rootFinding = compareSpecs(source.roots(ref, ContextHint.NONE, QueryContext.UNBOUNDED), top);
                if (rootFinding != null) {
                    findings.add(hierarchy.getUniqueName() + " in " + cube.getName() + " roots: " + rootFinding);
                    continue;
                }
                // breadth first through the first parents, as far as the reader's children
                java.util.ArrayDeque<RolapMember> queue = new java.util.ArrayDeque<>(top);
                int seen = 0;
                while (!queue.isEmpty() && seen++ < 300) {
                    RolapMember parent = queue.poll();
                    parents++;
                    var memberRef = ref.level(first.getName()).member(keyPath(parent).toArray());
                    List<RolapMember> want = children(reader, parent);
                    var got = source.children(List.of(memberRef), ContextHint.NONE, QueryContext.UNBOUNDED)
                            .get(memberRef);
                    String finding = compareSpecs(got, want);
                    if (finding != null) {
                        findings.add(parent.getUniqueName() + " in " + cube.getName() + " children: " + finding);
                        break;
                    }
                    queue.addAll(want);
                }
            }
        }
        System.out.println("MemberSourceParity parent-child: " + hierarchies + " hierarchies, " + parents
                + " parents, differing " + findings.size());
        assertThat(hierarchies).isPositive();
        assertThat(findings).isEmpty();
    }

    /**
     * The shared hierarchy Store, used by several FoodMart cubes, is read once per level by the
     * source -- the rows are shared, where the member reader keeps a cube member per cube over its shared members.
     */
    @Test
    void aSharedHierarchyIsReadOncePerLevelForAllItsCubes(Context<?> context) {
        var connection = context.getConnectionWithDefaultRole();
        var execution = new org.eclipse.daanse.olap.execution.ExecutionImpl(connection.getInternalStatement(),
                org.eclipse.daanse.olap.common.ExecuteDurationUtil.executeDurationValue(context));
        org.eclipse.daanse.olap.api.execution.ExecutionContext.where(execution.asContext(), () -> {
            Catalog catalog = connection.getCatalog();
            StarMemberSource source = new StarMemberSource(context, catalog);
            java.util.Set<Object> sharedLevels = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            java.util.Set<Object> sourceObjects = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            java.util.Set<Object> readerObjects = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            int cubes = 0;
            for (Cube cube : catalog.getCubes()) {
                for (Hierarchy hierarchy : cube.getHierarchies()) {
                    if (!hierarchy.getUniqueName().equals("[Store].[Store]")
                            || !((RolapHierarchy) hierarchy).getDimension().getName().equals("Store")
                            || cube.getName().contains("Ragged")) {
                        continue;
                    }
                    cubes++;
                    HierarchyRef ref = new HierarchyRef(cube.getName(), "Store", "Store");
                    for (Level level : hierarchy.getLevels()) {
                        if (level.isAll()) {
                            continue;
                        }
                        sharedLevels.add(((org.eclipse.daanse.rolap.element.RolapCubeLevel) level).getRolapLevel());
                        source.levelMembers(ref.level(level.getName()), ContextHint.NONE, QueryContext.UNBOUNDED)
                                .orElseThrow().forEach(p -> sourceObjects.add(p.member()));
                        readerObjects.addAll(((RolapHierarchy) hierarchy).getMemberReader()
                                .getMembersInLevel((RolapLevel) level));
                    }
                }
            }
            System.out.println("MemberSourceParity: Store in " + cubes + " cubes, " + sharedLevels.size()
                    + " shared levels, source reads " + source.reads() + ", member objects source "
                    + sourceObjects.size() + " / reader " + readerObjects.size());
            assertThat(cubes).isGreaterThan(1);
            assertThat(source.reads()).isEqualTo(sharedLevels.size());
        });
    }

    private static List<RolapMember> children(org.eclipse.daanse.rolap.common.member.MemberReader reader,
            RolapMember parent) {
        List<RolapMember> children = new ArrayList<>();
        reader.getMemberChildren(parent, children);
        return children;
    }

    /** Keys and names of member specs against the reader's members, in order. */
    private static String compareSpecs(List<org.eclipse.daanse.olap.provider.api.spi.MemberSpec> got,
            List<RolapMember> want) {
        if (got.size() != want.size()) {
            return "count " + got.size() + " vs " + want.size();
        }
        for (int i = 0; i < got.size(); i++) {
            var spec = got.get(i);
            Object wantKey = want.get(i).getKey() == Util.sqlNullValue ? MemberKeys.MISSING : want.get(i).getKey();
            if (!Objects.equals(spec.key(), wantKey)) {
                return "#" + i + " key " + spec.key() + " vs " + wantKey;
            }
            String name = spec.name() != null ? spec.name()
                    : org.eclipse.daanse.olap.element.MemberBase.nameOfKey(spec.key());
            if (!Objects.equals(name, want.get(i).getName())) {
                return "#" + i + " name " + name + " vs " + want.get(i).getName();
            }
        }
        return null;
    }

    private static String compare(List<PlacedMember> read, List<RolapMember> expected) {
        if (read.size() != expected.size()) {
            return "count " + read.size() + " vs " + expected.size();
        }
        List<List<Object>> gotPaths = new ArrayList<>();
        List<List<Object>> wantPaths = new ArrayList<>();
        for (int i = 0; i < read.size(); i++) {
            List<Object> p = new ArrayList<>(read.get(i).parentKeyPath());
            p.add(read.get(i).member().key());
            gotPaths.add(p);
            wantPaths.add(keyPath(expected.get(i)));
        }
        if (!gotPaths.equals(wantPaths) && new java.util.HashSet<>(gotPaths).equals(new java.util.HashSet<>(wantPaths))) {
            int at = 0;
            while (gotPaths.get(at).equals(wantPaths.get(at))) {
                at++;
            }
            return "order only, from #" + at + ": got " + gotPaths.subList(at, Math.min(at + 3, gotPaths.size()))
                    + " want " + wantPaths.subList(at, Math.min(at + 3, wantPaths.size()));
        }
        for (int i = 0; i < read.size(); i++) {
            PlacedMember got = read.get(i);
            RolapMember want = expected.get(i);
            List<Object> wantPath = keyPath(want);
            List<Object> gotPath = new ArrayList<>(got.parentKeyPath());
            gotPath.add(got.member().key());
            if (!wantPath.equals(gotPath)) {
                return "#" + i + " key path " + gotPath + " vs " + wantPath;
            }
            // no name from the source: the binder names the member by its key
            String gotName = got.member().name() != null ? got.member().name()
                    : org.eclipse.daanse.olap.element.MemberBase.nameOfKey(got.member().key());
            if (got.member().key() == MemberKeys.MISSING && got.member().name() == null) {
                gotName = want.getName(); // the #null name is the reader's spelling, the binder's job
            }
            if (!Objects.equals(gotName, want.getName())) {
                return "#" + i + " name " + gotName + " vs " + want.getName();
            }
            if (got.member().caption() != null && !Objects.equals(got.member().caption(), want.getCaption())) {
                return "#" + i + " caption " + got.member().caption() + " vs " + want.getCaption();
            }
        }
        return null;
    }

    /** The keys from the root down to the member, the missing key standing for the reader's null key. */
    private static List<Object> keyPath(RolapMember member) {
        List<Object> path = new ArrayList<>();
        for (RolapMember m = member; m != null && !m.isAll(); m = m.getParentMember()) {
            Object key = m.getKey();
            path.add(0, key == Util.sqlNullValue ? MemberKeys.MISSING : key);
        }
        return path;
    }
}
