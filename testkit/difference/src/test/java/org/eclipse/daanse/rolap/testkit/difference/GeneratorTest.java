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
package org.eclipse.daanse.rolap.testkit.difference;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.daanse.rolap.testkit.difference.Vocabulary.CubeWords;
import org.eclipse.daanse.rolap.testkit.difference.Vocabulary.HierarchyWords;
import org.eclipse.daanse.rolap.testkit.difference.Vocabulary.LevelWords;
import org.junit.jupiter.api.Test;

class GeneratorTest {

    private static HierarchyWords hierarchy(String name) {
        String h = "[" + name + "].[" + name + "]";
        LevelWords all = new LevelWords(h + ".[(All)]", 0, 1, List.of(h + ".[All]"), List.of(h + ".[All]"));
        LevelWords top = new LevelWords(h + ".[Top]", 1, 3, List.of(h + ".[a]", h + ".[b]", h + ".[c]"),
                List.of(h + ".[a]", h + ".[b]"));
        LevelWords leaf = new LevelWords(h + ".[Leaf]", 2, 9, List.of(h + ".[a].[1]", h + ".[b].[2]", h + ".[c].[3]"),
                List.of(h + ".[a].[1]"));
        return new HierarchyWords(h, true, List.of(all, top, leaf));
    }

    private static final CubeWords CUBE = new CubeWords("Sales", List.of("[Measures].[Amount]", "[Measures].[Count]"),
            List.of("[Measures].[Ratio]"), List.of(hierarchy("Geo"), hierarchy("Product"), hierarchy("Time")));

    /** Every name the vocabulary has: cube, measures, hierarchies, levels, members. */
    private static Set<String> known() {
        Set<String> names = new HashSet<>(CUBE.measures());
        names.add(CUBE.bracketed());
        for (HierarchyWords h : CUBE.hierarchies()) {
            names.add(h.uniqueName());
            for (LevelWords level : h.levels()) {
                names.add(level.uniqueName());
                names.addAll(level.members());
                names.addAll(level.filled());
            }
        }
        return names;
    }

    @Test
    void theSameSeedGivesTheSameStatementAndOthersOthers() {
        Set<String> texts = new HashSet<>();
        for (long seed = 0; seed < 60; seed++) {
            String one = new Generator(CUBE, seed).query().render();
            assertThat(new Generator(CUBE, seed).query().render()).isEqualTo(one);
            texts.add(one);
        }
        assertThat(texts).hasSizeGreaterThan(55);
    }

    @Test
    void everyNameComesFromTheVocabularyOrFromTheStatementItself() {
        Pattern chain = Pattern.compile("\\[[^\\]]+\\](?:\\.\\[[^\\]]+\\])*");
        Pattern own = Pattern.compile("\\[Measures\\]\\.\\[F\\d+\\]|\\[S\\d+\\]|.*\\.\\[C\\d+\\]");
        Set<String> known = known();
        for (long seed = 0; seed < 300; seed++) {
            String mdx = new Generator(CUBE, seed).query().render();
            Matcher names = chain.matcher(mdx);
            while (names.find()) {
                String name = names.group();
                assertThat(known.contains(name) || own.matcher(name).matches())
                        .as("seed %d names %s in%n%s", seed, name, mdx).isTrue();
            }
            assertThat(mdx).contains("SELECT").contains("FROM [Sales]");
        }
    }

    @Test
    void aFormulaIsNamedBeforeItIsUsed() {
        for (long seed = 0; seed < 300; seed++) {
            String mdx = new Generator(CUBE, seed).query().render();
            Matcher formula = Pattern.compile("\\[Measures\\]\\.\\[F(\\d+)\\]").matcher(mdx);
            while (formula.find()) {
                String defined = "MEMBER [Measures].[F" + formula.group(1) + "] AS";
                assertThat(mdx.indexOf(defined)).as("seed %d%n%s", seed, mdx).isBetween(0, formula.start());
            }
        }
    }
}
