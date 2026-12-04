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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.Value;
import javax.jcr.version.Version;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.services.cms.BasePath;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.link.LinkManager;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessControlEntry;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.UserSessions;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * {@link JCRDocumentFileStorage#restoreVersion} keeping a space document's
 * current list, on a real JCR repository (TR-N1, US14: a version restore keeps
 * the document's current access; the version checked in after the restore
 * holds none of the creator's entry). The restore and the checkin run in the
 * restoring user's session, the put-back through a fresh system session in
 * between: what the repository writes on the document and on the new
 * version, its frozen list and the version node's own list, is the engine's,
 * which a mocked test cannot show. Same harness as
 * {@code DocumentMoveRepositoryTest}; the space is mocked.
 */
class JCRDocumentFileStorageVersionRepositoryTest {

  private static final String         WORKSPACE   = JcrAclRepository.WORKSPACE;

  private static final String[]       EVERY_RIGHT = PermissionType.ALL;

  private static final Identity       JOHN        = new Identity("john",
                                                                 List.of(new MembershipEntry("/spaces/team", "member")));

  private static ManageableRepository repository;

  private static RepositoryService    repositoryService;

  private static IdentityRegistry     identityRegistry;

  private String                      root;

  private String                      documentId;

  private JCRDocumentFileStorage      storage;

  private ArrivalFailureRecorder      recorder;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repository = JcrAclRepository.start();
    repositoryService = JcrAclRepository.repositoryService();
    identityRegistry = JcrAclRepository.component(IdentityRegistry.class);
  }

  /**
   * A document its creator made in a space's folder and versioned while its
   * list named them, then handed the space's access: the creator's entry
   * removed from its current list, which the space's members' entry stands
   * for.
   */
  @BeforeEach
  void setUp() throws Exception {
    root = "/v" + UUID.randomUUID().toString().replace("-", "");
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      Node rootNode = system.getRootNode().addNode(root.substring(1), "nt:unstructured");
      ExtendedNode documents = (ExtendedNode) rootNode.addNode("Groups", "nt:folder")
                                                      .addNode("spaces", "nt:folder")
                                                      .addNode("team", "nt:folder")
                                                      .addNode("Documents", "nt:folder");
      documents.addMixin("exo:privilegeable");
      documents.setPermissions(Map.of("*:/spaces/team", EVERY_RIGHT, "*:/platform/administrators", EVERY_RIGHT));
      system.save();
    } finally {
      system.logout();
    }
    Session john = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      Node file = ((Node) john.getItem(root + "/Groups/spaces/team/Documents")).addNode("report.txt", "nt:file");
      Node content = file.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("first".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      file.addMixin("exo:owneable");
      file.addMixin("exo:privilegeable");
      file.addMixin("mix:versionable");
      ((ExtendedNode) file).setPermissions(Map.of("john", EVERY_RIGHT, "*:/spaces/team", EVERY_RIGHT));
      john.save();
      documentId = ((ExtendedNode) file).getIdentifier();
      file.checkin();
      file.checkout();
    } finally {
      john.logout();
    }
    system = repository.getSystemSession(WORKSPACE);
    try {
      ExtendedNode file = (ExtendedNode) ((ExtendedSession) system).getNodeByIdentifier(documentId);
      file.removePermission("john");
      file.save();
    } finally {
      system.logout();
    }
    assertFalse(accessList(documentId).containsKey("john"));

    identityRegistry.register(JOHN);
    Space space = new Space();
    space.setId("1");
    space.setGroupId("/spaces/team");
    SpaceService spaceService = mock(SpaceService.class);
    when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(space);
    NodeHierarchyCreator nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
    when(nodeHierarchyCreator.getJcrPath(BasePath.CMS_GROUPS_PATH)).thenReturn(root + "/Groups");
    DocumentSpaceGuard guard = new DocumentSpaceGuard(spaceService,
                                                      null,
                                                      nodeHierarchyCreator,
                                                      mock(LinkManager.class),
                                                      mock(TrashService.class),
                                                      repositoryService);
    recorder = mock(ArrivalFailureRecorder.class);
    storage = spy(new JCRDocumentFileStorage(null,
                                             repositoryService,
                                             null,
                                             mock(IdentityManager.class),
                                             spaceService,
                                             null,
                                             null,
                                             identityRegistry,
                                             null,
                                             null,
                                             null,
                                             mock(TrashStorage.class)));
    doReturn(guard).when(storage).getDocumentSpaceGuard();
    doReturn(recorder).when(storage).getArrivalFailureRecorder();
    ConversationState.setCurrent(new ConversationState(JOHN));
  }

  @AfterEach
  void tearDown() throws Exception {
    ConversationState.setCurrent(null);
    identityRegistry.unregister("john");
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      system.getItem(root).remove();
      system.save();
    } finally {
      system.logout();
    }
  }

  /**
   * The creator restores the version taken while the list named them: the
   * document keeps its current list, and the version checked in after the
   * restore holds none of the creator's entry, on its frozen list, which a
   * later restore brings back, nor on the version node's own list. The
   * repository builds that list from the version history's entries and the
   * document's list as the restoring session holds it (jcr NodeImpl#checkin,
   * VersionHistoryImpl#addVersion), read before the restore: here the list
   * put back, so its assertion holds whether the put-back runs before the
   * checkin or after it, and only the frozen list tells those apart. Mutants:
   * no put-back (the document names the creator), the put-back after the
   * checkin (the new version's frozen list names them).
   */
  @Test
  void aVersionRestoreKeepsTheCurrentListOnTheDocumentAndItsNewVersion() throws Exception {
    String versionId = firstVersionId();

    storage.restoreVersion(versionId, "john", true);

    Map<String, List<String>> list = accessList(documentId);
    assertFalse(list.containsKey("john"), list.toString());
    assertTrue(list.get("*:/spaces/team").containsAll(List.of(EVERY_RIGHT)), list.toString());
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      Node document = ((ExtendedSession) system).getNodeByIdentifier(documentId);
      Version newVersion = document.getBaseVersion();
      List<String> frozenList = new ArrayList<>();
      for (Value value : newVersion.getNode("jcr:frozenNode").getProperty("exo:permissions").getValues()) {
        frozenList.add(value.getString());
      }
      assertTrue(frozenList.stream().noneMatch(entry -> entry.startsWith("john ")), frozenList.toString());
      Map<String, List<String>> versionList = list((ExtendedNode) newVersion);
      assertFalse(versionList.containsKey("john"), versionList.toString());
    } finally {
      system.logout();
    }
    verify(recorder, never()).record(any());
  }

  private String firstVersionId() throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      Node document = ((ExtendedSession) system).getNodeByIdentifier(documentId);
      return document.getBaseVersion().getUUID();
    } finally {
      system.logout();
    }
  }

  private Map<String, List<String>> accessList(String id) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      return list((ExtendedNode) ((ExtendedSession) system).getNodeByIdentifier(id));
    } finally {
      system.logout();
    }
  }

  private static Map<String, List<String>> list(ExtendedNode node) throws Exception {
    Map<String, List<String>> list = new LinkedHashMap<>();
    for (AccessControlEntry entry : node.getACL().getPermissionEntries()) {
      list.computeIfAbsent(entry.getIdentity(), identity -> new ArrayList<>()).add(entry.getPermission());
    }
    return list;
  }

}
