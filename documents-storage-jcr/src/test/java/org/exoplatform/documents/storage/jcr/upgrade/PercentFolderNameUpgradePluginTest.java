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
package org.exoplatform.documents.storage.jcr.upgrade;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Session;
import javax.jcr.query.Query;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.commons.upgrade.UpgradePluginException;
import org.exoplatform.commons.upgrade.UpgradeProductPlugin;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.storage.jcr.JcrAclTestContainer;
import org.exoplatform.documents.storage.jcr.model.PercentFolderNameReport;
import org.exoplatform.documents.storage.jcr.webdav.entity.WebDavPathMappingEntity;
import org.exoplatform.documents.storage.jcr.webdav.storage.WebDavPathMappingStorage;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.core.ManageableRepository;

/**
 * The upgrade that stores the folders named {@code %} under the node name the
 * Documents app gives them, run on a real repository with its search index.
 * The search the plugin runs is the repository's own: the node name, the trees
 * it is looked for in and the nodes that are not folders are checked by what
 * the engine answers. The WebDAV path mappings are an in-memory stand-in for
 * the Elasticsearch index ({@link InMemoryWebDavMappings}).
 */
class PercentFolderNameUpgradePluginTest {

  private static final AtomicInteger     COUNTER       = new AtomicInteger();

  private static RepositoryService       repositoryService;

  private static ManageableRepository    repository;

  private Session                        session;

  private Node                           users;

  private Node                           spaces;

  private final List<String>             createdRoots  = new ArrayList<>();

  private String                         tag;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repositoryService = JcrAclTestContainer.start().getComponentInstanceOfType(RepositoryService.class);
    repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    Session setup = repository.getSystemSession(workspace());
    try (InputStream nodeTypes = PercentFolderNameUpgradePluginTest.class.getResourceAsStream("/jcr-acl/sortable-nodetypes.xml")) {
      ((ExtendedNodeTypeManager) setup.getWorkspace().getNodeTypeManager()).registerNodeTypes(nodeTypes,
                                                                                              ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                                                                              "text/xml");
    }
    Node root = setup.getRootNode();
    Node usersRoot = root.hasNode("Users") ? root.getNode("Users") : root.addNode("Users", "nt:unstructured");
    Node groupsRoot = root.hasNode("Groups") ? root.getNode("Groups") : root.addNode("Groups", "nt:unstructured");
    if (!groupsRoot.hasNode("spaces")) {
      groupsRoot.addNode("spaces", "nt:unstructured");
    }
    assertTrue(usersRoot.isNodeType("nt:unstructured"));
    setup.save();
    setup.logout();
  }

  @BeforeEach
  void setUp() throws Exception {
    session = repository.getSystemSession(workspace());
    users = session.getRootNode().getNode("Users");
    spaces = session.getRootNode().getNode("Groups").getNode("spaces");
    tag = "pct" + COUNTER.incrementAndGet();
    createdRoots.clear();
  }

  @AfterEach
  void removeTheTree() throws Exception {
    session.refresh(false);
    for (String path : createdRoots) {
      if (session.itemExists(path)) {
        session.getItem(path).remove();
      }
    }
    session.save();
    session.logout();
  }

  @Test
  void aFolderNamedPercentIsStoredUnderTheNameTheAppGivesItWithItsContentAndIdentity() throws Exception {
    Node drive = drive(users);
    Node percent = folder(drive, "%");
    percent.addMixin("mix:referenceable");
    Node reports = folder(percent, "reports");
    file(reports, "q1.docx");
    session.save();
    String identifier = percent.getUUID();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(1, report.getRenamed());
    assertEquals(0, report.getMappingsUpdated());
    assertEquals(0, report.getMappingUpdatesFailed());
    assertFalse(session.itemExists(drive.getPath() + "/%"));
    assertTrue(session.itemExists(drive.getPath() + "/%25"));
    assertEquals(identifier, ((Node) session.getItem(drive.getPath() + "/%25")).getUUID());
    assertTrue(session.itemExists(drive.getPath() + "/%25/reports/q1.docx"));
  }

  @Test
  void theFoldersOfEveryTreeTheWebDavMappingsCoverAreRenamed() throws Exception {
    Node userDrive = drive(users);
    Node spaceDrive = drive(spaces);
    folder(userDrive, "%");
    unstructuredFolder(spaceDrive, "%");
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(2, report.getRenamed());
    assertTrue(session.itemExists(userDrive.getPath() + "/%25"));
    assertTrue(session.itemExists(spaceDrive.getPath() + "/%25"));
    assertFalse(session.itemExists(userDrive.getPath() + "/%"));
    assertFalse(session.itemExists(spaceDrive.getPath() + "/%"));
  }

  @Test
  void aFolderNamedPercentInsideAFolderNamedPercentIsRenamedToo() throws Exception {
    Node drive = drive(users);
    Node outer = folder(drive, "%");
    Node inner = folder(outer, "%");
    folder(inner, "deep");
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(2, report.getRenamed());
    assertTrue(session.itemExists(drive.getPath() + "/%25/%25/deep"));
    assertEquals(0, countPercentNamed());
  }

  @Test
  void everyOtherNodeIsLeftAsItIs() throws Exception {
    Node drive = drive(users);
    Node outside = session.getRootNode().addNode(tag + "Other", "nt:unstructured");
    createdRoots.add(outside.getPath());
    folder(drive, "%25");
    folder(drive, "100%");
    folder(drive, "%x");
    folder(drive, "x%");
    file(drive, "%file");
    Node fileDrive = drive(users);
    file(fileDrive, "%");
    folder(outside, "%");
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(0, report.getRenamed());
    assertEquals(0, report.getKeptUnderTheirName());
    assertEquals(0, report.getFailed());
    for (String name : List.of("%25", "100%", "%x", "x%", "%file")) {
      assertTrue(session.itemExists(drive.getPath() + "/" + name), name);
    }
    assertTrue(((Node) session.getItem(fileDrive.getPath() + "/%")).isNodeType("nt:file"));
    assertFalse(session.itemExists(fileDrive.getPath() + "/%25"));
    assertTrue(session.itemExists(outside.getPath() + "/%"));
  }

  @Test
  void aFolderWhoseParentAlreadyHoldsThePercentEscapedNameIsKeptAndTheOthersAreRenamed() throws Exception {
    Node crowded = drive(users);
    folder(crowded, "%");
    folder(crowded, "%25");
    Node free = drive(users);
    folder(free, "%");
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(1, report.getRenamed());
    assertEquals(1, report.getKeptUnderTheirName());
    assertEquals(0, report.getFailed());
    assertDoesNotThrow(() -> plugin().processUpgrade("1", "2"));
    assertTrue(session.itemExists(crowded.getPath() + "/%"));
    assertTrue(session.itemExists(crowded.getPath() + "/%25"));
    assertTrue(session.itemExists(free.getPath() + "/%25"));
    assertFalse(session.itemExists(free.getPath() + "/%"));
  }

  @Test
  void aSecondRunFindsNothingToRename() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    session.save();
    PercentFolderNameUpgradePlugin plugin = plugin();
    plugin.upgrade();

    PercentFolderNameReport second = plugin.upgrade();

    assertEquals(0, second.getRenamed());
    assertEquals(0, second.getFailed());
    assertTrue(session.itemExists(drive.getPath() + "/%25"));
  }

  @Test
  void moreFoldersThanOneChunkAreAllRenamed() throws Exception {
    Node root = drive(users);
    int count = PercentFolderNameUpgradePlugin.CHUNK_SIZE + 5;
    for (int i = 0; i < count; i++) {
      folder(folder(root, "p" + i), "%");
    }
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(count, report.getRenamed());
    assertEquals(0, countPercentNamed());
  }

  @Test
  void aFolderWhoseRenameFailsStaysAsItIsTheOthersAreRenamedAndTheRunFails() throws Exception {
    Node refusingDrive = drive(users);
    Node refusing = folder(refusingDrive, "%");
    refusing.addMixin("exo:percentOnlyName");
    refusing.setProperty("exo:name", "%");
    Node freeDrive = drive(users);
    folder(freeDrive, "%");
    session.save();
    PercentFolderNameUpgradePlugin plugin = plugin();

    UpgradePluginException failure = assertThrows(UpgradePluginException.class, () -> plugin.processUpgrade("1", "2"));

    assertTrue(failure.getMessage().contains("re-attempted next startup"), failure.getMessage());
    assertTrue(session.itemExists(freeDrive.getPath() + "/%25"));
    assertFalse(session.itemExists(freeDrive.getPath() + "/%"));
    assertTrue(session.itemExists(refusingDrive.getPath() + "/%"));
    assertFalse(session.itemExists(refusingDrive.getPath() + "/%25"));
    assertEquals("%", ((Node) session.getItem(refusingDrive.getPath() + "/%")).getProperty("exo:name").getString());
  }

  @Test
  void theNodeNameTheSortOrderReadsFollowsTheRename() throws Exception {
    Node drive = drive(users);
    Node percent = folder(drive, "%");
    percent.addMixin("exo:sortable");
    percent.setProperty("exo:name", "%");
    session.save();

    plugin().upgrade();

    Node renamed = (Node) session.getItem(drive.getPath() + "/%25");
    assertEquals("%25", renamed.getProperty("exo:name").getString());
  }

  @Test
  void theWebDavMappingsOfTheRenamedFolderAndOfWhatIsMappedBelowItFollowIt() throws Exception {
    Node drive = drive(users);
    Node percent = folder(drive, "%");
    folder(percent, "reports");
    session.save();
    InMemoryWebDavMappings mappings = new InMemoryWebDavMappings();
    String parent = drive.getPath();
    mappings.add(parent, "%", parent + "/%", "%");
    mappings.add(parent + "/%", "Reports", parent + "/%/reports", "reports");
    WebDavPathMappingEntity other = mappings.add(parent, "%abc", parent + "/%abc", "%abc");

    PercentFolderNameReport report = plugin(mappings).upgrade();

    assertEquals(1, report.getRenamed());
    assertEquals(2, report.getMappingsUpdated());
    assertEquals(0, report.getMappingUpdatesFailed());
    WebDavPathMappingEntity folderMapping = mappings.byJcrPath(parent + "/%25").orElseThrow();
    assertEquals("%25", folderMapping.getTechnicalName());
    assertEquals("%", folderMapping.getVisibleName());
    assertTrue(mappings.byJcrPath(parent + "/%25/reports").isPresent());
    assertTrue(mappings.byJcrPath(parent + "/%").isEmpty());
    assertTrue(mappings.byJcrPath(parent + "/%/reports").isEmpty());
    assertEquals(parent + "/%abc", mappings.byId(other.getId()).orElseThrow().getJcrPath());
    assertEquals(3, mappings.size());
  }

  @Test
  void aMappingUpdateThatFailsIsLoggedAndTheFoldersAreRenamedAllTheSame() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    Node other = drive(users);
    folder(other, "%");
    session.save();
    InMemoryWebDavMappings mappings = new InMemoryWebDavMappings();
    mappings.add(drive.getPath(), "%", drive.getPath() + "/%", "%");
    mappings.add(other.getPath(), "%", other.getPath() + "/%", "%");
    mappings.failSaves();

    PercentFolderNameReport report = plugin(mappings).upgrade();

    assertEquals(2, report.getRenamed());
    assertEquals(2, report.getMappingUpdatesFailed());
    assertEquals(0, report.getFailed());
    assertTrue(session.itemExists(drive.getPath() + "/%25"));
    assertTrue(session.itemExists(other.getPath() + "/%25"));
  }

  @Test
  void aStorageThatCannotBeReachedIsAMappingFailureAndNotAFailedRename() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    session.save();
    PercentFolderNameUpgradePlugin plugin = new PercentFolderNameUpgradePlugin(initParams(), repositoryService) {
      @Override
      WebDavPathMappingStorage getWebDavPathMappingStorage() {
        throw new IllegalStateException("The storage is not started");
      }
    };

    PercentFolderNameReport report = plugin.upgrade();

    assertEquals(1, report.getRenamed());
    assertEquals(1, report.getMappingUpdatesFailed());
    assertEquals(0, report.getFailed());
    assertTrue(session.itemExists(drive.getPath() + "/%25"));
  }

  private static String workspace() {
    return repository.getConfiguration().getDefaultWorkspaceName();
  }

  /**
   * A plugin that finds no WebDAV path mappings storage
   */
  private PercentFolderNameUpgradePlugin plugin() {
    return newPlugin(null);
  }

  private PercentFolderNameUpgradePlugin plugin(InMemoryWebDavMappings mappings) {
    return newPlugin(mappings.storage());
  }

  private PercentFolderNameUpgradePlugin newPlugin(WebDavPathMappingStorage storage) {
    return new PercentFolderNameUpgradePlugin(initParams(), repositoryService) {
      @Override
      WebDavPathMappingStorage getWebDavPathMappingStorage() {
        return storage;
      }
    };
  }

  private InitParams initParams() {
    InitParams initParams = new InitParams();
    ValueParam group = new ValueParam();
    group.setName(UpgradeProductPlugin.PRODUCT_GROUP_ID);
    group.setValue("org.exoplatform.social");
    initParams.addParam(group);
    return initParams;
  }

  private Node drive(Node tree) throws Exception {
    Node home = tree.addNode(tag + "u" + COUNTER.incrementAndGet(), "nt:unstructured");
    createdRoots.add(home.getPath());
    return home.addNode("Private", "nt:unstructured");
  }

  private Node folder(Node parent, String name) throws Exception {
    return parent.addNode(name, "nt:folder");
  }

  private Node file(Node parent, String name) throws Exception {
    Node file = parent.addNode(name, "nt:file");
    Node resource = file.addNode("jcr:content", "nt:resource");
    resource.setProperty("jcr:mimeType", "text/plain");
    resource.setProperty("jcr:lastModified", Calendar.getInstance());
    resource.setProperty("jcr:data", new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8)));
    return file;
  }

  private Node unstructuredFolder(Node parent, String name) throws Exception {
    return parent.addNode(name, "nt:unstructured");
  }

  private long countPercentNamed() throws Exception {
    NodeIterator nodes = session.getWorkspace()
                                .getQueryManager()
                                .createQuery("SELECT * FROM nt:base WHERE jcr:path LIKE '/Users/%' AND fn:name() = '_x0025_'",
                                             Query.SQL)
                                .execute()
                                .getNodes();
    long count = 0;
    while (nodes.hasNext()) {
      if (nodes.nextNode().getPath().contains(tag)) {
        count++;
      }
    }
    return count;
  }

}
