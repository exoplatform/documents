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
package org.exoplatform.documents.storage.jcr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.social.core.identity.model.Identity;

/**
 * The list a share to a space writes on the shortcut is read back from a real
 * repository as the rights the document holds per identity, so a shortcut
 * that holds them is recognised as such and one that holds more, or less, is
 * not. The share writes the list built by
 * {@link JCRDocumentFileStorage#permissionsByIdentity(java.util.List)}.
 */
class ShareDocumentShortcutAccessListRepositoryTest {

  private static final String           SPACE_MEMBERS = "*:/spaces/legal";

  private static final String[]         READ          = new String[] { PermissionType.READ };

  private static Session                systemSession;

  private static Node                   folder;

  private static JCRDocumentFileStorage storage;

  private static Identity               space;

  @BeforeAll
  static void setUpRepository() throws Exception {
    RepositoryService repositoryService = JcrAclTestContainer.start().getComponentInstanceOfType(RepositoryService.class);
    ManageableRepository repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    systemSession = repository.getSystemSession("collaboration");
    folder = systemSession.getRootNode().addNode("shortcutAclSpace", "nt:folder");
    systemSession.save();
    storage = new JCRDocumentFileStorage(null, repositoryService, null, null, null, null, null, null, null, null, null, null);
    space = mock(Identity.class);
    when(space.getProviderId()).thenReturn("space");
    when(space.getRemoteId()).thenReturn("legal");
  }

  @AfterAll
  static void removeFolder() throws Exception {
    if (systemSession != null) {
      folder.remove();
      systemSession.save();
      systemSession.logout();
    }
  }

  @Test
  void theListTheShareWritesIsReadBackAsTheRightsTheDocumentHoldsPerIdentity() throws Exception {
    Node document = nodeWithList("written-doc",
                                 Map.of("john", PermissionType.ALL, SPACE_MEMBERS, READ, "any", READ));
    Node shortcut = nodeWithList("written-link", sharedList(document));

    assertTrue(storage.isDocumentSharedWithSamePermissions(document, shortcut, space), "the shortcut holds the document's rights");
    assertEquals(3, ((ExtendedNode) shortcut).getACL().getPermissionEntries().stream().map(entry -> entry.getIdentity()).distinct().count());
  }

  @Test
  void aShortcutHoldingMoreRightsThanTheDocumentIsNotTheSameShare() throws Exception {
    Node document = nodeWithList("more-doc", Map.of("john", PermissionType.ALL, SPACE_MEMBERS, READ, "any", READ));
    // the list a share wrote before it was split by identity: « any » listed after the owner holds the owner's rights
    Map<String, String[]> accumulated = new HashMap<>();
    accumulated.put("john", PermissionType.ALL);
    accumulated.put(SPACE_MEMBERS, new String[] { "read", "add_node", "set_property", "remove", "read" });
    accumulated.put("any", new String[] { "read", "add_node", "set_property", "remove", "read", "read" });
    Node shortcut = nodeWithList("more-link", accumulated);

    assertFalse(storage.isDocumentSharedWithSamePermissions(document, shortcut, space), "the shortcut holds more than the document");
  }

  @Test
  void aShortcutHoldingAnIdentityTheDocumentNoLongerHoldsIsNotTheSameShare() throws Exception {
    Node document = nodeWithList("removed-doc", Map.of("john", PermissionType.ALL, "mary", PermissionType.ALL, SPACE_MEMBERS, READ));
    Node shortcut = nodeWithList("removed-link", sharedList(document));
    ((ExtendedNode) document).setPermissions(Map.of("john", PermissionType.ALL, SPACE_MEMBERS, READ));
    systemSession.save();

    assertFalse(storage.isDocumentSharedWithSamePermissions(document, shortcut, space), "the shortcut still holds the removed identity");
  }

  @Test
  void aShortcutHoldingMoreRightsForAnIdentityThanTheDocumentIsNotTheSameShare() throws Exception {
    Node document = nodeWithList("lowered-doc", Map.of("john", PermissionType.ALL, "mary", PermissionType.ALL, SPACE_MEMBERS, READ));
    Node shortcut = nodeWithList("lowered-link", sharedList(document));
    ((ExtendedNode) document).setPermissions(Map.of("john", PermissionType.ALL, "mary", READ, SPACE_MEMBERS, READ));
    systemSession.save();

    assertFalse(storage.isDocumentSharedWithSamePermissions(document, shortcut, space), "the shortcut still holds the lowered rights");
    ((ExtendedNode) shortcut).setPermissions(sharedList(document));
    systemSession.save();
    assertTrue(storage.isDocumentSharedWithSamePermissions(document, shortcut, space), "written again, the shortcut holds the document's rights");
  }

  private Map<String, String[]> sharedList(Node document) throws Exception {
    return JCRDocumentFileStorage.permissionsByIdentity(((ExtendedNode) document).getACL().getPermissionEntries());
  }

  private Node nodeWithList(String name, Map<String, String[]> list) throws Exception {
    Node node = folder.addNode(name, "nt:folder");
    node.addMixin("exo:privilegeable");
    ((ExtendedNode) node).setPermissions(list);
    systemSession.save();
    return node;
  }
}
