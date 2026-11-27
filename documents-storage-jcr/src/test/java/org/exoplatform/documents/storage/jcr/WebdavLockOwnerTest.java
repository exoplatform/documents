/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.storage.jcr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.jcr.Node;
import javax.jcr.Session;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.webdav.plugin.PathCommandHandler;
import org.exoplatform.documents.storage.jcr.webdav.plugin.WebdavWriteCommandHandler;
import org.exoplatform.documents.webdav.model.WebDavException;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;

/**
 * A WebDAV write on a document respects its lock and the user's rights before
 * it changes anything: the right the write needs is checked first (403), then
 * that the user owns the lock (423). A refused request changes nothing, the
 * lock, the content, the document's place and the trash included; the owner's
 * writes go through. A delete, a move or a replace of a folder that holds a
 * document another user has locked is refused the same way. Run on a real repository: its lock manager decides who may
 * unlock, and the removal for the owner goes through a system session.
 */
class WebdavLockOwnerTest {

  private static final String        EDITORS_GROUP  = "/spaces/lockeditors";

  private static final String        READERS_GROUP  = "/spaces/lockreaders";

  private static final String        FOLDER_PATH    = "/lockSpace";

  /** Holds the lock of the documents the tests lock. */
  private static final Identity      OWNER          = new Identity("lockowner",
                                                                   List.of(new MembershipEntry(EDITORS_GROUP, "member")));

  /** Has the same rights as the owner, on every document of the folder. */
  private static final Identity      COLLEAGUE      = new Identity("colleague",
                                                                   List.of(new MembershipEntry(EDITORS_GROUP, "member")));

  /** May read the documents of the folder, not change them. */
  private static final Identity      READER         = new Identity("lockreader",
                                                                   List.of(new MembershipEntry(READERS_GROUP, "member")));

  private static final String[]      EDIT_AND_REMOVE = new String[] { PermissionType.READ, PermissionType.ADD_NODE,
      PermissionType.SET_PROPERTY, PermissionType.REMOVE };

  private static final String[]      READ_ONLY      = new String[] { PermissionType.READ };

  private static ManageableRepository repository;

  private static RepositoryService    repositoryService;

  private static Session              systemSession;

  private static Node                 folder;

  private static final List<Session>  OPENED_SESSIONS = new ArrayList<>();

  private TrashStorage                trashStorage;

  private WebdavWriteCommandHandler   handler;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repositoryService = JcrAclTestContainer.start().getComponentInstanceOfType(RepositoryService.class);
    repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    systemSession = repository.getSystemSession("collaboration");
    folder = systemSession.getRootNode().addNode(FOLDER_PATH.substring(1), "nt:folder");
    folder.addMixin("exo:privilegeable");
    ((ExtendedNode) folder).setPermissions(Map.of("*:" + EDITORS_GROUP, EDIT_AND_REMOVE, "*:" + READERS_GROUP, READ_ONLY));
    systemSession.save();
  }

  @AfterAll
  static void removeFolder() throws Exception {
    if (systemSession != null) {
      systemSession.refresh(false);
      folder.remove();
      systemSession.save();
      systemSession.logout();
    }
  }

  @BeforeEach
  void setUpHandler() throws Exception {
    // decodeUrlString is package-private: its identity is the default answer
    PathCommandHandler pathCommandHandler = mock(PathCommandHandler.class, invocation -> {
      if ("decodeUrlString".equals(invocation.getMethod().getName())) {
        return invocation.getArgument(0);
      }
      return RETURNS_DEFAULTS.answer(invocation);
    });
    // The test paths are JCR paths; a path that names no node is a 404, as the real resolution answers
    when(pathCommandHandler.resolveToJcrPath(any(), anyString())).thenAnswer(invocation -> {
      String path = invocation.getArgument(1);
      if (!((Session) invocation.getArgument(0)).itemExists(path)) {
        throw new WebDavException(404, "not found");
      }
      return path;
    });
    when(pathCommandHandler.getLastVisibleSegment(anyString())).thenAnswer(invocation -> {
      String path = invocation.getArgument(0);
      return StringUtils.substringAfterLast(path, "/");
    });
    when(pathCommandHandler.allocateTechnicalName(any(), anyString(), anyString())).thenAnswer(invocation -> invocation.getArgument(2));
    when(pathCommandHandler.toTechnicalName(anyString())).thenAnswer(invocation -> invocation.getArgument(0));
    when(pathCommandHandler.getVisibleName(any(Node.class))).thenAnswer(invocation -> ((Node) invocation.getArgument(0)).getName());
    when(pathCommandHandler.getOrCreateWebDavPath(any(Node.class))).thenAnswer(invocation -> ((Node) invocation.getArgument(0)).getPath());
    when(pathCommandHandler.getIdentityBaseJcrPath(anyString())).thenReturn(FOLDER_PATH);
    SessionProviderService sessionProviderService = mock(SessionProviderService.class);
    when(sessionProviderService.getSystemSessionProvider(any())).thenAnswer(invocation -> SessionProvider.createSystemProvider());
    trashStorage = mock(TrashStorage.class);
    handler = new WebdavWriteCommandHandler(sessionProviderService,
                                            repositoryService,
                                            trashStorage,
                                            mock(SettingService.class),
                                            pathCommandHandler);
  }

  @AfterEach
  void logOutTheRequestSessions() {
    OPENED_SESSIONS.forEach(Session::logout);
    OPENED_SESSIONS.clear();
  }

  // A user who may not delete the document

  @Test
  void aReaderDeletingALockedDocumentIsRefusedAndTheLockStays() throws Exception {
    String path = addLockedDocument("reader-delete.txt");

    assertRefused(403, () -> handler.delete(sessionOf(READER), path));

    assertLockedBy(OWNER, path);
    verify(trashStorage, never()).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
  }

  @Test
  void aReaderSavingOverALockedDocumentIsRefusedAndTheLockStays() throws Exception {
    String path = addLockedDocument("reader-save.txt");

    assertRefused(403, () -> save(READER, path, "changed"));

    assertLockedBy(OWNER, path);
    assertEquals("reader-save.txt", contentOf(path));
  }

  @Test
  void aReaderEnablingVersioningOnALockedDocumentIsRefusedAndTheLockStays() throws Exception {
    String path = addLockedDocument("reader-versioning.txt");

    assertRefused(403, () -> handler.enableVersioning(sessionOf(READER), path));

    assertLockedBy(OWNER, path);
  }

  @Test
  void aReaderCheckingInALockedDocumentIsRefusedAndTheLockStays() throws Exception {
    String path = addLockedDocument("reader-checkin.txt");

    assertRefused(403, () -> handler.checkin(sessionOf(READER), path));

    assertLockedBy(OWNER, path);
  }

  // A user who may change the document, but does not own its lock

  @Test
  void anEditorDeletingADocumentLockedByAnotherUserIsRefusedAndTheLockStays() throws Exception {
    String path = addLockedDocument("editor-delete.txt");

    assertRefused(423, () -> handler.delete(sessionOf(COLLEAGUE), path));

    assertLockedBy(OWNER, path);
    verify(trashStorage, never()).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
  }

  @Test
  void anEditorSavingOverADocumentLockedByAnotherUserIsRefusedAndTheLockStays() throws Exception {
    String path = addLockedDocument("editor-save.txt");

    assertRefused(423, () -> save(COLLEAGUE, path, "changed"));

    assertLockedBy(OWNER, path);
    assertEquals("editor-save.txt", contentOf(path));
  }

  @Test
  void anEditorMovingADocumentLockedByAnotherUserIsRefusedAndTheLockStays() throws Exception {
    String path = addLockedDocument("editor-move.txt");

    assertRefused(423, () -> handler.move(sessionOf(COLLEAGUE), path, FOLDER_PATH + "/editor-moved.txt", false));

    assertLockedBy(OWNER, path);
    assertFalse(systemSession.itemExists(FOLDER_PATH + "/editor-moved.txt"), "the document is not moved");
  }

  @Test
  void anEditorMovingADocumentLockedByAnotherUserOverAnotherOneLeavesTheOtherInPlace() throws Exception {
    String path = addLockedDocument("editor-move-over-source.txt");
    String target = addDocument("editor-move-over-target.txt");

    assertRefused(423, () -> handler.move(sessionOf(COLLEAGUE), path, target, true));

    assertLockedBy(OWNER, path);
    verify(trashStorage, never()).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
    assertTrue(systemSession.itemExists(target), "the document to replace is kept");
  }

  @Test
  void anEditorMovingADocumentOverOneLockedByAnotherUserIsRefusedAndTheLockStays() throws Exception {
    String path = addDocument("editor-move-over-locked-source.txt");
    String target = addLockedDocument("editor-move-over-locked-target.txt");

    assertRefused(423, () -> handler.move(sessionOf(COLLEAGUE), path, target, true));

    assertLockedBy(OWNER, target);
    verify(trashStorage, never()).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
    assertTrue(systemSession.itemExists(path), "the document is not moved");
  }

  @Test
  void anEditorCopyingADocumentOverOneLockedByAnotherUserIsRefusedAndTheLockStays() throws Exception {
    String path = addDocument("editor-copy-source.txt");
    String target = addLockedDocument("editor-copy-target.txt");

    assertRefused(423, () -> handler.copy(sessionOf(COLLEAGUE), path, target, true, false));

    assertLockedBy(OWNER, target);
    verify(trashStorage, never()).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
  }

  @Test
  void anEditorEnablingVersioningOnADocumentLockedByAnotherUserIsRefusedAndTheLockStays() throws Exception {
    String path = addLockedDocument("editor-versioning.txt");

    assertRefused(423, () -> handler.enableVersioning(sessionOf(COLLEAGUE), path));

    assertLockedBy(OWNER, path);
  }

  @Test
  void anEditorCheckingInADocumentLockedByAnotherUserIsRefusedAndTheLockStays() throws Exception {
    String path = addLockedDocument("editor-checkin.txt");

    assertRefused(423, () -> handler.checkin(sessionOf(COLLEAGUE), path));

    assertLockedBy(OWNER, path);
  }

  // A folder that holds a document another user has locked

  @Test
  void anEditorDeletingAFolderHoldingADocumentLockedByAnotherUserIsRefusedAndTheLockStays() throws Exception {
    String folderPath = addFolder("editor-delete-folder");
    String document = addLockedDocument(addFolder("editor-delete-folder/sub") + "/locked.txt");

    assertRefused(423, () -> handler.delete(sessionOf(COLLEAGUE), folderPath));

    assertLockedBy(OWNER, document);
    assertTrue(systemSession.itemExists(folderPath), "the folder stays");
    verify(trashStorage, never()).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
  }

  @Test
  void anEditorDeletingAFolderHoldingALockedDocumentTheEditorCannotSeeIsRefusedAndTheLockStays() throws Exception {
    String folderPath = addFolder("editor-delete-hidden-folder");
    String document = addDocument(folderPath + "/hidden-locked.txt");
    Node hidden = (Node) systemSession.getItem(document);
    hidden.addMixin("exo:privilegeable");
    ((ExtendedNode) hidden).setPermissions(Map.of(OWNER.getUserId(), EDIT_AND_REMOVE));
    systemSession.save();
    Session ownerSession = sessionOf(OWNER);
    ((Node) ownerSession.getItem(document)).lock(false, false);
    ownerSession.save();
    assertFalse(sessionOf(COLLEAGUE).itemExists(document), "the editor cannot see the locked document");

    assertRefused(423, () -> handler.delete(sessionOf(COLLEAGUE), folderPath));

    assertLockedBy(OWNER, document);
    assertTrue(systemSession.itemExists(folderPath), "the folder stays");
    verify(trashStorage, never()).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
  }

  @Test
  void anEditorMovingAFolderHoldingADocumentLockedByAnotherUserIsRefusedAndTheLockStays() throws Exception {
    String folderPath = addFolder("editor-move-folder");
    String document = addLockedDocument(folderPath + "/locked.txt");

    assertRefused(423, () -> handler.move(sessionOf(COLLEAGUE), folderPath, FOLDER_PATH + "/editor-moved-folder", false));

    assertLockedBy(OWNER, document);
    assertTrue(systemSession.itemExists(folderPath), "the folder stays");
    assertFalse(systemSession.itemExists(FOLDER_PATH + "/editor-moved-folder"), "the folder is not moved");
    verify(trashStorage, never()).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
  }

  @Test
  void anEditorReplacingAFolderHoldingADocumentLockedByAnotherUserIsRefusedAndTheFolderStays() throws Exception {
    String source = addDocument("editor-replace-folder-source.txt");
    String folderPath = addFolder("editor-replace-folder");
    String document = addLockedDocument(folderPath + "/locked.txt");

    assertRefused(423, () -> handler.move(sessionOf(COLLEAGUE), source, folderPath, true));

    assertLockedBy(OWNER, document);
    assertTrue(systemSession.itemExists(folderPath), "the folder stays");
    verify(trashStorage, never()).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
    assertTrue(systemSession.itemExists(source), "the document is not moved");
  }

  @Test
  void theOwnerOfTheLockDeletesAndMovesAFolderHoldingTheirLockedDocument() throws Exception {
    String movedFolder = addFolder("owner-move-folder");
    addLockedDocument(addFolder("owner-move-folder/sub") + "/locked.txt");
    String deletedFolder = addFolder("owner-delete-folder");
    addLockedDocument(deletedFolder + "/locked.txt");

    handler.move(sessionOf(OWNER), movedFolder, FOLDER_PATH + "/owner-moved-folder", false);
    handler.delete(sessionOf(OWNER), deletedFolder);

    assertFalse(systemSession.itemExists(movedFolder));
    assertTrue(systemSession.itemExists(FOLDER_PATH + "/owner-moved-folder/sub/locked.txt"));
    verify(trashStorage).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
  }

  // The user who owns the lock, and a document nobody has locked

  @Test
  void theOwnerOfTheLockDeletesTheDocumentAndTheLockIsRemoved() throws Exception {
    String path = addLockedDocument("owner-delete.txt");

    handler.delete(sessionOf(OWNER), path);

    assertUnlocked(path);
    verify(trashStorage).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
  }

  @Test
  void theOwnerOfTheLockSavesTheDocumentAndTheLockIsRemoved() throws Exception {
    String path = addLockedDocument("owner-save.txt");

    save(OWNER, path, "changed");

    assertUnlocked(path);
    assertEquals("changed", contentOf(path));
  }

  @Test
  void theOwnerOfTheLockMovesTheDocumentAndTheLockIsRemoved() throws Exception {
    String path = addLockedDocument("owner-move.txt");

    handler.move(sessionOf(OWNER), path, FOLDER_PATH + "/owner-moved.txt", false);

    assertFalse(systemSession.itemExists(path));
    assertUnlocked(FOLDER_PATH + "/owner-moved.txt");
  }

  @Test
  void theOwnerOfTheLockEnablesVersioningAndTheLockIsRemoved() throws Exception {
    String path = addLockedDocument("owner-versioning.txt");

    handler.enableVersioning(sessionOf(OWNER), path);

    assertUnlocked(path);
  }

  @Test
  void theOwnerOfTheLockChecksInTheDocumentAndTheLockIsRemoved() throws Exception {
    String path = addLockedDocument("owner-checkin.txt");

    handler.checkin(sessionOf(OWNER), path);

    assertUnlocked(path);
  }

  @Test
  void anEditorDeletesAndSavesADocumentNobodyHasLocked() throws Exception {
    String path = addDocument("editor-unlocked.txt");

    save(COLLEAGUE, path, "changed");
    clearInvocations(trashStorage);
    handler.delete(sessionOf(COLLEAGUE), path);

    assertEquals("changed", contentOf(path));
    verify(trashStorage).moveToTrash(any(Node.class), any(SessionProvider.class), nullable(String.class));
  }

  private void save(Identity identity, String path, String content) throws Exception {
    handler.saveFile(sessionOf(identity),
                     path,
                     "text/plain",
                     Collections.emptyList(),
                     new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
  }

  private static void assertRefused(int status, Executable request) {
    WebDavException refused = assertThrows(WebDavException.class, request);
    assertEquals(status, refused.getHttpError(), refused.getMessage());
  }

  private static void assertLockedBy(Identity owner, String path) throws Exception {
    systemSession.refresh(false);
    Node document = (Node) systemSession.getItem(path);
    assertTrue(document.isLocked(), "the lock stays");
    assertEquals(owner.getUserId(), document.getLock().getLockOwner());
  }

  private static void assertUnlocked(String path) throws Exception {
    systemSession.refresh(false);
    assertFalse(((Node) systemSession.getItem(path)).isLocked(), "the lock is removed");
  }

  private static String contentOf(String path) throws Exception {
    systemSession.refresh(false);
    Node content = ((Node) systemSession.getItem(path)).getNode("jcr:content");
    return new String(content.getProperty("jcr:data").getStream().readAllBytes(), StandardCharsets.UTF_8);
  }

  /** A versionable file whose content is its name, locked by {@link #OWNER} in a session of its own. */
  private static String addLockedDocument(String name) throws Exception {
    String path = addDocument(name);
    Session ownerSession = sessionOf(OWNER);
    ((Node) ownerSession.getItem(path)).lock(false, false);
    ownerSession.save();
    return path;
  }

  /** A folder under the test folder, at the given relative path, which inherits its rights. */
  private static String addFolder(String relativePath) throws Exception {
    folder.addNode(relativePath, "nt:folder");
    systemSession.save();
    return FOLDER_PATH + "/" + relativePath;
  }

  /**
   * A versionable, lockable file whose content is its name: given a name, in
   * the test folder; given an absolute path, at that path.
   */
  private static String addDocument(String name) throws Exception {
    if (name.startsWith("/")) {
      Node file = addFile((Node) systemSession.getItem(StringUtils.substringBeforeLast(name, "/")),
                          StringUtils.substringAfterLast(name, "/"));
      systemSession.save();
      return file.getPath();
    }
    addFile(folder, name);
    systemSession.save();
    return FOLDER_PATH + "/" + name;
  }

  private static Node addFile(Node parent, String name) throws Exception {
    Node file = parent.addNode(name, "nt:file");
    Node resource = file.addNode("jcr:content", "nt:resource");
    resource.setProperty("jcr:mimeType", "text/plain");
    resource.setProperty("jcr:lastModified", Calendar.getInstance());
    resource.setProperty("jcr:data", new ByteArrayInputStream(name.getBytes(StandardCharsets.UTF_8)));
    file.addMixin("mix:lockable");
    file.addMixin("mix:versionable");
    return file;
  }

  /** A session of the user's own, as each WebDAV request opens one. */
  private static Session sessionOf(Identity identity) throws Exception {
    Session session = JCRDocumentsUtil.openUserSession(repositoryService, identity);
    OPENED_SESSIONS.add(session);
    return session;
  }
}
