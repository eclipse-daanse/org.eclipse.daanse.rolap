/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2001-2005 Julian Hyde
 * Copyright (C) 2005-2018 Hitachi Vantara and others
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


import static org.eclipse.daanse.rolap.common.util.SqlExpressionResolver.genericSql;
import static org.eclipse.daanse.rolap.common.util.LevelUtil.getPropertyExp;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import java.sql.Types;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.SQLSimpleType;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.sql.model.type.BestFitColumnType;
import org.eclipse.daanse.sql.model.type.Datatype;
import org.eclipse.daanse.olap.api.query.Segment;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.DimensionType;
import org.eclipse.daanse.olap.api.element.HideMemberCondition;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.LevelType;
import org.eclipse.daanse.olap.api.element.MatchType;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.MetaData;
import org.eclipse.daanse.olap.api.element.OlapElement;
import org.eclipse.daanse.olap.api.element.OrderByProperty;
import org.eclipse.daanse.olap.api.element.Property;
import org.eclipse.daanse.olap.api.element.SortDirection;
import org.eclipse.daanse.olap.api.formatter.MemberPropertyFormatter;
import org.eclipse.daanse.olap.api.query.NameSegment;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.olap.common.StandardProperty;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.element.LevelBase;
import org.eclipse.daanse.olap.element.PropertyBase;
import org.eclipse.daanse.olap.exceptions.NonTimeLevelInTimeHierarchyException;
import org.eclipse.daanse.olap.exceptions.TimeLevelInNonTimeHierarchyException;
import org.eclipse.daanse.olap.format.FormatterCreateContext;
import org.eclipse.daanse.olap.format.FormatterFactory;
import org.eclipse.daanse.olap.query.component.IdImpl;
import org.eclipse.daanse.rolap.api.element.RolapMember;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.common.sql.QueryTape.OrderBy;
import org.eclipse.daanse.rolap.common.star.RolapSqlExpression;
import org.eclipse.daanse.rolap.common.util.SqlExpressionResolver;
import org.eclipse.daanse.rolap.common.util.LevelUtil;
import org.eclipse.daanse.rolap.common.util.RelationUtil;
import org.eclipse.daanse.rolap.mapping.model.database.relational.ColumnInternalDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper;
import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.util.Descriptions;
import org.eclipse.daanse.olap.api.relational.RelationalLevel;
/**
 * RolapLevel implements {@link Level} for a ROLAP database.
 *
 * @author jhyde
 * @since 10 August, 2001
 */
public class RolapLevel extends LevelBase implements RelationalLevel, org.eclipse.daanse.rolap.common.binding.StarLevelBinding {

    private static final Logger LOGGER = LoggerFactory.getLogger(RolapLevel.class);

    /**
     * The column or expression which yields the level's key.
     */
    protected SqlExpression keyExp;

    /**
     * The column or expression which yields the level's ordinal.
     */
    protected List<? extends SqlExpression> ordinalExps;

    /**
     * The column or expression which yields the level members' caption.
     */
    protected SqlExpression captionExp;

    private final Datatype datatype;

    private final int flags;

    public static final int FLAG_ALL = 0x02;

    /**
     * For SQL generator. Whether values of "column" are unique globally
     * unique (as opposed to unique only within the context of the parent
     * member).
     */
    public static final int FLAG_UNIQUE = 0x04;

    private RolapLevel closedPeerLevel;

    protected RolapProperty[] properties;
    private final RolapProperty[] inheritedProperties;

    /**
     * Ths expression which gives the name of members of this level. If null,
     * members are named using the key expression.
     */
    protected SqlExpression nameExp;
    /** The expression which joins to the parent member in a parent-child
     * hierarchy, or null if this is a regular hierarchy. */
    protected SqlExpression parentExp;
    /** Value which indicates a null parent in a parent-child hierarchy. */
    private final String nullParentValue;

    /** Condition under which members are hidden. */
    private final HideMemberCondition hideMemberCondition;
    protected final org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ParentChildLink xmlClosure;
    private final MetaData metaData;
    private final BestFitColumnType internalType; // may be null

    private final boolean parentAsLeafEnable;
    private final String parentAsLeafNameFormat;
    protected org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level levelMapping;

    /**
     * Creates a level.
     *
     *  parentExp != null || nullParentValue == null
     *  properties != null
     *  levelType != null
     *  hideMemberCondition != null
     */
    public RolapLevel(
        RolapHierarchy hierarchy,
        String name,
        String caption,
        boolean visible,
        String description,
        int depth,
        SqlExpression keyExp,
        SqlExpression nameExp,
        SqlExpression captionExp,
        List<SqlExpression> ordinalExps,
        SqlExpression parentExp,
        String nullParentValue,
        org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ParentChildLink mappingClosure,
        RolapProperty[] properties,
        int flags,
        Datatype datatype,
        BestFitColumnType internalType,
        HideMemberCondition hideMemberCondition,
        LevelType levelType,
        String approxRowCount,
        MetaData metaData)
    {
        this(
                hierarchy,
                name,
                caption,
                visible,
                description,
                depth,
                keyExp,
                nameExp,
                captionExp,
                ordinalExps,
                parentExp,
                nullParentValue,
                mappingClosure,
                properties,
                flags,
                datatype,
                internalType,
                hideMemberCondition,
                levelType,
                approxRowCount,
                metaData, false, null);
    }

    /**
     * Creates a level.
     *
     *  parentExp != null || nullParentValue == null
     *  properties != null
     *  levelType != null
     *  hideMemberCondition != null
     */
    protected RolapLevel(
        RolapHierarchy hierarchy,
        String name,
        String caption,
        boolean visible,
        String description,
        int depth,
        SqlExpression keyExp,
        SqlExpression nameExp,
        SqlExpression captionExp,
        List<? extends SqlExpression> ordinalExps,
        SqlExpression parentExp,
        String nullParentValue,
        org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ParentChildLink mappingClosure,
        RolapProperty[] properties,
        int flags,
        Datatype datatype,
        BestFitColumnType internalType,
        HideMemberCondition hideMemberCondition,
        LevelType levelType,
        String approxRowCount,
        MetaData metaData,
        boolean parentAsLeafEnable,
        String parentAsLeafNameFormat)
    {
        super(
            hierarchy, name, caption, visible, description, depth, levelType);
        assert metaData != null;
        Util.assertPrecondition(properties != null, "properties != null");
        Util.assertPrecondition(
            hideMemberCondition != null,
            "hideMemberCondition != null");
        Util.assertPrecondition(levelType != null, "levelType != null");

        if (keyExp instanceof org.eclipse.daanse.rolap.element.RolapColumn column) {
            checkColumn(column);
        }
        this.metaData = metaData;
        this.approxRowCount = loadApproxRowCount(approxRowCount);
        this.declaredRowCount = this.approxRowCount;
        this.flags = flags;
        this.datatype = datatype;
        this.keyExp = keyExp;
        if (nameExp != null) {
            if (nameExp instanceof RolapColumn rc) {
                checkColumn(rc);
            }
        }
        this.nameExp = nameExp;
        if (captionExp != null) {
            if (captionExp instanceof RolapColumn rc) {
                checkColumn(rc);
            }
        }
        this.captionExp = captionExp;
        if (ordinalExps != null && !ordinalExps.isEmpty()) {
            for (SqlExpression oe : ordinalExps) {
                if (oe instanceof RolapColumn rc) {
                    checkColumn(rc);
                }
            }
            this.ordinalExps = ordinalExps;
        } else {
            this.ordinalExps = List.of(); 
        }
        if (parentExp instanceof RolapColumn rc) {
            checkColumn(rc);
        }
        this.parentExp = parentExp;
        if (parentExp != null) {
            Util.assertTrue(
                !isAll(),
                new StringBuilder("'All' level '").append(this).append("' must not be parent-child").toString());
            Util.assertTrue(
                isUnique(),
                new StringBuilder("Parent-child level '").append(this)
                .append("' must have uniqueMembers=\"true\"").toString());
        }
        this.nullParentValue = nullParentValue;
        //Util.assertPrecondition(
        //    parentExp != null || nullParentValue == null,
        //    "parentExp != null || nullParentValue == null");
        this.xmlClosure = mappingClosure;
        for (RolapProperty property : properties) {
            if (property.getExp() instanceof org.eclipse.daanse.rolap.element.RolapColumn column) {
                checkColumn(column);
            }
        }
        this.properties = properties;
        this.parentAsLeafEnable = parentAsLeafEnable;
        this.parentAsLeafNameFormat = parentAsLeafNameFormat;
        List<Property> list = new ArrayList<>();
        for (Level level = this; level != null;
             level = level.getParentLevel())
        {
            final Property[] levelProperties = level.getProperties();
            for (final Property levelProperty : levelProperties) {
                Property existingProperty = lookupProperty(
                    list, levelProperty.getName());
                if (existingProperty == null) {
                    list.add(levelProperty);
                } else if (existingProperty.getType()
                    != levelProperty.getType())
                {
                    throw Util.newError(
                        new StringBuilder("Property ").append(this.getName()).append(".")
                        .append(levelProperty.getName()).append(" overrides a ")
                        .append("property with the same name but different type").toString());
                }
            }
        }
        this.inheritedProperties = list.toArray(RolapProperty[]::new);

        Dimension dim = hierarchy.getDimension();
        if (dim.getDimensionType() == DimensionType.TIME_DIMENSION) {
            if (!levelType.isTime() && !isAll()) {
                throw new NonTimeLevelInTimeHierarchyException(getUniqueName());
            }
        } else if (dim.getDimensionType() == null) {
            // there was no dimension type assigned to the dimension
            // - check later
        } else {
            if (levelType.isTime()) {
                throw new TimeLevelInNonTimeHierarchyException(getUniqueName());
            }
        }
        this.internalType = internalType;
        this.hideMemberCondition = hideMemberCondition;
    }

    @Override
	public RolapHierarchy getHierarchy() {
        return (RolapHierarchy) hierarchy;
    }

    @Override
	public MetaData getMetaData() {
        return metaData;
    }

    private int loadApproxRowCount(String approxRowCount) {
        boolean notNullAndNumeric =
            approxRowCount != null
                && approxRowCount.matches("^\\d+$");
        if (notNullAndNumeric) {
            return Integer.parseInt(approxRowCount);
        } else {
            // if approxRowCount is not set, return MIN_VALUE to indicate
            return Integer.MIN_VALUE;
        }
    }

    @Override
	protected Logger getLogger() {
        return LOGGER;
    }

    String getTableName() {
        String tableName = null;

        SqlExpression expr = getKeyExp();
        if (expr instanceof RolapColumn mc) {
            tableName = SqlExpressionResolver.getTableAlias(mc);
        }
        return tableName;
    }

    public SqlExpression getKeyExp() {
        return keyExp;
    }

    @Override
    public boolean isParentAsLeafEnable() {
        return parentAsLeafEnable;
    }

    @Override
    public String getParentAsLeafNameFormat() {
        return parentAsLeafNameFormat;
    }

    @Override
    public List<? extends SqlExpression> getOrdinalExps() {
        return ordinalExps;
    }

    public SqlExpression getCaptionExp() {
        return captionExp;
    }

    public boolean hasCaptionColumn() {
        return captionExp != null;
    }

    @Override
    public boolean hasOrderKey() {
        return getOrdinalExps() != null;
    }

    public boolean hasOrdinalExp() {
      return getOrdinalExps() != null && !getOrdinalExps().isEmpty();
    }

    final int getFlags() {
        return flags;
    }

    @Override
    public HideMemberCondition getHideMemberCondition() {
        return hideMemberCondition;
    }

    public final boolean isUnique() {
        return (flags & FLAG_UNIQUE) != 0;
    }

    public final Datatype getDatatype() {
        return datatype;
    }

    public final String getNullParentValue() {
        return nullParentValue;
    }

    /**
     * Returns whether this level is parent-child.
     */
    @Override
    public boolean isParentChild() {
        return parentExp != null;
    }

    public SqlExpression getParentExp() {
        return parentExp;
    }

    // RME: this has to be public for two of the DrillThroughTest test.
    public SqlExpression getNameExp() {
        return nameExp;
    }

    private Property lookupProperty(List<Property> list, String propertyName) {
        for (Property property : list) {
            if (property.getName().equals(propertyName)) {
                return property;
            }
        }
        return null;
    }

    public RolapLevel(
            String name,
            RolapSqlExpression parentExp,
            String nullParentValue,
            org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ParentChildLink parentChildLink,
            RolapHierarchy hierarchy,
            int depth,
            boolean parentAsLeafEnable,
            String parentAsLeafNameFormat,
            org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level mappingLevel)
    {

        this(
            hierarchy,
            name,
            name,
            mappingLevel.isVisible(),
            Descriptions.localizedBody(mappingLevel, CwmHelper.TYPE_DOCUMENTATION, null).orElse(null),
            depth,
            LevelUtil.getKeyExp(mappingLevel, hierarchy),
            LevelUtil.getNameExp(mappingLevel, hierarchy),
            LevelUtil.getCaptionExp(mappingLevel, hierarchy),
            LevelUtil.getOrdinalExp(mappingLevel, hierarchy),
            parentExp,
            nullParentValue,
            parentChildLink,
            createProperties(mappingLevel, hierarchy),
            (mappingLevel.isUniqueMembers() ? FLAG_UNIQUE : 0),
            getType(mappingLevel),
            null,
            //toInternalType(mappingLevel.getDataType().getValue()),
            HideMemberCondition.fromValue(mappingLevel.getHideMemberIf().getLiteral()),
            LevelType.fromValue(
                "TimeHalfYear".equals(mappingLevel.getType().getLiteral())
                    ? "TimeHalfYears"
                    : mappingLevel.getType().getLiteral()),
            mappingLevel.getApproxRowCount(),
            RolapMetaData.createMetaData(mappingLevel),
            parentAsLeafEnable, parentAsLeafNameFormat);

        setLevelInProperties();
        if (!Util.isEmpty(mappingLevel.getName())) {
            setCaption(getName());
        }

        FormatterCreateContext memberFormatterContext =
            new FormatterCreateContext.Builder(getUniqueName())
                .formatterDef(mappingLevel.getMemberFormatter() != null ? mappingLevel.getMemberFormatter().getRef() : null)
                .formatterAttr(null)
                .build();
        memberFormatter =
            FormatterFactory.instance()
                .createRolapMemberFormatter(memberFormatterContext);
        levelMapping = mappingLevel;
    }

    public RolapLevel(
        RolapHierarchy hierarchy,
        int depth,
        org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level mappingLevel)
    {

        this(mappingLevel.getName(),
                null,
                null,
                null,
                hierarchy,
                depth,
                false, null,
                mappingLevel);

    }

    RolapLevel(
            String name,
            RolapHierarchy hierarchy,
            int depth,
            boolean parentAsLeafEnable,
            String parentAsLeafNameFormat,
            org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level mappingLevel){

            this(name,
                    null,
                    null,
                    null,
                    hierarchy,
                    depth,
                    parentAsLeafEnable, parentAsLeafNameFormat,
                    mappingLevel);

    }

    private static Datatype getType(org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level mappingLevel) {
        if (mappingLevel.getColumnType() != null && !ColumnInternalDataType.UNDEFINED.equals(mappingLevel.getColumnType()) ) {
            if (ColumnInternalDataType.STRING.equals(mappingLevel.getColumnType())) {
                return Datatype.VARCHAR;
            }
            return Datatype.fromValue(mappingLevel.getColumnType().getLiteral());
        }
        // A key column of unknown type holds string keys, as with the pre-CWM
        // column type and Mondrian's String level type. Taking it for NUMERIC
        // renders a key such as G100 unquoted, i.e. as an identifier.
        Datatype keyColumnDatatype = keyColumnDatatype(mappingLevel);
        return keyColumnDatatype != null ? keyColumnDatatype : Datatype.VARCHAR;
    }

    /**
     * Datatype of the key column's CWM SQLSimpleType, or {@code null} when the
     * column has no type or one that classifies as neither text, number,
     * boolean nor temporal.
     */
    private static Datatype keyColumnDatatype(
            org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level mappingLevel) {
        // Classify by JDBC type code from CWM SQLSimpleType. Names vary
        // (SQL-99 "CHARACTER VARYING" vs RDBMS "VARCHAR") but the JDBC code
        // is stable, so we map through java.sql.Types; a type without a
        // typeNumber is classified by its name.
        if (mappingLevel != null && mappingLevel.getColumn() != null
                && mappingLevel.getColumn().getType() instanceof SQLSimpleType st) {
            return jdbcTypeToDatatype(SQLSimpleTypes.toJdbcType(st).getVendorTypeNumber());
        }
        return null;
    }

    private static Datatype jdbcTypeToDatatype(int jdbcType) {
        return switch (jdbcType) {
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR,
                 Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR,
                 Types.CLOB, Types.NCLOB -> Datatype.VARCHAR;
            case Types.TINYINT, Types.SMALLINT -> Datatype.SMALLINT;
            case Types.INTEGER -> Datatype.INTEGER;
            case Types.BIGINT -> Datatype.BIGINT;
            case Types.NUMERIC -> Datatype.NUMERIC;
            case Types.DECIMAL -> Datatype.DECIMAL;
            case Types.FLOAT -> Datatype.FLOAT;
            case Types.REAL -> Datatype.REAL;
            case Types.DOUBLE -> Datatype.DOUBLE;
            case Types.BOOLEAN, Types.BIT -> Datatype.BOOLEAN;
            case Types.DATE -> Datatype.DATE;
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> Datatype.TIME;
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> Datatype.TIMESTAMP;
            default -> null;
        };
    }

    private void setLevelInProperties() {
        RolapProperty[] properties = getProperties();
        if (properties != null) {
            for (RolapProperty property : properties) {
                property.setLevel(this);
            }
        }
    }

    // helper for constructor
    private static RolapProperty[] createProperties(org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level xmlLevel, RolapHierarchy hierarchy)
    {
        List<RolapProperty> list = new ArrayList<>();
        final RolapSqlExpression nameExp = LevelUtil.getNameExp(xmlLevel, hierarchy);

        if (nameExp != null) {
            list.add(
                new RolapProperty(
                		StandardProperty.NAME.getName(), Property.Datatype.TYPE_STRING,
                    nameExp, null, null, null, true,
                    StandardProperty.NAME.getDescription(), null));
        }
        for (int i = 0; i < xmlLevel.getMemberProperties().size(); i++) {
        	org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.MemberProperty xmlProperty = xmlLevel.getMemberProperties().get(i);

            FormatterCreateContext formatterContext =
                    new FormatterCreateContext.Builder(xmlProperty.getName())
                        //.formatterDef(xmlProperty.getFormatter() != null ? xmlProperty.getFormatter().getRef() : null)
                        .formatterAttr(xmlProperty.getFormatter() != null ? xmlProperty.getFormatter().getRef() : null)
                        .build();
            MemberPropertyFormatter formatter =
                FormatterFactory.instance()
                    .createPropertyFormatter(formatterContext);

            list.add(
                new RolapProperty(
                    xmlProperty.getName(),
                    convertPropertyTypeNameToCode(xmlProperty.getPropertyType().getLiteral()),
                    getPropertyExp(xmlLevel, i),
                    formatter,
                    xmlProperty.getName(),
                    xmlLevel.getMemberProperties().get(i).isDependsOnLevelValue(),
                    false,
                    Descriptions.localizedBody(xmlProperty, CwmHelper.TYPE_DOCUMENTATION, null).orElse(null), null));
        }
        return list.toArray(RolapProperty[]::new);
    }

    private static PropertyBase.Datatype convertPropertyTypeNameToCode(
        String type)
    {
        if ("String".equals(type)) {
            return Property.Datatype.TYPE_STRING;
        } else if ("Numeric".equalsIgnoreCase(type)) {
            return Property.Datatype.TYPE_NUMERIC;
        } else if ("Integer".equalsIgnoreCase(type)) {
            return Property.Datatype.TYPE_INTEGER;
        } else if ("Long".equalsIgnoreCase(type)) {
            return Property.Datatype.TYPE_LONG;
        } else if ("Boolean".equalsIgnoreCase(type)) {
            return Property.Datatype.TYPE_BOOLEAN;
        } else if ("Timestamp".equalsIgnoreCase(type)) {
            return Property.Datatype.TYPE_TIMESTAMP;
        } else if ("Time".equalsIgnoreCase(type)) {
            return Property.Datatype.TYPE_TIME;
        } else if ("Date".equalsIgnoreCase(type)) {
            return Property.Datatype.TYPE_DATE;
        } else {
            LOGGER.warn("Unknown property type '{}', falling back to String", type);
            return Property.Datatype.TYPE_STRING;
        }
    }

    private void checkColumn(org.eclipse.daanse.rolap.element.RolapColumn nameColumn) {
        final RolapHierarchy rolapHierarchy = (RolapHierarchy) hierarchy;
        if (nameColumn.getTable() == null) {
            final org.eclipse.daanse.olap.metadata.relational.RelationalSource table = rolapHierarchy.getUniqueTable();
            if (table == null) {
                throw Util.newError(
                    new StringBuilder("must specify a table for level ").append(getUniqueName())
                    .append(" because hierarchy has more than one table").toString());
            }
            nameColumn.setTable(org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations.alias(table));
        } else {
            if (!rolapHierarchy.tableExists(nameColumn.getTable())) {
                throw Util.newError(
                    new StringBuilder("Table '").append(nameColumn.getTable())
                        .append("' not found").toString());
            }
        }
    }

    public void init(org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector xmlDimension) {
        if (xmlClosure != null) {
            final RolapDimension dimension = ((RolapHierarchy) hierarchy)
                .createClosedPeerDimension(this, xmlClosure);
            closedPeerLevel =
                    (RolapLevel) dimension.getHierarchies().getFirst().getLevels().get(1);
        }
    }

    @Override
	public final boolean isAll() {
        return (flags & FLAG_ALL) != 0;
    }

    @Override
	public boolean areMembersUnique() {
        return (depth == 0) || (depth == 1) && hierarchy.hasAll();
    }

    public String getTableAlias() {
        return SqlExpressionResolver.getTableAlias(keyExp);
    }

    @Override
	public RolapProperty[] getProperties() {
        return properties;
    }

    @Override
	public Property[] getInheritedProperties() {
        return inheritedProperties;
    }

    /** The mapping-declared row count; never changes. */
    private int declaredRowCount;

    /** A measured cardinality (COUNT probe); reset on member flush. */
    private volatile int measuredRowCount = Integer.MIN_VALUE;

    @Override
	public int getApproxRowCount() {
        int measured = measuredRowCount;
        return measured != Integer.MIN_VALUE ? measured : declaredRowCount;
    }

    /** Records a measured cardinality; the declared value stays untouched. */
    @Override
    public void setApproxRowCount(int approxRowCount) {
        this.measuredRowCount = approxRowCount;
    }

    /** Drops the measured cardinality; the next reader sees the declared value. */
    public void resetMeasuredRowCount() {
        this.measuredRowCount = Integer.MIN_VALUE;
    }

    @Override
    public int getCardinality() {
        //TODO
        return getApproxRowCount();
    }

    @Override
    public List<Member> getMembers() {
        //TODO need to set members in level
        return members != null ? members: List.of();
    }

    /**
     * The kind of value the keys of this level hold, said neutrally. The SQL type of the key column is the
     * precise answer and stays available at {@link #getDatatype()}; this one is what every art can say.
     */
    @Override
    public org.eclipse.daanse.olap.api.element.Property.Datatype getKeyType() {
        org.eclipse.daanse.sql.model.type.Datatype sql = getDatatype();
        if (sql == null) {
            return org.eclipse.daanse.olap.api.element.Property.Datatype.TYPE_OTHER;
        }
        return switch (sql) {
        case INTEGER, BIGINT, SMALLINT -> org.eclipse.daanse.olap.api.element.Property.Datatype.TYPE_INTEGER;
        case BOOLEAN -> org.eclipse.daanse.olap.api.element.Property.Datatype.TYPE_BOOLEAN;
        case DATE -> org.eclipse.daanse.olap.api.element.Property.Datatype.TYPE_DATE;
        case TIME -> org.eclipse.daanse.olap.api.element.Property.Datatype.TYPE_TIME;
        case TIMESTAMP -> org.eclipse.daanse.olap.api.element.Property.Datatype.TYPE_TIMESTAMP;
        default -> {
            if (sql.isNumeric()) {
                yield org.eclipse.daanse.olap.api.element.Property.Datatype.TYPE_NUMERIC;
            }
            yield sql.isText() ? org.eclipse.daanse.olap.api.element.Property.Datatype.TYPE_STRING
                    : org.eclipse.daanse.olap.api.element.Property.Datatype.TYPE_OTHER;
        }
        };
    }

    public org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level getLevelMapping() {
        return levelMapping;
    }

    /**
     * Physical datatype of the level's key column as declared in the database mapping
     * (CWM SQLSimpleType), or {@code null} when unknown. May differ from
     * {@link #getDatatype()}, which reflects the level's declared/logical type (e.g. a
     * level declared {@code type="String"} over an {@code INTEGER} key column).
     */
    public Datatype getKeyColumnPhysicalDatatype() {
        return keyColumnDatatype(levelMapping);
    }

    private static final Map<String, BestFitColumnType> VALUES =
        Map.of(
            "int", BestFitColumnType.INT,
            "double", BestFitColumnType.DOUBLE,
            "Object", BestFitColumnType.OBJECT,
            "String", BestFitColumnType.STRING,
            "long", BestFitColumnType.LONG,
            "Numeric", BestFitColumnType.DOUBLE);//TODO. May remove

    private static BestFitColumnType toInternalType(String internalType) {
        BestFitColumnType type = null;
        if(internalType!=null) {

        	type = VALUES.getOrDefault(internalType, null);
        }
        if (type == null && internalType != null) {
            throw Util.newError(
                new StringBuilder("Invalid value '").append(internalType)
                    .append("' for attribute 'internalType' of element 'Level'. ")
                    .append("Valid values are: ")
                    .append(VALUES.keySet()).toString());
        }
        return type;
    }

    public BestFitColumnType getInternalType() {
        return internalType;
    }

    public OlapElement lookupChild(CatalogReader schemaReader, Segment name) {
        return lookupChild(schemaReader, name, MatchType.EXACT);
    }

    @Override
	public OlapElement lookupChild(
            CatalogReader schemaReader, Segment name, MatchType matchType)
    {
        if (name instanceof IdImpl.KeySegment keySegment) {
            List<Comparable> keyValues = new ArrayList<>();
            for (NameSegment nameSegment : keySegment.getKeyParts()) {
                final String keyValue = nameSegment.getName();
                if (RolapUtil.mdxNullLiteral().equalsIgnoreCase(keyValue)) {
                    keyValues.add(Util.sqlNullValue);
                } else {
                    keyValues.add(keyValue);
                }
            }
            final List<SqlExpression> keyExps = getInheritedKeyExps();
            if (keyExps.size() != keyValues.size()) {
                throw Util.newError(
                    new StringBuilder("Wrong number of values in member key; ")
                        .append(keySegment).append(" has ").append(keyValues.size())
                        .append(" values, whereas level's key has ").append(keyExps.size())
                        .append(" columns ")
                        .append(new AbstractList<String>() {
                            @Override
							public String get(int index) {
                                return genericSql(keyExps.get(index));
                            }
                            @Override
							public int size() {
                            return keyExps.size();
                        }})
                        .append(".").toString());
            }
            return getHierarchy().getMemberReader().getMemberByKey(
                this, keyValues);
        }

        if (name instanceof NameSegment nameSegment) {
            RolapProperty[] properties = getProperties();
            if (properties != null) {
                for (RolapProperty property : properties) {
                    if (nameSegment.getName().equals(property.getName())) {
                        return property;
                    }
                }
            }
        }

        List<Member> levelMembers = schemaReader.getLevelMembers(this, true);
        if (!levelMembers.isEmpty()) {
            Member parent = levelMembers.getFirst().getParentMember();
            return
                RolapUtil.findBestMemberMatch(
                    levelMembers,
                    (RolapMember) parent,
                    this,
                    name,
                    matchType);
        }
        return null;
    }

    private List<SqlExpression> getInheritedKeyExps() {
        final List<SqlExpression> list =
            new ArrayList<>();
        for (RolapLevel x = this;; x = (RolapLevel) x.getParentLevel()) {
            final SqlExpression keyExp1 = x.getKeyExp();
            if (keyExp1 != null) {
                list.add(keyExp1);
            }
            if (x.isUnique()) {
                break;
            }
        }
        return list;
    }

    /**
     * Indicates that level is not ragged and not a parent/child level.
     */
    public boolean isSimple() {
        // most ragged hierarchies are not simple -- see isTooRagged.
        if (isTooRagged()) {
            return false;
        }
        if (isParentChild()) {
            return false;
        }
        // does not work for measures
        if (isMeasure()) {
            return false;
        }
        return true;
    }

    /**
     * Determines whether the specified level is too ragged for native
     * evaluation, which is able to handle one special case of a ragged
     * hierarchy: when the level specified in the query is the leaf level of
     * the hierarchy and HideMemberCondition for the level is IfBlankName.
     * This is true even if higher levels of the hierarchy can be hidden
     * because even in that case the only column that needs to be read is the
     * column that holds the leaf. IfParentsName can't be handled even at the
     * leaf level because in the general case we aren't reading the column
     * that holds the parent. Also, IfBlankName can't be handled for non-leaf
     * levels because we would have to read the column for the next level
     * down for members with blank names.
     *
     * @return true if the specified level is too ragged for native
     *         evaluation.
     */
    private boolean isTooRagged() {
        // Is this the special case of raggedness that native evaluation
        // is able to handle?
        if (getDepth() == getHierarchy().getLevels().size() - 1) {
            return switch (getHideMemberCondition()) {
            case NEVER, IF_BLANK_NAME -> false;
            default -> true;
            };
        }
        // Handle the general case in the traditional way.
        return getHierarchy().isRagged();
    }


    /**
     * Returns true when the level is part of a parent/child hierarchy and has
     * an equivalent closed level.
     */
    boolean hasClosedPeer() {
        return closedPeerLevel != null;
    }

    public RolapLevel getClosedPeer() {
        return closedPeerLevel;
    }

    public static RolapLevel lookupLevel(
        List<RolapCubeLevel> levels,
        String levelName)
    {
        for (RolapLevel level : levels) {
            if (level.getName().equals(levelName)) {
                return level;
            }
        }
        return null;
    }

    @Override
    public Optional<OrderByProperty> getOrderByProperty() {
        return resolveOrderBy(levelMapping, getProperties());
    }

    private static Optional<OrderByProperty> resolveOrderBy(
            org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level mappingLevel,
            Property[] properties) {
        // A level need not have a mapping: the "All" level and the measures level are
        // made by the engine rather than read from a schema. Callers reach this through
        // the CSDL emitter, which asks every level whether it has an ordering, so both
        // a dereference and a null return surface far from here.
        if (mappingLevel == null) {
            return Optional.empty();
        }
        var ordinalColumns = mappingLevel.getOrdinalColumns();
        if (ordinalColumns == null || ordinalColumns.isEmpty()) {
            return Optional.empty();
        }
        if (ordinalColumns.size() > 1) {
            LOGGER.warn("Level {}: {} ordinalColumns, only the first one will be considered "
                    + "OrderBy depicted", mappingLevel.getName(), ordinalColumns.size());
        }
        var oc = ordinalColumns.get(0);
        if (oc.getColumn() == null) {
            return Optional.empty();
        }
        for (var mp : mappingLevel.getMemberProperties()) {
            if (mp.getColumn() == oc.getColumn()) {
                for (Property p : properties) {
                    if (p.getName().equals(mp.getName())) {
                        return  Optional.of(new OrderByProperty(p, toDirection(oc.getDirection())));
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static SortDirection toDirection(
            org.eclipse.daanse.rolap.mapping.model.database.relational.SortingDirection d) {
        return d == org.eclipse.daanse.rolap.mapping.model.database.relational.SortingDirection.DESC ? SortDirection.DESC
                                            : SortDirection.ASC;   // ASC/None → ASC
    }

    // the level's binding in the SQL family: a level of a hierarchy outside any cube has no column in
    // a star; RolapCubeLevel answers with its own

    @Override
    public org.eclipse.daanse.rolap.common.star.RolapStar.Column starKeyColumn() {
        return null;
    }

    @Override
    public org.eclipse.daanse.rolap.common.star.RolapStar.Column starKeyColumn(
            org.eclipse.daanse.olap.api.element.Cube baseCube) {
        return null;
    }

    @Override
    public org.eclipse.daanse.sql.model.type.Datatype physicalKeyDatatype() {
        return getKeyColumnPhysicalDatatype();
    }

    @Override
    public org.eclipse.daanse.sql.model.type.Datatype keyDatatype() {
        return getDatatype();
    }

    @Override
    public org.eclipse.daanse.olap.api.element.Level sharedLevel() {
        return this;
    }

    @Override
    public SqlExpression keyExp() {
        return getKeyExp();
    }

    @Override
    public java.util.List<? extends SqlExpression> ordinalExps() {
        return getOrdinalExps();
    }

    @Override
    public java.util.Optional<SqlExpression> parentExp() {
        return java.util.Optional.ofNullable(getParentExp());
    }

    @Override
    public String nullParentValue() {
        return getNullParentValue();
    }

    @Override
    public org.eclipse.daanse.sql.model.type.BestFitColumnType internalType() {
        return getInternalType();
    }

    @Override
    public RolapProperty[] starProperties() {
        return getProperties();
    }

    @Override
    public java.util.Optional<SqlExpression> captionExp() {
        return java.util.Optional.ofNullable(getCaptionExp());
    }

    @Override
    public java.util.Optional<SqlExpression> nameExp() {
        return java.util.Optional.ofNullable(getNameExp());
    }

    @Override
    public boolean constrainRequest(org.eclipse.daanse.olap.api.element.Member member,
            org.eclipse.daanse.olap.api.element.Cube baseCube,
            org.eclipse.daanse.rolap.common.agg.CellRequest request) {
        throw new IllegalStateException("level " + getUniqueName() + " is not a level of a cube");
    }
}
