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
 * What one node's turn in a run of the upgrade step ended with
 */
public enum UpgradeNodeResult {

  /** Its list was written: a permission of its creator's was taken away */
  WRITTEN,

  /**
   * Nothing to write, or nothing the step may write: its list leaves its
   * creator no entry to remove, or 480367 keeps it, or it is gone, moved out
   * of the unit's space, or has no list of its own
   */
  LEFT,

  /**
   * It holds an arrival's or a D-41 restore's record of the retry in the drive
   * it lies in: the retry handles it
   */
  HELD_BY_RETRY,

  /** A read or a write failed: it is left as it is and recorded for the next run */
  FAILED,

  /** The run lost its lock before the node's turn: nothing was written */
  LOCK_LOST

}
