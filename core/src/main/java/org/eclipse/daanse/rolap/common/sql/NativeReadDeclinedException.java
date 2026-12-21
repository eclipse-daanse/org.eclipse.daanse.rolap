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
package org.eclipse.daanse.rolap.common.sql;

/**
 * A native tuple or member read whose shape the SQL builder cannot express, found when the statement is built. The
 * native set evaluator answers {@code null} then, and the calc evaluates the set itself; the shapes that remain are
 * named in the message.
 */
public class NativeReadDeclinedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NativeReadDeclinedException(String message) {
        super(message);
    }
}
