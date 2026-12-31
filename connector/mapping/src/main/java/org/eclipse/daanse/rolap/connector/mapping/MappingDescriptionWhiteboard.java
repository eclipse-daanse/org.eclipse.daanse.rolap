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
package org.eclipse.daanse.rolap.connector.mapping;

import java.util.Dictionary;
import java.util.Hashtable;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.annotation.bundle.Capability;

/**
 * Offers a {@link CatalogDescriptionSupplier} for every {@link CatalogMappingSupplier} service, with the mapping
 * supplier's service properties: a context, which takes descriptions, finds the catalog of a mapping by the target
 * filter that names the mapping. The framework's own properties (service id, object class, bundle, scope, component
 * name and id) are not copied.
 */
@Component(immediate = true)
// registered by hand, so declared by hand: a context's reference to a description supplier resolves against it
@Capability(namespace = "osgi.service",
        attribute = "objectClass:List<String>=org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier")
public final class MappingDescriptionWhiteboard {

    private static final Set<String> FRAMEWORK_PROPERTIES = Set.of(Constants.SERVICE_ID, Constants.OBJECTCLASS,
            Constants.SERVICE_BUNDLEID, Constants.SERVICE_SCOPE, "component.name", "component.id");

    private final Map<CatalogMappingSupplier, ServiceRegistration<CatalogDescriptionSupplier>> registered =
            new ConcurrentHashMap<>();
    private final Map<CatalogMappingSupplier, Map<String, Object>> pending = new ConcurrentHashMap<>();
    private volatile BundleContext bundleContext;

    @Activate
    void activate(BundleContext context) {
        this.bundleContext = context;
        pending.forEach(this::register);
        pending.clear();
    }

    @Deactivate
    void deactivate() {
        registered.values().forEach(ServiceRegistration::unregister);
        registered.clear();
        bundleContext = null;
    }

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC)
    void addMapping(CatalogMappingSupplier mapping, Map<String, Object> properties) {
        if (bundleContext == null) {
            pending.put(mapping, properties);
        } else {
            register(mapping, properties);
        }
    }

    void removeMapping(CatalogMappingSupplier mapping) {
        pending.remove(mapping);
        ServiceRegistration<CatalogDescriptionSupplier> registration = registered.remove(mapping);
        if (registration != null) {
            try {
                registration.unregister();
            } catch (IllegalStateException alreadyGone) {
                // unregistered with the bundle
            }
        }
    }

    private void register(CatalogMappingSupplier mapping, Map<String, Object> properties) {
        Dictionary<String, Object> copied = new Hashtable<>();
        properties.forEach((key, value) -> {
            if (!FRAMEWORK_PROPERTIES.contains(key)) {
                copied.put(key, value);
            }
        });
        registered.put(mapping, bundleContext.registerService(CatalogDescriptionSupplier.class,
                MappingCatalogDescriptionSupplier.of(mapping), copied));
    }
}
