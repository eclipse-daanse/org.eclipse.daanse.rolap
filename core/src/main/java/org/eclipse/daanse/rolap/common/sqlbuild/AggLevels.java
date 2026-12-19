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
package org.eclipse.daanse.rolap.common.sqlbuild;

import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.rolap.common.aggmatcher.AggStar;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.binding.StarLevelBinding;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.element.RolapProperty;
import org.eclipse.daanse.olap.api.sql.SqlExpression;

/**
 * What the builders ask about a level against an aggregate table: whether the table holds the level itself
 * (collapsed) and whether the level reads more than its key column; the questions are the SQL family's.
 */
public final class AggLevels {

    private AggLevels() {
    }

    /**
     * Whether a level reads more than a single column for its data, such as an ordinal, caption or property column.
     */
    public static boolean levelContainsMultipleColumns(Level level) {
        if (level.isAll()) {
            return false;
        }
        final StarLevelBinding binding = Star.of(level);
        SqlExpression keyExp = binding.keyExp();
        SqlExpression captionExp = binding.captionExp().orElse(null);
        if (binding.ordinalExps() != null && !binding.ordinalExps().isEmpty()) {
            return true;
        }
        if (captionExp != null && !keyExp.equals(captionExp)) {
            return true;
        }
        for (RolapProperty property : binding.starProperties()) {
            if (!property.getExp().equals(keyExp)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the aggregate table holds the level within its fact table (collapsed), rather than through a foreign
     * key to a dimension table.
     */
    public static boolean isLevelCollapsed(AggStar aggStar, Level level) {
        if (level.isAll()) {
            return false;
        }
        RolapStar.Column starColumn = Star.of(level).starKeyColumn();
        AggStar.Table.Column aggColumn = aggStar.lookupColumn(starColumn.getBitPosition());
        return aggColumn.getTable() instanceof AggStar.FactTable;
    }
}
