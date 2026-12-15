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
 */
package org.eclipse.daanse.rolap.connector.mapping;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.util.Packages;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.builder.AbstractCubeBuilder;
import org.eclipse.daanse.olap.metadata.builder.CatalogBuilder;
import org.eclipse.daanse.olap.metadata.builder.CubeBuilder;
import org.eclipse.daanse.olap.metadata.builder.DimensionBuilder;
import org.eclipse.daanse.olap.metadata.builder.VirtualCubeBuilder;
import org.eclipse.daanse.olap.metadata.model.Access;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.LevelKind;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.model.HideMember;
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessCatalogGrant;
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessRole;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessCubeGrant;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessDimensionGrant;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessHierarchyGrant;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessMemberGrant;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.MdxExpression;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.Cube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeConnector;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.Kpi;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.VirtualCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.AvgMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.BaseMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.ColumnBaseMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.CountMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MaxMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MinMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.Dimension;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.NamedSet;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.TimeDimension;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ExplicitHierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.Hierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ParentChildHierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.CalculatedMember;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.MemberProperty;

/**
 * Translates a rolap mapping catalog into the OLAP catalog description: the OLAP half (cubes, dimensions,
 * hierarchies, levels, measures, calculated members, named sets, KPIs, roles) through the description's builders, the
 * relational half through {@link RelationalHalf}. The description's validator checks the result, so a mapping the
 * description cannot carry fails with the problems by path.
 *
 * <p>What the description has no form for yet is refused by name ({@link UnsupportedOperationException}); a refusal
 * is a gap of this connector, not of the mapping.
 */
public final class MappingConnector {


    private final Catalog mapping;
    /** The name each dimension of the mapping has as a shared dimension of the description. */
    private final Map<Dimension, String> sharedNames = new java.util.IdentityHashMap<>();
    /**
     * The name a dimension without one of its own is called by, before it is made unique among the shared
     * dimensions: the usage's, which its unnamed hierarchy is named after. The unique key
     * ({@link #sharedNames}) may carry apostrophes ("Customers'") and is no name a query would write.
     */
    private final Map<Dimension, String> calledBy = new java.util.IdentityHashMap<>();
    // the names given so far, compared by content: the identity map above compares its values by identity, which
    // let a third dimension of one name take the second's name (FoodMart: four dimensions named Store Type)
    private final java.util.Set<String> usedSharedNames = new java.util.HashSet<>();


    public MappingConnector(Catalog mapping) {
        this.mapping = mapping;
    }

    /** The description of a mapping catalog. */
    public static CatalogDef describe(Catalog mapping) {
        return new MappingConnector(mapping).catalog();
    }

    /** The schemas, tables and columns of the mapping as the description's own, met while translating. */
    private final RelationalHalf relational = new RelationalHalf();

    /**
     * The relational half this connector met while it described the catalog: the description's own schemas, tables,
     * columns and relations, one per mapping object, for a reader that holds the mapping objects.
     */
    public RelationalHalf relational() {
        return relational;
    }

    public CatalogDef catalog() {
        CatalogBuilder builder = Olap.catalog(mapping.getName());
        describe(builder, mapping);
        // what the catalog's model writes about it: glossaries, taxonomies, terms, concepts and descriptions
        builder.knowledge(knowledge -> MappingKnowledge.read(mapping, knowledge));
        // every database schema of the catalog, in the mapping's order, as RolapCatalog lists them for DBSCHEMA; the
        // rest of the description meets the same ones again
        for (org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema schema : Packages.available(mapping,
                org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema.class)) {
            relational.schema(schema);
        }
        List<Cube> mappingCubes = List.copyOf(Packages.available(mapping, Cube.class));
        // every dimension of the mapping is one shared dimension, however many connectors use it
        for (Cube cube : mappingCubes) {
            List<DimensionConnector> connectors = cube instanceof PhysicalCube physical
                    ? physical.getDimensionConnectors()
                    : cube instanceof VirtualCube virtual ? virtual.getDimensionConnectors() : null;
            if (connectors == null) {
                throw unsupported("cube " + cube.getName() + " is neither a physical nor a virtual cube");
            }
            for (DimensionConnector connector : connectors) {
                Dimension dimension = connector.getDimension();
                // a virtual cube's usage may name a dimension only, which a drawn-from cube uses under that name
                // (RolapVirtualCube; sharedNameInDrawnCubes resolves it)
                if (dimension == null) {
                    continue;
                }
                if (!sharedNames.containsKey(dimension)) {
                    // a dimension without a name is called by its usage (RolapDimension.getDimensionName)
                    String name = dimension.getName() != null && !dimension.getName().isBlank() ? dimension.getName()
                            : usageName(connector);
                    // unique as the model counts names, without regard to case (ModelValidator: TIME and Time clash)
                    while (!usedSharedNames.add(name.toLowerCase(java.util.Locale.ROOT))) {
                        name = name + "'";
                    }
                    calledBy.put(dimension, dimension.getName() != null && !dimension.getName().isBlank()
                            ? dimension.getName() : usageName(connector));
                    sharedNames.put(dimension, name);
                    builder.dimension(name, d -> dimension(d, dimension));
                }
            }
        }
        for (Cube cube : mappingCubes) {
            if (cube instanceof PhysicalCube physical) {
                // a cube without a measure is described as such: ROLAP adds its fact count to every cube, and the
                // SQL family's binder does the same
                List<DimensionConnector> connectors = firstOfEachName(physical.getName(), physical.getDimensionConnectors());
                builder.cube(physical.getName(), c -> cube(c, physical, connectors));
            } else if (cube instanceof VirtualCube virtual) {
                builder.virtualCube(virtual.getName(), v -> virtualCube(v, virtual, mappingCubes));
            }
        }
        roles(builder, mappingCubes);
        // a named set of the catalog belongs to the catalog (RolapCatalog.mapNameToSet); the binder makes it known
        // to every cube that does not name its own (RuntimeBinder.bindCatalogSets)
        for (NamedSet set : Packages.available(mapping, NamedSet.class)) {
            builder.namedSet(set.getName(), set.getFormula().getBody(), set.getDisplayFolder());
        }
        for (var parameter : parameters(mapping)) {
            builder.parameter(parameter);
        }
        relational.schemas().forEach(builder::schema);
        return builder.build();
    }

    /** The roles of the mapping; a grant names its cube, dimension, hierarchy and levels as MDX does. */
    private void roles(CatalogBuilder builder, List<Cube> mappingCubes) {
        for (org.eclipse.daanse.olap.metadata.model.RoleDef role : roles()) {
            builder.role(role);
        }
        if (mapping.getDefaultAccessRole() != null) {
            builder.defaultRole(mapping.getDefaultAccessRole().getName());
        }
    }

    /**
     * The parameters of a mapping catalog, in its order: UNDEFINED -- the mapping's default -- is a member parameter
     * (no kind), any other data type the kind of value; the description is the parameter's documentation.
     */
    public static List<org.eclipse.daanse.olap.metadata.model.ParameterDef> parameters(Catalog mapping) {
        List<org.eclipse.daanse.olap.metadata.model.ParameterDef> parameters = new ArrayList<>();
        for (var parameter : mapping.getParameters()) {
            ValueKind kind = parameter.getDataType() == null
                    || parameter.getDataType() == org.eclipse.daanse.rolap.mapping.model.database.relational.ColumnInternalDataType.UNDEFINED
                            ? null : kindOf(parameter.getDataType()).orElse(null);
            String description = org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.util.Descriptions
                    .localizedBody(parameter, org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper.TYPE_DOCUMENTATION,
                            null).orElse(null);
            parameters.add(new org.eclipse.daanse.olap.metadata.model.ParameterDef(parameter.getName(), kind,
                    parameter.getDefaultValue(), parameter.isModifiable(), description == null
                            ? org.eclipse.daanse.olap.metadata.model.ElementInfo.DEFAULT
                            : new org.eclipse.daanse.olap.metadata.model.ElementInfo(null,
                                    org.eclipse.daanse.olap.metadata.model.LocalizedText.of(description), true, List.of())));
        }
        return parameters;
    }

    /** The roles of a mapping catalog alone, for an art that takes its roles from the description and the rest
     * from elsewhere: they translate even where the connector refuses the cubes. */
    public static List<org.eclipse.daanse.olap.metadata.model.RoleDef> roles(Catalog mapping) {
        return new MappingConnector(mapping).roles();
    }

    private final java.util.Map<AccessRole, org.eclipse.daanse.olap.metadata.model.RoleDef> translatedRoles =
            new java.util.IdentityHashMap<>();

    /** The roles in the order the mapping holds them; a union holds the very role objects it combines. */
    private List<org.eclipse.daanse.olap.metadata.model.RoleDef> roles() {
        List<org.eclipse.daanse.olap.metadata.model.RoleDef> roles = new ArrayList<>();
        for (AccessRole role : Packages.available(mapping, AccessRole.class)) {
            roles.add(role(role));
        }
        return roles;
    }

    private org.eclipse.daanse.olap.metadata.model.RoleDef role(AccessRole role) {
        var known = translatedRoles.get(role);
        if (known != null) {
            return known;
        }
        org.eclipse.daanse.olap.metadata.model.RoleDef def;
        if (!role.getReferencedAccessRoles().isEmpty()) {
            if (!role.getAccessCatalogGrants().isEmpty()) {
                // in the words ROLAP and Mondrian give (RoleUnionGrantsException), then which role
                throw new UnsupportedOperationException("Union role must not contain grants: " + role.getName());
            }
            List<AccessRole> held = Packages.available(mapping, AccessRole.class).stream().map(AccessRole.class::cast)
                    .toList();
            for (AccessRole part : role.getReferencedAccessRoles()) {
                if (held.stream().noneMatch(h -> h == part)) {
                    throw modelRule("the roles a union combines to be roles of the catalog: " + role.getName()
                            + " combines " + part.getName());
                }
            }
            def = new org.eclipse.daanse.olap.metadata.model.RoleDef(role.getName(), Access.Catalog.NONE, List.of(),
                    role.getReferencedAccessRoles().stream().map(this::role).toList(),
                    org.eclipse.daanse.olap.metadata.model.ElementInfo.DEFAULT);
        } else {
            Access.Catalog catalogAccess = Access.Catalog.NONE;
            List<org.eclipse.daanse.olap.metadata.model.Grants.CubeGrant> cubeGrants = new ArrayList<>();
            List<org.eclipse.daanse.olap.metadata.model.Grants.DatabaseSchemaGrant> databaseGrants = new ArrayList<>();
            for (AccessCatalogGrant catalogGrant : role.getAccessCatalogGrants()) {
                catalogAccess = Access.Catalog.valueOf(catalogGrant.getCatalogAccess().getName());
                // what the role may read of the database, as the relational rowsets and SQL read it
                for (var schemaGrant : catalogGrant.getDatabaseSchemaGrants()) {
                    databaseGrants.add(new org.eclipse.daanse.olap.metadata.model.Grants.DatabaseSchemaGrant(relational.schema(schemaGrant.getDatabaseSchema()),
                            Access.Database.valueOf(schemaGrant.getDatabaseSchemaAccess().getName()),
                            schemaGrant.getTableGrants().stream().map(t -> new org.eclipse.daanse.olap.metadata.model.Grants.TableGrant(
                                    relational.table(t.getTable()), Access.Database.valueOf(t.getTableAccess().getName()),
                                    t.getColumnGrants().stream().map(c -> new org.eclipse.daanse.olap.metadata.model.Grants.ColumnGrant(
                                            (org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef) relational.column(c.getColumn()),
                                            Access.Database.valueOf(c.getColumnAccess().getName()))).toList())).toList()));
                }
                for (AccessCubeGrant cubeGrant : catalogGrant.getCubeGrants()) {
                    cubeGrants.add(cubeGrant(cubeGrant));
                }
            }
            def = new org.eclipse.daanse.olap.metadata.model.RoleDef(role.getName(), catalogAccess, cubeGrants,
                    List.of(), org.eclipse.daanse.olap.metadata.model.ElementInfo.DEFAULT, databaseGrants);
        }
        translatedRoles.put(role, def);
        return def;
    }

    /** A cube grant with its dimensions (each usage of a granted dimension) and hierarchies, all named in MDX. */
    private org.eclipse.daanse.olap.metadata.model.Grants.CubeGrant cubeGrant(AccessCubeGrant cubeGrant) {
        List<DimensionConnector> connectors = cubeGrant.getCube() instanceof PhysicalCube physical
                ? physical.getDimensionConnectors()
                : ((VirtualCube) cubeGrant.getCube()).getDimensionConnectors();
        List<org.eclipse.daanse.olap.metadata.model.Grants.DimensionGrant> dimensions = new ArrayList<>();
        for (AccessDimensionGrant grant : cubeGrant.getDimensionGrants()) {
            Access.Cube access = Access.Cube.valueOf(grant.getDimensionAccess().getName());
            if (grant.getDimension() == null) {
                // a grant that names no dimension means the measures, as ROLAP reads it
                dimensions.add(new org.eclipse.daanse.olap.metadata.model.Grants.DimensionGrant("[Measures]", access));
                continue;
            }
            for (DimensionConnector connector : connectors) {
                if (connector.getDimension() == grant.getDimension()) {
                    dimensions.add(new org.eclipse.daanse.olap.metadata.model.Grants.DimensionGrant("[" + usageName(connector) + "]", access));
                }
            }
        }
        List<org.eclipse.daanse.olap.metadata.model.Grants.HierarchyGrant> hierarchies = new ArrayList<>();
        for (AccessHierarchyGrant grant : cubeGrant.getHierarchyGrants()) {
            // a grant that names no hierarchy means the measures
            String hierarchy = grant.getHierarchy() == null ? "[Measures]"
                    : hierarchyUniqueName(connectors, grant.getHierarchy());
            hierarchies.add(new org.eclipse.daanse.olap.metadata.model.Grants.HierarchyGrant(hierarchy,
                    Access.Hierarchy.valueOf(grant.getHierarchyAccess().getName()),
                    grant.getTopLevel() == null ? null : hierarchy + ".[" + grant.getTopLevel().getName() + "]",
                    grant.getBottomLevel() == null ? null : hierarchy + ".[" + grant.getBottomLevel().getName() + "]",
                    grant.getRollupPolicy() == null ? Access.Rollup.FULL
                            : Access.Rollup.valueOf(grant.getRollupPolicy().getName().toUpperCase(java.util.Locale.ROOT)),
                    grant.getMemberGrants().stream().map(m -> new org.eclipse.daanse.olap.metadata.model.Grants.MemberGrant(body(m.getMember()),
                            Access.Member.valueOf(m.getMemberAccess().getName()))).toList()));
        }
        return new org.eclipse.daanse.olap.metadata.model.Grants.CubeGrant(cubeGrant.getCube().getName(), Access.Cube.valueOf(cubeGrant.getCubeAccess().getName()),
                dimensions, hierarchies);
    }

    private void virtualCube(VirtualCubeBuilder builder, VirtualCube cube, List<Cube> mappingCubes) {
        if (!cube.isVisible()) {
            builder.hidden();
        }
        describe(builder, cube);
        List<DimensionConnector> connectors = firstOfEachName(cube.getName(), cube.getDimensionConnectors());
        java.util.Set<String> drawnFrom = new java.util.LinkedHashSet<>();
        for (CubeConnector usage : cube.getCubeUsages()) {
            builder.cube(usage.getCube().getName(), usage.isIgnoreUnrelatedDimensions());
            drawnFrom.add(usage.getCube().getName());
        }
        for (DimensionConnector connector : connectors) {
            // a dimension taken from a named base cube draws on that cube (RolapVirtualCube: connector's cube); the
            // mapping names no cube usage for it, so its measures leave no unrelated dimension standing, as Mondrian
            // reads a virtual cube without a CubeUsage (RolapCubeUsages)
            if (connector.getPhysicalCube() != null && drawnFrom.add(connector.getPhysicalCube().getName())) {
                builder.cube(connector.getPhysicalCube().getName(), false);
            }
        }
        for (BaseMeasure measure : cube.getReferencedMeasures()) {
            PhysicalCube origin = measure.getMeasureGroup() == null ? null : measure.getMeasureGroup().getPhysicalCube();
            if (origin == null) {
                origin = mappingCubes.stream().filter(PhysicalCube.class::isInstance).map(PhysicalCube.class::cast)
                        .filter(c -> c.getMeasureGroups().stream().anyMatch(g -> g.getMeasures().contains(measure)))
                        .findFirst().orElseThrow(() -> unsupported("measure " + measure.getName()
                                + " of a virtual cube belongs to no cube"));
            }
            // a mapping may leave the cubes out and name only their measures
            if (drawnFrom.add(origin.getName())) {
                builder.cube(origin.getName());
            }
            builder.measure(origin.getName(), measure.getName());
        }
        // a referenced calculated member of a base cube is taken over from it, as a referenced measure is
        // (RolapVirtualCube.getOriginCalculatedMemberMap: calculatedMember.getCube()); the stored measures its
        // formula reads come along out of sight (VirtualCubeBuilder, Mondrian's modifiedMeasureList)
        List<CalculatedMember> calculated = new ArrayList<>();
        for (CalculatedMember member : cube.getReferencedCalculatedMembers()) {
            if (member.getCube() == null) {
                calculated.add(member);
                continue;
            }
            if (drawnFrom.add(member.getCube().getName())) {
                builder.cube(member.getCube().getName());
            }
            builder.measure(member.getCube().getName(), member.getName());
        }
        calculated.addAll(cube.getCalculatedMembers());
        // the dimensions, once the cubes drawn from are known: a dimension none of them uses is the one a drawn-from
        // cube uses under that name (RolapVirtualCube resolves a virtual dimension by name in the base cubes; a test
        // that replaces a base cube's dimension leaves the virtual cube naming the old one)
        for (DimensionConnector connector : connectors) {
            // a usage a client is not to list (RolapCubeDimension: the connector's visibility)
            builder.dimension(usageName(connector), sharedNameInDrawnCubes(connector, drawnFrom, mappingCubes),
                    u -> usage(u, connector));
        }
        calculatedMembers(builder, calculated, connectors);
        definitions(builder, cube);
    }

    private String sharedNameInDrawnCubes(DimensionConnector connector, java.util.Set<String> drawnFrom,
            List<Cube> mappingCubes) {
        List<PhysicalCube> drawn = mappingCubes.stream().filter(PhysicalCube.class::isInstance)
                .map(PhysicalCube.class::cast).filter(c -> drawnFrom.contains(c.getName())).toList();
        if (drawn.stream().anyMatch(c -> c.getDimensionConnectors().stream()
                .anyMatch(dc -> dc.getDimension() == connector.getDimension()))) {
            return sharedNames.get(connector.getDimension());
        }
        for (PhysicalCube base : drawn) {
            for (DimensionConnector baseConnector : base.getDimensionConnectors()) {
                if (usageName(baseConnector).equals(usageName(connector))) {
                    return sharedNames.get(baseConnector.getDimension());
                }
            }
        }
        return sharedNames.get(connector.getDimension());
    }

    /** The element's description: the CWM documentation body without a locale, as the ROLAP elements read it. */
    private static void describe(org.eclipse.daanse.olap.metadata.builder.ElementBuilder<?> builder,
            org.eclipse.daanse.cwm.model.cwm.objectmodel.core.ModelElement element) {
        String text = described(element);
        if (text != null) {
            builder.description(text);
        }
        // the annotations as ROLAP reads them (RolapMetaData.fold): the texts of a language as caption.<locale> /
        // description.<locale>, then the element's tagged values, which win over them
        for (org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.Description description
                : org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.util.Descriptions.all(element)) {
            String language = description.getLanguage();
            if (language == null || org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper.LANGUAGE_NEUTRAL
                    .equals(language) || description.getBody() == null) {
                continue;
            }
            String prop = org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper.TYPE_CAPTION.equals(
                    description.getType()) ? "caption"
                    : org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper.TYPE_DOCUMENTATION.equals(
                            description.getType()) ? "description" : null;
            if (prop != null) {
                builder.meta(prop + "." + java.util.Locale.forLanguageTag(language), description.getBody());
            }
        }
        for (org.eclipse.daanse.cwm.model.cwm.objectmodel.core.TaggedValue tagged : element.getTaggedValue()) {
            builder.meta(tagged.getTag(), tagged.getValue());
        }
    }

    private static String described(org.eclipse.daanse.cwm.model.cwm.objectmodel.core.ModelElement element) {
        return org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.util.Descriptions
                .localizedBody(element, org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper.TYPE_DOCUMENTATION, null)
                .orElse(null);
    }

    /** What a usage says of itself: shown or not (RolapCubeDimension reads the connector's visibility). */
    private static void usage(org.eclipse.daanse.olap.metadata.builder.UsageBuilder usage, DimensionConnector connector) {
        if (!connector.isVisible()) {
            usage.hidden();
        }
    }

    private void cube(CubeBuilder builder, PhysicalCube cube, List<DimensionConnector> connectors) {
        // a cube a client is not to list, as a base cube a virtual cube draws from (tutorial.virtualcube.unvisiblereferencecubes)
        if (!cube.isVisible()) {
            builder.hidden();
        }
        describe(builder, cube);
        if (cube.getSource() != null) {
            builder.facts(relational.facts(cube, MappingConnector::usageName));
        }
        for (DimensionConnector connector : connectors) {
            builder.dimension(usageName(connector), sharedNames.get(connector.getDimension()), u -> usage(u, connector));
            if (connector.getForeignKey() != null) {
                builder.join(usageName(connector), new org.eclipse.daanse.olap.metadata.relational.UsageJoin(foreignKey(cube, connector.getForeignKey()),
                        connector.getLevel() == null ? null : connector.getLevel().getName(), connector.getUsagePrefix()));
            }
        }
        // one distinct count per measure group, as SSAS has it (the designer gives each its own group); a mapping
        // group may hold several (ROLAP and Mondrian read each with its own SQL): at each further distinct count a
        // new group over the same facts opens, named after it, and the measures keep their order
        String groupName = cube.getName();
        boolean countsDistinct = false;
        for (MeasureGroup group : cube.getMeasureGroups()) {
            for (BaseMeasure measure : group.getMeasures()) {
                if (measure instanceof CountMeasure count && count.isDistinct()) {
                    if (countsDistinct) {
                        groupName = measure.getName();
                    }
                    countsDistinct = true;
                }
                builder.measure(groupName, measure.getName(), m -> {
                    describe(m, measure);
                    m.aggregator(aggregator(measure));
                    if (measure instanceof ColumnBaseMeasure columnMeasure && columnMeasure.getColumn() != null) {
                        m.column(relational.column(columnMeasure.getColumn()));
                    }
                    // a measure over an SQL expression (a NONE measure is one) reads its expression column; without
                    // it the bound star counted rows: case when count(*) = 1 then max(*) end
                    if (measure instanceof org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SQLExpressionBaseMeasure expressionMeasure
                            && expressionMeasure.getColumn() != null) {
                        m.column(relational.column(expressionMeasure.getColumn()));
                    }
                    measureKind(measure).ifPresent(m::kind);
                    if (measure.getFormatString() != null && !measure.getFormatString().isBlank()) {
                        m.formatString(measure.getFormatString());
                    }
                    if (measure.getDisplayFolder() != null) {
                        m.displayFolder(measure.getDisplayFolder());
                    }
                    // a cell formatter named by class, as the mapping names it; the runtime decides what it can load
                    if (measure.getFormatter() != null && !measure.getFormatter().isBlank()) {
                        m.formatterNamed(measure.getFormatter());
                    }
                    if (!measure.isVisible()) {
                        m.hidden();
                    }
                });
            }
        }
        if (cube.getMeasureGroups().stream().flatMap(g -> g.getMeasures().stream())
                .noneMatch(m -> m instanceof CountMeasure count && !count.isDistinct())) {
            // every cube counts its facts, as ROLAP does (RolapPhysicalCube: the first plain count measure, else a
            // hidden "Fact Count" after the cube's own measures): the description says so, so every art answers
            // NON EMPTY and a scenario's allocation alike, and the star gives it the same bit
            // with the annotation ROLAP gives it (RolapPhysicalCube: "Internal Use")
            builder.measure("Fact Count", m -> m.aggregator(AggregatorDef.Standard.COUNT).hidden()
                    .meta("Internal Use", "For internal use"));
        }
        calculatedMembers(builder, cube.getCalculatedMembers(), connectors);
        definitions(builder, cube);
        actions(builder, cube, connectors);
    }

    /**
     * The fact column a connector's foreign key names. The key is read by its name in the fact table,
     * whatever table the mapping's column belongs to; a mapping may name the column of the dimension table,
     * so the description takes the fact table's column of that name where there is one.
     */
    private org.eclipse.daanse.olap.metadata.relational.ColumnDef foreignKey(PhysicalCube cube, Column foreignKey) {
        org.eclipse.daanse.olap.metadata.relational.ColumnDef column = relational.column(foreignKey);
        if (column instanceof org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef physical && cube.getSource() instanceof TableSource facts
                && facts.getTable() != null) {
            org.eclipse.daanse.olap.metadata.relational.TableDef factTable = relational.table(facts.getTable());
            if (physical.table() != factTable) {
                return factTable.column(foreignKey.getName()).<org.eclipse.daanse.olap.metadata.relational.ColumnDef>map(c -> c).orElse(column);
            }
        }
        return column;
    }

    private void calculatedMembers(AbstractCubeBuilder<?> builder, List<CalculatedMember> members,
            List<DimensionConnector> connectors) {
        for (CalculatedMember member : members) {
            builder.calculatedMember(member.getName(), member.getFormula().getBody(), m -> {
                describe(m, member);
                boolean parented = member.getParent() != null && !member.getParent().isBlank();
                // a member placed under a parent is named by the parent (the binder writes the parent, not the
                // hierarchy); the hierarchy goes along all the same, so the binder can refuse a parent of another
                // hierarchy in Mondrian's words (CalcMemberNotInSameHierarchy) -- left out, it read as [Measures]
                if (member.getHierarchy() != null && (!parented || usedBy(connectors, member.getHierarchy()))) {
                    m.hierarchy(hierarchyUniqueName(connectors, member.getHierarchy()));
                }
                if (parented) {
                    m.parent(member.getParent());
                }
                if (!member.isVisible()) {
                    m.hidden();
                }
                if (member.getDisplayFolder() != null) {
                    m.displayFolder(member.getDisplayFolder());
                }
                if (member.getFormatString() != null && !member.getFormatString().isBlank()) {
                    m.formatString(member.getFormatString());
                }
                // the properties of the member, an expression as it is and a value as MDX text, as ROLAP reads them
                // (RolapCube.validateMemberProps; tutorial.cube.calculatedmember.property: FORMAT_STRING). A value
                // of a numeric standard property (SOLVE_ORDER, MEMBER_ORDINAL) is the number, not a string literal
                // (RolapCube.removeSurroundingQuotesIfNumericProperty): quoted, the runtime read no solve order
                for (var property : member.getCalculatedMemberProperties()) {
                    m.property(property.getName(), property.getExpression() != null
                            ? property.getExpression().getBody()
                            : propertyValueAsMdx(property.getName(), property.getValue()));
                }
            });
        }
    }

    /** The names of a cube's measures, stored, referenced and calculated, in lower case. */
    private static java.util.Set<String> measureNames(Cube cube) {
        java.util.Set<String> names = new java.util.HashSet<>();
        java.util.function.Consumer<String> add = n -> {
            if (n != null) {
                names.add(n.toLowerCase(java.util.Locale.ROOT));
            }
        };
        if (cube instanceof PhysicalCube physical) {
            physical.getMeasureGroups().forEach(g -> g.getMeasures().forEach(m -> add.accept(m.getName())));
        }
        if (cube instanceof VirtualCube virtual) {
            virtual.getReferencedMeasures().forEach(m -> add.accept(m.getName()));
            virtual.getReferencedCalculatedMembers().forEach(m -> add.accept(m.getName()));
        }
        cube.getCalculatedMembers().forEach(m -> add.accept(m.getName()));
        return names;
    }

    /** The named sets and KPIs of a cube. */
    private void definitions(AbstractCubeBuilder<?> builder, Cube cube) {
        // the measure a query reads when it names none (RolapCube: defaultMeasure); one the cube does not have is
        // passed over, as ROLAP falls back to the first measure then
        if (cube.getDefaultMeasure() != null && cube.getDefaultMeasure().getName() != null
                && measureNames(cube).contains(cube.getDefaultMeasure().getName().toLowerCase(java.util.Locale.ROOT))) {
            builder.defaultMeasure(cube.getDefaultMeasure().getName());
        }
        for (NamedSet set : cube.getNamedSets()) {
            builder.namedSet(set.getName(), set.getFormula().getBody(), n -> {
                n.displayFolder(set.getDisplayFolder());
                describe(n, set);
            });
        }
        for (Kpi kpi : cube.getKpis()) {
            builder.kpi(kpi.getName(), k -> {
                describe(k, kpi);
                k.value(body(kpi.getValue())).goal(body(kpi.getGoal())).status(body(kpi.getStatus()))
                        .trend(body(kpi.getTrend())).weight(body(kpi.getWeight()))
                        .currentTimeMember(body(kpi.getCurrentTimeMember()))
                        .statusGraphic(kpi.getStatusGraphic()).trendGraphic(kpi.getTrendGraphic())
                        .displayFolder(kpi.getDisplayFolder());
                if (kpi.getParentKpi() != null) {
                    k.parent(kpi.getParentKpi().getName());
                }
            });
        }
    }

    /** The MDX text of a field of the mapping, which is an expression or already text. */
    private static String body(Object field) {
        return field instanceof MdxExpression expression ? expression.getBody()
                : field == null ? null : String.valueOf(field);
    }

    /** Whether a usage of the cube brings in the dimension of a hierarchy. */
    private static boolean usedBy(List<DimensionConnector> connectors, Hierarchy hierarchy) {
        return connectors.stream().anyMatch(connector -> connector.getDimension() != null
                && connector.getDimension().getHierarchies().contains(hierarchy));
    }

    private String hierarchyUniqueName(List<DimensionConnector> connectors, Hierarchy hierarchy) {
        for (DimensionConnector connector : connectors) {
            if (connector.getDimension().getHierarchies().contains(hierarchy)) {
                String usage = usageName(connector);
                // unnamed: the dimension's name, in every usage alike
                String name = unnamed(hierarchy)
                        ? (connector.getDimension().getName() != null ? connector.getDimension().getName()
                                : sharedNames.get(connector.getDimension()))
                        : hierarchy.getName();
                return "[" + usage + "].[" + name + "]";
            }
        }
        throw unsupported("a calculated member belongs to hierarchy " + hierarchy.getName()
                + ", which no dimension of its cube has");
    }

    /** The name a dimension is called by: its own, else the one it was first used under ({@link #calledBy}). */
    private String calledBy(Dimension dimension) {
        if (dimension.getName() != null && !dimension.getName().isBlank()) {
            return dimension.getName();
        }
        String called = calledBy.get(dimension);
        return called != null ? called : sharedNames.get(dimension);
    }

    private static String usageName(DimensionConnector connector) {
        String override = connector.getOverrideDimensionName();
        return override != null && !override.isBlank() ? override : connector.getDimension().getName();
    }

    /** A hierarchy the mapping gives no name, or a blank one, as the ROLAP elements read it. */
    private static boolean unnamed(Hierarchy hierarchy) {
        return hierarchy.getName() == null || hierarchy.getName().isBlank();
    }

    private void dimension(DimensionBuilder builder, Dimension dimension) {
        if (dimension instanceof TimeDimension) {
            builder.time();
        }
        describe(builder, dimension);
        if (!dimension.isVisible()) {
            builder.hidden();
        }
        for (Hierarchy hierarchy : dimension.getHierarchies()) {
            if (!(hierarchy instanceof ExplicitHierarchy) && !(hierarchy instanceof ParentChildHierarchy)) {
                throw unsupported("hierarchy " + hierarchy.getName() + " is neither explicit nor parent-child");
            }
            // a hierarchy without a name is the hierarchy of its dimension, named like it
            String name = unnamed(hierarchy)
                    ? calledBy(dimension)
                    : hierarchy.getName();
            builder.hierarchy(name, h -> {
                describe(h, hierarchy);
                if (!hierarchy.isVisible()) {
                    h.hidden();
                }
                // the member the hierarchy stands at when a query names none (RolapHierarchy: defaultMember)
                if (hierarchy.getDefaultMember() != null && !hierarchy.getDefaultMember().isBlank()) {
                    h.defaultMember(hierarchy.getDefaultMember());
                }
                if (!hierarchy.isHasAll()) {
                    h.noAllMember();
                } else {
                    // ROLAP's default: "All <name>s"
                    // the caption of the all member, when the mapping gives one (RolapHierarchy: allMemberCaption)
                    h.allMember(hierarchy.getAllMemberName() != null ? hierarchy.getAllMemberName()
                            : "All " + name + "s", hierarchy.getAllMemberCaption() == null
                                    || hierarchy.getAllMemberCaption().isBlank() ? null
                                            : hierarchy.getAllMemberCaption());
                    if (hierarchy.getAllLevelName() != null && !hierarchy.getAllLevelName().isBlank()) {
                        h.allLevel(hierarchy.getAllLevelName());
                    }
                }
                if (hierarchy instanceof ParentChildHierarchy parentChild) {
                    h.parentChild();
                    // Mondrian's parentAsLeaf is SSAS NonLeafDataVisible: a parent's own facts stand as its first child
                    if (parentChild.isParentAsLeafEnable()) {
                        h.membersWithDataVisible(parentChild.getParentAsLeafNameFormat());
                    }
                }
                // a hierarchy without a name of its own keeps the dimension's name in every usage, as Analysis
                // Services and Mondrian name it
                // a member reader of its own is code of the relational art; the description has no place for it
                if (hierarchy.getMemberReaderClass() != null && !hierarchy.getMemberReaderClass().isBlank()
                        || !hierarchy.getMemberReaderParameters().isEmpty()) {
                    throw unsupported("hierarchy " + name + " reads its members with " + hierarchy.getMemberReaderClass());
                }
                if (hierarchy.getSource() != null || hierarchy.getPrimaryKey() != null) {
                    // the level whose key tells a row apart (uniqueKeyLevelName): the SQL family reads down to it
                    // without GROUP BY
                    h.rows(new org.eclipse.daanse.olap.metadata.relational.HierarchyRows(relational.source(hierarchy.getSource()),
                            relational.column(hierarchy.getPrimaryKey()), null, hierarchy.getUniqueKeyLevelName()));
                }
                if (hierarchy instanceof ParentChildHierarchy parentChild && parentChild.getParentColumn() != null) {
                    var link = parentChild.getParentChildLink();
                    h.parentColumns(new org.eclipse.daanse.olap.metadata.relational.ParentChildColumns(relational.column(parentChild.getParentColumn()),
                            parentChild.getNullParentValue(), link == null || link.getTable() == null ? null
                                    : new org.eclipse.daanse.olap.metadata.relational.ParentChildColumns.Closure(
                                            (org.eclipse.daanse.olap.metadata.relational.RelationalSource.Table) relational.source(link.getTable()),
                                            relational.column(link.getParentColumn()),
                                            relational.column(link.getChildColumn()))));
                }
                for (Level level : levels(hierarchy)) {
                    h.level(level.getName(), l -> {
                        describe(l, level);
                        if (!level.isVisible()) {
                            l.hidden();
                        }
                        l.kind(levelKind(level));
                        // the kind the catalog declares for the key (columnType): a level of truth values names its
                        // members false/true whatever the column keys them by (tutorial.level.smallintasbooleantype:
                        // smallint 0/1); the SQL family types the key by it before the column's own type (RolapLevel)
                        kindOf(level.getColumnType()).ifPresent(l::keyKind);
                        l.hideMemberIf(hideMember(level));
                        if (level.isUniqueMembers()) {
                            l.uniqueMembers();
                        }
                        // the count the catalog estimates (approxRowCount), taken as ROLAP takes it: digits only
                        // (RolapLevel.loadApproxRowCount); the All member answers CHILDREN_CARDINALITY with it
                        if (level.getApproxRowCount() != null && level.getApproxRowCount().matches("^\\d+$")) {
                            l.approxRowCount(Integer.parseInt(level.getApproxRowCount()));
                        }
                        if (level.getMemberFormatter() != null && level.getMemberFormatter().getRef() != null) {
                            l.memberFormatterNamed(level.getMemberFormatter().getRef());
                        }
                        // an ordinal column orders the members of the level, in its direction (tutorial.level.ordinalcolumns)
                        if (ordinal(level) != null) {
                            if (ordinal(level).getDirection() == org.eclipse.daanse.rolap.mapping.model.database.relational.SortingDirection.DESC) {
                                l.orderedDescending();
                            } else {
                                l.ordered();
                            }
                        }
                        for (MemberProperty property : level.getMemberProperties()) {
                            // the kind the catalog declares for the property's values (propertyType), as RolapLevel
                            // types it; a string where it declares none
                            ValueKind propertyKind = kindOf(property.getPropertyType()).orElse(ValueKind.STRING);
                            String formatter = property.getFormatter() == null ? null : property.getFormatter().getRef();
                            String about = described(property);
                            if (property.isDependsOnLevelValue()) {
                                l.propertyDependingOnLevelValue(property.getName(), propertyKind,
                                        relational.column(property.getColumn()), formatter, about);
                            } else {
                                l.propertyFormattedBy(property.getName(), propertyKind,
                                        relational.column(property.getColumn()), formatter, about);
                            }
                        }
                        if (level.getColumn() != null) {
                            l.columns(org.eclipse.daanse.olap.metadata.relational.LevelColumns.of(relational.column(level.getColumn()),
                                    relational.column(level.getNameColumn()), relational.column(level.getCaptionColumn()),
                                    relational.ordered(level.getOrdinalColumns()),
                                    level.getRelationalSource() instanceof TableSource named ? named.getAlias() : null));
                        }
                    });
                }
            });
        }
    }

    /** When a level hides a member, in the words of the programmatic model. */
    private static HideMember hideMember(Level level) {
        if (level.getHideMemberIf() == null) {
            return HideMember.NEVER;
        }
        return switch (level.getHideMemberIf().getLiteral()) {
        case "IfBlankName" -> HideMember.IF_BLANK_NAME;
        case "IfParentsName" -> HideMember.IF_PARENTS_NAME;
        default -> HideMember.NEVER;
        };
    }

    /** The kind of value the measure was declared with, as far as both models name it alike. */
    private static Optional<ValueKind> measureKind(BaseMeasure measure) {
        return kindOf(measure.getDataType());
    }

    private static Optional<ValueKind> kindOf(org.eclipse.daanse.rolap.mapping.model.database.relational.ColumnInternalDataType type) {
        if (type == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(ValueKind.valueOf(type.getName()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * The drill-through actions of a cube: each attribute as the MDX of its level, or of the level's property, and
     * each measure as [Measures].[name]; an attribute without a level names no column a drill-through can return.
     */
    private void actions(CubeBuilder builder, PhysicalCube cube, List<DimensionConnector> connectors) {
        for (var action : cube.getAction()) {
            if (!(action instanceof org.eclipse.daanse.rolap.mapping.model.olap.cube.action.DrillThroughAction drill)) {
                throw unsupported("action " + action.getName() + " is a " + action.eClass().getName());
            }
            List<String> returns = new ArrayList<>();
            for (var attribute : drill.getDrillThroughAttribute()) {
                if (attribute.getLevel() == null || attribute.getHierarchy() == null) {
                    throw unsupported("drill-through action " + drill.getName() + " returns an attribute without level");
                }
                String level = hierarchyUniqueName(connectors, attribute.getHierarchy()) + ".["
                        + attribute.getLevel().getName() + "]";
                returns.add(attribute.getProperty() == null || attribute.getProperty().isBlank() ? level
                        : level + ".[" + attribute.getProperty() + "]");
            }
            for (BaseMeasure measure : drill.getDrillThroughMeasure()) {
                returns.add("[Measures].[" + measure.getName() + "]");
            }
            builder.drillThrough(drill.getName(), drill.isDefault(), returns.toArray(String[]::new));
        }
    }

    private static LevelKind levelKind(Level level) {
        try {
            return level.getType() == null ? LevelKind.REGULAR : LevelKind.valueOf(level.getType().getName());
        } catch (IllegalArgumentException e) {
            return LevelKind.REGULAR;
        }
    }

    /**
     * The aggregator of the description for a measure of the mapping. Text, n-th value, bits and percentile
     * are the model's own aggregators over ordered values, ordered by the mapping's columns. DuckDB's
     * STRING_AGG drops DISTINCT when the measure orders by columns, and the translation does the same, so the
     * description answers as the SQL renders.
     */
    private AggregatorDef aggregator(BaseMeasure measure) {
        // a measure over a SQL expression keeps it: MeasureDef.column is then a SqlExpressionColumnDef, which the
        // SQL family reads as its expression; a store without SQL declines it itself
        return switch (measure) {
        // as the catalog says it; where DISTINCT and an ORDER BY meet, the art that computes the text decides
        case org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.TextAggMeasure t -> new AggregatorDef.TextAgg(t.isDistinct(),
                t.getSeparator(), t.getCoalesce(), t.getOnOverflowTruncate(), relational.ordered(t.getOrderByColumns()));
        case org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.NthAggMeasure n -> new AggregatorDef.NthValue(((Number) n.getN()).intValue(), n.isIgnoreNulls(),
                relational.ordered(n.getOrderByColumns()));
        case org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.BitAggMeasure b -> new AggregatorDef.BitAgg(
                AggregatorDef.BitAgg.Operation.valueOf(b.getAggType().getName().toUpperCase(java.util.Locale.ROOT)), b.isNot());
        case org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.PercentileMeasure p -> new AggregatorDef.Percentile(p.getPercentile(),
                p.getPercentType() == org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.PercentType.CONT,
                p.getColumn() == null ? null : relational.ordered(List.of(p.getColumn())).get(0));
        case SumMeasure m -> AggregatorDef.Standard.SUM;
        case CountMeasure m -> m.isDistinct() ? AggregatorDef.Standard.DISTINCT_COUNT : AggregatorDef.Standard.COUNT;
        case MinMeasure m -> AggregatorDef.Standard.MIN;
        case MaxMeasure m -> AggregatorDef.Standard.MAX;
        case AvgMeasure m -> AggregatorDef.Standard.AVG;
        case org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.NoneMeasure m -> AggregatorDef.Standard.NONE;
        default -> throw unsupported("measure " + measure.getName() + " is a "
                + measure.eClass().getName());
        };
    }

    private static List<Level> levels(Hierarchy hierarchy) {
        return hierarchy instanceof ParentChildHierarchy parentChild ? List.of(parentChild.getLevel())
                : ((ExplicitHierarchy) hierarchy).getLevels();
    }

    /** The first ordinal column of a level, as ROLAP reads only the first; null without one. */
    private static org.eclipse.daanse.rolap.mapping.model.database.relational.OrderedColumn ordinal(Level level) {
        var columns = level.getOrdinalColumns();
        return columns == null || columns.isEmpty() || columns.get(0).getColumn() == null ? null : columns.get(0);
    }

    /**
     * The standard properties whose type is numeric (olap common StandardProperty, Datatype.TYPE_NUMERIC), by name:
     * this module does not depend on olap common, so the list stands here as the mapping's side of the rule.
     */
    private static final java.util.Set<String> NUMERIC_STANDARD_PROPERTIES = java.util.Set.of("SOLVE_ORDER",
            "MEMBER_ORDINAL", "MEMBER_TYPE", "CHILDREN_CARDINALITY", "PARENT_LEVEL", "PARENT_COUNT", "CELL_ORDINAL",
            "FONT_FLAGS", "VALUE", "DEPTH", "DISPLAY_INFO", "LANGUAGE", "ACTION_TYPE", "DRILLTHROUGH_COUNT",
            "UPDATEABLE");

    /** A property value as MDX: a number for a numeric standard property, a quoted string otherwise. */
    private static String propertyValueAsMdx(String name, String value) {
        if (name != null && NUMERIC_STANDARD_PROPERTIES.contains(name.toUpperCase(java.util.Locale.ROOT))
                && value != null && !value.isBlank()) {
            return value.trim();
        }
        return quoteForMdx(value);
    }

    /** A text as an MDX string literal: in double quotes, a quote inside doubled. */
    private static String quoteForMdx(String text) {
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    private static final System.Logger LOGGER = System.getLogger(MappingConnector.class.getName());

    /**
     * The usages of a cube, the first of each name: a later usage of a name the cube already uses is dropped
     * with a warning, as the ROLAP elements do; the description keeps one usage per name, as Analysis
     * Services does.
     */
    private static List<DimensionConnector> firstOfEachName(String cubeName, List<? extends DimensionConnector> all) {
        java.util.Set<String> names = new java.util.HashSet<>();
        List<DimensionConnector> first = new ArrayList<>();
        for (DimensionConnector connector : all) {
            if (names.add(usageName(connector))) {
                first.add(connector);
            } else {
                LOGGER.log(System.Logger.Level.WARNING,
                        "Cube ''{0}'' uses the dimension name ''{1}'' twice; the second usage is dropped, as Mondrian does",
                        cubeName, usageName(connector));
            }
        }
        return List.copyOf(first);
    }

    private static UnsupportedOperationException unsupported(String what) {
        return new UnsupportedOperationException("The mapping connector does not translate this yet: " + what);
    }

    /**
     * What the programmatic model asks of a catalog and this one does not give. This is not a gap of
     * the translator: there is nothing to translate it into, and saying "not yet" would be untrue.
     *
     * @param what the rule the catalog breaks
     * @return the refusal to throw
     */
    private static UnsupportedOperationException modelRule(String what) {
        return new UnsupportedOperationException("The programmatic model requires " + what);
    }

}
