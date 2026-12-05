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

/** What the SQL side needs of a member read from rows. Read through {@link Star#keyOf(org.eclipse.daanse.olap.api.element.Member)}. */
@FunctionalInterface
public interface MemberKey {

    /** The key the member was read with: one value, or a list for a key of several columns. */
    Object key();
}
