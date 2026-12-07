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
package org.exoplatform.documents.storage.jcr.constant;

/**
 * How a run of the upgrade step that removes the creators' own access from
 * the space documents ended (55581, The upgrade step (TR-U4))
 */
public enum CreatorAccessUpgradeRunStatus {

  /**
   * An earlier run completed every unit: this one found the completion marker
   * and wrote nothing
   */
  ALREADY_COMPLETED,

  /** Every unit is done: the completion marker replaced the progress */
  COMPLETED,

  /**
   * The walk reached every unit, but a node failed, a selection could not be
   * read or a reindex was not queued: the progress keeps them for the next run
   */
  FAILED,

  /** Another run holds the lock: this one wrote nothing */
  LOCK_HELD,

  /**
   * The run lost its lock on the way, to its expiry, a node start's lock sweep
   * or another run: it stopped, writing nothing after it, and left the lock as
   * it is
   */
  LOCK_LOST

}
