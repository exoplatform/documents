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
package org.exoplatform.documents.storage.jcr.webdav.plugin;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.Session;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.storage.jcr.JcrAclRepository;
import org.exoplatform.documents.webdav.model.WebDavException;
import org.exoplatform.services.cms.BasePath;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.link.LinkManager;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.UserSessions;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.social.space.security.model.SpaceSecuritySettings;
import io.meeds.social.space.security.service.SpaceSecurityService;

/**
 * {@link WebdavReadCommandHandler#checkKeptInside} on a real repository, read
 * with the user's own session: which node a WebDAV path reaches, what the
 * repository reports as its path, what the user reads. The WebDAV paths'
 * resolution is stubbed ({@link PathCommandHandler#resolveToJcrPath} has its
 * own tests), so a stubbed path may carry a '..' or a decoded '/'. A
 * Destination header can carry them, so the Destination pins guard a case a
 * client reaches. A request path cannot: the WAR's StrictHttpFirewall refuses
 * a path that is not normalized and the encoded forms of '/', '%' and '.', so
 * the request-path pins guard a case unreachable today, as each says. A
 * shortcut is a file the mocked {@link LinkManager} reads as a link, as
 * ecms's {@code exo:symlink} would be.
 */
class WebdavReadCommandHandlerKeptInsideTest {

  private static final String         WORKSPACE   = JcrAclRepository.WORKSPACE;

  private static final String[]       EVERY_RIGHT = PermissionType.ALL;

  private static final String         CODE        = DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT;

  /** A member of "team", which keeps its documents inside, and of "other", which does not */
  private static final Identity       JOHN        = new Identity("john",
                                                                 List.of(new MembershipEntry("/spaces/team", "member"),
                                                                         new MembershipEntry("/spaces/other", "member")));

  /** A platform administrator who is a member of "team" */
  private static final Identity       ADMIN       = new Identity("root",
                                                                 List.of(new MembershipEntry("/spaces/team", "member"),
                                                                         new MembershipEntry("/platform/administrators",
                                                                                             "*")));

  private static ManageableRepository repository;

  private String                      root;

  private Map<String, String>         webDavPaths;

  private Map<String, String>         links;

  private PathCommandHandler          pathCommandHandler;

  private SpaceSecurityService        spaceSecurityService;

  private SpaceSecuritySettings       keptInside;

  private SpaceSecuritySettings       free;

  private WebdavReadCommandHandler    handler;

  private Session                     session;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repository = JcrAclRepository.start();
  }

  @BeforeEach
  void setUp() throws Exception {
    root = "/w" + UUID.randomUUID().toString().replace("-", "");
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      Node rootNode = system.getRootNode().addNode(root.substring(1), "nt:unstructured");
      Node privateFolder = folder(rootNode.addNode("Users", "nt:folder").addNode("john", "nt:folder"), "Private", "john");
      file(privateFolder, "report.txt");
      file(privateFolder, "shortcut.txt");
      file(privateFolder, "gone.txt");
      file(privateFolder, "teamFolder");
      file(privateFolder, "otherFolder");
      privateFolder.addNode("archive", "nt:folder");
      ExtendedNode maryFolder = (ExtendedNode) rootNode.getNode("Users").addNode("mary", "nt:folder").addNode("Private", "nt:folder");
      maryFolder.addMixin("exo:privilegeable");
      maryFolder.setPermissions(Map.of("mary", EVERY_RIGHT, "john", EVERY_RIGHT));
      file(maryFolder, "maryLink.txt");
      Node spaces = rootNode.addNode("Groups", "nt:folder").addNode("spaces", "nt:folder");
      Node team = folder(spaces.addNode("team", "nt:folder"), "Documents", "*:/spaces/team");
      Node teamFolder = team.addNode("folder", "nt:folder");
      file(teamFolder, "plan.txt");
      ExtendedNode hidden = (ExtendedNode) file(teamFolder, "hidden.txt");
      hidden.addMixin("exo:privilegeable");
      hidden.setPermissions(Map.of("mary", EVERY_RIGHT));
      file(team, "outside.txt");
      file(team, "outsideFolder");
      Node other = folder(spaces.addNode("other", "nt:folder"), "Documents", "*:/spaces/other");
      file(other, "doc.txt");
      file(other, "link.txt");
      file(folder(spaces.addNode("secret", "nt:folder"), "Documents", "*:/spaces/secret"), "x.txt");
      system.save();
    } finally {
      system.logout();
    }

    webDavPaths = new HashMap<>();
    webDavPaths.put("/john (5)", root + "/Users/john/Private");
    webDavPaths.put("/john (5)/report.txt", root + "/Users/john/Private/report.txt");
    webDavPaths.put("/john (5)/shortcut.txt", root + "/Users/john/Private/shortcut.txt");
    webDavPaths.put("/john (5)/gone.txt", root + "/Users/john/Private/gone.txt");
    webDavPaths.put("/john (5)/teamFolder", root + "/Users/john/Private/teamFolder");
    webDavPaths.put("/john (5)/otherFolder", root + "/Users/john/Private/otherFolder");
    webDavPaths.put("/john (5)/archive", root + "/Users/john/Private/archive");
    webDavPaths.put("/john (5)/../../../Groups/spaces/other/Documents/link.txt",
                    root + "/Users/john/Private/../../../Groups/spaces/other/Documents/link.txt");
    // a segment the client sent as %252F, decoded once by the plugin and once more by the resolver
    webDavPaths.put("/john (5)/archive%2F..%2F..%2F..%2F..%2FGroups%2Fspaces%2Fother%2FDocuments%2Flink.txt",
                    root + "/Users/john/Private/archive/../../../../Groups/spaces/other/Documents/link.txt");
    webDavPaths.put("/john (5)/archive%2F..%2F..%2F..%2F..%2FGroups%2Fspaces%2Fother%2FDocuments",
                    root + "/Users/john/Private/archive/../../../../Groups/spaces/other/Documents");
    webDavPaths.put("/mary (6)", root + "/Users/mary/Private");
    webDavPaths.put("/mary (6)/maryLink.txt", root + "/Users/mary/Private/maryLink.txt");
    webDavPaths.put("/other (2)/link.txt", root + "/Groups/spaces/other/Documents/link.txt");
    webDavPaths.put("/john (5)/../../../Groups/spaces/team/Documents",
                    root + "/Users/john/Private/../../../Groups/spaces/team/Documents");
    webDavPaths.put("/team (1)", root + "/Groups/spaces/team/Documents");
    webDavPaths.put("/team (1)/folder", root + "/Groups/spaces/team/Documents/folder");
    webDavPaths.put("/team (1)/folder/plan.txt", root + "/Groups/spaces/team/Documents/folder/plan.txt");
    webDavPaths.put("/team (1)/folder/hidden.txt", root + "/Groups/spaces/team/Documents/folder/hidden.txt");
    webDavPaths.put("/team (1)/outside.txt", root + "/Groups/spaces/team/Documents/outside.txt");
    webDavPaths.put("/team (1)/outsideFolder", root + "/Groups/spaces/team/Documents/outsideFolder");
    webDavPaths.put("/other (2)", root + "/Groups/spaces/other/Documents");
    webDavPaths.put("/other (2)/doc.txt", root + "/Groups/spaces/other/Documents/doc.txt");
    webDavPaths.put("/secret (3)", root + "/Groups/spaces/secret/Documents");
    webDavPaths.put("/secret (3)/x.txt", root + "/Groups/spaces/secret/Documents/x.txt");
    // the drive list, a path naming no drive, resolves to the repository's root, as PathCommandHandler answers it
    webDavPaths.put("/", "/");
    pathCommandHandler = mock(PathCommandHandler.class);
    // the drive's identity id, as the first segment's "(<id>)" gives it
    when(pathCommandHandler.getIdentityIdFromWebDavPath(anyString())).thenAnswer(invocation -> {
      String path = invocation.getArgument(0);
      return StringUtils.isBlank(path) || "/".equals(path) ? null
                                                         : Long.valueOf(StringUtils.substringBetween(path, "(", ")"));
    });
    when(pathCommandHandler.getIdentityBaseJcrPath(5L)).thenReturn(root + "/Users/john/Private");
    when(pathCommandHandler.getIdentityBaseJcrPath(6L)).thenReturn(root + "/Users/mary/Private");
    when(pathCommandHandler.getIdentityBaseJcrPath(2L)).thenReturn(root + "/Groups/spaces/other/Documents");
    when(pathCommandHandler.resolveToJcrPath(any(), anyString())).thenAnswer(invocation -> {
      String jcrPath = webDavPaths.get(invocation.getArgument(1, String.class));
      if (jcrPath == null) {
        throw new WebDavException(404, "missing");
      }
      return jcrPath;
    });

    links = new HashMap<>();
    links.put(root + "/Users/john/Private/shortcut.txt", root + "/Groups/spaces/team/Documents/folder/plan.txt");
    links.put(root + "/Users/john/Private/gone.txt", null);
    links.put(root + "/Users/john/Private/teamFolder", root + "/Groups/spaces/team/Documents/folder");
    links.put(root + "/Users/john/Private/otherFolder", root + "/Groups/spaces/other/Documents");
    links.put(root + "/Groups/spaces/team/Documents/outside.txt", root + "/Users/john/Private/report.txt");
    links.put(root + "/Groups/spaces/other/Documents/link.txt", root + "/Groups/spaces/team/Documents/folder/plan.txt");
    links.put(root + "/Groups/spaces/team/Documents/outsideFolder", root + "/Users/john/Private/archive");
    links.put(root + "/Users/mary/Private/maryLink.txt", root + "/Groups/spaces/team/Documents/folder/plan.txt");
    LinkManager linkManager = mock(LinkManager.class);
    when(linkManager.isLink(any())).thenAnswer(invocation -> links.containsKey(invocation.getArgument(0, Node.class)
                                                                                         .getPath()));
    when(linkManager.getTarget(any(), anyBoolean())).thenAnswer(invocation -> {
      String target = links.get(invocation.getArgument(0, Node.class).getPath());
      if (target == null) {
        throw new ItemNotFoundException("gone");
      }
      return repository.getSystemSession(WORKSPACE).getItem(target);
    });

    SpaceService spaceService = mock(SpaceService.class);
    when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(space("1", "team"));
    when(spaceService.getSpaceByGroupId("/spaces/other")).thenReturn(space("2", "other"));
    when(spaceService.getSpaceByGroupId("/spaces/secret")).thenReturn(space("3", "secret"));
    spaceSecurityService = mock(SpaceSecurityService.class);
    keptInside = mock(SpaceSecuritySettings.class);
    free = mock(SpaceSecuritySettings.class);
    when(spaceSecurityService.isDocumentsKeptInside(keptInside)).thenReturn(true);
    when(spaceSecurityService.getSettings(1L)).thenReturn(keptInside);
    when(spaceSecurityService.getSettings(2L)).thenReturn(free);
    when(spaceSecurityService.getSettings(3L)).thenReturn(keptInside);
    NodeHierarchyCreator nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
    when(nodeHierarchyCreator.getJcrPath(BasePath.CMS_GROUPS_PATH)).thenReturn(root + "/Groups");
    // the guard reads a user's personal drive as the Private folder of their home
    Node johnHome = mock(Node.class);
    when(johnHome.getPath()).thenReturn(root + "/Users/john");
    when(nodeHierarchyCreator.getUserNode(any(SessionProvider.class), eq("john"))).thenReturn(johnHome);
    Node maryHome = mock(Node.class);
    when(maryHome.getPath()).thenReturn(root + "/Users/mary");
    when(nodeHierarchyCreator.getUserNode(any(SessionProvider.class), eq("mary"))).thenReturn(maryHome);
    DocumentSpaceGuard guard = new DocumentSpaceGuard(spaceService,
                                                      spaceSecurityService,
                                                      nodeHierarchyCreator,
                                                      linkManager,
                                                      mock(TrashService.class),
                                                      JcrAclRepository.repositoryService());
    IdentityManager identityManager = mock(IdentityManager.class);
    when(identityManager.getIdentity(5L)).thenReturn(new org.exoplatform.social.core.identity.model.Identity("organization",
                                                                                                          "john"));
    when(identityManager.getIdentity(6L)).thenReturn(new org.exoplatform.social.core.identity.model.Identity("organization",
                                                                                                          "mary"));
    // a space whose pretty name is the user's name
    when(identityManager.getIdentity(2L)).thenReturn(new org.exoplatform.social.core.identity.model.Identity("space",
                                                                                                          "john"));
    handler = spy(new WebdavReadCommandHandler(identityManager, spaceService, pathCommandHandler));
    doReturn(guard).when(handler).getDocumentSpaceGuard();
    session = UserSessions.of(repository, WORKSPACE, JOHN);
  }

  @AfterEach
  void tearDown() throws Exception {
    session.logout();
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      system.getItem(root).remove();
      system.save();
    } finally {
      system.logout();
    }
  }

  /**
   * A file of a drive whose space keeps its documents inside is refused,
   * logged with its own identifier. Mutant: the drive left undecided (the
   * file is then still refused as the space's document: see the shortcut kept
   * in the drive, below).
   */
  @Test
  void aFileOfAProtectedDriveIsRefused() throws Exception {
    DocumentSharingRefusedException refusal = refused("/team (1)/folder/plan.txt", null, "propfind");

    assertEquals(CODE, refusal.getMessage());
    assertEquals(1L, refusal.getSpaceId());
    assertEquals(id(root + "/Groups/spaces/team/Documents/folder/plan.txt"), refusal.getDocumentId());
    assertEquals("propfind", refusal.getAction());
  }

  /** The drive's root, which PROPFIND lists, is a path of the drive. */
  @Test
  void theRootOfAProtectedDriveIsRefused() throws Exception {
    DocumentSharingRefusedException refusal = refused("/team (1)", null, "propfind");

    assertEquals(id(root + "/Groups/spaces/team/Documents"), refusal.getDocumentId());
  }

  /**
   * A name not written yet, as PUT or MKCOL send it, is decided by its
   * folder, and the refusal names no document. Mutant: no nearest folder read.
   */
  @Test
  void aNameNotWrittenYetIsDecidedByItsFolder() throws Exception {
    DocumentSharingRefusedException refusal = refused("/team (1)/folder/new.txt", null, "put");

    assertEquals(1L, refusal.getSpaceId());
    assertNull(refusal.getDocumentId());
  }

  /** The folders are walked up to the drive: a missing folder's folder decides. */
  @Test
  void aNameUnderAMissingFolderIsDecidedByTheNearestFolder() throws Exception {
    assertEquals(1L, refused("/team (1)/missing/deeper/new", null, "mkcol").getSpaceId());
  }

  /**
   * A file of the drive the user does not read is decided by its folder,
   * which the user reads: the user's read reaches the drive.
   */
  @Test
  void aFileTheUserCannotReadIsDecidedByItsFolder() throws Exception {
    DocumentSharingRefusedException refusal = refused("/team (1)/folder/hidden.txt", null, "delete");

    assertEquals(1L, refusal.getSpaceId());
    assertNull(refusal.getDocumentId());
  }

  /**
   * A user who reads nothing of a protected drive gets no decision: the
   * method answers as for a path that does not exist, and the space's setting
   * is not read. Mutant: the walk going above the drive root.
   */
  @Test
  void aUserWhoReadsNothingOfTheDriveGetsNoDecision() throws Exception {
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/secret (3)/x.txt", null, "propfind"));
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/secret (3)", null, "propfind"));
    verify(spaceSecurityService, never()).getSettings(3L);
  }

  /** A space that does not keep its documents inside, and a personal drive, are not decided. */
  @Test
  void anUnprotectedSpaceAndAPersonalDriveAreNotRefused() {
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/other (2)/doc.txt", null, "delete"));
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/john (5)/report.txt", null, "delete"));
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/john (5)/new.txt", null, "put"));
  }

  /**
   * A shortcut in the personal drive to a protected space's document is that
   * document (D-13): a COPY of it is refused, even within the drive, logged
   * with the target's identifier. Mutant: the copied node's document space
   * left undecided.
   */
  @Test
  void aCopyOfAPersonalShortcutToAProtectedDocumentIsRefused() throws Exception {
    DocumentSharingRefusedException refusal = refused("/john (5)/shortcut.txt", "/john (5)/copy.txt", "copy");

    assertEquals(1L, refusal.getSpaceId());
    assertEquals(id(root + "/Groups/spaces/team/Documents/folder/plan.txt"), refusal.getDocumentId());
  }

  /**
   * A MOVE of that shortcut within its user's own personal drive, a rename in
   * place included, is not refused (PO 481098). Mutant: the own-drive move
   * refused.
   */
  @Test
  void aMoveOfAPersonalShortcutWithinItsOwnDriveIsNotRefused() {
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/john (5)/shortcut.txt", "/john (5)/renamed.txt", "move"));
    assertDoesNotThrow(() -> handler.checkKeptInside(session,
                                                     "/john (5)/shortcut.txt",
                                                     "/john (5)/archive/shortcut.txt",
                                                     "move"));
  }

  /**
   * A MOVE of that shortcut out of its user's drive is refused, logged with
   * the target's identifier: to an unprotected space as to the target's own
   * space (a WebDAV arrival there being refused). Mutant: the node's own
   * folder given to the guard instead of the Destination's.
   */
  @Test
  void aMoveOfAPersonalShortcutOutOfItsDriveIsRefused() throws Exception {
    DocumentSharingRefusedException refusal = refused("/john (5)/shortcut.txt", "/other (2)/shortcut.txt", "move");

    assertEquals(1L, refusal.getSpaceId());
    assertEquals(id(root + "/Groups/spaces/team/Documents/folder/plan.txt"), refusal.getDocumentId());
    assertEquals(id(root + "/Groups/spaces/team/Documents/folder/plan.txt"),
                 refused("/john (5)/shortcut.txt", "/team (1)/folder/shortcut.txt", "move").getDocumentId());
  }

  /**
   * Only a personal drive keeps the shortcut "in the member's own documents":
   * a move within an unprotected space's drive is refused, even when the
   * space's pretty name is the user's name. Mutant: the guard's answer
   * ignored, every such MOVE let through.
   */
  @Test
  void aMoveOfAShortcutWithinASpaceDriveIsRefused() throws Exception {
    assertEquals(1L, refused("/other (2)/link.txt", "/other (2)/moved.txt", "move").getSpaceId());
  }

  /**
   * Another user's personal drive is not the requesting user's own, even
   * when they may write in it. Mutant: the guard given the user of the
   * path's drive instead of the session's.
   */
  @Test
  void aMoveOfAShortcutInAnotherUsersDriveIsRefused() throws Exception {
    assertEquals(1L, refused("/mary (6)/maryLink.txt", "/mary (6)/moved.txt", "move").getSpaceId());
  }

  /**
   * A path spelled through the user's own drive that reaches a shortcut
   * outside it, with '..', does not keep it in that drive: the repository's
   * path of the node decides, as the guard reads it. Mutant: the guard's
   * answer ignored, every such MOVE let through.
   * A request path cannot carry it today: the WAR's StrictHttpFirewall
   * refuses a path that is not normalized and the encoded forms of '/', '%'
   * and '.'. The pin guards the check against a firewall that lets it through.
   */
  @Test
  void aMoveOfAShortcutReachedThroughTheOwnDriveIsRefused() throws Exception {
    assertEquals(1L,
                 refused("/john (5)/../../../Groups/spaces/other/Documents/link.txt", "/john (5)/moved.txt", "move")
                                                                                                                    .getSpaceId());
  }

  /**
   * The same, through a segment holding an encoded '/' that the resolver
   * decodes into a path climbing out of the drive (pitfall
   * resolve-to-jcr-path-returns-a-decoded-string-not-a-canonical-path).
   * A request path cannot carry it today: the WAR's StrictHttpFirewall
   * refuses a path that is not normalized and the encoded forms of '/', '%'
   * and '.'. The pin guards the check against a firewall that lets it through.
   */
  @Test
  void aMoveOfAShortcutReachedThroughAnEncodedSlashIsRefused() throws Exception {
    assertEquals(1L,
                 refused("/john (5)/archive%2F..%2F..%2F..%2F..%2FGroups%2Fspaces%2Fother%2FDocuments%2Flink.txt",
                         "/john (5)/moved.txt",
                         "move").getSpaceId());
  }

  /**
   * A Destination spelled through the user's own drive whose folder, decoded
   * by the resolver, lies in another drive does not keep the shortcut in
   * that drive: the repository's path of the Destination's folder decides.
   * Mutant: the node's own folder given to the guard instead of the
   * Destination's.
   */
  @Test
  void aMoveToADestinationReachedThroughAnEncodedSlashIsRefused() throws Exception {
    assertEquals(1L,
                 refused("/john (5)/shortcut.txt",
                         "/john (5)/archive%2F..%2F..%2F..%2F..%2FGroups%2Fspaces%2Fother%2FDocuments/shortcut.txt",
                         "move").getSpaceId());
  }

  /**
   * A Destination folder that is a shortcut lying in the user's own drive is
   * followed to its target, as the guard decides every move: a shortcut to an
   * unprotected space's drive does not keep the moved shortcut in the user's
   * documents. The write handler then refuses a shortcut as the parent of
   * what it writes; this check answers first, with the space's refusal.
   * Mutant: the Destination's folder decided by its own path.
   */
  @Test
  void aMoveIntoAFolderShortcutOfTheOwnDriveIsDecidedOnItsTarget() throws Exception {
    DocumentSharingRefusedException refusal = refused("/john (5)/shortcut.txt", "/john (5)/otherFolder/shortcut.txt", "move");

    assertEquals(1L, refusal.getSpaceId());
    assertEquals(id(root + "/Groups/spaces/team/Documents/folder/plan.txt"), refusal.getDocumentId());
  }

  /**
   * Any other method on that shortcut is left to its handler: it lies in no
   * protected drive, and only a COPY or a MOVE takes the document anywhere.
   * Mutant: the node's document space decided for every method.
   */
  @Test
  void anyOtherMethodOnAPersonalShortcutIsLeftToItsHandler() {
    for (String action : List.of("propfind", "delete", "lock", "proppatch", "put")) {
      assertDoesNotThrow(() -> handler.checkKeptInside(session, "/john (5)/shortcut.txt", null, action), action);
    }
  }

  /**
   * A shortcut kept in a protected drive to a document outside it is a path
   * of that drive: refused, logged with its own identifier. Mutant: the drive
   * left undecided (the target, in the personal drive, decides nothing).
   */
  @Test
  void aShortcutInAProtectedDriveIsRefusedByItsDrive() throws Exception {
    DocumentSharingRefusedException refusal = refused("/team (1)/outside.txt", null, "delete");

    assertEquals(1L, refusal.getSpaceId());
    assertEquals(id(root + "/Groups/spaces/team/Documents/outside.txt"), refusal.getDocumentId());
  }

  /**
   * A shortcut whose target is gone is decided by its own path, here a
   * personal drive's: its COPY is not refused. Mutant: the gone target's
   * error not caught, which would refuse every COPY and MOVE of it.
   */
  @Test
  void aShortcutWhoseTargetIsGoneIsDecidedByItsOwnPath() {
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/john (5)/gone.txt", "/john (5)/copy.txt", "copy"));
  }

  /**
   * A path climbing out of the personal drive with '..' into a protected
   * drive is decided by the path the repository reports for the node it
   * reaches, not by the string it was resolved to. Mutant: the drive decided
   * on the resolved string.
   * A request path cannot carry it today: the WAR's StrictHttpFirewall
   * refuses a path that is not normalized and the encoded forms of '/', '%'
   * and '.'. The pin guards the check against a firewall that lets it through.
   */
  @Test
  void aDotDotPathIsDecidedByTheRepositorysPath() throws Exception {
    DocumentSharingRefusedException refusal = refused("/john (5)/../../../Groups/spaces/team/Documents", null, "propfind");

    assertEquals(1L, refusal.getSpaceId());
    assertEquals(id(root + "/Groups/spaces/team/Documents"), refusal.getDocumentId());
  }

  /**
   * A COPY whose Destination lies in a protected drive is refused, logged
   * with the source. Mutant: the Destination left undecided.
   */
  @Test
  void aCopyIntoAProtectedDriveIsRefused() throws Exception {
    DocumentSharingRefusedException refusal = refused("/john (5)/report.txt", "/team (1)/folder/report.txt", "copy");

    assertEquals(1L, refusal.getSpaceId());
    assertEquals(id(root + "/Users/john/Private/report.txt"), refusal.getDocumentId());
    assertEquals("copy", refusal.getAction());
  }

  /** A MOVE onto a name under a missing folder of a protected drive: the nearest folder decides. */
  @Test
  void aMoveUnderAMissingFolderOfAProtectedDriveIsRefused() throws Exception {
    assertEquals(1L, refused("/other (2)/doc.txt", "/team (1)/missing/doc.txt", "move").getSpaceId());
  }

  /**
   * A COPY whose Destination lands in a personal folder shortcut to a
   * protected space's folder is refused as landing in that space, the
   * shortcut followed to its target. Mutant: the Destination folder's
   * document space left undecided.
   */
  @Test
  void aCopyIntoAFolderShortcutToAProtectedFolderIsRefused() throws Exception {
    DocumentSharingRefusedException refusal = refused("/john (5)/report.txt", "/john (5)/teamFolder/report.txt", "copy");

    assertEquals(1L, refusal.getSpaceId());
    assertEquals(id(root + "/Users/john/Private/report.txt"), refusal.getDocumentId());
  }

  /**
   * A COPY whose Destination lands in a folder shortcut kept in a protected
   * drive is refused by that drive, wherever the shortcut points. Mutant: the
   * Destination folder's drive left undecided (its target, in the personal
   * drive, decides nothing).
   */
  @Test
  void aCopyIntoAShortcutKeptInAProtectedDriveIsRefusedByItsDrive() throws Exception {
    assertEquals(1L, refused("/john (5)/report.txt", "/team (1)/outsideFolder/report.txt", "copy").getSpaceId());
  }

  /** A COPY between drives that keep nothing inside is not refused. */
  @Test
  void aCopyBetweenUnprotectedDrivesIsNotRefused() {
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/other (2)/doc.txt", "/john (5)/doc.txt", "copy"));
  }

  /**
   * A GET and a HEAD of a protected drive's file download it: refused with the
   * download code, never copyMoveShortcut, logged with the file's identifier
   * and the method as the action (EXO-93225). Mutants: the download code not
   * chosen for get or for head.
   */
  @Test
  void aGetAndAHeadOfAProtectedFileAreRefusedWithTheDownloadCode() throws Exception {
    for (String action : List.of(DocumentSharingRefusedException.GET_ACTION, DocumentSharingRefusedException.HEAD_ACTION)) {
      DocumentSharingRefusedException refusal = refused("/team (1)/folder/plan.txt", null, action);

      assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, refusal.getMessage(), action);
      assertEquals(1L, refusal.getSpaceId(), action);
      assertEquals(id(root + "/Groups/spaces/team/Documents/folder/plan.txt"), refusal.getDocumentId(), action);
      assertEquals(action, refusal.getAction());
    }
  }

  /**
   * A platform administrator who is a member of the space is refused a GET and
   * a HEAD of its file, as anybody (TR-N1). Mutant: the administrator
   * exempted.
   */
  @Test
  void aGetAndAHeadByAPlatformAdministratorAreRefused() throws Exception {
    Session adminSession = UserSessions.of(repository, WORKSPACE, ADMIN);
    try {
      for (String action : List.of(DocumentSharingRefusedException.GET_ACTION, DocumentSharingRefusedException.HEAD_ACTION)) {
        DocumentSharingRefusedException refusal =
                                                assertThrows(DocumentSharingRefusedException.class,
                                                             () -> handler.checkKeptInside(adminSession,
                                                                                           "/team (1)/folder/plan.txt",
                                                                                           null,
                                                                                           action));

        assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, refusal.getMessage(), action);
        assertEquals(1L, refusal.getSpaceId(), action);
      }
    } finally {
      adminSession.logout();
    }
  }

  /** A GET of a protected drive's folder, which lists it, and of its root, is refused. */
  @Test
  void aGetOfAProtectedFolderIsRefused() throws Exception {
    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                 refused("/team (1)/folder", null, "get").getMessage());
    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, refused("/team (1)", null, "head").getMessage());
  }

  /**
   * A GET of a shortcut in the personal drive to a protected space's document
   * downloads that document (D-13): refused, logged with the target's
   * identifier, a HEAD as well. Mutant: the shortcut decided by its own drive
   * only on a GET.
   */
  @Test
  void aGetOfAPersonalShortcutToAProtectedDocumentIsRefused() throws Exception {
    for (String action : List.of("get", "head")) {
      DocumentSharingRefusedException refusal = refused("/john (5)/shortcut.txt", null, action);

      assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, refusal.getMessage(), action);
      assertEquals(1L, refusal.getSpaceId(), action);
      assertEquals(id(root + "/Groups/spaces/team/Documents/folder/plan.txt"), refusal.getDocumentId(), action);
    }
  }

  /**
   * A GET of a document of a space that does not keep its documents inside, of
   * a personal document, and of a shortcut whose target is gone, decided by
   * its own path, is left to its handler. Mutant: every GET refused.
   */
  @Test
  void aGetOutsideAProtectedSpaceIsNotRefused() {
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/other (2)/doc.txt", null, "get"));
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/john (5)/report.txt", null, "get"));
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/john (5)/gone.txt", null, "head"));
  }

  /**
   * A user who reads nothing of a protected drive gets no decision on a GET
   * either, nor does the drive list: their GET answers as for a path that
   * does not exist, and as the list does.
   */
  @Test
  void aGetOfWhatTheUserDoesNotReadIsNotDecided() throws Exception {
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/secret (3)/x.txt", null, "get"));
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/", null, "get"));
    verify(spaceSecurityService, never()).getSettings(3L);
  }

  /**
   * A space's setting is read once per check, however many times its space
   * is met: the path's drive, its document space and the Destination's.
   * Mutant: the per-check map bypassed.
   */
  @Test
  void aSpacesSettingIsReadOncePerCheck() throws Exception {
    handler.checkKeptInside(session, "/other (2)/doc.txt", "/other (2)/copy.txt", "copy");

    verify(spaceSecurityService, times(1)).getSettings(2L);
  }

  /** A space whose settings row is gone refuses (the guard fails closed). */
  @Test
  void aSettingWithNoRowRefuses() throws Exception {
    when(spaceSecurityService.getSettings(2L)).thenThrow(new ObjectNotFoundException("gone"));

    assertEquals(2L, refused("/other (2)/doc.txt", null, "delete").getSpaceId());
  }

  /**
   * The drive list names no drive: no decision, and its path is never
   * resolved nor its node read. Mutant: the path naming no drive resolved.
   */
  @Test
  void theDriveListIsNotDecided() throws Exception {
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/", null, "propfind"));
    assertDoesNotThrow(() -> handler.checkKeptInside(session, "/", "/", "copy"));
    verify(pathCommandHandler, never()).resolveToJcrPath(any(), eq("/"));
    verify(spaceSecurityService, never()).getSettings(anyLong());
  }

  /** The node a refused request names is untouched by the check: it reads, never writes. */
  @Test
  void theCheckWritesNothing() throws Exception {
    refused("/team (1)/folder/plan.txt", "/john (5)/plan.txt", "move");

    assertFalse(session.hasPendingChanges());
    assertFalse(session.itemExists(root + "/Users/john/Private/plan.txt"));
  }

  private DocumentSharingRefusedException refused(String path, String destination, String action) {
    return assertThrows(DocumentSharingRefusedException.class,
                        () -> handler.checkKeptInside(session, path, destination, action));
  }

  private String id(String path) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      return ((ExtendedNode) system.getItem(path)).getIdentifier();
    } finally {
      system.logout();
    }
  }

  private static Space space(String id, String name) {
    Space space = new Space();
    space.setId(id);
    space.setGroupId("/spaces/" + name);
    return space;
  }

  private static Node folder(Node parent, String name, String identity) throws Exception {
    ExtendedNode folder = (ExtendedNode) parent.addNode(name, "nt:folder");
    folder.addMixin("exo:privilegeable");
    folder.setPermissions(Map.of(identity, EVERY_RIGHT));
    return folder;
  }

  private static Node file(Node parent, String name) throws Exception {
    Node file = parent.addNode(name, "nt:file");
    Node content = file.addNode("jcr:content", "nt:resource");
    content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
    content.setProperty("jcr:mimeType", "text/plain");
    content.setProperty("jcr:lastModified", Calendar.getInstance());
    return file;
  }

}
