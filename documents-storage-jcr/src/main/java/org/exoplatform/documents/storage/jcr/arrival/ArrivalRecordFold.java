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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryPlanKind;
import org.exoplatform.documents.storage.jcr.model.ArrivalRetryPlan;
import org.exoplatform.services.cms.documents.security.ArrivalFailureCase;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalOrigin;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;
import org.exoplatform.services.jcr.access.PermissionType;

/**
 * Folds one node's failure records into what the retry does with it (55581,
 * The retry of a failed arrival): from the list the first record started from
 * (an arrival's or a restore's recorded list, a version restore's list from
 * before it), each record in its stamp's order applies its rule: an arrival
 * #28c's rule with its destination folder, for the user who brought the node
 * and the path it came from, as recorded, a restore from the trash or the
 * quarantine D-41's test (its list gives the space's managers every right:
 * 480367's rule, else #28c's with its nearest kept ancestor or the folder it
 * landed in), a version restore none, the list being kept as the board's rule
 * keeps it. A record whose starting list is not the list the records before
 * it left marks a list another writer changed in between (480498): the fold
 * starts again from that list, the changed-list test applied to it with the
 * folder of the last arrival or restore before it. The result is written only
 * while the node's list is still the one the last failure left: its recorded
 * list, or the list the document held once its version restore's put-back
 * failed, null read as "no list of its own"; for a restore the space does not
 * keep, that list with or without its creator's entries. A restore the
 * Recycle Bin named as back to the node's own drive is no arrival (481581):
 * its record applies 480367's rule whatever the list, and so does
 * the changed-list or current-list test when such a restore is the last
 * arrival or restore before it.
 */
final class ArrivalRecordFold {

  /** The list the helper writes on a node a removal leaves with no entry */
  private static final Map<String, Set<String>> ADMINISTRATORS_ONLY = Map.of(DocumentArrival.ADMINISTRATORS,
                                                                             Set.of(PermissionType.ALL));

  private ArrivalRecordFold() {
  }

  /**
   * An arrival or a restore whose list could not be read recorded none: it
   * starts from the starting list a later record holds, or, as the node's
   * last record, from the node's current list, by the current-list test. A
   * version restore always holds a starting list, the one from before it, null
   * for a document that read its parent's list: when the first record that
   * holds one, from the last change by another writer when there is one
   * (below), is such a version restore, unless the last record is an arrival
   * or a restore that recorded none (the current-list test above), the fold
   * starts from no list of its own, which no later record holding the list the
   * one before it left gives back (an arrival or a restore writes nothing on a
   * node with none, a version restore keeps the list), so the node's own list
   * is taken away, while it is the one the last failure left.
   * <p>
   * A record that holds a starting list another writer changed since the
   * records before it (a drawer save between two failures) starts the fold
   * again: from its list, the records before it giving only the changed-list
   * test on that list (480498), with the folder of the last arrival or restore
   * among them, none when they are all version restores. A record that holds
   * no list leaves the list as the records before it left it. A restore the
   * space does not keep may have taken its creator's entries away before it
   * recorded the list it read (its merge waiting, or its folder gone): the
   * list it left is read with or without them, between two records and as the
   * list the node is expected to hold, which is then the node's current one.
   *
   * @param records one node's records, in their stamps' order, not empty
   * @param owner the node's owner, its creator; null when unknown
   * @param current the node's list read at its turn; null for no list of its
   *          own
   * @param keptBySpace D-41's test: whether a list gives the space's managers
   *          every right
   * @return what the retry does with the node
   */
  static ArrivalRetryPlan fold(List<ArrivalFailureRecord> records,
                               String owner,
                               Map<String, List<String>> current,
                               Predicate<Map<String, List<String>>> keptBySpace) {
    ArrivalFailureRecord last = records.get(records.size() - 1);
    boolean versionRestoresOnly = records.stream().allMatch(ArrivalRecordFold::isVersionRestore);
    String testFolderId = getLastArrivalOrRestore(records).map(ArrivalRecordFold::getFolderId).orElse(null);
    ArrivalOrigin testOrigin = getLastArrivalOrRestore(records).map(ArrivalRecordFold::getOrigin).orElse(null);
    boolean testOwnDrive = getLastArrivalOrRestore(records).map(ArrivalFailureRecord::returnsToItsDrive).orElse(false);
    if (!isVersionRestore(last) && last.accessList() == null) {
      return new ArrivalRetryPlan(ArrivalRetryPlanKind.CURRENT_LIST_TEST,
                                  null,
                                  null,
                                  null,
                                  testFolderId,
                                  testOrigin,
                                  testOwnDrive,
                                  false);
    }
    int changedAt = getChangedAt(records, owner, keptBySpace);
    Map<String, List<String>> expected = isLeftBy(last, current, owner, keptBySpace) ? current : getLeftList(last);
    // one is found: with none, the last record is an arrival or a restore that recorded no list, handled above
    ArrivalFailureRecord startRecord = records.subList(changedAt, records.size())
                                              .stream()
                                              .filter(ArrivalRecordFold::holdsStartingList)
                                              .findFirst()
                                              .orElseThrow();
    if (isVersionRestore(startRecord) && startRecord.before() == null) {
      return new ArrivalRetryPlan(ArrivalRetryPlanKind.DROP_OWN_LIST,
                                  null,
                                  null,
                                  expected,
                                  testFolderId,
                                  testOrigin,
                                  testOwnDrive,
                                  versionRestoresOnly);
    }
    Map<String, List<String>> start = getStartingList(startRecord);
    List<NodeArrivalStep> steps = new ArrayList<>();
    getLastArrivalOrRestore(records.subList(0, changedAt)).ifPresent(record -> steps.add(changedListStep(start,
                                                                                                         getFolderId(record),
                                                                                                         getOrigin(record),
                                                                                                         record.returnsToItsDrive(),
                                                                                                         keptBySpace)));
    for (ArrivalFailureRecord record : records.subList(changedAt, records.size())) {
      switch (record.failureCase()) {
      case ARRIVAL -> steps.add(NodeArrivalStep.arrival(record.destinationFolderId(), record.toOrigin()));
      case RESTORE -> steps.add(getRestoreStep(record, start, keptBySpace));
      default -> {
        // a version restore keeps the list
      }
      }
    }
    return new ArrivalRetryPlan(ArrivalRetryPlanKind.FOLD,
                                start,
                                steps,
                                expected,
                                testFolderId,
                                testOrigin,
                                testOwnDrive,
                                versionRestoresOnly);
  }

  /**
   * @return the step of the current-list test: a list that gives the space's
   *         managers every right reads as saved since and gets 480367's rule,
   *         no folder merged, and so does any list when the plan's last
   *         arrival or restore record is a restore the Recycle Bin named as
   *         back to the node's own drive;
   *         any other #28c's rule with the plan's folder, for the origin the
   *         plan's last arrival record names
   */
  static NodeArrivalStep currentListStep(ArrivalRetryPlan plan,
                                         Map<String, List<String>> current,
                                         Predicate<Map<String, List<String>>> keptBySpace) {
    return changedListStep(current, plan.testFolderId(), plan.testOrigin(), plan.testOwnDrive(), keptBySpace);
  }

  /**
   * Compares two lists identity by identity, whatever the order of their
   * permissions; null, a node with no list of its own, equals only null
   */
  static boolean isSameList(Map<String, List<String>> first, Map<String, List<String>> second) {
    return Objects.equals(asSets(first), asSets(second));
  }

  private static NodeArrivalStep changedListStep(Map<String, List<String>> list,
                                                 String folderId,
                                                 ArrivalOrigin origin,
                                                 boolean ownDrive,
                                                 Predicate<Map<String, List<String>>> keptBySpace) {
    return ownDrive || keptBySpace.test(list) ? NodeArrivalStep.memberKeep() : NodeArrivalStep.arrival(folderId, origin);
  }

  /**
   * @return the index of the last record whose starting list is not the list
   *         the records before it left; 0 for none
   */
  private static int getChangedAt(List<ArrivalFailureRecord> records,
                                  String owner,
                                  Predicate<Map<String, List<String>>> keptBySpace) {
    int changedAt = 0;
    ArrivalFailureRecord leaving = null;
    for (int i = 0; i < records.size(); i++) {
      ArrivalFailureRecord record = records.get(i);
      if (!holdsStartingList(record)) {
        continue;
      }
      if (leaving != null && !isLeftBy(leaving, getStartingList(record), owner, keptBySpace)) {
        changedAt = i;
      }
      leaving = record;
    }
    return changedAt;
  }

  /**
   * @return whether a list is the one a record left: its recorded list, or the
   *         list the document held once its version restore's put-back failed;
   *         for any other restore whose recorded list the space does not
   *         keep, that list with its creator's entries taken away too, as a
   *         removal leaves it; a restore the Recycle Bin named as back to the
   *         node's own drive takes nothing away before it records
   */
  private static boolean isLeftBy(ArrivalFailureRecord leaving,
                                  Map<String, List<String>> list,
                                  String owner,
                                  Predicate<Map<String, List<String>>> keptBySpace) {
    Map<String, List<String>> left = getLeftList(leaving);
    if (isSameList(left, list)) {
      return true;
    }
    if (leaving.failureCase() != ArrivalFailureCase.RESTORE || leaving.returnsToItsDrive() || list == null
        || keptBySpace.test(left)) {
      return false;
    }
    Map<String, Set<String>> leftWithoutOwner = asSets(left);
    leftWithoutOwner.remove(owner);
    Map<String, Set<String>> listWithoutOwner = asSets(list);
    listWithoutOwner.remove(owner);
    return leftWithoutOwner.equals(listWithoutOwner)
        || (leftWithoutOwner.isEmpty() && listWithoutOwner.equals(ADMINISTRATORS_ONLY));
  }

  /**
   * @return D-41's verdict on a restore record, decided on its recorded list,
   *         or, for one whose list could not be read, on the list the fold
   *         starts from; a node the space does not keep merges only for the
   *         restorer the record names, as an arrival does. A restore the
   *         Recycle Bin named as back to the node's own drive gets 480367's
   *         rule whatever its list (481581).
   */
  private static NodeArrivalStep getRestoreStep(ArrivalFailureRecord record,
                                                Map<String, List<String>> start,
                                                Predicate<Map<String, List<String>>> keptBySpace) {
    if (record.returnsToItsDrive()) {
      return NodeArrivalStep.memberKeep();
    }
    Map<String, List<String>> list = record.accessList() == null ? start : record.accessList();
    return keptBySpace.test(list) ? NodeArrivalStep.memberKeep() : NodeArrivalStep.arrival(getFolderId(record), record.toOrigin());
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

  /**
   * @return the origin a record's merge reads: who brought or restored the
   *         node and the path it came from, recorded for the retry to decide
   *         again
   */
  private static ArrivalOrigin getOrigin(ArrivalFailureRecord record) {
    return record.toOrigin();
  }

  private static Optional<ArrivalFailureRecord> getLastArrivalOrRestore(List<ArrivalFailureRecord> records) {
    return records.stream().filter(record -> !isVersionRestore(record)).reduce((first, second) -> second);
  }

  /**
   * @return whether a record holds the list it started from: a version
   *         restore always, null for a document that read its parent's list;
   *         an arrival or a restore unless its read failed
   */
  private static boolean holdsStartingList(ArrivalFailureRecord record) {
    return isVersionRestore(record) || record.accessList() != null;
  }

  private static Map<String, List<String>> getStartingList(ArrivalFailureRecord record) {
    return isVersionRestore(record) ? record.before() : record.accessList();
  }

  /**
   * @return the list a record recorded as its failure left it: its own list,
   *         or the list the document held once its version restore's put-back
   *         failed
   */
  private static Map<String, List<String>> getLeftList(ArrivalFailureRecord record) {
    return isVersionRestore(record) ? record.broughtBack() : record.accessList();
  }

  private static Map<String, Set<String>> asSets(Map<String, List<String>> list) {
    if (list == null) {
      return null; // NOSONAR a node with no list of its own is told apart from an empty list
    }
    Map<String, Set<String>> sets = new HashMap<>();
    list.forEach((identity, permissions) -> sets.put(identity, new HashSet<>(permissions)));
    return sets;
  }

  private static boolean isVersionRestore(ArrivalFailureRecord record) {
    return record.failureCase() == ArrivalFailureCase.VERSION_RESTORE;
  }

}
