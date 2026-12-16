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
package org.eclipse.daanse.rolap.common.sqlbuild;

import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.rolap.connector.mapping.RelationalHalf;

/**
 * The description of a mapping relation for a test that mocks a hierarchy: what {@code RolapHierarchy
 * .getDescribedRelation()} answers for the real one, translated the same way.
 */
public final class DescribedForTests {

    private DescribedForTests() {
    }

    public static RelationalSource of(
            org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource relation) {
        return relation == null ? null : new RelationalHalf().source(relation);
    }
}
