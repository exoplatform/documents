/**
 * Copyright (C) 2026 eXo Platform SAS
 *
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.storage.jcr.webdav.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.Workspace;
import javax.jcr.version.Version;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ManageableRepository;

/**
 * When the access lists cannot be put back after a cancelled checkout, the
 * error reaches the caller, and the failure is recorded for the retry on a
 * document of a space drive.
 */
class WebdavWriteCommandHandlerUncheckoutFailureTest {

  private static final String       DRIVE           = "/Groups/spaces/team";

  private static final Map<String, String[]> OWN_PERMISSIONS = Map.of("*:/spaces/team", new String[] { "read" });

  private RepositoryService         repositoryService;

  private Session                   session;

  private Node                      node;

  private Version                   version;

  private DocumentSpaceGuard        guard;

  private ArrivalFailureRecorder    recorder;

  private WebdavWriteCommandHandler handler;

  @BeforeEach
  void setUp() throws Exception {
    repositoryService = mock(RepositoryService.class);
    when(repositoryService.getDefaultRepository()).thenReturn(mock(ManageableRepository.class));
    PathCommandHandler pathCommandHandler = mock(PathCommandHandler.class);
    session = mock(Session.class);
    Node root = mock(Node.class);
    node = mock(Node.class);
    version = mock(Version.class);
    Workspace workspace = mock(Workspace.class);
    when(pathCommandHandler.resolveToJcrPath(session, "/doc.txt")).thenReturn("/space/doc.txt");
    when(session.itemExists("/space/doc.txt")).thenReturn(true);
    when(session.getRootNode()).thenReturn(root);
    when(root.getNode(any(String.class))).thenReturn(node);
    when(node.getBaseVersion()).thenReturn(version);
    when(node.getUUID()).thenReturn("123");
    when(session.getWorkspace()).thenReturn(workspace);
    when(workspace.getName()).thenReturn("collaboration");
    guard = mock(DocumentSpaceGuard.class);
    recorder = mock(ArrivalFailureRecorder.class);
    handler = spy(new WebdavWriteCommandHandler(null, repositoryService, null, null, pathCommandHandler));
    doReturn(guard).when(handler).getDocumentSpaceGuard();
    doReturn(recorder).when(handler).getArrivalFailureRecorder();
  }

  @Test
  void theErrorPropagatesAndNoVersionIsCreatedWhenTheAccessListCannotBePutBack() throws Exception {
    when(guard.getStoredDriveRoot(node)).thenReturn(DRIVE);
    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class)) {
      // The document had no list of its own, the base version has one: the mixin changes
      util.when(() -> JCRDocumentsUtil.getOwnPermissions(node)).thenReturn(null);
      util.when(() -> JCRDocumentsUtil.getDescendantsOwnPermissions(node)).thenReturn(Map.of());
      util.when(() -> JCRDocumentsUtil.needsMixinChange(any(), anyString(), anyString(), nullable(Map.class), anyMap()))
          .thenReturn(true);
      util.when(() -> JCRDocumentsUtil.putBackOwnPermissions(any(), anyString(), anyString(), nullable(Map.class), anyMap()))
          .thenThrow(new RepositoryException("refused"));

      RepositoryException thrown = assertThrows(RepositoryException.class, () -> handler.uncheckout(session, "/doc.txt"));

      assertEquals("refused", thrown.getMessage());
    }
    verify(node).checkout();
    verify(node, never()).checkin();
  }

  /**
   * A document of a space drive is recorded with the drive read before the
   * restore and the list to put back. Mutants: the drive read after the
   * restore; the recording removed.
   */
  @Test
  void aFailureOnADocumentOfASpaceDriveIsRecordedWithTheDriveReadBeforeTheRestore() throws Exception {
    when(guard.getStoredDriveRoot(node)).thenReturn(DRIVE);
    try (MockedStatic<JCRDocumentsUtil> util = mockFailingPutBack()) {
      assertThrows(RepositoryException.class, () -> handler.uncheckout(session, "/doc.txt"));

      util.verify(() -> JCRDocumentsUtil.recordFailedPutBack(recorder,
                                                             guard,
                                                             repositoryService,
                                                             "collaboration",
                                                             "123",
                                                             DRIVE,
                                                             OWN_PERMISSIONS));
    }
    InOrder inOrder = inOrder(guard, node);
    inOrder.verify(guard).getStoredDriveRoot(node);
    inOrder.verify(node).restore(version, true);
  }

  /**
   * A document outside every space drive is not recorded: the retry handles
   * space drives only. Mutant: recorded whatever its drive.
   */
  @Test
  void aFailureOutsideEverySpaceDriveIsNotRecorded() throws Exception {
    when(guard.getStoredDriveRoot(node)).thenReturn(null);
    try (MockedStatic<JCRDocumentsUtil> util = mockFailingPutBack()) {
      assertThrows(RepositoryException.class, () -> handler.uncheckout(session, "/doc.txt"));

      util.verify(() -> JCRDocumentsUtil.recordFailedPutBack(any(), any(), any(), any(), any(), any(), any()), never());
    }
  }

  /**
   * A document whose drive cannot be read is restored, and recorded with no
   * drive, which the retry clears. Mutants: not recorded when its drive cannot
   * be read; an unreadable drive fails the request before the restore.
   */
  @Test
  void aFailureOnADocumentWhoseDriveCannotBeReadIsRecordedWithNoDrive() throws Exception {
    when(guard.getStoredDriveRoot(node)).thenThrow(new RepositoryException("unreadable"));
    try (MockedStatic<JCRDocumentsUtil> util = mockFailingPutBack()) {
      RepositoryException thrown = assertThrows(RepositoryException.class, () -> handler.uncheckout(session, "/doc.txt"));

      assertEquals("refused", thrown.getMessage());
      util.verify(() -> JCRDocumentsUtil.recordFailedPutBack(eq(recorder),
                                                             eq(guard),
                                                             eq(repositoryService),
                                                             eq("collaboration"),
                                                             eq("123"),
                                                             isNull(),
                                                             eq(OWN_PERMISSIONS)));
    }
    verify(node).restore(version, true);
  }

  private MockedStatic<JCRDocumentsUtil> mockFailingPutBack() {
    MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class);
    util.when(() -> JCRDocumentsUtil.getOwnPermissions(node)).thenReturn(OWN_PERMISSIONS);
    util.when(() -> JCRDocumentsUtil.getDescendantsOwnPermissions(node)).thenReturn(Map.of());
    util.when(() -> JCRDocumentsUtil.putBackOwnPermissions(any(), anyString(), anyString(), nullable(Map.class), anyMap()))
        .thenThrow(new RepositoryException("refused"));
    return util;
  }
}
