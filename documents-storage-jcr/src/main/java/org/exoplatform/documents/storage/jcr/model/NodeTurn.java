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
 * @param waitedAncestors the folders its records name whose merge waits: a
 *          kept ancestor still recorded, or a folder below which an ancestor
 *          the restore could not decide is still recorded
 * @param nearerFolders the folders its records name replaced by a nearer
 *          ancestor whose handling succeeded this run without deferring its
 *          merge, with its {@code keptApplied} set, whose entries it takes
 * @param keptAccessCounts true when its records hold a restore from the trash
 *          or the quarantine: its verdicts count the access it keeps for that
 *          restore, which the Recycle Bin's restore gives back after it, but
 *          on the paths {@code DocumentArrivalHandler} names
 * @param mergeDeferred set when a merge was deferred and the creator's entry
 *          handled: the node stays recorded
 * @param keptApplied set when the turn's own handling of the node ends
 *          written or unchanged with a 480367 step among the steps it
 *          applied: a step the space keeping the node gives, or one a
 *          restore named as back to its own drive gives
 *          whatever the list; a turn rewritten without its merges, its
 *          folder gone, leaves it unset
 */
public record NodeTurn(RecordedNode node,
                       ArrivalRetryPlan plan,
                       Predicate<Map<String, List<String>>> keptBySpace,
                       Set<String> waitedAncestors,
                       Map<String, String> nearerFolders,
                       boolean keptAccessCounts,
                       AtomicBoolean mergeDeferred,
                       AtomicBoolean keptApplied) {

  public NodeTurn(RecordedNode node,
                  ArrivalRetryPlan plan,
                  Predicate<Map<String, List<String>>> keptBySpace,
                  Set<String> waitedAncestors,
                  Map<String, String> nearerFolders,
                  boolean keptAccessCounts) {
    this(node,
         plan,
         keptBySpace,
         waitedAncestors,
         nearerFolders,
         keptAccessCounts,
         new AtomicBoolean(),
         new AtomicBoolean());
  }

}
