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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.nodetype.ConstraintViolationException;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.function.Executable;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.ContentReadKind;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionStatus;
import org.exoplatform.documents.model.ActionType;
import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.storage.jcr.bulkactions.ActionThread;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkStorageActionService;
import org.exoplatform.documents.storage.jcr.bulkactions.DownloadSpaceCheck;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.services.cms.BasePath;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.link.LinkManager;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.social.space.security.model.SpaceSecuritySettings;
import io.meeds.social.space.security.service.SpaceSecurityService;

/**
 * "Keep documents inside the space" on the Documents copy, duplicate, move,
 * shortcut and template copy (55581 §4.3 rows #5 to #7), against a real JCR
 * repository and ecms's real {@link DocumentSpaceGuard}: the storage reads both
 * ends in the user's session as the write uses them, and the guard decides on
 * those nodes, a symlink as its target. Space {@code alpha} keeps its documents
 * inside, space {@code beta} does not; a personal drive belongs to no space.
 * Each refusal is checked to write nothing. The settings and the spaces are
 * mocked, so are the links' resolution and the trash, which the guard reads
 * through ecms services.
 */
class JCRDocumentFileStorageKeptInsideRepositoryTest {

  /** As {@link JCRDocumentFileStorageShortcutRepositoryTest} registers it. */
  private static final String           SYMLINK_NODE_TYPE = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"exo:symlink\" isMixin=\"false\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<supertypes><supertype>nt:hierarchyNode</supertype></supertypes><propertyDefinitions>"
      + "<propertyDefinition name=\"exo:workspace\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "<propertyDefinition name=\"exo:uuid\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"true\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "<propertyDefinition name=\"exo:primaryType\" requiredType=\"Name\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "</propertyDefinitions></nodeType></nodeTypes>";

  /**
   * ecms's {@code exo:modify}, the mixin a Documents move stamps on the node it
   * moves, reduced to the three properties the move writes.
   */
  private static final String           MODIFY_NODE_TYPE  = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"exo:modify\" isMixin=\"true\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<propertyDefinitions>"
      + "<propertyDefinition name=\"exo:dateModified\" requiredType=\"Date\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "<propertyDefinition name=\"exo:lastModifiedDate\" requiredType=\"Date\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "<propertyDefinition name=\"exo:lastModifier\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "</propertyDefinitions></nodeType></nodeTypes>";

  /**
   * ecms's {@code mix:fileType}, which a shortcut is given, as
   * {@link JCRDocumentFileStorageShortcutRepositoryTest} registers it.
   */
  private static final String           FILE_TYPE_NODE_TYPE = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"mix:fileType\" isMixin=\"true\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<propertyDefinitions>"
      + "<propertyDefinition name=\"exo:fileType\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "</propertyDefinitions></nodeType></nodeTypes>";

  private static final String           WORKSPACE         = JcrAclRepository.WORKSPACE;

  private static final long             ALPHA_ID          = 1L;

  private static final long             BETA_ID           = 2L;

  /** A member of both spaces, who may write everywhere in the fixture. */
  private static final Identity         USER              = new Identity("kept-inside-user",
                                                                         List.of(new MembershipEntry("/spaces/alpha", "member"),
                                                                                 new MembershipEntry("/spaces/beta", "member")));

  /** A platform administrator, as exempt as anybody else: not at all. */
  private static final Identity         ADMIN             = new Identity("kept-inside-admin",
                                                                         List.of(new MembershipEntry("/platform/administrators",
                                                                                                     "*")));

  /** A user who reads nothing of the fixture. */
  private static final Identity         OUTSIDER          = new Identity("kept-inside-outsider");

  private static ManageableRepository   repository;

  private static RepositoryService      repositoryService;

  private static IdentityRegistry       identityRegistry;

  private final List<Session>           systemSessions    = new ArrayList<>();

  private SpaceSecurityService          spaceSecurityService;

  private SpaceSecuritySettings         alphaSettings;

  private DocumentSpaceGuard            guard;

  private JCRDocumentFileStorage        storage;

  private BulkStorageActionService      bulkStorageActionService;

  private SpaceService                  spaceService;

  private String                        root;

  private String                        alphaDocuments;

  private String                        betaDocuments;

  private String                        reportId;

  private String                        memoId;

  private String                        alphaSubId;

  private String                        betaDocumentsId;

  private String                        privateFolderId;

  /** A folder shortcut in alpha whose target is beta's drive root. */
  private String                        toBetaId;

  /** A shortcut in beta to alpha's report. */
  private String                        reportLinkId;

  /** A shortcut to alpha's report lying in the user's own personal drive. */
  private String                        privateReportLinkId;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repository = JcrAclRepository.start();
    repositoryService = JcrAclRepository.repositoryService();
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      ((ExtendedNodeTypeManager) session.getWorkspace()
                                        .getNodeTypeManager()).registerNodeTypes(new ByteArrayInputStream(SYMLINK_NODE_TYPE.getBytes(StandardCharsets.UTF_8)),
                                                                                 ExtendedNodeTypeManager.REPLACE_IF_EXISTS,
                                                                                 "text/xml");
      ((ExtendedNodeTypeManager) session.getWorkspace()
                                        .getNodeTypeManager()).registerNodeTypes(new ByteArrayInputStream(MODIFY_NODE_TYPE.getBytes(StandardCharsets.UTF_8)),
                                                                                 ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                                                                 "text/xml");
      ((ExtendedNodeTypeManager) session.getWorkspace()
                                        .getNodeTypeManager()).registerNodeTypes(new ByteArrayInputStream(FILE_TYPE_NODE_TYPE.getBytes(StandardCharsets.UTF_8)),
                                                                                 ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                                                                 "text/xml");
    } finally {
      session.logout();
    }
    identityRegistry = JcrAclRepository.component(IdentityRegistry.class);
    identityRegistry.register(USER);
    identityRegistry.register(ADMIN);
    identityRegistry.register(OUTSIDER);
  }

  @AfterAll
  static void unregisterUsers() {
    if (identityRegistry != null) {
      identityRegistry.unregister(USER.getUserId());
      identityRegistry.unregister(ADMIN.getUserId());
      identityRegistry.unregister(OUTSIDER.getUserId());
    }
  }

  @BeforeEach
  void setUp() throws Exception {
    root = "/k" + UUID.randomUUID().toString().replace("-", "");
    alphaDocuments = root + "/Groups/spaces/alpha/Documents";
    betaDocuments = root + "/Groups/spaces/beta/Documents";
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      Node rootNode = system.getRootNode().addNode(root.substring(1), "nt:unstructured");
      rootNode.addMixin("exo:privilegeable");
      ((ExtendedNode) rootNode).setPermissions(Map.of(USER.getUserId(),
                                                      PermissionType.ALL,
                                                      "*:/platform/administrators",
                                                      PermissionType.ALL));
      Node spaces = rootNode.addNode("Groups", "nt:folder").addNode("spaces", "nt:folder");
      Node alpha = spaces.addNode("alpha", "nt:folder").addNode("Documents", "nt:folder");
      Node report = addFile(alpha, "report.txt");
      Node alphaSub = alpha.addNode("sub", "nt:folder");
      alpha.addNode("other", "nt:folder");
      Node beta = spaces.addNode("beta", "nt:folder").addNode("Documents", "nt:folder");
      Node memo = addFile(beta, "memo.txt");
      Node privateFolder = rootNode.addNode("Users", "nt:folder")
                                   .addNode("kept-inside-user", "nt:folder")
                                   .addNode("Private", "nt:folder");
      privateFolder.addNode("archive", "nt:folder");
      rootNode.getNode("Users").addNode("other-user", "nt:folder").addNode("Private", "nt:folder");
      system.save();
      Node toBeta = addLink(alpha, "to-beta", beta);
      Node reportLink = addLink(beta, "report-link", report);
      Node privateReportLink = addLink(privateFolder, "private-report-link", report);
      addLink(privateFolder, "private-to-beta", beta);
      system.save();
      privateReportLinkId = id(privateReportLink);
      reportId = id(report);
      memoId = id(memo);
      alphaSubId = id(alphaSub);
      betaDocumentsId = id(beta);
      privateFolderId = id(privateFolder);
      toBetaId = id(toBeta);
      reportLinkId = id(reportLink);
    } finally {
      system.logout();
    }

    Space alpha = space("1", "/spaces/alpha");
    Space beta = space("2", "/spaces/beta");
    spaceService = mock(SpaceService.class);
    when(spaceService.getSpaceByGroupId("/spaces/alpha")).thenReturn(alpha);
    when(spaceService.getSpaceByGroupId("/spaces/beta")).thenReturn(beta);
    when(spaceService.getSpaceById(ALPHA_ID)).thenReturn(alpha);
    when(spaceService.getSpaceById(BETA_ID)).thenReturn(beta);
    bulkStorageActionService = mock(BulkStorageActionService.class);
    spaceSecurityService = mock(SpaceSecurityService.class);
    alphaSettings = mock(SpaceSecuritySettings.class);
    SpaceSecuritySettings betaSettings = mock(SpaceSecuritySettings.class);
    when(spaceSecurityService.getSettings(ALPHA_ID)).thenReturn(alphaSettings);
    when(spaceSecurityService.getSettings(BETA_ID)).thenReturn(betaSettings);
    when(spaceSecurityService.isDocumentsKeptInside(alphaSettings)).thenReturn(true);
    when(spaceSecurityService.isDocumentsKeptInside(betaSettings)).thenReturn(false);
    NodeHierarchyCreator nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
    when(nodeHierarchyCreator.getJcrPath(BasePath.CMS_GROUPS_PATH)).thenReturn(root + "/Groups");
    // the guard reads a user's personal drive as the Private folder of their home
    Node userHome = mock(Node.class);
    when(userHome.getPath()).thenReturn(root + "/Users/kept-inside-user");
    when(nodeHierarchyCreator.getUserNode(any(SessionProvider.class), eq(USER.getUserId()))).thenReturn(userHome);
    LinkManager linkManager = mock(LinkManager.class);
    when(linkManager.isLink(any())).thenAnswer(invocation -> ((Node) invocation.getArgument(0)).isNodeType("exo:symlink"));
    when(linkManager.getTarget(any(), anyBoolean())).thenAnswer(invocation -> {
      Session session = repository.getSystemSession(WORKSPACE);
      systemSessions.add(session);
      String targetId = ((Node) invocation.getArgument(0)).getProperty("exo:uuid").getString();
      return ((ExtendedSession) session).getNodeByIdentifier(targetId);
    });
    guard = new DocumentSpaceGuard(spaceService,
                                   spaceSecurityService,
                                   nodeHierarchyCreator,
                                   linkManager,
                                   mock(TrashService.class),
                                   repositoryService);
    storage = new JCRDocumentFileStorage(nodeHierarchyCreator,
                                         repositoryService,
                                         null,
                                         mock(IdentityManager.class),
                                         spaceService,
                                         mock(ListenerService.class),
                                         null,
                                         identityRegistry,
                                         null,
                                         bulkStorageActionService,
                                         null,
                                         mock(TrashStorage.class)) {
      @Override
      protected DocumentSpaceGuard getDocumentSpaceGuard() {
        return guard;
      }
    };
    ConversationState.setCurrent(new ConversationState(USER));
  }

  @AfterEach
  void tearDown() throws Exception {
    ConversationState.setCurrent(null);
    systemSessions.forEach(Session::logout);
    systemSessions.clear();
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      system.getItem(root).remove();
      system.save();
    } finally {
      system.logout();
    }
  }

  /**
   * Inside its space each operation passes the check, the allowing case of
   * every exit path: a copy into a sub-folder, a duplicate in its own folder,
   * a shortcut in another folder of the space, a document created from it
   * there. The shortcut is checked by the link it writes. The copy, the
   * duplicate and the template copy set a new file's {@code exo:title}, which
   * this repository defines only on the {@code exo:sortable} mixin: in
   * production ecms's {@code addNode} action gives every new node that mixin,
   * and this repository runs no such action, so their write fails after the
   * check, on that property. Each is asserted to fail there and only there,
   * past the check; the node each decides on is pinned in
   * {@link JCRDocumentFileStorageTest}. Mutants, one per path: its check given
   * no destination (every in-space operation refused).
   */
  @Test
  void eachOperationInsideItsSpacePassesTheCheck() throws Exception {
    assertFailsOnlyOnTheTitle(() -> storage.copyDocument(reportId, alphaSubId, USER));
    assertFailsOnlyOnTheTitle(() -> storage.duplicateDocument(0, reportId, null, USER));
    assertDoesNotThrow(() -> storage.createShortcut(reportId, alphaDocuments + "/other", USER.getUserId(), null));
    assertFailsOnlyOnTheTitle(() -> storage.createDocumentFromTemplateDocument(0, reportId, alphaSubId, "from-template", USER));

    assertTrue(exists(alphaDocuments + "/other/report.txt"), "the shortcut is made in the other folder");
  }

  /**
   * A protected document copied to another space or to a personal drive is
   * refused with the code, naming alpha and the document, and nothing is
   * added there. Mutant: the check removed (the copy is made).
   */
  @Test
  void aCopyOutOfAProtectedSpaceIsRefusedAndWritesNothing() throws Exception {
    assertRefused(() -> storage.copyDocument(reportId, betaDocumentsId, USER), DocumentSharingRefusedException.COPY_ACTION, reportId);
    assertRefused(() -> storage.copyDocument(reportId, privateFolderId, USER), DocumentSharingRefusedException.COPY_ACTION, reportId);

    assertFalse(exists(betaDocuments + "/report.txt"), "nothing is copied into the other space");
    assertFalse(exists(root + "/Users/kept-inside-user/Private/report.txt"), "nothing is copied into the personal drive");
  }

  /**
   * A copy given a folder shortcut of alpha as its destination is decided on
   * the shortcut's target, beta's drive: refused, nothing copied. The guard
   * follows the link (ecms pins it); this pins the storage handing it the
   * destination node. Mutant: the check removed.
   */
  @Test
  void aCopyIntoAFolderShortcutIsDecidedOnItsTarget() throws Exception {
    assertRefused(() -> storage.copyDocument(reportId, toBetaId, USER), DocumentSharingRefusedException.COPY_ACTION, reportId);

    assertFalse(exists(betaDocuments + "/report.txt"), "nothing is copied into the shortcut's target");
  }

  /**
   * A shortcut kept in beta to alpha's protected report is that report (D-13):
   * copied within beta, or duplicated in its own folder, it is refused, the
   * refusal naming the report. Mutants: the refusal naming the shortcut's own
   * identifier; the duplicate left unchecked.
   */
  @Test
  void aShortcutKeptOutsideItsTargetsSpaceIsNeitherCopiedNorDuplicatedThere() throws Exception {
    long betaChildren = childCount(betaDocuments);

    assertRefused(() -> storage.copyDocument(reportLinkId, betaDocumentsId, USER),
                  DocumentSharingRefusedException.COPY_ACTION,
                  reportId);
    assertRefused(() -> storage.duplicateDocument(0, reportLinkId, null, USER), DocumentSharingRefusedException.COPY_ACTION, reportId);

    assertEquals(betaChildren, childCount(betaDocuments), "no node is added to beta");
  }

  /**
   * A protected document moved to another space, or to a path that holds no
   * folder, is refused and stays where it is; moved inside its space it moves.
   * Mutants: the check removed; a destination that cannot be read taken as
   * inside.
   */
  @Test
  void aMoveLeavesAProtectedSpaceOnlyRefused() throws Exception {
    assertRefused(() -> storage.moveDocument(0, reportId, betaDocuments, USER, null), DocumentSharingRefusedException.MOVE_ACTION, reportId);
    assertRefused(() -> storage.moveDocument(0, reportId, betaDocuments + "/missing", USER, null),
                  DocumentSharingRefusedException.MOVE_ACTION,
                  reportId);
    assertTrue(exists(alphaDocuments + "/report.txt"), "the refused document stays");
    assertFalse(exists(betaDocuments + "/report.txt"), "nothing is moved into beta");

    assertDoesNotThrow(() -> storage.moveDocument(0, reportId, alphaDocuments + "/sub", USER, null));

    assertTrue(exists(alphaDocuments + "/sub/report.txt"), "a move inside the space is made");
  }

  /**
   * A shortcut kept in beta to alpha's report moves only into alpha: moved to
   * a personal drive it is refused, naming the report, and stays.
   */
  @Test
  void aShortcutKeptOutsideItsTargetsSpaceMovesOnlyIntoThatSpace() throws Exception {
    assertRefused(() -> storage.moveDocument(0, reportLinkId, root + "/Users/kept-inside-user/Private", USER, null),
                  DocumentSharingRefusedException.MOVE_ACTION,
                  reportId);

    assertTrue(exists(betaDocuments + "/report-link"), "the shortcut stays");
    assertDoesNotThrow(() -> storage.moveDocument(0, reportLinkId, alphaDocuments + "/sub", USER, null));

    assertTrue(exists(alphaDocuments + "/sub/report-link"), "into its target's space, the shortcut moves");
  }

  /**
   * A shortcut to alpha's report lying in the user's own personal drive moves
   * within that drive, into a sub-folder and back to its root (D-13's reach,
   * PO 481098): it gives nobody new access there. Mutant: the move decided by
   * the copy rule (the own-drive move refused).
   */
  @Test
  void aShortcutInTheUsersOwnDocumentsMovesWithinThem() throws Exception {
    String privateFolder = root + "/Users/kept-inside-user/Private";

    assertDoesNotThrow(() -> storage.moveDocument(0, privateReportLinkId, privateFolder + "/archive", USER, null));
    assertTrue(exists(privateFolder + "/archive/private-report-link"), "the shortcut moves into a sub-folder");

    assertDoesNotThrow(() -> storage.moveDocument(0, privateReportLinkId, privateFolder, USER, null));
    assertTrue(exists(privateFolder + "/private-report-link"), "the shortcut moves back to the drive's root");
  }

  /**
   * Out of the user's own documents that shortcut is decided as its target:
   * refused into beta, into another user's personal drive and into a folder
   * shortcut of the user's drive leading to beta, naming the report, and it
   * stays. The guard follows that folder shortcut to its target (ecms pins
   * it); this pins the storage handing it the node at the destination's path.
   * Mutant: the move's check removed.
   */
  @Test
  void aShortcutInTheUsersOwnDocumentsLeavesThemOnlyRefused() throws Exception {
    String privateFolder = root + "/Users/kept-inside-user/Private";

    assertRefused(() -> storage.moveDocument(0, privateReportLinkId, betaDocuments, USER, null),
                  DocumentSharingRefusedException.MOVE_ACTION,
                  reportId);
    assertRefused(() -> storage.moveDocument(0, privateReportLinkId, root + "/Users/other-user/Private", USER, null),
                  DocumentSharingRefusedException.MOVE_ACTION,
                  reportId);
    assertRefused(() -> storage.moveDocument(0, privateReportLinkId, privateFolder + "/private-to-beta", USER, null),
                  DocumentSharingRefusedException.MOVE_ACTION,
                  reportId);

    assertTrue(exists(privateFolder + "/private-report-link"), "the shortcut stays");
  }

  /**
   * Copying that shortcut stays refused, within the user's own documents
   * too: only a move keeps it there. Mutant: the copy decided by the move
   * rule.
   */
  @Test
  void aShortcutInTheUsersOwnDocumentsIsNotCopiedWithinThem() throws Exception {
    String archive = root + "/Users/kept-inside-user/Private/archive";
    String archiveId;
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      archiveId = id((Node) system.getItem(archive));
    } finally {
      system.logout();
    }

    assertRefused(() -> storage.copyDocument(privateReportLinkId, archiveId, USER), DocumentSharingRefusedException.COPY_ACTION, reportId);

    assertFalse(exists(archive + "/private-report-link"), "nothing is copied");
  }

  /**
   * No shortcut to a protected document is made outside its space, from the
   * document or from a shortcut to it. Mutant: the check removed (the link is
   * added).
   */
  @Test
  void aShortcutToAProtectedDocumentIsNotMadeOutsideItsSpace() throws Exception {
    assertRefused(() -> storage.createShortcut(reportId, root + "/Users/kept-inside-user/Private", USER.getUserId(), null),
                  DocumentSharingRefusedException.CREATE_SHORTCUT_ACTION,
                  reportId);
    assertRefused(() -> storage.createShortcut(reportLinkId, betaDocuments, USER.getUserId(), "keepBoth"),
                  DocumentSharingRefusedException.CREATE_SHORTCUT_ACTION,
                  reportId);

    assertFalse(exists(root + "/Users/kept-inside-user/Private/report.txt"), "no link is added");
    assertFalse(exists(betaDocuments + "/report.txt"), "no link is added in beta");
  }

  /**
   * A document created from a protected template outside the template's space
   * is refused (row #5, the template copy): the template itself, a shortcut to it in beta,
   * and a folder shortcut of alpha whose target is beta as the destination.
   * Nothing is created. Mutant: the check removed.
   */
  @Test
  void aTemplateCopyOutOfAProtectedSpaceIsRefused() throws Exception {
    long betaChildren = childCount(betaDocuments);

    assertRefused(() -> storage.createDocumentFromTemplateDocument(0, reportId, betaDocumentsId, "copy", USER),
                  DocumentSharingRefusedException.CREATE_FROM_TEMPLATE_ACTION,
                  reportId);
    assertRefused(() -> storage.createDocumentFromTemplateDocument(0, reportLinkId, betaDocumentsId, "copy", USER),
                  DocumentSharingRefusedException.CREATE_FROM_TEMPLATE_ACTION,
                  reportId);
    assertRefused(() -> storage.createDocumentFromTemplateDocument(0, reportId, toBetaId, "copy", USER),
                  DocumentSharingRefusedException.CREATE_FROM_TEMPLATE_ACTION,
                  reportId);

    assertEquals(betaChildren, childCount(betaDocuments), "no document is created in beta");
  }

  /**
   * The decision a tool asks before writing a document's content elsewhere
   * (row #20): out of alpha, refused, a folder shortcut deciding as its
   * target; inside alpha, from beta into alpha and from beta into a personal
   * drive, allowed. Mutant: the check removed.
   */
  @Test
  void aCopyIntoAFolderIsDecidedWithoutWriting() {
    assertRefused(() -> storage.checkCanCopyInto(reportId, betaDocumentsId, USER, "convert"), "convert", reportId);
    assertRefused(() -> storage.checkCanCopyInto(reportId, toBetaId, USER, "convert"), "convert", reportId);
    assertRefused(() -> storage.checkCanCopyInto(reportId, privateFolderId, USER, "convert"), "convert", reportId);

    assertDoesNotThrow(() -> storage.checkCanCopyInto(reportId, alphaSubId, USER, "convert"));
    assertDoesNotThrow(() -> storage.checkCanCopyInto(memoId, alphaSubId, USER, "convert"));
    assertDoesNotThrow(() -> storage.checkCanCopyInto(memoId, privateFolderId, USER, "convert"));
  }

  /**
   * A space whose settings cannot be read keeps its documents inside: with
   * alpha's setting off but its settings read failing, a copy out of it is
   * refused.
   */
  @Test
  void aSpaceWhoseSettingsCannotBeReadKeepsItsDocumentsInside() throws Exception {
    when(spaceSecurityService.isDocumentsKeptInside(alphaSettings)).thenReturn(false);
    Executable copyOut = () -> storage.checkCanCopyInto(reportId, betaDocumentsId, USER, "convert");
    assertDoesNotThrow(copyOut, "the fixture: alpha's setting off");
    when(spaceSecurityService.getSettings(ALPHA_ID)).thenThrow(new IllegalStateException("unreadable"));

    assertRefused(() -> storage.checkCanCopyInto(reportId, betaDocumentsId, USER, "convert"), "convert", reportId);
  }

  /** A platform administrator is refused like any user. */
  @Test
  void anAdministratorIsNotExempt() throws Exception {
    ConversationState.setCurrent(new ConversationState(ADMIN));

    assertRefused(() -> storage.copyDocument(reportId, betaDocumentsId, ADMIN), DocumentSharingRefusedException.COPY_ACTION, reportId);

    assertFalse(exists(betaDocuments + "/report.txt"), "nothing is copied");
  }

  /**
   * A user who cannot read the protected document gets the method's own
   * answer, never the refusal's code, which would tell the document exists in
   * a protected space.
   */
  @Test
  void aUserWhoCannotReadTheDocumentGetsNoRefusalCode() {
    ConversationState.setCurrent(new ConversationState(OUTSIDER));

    assertThrows(ObjectNotFoundException.class, () -> storage.copyDocument(reportId, betaDocumentsId, OUTSIDER));
    assertThrows(ObjectNotFoundException.class, () -> storage.checkCanCopyInto(reportId, betaDocumentsId, OUTSIDER, "convert"));
  }

  /**
   * A read of a protected space's document is decided on its stored media
   * type (D-18): the browser preview's display serves an image, a video and an
   * audio file, refuses anything else; an image read serves an image only; a
   * download refuses everything. Each refusal carries the download code, alpha
   * and the document. Another space's document is not decided. Mutants: the
   * type filter removed; the download read as a display; the image read as a
   * display.
   */
  @Test
  void aReadOfAProtectedDocumentServesOnlyWhatTheBrowserDisplays() throws Exception {
    String image = addFileIn(alphaDocuments, "photo.png", "image/png");
    String video = addFileIn(alphaDocuments, "clip.mp4", "video/mp4");
    String audio = addFileIn(alphaDocuments, "song.mp3", "audio/mpeg");
    String upperCaseImage = addFileIn(alphaDocuments, "scan.PNG", "IMAGE/PNG");

    for (String served : List.of(image, video, audio, upperCaseImage)) {
      assertTrue(storage.checkContentRead(served, USER.getUserId(), ContentReadKind.DISPLAY), served);
      assertDownloadRefused(() -> storage.checkContentRead(served, USER.getUserId(), ContentReadKind.DOWNLOAD), served);
    }
    assertDownloadRefused(() -> storage.checkContentRead(reportId, USER.getUserId(), ContentReadKind.DISPLAY), reportId);
    assertTrue(storage.checkContentRead(image, USER.getUserId(), ContentReadKind.IMAGE));
    assertDownloadRefused(() -> storage.checkContentRead(video, USER.getUserId(), ContentReadKind.IMAGE), video);
    assertDownloadRefused(() -> storage.checkContentRead(reportId, USER.getUserId(), ContentReadKind.IMAGE), reportId);

    for (ContentReadKind kind : ContentReadKind.values()) {
      assertFalse(storage.checkContentRead(memoId, USER.getUserId(), kind), kind.name());
    }
  }

  /**
   * A shortcut is read as its target (D-13): a shortcut in the user's own
   * drive to alpha's text file is refused, naming the target, and one to
   * alpha's image is served under the setting. Mutant: the shortcut decided by
   * its own drive.
   */
  @Test
  void aReadThroughAShortcutIsDecidedAsItsTarget() throws Exception {
    assertDownloadRefused(() -> storage.checkContentRead(privateReportLinkId, USER.getUserId(), ContentReadKind.DISPLAY),
                          reportId);
    String image = addFileIn(alphaDocuments, "photo.png", "image/png");
    String imageLink = addLinkIn(root + "/Users/kept-inside-user/Private", "photo-link", image);

    assertTrue(storage.checkContentRead(imageLink, USER.getUserId(), ContentReadKind.DISPLAY));
    assertDownloadRefused(() -> storage.checkContentRead(imageLink, USER.getUserId(), ContentReadKind.DOWNLOAD), image);
  }

  /**
   * Nobody is exempt, a platform administrator included; a user who reads
   * nothing of the document gets no decision, never the code, which would tell
   * the document lies in a protected space; a space whose settings cannot be
   * read refuses. Mutants: the administrator exempted; the code answered to
   * the outsider; the unreadable setting served.
   */
  @Test
  void aReadIsRefusedToAnAdministratorAndNeverToAnOutsider() throws Exception {
    ConversationState.setCurrent(new ConversationState(ADMIN));
    assertDownloadRefused(() -> storage.checkContentRead(reportId, ADMIN.getUserId(), ContentReadKind.DISPLAY), reportId);

    ConversationState.setCurrent(new ConversationState(OUTSIDER));
    assertFalse(storage.checkContentRead(reportId, OUTSIDER.getUserId(), ContentReadKind.DOWNLOAD));

    ConversationState.setCurrent(new ConversationState(USER));
    when(spaceSecurityService.getSettings(BETA_ID)).thenThrow(new IllegalStateException("unreadable"));
    assertDownloadRefused(() -> storage.checkContentRead(memoId, USER.getUserId(), ContentReadKind.DOWNLOAD), memoId, BETA_ID);
  }

  /**
   * A bulk download whose selection holds a document of alpha, or a shortcut
   * to one, is refused before it starts: no action is executed. A selection of
   * beta's documents starts, recording each one's space for its fetch, and
   * hands its walk a check of its own. A selection the user reads nothing of
   * is not found, never refused. Mutants: the selection not decided; a
   * shortcut decided by its own drive; nothing recorded; the walk given no
   * check.
   */
  @Test
  @SuppressWarnings("unchecked")
  void aBulkDownloadOfAProtectedDocumentIsRefusedBeforeItStarts() throws Exception {
    assertDownloadRefused(() -> storage.downloadDocuments(1, List.of(fileNode(memoId), fileNode(reportId)), USER, 9L), reportId);
    assertDownloadRefused(() -> storage.downloadDocuments(2, List.of(fileNode(privateReportLinkId)), USER, 9L), reportId);
    verify(bulkStorageActionService, never()).executeBulkAction(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyLong());

    storage.downloadDocuments(3, List.of(fileNode(memoId)), USER, 9L);

    ArgumentCaptor<ActionData> action = ArgumentCaptor.forClass(ActionData.class);
    ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
    verify(bulkStorageActionService).executeBulkAction(any(), any(), any(), any(), any(), any(), action.capture(), any(), params.capture(), eq(9L));
    assertEquals(Map.of(memoId, BETA_ID), action.getValue().getReadSpaces());
    assertTrue(params.getValue().get(ActionThread.DOWNLOAD_SPACE_CHECK) instanceof DownloadSpaceCheck);

    ConversationState.setCurrent(new ConversationState(OUTSIDER));
    assertThrows(ObjectNotFoundException.class, () -> storage.downloadDocuments(4, List.of(fileNode(reportId)), OUTSIDER, 9L));
  }

  /**
   * A platform administrator's bulk download of a protected document is
   * refused before it starts, as anybody's (TR-N1). Mutant: the administrator
   * exempted.
   */
  @Test
  void aBulkDownloadOfAProtectedDocumentIsRefusedToAnAdministrator() throws Exception {
    ConversationState.setCurrent(new ConversationState(ADMIN));

    assertDownloadRefused(() -> storage.downloadDocuments(5, List.of(fileNode(reportId)), ADMIN, 9L), reportId);

    verify(bulkStorageActionService, never()).executeBulkAction(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyLong());
  }

  /**
   * A selection of the folder holding the spaces' drives, or of a folder above
   * it, lies in no space's drive, and its walk would copy every drive the user
   * reads there: it is refused before it starts while one of them keeps its
   * documents inside, naming that space and its drive, to a platform
   * administrator as to anybody, and starts once none does, each drive
   * recorded with its space for the fetch. Mutants: the drives held not
   * decided; such a folder refused whatever the spaces' settings; a folder
   * above the spaces root not taken for one holding them.
   */
  @Test
  @SuppressWarnings("unchecked")
  void aBulkDownloadOfTheFolderHoldingTheSpacesDrivesIsDecidedByEachDrive() throws Exception {
    String spacesId = idAt(root + "/Groups/spaces");
    String groupsId = idAt(root + "/Groups");
    String alphaDriveId = idAt(root + "/Groups/spaces/alpha");
    String betaDriveId = idAt(root + "/Groups/spaces/beta");
    ConversationState.setCurrent(new ConversationState(ADMIN));

    assertDownloadRefused(() -> storage.downloadDocuments(6, List.of(fileNode(spacesId)), ADMIN, 9L), alphaDriveId);
    assertDownloadRefused(() -> storage.downloadDocuments(7, List.of(fileNode(groupsId)), ADMIN, 9L), alphaDriveId);
    verify(bulkStorageActionService, never()).executeBulkAction(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyLong());

    when(spaceSecurityService.isDocumentsKeptInside(alphaSettings)).thenReturn(false);
    storage.downloadDocuments(8, List.of(fileNode(spacesId)), ADMIN, 9L);

    ArgumentCaptor<ActionData> action = ArgumentCaptor.forClass(ActionData.class);
    verify(bulkStorageActionService).executeBulkAction(any(), any(), any(), any(), any(), any(), action.capture(), any(), any(), eq(9L));
    assertEquals(Map.of(alphaDriveId, ALPHA_ID, betaDriveId, BETA_ID), action.getValue().getReadSpaces());
  }

  /**
   * The check a download runs on each node its start selects and on each
   * shortcut target its walk follows: the spaces root and every folder above
   * it are decided by each space's drive under the spaces root, refused as
   * alpha's drive while alpha keeps its documents inside, passing once it does
   * not, each drive recorded; alpha's drive is refused as alpha's; beta's
   * drive, a personal folder, and a folder whose path begins the spaces
   * root's without holding it pass, each recorded with its space, 0 for none.
   * Mutants: the drives held not decided; a folder above the spaces root not
   * taken for one holding them; a path that begins the spaces root's taken for
   * a folder above it; nothing recorded.
   */
  @Test
  void aDownloadsCheckDecidesAFolderHoldingTheSpacesDrivesByEachDrive() throws Exception {
    Map<String, Long> readSpaces = new HashMap<>();
    DownloadSpaceCheck check = new DownloadSpaceCheck(guard, root + "/Groups/spaces", readSpaces);
    Session system = repository.getSystemSession(WORKSPACE);
    systemSessions.add(system);
    Node spaces = (Node) system.getItem(root + "/Groups/spaces");
    Node groups = (Node) system.getItem(root + "/Groups");
    Node fixtureRoot = (Node) system.getItem(root);
    Node spacesPrefix = ((Node) system.getItem(root + "/Groups")).addNode("spa", "nt:folder");
    system.save();
    String alphaDriveId = id((Node) system.getItem(root + "/Groups/spaces/alpha"));
    String betaDriveId = id((Node) system.getItem(root + "/Groups/spaces/beta"));
    List<Node> holding = List.of(spaces, groups, fixtureRoot, system.getRootNode());

    for (Node folder : holding) {
      DocumentSharingRefusedException refusal = check.check(folder);
      assertNotNull(refusal, folder.getPath());
      assertEquals(ALPHA_ID, refusal.getSpaceId(), folder.getPath());
      assertEquals(alphaDriveId, refusal.getDocumentId(), folder.getPath());
    }
    DocumentSharingRefusedException alphaRefusal = check.check((Node) system.getItem(alphaDocuments));
    assertNotNull(alphaRefusal);
    assertEquals(ALPHA_ID, alphaRefusal.getSpaceId());
    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, alphaRefusal.getMessageCode());
    assertNull(check.check((Node) system.getItem(betaDocuments)));
    assertNull(check.check(spacesPrefix));
    assertNull(check.check(((ExtendedSession) system).getNodeByIdentifier(privateFolderId)));
    assertEquals(BETA_ID, readSpaces.get(betaDocumentsId));
    assertEquals(0L, readSpaces.get(id(spacesPrefix)));
    assertEquals(0L, readSpaces.get(privateFolderId));

    when(spaceSecurityService.isDocumentsKeptInside(alphaSettings)).thenReturn(false);
    readSpaces.clear();
    DownloadSpaceCheck unprotected = new DownloadSpaceCheck(guard, root + "/Groups/spaces", readSpaces);
    for (Node folder : holding) {
      assertNull(unprotected.check(folder), folder.getPath());
    }
    assertEquals(Map.of(alphaDriveId, ALPHA_ID, betaDriveId, BETA_ID), readSpaces);
  }

  /**
   * The walk decides a node it enters only where it may lie in another space
   * than the folder it came from: a space's drive, refused as alpha's or
   * passing and recorded as beta's; a version, decided by the document it
   * versions; any other folder or document is left to the decision of the
   * folder above it, neither decided nor recorded. Mutants: a drive not
   * decided; a version not decided; every node decided.
   */
  @Test
  void aDownloadsWalkDecidesTheDrivesAndVersionsItEnters() throws Exception {
    Map<String, Long> readSpaces = new HashMap<>();
    DownloadSpaceCheck check = new DownloadSpaceCheck(guard, root + "/Groups/spaces", readSpaces);
    Session system = repository.getSystemSession(WORKSPACE);
    systemSessions.add(system);
    Node alphaDrive = (Node) system.getItem(root + "/Groups/spaces/alpha");
    Node betaDrive = (Node) system.getItem(root + "/Groups/spaces/beta");
    Node report = ((ExtendedSession) system).getNodeByIdentifier(reportId);
    report.addMixin("mix:versionable");
    system.save();
    Node reportVersion = report.checkin().getNode("jcr:frozenNode");
    report.checkout();

    DocumentSharingRefusedException driveRefusal = check.checkEntered(alphaDrive);
    assertNotNull(driveRefusal);
    assertEquals(ALPHA_ID, driveRefusal.getSpaceId());
    assertEquals(id(alphaDrive), driveRefusal.getDocumentId());
    DocumentSharingRefusedException versionRefusal = check.checkEntered(reportVersion);
    assertNotNull(versionRefusal);
    assertEquals(ALPHA_ID, versionRefusal.getSpaceId());
    assertNull(check.checkEntered(betaDrive));
    assertEquals(BETA_ID, readSpaces.get(id(betaDrive)));

    readSpaces.clear();
    assertNull(check.checkEntered((Node) system.getItem(alphaDocuments)));
    assertNull(check.checkEntered(((ExtendedSession) system).getNodeByIdentifier(alphaSubId)));
    assertNull(check.checkEntered(report));
    assertTrue(readSpaces.isEmpty(), readSpaces.toString());
  }

  /**
   * The fetch decides again the documents its download recorded, on settings read
   * now: the space each one lay in when recorded, and the space it lies in now.
   * beta's memo is served while beta lets its documents go; refused once beta
   * keeps them inside; a document recorded outside any space that now lies in
   * alpha is refused; one deleted since is decided by its recorded space, and
   * a recorded space that no longer exists refuses. Each refusal names the
   * document decided, a selected shortcut's target. A refused fetch deletes the
   * archive and forgets the download. Mutants: no re-check; only the recorded
   * spaces re-checked; only the current ones; the document left out of the
   * refusal; a shortcut named by its own identifier.
   */
  @Test
  void aFetchDecidesAgainEveryDocumentItsDownloadRecorded() throws Exception {
    java.nio.file.Path served = archive();
    ActionData memoDownload = endedDownload(10, served, Map.of(memoId, BETA_ID));
    assertEquals(served, storage.takeDownloadArchive(10, USER.getUserId()));
    verify(bulkStorageActionService).removeActionData(memoDownload);

    when(spaceSecurityService.isDocumentsKeptInside(any())).thenReturn(true);
    java.nio.file.Path refused = archive();
    ActionData refusedDownload = endedDownload(11, refused, Map.of(memoId, BETA_ID));
    assertDownloadRefused(() -> storage.takeDownloadArchive(11, USER.getUserId()), memoId, BETA_ID);
    assertFalse(java.nio.file.Files.exists(refused), "the refused archive is deleted");
    verify(bulkStorageActionService).removeActionData(refusedDownload);
    when(spaceSecurityService.isDocumentsKeptInside(any())).thenReturn(false);
    when(spaceSecurityService.isDocumentsKeptInside(alphaSettings)).thenReturn(true);

    endedDownload(12, archive(), Map.of(reportId, 0L));
    assertDownloadRefused(() -> storage.takeDownloadArchive(12, USER.getUserId()), reportId);

    endedDownload(15, archive(), Map.of(privateReportLinkId, ALPHA_ID));
    assertDownloadRefused(() -> storage.takeDownloadArchive(15, USER.getUserId()), reportId);

    endedDownload(13, archive(), Map.of("gone-document", ALPHA_ID));
    assertDownloadRefused(() -> storage.takeDownloadArchive(13, USER.getUserId()), "gone-document");

    endedDownload(14, archive(), Map.of("gone-document", 99L));
    assertDownloadRefused(() -> storage.takeDownloadArchive(14, USER.getUserId()), "gone-document", 99L);
  }

  private ActionData endedDownload(int actionId, java.nio.file.Path archive, Map<String, Long> readSpaces) {
    ActionData actionData = new ActionData();
    actionData.setActionId(String.valueOf(actionId));
    actionData.setActionType(ActionType.DOWNLOAD.name());
    actionData.setStatus(ActionStatus.DONE_SUCCESSFULLY.name());
    actionData.setIdentity(USER);
    actionData.setDownloadZipPath(archive.toString());
    actionData.getReadSpaces().putAll(readSpaces);
    actionData.setEnded(true);
    when(bulkStorageActionService.getActionData(String.valueOf(actionId), USER.getUserId())).thenReturn(actionData);
    return actionData;
  }

  private static java.nio.file.Path archive() throws Exception {
    java.nio.file.Path archive = java.nio.file.Files.createTempFile("downloadzip", ".zip");
    archive.toFile().deleteOnExit();
    return archive;
  }

  private static FileNode fileNode(String id) {
    FileNode node = new FileNode();
    node.setId(id);
    return node;
  }

  private static void assertDownloadRefused(Executable call, String documentId) {
    assertDownloadRefused(call, documentId, ALPHA_ID);
  }

  private static void assertDownloadRefused(Executable call, String documentId, long spaceId) {
    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class, call);
    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, refusal.getMessageCode());
    assertEquals(spaceId, refusal.getSpaceId(), "the space keeping the document inside");
    assertEquals(documentId, refusal.getDocumentId(), "the document decided, a shortcut's target");
    assertEquals(DocumentSharingRefusedException.DOWNLOAD_ACTION, refusal.getAction());
  }

  private static String addFileIn(String folderPath, String name, String mimeType) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      Node file = addFile((Node) system.getItem(folderPath), name);
      file.getNode("jcr:content").setProperty("jcr:mimeType", mimeType);
      system.save();
      return id(file);
    } finally {
      system.logout();
    }
  }

  private static String addLinkIn(String folderPath, String name, String targetId) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      Node link = addLink((Node) system.getItem(folderPath), name, ((ExtendedSession) system).getNodeByIdentifier(targetId));
      system.save();
      return id(link);
    } finally {
      system.logout();
    }
  }

  /**
   * Runs an operation that, past the check, sets a new file's
   * {@code exo:title}: it must fail on that property, which shows the check
   * let it through, and on nothing else.
   */
  private static void assertFailsOnlyOnTheTitle(Executable call) {
    Throwable thrown = assertThrows(Throwable.class, call);
    if (thrown instanceof DocumentSharingRefusedException refusal) {
      fail("refused inside its space: " + refusal.getAction());
    }
    for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
      if (cause instanceof ConstraintViolationException && String.valueOf(cause.getMessage()).contains("title")) {
        return;
      }
    }
    fail("failed before the write of the file's title: " + thrown);
  }

  private static void assertRefused(Executable call, String action, String documentId) {
    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class, call);
    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT, refusal.getMessageCode());
    assertEquals(ALPHA_ID, refusal.getSpaceId(), "the space keeping the document inside");
    assertEquals(documentId, refusal.getDocumentId(), "the document decided, a shortcut's target");
    assertEquals(action, refusal.getAction());
  }

  private static Node addFile(Node folder, String name) throws Exception {
    Node file = folder.addNode(name, "nt:file");
    Node content = file.addNode("jcr:content", "nt:resource");
    content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
    content.setProperty("jcr:mimeType", "text/plain");
    content.setProperty("jcr:lastModified", Calendar.getInstance());
    return file;
  }

  private static Node addLink(Node folder, String name, Node target) throws Exception {
    Node link = folder.addNode(name, "exo:symlink");
    link.setProperty("exo:workspace", WORKSPACE);
    link.setProperty("exo:uuid", id(target));
    return link;
  }

  private static String id(Node node) throws Exception {
    return ((ExtendedNode) node).getIdentifier();
  }

  private static String idAt(String path) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      return id((Node) system.getItem(path));
    } finally {
      system.logout();
    }
  }

  private static Space space(String id, String groupId) {
    Space space = new Space();
    space.setId(id);
    space.setGroupId(groupId);
    return space;
  }

  private static boolean exists(String path) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      return system.itemExists(path);
    } finally {
      system.logout();
    }
  }

  private static long childCount(String path) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      return ((Node) system.getItem(path)).getNodes().getSize();
    } finally {
      system.logout();
    }
  }
}
