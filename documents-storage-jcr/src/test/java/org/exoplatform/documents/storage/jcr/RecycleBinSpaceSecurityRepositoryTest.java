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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.AccessControlException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import org.exoplatform.commons.search.index.IndexingService;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.ExposedDocument;
import org.exoplatform.documents.model.SharedOutsideDocument;
import org.exoplatform.documents.service.RecycleBinService;
import org.exoplatform.documents.storage.jcr.arrival.DocumentArrivalHandler;
import org.exoplatform.documents.storage.jcr.arrival.JCRRecycleBinDriveMark;
import org.exoplatform.documents.storage.jcr.bulkactions.DownloadSpaceCheck;
import org.exoplatform.documents.storage.jcr.listener.DocumentMoveListener;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.cms.documents.impl.TrashServiceImpl;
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
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.UserSessions;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Authenticator;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.portal.thumbnail.model.FileContent;
import io.meeds.social.space.security.model.SpaceSecuritySettings;
import io.meeds.social.space.security.service.SpaceSecurityService;

/**
 * A document deleted from a space's drive to its Recycle Bin, then restored, on
 * a real repository with its permissions and its index: the real
 * {@link TrashStorageImpl}, {@link JCRRecycleBinStorage} and
 * {@link DocumentMoveListener}, with ecms's real {@link DocumentArrival},
 * {@link DocumentSpaceGuard} and {@link TrashServiceImpl}. Giving back the
 * access kept is called where {@code RecycleBinServiceImpl} broadcasts the
 * restore, once {@link JCRRecycleBinStorage#restoreItem} has returned. The
 * content read from the bin is decided by the space the document was deleted
 * from, whose "Keep documents inside the space" is mocked. The trash's own
 * restore and the quarantine's release move through the real
 * {@link JCRRecycleBinDriveMark}, the quarantine as dlp does it. The spaces,
 * their identities and their members are mocked.
 */
class RecycleBinSpaceSecurityRepositoryTest {

  private static final String                     WORKSPACE   = "collaboration";

  private static final String                     DOCUMENTS   = "/Groups/spaces/team/Documents";

  /** The drive of another space, where john is no member */
  private static final String                     OTHER_DOCUMENTS = "/Groups/spaces/other/Documents";

  private static final String                     QUARANTINE  = "/Quarantine";

  private static final String                     ADMINISTRATORS = "*:/platform/administrators";

  private static final String                     PROCESSES   = "*:/platform/processes";

  private static final String[]                   EVERY_RIGHT = PermissionType.ALL;

  /** The creator of the document, a member of the space, who deletes and restores it */
  private static final Identity                   JOHN        =
                                                       new Identity("john", List.of(new MembershipEntry("/spaces/team", "member")));

  /** A redactor, whom the Documents folder gives add_node without set_property */
  private static final Identity                   ADDER       =
                                                        new Identity("adder", List.of(new MembershipEntry("/spaces/team", "redactor")));

  /** A member of the space, whom no entry of john's document names */
  private static final Identity                   MARY        =
                                                       new Identity("mary", List.of(new MembershipEntry("/spaces/team", "member")));

  private static final Identity                   STRANGER    = new Identity("stranger");

  private static final String                     NODE_TYPES  = """
      <nodeTypes xmlns:nt="http://www.jcp.org/jcr/nt/1.0" xmlns:mix="http://www.jcp.org/jcr/mix/1.0"
                 xmlns:jcr="http://www.jcp.org/jcr/1.0">
        <nodeType name="exo:restoreLocation" isMixin="true" hasOrderableChildNodes="false" primaryItemName="">
          <propertyDefinitions>%s%s%s</propertyDefinitions>
        </nodeType>
        <nodeType name="exo:restoreAccess" isMixin="true" hasOrderableChildNodes="false" primaryItemName="">
          <propertyDefinitions>%s%s</propertyDefinitions>
        </nodeType>
        <nodeType name="exo:symlink" isMixin="false" hasOrderableChildNodes="false" primaryItemName="">
          <supertypes><supertype>nt:hierarchyNode</supertype></supertypes>
          <propertyDefinitions>%s%s</propertyDefinitions>
        </nodeType>
      </nodeTypes>
      """.formatted(property("exo:restorePath", false),
                    property("exo:restoreWorkspace", false),
                    property("exo:trashId", false),
                    property("exo:restoreReaders", true),
                    property("exo:restoreSpaces", true),
                    property("exo:uuid", false),
                    property("exo:workspace", false));

  private static MockedStatic<CommonsUtils>       commonsUtils;

  private static RepositoryService                repositoryService;

  private static ManageableRepository             repository;

  private static Space                            space;

  private static ArrivalFailureRecorder           recorder;

  private static TrashService                     trashService;

  private static TrashStorageImpl                 trashStorage;

  private static JCRRecycleBinStorage             recycleBinStorage;

  private static JCRSpaceDocumentsExposureStorage exposureStorage;

  private static IndexingService                  indexingService;

  private static JCRRecycleBinDriveMark           driveMark;

  private static SessionProvider                  systemProvider;

  /** Whether the space keeps its documents inside, as the bin's reading decides it */
  private static SpaceSecurityService             spaceSecurityService;

  private static SpaceSecuritySettings            teamSettings;

  private static DocumentSpaceGuard               binGuard;

  private String                                  documentId;

  private String                                  itemId;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repositoryService = JcrAclContainer.start().getComponentInstanceOfType(RepositoryService.class);
    repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    commonsUtils = mockStatic(CommonsUtils.class);
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      ExtendedNodeTypeManager nodeTypes = (ExtendedNodeTypeManager) session.getWorkspace().getNodeTypeManager();
      nodeTypes.registerNodeTypes(new ByteArrayInputStream(NODE_TYPES.getBytes(StandardCharsets.UTF_8)),
                                  ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                  "text/xml");
      try (InputStream documentsNodeTypes =
                                          RecycleBinSpaceSecurityRepositoryTest.class.getResourceAsStream("/conf/documents-nodetypes.xml")) {
        nodeTypes.registerNodeTypes(documentsNodeTypes, ExtendedNodeTypeManager.IGNORE_IF_EXISTS, "text/xml");
      }
      session.getRootNode().addNode("Trash", "nt:unstructured");
      session.getRootNode().addNode("Quarantine", "nt:unstructured");
      Node spaces = session.getRootNode().addNode("Groups", "nt:folder").addNode("spaces", "nt:folder");
      setPermissions(spaces.addNode("other", "nt:folder").addNode("Documents", "nt:folder"),
                     Map.of("*:/spaces/other", new String[] { PermissionType.READ }, "member:/spaces/other", EVERY_RIGHT));
      Node drive = spaces.addNode("team", "nt:folder");
      setPermissions(drive.addNode("Documents", "nt:folder"),
                     Map.of("*:/spaces/team",
                            new String[] { PermissionType.READ },
                            "member:/spaces/team",
                            EVERY_RIGHT,
                            "redactor:/spaces/team",
                            new String[] { PermissionType.READ, PermissionType.ADD_NODE },
                            ADMINISTRATORS,
                            EVERY_RIGHT));
      session.save();
    } finally {
      session.logout();
    }
    buildServices();
  }

  @AfterAll
  static void tearDownRepository() {
    if (systemProvider != null) {
      systemProvider.close();
    }
    if (commonsUtils != null) {
      commonsUtils.close();
    }
  }

  /**
   * John's document of the space, which everyone reads, as through a public
   * link, deleted by john
   */
  @BeforeEach
  void deleteADocumentEveryoneReads() throws Exception {
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      Node document = ((Node) johnSession.getItem(DOCUMENTS)).addNode("report-" + UUID.randomUUID() + ".txt", "nt:file");
      Node content = document.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      document.addMixin("mix:referenceable");
      document.addMixin("exo:owneable");
      setPermissions(document, Map.of("john", EVERY_RIGHT, "any", new String[] { PermissionType.READ }));
      johnSession.save();
      documentId = ((ExtendedNode) document).getIdentifier();
      assertTrue(reads(STRANGER));

      itemId = trashStorage.moveToTrash(document, systemProvider, "john");
    } finally {
      johnSession.logout();
    }
    assertNotNull(itemId);
    assertTrue(pathOfTheDocument().startsWith("/Trash/Groups/spaces/team/"), pathOfTheDocument());
    assertFalse(reads(STRANGER));
  }

  @AfterEach
  void tearDown() {
    ConversationState.setCurrent(null);
  }

  /**
   * John's document the space does not keep, restored by him to the drive it
   * was deleted from: no arrival (481581), it keeps its own list and takes
   * none of the folder's entries, and 480367's rule removes his entry, which
   * everyone's read the bin kept aside already matches, when the storage's
   * restore returns; that read is given after, on the list the restore left.
   * Mutants: the bin naming no node back to its own drive (the space's
   * entries merged); the creator rule not applied (john keeps his entry); the
   * access kept never given.
   */
  @Test
  void aDocumentRestoredToItsDriveKeepsItsOwnListBeforeTheAccessItKeptIsGivenBack() throws Exception {
    restore(JOHN);

    Map<String, List<String>> restored = accessList();
    assertEquals(Set.of(DocumentArrival.ADMINISTRATORS), restored.keySet());
    assertTrue(restored.get(DocumentArrival.ADMINISTRATORS).containsAll(List.of(EVERY_RIGHT)), restored.toString());
    assertFalse(reads(STRANGER));

    trashService.giveKeptAccess(WORKSPACE, documentId);

    Map<String, List<String>> given = accessList();
    assertEquals(List.of(PermissionType.READ), given.remove("any"));
    assertEquals(restored, given);
    assertTrue(reads(STRANGER));
    verify(recorder, never()).record(any());
  }

  /**
   * A document the space keeps, which everyone reads, deleted then restored by
   * its creator, a member whom only everyone's read matches (EXO-95007): the
   * creator rule decides on the list the document holds once the bin gives
   * that read back, so his entry goes at the restore, as it would have gone
   * had the document never been deleted, and the read comes back after.
   * Mutant: the restore not counting the access kept for it (john keeps every
   * right).
   */
  @Test
  void aCreatorWhomOnlyEveryonesReadMatchesLosesHisEntryOnARestoredDocumentTheSpaceKeeps() throws Exception {
    deleteAsJohn(Map.of("john",
                        EVERY_RIGHT,
                        "manager:/spaces/team",
                        EVERY_RIGHT,
                        "any",
                        new String[] { PermissionType.READ }));

    restore(JOHN);

    Map<String, List<String>> arrived = accessList();
    assertFalse(arrived.containsKey("john"), arrived.toString());
    assertFalse(arrived.containsKey("any"), arrived.toString());
    assertTrue(arrived.get("manager:/spaces/team").containsAll(List.of(EVERY_RIGHT)), arrived.toString());

    trashService.giveKeptAccess(WORKSPACE, documentId);

    Map<String, List<String>> given = accessList();
    assertEquals(List.of(PermissionType.READ), given.remove("any"));
    assertEquals(arrived, given);
  }

  /**
   * The same document restored by a member it names nowhere, who read it only
   * through everyone's read: back to its own drive it comes back as it left
   * whoever restores it (481581), never with the space's entries, its creator
   * losing his entry as when he restores it. Mutant: the bin naming no node
   * back to its own drive (her read through the access kept counts and the
   * space's entries are merged).
   */
  @Test
  void aDocumentRestoredToItsDriveTakesNoFolderEntriesWhoeverRestoresIt() throws Exception {
    restore(MARY);

    Map<String, List<String>> restored = accessList();
    assertEquals(Set.of(DocumentArrival.ADMINISTRATORS), restored.keySet());
    assertTrue(restored.get(DocumentArrival.ADMINISTRATORS).containsAll(List.of(EVERY_RIGHT)), restored.toString());

    trashService.giveKeptAccess(WORKSPACE, documentId);

    Map<String, List<String>> given = accessList();
    assertEquals(List.of(PermissionType.READ), given.remove("any"));
    assertEquals(restored, given);
    verify(recorder, never()).record(any());
  }

  /**
   * A document its creator, still a member, limited to a collaborator, deleted
   * then restored to its drive: 480367's rule keeps him as a named
   * collaborator, and the list comes back as it left. Mutant: the bin naming
   * no node back to its own drive (the document arrives: his entry goes, the
   * space's entries come).
   */
  @Test
  void aDocumentItsCreatorLimitedComesBackToItsDriveAsItLeft() throws Exception {
    deleteAsJohn(Map.of("john", EVERY_RIGHT, "mary", new String[] { PermissionType.READ }));

    restore(JOHN);

    Map<String, List<String>> restored = accessList();
    assertEquals(Set.of("john", "mary"), restored.keySet());
    assertTrue(restored.get("john").containsAll(List.of(EVERY_RIGHT)), restored.toString());
    assertEquals(List.of(PermissionType.READ), restored.get("mary"));
    verify(recorder, never()).record(any());
  }

  /**
   * A document deleted from a folder of no drive, whose folder was then moved
   * into the space: the bin brings it back to that folder, in the space, from
   * no drive of its own, so it arrives (D-41) and takes the folder's entries
   * for its restorer, who read it in the trash. Mutant: the bin naming the
   * item of no drive as back to its own drive (john keeps his entry, the
   * space's entries are not merged).
   */
  @Test
  void aDocumentOfNoDriveWhoseFolderMovedIntoTheSpaceArrivesThroughTheBin() throws Exception {
    String shelfName = "shelf-" + UUID.randomUUID();
    Session systemSession = repository.getSystemSession(WORKSPACE);
    try {
      Node outside = systemSession.getRootNode().hasNode("Outside") ? systemSession.getRootNode().getNode("Outside")
                                                                    : systemSession.getRootNode().addNode("Outside", "nt:folder");
      outside.addNode(shelfName, "nt:folder").addMixin("mix:referenceable");
      systemSession.save();
    } finally {
      systemSession.logout();
    }
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      Node document = ((Node) johnSession.getItem("/Outside/" + shelfName)).addNode("loose.txt", "nt:file");
      Node content = document.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      document.addMixin("mix:referenceable");
      document.addMixin("exo:owneable");
      setPermissions(document, Map.of("john", EVERY_RIGHT));
      johnSession.save();
      documentId = ((ExtendedNode) document).getIdentifier();
      itemId = trashStorage.moveToTrash(document, systemProvider, "john");
    } finally {
      johnSession.logout();
    }
    assertNotNull(itemId);
    systemSession = repository.getSystemSession(WORKSPACE);
    try {
      systemSession.move("/Outside/" + shelfName, DOCUMENTS + "/" + shelfName);
      systemSession.save();
    } finally {
      systemSession.logout();
    }

    restore(JOHN);

    assertEquals(DOCUMENTS + "/" + shelfName + "/loose.txt", pathOfTheDocument());
    Map<String, List<String>> arrived = accessList();
    assertFalse(arrived.containsKey("john"), arrived.toString());
    assertTrue(arrived.get("member:/spaces/team").containsAll(List.of(EVERY_RIGHT)), arrived.toString());
  }

  /**
   * The space starts keeping its documents inside while the document is in the
   * bin: its public link is removed, and everyone's access does not come back
   * with the restore. Mutant: the document's own list alone read at the
   * removal, which the bin emptied of that entry.
   */
  @Test
  void everyonesAccessDoesNotComeBackOnceTheLinkOfADeletedDocumentIsRemoved() throws Exception {
    assertEquals(List.of(documentId), sharedOutside());

    assertNotNull(exposureStorage.prepareLinkRemoval(space, documentId, true));

    assertEquals(List.of(), sharedOutside());
    restore(JOHN);
    trashService.giveKeptAccess(WORKSPACE, documentId);
    assertFalse(accessList().containsKey("any"), accessList().toString());
    assertFalse(reads(STRANGER));
  }

  /**
   * A content may share with everyone a document it embeds while that
   * document is in the bin: the bin keeps the access for the restore, on a
   * document deleted with its folder too, which carries no list of its own and
   * keeps no inherited entries, and it counts as shared outside the space.
   * Mutant: the nodes keeping access for their restore not selected in the
   * trash.
   */
  @Test
  void aDeletedDocumentWithNoListOfItsOwnThatKeepsEveryonesAccessCountsAsSharedOutside() throws Exception {
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    Session systemSession = repository.getSystemSession(WORKSPACE);
    try {
      Node folder = ((Node) johnSession.getItem(DOCUMENTS)).addNode("folder-" + UUID.randomUUID(), "nt:folder");
      Node inheriting = folder.addNode("inheriting", "nt:folder");
      inheriting.addMixin("mix:referenceable");
      johnSession.save();
      documentId = ((ExtendedNode) inheriting).getIdentifier();
      trashStorage.moveToTrash(folder, systemProvider, "john");
      assertEquals(List.of(), sharedOutside());

      Node trashed = ((ExtendedSession) systemSession).getNodeByIdentifier(documentId);
      assertFalse(trashed.isNodeType("exo:privilegeable"));
      assertFalse(trashed.hasProperty("exo:recycleBinPermissions"));
      trashService.keepReadAccess(trashed, "any");
      systemSession.save();
    } finally {
      johnSession.logout();
      systemSession.logout();
    }

    assertEquals(List.of(documentId), sharedOutside());
  }

  /**
   * A document with no list of its own, in a folder everyone reads through its
   * public link, deleted, then its folder deleted: the bin keeps the entries
   * it inherited, everyone's included, which a restore to the drive's root
   * gives it as its own. The space starts keeping its documents inside: the
   * folder's link is removed, and everyone's access does not come back with
   * the document. Mutant: the items deleted from below the folder left as
   * they are.
   */
  @Test
  void everyonesAccessADocumentInheritedFromALinkedFolderDoesNotComeBack() throws Exception {
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    String folderId;
    try {
      Node folder = ((Node) johnSession.getItem(DOCUMENTS)).addNode("linked-" + UUID.randomUUID(), "nt:folder");
      folder.addMixin("mix:referenceable");
      setPermissions(folder, Map.of("member:/spaces/team", EVERY_RIGHT, "any", new String[] { PermissionType.READ }));
      Node document = folder.addNode("plan.txt", "nt:file");
      Node content = document.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      document.addMixin("mix:referenceable");
      johnSession.save();
      folderId = ((ExtendedNode) folder).getIdentifier();
      documentId = ((ExtendedNode) document).getIdentifier();
      assertTrue(reads(STRANGER));
      itemId = trashStorage.moveToTrash(document, systemProvider, "john");
      trashStorage.moveToTrash(folder, systemProvider, "john");
    } finally {
      johnSession.logout();
    }
    assertEquals(List.of(documentId), sharedOutside());

    assertNotNull(exposureStorage.prepareLinkRemoval(space, folderId, true));

    assertEquals(List.of(), sharedOutside());
    restore(JOHN);
    trashService.giveKeptAccess(WORKSPACE, documentId);
    assertTrue(pathOfTheDocument().startsWith(DOCUMENTS + "/plan"), pathOfTheDocument());
    assertFalse(accessList().containsKey("any"), accessList().toString());
    assertFalse(reads(STRANGER));
  }

  /**
   * A folder with no list of its own carries a public link in a folder that
   * everyone reads through its own list; a document in it is deleted, then
   * the folder: the bin keeps the entries the document inherited, everyone's
   * included. The space starts keeping its documents inside: the linked folder
   * has no everyone entry of its own to lose, it inherits everyone's access
   * from its parent, which keeps it, and so does the document, restored to the
   * drive's root with what it inherited (D-29). Mutants: the items deleted
   * from below the folder stripped whatever the removal took off it; every
   * document given read as one that loses its everyone entry in the count.
   */
  @Test
  void everyonesAccessADocumentInheritedFromTheParentOfALinkedFolderComesBack() throws Exception {
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    String folderId;
    try {
      Node parent = ((Node) johnSession.getItem(DOCUMENTS)).addNode("public-" + UUID.randomUUID(), "nt:folder");
      setPermissions(parent, Map.of("member:/spaces/team", EVERY_RIGHT, "any", new String[] { PermissionType.READ }));
      Node folder = parent.addNode("linked", "nt:folder");
      folder.addMixin("mix:referenceable");
      Node document = folder.addNode("plan.txt", "nt:file");
      Node content = document.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      document.addMixin("mix:referenceable");
      johnSession.save();
      folderId = ((ExtendedNode) folder).getIdentifier();
      documentId = ((ExtendedNode) document).getIdentifier();
      assertTrue(reads(STRANGER));
      itemId = trashStorage.moveToTrash(document, systemProvider, "john");
      trashStorage.moveToTrash(folder, systemProvider, "john");
    } finally {
      johnSession.logout();
    }
    assertEquals(List.of(documentId),
                 exposureStorage.getSharedOutsideDocuments(space, "john"::equals, Set.of(folderId))
                                .stream()
                                .map(ExposedDocument::id)
                                .filter(documentId::equals)
                                .toList());

    assertNotNull(exposureStorage.prepareLinkRemoval(space, folderId, true));

    assertEquals(List.of(documentId), sharedOutside());
    restore(JOHN);
    trashService.giveKeptAccess(WORKSPACE, documentId);
    assertTrue(pathOfTheDocument().startsWith(DOCUMENTS + "/plan"), pathOfTheDocument());
    assertEquals(List.of(PermissionType.READ), accessList().get("any"), accessList().toString());
    assertTrue(reads(STRANGER));
  }

  /**
   * A user whom the folder gives add_node without set_property cannot create a
   * document there, and cannot restore one. Mutant: add_node alone asked.
   */
  @Test
  void aUserWhoCannotCreateADocumentInTheFolderCannotRestoreOneThere() throws Exception {
    assertThrows(IllegalAccessException.class, () -> restore(ADDER));

    assertTrue(pathOfTheDocument().startsWith("/Trash/"), pathOfTheDocument());
  }

  /**
   * The content of a deleted document is decided by the space it was deleted
   * from: while that space keeps its documents inside, a document a browser
   * does not display is not read from the bin, whoever holds it. Mutants: the
   * decision not called; the space's setting not read.
   */
  @Test
  void aDeletedDocumentOfASpaceKeepingItsDocumentsInsideIsNotReadFromTheBin() throws Exception {
    when(spaceSecurityService.isDocumentsKeptInside(teamSettings)).thenReturn(true);

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> recycleBinStorage.getItemContent(itemId));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, refusal.getMessageCode());
    assertEquals(1L, refusal.getSpaceId());
    assertEquals(documentId, refusal.getDocumentId());
    assertEquals(DocumentSharingRefusedException.DOWNLOAD_ACTION, refusal.getAction());

    when(spaceSecurityService.isDocumentsKeptInside(teamSettings)).thenReturn(false);
    FileContent content = recycleBinStorage.getItemContent(itemId);
    assertNotNull(content);
    assertEquals("text/plain", content.getMimeType());
  }

  /**
   * An image deleted from a space keeping its documents inside is still read
   * from the bin, for its preview to display it. Mutant: every type refused.
   */
  @Test
  void anImageDeletedFromASpaceKeepingItsDocumentsInsideIsStillReadForItsPreview() throws Exception {
    when(spaceSecurityService.isDocumentsKeptInside(teamSettings)).thenReturn(true);
    deleteAsJohn(Map.of("john", EVERY_RIGHT), "image/png");

    FileContent content = recycleBinStorage.getItemContent(itemId);

    assertNotNull(content);
    assertEquals("image/png", content.getMimeType());
  }

  /**
   * A bulk download's walk through the trash decides each deleted item it
   * enters by the space it was deleted from, and records it; the trash's
   * folders above the items are left undecided. Mutant: a deleted item not
   * decided.
   */
  @Test
  void aDownloadsWalkDecidesADeletedItemByTheSpaceItWasDeletedFrom() throws Exception {
    when(spaceSecurityService.isDocumentsKeptInside(teamSettings)).thenReturn(true);
    Map<String, Long> readSpaces = new LinkedHashMap<>();
    DownloadSpaceCheck check = new DownloadSpaceCheck(binGuard, "/Groups/spaces", readSpaces);
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node deleted = ((ExtendedSession) session).getNodeByIdentifier(documentId);

      DocumentSharingRefusedException refusal = check.checkEntered(deleted);

      assertNotNull(refusal);
      assertEquals(1L, refusal.getSpaceId());
      assertEquals(documentId, refusal.getDocumentId());
      assertEquals(1L, readSpaces.get(documentId));
      assertNull(check.checkEntered((Node) session.getItem("/Trash")));
      assertNull(check.checkEntered(deleted.getParent()));
    } finally {
      session.logout();
    }
  }

  /**
   * John's document, which everyone reads, restored to its drive through the
   * trash's own restore ({@link TrashStorageImpl#restoreFromTrash}), not the
   * bin's: it takes the bin's test, so it is no arrival (481621) and takes no
   * entry of the space; 480367's rule removes john's entry, which everyone's
   * read the bin's deletion kept aside matches; and the restore gives that
   * read back, as the bin's does (481664). The restore takes off the drive
   * mark. Mutants: the trash's restore moving the node back without the drive
   * mark's test (the space's entries merged); the kept read not given back
   * (left to the administrators); the restore leaving the mark on the node.
   */
  @Test
  void aDocumentEveryoneReadsRestoredThroughTheTrashsOwnRestoreGetsEveryonesReadBack() throws Exception {
    restoreThroughTheTrash(JOHN);

    Map<String, List<String>> restored = accessList();
    assertEquals(List.of(PermissionType.READ), restored.remove("any"), accessList().toString());
    assertEquals(Set.of(DocumentArrival.ADMINISTRATORS), restored.keySet());
    assertTrue(restored.get(DocumentArrival.ADMINISTRATORS).containsAll(List.of(EVERY_RIGHT)), restored.toString());
    assertTrue(reads(STRANGER));
    assertFalse(isMarked());
    verify(recorder, never()).record(any());
  }

  /**
   * A document deleted from a folder of no drive, whose folder was then moved
   * into the space, restored through the trash's own restore: it records no
   * drive, so it arrives (D-41) as through the bin. Mutant: a node that
   * records no drive taken as back in its own (john keeps his entry, the
   * space's entries are not merged).
   */
  @Test
  void aDocumentOfNoDriveWhoseFolderMovedIntoTheSpaceArrivesThroughTheTrashsOwnRestore() throws Exception {
    String shelfName = "shelf-" + UUID.randomUUID();
    Session systemSession = repository.getSystemSession(WORKSPACE);
    try {
      Node outside = systemSession.getRootNode().hasNode("Outside") ? systemSession.getRootNode().getNode("Outside")
                                                                    : systemSession.getRootNode().addNode("Outside", "nt:folder");
      outside.addNode(shelfName, "nt:folder");
      systemSession.save();
    } finally {
      systemSession.logout();
    }
    String path = createAsJohn("/Outside/" + shelfName, Map.of("john", EVERY_RIGHT));
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      itemId = trashStorage.moveToTrash((Node) johnSession.getItem(path), systemProvider, "john");
    } finally {
      johnSession.logout();
    }
    assertNotNull(itemId);
    moveAsSystem("/Outside/" + shelfName, DOCUMENTS + "/" + shelfName);

    restoreThroughTheTrash(JOHN);

    assertEquals(DOCUMENTS + "/" + shelfName + path.substring(path.lastIndexOf('/')), pathOfTheDocument());
    Map<String, List<String>> arrived = accessList();
    assertFalse(arrived.containsKey("john"), arrived.toString());
    assertTrue(arrived.get("member:/spaces/team").containsAll(List.of(EVERY_RIGHT)), arrived.toString());
  }

  /**
   * A document its creator limited to a collaborator, put in quarantine, then
   * released to its folder: back in the drive it was taken from, it is no
   * arrival (481621) and comes back as it left, 480367's rule keeping john as
   * a named collaborator; the release takes off the mark the quarantine gave
   * it. Mutant: the drive mark moving the document back without its test
   * (the document arrives: john's entry goes, the space's entries come).
   */
  @Test
  void aDocumentReleasedFromTheQuarantineToItsDriveComesBackAsItLeft() throws Exception {
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "mary", new String[] { PermissionType.READ }));
    String quarantinePath = quarantine(path);

    release(quarantinePath);

    assertEquals(path, pathOfTheDocument());
    Map<String, List<String>> released = accessList();
    assertEquals(Set.of("john", "mary"), released.keySet());
    assertTrue(released.get("john").containsAll(List.of(EVERY_RIGHT)), released.toString());
    assertFalse(isMarked());
    verify(recorder, never()).record(any());
  }

  /**
   * A document put in quarantine, whose folder then moved to another space's
   * drive: its restore path follows the folder, and its release lands there,
   * in a drive it was not taken from, so it arrives (D-41), taking that
   * space's entries for john, who read it. Mutants: the owner test applied to
   * the quarantine's restore paths (the release goes to a folder that is
   * gone); the drive mark taking any marked node as back in its own drive
   * (the other space's entries are not merged).
   */
  @Test
  void aDocumentWhoseFolderMovedToAnotherDriveFollowsItOutOfTheQuarantineAndArrives() throws Exception {
    String shelfName = "shelf-" + UUID.randomUUID();
    Session systemSession = repository.getSystemSession(WORKSPACE);
    try {
      ((Node) systemSession.getItem(DOCUMENTS)).addNode(shelfName, "nt:folder");
      systemSession.save();
    } finally {
      systemSession.logout();
    }
    String path = createAsJohn(DOCUMENTS + "/" + shelfName, Map.of("john", EVERY_RIGHT));
    String quarantinePath = quarantine(path);
    moveAsSystem(DOCUMENTS + "/" + shelfName, OTHER_DOCUMENTS + "/" + shelfName);

    release(quarantinePath);

    assertEquals(OTHER_DOCUMENTS + "/" + shelfName + path.substring(path.lastIndexOf('/')), pathOfTheDocument());
    Map<String, List<String>> arrived = accessList();
    assertFalse(arrived.containsKey("john"), arrived.toString());
    assertTrue(arrived.getOrDefault("member:/spaces/other", List.of()).containsAll(List.of(EVERY_RIGHT)), arrived.toString());
  }

  /**
   * A node taken from a path in no drive records none, and loses the drive it
   * recorded before; one taken from a space's drive records that space.
   * Mutants: the mark set with no owner; an owner already recorded kept.
   */
  @Test
  void aNodeTakenFromNoDriveRecordsNoDrive() throws Exception {
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT));
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node node = ((ExtendedSession) session).getNodeByIdentifier(documentId);

      driveMark.mark(node, "/Outside/loose.txt");
      session.save();
      assertFalse(node.isNodeType("exo:recycleBinItem"));

      driveMark.mark(node, path);
      session.save();
      assertEquals("20", node.getProperty("exo:recycleBinOwner").getString());

      driveMark.mark(node, "/Outside/loose.txt");
      session.save();
      assertFalse(node.hasProperty("exo:recycleBinOwner"));
    } finally {
      session.logout();
    }
  }

  /**
   * 55581, Listing and Revoking: a document of the trash is listed with the
   * access outside the space it keeps for its restore, a reader or a space,
   * the same space kept both ways included; revoked, it keeps what it keeps
   * for the space itself, and its restore gives no outside access back.
   * Mutants: the kept readers left; the kept spaces left; a space dropped
   * from one of its two lists only; the inside reader dropped too; the
   * change left unsaved.
   */
  @Test
  void aDocumentOfTheTrashIsListedWithTheOutsideAccessItKeepsAndRestoredWithNoneOnceRevoked() throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node trashed = ((ExtendedSession) session).getNodeByIdentifier(documentId);
      trashService.keepReadAccess(trashed, "stranger");
      trashService.keepReadAccess(trashed, "*:/spaces/other");
      trashService.keepSpaceShare(trashed, "/spaces/other");
      trashService.keepReadAccess(trashed, "*:/spaces/team");
      session.save();
    } finally {
      session.logout();
    }
    SharedOutsideDocument listed = outsideAccess();
    assertEquals(List.of("*:/spaces/other", "any", "stranger"), listed.outsideIdentities());
    assertTrue(listed.trashed());

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals);

    assertEquals(List.of("*:/spaces/other", "any", "stranger"), revoked.outsideIdentities());
    assertTrue(revoked.trashed());
    assertEquals(List.of("*:/spaces/team"), valuesOf("exo:restoreReaders"));
    assertEquals(List.of(), valuesOf("exo:restoreSpaces"));
    assertNull(outsideAccess());

    restore(JOHN);
    trashService.giveKeptAccess(WORKSPACE, documentId);

    Map<String, List<String>> restored = accessList();
    assertFalse(restored.containsKey("any"), restored.toString());
    assertFalse(restored.containsKey("stranger"), restored.toString());
    assertFalse(restored.containsKey("*:/spaces/other"), restored.toString());
    assertEquals(List.of(PermissionType.READ), restored.get("*:/spaces/team"), restored.toString());
    assertFalse(reads(STRANGER));
  }

  /**
   * 55581, Revoking: a document of the drive loses every entry of its own
   * list that names an identity outside the space, whatever their count, and
   * keeps the others as they are; a member is placed by the membership the
   * caller gives. A second revoke finds nothing. Mutants: one identity taken
   * off; an inside entry taken off; the member read from the space's fields;
   * only the read of an identity taken off, its other rights kept.
   */
  @Test
  void aDocumentOfTheDriveLosesEveryEntryOutsideTheSpaceAndKeepsTheOthers() throws Exception {
    String[] read = { PermissionType.READ };
    createAsJohn(DOCUMENTS,
                 Map.of("john", EVERY_RIGHT, "*:/spaces/team", read, "any", read, "stranger", EVERY_RIGHT, "*:/spaces/other", read,
                        "manager:/spaces/other", EVERY_RIGHT, "*:/platform/users", read));
    assertTrue(reads(STRANGER));
    SharedOutsideDocument listed = outsideAccess();
    assertEquals(List.of("*:/platform/users", "*:/spaces/other", "any", "manager:/spaces/other", "stranger"),
                 listed.outsideIdentities());
    assertFalse(listed.trashed());

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals);

    assertEquals(listed.outsideIdentities(), revoked.outsideIdentities());
    assertFalse(revoked.trashed());
    Map<String, List<String>> list = accessList();
    assertEquals(Set.of("john", "*:/spaces/team"), list.keySet());
    assertTrue(list.get("john").containsAll(List.of(EVERY_RIGHT)), list.toString());
    assertEquals(List.of(PermissionType.READ), list.get("*:/spaces/team"));
    assertFalse(reads(STRANGER));
    assertTrue(reads(MARY));
    assertNull(outsideAccess());
    assertEquals(List.of(), exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals).outsideIdentities());
    verify(indexingService, never()).unindex(any(), org.mockito.ArgumentMatchers.eq(documentId));
    // john placed outside by the membership given: his entry goes too
    assertEquals(List.of("john"), exposureStorage.revokeOutsideAccess(space, documentId, user -> false).outsideIdentities());
  }

  /**
   * A document whose own list names only identities outside the space would
   * be left with no entry, which nobody of the space would read: it takes the
   * entries inside the space of its folder's list, never the folder's outside
   * entries, and those of the drive root's when its folder names none inside.
   * Mutants: the emptied list kept; the folder's whole list taken, its
   * everyone entry included; the list replaced while an entry inside the
   * space remains (the test above).
   */
  @Test
  void aDocumentWhoseOwnListNamesOnlyOutsideIdentitiesTakesTheEntriesInsideTheSpaceOfItsFolder() throws Exception {
    String[] read = { PermissionType.READ };
    createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "any", read));
    assertTrue(reads(STRANGER));

    // john placed outside by the membership given: no identity of the list is inside
    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, user -> false);

    assertEquals(List.of("any", "john"), revoked.outsideIdentities());
    assertEquals(Set.of("*:/spaces/team", "member:/spaces/team", "redactor:/spaces/team", ADMINISTRATORS), accessList().keySet());
    assertFalse(reads(STRANGER));
    assertTrue(reads(MARY));

    String folderPath;
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      Node folder = ((Node) johnSession.getItem(DOCUMENTS)).addNode("public-" + UUID.randomUUID(), "nt:folder");
      setPermissions(folder, Map.of("member:/spaces/team", EVERY_RIGHT, "any", read));
      johnSession.save();
      folderPath = folder.getPath();
    } finally {
      johnSession.logout();
    }
    createAsJohn(folderPath, Map.of("john", EVERY_RIGHT, "stranger", read));
    Identity anyone = new Identity("anyone");
    assertFalse(reads(anyone));

    revoked = exposureStorage.revokeOutsideAccess(space, documentId, user -> false);

    assertEquals(List.of("john", "stranger"), revoked.outsideIdentities());
    assertEquals(Set.of("member:/spaces/team"), accessList().keySet());
    assertFalse(reads(anyone));
    assertFalse(reads(STRANGER));
    assertTrue(reads(MARY));
    assertNull(outsideAccess());
  }

  /**
   * The application adds the platform administrators to each list it saves,
   * and the root of a space's drive names them: they are nobody of the space.
   * A document only they and an author who left could open takes its folder's
   * inside entries and keeps theirs; when that folder names nobody else
   * either, it takes the drive root's. Mutants: the administrators counted as
   * someone of the space on the document; on its folder.
   */
  @Test
  void aDocumentLeftToTheAdministratorsOpensToTheMembersOfItsFolder() throws Exception {
    String[] read = { PermissionType.READ };
    String membersFolder = addFolder(DOCUMENTS, Map.of("member:/spaces/team", EVERY_RIGHT));
    moveInto(createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, ADMINISTRATORS, read)), membersFolder);
    assertFalse(reads(MARY));

    assertEquals(List.of("john"), exposureStorage.revokeOutsideAccess(space, documentId, user -> false).outsideIdentities());

    assertEquals(Set.of("member:/spaces/team", ADMINISTRATORS), accessList().keySet());
    assertEquals(List.of(PermissionType.READ), accessList().get(ADMINISTRATORS));
    assertTrue(reads(MARY));

    String closedFolder = addFolder(DOCUMENTS, Map.of("john", EVERY_RIGHT, ADMINISTRATORS, EVERY_RIGHT));
    moveInto(createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, ADMINISTRATORS, EVERY_RIGHT)), closedFolder);

    exposureStorage.revokeOutsideAccess(space, documentId, user -> false);

    assertEquals(Set.of("*:/spaces/team", "member:/spaces/team", "redactor:/spaces/team", ADMINISTRATORS), accessList().keySet());
    assertTrue(reads(MARY));
  }

  /**
   * The members open a document shared with everyone alone, but its revoke
   * would leave it to nobody: what decides is who is left once the outside
   * entries are gone, so it takes its folder's inside entries. When a member
   * is left, nobody gains access (481919). Mutant: the entries taken only when
   * no member could open the document before.
   */
  @Test
  void aDocumentSharedWithEveryoneAloneOpensToTheMembersOfItsFolder() throws Exception {
    String[] read = { PermissionType.READ };
    String managersFolder = addFolder(DOCUMENTS, Map.of("manager:/spaces/team", EVERY_RIGHT));
    String path = moveInto(createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT)), managersFolder);
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      setPermissions((Node) session.getItem(path), Map.of("any", read, ADMINISTRATORS, EVERY_RIGHT));
      session.save();
    } finally {
      session.logout();
    }
    assertEquals(Set.of("any", ADMINISTRATORS), accessList().keySet());
    assertTrue(reads(MARY));

    assertEquals(List.of("any"), exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals).outsideIdentities());

    assertEquals(Set.of("manager:/spaces/team", ADMINISTRATORS), accessList().keySet());

    moveInto(createAsJohn(DOCUMENTS, Map.of("any", read, "john", EVERY_RIGHT, ADMINISTRATORS, EVERY_RIGHT)), managersFolder);

    exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals);

    assertEquals(Set.of("john", ADMINISTRATORS), accessList().keySet());
  }

  /**
   * A document with no list of its own, deleted from a folder only the
   * administrators and an author who left could open, keeps for a restore to
   * the root of its drive entries that name somebody of the space once
   * revoked. Mutant: the entries kept left to the administrators.
   */
  @Test
  void theEntriesADocumentOfTheTrashKeepsAreNotLeftToTheAdministrators() throws Exception {
    String folderPath = addFolder(DOCUMENTS, Map.of("john", EVERY_RIGHT, ADMINISTRATORS, EVERY_RIGHT));
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node document = ((Node) session.getItem(folderPath)).addNode("plan.txt", "nt:file");
      Node content = document.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      document.addMixin("mix:referenceable");
      session.save();
      documentId = ((ExtendedNode) document).getIdentifier();
    } finally {
      session.logout();
    }
    trash(folderPath + "/plan.txt");

    assertEquals(List.of("john"), exposureStorage.revokeOutsideAccess(space, documentId, user -> false).outsideIdentities());

    List<String> kept = valuesOf("exo:recycleBinPermissions");
    assertTrue(kept.contains("member:/spaces/team read"), kept.toString());
    assertTrue(kept.contains(ADMINISTRATORS + " read"), kept.toString());
    assertTrue(kept.stream().noneMatch(entry -> entry.startsWith("john ")), kept.toString());
    assertEquals(kept.size(), Set.copyOf(kept).size(), kept.toString());
  }

  /**
   * The processes administrators open the files of the requests to handle
   * them: on a folder the processes application creates and in it, in the
   * trash and in the quarantine too, they are no share, and a revoke leaves
   * them. Anywhere else they are outside. Mutants: the group outside
   * everywhere; inside everywhere; the group counted as someone of the space.
   */
  @Test
  void theProcessesAdministratorsAreOutsideButOnTheFoldersProcessesCreates() throws Exception {
    String[] read = { PermissionType.READ };
    createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, PROCESSES, EVERY_RIGHT));
    assertEquals(List.of(PROCESSES), outsideAccess().outsideIdentities());

    String requestFolder;
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node request = ((Node) session.getItem(DOCUMENTS)).addNode("task", "nt:folder").addNode("12", "nt:folder");
      request.addMixin("mix:referenceable");
      setPermissions(request, Map.of(ADMINISTRATORS, EVERY_RIGHT, PROCESSES, EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));
      session.save();
      requestFolder = request.getPath();
      documentId = ((ExtendedNode) request).getIdentifier();
    } finally {
      session.logout();
    }
    assertNull(outsideAccess());
    assertEquals(List.of(), exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals).outsideIdentities());

    String path = moveInto(createAsJohn(DOCUMENTS, Map.of("stranger", read, PROCESSES, EVERY_RIGHT, "john", EVERY_RIGHT)), requestFolder);
    assertEquals(List.of("stranger"), outsideAccess().outsideIdentities());
    trash(path);
    assertEquals(List.of("stranger"), outsideAccess().outsideIdentities());

    // john placed outside: the group left alone is nobody of the space
    exposureStorage.revokeOutsideAccess(space, documentId, user -> false);

    assertEquals(Set.of(ADMINISTRATORS, PROCESSES, "*:/spaces/team"), accessList().keySet());
    quarantine(moveInto(createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, PROCESSES, EVERY_RIGHT)), requestFolder));
    assertNull(outsideAccess());
  }

  /**
   * A document of the trash whose own list names only identities outside the
   * space takes the entries inside the space of the folder it goes back to,
   * not those of the bin's folder nor of the drive root: restored, it is read
   * as that folder is. Mutant: the list of the folder it lies in taken.
   */
  @Test
  void aDocumentOfTheTrashWithOnlyOutsideIdentitiesTakesTheInsideEntriesOfTheFolderItGoesBackTo() throws Exception {
    String[] read = { PermissionType.READ };
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "stranger", read));
    String folderPath = DOCUMENTS + "/managers-" + UUID.randomUUID();
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node folder = ((Node) session.getItem(DOCUMENTS)).addNode(folderPath.substring(folderPath.lastIndexOf('/') + 1), "nt:folder");
      setPermissions(folder, Map.of("manager:/spaces/team", EVERY_RIGHT, "any", read));
      session.save();
      session.move(path, folderPath + path.substring(path.lastIndexOf('/')));
      session.save();
      itemId = trashStorage.moveToTrash(((ExtendedSession) session).getNodeByIdentifier(documentId), systemProvider, "john");
    } finally {
      session.logout();
    }
    assertNotNull(itemId);

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, user -> false);

    assertEquals(List.of("john", "stranger"), revoked.outsideIdentities());
    assertTrue(revoked.trashed());
    assertEquals(Set.of("manager:/spaces/team"), accessList().keySet());
  }

  /**
   * A document deleted with its folder goes back with it: with only outside
   * identities on its own list, it takes the entries inside the space of that
   * folder, which lies in the trash too, not those of the drive root.
   * Mutant: the folder deleted above it not read.
   */
  @Test
  void aDocumentDeletedWithItsFolderTakesTheInsideEntriesOfThatFolder() throws Exception {
    String[] read = { PermissionType.READ };
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "stranger", read));
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node folder = ((Node) session.getItem(DOCUMENTS)).addNode("managers-" + UUID.randomUUID(), "nt:folder");
      folder.addMixin("mix:referenceable");
      setPermissions(folder, Map.of("manager:/spaces/team", EVERY_RIGHT));
      session.save();
      session.move(path, folder.getPath() + path.substring(path.lastIndexOf('/')));
      session.save();
      itemId = trashStorage.moveToTrash(folder, systemProvider, "john");
    } finally {
      session.logout();
    }
    assertNotNull(itemId);
    assertTrue(pathOfTheDocument().startsWith("/Trash/"), pathOfTheDocument());

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, user -> false);

    assertEquals(List.of("john", "stranger"), revoked.outsideIdentities());
    assertEquals(Set.of("manager:/spaces/team"), accessList().keySet());
  }

  /**
   * A revoke is one save, on the repository itself: when a write of it is
   * refused midway, the document keeps its own list and the access it keeps
   * for its restore, as they were. Mutant: the own list saved ahead of the
   * access kept.
   */
  @Test
  void aRevokeRefusedMidwayLeavesTheDocumentAsItWas() throws Exception {
    TrashService refusing = new TrashServiceImpl(repositoryService, mock(LinkManager.class), trashParams()) {
      @Override
      public void dropReadAccess(Node node, String identity) throws javax.jcr.RepositoryException {
        throw new javax.jcr.RepositoryException("refused");
      }
    };
    NodeHierarchyCreator creator = mock(NodeHierarchyCreator.class);
    when(creator.getJcrPath("groupsPath")).thenReturn("/Groups");
    JCRSpaceDocumentsExposureStorage failing = new JCRSpaceDocumentsExposureStorage(repositoryService,
                                                                                    creator,
                                                                                    trashStorage,
                                                                                    refusing,
                                                                                    indexingService) {
      @Override
      protected DocumentSpaceGuard getDocumentSpaceGuard() {
        return binGuard;
      }
    };
    Map<String, List<String>> before = accessList();
    assertEquals(List.of("any"), valuesOf("exo:restoreReaders"));

    // john placed outside by the membership given: his list would be replaced, then the kept reader dropped
    assertThrows(IllegalStateException.class, () -> failing.revokeOutsideAccess(space, documentId, user -> false));

    assertEquals(before, accessList());
    assertEquals(List.of("any"), valuesOf("exo:restoreReaders"));
  }

  /**
   * A folder that names an identity outside the space is the one listed, and
   * the documents that inherit its list lose that access with it. Mutant: a
   * folder left as it is.
   */
  @Test
  void aFolderLosesItsOutsideEntryAndTheDocumentsThatInheritItsListWithIt() throws Exception {
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    String folderId;
    try {
      Node folder = ((Node) johnSession.getItem(DOCUMENTS)).addNode("shared-" + UUID.randomUUID(), "nt:folder");
      folder.addMixin("mix:referenceable");
      setPermissions(folder, Map.of("member:/spaces/team", EVERY_RIGHT, "stranger", new String[] { PermissionType.READ }));
      Node document = folder.addNode("plan.txt", "nt:file");
      Node content = document.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      document.addMixin("mix:referenceable");
      johnSession.save();
      folderId = ((ExtendedNode) folder).getIdentifier();
      documentId = ((ExtendedNode) document).getIdentifier();
    } finally {
      johnSession.logout();
    }
    assertTrue(reads(STRANGER));
    assertNull(outsideAccess());

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, folderId, "john"::equals);

    assertEquals(List.of("stranger"), revoked.outsideIdentities());
    assertTrue(revoked.document().folder());
    assertFalse(reads(STRANGER));
    assertTrue(reads(MARY));
  }

  /**
   * A document of the trash with no list of its own keeps the entries it
   * inherited for a restore to the root of its drive: it is listed with those
   * that name an identity outside the space, and a revoke takes them off what
   * it keeps, the others staying. Mutant: the inherited entries left.
   */
  @Test
  void aDocumentOfTheTrashLosesTheOutsideEntriesItInherited() throws Exception {
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      Node folder = ((Node) johnSession.getItem(DOCUMENTS)).addNode("open-" + UUID.randomUUID(), "nt:folder");
      setPermissions(folder, Map.of("member:/spaces/team", EVERY_RIGHT, "stranger", new String[] { PermissionType.READ }));
      Node document = folder.addNode("plan.txt", "nt:file");
      Node content = document.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      document.addMixin("mix:referenceable");
      johnSession.save();
      documentId = ((ExtendedNode) document).getIdentifier();
      itemId = trashStorage.moveToTrash(document, systemProvider, "john");
    } finally {
      johnSession.logout();
    }
    SharedOutsideDocument listed = outsideAccess();
    assertEquals(List.of("stranger"), listed.outsideIdentities());
    assertTrue(listed.trashed());

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals);

    assertEquals(List.of("stranger"), revoked.outsideIdentities());
    List<String> kept = valuesOf("exo:recycleBinPermissions");
    assertTrue(kept.stream().noneMatch(entry -> entry.startsWith("stranger ")), kept.toString());
    assertTrue(kept.stream().anyMatch(entry -> entry.startsWith("member:/spaces/team ")), kept.toString());
    assertNull(outsideAccess());
  }

  /**
   * A quarantined document of the space is listed and revoked as one of the
   * trash is, and its unindex is queued once its list is saved: the list the
   * repository holds at that moment names the stranger no more. Mutants: the
   * quarantine left out of the revoke; no unindex queued; the unindex queued
   * ahead of the save.
   */
  @Test
  void aQuarantinedDocumentIsListedAndRevokedAsADocumentOfTheTrashIs() throws Exception {
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "stranger", new String[] { PermissionType.READ }));
    quarantine(path);
    SharedOutsideDocument listed = outsideAccess();
    assertEquals(List.of("stranger"), listed.outsideIdentities());
    assertTrue(listed.trashed());
    List<Set<String>> savedWhenUnindexed = new ArrayList<>();
    org.mockito.Mockito.doAnswer(invocation -> {
      savedWhenUnindexed.add(accessList().keySet());
      return null;
    }).when(indexingService).unindex("file", documentId);

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals);

    assertEquals(List.of("stranger"), revoked.outsideIdentities());
    assertTrue(revoked.trashed());
    assertEquals(Set.of("john"), accessList().keySet());
    assertEquals(List.of(Set.of("john")), savedWhenUnindexed);
    assertNull(outsideAccess());
  }

  /** A checked-in document is revoked as another is: the repository writes an access list on a checked-in node. */
  @Test
  void aCheckedInDocumentIsRevoked() throws Exception {
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "any", new String[] { PermissionType.READ }));
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node document = (Node) session.getItem(path);
      document.addMixin("mix:versionable");
      session.save();
      document.checkin();
    } finally {
      session.logout();
    }

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals);

    assertEquals(List.of("any"), revoked.outsideIdentities());
    assertEquals(Set.of("john"), accessList().keySet());
    assertFalse(reads(STRANGER));
  }

  /**
   * A document that left the space, and a shortcut (D-13), are not the
   * space's to revoke: nothing is answered and nothing is written. Mutant: a
   * shortcut written.
   */
  @Test
  void aDocumentOfAnotherSpaceAndAShortcutAreLeftAsTheyAre() throws Exception {
    String[] read = { PermissionType.READ };
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "stranger", read));
    String linkId;
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node link = ((Node) session.getItem(DOCUMENTS)).addNode("link-" + UUID.randomUUID(), "exo:symlink");
      link.setProperty("exo:uuid", documentId);
      link.setProperty("exo:workspace", WORKSPACE);
      link.addMixin("mix:referenceable");
      setPermissions(link, Map.of("member:/spaces/team", EVERY_RIGHT, "stranger", read));
      session.save();
      linkId = ((ExtendedNode) link).getIdentifier();
    } finally {
      session.logout();
    }

    assertNull(exposureStorage.revokeOutsideAccess(space, linkId, "john"::equals));
    assertNull(exposureStorage.revokeOutsideAccess(space, UUID.randomUUID().toString(), "john"::equals));
    moveAsSystem(path, OTHER_DOCUMENTS + path.substring(path.lastIndexOf('/')));
    assertNull(exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals));

    assertTrue(accessList().containsKey("stranger"), accessList().toString());
    String targetId = documentId;
    documentId = linkId;
    assertTrue(accessList().containsKey("stranger"), accessList().toString());
    documentId = targetId;
  }

  /**
   * The trash and the quarantine hold every space's documents: one that
   * another space deleted, or that was taken from another space's drive, is
   * not this space's to revoke. Nothing is answered, and its list and the
   * access it keeps for its restore stay as they were. Mutant: the space not
   * checked.
   */
  @Test
  void aDocumentOfAnotherSpaceInTheTrashOrTheQuarantineIsLeftAsItIs() throws Exception {
    String[] read = { PermissionType.READ };
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "stranger", read, "any", read));
    String otherPath = OTHER_DOCUMENTS + path.substring(path.lastIndexOf('/'));
    moveAsSystem(path, otherPath);
    trash(otherPath);
    assertTrue(pathOfTheDocument().startsWith("/Trash/Groups/spaces/other/"), pathOfTheDocument());
    Map<String, List<String>> deleted = accessList();
    List<String> keptReaders = valuesOf("exo:restoreReaders");
    assertTrue(deleted.containsKey("stranger"), deleted.toString());
    assertEquals(List.of("any"), keptReaders);

    assertNull(exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals));

    assertEquals(deleted, accessList());
    assertEquals(keptReaders, valuesOf("exo:restoreReaders"));

    String quarantinedPath = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "stranger", read));
    String otherQuarantinedPath = OTHER_DOCUMENTS + quarantinedPath.substring(quarantinedPath.lastIndexOf('/'));
    moveAsSystem(quarantinedPath, otherQuarantinedPath);
    quarantine(otherQuarantinedPath);
    Map<String, List<String>> quarantined = accessList();
    assertTrue(quarantined.containsKey("stranger"), quarantined.toString());

    assertNull(exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals));

    assertEquals(quarantined, accessList());
  }

  /**
   * A document deleted with folders above it goes back with them: the nearest
   * of those folders that carries a list of its own gives its inside entries,
   * not the deleted folder above it. Mutant: the folders deleted above it not
   * read.
   */
  @Test
  void aDocumentDeletedBelowTwoFoldersTakesTheInsideEntriesOfTheNearestWithAList() throws Exception {
    String[] read = { PermissionType.READ };
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "stranger", read));
    String top = addFolder(DOCUMENTS, Map.of("member:/spaces/team", EVERY_RIGHT));
    String inner = addFolder(top, Map.of("manager:/spaces/team", EVERY_RIGHT));
    moveInto(path, inner);
    trash(top);

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, user -> false);

    assertEquals(List.of("john", "stranger"), revoked.outsideIdentities());
    assertEquals(Set.of("manager:/spaces/team"), accessList().keySet());
  }

  /**
   * A document deleted with a folder that carries no list of its own takes
   * the inside entries of the folder that deleted folder goes back to, not
   * those of the drive root. Mutant: nothing read once the deleted folder is
   * reached.
   */
  @Test
  void aDocumentDeletedWithAFolderWithoutAListTakesTheInsideEntriesOfTheFolderItGoesBackTo() throws Exception {
    String[] read = { PermissionType.READ };
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "stranger", read));
    String outer = addFolder(DOCUMENTS, Map.of("manager:/spaces/team", EVERY_RIGHT));
    String plain = addFolder(outer, null);
    moveInto(path, plain);
    trash(plain);

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, user -> false);

    assertEquals(List.of("john", "stranger"), revoked.outsideIdentities());
    assertEquals(Set.of("manager:/spaces/team"), accessList().keySet());
  }

  /**
   * A quarantined document whose own list names only identities outside the
   * space takes the inside entries of the folder it is released to, not those
   * of the quarantine. Mutant: the quarantine's folder read.
   */
  @Test
  void aQuarantinedDocumentWithOnlyOutsideIdentitiesTakesTheInsideEntriesOfTheFolderItIsReleasedTo() throws Exception {
    String[] read = { PermissionType.READ };
    String path = createAsJohn(DOCUMENTS, Map.of("john", EVERY_RIGHT, "stranger", read));
    String managers = addFolder(DOCUMENTS, Map.of("manager:/spaces/team", EVERY_RIGHT));
    quarantine(moveInto(path, managers));

    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, user -> false);

    assertEquals(List.of("john", "stranger"), revoked.outsideIdentities());
    assertTrue(revoked.trashed());
    assertEquals(Set.of("manager:/spaces/team"), accessList().keySet());
  }

  /**
   * A node of the space's group that lies out of its Documents drive, of the
   * trash and of the quarantine is no row of the list: a revoke naming it
   * answers nothing and writes nothing. Mutant: any node of the space's group
   * revoked.
   */
  @Test
  void aNodeOfTheSpaceOutOfItsDriveIsLeftAsItIs() throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node data = ((Node) session.getItem("/Groups/spaces/team")).addNode("ApplicationData-" + UUID.randomUUID(), "nt:folder");
      data.addMixin("mix:referenceable");
      setPermissions(data, Map.of("*:/spaces/team", EVERY_RIGHT, "any", new String[] { PermissionType.READ }));
      session.save();
      documentId = ((ExtendedNode) data).getIdentifier();
    } finally {
      session.logout();
    }

    assertNull(exposureStorage.revokeOutsideAccess(space, documentId, "john"::equals));

    assertTrue(accessList().containsKey("any"), accessList().toString());
  }

  /** Adds a folder through a system session, with a list of its own or none, and returns its path */
  private String addFolder(String parentPath, Map<String, String[]> permissions) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node folder = ((Node) session.getItem(parentPath)).addNode("folder-" + UUID.randomUUID(), "nt:folder");
      folder.addMixin("mix:referenceable");
      if (permissions != null) {
        setPermissions(folder, permissions);
      }
      session.save();
      return folder.getPath();
    } finally {
      session.logout();
    }
  }

  /** Moves a node into a folder through a system session and returns its new path */
  private String moveInto(String path, String folderPath) throws Exception {
    String destination = folderPath + path.substring(path.lastIndexOf('/'));
    moveAsSystem(path, destination);
    return destination;
  }

  /** Deletes the node at a path to the trash, as john */
  private void trash(String path) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      itemId = trashStorage.moveToTrash((Node) session.getItem(path), systemProvider, "john");
    } finally {
      session.logout();
    }
    assertNotNull(itemId);
  }

  /** This test's document as the shared-outside list names it, null when it is not listed: john is a member */
  private SharedOutsideDocument outsideAccess() {
    return exposureStorage.getOutsideAccess(space, "john"::equals, Set.of())
                          .stream()
                          .filter(document -> documentId.equals(document.document().id()))
                          .findFirst()
                          .orElse(null);
  }

  /** The values a property of this test's document holds, none when it has no such property */
  private List<String> valuesOf(String property) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node document = ((ExtendedSession) session).getNodeByIdentifier(documentId);
      List<String> values = new ArrayList<>();
      if (document.hasProperty(property)) {
        for (javax.jcr.Value value : document.getProperty(property).getValues()) {
          values.add(value.getString());
        }
      }
      return values;
    } finally {
      session.logout();
    }
  }

  private static void buildServices() throws Exception {
    space = new Space();
    space.setId("1");
    space.setPrettyName("team");
    space.setGroupId("/spaces/team");
    SpaceService spaceService = mock(SpaceService.class);
    when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(space);
    when(spaceService.getSpaceByPrettyName("team")).thenReturn(space);
    when(spaceService.isMember("1", "john")).thenReturn(true);
    Space otherSpace = new Space();
    otherSpace.setId("2");
    otherSpace.setPrettyName("other");
    otherSpace.setGroupId("/spaces/other");
    when(spaceService.getSpaceByGroupId("/spaces/other")).thenReturn(otherSpace);
    when(spaceService.getSpaceByPrettyName("other")).thenReturn(otherSpace);
    org.exoplatform.social.core.identity.model.Identity spaceIdentity =
                                                                      new org.exoplatform.social.core.identity.model.Identity("space",
                                                                                                                              "team");
    spaceIdentity.setId("20");
    IdentityManager identityManager = mock(IdentityManager.class);
    when(identityManager.getOrCreateSpaceIdentity("team")).thenReturn(spaceIdentity);
    when(identityManager.getIdentity("20")).thenReturn(spaceIdentity);
    org.exoplatform.social.core.identity.model.Identity otherSpaceIdentity =
                                                                           new org.exoplatform.social.core.identity.model.Identity("space",
                                                                                                                                   "other");
    otherSpaceIdentity.setId("21");
    when(identityManager.getOrCreateSpaceIdentity("other")).thenReturn(otherSpaceIdentity);
    when(identityManager.getIdentity("21")).thenReturn(otherSpaceIdentity);
    NodeHierarchyCreator nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
    when(nodeHierarchyCreator.getJcrPath("groupsPath")).thenReturn("/Groups");
    systemProvider = SessionProvider.createSystemProvider();
    SessionProviderService sessionProviderService = mock(SessionProviderService.class);
    when(sessionProviderService.getSystemSessionProvider(any())).thenReturn(systemProvider);

    trashService = new TrashServiceImpl(repositoryService, mock(LinkManager.class), trashParams());
    trashStorage = new TrashStorageImpl(repositoryService,
                                        sessionProviderService,
                                        mock(ListenerService.class),
                                        nodeHierarchyCreator,
                                        identityManager,
                                        spaceService,
                                        trashService,
                                        trashParams()) {
      @Override
      RecycleBinService getRecycleBinService() {
        return mock(RecycleBinService.class);
      }
    };
    spaceSecurityService = mock(SpaceSecurityService.class);
    teamSettings = mock(SpaceSecuritySettings.class);
    when(spaceSecurityService.getSettings(1L)).thenReturn(teamSettings);
    binGuard = new DocumentSpaceGuard(spaceService,
                                      spaceSecurityService,
                                      nodeHierarchyCreator,
                                      mock(LinkManager.class),
                                      trashService,
                                      repositoryService);
    recycleBinStorage = new JCRRecycleBinStorage(repositoryService, trashStorage, nodeHierarchyCreator, identityManager, spaceService) {
      @Override
      DocumentSpaceGuard getDocumentSpaceGuard() {
        return binGuard;
      }
    };
    driveMark = new JCRRecycleBinDriveMark(nodeHierarchyCreator, identityManager, spaceService);
    DocumentSpaceGuard guard = new DocumentSpaceGuard(spaceService,
                                                      null,
                                                      nodeHierarchyCreator,
                                                      mock(LinkManager.class),
                                                      trashService,
                                                      repositoryService);
    indexingService = mock(IndexingService.class);
    exposureStorage = new JCRSpaceDocumentsExposureStorage(repositoryService,
                                                           nodeHierarchyCreator,
                                                           trashStorage,
                                                           trashService,
                                                           indexingService) {
      @Override
      protected DocumentSpaceGuard getDocumentSpaceGuard() {
        return guard;
      }
    };
    recorder = mock(ArrivalFailureRecorder.class);
    Authenticator authenticator = mock(Authenticator.class);
    when(authenticator.createIdentity("john")).thenReturn(JOHN);
    DocumentArrival arrival = new DocumentArrival(guard, recorder, repositoryService, spaceService, authenticator);
    DocumentArrivalHandler handler = new DocumentArrivalHandler(trashStorage, repositoryService) {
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
    new DocumentMoveListener(trashStorage, handler, repositoryService, mock(UserACL.class)).init();
  }

  /**
   * Creates a document of the space as john, with the list given, and deletes
   * it as john: it becomes this test's document and item.
   */
  private void deleteAsJohn(Map<String, String[]> permissions) throws Exception {
    deleteAsJohn(permissions, "text/plain");
  }

  /**
   * Creates a document of the space as john, stored with the type and the
   * list given, and deletes it as john: it becomes this test's document and
   * item.
   */
  private void deleteAsJohn(Map<String, String[]> permissions, String mimeType) throws Exception {
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      Node document = ((Node) johnSession.getItem(DOCUMENTS)).addNode("kept-" + UUID.randomUUID() + ".txt", "nt:file");
      Node content = document.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", mimeType);
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      document.addMixin("mix:referenceable");
      document.addMixin("exo:owneable");
      setPermissions(document, permissions);
      johnSession.save();
      documentId = ((ExtendedNode) document).getIdentifier();
      itemId = trashStorage.moveToTrash(document, systemProvider, "john");
    } finally {
      johnSession.logout();
    }
    assertNotNull(itemId);
    assertFalse(accessList().containsKey("any"), accessList().toString());
  }

  private void restore(Identity restorer) throws Exception {
    ConversationState.setCurrent(new ConversationState(restorer));
    try {
      recycleBinStorage.restoreItem(itemId, restorer, false);
    } finally {
      ConversationState.setCurrent(null);
    }
    assertTrue(pathOfTheDocument().startsWith(DOCUMENTS + "/"), pathOfTheDocument());
  }

  /**
   * Creates a document of john's in the folder given, with the list given: it
   * becomes this test's document.
   *
   * @return its path
   */
  private String createAsJohn(String folderPath, Map<String, String[]> permissions) throws Exception {
    Session johnSession = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      Node document = ((Node) johnSession.getItem(folderPath)).addNode("file-" + UUID.randomUUID() + ".txt", "nt:file");
      Node content = document.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      document.addMixin("mix:referenceable");
      document.addMixin("exo:owneable");
      setPermissions(document, permissions);
      johnSession.save();
      documentId = ((ExtendedNode) document).getIdentifier();
      return document.getPath();
    } finally {
      johnSession.logout();
    }
  }

  private void moveAsSystem(String sourcePath, String destinationPath) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      session.move(sourcePath, destinationPath);
      session.save();
    } finally {
      session.logout();
    }
  }

  /**
   * Puts this test's document in quarantine as dlp does: a workspace move,
   * then the path it goes back to and the drive it was taken from, saved.
   *
   * @return its path in the quarantine
   */
  private String quarantine(String path) throws Exception {
    String quarantinePath = QUARANTINE + path.substring(path.lastIndexOf('/'));
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      session.getWorkspace().move(path, quarantinePath);
      Node quarantined = (Node) session.getItem(quarantinePath);
      quarantined.addMixin("exo:restoreLocation");
      quarantined.setProperty("exo:restorePath", path);
      driveMark.mark(quarantined, path);
      session.save();
    } finally {
      session.logout();
    }
    return quarantinePath;
  }

  /**
   * Releases this test's document as john, as dlp does: back to the path it
   * records, through the drive mark, whose mark it then takes off.
   */
  private void release(String quarantinePath) throws Exception {
    ConversationState.setCurrent(new ConversationState(JOHN));
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      String restorePath = ((Node) session.getItem(quarantinePath)).getProperty("exo:restorePath").getString();
      driveMark.moveBack(session, quarantinePath, restorePath);
      Node released = ((ExtendedSession) session).getNodeByIdentifier(documentId);
      driveMark.unmark(released);
      released.removeMixin("exo:restoreLocation");
      session.save();
    } finally {
      session.logout();
      ConversationState.setCurrent(null);
    }
  }

  private void restoreThroughTheTrash(Identity restorer) throws Exception {
    ConversationState.setCurrent(new ConversationState(restorer));
    try {
      trashStorage.restoreFromTrash(pathOfTheDocument(), systemProvider);
    } finally {
      ConversationState.setCurrent(null);
    }
    assertTrue(pathOfTheDocument().startsWith(DOCUMENTS + "/"), pathOfTheDocument());
  }

  private boolean isMarked() throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      return ((ExtendedSession) session).getNodeByIdentifier(documentId).isNodeType("exo:recycleBinItem");
    } finally {
      session.logout();
    }
  }

  /** This test's document, when it is shared outside the space: john is a member */
  private List<String> sharedOutside() {
    return exposureStorage.getSharedOutsideDocuments(space, "john"::equals, Set.of())
                          .stream()
                          .map(ExposedDocument::id)
                          .filter(documentId::equals)
                          .toList();
  }

  private boolean reads(Identity identity) throws Exception {
    String path = pathOfTheDocument();
    Session session = UserSessions.of(repository, WORKSPACE, identity);
    try {
      session.checkPermission(path, PermissionType.READ);
      return true;
    } catch (AccessControlException e) {
      return false;
    } finally {
      session.logout();
    }
  }

  private String pathOfTheDocument() throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      return ((ExtendedSession) session).getNodeByIdentifier(documentId).getPath();
    } finally {
      session.logout();
    }
  }

  private Map<String, List<String>> accessList() throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Map<String, List<String>> list = new LinkedHashMap<>();
      ExtendedNode document = (ExtendedNode) ((ExtendedSession) session).getNodeByIdentifier(documentId);
      for (AccessControlEntry entry : document.getACL().getPermissionEntries()) {
        list.computeIfAbsent(entry.getIdentity(), identity -> new ArrayList<>()).add(entry.getPermission());
      }
      return list;
    } finally {
      session.logout();
    }
  }

  private static void setPermissions(Node node, Map<String, String[]> permissions) throws Exception {
    node.addMixin("exo:privilegeable");
    ((ExtendedNode) node).setPermissions(permissions);
  }

  private static String property(String name, boolean multiple) {
    return "<propertyDefinition name=\"" + name + "\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
        + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"" + multiple + "\"><valueConstraints/></propertyDefinition>";
  }

  private static InitParams trashParams() {
    InitParams params = new InitParams();
    for (String[] param : List.of(new String[] { "trashWorkspace", WORKSPACE }, new String[] { "trashHomeNodePath", "/Trash" })) {
      ValueParam valueParam = new ValueParam();
      valueParam.setName(param[0]);
      valueParam.setValue(param[1]);
      params.addParameter(valueParam);
    }
    return params;
  }

}
