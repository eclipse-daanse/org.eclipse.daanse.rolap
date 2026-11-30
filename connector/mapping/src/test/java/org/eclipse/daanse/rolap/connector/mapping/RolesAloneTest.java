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
package org.eclipse.daanse.rolap.connector.mapping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.eclipse.daanse.olap.metadata.model.Access;
import org.eclipse.daanse.olap.metadata.model.RoleDef;
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessCatalogGrant;
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessRole;
import org.eclipse.daanse.rolap.mapping.model.access.common.CatalogAccess;
import org.eclipse.daanse.rolap.mapping.model.access.common.CommonFactory;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.junit.jupiter.api.Test;

/**
 * The roles of a mapping translate on their own, for an art that takes its roles from the description and its
 * cubes from elsewhere: in the mapping's order, a union holding the very roles it combines, and refusing what
 * the description cannot carry -- a union with grants of its own, a union of a role the catalog does not hold.
 */
class RolesAloneTest {

    private static AccessRole role(String name, CatalogAccess access) {
        AccessRole role = CommonFactory.eINSTANCE.createAccessRole();
        role.setName(name);
        if (access != null) {
            AccessCatalogGrant grant = CommonFactory.eINSTANCE.createAccessCatalogGrant();
            grant.setCatalogAccess(access);
            role.getAccessCatalogGrants().add(grant);
        }
        return role;
    }

    private static Catalog catalog(AccessRole... roles) {
        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("C");
        catalog.getOwnedElement().addAll(List.of(roles));
        return catalog;
    }

    @Test
    void rolesTranslateWithoutAnyCubeAndAUnionHoldsItsParts() {
        AccessRole all = role("All", CatalogAccess.ALL);
        AccessRole none = role("None", CatalogAccess.NONE);
        AccessRole union = role("Both", null);
        union.getReferencedAccessRoles().addAll(List.of(all, none));
        List<RoleDef> roles = MappingConnector.roles(catalog(all, none, union));
        assertEquals(List.of("All", "None", "Both"), roles.stream().map(RoleDef::name).toList());
        assertEquals(Access.Catalog.ALL, roles.get(0).catalogAccess());
        assertSame(roles.get(0), roles.get(2).unionOf().get(0));
        assertSame(roles.get(1), roles.get(2).unionOf().get(1));
    }

    @Test
    void aUnionWithGrantsOfItsOwnOrOfAForeignRoleIsRefusedByName() {
        AccessRole all = role("All", CatalogAccess.ALL);
        AccessRole mixed = role("Mixed", CatalogAccess.ALL);
        mixed.getReferencedAccessRoles().add(all);
        var both = assertThrows(UnsupportedOperationException.class,
                () -> MappingConnector.roles(catalog(all, mixed)));
        assertTrue(both.getMessage().contains("Mixed"), both.getMessage());

        AccessRole foreign = role("Foreign", CatalogAccess.ALL);
        AccessRole union = role("Union", null);
        union.getReferencedAccessRoles().add(foreign);
        var outside = assertThrows(UnsupportedOperationException.class,
                () -> MappingConnector.roles(catalog(union)));
        assertTrue(outside.getMessage().contains("Foreign"), outside.getMessage());
    }
}
