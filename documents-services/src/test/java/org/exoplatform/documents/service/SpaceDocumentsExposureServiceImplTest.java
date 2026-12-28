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
package org.exoplatform.documents.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.model.ExposedDocument;
import org.exoplatform.documents.model.ExposedDocumentPage;
import org.exoplatform.documents.model.PublicDocumentLink;
import org.exoplatform.documents.model.SharedOutsideDocument;
import org.exoplatform.documents.model.SharedOutsideDocumentPage;
import org.exoplatform.documents.model.SpaceDocumentsExposure;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.PublicDocumentLinkStorage;
import org.exoplatform.documents.storage.SpaceDocumentsExposureStorage;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.social.space.security.SpaceSecurityAudit;
import io.meeds.social.space.security.model.SpaceSecuritySettings;
import io.meeds.social.space.security.service.SpaceSecurityService;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SpaceDocumentsExposureServiceImplTest {

  private static final long                 SPACE_ID       = 1L;

  private static final long                 OTHER_SPACE_ID = 2L;

  private static final String               MANAGER        = "manager";

  @Mock
  private SpaceService                      spaceService;

  @Mock
  private SpaceSecurityService              spaceSecurityService;

  @Mock
  private SpaceSecuritySettings             settings;

  @Mock
  private DocumentFileStorage               documentFileStorage;

  @Mock
  private IdentityManager                   identityManager;

  private Space                             space;

  private FakeLinkStorage                   linkStorage;

  private FakeExposureStorage               exposureStorage;

  private SpaceDocumentsExposureServiceImpl service;

  private MockedStatic<SpaceSecurityAudit>  audit;

  @BeforeEach
  void setUp() throws Exception {
    space = space(SPACE_ID);
    when(spaceService.getSpaceById(SPACE_ID)).thenReturn(space);
    when(spaceSecurityService.canManageSpace(space, MANAGER)).thenReturn(true);
    when(spaceSecurityService.getSettings(SPACE_ID)).thenReturn(settings);
    when(spaceSecurityService.isDocumentsKeptInside(settings)).thenReturn(true);
    linkStorage = new FakeLinkStorage();
    exposureStorage = new FakeExposureStorage();
    service = new SpaceDocumentsExposureServiceImpl();
    ReflectionTestUtils.setField(service, "spaceService", spaceService);
    ReflectionTestUtils.setField(service, "spaceSecurityService", spaceSecurityService);
    ReflectionTestUtils.setField(service, "exposureStorage", exposureStorage);
    ReflectionTestUtils.setField(service, "publicDocumentLinkStorage", linkStorage);
    ReflectionTestUtils.setField(service, "documentFileStorage", documentFileStorage);
    ReflectionTestUtils.setField(service, "identityManager", identityManager);
    service.setLinksPageSize(2);
    audit = mockStatic(SpaceSecurityAudit.class);
  }

  @AfterEach
  void tearDown() {
    audit.close();
  }

  @Test
  void aTurnOnRemovesTheSpaceLinksAndTheirEveryoneAndLogsEachOne() {
    Doc linked = exposureStorage.add("linked", "Linked", SPACE_ID, "owner1", true, false);
    Doc otherSpace = exposureStorage.add("other", "Other", OTHER_SPACE_ID, "owner2", true, false);
    Doc unlinked = exposureStorage.add("unlinked", "Unlinked", SPACE_ID, "owner3", true, false);
    long linkedRow = linkStorage.add("linked");
    long otherRow = linkStorage.add("other");

    service.removePublicLinks(space, true, MANAGER);

    assertFalse(linkStorage.has(linkedRow));
    assertFalse(linked.everyone);
    assertTrue(linkStorage.has(otherRow));
    assertTrue(otherSpace.everyone);
    assertTrue(unlinked.everyone);
    // a fresh read only for the links of the space, never for every link of
    // the platform
    assertEquals(List.of("linked"), exposureStorage.prepared);
    audit.verify(() -> SpaceSecurityAudit.publicLinkRemoved(SPACE_ID, "linked", "owner1", MANAGER));
    audit.verify(() -> SpaceSecurityAudit.publicLinkRemoved(anyLong(), anyString(), nullable(String.class), anyString()),
                 times(1));
  }

  @Test
  void aTurnOffRemovesTheLeftoverLinksAndKeepsEveryone() {
    Doc linked = exposureStorage.add("linked", "Linked", SPACE_ID, "owner1", true, false);
    long linkedRow = linkStorage.add("linked");

    service.removePublicLinks(space, false, MANAGER);

    assertFalse(linkStorage.has(linkedRow));
    assertTrue(linked.everyone);
    audit.verify(() -> SpaceSecurityAudit.publicLinkRemoved(SPACE_ID, "linked", "owner1", MANAGER));
  }

  @Test
  void aDocumentMovedOutMidRunKeepsItsLinkAndItsEveryone() {
    Doc moved = exposureStorage.add("moved", "Moved", SPACE_ID, "owner1", true, false);
    Doc staying = exposureStorage.add("staying", "Staying", SPACE_ID, "owner2", true, false);
    long movedRow = linkStorage.add("moved");
    long stayingRow = linkStorage.add("staying");
    exposureStorage.afterSelection = selected -> moved.spaceId = OTHER_SPACE_ID;

    service.removePublicLinks(space, true, MANAGER);

    assertTrue(linkStorage.has(movedRow));
    assertTrue(moved.everyone);
    assertFalse(linkStorage.has(stayingRow));
    assertFalse(staying.everyone);
    audit.verify(() -> SpaceSecurityAudit.publicLinkRemoved(anyLong(), eq("moved"), nullable(String.class), anyString()),
                 never());
  }

  @Test
  void aLinkDeletedByItsOwnerMidRunIsSkippedAndTheWalkReachesTheNextLink() {
    Doc first = exposureStorage.add("a", "A", SPACE_ID, "ownerA", true, false);
    Doc revokedByItsOwner = exposureStorage.add("b", "B", SPACE_ID, "ownerB", true, false);
    Doc next = exposureStorage.add("c", "C", SPACE_ID, "ownerC", true, false);
    long rowA = linkStorage.add("a");
    long rowB = linkStorage.add("b");
    long rowC = linkStorage.add("c");
    exposureStorage.beforePrepare = documentId -> {
      if ("a".equals(documentId)) {
        linkStorage.rows.remove(rowB);
      }
    };

    service.removePublicLinks(space, true, MANAGER);

    assertTrue(linkStorage.rows.isEmpty());
    assertEquals(List.of(0L, rowB), linkStorage.reads);
    assertFalse(first.everyone);
    assertTrue(revokedByItsOwner.everyone);
    assertFalse(next.everyone);
    assertFalse(exposureStorage.prepared.contains("b"));
    assertTrue(linkStorage.deleted.containsAll(List.of(rowA, rowC)));
    audit.verify(() -> SpaceSecurityAudit.publicLinkRemoved(SPACE_ID, "a", "ownerA", MANAGER));
    audit.verify(() -> SpaceSecurityAudit.publicLinkRemoved(SPACE_ID, "c", "ownerC", MANAGER));
    audit.verify(() -> SpaceSecurityAudit.publicLinkRemoved(anyLong(), eq("b"), nullable(String.class), anyString()),
                 never());
  }

  @Test
  void aReCheckWhoseReadThrowsLeavesItsLinkAsItWasAndFailsTheChange() {
    exposureStorage.add("a", "A", SPACE_ID, "ownerA", true, false);
    Doc unreadable = exposureStorage.add("b", "B", SPACE_ID, "ownerB", true, false);
    Doc notReached = exposureStorage.add("c", "C", SPACE_ID, "ownerC", true, false);
    long rowA = linkStorage.add("a");
    long rowB = linkStorage.add("b");
    long rowC = linkStorage.add("c");
    exposureStorage.failingPrepare = "b";

    assertThrows(IllegalStateException.class, () -> service.removePublicLinks(space, true, MANAGER));

    assertFalse(linkStorage.has(rowA));
    assertTrue(linkStorage.has(rowB));
    assertTrue(unreadable.everyone);
    assertTrue(linkStorage.has(rowC));
    assertTrue(notReached.everyone);
  }

  @Test
  void aLinkReCheckWhoseReadThrowsLeavesItsLinkAsItWasAndFailsTheChange() {
    exposureStorage.add("a", "A", SPACE_ID, "ownerA", true, false);
    Doc unreadable = exposureStorage.add("b", "B", SPACE_ID, "ownerB", true, false);
    long rowA = linkStorage.add("a");
    long rowB = linkStorage.add("b");
    linkStorage.failingExists = rowB;

    assertThrows(IllegalStateException.class, () -> service.removePublicLinks(space, true, MANAGER));

    assertFalse(linkStorage.has(rowA));
    assertTrue(linkStorage.has(rowB));
    assertTrue(unreadable.everyone);
    assertFalse(exposureStorage.prepared.contains("b"));
  }

  @Test
  void aSelectionWhoseReadThrowsFailsTheChangeBeforeAnyRemoval() {
    exposureStorage.add("a", "A", SPACE_ID, "ownerA", true, false);
    long rowA = linkStorage.add("a");
    exposureStorage.failingSelection = true;

    assertThrows(IllegalStateException.class, () -> service.removePublicLinks(space, true, MANAGER));

    assertTrue(linkStorage.has(rowA));
  }

  @Test
  void theSharedOutsideCountIsWhatStaysSharedOnceTheSettingIsOn() throws Exception {
    exposureStorage.add("linkedAndShared", "Linked and shared", SPACE_ID, "o", false, true);
    exposureStorage.add("everyoneAndLinked", "Everyone and linked", SPACE_ID, "o", true, false);
    exposureStorage.add("sharedFolder", "Shared folder", SPACE_ID, "o", false, true);
    exposureStorage.add("everyoneOnly", "Everyone only", SPACE_ID, "o", true, false);
    exposureStorage.add("linkedOnly", "Linked only", SPACE_ID, "o", false, false);
    exposureStorage.add("otherSpaceEveryoneAndLinked", "Other space", OTHER_SPACE_ID, "o", true, false);
    linkStorage.add("linkedAndShared");
    linkStorage.add("everyoneAndLinked");
    linkStorage.add("linkedOnly");
    linkStorage.add("otherSpaceEveryoneAndLinked");

    SpaceDocumentsExposure before = service.getExposure(SPACE_ID, MANAGER);
    ExposedDocumentPage linkedBefore = service.getPublicLinkDocuments(SPACE_ID, 0, 10, MANAGER);

    // the linked document shared only with everyone is not counted: the
    // turn-on takes the everyone entry off its own access list with its link
    assertEquals(new SpaceDocumentsExposure(3, 3), before);
    assertEquals(before.publicLinks(), linkedBefore.size());
    assertEquals(Set.of("linkedAndShared", "everyoneAndLinked", "linkedOnly"), exposureStorage.everyoneIgnored);

    service.removePublicLinks(space, true, MANAGER);

    Set<String> sharedOnceOn = new HashSet<>(exposureStorage.getSharedOutsideDocuments(space, member -> false, Set.of())
                                                            .stream()
                                                            .map(ExposedDocument::id)
                                                            .toList());
    assertEquals(Set.of("linkedAndShared", "sharedFolder", "everyoneOnly"), sharedOnceOn);
    assertEquals(before.sharedOutside(), sharedOnceOn.size());
    assertEquals(new SpaceDocumentsExposure(0, 3), service.getExposure(SPACE_ID, MANAGER));
  }

  @Test
  void theSharedOutsideCountReadsTheMembersOfTheCachedSpace() throws Exception {
    space.setMembers(new String[] { "mary" });
    space.setManagers(new String[] { "root" });

    service.getExposure(SPACE_ID, MANAGER);

    assertTrue(exposureStorage.membership.test("mary"));
    assertTrue(exposureStorage.membership.test("root"));
    assertFalse(exposureStorage.membership.test("paul"));
  }

  @Test
  void thePublicLinkListIsSortedByNameThenIdPagedAndTotalled() throws Exception {
    exposureStorage.add("id-3", "beta", SPACE_ID, "o", false, false);
    exposureStorage.add("id-2", "Alpha", SPACE_ID, "o", false, false);
    exposureStorage.add("id-1", "alpha", SPACE_ID, "o", false, false);
    exposureStorage.add("id-4", "gamma", OTHER_SPACE_ID, "o", false, false);
    linkStorage.add("id-3");
    linkStorage.add("id-2");
    linkStorage.add("id-4");
    linkStorage.add("id-1");
    linkStorage.add("id-1");

    ExposedDocumentPage firstPage = service.getPublicLinkDocuments(SPACE_ID, 0, 2, MANAGER);
    ExposedDocumentPage secondPage = service.getPublicLinkDocuments(SPACE_ID, 2, 2, MANAGER);
    ExposedDocumentPage beyond = service.getPublicLinkDocuments(SPACE_ID, 5, 2, MANAGER);

    assertEquals(List.of("id-1", "id-2"), firstPage.documents().stream().map(ExposedDocument::id).toList());
    assertEquals(3, firstPage.size());
    assertEquals(List.of("id-3"), secondPage.documents().stream().map(ExposedDocument::id).toList());
    assertTrue(beyond.documents().isEmpty());
    assertEquals(3, beyond.size());
  }

  @Test
  void anUnknownSpaceIsNotFound() {
    assertThrows(ObjectNotFoundException.class, () -> service.getExposure(9L, MANAGER));
    assertThrows(ObjectNotFoundException.class, () -> service.getPublicLinkDocuments(9L, 0, 10, MANAGER));
  }

  @Test
  void aUserWhoDoesNotManageTheSpaceIsRefusedBeforeAnyRead() {
    exposureStorage.add("linked", "Linked", SPACE_ID, "o", true, true);
    linkStorage.add("linked");

    assertThrows(IllegalAccessException.class, () -> service.getExposure(SPACE_ID, "member"));
    assertThrows(IllegalAccessException.class, () -> service.getPublicLinkDocuments(SPACE_ID, 0, 10, "member"));
    assertThrows(IllegalAccessException.class, () -> service.getExposure(SPACE_ID, null));
    assertTrue(linkStorage.reads.isEmpty());
    assertEquals(0, exposureStorage.sharedOutsideReads);
  }

  @Test
  void anInvalidPageIsRefusedOnceTheRightIsChecked() {
    assertThrows(IllegalArgumentException.class, () -> service.getPublicLinkDocuments(SPACE_ID, -1, 10, MANAGER));
    assertThrows(IllegalArgumentException.class, () -> service.getPublicLinkDocuments(SPACE_ID, 0, 0, MANAGER));
    assertThrows(IllegalAccessException.class, () -> service.getPublicLinkDocuments(SPACE_ID, -1, 0, "member"));
  }

  /**
   * The shared-outside list, read with the setting on: every document names
   * the identities outside the space it is shared with, a linked document's
   * own everyone entry counts (TR-N1), and the list is sorted by name then
   * identifier, paged on the filtered result and totalled. Mutants: an
   * everyone entry ignored for a linked document; the raw order kept; the
   * page cut before the sort; the total of the page instead of the list's.
   */
  @Test
  void theSharedOutsideListNamesEachDocumentsIdentitiesSortedPagedAndTotalled() throws Exception {
    exposureStorage.add("b", "beta", SPACE_ID, "owner", false, false).outside.add("mary");
    exposureStorage.add("a2", "Alpha", SPACE_ID, "owner", false, true);
    Doc linked = exposureStorage.add("a1", "alpha", SPACE_ID, "owner", true, false);
    linkStorage.add("a1");
    exposureStorage.add("inside", "Inside", SPACE_ID, "owner", false, false);
    exposureStorage.add("other", "Other", OTHER_SPACE_ID, "owner", true, false);

    SharedOutsideDocumentPage first = service.getSharedOutsideDocuments(SPACE_ID, 0, 2, MANAGER);

    assertEquals(3, first.size());
    assertEquals(List.of("a1", "a2"), first.documents().stream().map(document -> document.document().id()).toList());
    assertEquals(List.of("any"), first.documents().get(0).outsideIdentities());
    assertEquals(List.of("*:/spaces/another"), first.documents().get(1).outsideIdentities());
    assertEquals(Set.of(), exposureStorage.everyoneIgnored);
    assertTrue(linked.everyone);

    SharedOutsideDocumentPage second = service.getSharedOutsideDocuments(SPACE_ID, 2, 2, MANAGER);
    assertEquals(3, second.size());
    assertEquals(List.of("b"), second.documents().stream().map(document -> document.document().id()).toList());
    assertEquals(List.of("mary"), second.documents().get(0).outsideIdentities());
    assertTrue(service.getSharedOutsideDocuments(SPACE_ID, 3, 2, MANAGER).documents().isEmpty());
  }

  /** A listing reads the members of the cached space, managers included, as the count does. */
  @Test
  void theSharedOutsideListReadsTheMembersOfTheCachedSpace() throws Exception {
    space.setMembers(new String[] { "member" });
    space.setManagers(new String[] { MANAGER });

    service.getSharedOutsideDocuments(SPACE_ID, 0, 20, MANAGER);

    assertTrue(exposureStorage.membership.test("member"));
    assertTrue(exposureStorage.membership.test(MANAGER));
    assertFalse(exposureStorage.membership.test("stranger"));
    verify(spaceSecurityService, never()).getCommittedMembers(anyLong(), any());
  }

  /**
   * While the space does not keep its documents inside in its committed row,
   * neither the list nor a revoke is answered, and nothing is read or
   * written. Mutants: the setting not read; the refusal after the storage.
   */
  @Test
  void theListAndARevokeAreRefusedWhileTheSpaceDoesNotKeepItsDocumentsInside() {
    exposureStorage.add("doc", "Doc", SPACE_ID, "owner", true, false);
    when(spaceSecurityService.isDocumentsKeptInside(settings)).thenReturn(false);

    IllegalAccessException list = assertThrows(IllegalAccessException.class,
                                               () -> service.getSharedOutsideDocuments(SPACE_ID, 0, 20, MANAGER));
    IllegalAccessException revoke = assertThrows(IllegalAccessException.class,
                                                 () -> service.revokeOutsideShares(SPACE_ID, "doc", MANAGER));

    assertEquals(SpaceDocumentsExposureServiceImpl.NOT_KEPT_INSIDE_MESSAGE, list.getMessage());
    assertEquals(SpaceDocumentsExposureServiceImpl.NOT_KEPT_INSIDE_MESSAGE, revoke.getMessage());
    assertEquals(0, exposureStorage.sharedOutsideReads);
    assertTrue(exposureStorage.revoked.isEmpty());
    audit.verifyNoInteractions();
  }

  /** A settings read that fails answers neither the list nor a revoke: nothing is read or written. */
  @Test
  void aSettingsReadThatFailsLeavesTheDocumentsUntouched() throws Exception {
    exposureStorage.add("doc", "Doc", SPACE_ID, "owner", true, false);
    when(spaceSecurityService.getSettings(SPACE_ID)).thenThrow(new IllegalStateException("unreadable"));

    assertThrows(IllegalStateException.class, () -> service.getSharedOutsideDocuments(SPACE_ID, 0, 20, MANAGER));
    assertThrows(IllegalStateException.class, () -> service.revokeOutsideShares(SPACE_ID, "doc", MANAGER));

    assertEquals(0, exposureStorage.sharedOutsideReads);
    assertTrue(exposureStorage.revoked.isEmpty());
  }

  /**
   * A user who does not manage the space is refused the list and a revoke
   * before the setting or any document is read. Mutant: the right checked
   * after the setting.
   */
  @Test
  void aUserWhoDoesNotManageTheSpaceIsRefusedTheListAndARevokeBeforeAnyRead() throws Exception {
    exposureStorage.add("doc", "Doc", SPACE_ID, "owner", true, false);

    IllegalAccessException list = assertThrows(IllegalAccessException.class,
                                               () -> service.getSharedOutsideDocuments(SPACE_ID, 0, 20, "member"));
    IllegalAccessException revoke = assertThrows(IllegalAccessException.class,
                                                 () -> service.revokeOutsideShares(SPACE_ID, "doc", "member"));
    assertThrows(IllegalAccessException.class, () -> service.revokeOutsideShares(SPACE_ID, "doc", " "));

    assertEquals(SpaceDocumentsExposureServiceImpl.NOT_ALLOWED_MESSAGE, list.getMessage());
    assertEquals(SpaceDocumentsExposureServiceImpl.NOT_ALLOWED_MESSAGE, revoke.getMessage());
    verify(spaceSecurityService, never()).getSettings(anyLong());
    assertEquals(0, exposureStorage.sharedOutsideReads);
    assertTrue(exposureStorage.revoked.isEmpty());
    assertThrows(ObjectNotFoundException.class, () -> service.getSharedOutsideDocuments(99L, 0, 20, MANAGER));
    assertThrows(ObjectNotFoundException.class, () -> service.revokeOutsideShares(99L, "doc", MANAGER));
  }

  /** A page out of range, or larger than the largest, is refused once the right and the setting are checked. */
  @Test
  void anInvalidPageOfTheSharedOutsideListIsRefused() {
    for (int[] page : new int[][] { { -1, 20 }, { 0, 0 }, { 0, -1 }, { 0, SpaceDocumentsExposureServiceImpl.MAX_PAGE_SIZE + 1 } }) {
      IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                      () -> service.getSharedOutsideDocuments(SPACE_ID, page[0], page[1], MANAGER));
      assertEquals(SpaceDocumentsExposureServiceImpl.INVALID_PAGE_MESSAGE, refusal.getMessage());
    }
    assertEquals(0, exposureStorage.sharedOutsideReads);
    assertThrows(IllegalAccessException.class, () -> service.getSharedOutsideDocuments(SPACE_ID, -1, 20, "member"));
  }

  /**
   * A revoke takes every access outside the space off the document, whatever
   * the count of identities, logs each one with the manager as its actor, and
   * removes the link from the Shared folder of each user and each space,
   * once for a space named by several memberships; everyone and a group hold
   * no link. Mutants: one identity logged for all; the actor or the source
   * changed; a link removed per membership; a link asked for everyone or a
   * group.
   */
  @Test
  void aRevokeTakesEveryOutsideAccessOffTheDocumentLogsEachIdentityAndRemovesTheirLinks() throws Exception {
    Doc document = exposureStorage.add("doc", "Doc", SPACE_ID, "owner", true, false);
    document.outside.addAll(List.of("mary", "manager:/spaces/other", "redactor:/spaces/other", "*:/platform/users"));
    Identity mary = identity("11");
    Identity otherIdentity = identity("22");
    when(identityManager.getOrCreateUserIdentity("mary")).thenReturn(mary);
    Space other = space(OTHER_SPACE_ID);
    other.setPrettyName("other");
    when(spaceService.getSpaceByGroupId("/spaces/other")).thenReturn(other);
    when(identityManager.getOrCreateSpaceIdentity("other")).thenReturn(otherIdentity);

    service.revokeOutsideShares(SPACE_ID, "doc", MANAGER);

    assertEquals(List.of("doc"), exposureStorage.revoked);
    assertTrue(document.outsideIdentities(Set.of()).isEmpty());
    for (String identity : List.of("*:/platform/users", "any", "manager:/spaces/other", "mary", "redactor:/spaces/other")) {
      audit.verify(() -> SpaceSecurityAudit.shareRevoked(SPACE_ID, "doc", identity, MANAGER, "revoke"));
    }
    audit.verify(() -> SpaceSecurityAudit.shareRevoked(anyLong(), anyString(), anyString(), anyString(), anyString()), times(5));
    verify(documentFileStorage).unShareDocument("doc", 11L);
    verify(documentFileStorage).unShareDocument("doc", 22L);
    verify(documentFileStorage, times(2)).unShareDocument(anyString(), anyLong());
    verify(identityManager, never()).getOrCreateUserIdentity("any");
  }

  /**
   * A removal reads each user's membership from the committed rows, once for
   * each user: a member there is inside whatever the cached space says.
   * Mutants: the cached members read; one read per test of the same user.
   */
  @Test
  void aRevokeReadsEachUsersMembershipFromTheCommittedRowsOnce() throws Exception {
    exposureStorage.add("doc", "Doc", SPACE_ID, "owner", true, false);
    space.setMembers(new String[] { "left" });
    when(spaceSecurityService.getCommittedMembers(SPACE_ID, List.of("joined"))).thenReturn(Set.of("joined"));
    when(spaceSecurityService.getCommittedMembers(SPACE_ID, List.of("left"))).thenReturn(Set.of());

    service.revokeOutsideShares(SPACE_ID, "doc", MANAGER);

    assertTrue(exposureStorage.revokeMembership.test("joined"));
    assertTrue(exposureStorage.revokeMembership.test("joined"));
    assertFalse(exposureStorage.revokeMembership.test("left"));
    verify(spaceSecurityService, times(1)).getCommittedMembers(SPACE_ID, List.of("joined"));
    verify(spaceSecurityService, times(1)).getCommittedMembers(SPACE_ID, List.of("left"));
  }

  /**
   * The links to a document of the trash went to the trash with it: its
   * revoke logs each identity and asks for no link. Mutant: the link asked
   * for, which answers a document of the trash as a missing one.
   */
  @Test
  void aRevokeOfADocumentOfTheTrashRemovesNoLink() throws Exception {
    Doc document = exposureStorage.add("doc", "Doc", SPACE_ID, "owner", false, false);
    document.outside.add("mary");
    document.trashed = true;
    Identity mary = identity("11");
    when(identityManager.getOrCreateUserIdentity("mary")).thenReturn(mary);
    when(documentFileStorage.isDocumentInTrash("doc")).thenReturn(true);

    service.revokeOutsideShares(SPACE_ID, "doc", MANAGER);

    audit.verify(() -> SpaceSecurityAudit.shareRevoked(SPACE_ID, "doc", "mary", MANAGER, "revoke"));
    verify(documentFileStorage, never()).unShareDocument(anyString(), anyLong());
  }

  /**
   * A quarantined document is out of the drive but its links stayed in their
   * Shared folders: its revoke removes them. Mutant: the links left for every
   * document out of the drive.
   */
  @Test
  void aRevokeOfAQuarantinedDocumentRemovesItsLinks() throws Exception {
    Doc document = exposureStorage.add("doc", "Doc", SPACE_ID, "owner", false, false);
    document.outside.add("mary");
    document.trashed = true;
    Identity mary = identity("11");
    when(identityManager.getOrCreateUserIdentity("mary")).thenReturn(mary);
    when(documentFileStorage.isDocumentInTrash("doc")).thenReturn(false);

    service.revokeOutsideShares(SPACE_ID, "doc", MANAGER);

    verify(documentFileStorage).unShareDocument("doc", 11L);
  }

  /**
   * A document that does not exist, or that is not the space's, is not found:
   * nothing is logged and no link is removed. Mutant: the missing document
   * answered as revoked.
   */
  @Test
  void aRevokeOfADocumentThatIsNotTheSpacesIsNotFound() throws Exception {
    exposureStorage.add("elsewhere", "Elsewhere", OTHER_SPACE_ID, "owner", true, false);

    assertThrows(ObjectNotFoundException.class, () -> service.revokeOutsideShares(SPACE_ID, "elsewhere", MANAGER));
    assertThrows(ObjectNotFoundException.class, () -> service.revokeOutsideShares(SPACE_ID, "missing", MANAGER));

    audit.verifyNoInteractions();
    verifyNoInteractions(documentFileStorage);
  }

  /** A document that holds no access outside the space is left as it is: nothing is logged, no link is removed. */
  @Test
  void aRevokeOfADocumentSharedWithNobodyOutsideLogsNothing() throws Exception {
    exposureStorage.add("inside", "Inside", SPACE_ID, "owner", false, false);

    service.revokeOutsideShares(SPACE_ID, "inside", MANAGER);

    audit.verifyNoInteractions();
    verifyNoInteractions(documentFileStorage);
  }

  /**
   * A link that cannot be removed leaves the access revoked and logged, and
   * the other links are still removed; a recipient that no longer exists has
   * none. Mutants: the failure passed on; the links after it left.
   */
  @Test
  void aLinkThatCannotBeRemovedLeavesTheRevokeDoneAndTheOtherLinksRemoved() throws Exception {
    Doc document = exposureStorage.add("doc", "Doc", SPACE_ID, "owner", false, false);
    document.outside.addAll(List.of("gone", "mary", "zoe"));
    Identity mary = identity("11");
    Identity zoe = identity("12");
    when(identityManager.getOrCreateUserIdentity("mary")).thenReturn(mary);
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(zoe);
    doThrow(new IllegalStateException("unreadable")).when(documentFileStorage).unShareDocument("doc", 11L);

    service.revokeOutsideShares(SPACE_ID, "doc", MANAGER);

    audit.verify(() -> SpaceSecurityAudit.shareRevoked(anyLong(), anyString(), anyString(), anyString(), anyString()), times(3));
    verify(documentFileStorage).unShareDocument("doc", 11L);
    verify(documentFileStorage).unShareDocument("doc", 12L);
    verify(documentFileStorage, times(2)).unShareDocument(anyString(), anyLong());
  }

  private static Identity identity(String id) {
    Identity identity = mock(Identity.class);
    when(identity.getId()).thenReturn(id);
    return identity;
  }

  private static Space space(long id) {
    Space space = new Space();
    space.setId(String.valueOf(id));
    space.setGroupId("/spaces/space" + id);
    return space;
  }

  private static class Doc {
    final String id;

    final String name;

    final String owner;

    long         spaceId;

    boolean      everyone;

    boolean      sharedWithOthers;

    /** The identities outside the space a test names, beside the two flags */
    List<String> outside = new ArrayList<>();

    boolean      trashed;

    Doc(String id, String name, long spaceId, String owner, boolean everyone, boolean sharedWithOthers) {
      this.id = id;
      this.name = name;
      this.spaceId = spaceId;
      this.owner = owner;
      this.everyone = everyone;
      this.sharedWithOthers = sharedWithOthers;
    }

    ExposedDocument toExposedDocument() {
      return new ExposedDocument(id, name, "application/pdf", false, owner);
    }

    List<String> outsideIdentities(Set<String> everyoneIgnored) {
      List<String> identities = new ArrayList<>(outside);
      if (sharedWithOthers) {
        identities.add("*:/spaces/another");
      }
      if (everyone && !everyoneIgnored.contains(id)) {
        identities.add("any");
      }
      return identities.stream().sorted().toList();
    }
  }

  private static class FakeExposureStorage implements SpaceDocumentsExposureStorage {
    final Map<String, Doc>       documents   = new LinkedHashMap<>();

    Consumer<Collection<String>> afterSelection = selected -> {
    };

    Consumer<String>             beforePrepare  = documentId -> {
    };

    String                       failingPrepare;

    boolean                      failingSelection;

    int                          sharedOutsideReads;

    Predicate<String>            membership;

    Set<String>                  everyoneIgnored;

    final List<String>           prepared       = new ArrayList<>();

    final List<String>           revoked        = new ArrayList<>();

    Predicate<String>            revokeMembership;

    Doc add(String id, String name, long spaceId, String owner, boolean everyone, boolean sharedWithOthers) {
      Doc document = new Doc(id, name, spaceId, owner, everyone, sharedWithOthers);
      documents.put(id, document);
      return document;
    }

    @Override
    public List<ExposedDocument> getSpaceDocuments(Space space, Collection<String> documentIds) {
      if (failingSelection) {
        throw new IllegalStateException("unreadable");
      }
      List<ExposedDocument> result = new ArrayList<>();
      for (String documentId : documentIds) {
        Doc document = documents.get(documentId);
        if (document != null && document.spaceId == Long.parseLong(space.getId())) {
          result.add(document.toExposedDocument());
        }
      }
      afterSelection.accept(documentIds);
      return result;
    }

    @Override
    public List<SharedOutsideDocument> getOutsideAccess(Space space, Predicate<String> isMember, Set<String> everyoneIgnored) {
      sharedOutsideReads++;
      membership = isMember;
      this.everyoneIgnored = everyoneIgnored;
      return documents.values()
                      .stream()
                      .filter(document -> document.spaceId == Long.parseLong(space.getId()))
                      .filter(document -> !document.outsideIdentities(everyoneIgnored).isEmpty())
                      .map(document -> new SharedOutsideDocument(document.toExposedDocument(),
                                                                 document.outsideIdentities(everyoneIgnored),
                                                                 document.trashed))
                      .toList();
    }

    @Override
    public SharedOutsideDocument revokeOutsideAccess(Space space, String documentId, Predicate<String> isMember) {
      revoked.add(documentId);
      revokeMembership = isMember;
      Doc document = documents.get(documentId);
      if (document == null || document.spaceId != Long.parseLong(space.getId())) {
        return null;
      }
      List<String> identities = document.outsideIdentities(Set.of());
      document.outside.clear();
      document.sharedWithOthers = false;
      document.everyone = false;
      return new SharedOutsideDocument(document.toExposedDocument(), identities, document.trashed);
    }

    @Override
    public ExposedDocument prepareLinkRemoval(Space space, String documentId, boolean removeEveryone) {
      prepared.add(documentId);
      beforePrepare.accept(documentId);
      if (documentId.equals(failingPrepare)) {
        throw new IllegalStateException("unreadable");
      }
      Doc document = documents.get(documentId);
      if (document == null || document.spaceId != Long.parseLong(space.getId())) {
        return null;
      }
      if (removeEveryone) {
        document.everyone = false;
      }
      return document.toExposedDocument();
    }
  }

  private static class FakeLinkStorage extends PublicDocumentLinkStorage {
    final TreeMap<Long, String> rows    = new TreeMap<>();

    final List<Long>            reads   = new ArrayList<>();

    final List<Long>            deleted = new ArrayList<>();

    long                        nextId  = 10;

    long                        failingExists;

    long add(String nodeId) {
      long id = nextId++;
      rows.put(id, nodeId);
      return id;
    }

    boolean has(long id) {
      return rows.containsKey(id);
    }

    @Override
    public List<PublicDocumentLink> getLinksAfter(long lastId, int limit) {
      reads.add(lastId);
      return rows.tailMap(lastId, false)
                 .entrySet()
                 .stream()
                 .limit(limit)
                 .map(row -> new PublicDocumentLink(row.getKey(), row.getValue()))
                 .toList();
    }

    @Override
    public boolean linkExists(long id) {
      if (id == failingExists) {
        throw new IllegalStateException("database unreachable");
      }
      return rows.containsKey(id);
    }

    @Override
    public boolean deleteLink(long id) {
      boolean removed = rows.remove(id) != null;
      if (removed) {
        deleted.add(id);
      }
      return removed;
    }
  }

}
