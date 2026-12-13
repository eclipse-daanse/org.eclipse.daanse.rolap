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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The translator reads the CSV of a tutorial as the relational way loads it. */
class CsvTableTest {

    @Test
    void aQuotedFieldKeepsItsLineBreakCommaAndDoubledQuote(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("Fact.csv");
        Files.writeString(csv, "\"KEY\",\"VALUE\"\n\"new\n    line\",4\n\"a,b\",5\n\"say \"\"hi\"\"\",6\n",
                StandardCharsets.UTF_8);
        List<Map<String, String>> rows = CsvTable.read(csv.toUri().toURL());
        assertThat(rows).extracting(r -> r.get("KEY")).containsExactly("new\n    line", "a,b", "say \"hi\"");
        assertThat(rows).extracting(r -> r.get("VALUE")).containsExactly("4", "5", "6");
    }
}
