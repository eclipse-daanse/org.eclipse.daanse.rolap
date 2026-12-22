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
package org.eclipse.daanse.rolap.testkit.worlds;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.sql.DataSource;

import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.jdbc.datasource.testkit.api.DatabaseProvider;
import org.eclipse.daanse.mdx.parser.ccc.CCCMdxParserProvider;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Cell;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Container;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ContainerKind;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Term;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.provider.core.OlapProvider;
import org.eclipse.daanse.olap.provider.store.MemoryStore;
import org.eclipse.daanse.olap.testkit.result.QueryOutcome;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.olap.testkit.world.Quizzes;
import org.eclipse.daanse.olap.testkit.world.WorldLedger;
import org.eclipse.daanse.rolap.testkit.core.FunctionServices;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.core.TestDatabases;
import org.eclipse.daanse.sql.dialect.api.Dialect;

/**
 * A small world for one feature: a few tables of a few rows and a catalog over them, written in code and run in both
 * arts, the programmatic provider over the rows in memory and ROLAP over them in a database of its own.
 */
public final class SmallWorld {

    /** The arts a world runs on. */
    public enum Art {
        /** The relational art over the rows in a database of its own. */
        ROLAP,
        /** The programmatic provider over the rows held in memory. */
        PROVIDER
    }

    /** The answers of a quiz, run on the connection its question was asked on, as the question was run. */
    private static Function<String, QueryOutcome> again(
            Connection connection) {
        return mdx -> Quizzes.outcome(mdx, () -> connection.execute(connection.parseQuery(mdx)));
    }

    /** The failure of a query; a question with a quiz fails at once, for a quiz needs the right answer. */
    private static RuntimeException quizless(Ask ask, RuntimeException failure) {
        if (ask.quiz().declared()) {
            throw new AssertionError("a question with a quiz answers; this one fails: " + failure.getMessage() + "\n"
                    + ask.mdx(), failure);
        }
        return failure;
    }

    /** A world opened on one art; closing it closes the context and the database. */
    public interface Opened extends AutoCloseable {

        Art art();

        Context<?> context();

        default Connection connection() {
            return context().getConnectionWithDefaultRole();
        }

        /** The query; a world says what it asks with {@link #execute(String, String, String)} instead. */
        default Result execute(String mdx) {
            return execute(Ask.plain(mdx));
        }

        /** The query {@code mdx} and the question it answers, short and long (see {@link Ask}). */
        default Result execute(String shortQuestion, String longQuestion, String mdx) {
            return execute(Ask.of(shortQuestion, longQuestion, mdx));
        }

        /** The query {@code mdx} and its question, short, long and as a hurried user types it (see {@link Ask}). */
        default Result execute(String shortQuestion, String longQuestion, String typedQuestion, String mdx) {
            return execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        }

        /**
         * The query with its question, or with the reason it asks none ({@link Ask#skip}); with
         * {@code -Ddaanse.worldledger=<dir>} the question, the query and its answer go into the {@link WorldLedger}. A
         * question's quiz ({@link Ask#wrong}) runs on the same connection when the world closes.
         */
        default Result execute(Ask ask) {
            Connection connection = connection();
            try {
                Result result = WorldLedger.recorded(art().name(), ask, List.of(), null,
                        () -> connection.execute(connection.parseQuery(ask.mdx())));
                Quizzes.asked(context(), art().name(), ask, List.of(), null, result, again(connection));
                return result;
            } catch (RuntimeException e) {
                throw quizless(ask, e);
            }
        }


        /**
         * The rows of a DRILLTHROUGH statement; a world says what it asks with
         * {@link #drill(String, String, String)} instead.
         */
        default Rows drill(String mdx) {
            return drill(Ask.plain(mdx));
        }

        /**
         * The rows behind a cell by a DRILLTHROUGH statement and the question it answers, short and long, as for
         * {@link #execute(String, String, String)}.
         */
        default Rows drill(String shortQuestion, String longQuestion, String mdx) {
            return drill(Ask.of(shortQuestion, longQuestion, mdx));
        }

        /** The rows of a DRILLTHROUGH statement with its question, or with the reason it asks none. */
        default Rows drill(Ask ask) {
            if (ask.quiz().declared()) {
                throw new IllegalStateException("a drill-through question has no quiz:\n" + ask.mdx());
            }
            Connection connection = connection();
            return WorldLedger.drilled(art().name(), ask, () -> Rows.read(connection, ask.mdx()), Rows::asLedger);
        }

        @Override
        void close() throws Exception;
    }

    /**
     * The rows of a DRILLTHROUGH statement, read whole: the labels of its columns and each row with its values as the
     * driver gives them (a value may be null).
     */
    public record Rows(List<String> labels, List<List<Object>> values) {

        static Rows read(Connection connection, String mdx) {
            try (ResultSet found = connection.createStatement().executeQuery(connection.parseStatement(mdx),
                    Optional.empty(), null)) {
                int columns = found.getMetaData().getColumnCount();
                List<String> labels = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    labels.add(found.getMetaData().getColumnLabel(i));
                }
                List<List<Object>> values = new ArrayList<>();
                while (found.next()) {
                    List<Object> row = new ArrayList<>();
                    for (int i = 1; i <= columns; i++) {
                        row.add(found.getObject(i));
                    }
                    values.add(Collections.unmodifiableList(row));
                }
                return new Rows(List.copyOf(labels), Collections.unmodifiableList(values));
            } catch (SQLException e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        }

        /** The rows as the ledger writes them: the labels, then the values. */
        Map<String, Object> asLedger() {
            Map<String, Object> rows = new LinkedHashMap<>();
            rows.put("labels", labels);
            rows.put("values", values);
            return rows;
        }
    }

    private static final AtomicLong ACTIVATIONS = new AtomicLong();

    private final DatabaseSchemaDef schema;
    private final Map<String, List<List<Object>>> rows = new LinkedHashMap<>();
    private final Map<String, Object> config = new LinkedHashMap<>();

    private SmallWorld(DatabaseSchemaDef schema) {
        this.schema = schema;
    }

    /** A world of the tables {@code tables} declares, without rows yet. */
    /** The name a world gives the {@link #vocabulary()} as its knowledge package. */
    public static final String VOCABULARY = "everyday";

    /**
     * The everyday vocabulary the worlds share, one glossary per subject ({@code geo}, {@code time}, {@code genre},
     * {@code customer}, {@code product}, {@code sales}); a world imports the glossaries its feature shows and binds
     * them to its elements.
     */
    public static CatalogKnowledge vocabulary() {
        CatalogKnowledge.Builder words = new CatalogKnowledge.Builder();
        glossary(words, "geo", "Geo",
                "Country", "A country a sale was made in: Germany, France or the USA.",
                "State", "A state of its country: Thuringia, Bavaria and Saxony in Germany, Ile-de-France in France, "
                        + "California and Texas in the USA.",
                "City", "A city of its state: Jena, Erfurt and Weimar in Thuringia, Munich and Nuremberg in Bavaria, "
                        + "Leipzig and Dresden in Saxony, Paris, Los Angeles and Austin; Jena is where every example "
                        + "starts.");
        glossary(words, "time", "Time",
                "Year", "A calendar year, 2024 or 2025; the fiscal year begins in July.",
                "Quarter", "A quarter of its year, Q1 to Q4.",
                "Month", "A month of its quarter.",
                "Day", "A day of its month.");
        glossary(words, "genre", "Genre",
                "Genre", "The genre of a record: Rock, Pop or Jazz.");
        glossary(words, "customer", "Customer",
                "Gender", "The gender of a customer, f or m.",
                "Age group", "The age group of a customer by decade, such as Anna in her 30s and Ben in his 40s.");
        glossary(words, "product", "Product",
                "Category", "The category of a product: Boats or Books.",
                "Product", "A product of its category: Motor Boat and Sail Boat are boats, Atlas and Novel books.");
        glossary(words, "sales", "Sales",
                "Amount", "The amount of a sale: 10, 20, 40, 80, 160 and on, each twice the one before, so that every "
                        + "sum names the sales it holds.");
        return words.build();
    }

    private static void glossary(CatalogKnowledge.Builder words, String id, String name, String... termsAndMeanings) {
        List<String> items = new ArrayList<>();
        for (int i = 0; i < termsAndMeanings.length; i += 2) {
            String term = id + "." + termsAndMeanings[i].toLowerCase(Locale.ROOT).replace(' ', '-');
            words.term(new Term(term, termsAndMeanings[i], "en", name, termsAndMeanings[i + 1]));
            items.add(term);
        }
        words.container(new Container(id, ContainerKind.GLOSSARY, name, "en", null, items));
    }

    public static SmallWorld of(Consumer<DatabaseSchemaDef.Builder> tables) {
        return new SmallWorld(DatabaseSchemaDef.build(null, tables));
    }

    /** The tables, for the catalog to name. */
    public DatabaseSchemaDef schema() {
        return schema;
    }

    public TableDef table(String name) {
        return schema.table(name).orElseThrow(() -> new IllegalArgumentException("no table " + name));
    }

    public PhysicalColumnDef column(String table, String column) {
        return table(table).columnNamed(column);
    }

    /** Adds a row, its values in the order of the table's columns; {@code null} is no value (SQL NULL). */
    public SmallWorld row(String table, Object... values) {
        TableDef def = table(table);
        if (values.length != def.columns().size()) {
            throw new IllegalArgumentException(table + " has " + def.columns().size() + " columns, the row "
                    + values.length + " values: " + Arrays.toString(values));
        }
        rows.computeIfAbsent(table, t -> new ArrayList<>()).add(Arrays.asList(values));
        return this;
    }

    /**
     * Adds the rows of a table written as CSV text, so that a test class carries its data in a text block: the first
     * line names the columns in the table's order, a field is quoted as in a CSV file, the word {@code NULL} or an
     * empty field is no value. A number is read as the column's kind says, a date as ISO text.
     */
    /** A configuration value both arts' contexts take (a key of {@code ConfigConstants}). */
    public SmallWorld config(String key, Object value) {
        config.put(key, value);
        return this;
    }

    public SmallWorld csv(String table, String text) {
        TableDef def = table(table);
        List<String> lines = text.strip().lines().filter(line -> !line.isBlank()).toList();
        if (lines.isEmpty()) {
            return this;
        }
        List<String> header = CsvTable.split(lines.get(0).strip());
        List<String> declared = def.columns().stream().map(PhysicalColumnDef::name).toList();
        if (!header.equals(declared)) {
            throw new IllegalArgumentException(table + " declares " + declared + ", the CSV names " + header);
        }
        for (String line : lines.subList(1, lines.size())) {
            List<String> fields = CsvTable.split(line.strip());
            Object[] values = new Object[declared.size()];
            for (int c = 0; c < values.length; c++) {
                String field = c < fields.size() ? fields.get(c) : null;
                values[c] = field == null || field.isEmpty() || field.equals("NULL") ? null
                        : parse(def.columns().get(c), field);
            }
            row(table, values);
        }
        return this;
    }

    private static Object parse(PhysicalColumnDef column, String field) {
        return switch (column.type()) {
        case STRING -> field;
        case INTEGER -> Long.valueOf(field.trim());
        case NUMERIC -> new BigDecimal(field.trim());
        case BOOLEAN -> Boolean.valueOf(field.trim());
        case DATE -> LocalDate.parse(field.trim());
        case TIME -> LocalTime.parse(field.trim());
        case TIMESTAMP -> LocalDateTime.parse(field.trim().replace(' ', 'T'));
        };
    }

    /** The world on one art, its catalog {@code catalog}. */
    public Opened open(Art art, CatalogDef catalog) throws Exception {
        return switch (art) {
        case ROLAP -> rolap(catalog);
        case PROVIDER -> provider(catalog);
        };
    }

    private Opened rolap(CatalogDef catalog) throws Exception {
        DatabaseProvider provider = DatabaseProvider.selected();
        String key = "small" + ACTIVATIONS.incrementAndGet();
        ActiveDatabase database = TestDatabases.activate(provider, key);
        try {
            fill(database.dataSource(), database.dialect());
            TestContext context = new TestContext(database.connectionPool(), database.dialect(),
                    CatalogDescriptionSupplier.of(catalog));
            config.forEach(context::putConfigValue);
            return opened(Art.ROLAP, context, () -> {
                try {
                    context.deactivate(Map.of());
                } finally {
                    TestDatabases.close(database);
                }
            });
        } catch (Exception | Error e) {
            TestDatabases.close(database);
            throw e;
        }
    }


    private Opened provider(CatalogDef catalog) {
        Map<String, List<Map<String, String>>> held = new LinkedHashMap<>();
        for (TableDef table : schema.tables()) {
            List<Map<String, String>> texts = new ArrayList<>();
            for (List<Object> row : rows.getOrDefault(table.name(), List.of())) {
                Map<String, String> text = new LinkedHashMap<>();
                for (int c = 0; c < row.size(); c++) {
                    text.put(table.columns().get(c).name(), text(row.get(c)));
                }
                texts.add(text);
            }
            held.put(table.name(), texts);
        }
        MemoryStore store = new DescriptionLoader(Map.of(), held).store(catalog);
        var starter = OlapProvider.context(catalog).members(store).cells(store)
                .functions(FunctionServices.standard()).parser(new CCCMdxParserProvider());
        config.forEach(starter::config);
        var context = starter.start();
        return opened(Art.PROVIDER, context, context::close);
    }

    private static Opened opened(Art art, Context<?> context, Closer closer) {
        return new Opened() {
            @Override
            public Art art() {
                return art;
            }

            @Override
            public Context<?> context() {
                return context;
            }

            @Override
            public void close() throws Exception {
                try {
                    // the quizzes run before the context closes, after the test asked everything
                    Quizzes.closing(context, art.name());
                    if (WorldLedger.active()) {
                        WorldLedger.described(art.name(), context);
                    }
                } finally {
                    closer.close();
                }
            }

            @Override
            public String toString() {
                return art.name();
            }
        };
    }

    @FunctionalInterface
    private interface Closer {
        void close() throws Exception;
    }

    /** The tables made from the relational half, each filled with its rows. */
    private void fill(DataSource dataSource, Dialect dialect) throws Exception {
        try (java.sql.Connection jdbc = dataSource.getConnection(); Statement statement = jdbc.createStatement()) {
            for (TableDef table : schema.tables()) {
                if (table.kind() != TableDef.Kind.TABLE) {
                    continue;
                }
                String name = dialect.quoteIdentifier(table.name());
                List<String> columns = new ArrayList<>();
                List<String> marks = new ArrayList<>();
                for (PhysicalColumnDef column : table.columns()) {
                    columns.add(dialect.quoteIdentifier(column.name()) + " " + sqlType(column));
                    marks.add("?");
                }
                statement.execute("DROP TABLE IF EXISTS " + name);
                statement.execute("CREATE TABLE " + name + " (" + String.join(", ", columns) + ")");
                List<List<Object>> values = rows.getOrDefault(table.name(), List.of());
                if (values.isEmpty()) {
                    continue;
                }
                try (PreparedStatement insert = jdbc.prepareStatement("INSERT INTO " + name + " VALUES ("
                        + String.join(", ", marks) + ")")) {
                    for (List<Object> row : values) {
                        for (int c = 0; c < row.size(); c++) {
                            insert.setObject(c + 1, jdbcValue(row.get(c)));
                        }
                        insert.addBatch();
                    }
                    insert.executeBatch();
                }
            }
        }
    }

    /** The column's own SQL type where the description gives one, else the plain type of its kind. */
    private static String sqlType(PhysicalColumnDef column) {
        if (column.sqlType().isPresent()) {
            return column.sqlType().get();
        }
        return switch (column.type()) {
        case STRING -> "VARCHAR(" + column.size().orElse(255) + ")";
        case INTEGER -> "INTEGER";
        case NUMERIC -> "DECIMAL(" + column.size().orElse(18) + ", " + column.scale().orElse(4) + ")";
        case BOOLEAN -> "BOOLEAN";
        case DATE -> "DATE";
        case TIME -> "TIME";
        case TIMESTAMP -> "TIMESTAMP";
        };
    }

    private static Object jdbcValue(Object value) {
        if (value instanceof LocalDate date) {
            return Date.valueOf(date);
        }
        if (value instanceof LocalDateTime time) {
            return Timestamp.valueOf(time);
        }
        return value;
    }

    /** A value as the provider's loader reads a CSV field: its text, the word NULL for none. */
    private static String text(Object value) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        return value.toString();
    }

    // ---- reading a result, structured

    /** The value of the cell at {@code coordinates} (column first), {@code null} if empty. */
    public static Object value(Result result, int... coordinates) {
        return result.getCell(coordinates).getValue();
    }

    /** The value of the cell at {@code coordinates}, a number as a Double in both arts, {@code null} if empty. */
    public static Object plainValue(Result result, int... coordinates) {
        Object value = value(result, coordinates);
        return value instanceof Number number ? (Object) number.doubleValue() : value;
    }

    /** The cell at {@code coordinates} as a client shows it: its formatted value. */
    public static String formatted(Result result, int... coordinates) {
        return result.getCell(coordinates).getFormattedValue();
    }

    /** The message of the cell at {@code coordinates} if it is an error, {@code null} otherwise. */
    public static String error(Result result, int... coordinates) {
        Cell cell = result.getCell(coordinates);
        if (!cell.isError()) {
            return null;
        }
        return cell.getValue() instanceof Throwable failed ? String.valueOf(failed.getMessage())
                : cell.getFormattedValue();
    }

    /** The value of the cell at {@code coordinates} as a number, {@code null} if empty. */
    public static Double number(Result result, int... coordinates) {
        Object value = value(result, coordinates);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        throw new AssertionError("the cell " + Arrays.toString(coordinates) + " holds no number but " + value + " ("
                + value.getClass().getSimpleName() + ")");
    }

    /** The names of the members along an axis, one per position; a position of a tuple names its last member. */
    public static List<String> names(Result result, int axis) {
        List<String> names = new ArrayList<>();
        for (Position position : result.getAxes()[axis].getPositions()) {
            names.add(position.get(position.size() - 1).getName());
        }
        return names;
    }

    /**
     * The unique names of the last member of each position along an axis, from the top level down
     * ({@code [Geo].[Geo].[Germany].[Jena]}), the same in both arts.
     */
    public static List<String> paths(Result result, int axis) {
        List<String> paths = new ArrayList<>();
        for (Position position : result.getAxes()[axis].getPositions()) {
            Member member = position.get(position.size() - 1);
            List<String> names = new ArrayList<>();
            for (Member m = member; m != null; m = m.getParentMember()) {
                if (m.isAll() && m != member) {
                    break;
                }
                names.add(0, m.getName());
            }
            StringBuilder path = new StringBuilder(member.getHierarchy().getUniqueName());
            for (String name : names) {
                path.append(".[").append(name.replace("]", "]]")).append(']');
            }
            paths.add(path.toString());
        }
        return paths;
    }

    /** The members along an axis, each position as the names of its members. */
    public static List<List<String>> tuples(Result result, int axis) {
        List<List<String>> tuples = new ArrayList<>();
        for (Position position : result.getAxes()[axis].getPositions()) {
            tuples.add(position.stream().map(Member::getName).toList());
        }
        return tuples;
    }
}
