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
package org.eclipse.daanse.rolap.common.binding;

import org.eclipse.daanse.olap.api.aggregator.Aggregator;
import org.eclipse.daanse.rolap.common.star.RolapSqlExpression;
import org.eclipse.daanse.rolap.common.star.RolapStar;

/** A stored measure in the SQL family. Read through {@link Star#of(org.eclipse.daanse.olap.api.element.Member)}. */
public interface StarMeasureBinding {

    /**
     * The measure in the star its facts are in (the base cube's star for a measure of a virtual cube); {@code null}
     * while the star is not built.
     */
    RolapStar.Measure starMeasure();

    /** The expression the measure aggregates; {@code null} for a count of fact rows. */
    RolapSqlExpression definition();

    /** How the measure's facts roll up. */
    Aggregator aggregator();

    /**
     * Whether this is a virtual cube's view of a base cube's measure. Its {@code getCube()} names the base cube (the
     * facts), so the api cannot tell the two apart; some SQL decisions are taken for the base measure only.
     */
    default boolean isVirtualView() {
        return false;
    }
}
