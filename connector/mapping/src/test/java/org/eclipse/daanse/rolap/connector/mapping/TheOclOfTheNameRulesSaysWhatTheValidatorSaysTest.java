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

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.daanse.olap.metadata.Compatibility;
import org.eclipse.daanse.olap.metadata.NameRules;
import org.eclipse.daanse.rolap.mapping.model.RolapMappingPackage;
import org.eclipse.daanse.rolap.mapping.model.access.common.CommonFactory;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.action.ActionFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.impl.EPackageRegistryImpl;
import org.eclipse.ocl.OCLInput;
import org.eclipse.ocl.ecore.Constraint;
import org.eclipse.ocl.ecore.EcoreEnvironmentFactory;
import org.eclipse.ocl.ecore.OCL;
import org.junit.jupiter.api.Test;

/**
 * The rules for names stand twice: as Java ({@code NameRules}, which the description validator runs) and as OCL (the
 * Complete OCL document {@code rolap-mapping-names.ocl}, which an editor with OCL loads beside a mapping). Classic
 * Eclipse OCL reads the document and judges a mapping object of every kind under a set of names; the Java rules judge
 * the same name of the same kind. Both say the same, class by class: A for every catalog, B for a catalog meant for
 * Analysis Services, C the remarks.
 */
class TheOclOfTheNameRulesSaysWhatTheValidatorSaysTest {

    private static final Path DOCUMENT = Path.of(
            "src/main/resources/org/eclipse/daanse/rolap/connector/mapping/rolap-mapping-names.ocl");

    private static final Set<String> CLASS_A = Set.of("NameNotBlank", "NameNoEdgeBlank", "NameNoControlChar");
    private static final Set<String> CLASS_C = Set.of("NameHasDot", "NameHasBracket");

    private static final List<String> NAMES = List.of("Amount", " Amount", "Amount ", "Am\u0001ount", "Am\tount", "",
            "Percentile disc 0.25", "Age (groups)", "Format #,##0", "a/b", "Amo]unt", "CON", "com3", "Clock$",
            "C".repeat(100), "C".repeat(101), "Key", "(All)", "Writeback Decimal + Comment", "IIF([M]>10,5,10)");

    /** A mapping object of one kind, how its name is set, and how the Java rules see it. */
    private record Kind(String what, Supplier<EObject> create, String feature, NameRules.Kind java, boolean classA,
            boolean mdx) {
    }

    private static final List<Kind> KINDS = List.of(
            new Kind("catalog", CatalogFactory.eINSTANCE::createCatalog, "name", NameRules.Kind.CATALOG, true, false),
            new Kind("cube", CubeFactory.eINSTANCE::createPhysicalCube, "name", NameRules.Kind.OTHER, true, false),
            new Kind("dimension", DimensionFactory.eINSTANCE::createStandardDimension, "name",
                    NameRules.Kind.DIMENSION, true, false),
            new Kind("hierarchy", HierarchyFactory.eINSTANCE::createExplicitHierarchy, "name",
                    NameRules.Kind.HIERARCHY, true, false),
            new Kind("level", LevelFactory.eINSTANCE::createLevel, "name", NameRules.Kind.LEVEL, true, false),
            new Kind("measure", MeasureFactory.eINSTANCE::createSumMeasure, "name", NameRules.Kind.OTHER, true, false),
            new Kind("KPI", CubeFactory.eINSTANCE::createKpi, "name", NameRules.Kind.OTHER, true, false),
            new Kind("role", CommonFactory.eINSTANCE::createAccessRole, "name", NameRules.Kind.OTHER, true, false),
            new Kind("action", ActionFactory.eINSTANCE::createDrillThroughAction, "name", NameRules.Kind.OTHER, true,
                    false),
            // the validator checks the name of a member property and a measure group only under the profile
            new Kind("member property", LevelFactory.eINSTANCE::createMemberProperty, "name",
                    NameRules.Kind.MEMBER_PROPERTY, false, false),
            new Kind("measure group", CubeFactory.eINSTANCE::createMeasureGroup, "name", NameRules.Kind.OTHER, false,
                    false),
            // a usage's name is its override name; the document has a rule of the profile for it, no other
            new Kind("usage", DimensionFactory.eINSTANCE::createDimensionConnector, "overrideDimensionName",
                    NameRules.Kind.DIMENSION, false, false),
            new Kind("calculated member", LevelFactory.eINSTANCE::createCalculatedMember, "name", null, false, true),
            new Kind("named set", DimensionFactory.eINSTANCE::createNamedSet, "name", null, false, true));

    @Test
    void everyRuleOfTheDocumentJudgesAsTheValidatorJudges() throws Exception {
        OCL ocl = ocl();
        List<Constraint> constraints = constraints(ocl);
        assertThat(constraints).extracting(Constraint::getName).contains("NameNotBlank", "NameNoEdgeBlank",
                "NameNoControlChar", "NameLength", "NameNoReservedDevice", "NameCharsLevel", "NameCharsHierarchy",
                "NameCharsDimension", "UsageName", "NameCharsOther", "MemberPropertyNotRowsetColumn",
                "NameHasDot", "NameHasBracket");
        List<String> disagreements = new ArrayList<>();
        for (Kind kind : KINDS) {
            for (String name : NAMES) {
                EObject object = kind.create().get();
                EStructuralFeature feature = object.eClass().getEStructuralFeature(kind.feature());
                object.eSet(feature, name);
                boolean a = false;
                boolean b = false;
                boolean c = false;
                for (Constraint constraint : constraints) {
                    EClassifier context = (EClassifier) constraint.getConstrainedElements().get(0);
                    if (!context.isInstance(object) || ocl.createQuery(constraint).check(object)) {
                        continue;
                    }
                    if (CLASS_A.contains(constraint.getName())) {
                        a = true;
                    } else if (CLASS_C.contains(constraint.getName())) {
                        c = true;
                    } else {
                        b = true;
                    }
                }
                boolean javaA = kind.classA() ? NameRules.objectName(name) != null
                        : kind.mdx() && NameRules.mdxName(name) != null;
                boolean javaB = kind.java() != null
                        && NameRules.underProfile(kind.java(), name, Compatibility.SSAS_MULTIDIMENSIONAL) != null;
                boolean javaC = kind.java() != null && !kind.what().equals("usage") && NameRules.remark(name) != null;
                if (a != javaA || b != javaB || c != javaC) {
                    disagreements.add(kind.what() + " '" + name + "': OCL A=" + a + " B=" + b + " C=" + c
                            + ", Java A=" + javaA + " B=" + javaB + " C=" + javaC);
                }
            }
        }
        assertThat(disagreements).isEmpty();
    }

    private static OCL ocl() {
        EPackage.Registry registry = new EPackageRegistryImpl();
        registry.put(RolapMappingPackage.eINSTANCE.getNsURI(), RolapMappingPackage.eINSTANCE);
        return OCL.newInstance(new EcoreEnvironmentFactory(registry));
    }

    /** The invariants of the document; classic OCL reads no import, the package is found by its name. */
    private static List<Constraint> constraints(OCL ocl) throws Exception {
        String document = Files.readString(DOCUMENT, StandardCharsets.UTF_8).lines()
                .filter(line -> !line.startsWith("import ")).reduce("", (x, y) -> x + y + "\n");
        return ocl.parse(new OCLInput(document));
    }
}
