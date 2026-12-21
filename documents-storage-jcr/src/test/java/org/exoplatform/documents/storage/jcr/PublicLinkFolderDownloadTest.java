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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.jcr.AccessDeniedException;
import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.PropertyManager;
import org.exoplatform.documents.model.DownloadTooLargeException;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.container.StandaloneContainer;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.security.MembershipEntry;

/**
 * The public-link folder download against a real JCR repository, whose engine
 * applies the nodes' permissions: the archive holds what the given user may
 * read inside the folder, and nothing else (EXO-91530, EXO-93225). A mocked
 * session cannot show it, since
 * the filtering is the engine's. The closure of the folders of the Recycle Bin
 * to the sessions of users is the engine's too, and is shown here as well.
 */
class PublicLinkFolderDownloadTest {

  private static final String           SYMLINK_NODE_TYPE = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"exo:symlink\" isMixin=\"false\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<supertypes><supertype>nt:hierarchyNode</supertype></supertypes><propertyDefinitions>"
      + "<propertyDefinition name=\"exo:workspace\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "<propertyDefinition name=\"exo:uuid\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"true\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "</propertyDefinitions></nodeType></nodeTypes>";

  /** The mixin of a folder of the Recycle Bin, as documents-nodetypes.xml defines it. */
  private static final String           BIN_FOLDER_NODE_TYPE = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"exo:recycleBinFolder\" isMixin=\"true\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "</nodeType></nodeTypes>";

  /** The owner of a drive. */
  private static final Identity         OWNER             = new Identity("john", List.of());

  /** An administrator of the platform. */
  private static final Identity         ADMINISTRATOR     = new Identity("root",
                                                                         List.of(new MembershipEntry("/platform/administrators",
                                                                                                     "*")));

  /** A member of space1, neither a host of it nor a member of space2. */
  private static final Identity         MEMBER            = new Identity("mary",
                                                                         List.of(new MembershipEntry("/spaces/space1",
                                                                                                     "member")));

  /** A host of space1, not a member of space2. */
  private static final Identity         HOST              = new Identity("root1",
                                                                         List.of(new MembershipEntry("/spaces/space1",
                                                                                                     "manager")));

  /** A member of space2 only. */
  private static final Identity         SPACE2_MEMBER     = new Identity("paul",
                                                                         List.of(new MembershipEntry("/spaces/space2",
                                                                                                     "member")));

  /** The trash home the tests move documents to, created and removed by them. */
  private static final String           TRASH_HOME        = "/Trash";

  private static RepositoryService      repositoryService;

  private static Session                systemSession;

  /**
   * Stands in for {@code TrashStorageImpl}, whose {@code isInTrash} is a prefix
   * test on the trash home: a node is in the trash when its path is under
   * {@link #TRASH_HOME}.
   */
  private static TrashStorage           trashStorage;

  private static JCRDocumentFileStorage storage;

  private static String                 sharedFolderId;

  private static String                 restrictedFolderId;

  private static String                 sharedWithMemberId;

  private static String                 withTrashedTargetId;

  private static String                 toTrashId;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repositoryService = JcrAclContainer.start().getComponentInstanceOfType(RepositoryService.class);
    trashStorage = Mockito.mock(TrashStorage.class);
    Mockito.when(trashStorage.isInTrash(ArgumentMatchers.any(Node.class)))
           .thenAnswer(invocation -> ((Node) invocation.getArgument(0)).getPath().startsWith(TRASH_HOME + "/"));
    ManageableRepository repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    systemSession = repository.getSystemSession(repository.getConfiguration().getDefaultWorkspaceName());
    ((ExtendedNodeTypeManager) systemSession.getWorkspace().getNodeTypeManager())
        .registerNodeTypes(new ByteArrayInputStream(SYMLINK_NODE_TYPE.getBytes(StandardCharsets.UTF_8)),
                           ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                           "text/xml");

    Node root = systemSession.getRootNode();
    // space1: its members may edit the shared folder, one sub-folder of which
    // is restricted to the space hosts and john
    Node space1 = root.addNode("space1", "nt:folder");
    setPermissions(space1, Map.of("*:/spaces/space1", PermissionType.ALL));
    Node shared = space1.addNode("Shared", "nt:folder");
    addFile(shared, "public.txt", "visible to every member");
    Node restricted = shared.addNode("Restricted", "nt:folder");
    setPermissions(restricted, Map.of("manager:/spaces/space1", PermissionType.ALL, "john", PermissionType.ALL));
    addFile(restricted, "hosts-only.txt", "hosts and john only");
    // a sub-folder shared with mary by her name, not by a membership
    Node forMember = shared.addNode("ForMary", "nt:folder");
    setPermissions(forMember, Map.of("mary", PermissionType.ALL));
    addFile(forMember, "for-mary.txt", "mary only");
    Node elsewhere = space1.addNode("Elsewhere", "nt:folder");
    Node readableTarget = addFile(elsewhere, "readable-target.txt", "every space1 member");
    // space2: neither mary nor root1 is a member
    Node space2 = root.addNode("space2", "nt:folder");
    setPermissions(space2, Map.of("*:/spaces/space2", PermissionType.ALL));
    Node unreadableTarget = addFile(space2, "other-space.txt", "space2 members only");
    // a space2 folder shared with mary by her name: she reads it, not its parent
    Node sharedWithMember = space2.addNode("SharedWithMary", "nt:folder");
    setPermissions(sharedWithMember, Map.of("*:/spaces/space2", PermissionType.ALL, "mary", PermissionType.ALL));
    addFile(sharedWithMember, "for-mary.txt", "space2 members and mary");
    Node sub = sharedWithMember.addNode("Sub", "nt:folder");
    Node inner = addFile(sub, "inner.txt", "space2 members and mary");
    systemSession.save();
    addShortcut(sharedWithMember, "inner-link.txt", inner);
    addShortcut(shared, "other-space.txt", unreadableTarget);
    addShortcut(shared, "readable-target.txt", readableTarget);
    // a document of space2 shared with mary, its shortcut put in space1's
    // folder: no access entry of the folder's link reaches it
    addShortcut(shared, "shared-with-mary.txt", sharedWithMember.getNode("for-mary.txt"));
    systemSession.save();
    // the trash, holding a document only mary reads, which a live folder of
    // space1 links to; and a space1 folder the test sends to the trash
    Node trash = root.addNode("Trash", "nt:folder");
    Node trashedOfMember = addFile(trash, "trashed-of-mary.txt", "mary only, in the trash");
    setPermissions(trashedOfMember, Map.of("mary", PermissionType.ALL));
    Node withTrashedTarget = space1.addNode("WithTrashedTarget", "nt:folder");
    addFile(withTrashedTarget, "kept.txt", "every space1 member");
    Node toTrash = space1.addNode("ToTrash", "nt:folder");
    setPermissions(toTrash, Map.of("*:/spaces/space1", PermissionType.ALL));
    addFile(toTrash, "inside.txt", "every space1 member");
    systemSession.save();
    addShortcut(withTrashedTarget, "trashed-of-mary.txt", trashedOfMember);
    systemSession.save();
    withTrashedTargetId = ((ExtendedNode) withTrashedTarget).getIdentifier();
    toTrashId = ((ExtendedNode) toTrash).getIdentifier();
    sharedFolderId = ((ExtendedNode) shared).getIdentifier();
    restrictedFolderId = ((ExtendedNode) restricted).getIdentifier();
    sharedWithMemberId = ((ExtendedNode) sharedWithMember).getIdentifier();

    storage = new JCRDocumentFileStorage(null, repositoryService, null, null, null, null, null, null, null, null, null, trashStorage);
  }

  @AfterAll
  static void closeSession() {
    if (systemSession != null) {
      systemSession.logout();
    }
  }

  /** The download runs on the visitor's request, which carries no user. */
  @BeforeEach
  void setAnonymousVisitor() {
    ConversationState.setCurrent(new ConversationState(new Identity(IdentityConstants.ANONIM)));
  }

  @AfterEach
  void resetVisitor() {
    ConversationState.setCurrent(null);
  }

  /**
   * The archive holds what the folder holds and its creator reads: a
   * sub-folder the creator cannot read is left out, and so is every shortcut
   * target outside the folder, whether the creator reads it or not, in the
   * folder's space or in another one, a share made to the creator included
   * (TR-S8: a shortcut is no access entry of its target).
   */
  @Test
  void aMemberLinkLeavesOutTheRestrictedSubFolderAndEveryShortcutTargetOutsideTheFolder() throws Exception {
    org.exoplatform.services.jcr.core.ExtendedSession memberSession = sessionOf(MEMBER);
    try {
      memberSession.getItem("/space1/Elsewhere/readable-target.txt");
      memberSession.getItem("/space2/SharedWithMary/for-mary.txt");
    } finally {
      memberSession.logout();
    }

    List<String> entries = zipEntries(storage.downloadFolder(sharedFolderId, MEMBER));

    assertTrue(entries.contains("Shared/public.txt"), "readable content stays in the zip: " + entries);
    assertFalse(entries.stream().anyMatch(entry -> entry.contains("readable-target")),
                "a shortcut target of the folder's space outside the folder is left out, though the member reads it: " + entries);
    assertFalse(entries.stream().anyMatch(entry -> entry.contains("shared-with-mary")),
                "a document of another space shared with the member is left out, though she reads it: " + entries);
    assertTrue(entries.contains("Shared/ForMary/for-mary.txt"),
               "a sub-folder shared with the member by her name stays in the zip: " + entries);
    assertFalse(entries.stream().anyMatch(entry -> entry.contains("Restricted") || entry.contains("hosts-only")),
                "a sub-folder the member cannot read is left out: " + entries);
    assertFalse(entries.stream().anyMatch(entry -> entry.contains("other-space")),
                "a shortcut target the member cannot read is left out: " + entries);
  }

  /**
   * Two downloads of the same folder build two zips of their own, and leave no
   * temp folder behind.
   */
  @Test
  void twoDownloadsOfTheSameFolderBuildTheirOwnZipsAndLeaveNoTempFolder() throws Exception {
    java.util.Set<String> tempFoldersBefore = tempDownloadFolders();
    String first = storage.downloadFolder(sharedFolderId, MEMBER);
    String second = storage.downloadFolder(sharedFolderId, MEMBER);
    try {
      org.junit.jupiter.api.Assertions.assertNotEquals(first, second, "each download has a zip of its own");
      assertTrue(new File(first).isFile() && new File(second).isFile(), "both zips are there until they are sent");
    } finally {
      Files.deleteIfExists(new File(first).toPath());
      Files.deleteIfExists(new File(second).toPath());
    }
    assertEquals(tempFoldersBefore, tempDownloadFolders(), "no temp folder is left behind");
  }

  @Test
  void aHostLinkKeepsTheSubFolderTheHostCanRead() throws Exception {
    List<String> entries = zipEntries(storage.downloadFolder(sharedFolderId, HOST));

    assertTrue(entries.contains("Shared/public.txt"), "readable content stays in the zip: " + entries);
    assertTrue(entries.contains("Shared/Restricted/hosts-only.txt"), "a sub-folder the host can read stays in the zip: " + entries);
    assertFalse(entries.stream().anyMatch(entry -> entry.contains("ForMary")),
                "a sub-folder shared with another user by name is left out: " + entries);
    assertFalse(entries.stream().anyMatch(entry -> entry.contains("other-space")),
                "a shortcut target the host cannot read is left out: " + entries);
  }

  /**
   * The creator reads the folder and not its parent: the zip holds the same
   * entries, laid out the same way, as for a user who reads the parent too.
   */
  @Test
  void aFolderReadableUnderAnUnreadableParentKeepsTheZipLayout() throws Exception {
    org.exoplatform.services.jcr.core.ExtendedSession memberSession = sessionOf(MEMBER);
    try {
      assertThrows(javax.jcr.AccessDeniedException.class,
                   () -> memberSession.getNodeByIdentifier(sharedWithMemberId).getParent(),
                   "the fixture: the member cannot read the folder's parent");
    } finally {
      memberSession.logout();
    }

    List<String> memberEntries = zipEntries(storage.downloadFolder(sharedWithMemberId, MEMBER));
    List<String> space2MemberEntries = zipEntries(storage.downloadFolder(sharedWithMemberId, SPACE2_MEMBER));

    assertEquals(List.of("SharedWithMary/Sub/inner.txt", "SharedWithMary/for-mary.txt", "SharedWithMary/inner-link.txt"),
                 space2MemberEntries,
                 "the layout when the parent is readable");
    assertEquals(space2MemberEntries, memberEntries, "the same layout when the parent is not readable");
  }

  @Test
  void aFolderTheCreatorCannotReadIsNotFound() {
    assertThrows(ObjectNotFoundException.class, () -> storage.downloadFolder(restrictedFolderId, MEMBER));
  }

  /**
   * The download check reads the folder with the same rights as the download,
   * and builds nothing.
   */
  @Test
  void theFolderCheckAppliesTheCreatorRightsAndBuildsNothing() throws Exception {
    java.util.Set<String> tempFoldersBefore = tempDownloadFolders();
    storage.checkFolderReadable(sharedFolderId, MEMBER);
    storage.checkFolderReadable(sharedWithMemberId, MEMBER);
    storage.checkFolderReadable(restrictedFolderId, HOST);
    assertEquals("Folder " + restrictedFolderId + " is not readable by the identity whose rights apply",
                 assertThrows(ObjectNotFoundException.class, () -> storage.checkFolderReadable(restrictedFolderId, MEMBER)).getMessage());
    assertEquals(tempFoldersBefore, tempDownloadFolders(), "the check copies nothing");
  }

  /**
   * The single-file copy the bulk download uses still strips its parent's
   * titles path, now handed to the walk as a string.
   */
  @Test
  void aFileIsCopiedAtItsPathBelowItsParent() throws Exception {
    File tempFolder = Files.createTempDirectory("public-link-file").toFile();
    try {
      Node file = systemSession.getRootNode().getNode("space1/Shared/public.txt");
      org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil.createFile(file, "", "", tempFolder.getPath(), file.getParent());
      assertTrue(new File(tempFolder, "public.txt").isFile(), "the file is written at its name under the temp folder");
    } finally {
      org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil.cleanFiles(tempFolder);
    }
  }

  /**
   * A download past the item limit is refused, no archive is built and
   * nothing is left behind (EXO-93952); at the limit the archive is built.
   */
  @Test
  void aDownloadPastTheItemLimitIsRefusedAndLeavesNothingBehind() throws Exception {
    Node space1 = systemSession.getRootNode().getNode("space1");
    Node bounded = space1.addNode("Bounded", "nt:folder");
    for (int i = 0; i < 4; i++) {
      Node sub = bounded.addNode("sub" + i, "nt:folder");
      for (int j = 0; j < 5; j++) {
        addFile(sub, "file" + j + ".txt", "content " + j);
      }
    }
    systemSession.save();
    String boundedId = ((ExtendedNode) bounded).getIdentifier();
    java.util.Set<String> foldersBefore = tempDownloadFolders();
    java.util.Set<String> archivesBefore = tempEntries("downloadzip");
    try {
      // 1 + 4 * (1 folder + 5 files) = 25 nodes
      PropertyManager.setProperty("exo.documents.download.maxItems", "24");
      DownloadTooLargeException refusal = assertThrows(DownloadTooLargeException.class,
                                                       () -> storage.downloadFolder(boundedId, MEMBER),
                                                       "no archive is built past the limit");
      assertTrue(refusal.getMessage().contains("24 items"), refusal.getMessage());
      assertEquals(foldersBefore, tempDownloadFolders(), "no temp folder is left behind");
      assertEquals(archivesBefore, tempEntries("downloadzip"), "no archive is left behind");

      PropertyManager.setProperty("exo.documents.download.maxItems", "25");
      List<String> entries = zipEntries(storage.downloadFolder(boundedId, MEMBER));
      assertEquals(20, entries.size(), entries.toString());
      assertTrue(entries.contains("Bounded/sub3/file4.txt"), entries.toString());
    } finally {
      PropertyManager.setProperty("exo.documents.download.maxItems", "");
      bounded.remove();
      systemSession.save();
    }
  }

  /**
   * A linked folder in the trash is not found, by the download as by its
   * check, though its creator still reads it; restored under the same id, it
   * is served again.
   */
  @Test
  void aTrashedFolderIsNotFoundAndIsServedAgainOnceRestored() throws Exception {
    systemSession.move("/space1/ToTrash", "/Trash/ToTrash");
    systemSession.save();
    try {
      assertEquals("Folder " + toTrashId + " is in the trash",
                   assertThrows(ObjectNotFoundException.class, () -> storage.checkFolderReadable(toTrashId, MEMBER)).getMessage());
      assertEquals("Folder " + toTrashId + " is in the trash",
                   assertThrows(ObjectNotFoundException.class, () -> storage.downloadFolder(toTrashId, MEMBER)).getMessage());
    } finally {
      systemSession.move("/Trash/ToTrash", "/space1/ToTrash");
      systemSession.save();
    }

    storage.checkFolderReadable(toTrashId, MEMBER);
    List<String> entries = zipEntries(storage.downloadFolder(toTrashId, MEMBER));
    assertTrue(entries.contains("ToTrash/inside.txt"), "served again once restored: " + entries);
  }

  /**
   * A shortcut of a live linked folder whose target is in the trash brings
   * nothing into the link's archive, though the creator reads that target;
   * the bulk download's walk, in the same user's session, keeps it.
   */
  @Test
  void aShortcutToATrashedDocumentIsLeftOutOfTheLinkArchiveAndKeptByTheBulkWalk() throws Exception {
    List<String> entries = zipEntries(storage.downloadFolder(withTrashedTargetId, MEMBER));
    assertTrue(entries.contains("WithTrashedTarget/kept.txt"), "the live content stays: " + entries);
    assertFalse(entries.contains("WithTrashedTarget/trashed-of-mary.txt"), "the trashed target is left out: " + entries);

    File tempFolder = Files.createTempDirectory("bulk-walk").toFile();
    org.exoplatform.services.jcr.core.ExtendedSession memberSession = sessionOf(MEMBER);
    try {
      Node folder = memberSession.getNodeByIdentifier(withTrashedTargetId);
      JCRDocumentsUtil.createTempFilesAndFolders(folder, "", "", tempFolder.getPath(), folder.getParent());
      assertTrue(new File(tempFolder, "WithTrashedTarget/trashed-of-mary.txt").isFile(), "the bulk walk keeps the target");
    } finally {
      memberSession.logout();
      JCRDocumentsUtil.cleanFiles(tempFolder);
    }
  }

  /**
   * A bin folder made as the Recycle Bin makes it: its first level is read by
   * the system only and the levels below inherit it, so that no session of a
   * user reads under it: neither an administrator's, nor the one of the owner
   * of the item, whom ownership gives rights in their own personal folder only.
   */
  @Test
  void anAdministratorAndTheOwnerOfAnItemAreRefusedUnderABinFolderByPathAndById() throws Exception {
    ((ExtendedNodeTypeManager) systemSession.getWorkspace().getNodeTypeManager())
        .registerNodeTypes(new ByteArrayInputStream(BIN_FOLDER_NODE_TYPE.getBytes(StandardCharsets.UTF_8)),
                           ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                           "text/xml");
    // The drive of john, which the administrators of the platform read.
    Node home = systemSession.getRootNode().addNode("Users", "nt:folder").addNode("john", "nt:folder");
    setPermissions(home, Map.of("john", PermissionType.ALL, "*:/platform/administrators", PermissionType.ALL));
    home.addNode("Documents", "nt:folder");
    systemSession.save();
    org.exoplatform.services.jcr.core.ExtendedSession ownerSession = sessionOf(OWNER);
    org.exoplatform.services.jcr.core.ExtendedSession administratorSession = sessionOf(ADMINISTRATOR);
    try {
      Node report = addFile((Node) ownerSession.getItem("/Users/john/Documents"), "report.txt", "john's");
      report.addMixin("exo:owneable");
      ownerSession.save();
      String reportId = ((ExtendedNode) report).getIdentifier();
      assertNotNull(administratorSession.getNodeByIdentifier(reportId), "read by an administrator in its drive");

      NodeHierarchyCreator nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
      when(nodeHierarchyCreator.getUserNode(any(), org.mockito.ArgumentMatchers.eq("john"))).thenReturn(home);
      Node binFolder = JCRDocumentsUtil.getRecycleBinFolder(new org.exoplatform.social.core.identity.model.Identity("organization", "john"),
                                                            systemSession,
                                                            "/Trash",
                                                            nodeHierarchyCreator,
                                                            null,
                                                            null,
                                                            true);
      String trashedPath = binFolder.getPath() + "/report.txt";
      systemSession.move("/Users/john/Documents/report.txt", trashedPath);
      systemSession.save();
      administratorSession.refresh(false);
      ownerSession.refresh(false);

      assertThrows(AccessDeniedException.class, () -> administratorSession.getItem(trashedPath));
      assertThrows(AccessDeniedException.class, () -> administratorSession.getItem(binFolder.getPath()));
      assertThrows(AccessDeniedException.class, () -> administratorSession.getItem("/Trash/Users"));
      assertThrows(AccessDeniedException.class, () -> administratorSession.getNodeByIdentifier(reportId));
      // The bin lies outside the owner's personal folder: owning the item gives nothing there.
      assertThrows(AccessDeniedException.class, () -> ownerSession.getNodeByIdentifier(reportId));
      assertThrows(AccessDeniedException.class, () -> ownerSession.getItem(trashedPath));
      assertThrows(AccessDeniedException.class, () -> ownerSession.getItem(binFolder.getPath()));
    } finally {
      ownerSession.logout();
      administratorSession.logout();
    }
  }

  private static org.exoplatform.services.jcr.core.ExtendedSession sessionOf(Identity identity) throws Exception {
    return (org.exoplatform.services.jcr.core.ExtendedSession) org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil.openUserSession(
        StandaloneContainer.getInstance().getComponentInstanceOfType(RepositoryService.class), identity);
  }

  /**
   * The temp folders of downloads, in the folder the JVM creates temp files in,
   * which a probe file locates: that folder is read once by the JVM, and the
   * system property may have changed since.
   */
  private static java.util.Set<String> tempDownloadFolders() throws IOException {
    return tempEntries(JCRDocumentFileStorage.TEMP_DOWNLOAD_FOLDER_PREFIX);
  }

  private static java.util.Set<String> tempEntries(String prefix) throws IOException {
    java.nio.file.Path probe = Files.createTempFile("probe", null);
    File tempDirectory = probe.getParent().toFile();
    Files.delete(probe);
    String[] names = tempDirectory.list((dir, name) -> name.startsWith(prefix));
    return names == null ? java.util.Set.of() : java.util.Set.of(names);
  }

  private static List<String> zipEntries(String zipPath) throws IOException {
    assertNotNull(zipPath, "the zip is built");
    List<String> names = new ArrayList<>();
    try (ZipFile zip = new ZipFile(zipPath)) {
      zip.stream().map(ZipEntry::getName).sorted().forEach(names::add);
    } finally {
      Files.deleteIfExists(new File(zipPath).toPath());
    }
    return names;
  }

  static void setPermissions(Node node, Map<String, String[]> permissions) throws Exception {
    node.addMixin("exo:privilegeable");
    ((ExtendedNode) node).setPermissions(permissions);
  }

  /** A document moved to the trash is reported so, and no longer once it is restored. */
  @Test
  void aDocumentIsInTheTrashOnlyWhileItLivesUnderTheTrashHome() throws Exception {
    Node root = systemSession.getRootNode();
    boolean trashHomeCreated = !root.hasNode("Trash");
    Node trashHome = trashHomeCreated ? root.addNode("Trash", "nt:folder") : root.getNode("Trash");
    Node document = addFile(root, "trash-check.txt", "content");
    systemSession.save();
    String documentId = ((ExtendedNode) document).getIdentifier();
    try {
      assertFalse(storage.isDocumentInTrash(documentId));

      systemSession.move("/trash-check.txt", trashHome.getPath() + "/trash-check.txt");
      systemSession.save();
      assertTrue(storage.isDocumentInTrash(documentId));

      systemSession.move(TRASH_HOME + "/trash-check.txt", "/trash-check.txt");
      systemSession.save();
      assertFalse(storage.isDocumentInTrash(documentId));
    } finally {
      removeIfExists("/trash-check.txt", TRASH_HOME + "/trash-check.txt");
      if (trashHomeCreated) {
        removeIfExists(TRASH_HOME);
      }
    }
  }

  /** No document has the id: nothing is trashed, which is not a failure to tell. */
  @Test
  void anIdNoDocumentHasIsNotInTheTrash() {
    assertFalse(storage.isDocumentInTrash(UUID.randomUUID().toString()));
  }

  /** A failure to tell closes the access: the document is reported as trashed. */
  @Test
  void aFailureToTellWhetherTheDocumentIsInTheTrashReportsItAsTrashed() throws Exception {
    TrashStorage failingTrashStorage = Mockito.mock(TrashStorage.class);
    Mockito.when(failingTrashStorage.isInTrash(ArgumentMatchers.any(Node.class))).thenThrow(new RepositoryException("down"));
    JCRDocumentFileStorage failingStorage =
                                          new JCRDocumentFileStorage(null, repositoryService, null, null, null, null, null, null, null, null, null, failingTrashStorage);

    assertTrue(failingStorage.isDocumentInTrash(sharedFolderId));
  }

  /**
   * A link that names a shortcut gives nothing while the shortcut's target is
   * in the trash, and gives it again once the target is back: the target is
   * then the link's own bound, so that only the trash can leave it out. The
   * trash is simulated by a raw move under the trash home: the real delete
   * also sends a direct shortcut to the trash, so the skip guards the shortcuts
   * that stay in place (a target in a trashed folder its deleter could not
   * read, a failed cascade, a shortcut restored while its target is still in
   * the trash).
   */
  @Test
  void aShortcutIsLeftOutOfThePublicArchiveWhileItsTargetIsInTheTrash() throws Exception {
    Node root = systemSession.getRootNode();
    boolean trashHomeCreated = !root.hasNode("Trash");
    Node trashHome = trashHomeCreated ? root.addNode("Trash", "nt:folder") : root.getNode("Trash");
    // readable by the members, so that only the trash can leave the target out
    setPermissions(trashHome, Map.of("*:/spaces/space1", PermissionType.ALL));
    Node space1 = root.getNode("space1");
    Node target = addFile(space1.getNode("Elsewhere"), "to-trash.txt", "trashed then restored");
    systemSession.save();
    addShortcut(space1, "LinkToTrash", target);
    systemSession.save();
    String linkedShortcutId = ((ExtendedNode) space1.getNode("LinkToTrash")).getIdentifier();
    try {
      assertTrue(zipEntries(storage.downloadFolder(linkedShortcutId, MEMBER)).stream().anyMatch(entry -> entry.contains("LinkToTrash")),
                 "the fixture: the shortcut's target is archived while it lives");

      systemSession.move("/space1/Elsewhere/to-trash.txt", TRASH_HOME + "/to-trash.txt");
      systemSession.save();
      List<String> trashedEntries = zipEntries(storage.downloadFolder(linkedShortcutId, MEMBER));
      assertTrue(trashedEntries.isEmpty(), "a shortcut to a trashed document is left out: " + trashedEntries);

      systemSession.move(TRASH_HOME + "/to-trash.txt", "/space1/Elsewhere/to-trash.txt");
      systemSession.save();
      assertTrue(zipEntries(storage.downloadFolder(linkedShortcutId, MEMBER)).stream().anyMatch(entry -> entry.contains("LinkToTrash")),
                 "the restored target is archived again");
    } finally {
      removeIfExists("/space1/LinkToTrash", "/space1/Elsewhere/to-trash.txt", TRASH_HOME + "/to-trash.txt");
      if (trashHomeCreated) {
        removeIfExists(TRASH_HOME);
      }
    }
  }

  /**
   * A shortcut to the linked folder itself, or to a folder above it, adds
   * nothing to the archive: the one is walked once, the walk's own cycle stop
   * ending its second visit, the other lies outside the folder.
   */
  @Test
  void aShortcutToTheLinkedFolderOrAboveItIsArchivedOnce() throws Exception {
    Node space1 = systemSession.getRootNode().getNode("space1");
    Node looping = space1.addNode("Looping", "nt:folder");
    addFile(looping, "a.txt", "every space1 member");
    systemSession.save();
    addShortcut(looping, "to-itself", looping);
    addShortcut(looping, "to-its-space", space1);
    systemSession.save();
    try {
      assertEquals(List.of("Looping/a.txt"), zipEntries(storage.downloadFolder(((ExtendedNode) looping).getIdentifier(), MEMBER)));
    } finally {
      removeIfExists("/space1/Looping");
    }
  }

  /**
   * A link that names a shortcut, which the REST accepts and no screen creates,
   * archives the shortcut's target folder, bounded by that folder: the
   * targets outside it are left out as for a link on the folder itself.
   */
  @Test
  void aLinkNamingAFolderShortcutArchivesItsTargetBoundedByIt() throws Exception {
    Node space1 = systemSession.getRootNode().getNode("space1");
    Node shortcut = space1.addNode("LinkToShared", "exo:symlink");
    shortcut.setProperty("exo:workspace", systemSession.getWorkspace().getName());
    shortcut.setProperty("exo:uuid", sharedFolderId);
    systemSession.save();
    try {
      List<String> entries = zipEntries(storage.downloadFolder(((ExtendedNode) shortcut).getIdentifier(), MEMBER));
      assertTrue(entries.stream().anyMatch(entry -> entry.endsWith("/public.txt")), "the target's content is archived: " + entries);
      assertFalse(entries.stream().anyMatch(entry -> entry.contains("readable-target") || entry.contains("shared-with-mary")),
                  "the target's shortcuts to outside it are left out: " + entries);
    } finally {
      removeIfExists("/space1/LinkToShared");
    }
  }

  private static void removeIfExists(String... paths) throws Exception {
    for (String path : paths) {
      if (systemSession.itemExists(path)) {
        systemSession.getItem(path).remove();
      }
    }
    systemSession.save();
  }

  private static Node addFile(Node parent, String name, String content) throws Exception {
    Node file = parent.addNode(name, "nt:file");
    Node resource = file.addNode("jcr:content", "nt:resource");
    resource.setProperty("jcr:mimeType", "text/plain");
    resource.setProperty("jcr:lastModified", Calendar.getInstance());
    resource.setProperty("jcr:data", new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
    return file;
  }

  private static void addShortcut(Node parent, String name, Node target) throws Exception {
    Node shortcut = parent.addNode(name, "exo:symlink");
    shortcut.setProperty("exo:workspace", systemSession.getWorkspace().getName());
    shortcut.setProperty("exo:uuid", ((ExtendedNode) target).getIdentifier());
  }
}
