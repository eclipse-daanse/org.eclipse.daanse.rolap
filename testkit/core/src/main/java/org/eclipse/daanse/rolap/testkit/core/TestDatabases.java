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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import javax.sql.DataSource;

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

    // how each database activated here is dropped: its provider under its key
    private static final Map<ActiveDatabase, Runnable> DROPS = Collections.synchronizedMap(new IdentityHashMap<>());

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

    /** The provider's database under the key; the connections its data source hands out are closed with it. */
    public static ActiveDatabase activate(DatabaseProvider provider, String key) {
        ActiveDatabase database = provider.activate(key);
        // the fixtures load through the data source, a connection of their own each time, and a test context over the
        // data source fills its own pool there
        List<Connection> handedOut = new ArrayList<>();
        ActiveDatabase active = new ActiveDatabase(tracking(database.dataSource(), handedOut), database.dialect(),
                database.connectionPool());
        DROPS.put(active, () -> {
            closeAll(handedOut);
            provider.close(key);
        });
        return active;
    }

    /** The data source; a connection it hands out stays in {@code handedOut} until it is closed. */
    static DataSource tracking(DataSource dataSource, List<Connection> handedOut) {
        if (dataSource == null) {
            return null;
        }
        return (DataSource) Proxy.newProxyInstance(TestDatabases.class.getClassLoader(),
                new Class<?>[] { DataSource.class }, (proxy, method, args) -> {
                    try {
                        Object result = method.invoke(dataSource, args);
                        if (result instanceof Connection connection) {
                            synchronized (handedOut) {
                                handedOut.removeIf(TestDatabases::closed);
                                handedOut.add(connection);
                            }
                        }
                        return result;
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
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
            close(database);
        }
        databases.clear();
    }

    /**
     * Gives a database back: closes its pool and the connections its data source handed out that are still open (a
     * test context's own pool that is never deactivated keeps some), and drops it under its key. An in-memory database
     * keeps its heap and its threads until it is dropped and its last connection is closed. A container database's
     * provider keeps its schema until the provider closes.
     */
    public static void close(ActiveDatabase database) {
        if (database == null) {
            return;
        }
        try {
            if (database.connectionPool() != null) {
                database.connectionPool().close();
            }
        } finally {
            Runnable drop = DROPS.remove(database);
            if (drop != null) {
                drop.run();
            }
        }
    }

    private static void closeAll(List<Connection> connections) {
        synchronized (connections) {
            for (Connection connection : connections) {
                try {
                    connection.close();
                } catch (SQLException e) {
                    // given back anyway: the database goes with its provider's key
                }
            }
            connections.clear();
        }
    }

    private static boolean closed(Connection connection) {
        try {
            return connection.isClosed();
        } catch (SQLException e) {
            return true;
        }
    }
}
