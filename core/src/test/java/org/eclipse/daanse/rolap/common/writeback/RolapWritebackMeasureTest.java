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
package org.eclipse.daanse.rolap.common.writeback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;
import org.eclipse.daanse.sql.model.type.Datatype;
import org.junit.jupiter.api.Test;

/** Unit tests for the datatype plumbing on {@link RolapWritebackMeasure}. */
class RolapWritebackMeasureTest {

    @Test void carriesNumericDatatype() {
        PhysicalColumnDef column = new PhysicalColumnDef("AMOUNT", null, null, null, null, true, "INTEGER");

        Member measure = mock(Member.class);

        RolapWritebackMeasure m = new RolapWritebackMeasure(measure, column, Datatype.NUMERIC);

        assertThat(m.getDatatype()).isEqualTo(Datatype.NUMERIC);
        assertThat(m.getMeasure()).isSameAs(measure);
        assertThat(m.getColumn().getName()).isEqualTo("AMOUNT");
    }

    @Test void carriesVarcharDatatypeForTextMeasures() {
        PhysicalColumnDef column = new PhysicalColumnDef("COMMENT", null, null, null, null, true, "VARCHAR");
        Member measure = mock(Member.class);

        RolapWritebackMeasure m = new RolapWritebackMeasure(measure, column, Datatype.VARCHAR);

        assertThat(m.getDatatype()).isEqualTo(Datatype.VARCHAR);
    }
}
