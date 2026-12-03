/*
 * Copyright (C) 2022 eXo Platform SAS.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, see<http://www.gnu.org/licenses/>.
*/
package org.exoplatform.documents.storage.jcr;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionType;
import org.exoplatform.documents.model.TrashElementNode;
import org.exoplatform.documents.model.TrashElementNodeFilter;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkStorageActionService;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.access.AccessManager;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.jcr.impl.core.SessionImpl;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.metadata.favorite.FavoriteService;

import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnitRunner;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.security.AccessControlException;
import javax.jcr.AccessDeniedException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.PathNotFoundException;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.nodetype.NodeType;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(MockitoJUnitRunner.Silent.class)
public class JCRDeleteFileStorageTest {

  private static final MockedStatic<JCRDocumentsUtil> JCR_DOCUMENTS_UTIL = mockStatic(JCRDocumentsUtil.class);

  @Mock
  private IdentityManager     identityManager;

  @Mock
  private TrashStorage trashStorage;

  @Mock
  private FavoriteService favoriteService;

  @Mock
  private RepositoryService repositoryService;

  @Mock
  private SessionProviderService sessionProviderService;

  @Mock
  private PortalContainer portalContainer;

  @Mock
  private ManageableRepository repository;

  @Mock
  private RepositoryEntry repositoryEntry;

  @Mock
  private SessionProvider sessionProvider;

  @Mock
  private Session session;

  @Mock
  private ListenerService listenerService;
  @Mock
  private BulkStorageActionService bulkStorageActionService;

  private JCRDeleteFileStorageImpl jcrDeleteFileStorage;

  @AfterClass
  public static void afterRunBare() throws Exception { // NOSONAR
    JCR_DOCUMENTS_UTIL.close();
  }

  @Before
  public void setUp() throws Exception {
    jcrDeleteFileStorage = spy(new JCRDeleteFileStorageImpl(repositoryService, identityManager, trashStorage, favoriteService, portalContainer, sessionProviderService, listenerService, bulkStorageActionService));
  }

  /**
   * A deletion is started with the repository service, not with a session: the
   * action's thread opens the session it works with, and logs it out.
   */
  @Test
  public void deleteDocumentsLetsTheActionOpenItsOwnSession() {
    org.exoplatform.services.security.Identity identity = new org.exoplatform.services.security.Identity("john");
    List<AbstractNode> items = List.of(mock(AbstractNode.class));
    ActionData actionData = new ActionData();
    actionData.setActionId("3");
    actionData.setActionType(ActionType.DELETE.name());
    actionData.setIdentity(identity);

    jcrDeleteFileStorage.deleteDocuments(3, items, identity, 7L);

    verify(bulkStorageActionService, times(1)).executeBulkAction(repositoryService,
                                                                 null,
                                                                 jcrDeleteFileStorage,
                                                                 listenerService,
                                                                 null,
                                                                 items,
                                                                 actionData,
                                                                 null,
                                                                 null,
                                                                 7L);
  }

  @Test
  public void testUndoDeleteDocument() {
    String username = "testuser";
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    JCRDeleteFileStorageImpl.documentsToDeleteQueue.put("1", String.valueOf(2));

    //Undo delete can't be applied by others users
    jcrDeleteFileStorage.undoDelete("1", 3);

    assertEquals(1, JCRDeleteFileStorageImpl.documentsToDeleteQueue.size());

    jcrDeleteFileStorage.undoDelete("1", currentOwnerId);

    assertEquals(0, JCRDeleteFileStorageImpl.documentsToDeleteQueue.size());
  }


  @Test
  public void testADocumentDeletedWithADelayIsDeletedWhenTheNodeStops() throws Exception {
    javax.jcr.Session pendingSession = mock(javax.jcr.Session.class);
    doReturn(pendingSession).when(jcrDeleteFileStorage).openDeletionSession(any());
    jcrDeleteFileStorage.start();
    jcrDeleteFileStorage.deleteDocument(pendingSession, "/document/pending", "pending1", false, true, 3600,
                                        new org.exoplatform.services.security.Identity("testuser"), 2);
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.getNodeByPath(pendingSession, "/document/pending"), never());

    jcrDeleteFileStorage.stop();

    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.getNodeByPath(pendingSession, "/document/pending"));
    assertFalse(JCRDeleteFileStorageImpl.documentsToDeleteQueue.containsKey("pending1"));
  }

  @Test
  public void testADocumentWhoseDeletionIsUndoneIsNotDeletedWhenTheNodeStops() throws Exception {
    javax.jcr.Session pendingSession = mock(javax.jcr.Session.class);
    doReturn(pendingSession).when(jcrDeleteFileStorage).openDeletionSession(any());
    jcrDeleteFileStorage.start();
    jcrDeleteFileStorage.deleteDocument(pendingSession, "/document/undone", "pending2", false, true, 3600,
                                        new org.exoplatform.services.security.Identity("testuser"), 2);

    jcrDeleteFileStorage.undoDelete("pending2", 2);
    // Undone: nothing is left to run
    assertTrue(jcrDeleteFileStorage.pendingDeletions.isEmpty());
    jcrDeleteFileStorage.stop();

    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.getNodeByPath(pendingSession, "/document/undone"), never());
    assertFalse(JCRDeleteFileStorageImpl.documentsToDeleteQueue.containsKey("pending2"));
  }

  @Test
  public void testADocumentDeletionRunningWhenTheNodeStopsEnds() throws Exception {
    javax.jcr.Session runningSession = mock(javax.jcr.Session.class);
    CountDownLatch started = new CountDownLatch(1);
    AtomicBoolean ended = new AtomicBoolean();
    // The delayed deletion runs on the executor's thread, out of reach of the
    // static mock: the session it reads is the hook
    when(runningSession.itemExists("/document/running")).thenAnswer(invocation -> {
      started.countDown();
      Thread.sleep(500);
      ended.set(true);
      return false;
    });
    doReturn(runningSession).when(jcrDeleteFileStorage).openDeletionSession(any());
    jcrDeleteFileStorage.start();
    jcrDeleteFileStorage.deleteDocument(runningSession, "/document/running", "running1", false, true, 1,
                                        new org.exoplatform.services.security.Identity("testuser"), 2);
    assertTrue(started.await(10, TimeUnit.SECONDS));

    jcrDeleteFileStorage.stop();

    assertTrue(ended.get());
  }

  @Test
  public void testDeleteDocument() throws Exception {
    String username = "testuser";
    String currentRepository = "collaboration";
    String trashId = "123456789";
    String path = "/document/file1";
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(sessionProviderService.getSystemSessionProvider(any())).thenReturn(sessionProvider);
    when(sessionProviderService.getSessionProvider(any())).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn(currentRepository);

    ExtendedSession session1 = mock(ExtendedSession.class);

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID)).thenReturn(sessionProvider);
    when(sessionProvider.getSession(Mockito.any(), Mockito.any())).thenReturn(session1);

    NodeImpl node = Mockito.mock(NodeImpl.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(session1, path)).thenReturn(node);
    NodeType nodeType = Mockito.mock(NodeType.class);
    when(node.getIdentifier()).thenReturn("id123");
    when(node.getName()).thenReturn("name123");
    when(node.getPath()).thenReturn(path);
    when(session.getNodeByUUID(eq("id123"))).thenReturn(node);
    when(session.itemExists(anyString())).thenReturn(true);
    when(session.getItem(anyString())).thenReturn(node);
    when(node.isNodeType(NodeTypeConstants.EXO_RESTORE_LOCATION)).thenReturn(true);

    // Test exception when deleting docuemnt
    try {
      jcrDeleteFileStorage.deleteDocument(path ,"1", false, true, 0, userID,  currentOwnerId);
    } catch (Exception e) {
      // Expected
      fail("Error when deleting the document" + path);
    }

    jcrDeleteFileStorage.deleteDocument(path ,"1", true, true, 0, userID,  currentOwnerId);

    when(node.isCheckedOut()).thenReturn(true);
    when(identityManager.getIdentity(String.valueOf(currentOwnerId))).thenReturn(currentIdentity);
    when(trashStorage.moveToTrash(node, sessionProvider, username)).thenReturn(trashId);
    when(trashStorage.getNodeByTrashId(trashId)).thenReturn(node);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);

    jcrDeleteFileStorage.deleteDocument(path ,"1", false, true, 0, userID,  currentOwnerId);

    // The user deleting the document is handed to the trash, which records it.
    verify(trashStorage, times(1)).moveToTrash(node, sessionProvider, username);

    verify((ExtendedNode)node, times(1)).checkPermission(anyString());

    //remove node
    when(trashStorage.isInTrash(node)).thenReturn(true);
    when(node.getParent()).thenReturn(node);
    jcrDeleteFileStorage.deleteDocument("/document/file1" ,"1", false, true, 0, userID,  currentOwnerId);

    verify(node, times(1)).remove();
    verify(node, times(2)).removeMixin(NodeTypeConstants.EXO_RESTORE_LOCATION);
  }

  @Test
  public void testDeleteDocumentDeniedOutsideOwnPrivateSpace() throws Exception {
    String username = "testuser";
    String currentRepository = "collaboration";
    String path = "/Users/otheruser/Private/file1";
    long currentOwnerId = 2;
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(sessionProviderService.getSystemSessionProvider(any())).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn(currentRepository);

    ExtendedSession session1 = mock(ExtendedSession.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID)).thenReturn(sessionProvider);
    when(sessionProvider.getSession(Mockito.any(), Mockito.any())).thenReturn(session1);

    NodeImpl node = Mockito.mock(NodeImpl.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(session1, path)).thenReturn(node);
    when(node.getPath()).thenReturn(path);
    when(node.isCheckedOut()).thenReturn(true);
    SessionImpl nodeSession = mock(SessionImpl.class);
    when(node.getSession()).thenReturn(nodeSession);
    when(nodeSession.getUserID()).thenReturn(username);
    // Neither the node's own ACL nor the private-space override grant this user REMOVE here.
    doThrow(new AccessControlException("denied")).when((ExtendedNode) node).checkPermission(anyString());
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isInUserPrivateSpace(node, username)).thenReturn(false);

    // The refusal must reach the caller as a real failure, not a logged-and-ignored "success".
    assertThrows(IllegalAccessException.class,
                 () -> jcrDeleteFileStorage.deleteDocument(path, "1", false, true, 0, userID, currentOwnerId));
  }

  @Test
  public void testDeleteDocumentAllowedInsideOwnPrivateSpaceDespiteMissingAcl() throws Exception {
    String username = "testuser";
    String currentRepository = "collaboration";
    String trashId = "999";
    String path = "/Users/testuser/Private/file1";
    long currentOwnerId = 2;
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(sessionProviderService.getSystemSessionProvider(any())).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn(currentRepository);

    ExtendedSession session1 = mock(ExtendedSession.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID)).thenReturn(sessionProvider);
    when(sessionProvider.getSession(Mockito.any(), Mockito.any())).thenReturn(session1);

    NodeImpl node = Mockito.mock(NodeImpl.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(session1, path)).thenReturn(node);
    when(node.getPath()).thenReturn(path);
    when(node.isCheckedOut()).thenReturn(true);
    SessionImpl nodeSession = mock(SessionImpl.class);
    when(node.getSession()).thenReturn(nodeSession);
    when(nodeSession.getUserID()).thenReturn(username);
    // The node's own ACL does not grant REMOVE (e.g. it was created there on this user's
    // behalf without one), but the node lives inside the acting user's own Private space.
    doThrow(new AccessControlException("denied")).when((ExtendedNode) node).checkPermission(anyString());
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isInUserPrivateSpace(node, username)).thenReturn(true);
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    when(identityManager.getIdentity(String.valueOf(currentOwnerId))).thenReturn(currentIdentity);
    when(trashStorage.moveToTrash(node, sessionProvider, username)).thenReturn(trashId);
    when(trashStorage.getNodeByTrashId(trashId)).thenReturn(node);
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);

    jcrDeleteFileStorage.deleteDocument(path, "1", false, true, 0, userID, currentOwnerId);

    verify(trashStorage, times(1)).moveToTrash(node, sessionProvider, username);
  }

  @Test
  public void testDelayedDeleteResolvesTheDeletingUserBeforeTheDelay() throws Exception {
    String username = "testuser";
    String path = "/document/file1";
    long currentOwnerId = 2;
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    when(identityManager.getIdentity(String.valueOf(currentOwnerId))).thenReturn(currentIdentity);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    ExtendedSession session1 = mock(ExtendedSession.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID)).thenReturn(sessionProvider);
    when(sessionProvider.getSession(Mockito.any(), Mockito.any())).thenReturn(session1);

    jcrDeleteFileStorage.start();
    try {
      // The delayed task runs on a thread that knows no user: the deleting user is
      // resolved while the request is at hand, an hour before the task here.
      jcrDeleteFileStorage.deleteDocument(path, "delayed-1", false, true, 3600, userID, currentOwnerId);

      verify(identityManager, times(1)).getIdentity(String.valueOf(currentOwnerId));
      verify(trashStorage, never()).moveToTrash(any(), any(), anyString());
    } finally {
      JCRDeleteFileStorageImpl.documentsToDeleteQueue.remove("delayed-1");
      jcrDeleteFileStorage.stop();
    }
  }

  @Test
  public void testDelayedDeleteMovesToTheTrashAsTheDeletingUser() throws Exception {
    String username = "testuser";
    String path = "/document/file1";
    long currentOwnerId = 2;
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    when(identityManager.getIdentity(String.valueOf(currentOwnerId))).thenReturn(currentIdentity);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProviderService.getSystemSessionProvider(any())).thenReturn(sessionProvider);
    ExtendedSession session1 = mock(ExtendedSession.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID)).thenReturn(sessionProvider);
    when(sessionProvider.getSession(Mockito.any(), Mockito.any())).thenReturn(session1);
    // The delayed task opens a session of its own: the one of the request is closed by then
    doReturn(session1).when(jcrDeleteFileStorage).openDeletionSession(any());
    NodeImpl node = Mockito.mock(NodeImpl.class);
    // The static mocks reach only the thread of the test: the delayed task
    // finds the node through the session itself.
    when(session1.itemExists(path)).thenReturn(true);
    when(session1.getItem(path)).thenReturn(node);
    when(node.getPath()).thenReturn(path);
    when(node.isCheckedOut()).thenReturn(true);
    AtomicReference<String> userOfTheMove = new AtomicReference<>("none");
    when(trashStorage.moveToTrash(node, sessionProvider, username)).thenAnswer(invocation -> {
      ConversationState state = ConversationState.getCurrent();
      userOfTheMove.set(state == null ? null : state.getIdentity().getUserId());
      return "-1";
    });

    jcrDeleteFileStorage.start();
    try {
      jcrDeleteFileStorage.deleteDocument(path, "delayed-2", false, true, 1, userID, currentOwnerId);

      // The repository records the user the thread acts as as the last one to
      // change the document: the delayed task acts as the user deleting.
      verify(trashStorage, timeout(10000)).moveToTrash(node, sessionProvider, username);
      assertEquals(username, userOfTheMove.get());
    } finally {
      JCRDeleteFileStorageImpl.documentsToDeleteQueue.remove("delayed-2");
      jcrDeleteFileStorage.stop();
    }
  }

  @Test
  public void testAShortcutDeletedGoesToTheRecycleBinOfItsDriveAsItsDeleterDid() throws Exception {
    String username = "testuser";
    String path = "/Users/t___/te___/tes___/testuser/Private/Documents/report.docx";
    long currentOwnerId = 2;
    ExtendedSession shortcutSession = mock(ExtendedSession.class);
    NodeImpl shortcut = prepareShortcutToDelete(username, currentOwnerId, shortcutSession, "shortcut-1", path);

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(() -> CommonsUtils.getService(JCRDocumentFileStorage.class)).thenReturn(mock(JCRDocumentFileStorage.class));
      jcrDeleteFileStorage.deleteDocument(shortcutSession, path, "shortcut-1", false, true, 0,
                                          new org.exoplatform.services.security.Identity(username), currentOwnerId);
    }

    // Kept in the Recycle Bin as deleted by its deleter, not removed for good
    verify(trashStorage).moveToTrash(shortcut, sessionProvider, username);
    verify(shortcut, never()).remove();
  }

  @Test
  public void testAShortcutDeletedWithADelayGoesToTheRecycleBinOfItsDrive() throws Exception {
    String username = "testuser";
    String path = "/Users/t___/te___/tes___/testuser/Private/Documents/plan.docx";
    long currentOwnerId = 2;
    ExtendedSession shortcutSession = mock(ExtendedSession.class);
    NodeImpl shortcut = prepareShortcutToDelete(username, currentOwnerId, shortcutSession, "shortcut-2", path);
    // The delayed task opens a session of its own: the one of the request is closed by then
    doReturn(shortcutSession).when(jcrDeleteFileStorage).openDeletionSession(any());

    jcrDeleteFileStorage.start();
    try {
      try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
        commonsUtils.when(() -> CommonsUtils.getService(JCRDocumentFileStorage.class)).thenReturn(mock(JCRDocumentFileStorage.class));
        jcrDeleteFileStorage.deleteDocument(shortcutSession, path, "shortcut-2", false, true, 1,
                                            new org.exoplatform.services.security.Identity(username), currentOwnerId);
      }

      verify(trashStorage, timeout(10000)).moveToTrash(shortcut, sessionProvider, username);
      verify(shortcut, never()).remove();
    } finally {
      JCRDeleteFileStorageImpl.documentsToDeleteQueue.remove("shortcut-2");
      jcrDeleteFileStorage.stop();
    }
  }

  /**
   * A node under another user's folder, in a folder named after the user
   * holding a Private folder, is not in the user's private space: a list
   * giving the user no remove keeps it from them (#28). The private space is
   * tested by the real isInUserPrivateSpace and isInOwnPersonalDrive, on the
   * workspace's real access manager. Mutant: isInUserPrivateSpace reading
   * the private space from the path, its owner taken from the segment before
   * the first Private segment, so that /Users/a/Public/c/Private/doc is c's.
   */
  @Test
  public void testDeleteDocumentDeniedUnderAFolderNamedAfterTheUserInAnotherUsersDrive() throws Exception {
    String path = "/Users/a/Public/c/Private/doc";
    org.exoplatform.services.security.Identity c = new org.exoplatform.services.security.Identity("c");
    NodeImpl node = nodeRefusingRemoveInARealPrivateSpace(path, c);

    assertThrows(IllegalAccessException.class, () -> jcrDeleteFileStorage.deleteDocument(path, "1", false, true, 0, c, 2));

    verify(trashStorage, never()).moveToTrash(any(), any(), any());
    verify(node, never()).remove();
  }

  /**
   * The counterpart: the user's own private drive, in the access manager's
   * form, lets them delete a node whose list gives them no remove.
   */
  @Test
  public void testDeleteDocumentAllowedInTheUsersOwnPrivateDriveOfTheAccessManager() throws Exception {
    String path = "/Users/c/Private/doc";
    org.exoplatform.services.security.Identity c = new org.exoplatform.services.security.Identity("c");
    NodeImpl node = nodeRefusingRemoveInARealPrivateSpace(path, c);
    when(trashStorage.moveToTrash(node, sessionProvider, "c")).thenReturn("999");
    when(trashStorage.getNodeByTrashId("999")).thenReturn(node);
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);

    allowed(() -> jcrDeleteFileStorage.deleteDocument(path, "1", false, true, 0, c, 2));

    verify(trashStorage).moveToTrash(node, sessionProvider, "c");
  }

  /**
   * @return the node at the path, in the user's session carrying a real
   *         access manager, its list giving the user no remove, the private
   *         space tested by the real rules
   */
  private NodeImpl nodeRefusingRemoveInARealPrivateSpace(String path,
                                                         org.exoplatform.services.security.Identity user) throws Exception {
    when(identityManager.getIdentity("2")).thenReturn(new Identity(OrganizationIdentityProvider.NAME, user.getUserId()));
    when(sessionProviderService.getSystemSessionProvider(any())).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    ExtendedSession userSession = mock(ExtendedSession.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, user)).thenReturn(sessionProvider);
    when(sessionProvider.getSession(Mockito.any(), Mockito.any())).thenReturn(userSession);
    NodeImpl node = mock(NodeImpl.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(userSession, path)).thenReturn(node);
    when(node.getPath()).thenReturn(path);
    when(node.isCheckedOut()).thenReturn(true);
    SessionImpl nodeSession = mock(SessionImpl.class);
    when(node.getSession()).thenReturn(nodeSession);
    when(nodeSession.getUserID()).thenReturn(user.getUserId());
    when(nodeSession.getAccessManager()).thenReturn(new AccessManager(null, null) {
    });
    doThrow(new AccessControlException("denied")).when((ExtendedNode) node).checkPermission(anyString());
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isInUserPrivateSpace(node, user.getUserId())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isInOwnPersonalDrive(node, user.getUserId())).thenCallRealMethod();
    // the users home, for a rule reading the path to find it as the platform configures it
    JCR_DOCUMENTS_UTIL.when(JCRDocumentsUtil::getUsersPath).thenReturn("/Users");
    return node;
  }

  @Test
  public void testDeleteDocumentSurfacesRemovalRefusal() throws Exception {
    String username = "testuser";
    String path = "/document/file1";
    NodeImpl node = prepareNodeToRemove(username, path);
    // The node is removed outright rather than moved to trash, and the user's own session
    // refuses the removal.
    doThrow(new AccessDeniedException("denied")).when(node).remove();

    // The refusal must reach the caller: returning normally here is reported as "removed".
    assertThrows(IllegalAccessException.class,
                 () -> jcrDeleteFileStorage.deleteDocument(path, "1", false, true, 0,
                                                           new org.exoplatform.services.security.Identity(username), 2));
  }

  @Test
  public void testDeleteDocumentSurfacesRemovalRefusalRaisedByTheSession() throws Exception {
    String username = "testuser";
    String path = "/document/file1";
    NodeImpl node = prepareNodeToRemove(username, path);
    // Same refusal, raised by the session's permission check rather than by the removal.
    doThrow(new AccessControlException("denied")).when(node).remove();

    assertThrows(IllegalAccessException.class,
                 () -> jcrDeleteFileStorage.deleteDocument(path, "1", false, true, 0,
                                                           new org.exoplatform.services.security.Identity(username), 2));
  }

  private NodeImpl prepareNodeToRemove(String username, String path) throws Exception {
    String currentRepository = "collaboration";
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(sessionProviderService.getSystemSessionProvider(any())).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn(currentRepository);

    ExtendedSession session1 = mock(ExtendedSession.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID)).thenReturn(sessionProvider);
    when(sessionProvider.getSession(Mockito.any(), Mockito.any())).thenReturn(session1);

    NodeImpl node = Mockito.mock(NodeImpl.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(session1, path)).thenReturn(node);
    when(node.getPath()).thenReturn(path);
    when(node.getParent()).thenReturn(node);
    // Already in trash: the delete removes the node outright instead of moving it there.
    when(trashStorage.isInTrash(node)).thenReturn(true);
    return node;
  }

  private NodeImpl prepareShortcutToDelete(String username,
                                           long userIdentityId,
                                           Session shortcutSession,
                                           String shortcutId,
                                           String path) throws Exception {
    Identity deleter = new Identity(OrganizationIdentityProvider.NAME, username);
    deleter.setId(String.valueOf(userIdentityId));
    when(identityManager.getIdentity(String.valueOf(userIdentityId))).thenReturn(deleter);
    when(sessionProviderService.getSystemSessionProvider(any())).thenReturn(sessionProvider);

    NodeImpl shortcut = Mockito.mock(NodeImpl.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(shortcutSession, shortcutId)).thenReturn(shortcut);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(shortcutSession, path)).thenReturn(shortcut);
    // The static mocks reach only the thread of the test: a delayed deletion
    // finds the node through the session itself.
    when(shortcutSession.itemExists(path)).thenReturn(true);
    when(shortcutSession.getItem(path)).thenReturn(shortcut);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    NodeType symlinkType = mock(NodeType.class);
    when(symlinkType.getName()).thenReturn(NodeTypeConstants.EXO_SYMLINK);
    when(shortcut.getPrimaryNodeType()).thenReturn(symlinkType);
    when(shortcut.getNodes()).thenReturn(mock(NodeIterator.class));
    when(shortcut.getPath()).thenReturn(path);
    when(shortcut.getParent()).thenReturn(mock(NodeImpl.class));
    when(shortcut.isCheckedOut()).thenReturn(true);
    when(trashStorage.moveToTrash(shortcut, sessionProvider, username)).thenReturn("trash-" + shortcutId);
    when(trashStorage.getNodeByTrashId("trash-" + shortcutId)).thenReturn(shortcut);
    return shortcut;
  }

  @Test
  public void testGetDeletedDocuments() throws RepositoryException {
    // Mock input
    TrashElementNodeFilter filter = new TrashElementNodeFilter();
    Node node1 = mock(Node.class);
    Node node2 = mock(Node.class);

    when(trashStorage.getTrashElements(filter)).thenReturn(Arrays.asList(node1, node2));

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.retrieveTrashElementProperties(eq(node1), any(TrashElementNode.class)))
            .thenAnswer(invocation -> {
              TrashElementNode node = invocation.getArgument(1);
              node.setName("Document1");
              return null;
            });
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.retrieveTrashElementProperties(eq(node2), any(TrashElementNode.class)))
            .thenAnswer(invocation -> {
              TrashElementNode node = invocation.getArgument(1);
              node.setName("Document2");
              return null;
            });
    List<TrashElementNode> result = jcrDeleteFileStorage.getDeletedDocuments(filter);

    // Verify the result
    assertEquals(2, result.size());
    assertEquals("Document1", result.get(0).getName());
    assertEquals("Document2", result.get(1).getName());
  }

  @Test
  public void testGetDeletedDocuments_repositoryException() throws RepositoryException {
    TrashElementNodeFilter filter = new TrashElementNodeFilter();
    Node node1 = mock(Node.class);
    Node node2 = mock(Node.class);

    when(trashStorage.getTrashElements(filter)).thenReturn(Arrays.asList(node1, node2));

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.retrieveTrashElementProperties(eq(node1), any(TrashElementNode.class)))
            .thenThrow(new RepositoryException("Error retrieving properties"));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.retrieveTrashElementProperties(eq(node2), any(TrashElementNode.class)))
            .thenAnswer(invocation -> {
              TrashElementNode node = invocation.getArgument(1);
              node.setName("Document2");
              return null;
            });

    List<TrashElementNode> result = jcrDeleteFileStorage.getDeletedDocuments(filter);

    // Verify the result
    assertEquals(2, result.size());
    assertEquals(null, result.get(0).getName());
    assertEquals("Document2", result.get(1).getName());

  }

  @Test
  public void testDeleteDocumentPermanently() throws RepositoryException, ObjectNotFoundException {
    String trashNodePath = "/node/path";

    when(sessionProviderService.getSystemSessionProvider(null)).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenThrow(RepositoryException.class).thenReturn(repository);
    //
    assertThrows(RepositoryException.class, () -> {
      jcrDeleteFileStorage.deleteDocumentPermanently(trashNodePath);
    });
    //
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("defaultWorkspace");

    Session session = Mockito.mock(Session.class);
    when(sessionProvider.getSession("defaultWorkspace", repository)).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(session, trashNodePath)).thenReturn(null);

    assertThrows(ObjectNotFoundException.class, () -> {
      jcrDeleteFileStorage.deleteDocumentPermanently(trashNodePath);
    });
    //
    Node node = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(session, trashNodePath)).thenReturn(node);
    when(trashStorage.isInTrash(node)).thenReturn(false);

    assertThrows(ObjectNotFoundException.class, () -> {
      jcrDeleteFileStorage.deleteDocumentPermanently(trashNodePath);
    });
    //
    when(trashStorage.isInTrash(node)).thenReturn(true);
    jcrDeleteFileStorage.deleteDocumentPermanently(trashNodePath);
    verify(node).remove();
  }

  @Test
  public void testRestoreFromTrashByPathRefusesANodeOutsideTheTrash() throws Exception {
    Node trashHome = mock(Node.class);
    when(trashStorage.getTrashHomeNode()).thenReturn(trashHome);
    when(trashHome.getSession()).thenReturn(session);
    Node quarantined = mock(Node.class);
    when(quarantined.getPath()).thenReturn("/Quarantine/report.pdf");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(session, "/Quarantine/report.pdf")).thenReturn(quarantined);
    when(trashStorage.isInTrash(quarantined)).thenReturn(false);

    assertThrows(PathNotFoundException.class, () -> jcrDeleteFileStorage.restoreFromTrash("/Quarantine/report.pdf"));
    verify(trashStorage, never()).restoreFromTrash(anyString(), any());

    Node trashed = mock(Node.class);
    when(trashed.getPath()).thenReturn("/Trash/report.pdf");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(session, "/Trash/report.pdf")).thenReturn(trashed);
    when(trashStorage.isInTrash(trashed)).thenReturn(true);
    when(sessionProviderService.getSystemSessionProvider(null)).thenReturn(sessionProvider);

    jcrDeleteFileStorage.restoreFromTrash("/Trash/report.pdf");
    verify(trashStorage).restoreFromTrash("/Trash/report.pdf", sessionProvider);
  }

  @Test
  public void testRestoreFromTrashForAUserRequiresTheRightToAddToTheFolder() throws Exception {
    org.exoplatform.services.security.Identity mary = new org.exoplatform.services.security.Identity("mary");
    Node trashHome = mock(Node.class);
    when(trashStorage.getTrashHomeNode()).thenReturn(trashHome);
    when(trashHome.getSession()).thenReturn(session);
    when(sessionProviderService.getSystemSessionProvider(null)).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);

    // Not in the trash: a quarantined node carries a restore path too
    Node quarantined = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "quarantined")).thenReturn(quarantined);
    when(trashStorage.isInTrash(quarantined)).thenReturn(false);
    assertThrows(ObjectNotFoundException.class, () -> jcrDeleteFileStorage.restoreFromTrash("quarantined", mary));

    Node trashed = mock(Node.class);
    when(trashed.getPath()).thenReturn("/Trash/report.pdf");
    javax.jcr.Property restorePath = mock(javax.jcr.Property.class);
    when(restorePath.getString()).thenReturn("/Groups/spaces/team/Documents/report.pdf");
    when(trashed.getProperty(NodeTypeConstants.RESTORE_PATH)).thenReturn(restorePath);
    javax.jcr.Property restoreWorkspace = mock(javax.jcr.Property.class);
    when(restoreWorkspace.getString()).thenReturn("collaboration");
    when(trashed.getProperty(NodeTypeConstants.RESTORE_WORKSPACE)).thenReturn(restoreWorkspace);
    when(trashed.hasProperty(NodeTypeConstants.RESTORE_PATH)).thenReturn(true);
    when(trashed.hasProperty(NodeTypeConstants.RESTORE_WORKSPACE)).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "trashed")).thenReturn(trashed);
    when(trashStorage.isInTrash(trashed)).thenReturn(true);
    // The check runs on a session of mary herself, never on the thread's user
    Session userSession = mock(Session.class);
    javax.jcr.Workspace workspace = mock(javax.jcr.Workspace.class);
    when(workspace.getName()).thenReturn("collaboration");
    when(userSession.getWorkspace()).thenReturn(workspace);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.openUserSession(repositoryService, mary)).thenReturn(userSession);

    doThrow(new AccessControlException("denied")).when(userSession)
                                                 .checkPermission("/Groups/spaces/team/Documents", PermissionType.ADD_NODE);
    assertThrows(IllegalAccessException.class, () -> jcrDeleteFileStorage.restoreFromTrash("trashed", mary));
    verify(trashStorage, never()).restoreFromTrash(anyString(), any());
    verify(userSession).logout();
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.getUserSessionProvider(any(), eq(mary)), never());

    doNothing().when(userSession).checkPermission("/Groups/spaces/team/Documents", PermissionType.ADD_NODE);
    jcrDeleteFileStorage.restoreFromTrash("trashed", mary);
    verify(trashStorage).restoreFromTrash("/Trash/report.pdf", sessionProvider);
  }

  @Test
  public void testRestoreFromTrashForAUserRefusesANodeInsideATrashedFolder() throws Exception {
    org.exoplatform.services.security.Identity mary = new org.exoplatform.services.security.Identity("mary");
    Node trashHome = mock(Node.class);
    when(trashStorage.getTrashHomeNode()).thenReturn(trashHome);
    when(trashHome.getSession()).thenReturn(session);

    // In the trash, but under a trashed folder: only the folder carries the restore location
    Node nested = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "nested")).thenReturn(nested);
    when(trashStorage.isInTrash(nested)).thenReturn(true);
    when(nested.hasProperty(NodeTypeConstants.RESTORE_PATH)).thenReturn(false);
    when(nested.hasProperty(NodeTypeConstants.RESTORE_WORKSPACE)).thenReturn(false);

    assertThrows(ObjectNotFoundException.class, () -> jcrDeleteFileStorage.restoreFromTrash("nested", mary));
    verify(nested, never()).getProperty(anyString());

    // Each of the two restore properties is needed
    Node noWorkspace = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "noWorkspace")).thenReturn(noWorkspace);
    when(trashStorage.isInTrash(noWorkspace)).thenReturn(true);
    when(noWorkspace.hasProperty(NodeTypeConstants.RESTORE_PATH)).thenReturn(true);
    when(noWorkspace.hasProperty(NodeTypeConstants.RESTORE_WORKSPACE)).thenReturn(false);
    assertThrows(ObjectNotFoundException.class, () -> jcrDeleteFileStorage.restoreFromTrash("noWorkspace", mary));

    Node noPath = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "noPath")).thenReturn(noPath);
    when(trashStorage.isInTrash(noPath)).thenReturn(true);
    when(noPath.hasProperty(NodeTypeConstants.RESTORE_PATH)).thenReturn(false);
    when(noPath.hasProperty(NodeTypeConstants.RESTORE_WORKSPACE)).thenReturn(true);
    assertThrows(ObjectNotFoundException.class, () -> jcrDeleteFileStorage.restoreFromTrash("noPath", mary));

    // An unknown identifier
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "unknown")).thenReturn(null);
    assertThrows(ObjectNotFoundException.class, () -> jcrDeleteFileStorage.restoreFromTrash("unknown", mary));
    verify(trashStorage, never()).restoreFromTrash(anyString(), any());
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.openUserSession(any(), any()), never());
  }

  @Test
  public void testRestoreFromTrashForAUserRefusesADocumentReturningToAnotherWorkspace() throws Exception {
    org.exoplatform.services.security.Identity mary = new org.exoplatform.services.security.Identity("mary");
    Node trashHome = mock(Node.class);
    when(trashStorage.getTrashHomeNode()).thenReturn(trashHome);
    when(trashHome.getSession()).thenReturn(session);
    when(sessionProviderService.getSystemSessionProvider(null)).thenReturn(sessionProvider);

    Node trashed = mock(Node.class);
    javax.jcr.Property restorePath = mock(javax.jcr.Property.class);
    when(restorePath.getString()).thenReturn("/Groups/spaces/team/Documents/report.pdf");
    when(trashed.getProperty(NodeTypeConstants.RESTORE_PATH)).thenReturn(restorePath);
    javax.jcr.Property restoreWorkspace = mock(javax.jcr.Property.class);
    when(restoreWorkspace.getString()).thenReturn("dms-system");
    when(trashed.getProperty(NodeTypeConstants.RESTORE_WORKSPACE)).thenReturn(restoreWorkspace);
    when(trashed.hasProperty(NodeTypeConstants.RESTORE_PATH)).thenReturn(true);
    when(trashed.hasProperty(NodeTypeConstants.RESTORE_WORKSPACE)).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "elsewhere")).thenReturn(trashed);
    when(trashStorage.isInTrash(trashed)).thenReturn(true);
    // The right check reads the ACL of the user's own workspace, so a document returning to another one is refused
    Session userSession = mock(Session.class);
    javax.jcr.Workspace workspace = mock(javax.jcr.Workspace.class);
    when(workspace.getName()).thenReturn("collaboration");
    when(userSession.getWorkspace()).thenReturn(workspace);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.openUserSession(repositoryService, mary)).thenReturn(userSession);

    assertThrows(IllegalAccessException.class, () -> jcrDeleteFileStorage.restoreFromTrash("elsewhere", mary));
    verify(trashStorage, never()).restoreFromTrash(anyString(), any());
    verify(userSession).logout();
  }

  @Test
  public void deleteDocumentClosesTheUserProvider() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc"))
                      .thenThrow(new IllegalStateException("repository down"));

    jcrDeleteFileStorage.deleteDocument("/folder", "doc", false, false, 0, aclIdentity, 1L);

    verify(sessionProvider).close();
  }

  @Test
  public void anImmediateDeletionMovesTheDocumentToTheTrashThenClosesTheUserProvider() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    SessionProvider systemProvider = mock(SessionProvider.class);
    when(sessionProviderService.getSystemSessionProvider(any())).thenReturn(systemProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    NodeImpl node = mock(NodeImpl.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(node);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(session, "/folder/doc")).thenReturn(node);
    when(node.isCheckedOut()).thenReturn(true);
    when(trashStorage.moveToTrash(node, systemProvider, (String) null)).thenReturn("trash-doc");
    when(trashStorage.getNodeByTrashId("trash-doc")).thenReturn(node);
    NodeType fileType = mock(NodeType.class);
    when(fileType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(node.getPrimaryNodeType()).thenReturn(fileType);

    jcrDeleteFileStorage.deleteDocument("/folder/doc", "doc", false, true, 0, aclIdentity, 1L);

    org.mockito.InOrder order = inOrder(trashStorage, sessionProvider);
    order.verify(trashStorage).moveToTrash(node, systemProvider, (String) null);
    order.verify(sessionProvider).close();
    verify(systemProvider, never()).close();
  }

  @Test
  public void aDelayedDeletionReadsThroughASessionOfItsOwnOpenedAfterTheRequestProviderClosed() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    AtomicBoolean requestProviderClosed = new AtomicBoolean();
    doAnswer(invocation -> {
      requestProviderClosed.set(true);
      return null;
    }).when(sessionProvider).close();
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    javax.jcr.Node node = mock(javax.jcr.Node.class);
    // the request session's last reads, before the delay starts
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenAnswer(invocation -> {
      assertFalse("The request's session is read after its provider closed", requestProviderClosed.get());
      return node;
    });
    when(node.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenAnswer(invocation -> {
      assertFalse("The request's node is read after its provider closed", requestProviderClosed.get());
      return false;
    });
    // a logged-out session reads nothing
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByPath(eq(session), any())).thenAnswer(invocation -> {
      assertFalse("The request's session is read after its provider closed", requestProviderClosed.get());
      return null;
    });
    javax.jcr.Session deletionSession = mock(javax.jcr.Session.class);
    doAnswer(invocation -> {
      assertTrue("The deletion session is opened after the request provider closed", requestProviderClosed.get());
      return deletionSession;
    }).when(jcrDeleteFileStorage).openDeletionSession(aclIdentity);
    jcrDeleteFileStorage.start();

    jcrDeleteFileStorage.deleteDocument("/folder/doc", "doc", false, false, 3600, aclIdentity, 1L);
    verify(sessionProvider).close();
    jcrDeleteFileStorage.stop();

    org.mockito.InOrder order = inOrder(sessionProvider, jcrDeleteFileStorage, deletionSession);
    order.verify(sessionProvider).close();
    order.verify(jcrDeleteFileStorage).openDeletionSession(aclIdentity);
    order.verify(deletionSession).logout();
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.getNodeByPath(deletionSession, "/folder/doc"));
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.getNodeByPath(session, "/folder/doc"), never());
  }

  @Test
  public void anUndoneDelayedDeletionOpensNoSession() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(mock(javax.jcr.Node.class));
    jcrDeleteFileStorage.start();

    jcrDeleteFileStorage.deleteDocument("/folder/doc", "doc", false, false, 3600, aclIdentity, 1L);
    jcrDeleteFileStorage.undoDelete("doc", 1L);
    jcrDeleteFileStorage.stop();

    verify(jcrDeleteFileStorage, never()).openDeletionSession(any());
    verify(sessionProvider).close();
  }

  @Test
  public void aBulkActionOnItemsIsStartedThroughTheBulkActionsWithTheListenerOfTheStorage() {
    org.exoplatform.documents.model.ActionData actionData = new org.exoplatform.documents.model.ActionData();
    List<String> itemIds = List.of("a", "b");
    org.exoplatform.documents.storage.BulkItemAction itemAction = itemId -> true;

    jcrDeleteFileStorage.executeBulkAction(actionData, itemIds, itemAction);

    verify(bulkStorageActionService).executeItemAction(listenerService, actionData, itemIds, itemAction);
  }

  /**
   * Runs a call the pin expects to be allowed, a refusal failing the pin's
   * assertion rather than erroring the test.
   */
  private static <T> T allowed(java.util.concurrent.Callable<T> call) {
    try {
      return call.call();
    } catch (Exception e) {
      throw new AssertionError("refused: " + e, e);
    }
  }

  private static void allowed(org.junit.function.ThrowingRunnable call) {
    try {
      call.run();
    } catch (Throwable e) {
      throw new AssertionError("refused: " + e, e);
    }
  }
}
