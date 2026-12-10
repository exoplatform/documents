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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.AccessControlException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import javax.jcr.AccessDeniedException;
import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import org.exoplatform.container.StandaloneContainer;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;

/**
 * {@link JCRDocumentFileStorage#createShortcut} against a real JCR repository,
 * whose engine applies the nodes' lists: the link is added and saved in the
 * user's session, then its list, a copy of its source's, is written through a
 * system session, and removed through a fresh system session when that write
 * fails. One user edit is one server operation: a mocked storage shows only
 * the order of the calls, not what the repository refuses or keeps.
 * <p>
 * Same harness as {@link PublicLinkFolderDownloadTest} (the kernel and the
 * JCR's own configurations, {@code jcr-acl/configuration.xml}). The repository
 * runs no ecms action: a node a user adds takes its parent's list and owner,
 * here the system's, and is not made {@code exo:owneable}. The destination of
 * every case is outside the user's personal folder, where ownership grants the
 * user nothing either.
 */
class JCRDocumentFileStorageShortcutRepositoryTest {

  /**
   * ecms's {@code exo:symlink} ({@code nodetypes-config-extended.xml}), but for
   * {@code exo:primaryType}, optional here so that the shortcuts
   * {@link PublicLinkFolderDownloadTest} adds without it stay valid whichever
   * test class registers the type first.
   */
  private static final String           SYMLINK_NODE_TYPE  = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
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
   * ecms's {@code mix:fileType}, and its {@code exo:sortable} reduced to the
   * two properties a shortcut is given ({@code wcm-nodetypes.xml} also
   * auto-creates {@code exo:index}, {@code exo:titlePublished} and
   * {@code publication:liveDate}).
   */
  private static final String           MIXIN_NODE_TYPES   = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"mix:fileType\" isMixin=\"true\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<propertyDefinitions>"
      + "<propertyDefinition name=\"exo:fileType\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "</propertyDefinitions></nodeType>"
      + "<nodeType name=\"exo:sortable\" isMixin=\"true\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<propertyDefinitions>"
      + "<propertyDefinition name=\"exo:title\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "<propertyDefinition name=\"exo:name\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "</propertyDefinitions></nodeType></nodeTypes>";

  private static final String           WORKSPACE          = "collaboration";

  private static final String           SOURCE_NAME        = "report.txt";

  /** The user who makes the shortcut, a member of neither space below. */
  private static final String           USER_ID            = "shortcut-maker";

  private static final Identity         USER               = new Identity(USER_ID,
                                                                          List.of(new MembershipEntry("/spaces/elsewhere",
                                                                                                      "member")));

  /**
   * The source's own list: the user reads it, the members of its space edit
   * it, and john reads it.
   */
  private static final Map<String, String[]> SOURCE_LIST   = Map.of(USER_ID,
                                                                    new String[] { PermissionType.READ },
                                                                    "*:/spaces/source-space",
                                                                    PermissionType.ALL,
                                                                    "john",
                                                                    new String[] { PermissionType.READ });

  private static RepositoryService      repositoryService;

  private static ManageableRepository   repository;

  private static IdentityRegistry       identityRegistry;

  private static JCRDocumentFileStorage storage;

  @BeforeAll
  static void setUpRepository() throws Exception {
    StandaloneContainer container = startContainer();
    repositoryService = container.getComponentInstanceOfType(RepositoryService.class);
    repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      ExtendedNodeTypeManager nodeTypeManager = (ExtendedNodeTypeManager) session.getWorkspace().getNodeTypeManager();
      nodeTypeManager.registerNodeTypes(new ByteArrayInputStream(SYMLINK_NODE_TYPE.getBytes(StandardCharsets.UTF_8)),
                                        ExtendedNodeTypeManager.REPLACE_IF_EXISTS,
                                        "text/xml");
      nodeTypeManager.registerNodeTypes(new ByteArrayInputStream(MIXIN_NODE_TYPES.getBytes(StandardCharsets.UTF_8)),
                                        ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                        "text/xml");
    } finally {
      session.logout();
    }
    identityRegistry = container.getComponentInstanceOfType(IdentityRegistry.class);
    identityRegistry.register(USER);
    storage = new JCRDocumentFileStorage(null,
                                         repositoryService,
                                         null,
                                         null,
                                         null,
                                         null,
                                         null,
                                         identityRegistry,
                                         null,
                                         null,
                                         null,
                                         org.mockito.Mockito.mock(TrashStorage.class)) {
      // no space keeps these documents inside: the shortcuts are decided here on their rights only
      @Override
      protected DocumentSpaceGuard getDocumentSpaceGuard() {
        return org.mockito.Mockito.mock(DocumentSpaceGuard.class);
      }
    };
  }

  @AfterAll
  static void unregisterUser() {
    if (identityRegistry != null) {
      identityRegistry.unregister(USER_ID);
    }
  }

  /**
   * The request is the user's: the storage's user session acts as the
   * thread's user, whatever identity it is given.
   */
  @BeforeEach
  void setUserOnTheThread() {
    ConversationState.setCurrent(new ConversationState(USER));
  }

  @AfterEach
  void resetThreadUser() {
    ConversationState.setCurrent(null);
  }

  /**
   * A user who may add and edit in a folder, but not delete, makes a shortcut
   * there: the link is under the folder, carries its source's list and is
   * {@code exo:privilegeable}. The user's own session could not have written
   * that list, which needs remove on the link, and the link takes its folder's
   * list. Mutants: the list written through the user's session (the call
   * fails); the {@code setPermissions} dropped (the link keeps its folder's
   * list).
   */
  @Test
  void aUserWhoMayNotDeleteMakesAShortcutCarryingItsSourcesList() throws Exception {
    Fixture fixture = fixture(Map.of(USER_ID,
                                     new String[] { PermissionType.READ, PermissionType.ADD_NODE, PermissionType.SET_PROPERTY },
                                     "*:/spaces/destination-space",
                                     PermissionType.ALL));
    assertFalse(userMay(fixture.destinationPath(), PermissionType.REMOVE),
                "the fixture: the user may not delete in the destination, so the user's session may not set a list there");
    assertNotEquals(entries(SOURCE_LIST), fixture.destinationEntries(), "the fixture: the two lists differ");

    assertDoesNotThrow(() -> storage.createShortcut(fixture.sourceId(), fixture.destinationPath(), USER_ID, null));

    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node destination = (Node) session.getItem(fixture.destinationPath());
      assertTrue(destination.hasNode(SOURCE_NAME), "the link is under the destination");
      Node link = destination.getNode(SOURCE_NAME);
      assertEquals("exo:symlink", link.getPrimaryNodeType().getName());
      assertEquals(fixture.sourceId(), link.getProperty("exo:uuid").getString(), "the link targets the source");
      assertTrue(link.isNodeType("exo:privilegeable"), "the link has a list of its own");
      assertEquals(entries(SOURCE_LIST), entries((ExtendedNode) link), "the link carries its source's list");
    } finally {
      session.logout();
    }
  }

  /**
   * A user who may only add in a folder, not edit, cannot make a shortcut
   * there: the repository refuses the link the user's session adds, and no
   * link is left under the folder. Mutant: the link added, filled and saved
   * through a system session once the user's session has checked the add
   * right (the call succeeds).
   */
  @Test
  void aUserWhoMayOnlyAddCannotMakeAShortcut() throws Exception {
    Fixture fixture = fixture(Map.of(USER_ID,
                                     new String[] { PermissionType.READ, PermissionType.ADD_NODE },
                                     "*:/spaces/destination-space",
                                     PermissionType.ALL));
    assertTrue(userMay(fixture.destinationPath(), PermissionType.ADD_NODE), "the fixture: the user may add in the destination");
    assertFalse(userMay(fixture.destinationPath(), PermissionType.SET_PROPERTY),
                "the fixture: the user may not edit in the destination");

    Exception thrown = assertThrows(Exception.class,
                                    () -> storage.createShortcut(fixture.sourceId(), fixture.destinationPath(), USER_ID, null));

    assertTrue(hasCause(thrown, AccessDeniedException.class), "the repository refused the user's link: " + thrown);
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node destination = (Node) session.getItem(fixture.destinationPath());
      assertFalse(destination.hasNode(SOURCE_NAME), "no link is left under the destination");
    } finally {
      session.logout();
    }
  }

  /**
   * A user who may only add in a folder, not edit, makes a shortcut there to a
   * source that is not {@code mix:referenceable} and that the user may edit:
   * the request fails and no link is under the folder, but the source is left
   * {@code mix:referenceable}. The user's session adds that mixin to the source
   * and saves it before it adds the link, whose save the repository refuses.
   * Mutant: the source's mixin added and saved after the link's save (the
   * source is left as it was).
   */
  @Test
  void aUserWhoMayOnlyAddWritesNoLinkButLeavesTheSourceReferenceable() throws Exception {
    Fixture fixture = fixture(Map.of(USER_ID,
                                     new String[] { PermissionType.READ, PermissionType.SET_PROPERTY },
                                     "*:/spaces/source-space",
                                     PermissionType.ALL),
                              false,
                              Map.of(USER_ID,
                                     new String[] { PermissionType.READ, PermissionType.ADD_NODE },
                                     "*:/spaces/destination-space",
                                     PermissionType.ALL));
    String sourcePath;
    Session fixtureSession = repository.getSystemSession(WORKSPACE);
    try {
      Node source = ((org.exoplatform.services.jcr.core.ExtendedSession) fixtureSession).getNodeByIdentifier(fixture.sourceId());
      assertFalse(source.isNodeType("mix:referenceable"), "the fixture: the source is not mix:referenceable");
      sourcePath = source.getPath();
    } finally {
      fixtureSession.logout();
    }
    assertTrue(userMay(sourcePath, PermissionType.SET_PROPERTY),
               "the fixture: the user may edit the source, so the user's session may save a mixin on it");
    assertTrue(userMay(fixture.destinationPath(), PermissionType.ADD_NODE), "the fixture: the user may add in the destination");
    assertFalse(userMay(fixture.destinationPath(), PermissionType.SET_PROPERTY),
                "the fixture: the user may not edit in the destination");

    Exception thrown = assertThrows(Exception.class,
                                    () -> storage.createShortcut(fixture.sourceId(), fixture.destinationPath(), USER_ID, null));

    assertTrue(hasCause(thrown, AccessDeniedException.class), "the repository refused the user's link: " + thrown);
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node destination = (Node) session.getItem(fixture.destinationPath());
      assertFalse(destination.hasNode(SOURCE_NAME), "no link is left under the destination");
      Node source = ((org.exoplatform.services.jcr.core.ExtendedSession) session).getNodeByIdentifier(fixture.sourceId());
      assertTrue(source.isNodeType("mix:referenceable"),
                 "the source carries mix:referenceable, saved before the link's refused save");
    } finally {
      session.logout();
    }
  }

  /**
   * The system write of the link's list fails on the repository after the
   * user's session has committed the link: the request fails, and the link is
   * gone, its removal committed; the source is unchanged. The link is checked
   * in, through another system session, between the user's save and the system
   * write: the repository then refuses the list itself, a node checked in
   * taking no new mixin, even from a system session. Mutant: the removal left
   * out of the failed write (the link stays).
   */
  @Test
  void aShortcutWhoseListCannotBeWrittenIsRemoved() throws Exception {
    Fixture fixture = fixture(Map.of(USER_ID,
                                     new String[] { PermissionType.READ, PermissionType.ADD_NODE, PermissionType.SET_PROPERTY },
                                     "*:/spaces/destination-space",
                                     PermissionType.ALL));
    AtomicBoolean checkedIn = new AtomicBoolean();

    Exception thrown;
    try (MockedStatic<SessionProvider> systemProviders = mockStatic(SessionProvider.class, CALLS_REAL_METHODS)) {
      systemProviders.when(SessionProvider::createSystemProvider).thenAnswer(invocation -> {
        if (!checkedIn.get()) {
          checkedIn.set(checkInTheLink(fixture));
        }
        return invocation.callRealMethod();
      });
      thrown = assertThrows(Exception.class,
                            () -> storage.createShortcut(fixture.sourceId(), fixture.destinationPath(), USER_ID, null));
    }

    assertTrue(checkedIn.get(), "the fixture: the link was committed, then checked in before the system write");
    assertTrue(hasCause(thrown, AccessControlException.class), "the repository refused the link's list: " + thrown);
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node destination = (Node) session.getItem(fixture.destinationPath());
      assertFalse(destination.hasNode(SOURCE_NAME), "the link is gone, its removal committed");
      Node source = ((org.exoplatform.services.jcr.core.ExtendedSession) session).getNodeByIdentifier(fixture.sourceId());
      assertEquals(SOURCE_NAME, source.getName(), "the source is still there");
      assertEquals(entries(SOURCE_LIST), entries((ExtendedNode) source), "the source's list is unchanged");
      assertFalse(source.isNodeType("mix:versionable"), "the source is unchanged");
    } finally {
      session.logout();
    }
  }

  /**
   * Checks in the link the user's session has just committed, through a system
   * session of its own: nothing when the link is not there yet.
   *
   * @return whether the link was checked in
   */
  private static boolean checkInTheLink(Fixture fixture) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node destination = (Node) session.getItem(fixture.destinationPath());
      if (!destination.hasNode(SOURCE_NAME)) {
        return false;
      }
      Node link = destination.getNode(SOURCE_NAME);
      link.addMixin("mix:versionable");
      session.save();
      link.checkin();
      return true;
    } finally {
      session.logout();
    }
  }

  /**
   * A folder of its own per case, holding the source, a
   * {@code mix:referenceable} file whose list is {@link #SOURCE_LIST}, and the
   * destination, a folder with the given list.
   */
  private static Fixture fixture(Map<String, String[]> destinationList) throws Exception {
    return fixture(SOURCE_LIST, true, destinationList);
  }

  /**
   * A folder of its own per case, holding the source, a file with the given
   * list, {@code mix:referenceable} or not, and the destination, a folder with
   * the given list.
   */
  private static Fixture fixture(Map<String, String[]> sourceList,
                                 boolean referenceable,
                                 Map<String, String[]> destinationList) throws Exception {
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      Node caseFolder = session.getRootNode().addNode("shortcuts-" + UUID.randomUUID(), "nt:folder");
      setPermissions(caseFolder, Map.of(USER_ID, new String[] { PermissionType.READ }));
      Node sourceFolder = caseFolder.addNode("Source", "nt:folder");
      Node source = sourceFolder.addNode(SOURCE_NAME, "nt:file");
      if (referenceable) {
        source.addMixin("mix:referenceable");
      }
      setPermissions(source, sourceList);
      Node resource = source.addNode("jcr:content", "nt:resource");
      resource.setProperty("jcr:mimeType", "text/plain");
      resource.setProperty("jcr:lastModified", Calendar.getInstance());
      resource.setProperty("jcr:data", new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8)));
      Node destination = caseFolder.addNode("Destination", "nt:folder");
      setPermissions(destination, destinationList);
      session.save();
      return new Fixture(((ExtendedNode) source).getIdentifier(), destination.getPath(), entries((ExtendedNode) destination));
    } finally {
      session.logout();
    }
  }

  /** Whether the user's own session may do the given action at the path. */
  private static boolean userMay(String path, String permission) throws Exception {
    Session session = JCRDocumentsUtil.openUserSession(repositoryService, USER);
    try {
      session.checkPermission(path, permission);
      return true;
    } catch (AccessControlException e) {
      return false;
    } finally {
      session.logout();
    }
  }

  private static boolean hasCause(Throwable thrown, Class<? extends Throwable> type) {
    for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
      if (type.isInstance(cause)) {
        return true;
      }
    }
    return false;
  }

  /** A node's own list, as "identity permission" entries. */
  private static Set<String> entries(ExtendedNode node) throws Exception {
    return node.getACL()
               .getPermissionEntries()
               .stream()
               .map(entry -> entry.getIdentity() + " " + entry.getPermission())
               .collect(Collectors.toSet());
  }

  private static Set<String> entries(Map<String, String[]> list) {
    return list.entrySet()
               .stream()
               .flatMap(entry -> java.util.Arrays.stream(entry.getValue()).map(permission -> entry.getKey() + " " + permission))
               .collect(Collectors.toSet());
  }

  private static void setPermissions(Node node, Map<String, String[]> permissions) throws Exception {
    node.addMixin("exo:privilegeable");
    ((ExtendedNode) node).setPermissions(permissions);
  }

  /** The container of {@link PublicLinkFolderDownloadTest}, started once per JVM. */
  private static StandaloneContainer startContainer() throws Exception {
    StandaloneContainer.addConfigurationURL(JCRDocumentFileStorageShortcutRepositoryTest.class.getResource("/jcr-acl/configuration.xml")
                                                                                              .toString());
    if (System.getProperty("java.security.auth.login.config") == null) {
      File login = File.createTempFile("login", ".conf");
      login.deleteOnExit();
      Files.writeString(login.toPath(), "exo-domain { org.exoplatform.services.security.jaas.DefaultLoginModule required; };");
      System.setProperty("java.security.auth.login.config", login.getAbsolutePath());
    }
    // Only the kernel's and the JCR's own configurations: the test classpath
    // carries other modules' ones, which need services this test does not start
    ClassLoader parent = Thread.currentThread().getContextClassLoader();
    ClassLoader filtering = new ClassLoader(parent) {
      @Override
      public Enumeration<URL> getResources(String name) throws IOException {
        if ("conf/configuration.xml".equals(name) || "conf/portal/configuration.xml".equals(name)) {
          List<URL> kept = new ArrayList<>();
          for (URL url : Collections.list(super.getResources(name))) {
            if (url.toString().contains("exo.kernel.component.common") || url.toString().contains("exo.jcr.component.core")) {
              kept.add(url);
            }
          }
          return Collections.enumeration(kept);
        }
        return super.getResources(name);
      }
    };
    Thread.currentThread().setContextClassLoader(filtering);
    try {
      return StandaloneContainer.getInstance();
    } finally {
      Thread.currentThread().setContextClassLoader(parent);
    }
  }

  private record Fixture(String sourceId, String destinationPath, Set<String> destinationEntries) {
  }
}
