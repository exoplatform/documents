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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryPlanKind;
import org.exoplatform.documents.storage.jcr.model.ArrivalRetryPlan;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;
import org.exoplatform.services.jcr.access.PermissionType;

class ArrivalRecordFoldTest {

  private static final String                              WS          = "collaboration";

  private static final String                              DRIVE       = "/Groups/spaces/team";

  private static final String                              MANAGERS    = "manager:/spaces/team";

  /** A list the space keeps: its managers have every right */
  private static final Map<String, List<String>>           SAVED       = Map.of(MANAGERS,
                                                                                List.of("read", "add_node", "set_property", "remove"),
                                                                                "john",
                                                                                List.of("read"));

  private static final Map<String, List<String>>           ARRIVED     = Map.of("john", List.of("read", "remove"));

  private static final Map<String, List<String>>           SECOND      = Map.of("john", List.of("read"), "mary", List.of("read"));

  private static final Map<String, List<String>>           BEFORE      = Map.of("*:/spaces/team", List.of("read"));

  private static final Map<String, List<String>>           BROUGHT     = Map.of("john", List.of("read", "remove"),
                                                                                "*:/spaces/team",
                                                                                List.of("read"));

  /** A personal document's list, shared with mary */
  private static final Map<String, List<String>>           SHARED      = Map.of("john",
                                                                                List.of("read", "remove"),
                                                                                "mary",
                                                                                List.of("read"));

  /** The same document's list as a drawer save left it: mary taken away, paul added */
  private static final Map<String, List<String>>           RESHARED    = Map.of("john",
                                                                                List.of("read", "remove"),
                                                                                "paul",
                                                                                List.of("read"));

  /** The list the helper writes on a node a removal leaves with no entry */
  private static final Map<String, List<String>>           ADMINS      = Map.of(DocumentArrival.ADMINISTRATORS,
                                                                                List.of(PermissionType.ALL));

  private static final String                              OWNER       = "john";

  private static final Predicate<Map<String, List<String>>> KEPT        = list -> list != null && list.containsKey(MANAGERS);

  @Test
  void testAnArrivalStartsFromItsListMergesItsFolderAndExpectsItsList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(ARRIVED, "folder")), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(ARRIVED, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("folder")), plan.steps());
    assertEquals(ARRIVED, plan.expectedList());
    assertEquals("folder", plan.testFolderId());
    assertFalse(plan.versionRestoresOnly());
  }

  @Test
  void testAnArrivalWithNoDestinationFolderMergesTheFolderTheNodeIsStoredIn() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(ARRIVED, null)), OWNER, KEPT);

    assertEquals(List.of(NodeArrivalStep.arrival(null)), plan.steps());
    assertNull(plan.testFolderId());
  }

  @Test
  void testALastArrivalWithNoListIsTheCurrentListTestWithItsFolder() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(SECOND, "first"), arrival(null, "second")), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.CURRENT_LIST_TEST, plan.kind());
    assertEquals("second", plan.testFolderId());
    assertNull(plan.steps());
  }

  @Test
  void testALeadingArrivalWithNoListStartsFromTheNextRecordsList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(null, "first"), arrival(SECOND, "second")), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(SECOND, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("first"), NodeArrivalStep.arrival("second")), plan.steps());
    assertEquals(SECOND, plan.expectedList());
  }

  @Test
  void testARestoreTheSpaceKeepsGetsTheMemberKeepRule() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(restore(SAVED, "landing", "ancestor")), OWNER, KEPT);

    assertEquals(List.of(NodeArrivalStep.memberKeep()), plan.steps());
    assertEquals(SAVED, plan.expectedList());
    assertEquals("ancestor", plan.testFolderId());
  }

  @Test
  void testAnArrivingRestoreMergesItsKeptAncestorOrElseTheLandingFolder() {
    assertEquals(List.of(NodeArrivalStep.arrival("ancestor")),
                 ArrivalRecordFold.fold(List.of(restore(ARRIVED, "landing", "ancestor")), OWNER, KEPT).steps());
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(restore(ARRIVED, "landing", null)), OWNER, KEPT);
    assertEquals(List.of(NodeArrivalStep.arrival("landing")), plan.steps());
    assertEquals("landing", plan.testFolderId());
  }

  @Test
  void testALastRestoreWithNoListIsTheCurrentListTestWithItsKeptAncestorOrLandingFolder() {
    ArrivalRetryPlan withAncestor = ArrivalRecordFold.fold(List.of(restore(null, "landing", "ancestor")), OWNER, KEPT);
    assertEquals(ArrivalRetryPlanKind.CURRENT_LIST_TEST, withAncestor.kind());
    assertEquals("ancestor", withAncestor.testFolderId());
    assertEquals("landing", ArrivalRecordFold.fold(List.of(restore(null, "landing", null)), OWNER, KEPT).testFolderId());
  }

  @Test
  void testALeadingRestoreWithNoListIsDecidedOnTheListTheFoldStartsFrom() {
    assertEquals(List.of(NodeArrivalStep.memberKeep(), NodeArrivalStep.arrival("folder")),
                 ArrivalRecordFold.fold(List.of(restore(null, "landing", null), arrival(SAVED, "folder")), OWNER, KEPT).steps());
    assertEquals(List.of(NodeArrivalStep.arrival("landing"), NodeArrivalStep.arrival("folder")),
                 ArrivalRecordFold.fold(List.of(restore(null, "landing", null), arrival(ARRIVED, "folder")), OWNER, KEPT).steps());
  }

  @Test
  void testAVersionRestorePutsBackTheListFromBeforeItWhileTheBroughtBackOneStays() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(BEFORE, BROUGHT)), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(BEFORE, plan.startingList());
    assertEquals(List.of(), plan.steps());
    assertEquals(BROUGHT, plan.expectedList());
    assertTrue(plan.versionRestoresOnly());
    assertNull(plan.testFolderId());
  }

  @Test
  void testAVersionRestoreWithNoBroughtBackListExpectsNoListOfItsOwn() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(BEFORE, null)), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertNull(plan.expectedList());
  }

  @Test
  void testAVersionRestoreOfADocumentThatReadItsParentsListDropsItsOwnList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(null, BROUGHT)), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BROUGHT, plan.expectedList());
    assertTrue(plan.versionRestoresOnly());
  }

  /**
   * Two version restores, the first of a document that read its parent's
   * list: the node's own list is taken away, while it is the one the last
   * restore brought back, never the second one's 'before', the first
   * version's list. Kills a start taken from the next record's list.
   */
  @Test
  void testVersionRestoresWhoseFirstHadNoListOfItsOwnDropTheNodesOwnList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(null, BROUGHT), versionRestore(BROUGHT, BEFORE)), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BEFORE, plan.expectedList());
    assertNull(plan.startingList());
  }

  @Test
  void testAVersionRestoreBeforeAnArrivalStartsFromItsBeforeAndExpectsTheArrivalsList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(BEFORE, ARRIVED), arrival(ARRIVED, "folder")), OWNER, KEPT);

    assertEquals(BEFORE, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("folder")), plan.steps());
    assertEquals(ARRIVED, plan.expectedList());
    assertFalse(plan.versionRestoresOnly());
    assertEquals("folder", plan.testFolderId());
  }

  @Test
  void testAVersionRestoreAfterAnArrivalExpectsTheBroughtBackList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(ARRIVED, "folder"), versionRestore(ARRIVED, BROUGHT)), OWNER, KEPT);

    assertEquals(ARRIVED, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("folder")), plan.steps());
    assertEquals(BROUGHT, plan.expectedList());
    assertEquals("folder", plan.testFolderId());
  }

  /**
   * The fold starts from no list of its own, which the arrival does not give
   * back: the node's own list is taken away, while it is the one the arrival
   * left. Kills a start taken from the arrival's list.
   */
  @Test
  void testALeadingVersionRestoreWithNoBeforeDropsTheOwnListBeforeAnArrival() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(null, ARRIVED), arrival(ARRIVED, "folder")), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(ARRIVED, plan.expectedList());
    assertEquals("folder", plan.testFolderId());
    assertFalse(plan.versionRestoresOnly());
  }

  /**
   * A restore that recorded no list starts from the next record's starting
   * list: a version restore of a document that read its parent's list, whose
   * 'before' is no list of its own. The node's own list is taken away, while
   * it is the one the last failure left. Kills a start skipping that 'before'.
   */
  @Test
  void testALeadingRestoreWithNoListThenAVersionRestoreWithNoBeforeDropTheOwnList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(restore(null, "landing", null), versionRestore(null, BROUGHT)), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BROUGHT, plan.expectedList());
  }

  /**
   * A record holding a list after the version restore does not give the start
   * back: the fold still starts from no list of its own, and expects the last
   * record's list. Kills a start taken from the later record's list.
   */
  @Test
  void testAVersionRestoreWithNoBeforeBetweenRecordsDropsTheOwnListExpectingTheLastOnesList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(null, "first"),
                                                           versionRestore(null, ARRIVED),
                                                           arrival(ARRIVED, "second")),
                                                   OWNER,
                                                   KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(ARRIVED, plan.expectedList());
    assertEquals("second", plan.testFolderId());
  }

  @Test
  void testALeadingArrivalWithNoListThenAVersionRestoreWithNoBeforeDropTheOwnList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(null, "folder"), versionRestore(null, BROUGHT)), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BROUGHT, plan.expectedList());
    assertEquals("folder", plan.testFolderId());
    assertFalse(plan.versionRestoresOnly());
  }

  /**
   * A personal document shared with mary arrives and its write fails; a save
   * through the drawer then takes mary away, giving the managers every right;
   * a version restore's put-back fails. The fold starts from the saved list,
   * 480367's rule applied to it, never from the arrival's: mary does not come
   * back. Kills a start taken from the first record.
   */
  @Test
  void testAListSavedBetweenAnArrivalAndAVersionRestoreIsTheStartWithTheChangedListTest() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(SHARED, "folder"), versionRestore(SAVED, BROUGHT)), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(SAVED, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.memberKeep()), plan.steps());
    assertEquals(BROUGHT, plan.expectedList());
    assertEquals("folder", plan.testFolderId());
  }

  /**
   * A list saved between two arrivals that the space does not keep gets #28c's
   * rule with the first arrival's folder, then the second arrival's. Kills the
   * changed-list test reading the last record's folder, or always keeping.
   */
  @Test
  void testAListSavedBetweenTwoArrivalsMergesTheFolderOfTheArrivalBeforeIt() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(SHARED, "first"), arrival(RESHARED, "second")), OWNER, KEPT);

    assertEquals(RESHARED, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("first"), NodeArrivalStep.arrival("second")), plan.steps());
    assertEquals(RESHARED, plan.expectedList());
  }

  /**
   * Version restores before the saved list give it no step: the fold starts
   * from it, as the last version restore found it. Kills a start taken from
   * the first version restore's 'before'.
   */
  @Test
  void testAListSavedBetweenTwoVersionRestoresIsTheStartWithNoStep() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(BEFORE, BROUGHT), versionRestore(RESHARED, ARRIVED)),
                                                   OWNER,
                                                   KEPT);

    assertEquals(RESHARED, plan.startingList());
    assertEquals(List.of(), plan.steps());
    assertEquals(ARRIVED, plan.expectedList());
    assertTrue(plan.versionRestoresOnly());
  }

  /**
   * Two saves: the fold starts from the last one, the arrivals before it
   * giving the changed-list test with the last of their folders. Kills a start
   * taken from the first save.
   */
  @Test
  void testTheLastListSavedBetweenRecordsIsTheStart() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(SHARED, "first"),
                                                           arrival(RESHARED, "second"),
                                                           arrival(ARRIVED, "third")),
                                                   OWNER,
                                                   KEPT);

    assertEquals(ARRIVED, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("second"), NodeArrivalStep.arrival("third")), plan.steps());
  }

  /**
   * A record that could not read the list leaves it as the record before it
   * left it: a later record starting from that list is no change, one
   * starting from another is, the unread record's folder giving the
   * changed-list test. Kills an unread record read as leaving no list.
   */
  @Test
  void testARecordWithNoListLeavesTheListTheRecordBeforeItLeft() {
    ArrivalRetryPlan same = ArrivalRecordFold.fold(List.of(arrival(SHARED, "first"),
                                                           arrival(null, "second"),
                                                           versionRestore(SHARED, BROUGHT)),
                                                   OWNER,
                                                   KEPT);
    assertEquals(SHARED, same.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("first"), NodeArrivalStep.arrival("second")), same.steps());

    ArrivalRetryPlan changed = ArrivalRecordFold.fold(List.of(arrival(SHARED, "first"),
                                                              arrival(null, "second"),
                                                              versionRestore(RESHARED, BROUGHT)),
                                                      OWNER,
                                                      KEPT);
    assertEquals(RESHARED, changed.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("second")), changed.steps());
  }

  /**
   * A version restore found the document reading its parent's list after an
   * arrival left it one of its own: the fold starts from no list of its own,
   * the node's own list taken away. Kills a change check that skips a
   * 'before' with no list.
   */
  @Test
  void testAVersionRestoreWithNoBeforeAfterAnArrivalWithAListDropsTheOwnList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(SHARED, "folder"), versionRestore(null, BROUGHT)), OWNER, KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BROUGHT, plan.expectedList());
  }

  /**
   * A restore whose merge waits, or whose folder left the drive, takes its
   * creator's entries away, or narrows them to what the parent grants, after
   * recording its list: a later record starting from that list is no change.
   * Kills a restore's list read only as recorded.
   */
  @Test
  void testARestoreLeavesItsListWithOrWithoutItsCreatorsEntries() {
    for (Map<String, List<String>> left : List.of(Map.of("mary", List.of("read")),
                                                  Map.of("john", List.of("read"), "mary", List.of("read")))) {
      ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(restore(SHARED, "landing", null), versionRestore(left, BROUGHT)),
                                                     OWNER,
                                                     KEPT);
      assertEquals(SHARED, plan.startingList());
      assertEquals(List.of(NodeArrivalStep.arrival("landing")), plan.steps());
    }
  }

  /**
   * A restore whose list held only its creator's entry leaves the
   * administrators' entry once the creator's goes: no change. After a restore
   * whose list held more, the same list is a change. Kills either half of the
   * reading.
   */
  @Test
  void testARestoreLeftWithNoEntryLeavesTheAdministratorsEntryAlone() {
    ArrivalRetryPlan same = ArrivalRecordFold.fold(List.of(restore(ARRIVED, "landing", null), versionRestore(ADMINS, BROUGHT)),
                                                   OWNER,
                                                   KEPT);
    assertEquals(ARRIVED, same.startingList());

    ArrivalRetryPlan changed = ArrivalRecordFold.fold(List.of(restore(SHARED, "landing", null), versionRestore(ADMINS, BROUGHT)),
                                                      OWNER,
                                                      KEPT);
    assertEquals(ADMINS, changed.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("landing")), changed.steps());
  }

  /**
   * An arrival whose write failed removed nothing: a creator's entry missing
   * from the next record's list was taken away by another writer. Kills the
   * restore's reading applied to every record.
   */
  @Test
  void testAnArrivalLeavesItsListAsRecorded() {
    Map<String, List<String>> withoutCreator = Map.of("mary", List.of("read"));
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(SHARED, "folder"), versionRestore(withoutCreator, BROUGHT)),
                                                   OWNER,
                                                   KEPT);

    assertEquals(withoutCreator, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("folder")), plan.steps());
  }

  /**
   * After a restore, a record that found no list of its own starts the fold
   * from none: the node's own list is taken away. Kills a restore's reading
   * that does not tell no list apart.
   */
  @Test
  void testAVersionRestoreWithNoBeforeAfterARestoreDropsTheOwnList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(restore(SHARED, "landing", null), versionRestore(null, BROUGHT)),
                                                   OWNER,
                                                   KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
  }

  @Test
  void testTheCurrentListTestKeepsASavedListAndMergesTheFolderIntoAnyOther() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(null, "folder")), OWNER, KEPT);

    assertEquals(NodeArrivalStep.memberKeep(), ArrivalRecordFold.currentListStep(plan, SAVED, KEPT));
    assertEquals(NodeArrivalStep.arrival("folder"), ArrivalRecordFold.currentListStep(plan, ARRIVED, KEPT));
  }

  private static ArrivalFailureRecord arrival(Map<String, List<String>> list, String folderId) {
    return ArrivalFailureRecord.arrival("node", WS, DRIVE, folderId, list);
  }

  private static ArrivalFailureRecord restore(Map<String, List<String>> list, String landingId, String keptAncestorId) {
    return ArrivalFailureRecord.restore("node", WS, DRIVE, list, landingId, keptAncestorId);
  }

  private static ArrivalFailureRecord versionRestore(Map<String, List<String>> before, Map<String, List<String>> broughtBack) {
    return ArrivalFailureRecord.versionRestore("node", WS, DRIVE, before, broughtBack);
  }

}
