/*
* Copyright (c) 2024 Contributors to the Eclipse Foundation.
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

package org.eclipse.daanse.rolap.api.relational;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.eclipse.daanse.olap.api.Context;
import org.junit.jupiter.api.Test;

/** Which context is relational: a relational one is handed back as it is, any other and none are refused by name. */
class RelationalContextTest {

    @Test
    void aRelationalContextComesBackAsItIs() {
        RelationalContext<?> relational = mock(RelationalContext.class);

        assertThat(RelationalContext.of(relational)).isSameAs(relational);
    }

    @Test
    void anyOtherContextIsRefusedByName() {
        Context<?> plain = mock(Context.class);
        when(plain.getName()).thenReturn("Shop");

        assertThatThrownBy(() -> RelationalContext.of(plain)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Shop");
        assertThatThrownBy(() -> RelationalContext.of(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
