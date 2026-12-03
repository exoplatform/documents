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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.container.StandaloneContainer;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.TrashStorageImpl;
import org.exoplatform.documents.storage.jcr.arrival.DocumentArrivalHandler;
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
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.UserSessions;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Authenticator;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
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

  private static final String           RESTORE_LOCATION  = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"exo:restoreLocation\" isMixin=\"true\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<propertyDefinitions>"
      + "<propertyDefinition name=\"exo:restorePath\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "<propertyDefinition name=\"exo:restoreWorkspace\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "<propertyDefinition name=\"exo:trashId\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "</propertyDefinitions></nodeType></nodeTypes>";

  /** The creator of the moved documents, a member of the space */
  private static final Identity         JOHN              = new Identity("john",
                                                                         List.of(new MembershipEntry("/spaces/team", "member")));

  private static final String[]         EVERY_RIGHT       = PermissionType.ALL;

  private static RepositoryService      repositoryService;

  private static ManageableRepository   repository;

  private String                        root;

  private String                        driveRoot;

  private Space                         space;

  private ArrivalFailureRecorder        recorder;

  private TrashStorageImpl              trashStorage;

  private DocumentMoveListener          listener;

  private SessionProvider               sharedSystemProvider;

  /** The moves the listener handed to the arrival, source and destination */
  private final List<List<String>>      moves             = new ArrayList<>();

  @BeforeAll
  static void setUpRepository() throws Exception {
    repositoryService = startContainer().getComponentInstanceOfType(RepositoryService.class);
    repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      ((ExtendedNodeTypeManager) session.getWorkspace().getNodeTypeManager()).registerNodeTypes(new ByteArrayInputStream(RESTORE_LOCATION.getBytes(StandardCharsets.UTF_8)),
                                                                                              ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                                                                              "text/xml");
      if (!session.itemExists(TRASH_HOME)) {
        session.getRootNode().addNode(TRASH_HOME.substring(1), "nt:folder");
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
    trashStorage = new TrashStorageImpl(repositoryService, sessionProviderService, mock(ListenerService.class), trashParams());
    DocumentArrivalHandler handler = new DocumentArrivalHandler(trashStorage, repositoryService) {
      @Override
      public void handleMove(String workspace, String sourcePath, String destinationPath) {
        moves.add(List.of(sourcePath, destinationPath));
        super.handleMove(workspace, sourcePath, destinationPath);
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
    listener = new DocumentMoveListener(trashStorage, handler, repositoryService);
    listener.init();
  }

  @AfterEach
  void tearDown() throws Exception {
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
   * A personal document trashed, then restored by the trash into a space's
   * folder (its restore path rewritten by a folder move, D-41): the restore
   * hands it the space's access, and the restore's own writes after its move,
   * the restore location's removal and the saves of a session that read the
   * node before the move, leave that list in force, read through a fresh
   * session from the workspace's cache. Mutant: a restore from the trash not
   * handled (the creator keeps the entry).
   */
  @Test
  void aDocumentRestoredIntoASpaceTakesTheSpaceAccessAndKeepsIt() throws Exception {
    String trashedPath = TRASH_HOME + "/report-" + UUID.randomUUID();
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

    trashStorage.restoreFromTrash(trashedPath, sharedSystemProvider);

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

  private String document(String path, Map<String, String[]> list) throws Exception {
    Session johnSession = sessionOf(JOHN);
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
      assertEquals("john", ((ExtendedNode) file).getACL().getOwner());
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

  private static StandaloneContainer startContainer() throws Exception {
    StandaloneContainer.addConfigurationURL(DocumentMoveRepositoryTest.class.getResource("/jcr-acl/configuration.xml").toString());
    if (System.getProperty("java.security.auth.login.config") == null) {
      File login = File.createTempFile("login", ".conf");
      login.deleteOnExit();
      Files.writeString(login.toPath(), "exo-domain { org.exoplatform.services.security.jaas.DefaultLoginModule required; };");
      System.setProperty("java.security.auth.login.config", login.getAbsolutePath());
    }
    // Only the kernel's and the JCR's own configurations: the test classpath
    // carries other modules' ones, which need services this test does not start
    ClassLoader parent = Thread.currentThread().getContextClassLoader();
    ClassLoader filtering = new ClassLoader(parent) {
      @Override
      public Enumeration<URL> getResources(String name) throws IOException {
        if ("conf/configuration.xml".equals(name) || "conf/portal/configuration.xml".equals(name)) {
          List<URL> kept = new ArrayList<>();
          for (URL url : Collections.list(super.getResources(name))) {
            if (url.toString().contains("exo.kernel.component.common") || url.toString().contains("exo.jcr.component.core")) {
              kept.add(url);
            }
          }
          return Collections.enumeration(kept);
        }
        return super.getResources(name);
      }
    };
    Thread.currentThread().setContextClassLoader(filtering);
    try {
      return StandaloneContainer.getInstance();
    } finally {
      Thread.currentThread().setContextClassLoader(parent);
    }
  }

}
