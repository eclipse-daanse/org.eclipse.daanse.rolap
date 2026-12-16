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
package org.eclipse.daanse.rolap.connector.mapping;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.BusinessDomain;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Concept;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Glossary;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Nomenclature;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Taxonomy;
import org.eclipse.daanse.cwm.model.cwm.analysis.businessnomenclature.Term;
import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.Description;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.ModelElement;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.TaggedValue;
import org.eclipse.daanse.cwm.model.cwm.objectmodel.core.util.Packages;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ContainerKind;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.Cube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.VirtualCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.BaseMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.ColumnBaseMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ExplicitHierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.Hierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ParentChildHierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.CalculatedMember;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level;
import org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.xmi.XMLResource;

/**
 * What a catalog's CWM model writes about it, read as {@link CatalogKnowledge}: the business domains, taxonomies and
 * glossaries the catalog holds or imports ({@code analysis.businessnomenclature}), the terms of the glossaries and the
 * concepts of the taxonomies, and the {@code foundation.businessinformation} descriptions in it, a description owned
 * by another as its section. A caption is no knowledge: a description of type {@code caption} is the element's name in
 * a language, which the connector reads as such.
 *
 * <p>What a term, concept or description is about is its {@code modelElement}: a cube, dimension, hierarchy, level or
 * measure of the mapping, named as a query names it, a shared dimension in each cube that uses it; a calculated
 * measure; or the catalog. A column or table is reached through the mapping: what is written about it is about the
 * levels and measures read from the column, the cubes whose facts lie in the table and the dimensions whose
 * hierarchies read it.
 *
 * <p>A term is an abbreviation where it carries the tagged value {@code kind=abbreviation} or lies in a glossary named
 * {@code Abbreviations} or {@code Abkürzungen}. An element is known by its tagged value {@code id}, else its XMI id,
 * else its name, else its kind; a container without {@code id} by its kind, name and language. An id already taken
 * gets a number ({@code note~2}). A term or concept names only terms and concepts of the glossaries and taxonomies
 * read here; a synonym of a synonym stands for the term at the end of the chain. The catalog's tagged value {@code vocabulary.unbound} says what a container counts as that nothing binds
 * ({@link CatalogKnowledge.Unbound}); an unknown value leaves the default. Documents and responsible parties are not
 * read.
 */
public final class MappingKnowledge {

    /** The tag that names an element of the knowledge. */
    public static final String ID = "id";
    /** The tag that marks a synonym as an abbreviation, and its value. */
    public static final String KIND = "kind";
    public static final String ABBREVIATION = "abbreviation";
    /** The tag of a catalog that says what a container no binding reaches counts as. */
    public static final String UNBOUND = "vocabulary.unbound";

    private static final Set<String> ABBREVIATIONS = Set.of("Abbreviations", "Abkürzungen");

    private final Catalog mapping;
    private final CatalogKnowledge.Builder into;
    private final Map<ModelElement, List<Target>> targets = new IdentityHashMap<>();
    private final Map<ModelElement, List<Target>> readFrom = new IdentityHashMap<>();
    /** The id of each element read, and the ids given. */
    private final Map<ModelElement, String> ids = new IdentityHashMap<>();
    private final Set<String> taken = new HashSet<>();
    /** The domains, glossaries and taxonomies read, and the terms and concepts they hold. */
    private final Set<ModelElement> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<ModelElement> held = Collections.newSetFromMap(new IdentityHashMap<>());

    private MappingKnowledge(Catalog mapping, CatalogKnowledge.Builder into) {
        this.mapping = mapping;
        this.into = into;
    }

    /** The knowledge the catalog's model holds. */
    public static CatalogKnowledge of(Catalog mapping) {
        CatalogKnowledge.Builder builder = new CatalogKnowledge.Builder();
        read(mapping, builder);
        return builder.build();
    }

    /** Reads the knowledge the catalog's model holds into the builder. */
    public static void read(Catalog mapping, CatalogKnowledge.Builder into) {
        MappingKnowledge reading = new MappingKnowledge(mapping, into);
        reading.name();
        reading.read();
    }

    /** The elements of the mapping by the targets a query names them with, and the columns and tables they read. */
    private void name() {
        add(targets, mapping, Target.catalog(mapping.getName()));
        for (Cube cube : Packages.available(mapping, Cube.class)) {
            String name = cube.getName();
            add(targets, cube, Target.cube(name));
            List<DimensionConnector> connectors = cube instanceof PhysicalCube physical
                    ? physical.getDimensionConnectors()
                    : cube instanceof VirtualCube virtual ? virtual.getDimensionConnectors() : List.of();
            Set<String> usages = new LinkedHashSet<>();
            for (DimensionConnector connector : connectors) {
                if (connector.getDimension() == null || !usages.add(usage(connector))) {
                    // the connector drops a second usage of a name; it names nothing
                    continue;
                }
                dimension(name, connector);
            }
            if (cube instanceof PhysicalCube physical) {
                if (physical.getSource() instanceof TableSource table) {
                    add(readFrom, table.getTable(), Target.cube(name));
                }
                for (MeasureGroup group : physical.getMeasureGroups()) {
                    for (BaseMeasure measure : group.getMeasures()) {
                        Target target = Target.in(name, ElementType.MEASURE, "[Measures].[" + measure.getName() + "]");
                        add(targets, measure, target);
                        if (measure instanceof ColumnBaseMeasure stored) {
                            add(readFrom, stored.getColumn(), target);
                        }
                    }
                }
            } else if (cube instanceof VirtualCube virtual) {
                for (BaseMeasure measure : virtual.getReferencedMeasures()) {
                    add(targets, measure, Target.in(name, ElementType.MEASURE, "[Measures].[" + measure.getName()
                            + "]"));
                }
            }
            for (CalculatedMember calculated : cube.getCalculatedMembers()) {
                if (calculated.getHierarchy() == null) {
                    add(targets, calculated, Target.in(name, ElementType.CALCULATED_MEMBER,
                            "[Measures].[" + calculated.getName() + "]"));
                }
            }
        }
    }

    /** A dimension as a cube uses it, with its hierarchies and levels, named as the connector names them. */
    private void dimension(String cube, DimensionConnector connector) {
        String usage = usage(connector);
        Target dimension = Target.in(cube, ElementType.DIMENSION, "[" + usage + "]");
        add(targets, connector, dimension);
        add(targets, connector.getDimension(), dimension);
        for (Hierarchy hierarchy : connector.getDimension().getHierarchies()) {
            // a hierarchy without a name shows under the name of its usage
            String name = hierarchy.getName() == null || hierarchy.getName().isBlank() ? usage : hierarchy.getName();
            String unique = "[" + usage + "].[" + name + "]";
            add(targets, hierarchy, Target.in(cube, ElementType.HIERARCHY, unique));
            if (hierarchy.getSource() instanceof TableSource table) {
                add(readFrom, table.getTable(), dimension);
            }
            List<Level> levels = hierarchy instanceof ParentChildHierarchy parentChild
                    ? parentChild.getLevel() == null ? List.of() : List.of(parentChild.getLevel())
                    : hierarchy instanceof ExplicitHierarchy explicit ? explicit.getLevels() : List.of();
            for (Level level : levels) {
                Target target = Target.in(cube, ElementType.LEVEL, unique + ".[" + level.getName() + "]");
                add(targets, level, target);
                add(readFrom, level.getColumn(), target);
                add(readFrom, level.getNameColumn(), target);
            }
        }
    }

    private static String usage(DimensionConnector connector) {
        String override = connector.getOverrideDimensionName();
        return override != null && !override.isBlank() ? override : connector.getDimension().getName();
    }

    private void read() {
        List<Containing> found = new ArrayList<>();
        for (BusinessDomain domain : Packages.available(mapping, BusinessDomain.class)) {
            if (seen.add(domain)) {
                found.add(new Containing(domain, null, null));
                for (ModelElement owned : domain.getOwnedElement()) {
                    if (owned instanceof Nomenclature nomenclature) {
                        collect(nomenclature, domain, null, found);
                    }
                }
            }
        }
        for (Nomenclature nomenclature : Packages.available(mapping, Nomenclature.class)) {
            collect(nomenclature, null, null, found);
        }
        found.forEach(this::container);
        for (Description description : descriptions()) {
            description(description, null, 0);
        }
        mapping.getTaggedValue().stream().filter(t -> UNBOUND.equals(t.getTag())).map(TaggedValue::getValue)
                .filter(v -> v != null).map(v -> v.trim().toUpperCase(Locale.ROOT)).findFirst()
                .flatMap(v -> Arrays.stream(CatalogKnowledge.Unbound.values())
                        .filter(u -> u.name().equals(v)).findFirst())
                .ifPresent(into::unbound);
    }

    /** A domain, glossary or taxonomy to read, the container around it and, for a taxonomy, its path. */
    private record Containing(ModelElement container, ModelElement parent, String path) {
    }

    /** A glossary or taxonomy and those inside it, each once; their terms and concepts may be named by others. */
    private void collect(Nomenclature nomenclature, ModelElement parent, String path, List<Containing> found) {
        if (!(nomenclature instanceof Glossary || nomenclature instanceof Taxonomy) || !seen.add(nomenclature)) {
            return;
        }
        String inner = nomenclature instanceof Taxonomy
                ? path == null ? nomenclature.getName() : path + "/" + nomenclature.getName()
                : null;
        found.add(new Containing(nomenclature, parent, inner));
        for (ModelElement owned : nomenclature.getOwnedElement()) {
            if (owned instanceof Term || owned instanceof Concept) {
                held.add(owned);
            }
        }
        List<? extends Nomenclature> inside = nomenclature instanceof Glossary glossary ? glossary.getSubglossary()
                : ((Taxonomy) nomenclature).getSubtaxonomy();
        for (Nomenclature sub : List.copyOf(inside)) {
            collect(sub, nomenclature, inner, found);
        }
    }

    /**
     * The descriptions that are no section of another: the catalog's own and those of its model, wherever they lie
     * (in the catalog's file, the catalog and the packages it imports, such as its schemas), but for captions.
     */
    private List<Description> descriptions() {
        Set<Description> found = new LinkedHashSet<>(Packages.available(mapping, Description.class));
        Set<EObject> roots = new LinkedHashSet<>();
        if (mapping.eResource() != null) {
            roots.addAll(mapping.eResource().getContents());
        }
        roots.add(mapping);
        roots.addAll(mapping.getImportedElement());
        for (EObject root : roots) {
            if (root instanceof Description description) {
                found.add(description);
            }
            for (var all = root.eAllContents(); all.hasNext();) {
                EObject next = all.next();
                if (next instanceof Description description) {
                    found.add(description);
                    // its sections are read with it
                    all.prune();
                }
            }
        }
        return found.stream().filter(d -> !(d.eContainer() instanceof Description))
                .filter(d -> !CwmHelper.TYPE_CAPTION.equals(d.getType())).toList();
    }

    private void container(Containing containing) {
        ModelElement element = containing.container();
        String parent = containing.parent() == null ? null : containerId(containing.parent());
        if (element instanceof BusinessDomain) {
            into.container(new CatalogKnowledge.Container(containerId(element), ContainerKind.DOMAIN,
                    element.getName(), null, parent, List.of()));
        } else if (element instanceof Glossary glossary) {
            List<Term> terms = glossary.getOwnedElement().stream().filter(Term.class::isInstance)
                    .map(Term.class::cast).toList();
            into.container(new CatalogKnowledge.Container(containerId(glossary), ContainerKind.GLOSSARY,
                    glossary.getName(), glossary.getLanguage(), parent, terms.stream().map(this::id).toList()));
            boolean abbreviations = ABBREVIATIONS.contains(glossary.getName());
            for (Term term : terms) {
                String id = id(term);
                into.term(new CatalogKnowledge.Term(id, term.getName(), glossary.getLanguage(), glossary.getName(),
                        term.getDefinition(), term.getExample(), term.getUsage(),
                        preferred(term),
                        abbreviations || tagged(term, KIND, ABBREVIATION), read(term.getNarrowerTerm()),
                        read(term.getRelatedTerm()), read(term.getConcept())));
                about(id, term.getModelElement());
            }
        } else if (element instanceof Taxonomy taxonomy) {
            List<Concept> concepts = taxonomy.getOwnedElement().stream().filter(Concept.class::isInstance)
                    .map(Concept.class::cast).toList();
            into.container(new CatalogKnowledge.Container(containerId(taxonomy), ContainerKind.TAXONOMY,
                    taxonomy.getName(), null, parent, concepts.stream().map(this::id).toList()));
            for (Concept concept : concepts) {
                String id = id(concept);
                into.concept(new CatalogKnowledge.Concept(id, concept.getName(), concept.getDefinition(),
                        concept.getExample(), concept.getUsage(), containing.path(),
                        read(concept.getRelatedConcept())));
                about(id, concept.getModelElement());
            }
        }
    }

    /** A description and, in their order, its sections. */
    private void description(Description description, String parent, int ordinal) {
        String id = id(description);
        into.description(new CatalogKnowledge.Description(id, parent, ordinal, description.getName(),
                description.getType(), description.getLanguage(), description.getBody(),
                read(description.getModelElement())));
        about(id, description.getModelElement());
        int section = 0;
        for (ModelElement owned : description.getOwnedElement()) {
            if (owned instanceof Description inner) {
                description(inner, id, ++section);
            }
        }
    }

    /**
     * The term a synonym stands for: its preferred term, followed through synonyms of synonyms to one that is none,
     * where that one is read here.
     */
    private String preferred(Term term) {
        Set<Term> walked = Collections.newSetFromMap(new IdentityHashMap<>());
        Term preferred = term.getPreferredTerm();
        while (preferred != null && preferred.getPreferredTerm() != null && walked.add(preferred)) {
            preferred = preferred.getPreferredTerm();
        }
        return preferred != null && preferred.getPreferredTerm() == null && held.contains(preferred) ? id(preferred)
                : null;
    }

    /** The ids of those of the elements that are terms or concepts read here. */
    private List<String> read(List<? extends ModelElement> elements) {
        return elements.stream().filter(held::contains).map(this::id).toList();
    }

    private void about(String id, List<? extends ModelElement> elements) {
        for (ModelElement element : elements) {
            for (Target target : targets.getOrDefault(element, List.of())) {
                into.about(id, target);
            }
            for (Target through : readFrom.getOrDefault(element, List.of())) {
                into.throughItsMapping(id, through);
            }
        }
    }

    private static void add(Map<ModelElement, List<Target>> map, ModelElement element, Target target) {
        if (element == null) {
            return;
        }
        List<Target> list = map.computeIfAbsent(element, e -> new ArrayList<>());
        if (!list.contains(target)) {
            list.add(target);
        }
    }

    private static boolean tagged(ModelElement element, String tag, String value) {
        return element.getTaggedValue().stream().anyMatch(t -> tag.equals(t.getTag()) && value.equals(t.getValue()));
    }

    private static String tag(ModelElement element, String tag) {
        return element.getTaggedValue().stream().filter(t -> tag.equals(t.getTag())).map(TaggedValue::getValue)
                .findFirst().orElse(null);
    }

    /** An element of the knowledge by its tagged value {@code id}, else its XMI id, else its name; once, unique. */
    private String id(ModelElement element) {
        return ids.computeIfAbsent(element, e -> {
            String tagged = tag(e, ID);
            if (tagged != null) {
                return unique(tagged, e);
            }
            if (e.eResource() instanceof XMLResource resource && resource.getID(e) != null) {
                return unique(resource.getID(e), e);
            }
            return unique(e.getName(), e);
        });
    }

    /** A container by its tagged value {@code id}, else its kind, name and language; once, unique. */
    private String containerId(ModelElement container) {
        return ids.computeIfAbsent(container, e -> {
            String tagged = tag(e, ID);
            if (tagged != null) {
                return unique(tagged, e);
            }
            return unique(e.eClass().getName().toLowerCase(Locale.ROOT) + ":" + e.getName()
                    + (e instanceof Glossary glossary && glossary.getLanguage() != null
                            ? ":" + glossary.getLanguage() : ""), e);
        });
    }

    /** The id an element wants, or its kind where it wants none; a number added where another element has it. */
    private String unique(String wanted, ModelElement element) {
        String base = wanted == null || wanted.isBlank() ? element.eClass().getName().toLowerCase(Locale.ROOT)
                : wanted;
        String id = base;
        for (int n = 2; !taken.add(id); n++) {
            id = base + "~" + n;
        }
        return id;
    }
}
