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
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.common.binding;
import org.eclipse.daanse.rolap.common.nativize.RolapNativeRegistry;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.olap.api.element.Cube;
import java.util.List;
import org.eclipse.daanse.olap.util.ByteString;
import org.eclipse.daanse.rolap.common.star.RolapStarRegistry;

/**
 * The catalog in the SQL family: its stars and the content checksum segments are keyed by. Read through
 * {@link Star#of(org.eclipse.daanse.olap.api.element.Catalog)}.
 */
public interface StarCatalogBinding {

    /** The stars of the catalog's cubes, by fact table. */
    RolapStarRegistry starRegistry();

    /** The catalog's cubes whose facts are in the given star. */
    List<? extends Cube> cubesWithStar(RolapStar star);

    /** The native evaluators of the catalog (cross join, filter, top count) and their switches. */
    RolapNativeRegistry nativeRegistry();

    /** The checksum of the catalog's content: catalogs of equal content share segments. */
    ByteString checksum();
}
