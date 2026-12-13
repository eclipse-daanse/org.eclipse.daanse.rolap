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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.daanse.rolap.testkit.difference.Outcome.Difference;
import org.eclipse.daanse.rolap.testkit.difference.Ways.Way;

/**
 * Where a run writes what it found, one directory: {@code run.tsv} (a line per statement), {@code finding-NNNN.md}
 * and {@code findings.tsv} (the first statement of each kind of difference, and how often the kind came),
 * {@code repeats.tsv}, the same as {@code failure-*} for statements every way fails alike, and {@code state.txt}.
 * A kind is the way, the kind of difference and the functions the shrunk statement uses.
 */
public final class Findings {

    /** What came of one statement. */
    public enum Verdict {
        SAME, INVALID, OUT_OF_TIME, DIFFERENT
    }

    private static final Pattern FUNCTION = Pattern.compile("\\b([A-Z][A-Za-z]+)\\s*\\(");
    private static final Pattern NAVIGATION = Pattern
            .compile("\\.(Children|Members|CurrentMember|Parent|PrevMember|FirstChild|DefaultMember|Lag|Lead|Ordinal)\\b");

    private final Path directory;
    private final Instant started = Instant.now();
    private final Map<Verdict, Long> counts = new EnumMap<>(Verdict.class);
    private final Map<String, long[]> kinds = new LinkedHashMap<>();
    private final Map<String, String> files = new LinkedHashMap<>();
    private final Map<String, long[]> failures = new LinkedHashMap<>();
    private final Map<String, String> failureFiles = new LinkedHashMap<>();
    private long seed;

    public Findings(Path directory) throws IOException {
        this.directory = directory;
        Files.createDirectories(directory);
        for (Verdict verdict : Verdict.values()) {
            counts.put(verdict, 0L);
        }
        append("run.tsv", "# No\tSeed\tCube\tVerdict\tms\tLength\tReference\n");
    }

    public Path directory() {
        return directory;
    }

    /** Notes one statement. */
    public void statement(long number, long seed, String cube, Verdict verdict, long millis, int length,
            Outcome reference) throws IOException {
        this.seed = seed;
        counts.merge(verdict, 1L, Long::sum);
        String shape = reference.isFailure() ? reference.failure() : reference.shape();
        if (shape.length() > 160) {
            shape = shape.substring(0, 160);
        }
        append("run.tsv", number + "\t" + seed + "\t" + cube + "\t" + verdict + "\t" + millis + "\t" + length + "\t"
                + shape.replace('\n', ' ').replace('\t', ' ') + "\n");
    }

    /** The kind of a difference: the way, its kind, the functions and navigations of the shrunk statement. */
    public static String kindOf(Way way, Difference difference, String shrunk) {
        TreeSet<String> words = new TreeSet<>();
        Matcher function = FUNCTION.matcher(shrunk);
        while (function.find()) {
            words.add(function.group(1));
        }
        Matcher navigation = NAVIGATION.matcher(shrunk);
        while (navigation.find()) {
            words.add("." + navigation.group(1));
        }
        for (String clause : new String[] { "NON EMPTY", "WHERE", "WITH" }) {
            if (shrunk.contains(clause)) {
                words.add(clause);
            }
        }
        return way + "/" + difference.kind() + "/" + String.join(",", words);
    }

    /** Notes a difference; returns whether its kind is new. */
    public boolean difference(long number, long seed, String cube, Way way, Difference difference, String original,
            String shrunk, int tries, Outcome reference, Outcome other) throws IOException {
        String kind = kindOf(way, difference, shrunk);
        long[] seen = kinds.computeIfAbsent(kind, k -> new long[1]);
        seen[0]++;
        if (seen[0] > 1) {
            append("repeats.tsv",
                    kind + "\t" + number + "\t" + seed + "\t" + shrunk.replace('\n', ' ') + "\n");
            writeKinds();
            return false;
        }
        String file = String.format(Locale.ROOT, "finding-%04d.md", files.size() + 1);
        files.put(kind, file);
        StringBuilder text = new StringBuilder();
        text.append("# ").append(kind).append("\n\n");
        text.append("- Way: ").append(way).append(" against REFERENCE\n");
        text.append("- Kind: ").append(difference.kind()).append("\n");
        text.append("- Where: ").append(difference.where()).append("\n");
        text.append("- Statement no. ").append(number).append(", Seed ").append(seed).append(", Cube ").append(cube)
                .append("\n");
        text.append("- Shrinking: ").append(tries).append(" tries\n\n");
        text.append("## Shrunk\n\n```mdx\n").append(shrunk).append("\n```\n\n");
        text.append("## As generated\n\n```mdx\n").append(original).append("\n```\n\n");
        text.append("## REFERENCE (shrunk)\n\n```\n").append(reference.matrix()).append("```\n\n");
        text.append("## ").append(way).append(" (shrunk)\n\n```\n").append(other.matrix()).append("```\n");
        Files.writeString(directory.resolve(file), text, StandardCharsets.UTF_8);
        writeKinds();
        return true;
    }

    /** The kind of a failure: its text with names and numbers left out, so that one rule is one kind. */
    public static String failureKindOf(String failure) {
        return failure.replaceAll("\\[[^\\]]*\\]", "[]").replaceAll("\\d+", "N").replaceAll("\\s+", " ");
    }

    /** Whether a failure of this kind was noted before; notes it either way. */
    public boolean knownFailure(String kind, long number, long seed) throws IOException {
        long[] seen = failures.computeIfAbsent(kind, k -> new long[1]);
        seen[0]++;
        writeFailures();
        return seen[0] > 1;
    }

    /** Writes the first statement of a new kind of failure, shrunk. */
    public void failure(String kind, long number, long seed, String cube, String failure, String original,
            String shrunk, int tries) throws IOException {
        String file = String.format(Locale.ROOT, "failure-%04d.md", failureFiles.size() + 1);
        failureFiles.put(kind, file);
        StringBuilder text = new StringBuilder();
        text.append("# ").append(kind).append("\n\n");
        text.append("- Message: ").append(failure).append("\n");
        text.append("- the same on every way\n");
        text.append("- Statement no. ").append(number).append(", Seed ").append(seed).append(", Cube ").append(cube)
                .append("\n");
        text.append("- Shrinking: ").append(tries).append(" tries\n\n");
        text.append("## Shrunk\n\n```mdx\n").append(shrunk).append("\n```\n\n");
        text.append("## As generated\n\n```mdx\n").append(original).append("\n```\n");
        Files.writeString(directory.resolve(file), text, StandardCharsets.UTF_8);
        writeFailures();
    }

    private void writeFailures() throws IOException {
        StringBuilder text = new StringBuilder("# Count\tKind\tFile\n");
        for (Map.Entry<String, long[]> entry : failures.entrySet()) {
            text.append(entry.getValue()[0]).append('\t').append(entry.getKey()).append('\t')
                    .append(failureFiles.getOrDefault(entry.getKey(), "")).append('\n');
        }
        Files.writeString(directory.resolve("failures.tsv"), text, StandardCharsets.UTF_8);
    }

    private void writeKinds() throws IOException {
        StringBuilder text = new StringBuilder("# Count\tKind\tFile\n");
        for (Map.Entry<String, long[]> entry : kinds.entrySet()) {
            text.append(entry.getValue()[0]).append('\t').append(entry.getKey()).append('\t')
                    .append(files.get(entry.getKey())).append('\n');
        }
        Files.writeString(directory.resolve("findings.tsv"), text, StandardCharsets.UTF_8);
    }

    /** Rewrites the counts so far. */
    public void writeState(String note) throws IOException {
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        Duration running = Duration.between(started, Instant.now());
        StringBuilder text = new StringBuilder();
        text.append("started    ").append(started).append('\n');
        text.append("running    ").append(running.toHours()).append(" h ").append(running.toMinutesPart())
                .append(" min\n");
        text.append("state      ").append(note).append('\n');
        text.append("last seed ").append(seed).append('\n');
        text.append("statements ").append(total).append('\n');
        for (Map.Entry<Verdict, Long> entry : counts.entrySet()) {
            text.append("  ").append(entry.getKey()).append(' ').append(entry.getValue()).append('\n');
        }
        text.append("kinds of failure on every way ").append(failures.size()).append('\n');
        for (Map.Entry<String, long[]> entry : failures.entrySet()) {
            text.append("  ").append(entry.getValue()[0]).append("x ").append(entry.getKey()).append("  ")
                    .append(failureFiles.getOrDefault(entry.getKey(), "")).append('\n');
        }
        text.append("kinds of difference ").append(kinds.size()).append('\n');
        for (Map.Entry<String, long[]> entry : kinds.entrySet()) {
            text.append("  ").append(entry.getValue()[0]).append("x ").append(entry.getKey()).append("  ")
                    .append(files.get(entry.getKey())).append('\n');
        }
        Files.writeString(directory.resolve("state.txt"), text, StandardCharsets.UTF_8);
    }

    public long count(Verdict verdict) {
        return counts.get(verdict);
    }

    public int kinds() {
        return kinds.size();
    }

    private void append(String file, String line) throws IOException {
        Files.writeString(directory.resolve(file), line, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }
}
