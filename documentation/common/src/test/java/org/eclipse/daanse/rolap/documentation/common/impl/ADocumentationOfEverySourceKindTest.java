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
package org.eclipse.daanse.rolap.documentation.common.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.daanse.cwm.testkit.api.DatabaseSupplier;
import org.eclipse.daanse.cwm.testkit.database.DatabaseLayer;
import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.jdbc.datasource.testkit.api.DatabaseProvider;
import org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.database.inlinetable.InlineTableDatabaseSupplier;
import org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.hierarchy.view.ViewDatabaseSupplier;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.sql.jdbc.impl.DatabaseServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A cube and its hierarchies read their rows from a table, a view or rows written in the catalog itself. The diagrams
 * of the documentation name the owner of a key whatever kind it is: a catalog whose facts or hierarchy read an inline
 * table, and one whose hierarchy reads an SQL view, get their documentation as a catalog over tables does.
 */
class ADocumentationOfEverySourceKindTest {

    @TempDir
    Path out;

    private static DocumentationProviderConfig allParts() {
        return (DocumentationProviderConfig) Proxy.newProxyInstance(DocumentationProviderConfig.class.getClassLoader(),
                new Class<?>[] { DocumentationProviderConfig.class }, (proxy, method, args) -> {
                    if (method.getName().equals("annotationType")) {
                        return DocumentationProviderConfig.class;
                    }
                    return method.getDefaultValue();
                });
    }

    private String document(String name, DatabaseSupplier database, CatalogMappingSupplier catalog) throws Exception {
        ActiveDatabase db = DatabaseProvider.selected().activate(name);
        DatabaseLayer.apply(db.dataSource(), db.dialect(), database.schema());
        TestContext context = new TestContext(db.dataSource(), db.dialect(), catalog);

        MarkdownDocumentationProvider provider = new MarkdownDocumentationProvider();
        provider.databaseService = new DatabaseServiceImpl();
        provider.activate(allParts());
        provider.createDocumentation(context, out);

        Path written = out.resolve("DOCUMENTATION.MD");
        assertThat(written).as("the documentation of " + name).exists();
        String text = Files.readString(written);
        assertThat(text).contains(catalog.get().getName());
        assertThat(text).contains("```mermaid");
        return text;
    }

    @Test
    void factsInAnInlineTableAreDocumented() throws Exception {
        document("InlineFactsDocumented", new InlineTableDatabaseSupplier(),
                new org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.database.inlinetable.CatalogSupplier());
    }

    @Test
    void aHierarchyOverAnInlineTableIsDocumented() throws Exception {
        document("AnInlineHierarchyDocumented",
                new org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.hierarchy.inlinetable.InlineTableDatabaseSupplier(),
                new org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.hierarchy.inlinetable.CatalogSupplier());
    }

    @Test
    void aHierarchyOverAnSqlViewIsDocumented() throws Exception {
        document("AnSqlViewDocumented", new ViewDatabaseSupplier(),
                new org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.hierarchy.view.CatalogSupplier());
    }
}
