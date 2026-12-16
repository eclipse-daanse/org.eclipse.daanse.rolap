/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2021 Sergei Semenkov
 * All Rights Reserved.
 *
 * ---- All changes after Fork in 2023 ------------------------
 *
 * Project: Eclipse daanse
 *
 * Copyright (c) 2023 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors after Fork in 2023:
 *   SmartCity Jena - initial
 */


package org.eclipse.daanse.rolap.common.writeback;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.olap.api.DataTypeJdbc;
import org.eclipse.daanse.olap.api.element.db.DatabaseColumn;
import org.eclipse.daanse.olap.element.db.DatabaseColumnImpl;
import org.eclipse.daanse.olap.metadata.relational.ColumnDef;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;

public abstract class RolapWritebackColumn{

    protected final DatabaseColumnImpl column;

    protected RolapWritebackColumn(Column column) {
        this.column = new DatabaseColumnImpl();
        this.column.setName(column.getName());
        this.column.setType(DataTypeJdbc.fromValue(column.getType().getName()));
    }

    /** A column as the description has it: its name and the type the database declares for it. */
    protected RolapWritebackColumn(ColumnDef column) {
        this.column = new DatabaseColumnImpl();
        this.column.setName(column.name());
        this.column.setType(DataTypeJdbc.fromValue(
                column instanceof PhysicalColumnDef physical
                        ? physical.sqlType().orElse(null) : null));
    }

    public DatabaseColumn getColumn() {
        return column;
    }
}
