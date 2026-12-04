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
package org.exoplatform.documents.storage.jcr.arrival;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryPlanKind;
import org.exoplatform.documents.storage.jcr.model.ArrivalRetryPlan;
import org.exoplatform.services.cms.documents.security.ArrivalFailureCase;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;

/**
 * Folds one node's failure records into what the retry does with it (55581,
 * The retry of a failed arrival): from the list the first record started from
 * (an arrival's or a restore's recorded list, a version restore's list from
 * before it), each record in its stamp's order applies its rule: an arrival
 * #28c's rule with its destination folder, a restore from the trash or the
 * quarantine D-41's test (its list gives the space's managers every right:
 * 480367's rule, else #28c's with its nearest kept ancestor or the folder it
 * landed in), a version restore none, the list being kept as the board's rule
 * keeps it. The result is written only while the node's list is still the one
 * the last failure left: its recorded list, or the list the version restore
 * brought back, null read as "no list of its own".
 */
final class ArrivalRecordFold {

  private ArrivalRecordFold() {
  }

  /**
   * An arrival or a restore whose list could not be read recorded none: it
   * starts from the starting list a later record holds, or, as the node's
   * last record, from the node's current list, by the current-list test. A
   * version restore always holds a starting list, the one from before it, null
   * for a document that read its parent's list: when the first record that
   * holds one is such a version restore, unless the last record is an arrival
   * or a restore that recorded none (the current-list test above), the fold
   * starts from no list of its own, which no later record gives back (an
   * arrival or a restore writes nothing on a node with none, a version restore
   * keeps the list), so the node's own list is taken away, while it is the one
   * the last failure left.
   *
   * @param records one node's records, in their stamps' order, not empty
   * @param keptBySpace D-41's test: whether a list gives the space's managers
   *          every right
   * @return what the retry does with the node
   */
  static ArrivalRetryPlan fold(List<ArrivalFailureRecord> records, Predicate<Map<String, List<String>>> keptBySpace) {
    ArrivalFailureRecord last = records.get(records.size() - 1);
    boolean versionRestoresOnly = records.stream().allMatch(ArrivalRecordFold::isVersionRestore);
    String testFolderId = records.stream()
                                 .filter(record -> !isVersionRestore(record))
                                 .reduce((first, second) -> second)
                                 .map(ArrivalRecordFold::getFolderId)
                                 .orElse(null);
    if (!isVersionRestore(last) && last.accessList() == null) {
      return new ArrivalRetryPlan(ArrivalRetryPlanKind.CURRENT_LIST_TEST, null, null, null, testFolderId, false);
    }
    // one is found: with none, the last record is an arrival or a restore that recorded no list, handled above
    ArrivalFailureRecord startRecord = records.stream()
                                              .filter(record -> isVersionRestore(record) || record.accessList() != null)
                                              .findFirst()
                                              .orElseThrow();
    if (isVersionRestore(startRecord) && startRecord.before() == null) {
      Map<String, List<String>> expected = isVersionRestore(last) ? last.broughtBack() : last.accessList();
      return new ArrivalRetryPlan(ArrivalRetryPlanKind.DROP_OWN_LIST, null, null, expected, testFolderId, versionRestoresOnly);
    }
    Map<String, List<String>> start = getStartingList(startRecord);
    List<NodeArrivalStep> steps = new ArrayList<>();
    for (ArrivalFailureRecord record : records) {
      switch (record.failureCase()) {
      case ARRIVAL -> steps.add(NodeArrivalStep.arrival(record.destinationFolderId()));
      case RESTORE -> steps.add(getRestoreStep(record, start, keptBySpace));
      default -> {
        // a version restore keeps the list
      }
      }
    }
    Map<String, List<String>> expected = isVersionRestore(last) ? last.broughtBack() : last.accessList();
    return new ArrivalRetryPlan(ArrivalRetryPlanKind.FOLD, start, steps, expected, testFolderId, versionRestoresOnly);
  }

  /**
   * @return the step of the current-list test: a list that gives the space's
   *         managers every right reads as saved since and gets 480367's rule,
   *         no folder merged; any other #28c's rule with the plan's folder
   */
  static NodeArrivalStep currentListStep(ArrivalRetryPlan plan,
                                         Map<String, List<String>> current,
                                         Predicate<Map<String, List<String>>> keptBySpace) {
    return keptBySpace.test(current) ? NodeArrivalStep.memberKeep() : NodeArrivalStep.arrival(plan.testFolderId());
  }

  /**
   * @return D-41's verdict on a restore record, decided on its recorded list,
   *         or, for one whose list could not be read, on the list the fold
   *         starts from
   */
  private static NodeArrivalStep getRestoreStep(ArrivalFailureRecord record,
                                                Map<String, List<String>> start,
                                                Predicate<Map<String, List<String>>> keptBySpace) {
    Map<String, List<String>> list = record.accessList() == null ? start : record.accessList();
    return keptBySpace.test(list) ? NodeArrivalStep.memberKeep() : NodeArrivalStep.arrival(getFolderId(record));
  }

  /**
   * @return the folder whose entries a record merges: an arrival's destination
   *         folder, a restore's nearest kept ancestor or else the folder it
   *         landed in; null for the folder the node is stored in
   */
  static String getFolderId(ArrivalFailureRecord record) {
    if (record.failureCase() == ArrivalFailureCase.RESTORE && record.keptAncestorId() != null) {
      return record.keptAncestorId();
    }
    return record.destinationFolderId();
  }

  private static Map<String, List<String>> getStartingList(ArrivalFailureRecord record) {
    return isVersionRestore(record) ? record.before() : record.accessList();
  }

  private static boolean isVersionRestore(ArrivalFailureRecord record) {
    return record.failureCase() == ArrivalFailureCase.VERSION_RESTORE;
  }

}
