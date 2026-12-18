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
import org.exoplatform.services.cms.documents.security.ArrivalFailureCase;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalOrigin;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;
import org.exoplatform.services.jcr.access.PermissionType;

class ArrivalRecordFoldTest {

  private static final String                              WS          = "collaboration";

  /** Who restored the node a restore record names, and from where in the trash */
  private static final ArrivalOrigin RESTORER = ArrivalOrigin.recorded("mary", WS, "/Trash/node");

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

  /**
   * An arrival's step merges its folder for the user and the source path its
   * record names, who are decided again at the node's turn, and the
   * current-list test reads the same origin. Mutants: the fold's step built
   * without the record's origin; the plan's test origin dropped.
   */
  @Test
  void testAnArrivalStartsFromItsListMergesItsFolderAndExpectsItsList() {
    ArrivalRetryPlan plan = fold(List.of(arrival(ARRIVED, "folder")));

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(ARRIVED, plan.startingList());
    assertEquals(List.of(merge("folder")), plan.steps());
    assertEquals(ARRIVED, plan.expectedList());
    assertEquals("folder", plan.testFolderId());
    assertEquals(origin("folder"), plan.testOrigin());
    assertFalse(plan.versionRestoresOnly());
  }

  @Test
  void testAnArrivalWithNoDestinationFolderMergesTheFolderTheNodeIsStoredIn() {
    ArrivalRetryPlan plan = fold(List.of(arrival(ARRIVED, null)));

    assertEquals(List.of(merge(null)), plan.steps());
    assertNull(plan.testFolderId());
  }

  @Test
  void testALastArrivalWithNoListIsTheCurrentListTestWithItsFolder() {
    ArrivalRetryPlan plan = fold(List.of(arrival(SECOND, "first"), arrival(null, "second")));

    assertEquals(ArrivalRetryPlanKind.CURRENT_LIST_TEST, plan.kind());
    assertEquals("second", plan.testFolderId());
    assertNull(plan.steps());
  }

  @Test
  void testALeadingArrivalWithNoListStartsFromTheNextRecordsList() {
    ArrivalRetryPlan plan = fold(List.of(arrival(null, "first"), arrival(SECOND, "second")));

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(SECOND, plan.startingList());
    assertEquals(List.of(merge("first"), merge("second")), plan.steps());
    assertEquals(SECOND, plan.expectedList());
  }

  @Test
  void testARestoreTheSpaceKeepsGetsTheMemberKeepRule() {
    ArrivalRetryPlan plan = fold(List.of(restore(SAVED, "landing", "ancestor")));

    assertEquals(List.of(NodeArrivalStep.memberKeep()), plan.steps());
    assertEquals(SAVED, plan.expectedList());
    assertEquals("ancestor", plan.testFolderId());
    assertEquals(RESTORER, plan.testOrigin());
  }

  @Test
  void testAnArrivingRestoreMergesItsKeptAncestorOrElseTheLandingFolder() {
    assertEquals(List.of(NodeArrivalStep.arrival("ancestor", RESTORER)),
                 fold(List.of(restore(ARRIVED, "landing", "ancestor"))).steps());
    ArrivalRetryPlan plan = fold(List.of(restore(ARRIVED, "landing", null)));
    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), plan.steps());
    assertEquals("landing", plan.testFolderId());
  }

  @Test
  void testALastRestoreWithNoListIsTheCurrentListTestWithItsKeptAncestorOrLandingFolder() {
    ArrivalRetryPlan withAncestor = fold(List.of(restore(null, "landing", "ancestor")));
    assertEquals(ArrivalRetryPlanKind.CURRENT_LIST_TEST, withAncestor.kind());
    assertEquals("ancestor", withAncestor.testFolderId());
    assertEquals("landing", fold(List.of(restore(null, "landing", null))).testFolderId());
  }

  @Test
  void testALeadingRestoreWithNoListIsDecidedOnTheListTheFoldStartsFrom() {
    assertEquals(List.of(NodeArrivalStep.memberKeep(), merge("folder")),
                 fold(List.of(restore(null, "landing", null), arrival(SAVED, "folder"))).steps());
    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER), merge("folder")),
                 fold(List.of(restore(null, "landing", null), arrival(ARRIVED, "folder"))).steps());
  }

  @Test
  void testAVersionRestorePutsBackTheListFromBeforeItWhileTheBroughtBackOneStays() {
    ArrivalRetryPlan plan = fold(List.of(versionRestore(BEFORE, BROUGHT)));

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(BEFORE, plan.startingList());
    assertEquals(List.of(), plan.steps());
    assertEquals(BROUGHT, plan.expectedList());
    assertTrue(plan.versionRestoresOnly());
    assertNull(plan.testFolderId());
  }

  @Test
  void testAVersionRestoreWithNoBroughtBackListExpectsNoListOfItsOwn() {
    ArrivalRetryPlan plan = fold(List.of(versionRestore(BEFORE, null)));

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertNull(plan.expectedList());
  }

  @Test
  void testAVersionRestoreOfADocumentThatReadItsParentsListDropsItsOwnList() {
    ArrivalRetryPlan plan = fold(List.of(versionRestore(null, BROUGHT)));

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BROUGHT, plan.expectedList());
    assertTrue(plan.versionRestoresOnly());
  }

  /**
   * Two version restores, the first of a document that read its parent's
   * list: the node's own list is taken away, while it is the one the last
   * restore's failure left, never the second one's 'before', the first
   * version's list. Kills a start taken from the next record's list.
   */
  @Test
  void testVersionRestoresWhoseFirstHadNoListOfItsOwnDropTheNodesOwnList() {
    ArrivalRetryPlan plan = fold(List.of(versionRestore(null, BROUGHT), versionRestore(BROUGHT, BEFORE)));

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BEFORE, plan.expectedList());
    assertNull(plan.startingList());
  }

  @Test
  void testAVersionRestoreBeforeAnArrivalStartsFromItsBeforeAndExpectsTheArrivalsList() {
    ArrivalRetryPlan plan = fold(List.of(versionRestore(BEFORE, ARRIVED), arrival(ARRIVED, "folder")));

    assertEquals(BEFORE, plan.startingList());
    assertEquals(List.of(merge("folder")), plan.steps());
    assertEquals(ARRIVED, plan.expectedList());
    assertFalse(plan.versionRestoresOnly());
    assertEquals("folder", plan.testFolderId());
  }

  @Test
  void testAVersionRestoreAfterAnArrivalExpectsTheBroughtBackList() {
    ArrivalRetryPlan plan = fold(List.of(arrival(ARRIVED, "folder"), versionRestore(ARRIVED, BROUGHT)));

    assertEquals(ARRIVED, plan.startingList());
    assertEquals(List.of(merge("folder")), plan.steps());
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
    ArrivalRetryPlan plan = fold(List.of(versionRestore(null, ARRIVED), arrival(ARRIVED, "folder")));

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
    ArrivalRetryPlan plan = fold(List.of(restore(null, "landing", null), versionRestore(null, BROUGHT)));

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BROUGHT, plan.expectedList());
  }

  /**
   * A record holding the list the version restore left does not give the
   * start back: the fold still starts from no list of its own, and expects the
   * last record's list. Kills a start taken from the later record's list.
   */
  @Test
  void testAVersionRestoreWithNoBeforeBetweenRecordsDropsTheOwnListExpectingTheLastOnesList() {
    ArrivalRetryPlan plan = fold(List.of(arrival(null, "first"),
                                         versionRestore(null, ARRIVED),
                                         arrival(ARRIVED, "second")));

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(ARRIVED, plan.expectedList());
    assertEquals("second", plan.testFolderId());
  }

  @Test
  void testALeadingArrivalWithNoListThenAVersionRestoreWithNoBeforeDropTheOwnList() {
    ArrivalRetryPlan plan = fold(List.of(arrival(null, "folder"), versionRestore(null, BROUGHT)));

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
    ArrivalRetryPlan plan = fold(List.of(arrival(SHARED, "folder"), versionRestore(SAVED, BROUGHT)));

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
    ArrivalRetryPlan plan = fold(List.of(arrival(SHARED, "first"), arrival(RESHARED, "second")));

    assertEquals(RESHARED, plan.startingList());
    assertEquals(List.of(merge("first"), merge("second")), plan.steps());
    assertEquals(RESHARED, plan.expectedList());
  }

  /**
   * Version restores before the saved list give it no step: the fold starts
   * from it, as the last version restore found it. Kills a start taken from
   * the first version restore's 'before'.
   */
  @Test
  void testAListSavedBetweenTwoVersionRestoresIsTheStartWithNoStep() {
    ArrivalRetryPlan plan = fold(List.of(versionRestore(BEFORE, BROUGHT), versionRestore(RESHARED, ARRIVED)));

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
    ArrivalRetryPlan plan = fold(List.of(arrival(SHARED, "first"),
                                         arrival(RESHARED, "second"),
                                         arrival(ARRIVED, "third")));

    assertEquals(ARRIVED, plan.startingList());
    assertEquals(List.of(merge("second"), merge("third")), plan.steps());
  }

  /**
   * A record that could not read the list leaves it as the record before it
   * left it: a later record starting from that list is no change, one
   * starting from another is, the unread record's folder giving the
   * changed-list test. Kills an unread record read as leaving no list.
   */
  @Test
  void testARecordWithNoListLeavesTheListTheRecordBeforeItLeft() {
    ArrivalRetryPlan same = fold(List.of(arrival(SHARED, "first"),
                                         arrival(null, "second"),
                                         versionRestore(SHARED, BROUGHT)));
    assertEquals(SHARED, same.startingList());
    assertEquals(List.of(merge("first"), merge("second")), same.steps());

    ArrivalRetryPlan changed = fold(List.of(arrival(SHARED, "first"),
                                            arrival(null, "second"),
                                            versionRestore(RESHARED, BROUGHT)));
    assertEquals(RESHARED, changed.startingList());
    assertEquals(List.of(merge("second")), changed.steps());
  }

  /**
   * A version restore found the document reading its parent's list after an
   * arrival left it one of its own: the fold starts from no list of its own,
   * the node's own list taken away. Kills a change check that skips a
   * 'before' with no list.
   */
  @Test
  void testAVersionRestoreWithNoBeforeAfterAnArrivalWithAListDropsTheOwnList() {
    ArrivalRetryPlan plan = fold(List.of(arrival(SHARED, "folder"), versionRestore(null, BROUGHT)));

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BROUGHT, plan.expectedList());
  }

  /**
   * A restore whose merge waits, or whose folder left the drive, takes its
   * creator's entries away, or narrows them to what the parent grants, before
   * it records the list it read: a later record starting from that list is no
   * change.
   * Kills a restore's list read only as recorded.
   */
  @Test
  void testARestoreLeavesItsListWithOrWithoutItsCreatorsEntries() {
    for (Map<String, List<String>> left : List.of(Map.of("mary", List.of("read")),
                                                  Map.of("john", List.of("read"), "mary", List.of("read")))) {
      ArrivalRetryPlan plan = fold(List.of(restore(SHARED, "landing", null), versionRestore(left, BROUGHT)));
      assertEquals(SHARED, plan.startingList());
      assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), plan.steps());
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
    ArrivalRetryPlan same = fold(List.of(restore(ARRIVED, "landing", null), versionRestore(ADMINS, BROUGHT)));
    assertEquals(ARRIVED, same.startingList());

    ArrivalRetryPlan changed = fold(List.of(restore(SHARED, "landing", null), versionRestore(ADMINS, BROUGHT)));
    assertEquals(ADMINS, changed.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), changed.steps());
  }

  /**
   * An arrival whose write failed removed nothing: a creator's entry missing
   * from the next record's list was taken away by another writer. Kills the
   * restore's reading applied to every record.
   */
  @Test
  void testAnArrivalLeavesItsListAsRecorded() {
    Map<String, List<String>> withoutCreator = Map.of("mary", List.of("read"));
    ArrivalRetryPlan plan = fold(List.of(arrival(SHARED, "folder"), versionRestore(withoutCreator, BROUGHT)));

    assertEquals(withoutCreator, plan.startingList());
    assertEquals(List.of(merge("folder")), plan.steps());
  }

  /**
   * After a restore, a record that found no list of its own starts the fold
   * from none: the node's own list is taken away. Kills a restore's reading
   * that does not tell no list apart.
   */
  @Test
  void testAVersionRestoreWithNoBeforeAfterARestoreDropsTheOwnList() {
    ArrivalRetryPlan plan = fold(List.of(restore(SHARED, "landing", null), versionRestore(null, BROUGHT)));

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
  }

  /**
   * A restore the space keeps writes nothing before it records its list: a
   * later record starting from that list without the creator's entry is a
   * save, the changed-list test applied to it. Kills the creator-entry reading
   * after a restore the space keeps.
   */
  @Test
  void testAListSavedWithoutTheCreatorAfterARestoreTheSpaceKeepsIsAChange() {
    Map<String, List<String>> managersOnly = Map.of(MANAGERS, List.of("read", "add_node", "set_property", "remove"));
    ArrivalRetryPlan plan = fold(List.of(restore(SAVED, "landing", null), versionRestore(managersOnly, BROUGHT)));

    assertEquals(managersOnly, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.memberKeep()), plan.steps());
  }

  /**
   * The last record is a restore the space does not keep, whose merge waited:
   * the node holds its list without the creator's entry, the list the retry
   * expects, a version restore's put-back before it written. A list another
   * writer changed otherwise is expected as recorded, and so is a kept
   * restore's. Kills the expected list taken as recorded, or always as the
   * node holds it.
   */
  @Test
  void testTheListARestoreLeftWithoutItsCreatorIsExpectedAsTheNodeHoldsIt() {
    Map<String, List<String>> withoutCreator = Map.of("mary", List.of("read"));
    List<ArrivalFailureRecord> records = List.of(versionRestore(BEFORE, SHARED), restore(SHARED, "landing", "ancestor"));

    ArrivalRetryPlan plan = ArrivalRecordFold.fold(records, OWNER, withoutCreator, KEPT);
    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(BEFORE, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("ancestor", RESTORER)), plan.steps());
    assertEquals(withoutCreator, plan.expectedList());

    assertEquals(SHARED, ArrivalRecordFold.fold(records, OWNER, RESHARED, KEPT).expectedList());
    Map<String, List<String>> managersOnly = Map.of(MANAGERS, List.of("read", "add_node", "set_property", "remove"));
    assertEquals(SAVED, ArrivalRecordFold.fold(List.of(restore(SAVED, "landing", null)), OWNER, managersOnly, KEPT).expectedList());
  }

  /**
   * A version restore of a document that read its parent's list, then a
   * restore whose merge waited: the own list is taken away while the node
   * holds the restore's list without its creator's entry. Kills the drop
   * expecting the restore's list as recorded.
   */
  @Test
  void testADropAfterARestoreWithoutItsCreatorExpectsTheListAsTheNodeHoldsIt() {
    Map<String, List<String>> withoutCreator = Map.of("mary", List.of("read"));
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(null, SHARED), restore(SHARED, "landing", "ancestor")),
                                                   OWNER,
                                                   withoutCreator,
                                                   KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(withoutCreator, plan.expectedList());
  }

  /**
   * The current-list test after an arrival merges the folder for the origin
   * the arrival recorded; after a restore, for none (D-41 reads no user).
   * Mutants: the test's step built without the plan's origin; a restore's
   * record read as naming one.
   */
  @Test
  void testTheCurrentListTestKeepsASavedListAndMergesTheFolderIntoAnyOther() {
    ArrivalRetryPlan plan = fold(List.of(arrival(null, "folder")));

    assertEquals(NodeArrivalStep.memberKeep(), ArrivalRecordFold.currentListStep(plan, SAVED, KEPT));
    assertEquals(merge("folder"), ArrivalRecordFold.currentListStep(plan, ARRIVED, KEPT));
    ArrivalRetryPlan afterRestore = fold(List.of(arrival(SHARED, "folder"), restore(null, "landing", null)));
    assertEquals(NodeArrivalStep.arrival("landing", RESTORER), ArrivalRecordFold.currentListStep(afterRestore, ARRIVED, KEPT));
  }

  /**
   * A restore that brought the node back to the drive it was deleted from is
   * no arrival (481581): its record applies 480367's rule whatever its list,
   * the space keeping it or not. Kills the record's mark ignored.
   */
  @Test
  void testARestoreToItsOwnDriveGetsTheCreatorRuleWhateverItsList() {
    assertEquals(List.of(NodeArrivalStep.memberKeep()), fold(List.of(ownDriveRestore(SHARED, "landing", "ancestor"))).steps());
    assertEquals(List.of(NodeArrivalStep.memberKeep()), fold(List.of(ownDriveRestore(SAVED, "landing", null))).steps());
  }

  /**
   * A list another writer changed after a restore to the node's own drive
   * gets the changed-list test as that restore decides it: 480367's rule.
   * Kills the test reading the kept verdict alone.
   */
  @Test
  void testAListChangedAfterARestoreToItsOwnDriveGetsTheCreatorRule() {
    ArrivalRetryPlan changed = fold(List.of(ownDriveRestore(SHARED, "landing", null), versionRestore(ADMINS, BROUGHT)));

    assertEquals(ADMINS, changed.startingList());
    assertEquals(List.of(NodeArrivalStep.memberKeep()), changed.steps());
  }

  /**
   * The current-list test after a restore to the node's own drive applies
   * 480367's rule to any list, the plan saying so; after an arrival, the
   * plan does not. Kills the plan's mark left out.
   */
  @Test
  void testTheCurrentListTestAfterARestoreToItsOwnDriveGetsTheCreatorRule() {
    ArrivalRetryPlan plan = fold(List.of(arrival(SHARED, "folder"), ownDriveRestore(null, "landing", null)));

    assertEquals(ArrivalRetryPlanKind.CURRENT_LIST_TEST, plan.kind());
    assertTrue(plan.testOwnDrive());
    assertEquals(NodeArrivalStep.memberKeep(), ArrivalRecordFold.currentListStep(plan, ARRIVED, KEPT));
    assertFalse(fold(List.of(ownDriveRestore(SHARED, "landing", null), arrival(null, "folder"))).testOwnDrive());
  }

  /**
   * A restore to the node's own drive takes nothing away before it records:
   * the node holding its list without the creator's entry holds a list
   * another writer changed, so the retry expects the recorded one. Kills the
   * creator-entry reading applied to such a restore.
   */
  @Test
  void testARestoreToItsOwnDriveExpectsItsListAsRecorded() {
    Map<String, List<String>> withoutCreator = Map.of("mary", List.of("read"));

    assertEquals(SHARED,
                 ArrivalRecordFold.fold(List.of(ownDriveRestore(SHARED, "landing", null)), OWNER, withoutCreator, KEPT)
                                  .expectedList());
    assertEquals(withoutCreator,
                 ArrivalRecordFold.fold(List.of(restore(SHARED, "landing", null)), OWNER, withoutCreator, KEPT).expectedList());
  }

  /**
   * A record naming no user, as a record written before the arrival read who
   * brought the node reads back, its user, workspace and path all null: its
   * step reads no user, who then reads nothing, so the retry merges nothing
   * into the node. Mutant: such a record's step built with no origin at all,
   * which merges whoever brought the node.
   */
  @Test
  void testARecordNamingNoUserMergesForNoIdentifiedUser() {
    ArrivalFailureRecord legacy = ArrivalFailureRecord.arrival("node", WS, DRIVE, "folder", ARRIVED, ArrivalOrigin.of(null, null, null));

    ArrivalRetryPlan plan = fold(List.of(legacy));

    assertEquals(List.of(NodeArrivalStep.arrival("folder", ArrivalOrigin.recorded(null, null, null))), plan.steps());
  }

  /**
   * Folds the records of a node that holds the list its last failure left
   */
  private static ArrivalRetryPlan fold(List<ArrivalFailureRecord> records) {
    ArrivalFailureRecord last = records.get(records.size() - 1);
    Map<String, List<String>> current = last.failureCase() == ArrivalFailureCase.VERSION_RESTORE ? last.broughtBack()
                                                                                                  : last.accessList();
    return ArrivalRecordFold.fold(records, OWNER, current, KEPT);
  }

  /**
   * @return an arrival's record, its origin the one {@link #origin} gives its
   *         folder, so that two records of a node name two origins
   */
  private static ArrivalFailureRecord arrival(Map<String, List<String>> list, String folderId) {
    return ArrivalFailureRecord.arrival("node", WS, DRIVE, folderId, list, origin(folderId));
  }

  /**
   * @return the origin an arrival's record into a folder names: john, from a
   *         path of his own per folder
   */
  private static ArrivalOrigin origin(String folderId) {
    return ArrivalOrigin.recorded(OWNER, WS, "/Users/j___/john/Private/from-" + folderId + "/node");
  }

  /**
   * @return the step of an arrival's record into a folder: its merge, for the
   *         record's origin
   */
  private static NodeArrivalStep merge(String folderId) {
    return NodeArrivalStep.arrival(folderId, origin(folderId));
  }

  private static ArrivalFailureRecord restore(Map<String, List<String>> list, String landingId, String keptAncestorId) {
    return ArrivalFailureRecord.restore("node", WS, DRIVE, list, landingId, keptAncestorId, RESTORER);
  }

  private static ArrivalFailureRecord ownDriveRestore(Map<String, List<String>> list, String landingId, String keptAncestorId) {
    return ArrivalFailureRecord.restore("node", WS, DRIVE, list, landingId, keptAncestorId, RESTORER, true);
  }

  private static ArrivalFailureRecord versionRestore(Map<String, List<String>> before, Map<String, List<String>> broughtBack) {
    return ArrivalFailureRecord.versionRestore("node", WS, DRIVE, before, broughtBack);
  }

}
