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
package org.exoplatform.documents.storage.jcr.listener;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.observation.EventListener;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.JcrAclRepository;
import org.exoplatform.documents.storage.jcr.TrashStorageImpl;
import org.exoplatform.documents.storage.jcr.arrival.DocumentArrivalHandler;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.cms.BasePath;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.link.LinkManager;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessControlEntry;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.UserSessions;
import org.exoplatform.services.jcr.observation.ExtendedEvent;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Authenticator;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * {@link DocumentMoveListener} registered on a real JCR workspace, with ecms's
 * real {@link DocumentArrival} and {@link DocumentSpaceGuard} over it: the
 * repository delivers the NODE_MOVED events, runs the listener inside the
 * mover's save, after its commit, and applies the lists the arrival writes.
 * A mocked unit test shows which calls are made, not what the engine
 * delivers or keeps.
 * <p>
 * Same harness as {@code JCRDocumentFileStorageShortcutRepositoryTest} (the
 * kernel's and the JCR's own configurations, {@code jcr-acl}). The repository
 * has no query index: every selection below a node runs its walk instead, and
 * the restore-path statement fails, logged, as the listener catches it; the
 * statements are pinned by their own tests. The space, its members and the
 * trash home's lookup are mocked.
 */
class DocumentMoveRepositoryTest {

  private static final String           WORKSPACE         = "collaboration";

  private static final String           TRASH_HOME        = "/Trash";

  /** The creator of the moved documents, a member of the space */
  private static final Identity         JOHN              = new Identity("john",
                                                                         List.of(new MembershipEntry("/spaces/team", "member")));

  /** Another user, who keeps a document of his own in a folder of john's */
  private static final Identity         PAUL              = new Identity("paul");

  /** Another space, whose members read paul's document */
  private static final String           OTHER_SPACE       = "*:/spaces/other";

  private static final String[]         EVERY_RIGHT       = PermissionType.ALL;

  private static RepositoryService      repositoryService;

  private static ManageableRepository   repository;

  /** Whether this class created the shared trash home, which it then removes */
  private static boolean                trashHomeCreated;

  private String                        root;

  private String                        driveRoot;

  private Space                         space;

  private ArrivalFailureRecorder        recorder;

  private TrashStorageImpl              trashStorage;

  private DocumentMoveListener          listener;

  private SessionProvider               sharedSystemProvider;

  /** The moves the listener handed to the arrival, source and destination */
  private final List<List<String>>      moves             = new ArrayList<>();

  /** The movers the listener handed to the arrival, one per move */
  private final List<Identity>          movers            = new ArrayList<>();

  @BeforeAll
  static void setUpRepository() throws Exception {
    repository = JcrAclRepository.start();
    repositoryService = JcrAclRepository.repositoryService();
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      trashHomeCreated = !session.itemExists(TRASH_HOME);
      if (trashHomeCreated) {
        session.getRootNode().addNode(TRASH_HOME.substring(1), "nt:folder");
        session.save();
      }
    } finally {
      session.logout();
    }
  }

  /**
   * Leaves the shared trash home as this class found it: every class of the JVM
   * shares the repository.
   */
  @AfterAll
  static void tearDownRepository() throws Exception {
    if (!trashHomeCreated) {
      return;
    }
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      if (session.itemExists(TRASH_HOME)) {
        session.getItem(TRASH_HOME).remove();
        session.save();
      }
    } finally {
      session.logout();
    }
  }

  /**
   * A tree of its own per test under the workspace root, standing for /Users
   * and /Groups: the guard reads the spaces' root from the hierarchy, here
   * under it. The listener is registered on the real workspace and removed
   * after the test.
   */
  @BeforeEach
  void setUp() throws Exception {
    root = "/t" + UUID.randomUUID().toString().replace("-", "");
    driveRoot = root + "/Groups/spaces/team";
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node rootNode = session.getRootNode().addNode(root.substring(1), "nt:unstructured");
      Node john = rootNode.addNode("Users", "nt:folder").addNode("john", "nt:folder");
      ExtendedNode privateFolder = (ExtendedNode) john.addNode("Private", "nt:folder");
      privateFolder.addMixin("exo:privilegeable");
      privateFolder.setPermissions(Map.of("john", EVERY_RIGHT, "*:/platform/administrators", EVERY_RIGHT));
      Node drive = rootNode.addNode("Groups", "nt:folder").addNode("spaces", "nt:folder").addNode("team", "nt:folder");
      ExtendedNode documents = (ExtendedNode) drive.addNode("Documents", "nt:folder");
      documents.addMixin("exo:privilegeable");
      documents.setPermissions(Map.of("*:/spaces/team", EVERY_RIGHT, "*:/platform/administrators", EVERY_RIGHT));
      session.save();
    } finally {
      session.logout();
    }
    space = new Space();
    space.setId("1");
    space.setGroupId("/spaces/team");
    SpaceService spaceService = mock(SpaceService.class);
    when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(space);
    when(spaceService.isMember("1", "john")).thenReturn(true);
    NodeHierarchyCreator nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
    when(nodeHierarchyCreator.getJcrPath(BasePath.CMS_GROUPS_PATH)).thenReturn(root + "/Groups");
    TrashService trashService = mock(TrashService.class);
    when(trashService.isInTrash(any())).thenAnswer(invocation -> ((Node) invocation.getArgument(0)).getPath()
                                                                                                    .startsWith(TRASH_HOME + "/"));
    DocumentSpaceGuard guard = new DocumentSpaceGuard(spaceService,
                                                      null,
                                                      nodeHierarchyCreator,
                                                      mock(LinkManager.class),
                                                      trashService,
                                                      repositoryService);
    recorder = mock(ArrivalFailureRecorder.class);
    Authenticator authenticator = mock(Authenticator.class);
    when(authenticator.createIdentity("john")).thenReturn(JOHN);
    DocumentArrival arrival = new DocumentArrival(guard, recorder, repositoryService, spaceService, authenticator);
    sharedSystemProvider = SessionProvider.createSystemProvider();
    SessionProviderService sessionProviderService = mock(SessionProviderService.class);
    when(sessionProviderService.getSystemSessionProvider(any())).thenReturn(sharedSystemProvider);
    trashStorage = new TrashStorageImpl(repositoryService,
                                        sessionProviderService,
                                        mock(ListenerService.class),
                                        nodeHierarchyCreator,
                                        mock(IdentityManager.class),
                                        spaceService,
                                        trashService,
                                        trashParams());
    DocumentArrivalHandler handler = new DocumentArrivalHandler(trashStorage, repositoryService) {
      @Override
      public void handleMove(String workspace, String sourcePath, String destinationPath, Identity mover, boolean ownDrive) {
        moves.add(List.of(sourcePath, destinationPath));
        movers.add(mover);
        super.handleMove(workspace, sourcePath, destinationPath, mover, ownDrive);
      }

      @Override
      protected DocumentArrival getDocumentArrival() {
        return arrival;
      }

      @Override
      protected DocumentSpaceGuard getDocumentSpaceGuard() {
        return guard;
      }

      @Override
      protected ArrivalFailureRecorder getArrivalFailureRecorder() {
        return recorder;
      }
    };
    UserACL userACL = mock(UserACL.class);
    when(userACL.getUserIdentity("john")).thenReturn(JOHN);
    listener = new DocumentMoveListener(trashStorage, handler, repositoryService, userACL);
    listener.init();
    ConversationState.setCurrent(null);
  }

  @AfterEach
  void tearDown() throws Exception {
    ConversationState.setCurrent(null);
    sharedSystemProvider.close();
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      session.getWorkspace().getObservationManager().removeEventListener(listener);
      session.getItem(root).remove();
      session.save();
    } finally {
      session.logout();
    }
  }

  /**
   * A document its creator shared and then moved into a space's folder, with
   * their own session: the move commits, the listener runs inside its save,
   * and the document no longer names its creator, taking the folder's
   * entries; the creator keeps access as a member. Mutants: the listener not
   * registered, the arrival not run.
   */
  @Test
  void aDocumentMovedIntoASpaceByItsCreatorTakesTheSpaceAccess() throws Exception {
    String source = root + "/Users/john/Private/report.txt";
    String id = document(source, Map.of("john", EVERY_RIGHT, "mary", new String[] { PermissionType.READ }));
    Session johnSession = sessionOf(JOHN);
    try {
      johnSession.move(source, driveRoot + "/Documents/report.txt");
      assertDoesNotThrow(johnSession::save);
    } finally {
      johnSession.logout();
    }

    assertEquals(List.of(List.of(source, driveRoot + "/Documents/report.txt")), moves);
    Map<String, List<String>> list = accessList(id);
    assertFalse(list.containsKey("john"), list.toString());
    assertEquals(List.of(PermissionType.READ), list.get("mary"));
    assertTrue(list.get("*:/spaces/team").containsAll(List.of(EVERY_RIGHT)), list.toString());
    verify(recorder, never()).record(any());
  }

  /**
   * A folder its creator made and moved by a workspace move, the Documents
   * app's: the folder and a document below it that carries its own list
   * arrive, each losing its creator's entry (the folder naming them is theirs,
   * so it grants nothing by the folder exception) and taking the destination
   * folder's entries, not the moved folder's. Mutant: the subtree not
   * handled.
   */
  @Test
  void aFolderMovedByAWorkspaceMoveArrivesWithItsSubtree() throws Exception {
    String folder = root + "/Users/john/Private/project";
    Session creator = sessionOf(JOHN);
    String folderId;
    try {
      ExtendedNode project = (ExtendedNode) ((Node) creator.getItem(root + "/Users/john/Private")).addNode("project", "nt:folder");
      project.addMixin("exo:owneable");
      project.addMixin("exo:privilegeable");
      project.setPermissions(Map.of("john", EVERY_RIGHT));
      creator.save();
      folderId = project.getIdentifier();
    } finally {
      creator.logout();
    }
    String childId = document(folder + "/plan.txt", Map.of("john", EVERY_RIGHT, "paul", EVERY_RIGHT));
    Session johnSession = sessionOf(JOHN);
    try {
      assertDoesNotThrow(() -> johnSession.getWorkspace().move(folder, driveRoot + "/Documents/project"));
    } finally {
      johnSession.logout();
    }

    Map<String, List<String>> list = accessList(childId);
    assertFalse(list.containsKey("john"), list.toString());
    assertTrue(list.containsKey("paul"));
    assertTrue(list.get("*:/spaces/team").containsAll(List.of(EVERY_RIGHT)), list.toString());
    Map<String, List<String>> folderList = accessList(folderId);
    assertFalse(folderList.containsKey("john"), folderList.toString());
    assertTrue(folderList.get("*:/spaces/team").containsAll(List.of(EVERY_RIGHT)), folderList.toString());
  }

  /**
   * A folder its creator moves into a space with their own session, holding
   * a document of another user's they cannot read: the move goes through,
   * and the listener hands the arrival its mover, the session's user, whose
   * identity is built from their id on a thread that names nobody. The
   * folder and john's document, which he reads, take the space's entries;
   * the other document keeps its list, its owner's entry gone, and takes
   * none, so the space's members do not read it; the move keeps its owner,
   * on which the read at its source rests. Mutants: the mover not passed
   * (john's document takes nothing); every node merged (paul's document
   * opens to the space).
   */
  @Test
  void aFolderMovedByItsCreatorKeepsTheListOfADocumentTheyCannotRead() throws Exception {
    String folder = root + "/Users/john/Private/project";
    String[] ids = folderWithAnUnreadableDocument(folder);
    Session johnSession = sessionOf(JOHN);
    try {
      assertDoesNotThrow(() -> johnSession.getWorkspace().move(folder, driveRoot + "/Documents/project"));
    } finally {
      johnSession.logout();
    }

    assertEquals(List.of(JOHN), movers);
    assertMovedForAReader(ids);
    assertEquals("paul", owner(ids[2]));
  }

  /**
   * A folder moved into a space through a system session, on a thread whose
   * identity is john's, as processes moves a request's attachments: the
   * repository gives the move's event the system user, and the listener
   * hands the arrival the thread's user instead, so the space's entries go
   * only into what john reads. Mutant: a system session's move read as
   * nobody's (john's document takes nothing).
   */
  @Test
  void aFolderMovedThroughASystemSessionForAUserIsThatUsers() throws Exception {
    String folder = root + "/Users/john/Private/project";
    String[] ids = folderWithAnUnreadableDocument(folder);
    List<String> eventUsers = new ArrayList<>();
    EventListener eventUserReader = events -> {
      while (events.hasNext()) {
        eventUsers.add(events.nextEvent().getUserID());
      }
    };
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      system.getWorkspace().getObservationManager().addEventListener(eventUserReader, ExtendedEvent.NODE_MOVED, root, true, null, null, false);
      ConversationState.setCurrent(new ConversationState(JOHN));
      system.move(folder, driveRoot + "/Documents/project");
      assertDoesNotThrow(system::save);
    } finally {
      ConversationState.setCurrent(null);
      system.getWorkspace().getObservationManager().removeEventListener(eventUserReader);
      system.logout();
    }

    assertEquals(List.of(IdentityConstants.SYSTEM), eventUsers);
    assertEquals(List.of(JOHN), movers);
    assertMovedForAReader(ids);
  }

  /**
   * A folder moved into a space through a system session on a thread with no
   * user: no user is identified, and every node carrying its own list
   * keeps it without its owner's entries, the folder left to the
   * administrators alone, john's document to the user it was shared with.
   * Mutant: a system session's move with no user merged as before.
   */
  @Test
  void aFolderMovedThroughASystemSessionWithNoUserKeepsEveryList() throws Exception {
    String folder = root + "/Users/john/Private/project";
    String[] ids = folderWithAnUnreadableDocument(folder);
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      system.move(folder, driveRoot + "/Documents/project");
      assertDoesNotThrow(system::save);
    } finally {
      system.logout();
    }

    assertEquals(1, movers.size());
    assertNull(movers.get(0));
    assertEquals(Map.of("*:/platform/administrators", List.of(EVERY_RIGHT)), accessList(ids[0]));
    assertEquals(Map.of("mary", List.of(PermissionType.READ)), accessList(ids[1]));
    assertEquals(Map.of(OTHER_SPACE, List.of(PermissionType.READ)), accessList(ids[2]));
  }

  /**
   * A personal document trashed, then restored by john, who reads it in the
   * trash, into a space's folder (its restore path rewritten by a folder
   * move, D-41): the restore, made through a system session, is john's, it
   * hands the document the space's access, and the restore's own writes after
   * its move, the restore location's removal and the saves of a session that
   * read the node before the move, leave that list in force, read through a
   * fresh session from the workspace's cache. Mutants: a restore from the
   * trash not handled (the creator keeps the entry); a restore read as
   * nobody's (the document takes none of the folder's entries).
   */
  @Test
  void aDocumentRestoredIntoASpaceTakesTheSpaceAccessAndKeepsIt() throws Exception {
    String trashedPath = TRASH_HOME + "/report-" + UUID.randomUUID();
    String id = trashedDocument(trashedPath);

    ConversationState.setCurrent(new ConversationState(JOHN));
    try {
      trashStorage.restoreFromTrash(trashedPath, sharedSystemProvider);
    } finally {
      ConversationState.setCurrent(null);
    }

    assertEquals(List.of(JOHN), movers);
    Map<String, List<String>> list = accessList(id);
    assertFalse(list.containsKey("john"), list.toString());
    assertTrue(list.get("*:/spaces/team").containsAll(List.of(EVERY_RIGHT)), list.toString());
    Session fresh = repository.getSystemSession(WORKSPACE);
    try {
      Node restored = (Node) fresh.getItem(driveRoot + "/Documents/report.txt");
      assertFalse(restored.isNodeType("exo:restoreLocation"));
    } finally {
      fresh.logout();
    }
    verify(recorder, never()).record(any());
  }

  /**
   * The same restore through a system session on a thread with no user (55581
   * #28c, the restore): no restorer is identified, and the document takes
   * none of its folder's entries, its own list kept without its owner's
   * entry. Mutant: a restore with no restorer merged as before.
   */
  @Test
  void aDocumentRestoredForNoIdentifiedUserTakesNoFolderEntries() throws Exception {
    String trashedPath = TRASH_HOME + "/report-" + UUID.randomUUID();
    String id = trashedDocument(trashedPath);

    trashStorage.restoreFromTrash(trashedPath, sharedSystemProvider);

    assertEquals(1, movers.size());
    assertNull(movers.get(0));
    assertEquals(Map.of("*:/spaces/team", List.of(PermissionType.READ)), accessList(id));
    verify(recorder, never()).record(any());
  }

  /**
   * A reorder fires NODE_MOVED with no source path: the listener hands
   * nothing to the arrival, writes nothing, and the reorder commits. The
   * engine's fact the listener's test rests on, checked here.
   */
  @Test
  void aReorderIsLeftAlone() throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    String id;
    try {
      Node list = ((Node) system.getItem(root)).addNode("list", "nt:unstructured");
      list.addNode("first", "nt:unstructured");
      ExtendedNode second = (ExtendedNode) list.addNode("second", "nt:unstructured");
      second.addMixin("exo:privilegeable");
      second.setPermissions(Map.of("john", EVERY_RIGHT));
      system.save();
      id = second.getIdentifier();
      list.orderBefore("second", "first");
      assertDoesNotThrow(system::save);
    } finally {
      system.logout();
    }

    assertTrue(moves.isEmpty(), moves.toString());
    assertEquals(Map.of("john", List.of(EVERY_RIGHT)), accessList(id));
    verify(recorder, never()).record(any());
  }

  /**
   * A folder of john's at a path, his alone, holding a document of his
   * shared with mary and a document of paul's that another space's members
   * read: paul could add it while the folder named him, then the folder was
   * made john's alone, so john does not read paul's document, nor does its
   * folder grant paul anything.
   *
   * @return the ids of the folder, john's document and paul's
   */
  private String[] folderWithAnUnreadableDocument(String folder) throws Exception {
    String parentPath = folder.substring(0, folder.lastIndexOf('/'));
    String name = folder.substring(folder.lastIndexOf('/') + 1);
    Session johnSession = sessionOf(JOHN);
    String folderId;
    try {
      ExtendedNode project = (ExtendedNode) ((Node) johnSession.getItem(parentPath)).addNode(name, "nt:folder");
      project.addMixin("exo:owneable");
      project.addMixin("exo:privilegeable");
      project.setPermissions(Map.of("john", EVERY_RIGHT, "paul", EVERY_RIGHT));
      johnSession.save();
      folderId = project.getIdentifier();
    } finally {
      johnSession.logout();
    }
    String johnsId = document(folder + "/plan.txt", Map.of("john", EVERY_RIGHT, "mary", new String[] { PermissionType.READ }));
    String paulsId = document(folder + "/secret.txt",
                              Map.of("paul", EVERY_RIGHT, OTHER_SPACE, new String[] { PermissionType.READ }),
                              PAUL);
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      ((ExtendedNode) system.getItem(folder)).setPermissions(Map.of("john", EVERY_RIGHT));
      system.save();
    } finally {
      system.logout();
    }
    return new String[] { folderId, johnsId, paulsId };
  }

  /**
   * Asserts the lists a move by john left: the folder and john's document,
   * which he reads, take the space's entries, his own gone; paul's keeps its
   * list, his entry gone since the folder no longer grants it, and takes
   * nothing.
   */
  private void assertMovedForAReader(String[] ids) throws Exception {
    Map<String, List<String>> folderList = accessList(ids[0]);
    assertFalse(folderList.containsKey("john"), folderList.toString());
    assertTrue(folderList.get("*:/spaces/team").containsAll(List.of(EVERY_RIGHT)), folderList.toString());
    Map<String, List<String>> johns = accessList(ids[1]);
    assertFalse(johns.containsKey("john"), johns.toString());
    assertEquals(List.of(PermissionType.READ), johns.get("mary"));
    assertTrue(johns.get("*:/spaces/team").containsAll(List.of(EVERY_RIGHT)), johns.toString());
    assertEquals(Map.of(OTHER_SPACE, List.of(PermissionType.READ)), accessList(ids[2]));
    verify(recorder, never()).record(any());
  }

  private String owner(String id) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      ExtendedNode node = (ExtendedNode) ((org.exoplatform.services.jcr.core.ExtendedSession) session).getNodeByIdentifier(id);
      return node.getACL().getOwner();
    } finally {
      session.logout();
    }
  }

  /**
   * A personal document of john's in the trash, which the space's members
   * read, its restore path in the space's Documents folder.
   *
   * @param trashedPath its path in the trash
   * @return its id
   */
  private String trashedDocument(String trashedPath) throws Exception {
    String id = document(trashedPath, Map.of("john", EVERY_RIGHT, "*:/spaces/team", new String[] { PermissionType.READ }));
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      Node trashed = (Node) system.getItem(trashedPath);
      trashed.addMixin("exo:restoreLocation");
      trashed.setProperty("exo:restorePath", driveRoot + "/Documents/report.txt");
      trashed.setProperty("exo:restoreWorkspace", WORKSPACE);
      trashed.setProperty("exo:trashId", UUID.randomUUID().toString());
      system.save();
    } finally {
      system.logout();
    }
    return id;
  }

  private String document(String path, Map<String, String[]> list) throws Exception {
    return document(path, list, JOHN);
  }

  private String document(String path, Map<String, String[]> list, Identity creator) throws Exception {
    Session johnSession = sessionOf(creator);
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      String parentPath = path.substring(0, path.lastIndexOf('/'));
      String name = path.substring(path.lastIndexOf('/') + 1);
      ExtendedNode parent = (ExtendedNode) system.getItem(parentPath);
      if (!parent.isNodeType("exo:privilegeable")) {
        parent.addMixin("exo:privilegeable");
        parent.setPermissions(Map.of("john", EVERY_RIGHT, "*:/platform/administrators", EVERY_RIGHT));
        system.save();
      }
      Node file = ((Node) johnSession.getItem(parentPath)).addNode(name, "nt:file");
      Node content = file.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      file.addMixin("exo:owneable");
      file.addMixin("exo:privilegeable");
      ((ExtendedNode) file).setPermissions(list);
      johnSession.save();
      assertEquals(creator.getUserId(), ((ExtendedNode) file).getACL().getOwner());
      return ((ExtendedNode) file).getIdentifier();
    } finally {
      johnSession.logout();
      system.logout();
    }
  }

  /**
   * @return the node's list as a fresh session reads it, from the workspace's
   *         cache, which the repository's access checks read too
   */
  private Map<String, List<String>> accessList(String id) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      ExtendedNode node = (ExtendedNode) ((org.exoplatform.services.jcr.core.ExtendedSession) session).getNodeByIdentifier(id);
      Map<String, List<String>> list = new java.util.LinkedHashMap<>();
      for (AccessControlEntry entry : node.getACL().getPermissionEntries()) {
        list.computeIfAbsent(entry.getIdentity(), identity -> new ArrayList<>()).add(entry.getPermission());
      }
      return list;
    } finally {
      session.logout();
    }
  }

  private static Session sessionOf(Identity identity) throws Exception {
    return UserSessions.of(repository, WORKSPACE, identity);
  }

  private static InitParams trashParams() {
    InitParams params = new InitParams();
    for (String[] param : List.of(new String[] { "trashWorkspace", WORKSPACE }, new String[] { "trashHomeNodePath", TRASH_HOME })) {
      ValueParam valueParam = new ValueParam();
      valueParam.setName(param[0]);
      valueParam.setValue(param[1]);
      params.addParameter(valueParam);
    }
    return params;
  }

}
