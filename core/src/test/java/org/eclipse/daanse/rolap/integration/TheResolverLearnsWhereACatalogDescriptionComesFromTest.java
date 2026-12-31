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
package org.eclipse.daanse.rolap.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.wiring.BundleRequirement;
import org.osgi.framework.wiring.BundleRevision;
import org.osgi.test.common.annotation.InjectBundleContext;
import org.osgi.test.junit5.context.BundleContextExtension;

/**
 * A context binds its catalog as a description, and a mapping arrives as one only through the mapping
 * connector's whiteboard. The requirement Declarative Services derives from that reference is
 * {@code effective:=active}, which a resolver passes over unless told otherwise; an assembly that names
 * rolap.core alone would start a context that never gets its catalog. The bundle says so in a
 * requirement the resolver reads.
 */
@ExtendWith(BundleContextExtension.class)
class TheResolverLearnsWhereACatalogDescriptionComesFromTest {

    private static final String DESCRIPTION_SUPPLIER = "org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier";

    @InjectBundleContext
    BundleContext bc;

    @Test
    void rolapCoreAsksForADescriptionSupplierWhenItIsResolved() {
        Bundle core = Arrays.stream(bc.getBundles())
                .filter(bundle -> "org.eclipse.daanse.rolap.core".equals(bundle.getSymbolicName())).findFirst()
                .orElseThrow();
        List<BundleRequirement> services = core.adapt(BundleRevision.class)
                .getDeclaredRequirements("osgi.service");

        assertThat(services).filteredOn(requirement -> String.valueOf(requirement.getDirectives().get("filter"))
                .contains("objectClass=" + DESCRIPTION_SUPPLIER))
                .extracting(requirement -> requirement.getDirectives().getOrDefault("effective", "resolve"))
                .contains("resolve");
    }
}
