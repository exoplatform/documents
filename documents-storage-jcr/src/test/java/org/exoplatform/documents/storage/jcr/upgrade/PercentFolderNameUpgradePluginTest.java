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
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.query.Query;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.ThrowingConsumer;
import org.slf4j.LoggerFactory;

import org.exoplatform.commons.upgrade.UpgradePluginException;
import org.exoplatform.commons.upgrade.UpgradePluginExecutionContext;
import org.exoplatform.commons.upgrade.UpgradeProductPlugin;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.JcrAclTestContainer;
import org.exoplatform.documents.storage.jcr.TrashStorageImpl;
import org.exoplatform.documents.storage.jcr.model.PercentFolderNameReport;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.webdav.entity.WebDavPathMappingEntity;
import org.exoplatform.documents.storage.jcr.webdav.storage.WebDavPathMappingStorage;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.core.ManageableRepository;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The upgrade that stores the folders named {@code %} as {@code %25}, as folder
 * creation does, run on the in-memory repository with its search index that
 * the access-list tests start ({@link JcrAclTestContainer}). The search the
 * plugin runs is the repository's own: the node name, the trees
 * it is looked for in and the nodes that are not folders are checked by what
 * the engine answers. The WebDAV path mappings are an in-memory stand-in for
 * the Elasticsearch index ({@link InMemoryWebDavMappings}).
 */
class PercentFolderNameUpgradePluginTest {

  private static final AtomicInteger     COUNTER       = new AtomicInteger();

  private static RepositoryService       repositoryService;

  private static ManageableRepository    repository;

  /** Whether this class created the shared trash home, which it then removes */
  private static boolean                 trashHomeCreated;

  private Session                        session;

  private Node                           users;

  private Node                           spaces;

  private final List<String>             createdRoots  = new ArrayList<>();

  /**
   * The sessions {@link #recordingSaves} handed out and nobody closed
   */
  private final AtomicInteger            unclosed      = new AtomicInteger();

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
    trashHomeCreated = !root.hasNode("Trash");
    if (trashHomeCreated) {
      root.addNode("Trash", "nt:unstructured");
    }
    assertTrue(usersRoot.isNodeType("nt:unstructured"));
    setup.save();
    setup.logout();
  }

  /**
   * Leaves the shared trash home as this class found it: every class of the JVM
   * shares the repository.
   */
  @AfterAll
  static void removeTheTrashHome() throws Exception {
    if (!trashHomeCreated) {
      return;
    }
    Session teardown = repository.getSystemSession(workspace());
    try {
      if (teardown.itemExists("/Trash")) {
        teardown.getItem("/Trash").remove();
        teardown.save();
      }
    } finally {
      teardown.logout();
    }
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
    assertEquals(0, report.getFailed());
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
    assertEquals(0, report.getSuffixed());
    assertEquals(0, report.getFailed());
    for (String name : List.of("%25", "100%", "%x", "x%", "%file")) {
      assertTrue(session.itemExists(drive.getPath() + "/" + name), name);
    }
    assertTrue(((Node) session.getItem(fileDrive.getPath() + "/%")).isNodeType("nt:file"));
    assertFalse(session.itemExists(fileDrive.getPath() + "/%25"));
    assertTrue(session.itemExists(outside.getPath() + "/%"));
  }

  @Test
  void aFolderWhoseParentAlreadyHoldsThePercentEscapedNameTakesTheFirstFreeSuffixedNameWithItsTitleAndRestorePaths() throws Exception {
    Node crowded = drive(users);
    Node percent = folder(crowded, "%");
    percent.addMixin("mix:referenceable");
    file(percent, "q1.docx");
    folder(crowded, "%25");
    Node moreCrowded = drive(users);
    folder(moreCrowded, "%");
    folder(moreCrowded, "%25");
    folder(moreCrowded, "% (1)");
    Node free = drive(users);
    folder(free, "%");
    session.save();
    String identifier = percent.getUUID();
    Node below = trashedFile(tag + "below", crowded.getPath() + "/%/a.docx");
    Node sibling = trashedFile(tag + "sibling", crowded.getPath() + "/%25/b.docx");
    session.save();
    PercentFolderNameUpgradePlugin plugin = plugin();
    PercentFolderNameReport[] report = new PercentFolderNameReport[1];

    List<ILoggingEvent> infos = logged(Level.INFO, () -> report[0] = plugin.upgrade());

    assertEquals(3, report[0].getRenamed());
    assertEquals(2, report[0].getSuffixed());
    assertEquals(0, report[0].getFailed());
    assertEquals(1, report[0].getRestorePathsUpdated());
    assertEquals(0, countPercentNamed(), "no folder named '%' is left");
    Node suffixed = (Node) session.getItem(crowded.getPath() + "/% (1)");
    assertEquals(identifier, suffixed.getUUID());
    assertTrue(suffixed.hasNode("q1.docx"));
    assertEquals("%", suffixed.getProperty("exo:title").getString());
    assertEquals("%", JCRDocumentsUtil.getTitle(suffixed));
    assertTrue(session.itemExists(crowded.getPath() + "/%25"));
    assertEquals(crowded.getPath() + "/% (1)/a.docx", restorePath(below));
    assertEquals(crowded.getPath() + "/%25/b.docx", restorePath(sibling));
    assertTrue(session.itemExists(moreCrowded.getPath() + "/% (2)"));
    assertEquals("%", ((Node) session.getItem(moreCrowded.getPath() + "/% (2)")).getProperty("exo:title").getString());
    assertTrue(session.itemExists(moreCrowded.getPath() + "/% (1)"));
    assertTrue(session.itemExists(free.getPath() + "/%25"));
    assertFalse(session.itemExists(free.getPath() + "/% (1)"));
    assertEquals(2, infos.stream().filter(event -> event.getFormattedMessage().contains("its parent already holds")).count());
    assertDoesNotThrow(() -> plugin().processUpgrade("1", "2"));
  }

  @Test
  void theNodeNameTheSortOrderReadsIsTheSuffixedNameWhenThePercentEscapedOneIsTaken() throws Exception {
    Node drive = drive(users);
    Node percent = folder(drive, "%");
    percent.addMixin("exo:sortable");
    percent.setProperty("exo:name", "%");
    folder(drive, "%25");
    session.save();

    plugin().upgrade();

    assertEquals("% (1)", ((Node) session.getItem(drive.getPath() + "/% (1)")).getProperty("exo:name").getString());
  }

  /**
   * The search lists the folders under the paths it saw before the rename of a
   * folder that holds one of them: the folder held is handled at the path the
   * rename gave it
   */
  @Test
  void aFolderListedUnderTheOldPathOfAFolderRenamedInTheRunIsRenamedAtItsNewPath() throws Exception {
    Node drive = drive(users);
    Node outer = folder(drive, "%");
    Node middle = folder(outer, "%");
    Node inner = folder(middle, "%");
    folder(inner, "deep");
    session.save();
    Map<String, List<String>> listed = new HashMap<>();
    PercentFolderNameUpgradePlugin plugin = new PercentFolderNameUpgradePlugin(initParams(), repositoryService) {
      @Override
      List<String> selectChunk(Session chunkSession, String treePath, Set<String> handled) throws RepositoryException {
        if (!listed.containsKey(treePath)) {
          List<String> paths = new ArrayList<>(super.selectChunk(chunkSession, treePath, Set.of()));
          paths.sort(Comparator.comparingInt(String::length));
          listed.put(treePath, paths);
        }
        return listed.get(treePath).stream().filter(path -> !handled.contains(path)).toList();
      }

      @Override
      TrashStorage getTrashStorage() {
        return trashStorage("/Trash", workspace());
      }

      @Override
      WebDavPathMappingStorage getWebDavPathMappingStorage() {
        return null;
      }
    };

    PercentFolderNameReport report = plugin.upgrade();

    assertEquals(3, report.getRenamed());
    assertEquals(0, report.getFailed());
    assertTrue(session.itemExists(drive.getPath() + "/%25/%25/%25/deep"), "a path read through every rename of the run, in order");
    assertEquals(0, countPercentNamed());
  }

  /**
   * The plugin runs asynchronously: a folder the search listed can be deleted
   * before its turn comes. It is skipped, and is not a failed rename, so the
   * run does not end in an exception for a folder nobody has to rename.
   */
  @Test
  void aFolderDeletedBetweenTheSearchAndItsTurnIsSkippedAndTheRunDoesNotFail() throws Exception {
    Node vanishingDrive = drive(users);
    Node vanishing = folder(vanishingDrive, "%");
    Node keptDrive = drive(users);
    folder(keptDrive, "%");
    session.save();
    String vanishingPath = vanishing.getPath();
    AtomicInteger deleted = new AtomicInteger();
    PercentFolderNameUpgradePlugin plugin = new PercentFolderNameUpgradePlugin(initParams(), repositoryService) {
      @Override
      List<String> selectChunk(Session chunkSession, String treePath, Set<String> handled) throws RepositoryException {
        List<String> paths = super.selectChunk(chunkSession, treePath, handled);
        if (paths.contains(vanishingPath) && deleted.incrementAndGet() == 1) {
          vanishing.remove();
          session.save();
        }
        return paths;
      }

      @Override
      TrashStorage getTrashStorage() {
        return trashStorage("/Trash", workspace());
      }

      @Override
      WebDavPathMappingStorage getWebDavPathMappingStorage() {
        return null;
      }
    };

    PercentFolderNameReport report = plugin.upgrade();

    assertEquals(1, deleted.get());
    assertEquals(1, report.getRenamed());
    assertEquals(0, report.getFailed());
    assertTrue(session.itemExists(keptDrive.getPath() + "/%25"));
    assertFalse(session.itemExists(vanishingDrive.getPath() + "/%25"));
  }

  /**
   * The lookups at a folder's turn can fail, whichever of the two reads fails:
   * that folder is counted as failed and left as it is, and the folders after it
   * in the same chunk are handled
   */
  @Test
  void aFolderWhoseLookupFailsAtItsTurnIsCountedAsFailedAndTheNextFoldersOfTheChunkAreHandled() throws Exception {
    Node existsDrive = drive(users);
    folder(existsDrive, "%");
    Node getItemDrive = drive(users);
    folder(getItemDrive, "%");
    Node handledDrive = drive(users);
    folder(handledDrive, "%");
    session.save();
    String existsPath = existsDrive.getPath() + "/%";
    String getItemPath = getItemDrive.getPath() + "/%";
    String handledPath = handledDrive.getPath() + "/%";
    RepositoryService service = repositoryWhoseLookupsFail(existsPath, getItemPath);
    PercentFolderNameUpgradePlugin plugin = pluginListing(service, List.of(existsPath, getItemPath, handledPath));
    PercentFolderNameReport[] report = new PercentFolderNameReport[1];

    List<ILoggingEvent> warnings = warningsLogged(() -> report[0] = plugin.upgrade());

    assertEquals(2, report[0].getFailed());
    assertEquals(1, report[0].getRenamed());
    assertTrue(session.itemExists(existsPath));
    assertTrue(session.itemExists(getItemPath));
    assertFalse(session.itemExists(existsDrive.getPath() + "/%25"));
    assertFalse(session.itemExists(getItemDrive.getPath() + "/%25"));
    assertTrue(session.itemExists(handledDrive.getPath() + "/%25"));
    assertFalse(session.itemExists(handledPath));
    assertEquals(2, warnings.stream().filter(event -> event.getFormattedMessage().contains("Cannot rename the folder")).count());
    assertEquals(List.of("Cannot rename the folder " + existsPath + ". Retried at the next start",
                         "Cannot rename the folder " + getItemPath + ". Retried at the next start"),
                 warnings.stream()
                         .map(ILoggingEvent::getFormattedMessage)
                         .filter(line -> line.startsWith("Cannot rename the folder"))
                         .toList());
  }

  /**
   * A folder that another session removes between the name check and the move
   * makes the move fail: it is counted as failed, and the folders after it in
   * the same chunk are handled
   */
  @Test
  void aFolderThatAnotherSessionRemovesBetweenItsNameCheckAndItsMoveIsCountedAsFailedAndTheNextFolderIsHandled() throws Exception {
    Node removedDrive = drive(users);
    folder(removedDrive, "%");
    Node handledDrive = drive(users);
    folder(handledDrive, "%");
    session.save();
    String removedPath = removedDrive.getPath() + "/%";
    String handledPath = handledDrive.getPath() + "/%";
    RepositoryService service = repositoryWhoseMoveRaces(source -> {
      if (removedPath.equals(source)) {
        Session other = repository.getSystemSession(workspace());
        other.getItem(removedPath).remove();
        other.save();
        other.logout();
      }
    });
    PercentFolderNameUpgradePlugin plugin = pluginListing(service, List.of(removedPath, handledPath));
    PercentFolderNameReport[] report = new PercentFolderNameReport[1];

    List<ILoggingEvent> warnings = warningsLogged(() -> report[0] = plugin.upgrade());

    assertEquals(1, report[0].getFailed());
    assertEquals(1, report[0].getRenamed());
    assertFalse(session.itemExists(removedPath));
    assertFalse(session.itemExists(removedDrive.getPath() + "/%25"));
    assertTrue(session.itemExists(handledDrive.getPath() + "/%25"));
    assertEquals(1, warnings.stream().filter(event -> event.getFormattedMessage().contains("Cannot rename the folder")).count());
    assertEquals(List.of("Cannot rename the folder " + removedPath + " to " + removedDrive.getPath() + "/%25"
                         + ". Retried at the next start"),
                 warnings.stream()
                         .map(ILoggingEvent::getFormattedMessage)
                         .filter(line -> line.startsWith("Cannot rename the folder"))
                         .toList());
  }

  /**
   * A later chunk may list a folder renamed in this run at its live path: its
   * name is not {@code %} any more, so it is skipped and stays under the name
   * the rename gave it, instead of taking the next free suffixed name.
   */
  @Test
  void aFolderListedAgainAtItsLivePathAfterItsOwnRenameIsSkipped() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    session.save();
    String livePath = drive.getPath() + "/%25";
    AtomicInteger chunks = new AtomicInteger();
    PercentFolderNameUpgradePlugin plugin = new PercentFolderNameUpgradePlugin(initParams(), repositoryService) {
      @Override
      List<String> selectChunk(Session chunkSession, String treePath, Set<String> handled) throws RepositoryException {
        if (!"/Users".equals(treePath)) {
          return List.of();
        }
        return switch (chunks.incrementAndGet()) {
        case 1 -> super.selectChunk(chunkSession, treePath, handled);
        case 2 -> List.of(livePath);
        default -> List.of();
        };
      }

      @Override
      TrashStorage getTrashStorage() {
        return trashStorage("/Trash", workspace());
      }

      @Override
      WebDavPathMappingStorage getWebDavPathMappingStorage() {
        return null;
      }
    };

    PercentFolderNameReport report = plugin.upgrade();

    assertEquals(3, chunks.get());
    assertEquals(1, report.getRenamed());
    assertEquals(0, report.getFailed());
    assertTrue(session.itemExists(livePath));
    assertFalse(session.itemExists(drive.getPath() + "/% (1)"));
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

    assertTrue(failure.getMessage().contains("retried at the next start, whatever the product version"), failure.getMessage());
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

      @Override
      TrashStorage getTrashStorage() {
        return trashStorage("/Trash", workspace());
      }
    };

    PercentFolderNameReport report = plugin.upgrade();

    assertEquals(1, report.getRenamed());
    assertEquals(1, report.getMappingUpdatesFailed());
    assertEquals(0, report.getFailed());
    assertTrue(session.itemExists(drive.getPath() + "/%25"));
  }

  @Test
  void aFolderWithoutTitleIsGivenTheTitlePercentInTheSaveOfTheRename() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    Node spaceDrive = drive(spaces);
    unstructuredFolder(spaceDrive, "%");
    Node blankDrive = drive(users);
    Node blank = folder(blankDrive, "%");
    blank.addMixin("exo:rss-enable");
    blank.setProperty("exo:title", "  ");
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(3, report.getRenamed());
    for (Node renamed : List.of((Node) session.getItem(drive.getPath() + "/%25"),
                                (Node) session.getItem(spaceDrive.getPath() + "/%25"),
                                (Node) session.getItem(blankDrive.getPath() + "/%25"))) {
      assertEquals("%", JCRDocumentsUtil.getTitle(renamed), renamed.getPath());
      assertEquals("%", renamed.getProperty("exo:title").getString(), renamed.getPath());
    }
  }

  @Test
  void aFolderThatHasATitleKeepsIt() throws Exception {
    Node drive = drive(users);
    Node percent = folder(drive, "%");
    percent.addMixin("exo:rss-enable");
    percent.setProperty("exo:title", "Budget");
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(1, report.getRenamed());
    Node renamed = (Node) session.getItem(drive.getPath() + "/%25");
    assertEquals("Budget", JCRDocumentsUtil.getTitle(renamed));
    assertEquals("Budget", renamed.getProperty("exo:title").getString());
  }

  @Test
  void theRestorePathsOfTheItemsTrashedFromBelowARenamedFolderFollowItAndTheOthersStay() throws Exception {
    Node drive = drive(users);
    Node percent = folder(drive, "%");
    folder(percent, "reports");
    session.save();
    String parent = drive.getPath();
    Node below = trashedFile(tag + "below", parent + "/%/reports/q1.docx");
    Node belowFolder = trashedFolder(tag + "belowFolder", parent + "/%/reports");
    Node sibling = trashedFile(tag + "sibling", parent + "/%abc/q1.docx");
    Node unrelated = trashedFile(tag + "unrelated", parent + "/reports/q1.docx");
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(1, report.getRenamed());
    assertEquals(2, report.getRestorePathsUpdated());
    assertEquals(0, report.getFailed());
    assertEquals(parent + "/%25/reports/q1.docx", restorePath(below));
    assertEquals(parent + "/%25/reports", restorePath(belowFolder));
    assertEquals(parent + "/%abc/q1.docx", restorePath(sibling));
    assertEquals(parent + "/reports/q1.docx", restorePath(unrelated));
  }

  @Test
  void aFolderTrashedUnderTheNameOfAFolderOfAnotherDriveKeepsItsRestorePath() throws Exception {
    Node renamedDrive = drive(users);
    folder(renamedDrive, "%");
    Node otherDrive = drive(users);
    session.save();
    Node other = trashedFile(tag + "other", otherDrive.getPath() + "/%/q1.docx");
    session.save();

    plugin().upgrade();

    assertEquals(otherDrive.getPath() + "/%/q1.docx", restorePath(other));
  }

  @Test
  void theRestorePathOfATrashedFolderNamedPercentEndsWithThePercentEscapedNameAndASecondRunChangesNothing() throws Exception {
    Node drive = drive(users);
    Node spaceDrive = drive(spaces);
    session.save();
    Node trashedPercent = trashedFolder("%", drive.getPath() + "/%");
    Node trashedSpacePercent = trashedFolder(tag + "spacePercent", spaceDrive.getPath() + "/%");
    session.save();
    PercentFolderNameUpgradePlugin plugin = plugin();

    PercentFolderNameReport report = plugin.upgrade();

    assertEquals(0, report.getRenamed());
    assertEquals(2, report.getTrashedRenamed());
    assertEquals(2, report.getRestorePathsUpdated());
    assertEquals(0, report.getFailed());
    assertEquals(drive.getPath() + "/%25", restorePath(trashedPercent));
    assertEquals(spaceDrive.getPath() + "/%25", restorePath(trashedSpacePercent));
    assertEquals("%", trashedPercent.getName());
    PercentFolderNameReport second = plugin.upgrade();
    assertEquals(0, second.getRestorePathsUpdated());
    assertEquals(0, second.getTrashedRenamed());
    assertEquals(drive.getPath() + "/%25", restorePath(trashedPercent));
  }

  @Test
  void aTrashedPercentFolderWhoseParentHoldsThePercentEscapedNameIsGivenTheFirstFreeSuffixedName() throws Exception {
    Node crowded = drive(users);
    folder(crowded, "%25");
    Node moreCrowded = drive(users);
    folder(moreCrowded, "%25");
    folder(moreCrowded, "% (1)");
    Node free = drive(users);
    session.save();
    Node suffixed = trashedFolder(tag + "suffixed", crowded.getPath() + "/%");
    Node twin = trashedFolder(tag + "twin", crowded.getPath() + "/%");
    Node below = trashedFile(tag + "below", crowded.getPath() + "/%/a.docx");
    Node sibling = trashedFile(tag + "sibling", crowded.getPath() + "/%25/b.docx");
    Node moreSuffixed = trashedFolder(tag + "moreSuffixed", moreCrowded.getPath() + "/%");
    Node given = trashedFolder(tag + "given", free.getPath() + "/%");
    session.save();
    PercentFolderNameUpgradePlugin plugin = plugin();
    PercentFolderNameReport[] report = new PercentFolderNameReport[1];

    List<ILoggingEvent> infos = logged(Level.INFO, () -> report[0] = plugin.upgrade());

    assertEquals(0, report[0].getFailed());
    assertEquals(4, report[0].getTrashedRenamed());
    assertEquals(3, report[0].getSuffixed());
    assertEquals(5, report[0].getRestorePathsUpdated());
    assertEquals(crowded.getPath() + "/% (1)", restorePath(suffixed));
    assertEquals(crowded.getPath() + "/% (1)", restorePath(twin), "trashed folders that share a restore path share the new one");
    assertEquals(crowded.getPath() + "/% (1)/a.docx", restorePath(below));
    assertEquals(crowded.getPath() + "/%25/b.docx", restorePath(sibling));
    assertEquals("%", suffixed.getProperty("exo:title").getString());
    assertEquals(moreCrowded.getPath() + "/% (2)", restorePath(moreSuffixed));
    assertEquals(free.getPath() + "/%25", restorePath(given));
    assertEquals("%", given.getProperty("exo:title").getString());
    assertEquals(3, infos.stream().filter(event -> event.getFormattedMessage().contains("its parent already holds")).count());
    assertDoesNotThrow(() -> plugin.processUpgrade("1", "2"));
  }

  /**
   * The check of one trashed item that fails leaves the other trashed folders to
   * be handled. The repository answers {@code false} to {@code itemExists} for a
   * path it cannot parse, so the failure is stood in for by a lookup in the
   * workspace of the folders that throws for that item's new restore path.
   */
  @Test
  void aTrashedItemWhoseCheckFailsKeepsItsRestorePathTheOthersAreHandledAndTheRunFails() throws Exception {
    Node failingDrive = drive(users);
    Node drive = drive(users);
    session.save();
    Node failing = trashedFolder(tag + "failing", failingDrive.getPath() + "/%");
    Node handled = trashedFolder(tag + "handled", drive.getPath() + "/%");
    session.save();
    RepositoryService service = repositoryWhoseLookupFails(failingDrive.getPath() + "/%25");
    PercentFolderNameUpgradePlugin plugin = newPlugin(null, trashStorage("/Trash", "trash-workspace"), service);
    PercentFolderNameReport[] report = new PercentFolderNameReport[1];

    List<ILoggingEvent> warnings = warningsLogged(() -> report[0] = plugin.upgrade());

    assertEquals(1, report[0].getFailed());
    assertEquals(1, report[0].getTrashedRenamed());
    assertEquals(1, report[0].getRestorePathsUpdated());
    assertEquals(drive.getPath() + "/%25", restorePath(handled));
    assertEquals("%", handled.getProperty("exo:title").getString());
    assertEquals(failingDrive.getPath() + "/%", restorePath(failing));
    assertFalse(failing.hasProperty("exo:title"), "an item whose check fails is not given the title");
    assertEquals(1, warnings.stream().filter(event -> event.getFormattedMessage().contains("Cannot check the trashed item")).count());
    assertThrows(UpgradePluginException.class, () -> plugin.processUpgrade("1", "2"));
  }

  /**
   * An item whose check fails is given no new name of its own, but the folder
   * renamed above it in the same pass still carries it: its restore path
   * follows that folder's, as do the restore paths below it
   */
  @Test
  void aTrashedItemWhoseCheckFailsStillFollowsATrashedFolderRenamedAboveIt() throws Exception {
    Node drive = drive(users);
    session.save();
    String parent = drive.getPath();
    Node outer = trashedFolder(tag + "outer", parent + "/%");
    Node failing = trashedFolder(tag + "failing", parent + "/%/%");
    Node below = trashedFile(tag + "below", parent + "/%/%/q1.docx");
    session.save();
    RepositoryService service = repositoryWhoseLookupFails(parent + "/%/%25");
    PercentFolderNameUpgradePlugin plugin = newPlugin(null, trashStorage("/Trash", "trash-workspace"), service);
    PercentFolderNameReport[] report = new PercentFolderNameReport[1];

    List<ILoggingEvent> warnings = warningsLogged(() -> report[0] = plugin.upgrade());

    assertEquals(1, report[0].getFailed());
    assertEquals(1, report[0].getTrashedRenamed());
    assertEquals(3, report[0].getRestorePathsUpdated());
    assertEquals(parent + "/%25", restorePath(outer));
    assertEquals(parent + "/%25/%", restorePath(failing), "no new name of its own: its last segment is as it was");
    assertEquals(parent + "/%25/%/q1.docx", restorePath(below));
    assertFalse(failing.hasProperty("exo:title"), "an item whose check fails is not given the title");
    assertEquals(1, warnings.stream().filter(event -> event.getFormattedMessage().contains("Cannot check the trashed item")).count());
  }

  /**
   * The suffixed names are counted and logged once the restore paths are saved:
   * a save that fails leaves them neither counted nor logged
   */
  @Test
  void aSaveOfTheTrashedFoldersThatFailsCountsAndLogsNoSuffixedName() throws Exception {
    Node crowded = drive(users);
    folder(crowded, "%25");
    session.save();
    Node suffixed = trashedFolder(tag + "suffixed", crowded.getPath() + "/%");
    session.save();
    PercentFolderNameUpgradePlugin plugin = newPlugin(null, trashStorage("/Trash", workspace()), repositoryWhoseFirstSaveFails());
    PercentFolderNameReport[] report = new PercentFolderNameReport[1];

    List<ILoggingEvent> infos = logged(Level.INFO, () -> report[0] = plugin.upgrade());

    assertEquals(1, report[0].getFailed());
    assertEquals(0, report[0].getTrashedRenamed());
    assertEquals(0, report[0].getSuffixed());
    assertEquals(0, report[0].getRestorePathsUpdated());
    assertEquals(0, infos.stream().filter(event -> event.getFormattedMessage().contains("its parent already holds")).count());
    assertEquals(crowded.getPath() + "/%", restorePath(suffixed), "the restore path is not saved");
  }

  @Test
  void theRestorePathOfEveryOtherTrashedItemIsLeftAsItIs() throws Exception {
    Node drive = drive(users);
    session.save();
    String parent = drive.getPath();
    List<Node> left = List.of(trashedFile(tag + "file", parent + "/%"),
                              trashedFolder(tag + "longer", parent + "/100%"),
                              trashedFolder(tag + "prefixed", parent + "/%x"),
                              trashedFolder(tag + "escaped", parent + "/%25"),
                              trashedFolder(tag + "outside", "/Other/%"),
                              trashedFolder(tag + "outsideDrive", "/Users" + tag + "/%"));
    List<String> restorePaths = new ArrayList<>();
    for (Node node : left) {
      restorePaths.add(restorePath(node));
    }
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(0, report.getRestorePathsUpdated());
    assertEquals(0, report.getFailed());
    for (int i = 0; i < left.size(); i++) {
      assertEquals(restorePaths.get(i), restorePath(left.get(i)), left.get(i).getName());
    }
  }

  @Test
  void aRestorePathThatCannotBeWrittenKeepsTheFolderUnderItsNameWithTheOtherRestorePathsAndTheRunFails() throws Exception {
    Node refusingDrive = drive(users);
    folder(refusingDrive, "%");
    Node freeDrive = drive(users);
    folder(freeDrive, "%");
    session.save();
    String refusing = refusingDrive.getPath();
    Node writable = trashedFile(tag + "writable", refusing + "/%/a.docx");
    Node locked = checkedIn(trashedFile(tag + "locked", refusing + "/%/b.docx"));
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(1, report.getRenamed());
    assertEquals(1, report.getFailed());
    assertTrue(session.itemExists(refusing + "/%"));
    assertFalse(session.itemExists(refusing + "/%25"));
    assertEquals(refusing + "/%/a.docx", restorePath(writable), "the restore path of the other item is not saved either");
    assertEquals(refusing + "/%/b.docx", restorePath(locked));
    assertTrue(session.itemExists(freeDrive.getPath() + "/%25"));
    assertThrows(UpgradePluginException.class, () -> plugin().processUpgrade("1", "2"));
  }

  @Test
  void aRestorePathOfATrashedPercentFolderThatCannotBeWrittenFailsTheRunAndNoneIsSaved() throws Exception {
    Node drive = drive(users);
    session.save();
    Node writable = trashedFolder(tag + "writable", drive.getPath() + "/%");
    Node locked = checkedIn(trashedFolder(tag + "locked", drive.getPath() + "/%"));
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(1, report.getFailed());
    assertEquals(0, report.getTrashedRenamed());
    assertEquals(0, report.getRestorePathsUpdated());
    assertEquals(drive.getPath() + "/%", restorePath(writable));
    assertEquals(drive.getPath() + "/%", restorePath(locked));
  }

  @Test
  void aTrashedFolderNamedPercentIsGivenTheTitlePercentInTheSaveOfItsRestorePath() throws Exception {
    Node drive = drive(users);
    session.save();
    Node untitled = trashedFolder(tag + "untitled", drive.getPath() + "/%");
    Node blank = trashedFolder(tag + "blank", drive.getPath() + "/%");
    blank.addMixin("exo:rss-enable");
    blank.setProperty("exo:title", " ");
    Node titled = trashedFolder(tag + "titled", drive.getPath() + "/%");
    titled.addMixin("exo:rss-enable");
    titled.setProperty("exo:title", "Budget");
    Node left = trashedFolder(tag + "left", drive.getPath() + "/100%");
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(0, report.getFailed());
    assertEquals(3, report.getRestorePathsUpdated());
    assertEquals("%", JCRDocumentsUtil.getTitle(untitled));
    assertEquals("%", untitled.getProperty("exo:title").getString());
    assertEquals("%", blank.getProperty("exo:title").getString());
    assertEquals("Budget", titled.getProperty("exo:title").getString());
    assertFalse(left.hasProperty("exo:title"), "a trashed folder that is not restored as a folder named '%' is left as it is");
    assertFalse(left.isNodeType("exo:rss-enable"));
  }

  @Test
  void aTrashedFolderThatCannotBeGivenItsTitleFailsThePassAndNoneIsSaved() throws Exception {
    Node drive = drive(users);
    session.save();
    Node writable = trashedFolder(tag + "writable", drive.getPath() + "/%");
    Node locked = checkedIn(trashedFolder(tag + "locked", drive.getPath() + "/%"));
    session.save();

    plugin().upgrade();

    assertFalse(writable.hasProperty("exo:title"));
    assertFalse(locked.hasProperty("exo:title"));
  }

  @Test
  void aRestorePathBelowATrashedPercentFolderThatCannotBeWrittenFailsThePassWithNeitherItsTitleNorItsRestorePathSaved() throws Exception {
    Node drive = drive(users);
    session.save();
    Node percent = trashedFolder(tag + "percent", drive.getPath() + "/%");
    Node locked = checkedIn(trashedFile(tag + "locked", drive.getPath() + "/%/b.docx"));
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(1, report.getFailed());
    assertEquals(0, report.getRestorePathsUpdated());
    assertFalse(percent.hasProperty("exo:title"));
    assertEquals(drive.getPath() + "/%", restorePath(percent));
    assertEquals(drive.getPath() + "/%/b.docx", restorePath(locked));
  }

  @Test
  void theRestorePathsOfTheItemsTrashedFromInsideATrashedPercentFolderFollowItAndTheOthersStay() throws Exception {
    Node drive = drive(users);
    Node otherDrive = drive(users);
    session.save();
    String parent = drive.getPath();
    Node percent = trashedFolder(tag + "percent", parent + "/%");
    Node below = trashedFile(tag + "below", parent + "/%/reports/q1.docx");
    Node belowFolder = trashedFolder(tag + "belowFolder", parent + "/%/reports");
    Node sibling = trashedFile(tag + "sibling", parent + "/%abc/q1.docx");
    Node unrelated = trashedFile(tag + "unrelated", parent + "/reports/q1.docx");
    Node other = trashedFile(tag + "other", otherDrive.getPath() + "/%/q1.docx");
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(0, report.getFailed());
    assertEquals(3, report.getRestorePathsUpdated());
    assertEquals(parent + "/%25", restorePath(percent));
    assertEquals(parent + "/%25/reports/q1.docx", restorePath(below));
    assertEquals(parent + "/%25/reports", restorePath(belowFolder));
    assertEquals(parent + "/%abc/q1.docx", restorePath(sibling));
    assertEquals(parent + "/reports/q1.docx", restorePath(unrelated));
    assertEquals(otherDrive.getPath() + "/%/q1.docx", restorePath(other));
  }

  @Test
  void aRestorePathUnderTwoTrashedPercentFoldersTakesTheNameOfBoth() throws Exception {
    Node drive = drive(users);
    session.save();
    String parent = drive.getPath();
    Node outer = trashedFolder(tag + "outer", parent + "/%");
    Node inner = trashedFolder(tag + "inner", parent + "/%/%");
    Node below = trashedFile(tag + "below", parent + "/%/%/q1.docx");
    session.save();

    PercentFolderNameReport report = plugin().upgrade();

    assertEquals(3, report.getRestorePathsUpdated());
    assertEquals(parent + "/%25", restorePath(outer));
    assertEquals(parent + "/%25/%25", restorePath(inner));
    assertEquals(parent + "/%25/%25/q1.docx", restorePath(below));
  }

  @Test
  void theItemsOfTheTrashHomeTheTrashIsConfiguredWithAreTheOnesGivenTheNewPath() throws Exception {
    Node drive = drive(users);
    Node otherDrive = drive(users);
    folder(drive, "%");
    session.save();
    Node bin = trashHome();
    String home = bin.getPath() + "/";
    Node inBin = trashedFile(bin, tag + "inBin", drive.getPath() + "/%/a.docx");
    Node percentInBin = trashedFolder(bin, tag + "percentInBin", otherDrive.getPath() + "/%");
    Node inTrash = trashedFile(tag + "inTrash", drive.getPath() + "/%/b.docx");
    Node percentInTrash = trashedFolder(tag + "percentInTrash", otherDrive.getPath() + "/%");
    session.save();
    PercentFolderNameUpgradePlugin plugin = newPlugin(null, trashStorage(home, workspace()), repositoryService);

    List<ILoggingEvent> warnings = warningsLogged(() -> assertEquals(0, plugin.upgrade().getFailed()));

    assertEquals(drive.getPath() + "/%25/a.docx", restorePath(inBin));
    assertEquals(otherDrive.getPath() + "/%25", restorePath(percentInBin));
    assertEquals(drive.getPath() + "/%/b.docx", restorePath(inTrash), "the default trash home is not the configured one");
    assertEquals(otherDrive.getPath() + "/%", restorePath(percentInTrash));
    assertEquals(0, warnings.stream().filter(event -> event.getFormattedMessage().contains("trash configuration")).count());
  }

  @Test
  void whenTheTrashConfigurationCannotBeReadTheDefaultTrashHomeIsUsedAndThatIsLoggedOnce() throws Exception {
    for (TrashStorage unreadable : new TrashStorage[] { null, mock(TrashStorage.class), trashStorage(" ", workspace()),
        trashStorage("/Trash", null) }) {
      Node drive = drive(users);
      folder(drive, "%");
      Node other = drive(users);
      folder(other, "%");
      session.save();
      Node below = trashedFile(tag + "below" + COUNTER.incrementAndGet(), drive.getPath() + "/%/a.docx");
      Node otherBelow = trashedFile(tag + "otherBelow" + COUNTER.incrementAndGet(), other.getPath() + "/%/a.docx");
      session.save();
      PercentFolderNameUpgradePlugin plugin = newPlugin(null, unreadable, repositoryService);

      List<ILoggingEvent> warnings = warningsLogged(() -> {
        assertEquals(0, plugin.upgrade().getFailed());
        assertEquals(0, plugin.upgrade().getFailed());
      });

      assertEquals(drive.getPath() + "/%25/a.docx", restorePath(below));
      assertEquals(other.getPath() + "/%25/a.docx", restorePath(otherBelow));
      assertEquals(1, warnings.stream().filter(event -> event.getFormattedMessage().contains("trash configuration")).count());
    }
  }

  @Test
  void whenTheTrashStorageCannotBeLookedUpTheDefaultTrashHomeIsUsedAndThatIsLoggedOnce() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    session.save();
    Node below = trashedFile(tag + "below", drive.getPath() + "/%/a.docx");
    session.save();
    PercentFolderNameUpgradePlugin plugin = new PercentFolderNameUpgradePlugin(initParams(), repositoryService) {
      @Override
      TrashStorage getTrashStorage() {
        throw new IllegalStateException("The container is not started");
      }

      @Override
      WebDavPathMappingStorage getWebDavPathMappingStorage() {
        return null;
      }
    };

    List<ILoggingEvent> warnings = warningsLogged(() -> {
      assertEquals(0, assertDoesNotThrow(plugin::upgrade).getFailed());
      assertEquals(0, assertDoesNotThrow(plugin::upgrade).getFailed());
    });

    assertEquals(drive.getPath() + "/%25/a.docx", restorePath(below));
    assertEquals(1, warnings.stream().filter(event -> event.getFormattedMessage().contains("trash configuration")).count());
  }

  @Test
  void anItemThatIsRestoredIntoAnotherWorkspaceKeepsItsRestorePath() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    Node otherDrive = drive(users);
    session.save();
    Node here = trashedFile(tag + "here", drive.getPath() + "/%/a.docx");
    Node elsewhere = restoreLocation(file(session.getRootNode().getNode("Trash"), tag + "elsewhere"),
                                     drive.getPath() + "/%/b.docx",
                                     "another-workspace");
    Node elsewherePercent = restoreLocation(folder(session.getRootNode().getNode("Trash"), tag + "elsewherePercent"),
                                            otherDrive.getPath() + "/%",
                                            "another-workspace");
    session.save();

    plugin().upgrade();

    assertEquals(drive.getPath() + "/%25/a.docx", restorePath(here));
    assertEquals(drive.getPath() + "/%/b.docx", restorePath(elsewhere));
    assertEquals(otherDrive.getPath() + "/%", restorePath(elsewherePercent));
    assertFalse(elsewherePercent.hasProperty("exo:title"));
  }

  @Test
  void aTrashInAnotherWorkspaceIsOpenedThroughTheWorkspaceItIsConfiguredWith() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    Node otherDrive = drive(users);
    Node crowded = drive(users);
    folder(crowded, "%25");
    session.save();
    Node below = trashedFile(tag + "below", drive.getPath() + "/%/a.docx");
    Node percent = trashedFolder(tag + "percent", otherDrive.getPath() + "/%");
    Node suffixed = trashedFolder(tag + "suffixed", crowded.getPath() + "/%");
    session.save();
    List<String> savedBy = new ArrayList<>();
    AtomicInteger opened = new AtomicInteger();
    AtomicInteger foldersOpened = new AtomicInteger();
    RepositoryService service = repositoryWithTrashWorkspace("trash-workspace", savedBy, opened, foldersOpened);

    PercentFolderNameReport report = newPlugin(null, trashStorage("/Trash", "trash-workspace"), service).upgrade();

    assertEquals(0, report.getFailed());
    assertEquals(1, report.getRenamed());
    assertEquals(2, report.getTrashedRenamed());
    assertEquals(1, report.getSuffixed());
    assertEquals(3, report.getRestorePathsUpdated());
    assertEquals(drive.getPath() + "/%25/a.docx", restorePath(below));
    assertEquals(otherDrive.getPath() + "/%25", restorePath(percent));
    assertEquals(crowded.getPath() + "/% (1)", restorePath(suffixed), "the node named '%25' is looked for in the workspace of the folders");
    assertTrue(session.itemExists(drive.getPath() + "/%25"));
    assertEquals(4,
                 opened.get(),
                 "the trash workspace is opened once for the trashed folders, twice for the folders under /Users and once under /Groups/spaces");
    assertEquals(4,
                 foldersOpened.get(),
                 "the workspace of the folders is opened once for the trashed folders, and once per chunk");
    assertEquals(0, unclosed.get(), "every session the run opened is closed");
    assertEquals(List.of("trash", "trash", "folders"),
                 savedBy,
                 "the trashed folders, then the restore paths of the rename, then the folder");
  }

  @Test
  void aRestorePathOfATrashInAnotherWorkspaceThatCannotBeWrittenKeepsTheFolderUnderItsName() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    Node freeDrive = drive(users);
    folder(freeDrive, "%");
    session.save();
    Node writable = trashedFile(tag + "writable", drive.getPath() + "/%/a.docx");
    Node locked = checkedIn(trashedFile(tag + "locked", drive.getPath() + "/%/b.docx"));
    Node free = trashedFile(tag + "free", freeDrive.getPath() + "/%/a.docx");
    session.save();
    List<String> savedBy = new ArrayList<>();
    RepositoryService service = repositoryWithTrashWorkspace("trash-workspace", savedBy, new AtomicInteger());

    PercentFolderNameReport report = newPlugin(null, trashStorage("/Trash", "trash-workspace"), service).upgrade();

    assertEquals(1, report.getFailed());
    assertEquals(1, report.getRenamed());
    assertTrue(session.itemExists(drive.getPath() + "/%"));
    assertFalse(session.itemExists(drive.getPath() + "/%25"));
    assertEquals(drive.getPath() + "/%/a.docx", restorePath(writable), "the restore path of the other item is not saved either");
    assertEquals(drive.getPath() + "/%/b.docx", restorePath(locked));
    assertTrue(session.itemExists(freeDrive.getPath() + "/%25"));
    assertEquals(freeDrive.getPath() + "/%25/a.docx", restorePath(free));
  }

  /**
   * The restore paths are saved in the trash workspace before the folder: when
   * the folder's save fails, they are given back the folder's old path, so that
   * the next start, which may give the folder another name, finds them under it
   */
  @Test
  void whenTheFolderSaveFailsAfterTheRestorePathsOfAnotherWorkspaceTheyAreGivenBackTheOldPath() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    session.save();
    Node below = trashedFile(tag + "below", drive.getPath() + "/%/a.docx");
    Node unrelated = trashedFile(tag + "unrelated", drive.getPath() + "/reports/q1.docx");
    session.save();
    List<String> savedBy = new ArrayList<>();
    RepositoryService service = repositoryWhoseFolderSavesFail("trash-workspace", savedBy);

    PercentFolderNameReport report = newPlugin(null, trashStorage("/Trash", "trash-workspace"), service).upgrade();

    session.refresh(false);
    assertEquals(1, report.getFailed());
    assertEquals(0, report.getRenamed());
    assertTrue(session.itemExists(drive.getPath() + "/%"));
    assertFalse(session.itemExists(drive.getPath() + "/%25"));
    assertEquals(drive.getPath() + "/%/a.docx", restorePath(below));
    assertEquals(drive.getPath() + "/reports/q1.docx", restorePath(unrelated));
    assertEquals(List.of("trash", "trash", "folders", "trash"),
                 savedBy,
                 "the trashed folders, the restore paths of the rename, the folder that fails, then the restore paths given back");
  }

  @Test
  void aRunThatEndedInAnExceptionIsRetriedWhateverTheProductVersionAndARunThatEndedNormallyIsNot() {
    PercentFolderNameUpgradePlugin plugin = pluginWith(true, null);

    assertTrue(plugin.shouldProceedToUpgrade("7.3.0", "7.3.0", null), "the first run");
    assertTrue(plugin.shouldProceedToUpgrade("7.3.0", "7.3.0", new UpgradePluginExecutionContext("7.3.0", 0)),
               "a run that failed at the same version");
    assertTrue(plugin.shouldProceedToUpgrade("7.4.0", "7.3.0", new UpgradePluginExecutionContext("7.3.0", 0)),
               "a run that failed at an earlier version");
    assertFalse(plugin.shouldProceedToUpgrade("7.3.0", "7.3.0", new UpgradePluginExecutionContext("7.3.0", 1)),
                "a run that ended normally, at the same version");
    assertFalse(plugin.shouldProceedToUpgrade("7.4.0", "7.3.0", new UpgradePluginExecutionContext("7.3.0", 1)),
                "a run that ended normally, at a later version");
  }

  @Test
  void theTargetVersionDoesNotGateThePlugin() {
    PercentFolderNameUpgradePlugin plugin = pluginWith(true, "7.2.0");

    assertTrue(plugin.shouldProceedToUpgrade("7.4.0", "7.3.0", new UpgradePluginExecutionContext("7.3.0", 0)));
  }

  @Test
  void aPluginThatIsNotExecutedOnlyOnceProceedsAfterARunThatEndedNormally() {
    PercentFolderNameUpgradePlugin plugin = pluginWith(false, null);

    assertTrue(plugin.shouldProceedToUpgrade("7.3.0", "7.3.0", new UpgradePluginExecutionContext("7.3.0", 1)));
  }

  @Test
  void aStorageThatIsNotAvailableIsLoggedOnceWhateverTheNumberOfRenamedFolders() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    Node other = drive(users);
    folder(other, "%");
    session.save();

    List<ILoggingEvent> warnings = warningsLogged(() -> plugin().upgrade());

    assertEquals(1, warnings.stream().filter(event -> event.getFormattedMessage().contains("mappings storage")).count());
  }

  @Test
  void anAvailableStorageIsNotReportedAsMissing() throws Exception {
    Node drive = drive(users);
    folder(drive, "%");
    session.save();
    InMemoryWebDavMappings mappings = new InMemoryWebDavMappings();

    List<ILoggingEvent> warnings = warningsLogged(() -> plugin(mappings).upgrade());

    assertEquals(0, warnings.stream().filter(event -> event.getFormattedMessage().contains("mappings storage")).count());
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
    return newPlugin(storage, trashStorage("/Trash", workspace()), repositoryService);
  }

  private PercentFolderNameUpgradePlugin newPlugin(WebDavPathMappingStorage storage,
                                                   TrashStorage trashStorage,
                                                   RepositoryService service) {
    return new PercentFolderNameUpgradePlugin(initParams(), service) {
      @Override
      WebDavPathMappingStorage getWebDavPathMappingStorage() {
        return storage;
      }

      @Override
      TrashStorage getTrashStorage() {
        return trashStorage;
      }
    };
  }

  private TrashStorageImpl trashStorage(String home, String trashWorkspace) {
    TrashStorageImpl trashStorage = mock(TrashStorageImpl.class);
    when(trashStorage.getTrashHome()).thenReturn(home);
    when(trashStorage.getTrashWorkspace()).thenReturn(trashWorkspace);
    return trashStorage;
  }

  /**
   * A repository service whose repository opens the workspace the trash is
   * configured in, which is not the workspace of the folders, as a new session
   * on the one workspace the test repository has: the plugin then keeps the
   * folders and the trash in two sessions. Counts the sessions opened for the
   * trash and records which session saves, in order.
   */
  private RepositoryService repositoryWithTrashWorkspace(String trashWorkspace,
                                                         List<String> savedBy,
                                                         AtomicInteger opened) throws Exception {
    return repositoryWithTrashWorkspace(trashWorkspace, savedBy, opened, new AtomicInteger());
  }

  /**
   * As above, and counts the sessions opened on the workspace of the folders
   */
  private RepositoryService repositoryWithTrashWorkspace(String trashWorkspace,
                                                         List<String> savedBy,
                                                         AtomicInteger opened,
                                                         AtomicInteger foldersOpened) throws Exception {
    ManageableRepository delegating = mock(ManageableRepository.class, delegatesTo(repository));
    doAnswer(invocation -> {
      opened.incrementAndGet();
      return recordingSaves(repository.getSystemSession(workspace()), "trash", savedBy);
    }).when(delegating).getSystemSession(trashWorkspace);
    doAnswer(invocation -> {
      foldersOpened.incrementAndGet();
      return recordingSaves(repository.getSystemSession(workspace()), "folders", savedBy);
    }).when(delegating).getSystemSession(workspace());
    RepositoryService service = mock(RepositoryService.class);
    when(service.getDefaultRepository()).thenReturn(delegating);
    return service;
  }

  /**
   * A repository service whose sessions on the workspace of the folders refuse
   * the lookup of one path, with the trash configured in a workspace of its own
   */
  private RepositoryService repositoryWhoseLookupFails(String lookup) throws Exception {
    ManageableRepository delegating = mock(ManageableRepository.class, delegatesTo(repository));
    doAnswer(invocation -> {
      Session real = repository.getSystemSession(workspace());
      Session failingOnOnePath = mock(Session.class, delegatesTo(real));
      doThrow(new IllegalStateException("lookup failure")).when(failingOnOnePath).itemExists(lookup);
      return failingOnOnePath;
    }).when(delegating).getSystemSession(workspace());
    doAnswer(invocation -> repository.getSystemSession(workspace())).when(delegating).getSystemSession("trash-workspace");
    RepositoryService service = mock(RepositoryService.class);
    when(service.getDefaultRepository()).thenReturn(delegating);
    return service;
  }

  /**
   * A repository service whose sessions on the workspace of the folders refuse
   * the lookup of one path through {@code itemExists} and of another through
   * {@code getItem}
   */
  private RepositoryService repositoryWhoseLookupsFail(String itemExistsFails, String getItemFails) throws Exception {
    ManageableRepository delegating = mock(ManageableRepository.class, delegatesTo(repository));
    doAnswer(invocation -> {
      Session real = repository.getSystemSession(workspace());
      Session failing = mock(Session.class, delegatesTo(real));
      doThrow(new IllegalStateException("lookup failure")).when(failing).itemExists(itemExistsFails);
      doThrow(new IllegalStateException("lookup failure")).when(failing).getItem(getItemFails);
      return failing;
    }).when(delegating).getSystemSession(workspace());
    RepositoryService service = mock(RepositoryService.class);
    when(service.getDefaultRepository()).thenReturn(delegating);
    return service;
  }

  /**
   * A repository service whose sessions on the workspace of the folders run
   * what another session does just before they move the node at a path, given
   * that path
   */
  private RepositoryService repositoryWhoseMoveRaces(ThrowingConsumer<String> concurrent) throws Exception {
    ManageableRepository delegating = mock(ManageableRepository.class, delegatesTo(repository));
    doAnswer(invocation -> {
      Session real = repository.getSystemSession(workspace());
      Session moving = mock(Session.class, delegatesTo(real));
      doAnswer(move -> {
        String source = move.getArgument(0);
        concurrent.accept(source);
        real.move(source, move.getArgument(1));
        return null;
      }).when(moving).move(anyString(), anyString());
      return moving;
    }).when(delegating).getSystemSession(workspace());
    RepositoryService service = mock(RepositoryService.class);
    when(service.getDefaultRepository()).thenReturn(delegating);
    return service;
  }

  /**
   * A plugin whose search lists the given paths of {@code /Users}, in that
   * order, in its first chunk and nothing else
   */
  private PercentFolderNameUpgradePlugin pluginListing(RepositoryService service, List<String> paths) {
    AtomicInteger chunks = new AtomicInteger();
    return new PercentFolderNameUpgradePlugin(initParams(), service) {
      @Override
      List<String> selectChunk(Session chunkSession, String treePath, Set<String> handled) {
        return "/Users".equals(treePath) && chunks.incrementAndGet() == 1 ? paths : List.of();
      }

      @Override
      TrashStorage getTrashStorage() {
        return trashStorage("/Trash", workspace());
      }

      @Override
      WebDavPathMappingStorage getWebDavPathMappingStorage() {
        return null;
      }
    };
  }

  /**
   * A repository service whose first session on the workspace, the one the pass
   * over the trashed folders runs in, refuses its save
   */
  private RepositoryService repositoryWhoseFirstSaveFails() throws Exception {
    AtomicInteger opened = new AtomicInteger();
    ManageableRepository delegating = mock(ManageableRepository.class, delegatesTo(repository));
    doAnswer(invocation -> {
      Session real = repository.getSystemSession(workspace());
      if (opened.incrementAndGet() > 1) {
        return real;
      }
      Session refusing = mock(Session.class, delegatesTo(real));
      doThrow(new RepositoryException("The save is refused")).when(refusing).save();
      return refusing;
    }).when(delegating).getSystemSession(workspace());
    RepositoryService service = mock(RepositoryService.class);
    when(service.getDefaultRepository()).thenReturn(delegating);
    return service;
  }

  /**
   * As {@link #repositoryWithTrashWorkspace}, with the saves of the sessions on
   * the workspace of the folders refused
   */
  private RepositoryService repositoryWhoseFolderSavesFail(String trashWorkspace, List<String> savedBy) throws Exception {
    ManageableRepository delegating = mock(ManageableRepository.class, delegatesTo(repository));
    doAnswer(invocation -> recordingSaves(repository.getSystemSession(workspace()), "trash", savedBy)).when(delegating)
                                                                                                     .getSystemSession(trashWorkspace);
    doAnswer(invocation -> {
      Session refusing = recordingSaves(repository.getSystemSession(workspace()), "folders", savedBy);
      doAnswer(save -> {
        savedBy.add("folders");
        throw new RepositoryException("The save is refused");
      }).when(refusing).save();
      return refusing;
    }).when(delegating).getSystemSession(workspace());
    RepositoryService service = mock(RepositoryService.class);
    when(service.getDefaultRepository()).thenReturn(delegating);
    return service;
  }

  private Session recordingSaves(Session real, String name, List<String> savedBy) throws Exception {
    Session recording = mock(Session.class, delegatesTo(real));
    unclosed.incrementAndGet();
    doAnswer(invocation -> {
      savedBy.add(name);
      real.save();
      return null;
    }).when(recording).save();
    doAnswer(invocation -> {
      unclosed.decrementAndGet();
      real.logout();
      return null;
    }).when(recording).logout();
    return recording;
  }

  private InitParams initParams() {
    InitParams initParams = new InitParams();
    ValueParam group = new ValueParam();
    group.setName(UpgradeProductPlugin.PRODUCT_GROUP_ID);
    group.setValue("org.exoplatform.social");
    initParams.addParam(group);
    return initParams;
  }

  private PercentFolderNameUpgradePlugin pluginWith(boolean executeOnce, String targetVersion) {
    InitParams initParams = initParams();
    addParam(initParams, UpgradeProductPlugin.UPGRADE_PLUGIN_EXECUTE_ONCE_PARAMETER, String.valueOf(executeOnce));
    if (targetVersion != null) {
      addParam(initParams, UpgradeProductPlugin.UPGRADE_PLUGIN_TARGET_PARAMETER, targetVersion);
    }
    return new PercentFolderNameUpgradePlugin(initParams, repositoryService);
  }

  private void addParam(InitParams initParams, String name, String value) {
    ValueParam param = new ValueParam();
    param.setName(name);
    param.setValue(value);
    initParams.addParam(param);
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

  private List<ILoggingEvent> warningsLogged(ThrowingRunnable run) throws Exception {
    return logged(Level.WARN, run);
  }

  private List<ILoggingEvent> logged(Level level, ThrowingRunnable run) throws Exception {
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    Logger logger = (Logger) LoggerFactory.getLogger(PercentFolderNameUpgradePlugin.class);
    Level configured = logger.getLevel();
    appender.start();
    logger.addAppender(appender);
    logger.setLevel(level);
    try {
      run.run();
    } finally {
      logger.setLevel(configured);
      logger.detachAppender(appender);
      appender.stop();
    }
    return appender.list.stream().filter(event -> event.getLevel() == level).toList();
  }

  private Node trashedFolder(String name, String restorePath) throws Exception {
    return trashedFolder(session.getRootNode().getNode("Trash"), name, restorePath);
  }

  private Node trashedFolder(Node trash, String name, String restorePath) throws Exception {
    return restoreLocation(folder(trash, name), restorePath, workspace());
  }

  private Node trashedFile(String name, String restorePath) throws Exception {
    return trashedFile(session.getRootNode().getNode("Trash"), name, restorePath);
  }

  private Node trashedFile(Node trash, String name, String restorePath) throws Exception {
    return restoreLocation(file(trash, name), restorePath, workspace());
  }

  private Node restoreLocation(Node item, String restorePath, String restoreWorkspace) throws Exception {
    item.addMixin("exo:restoreLocation");
    item.setProperty("exo:restorePath", restorePath);
    item.setProperty("exo:restoreWorkspace", restoreWorkspace);
    createdRoots.add(item.getPath());
    return item;
  }

  /**
   * A trash home of its own, next to the default one
   */
  private Node trashHome() throws Exception {
    Node home = session.getRootNode().addNode(tag + "bin's", "nt:unstructured");
    createdRoots.add(home.getPath());
    return home;
  }

  /**
   * The node is versionable and checked in: the repository refuses to change its properties
   */
  private Node checkedIn(Node item) throws Exception {
    item.addMixin("mix:versionable");
    session.save();
    item.checkin();
    return item;
  }

  private String restorePath(Node item) throws Exception {
    return item.getProperty("exo:restorePath").getString();
  }

  private interface ThrowingRunnable {
    void run() throws Exception;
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
