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

import org.eclipse.daanse.olap.api.aggregator.Aggregator;
import org.eclipse.daanse.rolap.common.star.RolapSqlExpression;
import org.eclipse.daanse.rolap.common.star.RolapStar;

/**
 * A stored measure's binding in the SQL family for the tree the binder builds: its measure in the
 * star, the expression it is made of and its aggregator; a virtual cube's measure is a view of its base cube's.
 */
public final class SqlMeasureBinding implements StarMeasureBinding {

    private final RolapStar.Measure starMeasure;
    private final RolapSqlExpression definition;
    private final Aggregator aggregator;
    private final boolean virtualView;

    public SqlMeasureBinding(RolapStar.Measure starMeasure, RolapSqlExpression definition, Aggregator aggregator) {
        this(starMeasure, definition, aggregator, false);
    }

    private SqlMeasureBinding(RolapStar.Measure starMeasure, RolapSqlExpression definition, Aggregator aggregator,
            boolean virtualView) {
        this.starMeasure = starMeasure;
        this.definition = definition;
        this.aggregator = aggregator;
        this.virtualView = virtualView;
    }

    /** The same measure as a virtual cube shows it. */
    public SqlMeasureBinding view() {
        return new SqlMeasureBinding(starMeasure, definition, aggregator, true);
    }

    @Override
    public RolapStar.Measure starMeasure() {
        return starMeasure;
    }

    @Override
    public RolapSqlExpression definition() {
        return definition;
    }

    @Override
    public Aggregator aggregator() {
        return aggregator;
    }

    @Override
    public boolean isVirtualView() {
        return virtualView;
    }
}
