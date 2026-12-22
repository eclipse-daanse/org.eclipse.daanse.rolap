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
 *   SmartCity Jena - initial
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.common.sqlbuild;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.eclipse.daanse.olap.common.ExecutionConfig;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.metadata.relational.InlineTableDef;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.SqlStatement;
import org.eclipse.daanse.sql.statement.api.Expressions;
import org.eclipse.daanse.sql.statement.api.From;
import org.eclipse.daanse.sql.statement.api.Predicates;
import org.eclipse.daanse.sql.statement.api.expression.ComparisonOperator;
import org.eclipse.daanse.sql.statement.api.expression.Predicate;
import org.eclipse.daanse.sql.statement.api.model.FromClause;
import org.eclipse.daanse.sql.statement.api.model.JoinKind;
import org.eclipse.daanse.sql.statement.api.model.TableAlias;

/**
 * The FROM trees of the relational half of the description: tables with schema, filter and alias,
 * joins with their ON, views by dialect, inline tables with their rows; the subsets a member, count or agg query
 * reads (relationSubset, relationSubsetInverse, fromReferenced, memberFromTables); and the relation equality the
 * query recorder keys its snowflake by.
 *
 * <p>The alias rules are the relational art's: a table without an alias of its own is named by the table, a view or
 * an inline table by its alias, a join side by the alias of its element or else by the leftmost table of its source.
 */
public final class DescribedRelations {

    private DescribedRelations() {
    }

    /** True for a table or a join of supported sides, the shapes {@link #from} joins. */
    public static boolean supports(RelationalSource relation) {
        return switch (relation) {
        case null -> false; // a hierarchy without a relation, as DescribedRelations answers it
        case RelationalSource.Table t -> true;
        case RelationalSource.Join j -> supports(j.left().source()) && supports(j.right().source());
        default -> false;
        };
    }

    /** True for a single view or inline table, no join. */
    public static boolean isSingleViewOrInline(RelationalSource relation) {
        return relation instanceof RelationalSource.SqlSelect || relation instanceof RelationalSource.Inline;
    }

    /**
     * True when a single view or inline table resolves to a FROM body: a view with a non-blank statement for some
     * dialect, an inline table with a column.
     */
    public static boolean resolvesSingleViewOrInline(RelationalSource relation) {
        return switch (relation) {
        case null -> false;
        case RelationalSource.SqlSelect view -> codeSet(view.sql()).values().stream()
                .anyMatch(sql -> sql != null && !sql.isBlank());
        case RelationalSource.Inline inline -> !inline.table().table().columns().isEmpty();
        default -> false;
        };
    }

    /** The FROM tree of a relation. */
    public static FromClause from(RelationalSource relation) {
        return switch (relation) {
        case null -> throw new IllegalArgumentException("unsupported relation: null");
        case RelationalSource.Table table -> From.table(From.tableRef(schemaName(table), table.table().name()),
                TableAlias.of(alias(table)), tableFilter(table), Map.of());
        case RelationalSource.Join join -> new FromClause.FromJoin(from(join.left().source()), JoinKind.INNER,
                from(join.right().source()), joinOn(join));
        // dialect-free: the renderer picks the live dialect's statement
        case RelationalSource.SqlSelect view -> new FromClause.FromVariant(codeSet(view.sql()),
                TableAlias.of(alias(view)));
        // dialect-free: the renderer writes the VALUES for the live dialect
        case RelationalSource.Inline inline -> fromInline(inline);
        };
    }

    /**
     * The FROM restricted to the tables whose alias is included; a join side without one is dropped, {@code null}
     * when nothing is included.
     */
    public static FromClause fromReferenced(RelationalSource relation, Set<String> included) {
        return switch (relation) {
        case null -> throw new IllegalArgumentException("unsupported relation: null");
        case RelationalSource.Join join -> {
            FromClause left = fromReferenced(join.left().source(), included);
            FromClause right = fromReferenced(join.right().source(), included);
            yield left == null ? right : right == null ? left
                    : new FromClause.FromJoin(left, JoinKind.INNER, right, joinOn(join));
        }
        default -> included.contains(alias(relation)) ? from(relation) : null;
        };
    }

    /**
     * The aliases a member query joins for the given level tables: per alias the tables of its smallest subset, the
     * whole relation where none contains it.
     */
    public static Set<String> memberFromTables(RelationalSource relation, Set<String> levelTables) {
        Set<String> out = new LinkedHashSet<>();
        for (String table : levelTables) {
            RelationalSource subset = relationSubset(relation, table);
            collectTableAliases(subset == null ? relation : subset, out);
        }
        while (closeOverJoins(relation, out)) {
            // until no join adds a table
        }
        return out;
    }

    /**
     * Adds the tables of a join's ON whenever both sides of the join hold a table of the set, so that the set
     * is a connected part of the snowflake: under FilterChildlessSnowflakeMembers=false the subsets are the
     * level tables alone, and a table between two of them that carries no level of its own (a bridge,
     * {@code product ⋈ (product_class ⋈ family_group)} with levels on product and family_group) would be
     * missing from the FROM while the outer ON still names it. The FROM is decided before it is built.
     * Returns whether a table was added.
     */
    private static boolean closeOverJoins(RelationalSource relation, Set<String> tables) {
        if (!(relation instanceof RelationalSource.Join join)) {
            return false;
        }
        boolean added = closeOverJoins(join.left().source(), tables);
        added |= closeOverJoins(join.right().source(), tables);
        if (holdsAny(join.left().source(), tables) && holdsAny(join.right().source(), tables)) {
            added |= tables.add(leftAlias(join));
            added |= tables.add(rightAlias(join));
        }
        return added;
    }

    private static boolean holdsAny(RelationalSource relation, Set<String> tables) {
        Set<String> aliases = new LinkedHashSet<>();
        collectTableAliases(relation, aliases);
        return aliases.stream().anyMatch(tables::contains);
    }

    /**
     * The smallest subset containing the table {@code alias}; under FilterChildlessSnowflakeMembers a join with it in
     * its right branch is kept whole.
     */
    public static RelationalSource relationSubset(RelationalSource relation, String alias) {
        if (relation instanceof RelationalSource.Join join) {
            RelationalSource right = relationSubset(join.right().source(), alias);
            if (right == null) {
                return relationSubset(join.left().source(), alias);
            }
            return ExecutionConfig.current().filterChildlessSnowflakeMembers() ? join
                    : right;
        }
        if (relation == null) {
            throw Util.newInternal("bad relation type " + relation);
        }
        return alias.equals(alias(relation)) ? relation : null;
    }

    /** The inverse subset FROM used with aggregation tables. */
    public static FromClause fromInverse(RelationalSource relation, String alias) {
        return from(relation instanceof RelationalSource.Join && alias != null ? relationSubsetInverse(relation, alias)
                : relation);
    }

    /** The subset in inverse join order: a join is kept whole when the alias is in its left branch. */
    public static RelationalSource relationSubsetInverse(RelationalSource relation, String alias) {
        if (relation instanceof RelationalSource.Join join) {
            RelationalSource left = relationSubsetInverse(join.left().source(), alias);
            return left == null ? relationSubsetInverse(join.right().source(), alias) : join;
        }
        if (relation == null) {
            throw Util.newInternal("bad relation type " + relation);
        }
        return alias.equals(alias(relation)) ? relation : null;
    }

    /** The aliases of the tables, views and inline tables a relation contributes to a FROM. */
    public static Set<String> tableAliases(RelationalSource relation) {
        Set<String> out = new LinkedHashSet<>();
        collectTableAliases(relation, out);
        return out;
    }

    private static void collectTableAliases(RelationalSource relation, Set<String> out) {
        if (relation == null) {
            return; // DescribedRelations collects nothing for a missing relation
        }
        if (relation instanceof RelationalSource.Join join) {
            collectTableAliases(join.left().source(), out);
            collectTableAliases(join.right().source(), out);
        } else {
            out.add(alias(relation));
        }
    }

    /**
     * Collects every {@code FromTable.filter} of the tree into {@code sink} — left-deep, in
     * FROM-entry order, the order the recorder appends each table's schema SQL filter to WHERE as
     * the table enters the FROM ({@code QueryRecorder.addFromTable}) — and returns the tree with
     * the slots CLEARED. The level/tuple assembly ({@code TupleSqlMapper.buildLevelSelect}) emits
     * the collected filters as LEADING explicit WHERE conjuncts, BEFORE the constraint conjuncts:
     * leaving them in the slot renders them AFTER the explicit conjuncts instead
     * ({@code DialectSqlRenderer} pushes slot filters into WHERE last), giving the wrong conjunct
     * order. Clearing the slot prevents the double emission.
     */
    public static FromClause liftTableFilters(FromClause from, List<Predicate> sink) {
        if (from instanceof FromClause.FromTable t) {
            if (t.filter().isPresent()) {
                sink.add(t.filter().get());
                return new FromClause.FromTable(t.table(), t.alias(), Optional.empty(),
                        t.hints(), t.comment());
            }
            return t;
        }
        if (from instanceof FromClause.FromJoin j) {
            FromClause left = liftTableFilters(j.left(), sink);
            FromClause right = liftTableFilters(j.right(), sink);
            return (left == j.left() && right == j.right()) ? j
                    : new FromClause.FromJoin(left, j.kind(), right, j.on(), j.comment());
        }
        if (from instanceof FromClause.FromProduct p) {
            List<FromClause> items = new ArrayList<>();
            boolean changed = false;
            for (FromClause item : p.items()) {
                FromClause lifted = liftTableFilters(item, sink);
                changed |= lifted != item;
                items.add(lifted);
            }
            return changed ? new FromClause.FromProduct(items) : p;
        }
        return from;
    }

    /** The table's own WHERE as a parenthesised raw predicate, or {@code null}. */
    public static Predicate tableFilter(RelationalSource relation) {
        if (relation instanceof RelationalSource.Table table && table.where() != null) {
            String sql = table.where().sql();
            if (sql != null && !sql.isBlank()) {
                return Predicates.raw("(" + sql + ")");
            }
        }
        return null;
    }

    /** The alias SQL names a relation by. */
    public static String alias(RelationalSource relation) {
        return switch (relation) {
        case RelationalSource.Table table -> table.givenAlias() != null ? table.givenAlias()
                : table.table() != null ? table.table().name() : null;
        case RelationalSource.SqlSelect view -> view.givenAlias();
        case RelationalSource.Inline inline -> inline.givenAlias();
        case RelationalSource.Join join -> null;
        };
    }

    /** The name of a relation's table, else its alias; a join has none. */
    public static String tableName(RelationalSource relation) {
        return relation instanceof RelationalSource.Table table
                ? table.table() != null ? table.table().name() : null
                : alias(relation);
    }

    /** The alias of the left join key. */
    public static String leftAlias(RelationalSource.Join join) {
        if (join.left().alias() != null) {
            return join.left().alias();
        }
        RelationalSource left = join.left().source();
        return left instanceof RelationalSource.Join inner ? leftAlias(inner) : alias(left);
    }

    /** The alias of the right join key: of a joined join, its leftmost table. */
    public static String rightAlias(RelationalSource.Join join) {
        if (join.right().alias() != null) {
            return join.right().alias();
        }
        RelationalSource right = join.right().source();
        return right instanceof RelationalSource.Join inner ? leftAlias(inner) : alias(right);
    }

    /** {@code left.key = right.key} for a join. */
    static Predicate joinOn(RelationalSource.Join join) {
        return Predicates.comparison(
                Expressions.column(TableAlias.of(leftAlias(join)), join.left().key().name()),
                ComparisonOperator.EQ,
                Expressions.column(TableAlias.of(rightAlias(join)), join.right().key().name()));
    }

    /** The schema qualifying a relation that is a table, or {@code null} for any other or none. */
    public static String schemaOf(RelationalSource relation) {
        return relation instanceof RelationalSource.Table table ? schemaName(table) : null;
    }

    /** The schema qualifying a table, or {@code null}. */
    static String schemaName(RelationalSource.Table table) {
        return table.table().schema().map(s -> s.name()).orElse(null);
    }

    /** A table's optimisation hints by type. */
    public static Map<String, String> hintMap(RelationalSource.Table table) {
        Map<String, String> hints = new HashMap<>();
        for (RelationalSource.OptimizationHint hint : table.hints()) {
            if (hints.putIfAbsent(hint.type(), hint.value()) != null) {
                throw new IllegalStateException("Duplicate key " + hint.type()); // Collectors.toMap's rule
            }
        }
        return hints;
    }

    /** An inline table's FROM under an alias of the caller's choosing (the recorder's own alias). */
    public static FromClause.FromInline inline(RelationalSource.Inline inline, String alias) {
        return (FromClause.FromInline) withAlias(fromInline(inline), alias);
    }

    private static FromClause withAlias(FromClause from, String alias) {
        FromClause.FromInline i = (FromClause.FromInline) from;
        return From.inline(i.columnNames(), i.columnTypes(), i.rows(), TableAlias.of(alias));
    }

    /**
     * Whether two relations name the same query (Utils.equalsQuery): tables by name, alias and schema name, views by
     * alias and their statements in order, inline tables by alias; a join is never the same as anything.
     */
    /**
     * Whether two hierarchy sources read the same rows, so that two hierarchies of one dimension over them share
     * rows (auto-exists): the same table under its own where clause, or the same join of such tables. Aliases do
     * not count; a dimension's hierarchies may be aliased apart and still read one table.
     */
    public static boolean sameRows(RelationalSource a, RelationalSource b) {
        if (a instanceof RelationalSource.Table x && b instanceof RelationalSource.Table y) {
            return x.table() != null && Objects.equals(x.table(), y.table())
                    && Objects.equals(x.where(), y.where());
        }
        if (a instanceof RelationalSource.Join x && b instanceof RelationalSource.Join y) {
            return sameRows(x.left().source(), y.left().source()) && sameRows(x.right().source(), y.right().source())
                    && Objects.equals(x.left().key(), y.left().key())
                    && Objects.equals(x.right().key(), y.right().key());
        }
        return a != null && a.equals(b);
    }

    public static boolean equalsQuery(RelationalSource a, RelationalSource b) {
        if (a instanceof RelationalSource.Table t1 && b instanceof RelationalSource.Table t2) {
            return t1.table() != null && t2.table() != null && t1.table().name().equals(t2.table().name())
                    && Objects.equals(t1.givenAlias(), t2.givenAlias())
                    && Objects.equals(schemaName(t1), schemaName(t2));
        }
        if (a instanceof RelationalSource.SqlSelect s1 && b instanceof RelationalSource.SqlSelect s2) {
            return Objects.equals(s1.givenAlias(), s2.givenAlias()) && s1.sql().equals(s2.sql());
        }
        if (a instanceof RelationalSource.Inline i1 && b instanceof RelationalSource.Inline i2) {
            return i1.givenAlias() != null && i1.givenAlias().equals(i2.givenAlias());
        }
        // a snowflake: the same tables under the same aliases, joined by the same columns -- what a star's
        // getUniqueRelation gives back for a relation it needs no new aliases for, as a copy
        if (a instanceof RelationalSource.Join j1 && b instanceof RelationalSource.Join j2) {
            return sameSide(j1.left(), j2.left()) && sameSide(j1.right(), j2.right());
        }
        return false;
    }

    private static boolean sameSide(RelationalSource.Element a, RelationalSource.Element b) {
        return Objects.equals(a.sqlAlias(), b.sqlAlias())
                && Objects.equals(a.key() == null ? null : a.key().name(),
                        b.key() == null ? null : b.key().name())
                && equalsQuery(a.source(), b.source());
    }

    /**
     * dialect → statement, as ViewCodeSet collects it: a later statement for a dialect wins. A statement that names no
     * dialect is written for all ({@link SqlStatement#of}) and stands as the generic one; it was dropped, and a
     * description that wrote its SQL that way had no text for any database.
     */
    public static Map<String, String> codeSet(List<SqlStatement> statements) {
        Map<String, String> codes = new LinkedHashMap<>();
        for (SqlStatement statement : statements) {
            if (statement.dialects().isEmpty()) {
                codes.put(SqlStatement.GENERIC, statement.sql());
            }
            for (String dialect : statement.dialects()) {
                codes.put(dialect, statement.sql());
            }
        }
        return codes;
    }

    /** An inline table: its column names and SQL types, and each row's values as text (RolapUtil.inlineTableData). */
    private static FromClause fromInline(RelationalSource.Inline inline) {
        InlineTableDef data = inline.table();
        List<PhysicalColumnDef> columns = data.table().columns();
        List<String> names = columns.stream().map(PhysicalColumnDef::name).toList();
        // a column the builder wrote has a kind but no SQL type name: the kind names it, as the connector's type would
        List<String> types = columns.stream().map(c -> c.sqlType().orElseGet(() -> inlineType(c))).toList();
        List<String[]> rows = data.rows().stream()
                .map(row -> row.stream().map(v -> v == null ? null : String.valueOf(v)).toArray(String[]::new))
                .toList();
        return From.inline(names, types, rows, TableAlias.of(alias(inline)));
    }

    /** The type name of an inline column without one of its own, from its kind; a column of no kind holds text. */
    private static String inlineType(PhysicalColumnDef column) {
        if (column.type() == null) {
            return "VARCHAR";
        }
        return switch (column.type()) {
        case STRING -> "VARCHAR";
        case INTEGER -> "INTEGER";
        case NUMERIC -> "NUMERIC";
        case BOOLEAN -> "BOOLEAN";
        case DATE -> "DATE";
        case TIME -> "TIME";
        case TIMESTAMP -> "TIMESTAMP";
        };
    }
}
