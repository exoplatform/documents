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
 * What one recorded node's turn in a run of the arrival retry ended with
 */
public enum NodeRetryResult {

  /** Its records read at its turn are handled and removed */
  HANDLED,

  /**
   * Its creator's entry is handled, its merge waits on an ancestor still
   * recorded: it stays recorded, and the run tries it again once that
   * ancestor is handled
   */
  MERGE_DEFERRED,

  /** It stays recorded for the next run */
  LEFT_RECORDED

}
