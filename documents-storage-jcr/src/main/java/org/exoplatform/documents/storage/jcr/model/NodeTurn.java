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

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/**
 * One recorded node's turn in a run of the arrival retry.
 *
 * @param node the node as read at its turn
 * @param plan what its records fold into
 * @param keptBySpace D-41's test in its space
 * @param waitedAncestors the kept ancestors still recorded whose entries its
 *          merge waits on
 * @param mergeDeferred set when a merge was deferred and the creator's entry
 *          handled: the node stays recorded
 */
public record NodeTurn(RecordedNode node,
                       ArrivalRetryPlan plan,
                       Predicate<Map<String, List<String>>> keptBySpace,
                       Set<String> waitedAncestors,
                       AtomicBoolean mergeDeferred) {

  public NodeTurn(RecordedNode node,
                  ArrivalRetryPlan plan,
                  Predicate<Map<String, List<String>>> keptBySpace,
                  Set<String> waitedAncestors) {
    this(node, plan, keptBySpace, waitedAncestors, new AtomicBoolean());
  }

}
