/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.exoplatform.documents.storage.jcr.model;

import java.util.Set;

/**
 * The progress of one unit of the upgrade step: a space's drive, or the trash
 * and the quarantine as one unit (55581, The upgrade step (TR-U4), R18-8).
 *
 * @param walked whether the unit's walk reached its end
 * @param failedIds the nodes that walk, or a later run's retry of them, left
 *          as they were by a failure
 * @param reindexed whether the unit's reindex was queued after it
 */
public record UpgradeUnitProgress(boolean walked, Set<String> failedIds, boolean reindexed) {

  /** A unit listed and not walked yet, or whose walk did not reach its end */
  public static final UpgradeUnitProgress NOT_WALKED = new UpgradeUnitProgress(false, Set.of(), false);

  /** A unit there is nothing to do in */
  public static final UpgradeUnitProgress DONE       = new UpgradeUnitProgress(true, Set.of(), true);

  public UpgradeUnitProgress {
    failedIds = Set.copyOf(failedIds);
  }

  /**
   * @return true for a unit walked to its end with no failed node and its
   *         reindex queued, which a later run leaves as it is
   */
  public boolean isDone() {
    return walked && failedIds.isEmpty() && reindexed;
  }

}
