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

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.eclipse.daanse.olap.findings.Consequence;
import org.eclipse.daanse.olap.findings.Finding;
import org.eclipse.daanse.olap.findings.FindingPolicy;
import org.eclipse.daanse.olap.findings.Findings;
import org.eclipse.daanse.olap.findings.Layer;
import org.eclipse.daanse.olap.findings.Place;
import org.eclipse.daanse.olap.findings.Rule;
import org.eclipse.daanse.olap.findings.Severity;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;

/**
 * The description of a rolap mapping catalog: the mapping's supplier, translated by the {@link MappingConnector}.
 * The mapping is read here, at the entrance, and nowhere behind it.
 *
 * <p>A description is translated once for each mapping object the supplier hands out: a supplier that hands out the
 * same mapping again gets the same description, one that reloads its source gets a new one. Translation failures
 * surface at the first {@link #get()}, as the connector reports them. The identity is the mapping's
 * {@code sha256()}, so contexts over one mapping and one database share their catalog; it is taken
 * once for each mapping object too, as the translation is -- a context asks for it with every connection, and the
 * default identity serializes the whole model.
 */
public final class MappingCatalogDescriptionSupplier implements CatalogDescriptionSupplier {

    /**
     * A name of the mapping is taken otherwise than the mapping gives it: a dimension of the mapping whose name another
     * dimension has keeps its place under the shared dimension's name. The only change the connector makes.
     */
    public static final Rule NAME_CHANGED = Rule.of("rolapmapping/X013", Severity.WARNING, Consequence.REPORT,
            "The name of a shared dimension is not the name of another shared dimension.");

    private final CatalogMappingSupplier mapping;
    private Catalog translatedFrom;
    private CatalogDef translated;
    private List<Finding> findings = List.of();
    private Catalog fingerprintedFrom;
    private byte[] fingerprint;

    private MappingCatalogDescriptionSupplier(CatalogMappingSupplier mapping) {
        this.mapping = Objects.requireNonNull(mapping, "mapping supplier");
    }

    /** The description of the catalogs {@code mapping} supplies. */
    public static MappingCatalogDescriptionSupplier of(CatalogMappingSupplier mapping) {
        return new MappingCatalogDescriptionSupplier(mapping);
    }

    @Override
    public synchronized CatalogDef get() {
        Catalog current = mapping.get();
        if (translated == null || current != translatedFrom) {
            MappingConnector connector = new MappingConnector(current);
            translated = connector.catalog();
            Place place = Place.of("catalog", current.getName());
            findings = connector.changes().stream()
                    .map(change -> Findings.of(FindingPolicy.NONE, NAME_CHANGED, Layer.CONNECTOR, place, change))
                    .toList();
            translatedFrom = current;
        }
        return translated;
    }

    /** What the last translation holds otherwise than its mapping says it; the mapping is translated whole. */
    @Override
    public synchronized List<Finding> findings() {
        return findings;
    }

    @Override
    public synchronized Optional<byte[]> contentSha256() {
        Catalog current = mapping.get();
        if (fingerprint == null || current != fingerprintedFrom) {
            fingerprint = mapping.sha256();
            fingerprintedFrom = current;
        }
        return Optional.of(fingerprint.clone());
    }

    /** The mapping's supplier; for the documentation tooling, which renders the mapping itself. */
    public CatalogMappingSupplier mapping() {
        return mapping;
    }
}
