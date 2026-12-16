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
package org.eclipse.daanse.rolap.common.binding;

import java.util.List;
import java.util.Optional;

import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.rolap.common.agg.CellRequest;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.element.RolapColumn;
import org.eclipse.daanse.rolap.element.RolapProperty;
import org.eclipse.daanse.sql.model.type.BestFitColumnType;
import org.eclipse.daanse.sql.model.type.Datatype;

/**
 * A level's binding in the SQL family for the tree the binder builds: the expressions its columns are
 * made of, as the cube's join path aliases them, its column in the star, and the way a member of it constrains a
 * cell request. What {@code RolapCubeLevel} carries for the ROLAP tree.
 */
public final class SqlLevelBinding implements StarLevelBinding {

    private final Level level;
    private final Level sharedLevel;
    private final SqlExpression keyExp;
    private final SqlExpression nameExp;
    private final SqlExpression captionExp;
    private final List<? extends SqlExpression> ordinalExps;
    private final SqlExpression parentExp;
    private final String nullParentValue;
    private final Datatype keyDatatype;
    private final Datatype physicalKeyDatatype;
    private final BestFitColumnType internalType;
    private final int approxRowCount;
    private final RolapProperty[] properties;
    private final boolean unique;
    private RolapStar.Column starKeyColumn;
    private RolapStar.Column closureColumn;
    private SqlLevelReaders.LevelReader reader;

    public SqlLevelBinding(Level level, Level sharedLevel, SqlExpression keyExp, SqlExpression nameExp,
            SqlExpression captionExp, List<? extends SqlExpression> ordinalExps, SqlExpression parentExp,
            String nullParentValue, Datatype keyDatatype, Datatype physicalKeyDatatype,
            BestFitColumnType internalType, int approxRowCount, RolapProperty[] properties, boolean unique) {
        this.level = level;
        this.sharedLevel = sharedLevel;
        this.keyExp = keyExp;
        this.nameExp = nameExp;
        this.captionExp = captionExp;
        this.ordinalExps = List.copyOf(ordinalExps);
        this.parentExp = parentExp;
        this.nullParentValue = nullParentValue;
        this.keyDatatype = keyDatatype;
        this.physicalKeyDatatype = physicalKeyDatatype;
        this.internalType = internalType;
        this.approxRowCount = approxRowCount;
        this.properties = properties;
        this.unique = unique;
        this.reader = SqlLevelReaders.of(this);
    }

    public Level level() {
        return level;
    }

    /** Whether a member of the level is unique by its key alone (RolapLevel.isUnique: the mapping's uniqueMembers). */
    public boolean isUnique() {
        return unique;
    }

    public int approxRowCount() {
        return approxRowCount;
    }

    /** The columns the star makes of this level (RolapStar.Table.makeColumns). */
    public RolapStar.Table.LevelShape shape() {
        return new RolapStar.Table.LevelShape(level.getName(), level.getUniqueName(), keyExp, nameExp, keyDatatype,
                physicalKeyDatatype, internalType, approxRowCount, properties);
    }

    /** The star column the level was made into. */
    public void starKeyColumn(RolapStar.Column column) {
        this.starKeyColumn = column;
    }

    /**
     * The column of the closure of a parent-child level that holds an ancestor's key (the closure's "Closure" level,
     * RolapCubeLevel.closedPeerCubeLevel): a member constrains it to reach every descendant's facts.
     */
    public void closureColumn(RolapStar.Column column) {
        this.closureColumn = column;
    }

    public RolapStar.Column closureColumn() {
        return closureColumn;
    }

    /** The closure column as a cube the cells are read from has it: the base cube's for a virtual cube. */
    RolapStar.Column closureColumn(Cube baseCube) {
        Cube own = level.getHierarchy().getDimension().getCube();
        if (baseCube != null && Star.isVirtual(own)) {
            Level base = baseLevel(baseCube);
            return base == null ? null : ((SqlLevelBinding) Star.of(base)).closureColumn();
        }
        return closureColumn;
    }

    /** The table alias the key expression names, where it names one (RolapLevel.getTableName). */
    public String tableName() {
        return keyExp instanceof RolapColumn column ? column.getTable() : null;
    }

    @Override
    public Level sharedLevel() {
        return sharedLevel;
    }

    @Override
    public RolapStar.Column starKeyColumn() {
        return starKeyColumn;
    }

    @Override
    public RolapStar.Column starKeyColumn(Cube baseCube) {
        // a virtual cube's level has no column of its own: the base cube's level of the same name has
        // (RolapCubeLevel.getBaseStarKeyColumn)
        Cube own = level.getHierarchy().getDimension().getCube();
        if (baseCube != null && Star.isVirtual(own)) {
            Level base = baseLevel(baseCube);
            return base == null ? null : Star.of(base).starKeyColumn();
        }
        return starKeyColumn;
    }

    private Level baseLevel(Cube baseCube) {
        Hierarchy baseHierarchy = Star.of(baseCube).baseHierarchy(level.getHierarchy());
        if (baseHierarchy == null) {
            return null;
        }
        for (Level candidate : Star.modelLevels(baseHierarchy)) {
            if (candidate.getName().equals(level.getName())) {
                return candidate;
            }
        }
        return null;
    }

    @Override
    public boolean isSimple() {
        // RolapLevel.isSimple: not too ragged, not parent-child
        return !isTooRagged() && !level.isParentChild();
    }

    /**
     * RolapLevel.isTooRagged: the lowest level of a ragged hierarchy is the special case native evaluation handles
     * when it hides no member or only blank ones; any other level of a ragged hierarchy is too ragged.
     */
    private boolean isTooRagged() {
        if (level.getDepth() == Star.modelLevels(level.getHierarchy()).size() - 1) {
            return switch (level.getHideMemberCondition()) {
            case NEVER, IF_BLANK_NAME -> false;
            default -> true;
            };
        }
        return level.getHierarchy().isRagged();
    }

    @Override
    public SqlExpression keyExp() {
        return keyExp;
    }

    @Override
    public Datatype keyDatatype() {
        return keyDatatype;
    }

    @Override
    public Datatype physicalKeyDatatype() {
        return physicalKeyDatatype;
    }

    @Override
    public List<? extends SqlExpression> ordinalExps() {
        return ordinalExps;
    }

    @Override
    public Optional<SqlExpression> parentExp() {
        return Optional.ofNullable(parentExp);
    }

    @Override
    public String nullParentValue() {
        return nullParentValue;
    }

    @Override
    public BestFitColumnType internalType() {
        return internalType;
    }

    @Override
    public RolapProperty[] starProperties() {
        return properties;
    }

    @Override
    public boolean hasOrdinalExp() {
        return !ordinalExps.isEmpty();
    }

    @Override
    public Optional<SqlExpression> captionExp() {
        return Optional.ofNullable(captionExp);
    }

    @Override
    public Optional<SqlExpression> nameExp() {
        return Optional.ofNullable(nameExp);
    }

    @Override
    public boolean constrainRequest(Member member, Cube baseCube, CellRequest request) {
        return reader.constrainRequest(member, baseCube, request);
    }
}
