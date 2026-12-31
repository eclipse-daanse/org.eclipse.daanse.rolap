/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.connector.mapping;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;
import org.junit.jupiter.api.Test;

/**
 * The content identity of a mapping is taken once for each mapping object the supplier hands out, as its
 * translation is: a context asks for it with every connection it opens, and the default identity serializes the
 * whole model. A supplier that hands out a new mapping is asked again.
 */
class TheContentIdentityIsTakenOncePerMappingTest {

    @Test
    void theSameMappingIsFingerprintedOnceAndANewOneAgain() {
        AtomicReference<Catalog> current = new AtomicReference<>(CatalogFactory.eINSTANCE.createCatalog());
        AtomicInteger asked = new AtomicInteger();
        CatalogMappingSupplier counted = new CatalogMappingSupplier() {
            @Override
            public Catalog get() {
                return current.get();
            }

            @Override
            public byte[] sha256() {
                return new byte[] { (byte) asked.incrementAndGet() };
            }
        };
        MappingCatalogDescriptionSupplier description = MappingCatalogDescriptionSupplier.of(counted);

        byte[] first = description.contentSha256().orElseThrow();
        assertThat(description.contentSha256().orElseThrow()).isEqualTo(first);
        assertThat(asked.get()).isEqualTo(1);

        current.set(CatalogFactory.eINSTANCE.createCatalog());
        assertThat(description.contentSha256().orElseThrow()).isNotEqualTo(first);
        assertThat(asked.get()).isEqualTo(2);
    }
}
