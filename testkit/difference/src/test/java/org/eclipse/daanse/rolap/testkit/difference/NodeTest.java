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

import java.util.List;

import org.eclipse.daanse.rolap.testkit.difference.Node.Kind;
import org.junit.jupiter.api.Test;

class NodeTest {

    private static Node member(String name) {
        return Node.text(Kind.MEMBER, "[H]", name);
    }

    @Test
    void placesTakeTheChildrenAndALeafStaysAsItIs() {
        Node set = Node.of(Kind.SET, "[H]", "TopCount($0, 2, $1)", member("[H].[a]"), Node.text(Kind.NUMBER, null, "[M].[$1]"));
        assertThat(set.render()).isEqualTo("TopCount([H].[a], 2, [M].[$1])");
    }

    @Test
    void aListJoinsItsChildrenAndLosesOne() {
        Node list = Node.list(Kind.SET, "[H]", "{", ", ", "}", List.of(member("[a]"), member("[b]"), member("[c]")));
        assertThat(list.render()).isEqualTo("{[a], [b], [c]}");
        assertThat(list.without(1).render()).isEqualTo("{[a], [c]}");
        assertThat(list.without(1).children()).hasSize(2);
    }

    @Test
    void aSimplerTemplateKeepsTheChildren() {
        Node axis = Node.of(Kind.AXIS, null, "NON EMPTY $0 ON ROWS", member("[a]")).orSimpler("$0 ON ROWS");
        Node plain = axis.withTemplate(axis.simpler().get(0));
        assertThat(plain.render()).isEqualTo("[a] ON ROWS");
        assertThat(plain.children()).containsExactlyElementsOf(axis.children());
    }

    @Test
    void aPathReachesAndReplacesAPartBelow() {
        Node inner = Node.of(Kind.SET, "[H]", "Hierarchize($0)", member("[a]"));
        Node outer = Node.of(Kind.SET, "[H]", "Head($0, 1)", inner);
        assertThat(outer.at(List.of(0, 0)).render()).isEqualTo("[a]");
        Node replaced = outer.replace(List.of(0), member("[b]"));
        assertThat(replaced.render()).isEqualTo("Head([b], 1)");
        assertThat(outer.render()).isEqualTo("Head(Hierarchize([a]), 1)");
    }
}
