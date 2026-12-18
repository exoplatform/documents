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

import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryPlanKind;
import org.exoplatform.services.cms.documents.security.ArrivalOrigin;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;

/**
 * What the retry of a failed arrival does with one node, folded from its
 * records (55581, The retry of a failed arrival). An access list is held
 * identity by identity; null stands for a node with no list of its own.
 *
 * @param kind how the node is handled
 * @param startingList for {@link ArrivalRetryPlanKind#FOLD}, the list the
 *          first record started from, or the list another writer left before
 *          a later record
 * @param steps for {@link ArrivalRetryPlanKind#FOLD}, the rules the records
 *          apply, in their stamps' order
 * @param expectedList the list the node must still hold to be written: the one
 *          the last failure left, as the node holds it when it is a restore's
 *          with or without its creator's entries; null for a node with no list
 *          of its own
 * @param testFolderId the folder whose entries the current-list test merges:
 *          the one the last arrival or restore record names; null for the
 *          folder the node is stored in
 * @param testOrigin who brought the node and the path it came from, for the
 *          current-list test's merge, when the last arrival or restore
 *          record is an arrival's: the merge then needs that user's reading
 *          of the node at that path; null for a restore's
 * @param testOwnDrive true when the last arrival or restore record is a
 *          restore the Recycle Bin named as back to the node's own drive:
 *          the current-list test then applies 480367's rule whatever the
 *          list
 * @param versionRestoresOnly true when every record is a version restore's
 */
public record ArrivalRetryPlan(ArrivalRetryPlanKind kind,
                               Map<String, List<String>> startingList,
                               List<NodeArrivalStep> steps,
                               Map<String, List<String>> expectedList,
                               String testFolderId,
                               ArrivalOrigin testOrigin,
                               boolean testOwnDrive,
                               boolean versionRestoresOnly) {
}
