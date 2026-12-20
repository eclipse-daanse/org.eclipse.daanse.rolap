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
 */
package org.eclipse.daanse.rolap.testkit.assertions;

import java.util.List;
import org.eclipse.daanse.olap.runtime.RuntimeCell;
import org.eclipse.daanse.olap.api.result.Cell;

/** Reaches the relational side of a result cell in tests. */
public final class Cells {

    private Cells() {
    }

    /** The drill-through SQL of the cell, as the SQL family of its cube sends it; null where no rows lie behind it. */
    public static String drillThroughSql(Cell cell, boolean extendedContext) {
        if (cell instanceof RuntimeCell family) {
            // null where no rows lie behind the cell, such as a cell of a calculated measure
            return family.drillThroughStatement(List.of(), extendedContext);
        }
        throw new AssertionError("Cell is not relational: " + cell.getClass().getName());
    }
}
