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
package org.eclipse.daanse.rolap.shop;

import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Measure;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Result;

/** Finding the cubes, measures, dimensions and slicer members of the shop by name, for the tests. */
final class Shop {

    private Shop() {
    }

    static Cube cube(Connection connection, String name) {
        return connection.getCatalogReader().getCubes().stream().filter(cube -> cube.getName().equals(name))
                .findFirst().orElseThrow(() -> new AssertionError("no cube " + name));
    }

    static Measure measure(Cube cube, String name) {
        return cube.getMeasures().stream().filter(member -> member.getName().equals(name)).map(Measure.class::cast)
                .findFirst().orElseThrow(() -> new AssertionError("no measure " + name + " in " + cube.getName()));
    }

    static Dimension dimension(Cube cube, String name) {
        return cube.getDimensions().stream().filter(dimension -> dimension.getName().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("no dimension " + name + " in " + cube.getName()));
    }

    /** The unique name of the member the slicer of that answer names for a hierarchy. */
    static String slicerMember(Result result, String hierarchyUniqueName) {
        Hierarchy hierarchy = result.getQuery().getCube().getHierarchies().stream()
                .filter(candidate -> candidate.getUniqueName().equals(hierarchyUniqueName)).findFirst()
                .orElseThrow(() -> new AssertionError("no hierarchy " + hierarchyUniqueName));
        Member member = result.slicerMember(hierarchy);
        return member == null ? null : member.getUniqueName();
    }
}
