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
package org.eclipse.daanse.rolap.common.binding;

import java.util.Map;

import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.rolap.common.member.MemberReader;

/**
 * A hierarchy's binding in the SQL family for the tree the binder builds: the relation its members are
 * read from as this cube joins it (re-aliased for the cube's join path, RolapCubeHierarchy.currentRelation), the
 * aliases that re-aliasing changed, and whether the cube reads it off its own fact rows.
 */
public final class SqlHierarchyBinding implements StarHierarchyBinding {

    private final Cube cube;
    private final Hierarchy hierarchy;
    private final RelationalSource relation;
    private final boolean usingCubeFact;
    private final Map<String, String> aliases;
    private final String uniqueKeyLevelName;

    public SqlHierarchyBinding(Cube cube, Hierarchy hierarchy, RelationalSource relation, boolean usingCubeFact,
            Map<String, String> aliases, String uniqueKeyLevelName) {
        this.cube = cube;
        this.hierarchy = hierarchy;
        this.relation = relation;
        this.usingCubeFact = usingCubeFact;
        this.aliases = Map.copyOf(aliases);
        this.uniqueKeyLevelName = uniqueKeyLevelName;
    }

    public Hierarchy hierarchy() {
        return hierarchy;
    }

    /** Whether the hierarchy's rows are the cube's fact rows (no table of its own, no join). */
    public boolean usingCubeFact() {
        return usingCubeFact;
    }

    /** The alias the cube's join path gives a table of the shared relation (RolapCubeHierarchy.lookupAlias). */
    public String aliasFor(String sharedAlias) {
        // a relation without an alias asks for none (the immutable map refuses a null key)
        return sharedAlias == null ? null : aliases.get(sharedAlias);
    }

    /** The shared relation's alias behind one the cube's join path gave (RolapCubeHierarchy.lookupTableNameByAlias). */
    public String sharedAliasFor(String cubeAlias) {
        for (Map.Entry<String, String> entry : aliases.entrySet()) {
            if (entry.getValue().equals(cubeAlias)) {
                return entry.getKey();
            }
        }
        return cubeAlias;
    }

    @Override
    public boolean isClosure() {
        // a closure hierarchy of a parent-child level is the star's, not the tree's: the StarBinder registers the
        // closure join without a hierarchy of the tree
        return false;
    }

    @Override
    public MemberReader memberReader() {
        throw new UnsupportedOperationException("The tree the binder builds has no member reader: hierarchy "
                + hierarchy.getUniqueName() + " is read through its loader");
    }

    @Override
    public RelationalSource relation() {
        return relation;
    }

    @Override
    public String uniqueKeyLevelName() {
        return uniqueKeyLevelName;
    }

    @Override
    public Cube cube() {
        return cube;
    }
}
