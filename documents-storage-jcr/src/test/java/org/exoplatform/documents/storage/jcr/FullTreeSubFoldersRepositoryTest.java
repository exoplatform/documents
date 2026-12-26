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
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.exoplatform.documents.model.FullTreeItem;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;

/**
 * The folder tree tells whether a folder holds a sub-folder the user can read,
 * against a real JCR repository, which applies the permissions of the nodes and
 * the limit of the query.
 */
class FullTreeSubFoldersRepositoryTest {

  private static final String           HOME                 = "/full-tree-sub-folders";

  private static final String           SPECIAL_NAME         = "team's 100%_plan café";

  private static final String           SYMLINK_NODE_TYPE    = nodeTypes("<nodeType name=\"exo:symlink\" isMixin=\"false\" "
      + "hasOrderableChildNodes=\"false\" primaryItemName=\"\"><supertypes><supertype>nt:hierarchyNode</supertype></supertypes>"
      + "<propertyDefinitions>" + property("exo:workspace", false) + property("exo:uuid", true)
      + "</propertyDefinitions></nodeType>");

  private static final String           HIDDENABLE_NODE_TYPE = nodeTypes("<nodeType name=\"exo:hiddenable\" isMixin=\"true\" "
      + "hasOrderableChildNodes=\"false\" primaryItemName=\"\"><supertypes/></nodeType>");

  private static final Identity         OWNER                = new Identity("owner");

  private static final Identity         SHAREE               = new Identity("sharee");

  private static Session                systemSession;

  private static JCRDocumentFileStorage storage;

  private static String                 homeId;

  @BeforeAll
  static void setUpRepository() throws Exception {
    RepositoryService repositoryService = JcrAclTestContainer.start().getComponentInstanceOfType(RepositoryService.class);
    ManageableRepository repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    systemSession = repository.getSystemSession(repository.getConfiguration().getDefaultWorkspaceName());

    ExtendedNodeTypeManager nodeTypeManager = (ExtendedNodeTypeManager) systemSession.getWorkspace().getNodeTypeManager();
    for (String nodeType : List.of(SYMLINK_NODE_TYPE, HIDDENABLE_NODE_TYPE)) {
      nodeTypeManager.registerNodeTypes(new ByteArrayInputStream(nodeType.getBytes(StandardCharsets.UTF_8)),
                                        ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                        "text/xml");
    }

    Node home = systemSession.getRootNode().addNode(HOME.substring(1), "nt:folder");
    setPermissions(home, Map.of("owner", PermissionType.ALL, "sharee", new String[] { PermissionType.READ }));
    home.addNode("files", "nt:folder").addNode("a.txt", "nt:file").addNode("jcr:content", "nt:unstructured");
    Node hidden = home.addNode("hidden", "nt:folder").addNode("secret", "nt:folder");
    hidden.addMixin("exo:hiddenable");
    home.addNode("linked", "nt:folder");
    onlyTheOwnerReads(home.addNode("locked", "nt:folder").addNode("private", "nt:folder"));
    home.addNode("mixed", "nt:folder");
    home.addNode("none", "nt:folder");
    home.addNode("one", "nt:folder").addNode("sub", "nt:folder");
    Node several = home.addNode("several", "nt:folder");
    several.addNode("first", "nt:folder");
    several.addNode("second", "nt:folder");
    several.addNode("third", "nt:folder");
    home.addNode(SPECIAL_NAME, "nt:folder").addNode("sub", "nt:folder");
    home.addNode("void " + SPECIAL_NAME, "nt:folder");
    systemSession.save();
    homeId = ((ExtendedNode) home).getIdentifier();

    shortcutTo(home.addNode("shortcut", "exo:symlink"), several);
    shortcutTo(home.getNode("linked").addNode("folder-shortcut", "exo:symlink"), several);
    systemSession.save();

    // saved one by one: the folders only the owner reads come first in the index
    Node mixed = home.getNode("mixed");
    for (int i = 0; i < 5; i++) {
      onlyTheOwnerReads(mixed.addNode("private-" + i, "nt:folder"));
      systemSession.save();
    }
    mixed.addNode("shared", "nt:folder");
    systemSession.save();

    storage = new JCRDocumentFileStorage(null,
                                         repositoryService,
                                         null,
                                         null,
                                         null,
                                         null,
                                         null,
                                         null,
                                         null,
                                         null,
                                         null,
                                         mock(TrashStorage.class));
  }

  @AfterAll
  static void removeTheFolders() throws Exception {
    if (systemSession != null) {
      if (systemSession.itemExists(HOME)) {
        systemSession.getItem(HOME).remove();
        systemSession.save();
      }
      systemSession.logout();
    }
  }

  @AfterEach
  void resetCurrentUser() {
    ConversationState.setCurrent(null);
  }

  @Test
  void aFolderHoldsASubFolderWhenTheUserCanReadOne() throws Exception {
    assertEquals(List.of("files: no sub-folder",
                         "hidden: no sub-folder",
                         "linked: sub-folders",
                         "locked: no sub-folder",
                         "mixed: sub-folders",
                         "none: no sub-folder",
                         "one: sub-folders",
                         "several: sub-folders",
                         "shortcut: sub-folders",
                         SPECIAL_NAME + ": sub-folders",
                         "void " + SPECIAL_NAME + ": no sub-folder"),
                 subFolderStates(SHAREE, false));
  }

  @Test
  void aSubFolderOnlyAnotherUserReadsCountsForThatUser() throws Exception {
    assertEquals("locked: sub-folders", subFolderStates(OWNER, false).get(3));
  }

  @Test
  void aHiddenSubFolderCountsWhenHiddenFoldersAreShown() throws Exception {
    assertEquals("hidden: no sub-folder", subFolderStates(OWNER, false).get(1));
    assertEquals("hidden: sub-folders", subFolderStates(OWNER, true).get(1));
  }

  @Test
  void theTreeListsTheFoldersInNameOrderWithAllTheirFields() throws Exception {
    Node home = (Node) systemSession.getItem(HOME);
    Node several = home.getNode("several");

    assertEquals(List.of(item(home.getNode("files"), "files", false),
                         item(home.getNode("hidden"), "hidden", false),
                         item(home.getNode("linked"), "linked", true),
                         item(home.getNode("locked"), "locked", false),
                         item(home.getNode("mixed"), "mixed", true),
                         item(home.getNode("none"), "none", false),
                         item(home.getNode("one"), "one", true),
                         item(several, "several", true),
                         item(several, "shortcut", true),
                         item(home.getNode(SPECIAL_NAME), SPECIAL_NAME, true),
                         item(home.getNode("void " + SPECIAL_NAME), "void " + SPECIAL_NAME, false)),
                 subFolders(SHAREE, false));
  }

  private static List<FullTreeItem> subFolders(Identity user, boolean showHidden) throws Exception {
    ConversationState.setCurrent(new ConversationState(user));
    List<FullTreeItem> tree = storage.getFullTreeData(1L, homeId, null, user, false, showHidden);
    assertEquals(1, tree.size());
    return tree.get(0).getChildren();
  }

  private static List<String> subFolderStates(Identity user, boolean showHidden) throws Exception {
    return subFolders(user, showHidden).stream()
                                       .map(folder -> folder.getName()
                                           + (folder.getChildren() == null ? ": no sub-folder" : ": sub-folders"))
                                       .toList();
  }

  private static FullTreeItem item(Node node, String name, boolean hasSubFolders) throws Exception {
    return new FullTreeItem(((ExtendedNode) node).getIdentifier(),
                            name,
                            node.getPath(),
                            hasSubFolders ? List.of() : null,
                            false,
                            "1");
  }

  private static void shortcutTo(Node shortcut, Node target) throws Exception {
    shortcut.setProperty("exo:workspace", systemSession.getWorkspace().getName());
    shortcut.setProperty("exo:uuid", ((ExtendedNode) target).getIdentifier());
  }

  private static void onlyTheOwnerReads(Node node) throws Exception {
    setPermissions(node, Map.of("owner", PermissionType.ALL));
  }

  private static void setPermissions(Node node, Map<String, String[]> permissions) throws Exception {
    node.addMixin("exo:privilegeable");
    ((ExtendedNode) node).setPermissions(permissions);
  }

  private static String nodeTypes(String definitions) {
    return "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" "
        + "xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">" + definitions + "</nodeTypes>";
  }

  private static String property(String name, boolean mandatory) {
    return "<propertyDefinition name=\"" + name + "\" requiredType=\"String\" autoCreated=\"false\" mandatory=\""
        + mandatory + "\" onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/>"
        + "</propertyDefinition>";
  }
}
