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
package org.exoplatform.documents.storage.jcr.bulkactions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import org.exoplatform.container.PortalContainer;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionStatus;
import org.exoplatform.documents.model.ActionType;
import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.documents.storage.jcr.JcrAclTestContainer;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.impl.core.SessionImpl;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Identity;
import org.exoplatform.upload.UploadService;

/**
 * An action opens the repository session it works through on the thread that
 * runs it, with the identity of its action, and logs it out when it ends,
 * whatever way it ends.
 */
class ActionThreadSessionTest {

  private static final long                 IDENTITY_ID  = 1L;

  private final Identity                    identity     = new Identity("john");

  private final AtomicBoolean               loggedOut    = new AtomicBoolean();

  private RepositoryService                 repositoryService;

  private JCRDeleteFileStorage              jcrDeleteFileStorage;

  private BulkStorageActionService          bulkStorageActionService;

  private UploadService                     uploadService;

  private SessionImpl                       ownSession;

  private MockedStatic<PortalContainer>     portalContainer;

  private MockedStatic<RequestLifeCycle>    requestLifeCycle;

  private MockedStatic<JCRDocumentsUtil>    jcrDocumentsUtil;

  @BeforeAll
  static void startTopLevelContainer() throws Exception {
    // Mocking PortalContainer loads it, and its static initializer builds a
    // RootContainer as the top-level container when none exists: the tests on a
    // real repository then cannot start theirs. They share this one.
    JcrAclTestContainer.start();
  }

  @BeforeEach
  void setUp() throws Exception {
    repositoryService = mock(RepositoryService.class);
    jcrDeleteFileStorage = mock(JCRDeleteFileStorage.class);
    bulkStorageActionService = mock(BulkStorageActionService.class);
    uploadService = mock(UploadService.class);
    ownSession = mock(SessionImpl.class);
    doAnswer(invocation -> {
      loggedOut.set(true);
      return null;
    }).when(ownSession).logout();
    portalContainer = mockStatic(PortalContainer.class);
    requestLifeCycle = mockStatic(RequestLifeCycle.class);
    jcrDocumentsUtil = mockStatic(JCRDocumentsUtil.class);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.openUserSession(repositoryService, identity)).thenReturn(ownSession);
  }

  @AfterEach
  void tearDown() {
    portalContainer.close();
    requestLifeCycle.close();
    jcrDocumentsUtil.close();
  }

  @Test
  void theActionWorksThroughASessionOfItsOwnAndLogsItOutWhenItEnds() throws Exception {
    ActionData actionData = action(ActionType.DELETE);
    doAnswer(invocation -> {
      assertFalse(loggedOut.get(), "The session is logged out while the action still works through it");
      return null;
    }).when(jcrDeleteFileStorage).deleteDocument(eq(ownSession), eq("/path"), eq("id"), anyBoolean(), anyBoolean(), anyLong(),
                                                 eq(identity), eq(IDENTITY_ID));

    deleteThread(actionData).run();

    verify(jcrDeleteFileStorage).deleteDocument(ownSession, "/path", "id", true, true, 0, identity, IDENTITY_ID);
    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), actionData.getStatus());
    verify(ownSession, times(1)).logout();
    requestLifeCycle.verify(RequestLifeCycle::end);
  }

  @Test
  void theActionLogsItsSessionOutWhenItsWorkFails() throws Exception {
    ActionData actionData = action(ActionType.DELETE);
    doThrow(new RepositoryException("down")).when(jcrDeleteFileStorage)
                                            .deleteDocument(eq(ownSession), any(), any(), anyBoolean(), anyBoolean(), anyLong(),
                                                            any(), anyLong());

    deleteThread(actionData).run();

    assertEquals(ActionStatus.DONE_WITH_ERRORS.name(), actionData.getStatus());
    verify(ownSession, times(1)).logout();
  }

  @Test
  void theActionLogsItsSessionOutWhenItsFolderCannotBeRead() throws Exception {
    ActionData actionData = action(ActionType.IMPORT_ZIP);
    when(ownSession.getNodeByIdentifier("gone")).thenThrow(new ItemNotFoundException("gone"));

    importThread(actionData, "gone").run();

    assertEquals(ActionStatus.FAILED.name(), actionData.getStatus());
    verify(ownSession, times(1)).logout();
    verify(bulkStorageActionService).removeActionData(actionData);
    verify(uploadService).removeUploadResource("1");
  }

  @Test
  void theRequestLifecycleEndsWhenTheLogoutFails() throws Exception {
    ActionData actionData = action(ActionType.DELETE);
    doThrow(new IllegalStateException("down")).when(ownSession).logout();
    ActionThread thread = deleteThread(actionData);

    assertThrows(IllegalStateException.class, thread::run);

    requestLifeCycle.verify(RequestLifeCycle::end);
  }

  @Test
  void theImportReadsItsFolderThroughTheSessionOfItsOwnAndLogsItOut() throws Exception {
    ActionData actionData = action(ActionType.IMPORT_ZIP);
    Node parent = mock(Node.class);
    when(ownSession.getNodeByIdentifier("parent-id")).thenAnswer(invocation -> {
      assertFalse(loggedOut.get(), "The session is read after it is logged out");
      return parent;
    });

    importThread(actionData, "parent-id").run();

    verify(ownSession).getNodeByIdentifier("parent-id");
    assertEquals(ActionStatus.CANNOT_UNZIP_FILE.name(), actionData.getStatus());
    verify(ownSession, times(1)).logout();
  }

  @Test
  void theActionFailsWithoutALogoutWhenItsSessionCannotBeOpened() throws Exception {
    ActionData actionData = action(ActionType.IMPORT_ZIP);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.openUserSession(repositoryService, identity))
                    .thenThrow(new RepositoryException("down"));

    importThread(actionData, "parent-id").run();

    assertEquals(ActionStatus.FAILED.name(), actionData.getStatus());
    verify(ownSession, never()).logout();
    verify(bulkStorageActionService).removeActionData(actionData);
    verify(uploadService).removeUploadResource("1");
    requestLifeCycle.verify(RequestLifeCycle::end);
  }

  /**
   * A download whose session cannot be opened ends failed with nothing to
   * fetch: it is marked ended and forgotten before its end is told, so its
   * fetch answers no download rather than one not ended yet. Mutants: the
   * branch removed; the end mark not set.
   */
  @Test
  void aDownloadThatCannotOpenItsSessionEndsAndIsForgottenBeforeItsEndIsTold() throws Exception {
    ActionData actionData = action(ActionType.DOWNLOAD);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.openUserSession(repositoryService, identity))
                    .thenThrow(new RepositoryException("down"));
    ListenerService listenerService = mock(ListenerService.class);
    doAnswer(invocation -> {
      assertTrue(actionData.isEnded(), "The end is told before the download is marked ended");
      verify(bulkStorageActionService).removeActionData(actionData);
      return null;
    }).when(listenerService).broadcast("bulk_actions_document_event", identity, actionData);
    ActionThread thread = new ActionThread(mock(DocumentFileStorage.class),
                                           null,
                                           bulkStorageActionService,
                                           listenerService,
                                           null,
                                           actionData,
                                           null,
                                           null,
                                           repositoryService,
                                           null,
                                           IDENTITY_ID);

    thread.run();

    assertEquals(ActionStatus.FAILED.name(), actionData.getStatus());
    assertTrue(actionData.isEnded());
    verify(bulkStorageActionService).removeActionData(actionData);
    verify(listenerService).broadcast("bulk_actions_document_event", identity, actionData);
    verify(ownSession, never()).logout();
  }

  @Test
  void anImportThatCannotStartFreesItsPlaceWhateverItsUploadService() throws Exception {
    ActionData actionData = action(ActionType.IMPORT_ZIP);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.openUserSession(repositoryService, identity))
                    .thenThrow(new RepositoryException("down"));
    ActionThread thread = new ActionThread(mock(DocumentFileStorage.class),
                                           null,
                                           bulkStorageActionService,
                                           mock(ListenerService.class),
                                           null,
                                           actionData,
                                           "parent-id",
                                           null,
                                           repositoryService,
                                           null,
                                           IDENTITY_ID);

    thread.run();

    assertEquals(ActionStatus.FAILED.name(), actionData.getStatus());
    verify(bulkStorageActionService).removeActionData(actionData);
  }

  @Test
  void anImportThatCannotStartRemovesItsUploadWhateverItsActionService() throws Exception {
    ActionData actionData = action(ActionType.IMPORT_ZIP);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.openUserSession(repositoryService, identity))
                    .thenThrow(new RepositoryException("down"));
    ActionThread thread = new ActionThread(mock(DocumentFileStorage.class),
                                           null,
                                           null,
                                           mock(ListenerService.class),
                                           uploadService,
                                           actionData,
                                           "parent-id",
                                           null,
                                           repositoryService,
                                           null,
                                           IDENTITY_ID);

    thread.run();

    assertEquals(ActionStatus.FAILED.name(), actionData.getStatus());
    verify(uploadService).removeUploadResource("1");
  }

  @Test
  void aFailedActionOtherThanAnImportKeepsItsPlaceInTheUploadsLimit() throws Exception {
    ActionData actionData = action(ActionType.DELETE);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.openUserSession(repositoryService, identity))
                    .thenThrow(new RepositoryException("down"));

    deleteThread(actionData).run();

    assertEquals(ActionStatus.FAILED.name(), actionData.getStatus());
    verify(bulkStorageActionService, never()).removeActionData(actionData);
    verify(uploadService, never()).removeUploadResource(any());
  }

  @Test
  void theActionNeverLogsOutTheSessionItsCallerGivesIt() throws Exception {
    ActionData actionData = action(ActionType.DELETE);
    Session callersSession = mock(Session.class);
    ActionThread thread = new ActionThread(null,
                                           jcrDeleteFileStorage,
                                           bulkStorageActionService,
                                           mock(ListenerService.class),
                                           null,
                                           actionData,
                                           null,
                                           null,
                                           callersSession,
                                           List.of(item()),
                                           IDENTITY_ID);

    thread.run();

    verify(jcrDeleteFileStorage).deleteDocument(callersSession, "/path", "id", true, true, 0, identity, IDENTITY_ID);
    verify(callersSession, never()).logout();
    jcrDocumentsUtil.verify(() -> JCRDocumentsUtil.openUserSession(any(), any()), never());
    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), actionData.getStatus());
  }

  private ActionData action(ActionType type) {
    ActionData actionData = new ActionData();
    actionData.setActionId("1");
    actionData.setActionType(type.name());
    actionData.setIdentity(identity);
    return actionData;
  }

  private AbstractNode item() {
    FileNode item = new FileNode();
    item.setId("id");
    item.setPath("/path");
    return item;
  }

  private ActionThread deleteThread(ActionData actionData) {
    return new ActionThread(mock(DocumentFileStorage.class),
                            jcrDeleteFileStorage,
                            bulkStorageActionService,
                            mock(ListenerService.class),
                            uploadService,
                            actionData,
                            null,
                            null,
                            repositoryService,
                            List.of(item()),
                            IDENTITY_ID);
  }

  private ActionThread importThread(ActionData actionData, String parentId) {
    return new ActionThread(mock(DocumentFileStorage.class),
                            null,
                            bulkStorageActionService,
                            mock(ListenerService.class),
                            uploadService,
                            actionData,
                            parentId,
                            null,
                            repositoryService,
                            null,
                            IDENTITY_ID);
  }
}
