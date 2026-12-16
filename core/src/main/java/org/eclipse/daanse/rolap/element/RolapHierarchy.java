/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2001-2005 Julian Hyde
 * Copyright (C) 2005-2017 Hitachi Vantara and others
 * Copyright (C) 2021 Sergei Semenkov
 * All Rights Reserved.
 *
 * ---- All changes after Fork in 2023 ------------------------
 *
 * Project: Eclipse daanse
 *
 * Copyright (c) 2023 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors after Fork in 2023:
 *   SmartCity Jena - initial
 */
package org.eclipse.daanse.rolap.element;


import static org.eclipse.daanse.rolap.common.util.SqlExpressionResolver.getTableAlias;
import static org.eclipse.daanse.rolap.common.util.JoinUtil.left;
import static org.eclipse.daanse.rolap.common.util.JoinUtil.right;
import static org.eclipse.daanse.rolap.common.util.LevelUtil.getKeyExp;

import java.io.PrintWriter;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.eclipse.daanse.mdx.model.api.expression.operation.InternalOperationAtom;
import org.eclipse.daanse.mdx.model.api.expression.operation.OperationAtom;
import org.eclipse.daanse.olap.api.DataType;
import org.eclipse.daanse.olap.api.access.AccessHierarchy;
import org.eclipse.daanse.olap.api.access.AccessMember;
import org.eclipse.daanse.olap.api.access.HierarchyAccess;
import org.eclipse.daanse.olap.api.access.Role;
import org.eclipse.daanse.olap.api.access.RollupPolicy;
import org.eclipse.daanse.olap.api.query.Segment;
import org.eclipse.daanse.olap.api.calc.Calc;
import org.eclipse.daanse.olap.api.calc.compiler.ExpressionCompiler;
import org.eclipse.daanse.olap.api.calc.tuple.TupleList;
import org.eclipse.daanse.olap.api.calc.tuple.TupleListCalc;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.DimensionType;
import org.eclipse.daanse.olap.api.element.HideMemberCondition;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.LevelType;
import org.eclipse.daanse.olap.api.element.LimitedMember;
import org.eclipse.daanse.olap.api.element.MatchType;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.MetaData;
import org.eclipse.daanse.olap.api.element.OlapElement;
import org.eclipse.daanse.olap.api.evaluator.Evaluator;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.api.formatter.CellFormatter;
import org.eclipse.daanse.olap.api.function.FunctionMetaData;
import org.eclipse.daanse.olap.api.query.NameSegment;
import org.eclipse.daanse.olap.api.query.Quoting;
import org.eclipse.daanse.olap.api.query.Validator;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.olap.api.query.component.Formula;
import org.eclipse.daanse.olap.api.query.component.ResolvedFunCall;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.olap.api.type.NumericType;
import org.eclipse.daanse.olap.api.type.SetType;
import org.eclipse.daanse.olap.api.type.Type;
import org.eclipse.daanse.olap.calc.base.constant.ConstantCalcs;
import org.eclipse.daanse.olap.calc.base.type.tuplebase.AbstractNestedTupleListCalc;
import org.eclipse.daanse.olap.calc.base.type.tuplebase.UnaryTupleList;
import org.eclipse.daanse.olap.common.StandardProperty;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.element.HierarchyBase;
import org.eclipse.daanse.olap.element.OlapMetaDataBase;
import org.eclipse.daanse.olap.exceptions.InvalidHierarchyException;
import org.eclipse.daanse.olap.format.FormatterCreateContext;
import org.eclipse.daanse.olap.format.FormatterFactory;
import org.eclipse.daanse.olap.fun.FunUtil;
import org.eclipse.daanse.olap.function.core.FunctionMetaDataR;
import org.eclipse.daanse.olap.function.core.FunctionParameterR;
import org.eclipse.daanse.olap.function.core.AbstractFunctionDefinition;
import org.eclipse.daanse.olap.calc.base.aggregate.LimitedRollupCalc;
import org.eclipse.daanse.olap.query.component.HierarchyExpressionImpl;
import org.eclipse.daanse.olap.query.component.IdImpl;
import org.eclipse.daanse.olap.query.component.ResolvedFunCallImpl;
import org.eclipse.daanse.olap.query.component.UnresolvedFunCallImpl;
import org.eclipse.daanse.rolap.api.element.RolapMember;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.common.evaluator.RolapEvaluator;
import org.eclipse.daanse.rolap.common.member.MemberReader;
import org.eclipse.daanse.rolap.common.member.CachingRestrictedMemberReader;
import org.eclipse.daanse.rolap.common.member.SubstitutingMemberReader;
import org.eclipse.daanse.rolap.common.sql.MemberChildrenConstraint;
import org.eclipse.daanse.rolap.common.sql.QueryRecorder;
import org.eclipse.daanse.rolap.common.star.RolapSqlExpression;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.util.LevelUtil;
import org.eclipse.daanse.rolap.common.util.PojoUtil;
import org.eclipse.daanse.rolap.common.util.RelationUtil;
import org.eclipse.daanse.rolap.mapping.model.database.source.InlineTableSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper;
import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.util.Descriptions;
import org.eclipse.daanse.olap.api.relational.RelationalContext;
import org.eclipse.daanse.olap.cellformatter.UserDefinedCellFormatter;
import org.eclipse.daanse.olap.cellformatter.FormatStringCellFormatter;
/**
 * RolapHierarchy implements {@link Hierarchy} for a ROLAP database.
 *
 * The ordinal of a hierarchy <em>within a particular cube</em> is found by
 * calling {@link #getOrdinalInCube()}. Ordinals are contiguous and zero-based.
 * Zero is always the [Measures] dimension.
 *
 * NOTE: It is only valid to call that method on the measures hierarchy, and
 * on members of the {@link RolapCubeHierarchy} subclass. When the measures
 * hierarchy is of that class, we will move the method down.)
 *
 * @author jhyde
 * @since 10 August, 2001
  */
public class RolapHierarchy extends HierarchyBase implements org.eclipse.daanse.rolap.common.binding.StarHierarchyBinding {

    private static final Logger LOGGER = LoggerFactory.getLogger(RolapHierarchy.class);
    private final static String levelMustHaveNameExpression =
        "Level ''{0}'' must have a name expression (a ''column'' attribute or an <Expression> child";
    private final static String hierarchyHasNoLevels = "Hierarchy ''{0}'' must have at least one level.";
    private final static String hierarchyHasNoParentColumn = "Parent child Hierarchy ''{0}'' must have parent column.";
    private final static String hierarchyLevelNamesNotUnique = "Level names within hierarchy ''{0}'' are not unique; there is more than one level with name ''{1}''.";
    private final static String hierarchyMustNotHaveMoreThanOneSource = "Hierarchy ''{0}'' has more than one source (memberReaderClass, <Table>, <Join> or <View>)";

    /**
     * The raw member reader. For a member reader which incorporates access
     * control and deals with hidden members (if the hierarchy is ragged), use
     * {@link #createMemberReader(Role)}.
     */
    private MemberReader memberReader;
    protected org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.Hierarchy hierarchyMapping;
    private String memberReaderClass;
    /** The relation the hierarchy reads, as the description has it; {@code null} for none. */
    protected org.eclipse.daanse.olap.metadata.relational.RelationalSource relation;
    private Member defaultMember;
    private String defaultMemberName;
    private RolapNullMember nullMember;

    private String sharedHierarchyName;
    private String uniqueKeyLevelName;

    private Expression aggregateChildrenExpression;

    /**
     * The level that the null member belongs too.
     */
    protected final RolapLevel nullLevel;

    /**
     * The 'all' member of this hierarchy. This exists even if the hierarchy
     * does not officially have an 'all' member.
     */
    private RolapMemberBase allMember;
    private static final String ALL_LEVEL_CARDINALITY = "1";
    private final MetaData metaData;
    final RolapHierarchy closureFor;

    protected String displayFolder = null;
    private final static String invalidHierarchyCondition = "Hierarchy ''{0}'' is invalid (has no members)";

    /**
     * Creates a hierarchy.
     *
     * @param dimension Dimension
     * @param subName Name of this hierarchy
     * @param hasAll Whether hierarchy has an 'all' member
     * @param closureFor Hierarchy for which the new hierarchy is a closure;
     *     null for regular hierarchies
     */
    RolapHierarchy(
        RolapDimension dimension,
        String subName,
        String caption,
        boolean visible,
        String description,
        String displayFolder,
        boolean hasAll,
        RolapHierarchy closureFor,
        MetaData metaData)
    {
        super(dimension, subName, caption, visible, description, hasAll);
        this.displayFolder = displayFolder;
        this.metaData = metaData;
        this.allLevelName = "(All)";
        this.allMemberName =
            subName != null
            && (name.equals(new StringBuilder(subName).append(".").append(subName).toString()))
                ? new StringBuilder("All ").append(subName).append("s").toString()
                : new StringBuilder("All ").append(name).append("s").toString();
        this.closureFor = closureFor;
        if (hasAll) {
            this.levels = new ArrayList<Level>();
            this.levels.add(
                new RolapLevel(
                    this,
                    this.allLevelName,
                    null,
                    true,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    RolapProperty.emptyArray,
                    RolapLevel.FLAG_ALL | RolapLevel.FLAG_UNIQUE,
                    null,
                    null,
                    HideMemberCondition.NEVER,
                    LevelType.REGULAR,
                    "",
                    OlapMetaDataBase.empty()));
        } else {
            this.levels = new ArrayList<Level>();
        }

        // The null member belongs to a level with very similar properties to
        // the 'all' level.
        this.nullLevel =
            new RolapLevel(
                this,
                this.allLevelName,
                null,
                true,
                null,
                0,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                RolapProperty.emptyArray,
                RolapLevel.FLAG_ALL | RolapLevel.FLAG_UNIQUE,
                null,
                null,
                HideMemberCondition.NEVER,
                LevelType.NULL,
                "",
                OlapMetaDataBase.empty());
    }

    /**
     * Creates a RolapHierarchy.
     *
     * @param dimension the dimension this hierarchy belongs to
     * @param xmlHierarchy the xml object defining this hierarchy
     * @param cubeDimensionMapping the xml object defining the cube
     *   dimension for this object
     */
    public RolapHierarchy(
        RolapCube cube,
        RolapDimension dimension,
        org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.Hierarchy xmlHierarchy,
        org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector cubeDimensionMapping)
    {
        this(
            dimension,
            // an unnamed hierarchy is named after the mapping's dimension, not after the first usage that loads it
            // (as Mondrian and Analysis Services); Mondrian's all-member rename (RolapAllCubeMember) then finds
            // the same name in the cube hierarchy and keeps "All Employees"
            sharedSubName(xmlHierarchy, cubeDimensionMapping),
            // an unnamed hierarchy carries its dimension's caption, as it did when it had no sub-name
            Util.isEmpty(xmlHierarchy.getName()) ? dimension.getCaption() : xmlHierarchy.getName(),
            xmlHierarchy.isVisible(),
            Descriptions.localizedBody(xmlHierarchy, CwmHelper.TYPE_DOCUMENTATION, null).orElse(null),
            xmlHierarchy.getDisplayFolder(),
            xmlHierarchy.isHasAll(),
            null,
            RolapMetaData.createMetaData(xmlHierarchy));

        assert !(this instanceof RolapCubeHierarchy);

        this.hierarchyMapping = xmlHierarchy;
        RelationalSource xmlHierarchyRelation = xmlHierarchy.getSource();
        if (xmlHierarchy.getSource() == null
            && xmlHierarchy.getMemberReaderClass() == null
            && cube != null)
        {
          // if cube is virtual than there is no fact in it,
          // so look for it in source cube
          if(cube instanceof RolapVirtualCube) {
            RolapCube sourceCube = cube.getCatalog().lookupCube(cubeDimensionMapping.getPhysicalCube());
            if(sourceCube != null) {
              xmlHierarchyRelation = sourceCube.getFact();
            }
          } else {
            xmlHierarchyRelation = cube.getFact();
          }
        }

        RelationalSource source = xmlHierarchyRelation;
        if (xmlHierarchyRelation instanceof InlineTableSource inlineTable) {
            source =
                RolapCube.convertInlineTableToRelation(
                    inlineTable,
                    RelationalContext.of(getRolapCatalog().getInternalConnection().getContext()).getDialect());
        }
        this.relation = getRolapCatalog().describe(source);
        this.memberReaderClass = xmlHierarchy.getMemberReaderClass();
        this.uniqueKeyLevelName = xmlHierarchy.getUniqueKeyLevelName();

        // Create an 'all' level even if the hierarchy does not officially
        // have one.
        if (xmlHierarchy.getAllMemberName() != null) {
            this.allMemberName = xmlHierarchy.getAllMemberName();
        }
        if (xmlHierarchy.getAllLevelName() != null) {
            this.allLevelName = xmlHierarchy.getAllLevelName();
        }
        RolapLevel allLevel =
            new RolapLevel(
                this,
                this.allLevelName,
                null,
                true,
                null,
                0,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                RolapProperty.emptyArray,
                RolapLevel.FLAG_ALL | RolapLevel.FLAG_UNIQUE,
                null,
                null,
                HideMemberCondition.NEVER,
                LevelType.REGULAR, ALL_LEVEL_CARDINALITY,
                OlapMetaDataBase.empty());
        allLevel.init(cubeDimensionMapping);
        this.allMember = new RolapMemberBase(
            null, allLevel, Util.sqlNullValue,
            allMemberName, Member.MemberType.ALL);
        // assign "all member" caption
        if (xmlHierarchy.getAllMemberCaption() != null
            && xmlHierarchy.getAllMemberCaption().length() > 0)
        {
            this.allMember.setCaption(xmlHierarchy.getAllMemberCaption());
        }
        this.allMember.setOrdinal(0);

        if (xmlHierarchy instanceof org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ExplicitHierarchy eh) {
            if (eh.getLevels().isEmpty()) {
                throw new OlapRuntimeException(MessageFormat.format(hierarchyHasNoLevels,
                        getUniqueName()));
            }

            Set<String> levelNameSet = new HashSet<>();
            for (org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level level : eh.getLevels()) {
                if (!levelNameSet.add(level.getName())) {
                    throw new OlapRuntimeException(MessageFormat.format(hierarchyLevelNamesNotUnique,
                        getUniqueName(), level.getName()));
                }
            }

            // If the hierarchy has an 'all' member, the 'all' level is level 0.
            if (hasAll) {
                this.levels = new ArrayList<Level>();
                this.levels.add(allLevel);
                int i = 1;
                for (org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level xmlLevel : eh.getLevels()) {
                    if (getKeyExp(xmlLevel) == null
                        && xmlHierarchy.getMemberReaderClass() == null)
                    {
                        throw new OlapRuntimeException(MessageFormat.format(
                            levelMustHaveNameExpression, xmlLevel.getName()));
                    }
                    RolapLevel l = new RolapLevel(this, i, xmlLevel);
                    levels.add(l);
                    i++;
                }
            } else {
                this.levels = new ArrayList<Level>();
                int i = 0;
                for (org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level xmlLevel : eh.getLevels()) {
                    RolapLevel rl = new RolapLevel(this, i, xmlLevel);
                    levels.add(rl);
                    i++;
                }
            }
        } else if (xmlHierarchy instanceof org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ParentChildHierarchy pch ){
            if (pch.getLevel() == null) {
                throw new OlapRuntimeException(MessageFormat.format(hierarchyHasNoLevels,
                        getUniqueName()));
            }
            if (pch.getParentColumn() == null) {
                throw new OlapRuntimeException(MessageFormat.format(hierarchyHasNoParentColumn,
                        getUniqueName()));
            }
            // If the hierarchy has an 'all' member, the 'all' level is level 0.
            if (hasAll) {
                this.levels = new ArrayList<Level>();
                this.levels.add(allLevel);
                int i = 1;
                org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level xmlLevel = pch.getLevel();
                
                if (getKeyExp(xmlLevel) == null
                    && xmlHierarchy.getMemberReaderClass() == null)
                {
                   throw new OlapRuntimeException(MessageFormat.format(
                       levelMustHaveNameExpression, xmlLevel.getName()));
                }
                
                // a level per depth, named as SSAS names it: <Level> Level NN, (All) counting as 01
                StringBuilder sb = new StringBuilder();
                sb.append(depthLevelName(xmlLevel.getName(), i));
                RolapLevel l = new RolapLevel(sb.toString(), LevelUtil.getParentExp(pch, this), pch.getNullParentValue(), pch.getParentChildLink(), this, i,
                        pch.isParentAsLeafEnable(), pch.getParentAsLeafNameFormat(), xmlLevel);
                levels.add(l);
                Map<Integer, Set<RolapMember>> childMap = getChildMap((RolapLevel)l);
                for (Map.Entry<Integer, Set<RolapMember>> e : childMap.entrySet()) {
                    if (e.getKey() != 0) {
                        i++;
                        sb = new StringBuilder();
                        sb.append(depthLevelName(xmlLevel.getName(), i));
                        RolapLevel rl = new RolapLevel(sb.toString(), this, i, pch.isParentAsLeafEnable(), pch.getParentAsLeafNameFormat(), l.getLevelMapping());
                        this.levels.add(rl);
                    }
                }
            } else {
                this.levels = new ArrayList<Level>();
                int i = 0;
                org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level xmlLevel = pch.getLevel();
                StringBuilder sb = new StringBuilder();
                sb.append(depthLevelName(xmlLevel.getName(), i));
                RolapLevel l = new RolapLevel(sb.toString(), LevelUtil.getParentExp(pch, this), pch.getNullParentValue(), pch.getParentChildLink(), this, i,
                        pch.isParentAsLeafEnable(), pch.getParentAsLeafNameFormat(), xmlLevel);
                levels.add(l);
                Map<Integer, Set<RolapMember>> childMap = getChildMap((RolapLevel)l);
                for (Map.Entry<Integer, Set<RolapMember>> e : childMap.entrySet()) {
                    if (e.getKey() != 0) {
                        i++;
                        sb = new StringBuilder();
                        sb.append(depthLevelName(xmlLevel.getName(), i));
                        RolapLevel rl = new RolapLevel(sb.toString(), this, i, pch.isParentAsLeafEnable(), pch.getParentAsLeafNameFormat(), l.getLevelMapping());
                        this.levels.add(rl);
                    }
                }
            }
        }
        String sharedDimensionName = cubeDimensionMapping.getDimension() != null && cubeDimensionMapping.getDimension().getName() != null
        		? cubeDimensionMapping.getDimension().getName() : cubeDimensionMapping.getOverrideDimensionName();
        this.sharedHierarchyName = sharedDimensionName;
        if (subName != null) {
            this.sharedHierarchyName += "." + subName; // e.g. "Time.Weekly"
        }

        /*
        if (xmlCubeDimension instanceof MappingDimensionUsage dimensionUsage) {
            String sharedDimensionName =
                dimensionUsage.source();
            this.sharedHierarchyName = sharedDimensionName;
            if (subName != null) {
                this.sharedHierarchyName += "." + subName; // e.g. "Time.Weekly"
            }
        } else {
            this.sharedHierarchyName = null;
        }
        */
        if (xmlHierarchyRelation != null
            && xmlHierarchy.getMemberReaderClass() != null)
        {
            throw new OlapRuntimeException(MessageFormat.format(
                hierarchyMustNotHaveMoreThanOneSource, getUniqueName()));
        }
        if (!Util.isEmpty(xmlHierarchy.getName())) {
            setCaption(xmlHierarchy.getName());
        }
        defaultMemberName = xmlHierarchy.getDefaultMember();
    }

    private static String sharedSubName(
        org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.Hierarchy xmlHierarchy,
        org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector cubeDimensionMapping)
    {
        if (!Util.isEmpty(xmlHierarchy.getName())) {
            return xmlHierarchy.getName();
        }
        if (cubeDimensionMapping != null && cubeDimensionMapping.getDimension() != null
            && !Util.isEmpty(cubeDimensionMapping.getDimension().getName())) {
            return cubeDimensionMapping.getDimension().getName();
        }
        return null;
    }

    /**
     * {@inheritDoc}
     *
     * <p>A parent-child hierarchy shows a level per depth, as Analysis Services shows it; the mapping's one level
     * stays reachable by its name, as Mondrian names it ({@code [Employees].[Employee Id].Members}), and answers with
     * the level that holds every member, as the bound tree does.
     */
    @Override
    public OlapElement lookupChild(CatalogReader schemaReader, Segment s, MatchType matchType) {
        if (s instanceof NameSegment name
                && hierarchyMapping
                    instanceof org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ParentChildHierarchy pch
                && pch.getLevel() != null && Util.equalName(pch.getLevel().getName(), name.getName())) {
            for (Level level : getLevels()) {
                if (level.isParentChild()) {
                    return level;
                }
            }
        }
        return super.lookupChild(schemaReader, s, matchType);
    }

    /**
     * The name of a parent-child level at a depth, as SSAS and the bound tree name it: {@code <Level> Level NN}, NN
     * the depth plus one, so that (All) counts as 01.
     */
    static String depthLevelName(String levelName, int depth) {
        return levelName + " Level " + String.format("%02d", depth + 1);
    }

    private Map<Integer, Set<RolapMember>> getChildMap(RolapLevel l) {
        if (this.memberReader == null) {
            this.memberReader = getRolapCatalog().createMemberReader(
                null, this, memberReaderClass);
        }
        List<RolapMember> members = this.memberReader.getMembers();
        Map<Integer, Set<RolapMember>> childMap = new HashMap<>();
        int i = 0;
        for (RolapMember member : members) {
            if (member.getParentMember() == null || member.getParentMember().getLevel() == null || member.getParentMember().getLevel().isAll()) {
                childMap.computeIfAbsent(i, k -> new HashSet<>()).add(member);
            } else {
                    Optional<Map.Entry<Integer, Set<RolapMember>>> o = childMap.entrySet().stream().filter(e -> e.getValue().contains(member.getParentMember())).findFirst();
                    if (o.isPresent()) {
                        childMap.computeIfAbsent(o.get().getKey() + 1, k -> new HashSet<>()).add(member);
                    } else {
                        childMap.computeIfAbsent(i++, k -> new HashSet<>()).add(member);
                    }
            }
        }
        return childMap;
    }

    @Override
	protected Logger getLogger() {
        return LOGGER;
    }

    @Override
	public String getDisplayFolder() {
        return this.displayFolder;
    }

    @Override
	public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof RolapHierarchy that)) {
            return false;
        }

        if (sharedHierarchyName == null || that.sharedHierarchyName == null) {
            return false;
        } else {
            return sharedHierarchyName.equals(that.sharedHierarchyName)
                && getUniqueName().equals(that.getUniqueName());
        }
    }

    @Override
    public int hashCode() {
        return super.hashCode();
    }

    @Override
    public boolean isClosure() {
        return false;
    }

    @Override
    public org.eclipse.daanse.olap.metadata.relational.RelationalSource relation() {
        return getDescribedRelation();
    }

    @Override
    public String uniqueKeyLevelName() {
        return getUniqueKeyLevelName();
    }

    @Override
    public MemberReader memberReader() {
        return getMemberReader();
    }

    @Override
    public org.eclipse.daanse.olap.api.element.Cube cube() {
        return null;
    }

    public RolapHierarchy getClosureFor() {
		return closureFor;
	}

	@Override
	protected int computeHashCode() {
        return super.computeHashCode()
            ^ (sharedHierarchyName == null
                ? 0
                : sharedHierarchyName.hashCode());
    }

    /**
     * Initializes a hierarchy within the context of a cube.
     */
    void init(org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector xmlDimension) {
        // first create memberReader
        if (this.memberReader == null) {
            this.memberReader = getRolapCatalog().createMemberReader(
                xmlDimension != null ? xmlDimension.getDimension() : null, this, memberReaderClass);
        }
        for (Level level : levels) {
            ((RolapLevel) level).init(xmlDimension);
        }
        if (defaultMemberName != null) {
            List<Segment> uniqueNameParts;
            if (defaultMemberName.contains("[")) {
                uniqueNameParts = Util.parseIdentifier(defaultMemberName);
            } else {
                uniqueNameParts =
                    Collections.<Segment>singletonList(
                        new IdImpl.NameSegmentImpl(
                            defaultMemberName,
                            Quoting.UNQUOTED));
            }

            // First look up from within this hierarchy. Works for unqualified
            // names, e.g. [USA].[CA].
            defaultMember = (Member) Util.lookupCompound(
                getRolapCatalog().getCatalogReaderWithDefaultRole(),
                this,
                uniqueNameParts,
                false,
                DataType.MEMBER,
                MatchType.EXACT);

            // Next look up within global context. Works for qualified names,
            // e.g. [Store].[USA].[CA] or [Time].[Weekly].[1997].[Q2].
            if (defaultMember == null) {
                defaultMember = (Member) Util.lookupCompound(
                    getRolapCatalog().getCatalogReaderWithDefaultRole(),
                    new DummyElement(),
                    uniqueNameParts,
                    false,
                    DataType.MEMBER,
                    MatchType.EXACT);
            }
            if (defaultMember == null) {
                throw Util.newInternal(
                    new StringBuilder("Can not find Default Member with name \"")
                        .append(defaultMemberName).append("\" in Hierarchy \"")
                        .append(getName()).append("\"").toString());
            }
        }
    }

    public void setMemberReader(MemberReader memberReader) {
        this.memberReader = memberReader;
    }

    public MemberReader getMemberReader() {
        return memberReader;
    }

    @Override
	public MetaData getMetaData() {
        return metaData;
    }

    public RolapLevel newMeasuresLevel() {
        RolapLevel level =
            new RolapLevel(
                this,
                "MeasuresLevel",
                null,
                true,
                null,
                this.levels.size(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                RolapProperty.emptyArray,
                0,
                null,
                null,
                HideMemberCondition.NEVER,
                LevelType.REGULAR,
                "",
                OlapMetaDataBase.empty());
        this.levels.add(level);
        return level;
    }

    /**
     * If this hierarchy has precisely one table, returns that table;
     * if this hierarchy has no table, return the cube's fact-table;
     * otherwise, returns null.
     */
    public org.eclipse.daanse.olap.metadata.relational.RelationalSource getUniqueTable() {
        // Mondrian answers null for a join (MondrianDef.Relation vs Join); the port's first test matched a join as well,
        // so a snowflake answers its join and a usage without a primary-key table joins it whole
        if (relation == null) {
            throw Util.newInternal("hierarchy has no relation");
        }
        return relation;
    }

    public boolean tableExists(String tableName) {
        return (relation != null) && getTable(tableName, relation) != null;
    }

    /**
     * Finds the alias used in this hierarchy's join tree to reference the given
     * physical table (or view). This lets a level whose column is owned by a
     * shared physical table resolve to the per-hierarchy alias (e.g. a shared
     * {@code region} table aliased {@code store_region} in one hierarchy and
     * {@code customer_region} in another). Returns the owner's bare name when
     * the tree does not alias it, or when {@code owner} is null.
     */
    public String findAliasForOwner(
        org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet owner)
    {
        if (owner == null) {
            return null;
        }
        if (relation != null) {
            String alias = findAliasForOwner(getRolapCatalog().describeTable(owner), owner.getName(), relation);
            if (alias != null) {
                return alias;
            }
        }
        return owner.getName();
    }

    private static String findAliasForOwner(
        org.eclipse.daanse.olap.metadata.relational.TableDef owner,
        String ownerName,
        org.eclipse.daanse.olap.metadata.relational.RelationalSource relationOrJoin)
    {
        if (relationOrJoin instanceof org.eclipse.daanse.olap.metadata.relational.RelationalSource.Join join) {
            String a = findAliasForOwner(owner, ownerName, join.left().source());
            if (a != null) {
                return a;
            }
            return findAliasForOwner(owner, ownerName, join.right().source());
        }
        if (relationOrJoin instanceof org.eclipse.daanse.olap.metadata.relational.RelationalSource.Table table
            && table.table() == owner)
        {
            return table.givenAlias() != null ? table.givenAlias() : ownerName;
        }
        return null;
    }

    org.eclipse.daanse.olap.metadata.relational.RelationalSource getTable(String tableName) {
        return relation == null ? null : getTable(tableName, relation);
    }

    private static org.eclipse.daanse.olap.metadata.relational.RelationalSource getTable(
        String tableName,
        org.eclipse.daanse.olap.metadata.relational.RelationalSource relationOrJoin)
    {
        if (relationOrJoin instanceof org.eclipse.daanse.olap.metadata.relational.RelationalSource.Join join) {
            org.eclipse.daanse.olap.metadata.relational.RelationalSource rel = getTable(tableName, join.left().source());
            if (rel != null) {
                return rel;
            }
            return getTable(tableName, join.right().source());
        } else if (tableName.equals(org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations.alias(relationOrJoin))
                || tableName.equals(org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations.tableName(relationOrJoin))) {
            return relationOrJoin;
        } else {
            return null;
        }
    }

    public RolapCatalog getRolapCatalog() {
        return (RolapCatalog) dimension.getCatalog();
    }

    /** The relation of this hierarchy as the description has it: what the SQL side builds its FROM from. */
    public org.eclipse.daanse.olap.metadata.relational.RelationalSource getDescribedRelation() {
        return relation;
    }

    public org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.Hierarchy getHierarchyMapping() {
        return hierarchyMapping;
    }

    @Override
	public Member getDefaultMember() {
        // use lazy initialization to get around bootstrap issues
        if (defaultMember == null) {
            List<RolapMember> rootMembers = memberReader.getRootMembers();
            final CatalogReader schemaReader =
                getRolapCatalog().getCatalogReaderWithDefaultRole();
            List<RolapMember> calcMemberList =
                Util.cast(schemaReader.getCalculatedMembers(getLevels().getFirst()));


            // Note: We require that the root member is not a hidden member
            // of a ragged hierarchy, but we do not require that it is
            // visible. In particular, if a cube contains no explicit
            // measures, the default measure will be the implicitly defined
            // [Fact Count] measure, which happens to be non-visible.

            // First look on Root
            for (RolapMember rootMember : rootMembers)
                {
                    if (rootMember.isHidden()) {
                        continue;
                    }
                    defaultMember = rootMember;
                    break;
                }

            // then if not found look  calcmembers
            if(defaultMember == null) {
                for (RolapMember calcMember : calcMemberList)
                {
                    if (calcMember.isHidden()) {
                        continue;
                    }
                    defaultMember = calcMember;
                    break;
                }
            }
            if (defaultMember == null) {
                throw new InvalidHierarchyException(MessageFormat.format(invalidHierarchyCondition,
                    this.getUniqueName()));
            }
        }
        return defaultMember;
    }

    @Override
	public Member getNullMember() {
        // use lazy initialization to get around bootstrap issues
        if (nullMember == null) {
            nullMember = new RolapNullMember(nullLevel);
        }
        return nullMember;
    }

    /**
     * Returns the 'all' member.
     */
    @Override
	public RolapMember getAllMember() {
        return allMember;
    }

    @Override
	public Member createMember(
        Member parent,
        Level level,
        String name,
        Formula formula)
    {
        if (formula == null) {
            return new RolapMemberBase(
                (RolapMember) parent, (RolapLevel) level, name);
        } else if (level.getDimension().isMeasures()) {
            return new RolapCalculatedMeasure(
                (RolapMember) parent, (RolapLevel) level, name, formula);
        } else {
            return new RolapCalculatedMember(
                (RolapMember) parent, (RolapLevel) level, name, formula);
        }
    }

    String getAlias() {
        return getName();
    }

    /**
     * Returns the name of the source hierarchy, if this hierarchy is shared,
     * otherwise null.
     *
     * If this hierarchy is a public -- that is, it belongs to a dimension
     * which is a usage of a shared dimension -- then
     * sharedHierarchyName holds the unique name of the shared
     * hierarchy; otherwise it is null.
     *
     *  Suppose this hierarchy is "Weekly" in the dimension "Order Date" of
     * cube "Sales", and that "Order Date" is a usage of the "Time"
     * dimension. Then sharedHierarchyName will be
     * "[Time].[Weekly]".
     */
    public String getSharedHierarchyName() {
        return sharedHierarchyName;
    }

    /**
     * Adds to the FROM clause of the query the tables necessary to access the
     * members of this hierarchy in an inverse join order, used with agg tables.
     * If expression is not null, adds the tables necessary to
     * compute that expression.
     *
     *  This method is idempotent: if you call it more than once, it only
     * adds the table(s) to the FROM clause once.
     *
     * @param query Query to add the hierarchy to
     * @param expression Level to qualify up to; if null, qualifies up to the
     *    topmost ('all') expression, which may require more columns and more
     *    joins
     */
    public void addToFromInverse(QueryRecorder query, SqlExpression expression) {
        if (getDescribedRelation() == null) {
            throw Util.newError(
                new StringBuilder("cannot add hierarchy ").append(getUniqueName())
                    .append(" to query: it does not have a <Table>, <View> or <Join>").toString());
        }
        final boolean failIfExists = false;
        org.eclipse.daanse.olap.metadata.relational.RelationalSource subRelation = getDescribedRelation();
        if (subRelation instanceof org.eclipse.daanse.olap.metadata.relational.RelationalSource.Join && expression != null) {
                subRelation =
                    org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations.relationSubsetInverse(subRelation, getTableAlias(expression));
        }
        query.addFrom(subRelation, null, failIfExists);
    }


    /**
     * Adds to the FROM clause of the query the tables necessary to access the
     * members of this hierarchy. If expression is not null, adds
     * the tables necessary to compute that expression.
     *
     *  This method is idempotent: if you call it more than once, it only
     * adds the table(s) to the FROM clause once.
     *
     * @param query Query to add the hierarchy to
     * @param expression Level to qualify up to; if null, qualifies up to the
     *    topmost ('all') expression, which may require more columns and more
     *    joins
     */
    public void addToFrom(QueryRecorder query, SqlExpression expression) {
        if (getDescribedRelation() == null) {
            throw Util.newError(
                new StringBuilder("cannot add hierarchy ").append(getUniqueName())
                    .append(" to query: it does not have a <Table>, <View> or <Join>").toString());
        }
        org.eclipse.daanse.olap.metadata.relational.RelationalSource described = getDescribedRelation();
        query.registerRootRelation(described);
        final boolean failIfExists = false;
        org.eclipse.daanse.olap.metadata.relational.RelationalSource subRelation = described;
        if (described instanceof org.eclipse.daanse.olap.metadata.relational.RelationalSource.Join && expression != null) {
            // Suppose relation is
            //   (((A join B) join C) join D)
            // and the fact table is
            //   F
            // and our expression uses C. We want to make the expression
            //   F left join ((A join B) join C).
            // Search for the smallest subset of the relation which
            // uses C.
            subRelation =
                org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations.relationSubset(described, getTableAlias(expression));
            if (subRelation == null) {
                subRelation = described;
            }
        }
        query.addFrom(
            subRelation,
            expression == null ? null : getTableAlias(expression),
            failIfExists);
    }


    /**
     * Adds a table to the FROM clause of the query.
     * If table is not null, adds the table. Otherwise, add the
     * relation on which this hierarchy is based on.
     *
     *  This method is idempotent: if you call it more than once, it only
     * adds the table(s) to the FROM clause once.
     *
     * @param query Query to add the hierarchy to
     * @param table table to add to the query
     */
    public void addToFrom(QueryRecorder query, RolapStar.Table table) {
        if (getDescribedRelation() == null) {
            throw Util.newError(
                new StringBuilder("cannot add hierarchy ").append(getUniqueName())
                    .append(" to query: it does not have a <Table>, <View> or <Join>").toString());
        }
        final boolean failIfExists = false;
        org.eclipse.daanse.olap.metadata.relational.RelationalSource subRelation = null;
        if (table != null) {
            // Suppose relation is
            //   (((A join B) join C) join D)
            // and the fact table is
            //   F
            // and the table to add is C. We want to make the expression
            //   F left join ((A join B) join C).
            // Search for the smallest subset of the relation which
            // joins with C.
            subRelation = lookupRelationSubset(getDescribedRelation(), table);
        }

        if (subRelation == null) {
            // If no table is found or specified, add the entire base relation.
            subRelation = getDescribedRelation();
        }

        boolean tableAdded =
            query.addFrom(
                subRelation,
                table != null ? table.getAlias() : null,
                failIfExists);
        if (tableAdded && table != null) {
            RolapStar.Condition joinCondition;
            do {
                joinCondition = table.getJoinCondition();
                if (joinCondition != null) {
                    query.addWhere(joinCondition);
                }
                table = table.getParentTable();
            } while (joinCondition != null);
        }
    }


    /**
     * The smallest subset of the relation that joins the star table, or null when it is none of the relation's
     * tables: the same table object (on the description, the same TableDef -- one per mapping table).
     */
    private static org.eclipse.daanse.olap.metadata.relational.RelationalSource lookupRelationSubset(org.eclipse.daanse.olap.metadata.relational.RelationalSource relation, RolapStar.Table targetTable) {
        if (relation instanceof org.eclipse.daanse.olap.metadata.relational.RelationalSource.Table table) {
            return targetTable.getDescribedRelation() instanceof org.eclipse.daanse.olap.metadata.relational.RelationalSource.Table target
                    && table.table() == target.table() ? relation : null;
        }
        if (relation instanceof org.eclipse.daanse.olap.metadata.relational.RelationalSource.Join join) {
            org.eclipse.daanse.olap.metadata.relational.RelationalSource right = lookupRelationSubset(join.right().source(), targetTable);
            return right == null ? lookupRelationSubset(join.left().source(), targetTable) : join;
        }
        return null;
    }

    /**
     * Creates a member reader which enforces the access-control profile of
     * role.
     *
     * This method may not be efficient, so the caller should take care
     * not to call it too often. A cache is a good idea.
     *
     * @param role Role
     * @return Member reader that implements access control
     *
     *  role != null
     *  return != null
     */
    public MemberReader createMemberReader(Role role) {
        final AccessHierarchy access = role.getAccess(this);
        final OperationAtom internalOperationAtom = new InternalOperationAtom("$x");
        final FunctionMetaData functionMetaData = new FunctionMetaDataR(internalOperationAtom, "x",
                DataType.NUMERIC, new FunctionParameterR[] { });

        switch (access) {
        case NONE:
            throw Util.newInternal(
                "Illegal access to members of hierarchy " + this);
        case ALL:
            return (isRagged())
                ? new CachingRestrictedMemberReader(getMemberReader(), role)
                : getMemberReader();

        case CUSTOM:
            final HierarchyAccess hierarchyAccess =
                role.getAccessDetails(this);
            final RollupPolicy rollupPolicy =
                hierarchyAccess.getRollupPolicy();
            final NumericType returnType = NumericType.INSTANCE;
            return switch (rollupPolicy) {
            case FULL -> new CachingRestrictedMemberReader(
                                getMemberReader(), role);
            case PARTIAL -> {
                Type memberType1 =
                    new org.eclipse.daanse.olap.api.type.MemberType(
                        getDimension(),
                        this,
                        null,
                        null);
                SetType setType = new SetType(memberType1);
                TupleListCalc tupleListCalc =
                    new AbstractNestedTupleListCalc(
                         setType, new Calc[0])
                    {
                        @Override
						public TupleList evaluateInternal(
                            Evaluator evaluator)
                        {
                            return
                                new UnaryTupleList(
                                    getLowestMembersForAccess(
                                        evaluator, hierarchyAccess, null));
                        }

                        @Override
						public boolean dependsOn(Hierarchy hierarchy) {
                            return true;
                        }
                    };
                final Calc partialCalc =
                    new LimitedRollupCalc(returnType, tupleListCalc);
                final Expression partialExp =
                    new ResolvedFunCallImpl(
                        new AbstractFunctionDefinition(functionMetaData) {
                            @Override
							public Calc compileCall(
								ResolvedFunCall call,
                                ExpressionCompiler compiler)
                            {
                                return partialCalc;
                            }

                            @Override
							public void unparse(Expression[] args, PrintWriter pw) {
                                pw.print("$RollupAccessibleChildren()");
                            }
                        },
                        new Expression[0],
                        returnType);
                yield new LimitedRollupSubstitutingMemberReader(
                                    getMemberReader(), role, hierarchyAccess, partialExp);
            }
            case HIDDEN -> {
                Expression hiddenExp =
                    new ResolvedFunCallImpl(
                        new AbstractFunctionDefinition(functionMetaData) {
                            @Override
							public Calc compileCall(
									ResolvedFunCall call, ExpressionCompiler compiler)
                            {
                                return ConstantCalcs.nullCalcOf(returnType);
                            }

                            @Override
							public void unparse(Expression[] args, PrintWriter pw) {
                                pw.print("$RollupAccessibleChildren()");
                            }
                        },
                        new Expression[0],
                        returnType);
                yield new LimitedRollupSubstitutingMemberReader(
                                    getMemberReader(), role, hierarchyAccess, hiddenExp);
            }
            default -> throw Util.unexpected(rollupPolicy);
            };
        default:
            throw Util.badValue(access);
        }
    }

    /**
     * Goes recursively down a hierarchy and builds a list of the
     * members that should be constrained on because of access controls.
     * It isn't sufficient to constrain on the current level in the
     * evaluator because the actual constraint could be even more limited
     * Example. If we only give access to Seattle but the query is on
     * the country level, we have to constrain at the city level, not state,
     * or else all the values of all cities in the state will be returned.
     */
    public List<Member> getLowestMembersForAccess(
        Evaluator evaluator,
        HierarchyAccess hAccess,
        Map<Member, AccessMember> membersWithAccess)
    {
        if (membersWithAccess == null) {
            membersWithAccess =
                FunUtil.getNonEmptyMemberChildrenWithDetails(
                    evaluator,
                    ((RolapEvaluator) evaluator)
                        .getExpanding());
        }
        boolean goesLower = false;
        for (Map.Entry<Member, AccessMember> entry : membersWithAccess.entrySet()) {
            Member member = entry.getKey();
            AccessMember access = membersWithAccess.get(member);
            if (access == null) {
                access = hAccess.getAccess(member);
            }
            if (access != AccessMember.ALL) {
                goesLower = true;
                break;
            }
        }
        if (goesLower) {
            // We still have to go one more level down.
            Map<Member, AccessMember> newMap =
                new HashMap<>();
            for (Member member : membersWithAccess.keySet()) {
                int savepoint = evaluator.savepoint();
                try {
                    evaluator.setContext(member);
                    newMap.putAll(
                        FunUtil.getNonEmptyMemberChildrenWithDetails(
                            evaluator,
                            member));
                } finally {
                    evaluator.restore(savepoint);
                }
            }
            // Now pass it recursively to this method.
            return getLowestMembersForAccess(
                evaluator, hAccess, newMap);
        }
        return new ArrayList<>(membersWithAccess.keySet());
    }

    /**
     * A hierarchy is ragged if it contains one or more levels with hidden
     * members.
     */
    @Override
	public boolean isRagged() {
        for (Level level : levels) {
            if (((RolapLevel) level).getHideMemberCondition()
                != HideMemberCondition.NEVER)
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns an expression which will compute a member's value by aggregating
     * its children.
     *
     * It is efficient to share one expression between all calculated members
     * in a parent-child hierarchy, so we only need need to validate the
     * expression once.
     */
    public synchronized Expression getAggregateChildrenExpression() {
        if (aggregateChildrenExpression == null) {
            UnresolvedFunCallImpl fc = new UnresolvedFunCallImpl(
            		new InternalOperationAtom("$AggregateChildren"),
                new Expression[] {new HierarchyExpressionImpl(this)});
            Validator validator =
                    Util.createSimpleValidator(getRolapCatalog().getInternalConnection().getContext().getFunctionService());
            aggregateChildrenExpression = fc.accept(validator);
        }
        return aggregateChildrenExpression;
    }

    /**
     * Builds a dimension which maps onto a table holding the transitive
     * closure of the relationship for this parent-child level.
     *
     * This method is triggered by the
     * closure element
     * in a schema, and is only meaningful for a parent-child hierarchy.
     *
     * When a Schema contains a parent-child Hierarchy that has an
     * associated closure table, Mondrian creates a parallel internal
     * Hierarchy, called a "closed peer", that refers to the closure table.
     * This is indicated in the schema at the level of a Level, by including a
     * Closure element. The closure table represents
     * the transitive closure of the parent-child relationship.
     *
     * The peer dimension, with its single hierarchy, and 3 levels (all,
     * closure, item) really 'belong to' the parent-child level. If a single
     * hierarchy had two parent-child levels (however unlikely this might be)
     * then each level would have its own auxiliary dimension.
     *
     * For example, in the demo schema the [HR].[Employee] dimension
     * contains a parent-child hierarchy:
     *
     *
     * &lt;Dimension name="Employees" foreignKey="employee_id"&gt;
     *   &lt;Hierarchy hasAll="true" allMemberName="All Employees"
     *         primaryKey="employee_id"&gt;
     *     &lt;Table name="employee"/&gt;
     *     &lt;Level name="Employee Id" type="Numeric" uniqueMembers="true"
     *            column="employee_id" parentColumn="supervisor_id"
     *            nameColumn="full_name" nullParentValue="0"&gt;
     *       &lt;Closure parentColumn="supervisor_id"
     *                   childColumn="employee_id"&gt;
     *          &lt;Table name="employee_closure"/&gt;
     *       &lt;/Closure&gt;
     *       ...
     *
     * The internal closed peer Hierarchy has this structure:
     *
     * &lt;Dimension name="Employees" foreignKey="employee_id"&gt;
     *     ...
     *     &lt;Hierarchy name="Employees$Closure"
     *         hasAll="true" allMemberName="All Employees"
     *         primaryKey="employee_id" primaryKeyTable="employee_closure"&gt;
     *       &lt;Join leftKey="supervisor_id" rightKey="employee_id"&gt;
     *         &lt;Table name="employee_closure"/&gt;
     *         &lt;Table name="employee"/&gt;
     *       &lt;/Join&gt;
     *       &lt;Level name="Closure"  type="Numeric" uniqueMembers="false"
     *           table="employee_closure" column="supervisor_id"/&gt;
     *       &lt;Level name="Employee" type="Numeric" uniqueMembers="true"
     *           table="employee_closure" column="employee_id"/&gt;
     *     &lt;/Hierarchy&gt;
     *
     *
     * Note that the original Level with the Closure produces two Levels in
     * the closed peer Hierarchy: a simple peer (Employee) and a closed peer
     * (Closure).
     *
     * @param src a parent-child Level that has a Closure clause
     * @param clos a Closure clause
     * @return the closed peer Level in the closed peer Hierarchy
     */
    public RolapDimension createClosedPeerDimension(
        RolapLevel src,
        org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ParentChildLink clos)
    {
        // REVIEW (mb): What about attribute primaryKeyTable?

        // Create a peer dimension.
        RolapDimension peerDimension = new RolapDimension(
            dimension.getCatalog(),
            new StringBuilder(dimension.getName()).append("$Closure").toString(),
            null,
            true,
            "Closure dimension for parent-child hierarchy " + getName(),
            DimensionType.STANDARD_DIMENSION,
            OlapMetaDataBase.empty());

        // Create a peer hierarchy.
        RolapHierarchy peerHier = peerDimension.newHierarchy(null, true, this);
        peerHier.allMemberName = getAllMemberName();
        peerHier.allMember = (RolapMemberBase) getAllMember();
        peerHier.allLevelName = getAllLevelName();
        peerHier.sharedHierarchyName = getSharedHierarchyName();
        // the closure table joined to this hierarchy's relation: parent column on the left, child column on the right
        RolapCatalog catalog = getRolapCatalog();
        peerHier.relation = new org.eclipse.daanse.olap.metadata.relational.RelationalSource.Join(
            new org.eclipse.daanse.olap.metadata.relational.RelationalSource.Element(null, catalog.describeColumn(PojoUtil.getColumn(clos.getParentColumn())),
                catalog.describe(clos.getTable())),
            new org.eclipse.daanse.olap.metadata.relational.RelationalSource.Element(null, catalog.describeColumn(PojoUtil.getColumn(clos.getChildColumn())), relation));

        // Create the upper level.
        // This represents all groups of descendants. For example, in the
        // Employee closure hierarchy, this level has a row for every employee.
        int index = peerHier.levels.size();
        int flags = src.getFlags() &~ RolapLevel.FLAG_UNIQUE;
        RolapSqlExpression keyExp =
            new RolapColumn(clos.getTable().getTable().getName(), clos.getParentColumn().getName());

        RolapLevel level =
            new RolapLevel(
                peerHier, "Closure", caption, true, description, index++,
                keyExp, null, null, null,
                null, null,  // no longer a parent-child hierarchy
                null,
                RolapProperty.emptyArray,
                flags | RolapLevel.FLAG_UNIQUE,
                src.getDatatype(),
                null,
                src.getHideMemberCondition(),
                src.getLevelType(),
                "",
                OlapMetaDataBase.empty());
        peerHier.levels.add(level);

        // Create lower level.
        // This represents individual items. For example, in the Employee
        // closure hierarchy, this level has a row for every direct and
        // indirect report of every employee (which is more than the number
        // of employees).
        flags = src.getFlags() | RolapLevel.FLAG_UNIQUE;
        keyExp = new RolapColumn(clos.getTable().getTable().getName(), clos.getChildColumn().getName());
        RolapLevel sublevel = new RolapLevel(
            peerHier,
            "Item",
            null,
            true,
            null,
            index++,
            keyExp,
            null,
            null,
            null,
            null,
            null,  // no longer a parent-child hierarchy
            null,
            RolapProperty.emptyArray,
            flags,
            src.getDatatype(),
            src.getInternalType(),
            src.getHideMemberCondition(),
            src.getLevelType(),
            "",
            OlapMetaDataBase.empty());
        peerHier.levels.add(sublevel);

        return peerDimension;
    }

    /**
     * Sets default member of this Hierarchy.
     *
     * @param defaultMember Default member
     */
    public void setDefaultMember(Member defaultMember) {
        if (defaultMember != null) {
            this.defaultMember = defaultMember;
        }
    }


    /**
     * Gets "unique key level name" attribute of this Hierarchy, if set.
     * If set, this property indicates that all level properties are
     * functionally dependent (invariant) on their associated levels,
     * and that the set of levels from the root to the named level (inclusive)
     * effectively defines an alternate key.
     *
     * This allows the GROUP BY to be eliminated from associated queries.
     *
     * @return the name of the "unique key" level, or null if not specified
     */
    public String getUniqueKeyLevelName() {
        return uniqueKeyLevelName;
    }

    /**
     * Returns the ordinal of this hierarchy in its cube.
     *
     * Temporarily defined against RolapHierarchy; will be moved to
     * RolapCubeHierarchy as soon as the measures hierarchy is a
     * RolapCubeHierarchy.
     *
     * @return Ordinal of this hierarchy in its cube
     */
    @Override
    public int getOrdinalInCube() {
        // This is temporary to verify that all calls to this method are for
        // the measures hierarchy. For all other hierarchies, the context will
        // be a RolapCubeHierarchy.
        //
        // In particular, if this method is called from
        // RolapEvaluator.setContext, the caller of that method should have
        // passed in a RolapCubeMember, not a RolapMember.
        assert dimension.isMeasures();
        return 0;
    }


    /**
     * A RolapNullMember is the null member of its hierarchy.
     * Every hierarchy has precisely one. They are yielded by operations such as
     * [Gender].[All].ParentMember. Null members are usually
     * omitted from sets (in particular, in the set constructor operator "{ ...
     * }".
     */
    static class RolapNullMember extends RolapMemberBase {
        RolapNullMember(final RolapLevel level) {
            super(
                null,
                level,
                Util.sqlNullValue,
                RolapUtil.mdxNullLiteral(),
                MemberType.NULL);
            assert level != null;
        }
    }

    /**
     * Calculated member which is also a measure (that is, a member of the
     * [Measures] dimension).
     */
    public class RolapCalculatedMeasure
        extends RolapCalculatedMember
        implements RolapMeasure
    {
        private FormatStringCellFormatter cellFormatter;

        public RolapCalculatedMeasure(
            RolapMember parent, RolapLevel level, String name, Formula formula)
        {
            super(parent, level, name, formula);
        }

        @Override
		public synchronized void setProperty(String name, Object value) {
            if (name.equals(StandardProperty.CELL_FORMATTER.getName())) {
                String cellFormatterClass = (String) value;
                FormatterCreateContext formatterContext =
                    new FormatterCreateContext.Builder(getUniqueName())
                        .formatterAttr(cellFormatterClass)
                        .build();
                setCellFormatter(
                    FormatterFactory.instance()
                        .createCellFormatter(formatterContext));
            }
            if (name.equals(StandardProperty.CELL_FORMATTER_SCRIPT.getName())) {
                String language = (String) getPropertyValue(
                		StandardProperty.CELL_FORMATTER_SCRIPT_LANGUAGE.getName());
                String scriptText = (String) value;
                FormatterCreateContext formatterContext =
                    new FormatterCreateContext.Builder(getUniqueName())
                        .script(scriptText, language)
                        .build();
                setCellFormatter(
                    FormatterFactory.instance()
                        .createCellFormatter(formatterContext));
            }
            super.setProperty(name, value);
        }

        @Override
		public FormatStringCellFormatter getFormatter() {
            return cellFormatter;
        }

        private void setCellFormatter(CellFormatter cellFormatter) {
            if (cellFormatter != null) {
                this.cellFormatter =
                    new UserDefinedCellFormatter(cellFormatter);
            }
        }
    }

    /**
     * Substitute for a member in a hierarchy whose rollup policy is 'partial'
     * or 'hidden'. The member is calculated using an expression which
     * aggregates only visible descendants.
     *
     * Note that this class extends RolapCubeMember only because other code
     * expects that all members in a RolapCubeHierarchy are RolapCubeMembers.
     * As part of the member-type segregation cleanup,
     * maybe make org.eclipse.daanse.rolap.common.RolapCubeMember an interface.
     *
     * org.eclipse.daanse.olap.api.access.MappingRole.RollupPolicy
     */
    public static class LimitedRollupMember extends RolapCubeMember implements LimitedMember{
        public final RolapMember member;
        private final Expression exp;
        final HierarchyAccess hierarchyAccess;

        public LimitedRollupMember(
            RolapCubeMember member,
            Expression exp,
            HierarchyAccess hierarchyAccess)
        {
            super(
                member.getParentMember(),
                member.getRolapMember(),
                member.getLevel());
            this.hierarchyAccess = hierarchyAccess;
            assert !(member instanceof LimitedRollupMember);
            this.member = member;
            this.exp = exp;
        }

        @Override
		public boolean equals(Object o) {
            return o instanceof LimitedRollupMember limitedRollupMember
                && limitedRollupMember.member.equals(member);
        }

        @Override
		public int hashCode() {
            return member.hashCode();
        }

        @Override
		public Expression getExpression() {
            return exp;
        }

        @Override
		protected boolean computeCalculated(final MemberType memberType) {
            return true;
        }

        @Override
		public boolean isCalculated() {
            return false;
        }

        @Override
		public boolean isEvaluated() {
            return true;
        }

        public RolapMember getSourceMember() { return this.member; }

        @Override
        public Member getMember() {
            return member;
        }

        @Override
        public HierarchyAccess getHierarchyAccess() {
            return hierarchyAccess;
        }
    }

    /**
     * Member reader which wraps a hierarchy's member reader, and if the
     * role has limited access to the hierarchy, replaces members with
     * dummy members which evaluate to the sum of only the accessible children.
     */
    private static class LimitedRollupSubstitutingMemberReader
        extends SubstitutingMemberReader
    {
        private final HierarchyAccess hierarchyAccess;
        private final Expression exp;

        /**
         * Creates a LimitedRollupSubstitutingMemberReader.
         *
         * @param memberReader Underlying member reader
         * @param role Role to enforce
         * @param hierarchyAccess Access this role has to the hierarchy
         * @param exp Expression for hidden member
         */
        public LimitedRollupSubstitutingMemberReader(
            MemberReader memberReader,
            Role role,
            HierarchyAccess hierarchyAccess,
            Expression exp)
        {
            super(
                new CachingRestrictedMemberReader(
                    memberReader, role));
            this.hierarchyAccess = hierarchyAccess;
            this.exp = exp;
        }

        @Override
		public Map<? extends Member, AccessMember> getMemberChildren(
            RolapMember member,
            List<RolapMember> memberChildren,
            MemberChildrenConstraint constraint)
        {
            return memberReader.getMemberChildren(
                member,
                new SubstitutingMemberList(memberChildren),
                constraint);
        }

        @Override
		public Map<? extends Member, AccessMember> getMemberChildren(
            List<RolapMember> parentMembers,
            List<RolapMember> children,
            MemberChildrenConstraint constraint)
        {
            return memberReader.getMemberChildren(
                parentMembers,
                new SubstitutingMemberList(children),
                constraint);
        }

        public RolapMember substitute(RolapMember member, AccessMember access) {
            if (member instanceof MultiCardinalityDefaultMember cardinalityDefaultMember)
            {
                return new LimitedRollupMember(
                    (RolapCubeMember)
                        cardinalityDefaultMember
                            .member.getParentMember(),
                    exp,
                    hierarchyAccess);
            }
            if (member != null
                && (access == AccessMember.CUSTOM || hierarchyAccess
                    .hasInaccessibleDescendants(member)))
            {
                // Member is visible, but at least one of its
                // descendants is not.
                if (member instanceof LimitedRollupMember limitedRollupMember) {
                    member = limitedRollupMember.member;
                }
                return new LimitedRollupMember(
                    (RolapCubeMember) member,
                    exp,
                    hierarchyAccess);
            } else {
                // No need to substitute. Member and all of its
                // descendants are accessible. Total for member
                // is same as for FULL policy.
                return member;
            }
        }

        @Override
		public RolapMember substitute(final RolapMember member) {
            if (member == null) {
                return null;
            }
            return substitute(member, hierarchyAccess.getAccess(member));
        }

        @Override
        public RolapMember desubstitute(RolapMember member) {
            if (member instanceof LimitedRollupMember limitedRollupMember) {
                return limitedRollupMember.member;
            } else {
                return member;
            }
        }
    }


    /**
     * Dummy element that acts as a namespace for resolving member names within
     * shared hierarchies. Acts like a cube that has a single child, the
     * hierarchy in question.
     */
    private class DummyElement implements OlapElement {
        @Override
		public String getUniqueName() {
            throw new UnsupportedOperationException();
        }

        @Override
		public String getName() {
            return "$";
        }

        @Override
		public String getDescription() {
            throw new UnsupportedOperationException();
        }

        @Override
		public OlapElement lookupChild(
            CatalogReader schemaReader,
            Segment s,
            MatchType matchType)
        {
            if (!(s instanceof NameSegment nameSegment)) {
                return null;
            }
            if (Util.equalName(nameSegment.getName(), dimension.getName())) {
                return dimension;
            }
            // Archaic form <dimension>.<hierarchy>, e.g. [Time.Weekly].[1997]
            return null;
        }

        @Override
		public String getQualifiedName() {
            throw new UnsupportedOperationException();
        }

        @Override
		public String getCaption() {
            throw new UnsupportedOperationException();
        }

        @Override
		public Hierarchy getHierarchy() {
            throw new UnsupportedOperationException();
        }

        @Override
		public Dimension getDimension() {
            throw new UnsupportedOperationException();
        }

        @Override
		public boolean isVisible() {
            throw new UnsupportedOperationException();
        }

        @Override
		public String getLocalized(LocalizedProperty prop, Locale locale) {
            throw new UnsupportedOperationException();
        }
    }

	/** The evaluator casts context members to RolapMember, so the visual total member is a RolapMemberBase. */
	@Override
	public org.eclipse.daanse.olap.api.element.VisualTotalMember createVisualTotalMember(Member member, String name,
			String caption, Expression exp) {
		return new VisualTotalMember(member, name, caption, exp);
	}

}
