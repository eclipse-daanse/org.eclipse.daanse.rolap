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

/**
 * The connector from a rolap mapping catalog to the OLAP catalog description:
 * {@link org.eclipse.daanse.rolap.connector.mapping.MappingConnector} translates the OLAP half and the
 * relational half (schemas, tables, columns, sources, aggregation and writeback tables, database grants) into
 * the description's own types. EMF and CWM stay at this seam; nothing behind it sees a mapping object.
 */
@org.osgi.annotation.bundle.Export
@org.osgi.annotation.versioning.Version("0.0.1")
package org.eclipse.daanse.rolap.connector.mapping;
