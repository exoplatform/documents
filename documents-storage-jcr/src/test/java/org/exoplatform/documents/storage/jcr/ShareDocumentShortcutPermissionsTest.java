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
package org.exoplatform.documents.storage.jcr;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.jcr.AccessDeniedException;
import javax.jcr.Node;
import javax.jcr.Property;
import javax.jcr.Session;
import javax.jcr.nodetype.NodeType;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkStorageActionService;
import org.exoplatform.documents.storage.jcr.search.DocumentSearchServiceConnector;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessControlEntry;
import org.exoplatform.services.jcr.access.AccessControlList;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.upload.UploadService;

/**
 * The shortcut a share puts in the recipient's {@code Shared} folder carries,
 * for each identity of the document's access list, the rights that identity
 * holds on the document: no identity gets the rights another entry of the list
 * grants, and a later change of the document's access reaches the shortcut at
 * the next share, written in the system session the share opens. A shortcut of
 * another file is left as it is. The list handed to the shortcut is read from
 * the shared document. The tests run the share against a document whose list
 * orders a reader after the owner, with a shortcut that keeps what it is
 * given, as a repository node does.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShareDocumentShortcutPermissionsTest {

  private static final String                                 SPACE_GROUP    = "/spaces/legal";

  private static final String                                 SPACE_MEMBERS  = "*:" + SPACE_GROUP;

  private static final String                                 ADMINISTRATORS = "*:/platform/administrators";

  private static final String                                 SHORTCUT_NAME  = "report.docx";

  private static final String[]                               READ           = { PermissionType.READ };

  @Mock
  private SpaceService                                        spaceService;

  @Mock
  private RepositoryService                                   repositoryService;

  @Mock
  private IdentityManager                                     identityManager;

  @Mock
  private NodeHierarchyCreator                                nodeHierarchyCreator;

  @Mock
  private ListenerService                                     listenerService;

  @Mock
  private UploadService                                       uploadService;

  @Mock
  private IdentityRegistry                                    identityRegistry;

  @Mock
  private ActivityManager                                     activityManager;

  @Mock
  private BulkStorageActionService                            bulkStorageActionService;

  @Mock
  private org.exoplatform.services.cms.documents.DocumentService documentService;

  @Mock
  private DocumentSearchServiceConnector                      documentSearchServiceConnector;

  @Mock
  private TrashStorage                                        trashStorage;

  @Mock
  private ManageableRepository                                repository;

  @Mock
  private RepositoryEntry                                     repositoryEntry;

  @Mock
  private SessionProvider                                     systemProvider;

  @Mock
  private SessionProvider                                     userProvider;

  @Mock
  private Session                                             systemSession;

  @Mock
  private Session                                             userSession;

  @Mock
  private org.exoplatform.social.core.identity.model.Identity recipient;

  /** The shortcut as the sharing user's session reads it. */
  @Mock
  private ExtendedNode                                        shortcut;

  /** The same shortcut as the system session reads it. */
  @Mock
  private ExtendedNode                                        systemShortcut;

  private org.exoplatform.services.security.Identity          aclIdentity;

  private MockedStatic<JCRDocumentsUtil>                      jcrDocumentsUtil;

  private MockedStatic<SessionProvider>                       sessionProviderStatic;

  private JCRDocumentFileStorage                              storage;

  /** The list the shortcut holds, null while it is not created. */
  private Map<String, String[]>                               shortcutList;

  /** The id of the node the shortcut points to, null while it is not set. */
  private String                                              shortcutTarget;

  /** The space's {@code Shared} folder, as the system session reads it. */
  private ExtendedNode                                        systemSharedFolder;

  @BeforeEach
  void setUp() throws Exception {
    jcrDocumentsUtil = mockStatic(JCRDocumentsUtil.class);
    sessionProviderStatic = mockStatic(SessionProvider.class);
    aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    sessionProviderStatic.when(SessionProvider::createSystemProvider).thenReturn(systemProvider);
    when(systemProvider.getSession("collaboration", repository)).thenReturn(systemSession);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                    .thenReturn(userProvider);
    when(userProvider.getSession("collaboration", repository)).thenReturn(userSession);
    when(identityManager.getIdentity("5")).thenReturn(recipient);
    keepWhatTheShortcutIsGiven();
    storage = new JCRDocumentFileStorage(nodeHierarchyCreator,
                                         repositoryService,
                                         documentSearchServiceConnector,
                                         identityManager,
                                         spaceService,
                                         listenerService,
                                         uploadService,
                                         identityRegistry,
                                         activityManager,
                                         bulkStorageActionService,
                                         documentService,
                                         trashStorage);
  }

  @AfterEach
  void tearDown() {
    jcrDocumentsUtil.close();
    sessionProviderStatic.close();
  }

  /**
   * A document shared with a space: the list orders the owner before the
   * space's members, the administrators and « any », so a list that grows
   * from entry to entry hands the owner's four rights to each of them. Each
   * identity gets its own rights: members and « any » read only, the owner and
   * the administrators their full grant. Mutants: the list shared by every
   * identity (the reported defect); only the first right of each identity;
   * every identity but the owner capped at read.
   *
   * @throws Exception never
   */
  @Test
  void aShareToASpaceGivesEachIdentityOnlyItsOwnRightsOnTheShortcut() throws Exception {
    spaceRecipient();
    ExtendedNode document = document("doc",
                                     acl(grant("john", PermissionType.ALL),
                                         grant(SPACE_MEMBERS, READ),
                                         grant("any", READ),
                                         grant(ADMINISTRATORS, PermissionType.ALL)));

    storage.shareDocument("doc", 5L, aclIdentity, false);

    Map<String, String[]> permissions = writtenList();
    assertEquals(Set.of("john", SPACE_MEMBERS, "any", ADMINISTRATORS), permissions.keySet());
    assertArrayEquals(PermissionType.ALL, permissions.get("john"));
    assertArrayEquals(READ, permissions.get(SPACE_MEMBERS));
    assertArrayEquals(READ, permissions.get("any"));
    assertArrayEquals(PermissionType.ALL, permissions.get(ADMINISTRATORS));
    assertEquals("doc-uuid", shortcutTarget);
    verify(document, never()).setPermissions(any());
  }

  /**
   * A space granted edit on the document keeps edit on the shortcut: the
   * identity holds the same four rights there as on the document. Mutant: the
   * rights of a space capped at read.
   *
   * @throws Exception never
   */
  @Test
  void aShareToASpaceGrantedEditKeepsItsEditRightOnTheShortcut() throws Exception {
    spaceRecipient();
    document("doc", acl(grant("john", PermissionType.ALL), grant(SPACE_MEMBERS, PermissionType.ALL)));

    storage.shareDocument("doc", 5L, aclIdentity, false);

    Map<String, String[]> permissions = writtenList();
    assertArrayEquals(PermissionType.ALL, permissions.get(SPACE_MEMBERS));
    assertArrayEquals(PermissionType.ALL, permissions.get("john"));
  }

  /**
   * A collaborator lowered from edit to read after the first share holds read
   * only on the shortcut once the document is shared again, though the
   * space's own entries did not change. The list is written in the system
   * session, not in the sharing user's. Mutants: the early return deciding on
   * the space's entries alone; deciding on the identities alone, not on their
   * rights; the list written in the sharing user's session.
   *
   * @throws Exception never
   */
  @Test
  void aMemberLoweredFromEditToReadHoldsReadOnlyOnTheShortcutAfterTheNextShare() throws Exception {
    spaceRecipient();
    ExtendedNode document = document("doc",
                                     acl(grant("john", PermissionType.ALL),
                                         grant("mary", PermissionType.ALL),
                                         grant(SPACE_MEMBERS, READ)));
    storage.shareDocument("doc", 5L, aclIdentity, false);
    assertArrayEquals(PermissionType.ALL, writtenList().get("mary"));
    when(document.getACL()).thenReturn(acl(grant("john", PermissionType.ALL),
                                           grant("mary", READ),
                                           grant(SPACE_MEMBERS, READ)));

    storage.shareDocument("doc", 5L, aclIdentity, false);

    verify(shortcut, times(1)).setPermissions(any());
    verify(systemShortcut, times(1)).setPermissions(any());
    verify(systemSession, times(1)).save();
    verify(userSession, times(2)).save();
    Map<String, String[]> permissions = writtenList();
    assertArrayEquals(READ, permissions.get("mary"));
    assertArrayEquals(READ, permissions.get(SPACE_MEMBERS));
    assertArrayEquals(PermissionType.ALL, permissions.get("john"));
  }

  /**
   * A collaborator removed from the document after the first share has no
   * entry on the shortcut once the document is shared again. Mutant: the early
   * return deciding on the space's entries alone.
   *
   * @throws Exception never
   */
  @Test
  void aRemovedMemberHasNoEntryOnTheShortcutAfterTheNextShare() throws Exception {
    spaceRecipient();
    ExtendedNode document = document("doc",
                                     acl(grant("john", PermissionType.ALL),
                                         grant("mary", PermissionType.ALL),
                                         grant(SPACE_MEMBERS, READ)));
    storage.shareDocument("doc", 5L, aclIdentity, false);
    assertEquals(Set.of("john", "mary", SPACE_MEMBERS), writtenList().keySet());
    when(document.getACL()).thenReturn(acl(grant("john", PermissionType.ALL), grant(SPACE_MEMBERS, READ)));

    storage.shareDocument("doc", 5L, aclIdentity, false);

    verify(systemShortcut, times(1)).setPermissions(any());
    assertEquals(Set.of("john", SPACE_MEMBERS), writtenList().keySet());
  }

  /**
   * A shortcut created before the list was split by identity: the space comes
   * first in the document's list, so its own entries are the ones the document
   * holds, and the identity listed after the owner holds the owner's rights on
   * the shortcut. The next share writes it again with the document's rights
   * per identity. Mutant: the early return deciding on the space's entries
   * alone.
   *
   * @throws Exception never
   */
  @Test
  void aShortcutHoldingMoreRightsThanTheDocumentIsAlignedAtTheNextShare() throws Exception {
    Node sharedForUser = spaceRecipient();
    document("doc", acl(grant(SPACE_MEMBERS, READ), grant("john", PermissionType.ALL), grant("any", READ)));
    shortcutList = Map.of(SPACE_MEMBERS,
                          READ,
                          "john",
                          new String[] { "read", "read", "add_node", "set_property", "remove" },
                          "any",
                          new String[] { "read", "read", "add_node", "set_property", "remove", "read" });
    shortcutTarget = "doc-uuid";

    storage.shareDocument("doc", 5L, aclIdentity, false);

    verify(shortcut, never()).setPermissions(any());
    verify(systemShortcut, times(1)).setPermissions(any());
    Map<String, String[]> permissions = writtenList();
    assertArrayEquals(READ, permissions.get("any"));
    assertArrayEquals(READ, permissions.get(SPACE_MEMBERS));
    assertArrayEquals(PermissionType.ALL, permissions.get("john"));
    verify(sharedForUser, never()).addNode(anyString(), anyString());
  }

  /**
   * The share with a notification of a document in the trash, to a space whose
   * shortcut of the document holds other entries: a platform administrator
   * aligns the shortcut and the notification goes out once, the document being
   * resolved for the sharer; anyone else is refused as for a missing document,
   * and nothing is written or sent. Mutant: the sharer left out of the
   * notification, which then answers a document in the trash as missing to
   * everyone.
   *
   * @throws Exception never
   */
  @Test
  void aShareOfATrashedDocumentWithANotificationAlignsTheShortcutForAnAdministratorOnly() throws Exception {
    spaceRecipient();
    ExtendedNode document = document("doc",
                                     acl(grant(SPACE_MEMBERS, READ), grant("john", PermissionType.ALL), grant("any", READ)));
    shortcutList = Map.of(SPACE_MEMBERS,
                          READ,
                          "john",
                          new String[] { "read", "read", "add_node", "set_property", "remove" },
                          "any",
                          new String[] { "read", "read", "add_node", "set_property", "remove", "read" });
    shortcutTarget = "doc-uuid";
    when(trashStorage.isInTrash(document)).thenReturn(true);

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> storage.shareDocument("doc", 5L, aclIdentity, true));
    assertInstanceOf(ObjectNotFoundException.class, refusal.getCause());
    verify(systemShortcut, never()).setPermissions(any());
    verify(listenerService, never()).broadcast(eq("share_document_event"), any(), any());

    when(aclIdentity.isMemberOf(any(MembershipEntry.class))).thenReturn(true);
    assertDoesNotThrow(() -> storage.shareDocument("doc", 5L, aclIdentity, true),
                       "a platform administrator shares and notifies a document in the trash");

    verify(systemShortcut, times(1)).setPermissions(any());
    assertArrayEquals(PermissionType.ALL, writtenList().get("john"));
    assertArrayEquals(READ, writtenList().get("any"));
    verify(listenerService, times(1)).broadcast("share_document_event", recipient, document);
  }

  /**
   * A share that changes nothing leaves the shortcut as it is: it is not
   * written again and not pointed again. Mutant: the early return dropped.
   *
   * @throws Exception never
   */
  @Test
  void aShareThatChangesNothingLeavesTheShortcutUntouched() throws Exception {
    spaceRecipient();
    document("doc", acl(grant("john", PermissionType.ALL), grant(SPACE_MEMBERS, READ), grant("any", READ)));
    storage.shareDocument("doc", 5L, aclIdentity, false);

    storage.shareDocument("doc", 5L, aclIdentity, false);

    verify(shortcut, times(1)).setPermissions(any());
    verify(systemShortcut, never()).setPermissions(any());
    verify(shortcut, times(1)).setProperty(NodeTypeConstants.EXO_SYMLINK_UUID, "doc-uuid");
  }

  /**
   * The second file shared into the space under a name its {@code Shared}
   * folder already holds leaves that shortcut as it is: it still points to the
   * first file with the first file's rights, nothing is thrown and the share
   * returns, so the other recipients of the save are shared. Mutants: the
   * shortcut of the first file aligned with the second file's rights; the
   * refusal thrown out of the share.
   *
   * @throws Exception never
   */
  @Test
  void aSecondFileOfTheSameNameLeavesTheShortcutOfTheFirstFileAsItIs() throws Exception {
    spaceRecipient();
    document("doc", acl(grant("john", PermissionType.ALL), grant(SPACE_MEMBERS, PermissionType.ALL)));
    storage.shareDocument("doc", 5L, aclIdentity, false);
    Map<String, String[]> listOfTheFirstFile = writtenList();
    document("doc2", acl(grant("mary", PermissionType.ALL), grant(SPACE_MEMBERS, READ)));

    assertDoesNotThrow(() -> storage.shareDocument("doc2", 5L, aclIdentity, false));

    assertEquals("doc-uuid", shortcutTarget);
    assertEquals(listOfTheFirstFile, writtenList());
    verify(shortcut, times(1)).setPermissions(any());
    verify(systemShortcut, never()).setPermissions(any());
    verify(shortcut, times(1)).setProperty(eq(NodeTypeConstants.EXO_SYMLINK_UUID), anyString());
  }

  /**
   * The sessions a share opens are closed once the shortcut is aligned.
   *
   * @throws Exception never
   */
  @Test
  void theSessionsAreClosedAfterAShortcutIsAligned() throws Exception {
    spaceRecipient();
    document("doc", acl(grant("john", PermissionType.ALL), grant(SPACE_MEMBERS, READ)));
    shortcutList = Map.of("john", PermissionType.ALL, SPACE_MEMBERS, PermissionType.ALL);
    shortcutTarget = "doc-uuid";

    storage.shareDocument("doc", 5L, aclIdentity, false);

    verify(systemShortcut, times(1)).setPermissions(any());
    verify(systemProvider, times(1)).close();
    verify(userProvider, times(1)).close();
  }

  /**
   * The sessions a share opens are closed when the share returns without
   * touching a shortcut of another file.
   *
   * @throws Exception never
   */
  @Test
  void theSessionsAreClosedAfterAShortcutOfAnotherFileIsLeftAsItIs() throws Exception {
    spaceRecipient();
    document("doc2", acl(grant("john", PermissionType.ALL), grant(SPACE_MEMBERS, READ)));
    shortcutList = Map.of("john", PermissionType.ALL, SPACE_MEMBERS, PermissionType.ALL);
    shortcutTarget = "doc-uuid";

    storage.shareDocument("doc2", 5L, aclIdentity, false);

    verify(systemProvider, times(1)).close();
    verify(userProvider, times(1)).close();
  }

  /**
   * The sessions a share opens are closed when the alignment fails.
   *
   * @throws Exception never
   */
  @Test
  void theSessionsAreClosedWhenTheAlignmentFails() throws Exception {
    spaceRecipient();
    document("doc", acl(grant("john", PermissionType.ALL), grant(SPACE_MEMBERS, READ)));
    shortcutList = Map.of("john", PermissionType.ALL, SPACE_MEMBERS, PermissionType.ALL);
    shortcutTarget = "doc-uuid";
    doThrow(new AccessDeniedException()).when(systemShortcut).setPermissions(any());

    assertThrows(IllegalStateException.class, () -> storage.shareDocument("doc", 5L, aclIdentity, false));

    verify(systemProvider, times(1)).close();
    verify(userProvider, times(1)).close();
  }

  /**
   * A document shared with a user: the shortcut carries the recipient's rights
   * alone, whatever the owner and the administrators hold. The other branch of
   * the same method; pinned so that a change to the space branch's list
   * cannot reach it. Mutant: every identity of the list handed to the user's
   * shortcut.
   *
   * @throws Exception never
   */
  @Test
  void aShareToAUserGivesTheShortcutTheRecipientsRightsAlone() throws Exception {
    Node shared = userRecipient("mary");
    when(shared.hasNode(SHORTCUT_NAME)).thenReturn(false);
    when(shared.addNode(SHORTCUT_NAME, NodeTypeConstants.EXO_SYMLINK)).thenReturn(shortcut);
    document("doc",
             acl(grant("john", PermissionType.ALL), grant("mary", READ), grant(ADMINISTRATORS, PermissionType.ALL)));

    storage.shareDocument("doc", 5L, aclIdentity, false);

    Map<String, String[]> permissions = writtenList();
    assertEquals(Set.of("mary"), permissions.keySet());
    assertArrayEquals(READ, permissions.get("mary"));
  }

  /**
   * A share to a user whose shortcut already holds the recipient's rights
   * leaves it as it is: it is not written again. Mutant: the early return of
   * the share to a user dropped.
   *
   * @throws Exception never
   */
  @Test
  void aShareToAUserThatChangesNothingLeavesTheShortcutUntouched() throws Exception {
    Node shared = userRecipient("mary");
    when(shared.hasNode(SHORTCUT_NAME)).thenAnswer(invocation -> shortcutList != null);
    when(shared.getNode(SHORTCUT_NAME)).thenReturn(shortcut);
    when(shared.addNode(SHORTCUT_NAME, NodeTypeConstants.EXO_SYMLINK)).thenReturn(shortcut);
    document("doc", acl(grant("john", PermissionType.ALL), grant("mary", READ)));
    storage.shareDocument("doc", 5L, aclIdentity, false);

    storage.shareDocument("doc", 5L, aclIdentity, false);

    verify(shortcut, times(1)).setPermissions(any());
    verify(shortcut, times(1)).setProperty(NodeTypeConstants.EXO_SYMLINK_UUID, "doc-uuid");
  }

  /**
   * Unsharing a file leaves the shortcut of the same name that points to
   * another file as it is: nothing is removed and nothing is thrown. Mutants:
   * the shortcut removed whatever it points to; the check inverted.
   *
   * @throws Exception never
   */
  @Test
  void anUnshareOfAnotherFileOfTheSameNameLeavesTheShortcutOfTheFirstFile() throws Exception {
    spaceRecipient();
    document("doc", acl(grant("john", PermissionType.ALL), grant(SPACE_MEMBERS, READ)));
    storage.shareDocument("doc", 5L, aclIdentity, false);
    document("doc2", acl(grant("mary", PermissionType.ALL), grant(SPACE_MEMBERS, READ)));
    sharedFolderHoldsTheShortcut();

    assertDoesNotThrow(() -> storage.unShareDocument("doc2", 5L));

    assertEquals("doc-uuid", shortcutTarget);
    verify(shortcut, never()).remove();
    verify(systemSession, never()).save();
  }

  /**
   * Unsharing a file removes the shortcut of its name that points to it.
   * Mutant: the check inverted.
   *
   * @throws Exception never
   */
  @Test
  void anUnshareOfTheSharedFileRemovesItsShortcut() throws Exception {
    spaceRecipient();
    document("doc", acl(grant("john", PermissionType.ALL), grant(SPACE_MEMBERS, READ)));
    storage.shareDocument("doc", 5L, aclIdentity, false);
    sharedFolderHoldsTheShortcut();

    storage.unShareDocument("doc", 5L);

    verify(shortcut).remove();
    verify(systemSession, times(1)).save();
  }

  private void sharedFolderHoldsTheShortcut() throws Exception {
    when(systemSharedFolder.hasNode(SHORTCUT_NAME)).thenReturn(true);
    when(systemSharedFolder.getNode(SHORTCUT_NAME)).thenReturn(shortcut);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
  }

  /**
   * Makes the shortcut hold what it is given: its list and its target, read
   * back the way the repository answers, and the folder that creates it.
   */
  private void keepWhatTheShortcutIsGiven() throws Exception {
    org.mockito.Mockito.doAnswer(invocation -> {
      shortcutList = invocation.getArgument(0);
      return null;
    }).when(shortcut).setPermissions(any());
    org.mockito.Mockito.doAnswer(invocation -> {
      shortcutList = invocation.getArgument(0);
      return null;
    }).when(systemShortcut).setPermissions(any());
    when(shortcut.getIdentifier()).thenReturn("shortcut-uuid");
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "shortcut-uuid")).thenReturn(systemShortcut);
    when(shortcut.getACL()).thenAnswer(invocation -> {
      List<AccessControlEntry> entries = new ArrayList<>();
      if (shortcutList != null) {
        shortcutList.forEach((identity, permissions) -> Arrays.stream(permissions)
                                                              .forEach(permission -> entries.add(new AccessControlEntry(identity,
                                                                                                                        permission))));
      }
      return new AccessControlList("john", entries);
    });
    when(shortcut.setProperty(eq(NodeTypeConstants.EXO_SYMLINK_UUID), anyString())).thenAnswer(invocation -> {
      shortcutTarget = invocation.getArgument(1);
      return null;
    });
    when(shortcut.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenAnswer(invocation -> shortcutTarget != null);
    when(shortcut.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenAnswer(invocation -> {
      Property target = mock(Property.class);
      when(target.getString()).thenReturn(shortcutTarget);
      return target;
    });
  }

  /**
   * Makes the recipient the space {@code legal}, whose {@code Shared} folder
   * is read through the sharing user's session, and the shortcut the node the
   * folder holds once a share created it.
   *
   * @return the {@code Shared} folder as the sharing user sees it
   * @throws Exception never
   */
  private Node spaceRecipient() throws Exception {
    when(recipient.getProviderId()).thenReturn("space");
    when(recipient.getRemoteId()).thenReturn("legal");
    when(recipient.isSpace()).thenReturn(true);
    Node root = rootOf(recipient);
    systemSharedFolder = mock(ExtendedNode.class);
    when(systemSharedFolder.getIdentifier()).thenReturn("shared-uuid");
    when(root.hasNode("Shared")).thenReturn(true);
    when(root.getNode("Shared")).thenReturn(systemSharedFolder);
    Node sharedForUser = mock(Node.class);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, "shared-uuid")).thenReturn(sharedForUser);
    when(sharedForUser.hasNode(SHORTCUT_NAME)).thenAnswer(invocation -> shortcutList != null);
    when(sharedForUser.getNode(SHORTCUT_NAME)).thenReturn(shortcut);
    when(sharedForUser.addNode(SHORTCUT_NAME, NodeTypeConstants.EXO_SYMLINK)).thenReturn(shortcut);
    return sharedForUser;
  }

  /**
   * Makes the recipient a user whose {@code Documents/Shared} folder exists.
   *
   * @param userName the recipient's user name
   * @return the {@code Shared} folder
   * @throws Exception never
   */
  private Node userRecipient(String userName) throws Exception {
    when(recipient.getProviderId()).thenReturn("organization");
    when(recipient.getRemoteId()).thenReturn(userName);
    when(recipient.isSpace()).thenReturn(false);
    Node root = rootOf(recipient);
    Node documents = mock(Node.class);
    Node shared = mock(Node.class);
    when(root.getNode("Documents")).thenReturn(documents);
    when(documents.hasNode("Shared")).thenReturn(true);
    when(documents.getNode("Shared")).thenReturn(shared);
    return shared;
  }

  /** The root node of the recipient's drive, as the system session reads it. */
  private Node rootOf(org.exoplatform.social.core.identity.model.Identity identity) {
    Node root = mock(Node.class);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                     nodeHierarchyCreator,
                                                                     identity,
                                                                     systemSession))
                    .thenReturn(root);
    return root;
  }

  /**
   * A shared document, named {@value #SHORTCUT_NAME}, whose list is the one
   * given.
   *
   * @param id the node's id, its identifier being {@code <id>-uuid}
   * @param acl the document's access list
   * @return the document node
   * @throws Exception never
   */
  private ExtendedNode document(String id, AccessControlList acl) throws Exception {
    ExtendedNode document = mock(ExtendedNode.class);
    NodeType primaryType = mock(NodeType.class);
    when(primaryType.getName()).thenReturn("nt:file");
    when(document.getPrimaryNodeType()).thenReturn(primaryType);
    when(document.getName()).thenReturn(SHORTCUT_NAME);
    when(document.getIdentifier()).thenReturn(id + "-uuid");
    when(document.getACL()).thenReturn(acl);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, id)).thenReturn(document);
    return document;
  }

  private AccessControlList acl(AccessControlEntry[]... grants) {
    List<AccessControlEntry> entries = new ArrayList<>();
    Arrays.stream(grants).forEach(grant -> entries.addAll(Arrays.asList(grant)));
    return new AccessControlList("john", entries);
  }

  /**
   * A grant as JCR stores it: one entry per permission type.
   */
  private AccessControlEntry[] grant(String identity, String[] permissionTypes) {
    return Arrays.stream(permissionTypes).map(type -> new AccessControlEntry(identity, type)).toArray(AccessControlEntry[]::new);
  }

  /**
   * The list the shortcut holds.
   */
  private Map<String, String[]> writtenList() {
    return shortcutList;
  }
}
