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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessControlEntry;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.core.nodetype.NodeTypeDataManager;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.manager.IdentityManager;

/**
 * Sharing a document with a space, run on a real repository that applies the
 * access lists, the document's and the shortcut's: the save of a document's
 * access, which runs one share per recipient, completes whoever saves it, and
 * a shortcut of another file is not touched, by a share or by an unshare.
 */
class ShareDocumentToSpaceRepositoryTest {

  private static final String           SPACE_GROUP = "/spaces/sharing";

  private static final String           MEMBERS     = "*:" + SPACE_GROUP;

  private static final String           NAME        = "report.docx";

  /** Shares the document first. */
  private static final Identity         SHARER      = new Identity("sharer", List.of(new MembershipEntry(SPACE_GROUP, "member")));

  /** Saves the document's access later: holds every right on the document, none on the shortcut. */
  private static final Identity         SAVER       = new Identity("saver", List.of(new MembershipEntry(SPACE_GROUP, "member")));

  private static final String[]         READ        = new String[] { PermissionType.READ };

  private static final String           NODE_TYPES  = """
      <nodeTypes xmlns:nt="http://www.jcp.org/jcr/nt/1.0" xmlns:mix="http://www.jcp.org/jcr/mix/1.0"
                 xmlns:jcr="http://www.jcp.org/jcr/1.0">
        <nodeType name="exo:symlink" isMixin="false" hasOrderableChildNodes="false" primaryItemName="exo:primaryType">
          <supertypes><supertype>nt:hierarchyNode</supertype></supertypes>
          <propertyDefinitions>
            <propertyDefinition name="exo:workspace" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
            <propertyDefinition name="exo:uuid" requiredType="String" autoCreated="false" mandatory="true"
                                onParentVersion="COPY" protected="false" multiple="false"/>
            <propertyDefinition name="exo:primaryType" requiredType="Name" autoCreated="false" mandatory="true"
                                onParentVersion="COPY" protected="false" multiple="false"/>
          </propertyDefinitions>
        </nodeType>
        <nodeType name="exo:sortable" isMixin="true" hasOrderableChildNodes="false" primaryItemName="">
          <propertyDefinitions>
            <propertyDefinition name="exo:name" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
            <propertyDefinition name="exo:title" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
          </propertyDefinitions>
        </nodeType>
        <nodeType name="mix:fileType" isMixin="true" hasOrderableChildNodes="false" primaryItemName="">
          <propertyDefinitions>
            <propertyDefinition name="exo:fileType" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
          </propertyDefinitions>
        </nodeType>
      </nodeTypes>
      """;

  private static Session                systemSession;

  private static JCRDocumentFileStorage storage;

  private static IdentityManager        identityManager;

  private static final List<Node>       created     = new ArrayList<>();

  private static int                    sequence;

  private MockedStatic<JCRDocumentsUtil> jcrDocumentsUtil;

  @BeforeAll
  static void setUpRepository() throws Exception {
    RepositoryService repositoryService = JcrAclTestContainer.start().getComponentInstanceOfType(RepositoryService.class);
    ManageableRepository repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    repository.getNodeTypeManager()
              .registerNodeTypes(new ByteArrayInputStream(NODE_TYPES.getBytes(StandardCharsets.UTF_8)),
                                 ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                 NodeTypeDataManager.TEXT_XML);
    systemSession = repository.getSystemSession("collaboration");
    identityManager = mock(IdentityManager.class);
    storage = new JCRDocumentFileStorage(null,
                                         repositoryService,
                                         null,
                                         identityManager,
                                         null,
                                         mock(ListenerService.class),
                                         null,
                                         null,
                                         null,
                                         null,
                                         null,
                                         null);
  }

  @AfterAll
  static void removeFolders() throws Exception {
    if (systemSession != null) {
      for (Node node : created) {
        node.remove();
      }
      systemSession.save();
      systemSession.logout();
    }
  }

  @BeforeEach
  void mockTheRootOfTheSpaces() {
    // Only the root of a space is looked up through the social services, which the repository does not hold
    jcrDocumentsUtil = mockStatic(JCRDocumentsUtil.class, invocation -> {
      if ("getIdentityRootNode".equals(invocation.getMethod().getName()) && invocation.getArguments().length == 4) {
        org.exoplatform.social.core.identity.model.Identity space = invocation.getArgument(2);
        return ((Session) invocation.getArgument(3)).getItem("/" + space.getRemoteId());
      }
      return invocation.callRealMethod();
    });
  }

  @AfterEach
  void resetIdentity() {
    jcrDocumentsUtil.close();
    ConversationState.setCurrent(null);
  }

  /**
   * The document's access was widened after the shortcut was written: the
   * saver holds every right on the document and only the space's read right on
   * the shortcut. The save of the document's access completes and the shortcut
   * holds the document's rights per identity. Mutant: the shortcut written in
   * the saver's own session.
   *
   * @throws Exception never
   */
  @Test
  void aSaverWithOnlyReadOnTheShortcutAlignsItAndTheSaveCompletes() throws Exception {
    org.exoplatform.social.core.identity.model.Identity space = space("alignSpace", "21");
    Node document = document("alignDocs", Map.of("sharer", PermissionType.ALL, MEMBERS, READ));
    shareAs(SHARER, document, space);
    Node shortcut = shortcutOf(space);
    assertEquals(Set.of("sharer", MEMBERS), identitiesOf(shortcut));
    ((ExtendedNode) document).setPermissions(Map.of("sharer", PermissionType.ALL, "saver", PermissionType.ALL, MEMBERS, READ));
    systemSession.save();

    assertDoesNotThrow(() -> shareAs(SAVER, document, space));

    systemSession.refresh(false);
    assertEquals(rightsOf(document), rightsOf(shortcutOf(space)));
    assertEquals(Set.of("sharer", "saver", MEMBERS), identitiesOf(shortcutOf(space)));
  }

  /**
   * A shortcut of another file already holds the name of the shared one: it
   * is left as it is, its target and its rights included, and the share of the
   * same file with the next recipient of the save still runs.
   * Mutants: the shortcut of the other file aligned with this file's rights;
   * the refusal thrown out of the share.
   *
   * @throws Exception never
   */
  @Test
  void aShortcutOfAnotherFileOfTheSameNameIsLeftAsItIsAndTheOtherSharesRun() throws Exception {
    org.exoplatform.social.core.identity.model.Identity space = space("sameNameSpace", "31");
    org.exoplatform.social.core.identity.model.Identity otherSpace = space("sameNameOtherSpace", "32");
    Node first = document("sameNameFirst", Map.of("sharer", PermissionType.ALL, MEMBERS, READ));
    Node second = document("sameNameSecond", Map.of("saver", PermissionType.ALL, "mary", PermissionType.ALL, MEMBERS, READ));
    shareAs(SHARER, first, space);
    Set<String> rightsBefore = rightsOf(shortcutOf(space));

    assertDoesNotThrow(() -> {
      shareAs(SAVER, second, space);
      shareAs(SAVER, second, otherSpace);
    });

    systemSession.refresh(false);
    Node kept = shortcutOf(space);
    assertEquals(((ExtendedNode) first).getIdentifier(), kept.getProperty("exo:uuid").getString());
    assertEquals(rightsBefore, rightsOf(kept));
    Node shortcutInOtherSpace = shortcutOf(otherSpace);
    assertEquals(((ExtendedNode) second).getIdentifier(), shortcutInOtherSpace.getProperty("exo:uuid").getString());
    assertEquals(rightsOf(second), rightsOf(shortcutInOtherSpace));
  }

  /**
   * Another file of the same name is unshared from the space that holds the
   * first file's shortcut: the shortcut stays, with its target and its rights.
   * Mutants: the shortcut removed whatever it points to; the check inverted.
   *
   * @throws Exception never
   */
  @Test
  void anUnshareOfAnotherFileOfTheSameNameLeavesTheShortcutOfTheFirstFile() throws Exception {
    org.exoplatform.social.core.identity.model.Identity space = space("unshareSpace", "51");
    Node first = document("unshareFirst", Map.of("sharer", PermissionType.ALL, MEMBERS, READ));
    Node second = document("unshareSecond", Map.of("saver", PermissionType.ALL, "mary", PermissionType.ALL, MEMBERS, READ));
    shareAs(SHARER, first, space);
    shareAs(SAVER, second, space);
    Set<String> rightsBefore = rightsOf(shortcutOf(space));

    assertDoesNotThrow(() -> storage.unShareDocument(idOf(second), 51L));

    systemSession.refresh(false);
    Node kept = shortcutOf(space);
    assertEquals(idOf(first), kept.getProperty("exo:uuid").getString());
    assertEquals(rightsBefore, rightsOf(kept));
  }

  /**
   * The same for a user who holds the same rights on both files: the other
   * file's share then leaves the user's shortcut on the first file, and its
   * unshare leaves it there.
   * Mutants: the shortcut removed whatever it points to; the check inverted.
   *
   * @throws Exception never
   */
  @Test
  void anUnshareOfAnotherFileOfTheSameNameLeavesTheShortcutOfTheFirstFileInAUsersSharedFolder() throws Exception {
    org.exoplatform.social.core.identity.model.Identity user = user("unshareUser", "61");
    Node first = document("userUnshareFirst", Map.of("sharer", PermissionType.ALL, "unshareUser", READ));
    Node second = document("userUnshareSecond", Map.of("saver", PermissionType.ALL, "unshareUser", READ));
    shareAs(SHARER, first, user);
    shareAs(SAVER, second, user);
    assertEquals(idOf(first), shortcutOf(user).getProperty("exo:uuid").getString());

    assertDoesNotThrow(() -> storage.unShareDocument(idOf(second), 61L));

    systemSession.refresh(false);
    assertEquals(idOf(first), shortcutOf(user).getProperty("exo:uuid").getString());
  }

  /**
   * A file is unshared from the space: its shortcut is removed.
   * Mutant: the check inverted.
   *
   * @throws Exception never
   */
  @Test
  void anUnshareOfTheSharedFileRemovesItsShortcut() throws Exception {
    org.exoplatform.social.core.identity.model.Identity space = space("removeSpace", "71");
    Node document = document("removeDocs", Map.of("sharer", PermissionType.ALL, MEMBERS, READ));
    shareAs(SHARER, document, space);

    storage.unShareDocument(idOf(document), 71L);

    systemSession.refresh(false);
    assertFalse(systemSession.getRootNode().hasNode("removeSpace/Shared/" + NAME));
  }

  private void shareAs(Identity user, Node document, org.exoplatform.social.core.identity.model.Identity space) throws Exception {
    ConversationState.setCurrent(new ConversationState(user));
    storage.shareDocument(((ExtendedNode) document).getIdentifier(), Long.parseLong(space.getId()), user, false);
  }

  /**
   * A space whose root holds the {@code Shared} folder every member may add to.
   */
  private org.exoplatform.social.core.identity.model.Identity space(String name, String id) throws Exception {
    Node root = systemSession.getRootNode().addNode(name, "nt:folder");
    Node shared = root.addNode("Shared", "nt:folder");
    shared.addMixin("exo:privilegeable");
    ((ExtendedNode) shared).setPermissions(Map.of(MEMBERS, PermissionType.ALL));
    systemSession.save();
    created.add(root);
    org.exoplatform.social.core.identity.model.Identity space = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(space.getId()).thenReturn(id);
    when(space.getProviderId()).thenReturn("space");
    when(space.getRemoteId()).thenReturn(name);
    when(space.isSpace()).thenReturn(true);
    when(identityManager.getIdentity(id)).thenReturn(space);
    return space;
  }

  /**
   * A user whose {@code Documents/Shared} folder exists.
   */
  private org.exoplatform.social.core.identity.model.Identity user(String name, String id) throws Exception {
    Node root = systemSession.getRootNode().addNode(name, "nt:folder");
    root.addNode("Documents", "nt:folder").addNode("Shared", "nt:folder");
    systemSession.save();
    created.add(root);
    org.exoplatform.social.core.identity.model.Identity user = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(user.getId()).thenReturn(id);
    when(user.getProviderId()).thenReturn("organization");
    when(user.getRemoteId()).thenReturn(name);
    when(identityManager.getIdentity(id)).thenReturn(user);
    return user;
  }

  private String idOf(Node node) throws Exception {
    return ((ExtendedNode) node).getIdentifier();
  }

  /**
   * A document, named like every other one, whose list is the one given.
   */
  private Node document(String folderName, Map<String, String[]> list) throws Exception {
    Node folder = systemSession.getRootNode().addNode(folderName, "nt:folder");
    Node document = folder.addNode(NAME, "nt:folder");
    document.addMixin("exo:privilegeable");
    ((ExtendedNode) document).setPermissions(list);
    systemSession.save();
    created.add(folder);
    return document;
  }

  private Node shortcutOf(org.exoplatform.social.core.identity.model.Identity recipient) throws Exception {
    String sharedFolder = "space".equals(recipient.getProviderId()) ? "/Shared/" : "/Documents/Shared/";
    return systemSession.getRootNode().getNode(recipient.getRemoteId() + sharedFolder + NAME);
  }

  private Set<String> identitiesOf(Node node) throws Exception {
    return ((ExtendedNode) node).getACL().getPermissionEntries().stream().map(AccessControlEntry::getIdentity).collect(Collectors.toCollection(TreeSet::new));
  }

  private Set<String> rightsOf(Node node) throws Exception {
    return ((ExtendedNode) node).getACL()
                                .getPermissionEntries()
                                .stream()
                                .map(entry -> entry.getIdentity() + " " + entry.getPermission())
                                .collect(Collectors.toCollection(TreeSet::new));
  }
}
