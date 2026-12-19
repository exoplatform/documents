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
 *
*/
package org.exoplatform.documents.storage.jcr.util;

import java.util.function.Predicate;

import javax.jcr.Node;
import javax.jcr.RepositoryException;

/**
 * What a download walk decides on the nodes it reads: {@link #test} on the
 * target of each shortcut it meets, a target it accepts being left out, and
 * {@link #enter} on each node it enters, a folder or a document, a shortcut's
 * target included, before it walks or copies it.
 */
@FunctionalInterface
public interface DownloadWalkFilter extends Predicate<Node> {

  /**
   * Decides a node the walk enters, before it walks or copies it; this one
   * decides nothing.
   *
   * @param node a folder or a document of the walk
   * @throws RepositoryException when the node cannot be decided: the walk
   *           ends
   */
  default void enter(Node node) throws RepositoryException {
    // nothing to decide
  }

}
