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
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;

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

  private static final Predicate<Map<String, List<String>>> KEPT        = list -> list != null && list.containsKey(MANAGERS);

  @Test
  void testAnArrivalStartsFromItsListMergesItsFolderAndExpectsItsList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(ARRIVED, "folder")), KEPT);

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(ARRIVED, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("folder")), plan.steps());
    assertEquals(ARRIVED, plan.expectedList());
    assertEquals("folder", plan.testFolderId());
    assertFalse(plan.versionRestoresOnly());
  }

  @Test
  void testAnArrivalWithNoDestinationFolderMergesTheFolderTheNodeIsStoredIn() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(ARRIVED, null)), KEPT);

    assertEquals(List.of(NodeArrivalStep.arrival(null)), plan.steps());
    assertNull(plan.testFolderId());
  }

  @Test
  void testALastArrivalWithNoListIsTheCurrentListTestWithItsFolder() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(SECOND, "first"), arrival(null, "second")), KEPT);

    assertEquals(ArrivalRetryPlanKind.CURRENT_LIST_TEST, plan.kind());
    assertEquals("second", plan.testFolderId());
    assertNull(plan.steps());
  }

  @Test
  void testALeadingArrivalWithNoListStartsFromTheNextRecordsList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(null, "first"), arrival(SECOND, "second")), KEPT);

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(SECOND, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("first"), NodeArrivalStep.arrival("second")), plan.steps());
    assertEquals(SECOND, plan.expectedList());
  }

  @Test
  void testARestoreTheSpaceKeepsGetsTheMemberKeepRule() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(restore(SAVED, "landing", "ancestor")), KEPT);

    assertEquals(List.of(NodeArrivalStep.memberKeep()), plan.steps());
    assertEquals(SAVED, plan.expectedList());
    assertEquals("ancestor", plan.testFolderId());
  }

  @Test
  void testAnArrivingRestoreMergesItsKeptAncestorOrElseTheLandingFolder() {
    assertEquals(List.of(NodeArrivalStep.arrival("ancestor")),
                 ArrivalRecordFold.fold(List.of(restore(ARRIVED, "landing", "ancestor")), KEPT).steps());
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(restore(ARRIVED, "landing", null)), KEPT);
    assertEquals(List.of(NodeArrivalStep.arrival("landing")), plan.steps());
    assertEquals("landing", plan.testFolderId());
  }

  @Test
  void testALastRestoreWithNoListIsTheCurrentListTestWithItsKeptAncestorOrLandingFolder() {
    ArrivalRetryPlan withAncestor = ArrivalRecordFold.fold(List.of(restore(null, "landing", "ancestor")), KEPT);
    assertEquals(ArrivalRetryPlanKind.CURRENT_LIST_TEST, withAncestor.kind());
    assertEquals("ancestor", withAncestor.testFolderId());
    assertEquals("landing", ArrivalRecordFold.fold(List.of(restore(null, "landing", null)), KEPT).testFolderId());
  }

  @Test
  void testALeadingRestoreWithNoListIsDecidedOnTheListTheFoldStartsFrom() {
    assertEquals(List.of(NodeArrivalStep.memberKeep(), NodeArrivalStep.arrival("folder")),
                 ArrivalRecordFold.fold(List.of(restore(null, "landing", null), arrival(SAVED, "folder")), KEPT).steps());
    assertEquals(List.of(NodeArrivalStep.arrival("landing"), NodeArrivalStep.arrival("folder")),
                 ArrivalRecordFold.fold(List.of(restore(null, "landing", null), arrival(ARRIVED, "folder")), KEPT).steps());
  }

  @Test
  void testAVersionRestorePutsBackTheListFromBeforeItWhileTheBroughtBackOneStays() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(BEFORE, BROUGHT)), KEPT);

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertEquals(BEFORE, plan.startingList());
    assertEquals(List.of(), plan.steps());
    assertEquals(BROUGHT, plan.expectedList());
    assertTrue(plan.versionRestoresOnly());
    assertNull(plan.testFolderId());
  }

  @Test
  void testAVersionRestoreWithNoBroughtBackListExpectsNoListOfItsOwn() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(BEFORE, null)), KEPT);

    assertEquals(ArrivalRetryPlanKind.FOLD, plan.kind());
    assertNull(plan.expectedList());
  }

  @Test
  void testAVersionRestoreOfADocumentThatReadItsParentsListDropsItsOwnList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(null, BROUGHT)), KEPT);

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
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(null, BROUGHT), versionRestore(BROUGHT, BEFORE)), KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BEFORE, plan.expectedList());
    assertNull(plan.startingList());
  }

  @Test
  void testAVersionRestoreBeforeAnArrivalStartsFromItsBeforeAndExpectsTheArrivalsList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(BEFORE, BROUGHT), arrival(ARRIVED, "folder")), KEPT);

    assertEquals(BEFORE, plan.startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("folder")), plan.steps());
    assertEquals(ARRIVED, plan.expectedList());
    assertFalse(plan.versionRestoresOnly());
    assertEquals("folder", plan.testFolderId());
  }

  @Test
  void testAVersionRestoreAfterAnArrivalExpectsTheBroughtBackList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(ARRIVED, "folder"), versionRestore(BEFORE, BROUGHT)), KEPT);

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
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(versionRestore(null, BROUGHT), arrival(ARRIVED, "folder")), KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(ARRIVED, plan.expectedList());
    assertEquals("folder", plan.testFolderId());
    assertFalse(plan.versionRestoresOnly());
  }

  /**
   * An arrival that recorded no list starts from the next record's starting
   * list: a version restore of a document that read its parent's list, whose
   * 'before' is no list of its own. The node's own list is taken away, while
   * it is the one the last failure left. Kills a start skipping that 'before'.
   */
  @Test
  void testALeadingRestoreWithNoListThenAVersionRestoreWithNoBeforeDropTheOwnList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(restore(null, "landing", null), versionRestore(null, BROUGHT)), KEPT);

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
                                                           versionRestore(null, BROUGHT),
                                                           arrival(ARRIVED, "second")),
                                                   KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(ARRIVED, plan.expectedList());
    assertEquals("second", plan.testFolderId());
  }

  @Test
  void testALeadingArrivalWithNoListThenAVersionRestoreWithNoBeforeDropTheOwnList() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(null, "folder"), versionRestore(null, BROUGHT)), KEPT);

    assertEquals(ArrivalRetryPlanKind.DROP_OWN_LIST, plan.kind());
    assertEquals(BROUGHT, plan.expectedList());
    assertEquals("folder", plan.testFolderId());
    assertFalse(plan.versionRestoresOnly());
  }


  @Test
  void testTheCurrentListTestKeepsASavedListAndMergesTheFolderIntoAnyOther() {
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(List.of(arrival(null, "folder")), KEPT);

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
