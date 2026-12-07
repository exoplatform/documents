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
 * How the retry of a failed arrival handles a node, from its records
 */
public enum ArrivalRetryPlanKind {

  /**
   * The records are folded from the list the first of them started from, or
   * from the list another writer left before a later one, and the result
   * written while the node's list is still the one the last failure left
   */
  FOLD,

  /**
   * The node's current list is tested as a list saved since (it gives the
   * space's managers every right) or not, and handled by 480367's rule or
   * #28c's: the last record left no list to start from or to compare with
   */
  CURRENT_LIST_TEST,

  /**
   * The first record that holds a starting list, from the last one whose
   * list another writer changed when there is one, is a version restore of a
   * document that read its parent's list: the node's own list is taken away,
   * while it is still the one the last failure left
   */
  DROP_OWN_LIST

}
