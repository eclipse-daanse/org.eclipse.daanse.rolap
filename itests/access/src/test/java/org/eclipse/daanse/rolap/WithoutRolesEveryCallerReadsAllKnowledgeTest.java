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

import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Found;
import org.eclipse.daanse.rolap.testkit.junit.api.DbScope;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A catalog without roles, as a server without security serves it to a client that just asks: the caller names no
 * role and reads everything the model writes, about the cube and its elements too.
 */
@RolapContextTest(value = KnowledgeCatalog.WithoutRoles.class, dbScope = DbScope.PER_CLASS)
class WithoutRolesEveryCallerReadsAllKnowledgeTest {

    @Test
    void aCallerWithoutARoleReadsAboutTheCubeAndItsElements(Context<?> context) {
        Connection connection = context.getConnection(new ConnectionProps(List.of()));
        CatalogKnowledge knowledge = connection.getCatalogReader().getKnowledge();

        assertThat(knowledge.descriptions()).as("the descriptions a caller without a role reads")
                .extracting(CatalogKnowledge.Description::id)
                .containsExactlyInAnyOrder("shop-note", "about-sales", "till", "till-amount");
        assertThat(knowledge.about(KnowledgeCatalog.AMOUNT)).as("what is read about the measure Amount")
                .extracting(Found::id).contains("turnover", "till-amount");
        assertThat(knowledge.about(KnowledgeCatalog.SALES)).as("what is read about the cube Sales")
                .extracting(Found::id).contains("about-sales", "sale");
    }
}
