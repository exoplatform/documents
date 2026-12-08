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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.JcrAclRepository;
import org.exoplatform.documents.webdav.model.WebDavException;
import org.exoplatform.services.cms.BasePath;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.ArrivalOutcome;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.link.LinkManager;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessControlEntry;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.UserSessions;
import org.exoplatform.services.security.Authenticator;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * The documents WebDAV COPY into a space's drive on a real JCR repository,
 * with ecms's real {@link DocumentArrival}: the copy keeps its source's lists
 * and owner, its names are written through a system session, and the
 * arrival, or the deletion that undoes the copy when the arrival or the
 * names fail, commits node by node through fresh system sessions. No
 * transaction holds the steps together: the spec rules one out, so this
 * compensation stands in for it and is pinned on the repository. Same harness
 * as {@code DocumentMoveRepositoryTest}; the WebDAV paths, the name mapping and
 * the space are mocked.
 */
class WebdavCopyRepositoryTest {

  private static final String         WORKSPACE   = JcrAclRepository.WORKSPACE;

  private static final String[]       EVERY_RIGHT = PermissionType.ALL;

  private static final Identity       JOHN        = new Identity("john",
                                                                 List.of(new MembershipEntry("/spaces/team", "member")));

  /** Another user, who keeps a document of his own in a folder of john's */
  private static final Identity       PAUL        = new Identity("paul");

  /** Another space, whose members read paul's document */
  private static final String         OTHER_SPACE = "*:/spaces/other";

  private static ManageableRepository repository;

  private static RepositoryService    repositoryService;

  private String                      root;

  private String                      source;

  private String                      folder;

  private PathCommandHandler          pathCommandHandler;

  private WebdavWriteCommandHandler   handler;

  private DocumentArrival             arrival;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repository = JcrAclRepository.start();
    repositoryService = JcrAclRepository.repositoryService();
  }

  @BeforeEach
  void setUp() throws Exception {
    root = "/w" + UUID.randomUUID().toString().replace("-", "");
    source = root + "/Users/john/Private/report.txt";
    folder = root + "/Groups/spaces/team/Documents";
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      Node rootNode = system.getRootNode().addNode(root.substring(1), "nt:unstructured");
      ExtendedNode privateFolder = (ExtendedNode) rootNode.addNode("Users", "nt:folder")
                                                          .addNode("john", "nt:folder")
                                                          .addNode("Private", "nt:folder");
      privateFolder.addMixin("exo:privilegeable");
      privateFolder.setPermissions(Map.of("john", EVERY_RIGHT, "*:/platform/administrators", EVERY_RIGHT));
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
      Node file = ((Node) john.getItem(root + "/Users/john/Private")).addNode("report.txt", "nt:file");
      Node content = file.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8)));
      content.setProperty("jcr:mimeType", "text/plain");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      file.addMixin("exo:owneable");
      file.addMixin("exo:privilegeable");
      file.addMixin("exo:sortable");
      ((ExtendedNode) file).setPermissions(Map.of("john", EVERY_RIGHT, "mary", new String[] { PermissionType.READ }));
      john.save();
    } finally {
      john.logout();
    }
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
    arrival = spy(new DocumentArrival(guard,
                                      mock(ArrivalFailureRecorder.class),
                                      repositoryService,
                                      spaceService,
                                      mock(Authenticator.class)));
    pathCommandHandler = mock(PathCommandHandler.class);
    when(pathCommandHandler.resolveToJcrPath(any(), eq("/john/report.txt"))).thenReturn(source);
    when(pathCommandHandler.resolveToJcrPath(any(), eq("/team"))).thenReturn(folder);
    when(pathCommandHandler.resolveToJcrPath(any(), eq("/team/report.txt"))).thenThrow(new WebDavException(404, "missing"));
    when(pathCommandHandler.getLastVisibleSegment(anyString())).thenReturn("report.txt");
    when(pathCommandHandler.toTechnicalName("report.txt")).thenReturn("report.txt");
    when(pathCommandHandler.allocateTechnicalName(any(), eq(folder), eq("report.txt"))).thenReturn("report.txt");
    handler = spy(new WebdavWriteCommandHandler(mock(SessionProviderService.class),
                                                repositoryService,
                                                mock(TrashStorage.class),
                                                mock(SettingService.class),
                                                pathCommandHandler));
    doReturn(guard).when(handler).getDocumentSpaceGuard();
    doReturn(arrival).when(handler).getDocumentArrival();
  }

  @AfterEach
  void tearDown() throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      system.getItem(root).remove();
      system.save();
    } finally {
      system.logout();
    }
  }

  /**
   * A COPY by its creator into a space's folder: the copy is named through a
   * system session and arrives, its creator's entry removed and the folder's
   * entries merged, the source untouched.
   */
  @Test
  void aCopyIntoASpaceArrives() throws Exception {
    copyAsJohn();

    String copyPath = folder + "/report.txt";
    Map<String, List<String>> list = accessList(copyPath);
    assertFalse(list.containsKey("john"), list.toString());
    assertEquals(List.of(PermissionType.READ), list.get("mary"));
    assertTrue(list.get("*:/spaces/team").containsAll(List.of(EVERY_RIGHT)), list.toString());
    assertEquals("report.txt", property(copyPath, "exo:title"));
    assertTrue(accessList(source).containsKey("john"));
  }

  /**
   * A COPY onto a free name whose arrival fails answers 500 and leaves no
   * copy: the deletion by id through a fresh system session commits. Mutant:
   * the deletion dropped (the copy stays with its source's lists).
   */
  @Test
  void aCopyOntoAFreeNameWhoseArrivalFailsLeavesNoCopy() throws Exception {
    ArrivalOutcome failed = mock(ArrivalOutcome.class);
    when(failed.isComplete()).thenReturn(false);
    when(failed.getFailedNodeIds()).thenReturn(List.of("copy"));
    doReturn(failed).when(arrival).arrive(eq(WORKSPACE), anyString(), any(), any());

    WebDavException exception = assertThrows(WebDavException.class, this::copyAsJohn);

    assertEquals(500, exception.getHttpError());
    assertFalse(exists(folder + "/report.txt"));
    assertTrue(exists(source));
  }

  /**
   * A COPY onto a free name whose names cannot be written answers 500 and
   * leaves no copy, the failed save's changes discarded before the deletion.
   * Mutant: the deletion dropped.
   */
  @Test
  void aCopyOntoAFreeNameWhoseNamesCannotBeWrittenLeavesNoCopy() throws Exception {
    doThrow(new IllegalStateException("mapping down")).when(pathCommandHandler)
                                                      .saveMapping(any(), anyString(), anyString(), any());

    WebDavException exception = assertThrows(WebDavException.class, this::copyAsJohn);

    assertEquals(500, exception.getHttpError());
    assertFalse(exists(folder + "/report.txt"));
  }

  /**
   * A COPY by john of a folder of his holding a document of paul's he cannot
   * read: the repository copies it all the same, and the arrival runs for
   * the identity the WebDAV session copies under. The folder and john's
   * document take the space's entries; the copy of paul's keeps its list
   * and its owner, paul's entry gone since the folder no longer grants it,
   * and takes none, so the space's members do not read it. Mutants: the
   * origin built without the session's identity (john's document takes
   * nothing); every node merged (paul's document opens to the space).
   */
  @Test
  void aCopyOfAFolderKeepsTheListOfADocumentItsCopierCannotRead() throws Exception {
    String project = root + "/Users/john/Private/project";
    Session john = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      ExtendedNode folderNode = (ExtendedNode) ((Node) john.getItem(root + "/Users/john/Private")).addNode("project", "nt:folder");
      folderNode.addMixin("exo:owneable");
      folderNode.addMixin("exo:privilegeable");
      folderNode.setPermissions(Map.of("john", EVERY_RIGHT, "paul", EVERY_RIGHT));
      john.save();
    } finally {
      john.logout();
    }
    file(project + "/plan.txt", JOHN, Map.of("john", EVERY_RIGHT, "mary", new String[] { PermissionType.READ }));
    file(project + "/secret.txt", PAUL, Map.of("paul", EVERY_RIGHT, OTHER_SPACE, new String[] { PermissionType.READ }));
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      ((ExtendedNode) system.getItem(project)).setPermissions(Map.of("john", EVERY_RIGHT));
      system.save();
    } finally {
      system.logout();
    }
    when(pathCommandHandler.resolveToJcrPath(any(), eq("/john/project"))).thenReturn(project);
    when(pathCommandHandler.resolveToJcrPath(any(), eq("/team/project"))).thenThrow(new WebDavException(404, "missing"));
    when(pathCommandHandler.getLastVisibleSegment("/team/project")).thenReturn("project");
    when(pathCommandHandler.toTechnicalName("project")).thenReturn("project");
    when(pathCommandHandler.allocateTechnicalName(any(), eq(folder), eq("project"))).thenReturn("project");

    Session copier = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      handler.copy(copier, "/john/project", "/team/project", true, true);
    } finally {
      copier.logout();
    }

    Map<String, List<String>> folderList = accessList(folder + "/project");
    assertFalse(folderList.containsKey("john"), folderList.toString());
    assertTrue(folderList.get("*:/spaces/team").containsAll(List.of(EVERY_RIGHT)), folderList.toString());
    Map<String, List<String>> johns = accessList(folder + "/project/plan.txt");
    assertFalse(johns.containsKey("john"), johns.toString());
    assertEquals(List.of(PermissionType.READ), johns.get("mary"));
    assertTrue(johns.get("*:/spaces/team").containsAll(List.of(EVERY_RIGHT)), johns.toString());
    assertEquals(Map.of(OTHER_SPACE, List.of(PermissionType.READ)), accessList(folder + "/project/secret.txt"));
    assertEquals("paul", owner(folder + "/project/secret.txt"));
  }

  private void file(String path, Identity creator, Map<String, String[]> list) throws Exception {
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
    } finally {
      session.logout();
    }
  }

  private String owner(String path) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      return ((ExtendedNode) system.getItem(path)).getACL().getOwner();
    } finally {
      system.logout();
    }
  }

  private void copyAsJohn() throws Exception {
    Session john = UserSessions.of(repository, WORKSPACE, JOHN);
    try {
      handler.copy(john, "/john/report.txt", "/team/report.txt", true, true);
    } finally {
      john.logout();
    }
  }

  private boolean exists(String path) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      return system.itemExists(path);
    } finally {
      system.logout();
    }
  }

  private String property(String path, String name) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      return ((Node) system.getItem(path)).getProperty(name).getString();
    } finally {
      system.logout();
    }
  }

  private Map<String, List<String>> accessList(String path) throws Exception {
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      String id = ((ExtendedNode) system.getItem(path)).getIdentifier();
      ExtendedNode node = (ExtendedNode) ((ExtendedSession) system).getNodeByIdentifier(id);
      Map<String, List<String>> list = new LinkedHashMap<>();
      for (AccessControlEntry entry : node.getACL().getPermissionEntries()) {
        list.computeIfAbsent(entry.getIdentity(), identity -> new ArrayList<>()).add(entry.getPermission());
      }
      return list;
    } finally {
      system.logout();
    }
  }

}
