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
package org.exoplatform.documents.storage.jcr.upgrade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.jcr.Item;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.search.index.IndexingService;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.JcrAclRepository;
import org.exoplatform.documents.storage.jcr.constant.CreatorAccessUpgradeRunStatus;
import org.exoplatform.documents.storage.jcr.lock.HeldRunLock;
import org.exoplatform.documents.storage.jcr.lock.RepositoryRunLock;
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
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.UserSessions;
import org.exoplatform.services.security.Authenticator;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * The upgrade step run over a real repository ({@link JcrAclRepository}) and
 * the real ecms helper and guard, as {@code DocumentMoveRepositoryTest} wires
 * them: the space's drive is a tree of its own per test under the workspace
 * root, the trash the shared {@code /Trash}. The harness has no search index,
 * so the selection reads the statement's path and walks the tree for what the
 * statement selects; the statements themselves are parsed by the grammar in
 * {@code CreatorAccessUpgradeServiceTest}.
 */
class CreatorAccessUpgradeRepositoryTest {

  private static final String         WORKSPACE   = "collaboration";

  private static final String         TRASH_HOME  = "/Trash";

  private static final String[]       EVERY_RIGHT = PermissionType.ALL;

  private static final String[]       READ        = new String[] { PermissionType.READ };

  /** ecms's mixin of the access a node of the trash keeps for its restore, as the Recycle Bin's tests register it */
  private static final String         RESTORE_ACCESS_TYPE = """
      <nodeTypes xmlns:nt="http://www.jcp.org/jcr/nt/1.0" xmlns:mix="http://www.jcp.org/jcr/mix/1.0"
                 xmlns:jcr="http://www.jcp.org/jcr/1.0">
        <nodeType name="exo:restoreAccess" isMixin="true" hasOrderableChildNodes="false" primaryItemName="">
          <propertyDefinitions>%s%s</propertyDefinitions>
        </nodeType>
      </nodeTypes>
      """.formatted(multipleProperty("exo:restoreReaders"), multipleProperty("exo:restoreSpaces"));

  /** A former member of the space */
  private static final Identity       JOHN        = new Identity("john",
                                                                 List.of(new MembershipEntry("/spaces/team", "member")));

  /** A member still */
  private static final Identity       MARY        = new Identity("mary",
                                                                 List.of(new MembershipEntry("/spaces/team", "member")));

  private static RepositoryService    repositoryService;

  private static ManageableRepository repository;

  /** Whether this class created the shared trash home, which it then removes */
  private static boolean              trashHomeCreated;

  private String                      root;

  private String                      documents;

  private final List<String>          trashed     = new ArrayList<>();

  private final Map<String, String>   stored      = new HashMap<>();

  private IndexingService             indexingService;

  private RepositoryRunLock           runLock;

  private CreatorAccessUpgradeService service;

  /** Run once, when the drive's selection has been read whole, before the first turn */
  private Runnable                    afterDriveSelection;

  /** The node every shortcut of the test points at, in another space's drive */
  private String                      shortcutTarget;

  /** The ids of the nodes the guard's link manager reads as shortcuts */
  private final Set<String>           shortcuts   = new HashSet<>();

  /** Whether the drive's selection is handed out in the reverse of the tree's order */
  private boolean                     reversed;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repository = JcrAclRepository.start();
    repositoryService = JcrAclRepository.repositoryService();
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      ((ExtendedNodeTypeManager) session.getWorkspace()
                                        .getNodeTypeManager()).registerNodeTypes(new ByteArrayInputStream(RESTORE_ACCESS_TYPE.getBytes(StandardCharsets.UTF_8)),
                                                                                 ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                                                                 "text/xml");
      trashHomeCreated = !session.itemExists(TRASH_HOME);
      if (trashHomeCreated) {
        session.getRootNode().addNode(TRASH_HOME.substring(1), "nt:folder");
      }
      if (!session.itemExists(RepositoryRunLock.LOCK_PARENT_PATH)) {
        session.getRootNode().addNode(RepositoryRunLock.LOCK_PARENT_PATH.substring(1), "nt:unstructured");
      }
      session.save();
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

  @BeforeEach
  void setUp() throws Exception {
    root = "/t" + UUID.randomUUID().toString().replace("-", "");
    documents = root + "/Groups/spaces/team/Documents";
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node rootNode = session.getRootNode().addNode(root.substring(1), "nt:unstructured");
      ExtendedNode privateFolder = (ExtendedNode) rootNode.addNode("Users", "nt:folder")
                                                          .addNode("john", "nt:folder")
                                                          .addNode("Private", "nt:folder");
      privateFolder.addMixin("exo:privilegeable");
      privateFolder.setPermissions(Map.of("john", EVERY_RIGHT, "*:/platform/administrators", EVERY_RIGHT));
      Node drive = rootNode.addNode("Groups", "nt:folder").addNode("spaces", "nt:folder").addNode("team", "nt:folder");
      ExtendedNode documentsNode = (ExtendedNode) drive.addNode("Documents", "nt:folder");
      documentsNode.addMixin("exo:privilegeable");
      documentsNode.setPermissions(Map.of("*:/spaces/team", EVERY_RIGHT, "*:/platform/administrators", EVERY_RIGHT));
      session.save();
    } finally {
      session.logout();
    }
    Space space = new Space();
    space.setId("1");
    space.setGroupId("/spaces/team");
    SpaceService spaceService = mock(SpaceService.class);
    when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(space);
    lenient().when(spaceService.isMember("1", "john")).thenReturn(false);
    lenient().when(spaceService.isMember("1", "mary")).thenReturn(true);
    NodeHierarchyCreator nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
    when(nodeHierarchyCreator.getJcrPath(BasePath.CMS_GROUPS_PATH)).thenReturn(root + "/Groups");
    TrashService trashService = mock(TrashService.class);
    lenient().when(trashService.isInTrash(any())).thenAnswer(invocation -> ((Node) invocation.getArgument(0)).getPath()
                                                                                                              .startsWith(TRASH_HOME
                                                                                                                  + "/"));
    Node trashHome = mock(Node.class);
    lenient().when(trashHome.getPath()).thenReturn(TRASH_HOME);
    lenient().when(trashService.getTrashHomeNode()).thenReturn(trashHome);
    // a node whose id is in shortcuts is a link to shortcutTarget, wherever it lies
    LinkManager linkManager = mock(LinkManager.class);
    lenient().when(linkManager.isLink(any(Item.class)))
             .thenAnswer(invocation -> invocation.getArgument(0) instanceof ExtendedNode node
                 && shortcuts.contains(node.getIdentifier()));
    lenient().when(linkManager.getTarget(any(Node.class), anyBoolean()))
             .thenAnswer(invocation -> ((Node) invocation.getArgument(0)).getSession().getItem(shortcutTarget));
    DocumentSpaceGuard guard = new DocumentSpaceGuard(spaceService,
                                                      null,
                                                      nodeHierarchyCreator,
                                                      linkManager,
                                                      trashService,
                                                      repositoryService);
    ArrivalFailureRecorder recorder = mock(ArrivalFailureRecorder.class);
    Authenticator authenticator = mock(Authenticator.class);
    lenient().when(authenticator.createIdentity("john")).thenReturn(JOHN);
    lenient().when(authenticator.createIdentity("mary")).thenReturn(MARY);
    DocumentArrival arrival = new DocumentArrival(guard, recorder, repositoryService, spaceService, authenticator);
    TrashStorage trashStorage = mock(TrashStorage.class);
    when(trashStorage.getTrashHomePath()).thenReturn(TRASH_HOME);
    SettingService settingService = settingsInMemory();
    indexingService = mock(IndexingService.class);
    runLock = new RepositoryRunLock(repositoryService);
    service = new CreatorAccessUpgradeService(repositoryService,
                                              nodeHierarchyCreator,
                                              trashStorage,
                                              spaceService,
                                              indexingService,
                                              runLock,
                                              new CreatorAccessUpgradeProgress(settingService)) {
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

      @Override
      protected NodeIterator execute(Session session, String statement) throws RepositoryException {
        boolean drive = statement.equals(CreatorAccessUpgradeService.getAccessListsStatement(documents));
        return select(session, statement, drive && reversed, drive ? () -> {
          Runnable hook = afterDriveSelection;
          afterDriveSelection = null;
          if (hook != null) {
            hook.run();
          }
        } : () -> {
        });
      }
    };
  }

  @AfterEach
  void tearDown() throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      session.getItem(root).remove();
      for (String path : trashed) {
        if (session.itemExists(path)) {
          session.getItem(path).remove();
        }
      }
      session.save();
    } finally {
      session.logout();
    }
  }

  /**
   * A document of the drive and one in the trash whose restore path leads to
   * the drive, both created by a former member, lose their creator's entry
   * and keep the space's; a document a member still limited to themselves
   * keeps its entry (480367); a document of the creator's personal folder is
   * left as it is; the drive's files are queued for a reindex. Mutants: the
   * drive's path not the {@code Documents} node the helper checks; the trash
   * pass given the drive's path; the member-keep rule replaced by the removal.
   */
  @Test
  void testTheStepRemovesAFormerMembersEntryInTheDriveAndTheTrashOnly() throws Exception {
    String report = document(JOHN, documents + "/report", Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));
    String limited = document(MARY, documents + "/limited", Map.of("mary", EVERY_RIGHT));
    String inTrash = trash(document(JOHN, documents + "/old", Map.of("john", EVERY_RIGHT, "*:/spaces/team", READ)));
    String personal = document(JOHN, root + "/Users/john/Private/mine", Map.of("john", EVERY_RIGHT));

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());

    assertEquals(Map.of("*:/spaces/team", List.of(EVERY_RIGHT)), accessList(report));
    assertEquals(Map.of("mary", List.of(EVERY_RIGHT)), accessList(limited));
    assertEquals(Map.of("*:/spaces/team", List.of(READ)), accessList(inTrash));
    assertEquals(Map.of("john", List.of(EVERY_RIGHT)), accessList(personal));
    verify(indexingService).reindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, report);
    verify(indexingService).reindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, limited);
  }

  /**
   * A document in the trash, created by a member still whom only everyone's
   * read matches, loses the creator's entry whether the Recycle Bin's own
   * upgrade has already moved that read into the access kept for its restore
   * or not yet (EXO-95007: the two upgrades run in no set order); a document
   * of the drive that keeps access for a restore is decided on its list
   * alone. Mutants: the trash pass not counting the access kept for a restore
   * (the creator kept on the document whose read was moved); that access
   * counted in a drive.
   */
  @Test
  void testATrashedDocumentIsDecidedOnTheReadKeptForItsRestoreWhicheverUpgradeRunsFirst() throws Exception {
    Map<String, String[]> kept = Map.of("mary", EVERY_RIGHT, "manager:/spaces/team", EVERY_RIGHT);
    String moved = trash(document(MARY, documents + "/moved", kept));
    keptForRestore(moved, "any");
    String notYet = trash(document(MARY,
                                   documents + "/not-yet",
                                   Map.of("mary", EVERY_RIGHT, "manager:/spaces/team", EVERY_RIGHT, "any", READ)));
    String live = document(MARY, documents + "/live", kept);
    keptForRestore(live, "any");

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());

    assertEquals(Map.of("manager:/spaces/team", List.of(EVERY_RIGHT)), accessList(moved));
    assertEquals(Map.of("manager:/spaces/team", List.of(EVERY_RIGHT), "any", List.of(READ)), accessList(notYet));
    assertEquals(Map.of("mary", List.of(EVERY_RIGHT), "manager:/spaces/team", List.of(EVERY_RIGHT)), accessList(live));
  }

  /**
   * The folder exception, a work request's folder granting its requester by
   * name: the document under it keeps what the folder grants its creator by
   * name, and loses the rest; the folder, created by another, is left as it
   * is. A second run finds the completion marker and changes nothing.
   * Mutants: the removal rule without the folder's entries.
   */
  @Test
  void testAFolderGrantingTheCreatorByNameKeepsThatEntryAndASecondRunChangesNothing() throws Exception {
    String folder = folder(documents + "/request", Map.of("john", READ, "*:/spaces/team", EVERY_RIGHT));
    String attachment = document(JOHN,
                                 documents + "/request/attachment",
                                 Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());

    Map<String, List<String>> expected = Map.of("john", List.of(READ), "*:/spaces/team", List.of(EVERY_RIGHT));
    assertEquals(expected, accessList(attachment));
    assertEquals(expected, accessList(folder));

    assertEquals(CreatorAccessUpgradeRunStatus.ALREADY_COMPLETED, service.run().status());
    assertEquals(expected, accessList(attachment));
  }

  /**
   * A run started while another holds the lock writes nothing and keeps the
   * progress as it is; once the lock is released, a run takes it and
   * completes. Mutant: a held lock not refused.
   */
  @Test
  void testARunFindingTheLockHeldWritesNothing() throws Exception {
    String report = document(JOHN, documents + "/report", Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));
    HeldRunLock other = runLock.tryLock(CreatorAccessUpgradeService.LOCK_NAME);
    assertNotNull(other);
    try {
      assertEquals(CreatorAccessUpgradeRunStatus.LOCK_HELD, service.run().status());
      assertEquals(Map.of("john", List.of(EVERY_RIGHT), "*:/spaces/team", List.of(EVERY_RIGHT)), accessList(report));
      assertEquals(Map.of(), stored);
    } finally {
      other.release();
    }

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());
    assertEquals(Map.of("*:/spaces/team", List.of(EVERY_RIGHT)), accessList(report));
  }

  /**
   * A document selected, then moved out of the drive's Documents node before
   * its turn, into another node of the space's group, which the helper's own
   * drive check still reads as the space's, is left as it is; the other is
   * written. Mutant: the drive's Documents path not handed to the helper (the
   * moved document written).
   */
  @Test
  void testADocumentMovedOutBetweenTheSelectionAndItsTurnIsLeftAsItIs() throws Exception {
    String moved = document(JOHN, documents + "/moved", Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));
    String stays = document(JOHN, documents + "/stays", Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));
    folder(root + "/Groups/spaces/team/ApplicationData", Map.of("*:/spaces/team", EVERY_RIGHT));
    afterDriveSelection = () -> move(moved, root + "/Groups/spaces/team/ApplicationData/moved");

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());

    assertEquals(Map.of("john", List.of(EVERY_RIGHT), "*:/spaces/team", List.of(EVERY_RIGHT)), accessList(moved));
    assertEquals(Map.of("*:/spaces/team", List.of(EVERY_RIGHT)), accessList(stays));
  }

  /**
   * A folder and the documents under it, all created by a former member and
   * naming them, lose the creator's entry whichever the selection hands out
   * first (55210 TR-N1, order independence in the upgrade step): the folder's
   * own entry for its creator is no grant by name to the same person, and a
   * document under another member's sub-folder that carries no list of its
   * own reads that sub-folder, not the folder whose list it inherits. A second
   * run changes nothing.
   */
  @Test
  void testAFolderAndItsDocumentLoseTheCreatorsEntryInTheTreesOrder() throws Exception {
    assertFolderAndDocumentLoseTheCreatorsEntry();
  }

  /** The same, the document handed out before its folder. */
  @Test
  void testAFolderAndItsDocumentLoseTheCreatorsEntryInTheReverseOrder() throws Exception {
    reversed = true;
    assertFolderAndDocumentLoseTheCreatorsEntry();
  }

  /**
   * A shortcut of the drive, and one in the trash whose restore path leads to
   * the drive, both pointing at a document of another space's drive, lose
   * their creator's entry: a shortcut is handled where it lies, never where
   * its target lies (55210 TR-N1, the upgrade step's shortcut). Mutants: the
   * trash pass resolving a node's space through its target; the helper's
   * drive check following the link (ecms).
   */
  @Test
  void testAShortcutIsHandledWhereItLiesNotWhereItsTargetLies() throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      ((Node) system.getItem(root + "/Groups/spaces")).addNode("other", "nt:folder").addNode("Documents", "nt:folder");
      system.save();
    } finally {
      system.logout();
    }
    shortcutTarget = root + "/Groups/spaces/other/Documents/target";
    folder(shortcutTarget, Map.of("*:/spaces/other", EVERY_RIGHT));
    String shortcut = document(JOHN, documents + "/shortcut", Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));
    String trashedShortcut = trash(document(JOHN,
                                            documents + "/shortcut-old",
                                            Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT)));
    shortcuts.add(shortcut);
    shortcuts.add(trashedShortcut);

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());

    assertEquals(Map.of("*:/spaces/team", List.of(EVERY_RIGHT)), accessList(shortcut));
    assertEquals(Map.of("*:/spaces/team", List.of(EVERY_RIGHT)), accessList(trashedShortcut));
  }

  // ---------------------------------------------------------------- helpers

  private void assertFolderAndDocumentLoseTheCreatorsEntry() throws Exception {
    String project = ownedFolder(JOHN, documents + "/project", Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));
    String plan = document(JOHN, documents + "/project/plan", Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));
    inheritingFolder(MARY, documents + "/project/drafts");
    String draft = document(JOHN, documents + "/project/drafts/draft", Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());

    Map<String, List<String>> spaceOnly = Map.of("*:/spaces/team", List.of(EVERY_RIGHT));
    assertEquals(spaceOnly, accessList(project));
    assertEquals(spaceOnly, accessList(plan));
    assertEquals(spaceOnly, accessList(draft));
    assertEquals(CreatorAccessUpgradeRunStatus.ALREADY_COMPLETED, service.run().status());
    assertEquals(spaceOnly, accessList(draft));
  }

  /** Creates a folder with its creator's own session, so that its owner is the creator. */
  private String ownedFolder(Identity creator, String path, Map<String, String[]> list) throws Exception {
    Session session = UserSessions.of(repository, WORKSPACE, creator);
    try {
      String parentPath = path.substring(0, path.lastIndexOf('/'));
      Node folder = ((Node) session.getItem(parentPath)).addNode(path.substring(path.lastIndexOf('/') + 1), "nt:folder");
      folder.addMixin("exo:owneable");
      folder.addMixin("exo:privilegeable");
      ((ExtendedNode) folder).setPermissions(list);
      session.save();
      assertEquals(creator.getUserId(), ((ExtendedNode) folder).getACL().getOwner());
      return ((ExtendedNode) folder).getIdentifier();
    } finally {
      session.logout();
    }
  }

  /** Creates a folder with no list of its own, with its creator's own session */
  private void inheritingFolder(Identity creator, String path) throws Exception {
    Session session = UserSessions.of(repository, WORKSPACE, creator);
    try {
      String parentPath = path.substring(0, path.lastIndexOf('/'));
      Node folder = ((Node) session.getItem(parentPath)).addNode(path.substring(path.lastIndexOf('/') + 1), "nt:folder");
      folder.addMixin("exo:owneable");
      session.save();
    } finally {
      session.logout();
    }
  }

  private void move(String id, String to) {
    try {
      Session session = repository.getSystemSession(WORKSPACE);
      try {
        session.move(((ExtendedSession) session).getNodeByIdentifier(id).getPath(), to);
        session.save();
      } finally {
        session.logout();
      }
    } catch (RepositoryException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * The statement's selection over the tree: the nodes under its path that
   * carry their own list, or its files.
   */
  private static NodeIterator select(Session session,
                                     String statement,
                                     boolean reversedOrder,
                                     Runnable whenRead) throws RepositoryException {
    String path = StringUtils.substringBetween(statement, "LIKE '", "/%'").replace("''", "'");
    boolean files = statement.startsWith("SELECT * FROM nt:file");
    List<Node> nodes = new ArrayList<>();
    if (session.itemExists(path)) {
      collect((Node) session.getItem(path), files, nodes);
    }
    if (reversedOrder) {
      java.util.Collections.reverse(nodes);
    }
    Iterator<Node> iterator = nodes.iterator();
    NodeIterator nodeIterator = mock(NodeIterator.class);
    when(nodeIterator.hasNext()).thenAnswer(invocation -> {
      boolean more = iterator.hasNext();
      if (!more) {
        whenRead.run();
      }
      return more;
    });
    lenient().when(nodeIterator.nextNode()).thenAnswer(invocation -> iterator.next());
    return nodeIterator;
  }

  private static void collect(Node node, boolean files, List<Node> nodes) throws RepositoryException {
    NodeIterator children = node.getNodes();
    while (children.hasNext()) {
      Node child = children.nextNode();
      if (files ? child.isNodeType("nt:file") : child.isNodeType("exo:privilegeable")) {
        nodes.add(child);
      }
      collect(child, files, nodes);
    }
  }

  private SettingService settingsInMemory() {
    SettingService settingService = mock(SettingService.class);
    doAnswer(invocation -> stored.put(invocation.getArgument(2),
                                      String.valueOf(invocation.<SettingValue<?>> getArgument(3).getValue())))
             .when(settingService)
             .set(eq(Context.GLOBAL), eq(CreatorAccessUpgradeProgress.SCOPE), anyString(), any());
    lenient().doAnswer(invocation -> stored.remove(invocation.<String> getArgument(2)))
             .when(settingService)
             .remove(eq(Context.GLOBAL), eq(CreatorAccessUpgradeProgress.SCOPE), anyString());
    when(settingService.getSettingsByContextAndScope(Context.GLOBAL.getName(),
                                                     Context.GLOBAL.getId(),
                                                     CreatorAccessUpgradeProgress.SCOPE.getName(),
                                                     CreatorAccessUpgradeProgress.SCOPE.getId()))
                                                                                                  .thenAnswer(invocation -> {
                                                                                                    Map<String, SettingValue> settings =
                                                                                                                                       new HashMap<>();
                                                                                                    stored.forEach((key,
                                                                                                                    value) -> settings.put(key,
                                                                                                                                           SettingValue.create(value)));
                                                                                                    return settings;
                                                                                                  });
    return settingService;
  }

  /** Creates a document with the creator's own session, so that its owner is the creator. */
  private String document(Identity creator, String path, Map<String, String[]> list) throws Exception {
    Session session = UserSessions.of(repository, WORKSPACE, creator);
    try {
      String parentPath = path.substring(0, path.lastIndexOf('/'));
      Node file = ((Node) session.getItem(parentPath)).addNode(path.substring(path.lastIndexOf('/') + 1), "nt:file");
      Node content = file.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      file.addMixin("exo:owneable");
      file.addMixin("exo:privilegeable");
      ((ExtendedNode) file).setPermissions(list);
      session.save();
      assertEquals(creator.getUserId(), ((ExtendedNode) file).getACL().getOwner());
      return ((ExtendedNode) file).getIdentifier();
    } finally {
      session.logout();
    }
  }

  /** Creates a folder through a system session: its owner is not the document's creator. */
  private String folder(String path, Map<String, String[]> list) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      String parentPath = path.substring(0, path.lastIndexOf('/'));
      ExtendedNode folder = (ExtendedNode) ((Node) session.getItem(parentPath)).addNode(path.substring(path.lastIndexOf('/')
          + 1), "nt:folder");
      folder.addMixin("exo:privilegeable");
      folder.setPermissions(list);
      session.save();
      return folder.getIdentifier();
    } finally {
      session.logout();
    }
  }

  /**
   * Moves a document directly under the trash home, its restore path where it
   * was taken from.
   */
  private String trash(String id) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node node = ((ExtendedSession) session).getNodeByIdentifier(id);
      String from = node.getPath();
      String to = TRASH_HOME + "/" + UUID.randomUUID().toString().replace("-", "");
      session.move(from, to);
      Node moved = (Node) session.getItem(to);
      moved.addMixin("exo:restoreLocation");
      moved.setProperty("exo:restorePath", from);
      moved.setProperty("exo:restoreWorkspace", WORKSPACE);
      session.save();
      trashed.add(to);
      return id;
    } finally {
      session.logout();
    }
  }

  /**
   * Keeps a reader on a node for its restore, as the Recycle Bin keeps the
   * all-users read it takes off a node it deletes.
   */
  private void keptForRestore(String id, String reader) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node node = ((ExtendedSession) session).getNodeByIdentifier(id);
      node.addMixin("exo:restoreAccess");
      node.setProperty("exo:restoreReaders", new String[] { reader });
      session.save();
    } finally {
      session.logout();
    }
  }

  private static String multipleProperty(String name) {
    return "<propertyDefinition name=\"" + name + "\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
        + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"true\"><valueConstraints/></propertyDefinition>";
  }

  /** The node's list, one entry per permission, as a fresh session reads it */
  private static Map<String, List<String>> accessList(String id) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      ExtendedNode node = (ExtendedNode) ((ExtendedSession) session).getNodeByIdentifier(id);
      Map<String, List<String>> list = new LinkedHashMap<>();
      for (AccessControlEntry entry : node.getACL().getPermissionEntries()) {
        list.computeIfAbsent(entry.getIdentity(), identity -> new ArrayList<>()).add(entry.getPermission());
      }
      return list;
    } finally {
      session.logout();
    }
  }

}
