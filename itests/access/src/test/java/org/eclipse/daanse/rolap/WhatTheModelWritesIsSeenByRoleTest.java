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
package org.eclipse.daanse.rolap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Found;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Way;
import org.eclipse.daanse.rolap.testkit.junit.api.DbScope;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.eclipse.daanse.rolap.testkit.junit.api.Roles;
import org.junit.jupiter.api.Test;

/**
 * What a catalog's CWM model writes about it reaches a ROLAP connection, and each role reads what it sees: the
 * {@code Analyst} reads it all, about the cube and its elements; the {@code Guest}, the default role, sees no cube and
 * reads only what is about the catalog and the vocabulary nothing binds, which counts as bound to the catalog, but
 * not which element of the cube a term is about.
 */
@RolapContextTest(value = KnowledgeCatalog.GuestByDefault.class, dbScope = DbScope.PER_CLASS)
class WhatTheModelWritesIsSeenByRoleTest {

    @Test
    void theAnalystReadsWhatIsWrittenAboutTheCubeAndItsElements(
            @Roles(DefaultAccessRoleCatalog.ANALYST) Connection connection) {
        CatalogKnowledge knowledge = connection.getCatalogReader().getKnowledge();

        assertThat(knowledge.descriptions()).as("the descriptions the analyst reads")
                .extracting(CatalogKnowledge.Description::id)
                .containsExactlyInAnyOrder("shop-note", "about-sales", "till", "till-amount");
        assertThat(knowledge.about(KnowledgeCatalog.AMOUNT)).as("what the analyst reads about the measure Amount")
                .extracting(Found::id, Found::way)
                .contains(tuple("turnover", Way.DIRECT), tuple("till-amount", Way.MAPPING));
        assertThat(knowledge.about(KnowledgeCatalog.CITY)).as("what the analyst reads about the level City")
                .extracting(Found::id).contains("town");
        assertThat(knowledge.about(KnowledgeCatalog.SALES)).as("what the analyst reads about the cube Sales")
                .extracting(Found::id).contains("about-sales", "sale");
    }

    @Test
    void theGuestReadsWhatIsWrittenAboutTheCatalogAndNotAboutTheCube(
            @Roles(DefaultAccessRoleCatalog.GUEST) Connection connection) {
        assertSeesOnlyTheCatalog(connection.getCatalogReader().getKnowledge());
    }

    @Test
    void aCallerWithoutARoleReadsAsTheDefaultRole(Context<?> context) {
        Connection connection = context.getConnection(new ConnectionProps(List.of()));

        assertSeesOnlyTheCatalog(connection.getCatalogReader().getKnowledge());
    }

    private static void assertSeesOnlyTheCatalog(CatalogKnowledge knowledge) {
        assertThat(knowledge.descriptions()).as("the descriptions of one who sees no cube")
                .extracting(CatalogKnowledge.Description::id).containsExactly("shop-note");
        assertThat(knowledge.terms()).as("the terms of the glossary nothing binds")
                .extracting(CatalogKnowledge.Term::id).containsExactlyInAnyOrder("turnover", "town", "takings");
        assertThat(knowledge.targets()).as("the elements one who sees no cube reads about")
                .allSatisfy(target -> assertThat(target.cube()).as("the cube of %s", target).isNull());
        assertThat(knowledge.about(KnowledgeCatalog.CATALOG)).as("what is written about the catalog")
                .extracting(Found::id).contains("shop-note");
    }
}
