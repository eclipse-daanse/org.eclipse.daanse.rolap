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


import java.util.ArrayList;
import java.util.List;

import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.DimensionType;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.element.HierarchyBase;

import org.eclipse.daanse.rolap.mapping.model.provider.util.CwmHelper;
import org.eclipse.daanse.cwm.model.cwm.foundation.businessinformation.util.Descriptions;
/**
 * RolapCubeDimension wraps a RolapDimension for a specific Cube.
 *
 * @author Will Gorman, 19 October 2007
 */
public class RolapCubeDimension extends RolapDimension {

    RolapCube cube;

    RolapDimension rolapDimension;
    int cubeOrdinal;
    org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector xmlDimension;

    /**
     * Creates a RolapCubeDimension.
     *
     * @param cube Cube
     * @param rolapDim Dimension wrapped by this dimension
     * @param cubeDim XML element definition
     * @param name Name of dimension
     * @param cubeOrdinal Ordinal of dimension within cube
     * @param hierarchyList hierarchyList
     */
    public RolapCubeDimension(
        RolapCube cube,
        RolapDimension rolapDim,
        org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector cubeDim,
        String name,
        int cubeOrdinal,
        List<RolapHierarchy> hierarchyList)
    {
        super(
            null,
            name,
            cubeDim.getOverrideDimensionName() != null
                ? cubeDim.getOverrideDimensionName()
                : rolapDim.getCaption(),
            cubeDim.isVisible(),
            cubeDim.getDimension() != null
                ? Descriptions.localizedBody(cubeDim.getDimension(), CwmHelper.TYPE_DOCUMENTATION, null).orElse(null)
                : rolapDim.getDescription(),
            null,
            cubeDim.getDimension() != null && RolapMetaData.createMetaData(cubeDim.getDimension()).size() > 0
                ? RolapMetaData.createMetaData(cubeDim.getDimension())
                : rolapDim.getMetaData());
        this.xmlDimension = cubeDim;
        this.rolapDimension = rolapDim;
        this.cubeOrdinal = cubeOrdinal;
        this.cube = cube;
        this.caption = cubeDim.getOverrideDimensionName();

        // create new hierarchies
        hierarchies = new ArrayList<>();

        RolapCube factCube = null;
        if (cube instanceof RolapVirtualCube) {
          factCube = lookupFactCube(cubeDim, cube.getCatalog());
        }
        for (Hierarchy h : rolapDim.getHierarchies()) {
            final RolapCubeHierarchy cubeHierarchy =
                new RolapCubeHierarchy(
                    this,
                    cubeDim,
                    (RolapHierarchy) h,
                    usageSubName((RolapHierarchy) h),
                    hierarchyList.size(),
                    factCube);
            hierarchies.add(cubeHierarchy);
            hierarchyList.add(cubeHierarchy);
        }
    }

    /**
     * The name of a hierarchy in this usage: an unnamed hierarchy of the mapping is named after the shared dimension
     * it belongs to, in every usage alike, as SSAS names the hierarchies of a renamed usage after the database
     * dimension ([Ship Date].[Date]) and Mondrian 3 and 4 name them: [Employees].[Employee],
     * [Time2].[Time]. The shared hierarchy took the name of the first usage that loaded it before.
     */
    private String usageSubName(RolapHierarchy hierarchy) {
        if (hierarchy.getHierarchyMapping() != null
            && org.eclipse.daanse.olap.common.Util.isEmpty(hierarchy.getHierarchyMapping().getName())
            && xmlDimension.getDimension() != null
            && !org.eclipse.daanse.olap.common.Util.isEmpty(xmlDimension.getDimension().getName())) {
            return xmlDimension.getDimension().getName();
        }
        return ((HierarchyBase) hierarchy).getSubName();
    }

    public RolapCube lookupFactCube(
    		org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector cubeDim, RolapCatalog schema)
    {

      if (cubeDim.getPhysicalCube() != null && cubeDim.getPhysicalCube().getName() != null) {
          return schema.lookupCube(cubeDim.getPhysicalCube());
      }
      return null;
    }

    /**
     * Whether this dimension is the facts themselves: every hierarchy reads its members from the fact table of its
     * cube, having no table of its own. In a joined cube it is what it is in the cubes it is taken from.
     */
    @Override
    public boolean isFactDimension() {
        if (isMeasures() || getHierarchies().isEmpty()) {
            return false;
        }
        if (cube instanceof RolapVirtualCube) {
            List<RolapCubeDimension> uses = new java.util.ArrayList<>();
            for (RolapCube base : cube.getBaseCubes()) {
                for (org.eclipse.daanse.olap.api.element.Dimension own : base.getDimensions()) {
                    if (own.getUniqueName().equals(getUniqueName()) && own instanceof RolapCubeDimension use) {
                        uses.add(use);
                    }
                }
            }
            return !uses.isEmpty() && uses.stream().allMatch(RolapCubeDimension::isFactDimension);
        }
        return getHierarchies().stream()
                .allMatch(hierarchy -> hierarchy instanceof RolapCubeHierarchy own && own.isUsingCubeFact());
    }

    public RolapCube getCube() {
        return cube;
    }

    @Override
	public Catalog getCatalog() {
        return rolapDimension.getCatalog();
    }

    // this method should eventually replace the call below
    public int getOrdinal() {
        return cubeOrdinal;
    }

    @Override
	public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof RolapCubeDimension that)) {
            return false;
        }

        if (!cube.equalsOlapElement(that.cube)) {
            return false;
        }
        return getUniqueName().equals(that.getUniqueName());
    }

    @Override
    public int hashCode() {
        return super.hashCode();
    }

    @Override
	RolapCubeHierarchy newHierarchy(
        String subName, boolean hasAll, RolapHierarchy closureFor)
    {
        throw new UnsupportedOperationException();
    }

    @Override
	public String getCaption() {
        if (caption != null) {
            return caption;
        }
        return this.name;
    }

    @Override
	public void setCaption(String caption) {
        throw new UnsupportedOperationException();
    }

    @Override
	public DimensionType getDimensionType() {
        return rolapDimension.getDimensionType();
    }

    public org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector getDimensionConnector() {
        return xmlDimension;
    }

}
