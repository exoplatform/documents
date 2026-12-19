/*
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
package org.exoplatform.documents.storage.jcr;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionStatus;
import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.model.FolderNode;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.bulkactions.ActionThread;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkStorageActionService;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;

import io.meeds.portal.thumbnail.model.FileContent;

/**
 * A file in the trash is read by its identifier by the platform administrators
 * only, until it is restored (EXO-93306), against a real JCR repository, which
 * applies the permissions of the nodes.
 */
class TrashedDocumentReadByIdTest {

  /**
   * The trash of this class alone: every class of the JVM shares the repository,
   * so a trash another class creates or changes is never the one read here
   */
  private static final String           TRASH_HOME   = "/trashed-read-trash";

  private static final String           MOVE_DEST    = "/trashed-read-dest";

  private static final String           TARGET       = "/trashed-read-target";

  private static final String           SYMLINK_NODE_TYPE = nodeTypes("<nodeType name=\"exo:symlink\" isMixin=\"false\" "
      + "hasOrderableChildNodes=\"false\" primaryItemName=\"\"><supertypes><supertype>nt:hierarchyNode</supertype></supertypes>"
      + "<propertyDefinitions>" + property("exo:workspace", "String", false) + property("exo:uuid", "String", true)
      + "</propertyDefinitions></nodeType>");

  private static final String           MODIFY_NODE_TYPE  = nodeTypes("<nodeType name=\"exo:modify\" isMixin=\"true\" "
      + "hasOrderableChildNodes=\"false\" primaryItemName=\"\"><supertypes/><propertyDefinitions>"
      + property("exo:dateModified", "Date", false) + property("exo:lastModifiedDate", "Date", false)
      + property("exo:lastModifier", "String", false) + "</propertyDefinitions></nodeType>");

  private static final String           DRIVE        = "/trashed-read-drive";

  private static final String           FILE         = DRIVE + "/shared.txt";

  /** A place the sharee reads, so that a download of its shortcuts is walked as the sharee. */
  private static final String           LINKS        = "/trashed-read-links";

  private static final String           CONTENT      = "shared content";

  private static final Identity         OWNER        = new Identity("owner");

  private static final Identity         SHAREE       = new Identity("sharee");

  private static final Identity         ADMINISTRATOR = new Identity("root",
                                                                      List.of(new MembershipEntry("/platform/administrators",
                                                                                                  "member")));

  private static RepositoryService      repositoryService;

  private static Session                systemSession;

  private static JCRDocumentFileStorage storage;

  private static String                 fileId;

  private static String                 shortcutId;

  private static String                 keptId;

  private static String                 linkId;

  private static String                 linkedFolderId;

  private static String                 linkOfLinkId;

  private static String                 folderLinkId;

  private static String                 targetId;

  private static BulkStorageActionService bulkStorageActionService;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repositoryService = JcrAclTestContainer.start().getComponentInstanceOfType(RepositoryService.class);
    ManageableRepository repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    systemSession = repository.getSystemSession(repository.getConfiguration().getDefaultWorkspaceName());

    ExtendedNodeTypeManager nodeTypeManager = (ExtendedNodeTypeManager) systemSession.getWorkspace().getNodeTypeManager();
    for (String nodeType : List.of(SYMLINK_NODE_TYPE, MODIFY_NODE_TYPE)) {
      nodeTypeManager.registerNodeTypes(new ByteArrayInputStream(nodeType.getBytes(StandardCharsets.UTF_8)),
                                        ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                        "text/xml");
    }

    Node root = systemSession.getRootNode();
    // only the administrators read the trash: a node moved under it keeps its own list
    setPermissions(root.addNode(TRASH_HOME.substring(1), "nt:folder"), Map.of("*:/platform/administrators", PermissionType.ALL));
    Node moveDest = root.addNode(MOVE_DEST.substring(1), "nt:folder");
    setPermissions(moveDest, Map.of("owner", PermissionType.ALL, "*:/platform/administrators", PermissionType.ALL));
    Node target = root.addNode(TARGET.substring(1), "nt:folder");
    setPermissions(target,
                   Map.of("owner", PermissionType.ALL, "sharee", PermissionType.ALL, "*:/platform/administrators", PermissionType.ALL));
    Node drive = root.addNode(DRIVE.substring(1), "nt:folder");
    setPermissions(drive, Map.of("owner", PermissionType.ALL, "*:/platform/administrators", PermissionType.ALL));
    Node file = drive.addNode("shared.txt", "nt:file");
    // the permissions come before the content node, which the repository gives the
    // permissions its parent has when it is created
    setPermissions(file,
                   Map.of("owner",
                          PermissionType.ALL,
                          "sharee",
                          new String[] { PermissionType.READ },
                          "*:/platform/administrators",
                          PermissionType.ALL));
    Node content = file.addNode("jcr:content", "nt:resource");
    content.setProperty("jcr:mimeType", "text/plain");
    content.setProperty("jcr:lastModified", Calendar.getInstance());
    content.setProperty("jcr:data", new ByteArrayInputStream(CONTENT.getBytes(StandardCharsets.UTF_8)));
    systemSession.save();
    fileId = ((ExtendedNode) file).getIdentifier();
    targetId = ((ExtendedNode) target).getIdentifier();

    // a shortcut to the file and a folder that stays in the drive
    Node shortcut = drive.addNode("link", "exo:symlink");
    setPermissions(shortcut,
                   Map.of("owner",
                          PermissionType.ALL,
                          "sharee",
                          new String[] { PermissionType.READ },
                          "*:/platform/administrators",
                          PermissionType.ALL));
    shortcut.setProperty("exo:workspace", systemSession.getWorkspace().getName());
    shortcut.setProperty("exo:uuid", fileId);
    Node kept = drive.addNode("kept", "nt:folder");
    setPermissions(kept,
                   Map.of("owner",
                          PermissionType.ALL,
                          "sharee",
                          new String[] { PermissionType.READ },
                          "*:/platform/administrators",
                          PermissionType.ALL));
    // a place the sharee reads, holding a shortcut to the file and a folder with another one
    Node links = root.addNode(LINKS.substring(1), "nt:folder");
    setPermissions(links, readByTheSharee());
    Node link = links.addNode("link", "exo:symlink");
    setPermissions(link, readByTheSharee());
    link.setProperty("exo:workspace", systemSession.getWorkspace().getName());
    link.setProperty("exo:uuid", fileId);
    Node linkedFolder = links.addNode("linked-folder", "nt:folder");
    setPermissions(linkedFolder, readByTheSharee());
    Node innerLink = linkedFolder.addNode("inner-link", "exo:symlink");
    setPermissions(innerLink, readByTheSharee());
    innerLink.setProperty("exo:workspace", systemSession.getWorkspace().getName());
    innerLink.setProperty("exo:uuid", fileId);
    Node linkOfLink = links.addNode("link-of-link", "exo:symlink");
    setPermissions(linkOfLink, readByTheSharee());
    linkOfLink.setProperty("exo:workspace", systemSession.getWorkspace().getName());
    linkOfLink.setProperty("exo:uuid", ((ExtendedNode) link).getIdentifier());
    Node folderLink = links.addNode("folder-link", "exo:symlink");
    setPermissions(folderLink, readByTheSharee());
    folderLink.setProperty("exo:workspace", systemSession.getWorkspace().getName());
    folderLink.setProperty("exo:uuid", ((ExtendedNode) linkedFolder).getIdentifier());
    systemSession.save();
    shortcutId = ((ExtendedNode) shortcut).getIdentifier();
    keptId = ((ExtendedNode) kept).getIdentifier();
    linkId = ((ExtendedNode) link).getIdentifier();
    linkedFolderId = ((ExtendedNode) linkedFolder).getIdentifier();
    linkOfLinkId = ((ExtendedNode) linkOfLink).getIdentifier();
    folderLinkId = ((ExtendedNode) folderLink).getIdentifier();

    bulkStorageActionService = Mockito.mock(BulkStorageActionService.class);
    Mockito.when(bulkStorageActionService.isListed(any())).thenReturn(true);
    storage = storageWith(repositoryService, trashStorageUnderTheTrashHome(), bulkStorageActionService);
  }

  @AfterAll
  static void closeSession() throws Exception {
    if (systemSession != null) {
      removeIfExists(DRIVE, LINKS, TRASH_HOME, MOVE_DEST, TARGET);
      systemSession.logout();
    }
  }

  @BeforeEach
  void putTheFileInItsDrive() throws Exception {
    systemSession.refresh(false);
    for (String place : List.of(TRASH_HOME + "/shared.txt", MOVE_DEST + "/shared.txt")) {
      if (systemSession.itemExists(place)) {
        systemSession.move(place, FILE);
        systemSession.save();
      }
    }
    Mockito.clearInvocations(bulkStorageActionService);
  }

  @AfterEach
  void resetCurrentUser() {
    ConversationState.setCurrent(null);
  }

  /**
   * The file is read by its identifier while it lives in its drive; once in the
   * trash only a platform administrator reads it, and it is read again once it
   * is restored. Each read is its own test, so that a read left open is named.
   */
  @Test
  void canAccessAnswersATrashedFileToAdministratorsOnly() throws Exception {
    assertThat(user -> canAccess(user), true, true, true);
    moveToTrash();
    assertThat(user -> canAccess(user), false, false, true);
    restore();
    assertThat(user -> canAccess(user), true, true, true);
  }

  @Test
  void getDocumentContentAnswersATrashedFileToAdministratorsOnly() throws Exception {
    assertThat(user -> content(user), true, true, true);
    moveToTrash();
    assertThat(user -> content(user), false, false, true);
    restore();
    assertThat(user -> content(user), true, true, true);
  }

  @Test
  void getFileContentAsStreamAnswersATrashedFileToAdministratorsOnly() throws Exception {
    assertThat(user -> stream(user), true, true, true);
    moveToTrash();
    assertThat(user -> stream(user), false, false, true);
    restore();
    assertThat(user -> stream(user), true, true, true);
  }

  @Test
  void getAudioTranscriptionAnswersATrashedFileToAdministratorsOnly() throws Exception {
    assertThat(user -> audio(user), true, true, true);
    moveToTrash();
    assertThat(user -> audio(user), false, false, true);
    restore();
    assertThat(user -> audio(user), true, true, true);
  }

  @Test
  void copyDocumentAnswersATrashedFileToAdministratorsOnly() throws Exception {
    assertTrue(copied(OWNER, fileId), "the owner, the file being in its drive");
    moveToTrash();
    assertFalse(copied(SHAREE, fileId), "the user the file was shared with");
    assertFalse(copied(OWNER, fileId), "the owner of the file");
    assertTrue(copied(ADMINISTRATOR, fileId), "a platform administrator");
    restore();
    assertTrue(copied(OWNER, fileId), "the owner, once the file is restored");
  }

  @Test
  void createDocumentFromTemplateAnswersATrashedTemplateToAdministratorsOnly() throws Exception {
    assertTrue(createdFromTemplate(OWNER, fileId), "the owner, the template being in its drive");
    moveToTrash();
    assertFalse(createdFromTemplate(SHAREE, fileId), "the user the template was shared with");
    assertFalse(createdFromTemplate(OWNER, fileId), "the owner of the template");
    assertTrue(createdFromTemplate(ADMINISTRATOR, fileId), "a platform administrator");
    restore();
    assertTrue(createdFromTemplate(OWNER, fileId), "the owner, once the template is restored");
  }

  @Test
  void createDocumentFromTemplateAnswersAShortcutToATrashedTemplateToAdministratorsOnly() throws Exception {
    assertTrue(createdFromTemplate(OWNER, shortcutId), "the owner, the target being in its drive");
    moveToTrash();
    assertFalse(createdFromTemplate(SHAREE, shortcutId), "the user the shortcut was shared with");
    assertFalse(createdFromTemplate(OWNER, shortcutId), "the owner of the shortcut");
    assertTrue(createdFromTemplate(ADMINISTRATOR, shortcutId), "a platform administrator");
    restore();
    assertTrue(createdFromTemplate(OWNER, shortcutId), "the owner, once the target is restored");
  }

  @Test
  void moveDocumentAnswersATrashedFileToAdministratorsOnly() throws Exception {
    moveToTrash();
    ConversationState.setCurrent(new ConversationState(SHAREE));
    assertDoesNotThrow(() -> storage.moveDocument(0L, fileId, MOVE_DEST, SHAREE, ""),
                       "the file is answered as a missing one to the user it was shared with");
    assertTrue(systemSession.itemExists(TRASH_HOME + "/shared.txt"), "the user the file was shared with does not move it");
    ConversationState.setCurrent(new ConversationState(OWNER));
    assertDoesNotThrow(() -> storage.moveDocument(0L, fileId, MOVE_DEST, OWNER, ""),
                       "the file is answered as a missing one to its owner");
    assertTrue(systemSession.itemExists(TRASH_HOME + "/shared.txt"), "the owner of the file does not move it");

    ConversationState.setCurrent(new ConversationState(ADMINISTRATOR));
    storage.moveDocument(0L, fileId, MOVE_DEST, ADMINISTRATOR, "");
    assertTrue(systemSession.itemExists(MOVE_DEST + "/shared.txt"), "a platform administrator moves it");

    systemSession.move(MOVE_DEST + "/shared.txt", FILE);
    systemSession.save();
    ConversationState.setCurrent(new ConversationState(OWNER));
    storage.moveDocument(0L, fileId, MOVE_DEST, OWNER, "");
    assertTrue(systemSession.itemExists(MOVE_DEST + "/shared.txt"), "the owner moves it out of its drive");
  }

  @Test
  void downloadDocumentsLeavesATrashedFileToAdministratorsOnly() throws Exception {
    FileNode file = fileNode(fileId);
    FileNode kept = fileNode(keptId);
    assertEquals(List.of(fileId, keptId), downloaded(SHAREE, file, kept), "the file is in its drive");
    moveToTrash();
    assertEquals(List.of(keptId), downloaded(SHAREE, file, kept), "the user the file was shared with");
    assertEquals(List.of(keptId), downloaded(OWNER, file, kept), "the owner of the file");
    assertEquals(List.of(fileId, keptId), downloaded(ADMINISTRATOR, file, kept), "a platform administrator");
    assertNotStarted(SHAREE, file);
    restore();
    assertEquals(List.of(fileId, keptId), downloaded(OWNER, file, kept), "the owner, once the file is restored");
  }

  /** A document that does not exist is answered as one in the trash: left out, and the download is not started when none is left. */
  @Test
  void downloadDocumentsAnswersAMissingFileAsATrashedOne() throws Exception {
    FileNode missing = fileNode(UUID.randomUUID().toString());
    FileNode kept = fileNode(keptId);
    assertEquals(List.of(keptId), downloaded(SHAREE, missing, kept), "the missing one is left out");
    assertNotStarted(SHAREE, missing);
    assertNotStarted(ADMINISTRATOR, missing);
  }

  /**
   * The shortcuts of a download are followed to their targets: one whose target
   * is in the trash is left out for a user who is not an administrator, whether
   * the download is of shortcuts only or of a folder holding one.
   */
  @Test
  void theBulkDownloadLeavesOutAShortcutToATrashedFileForAnyoneButAnAdministrator() throws Exception {
    FileNode shortcut = fileNode(linkId);
    FileNode shortcutOfShortcut = fileNode(linkOfLinkId);
    assertEquals(List.of(CONTENT), archivedBy(SHAREE, shortcut), "the target is in its drive");
    assertEquals(List.of(CONTENT), archivedBy(SHAREE, shortcutOfShortcut), "a shortcut to a shortcut, the target being in its drive");
    moveToTrash();
    assertEquals(List.of(), archivedBy(SHAREE, shortcut), "the user the shortcut was shared with");
    assertEquals(List.of(), archivedBy(OWNER, shortcut), "the owner of the shortcut");
    assertEquals(List.of(), archivedBy(SHAREE, shortcutOfShortcut), "a shortcut to a shortcut to the file");
    assertEquals(List.of(CONTENT), archivedBy(ADMINISTRATOR, shortcut), "a platform administrator");
    assertEquals(List.of(CONTENT), archivedBy(ADMINISTRATOR, shortcutOfShortcut), "a platform administrator, a shortcut to a shortcut");
    restore();
    assertEquals(List.of(CONTENT), archivedBy(SHAREE, shortcut), "the target is restored");
  }

  @Test
  void theBulkDownloadLeavesOutAFolderHoldingAShortcutToATrashedFileForAnyoneButAnAdministrator() throws Exception {
    FolderNode folder = folderNode(linkedFolderId);
    FolderNode shortcutToTheFolder = folderNode(folderLinkId);
    assertEquals(List.of(CONTENT), archivedBy(SHAREE, folder), "the target is in its drive");
    assertEquals(List.of(CONTENT), archivedBy(SHAREE, shortcutToTheFolder), "a shortcut to the folder, the target being in its drive");
    moveToTrash();
    assertEquals(List.of(), archivedBy(SHAREE, folder), "the user the folder was shared with");
    assertEquals(List.of(), archivedBy(OWNER, folder), "the owner of the folder");
    assertEquals(List.of(), archivedBy(SHAREE, shortcutToTheFolder), "a shortcut to the folder");
    assertEquals(List.of(CONTENT), archivedBy(ADMINISTRATOR, folder), "a platform administrator");
    assertEquals(List.of(CONTENT), archivedBy(ADMINISTRATOR, shortcutToTheFolder), "a platform administrator, a shortcut to the folder");
    restore();
    assertEquals(List.of(CONTENT), archivedBy(SHAREE, folder), "the target is restored");
  }

  /**
   * When the storage can't tell whether the file is in the trash, it closes the
   * access of everyone but a platform administrator.
   */
  @Test
  void aFailureToTellWhetherTheFileIsInTheTrashClosesTheAccessOfEveryoneButAnAdministrator() throws Exception {
    TrashStorage failingTrashStorage = Mockito.mock(TrashStorage.class);
    Mockito.when(failingTrashStorage.isInTrash(ArgumentMatchers.any(Node.class))).thenThrow(new RepositoryException("down"));
    JCRDocumentFileStorage failingStorage = storageWith(repositoryService, failingTrashStorage);

    ConversationState.setCurrent(new ConversationState(SHAREE));
    assertFalse(failingStorage.canAccess(fileId, SHAREE));
    ConversationState.setCurrent(new ConversationState(ADMINISTRATOR));
    assertTrue(failingStorage.canAccess(fileId, ADMINISTRATOR));
  }

  private interface Read {
    boolean by(Identity user) throws Exception;
  }

  /** Whether the sharee, the owner and the administrator, in that order, read the file as expected. */
  private static void assertThat(Read read, boolean sharee, boolean owner, boolean administrator) throws Exception {
    assertEquals(sharee, read.by(SHAREE), "the user the file is shared with");
    assertEquals(owner, read.by(OWNER), "the owner of the file");
    assertEquals(administrator, read.by(ADMINISTRATOR), "a platform administrator");
  }

  private static boolean canAccess(Identity user) {
    ConversationState.setCurrent(new ConversationState(user));
    return storage.canAccess(fileId, user);
  }

  private static boolean content(Identity user) throws Exception {
    ConversationState.setCurrent(new ConversationState(user));
    FileContent content = storage.getDocumentContent(fileId, user.getUserId());
    if (content != null) {
      // the stream holds the provider of the session of the read until it is closed
      content.getContent().close();
    }
    return content != null;
  }

  private static boolean stream(Identity user) throws Exception {
    ConversationState.setCurrent(new ConversationState(user));
    try {
      return storage.getFileContentAsStream(fileId, user) != null;
    } catch (IllegalStateException e) {
      return refusedAsNotFound(e);
    }
  }

  private static boolean audio(Identity user) throws Exception {
    ConversationState.setCurrent(new ConversationState(user));
    try {
      storage.getAudioTranscription(fileId, user);
      return true;
    } catch (IllegalStateException e) {
      return refusedAsNotFound(e);
    }
  }

  /** False for the refusal of a file the user cannot read, any other failure being a failed assertion. */
  private static boolean refusedAsNotFound(IllegalStateException e) {
    if (e.getCause() instanceof ObjectNotFoundException) {
      return false;
    }
    throw new AssertionError("the refusal of a file the user cannot read is caused by an ObjectNotFoundException, got " + e, e);
  }

  /** False when the storage answers the source as a missing one, true when it goes on to copy it. */
  private static boolean copied(Identity user, String id) throws Exception {
    ConversationState.setCurrent(new ConversationState(user));
    try {
      storage.copyDocument(id, targetId, user);
    } catch (ObjectNotFoundException e) {
      return false;
    } catch (RuntimeException e) {
      // the node types and the services that describe a document are not all wired here: the source was found and the copy went on
    }
    return true;
  }

  /** False when the storage answers the template as a missing one, true when it goes on to create the document. */
  private static boolean createdFromTemplate(Identity user, String templateId) throws Exception {
    ConversationState.setCurrent(new ConversationState(user));
    try {
      storage.createDocumentFromTemplateDocument(0L, templateId, targetId, "from-template.txt", user);
    } catch (ObjectNotFoundException e) {
      return false;
    } catch (RuntimeException e) {
      // the node types and the services that describe a document are not all wired here: the template was found and the creation went on
    }
    return true;
  }

  private static FileNode fileNode(String id) {
    FileNode node = new FileNode();
    node.setId(id);
    return node;
  }

  private static FolderNode folderNode(String id) {
    FolderNode node = new FolderNode();
    node.setId(id);
    return node;
  }

  /** The identifiers the storage hands to the bulk download it starts. */
  private static List<String> downloaded(Identity user, AbstractNode... items) throws Exception {
    return startedDownload(user, items).items().stream().map(AbstractNode::getId).toList();
  }

  /** Nothing is left to download: the storage answers a missing document and starts no action. */
  private static void assertNotStarted(Identity user, AbstractNode... items) {
    assertThrows(ObjectNotFoundException.class,
                 () -> startedDownload(user, items),
                 "nothing is left to download: the download is answered as one of a missing document");
    Mockito.verifyNoInteractions(bulkStorageActionService);
  }

  /** What the storage hands to the bulk action service when it starts a download. */
  private record StartedDownload(RepositoryService service,
                                 List<AbstractNode> items,
                                 ActionData action,
                                 Map<String, Object> params) {
  }

  private static StartedDownload startedDownload(Identity user, AbstractNode... items) throws Exception {
    ConversationState.setCurrent(new ConversationState(user));
    Mockito.clearInvocations(bulkStorageActionService);
    storage.downloadDocuments(1, List.of(items), user, 1L);
    ArgumentCaptor<RepositoryService> service = ArgumentCaptor.forClass(RepositoryService.class);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<AbstractNode>> started = ArgumentCaptor.forClass(List.class);
    ArgumentCaptor<ActionData> action = ArgumentCaptor.forClass(ActionData.class);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
    Mockito.verify(bulkStorageActionService)
           .executeBulkAction(service.capture(),
                              any(),
                              any(),
                              any(),
                              any(),
                              started.capture(),
                              action.capture(),
                              any(),
                              params.capture(),
                              anyLong());
    return new StartedDownload(service.getValue(), started.getValue(), action.getValue(), params.getValue());
  }

  /**
   * The contents of the files in the archive the download of the items builds:
   * the thread the storage starts is run here, with the session and the
   * parameters the storage gave it, which the bulk action service would run
   * on its own.
   */
  private static List<String> archivedBy(Identity user, AbstractNode... items) throws Exception {
    StartedDownload download = startedDownload(user, items);
    ActionData action = download.action();
    action.setStatus(ActionStatus.STARTED.name());
    String zipPath = null;
    // the session the action's thread opens when it runs, the one of the action's identity
    Session session = JCRDocumentsUtil.openUserSession(download.service(), action.getIdentity());
    try {
      new ActionThread(storage,
                       null,
                       bulkStorageActionService,
                       Mockito.mock(ListenerService.class),
                       null,
                       action,
                       null,
                       download.params(),
                       session,
                       download.items(),
                       1L).processAction();
      assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), action.getStatus(), "the archive is built");
      zipPath = action.getDownloadZipPath();
      assertNotNull(zipPath, "the archive is handed over");
      List<String> contents = new ArrayList<>();
      try (ZipFile zip = new ZipFile(zipPath)) {
        for (ZipEntry entry : Collections.list(zip.entries())) {
          if (!entry.isDirectory()) {
            contents.add(new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8));
          }
        }
      }
      return contents;
    } finally {
      session.logout();
      if (zipPath != null) {
        Files.deleteIfExists(Path.of(zipPath));
      }
    }
  }

  private static Map<String, String[]> readByTheSharee() {
    return Map.of("owner",
                  PermissionType.ALL,
                  "sharee",
                  new String[] { PermissionType.READ },
                  "*:/platform/administrators",
                  PermissionType.ALL);
  }

  private static void moveToTrash() throws Exception {
    systemSession.move(FILE, TRASH_HOME + "/shared.txt");
    systemSession.save();
  }

  private static void restore() throws Exception {
    systemSession.move(TRASH_HOME + "/shared.txt", FILE);
    systemSession.save();
  }

  /**
   * Stands in for {@code TrashStorageImpl}, whose {@code isInTrash} is a prefix
   * test on the trash home.
   */
  private static TrashStorage trashStorageUnderTheTrashHome() throws RepositoryException {
    TrashStorage trashStorage = Mockito.mock(TrashStorage.class);
    Mockito.when(trashStorage.isInTrash(ArgumentMatchers.any(Node.class)))
           .thenAnswer(invocation -> ((Node) invocation.getArgument(0)).getPath().startsWith(TRASH_HOME + "/"));
    return trashStorage;
  }

  private static JCRDocumentFileStorage storageWith(RepositoryService service, TrashStorage trashStorage) {
    return storageWith(service, trashStorage, null);
  }

  private static JCRDocumentFileStorage storageWith(RepositoryService service,
                                                    TrashStorage trashStorage,
                                                    BulkStorageActionService bulkStorageActionService) {
    IdentityRegistry identityRegistry = Mockito.mock(IdentityRegistry.class);
    for (Identity identity : List.of(OWNER, SHAREE, ADMINISTRATOR)) {
      Mockito.when(identityRegistry.getIdentity(identity.getUserId())).thenReturn(identity);
    }
    return new JCRDocumentFileStorage(null,
                                      service,
                                      null,
                                      null,
                                      null,
                                      Mockito.mock(ListenerService.class),
                                      null,
                                      identityRegistry,
                                      null,
                                      bulkStorageActionService,
                                      null,
                                      trashStorage) {
      // no space keeps these documents inside: every read, move and download is decided here on the trash only
      private final DocumentSpaceGuard guard = Mockito.mock(DocumentSpaceGuard.class);

      @Override
      protected DocumentSpaceGuard getDocumentSpaceGuard() {
        return guard;
      }

      @Override
      protected String getSpacesRoot() {
        // the storage is built without its hierarchy creator: no space's drive lies here
        return "/Groups/spaces";
      }
    };
  }

  private static String nodeTypes(String definitions) {
    return "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" "
        + "xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">" + definitions + "</nodeTypes>";
  }

  private static String property(String name, String type, boolean mandatory) {
    return "<propertyDefinition name=\"" + name + "\" requiredType=\"" + type + "\" autoCreated=\"false\" mandatory=\""
        + mandatory + "\" onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/>"
        + "</propertyDefinition>";
  }

  private static void setPermissions(Node node, Map<String, String[]> permissions) throws Exception {
    node.addMixin("exo:privilegeable");
    ((ExtendedNode) node).setPermissions(permissions);
  }

  private static void removeIfExists(String... paths) throws Exception {
    for (String path : paths) {
      if (systemSession.itemExists(path)) {
        systemSession.getItem(path).remove();
      }
    }
    systemSession.save();
  }
}
