/*
 * Copyright (c) 2025 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   SmartCity Jena, Stefan Bischof - initial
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


import static org.eclipse.daanse.rolap.common.util.RelationUtil.getAlias;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.CoreFactory;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.TaggedValue;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.aggregator.Aggregator;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.DrillThroughColumn;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.PhysicalCube;
import org.eclipse.daanse.olap.api.element.Property;
import org.eclipse.daanse.olap.api.formatter.CellFormatter;
import org.eclipse.daanse.olap.api.relational.RelationalContext;
import org.eclipse.daanse.olap.common.StandardProperty;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.rolap.common.BadMeasureSourceException;
import org.eclipse.daanse.olap.format.FormatterCreateContext;
import org.eclipse.daanse.olap.format.FormatterFactory;
import org.eclipse.daanse.olap.key.BitKey;
import org.eclipse.daanse.rolap.aggregator.CountAggregator;
import org.eclipse.daanse.rolap.api.element.RolapMember;
import org.eclipse.daanse.rolap.common.member.CacheMemberReader;
import org.eclipse.daanse.rolap.common.member.MeasureMemberSource;
import org.eclipse.daanse.rolap.common.star.RolapSqlExpression;
import org.eclipse.daanse.sql.model.type.Datatype;
import org.eclipse.daanse.rolap.aggregator.extra.ListAggAggregator;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackAttribute;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackColumn;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackMeasure;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackTable;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.database.relational.ExpressionColumn;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.database.writeback.WritebackAttribute;
import org.eclipse.daanse.rolap.mapping.model.database.writeback.WritebackTable;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.Cube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.action.Action;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.action.DrillThroughAction;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.action.DrillThroughAttribute;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.BaseMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.ColumnBaseMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.CountMeasure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SQLExpressionBaseMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.WritebackMeasure;
import org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper;
import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.util.Descriptions;

public class RolapPhysicalCube extends RolapCube implements PhysicalCube {

    private final static String measureOrdinalsNotUnique = "Cube ''{0}'': Ordinal {1} is not unique: ''{2}'' and ''{3}''";
    private static final Logger LOGGER = LoggerFactory.getLogger(RolapPhysicalCube.class);

    /**
     * Creates a RolapCube from a regular cube.
     */
    RolapPhysicalCube(RolapCatalog catalog, Catalog catalogMapping, org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube cubeMapping,
            Context context) {
        super(catalog, catalogMapping, cubeMapping,
                (RelationalSource) cubeMapping.getSource(), context);

        if (!cubeMapping.isCache()) {
            applyCellsOffAlias();
        }

        if (getFact() == null) {
            throw Util.newError(
                    "Must specify fact table of cube '" + getName() + "'");
        }

        if (getLogger().isDebugEnabled()) {
            getLogger().debug("RolapCube<init>: cube={}", this.name);
        }

        // Initialize closure bit key only when we know how many columns are in
        // the star.
        setClosureColumnBitKey(BitKey.Factory.makeBitKey(getStar().getColumnCount()));



        if (getAlias(getFact()) == null) {
            throw Util.newError(new StringBuilder("Must specify alias for fact table of cube '").append(getName())
                    .append("'").toString());
        }

        // since Measure and VirtualCubeMeasure
        // can not be treated as the same, measure creation can not be
        // done in a common constructor.
        List<RolapMember> measureList = initMeasures(cubeMapping);

        init(cubeMapping.getDimensionConnectors());
        init(cubeMapping, measureList);

        setMeasuresHierarchyMemberReader(
                new CacheMemberReader(new MeasureMemberSource(this.getMeasuresHierarchy(), measureList)));

        checkOrdinals(cubeMapping.getName(), measureList);
        loadAggGroup(cubeMapping);
        initActions(cubeMapping);
        initWritebackTables(cubeMapping);
    }

    @Override
    protected void logMessage() {
        if (getLogger().isDebugEnabled()) {
            getLogger().debug("RolapCube<init>: cube={}", this.name);
        }
    }

    private List<RolapMember> initMeasures(org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube cubeMapping) {
        RolapLevel measuresLevel = this.getMeasuresHierarchy().newMeasuresLevel();

        List<? extends BaseMeasure> measureMappings = cubeMapping.getMeasureGroups().stream()
                .map(MeasureGroup::getMeasures).flatMap(Collection::stream).toList();

        List<RolapMember> measureList = new ArrayList<>(measureMappings.size());

        AtomicInteger ai = new AtomicInteger();
        Member defaultMeasure = null;
        for (BaseMeasure measureMapping : measureMappings) {
            RolapBaseCubeMeasure measure = createMeasure(cubeMapping, measuresLevel, ai.getAndIncrement(),
                    measureMapping);
            measureList.add(measure);

            // Is this the default measure?
            if (measureMapping.equals(cubeMapping.getDefaultMeasure())) {
                defaultMeasure = measure;
            }

            if (measure.getAggregator() == CountAggregator.INSTANCE) {
                factCountMeasure = measure;
            }
        }

        // Ensure that cube has an atomic cell count
        // measure even if the schema does not contain one.
        if (factCountMeasure == null) {
            TaggedValue internalUsage =
                    CoreFactory.eINSTANCE.createTaggedValue();
            internalUsage.setTag("Internal Use");
            internalUsage.setValue("For internal use");
            List<TaggedValue> annotations = new ArrayList<>();
            annotations.add(internalUsage);
            final CountMeasure mappingMeasure = MeasureFactory.eINSTANCE.createCountMeasure();
            mappingMeasure.setName("Fact Count");
            mappingMeasure.setVisible(false);
            mappingMeasure.getTaggedValue().addAll(annotations);
            factCountMeasure = createMeasure(cubeMapping, measuresLevel, -1, mappingMeasure);
            measureList.add(factCountMeasure);
        }
        setMeasuresHierarchyMemberReader(
                new CacheMemberReader(new MeasureMemberSource(this.getMeasuresHierarchy(), measureList)));

        this.getMeasuresHierarchy().setDefaultMember(defaultMeasure);

        return measureList;
    }

    private void initWritebackTables(org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube cubeMapping) {
        if (cubeMapping.getWritebackTable() != null) {
        	WritebackTable writebackTable = cubeMapping.getWritebackTable();
            LOGGER.debug("Writeback[init] cube='{}' writebackTable='{}' attributes={} measures={}",
                    this.getName(), writebackTable.getName(),
                    writebackTable.getWritebackAttribute().size(),
                    writebackTable.getWritebackMeasure().size());
            List<RolapWritebackColumn> columns = new ArrayList<>();

            for (WritebackAttribute writebackAttribute : writebackTable.getWritebackAttribute()) {

                Dimension dimension = null;
                for (Dimension currentDimension : this.getDimensions()) {
                    if (currentDimension.getName()
                            .equals(RolapDimension.getDimensionName(writebackAttribute.getDimensionConnector()))) {
                        dimension = currentDimension;
                        break;
                    }
                }
                if (dimension == null) {
                    throw Util.newError(new StringBuilder("Error while creating `WritebackTable`. Dimension '")
                            .append(RolapDimension.getDimensionName(writebackAttribute.getDimensionConnector()))
                            .append("' not found").toString());
                }

                LOGGER.debug("Writeback[init]   attribute dimension='{}' -> column='{}'",
                        dimension.getName(), writebackAttribute.getColumn().getName());
                columns.add(new RolapWritebackAttribute(dimension, writebackAttribute.getColumn()));

            }
            for (WritebackMeasure writebackMeasure : writebackTable.getWritebackMeasure()) {
                Member measure = null;
                Datatype datatype = Datatype.NUMERIC;
                for (Member currentMeasure : this.getMeasures()) {
                    if (currentMeasure instanceof RolapBaseCubeMeasure rbcm
                            && rbcm.getKey().equals(writebackMeasure.getName())) {
                        measure = currentMeasure;
                        // Derive the SQL bind type from the OLAP measure: a TextAggMeasure
                        // resolves to a ListAggAggregator and must be written as VARCHAR.
                        if (rbcm.getAggregator() instanceof ListAggAggregator) {
                            datatype = Datatype.VARCHAR;
                        } else if (rbcm.getDatatype() != null) {
                            datatype = rbcm.getDatatype();
                        }
                        break;
                    }
                }
                if (measure == null) {
                    throw Util.newError(new StringBuilder("Error while creating DrillThrough  action. Measure '")
                            .append(writebackMeasure.getName()).append("' not found").toString());
                }
                LOGGER.debug("Writeback[init]   measure  name='{}' -> column='{}' datatype={} aggregator={}",
                        writebackMeasure.getName(), writebackMeasure.getColumn().getName(), datatype,
                        ((RolapBaseCubeMeasure) measure).getAggregator().getClass().getSimpleName());
                columns.add(new RolapWritebackMeasure(measure, writebackMeasure.getColumn(), datatype));
            }
            RolapWritebackTable rolapWritebackTable = new RolapWritebackTable(writebackTable.getName(),
                    writebackTable.getSchema(), columns);
            this.setWritebackTable(Optional.of(rolapWritebackTable));
            LOGGER.debug("Writeback[init] cube='{}' writebackTable='{}' ready with {} columns",
                    this.getName(), writebackTable.getName(), columns.size());
        } else {
            LOGGER.debug("Writeback[init] cube='{}' has no writeback table configured", this.getName());
        }
    }

    private void initActions(org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube cubeMapping) {
        for (Action mappingAction : cubeMapping.getAction()) {
            if (mappingAction instanceof DrillThroughAction mappingDrillThroughAction) {
                List<DrillThroughColumn> columns = new ArrayList<>();

                for (DrillThroughAttribute mappingDrillThroughAttribute : mappingDrillThroughAction
                        .getDrillThroughAttribute()) {
                    Dimension dimension = null;
                    Hierarchy hierarchy = null;
                    Level level = null;
                    RolapProperty property = null;
                    for (Dimension currntDimension : this.getDimensions()) {
                        if (currntDimension.getName().equals(mappingDrillThroughAttribute.getDimension().getName())) {
                            dimension = currntDimension;
                            break;
                        }
                    }
                    if (dimension == null) {
                        throw Util.newError(new StringBuilder("Error while creating DrillThrough  action. Dimension '")
                                .append(mappingDrillThroughAttribute.getDimension()).append("' not found").toString());
                    } else {
                        if (mappingDrillThroughAttribute.getHierarchy() != null) {
                            for (Hierarchy currentHierarchy : dimension.getHierarchies()) {
                                if (currentHierarchy instanceof RolapCubeHierarchy rolapCubeHierarchy
                                        && rolapCubeHierarchy.getSubName()
                                                .equals(mappingDrillThroughAttribute.getHierarchy().getName())) {
                                    hierarchy = currentHierarchy;
                                    break;
                                }
                            }
                            if (hierarchy == null) {
                                throw Util.newError(
                                        new StringBuilder("Error while creating DrillThrough  action. Hierarchy '")
                                                .append(mappingDrillThroughAttribute.getHierarchy())
                                                .append("' not found").toString());
                            } else {
                                if (mappingDrillThroughAttribute.getLevel() != null
                                        && !mappingDrillThroughAttribute.getLevel().getName().equals("")) {
                                    for (Level currentLevel : hierarchy.getLevels()) {
                                        if (currentLevel.getName()
                                                .equals(mappingDrillThroughAttribute.getLevel().getName())) {
                                            level = currentLevel;
                                            break;
                                        }
                                    }
                                    if (level == null) {
                                        throw Util.newError(
                                                new StringBuilder("Error while creating DrillThrough  action. Level '")
                                                        .append(mappingDrillThroughAttribute.getLevel())
                                                        .append("' not found").toString());
                                    } else {
                                        if (mappingDrillThroughAttribute.getProperty() != null
                                                && !mappingDrillThroughAttribute.getProperty().equals("")) {
                                            for (Property currentProperty : level.getProperties()) {
                                                if (currentProperty instanceof RolapProperty rolapProperty
                                                        && currentProperty.getName()
                                                                .equals(mappingDrillThroughAttribute.getProperty())) {
                                                    property = rolapProperty;
                                                    break;
                                                }
                                            }
                                        }
                                    }
                                }

                            }
                        }
                    }

                    columns.add(new RolapDrillThroughAttribute(dimension, hierarchy, level, property));

                }
                for (BaseMeasure drillThroughMeasure : mappingDrillThroughAction.getDrillThroughMeasure()) {
                    Member measure = null;
                    for (Member currntMeasure : this.getMeasures()) {
                        if (currntMeasure.getName().equals(drillThroughMeasure.getName())) {
                            measure = currntMeasure;
                            break;
                        }
                    }
                    if (measure == null) {
                        throw Util.newError(new StringBuilder("Error while creating DrillThrough  action. Measure '")
                                .append(drillThroughMeasure.getName()).append("' not found").toString());
                    }
                    columns.add(new RolapDrillThroughMeasure(measure));
                }

                RolapDrillThroughAction rolapDrillThroughAction = new RolapDrillThroughAction(
                        mappingDrillThroughAction.getName(), mappingDrillThroughAction.getName(),
                        Descriptions.localizedBody(mappingDrillThroughAction, CwmHelper.TYPE_DOCUMENTATION, null).orElse(null), mappingDrillThroughAction.isDefault(), columns);
                this.actionList.add(rolapDrillThroughAction);
            }
        }
    }

    /**
     * Creates a measure.
     *
     * @param cubeMapping    XML cube
     * @param measuresLevel  Member that all measures belong to
     * @param ordinal        Ordinal of measure
     * @param measureMapping XML measure
     * @return Measure
     */
    private RolapBaseCubeMeasure createMeasure(Cube cubeMapping, RolapLevel measuresLevel, int ordinal,
            final BaseMeasure measureMapping) {
    	Column columnMapping;
        RolapSqlExpression measureExp = null;
        if (measureMapping instanceof ColumnBaseMeasure cmm) {
            columnMapping = cmm.getColumn();
            if (columnMapping instanceof ExpressionColumn scm) {
                measureExp = new RolapSqlExpression(scm);
            } else if (columnMapping instanceof Column pc) {
                measureExp = new RolapColumn(getAlias(getFact()), pc.getName());
            } else if (measureMapping instanceof CountMeasure) {
                // it's ok if count has no expression; it means 'count(*)'
                measureExp = null;
            } else {
                throw new BadMeasureSourceException(cubeMapping.getName(), measureMapping.getName());
            }
        }
        if (measureMapping instanceof SQLExpressionBaseMeasure cmm) {
            if (cmm.getColumn() != null) {
                measureExp = new RolapSqlExpression(cmm.getColumn());
            } else {
                throw new BadMeasureSourceException(cubeMapping.getName(), measureMapping.getName());
            }
        }
        // Validate aggregator name. Substitute deprecated "distinct count"
        // with modern "distinct-count".
        Aggregator aggregator = RelationalContext
                .of(this.getContext()).getAggregationFactory().getAggregator(measureMapping);
        final RolapBaseCubeMeasure measure = new RolapBaseCubeMeasure(this, null, measuresLevel,
                measureMapping.getName(), measureMapping.getName(), Descriptions.localizedBody(measureMapping, CwmHelper.TYPE_DOCUMENTATION, null).orElse(null),
                measureMapping.getFormatString(), measureExp, aggregator, measureMapping.getDataType(),
                RolapMetaData.createMetaData(measureMapping));
        if (measureMapping.getMeasureGroup() != null) {
            measure.setMeasureGroup(measureMapping.getMeasureGroup().getName());
        }

        FormatterCreateContext formatterContext = new FormatterCreateContext.Builder(measure.getUniqueName())
                .formatterDef(measureMapping.getCellFormatter() != null ? measureMapping.getCellFormatter().getRef() : null ).formatterAttr(measureMapping.getFormatter()).build();
        CellFormatter cellFormatter = FormatterFactory.instance().createCellFormatter(formatterContext);
        if (cellFormatter != null) {
            measure.setFormatter(cellFormatter);
        }

        // Set member's caption, if present.
        if (!Util.isEmpty(measureMapping.getName())) {
            // there is a special caption string
            measure.setProperty(StandardProperty.CAPTION.getName(), measureMapping.getName());
        }

        // Set member's visibility, default true.
        Boolean visible = measureMapping.isVisible();
        measure.setProperty(StandardProperty.VISIBLE.getName(), visible);

        measure.setProperty(StandardProperty.DISPLAY_FOLDER.getName(), measureMapping.getDisplayFolder());

        measure.setProperty(StandardProperty.BACK_COLOR.getName(), measureMapping.getBackColor());

        List<String> propNames = new ArrayList<>();
        List<String> propExprs = new ArrayList<>();
        validateMemberProps(measureMapping.getCalculatedMemberProperties(), propNames, propExprs,
                measureMapping.getName());
        for (int j = 0; j < propNames.size(); j++) {
            String propName = propNames.get(j);
            final Object propExpr = propExprs.get(j);
            measure.setProperty(propName, propExpr);
            if (propName.equals(StandardProperty.MEMBER_ORDINAL.getName()) && propExpr instanceof String expr
                    && expr.startsWith("\"") && expr.endsWith("\"")) {
                try {
                    ordinal = Integer.parseInt(expr.substring(1, expr.length() - 1));
                } catch (NumberFormatException e) {
                    LOGGER.debug("Failed to parse member ordinal: {}", expr, e);
                }
            }
        }
        measure.setOrdinal(ordinal);
        return measure;
    }

    /**
     * Post-initialization, doing things which cannot be done in the constructor.
     */
    private void init(Cube mappingCube, final List<RolapMember> memberList) {
        // Load calculated members and named sets.
        // (We cannot do this in the constructor, because
        // cannot parse the generated query, because the schema has not been
        // set in the cube at this point.)
        createCalcMembersAndNamedSets(mappingCube.getCalculatedMembers(), mappingCube.getNamedSets(), memberList,
                this, true);
    }

    /**
     * Checks that the ordinals of measures (including calculated measures) are
     * unique.
     *
     * @param cubeName name of the cube (required for error messages)
     * @param measures measure list
     */
    protected void checkOrdinals(String cubeName, List<RolapMember> measures) {
        Map<Integer, String> ordinals = new HashMap<>();
        for (RolapMember measure : measures) {
            Integer ordinal = measure.getOrdinal();
            if (!ordinals.containsKey(ordinal)) {
                ordinals.put(ordinal, measure.getUniqueName());
            } else {
                LOGGER.warn(MessageFormat.format(measureOrdinalsNotUnique, cubeName,
                        ordinal.toString(), ordinals.get(ordinal), measure.getUniqueName()));
            }
        }
    }
}
