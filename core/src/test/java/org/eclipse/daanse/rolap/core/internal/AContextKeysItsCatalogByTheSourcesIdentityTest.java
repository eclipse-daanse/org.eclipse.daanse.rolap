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
package org.eclipse.daanse.rolap.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DatabaseMetaData;

import javax.sql.DataSource;

import org.eclipse.daanse.jdbc.datasource.pools.api.ConnectionPool;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.rolap.connector.mapping.MappingCatalogDescriptionSupplier;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;
import org.junit.jupiter.api.Test;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;

/**
 * A context pools its catalog by the identity of the description's source and the database:
 * two contexts over the same mapping share it; a
 * description supplier without an identity of its own is a catalog of its own, even for an equal description.
 */
class AContextKeysItsCatalogByTheSourcesIdentityTest {

    private static BasicContext over(CatalogDescriptionSupplier supplier) throws Exception {
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        when(metaData.getURL()).thenReturn("jdbc:example://host/db");
        when(metaData.getUserName()).thenReturn("sa");
        Connection connection = mock(Connection.class);
        when(connection.getMetaData()).thenReturn(metaData);
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);
        ConnectionPool pool = mock(ConnectionPool.class);
        when(pool.dataSource()).thenReturn(dataSource);

        BasicContext context = new BasicContext();
        context.setConnectionPool(pool);
        context.setCatalogDescriptionSupplier(supplier);
        return context;
    }

    private static CatalogMappingSupplier mapping(byte fingerprint) {
        var catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("Shared");
        return new CatalogMappingSupplier() {
            @Override
            public Catalog get() {
                return catalog;
            }

            @Override
            public byte[] sha256() {
                byte[] sha = new byte[32];
                sha[0] = fingerprint;
                return sha;
            }
        };
    }

    @Test
    void twoContextsOverTheSameMappingShareTheirIdentity() throws Exception {
        byte[] one = over(MappingCatalogDescriptionSupplier.of(mapping((byte) 1))).getContentIdentitySha256();
        byte[] two = over(MappingCatalogDescriptionSupplier.of(mapping((byte) 1))).getContentIdentitySha256();
        byte[] other = over(MappingCatalogDescriptionSupplier.of(mapping((byte) 2))).getContentIdentitySha256();

        assertThat(two).isEqualTo(one);
        assertThat(other).isNotEqualTo(one);
    }

    @Test
    void aSupplierWithoutIdentityIsACatalogOfItsOwn() throws Exception {
        CatalogDef description = Olap.catalog("Shared").build();
        BasicContext first = over(CatalogDescriptionSupplier.of(description));
        BasicContext second = over(CatalogDescriptionSupplier.of(description));

        assertThat(second.getContentIdentitySha256()).isNotEqualTo(first.getContentIdentitySha256());
        assertThat(first.getContentIdentitySha256()).as("stable for the same supplier")
                .isEqualTo(first.getContentIdentitySha256());
    }
}
