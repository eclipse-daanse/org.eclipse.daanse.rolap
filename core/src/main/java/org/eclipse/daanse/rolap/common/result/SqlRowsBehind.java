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
package org.eclipse.daanse.rolap.common.result;

import org.eclipse.daanse.rolap.common.binding.StarMeasureGroupBinding;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.api.execution.Execution.Purpose;
import org.eclipse.daanse.olap.api.execution.ExecutionContext;
import org.eclipse.daanse.olap.api.execution.ExecutionMetadata;
import org.eclipse.daanse.olap.api.execution.Statement;
import org.eclipse.daanse.rolap.api.relational.RelationalContext;
import org.eclipse.daanse.rolap.api.relational.SqlStatementI;
import org.eclipse.daanse.olap.api.result.Axis;
import org.eclipse.daanse.olap.api.result.DrillThroughRows;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.common.ExecuteDurationUtil;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.olap.execution.ExecutionImpl;
import org.eclipse.daanse.olap.runtime.RowsBehindCells;
import org.eclipse.daanse.olap.result.DrillThroughCubeChoice;
import org.eclipse.daanse.olap.result.ResultCell;
import org.eclipse.daanse.rolap.common.RolapAggregationManager;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.common.SqlStatement;
import org.eclipse.daanse.rolap.common.agg.AndPredicate;
import org.eclipse.daanse.rolap.common.agg.DrillThroughCellRequest;
import org.eclipse.daanse.rolap.common.agg.MemberColumnPredicate;
import org.eclipse.daanse.rolap.common.agg.OrPredicate;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.star.StarPredicate;
import org.eclipse.daanse.sql.dialect.api.Dialect;

/**
 * The rows behind a cell of the SQL family: a drill-through request from the cell's members, a slicer of
 * several positions as a predicate, the statement from {@code DrillThroughQuerySpec}, and a cursor over it,
 * reached through {@link RowsBehindCells}.
 */
public final class SqlRowsBehind implements RowsBehindCells {

    /** One for every cube of the family: it keeps nothing of its own. */
    public static final SqlRowsBehind INSTANCE = new SqlRowsBehind();

    private static final String DRILLTHROUGH_DISABLED =
        "Can''t perform drillthrough operations because ''{0}'' is set to false.";

    private SqlRowsBehind() {
    }

    @Override
    public String statement(Ask ask) {
        if (!connection(ask).getContext().getConfig().enableDrillThrough()) {
            throw new OlapRuntimeException(MessageFormat.format(DRILLTHROUGH_DISABLED, "enableDrillThrough"));
        }
        Member[] members = ask.coordinates().clone();
        // NOTE: the slicer predicate loosens the members, so it MUST be built before the request
        StarPredicate slicer = slicerPredicate(members, ask);
        DrillThroughCellRequest request = RolapAggregationManager.makeDrillThroughRequest(members,
            ask.extendedContext(), ask.queried(), new ArrayList<>(ask.fields()));
        if (request == null) {
            return null;
        }
        request.setMaxRowCount(rowsToFetch(ask));
        return aggregationManager(ask).getDrillThroughSql(request, slicer, new ArrayList<>(ask.fields()), false);
    }

    @Override
    public int count(Ask ask) {
        Member[] members = ask.coordinates().clone();
        StarPredicate slicer = slicerPredicate(members, ask);
        DrillThroughCellRequest request = RolapAggregationManager.makeDrillThroughRequest(members, false,
            ask.queried(), List.of());
        if (request == null) {
            return -1;
        }
        Connection connection = connection(ask);
        String sql = aggregationManager(ask).getDrillThroughSql(request, slicer, new ArrayList<>(), true);
        ExecutionImpl execution = new ExecutionImpl(connection.getInternalStatement(),
            ExecuteDurationUtil.executeDurationValue(connection.getContext()));
        ExecutionContext context = execution.asContext().createChild(
            ExecutionMetadata.of("SqlRowsBehind.count", "Error counting the rows behind a cell", Purpose.OTHER, 0),
            Optional.empty());
        SqlStatement stmt = RolapUtil.executeQuery(connection.getContext(), sql, context);
        try {
            ResultSet rs = stmt.getResultSet();
            rs.next();
            ++stmt.rowCount;
            return rs.getInt(1);
        } catch (SQLException e) {
            throw stmt.handle(e);
        } finally {
            stmt.close();
        }
    }

    /**
     * The rows the statement skips before the first it hands back: FIRSTROWSET counts from 1, 0 and 1 are the start,
     * and the statement skips as many rows as it is given.
     */
    private static int rowsToSkip(Ask ask) {
        return Math.max(0, ask.firstRow() - 1);
    }

    /**
     * The rows the SQL and the JDBC statement fetch: MAXROWS after the skipped ones, as both limits count the rows
     * before the skip -- FIRSTROWSET 2 MAXROWS 2 read no row when the limit of 2 was spent on the rows skipped
     * 0 is no limit.
     */
    private static int rowsToFetch(Ask ask) {
        return ask.maxRows() > 0 ? (int) Math.min((long) ask.maxRows() + rowsToSkip(ask), Integer.MAX_VALUE)
            : ask.maxRows();
    }

    @Override
    public DrillThroughRows rows(Ask ask) {
        String sql = statement(ask);
        Statement statement = ask.execution().getDaanseStatement();
        // the statement's time as well as the context's, the smaller of the two
        ExecutionImpl execution = new ExecutionImpl(statement, ExecuteDurationUtil.budgetOf(statement));
        // a scrollable cursor helps to start at an offset row, but is not essential: forward fetch fakes absolute()
        int resultSetType = ResultSet.TYPE_SCROLL_INSENSITIVE;
        int resultSetConcurrency = ResultSet.CONCUR_READ_ONLY;
        Dialect dialect = RelationalContext.of(statement.getDaanseConnection().getContext()).getDialect();
        if (!dialect.supportsResultSetConcurrency(resultSetType, resultSetConcurrency) || ask.firstRow() <= 1) {
            resultSetType = ResultSet.TYPE_FORWARD_ONLY;
        }
        ExecutionContext context = execution.asContext().createChild(
            ExecutionMetadata.of("SqlRowsBehind.rows", "Error in drill through", Purpose.DRILL_THROUGH, 0),
            Optional.empty());
        SqlStatementI rows = RolapUtil.executeQuery(statement.getDaanseConnection().getContext(), sql, null,
            rowsToFetch(ask), rowsToSkip(ask), context, resultSetType, resultSetConcurrency, null);
        if (rows == null) {
            throw Util.newError("Cannot do DrillThrough operation on the cell");
        }
        return rows;
    }

    /**
     * The cube whose facts lie behind the members: that of the measure group the shared rule names (see
     * {@link DrillThroughCubeChoice}) -- for a group a fold made, the cube it was folded from; null where no group can
     * be named.
     */
    public static Cube chooseDrillThroughCube(Member[] currentMembers, Cube defaultCube) {
        DrillThroughCubeChoice.Mode mode = defaultCube == null ? DrillThroughCubeChoice.Mode.NONE
            : DrillThroughCubeChoice.Mode.named(defaultCube.getCatalog().getInternalConnection().getContext()
                .getConfig().drillThroughOnAmbiguousVirtualCube());
        return DrillThroughCubeChoice.groupBehind(currentMembers, defaultCube, mode)
            .map(group -> Star.of(group).factCube()).orElse(null);
    }

    /**
     * A slicer of more than one position as a predicate over the star: an AND of the members of each position (and
     * their ancestors, one per level) that the cell's members do not already constrain, ORed over the positions. The
     * members are loosened first where the slicer names several of a hierarchy. Null for a slicer of at most one
     * position, which the members already say.
     */
    private static StarPredicate slicerPredicate(Member[] members, Ask ask) {
        Axis slicerAxis = ask.slicer();
        if (slicerAxis == null || slicerAxis.getPositions().size() <= 1) {
            return null;
        }
        ResultCell.loosenForCompoundSlicer(members, slicerAxis);
        StarMeasureGroupBinding factGroup = Star.groupOf(
            Optional.ofNullable(chooseDrillThroughCube(ask.coordinates(), ask.queried())).orElse(ask.queried()));
        List<StarPredicate> positions = new ArrayList<>();
        for (Position position : slicerAxis.getPositions()) {
            List<StarPredicate> predicates = new ArrayList<>();
            for (Member member : position) {
                Hierarchy hierarchy = member.getHierarchy();
                if (members[hierarchy.getOrdinalInCube()].equals(member)) {
                    continue;
                }
                Member walk = member;
                Level last = null;
                while (walk != null && !walk.isAll()) {
                    // one predicate per level; parent-child levels still suffer from MONDRIAN-318
                    if (walk.getLevel() != last) {
                        RolapStar.Column column = Star.of(walk.getLevel()).starKeyColumn(factGroup);
                        predicates.add(new MemberColumnPredicate(column, walk));
                    }
                    last = walk.getLevel();
                    walk = walk.getParentMember();
                }
            }
            positions.add(new AndPredicate(predicates));
        }
        return new OrPredicate(positions);
    }

    private static Connection connection(Ask ask) {
        return ask.execution().getDaanseStatement().getDaanseConnection();
    }

    private static RolapAggregationManager aggregationManager(Ask ask) {
        return (RolapAggregationManager) ((AbstractBasicContext<?>) connection(ask).getContext())
            .getAggregationManager();
    }
}
