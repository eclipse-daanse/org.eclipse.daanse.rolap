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
package org.eclipse.daanse.rolap.testkit.worlds;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.knowledge.CatalogKnowledge;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Binding;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Container;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Problem;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Term;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.junit.jupiter.api.Test;

/** A world takes the glossaries of the everyday vocabulary it shows and binds them to its elements. */
class TheEverydayVocabularyTest {

    @Test
    void theVocabularyHoldsAGlossaryPerSubjectBoundToNothingUntilImported() {
        CatalogKnowledge words = SmallWorld.vocabulary();
        assertThat(words.containers()).extracting(Container::id)
                .containsExactly("geo", "time", "genre", "customer", "product", "sales");
        assertThat(words.containers().stream().flatMap(c -> c.items().stream()))
                .as("every term in its glossary")
                .containsExactlyElementsOf(words.terms().stream().map(Term::id).toList());
        assertThat(words.problems()).as("what the vocabulary reports").extracting(Problem::code).containsOnly("K15");
    }

    @Test
    void aWorldBindsTheGlossaryItImportsToItsDimension() {
        Target geo = Target.in("Sales", ElementType.DIMENSION, "[Geo]");
        CatalogDef catalog = Olap.catalog("Shop")
                .cube("Sales", c -> c.dimension("Geo", d -> d.hierarchy(h -> h.level("Country").level("City")))
                        .measure("Amount"))
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k.imports(SmallWorld.VOCABULARY, "geo", geo))
                .build();

        CatalogKnowledge known = catalog.knowledge();
        assertThat(known.problems()).as("what the knowledge reports").isEmpty();
        assertThat(known.bindings()).containsExactly(new Binding("geo", geo));
        assertThat(known.seenBy(geo::equals).terms()).as("the terms one sees who sees the dimension")
                .extracting(Term::id).containsExactly("geo.country", "geo.state", "geo.city");
    }
}
