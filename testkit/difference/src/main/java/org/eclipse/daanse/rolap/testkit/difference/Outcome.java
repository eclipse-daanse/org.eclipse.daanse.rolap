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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Axis;
import org.eclipse.daanse.olap.api.result.Cell;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;

/**
 * What one way answered to one statement, as structure: either the failure (class and message), or per axis the
 * positions as unique names and the cells in row-major order, each with its value and its formatted text. Two outcomes
 * are compared structurally, never as text; the text form ({@link #matrix()}) is only for the record of a difference.
 */
public record Outcome(String failure, List<List<String>> axes, List<CellValue> cells) {

    /** A cell: an error (class and message), or a value and the text it is shown as. */
    public record CellValue(String error, Object value, String formatted) {

        @Override
        public String toString() {
            return error != null ? "#ERR " + error : value == null ? "(null)" : formatted;
        }
    }

    /** How two outcomes differ; ordered from weakest to strongest. */
    public enum Kind {
        /** the same positions and cells, in another order */
        ORDER,
        /** the same value, shown as another text */
        FORMAT,
        /** another value in a cell */
        VALUE,
        /** other positions on an axis */
        AXIS,
        /** one way failed, the other answered, or both failed differently */
        FAILURE
    }

    /** A difference: its kind and the first place it shows. */
    public record Difference(Kind kind, String where) {
    }

    private static final double TOLERANCE = 1e-9;

    /** The outcome of a statement that failed. */
    public static Outcome failed(Throwable failure) {
        return new Outcome(describe(failure), List.of(), List.of());
    }

    /** Reads a result: the positions of each axis, then every cell. */
    public static Outcome of(Result result) {
        Axis[] axes = result.getAxes();
        List<List<String>> positions = new ArrayList<>();
        int[] sizes = new int[axes.length];
        for (int a = 0; a < axes.length; a++) {
            List<String> names = new ArrayList<>();
            for (Position position : axes[a].getPositions()) {
                StringBuilder key = new StringBuilder();
                for (Member member : position) {
                    if (key.length() > 0) {
                        key.append(" × ");
                    }
                    key.append(member.getUniqueName());
                }
                names.add(key.toString());
            }
            positions.add(names);
            sizes[a] = names.size();
        }
        List<CellValue> cells = new ArrayList<>();
        int[] coordinate = new int[axes.length];
        int total = 1;
        for (int size : sizes) {
            total *= size;
        }
        for (int i = 0; i < total; i++) {
            int rest = i;
            for (int a = 0; a < axes.length; a++) {
                coordinate[a] = rest % sizes[a];
                rest /= sizes[a];
            }
            cells.add(cell(result.getCell(coordinate.clone())));
        }
        return new Outcome(null, positions, cells);
    }

    private static CellValue cell(Cell cell) {
        if (cell.isError()) {
            Object value = cell.getValue();
            return new CellValue(value instanceof Throwable t ? describe(t) : String.valueOf(value), null, null);
        }
        Object value = cell.getValue();
        if (value instanceof Number number) {
            value = number.doubleValue();
        }
        return new CellValue(null, value, cell.getFormattedValue());
    }

    /** The class and the message of a failure, the innermost cause that has a message. */
    static String describe(Throwable failure) {
        Throwable named = failure;
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t.getMessage() != null) {
                named = t;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return named.getClass().getSimpleName() + ": " + named.getMessage();
    }

    /** Cells, cells with a value, cells with an error: is the statement about something. */
    public String shape() {
        if (isFailure()) {
            return "failed";
        }
        long filled = cells.stream().filter(cell -> cell.error() == null && cell.value() != null).count();
        long errors = cells.stream().filter(cell -> cell.error() != null).count();
        return cells.size() + " cells, " + filled + " filled, " + errors + " errors";
    }

    public boolean isFailure() {
        return failure != null;
    }

    /** A failure that says nothing about the statement: a time limit or a cancellation. */
    public boolean ranOutOfTime() {
        if (failure == null) {
            return false;
        }
        String text = failure.toLowerCase(Locale.ROOT);
        return text.contains("timeout") || text.contains("timed out") || text.contains("canceled")
                || text.contains("cancelled") || text.contains("execution limit");
    }

    /** How this outcome differs from another, or null when they are the same. */
    public Difference against(Outcome other) {
        if (isFailure() || other.isFailure()) {
            if (isFailure() && other.isFailure() && failure.equals(other.failure)) {
                return null;
            }
            return new Difference(Kind.FAILURE, (failure == null ? "answered" : failure) + "  <>  "
                    + (other.failure == null ? "answered" : other.failure));
        }
        if (axes.size() != other.axes.size()) {
            return new Difference(Kind.AXIS, axes.size() + " axes <> " + other.axes.size());
        }
        boolean sameOrder = axes.equals(other.axes);
        if (!sameOrder) {
            for (int a = 0; a < axes.size(); a++) {
                List<String> mine = new ArrayList<>(axes.get(a));
                List<String> theirs = new ArrayList<>(other.axes.get(a));
                mine.sort(null);
                theirs.sort(null);
                if (!mine.equals(theirs)) {
                    return new Difference(Kind.AXIS, "axis " + a + ": " + firstApart(axes.get(a), other.axes.get(a)));
                }
            }
        }
        // the cells by position, so that another order compares the same cells
        int[][] map = sameOrder ? null : mapping(other);
        Kind worst = null;
        String where = null;
        for (int i = 0; i < cells.size(); i++) {
            int j = sameOrder ? i : remap(i, map);
            Kind kind = compare(cells.get(i), other.cells.get(j));
            if (kind != null && (worst == null || kind.compareTo(worst) > 0)) {
                worst = kind;
                where = "cell " + Arrays.toString(coordinates(i)) + " " + label(i) + ": " + cells.get(i) + "  <>  "
                        + other.cells.get(j);
            }
        }
        if (worst != null) {
            return new Difference(worst, where);
        }
        return sameOrder ? null : new Difference(Kind.ORDER, firstOrderApart(other));
    }

    private static Kind compare(CellValue a, CellValue b) {
        if (a.error != null || b.error != null) {
            return a.error != null && a.error.equals(b.error) ? null : Kind.FAILURE;
        }
        if (a.value instanceof Double x && b.value instanceof Double y) {
            if (x.equals(y)) {
                return a.formatted == null ? (b.formatted == null ? null : Kind.FORMAT)
                        : a.formatted.equals(b.formatted) ? null : Kind.FORMAT;
            }
            double scale = Math.max(1, Math.max(Math.abs(x), Math.abs(y)));
            boolean bothNaN = x.isNaN() && y.isNaN();
            return bothNaN || Math.abs(x - y) <= TOLERANCE * scale ? null : Kind.VALUE;
        }
        if (a.value == null ? b.value != null : !a.value.equals(b.value)) {
            return Kind.VALUE;
        }
        return a.formatted == null ? (b.formatted == null ? null : Kind.FORMAT)
                : a.formatted.equals(b.formatted) ? null : Kind.FORMAT;
    }

    /** Per axis: for each of my positions, the index of the same position in the other outcome. */
    private int[][] mapping(Outcome other) {
        int[][] map = new int[axes.size()][];
        for (int a = 0; a < axes.size(); a++) {
            Map<String, List<Integer>> where = new HashMap<>();
            List<String> theirs = other.axes.get(a);
            for (int i = 0; i < theirs.size(); i++) {
                where.computeIfAbsent(theirs.get(i), k -> new ArrayList<>()).add(i);
            }
            List<String> mine = axes.get(a);
            map[a] = new int[mine.size()];
            for (int i = 0; i < mine.size(); i++) {
                map[a][i] = where.get(mine.get(i)).remove(0);
            }
        }
        return map;
    }

    private int remap(int index, int[][] map) {
        int rest = index;
        int result = 0;
        int factor = 1;
        for (int a = 0; a < axes.size(); a++) {
            int size = axes.get(a).size();
            result += map[a][rest % size] * factor;
            rest /= size;
            factor *= size;
        }
        return result;
    }

    private int[] coordinates(int index) {
        int[] coordinate = new int[axes.size()];
        int rest = index;
        for (int a = 0; a < axes.size(); a++) {
            coordinate[a] = rest % axes.get(a).size();
            rest /= axes.get(a).size();
        }
        return coordinate;
    }

    private String label(int index) {
        int[] coordinate = coordinates(index);
        StringBuilder label = new StringBuilder("(");
        for (int a = 0; a < coordinate.length; a++) {
            if (a > 0) {
                label.append(" | ");
            }
            label.append(axes.get(a).get(coordinate[a]));
        }
        return label.append(')').toString();
    }

    private String firstOrderApart(Outcome other) {
        for (int a = 0; a < axes.size(); a++) {
            if (!axes.get(a).equals(other.axes.get(a))) {
                return "axis " + a + ": " + firstApart(axes.get(a), other.axes.get(a));
            }
        }
        return "";
    }

    private static String firstApart(List<String> mine, List<String> theirs) {
        for (int i = 0; i < Math.max(mine.size(), theirs.size()); i++) {
            String a = i < mine.size() ? mine.get(i) : "(none)";
            String b = i < theirs.size() ? theirs.get(i) : "(none)";
            if (!a.equals(b)) {
                return "position " + i + " " + a + "  <>  " + b + " (" + mine.size() + " <> " + theirs.size() + ")";
            }
        }
        return "";
    }

    /** The outcome as text, only for the record of a difference: positions, then cells by row. */
    public String matrix() {
        if (isFailure()) {
            return "failed: " + failure;
        }
        StringBuilder out = new StringBuilder();
        for (int a = 0; a < axes.size(); a++) {
            out.append("axis ").append(a).append(": ").append(axes.get(a).size()).append(" positions\n");
        }
        int columns = axes.isEmpty() ? 1 : axes.get(0).size();
        int limit = Math.min(cells.size(), 400);
        for (int i = 0; i < limit; i++) {
            if (i % Math.max(1, columns) == 0) {
                out.append(axes.size() > 1 ? axes.get(1).get(i / columns) : "").append(" |");
            }
            out.append(' ').append(cells.get(i));
            if ((i + 1) % Math.max(1, columns) == 0) {
                out.append('\n');
            }
        }
        if (limit < cells.size()) {
            out.append("... ").append(cells.size() - limit).append(" more cells\n");
        }
        return out.toString();
    }
}
