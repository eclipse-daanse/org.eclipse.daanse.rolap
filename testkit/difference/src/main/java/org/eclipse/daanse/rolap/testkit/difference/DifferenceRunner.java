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
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.eclipse.daanse.rolap.testkit.difference.Findings.Verdict;
import org.eclipse.daanse.rolap.testkit.difference.Outcome.Difference;
import org.eclipse.daanse.rolap.testkit.difference.Vocabulary.CubeWords;
import org.eclipse.daanse.rolap.testkit.difference.Ways.Way;

/**
 * Runs generated statements in every {@link Ways way} and writes each difference, shrunk, to the {@link Findings};
 * it stops after its count or hours, or when a file {@code STOP} appears in its base directory.
 *
 * <p>Settings as system properties {@code daanse.difference.<name>}: {@code base} (directory, default
 * {@code ~/.cache/daanse-gate/differenz}), {@code seed} (default: the clock), {@code count}, {@code hours} (0: no
 * end), {@code budget} (milliseconds for one execution, 30 000), {@code shrink} (tries, 150), {@code polite} (true:
 * wait while on battery, measuring or busy), {@code db} (duckdb), {@code cube} (only this cube), {@code print} (each
 * statement to standard out), and {@code standard.<key>} for a setting of the standard context alone. Seed and number
 * of a statement give it again: {@code -Ddaanse.difference.seed=<seed> -Ddaanse.difference.count=1}.
 */
public final class DifferenceRunner {

    private static final String PREFIX = "daanse.difference.";
    /** A measurement on this machine: its probe JVMs and the scripts that wait for quiet before starting them. */
    private static final Pattern MEASUREMENT = Pattern.compile("daanse\\.measure=true|(^|[/ ])mess[-\\w]*\\.sh");

    private DifferenceRunner() {
    }

    public static void main(String[] args) throws Exception {
        Path base = Path.of(setting("base", System.getProperty("user.home") + "/.cache/daanse-gate/differenz"));
        long seed = Long.parseLong(setting("seed", Long.toString(System.currentTimeMillis())));
        long count = Long.parseLong(setting("count", Long.toString(Long.MAX_VALUE)));
        double hours = Double.parseDouble(setting("hours", "0"));
        long budget = Long.parseLong(setting("budget", "30000"));
        int shrinkTries = Integer.parseInt(setting("shrink", "150"));
        boolean polite = Boolean.parseBoolean(setting("polite", "true"));
        String cubeName = setting("cube", null);
        boolean print = Boolean.parseBoolean(setting("print", "false"));
        long end = hours > 0 ? System.currentTimeMillis() + (long) (hours * 3_600_000) : Long.MAX_VALUE;

        Path directory = base.resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")));
        Findings findings = new Findings(directory);
        Path stop = base.resolve("STOP");
        System.out.println("difference checker: " + directory + ", seed " + seed + ", stop with " + stop);

        Map<String, Object> standardSettings = new TreeMap<>();
        for (String name : System.getProperties().stringPropertyNames()) {
            if (name.startsWith(PREFIX + "standard.")) {
                standardSettings.put(name.substring((PREFIX + "standard.").length()), typed(System.getProperty(name)));
            }
        }
        try (Ways ways = Ways.overFoodMart(setting("db", "duckdb"), budget, standardSettings)) {
            List<CubeWords> cubes = ways.vocabulary(12).cubes().stream()
                    .filter(cube -> cubeName == null || cube.name().equals(cubeName)).toList();
            findings.writeState("cubes " + cubes.stream().map(CubeWords::name).toList() + ", standard " + standardSettings);
            Shrinker shrinker = new Shrinker(shrinkTries);
            long lastQuietCheck = 0;
            for (long number = 0; number < count; number++) {
                if (Files.exists(stop) || System.currentTimeMillis() > end) {
                    break;
                }
                if (polite && System.currentTimeMillis() - lastQuietCheck > 5_000) {
                    waitForTheMachine(findings, stop);
                    lastQuietCheck = System.currentTimeMillis();
                }
                long statementSeed = seed + number;
                CubeWords cube = cubes.get(new Random(statementSeed).nextInt(cubes.size()));
                Node query = new Generator(cube, statementSeed).query();
                String mdx = query.render();
                long started = System.nanoTime();
                Map<Way, Outcome> outcomes = ways.runAll(mdx);
                long millis = (System.nanoTime() - started) / 1_000_000;
                Outcome reference = outcomes.get(Way.REFERENCE);
                Verdict verdict = Verdict.SAME;
                Way differing = null;
                Difference difference = null;
                for (Map.Entry<Way, Outcome> entry : outcomes.entrySet()) {
                    if (entry.getValue().ranOutOfTime()) {
                        verdict = Verdict.OUT_OF_TIME;
                    }
                }
                if (verdict != Verdict.OUT_OF_TIME) {
                    for (Map.Entry<Way, Outcome> entry : outcomes.entrySet()) {
                        if (entry.getKey() != Way.REFERENCE && difference == null) {
                            difference = entry.getValue().against(reference);
                            differing = difference == null ? null : entry.getKey();
                        }
                    }
                    verdict = difference != null ? Verdict.DIFFERENT
                            : reference.isFailure() ? Verdict.INVALID : Verdict.SAME;
                }
                findings.statement(number, statementSeed, cube.name(), verdict, millis, mdx.length(), reference);
                if (print) {
                    System.out.println("--- " + number + " seed " + statementSeed + " " + verdict + " " + millis
                            + " ms, " + reference.shape() + "\n" + mdx);
                }
                if (verdict == Verdict.DIFFERENT) {
                    record(ways, findings, shrinker, number, statementSeed, cube, query, differing, difference);
                } else if (verdict == Verdict.INVALID) {
                    String kind = Findings.failureKindOf(reference.failure());
                    if (!findings.knownFailure(kind, number, statementSeed)) {
                        Shrinker.Shrunk shrunk = shrinker.shrink(query, candidate -> {
                            Outcome again = ways.run(Way.REFERENCE, candidate);
                            return again.isFailure() && Findings.failureKindOf(again.failure()).equals(kind);
                        });
                        findings.failure(kind, number, statementSeed, cube.name(), reference.failure(), mdx,
                                shrunk.node().render(), shrunk.tries());
                    }
                }
                if (number % 20 == 0 || verdict == Verdict.DIFFERENT) {
                    findings.writeState("running, statement " + number);
                }
            }
            findings.writeState(Files.exists(stop) ? "stopped by " + stop : "ended");
        }
        System.out.println("difference checker ended: " + directory);
        System.exit(0);
    }

    /** Shrinks a statement while the way still differs from the reference in the same kind. */
    static Shrinker.Shrunk shrinkAgainst(Ways ways, Shrinker shrinker, Node query, Way way, Outcome.Kind kind) {
        return shrinker.shrink(query, mdx -> {
            Outcome reference = ways.run(Way.REFERENCE, mdx);
            Outcome other = ways.run(way, mdx);
            if (reference.ranOutOfTime() || other.ranOutOfTime()) {
                return false;
            }
            Difference again = other.against(reference);
            return again != null && again.kind() == kind;
        });
    }

    private static void record(Ways ways, Findings findings, Shrinker shrinker, long number, long seed,
            CubeWords cube, Node query, Way way, Difference difference) throws IOException {
        Shrinker.Shrunk shrunk = shrinkAgainst(ways, shrinker, query, way, difference.kind());
        String text = shrunk.node().render();
        Outcome reference = ways.run(Way.REFERENCE, text);
        Outcome other = ways.run(way, text);
        Difference shown = other.against(reference);
        findings.difference(number, seed, cube.name(), way, shown != null ? shown : difference, query.render(), text,
                shrunk.tries(), reference, other);
    }

    /** Waits while the machine runs on battery, a measurement runs, or the load is high. */
    private static void waitForTheMachine(Findings findings, Path stop) throws IOException, InterruptedException {
        double limit = Runtime.getRuntime().availableProcessors() / 2.0;
        while (!Files.exists(stop)) {
            String reason = onBattery() ? "on battery" : measurementRuns() ? "a measurement runs"
                    : load() > limit ? "load " + load() + " above " + limit : null;
            if (reason == null) {
                return;
            }
            findings.writeState("waiting: " + reason);
            Thread.sleep(30_000);
        }
    }

    private static boolean onBattery() {
        Path ac = Path.of("/sys/class/power_supply/AC/online");
        try {
            return Files.exists(ac) && Files.readString(ac).trim().equals("0");
        } catch (IOException unreadable) {
            return false;
        }
    }

    private static double load() {
        try {
            return Double.parseDouble(Files.readString(Path.of("/proc/loadavg")).split(" ")[0]);
        } catch (IOException | RuntimeException unreadable) {
            return 0;
        }
    }

    private static boolean measurementRuns() {
        try (DirectoryStream<Path> processes = Files.newDirectoryStream(Path.of("/proc"), "[0-9]*")) {
            for (Path process : processes) {
                try {
                    String command = new String(Files.readAllBytes(process.resolve("cmdline")),
                            StandardCharsets.UTF_8).replace('\0', ' ');
                    if (MEASUREMENT.matcher(command).find()) {
                        return true;
                    }
                } catch (IOException gone) {
                    // the process ended while we looked
                }
            }
        } catch (IOException unreadable) {
            return false;
        }
        return false;
    }

    /** A setting as the context takes it: true/false, a whole number, or text. */
    static Object typed(String value) {
        if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)) {
            return Boolean.valueOf(value);
        }
        return value.matches("-?\\d+") ? Integer.valueOf(value) : value;
    }

    private static String setting(String name, String fallback) {
        return System.getProperty(PREFIX + name, fallback);
    }
}
