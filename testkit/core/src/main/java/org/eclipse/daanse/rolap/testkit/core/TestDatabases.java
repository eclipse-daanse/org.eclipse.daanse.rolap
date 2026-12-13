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
package org.eclipse.daanse.rolap.testkit.core;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.jdbc.datasource.testkit.api.DatabaseProvider;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * The databases of one test class, given back when they are no longer used: one activated while a test method runs
 * after that method, the others after the class. A test class holds it as
 * {@code @RegisterExtension static final TestDatabases DATABASES = new TestDatabases();}.
 *
 * <p>A container database keeps each pool's idle connections open until the pool closes, so a module whose test
 * classes never close theirs runs a server out of connections. Every activation gets a key of its own, the counter
 * first so that a database with short user names keeps it.
 */
public final class TestDatabases implements BeforeEachCallback, AfterEachCallback, AfterAllCallback {

    private static final AtomicLong ACTIVATIONS = new AtomicLong();

    private final DatabaseProvider provider = DatabaseProvider.selected();
    private final List<ActiveDatabase> ofTheClass = new CopyOnWriteArrayList<>();
    private final List<ActiveDatabase> ofTheTest = new CopyOnWriteArrayList<>();
    private volatile boolean inATest;

    /** A fresh database for this class or, called from a test method, for that method. */
    public ActiveDatabase activate(String name) {
        ActiveDatabase database = activate(provider, "t" + ACTIVATIONS.incrementAndGet() + "_" + name);
        (inATest ? ofTheTest : ofTheClass).add(database);
        return database;
    }

    /** As {@link #activate(String)}, for a database that needs no name. */
    public ActiveDatabase activate() {
        return activate("db");
    }

    /** The provider's database under the key. */
    public static ActiveDatabase activate(DatabaseProvider provider, String key) {
        return provider.activate(key);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        inATest = true;
    }

    @Override
    public void afterEach(ExtensionContext context) {
        inATest = false;
        release(ofTheTest);
    }

    @Override
    public void afterAll(ExtensionContext context) {
        release(ofTheClass);
    }

    private static void release(List<ActiveDatabase> databases) {
        for (ActiveDatabase database : databases) {
            if (database.connectionPool() != null) {
                database.connectionPool().close();
            }
        }
        databases.clear();
    }
}
