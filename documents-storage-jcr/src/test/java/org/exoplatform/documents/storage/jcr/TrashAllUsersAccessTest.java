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
 *
*/
package org.exoplatform.documents.storage.jcr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * The all-users read access of a document is withdrawn as it is moved to a bin,
 * on a repository whose permissions and their cache are the engine's own: the
 * statement reading what an item holds runs on its query engine, and the
 * permissions are withdrawn before the move, in its save, as
 * {@link TrashStorageImpl#moveToTrash} does.
 */
class TrashAllUsersAccessTest {

  private static ManageableRepository repository;

  private static Session              systemSession;

  private static TrashService         trashService = mock(TrashService.class);

  private static TrashStorageImpl     storage;

  @BeforeAll
  static void setUpRepository() throws Exception {
    RepositoryService repositoryService = JcrAclContainer.start().getComponentInstanceOfType(RepositoryService.class);
    repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    systemSession = repository.getSystemSession(repository.getConfiguration().getDefaultWorkspaceName());
    InitParams params = new InitParams();
    params.addParameter(valueParam("trashWorkspace", repository.getConfiguration().getDefaultWorkspaceName()));
    params.addParameter(valueParam("trashHomeNodePath", "/Trash"));
    storage = new TrashStorageImpl(repositoryService,
                                   mock(SessionProviderService.class),
                                   mock(ListenerService.class),
                                   mock(NodeHierarchyCreator.class),
                                   mock(IdentityManager.class),
                                   mock(SpaceService.class),
                                   trashService,
                                   params);
  }

  @AfterAll
  static void closeSession() {
    if (systemSession != null) {
      systemSession.logout();
    }
  }

  @Test
  void aFolderAndWhatItHoldsLoseTheAllUsersReadAccessInTheBin() throws Exception {
    Node root = systemSession.getRootNode();
    Node bin = closed(root.addNode("Trash", "nt:unstructured"));
    Node drive = closed(root.addNode("Drive", "nt:unstructured"));
    Node folder = sharedWithAllUsers(drive.addNode("public", "nt:unstructured"));
    Node shared = sharedWithAllUsers(folder.addNode("shared", "nt:unstructured"));
    Node inherited = folder.addNode("inherited", "nt:unstructured");
    Node own = closed(folder.addNode("own", "nt:unstructured"));
    systemSession.save();
    assertTrue(aUserOfNoGroupReads(folder.getPath()));
    assertTrue(aUserOfNoGroupReads(shared.getPath()));
    assertTrue(aUserOfNoGroupReads(inherited.getPath()));
    assertFalse(aUserOfNoGroupReads(own.getPath()));

    List<String> allUsersReaders = storage.findAllUsersReaders(systemSession, folder);
    assertEquals(List.of("", "/shared"), allUsersReaders);
    storage.withdrawAllUsersAccess(folder, allUsersReaders);
    systemSession.move(folder.getPath(), bin.getPath() + "/public");
    systemSession.save();

    assertFalse(aUserOfNoGroupReads("/Trash/public"));
    assertFalse(aUserOfNoGroupReads("/Trash/public/shared"));
    assertFalse(aUserOfNoGroupReads("/Trash/public/inherited"));
    verify(trashService).keepReadAccess(argThat(node -> hasPath(node, "/Drive/public")), eq(IdentityConstants.ANY));
    verify(trashService).keepReadAccess(argThat(node -> hasPath(node, "/Drive/public/shared")), eq(IdentityConstants.ANY));
  }

  /** Only administrators read it, and what it holds unless given more. */
  private static Node closed(Node node) throws RepositoryException {
    node.addMixin("exo:privilegeable");
    ((ExtendedNode) node).setPermissions(Map.of("*:/platform/administrators", PermissionType.ALL));
    return node;
  }

  private static Node sharedWithAllUsers(Node node) throws RepositoryException {
    node.addMixin("exo:privilegeable");
    ((ExtendedNode) node).setPermissions(Map.of("*:/platform/administrators",
                                                PermissionType.ALL,
                                                IdentityConstants.ANY,
                                                new String[] { PermissionType.READ }));
    return node;
  }

  /** Whether a user of no group reads a node, in a session of their own. */
  private static boolean aUserOfNoGroupReads(String path) throws RepositoryException {
    ConversationState caller = ConversationState.getCurrent();
    ConversationState.setCurrent(new ConversationState(new Identity("john")));
    Session userSession = repository.login(repository.getConfiguration().getDefaultWorkspaceName());
    try {
      return userSession.itemExists(path);
    } finally {
      userSession.logout();
      ConversationState.setCurrent(caller);
    }
  }

  /**
   * The node the storage was given, by the path it had then: the mock keeps
   * the node itself, which follows it to the bin.
   */
  private static boolean hasPath(Node node, String path) {
    try {
      return node != null && (path.equals(node.getPath()) || node.getPath().equals("/Trash" + path.substring("/Drive".length())));
    } catch (RepositoryException e) {
      return false;
    }
  }

  private static ValueParam valueParam(String name, String value) {
    ValueParam param = new ValueParam();
    param.setName(name);
    param.setValue(value);
    return param;
  }
}
