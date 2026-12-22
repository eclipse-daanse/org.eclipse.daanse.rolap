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
package org.eclipse.daanse.rolap.common.catalog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.eclipse.daanse.olap.api.aggregator.Aggregator;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.Property;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.api.formatter.MemberPropertyFormatter;
import org.eclipse.daanse.olap.common.StandardProperty;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.olap.api.sql.SortingDirection;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.metadata.model.DimensionUsageDef;
import org.eclipse.daanse.olap.metadata.model.FormatterSpec;
import org.eclipse.daanse.olap.metadata.model.HierarchyDef;
import org.eclipse.daanse.olap.metadata.model.LevelDef;
import org.eclipse.daanse.olap.metadata.model.MeasureDef;
import org.eclipse.daanse.olap.metadata.model.MeasureGroupDef;
import org.eclipse.daanse.olap.metadata.model.MeasureUsageDef;
import org.eclipse.daanse.olap.metadata.model.MemberPropertyDef;
import org.eclipse.daanse.olap.metadata.model.ParentChildHierarchyDef;
import org.eclipse.daanse.olap.metadata.model.PhysicalCubeDef;
import org.eclipse.daanse.olap.metadata.model.VirtualCubeDef;
import org.eclipse.daanse.olap.metadata.relational.ColumnDef;
import org.eclipse.daanse.olap.metadata.relational.CubeFacts;
import org.eclipse.daanse.olap.metadata.relational.HierarchyRows;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.OrderedColumnDef;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.SqlExpressionColumnDef;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.metadata.relational.WritebackTableDef;
import org.eclipse.daanse.olap.runtime.RuntimeCatalog;
import org.eclipse.daanse.olap.runtime.RuntimeCube;
import org.eclipse.daanse.olap.runtime.RuntimeHierarchy;
import org.eclipse.daanse.olap.runtime.RuntimeLevel;
import org.eclipse.daanse.olap.runtime.RuntimeMeasure;
import org.eclipse.daanse.olap.runtime.RuntimeMeasureGroup;
import org.eclipse.daanse.rolap.aggregator.CountAggregator;
import org.eclipse.daanse.rolap.aggregator.DistinctCountAggregator;
import org.eclipse.daanse.rolap.aggregator.extra.ListAggAggregator;
import org.eclipse.daanse.rolap.common.BadMeasureSourceException;
import org.eclipse.daanse.rolap.common.aggmatcher.ExplicitRules;
import org.eclipse.daanse.rolap.common.binding.SqlCubeBinding;
import org.eclipse.daanse.rolap.common.binding.SqlFactTableGroupBinding;
import org.eclipse.daanse.rolap.common.binding.SqlHierarchyBinding;
import org.eclipse.daanse.rolap.common.binding.SqlLevelBinding;
import org.eclipse.daanse.rolap.common.binding.SqlMeasureBinding;
import org.eclipse.daanse.rolap.common.binding.SqlMeasureGroupBinding;
import org.eclipse.daanse.rolap.common.binding.SqlTypes;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations;
import org.eclipse.daanse.rolap.common.binding.SqlUsageBinding;
import org.eclipse.daanse.rolap.common.star.RolapSqlExpression;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackAttribute;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackColumn;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackMeasure;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackTable;
import org.eclipse.daanse.rolap.element.RolapColumn;
import org.eclipse.daanse.rolap.element.RolapProperty;
import org.eclipse.daanse.sql.model.type.Datatype;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Builds the stars of a catalog the common binder bound: what {@code RolapCube}, {@code RolapCubeHierarchy},
 * {@code RolapCubeLevel} and {@code RolapPhysicalCube} do while the ROLAP tree is built, done once over the
 * bound tree from the relational half of the description. Every element gets its {@code Star*Binding} in
 * {@code family()}; the columns are made in the order the ROLAP tree makes them, so the bit positions of a
 * star are the same whichever tree built it, and so are the segments cached under them.
 */
final class StarBinder {

    private static final Logger LOGGER = LoggerFactory.getLogger(StarBinder.class);

    private final SqlCatalogBinding family;
    private final RuntimeCatalog catalog;
    // the first level bound for a level of the description: what the ROLAP tree knows as the shared level, the
    // identity the member source caches rows by
    private final Map<LevelDef, Level> sharedLevels = new IdentityHashMap<>();
    private final Map<Cube, Supplier<CatalogReader>> rootReaders =
            new IdentityHashMap<>();
    // one expression object per SQL expression of a level of the description, whichever cube reads it: a star reuses
    // a column by the identity of its expression (RolapStar.Table.lookupColumnByExpression), and the ROLAP tree holds
    // one RolapSqlExpression per expression of a shared level
    private final Map<LevelDef, Map<Object, RolapSqlExpression>> expressions = new IdentityHashMap<>();
    private LevelDef expressionsOf;

    StarBinder(SqlCatalogBinding family, RuntimeCatalog catalog) {
        this.family = family;
        this.catalog = catalog;
    }

    void bind() {
        List<RuntimeCube> virtual = new ArrayList<>();
        for (Cube cube : catalog.getCubes()) {
            RuntimeCube provider = (RuntimeCube) cube;
            if (provider.binding() instanceof PhysicalCubeDef def) {
                bindPhysical(provider, def);
            } else {
                virtual.add(provider);
            }
        }
        for (RuntimeCube cube : virtual) {
            bindVirtual(cube, cube.binding());
        }
        // the groups last: a group a fold made reads the star of its base cube, bound above
        for (Cube cube : catalog.getCubes()) {
            for (RuntimeMeasureGroup group : ((RuntimeCube) cube).getMeasureGroups()) {
                if (group.family() == null) {
                    group.family(new SqlMeasureGroupBinding(group,
                            group.originCube()));
                }
            }
        }
        warnOfHierarchiesOverDifferentRows();
    }

    /**
     * Two hierarchies of one dimension over different sources share no rows: auto-exists narrows nothing between
     * them, and EXISTING keeps everything (SqlCatalogReader.rowsOf). Analysis Services has one row set per dimension
     * and knows no such dimension; Mondrian allowed a table per hierarchy. The catalog binds, and the binding says
     * so once.
     */
    private void warnOfHierarchiesOverDifferentRows() {
        for (Cube cube : catalog.getCubes()) {
            for (Dimension dimension : cube.getDimensions()) {
                List<Hierarchy> bound = new ArrayList<>();
                for (Hierarchy hierarchy : dimension.getHierarchies()) {
                    if (Star.isCubeHierarchy(hierarchy) && Star.of(hierarchy).relation() != null) {
                        bound.add(hierarchy);
                    }
                }
                for (int i = 1; i < bound.size(); i++) {
                    if (!DescribedRelations.sameRows(Star.of(bound.get(0)).relation(), Star.of(bound.get(i)).relation())) {
                        LOGGER.warn("In cube '{}' the hierarchies {} and {} of one dimension read different sources:"
                                + " they share no rows, so neither narrows the other (auto-exists) and EXISTING keeps"
                                + " every member", cube.getName(), bound.get(0).getUniqueName(),
                                bound.get(i).getUniqueName());
                    }
                }
            }
        }
    }

    // ---- a cube with facts of its own ---------------------------------------------------------------------

    private void bindPhysical(RuntimeCube cube, PhysicalCubeDef def) {
        if (def.facts().isEmpty() && !def.measureGroups().isEmpty()
                && def.measureGroups().stream().allMatch(group -> group.facts() != null)) {
            // a cube over fact tables its groups name, none of its own
            bindOverGroupTables(cube, def);
        } else {
            bindPhysical(cube, def, null);
        }
        bindGroupTables(cube, def);
    }

    /**
     * Binds a physical cube over another fact source -- the writeback view of a write in effect -- and
     * answers what puts the bindings it had back: ROLAP's cube re-registers its dimensions and measures over its
     * rewritten fact the same way (RolapCube.modifyFact, register). The new star comes from the registry, keyed by
     * the view, so its cells never mix with those of the plain fact.
     */
    Runnable rebindOver(RuntimeCube cube, RelationalSource fact) {
        List<Runnable> back = new ArrayList<>();
        Object cubeFamily = cube.family();
        back.add(() -> cube.family(cubeFamily));
        for (Dimension dimension : cube.getDimensions()) {
            for (Hierarchy hierarchy : dimension.getHierarchies()) {
                if (hierarchy instanceof RuntimeHierarchy provider) {
                    Object hierarchyFamily = provider.family();
                    back.add(() -> provider.family(hierarchyFamily));
                    List<Level> levels = new ArrayList<>(Star.modelLevels(hierarchy));
                    if (!hierarchy.hasAll()) {
                        levels.add(hierarchy.getAllMember().getLevel());
                    }
                    for (Level level : levels) {
                        if (level instanceof RuntimeLevel providerLevel) {
                            Object levelFamily = providerLevel.family();
                            back.add(() -> providerLevel.family(levelFamily));
                        }
                    }
                }
            }
        }
        for (Member member : cube.getMeasures()) {
            if (member instanceof RuntimeMeasure measure) {
                Object measureFamily = measure.family();
                back.add(() -> measure.family(measureFamily));
            }
        }
        bindPhysical(cube, cube.binding(), fact);
        return () -> back.forEach(Runnable::run);
    }

    private void bindPhysical(RuntimeCube cube, PhysicalCubeDef def, RelationalSource factOverride) {
        CubeFacts facts = def.facts().orElseThrow(() -> new IllegalStateException(
                // in Mondrian's words (RolapCube: Must specify fact table of cube '..'); the SQL family reads cells
                // from a fact table
                "Must specify fact table of cube '" + cube.getName() + "'"));
        RelationalSource fact = factOverride != null ? factOverride : facts.source();
        // the writeback view keeps the fact's alias, and so its key in the registry: a star of its own, as ROLAP's cube
        // makes one for its rewritten fact (RolapCube.getStar)
        RolapStar star = factOverride != null ? family.starRegistry().makeRolapStar(fact)
                : family.starRegistry().getOrCreateStar(fact);
        SqlCubeBinding binding = new SqlCubeBinding(cube, star, rootReader(cube));
        binding.writeback(family.writebackSupport());
        cube.family(binding);
        // the hierarchies, in the order RolapCube makes its RolapCubeHierarchy objects: the aliases a star gives
        // the join path of a hierarchy depend on which hierarchy met a table first
        for (DimensionUsageDef usage : def.dimensions()) {
            Dimension dimension = dimension(cube, usage.name());
            for (Hierarchy hierarchy : dimension.getHierarchies()) {
                bindHierarchy(cube, binding, star, fact, usage, (RuntimeHierarchy) hierarchy);
            }
            usages(cube, binding, fact, usage, dimension);
        }
        // the closures of parent-child levels: ROLAP registers them while it initializes its levels, before it
        // registers the dimensions (RolapCubeLevel.init), so their columns take the first bits
        for (DimensionUsageDef usage : def.dimensions()) {
            Dimension dimension = dimension(cube, usage.name());
            for (Hierarchy hierarchy : dimension.getHierarchies()) {
                bindClosure(cube, binding, star, fact, usage, (RuntimeHierarchy) hierarchy);
            }
        }
        // RolapCube.register: every dimension's columns, then the measures
        for (DimensionUsageDef usage : def.dimensions()) {
            Dimension dimension = dimension(cube, usage.name());
            for (Hierarchy hierarchy : dimension.getHierarchies()) {
                registerHierarchy(cube, binding, star, hierarchy);
            }
        }
        RolapStar.Table factTable = star.getFactTable();
        for (Member member : cube.getMeasures()) {
            if (member instanceof RuntimeMeasure measure && measure.binding() instanceof MeasureDef measureDef
                    && !readsATableOfItsGroup(measure)) {
                bindMeasure(cube, binding, factTable, fact, measure, measureDef);
            }
        }
        if (binding.factCount() == null) {
            // the atomic cell count the cube has even when the catalog declares none (RolapPhysicalCube: a hidden
            // measure "Fact Count"); the tree the binder builds shows it only where the description says so
            binding.factCount(factTable.makeMeasure("Fact Count", cube.getName(), CountAggregator.INSTANCE, null,
                    Datatype.INTEGER));
        }
        binding.aggregationRules(() -> Optional.of(ExplicitRules.Group.make(cube, facts)));
        facts.writebackTable().ifPresent(table -> binding.writebackTable(Optional.of(writebackTable(cube, table))));
    }

    /**
     * The table a cube writes committed values into (RolapPhysicalCube.initWritebackTables): an attribute per
     * dimension usage, a measure per stored measure, the type a measure is bound with taken from its star measure
     * (a text aggregate writes text).
     */
    private static RolapWritebackTable writebackTable(RuntimeCube cube,
            WritebackTableDef table) {
        List<RolapWritebackColumn> columns = new ArrayList<>();
        for (var attribute : table.attributes()) {
            Dimension dimension = cube.getDimensions().stream().filter(d -> d.getName().equals(attribute.usage()))
                    .findFirst().orElseThrow(() -> Util.newError("Error while creating `WritebackTable`. Dimension '"
                            + attribute.usage() + "' not found"));
            columns.add(new RolapWritebackAttribute(dimension,
                    attribute.column()));
        }
        for (var writebackMeasure : table.measures()) {
            Member measure = cube.getMeasures().stream()
                    .filter(m -> Star.isStored(m) && m.getName().equals(writebackMeasure.measure())).findFirst()
                    .orElseThrow(() -> Util.newError("Error while creating DrillThrough  action. Measure '"
                            + writebackMeasure.measure() + "' not found"));
            var starMeasure = Star.of(measure).starMeasure();
            Datatype datatype = Star.of(measure).aggregator() instanceof ListAggAggregator ? Datatype.VARCHAR
                    : starMeasure != null && starMeasure.getDatatype() != null ? starMeasure.getDatatype()
                            : Datatype.NUMERIC;
            columns.add(new RolapWritebackMeasure(measure,
                    writebackMeasure.column(), datatype));
        }
        return new RolapWritebackTable(table.name(), table.schema(),
                columns);
    }

    private void bindHierarchy(RuntimeCube cube, SqlCubeBinding binding, RolapStar star, RelationalSource fact,
            DimensionUsageDef usage, RuntimeHierarchy hierarchy) {
        HierarchyDef def = hierarchy.binding();
        HierarchyRows rows = def.rows().orElse(null);
        RelationalSource shared = rows != null && rows.source() != null ? rows.source() : fact;
        boolean usingCubeFact = DescribedRelations.equalsQuery(fact, shared);
        RelationalSource current = shared;
        Map<String, String> aliases = new HashMap<>();
        if (!usingCubeFact) {
            // re-alias the shared relation for this cube's join path (RolapCubeHierarchy): the usage over the shared
            // aliases says which column the facts join and which table carries it
            UsageJoin join = usage.join();
            SqlUsageBinding sharedUsage = SqlUsageBinding.of(cube.getName(), fact, usage.name(),
                    usage.dimension().name(), hierarchy, shared, join, rows, level -> sharedKeyExp(level, shared),
                    UnaryOperator.identity());
            if (!(sharedUsage.joinExp() instanceof RolapColumn joinColumn)) {
                throw new IllegalStateException("The usage of " + hierarchy.getUniqueName() + " in cube "
                        + cube.getName() + " joins by an expression; a column is needed to alias it");
            }
            current = star.getUniqueRelation(shared, join.foreignKey().name(), joinColumn.getName(),
                    DescribedRelations.alias(sharedUsage.joinTable()));
            extractNewAliases(shared, current, aliases);
        }
        SqlHierarchyBinding hierarchyBinding = new SqlHierarchyBinding(cube, hierarchy, current, usingCubeFact,
                aliases, uniqueKeyLevelName(def));
        hierarchy.family(hierarchyBinding);
        for (Level level : Star.modelLevels(hierarchy)) {
            bindLevel((RuntimeLevel) level, def, shared, hierarchyBinding);
        }
        bindHiddenAll(hierarchy, def, shared, hierarchyBinding);
    }

    /**
     * The level of the hidden All member a hierarchy without one keeps (RuntimeHierarchy.getAllMember) is in
     * no list of levels, so the loops above do not reach it; it is bound as the shown All level is, to no columns:
     * whatever stands at it constrains nothing, as ROLAP's hidden All member constrains nothing.
     */
    private void bindHiddenAll(RuntimeHierarchy hierarchy, HierarchyDef def, RelationalSource shared,
            SqlHierarchyBinding hierarchyBinding) {
        if (!hierarchy.hasAll()) {
            bindLevel((RuntimeLevel) hierarchy.getAllMember().getLevel(), def, shared, hierarchyBinding);
        }
    }

    /**
     * The closure of a parent-child level on the star (RolapHierarchy.createClosedPeerDimension, RolapCubeLevel.init):
     * the closure table joined to the hierarchy's relation by the closure's parent column and the hierarchy's key by
     * its child column, re-aliased for the cube's join path, joined to the facts by the closure's child column; its
     * levels "Closure" (ancestor key) and "Item" (descendant key) make two columns, and the ancestor column's bit
     * goes into the cube's closure bits. There is no element of the tree for it: the closure is the star's.
     */
    private void bindClosure(RuntimeCube cube, SqlCubeBinding binding, RolapStar star, RelationalSource fact,
            DimensionUsageDef usage, RuntimeHierarchy hierarchy) {
        if (!(hierarchy.binding() instanceof ParentChildHierarchyDef parentChild)
                || parentChild.columns().isEmpty() || parentChild.columns().get().closureTable().isEmpty()) {
            return;
        }
        var closure = parentChild.columns().get().closureTable().get();
        RelationalSource shared = parentChild.rows().map(HierarchyRows::source).orElse(fact);
        RelationalSource peer = new RelationalSource.Join(
                new RelationalSource.Element(null, closure.parent(), closure.table()),
                new RelationalSource.Element(null, closure.child(), shared));
        UsageJoin join = usage.join();
        if (join == null || join.foreignKey() == null) {
            throw new IllegalStateException("The closure of " + hierarchy.getUniqueName() + " in cube "
                    + cube.getName() + " needs the usage's foreign key");
        }
        // the closure's join table is the closure table, its key the child column (HierarchyUsage: last level)
        String closureTable = closure.table().table().name();
        RelationalSource current = star.getUniqueRelation(peer, join.foreignKey().name(), closure.child().name(),
                closure.table().sqlAlias());
        Map<String, String> aliases = new HashMap<>();
        extractNewAliases(peer, current, aliases);
        String alias = current instanceof RelationalSource.Table table ? table.sqlAlias()
                : aliases.get(closureTable);
        Level pcLevel = Star.modelLevels(hierarchy).stream().filter(Level::isParentChild).findFirst().orElseThrow();
        SqlLevelBinding pcBinding = (SqlLevelBinding) Star.of(pcLevel);
        String uniqueName = "[" + usage.name() + "$Closure]";
        RolapColumn ancestorExp = new RolapColumn(alias, closure.parent().name());
        RolapColumn descendantExp = new RolapColumn(alias, closure.child().name());
        RolapStar.Table table = star.getFactTable();
        if (!DescribedRelations.equalsQuery(current, table.getDescribedRelation())) {
            RolapStar.Condition condition = new RolapStar.Condition(
                    new RolapColumn(table.getAlias(), join.foreignKey().name()), descendantExp);
            table = table.addJoin(cube, current, condition);
        }
        RolapStar.Table closureStarTable = table.findAncestor(alias);
        if (closureStarTable == null) {
            closureStarTable = table;
        }
        RolapStar.Column ancestor = closureStarTable.makeColumns(new RolapStar.Table.LevelShape("Closure",
                uniqueName + ".[Closure]", ancestorExp, null, pcBinding.keyDatatype(), null, null, Integer.MIN_VALUE,
                RolapProperty.emptyArray), null, join.usagePrefix());
        closureStarTable.makeColumns(new RolapStar.Table.LevelShape("Item", uniqueName + ".[Item]", descendantExp,
                null, pcBinding.keyDatatype(), null, pcBinding.internalType(), Integer.MIN_VALUE,
                RolapProperty.emptyArray), ancestor, join.usagePrefix());
        pcBinding.closureColumn(ancestor);
        binding.closureColumn(ancestor.getBitPosition());
    }

    /** The level's expressions over the shared relation's aliases (RolapLevel), before the cube re-aliases them. */
    private SqlExpression sharedKeyExp(Level level, RelationalSource shared) {
        LevelDef def = ((RuntimeLevel) level).binding();
        if (def == null || def.columns().isEmpty()) {
            return null;
        }
        LevelColumns columns = def.columns().get();
        expressionsOf = def;
        return expression(columns.firstKey(), shared, columns.sourceAlias(), null, SortingDirection.ASC);
    }

    private void bindLevel(RuntimeLevel level, HierarchyDef hierarchyDef, RelationalSource shared,
            SqlHierarchyBinding hierarchy) {
        LevelDef def = level.binding();
        expressionsOf = def;
        Level sharedLevel = def == null ? level : sharedLevels.computeIfAbsent(def, k -> level);
        if (def == null || def.columns().isEmpty()) {
            // the all level, or a level the description binds to no columns
            level.family(new SqlLevelBinding(level, sharedLevel, null, null, null, List.of(), null, null,
                    null, null, null, Integer.MIN_VALUE, RolapProperty.emptyArray, def != null
                            && def.uniqueMembers()));
            return;
        }
        LevelColumns columns = def.columns().get();
        String levelAlias = columns.sourceAlias();
        SqlExpression keyExp = expression(columns.firstKey(), shared, levelAlias, hierarchy, SortingDirection.ASC);
        // a name column that is the key column names nothing of its own (LevelUtil.getNameExp): with one the star
        // made a second column and drill-through showed the key twice, as "<Level> (Key)" (DrillThroughTest
        // testBug1438285 under the bound tree)
        SqlExpression nameExp = columns.name() == columns.firstKey() ? null
                : expression(columns.name(), shared, aliasOf(columns.firstKey(), shared, levelAlias), hierarchy,
                        SortingDirection.ASC);
        SqlExpression captionExp = expression(columns.caption(), shared, aliasOf(columns.firstKey(), shared, levelAlias),
                hierarchy, SortingDirection.ASC);
        List<SqlExpression> ordinalExps = new ArrayList<>();
        for (OrderedColumnDef ordered : columns.ordinals()) {
            ordinalExps.add(expression(ordered.column(), shared, aliasOf(columns.firstKey(), shared, levelAlias),
                    hierarchy, SortingDirection.valueOf(ordered.direction().name())));
        }
        SqlExpression parentExp = null;
        String nullParentValue = null;
        if (hierarchyDef instanceof ParentChildHierarchyDef parentChild && parentChild.columns().isPresent()) {
            parentExp = expression(parentChild.columns().get().parent(), shared, null, hierarchy,
                    SortingDirection.ASC);
            nullParentValue = parentChild.columns().get().nullParentValue();
            if (parentChild.columns().get().closureTable().isPresent()) {
                LOGGER.debug("the closure of {} is not registered on the star yet", level.getUniqueName());
            }
        }
        List<RolapProperty> properties = new ArrayList<>();
        if (nameExp != null) {
            properties.add(new RolapProperty(StandardProperty.NAME.getName(), Property.Datatype.TYPE_STRING,
                    nameExp, null, null, null, true, StandardProperty.NAME.getDescription(), null));
        }
        for (MemberPropertyDef property : def.properties()) {
            // the property's column under the level's alias (LevelUtil.getPropertyExp), as the ROLAP tree reads it
            SqlExpression exp = expression(property.column(), shared, aliasOf(columns.firstKey(), shared, levelAlias),
                    hierarchy, SortingDirection.ASC);
            properties.add(new RolapProperty(property.name(), SqlTypes.propertyType(property.kind()), exp,
                    propertyFormatter(property), property.name(), property.dependsOnLevelValue(), false,
                    property.info().description() == null ? null : property.info().description().text(), null));
        }
        level.family(new SqlLevelBinding(level, sharedLevel, keyExp, nameExp, captionExp, ordinalExps, parentExp,
                nullParentValue, SqlTypes.keyDatatype(def.keyKind(), columns.firstKey()), SqlTypes.physical(columns.firstKey()),
                null, def.approxRowCount() == null ? Integer.MIN_VALUE : def.approxRowCount(),
                properties.toArray(RolapProperty[]::new), def.uniqueMembers()));
    }

    private static MemberPropertyFormatter propertyFormatter(
            MemberPropertyDef def) {
        if (def.formatter() instanceof FormatterSpec.ByInstance byInstance) {
            return (member, property, value) -> byInstance.formatter().apply(value);
        }
        // a formatter by name: the ROLAP tree makes it through FormatterFactory
        return null;
    }

    /**
     * The usages this cube's hierarchies join the star by (RolapCube.createUsages): one per hierarchy, or, where
     * the usage names a level, one per hierarchy that has it.
     */
    private void usages(RuntimeCube cube, SqlCubeBinding binding, RelationalSource fact, DimensionUsageDef usage,
            Dimension dimension) {
        List<? extends Hierarchy> hierarchies = dimension.getHierarchies();
        UsageJoin join = usage.join();
        if (hierarchies.size() == 1) {
            binding.addUsage(usage(cube, fact, usage, hierarchies.getFirst()));
        } else if (join != null && join.level() != null) {
            int count = 0;
            for (Hierarchy hierarchy : hierarchies) {
                if (Util.lookupHierarchyLevel(hierarchy, join.level()) != null) {
                    binding.addUsage(usage(cube, fact, usage, hierarchy));
                    count++;
                }
            }
            if (count == 0) {
                binding.addUsage(usage(cube, fact, usage, hierarchies.getFirst()));
            }
        } else {
            for (Hierarchy hierarchy : hierarchies) {
                binding.addUsage(usage(cube, fact, usage, hierarchy));
            }
        }
    }

    private SqlUsageBinding usage(RuntimeCube cube, RelationalSource fact, DimensionUsageDef usage,
            Hierarchy hierarchy) {
        SqlHierarchyBinding binding = (SqlHierarchyBinding) Star.of(hierarchy);
        HierarchyDef def = ((RuntimeHierarchy) hierarchy).binding();
        return SqlUsageBinding.of(cube.getName(), fact, usage.name(), usage.dimension().name(), hierarchy,
                binding.relation(), usage.join(), def.rows().orElse(null), level -> Star.of(level).keyExp(),
                binding::sharedAliasFor);
    }

    /** RolapCube.registerDimension for one hierarchy of the cube. */
    private void registerHierarchy(RuntimeCube cube, SqlCubeBinding binding, RolapStar star, Hierarchy hierarchy) {
        SqlHierarchyBinding hierarchyBinding = (SqlHierarchyBinding) Star.of(hierarchy);
        RelationalSource relation = hierarchyBinding.relation();
        if (relation == null) {
            return;
        }
        SqlUsageBinding[] usages = binding.usages(hierarchy);
        if (usages.length == 0) {
            LOGGER.debug("StarBinder: no usage for cube {}, hierarchy {}", cube.getName(), hierarchy.getName());
            return;
        }
        HierarchyRows rows = ((RuntimeHierarchy) hierarchy).<HierarchyDef>binding().rows().orElse(null);
        for (SqlUsageBinding usage : usages) {
            RolapStar.Table table = star.getFactTable();
            String levelName = usage.levelName();
            RelationalSource joined = relation;
            if (levelName != null && joined instanceof RelationalSource.Join) {
                // the usage joins at a level above the lowest: cut the tables below it (no reorder, as the port)
                Level level = Util.lookupHierarchyLevel(hierarchy, levelName);
                if (level == null) {
                    throw Util.newInternal("For cube \"" + cube.getName() + "\" and SqlUsageBinding [" + usage
                            + "], there is no level with given level name \"" + levelName + "\"");
                }
                Level child = level.getChildLevel();
                if (child != null) {
                    String tableName = ((SqlLevelBinding) Star.of(child)).tableName();
                    if (tableName != null) {
                        joined = snip(joined, tableName);
                    }
                }
            }
            if (joined != null && !DescribedRelations.equalsQuery(joined, table.getDescribedRelation())) {
                if (usage.foreignKey() == null) {
                    throw new OlapRuntimeException("In usage of hierarchy '"
                            + hierarchy.getName() + "' in cube '" + cube.getName()
                            + "', you must specify a foreign key, because the hierarchy table is different from the fact table");
                }
                RolapColumn column = new RolapColumn(table.getAlias(), usage.foreignKey().name());
                RolapStar.Condition joinCondition = new RolapStar.Condition(column, usage.joinExp());
                // the primary key's table on the right of a two-table join is swapped to the left, so the fact
                // joins that table (RolapCube.registerDimension)
                if (rows != null && rows.primaryKey() instanceof PhysicalColumnDef pk && pk.table() != null
                        && joined instanceof RelationalSource.Join join
                        && join.right().source() instanceof RelationalSource.Table right
                        && right.sqlAlias() != null && right.sqlAlias().equals(pk.table().name())) {
                    joined = new RelationalSource.Join(
                            new RelationalSource.Element(DescribedRelations.rightAlias(join), join.right().key(),
                                    join.right().source()),
                            new RelationalSource.Element(DescribedRelations.leftAlias(join), join.left().key(),
                                    join.left().source()));
                }
                table = table.addJoin(cube, joined, joinCondition);
                if (levelName != null && joined instanceof RelationalSource.Table) {
                    List<String> columns = distinctJoinColumns(hierarchy, levelName, table.getAlias());
                    if (columns != null) {
                        table.readAsDistinct(columns);
                    }
                }
            }
            RolapStar.Column parentColumn = null;
            for (Level level : Star.modelLevels(hierarchy)) {
                SqlLevelBinding levelBinding = (SqlLevelBinding) Star.of(level);
                if (levelBinding.keyExp() != null) {
                    parentColumn = makeColumns(cube, table, levelBinding, parentColumn, usage.usagePrefix());
                }
                if (levelName != null && levelName.equals(level.getName())) {
                    break;
                }
            }
        }
    }

    /**
     * The columns of the levels from the top down to the join level that live in {@code tableAlias}, when the
     * join level is above the lowest one: the join then goes through the distinct rows of these columns, not
     * the table, so no fact is counted once per row below the join level. {@code null} when the join level is
     * the lowest level of the table, or when one of these levels reads an SQL expression rather than a column
     * (the derived table projects plain columns only; such a usage keeps the plain join).
     */
    private static List<String> distinctJoinColumns(Hierarchy hierarchy, String levelName, String tableAlias) {
        Level joinLevel = Util.lookupHierarchyLevel(hierarchy, levelName);
        if (joinLevel == null || joinLevel.getChildLevel() == null) {
            return null;
        }
        LinkedHashSet<String> columns = new LinkedHashSet<>();
        for (Level level : Star.modelLevels(hierarchy)) {
            SqlLevelBinding binding = (SqlLevelBinding) Star.of(level);
            if (binding.keyExp() != null) {
                List<SqlExpression> expressions = new ArrayList<>();
                expressions.add(binding.keyExp());
                binding.nameExp().ifPresent(expressions::add);
                binding.captionExp().ifPresent(expressions::add);
                binding.parentExp().ifPresent(expressions::add);
                expressions.addAll(binding.ordinalExps());
                if (binding.starProperties() != null) {
                    for (RolapProperty property : binding.starProperties()) {
                        if (property.getExp() != null) {
                            expressions.add(property.getExp());
                        }
                    }
                }
                for (SqlExpression expression : expressions) {
                    if (!(expression instanceof RolapColumn column)) {
                        return null;
                    }
                    if (column.getTable() == null || column.getTable().equals(tableAlias)) {
                        columns.add(column.getName());
                    }
                }
            }
            if (level.getName().equals(levelName)) {
                break;
            }
        }
        // the lower level's table is this one: below the join level the rows repeat the join value
        Level child = joinLevel.getChildLevel();
        String childTable = ((SqlLevelBinding) Star.of(child)).tableName();
        if (childTable != null && !childTable.equals(tableAlias)) {
            return null;
        }
        return columns.isEmpty() ? null : List.copyOf(columns);
    }

    /** RolapCube.makeColumns: the level's columns on the table its key names, else on the usage's table. */
    private RolapStar.Column makeColumns(RuntimeCube cube, RolapStar.Table table, SqlLevelBinding level,
            RolapStar.Column parentColumn, String usagePrefix) {
        RolapStar.Column column = columnsOn(cube, table, level, parentColumn, usagePrefix);
        if (column != null) {
            level.starKeyColumn(column);
        }
        return column;
    }

    /** The level's columns on the table its key names, else on the usage's table; the level keeps none of them. */
    private RolapStar.Column columnsOn(RuntimeCube cube, RolapStar.Table table, SqlLevelBinding level,
            RolapStar.Column parentColumn, String usagePrefix) {
        String tableName = level.tableName();
        RolapStar.Table target = table;
        if (tableName != null && !table.getAlias().equals(tableName) && !table.equalsTableName(tableName)) {
            RolapStar.Table ancestor = table.findAncestor(tableName);
            if (ancestor != null) {
                target = ancestor;
            } else {
                LOGGER.warn("StarBinder: for cube \"{}\" the Level \"{}\" has a table name attribute \"{}\" but the"
                        + " associated RolapStar does not have a table with that name.", cube.getName(),
                        level.level().getName(), tableName);
            }
        }
        return target.makeColumns(level.shape(), parentColumn, usagePrefix);
    }

    /** RolapCube's snip, on the description. */
    private static RelationalSource snip(RelationalSource relation, String tableName) {
        if (relation instanceof RelationalSource.Table table) {
            return (table.alias().isPresent() && table.alias().get().equals(tableName))
                || table.table().name().equals(tableName) ? null : table;
        } else if (relation instanceof RelationalSource.Join join) {
            if (snip(join.left().source(), tableName) == null) {
                return join.right().source();
            }
            if (snip(join.right().source(), tableName) == null) {
                return join.left().source();
            }
            return join;
        }
        throw Util.newInternal("bad relation type " + relation);
    }

    private RolapStar.Measure bindMeasure(RuntimeCube cube, SqlCubeBinding binding, RolapStar.Table factTable,
            RelationalSource fact, RuntimeMeasure measure, MeasureDef def) {
        RolapSqlExpression expression = measureExpression(def.column().orElse(null), fact);
        Aggregator aggregator = SqlAggregators.of(def.aggregator());
        // among the standard aggregators only a count may read no column (count(*)); any other one without a
        // column is a fault of the catalog (RolapPhysicalCube.createMeasure). An aggregator with parameters
        // (percentile) names its own column.
        if (expression == null && def.aggregator() instanceof AggregatorDef.Standard
                && aggregator != CountAggregator.INSTANCE
                && aggregator != DistinctCountAggregator.INSTANCE) {
            throw new BadMeasureSourceException(cube.getName(), measure.getName());
        }
        // the type the catalog declares, else by the aggregator (RolapBaseCubeMeasure): a count is an integer, a
        // text aggregate a string, anything else numeric
        Datatype datatype = def.kind() != null ? SqlTypes.ofKind(def.kind())
                : aggregator == CountAggregator.INSTANCE
                        || aggregator == DistinctCountAggregator.INSTANCE
                                ? Datatype.INTEGER
                : aggregator instanceof ListAggAggregator ? Datatype.VARCHAR : Datatype.NUMERIC;
        RolapStar.Measure starMeasure = factTable.makeMeasure(measure.getName(), cube.getName(), aggregator,
                expression, datatype);
        measure.family(new SqlMeasureBinding(starMeasure, expression, aggregator));
        if (binding != null && aggregator == CountAggregator.INSTANCE && binding.factCount() == null) {
            binding.factCount(starMeasure); // the first count measure counts the facts (RolapPhysicalCube)
        }
        return starMeasure;
    }

    // ---- measure groups over fact tables of their own -----------------------------------------

    /** Whether a measure is read from a fact table its group names, not from its cube's. */
    private static boolean readsATableOfItsGroup(RuntimeMeasure measure) {
        return measure.group() != null && measure.group().def() != null && measure.group().def().facts() != null;
    }

    /**
     * Binds a cube over fact tables its groups name and none of its own: no star of its own -- it reads through its
     * groups, as a cube folded from others does ({@code Star.readsThroughGroups}) -- and its hierarchies over their
     * shared relations, as a folded cube's; each group's star joins them (bindGroupTables).
     */
    private void bindOverGroupTables(RuntimeCube cube, PhysicalCubeDef def) {
        SqlCubeBinding binding = new SqlCubeBinding(cube, null, rootReader(cube));
        binding.writeback(family.writebackSupport());
        cube.family(binding);
        // The join path of each usage is aliased once for the cube, in the order of its usages, as a cube with a star of
        // its own aliases them there: two usages of one table (Order Date, Ship Date) get two aliases, and every group
        // star reaching a usage takes its alias as it is. The star doing it is a scratch one, never asked.
        RolapStar aliasing = null;
        for (DimensionUsageDef usage : def.dimensions()) {
            Dimension dimension = dimension(cube, usage.name());
            for (Hierarchy hierarchy : dimension.getHierarchies()) {
                if (!(((RuntimeHierarchy) hierarchy).binding() instanceof HierarchyDef hierarchyDef)) {
                    continue;
                }
                RelationalSource shared = hierarchyDef.rows().map(HierarchyRows::source).orElse(null);
                if (shared == null) {
                    throw new IllegalStateException("Cube '" + cube.getName() + "' names no fact table of its own,"
                            + " so the hierarchy " + hierarchy.getUniqueName() + " needs rows of its own");
                }
                RelationalSource current = shared;
                Map<String, String> aliases = new HashMap<>();
                MeasureGroupDef reaching = groupReaching(def, usage);
                UsageJoin join = reaching == null ? null : reaching.joinOf(usage.name()).orElse(usage.join());
                if (join != null && join.foreignKey() != null
                        && !DescribedRelations.equalsQuery(shared, reaching.facts().source())) {
                    if (aliasing == null) {
                        aliasing = family.starRegistry().makeRolapStar(reaching.facts().source());
                    }
                    HierarchyRows rows = hierarchyDef.rows().orElse(null);
                    SqlUsageBinding sharedUsage = SqlUsageBinding.of(cube.getName(), reaching.facts().source(),
                            usage.name(), usage.dimension().name(), hierarchy, shared, join, rows,
                            level -> sharedKeyExp(level, shared), UnaryOperator.identity());
                    if (sharedUsage.joinExp() instanceof RolapColumn joinColumn) {
                        current = aliasing.getUniqueRelation(shared, join.foreignKey().name(), joinColumn.getName(),
                                DescribedRelations.alias(sharedUsage.joinTable()));
                        extractNewAliases(shared, current, aliases);
                    }
                }
                SqlHierarchyBinding hierarchyBinding = new SqlHierarchyBinding(cube, hierarchy, current, false,
                        aliases, uniqueKeyLevelName(hierarchyDef));
                ((RuntimeHierarchy) hierarchy).family(hierarchyBinding);
                for (Level level : Star.modelLevels(hierarchy)) {
                    bindLevel((RuntimeLevel) level, hierarchyDef, shared, hierarchyBinding);
                }
                bindHiddenAll((RuntimeHierarchy) hierarchy, hierarchyDef, shared, hierarchyBinding);
            }
        }
    }

    /** The first group over a fact table of its own that varies by a usage, or {@code null}. */
    private static MeasureGroupDef groupReaching(PhysicalCubeDef def,
            DimensionUsageDef usage) {
        return def.measureGroups().stream().filter(group -> group.facts() != null && group.varies(usage.name()))
                .findFirst().orElse(null);
    }

    /**
     * The star of each group over a fact table of its own: the hierarchies the group varies by joined by the
     * group's own foreign keys (or the cube usage's), their levels' columns kept by the group, the group's
     * measures, and a count of its rows. The hierarchies keep the aliases of their shared relations; a group
     * whose star would alias one otherwise -- one table reached twice from one fact table -- is refused
     * rather than read under the wrong alias.
     */
    private void bindGroupTables(RuntimeCube cube, PhysicalCubeDef def) {
        for (RuntimeMeasureGroup group : cube.getMeasureGroups()) {
            MeasureGroupDef groupDef = group.def();
            if (groupDef == null || groupDef.facts() == null) {
                continue;
            }
            RelationalSource fact = groupDef.facts().source();
            RolapStar star = family.starRegistry().getOrCreateStar(fact);
            Map<Level, RolapStar.Column> columns = new HashMap<>();
            List<SqlUsageBinding> usages = new ArrayList<>();
            for (DimensionUsageDef usage : def.dimensions()) {
                if (!groupDef.varies(usage.name())) {
                    continue;
                }
                DimensionUsageDef joined = new DimensionUsageDef(usage.name(), usage.dimension(), usage.info(),
                        groupDef.joinOf(usage.name()).orElse(usage.join()));
                for (Hierarchy hierarchy : dimension(cube, usage.name()).getHierarchies()) {
                    registerInGroupStar(cube, group, star, fact, joined, (RuntimeHierarchy) hierarchy, columns,
                            usages);
                }
            }
            RolapStar.Table factTable = star.getFactTable();
            RolapStar.Measure factCount = null;
            for (Member member : group.getMeasures()) {
                if (member instanceof RuntimeMeasure measure && measure.binding() instanceof MeasureDef measureDef) {
                    RolapStar.Measure starMeasure = bindMeasure(cube, null, factTable, fact, measure, measureDef);
                    if (factCount == null && starMeasure.getAggregator() == CountAggregator.INSTANCE) {
                        factCount = starMeasure;
                    }
                }
            }
            if (factCount == null) {
                factCount = factTable.makeMeasure("Fact Count", cube.getName(), CountAggregator.INSTANCE, null,
                        Datatype.INTEGER);
            }
            CubeFacts groupFacts = groupDef.facts();
            group.family(new SqlFactTableGroupBinding(group, cube, star,
                    columns, factCount, usages,
                    () -> Optional.of(ExplicitRules.Group.make(cube, groupFacts, star))));
        }
    }

    /** Registers one hierarchy in the star of a group over a fact table of its own. */
    private void registerInGroupStar(RuntimeCube cube, RuntimeMeasureGroup group,
            RolapStar star, RelationalSource fact, DimensionUsageDef usage, RuntimeHierarchy hierarchy,
            Map<Level, RolapStar.Column> columns, List<SqlUsageBinding> usages) {
        HierarchyDef def = hierarchy.binding();
        HierarchyRows rows = def.rows().orElse(null);
        SqlHierarchyBinding hierarchyBinding = (SqlHierarchyBinding) Star.of(hierarchy);
        RelationalSource relation = hierarchyBinding.relation();
        if (relation == null) {
            return;
        }
        if (DescribedRelations.equalsQuery(relation, fact)) {
            // a dimension in the group's own fact table (SSAS: a degenerate measure group dimension): its
            // levels' columns lie on the fact table itself, with no join -- as a cube's fact dimension in its star
            levelColumnsOn(cube, star.getFactTable(), hierarchy, null, columns);
            return;
        }
        UsageJoin join = usage.join();
        if (join == null || join.foreignKey() == null) {
            throw new OlapRuntimeException("In usage of hierarchy '"
                    + hierarchy.getName() + "' by measure group '" + group.getName() + "' of cube '" + cube.getName()
                    + "', you must specify a foreign key, because the hierarchy table is different from the fact table");
        }
        if (join.level() != null) {
            throw new IllegalStateException("Measure group '" + group.getName() + "' of cube '" + cube.getName()
                    + "' joins " + hierarchy.getUniqueName() + " at a level; a group over a fact table of its own"
                    + " joins at the lowest level only");
        }
        SqlUsageBinding usageBinding = SqlUsageBinding.of(cube.getName(), fact, usage.name(), usage.dimension().name(),
                hierarchy, relation, join, rows, level -> Star.of(level).keyExp(), hierarchyBinding::sharedAliasFor);
        usages.add(usageBinding);
        if (!(usageBinding.joinExp() instanceof RolapColumn joinColumn)) {
            throw new IllegalStateException("The usage of " + hierarchy.getUniqueName() + " by measure group '"
                    + group.getName() + "' joins by an expression; a column is needed to alias it");
        }
        // the star gives the shared relation its aliases; the hierarchy's levels read them as they are
        RelationalSource aliased = star.getUniqueRelation(relation, join.foreignKey().name(), joinColumn.getName(),
                DescribedRelations.alias(usageBinding.joinTable()));
        if (!DescribedRelations.equalsQuery(aliased, relation)) {
            throw new IllegalStateException("Measure group '" + group.getName() + "' of cube '" + cube.getName()
                    + "' reaches " + hierarchy.getUniqueName() + " under aliases of its own (a table its fact table"
                    + " reaches twice); a group over a fact table of its own needs the hierarchy's own aliases");
        }
        RolapStar.Table table = star.getFactTable();
        RelationalSource joined = aliased;
        RolapStar.Condition condition = new RolapStar.Condition(new RolapColumn(table.getAlias(),
                join.foreignKey().name()), usageBinding.joinExp());
        if (rows != null && rows.primaryKey() instanceof PhysicalColumnDef pk && pk.table() != null
                && joined instanceof RelationalSource.Join both
                && both.right().source() instanceof RelationalSource.Table right
                && right.sqlAlias() != null && right.sqlAlias().equals(pk.table().name())) {
            joined = new RelationalSource.Join(
                    new RelationalSource.Element(DescribedRelations.rightAlias(both), both.right().key(),
                            both.right().source()),
                    new RelationalSource.Element(DescribedRelations.leftAlias(both), both.left().key(),
                            both.left().source()));
        }
        table = table.addJoin(cube, joined, condition);
        levelColumnsOn(cube, table, hierarchy, join.usagePrefix(), columns);
    }

    /** The columns of a hierarchy's levels on a table of a group's star, kept by the group. */
    private void levelColumnsOn(RuntimeCube cube, RolapStar.Table table, Hierarchy hierarchy, String usagePrefix,
            Map<Level, RolapStar.Column> columns) {
        RolapStar.Column parentColumn = null;
        for (Level level : Star.modelLevels(hierarchy)) {
            SqlLevelBinding levelBinding = (SqlLevelBinding) Star.of(level);
            if (levelBinding.keyExp() != null) {
                parentColumn = columnsOn(cube, table, levelBinding, parentColumn, usagePrefix);
                if (parentColumn != null) {
                    columns.put(level, parentColumn);
                }
            }
        }
    }

    /** The expression a measure is made of: its column on the fact table's alias (RolapPhysicalCube.createMeasure). */
    private static RolapSqlExpression measureExpression(ColumnDef column, RelationalSource fact) {
        return switch (column) {
        case null -> null;
        case SqlExpressionColumnDef sql -> new RolapSqlExpression(sql.sqls(), SortingDirection.ASC);
        case PhysicalColumnDef physical -> new RolapColumn(DescribedRelations.alias(fact), physical.name());
        };
    }

    // ---- a cube that draws from others -------------------------------------------------------------------

    private void bindVirtual(RuntimeCube cube, VirtualCubeDef def) {
        // no star of its own: its measures and columns are read in the stars of its groups, bound last
        SqlCubeBinding binding = new SqlCubeBinding(cube, null, rootReader(cube));
        binding.writeback(family.writebackSupport());
        cube.family(binding);
        // every dimension the virtual cube shows: those it names and those it takes over from the cubes it draws
        // from (RuntimeBinder.bindVirtualCube); a level of an unbound one failed every cell request on it
        for (Dimension dimension : cube.getDimensions()) {
            if (dimension.isMeasures()) {
                continue;
            }
            for (Hierarchy hierarchy : dimension.getHierarchies()) {
                if (!(((RuntimeHierarchy) hierarchy).binding() instanceof HierarchyDef hierarchyDef)) {
                    continue;
                }
                RelationalSource shared = hierarchyDef.rows().map(HierarchyRows::source).orElse(null);
                // a virtual cube's hierarchy keeps the shared relation and its aliases (RolapCubeHierarchy)
                SqlHierarchyBinding hierarchyBinding = new SqlHierarchyBinding(cube, hierarchy, shared, false,
                        Map.of(), uniqueKeyLevelName(hierarchyDef));
                ((RuntimeHierarchy) hierarchy).family(hierarchyBinding);
                for (Level level : Star.modelLevels(hierarchy)) {
                    bindLevel((RuntimeLevel) level, hierarchyDef, shared, null);
                }
                bindHiddenAll((RuntimeHierarchy) hierarchy, hierarchyDef, shared, null);
            }
        }
        for (Member member : cube.getMeasures()) {
            if (member instanceof RuntimeMeasure measure && measure.binding() instanceof MeasureUsageDef usage) {
                RuntimeCube base = (RuntimeCube) catalog.lookupCube(usage.cube().name()).orElseThrow();
                for (Member baseMember : base.getMeasures()) {
                    if (baseMember.getName().equals(usage.measure().name()) && Star.isStored(baseMember)) {
                        measure.family(((SqlMeasureBinding) Star.of(baseMember)).view());
                    }
                }
            }
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private Supplier<CatalogReader> rootReader(
            RuntimeCube cube) {
        return rootReaders.computeIfAbsent(cube, c -> {
            CatalogReader[] made = new CatalogReader[1];
            return () -> {
                synchronized (made) {
                    if (made[0] == null) {
                        made[0] = catalog.reader(catalog.rootRole(), cube);
                    }
                    return made[0];
                }
            };
        });
    }

    private static Dimension dimension(RuntimeCube cube, String name) {
        for (Dimension dimension : cube.getDimensions()) {
            if (dimension.getName().equals(name)) {
                return dimension;
            }
        }
        throw new IllegalStateException("The cube " + cube.getName() + " has no dimension " + name);
    }

    private static String uniqueKeyLevelName(HierarchyDef def) {
        return def.rows().map(HierarchyRows::uniqueKeyLevel).orElse(null);
    }

    /**
     * A column as an expression (LevelUtil): a SQL expression as written; a column of a table under the alias the
     * hierarchy's relation gives the table, or the explicit source alias, re-aliased for the cube's join path
     * (RolapCubeLevel.convertExpression) where a cube hierarchy is given.
     */
    private SqlExpression expression(ColumnDef column, RelationalSource shared, String sourceAlias,
            SqlHierarchyBinding hierarchy, SortingDirection direction) {
        return switch (column) {
        case null -> null;
        case SqlExpressionColumnDef sql -> expressionsOf == null ? new RolapSqlExpression(sql.sqls(), direction)
                : expressions.computeIfAbsent(expressionsOf, k -> new IdentityHashMap<>())
                        .computeIfAbsent(direction == SortingDirection.ASC ? sql : List.of(sql, direction),
                                k -> new RolapSqlExpression(sql.sqls(), direction));
        case PhysicalColumnDef physical -> {
            String alias = aliasOf(physical, shared, sourceAlias);
            yield new RolapColumn(convert(alias, hierarchy), physical.name(), direction);
        }
        };
    }

    /** The alias a level's columns are read under (LevelUtil.levelAlias): the explicit source, else the key's. */
    private static String aliasOf(ColumnDef key, RelationalSource shared, String sourceAlias) {
        if (sourceAlias != null) {
            return sourceAlias;
        }
        String owner = key instanceof PhysicalColumnDef physical ? ownerAlias(physical.table(), shared) : null;
        // a column of a view or an inline table belongs to no table of the catalog: it is read under the source's own
        // alias, as ROLAP reads a level over a view (LevelUtil: the hierarchy relation's alias)
        if (owner == null && key instanceof PhysicalColumnDef && shared != null
                && !(shared instanceof RelationalSource.Join)) {
            return DescribedRelations.alias(shared);
        }
        return owner;
    }

    /** RolapHierarchy.findAliasForOwner: the alias the relation gives the table, else the table's name. */
    private static String ownerAlias(TableDef owner, RelationalSource relation) {
        if (owner == null) {
            return null;
        }
        String alias = aliasIn(owner, relation);
        return alias != null ? alias : owner.name();
    }

    private static String aliasIn(TableDef owner, RelationalSource relation) {
        if (relation instanceof RelationalSource.Join join) {
            String left = aliasIn(owner, join.left().source());
            return left != null ? left : aliasIn(owner, join.right().source());
        }
        if (relation instanceof RelationalSource.Table table && table.table() == owner) {
            return table.givenAlias() != null ? table.givenAlias() : owner.name();
        }
        return null;
    }

    /** RolapCubeLevel.convertExpression: the alias as the cube's join path has it. */
    private static String convert(String alias, SqlHierarchyBinding hierarchy) {
        if (hierarchy == null || hierarchy.usingCubeFact()) {
            return alias;
        }
        // a single source -- a table, a query of the catalog's own (a named query of a data source view), an inline
        // table -- reads under its own alias; only a join maps the shared aliases to the cube's
        if (!(hierarchy.relation() instanceof RelationalSource.Join)) {
            return hierarchy.relation().sqlAlias();
        }
        return hierarchy.aliasFor(alias);
    }

    /** RolapCubeHierarchy.extractNewAliases: old alias to new, side by side over two joins of one shape. */
    private static void extractNewAliases(RelationalSource old, RelationalSource current,
            Map<String, String> aliases) {
        if (old == null || current == null) {
            return;
        }
        if (old instanceof RelationalSource.Join oldJoin && current instanceof RelationalSource.Join newJoin) {
            extractNewAliases(oldJoin.left().source(), newJoin.left().source(), aliases);
            extractNewAliases(oldJoin.right().source(), newJoin.right().source(), aliases);
        } else if (!(old instanceof RelationalSource.Join) && !(current instanceof RelationalSource.Join)) {
            aliases.put(DescribedRelations.alias(old), DescribedRelations.alias(current));
        } else {
            throw new UnsupportedOperationException();
        }
    }
}
