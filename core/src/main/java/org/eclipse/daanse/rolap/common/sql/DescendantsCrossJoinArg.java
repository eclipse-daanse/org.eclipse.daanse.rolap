/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2004-2005 TONBELLER AG
 * Copyright (C) 2006-2017 Hitachi Vantara and others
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


package org.eclipse.daanse.rolap.common.sql;

import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;


/**
 * Represents one of:
 *
 * Level.Members:  member == null and level != null
 * Member.Children: member != null and level =
 *     member.getLevel().getChildLevel()
 * Member.Descendants: member != null and level == some level below
 *     member.getLevel()
 *
 */
public class DescendantsCrossJoinArg implements CrossJoinArg {
    Member member;
    Level level;

    public DescendantsCrossJoinArg(Level level, Member member) {
        this.level = level;
        this.member = member;
    }

    @Override
	public Level getLevel() {
        return level;
    }

    @Override
	public List<Member> getMembers() {
        if (member == null) {
            return null;
        }
        final List<Member> list = new ArrayList<>();
        list.add(member);
        return list;
    }

    @Override
	public boolean isPreferInterpreter(boolean joinArg) {
        return false;
    }

    @Override
	public boolean equals(Object obj) {
        if (!(obj instanceof DescendantsCrossJoinArg that)) {
            return false;
        }
        if (!Objects.equals(this.level, that.level)) {
            return false;
        }
        return Objects.equals(this.member, that.member);
    }

    @Override
	public int hashCode() {
        int c = 1;
        if (level != null) {
            c = level.hashCode();
        }
        if (member != null) {
            c = 31 * c + member.hashCode();
        }
        return c;
    }
}
