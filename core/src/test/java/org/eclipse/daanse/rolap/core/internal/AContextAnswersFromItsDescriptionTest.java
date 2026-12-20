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

import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.util.Descriptions;
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessRole;
import org.eclipse.daanse.rolap.mapping.model.access.common.CommonFactory;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper;
import org.junit.jupiter.api.Test;

/**
 * The context reads its name, description, role names and default role from the description the mapping connector
 * makes of its catalog, translated once: the same answers the mapping gave, in the mapping's order of roles, a union
 * role among them.
 */
class AContextAnswersFromItsDescriptionTest {

    private static Catalog catalog(boolean withDefaultRole) {
        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("Described");
        Descriptions.describe(catalog, CwmHelper.TYPE_DOCUMENTATION, CwmHelper.LANGUAGE_NEUTRAL, "what it holds");
        AccessRole first = CommonFactory.eINSTANCE.createAccessRole();
        first.setName("Zeta");
        AccessRole second = CommonFactory.eINSTANCE.createAccessRole();
        second.setName("Alpha");
        AccessRole both = CommonFactory.eINSTANCE.createAccessRole();
        both.setName("Both");
        both.getReferencedAccessRoles().add(first);
        both.getReferencedAccessRoles().add(second);
        catalog.getOwnedElement().add(first);
        catalog.getOwnedElement().add(second);
        catalog.getOwnedElement().add(both);
        if (withDefaultRole) {
            catalog.setDefaultAccessRole(second);
        }
        return catalog;
    }

    private static BasicContext over(Catalog catalog) {
        BasicContext context = new BasicContext();
        context.setCatalogMappingSupplier(() -> catalog);
        return context;
    }

    @Test
    void nameDescriptionAndRolesComeFromTheDescription() {
        BasicContext context = over(catalog(true));
        assertThat(context.getName()).isEqualTo("Described");
        assertThat(context.getDescription()).contains("what it holds");
        assertThat(context.getAccessRoles()).containsExactly("Zeta", "Alpha", "Both");
        assertThat(context.hasDefaultAccessRole()).isTrue();
        assertThat(context.getCatalogDescription()).isSameAs(context.getCatalogDescription());
    }

    @Test
    void withoutADefaultRoleTheContextSaysSo() {
        assertThat(over(catalog(false)).hasDefaultAccessRole()).isFalse();
    }

    @Test
    void aNewMappingIsDescribedAnew() {
        BasicContext context = over(catalog(true));
        var before = context.getCatalogDescription();
        Catalog other = catalog(false);
        other.setName("Other");
        context.setCatalogMappingSupplier(() -> other);
        assertThat(context.getCatalogDescription()).isNotSameAs(before);
        assertThat(context.getName()).isEqualTo("Other");
    }
}
