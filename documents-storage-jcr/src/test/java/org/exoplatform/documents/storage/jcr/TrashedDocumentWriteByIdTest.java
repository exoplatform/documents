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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import javax.jcr.AccessDeniedException;
import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.version.Version;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.documents.constant.TranscriptionStatus;
import org.exoplatform.documents.constant.UploadConflictAction;
import org.exoplatform.documents.model.NodePermission;
import org.exoplatform.documents.model.TranscriptionSpeakerSuggestion;
import org.exoplatform.documents.model.TranscriptionState;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;

/**
 * A write aimed at a node in the trash by its identifier is refused as a write
 * aimed at a missing node to a user who is not a platform administrator, until
 * the node is restored (EXO-93306), against a real JCR repository, which
 * applies the permissions of the nodes: the owner of the node holds every right
 * on it wherever it lives, so that only the lookup keeps the write out of the
 * trash.
 * <p>
 * Each test runs one operation as the owner while the node is in its drive
 * (not refused), as the owner while it is in the trash (refused), as an
 * administrator while it is in the trash (not refused) and as the owner once it
 * is restored (not refused). A write that is not refused goes on to the
 * collaborators these tests do not wire and fails there, or succeeds: the
 * refusal is what is asserted.
 */
class TrashedDocumentWriteByIdTest {

  private static final String           DRIVE            = "/trashed-write-drive";

  private static final String           TRASH_HOME       = "/trashed-write-trash";

  private static final Identity         OWNER            = new Identity("owner");

  private static final Identity         ADMINISTRATOR    = new Identity("root",
                                                                        List.of(new MembershipEntry("/platform/administrators",
                                                                                                    "member")));

  /** A user who holds no right on the nodes of the drive. */
  private static final Identity         STRANGER         = new Identity("stranger");

  private static final String           SYMLINK_NODE_TYPE = nodeTypes("<nodeType name=\"exo:symlink\" isMixin=\"false\" "
      + "hasOrderableChildNodes=\"false\" primaryItemName=\"\"><supertypes><supertype>nt:hierarchyNode</supertype></supertypes>"
      + "<propertyDefinitions>" + property("exo:workspace", "String", false) + property("exo:uuid", "String", true)
      + "</propertyDefinitions></nodeType>");

  private static final String           MODIFY_NODE_TYPE = nodeTypes("<nodeType name=\"exo:modify\" isMixin=\"true\" "
      + "hasOrderableChildNodes=\"false\" primaryItemName=\"\"><supertypes/><propertyDefinitions>"
      + property("exo:dateModified", "Date", false) + property("exo:lastModifiedDate", "Date", false)
      + property("exo:lastModifier", "String", false) + "</propertyDefinitions></nodeType>");

  /** A refusal as a missing node: not found, wherever the operation wraps it. */
  private static final Predicate<Throwable> NOT_FOUND = TrashedDocumentWriteByIdTest::isNotFound;

  private static Session                systemSession;

  private static JCRDocumentFileStorage storage;

  /** A live file the writes take as the source of a copy, or as the template of a document. */
  private static String                 liveFileId;

  /** A live folder the writes take as the destination of a shortcut. */
  private static String                 liveFolderPath;

  private interface Write {
    void by(Identity user, String id) throws Exception;
  }

  /** A call that carries no user: the platform's own work, in a system session. */
  private interface SystemWrite {
    void by(String id) throws Exception;
  }

  @BeforeAll
  static void setUpRepository() throws Exception {
    RepositoryService repositoryService = JcrAclTestContainer.start().getComponentInstanceOfType(RepositoryService.class);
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
    setPermissions(root.addNode(DRIVE.substring(1), "nt:folder"), ownerAndAdministrators());
    // only the administrators read the trash: a node moved under it keeps its own list
    setPermissions(root.addNode(TRASH_HOME.substring(1), "nt:folder"), Map.of("*:/platform/administrators", PermissionType.ALL));
    systemSession.save();
    liveFileId = addFile("live-file.txt", false);
    liveFolderPath = DRIVE + "/" + addFolderNamed("live-folder");

    IdentityRegistry identityRegistry = Mockito.mock(IdentityRegistry.class);
    for (Identity identity : List.of(OWNER, ADMINISTRATOR)) {
      Mockito.when(identityRegistry.getIdentity(identity.getUserId())).thenReturn(identity);
    }
    UploadService uploadService = Mockito.mock(UploadService.class);
    Mockito.when(uploadService.getUploadResource(anyString())).thenReturn(Mockito.mock(UploadResource.class));
    TrashStorage trashStorage = Mockito.mock(TrashStorage.class);
    Mockito.when(trashStorage.isInTrash(ArgumentMatchers.any(Node.class)))
           .thenAnswer(invocation -> ((Node) invocation.getArgument(0)).getPath().startsWith(TRASH_HOME + "/"));
    storage = new JCRDocumentFileStorage(null,
                                         repositoryService,
                                         null,
                                         null,
                                         null,
                                         Mockito.mock(ListenerService.class),
                                         uploadService,
                                         identityRegistry,
                                         null,
                                         null,
                                         null,
                                         trashStorage);
  }

  @AfterAll
  static void closeSession() throws Exception {
    if (systemSession != null) {
      systemSession.refresh(false);
      for (String path : List.of(DRIVE, TRASH_HOME)) {
        if (systemSession.itemExists(path)) {
          systemSession.getItem(path).remove();
        }
      }
      systemSession.save();
      systemSession.logout();
    }
  }

  /**
   * Puts back the kernel context the test found, where no container is current
   * and the one the repository runs in is the top one: the code under test reads
   * services through the current container and sets another one, a portal
   * container for one of the operations, from which the tests that run after
   * this one then fail to read their services.
   */
  @AfterEach
  void resetContext() {
    ConversationState.setCurrent(null);
    ExoContainerContext.setCurrentContainer(null);
  }

  @Test
  void createFolderRefusesATrashedParentFolder() throws Exception {
    assertRefusedInTheTrash(addFolder(), (user, id) -> storage.createFolder(0L, id, null, "new-folder", user));
  }

  @Test
  void createFolderPathRefusesATrashedParentFolder() throws Exception {
    assertRefusedInTheTrash(addFolder(), (user, id) -> storage.createFolderPath(id, List.of("first", "second"), user));
  }

  @Test
  void createDocumentFromTemplateRefusesATrashedFolder() throws Exception {
    assertRefusedInTheTrash(addFolder(), (user, id) -> storage.createDocumentFromTemplate(0L, id, null, "document", "txt", user));
  }

  @Test
  void createDocumentFromTemplateDocumentRefusesATrashedDestinationFolder() throws Exception {
    assertRefusedInTheTrash(addFolder(),
                            (user, id) -> storage.createDocumentFromTemplateDocument(0L, liveFileId, id, "document.txt", user));
  }

  @Test
  void createDocumentFromTemplateDocumentRefusesAShortcutToATrashedDestinationFolder() throws Exception {
    String folderId = addFolder();
    String shortcutId = addShortcut(folderId);
    assertRefusedInTheTrash(shortcutId,
                            folderId,
                            (user, id) -> storage.createDocumentFromTemplateDocument(0L, liveFileId, id, "document.txt", user),
                            NOT_FOUND);
  }

  @Test
  void checkUploadConflictRefusesATrashedFolder() throws Exception {
    assertRefusedInTheTrash(addFolder(),
                            (user, id) -> storage.checkUploadConflict(id, "upload.txt", UploadConflictAction.NEW_VERSION, user));
  }

  @Test
  void checkUploadConflictRefusesAShortcutToATrashedFolder() throws Exception {
    String folderId = addFolder();
    String shortcutId = addShortcut(folderId);
    assertRefusedInTheTrash(shortcutId,
                            folderId,
                            (user, id) -> storage.checkUploadConflict(id, "upload.txt", UploadConflictAction.NEW_VERSION, user),
                            NOT_FOUND);
  }

  @Test
  void saveUploadedDocumentRefusesATrashedFolder() throws Exception {
    assertRefusedInTheTrash(addFolder(),
                            (user, id) -> storage.saveUploadedDocument(id, "upload", "upload.txt", UploadConflictAction.KEEP_BOTH, user));
  }

  @Test
  void renameDocumentRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrash(addFile(), (user, id) -> storage.renameDocument(0L, id, "renamed.txt", user));
  }

  @Test
  void setDocumentVisibilityRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrash(addFolder(), (user, id) -> storage.setDocumentVisibility(0L, id, true, user));
  }

  @Test
  void duplicateDocumentRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrash(addFile(), (user, id) -> storage.duplicateDocument(0L, id, "copy", user));
  }

  @Test
  void copyDocumentRefusesATrashedDestinationFolder() throws Exception {
    assertRefusedInTheTrash(addFolder(), (user, id) -> storage.copyDocument(liveFileId, id, user));
  }

  @Test
  void updatePermissionsRefusesATrashedNode() throws Exception {
    NodePermission permission = new NodePermission();
    permission.setPermissions(List.of());
    assertRefusedInTheTrash(addFile(), (user, id) -> storage.updatePermissions(id, permission, user));
  }

  @Test
  void shareDocumentRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrash(addFile(), (user, id) -> storage.shareDocument(id, 1L, user, false));
  }

  @Test
  void updateAudioTranscriptionRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrash(addFile(),
                            (user, id) -> storage.updateAudioTranscription(id, "transcription", user),
                            IllegalAccessException.class::isInstance);
  }

  @Test
  void setTranscriptionSpeakerRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrash(addFile(), (user, id) -> storage.setTranscriptionSpeaker(id, "speaker_1", "1", user));
  }

  @Test
  void removeTranscriptionSpeakerSuggestionRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrash(addFile(), (user, id) -> storage.removeTranscriptionSpeakerSuggestion(id, "speaker_1", user));
  }

  @Test
  void applyTranscriptionSpeakerSuggestionRefusesATrashedNode() throws Exception {
    TranscriptionSpeakerSuggestion suggestion = new TranscriptionSpeakerSuggestion("speaker_1", 1L, true, false, List.of());
    assertRefusedInTheTrash(addFile(), (user, id) -> storage.applyTranscriptionSpeakerSuggestion(id, suggestion, 0L, user));
  }

  @SuppressWarnings("deprecation")
  @Test
  void getNewNameWithoutUserRefusesATrashedFolder() throws Exception {
    assertRefusedInTheTrashAsTheSystem(addFolder(), id -> storage.getNewName(0L, id, null, "title"));
  }

  @Test
  void getNewNameRefusesATrashedFolder() throws Exception {
    assertRefusedInTheTrash(addFolder(), (user, id) -> storage.getNewName(0L, id, null, "title", user));
  }

  /** The administrator is given the name proposed for the folder in the trash, the owner is not. */
  @Test
  void getNewNameProposesAFreeTitleInATrashedFolderToAdministratorsOnly() throws Exception {
    String id = addFolder();
    ((ExtendedSession) systemSession).getNodeByIdentifier(id).addNode("title", "nt:folder");
    systemSession.save();
    assertEquals("title (1)", newNameIn(OWNER, id), "the owner, the folder being in its drive");
    trash(id);
    assertEquals("title (1)", newNameIn(ADMINISTRATOR, id), "a platform administrator");
    assertTrue(refused((user, folderId) -> newNameIn(user, folderId), NOT_FOUND, OWNER, id), "the owner of the folder in the trash");
    restore(id);
    assertEquals("title (1)", newNameIn(OWNER, id), "the owner, once the folder is restored");
  }

  /** The folder is read with the user's permissions: a folder the user can't read is a missing one. */
  @Test
  void getNewNameAnswersAFolderTheUserCannotReadAsMissing() throws Exception {
    String id = addFolder();
    assertFalse(refused((user, folderId) -> newNameIn(user, folderId), NOT_FOUND, OWNER, id), "the owner");
    assertTrue(refused((user, folderId) -> newNameIn(user, folderId), NOT_FOUND, STRANGER, id),
               "a user who can't read the folder");
  }

  private static String newNameIn(Identity user, String folderId) throws Exception {
    ConversationState.setCurrent(new ConversationState(user));
    return storage.getNewName(0L, folderId, null, "title", user);
  }

  @Test
  void updateAudioTranscriptionWithoutUserRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.updateAudioTranscription(id, "transcription"));
  }

  @Test
  void getAudioTranscriptionWithoutUserRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.getAudioTranscription(id));
  }

  @Test
  void getDocumentAudienceRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.getDocumentAudience(id));
  }

  @Test
  void getTranscriptionStateWithoutUserRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.getTranscriptionState(id));
  }

  @Test
  void updateTranscriptionStateRefusesATrashedNode() throws Exception {
    TranscriptionState state = new TranscriptionState(TranscriptionStatus.QUEUED, null, null, null, null, null, false, false, true);
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.updateTranscriptionState(id, state));
  }

  @Test
  void markTranscriptionQueuedRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.markTranscriptionQueued(id));
  }

  @Test
  void clearTranscriptionStateRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.clearTranscriptionState(id));
  }

  @Test
  void completeTranscriptionRefusesATrashedNode() throws Exception {
    TranscriptionState state = new TranscriptionState(TranscriptionStatus.DONE, null, null, null, null, null, false, false, true);
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.completeTranscription(id, "transcription", "[]", state));
  }

  @Test
  void getTranscriptionSegmentsWithoutUserRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.getTranscriptionSegments(id));
  }

  @Test
  void saveTranscriptionChaptersRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.saveTranscriptionChapters(id, "[]", 0L));
  }

  @Test
  void saveTranscriptionSpeakerSuggestionsRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrashAsTheSystem(addFile(), id -> storage.saveTranscriptionSpeakerSuggestions(id, List.of(), 0L));
  }

  @Test
  void updateDocumentDescriptionRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrash(addFile(),
                            (user, id) -> storage.updateDocumentDescription(0L, id, "description", user),
                            AccessDeniedException.class::isInstance);
  }

  @Test
  void createShortcutRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrash(addFile(),
                            (user, id) -> storage.createShortcut(id, liveFolderPath, user.getUserId(), ""));
  }

  @Test
  void createShortcutRefusesAShortcutToATrashedNode() throws Exception {
    String fileId = addFile();
    String shortcutId = addShortcut(fileId);
    assertRefusedInTheTrash(shortcutId,
                            fileId,
                            (user, id) -> storage.createShortcut(id, liveFolderPath, user.getUserId(), ""),
                            NOT_FOUND);
  }

  @Test
  void updateVersionSummaryRefusesATrashedNode() throws Exception {
    String fileId = addVersionedFile();
    String versionId = versionOf(fileId);
    assertRefusedInTheTrash(fileId,
                            (user, id) -> storage.updateVersionSummary(id, versionId, "summary", user.getUserId()));
  }

  /** The file the version belongs to is judged too, whatever file the call names. */
  @Test
  void updateVersionSummaryRefusesTheVersionOfATrashedNodeNamedUnderALiveOne() throws Exception {
    String trashedId = addVersionedFile();
    String versionId = versionOf(trashedId);
    String liveId = addVersionedFile();
    assertRefusedInTheTrash(liveId,
                            trashedId,
                            (user, id) -> storage.updateVersionSummary(id, versionId, "summary", user.getUserId()),
                            NOT_FOUND);
  }

  /** The file the call names is judged too, whatever file the version belongs to. */
  @Test
  void updateVersionSummaryRefusesATrashedNodeNamedWithTheVersionOfALiveOne() throws Exception {
    String trashedId = addVersionedFile();
    String versionId = versionOf(addVersionedFile());
    assertRefusedInTheTrash(trashedId,
                            (user, id) -> storage.updateVersionSummary(id, versionId, "summary", user.getUserId()));
  }

  @Test
  void restoreVersionRefusesAVersionOfATrashedNode() throws Exception {
    String fileId = addVersionedFile();
    String versionId = versionOf(fileId);
    assertRefusedInTheTrash(fileId, (user, id) -> storage.restoreVersion(versionId, user.getUserId()));
  }

  @Test
  void createNewVersionRefusesATrashedNode() throws Exception {
    assertRefusedInTheTrash(addVersionedFile(),
                            (user, id) -> storage.createNewVersion(id,
                                                                   user.getUserId(),
                                                                   new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8))));
  }

  @Test
  void hasEditPermissionsAnswersATrashedNodeToAdministratorsOnly() throws Exception {
    String id = addFile();
    assertTrue(hasEditPermissions(OWNER, id), "the owner, the node being in its drive");
    trash(id);
    assertFalse(hasEditPermissions(OWNER, id), "the owner of the node in the trash");
    assertTrue(hasEditPermissions(ADMINISTRATOR, id), "a platform administrator");
    restore(id);
    assertTrue(hasEditPermissions(OWNER, id), "the owner, once the node is restored");
  }

  private static boolean hasEditPermissions(Identity user, String id) {
    ConversationState.setCurrent(new ConversationState(user));
    return storage.hasEditPermissions(id, user);
  }

  private static void assertRefusedInTheTrash(String id, Write write) throws Exception {
    assertRefusedInTheTrash(id, id, write, NOT_FOUND);
  }

  private static void assertRefusedInTheTrash(String id, Write write, Predicate<Throwable> refusal) throws Exception {
    assertRefusedInTheTrash(id, id, write, refusal);
  }

  /**
   * @param calledId the identifier the write is given
   * @param trashedId the node that goes to the trash and comes back: the one
   *          the write is given, or the target of the shortcut it is given
   */
  private static void assertRefusedInTheTrash(String calledId,
                                              String trashedId,
                                              Write write,
                                              Predicate<Throwable> refusal) throws Exception {
    assertFalse(refused(write, refusal, OWNER, calledId), "the owner, the node being in its drive");
    trash(trashedId);
    assertTrue(refused(write, refusal, OWNER, calledId), "the owner of the node in the trash");
    assertFalse(refused(write, refusal, ADMINISTRATOR, calledId), "a platform administrator");
    restore(trashedId);
    assertFalse(refused(write, refusal, OWNER, calledId), "the owner, once the node is restored");
  }

  /**
   * A call that carries no user is refused for a node in the trash: no such call
   * is a platform administrator. The node is judged in its drive, in the trash and
   * once restored.
   */
  private static void assertRefusedInTheTrashAsTheSystem(String id, SystemWrite write) throws Exception {
    assertFalse(refusedAsTheSystem(write, id), "the node being in its drive");
    trash(id);
    assertTrue(refusedAsTheSystem(write, id), "the node in the trash");
    restore(id);
    assertFalse(refusedAsTheSystem(write, id), "the node, once it is restored");
  }

  private static boolean refusedAsTheSystem(SystemWrite write, String id) {
    ConversationState.setCurrent(null);
    try {
      write.by(id);
      return false;
    } catch (Throwable e) { // NOSONAR the refusal is the answer
      return NOT_FOUND.test(e);
    }
  }

  private static boolean refused(Write write, Predicate<Throwable> refusal, Identity user, String id) {
    ConversationState.setCurrent(new ConversationState(user));
    try {
      write.by(user, id);
      return false;
    } catch (Throwable e) { // NOSONAR the refusal is the answer
      return refusal.test(e);
    }
  }

  private static boolean isNotFound(Throwable error) {
    for (Throwable cause = error; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
      if (cause instanceof ObjectNotFoundException || cause instanceof ItemNotFoundException) {
        return true;
      }
    }
    return false;
  }

  private static String addFile() throws Exception {
    return addFile(UUID.randomUUID() + ".txt", false);
  }

  private static String addVersionedFile() throws Exception {
    return addFile(UUID.randomUUID() + ".txt", true);
  }

  private static String addFolder() throws Exception {
    String name = addFolderNamed(UUID.randomUUID().toString());
    return identifierOf(DRIVE + "/" + name);
  }

  /** @return the name of the folder added to the drive */
  private static String addFolderNamed(String name) throws Exception {
    Node folder = nodeAt(DRIVE).addNode(name, "nt:folder");
    setPermissions(folder, ownerAndAdministrators());
    systemSession.save();
    return name;
  }

  private static String addFile(String name, boolean versionable) throws Exception {
    Node file = nodeAt(DRIVE).addNode(name, "nt:file");
    // the permissions come before the content node, which the repository gives the
    // permissions its parent has when it is created
    setPermissions(file, ownerAndAdministrators());
    Node content = file.addNode("jcr:content", "nt:resource");
    content.setProperty("jcr:mimeType", "text/plain");
    content.setProperty("jcr:lastModified", Calendar.getInstance());
    content.setProperty("jcr:data", new ByteArrayInputStream(name.getBytes(StandardCharsets.UTF_8)));
    if (versionable) {
      file.addMixin("mix:versionable");
    }
    systemSession.save();
    return ((ExtendedNode) file).getIdentifier();
  }

  /** A shortcut in the drive to the node, which stays there when the node goes to the trash. */
  private static String addShortcut(String targetId) throws Exception {
    Node shortcut = nodeAt(DRIVE).addNode("link-" + UUID.randomUUID(), "exo:symlink");
    setPermissions(shortcut, ownerAndAdministrators());
    shortcut.setProperty("exo:workspace", systemSession.getWorkspace().getName());
    shortcut.setProperty("exo:uuid", targetId);
    systemSession.save();
    return ((ExtendedNode) shortcut).getIdentifier();
  }

  /** Checks the file in, which gives it a version, and checks it out again. */
  private static String versionOf(String fileId) throws Exception {
    systemSession.refresh(false);
    Node file = ((ExtendedSession) systemSession).getNodeByIdentifier(fileId);
    Version version = file.checkin();
    file.checkout();
    systemSession.save();
    return version.getUUID();
  }

  private static String identifierOf(String path) throws Exception {
    return ((ExtendedNode) nodeAt(path)).getIdentifier();
  }

  private static Node nodeAt(String path) throws RepositoryException {
    return (Node) systemSession.getItem(path);
  }

  private static void trash(String id) throws Exception {
    systemSession.refresh(false);
    Node node = ((ExtendedSession) systemSession).getNodeByIdentifier(id);
    systemSession.move(node.getPath(), TRASH_HOME + "/" + id);
    systemSession.save();
  }

  private static void restore(String id) throws Exception {
    systemSession.refresh(false);
    // by identifier, as trash does: a write a platform administrator is let through may have renamed the node
    Node node = ((ExtendedSession) systemSession).getNodeByIdentifier(id);
    systemSession.move(node.getPath(), DRIVE + "/" + id);
    systemSession.save();
  }

  private static Map<String, String[]> ownerAndAdministrators() {
    return Map.of("owner", PermissionType.ALL, "*:/platform/administrators", PermissionType.ALL);
  }

  private static void setPermissions(Node node, Map<String, String[]> permissions) throws RepositoryException {
    node.addMixin("exo:privilegeable");
    ((ExtendedNode) node).setPermissions(permissions);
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
}
