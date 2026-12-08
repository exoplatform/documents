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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.query.Query;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.commons.upgrade.UpgradePluginException;
import org.exoplatform.commons.upgrade.UpgradePluginExecutionContext;
import org.exoplatform.commons.upgrade.UpgradeProductPlugin;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.TrashStorageImpl;
import org.exoplatform.documents.storage.jcr.model.PercentFolderNameReport;
import org.exoplatform.documents.storage.jcr.model.TrashHome;
import org.exoplatform.documents.storage.jcr.model.TrashedItem;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.JCRSQLUtil;
import org.exoplatform.documents.storage.jcr.util.NodeNameUtil;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.documents.storage.jcr.webdav.listener.WebDavPathMappingUpdaterAction;
import org.exoplatform.documents.storage.jcr.webdav.storage.WebDavPathMappingStorage;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.config.RepositoryConfigurationException;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * Stores every folder whose node name is {@code %} alone as {@code %25}, as
 * folder creation does ({@link NodeNameUtil#appNodeName}), and carries the
 * rename to what refers to the folder's path: the title of the folder, the
 * restore paths of the items trashed from below it and the WebDAV path mappings
 * of the folder and of what is mapped below it.
 * <p>
 * Why: the statements built from the path of such a folder do not read the
 * folder as listed, within the reading user's rights.
 * <p>
 * The plugin selects the folders by node name through the search index, under
 * the trees the WebDAV mappings cover, and handles them in chunks. It can run
 * again: a renamed folder no longer matches, and a folder that is listed again
 * at its live path after its own rename is skipped, its name not being
 * {@code %} any more. When the parent of a folder
 * already holds a node named {@code %25}, the folder takes the first of
 * {@code % (1)}, {@code % (2)}, ... that the parent does not hold, as a WebDAV
 * create names a folder whose name is taken
 * ({@link org.exoplatform.documents.storage.jcr.webdav.plugin.PathCommandHandler#allocateTechnicalName}),
 * which is logged; its title stays {@code %}. A folder whose rename fails is
 * left as it is, logged, and makes the run end in an exception. The plugin runs
 * asynchronously, so a node created in the parent under the chosen name between
 * that check and the move makes the move or its save fail when the parent
 * refuses same-name siblings, as an {@code nt:folder} does: the folder is
 * counted as failed and retried. Under an {@code nt:unstructured} parent, which
 * allows them, the folder becomes a same-name sibling of that node, at the next
 * index. A folder whose lookup fails at its turn, or that another session removes or
 * moves between that check and the move, is counted as failed and logged, and
 * the folders after it are handled.
 * <p>
 * A folder named {@code %} found below a folder renamed in the same run is
 * handled at the path the rename gave it, whether the search lists it under its
 * old path or its new one: it does not depend on the search index having seen
 * the rename.
 * <p>
 * A run that ends in an exception is retried at the next start, whatever the
 * product version: the plugin overrides the three-argument
 * {@code shouldProceedToUpgrade} (see
 * {@link #shouldProceedToUpgrade(String, String, UpgradePluginExecutionContext)}),
 * so {@code plugin.upgrade.target.version} no longer gates it. A run that ends
 * normally is not run again, as {@code plugin.upgrade.execute.once} says.
 * <p>
 * A folder that has no title is shown under its node name, which is now
 * {@code %25} or a suffixed name: the save of the rename gives it the title
 * {@code %}.
 * <p>
 * A trashed item is restored to the exact path it was trashed from, which
 * needs that path's parent. The trashed items are the nodes under the trash
 * home that carry {@code exo:restoreLocation} and are restored into the
 * workspace of the folders. The trash home and its workspace are those
 * {@link TrashStorageImpl} is configured with
 * ({@link TrashStorageImpl#getTrashHome()},
 * {@link TrashStorageImpl#getTrashWorkspace()}); when they cannot be read,
 * {@code /Trash} in the default workspace is assumed, which is logged once.
 * <p>
 * The save of the rename gives the restore paths of the items trashed from
 * below the folder (a restore path that is the folder's old path, or starts
 * with it and a separator) the folder's new path; a sibling whose name starts
 * like the folder's is left as it is. A trashed item whose restore path cannot
 * be written keeps its folder under its old name until it can, retried at each
 * start and logged. When the trash is in another workspace than the folders,
 * the restore paths and the folder cannot share a save: the restore paths are
 * saved first, then the folder. When the folder's save fails, the restore paths
 * are given back the folder's old path in a second save of the trash, and the
 * folder is retried at the next start; if that second save fails too, which is
 * logged, those restore paths keep the path the folder was to take.
 * <p>
 * A folder named {@code %} that is in the trash is not under the trees the
 * search covers: its restore path, when it is under one of them and its node is
 * a folder, is given {@code %25} as its last segment, or the first of
 * {@code % (1)}, {@code % (2)}, ... that the parent does not hold when it holds
 * a node named {@code %25}, which is logged; trashed folders that share a
 * restore path are given the same one. So is the restore path of each item
 * trashed from inside it before it was (a restore path that starts with the
 * folder's and a separator). The pass is once per run, in one save, and gives
 * such a folder the title {@code %} when it has none, so that restoring it does
 * not bring back a folder named {@code %}, nor shows it
 * under its node name. Each trashed item is checked on its own: an item whose
 * check fails is not given a new name of its own and is logged, its restore
 * path still following a trashed folder renamed above it; the others are
 * handled, and the run fails, so that the item is checked again at the next
 * start. The trashed folders renamed and those given a suffixed name are
 * counted, and the suffixed names logged, once the save has succeeded.
 * <p>
 * Known limit: a folder named {@code %} held by a trashed folder is not renamed,
 * the search running under the two trees only; it comes back under its name
 * with the folder that holds it.
 * <p>
 * The WebDAV path mappings: {@link WebDavPathMappingUpdaterAction} refreshes
 * the moved folder's own mapping during the save, and {@link WebDavMappingsMover}
 * then rewrites the mappings below the folder, plus the folder's own if the
 * listener left it. A failed mapping update is logged: WebDAV rebuilds the
 * mappings of a node when it lists it. When the mappings storage cannot be
 * found, the mappings are not updated, which is logged once.
 */
public class PercentFolderNameUpgradePlugin extends UpgradeProductPlugin {

  /**
   * The folders handled in one session, then the search is run again
   */
  static final int                CHUNK_SIZE         = 100;

  private static final Log        LOG                = ExoLogger.getLogger(PercentFolderNameUpgradePlugin.class);

  /**
   * The folders named {@code %} under a tree. The search function
   * {@code fn:name()} reads its literal as an XML name, with ISO 9075 encoding
   * for the characters that are not one: {@code %} is written {@code _x0025_}.
   */
  private static final String     PERCENT_NAME_QUERY =
                                                     "SELECT * FROM nt:base WHERE jcr:path LIKE '%s/%%' AND fn:name() = '_x0025_'";

  /**
   * The items under the trash home
   */
  private static final String     TRASHED_QUERY      = "SELECT * FROM exo:restoreLocation WHERE jcr:path LIKE '%s/%%'";

  /**
   * Where the trash is when its configuration cannot be read
   */
  private static final String     DEFAULT_TRASH_HOME = "/Trash";

  private static final String     PERCENT_NAME       = "%";

  /**
   * The longest restore path first, so that a restore path under two folders
   * named {@code %} is given the name of the deeper one before the shallower
   * one's
   */
  private static final Comparator<String> LONGEST_FIRST =
                                                        Comparator.<String> comparingInt(String::length)
                                                                  .reversed()
                                                                  .thenComparing(Comparator.naturalOrder());

  private final RepositoryService repositoryService;

  private WebDavPathMappingStorage webDavPathMappingStorage;

  private boolean                  missingStorageLogged;

  private boolean                  missingTrashConfigurationLogged;

  public PercentFolderNameUpgradePlugin(InitParams initParams, RepositoryService repositoryService) {
    super(initParams);
    this.repositoryService = repositoryService;
  }

  /**
   * Proceeds at every start until a run has ended normally, whatever the
   * product version: the upgrade service counts a run only once
   * {@code processUpgrade} has returned, so a run that ended in an exception
   * leaves the count at 0 and is retried, at the version it failed at or at a
   * later one. This override does not call the base gates, so the version of
   * the product and {@code plugin.upgrade.target.version} no longer gate the
   * plugin; {@code plugin.upgrade.execute.once} does, through
   * {@link #isExecuteOnlyOnce()}.
   */
  @Override
  public boolean shouldProceedToUpgrade(String newVersion,
                                        String previousGroupVersion,
                                        UpgradePluginExecutionContext previousUpgradePluginExecution) {
    int executionCount = previousUpgradePluginExecution == null ? 0 : previousUpgradePluginExecution.getExecutionCount();
    return !isExecuteOnlyOnce() || executionCount == 0;
  }

  @Override
  public void processUpgrade(String oldVersion, String newVersion) {
    PercentFolderNameReport report = upgrade();
    LOG.info("Folders named '%': {}", report);
    if (report.getFailed() > 0) {
      throw new UpgradePluginException("Some steps of the upgrade of the folders named '%%' failed. They are retried at the next start, whatever the product version. Report: %s".formatted(report));
    }
  }

  /**
   * Renames the folders named {@code %}, and carries the rename to their title,
   * to the restore paths of the trashed items and to the WebDAV mappings.
   *
   * @return what was done
   */
  PercentFolderNameReport upgrade() {
    PercentFolderNameReport report = new PercentFolderNameReport();
    TrashHome trash = trashHome();
    upgradeTrashedPercentFolders(trash, report);
    Set<String> handled = new HashSet<>();
    Map<String, String> renamedFolders = new LinkedHashMap<>();
    for (String treePath : WebDavPathMappingUpdaterAction.SUPPORTED_PATHS) {
      boolean hasMore;
      do {
        hasMore = upgradeChunk(treePath, trash, handled, renamedFolders, report);
      } while (hasMore);
    }
    return report;
  }

  /**
   * Gives the restore path of each folder named {@code %} in the trash the
   * first free name as its last segment ({@link #freePath}), and the folder the
   * title {@code %} when it has none, then the restore path of each item
   * trashed from inside such a folder the same name for it, in one save
   */
  private void upgradeTrashedPercentFolders(TrashHome trash, PercentFolderNameReport report) {
    Session session = null;
    Session foldersSession = null;
    try {
      String workspace = defaultWorkspaceName();
      session = openSession(trash.workspace() == null ? workspace : trash.workspace());
      foldersSession = trash.isIn(workspace) ? session : openSession(workspace);
      List<TrashedItem> items = trashedItems(session, trash, workspace);
      Map<String, String> renamed = new TreeMap<>(LONGEST_FIRST);
      List<Map.Entry<String, String>> suffixed = new ArrayList<>();
      int given = 0;
      for (TrashedItem item : items) {
        String newRestorePath;
        try {
          newRestorePath = newRestorePath(item, foldersSession);
        } catch (Exception e) {
          report.failure();
          LOG.warn("Cannot check the trashed item restored to {}. It is given no new name of its own, the other trashed folders are handled. Retried at the next start",
                   item.restorePath(),
                   e);
          continue;
        }
        if (newRestorePath != null) {
          renamed.put(item.restorePath(), newRestorePath);
          giveTitleIfMissing(item.node());
          given++;
          if (isSuffixed(newRestorePath)) {
            suffixed.add(Map.entry(item.restorePath(), newRestorePath));
          }
        }
      }
      int rewritten = rewriteRestorePaths(items, renamed).size();
      session.save();
      report.restorePathsRewritten(rewritten);
      report.trashedFoldersRenamed(given);
      reportSuffixed(suffixed, report);
    } catch (Exception e) {
      report.failure();
      LOG.warn("Cannot give the restore paths of the trashed folders named '%' their new name. Retried at the next start", e);
    } finally {
      if (foldersSession != null && foldersSession != session) {
        foldersSession.logout();
      }
      if (session != null) {
        session.logout();
      }
    }
  }

  /**
   * The restore path a trashed item is given, for a folder restored as a folder
   * named {@code %}: its restore path ending with the first free name
   * ({@link #freePath}), which the trashed folders that share a restore path
   * share. Each item is checked on its own, so the check of one that fails
   * leaves the others to be handled.
   *
   * @return the new restore path, or null when the item is not given one
   */
  private String newRestorePath(TrashedItem item, Session foldersSession) throws RepositoryException {
    if (!isRestoredAsPercentFolder(item)) {
      return null;
    }
    return freePath(foldersSession, StringUtils.substringBeforeLast(item.restorePath(), "/"));
  }

  /**
   * Counts and logs the trashed folders given a suffixed name, once the save of
   * their restore paths has succeeded
   *
   * @param suffixed the restore path of each, and the one it is given
   */
  private void reportSuffixed(List<Map.Entry<String, String>> suffixed, PercentFolderNameReport report) {
    for (Map.Entry<String, String> restorePath : suffixed) {
      report.folderSuffixed();
      LOG.info("The trashed folder restored to {} is restored to {}: its parent already holds a node named '{}'. Its title stays '{}'",
               restorePath.getKey(),
               restorePath.getValue(),
               NodeNameUtil.appNodeName(PERCENT_NAME),
               PERCENT_NAME);
    }
  }

  /**
   * The path of the first node name the parent does not hold among
   * {@code %25}, {@code % (1)}, {@code % (2)}, ...: the names a WebDAV create
   * gives a folder named {@code %} when the name is taken
   * ({@link org.exoplatform.documents.storage.jcr.webdav.plugin.PathCommandHandler#allocateTechnicalName}).
   */
  private String freePath(Session session, String parentPath) throws RepositoryException {
    String prefix = "/".equals(parentPath) ? "" : parentPath;
    String path = prefix + "/" + NodeNameUtil.appNodeName(PERCENT_NAME);
    int counter = 1;
    while (session.itemExists(path)) {
      path = prefix + "/" + PERCENT_NAME + " (" + counter++ + ")";
    }
    return path;
  }

  private boolean isSuffixed(String path) {
    return !NodeNameUtil.appNodeName(PERCENT_NAME).equals(StringUtils.substringAfterLast(path, "/"));
  }

  private boolean isRestoredAsPercentFolder(TrashedItem item) throws RepositoryException {
    return PERCENT_NAME.equals(StringUtils.substringAfterLast(item.restorePath(), "/"))
        && WebDavPathMappingUpdaterAction.SUPPORTED_PATHS.stream()
                                                         .anyMatch(treePath -> item.restorePath().startsWith(treePath + "/"))
        && JCRDocumentsUtil.isFolder(item.node());
  }

  /**
   * @param renamedFolders the new path of each folder renamed in this run, in
   *          the order of the renames: a selected path is read through them, so
   *          that a folder listed under the old path of a folder that holds it
   *          is handled at its current path
   */
  private boolean upgradeChunk(String treePath,
                               TrashHome trash,
                               Set<String> handled,
                               Map<String, String> renamedFolders,
                               PercentFolderNameReport report) {
    Session session = null;
    Session trashSession = null;
    try {
      String workspace = defaultWorkspaceName();
      session = openSession(workspace);
      trashSession = trash.isIn(workspace) ? session : openSession(trash.workspace());
      List<String> paths = selectChunk(session, treePath, handled);
      for (String path : paths) {
        handled.add(path);
        String currentPath = currentPath(path, renamedFolders);
        String newPath = upgradeFolder(session, trashSession, trash, workspace, currentPath, report);
        if (newPath != null) {
          renamedFolders.put(currentPath, newPath);
        }
      }
      return !paths.isEmpty();
    } catch (Exception e) {
      report.failure();
      LOG.warn("Cannot select the folders named '%' under {}. Retried at the next start", treePath, e);
      return false;
    } finally {
      if (trashSession != null && trashSession != session) {
        trashSession.logout();
      }
      if (session != null) {
        session.logout();
      }
    }
  }

  private String currentPath(String path, Map<String, String> renamedFolders) {
    String currentPath = path;
    for (Map.Entry<String, String> renamed : renamedFolders.entrySet()) {
      currentPath = WebDavMappingsMover.moved(currentPath, renamed.getKey(), renamed.getValue());
    }
    return currentPath;
  }

  /**
   * The paths of the folders named {@code %} under a tree that are not handled
   * yet, at most {@link #CHUNK_SIZE}, as the search index lists them
   */
  List<String> selectChunk(Session session, String treePath, Set<String> handled) throws RepositoryException {
    List<String> paths = new ArrayList<>();
    Query query = session.getWorkspace().getQueryManager().createQuery(PERCENT_NAME_QUERY.formatted(treePath), Query.SQL);
    NodeIterator nodes = query.execute().getNodes();
    while (nodes.hasNext() && paths.size() < CHUNK_SIZE) {
      String path = nodes.nextNode().getPath();
      if (!handled.contains(path)) {
        paths.add(path);
      }
    }
    return paths;
  }

  /**
   * Renames a folder named {@code %} to the first free name
   * ({@link #freePath}), and carries the rename to its title, to the restore
   * paths of the items trashed from below it and to the WebDAV mappings
   *
   * @return the folder's new path, or null when it was not renamed
   */
  private String upgradeFolder(Session session,
                               Session trashSession,
                               TrashHome trash,
                               String workspace,
                               String path,
                               PercentFolderNameReport report) {
    String newPath = null;
    List<TrashedItem> rewritten = List.of();
    boolean restorePathsSaved = false;
    try {
      session.refresh(false);
      if (trashSession != session) {
        trashSession.refresh(false);
      }
      if (!session.itemExists(path)) {
        return null;
      }
      Node node = (Node) session.getItem(path);
      if (!PERCENT_NAME.equals(node.getName())) {
        // listed again at its live path after its own rename in this run: it is not named '%' any more
        return null;
      }
      if (!JCRDocumentsUtil.isFolder(node)) {
        return null;
      }
      newPath = freePath(session, node.getParent().getPath());
      String newName = StringUtils.substringAfterLast(newPath, "/");
      session.move(path, newPath);
      if (node.hasProperty(NodeTypeConstants.EXO_NAME)) {
        node.setProperty(NodeTypeConstants.EXO_NAME, newName);
      }
      giveTitleIfMissing(node);
      rewritten = rewriteRestorePaths(trashedItems(trashSession, trash, workspace), Map.of(path, newPath));
      if (trashSession != session) {
        trashSession.save();
        restorePathsSaved = true;
      }
      session.save();
      report.folderRenamed();
      report.restorePathsRewritten(rewritten.size());
      if (isSuffixed(newPath)) {
        report.folderSuffixed();
        LOG.info("The folder {} is renamed to {}: its parent already holds a node named '{}'. Its title stays '{}'",
                 path,
                 newPath,
                 NodeNameUtil.appNodeName(PERCENT_NAME),
                 PERCENT_NAME);
      }
      updateMappings(path, newPath, report);
      return newPath;
    } catch (Exception e) {
      report.failure();
      if (newPath == null) {
        LOG.warn("Cannot rename the folder {}. Retried at the next start", path, e);
      } else {
        LOG.warn("Cannot rename the folder {} to {}. Retried at the next start", path, newPath, e);
      }
      if (restorePathsSaved) {
        giveBackRestorePaths(trashSession, rewritten, path, newPath);
      }
      return null;
    }
  }

  /**
   * Gives back their restore path to the trashed items whose restore path was
   * saved with the new path of a folder whose own save then failed: the next
   * start may give the folder another name
   */
  private void giveBackRestorePaths(Session trashSession, List<TrashedItem> items, String path, String newPath) {
    try {
      for (TrashedItem item : items) {
        item.node().setProperty(NodeTypeConstants.RESTORE_PATH, item.restorePath());
      }
      trashSession.save();
    } catch (Exception e) {
      LOG.warn("Cannot give back the path {} to the restore paths of the items trashed from below it, which keep the path {}",
               path,
               newPath,
               e);
    }
  }

  /**
   * The Documents app shows a folder under its title, and under its node name
   * when it has none
   */
  private void giveTitleIfMissing(Node node) throws RepositoryException {
    String title = node.hasProperty(NodeTypeConstants.EXO_TITLE) ? node.getProperty(NodeTypeConstants.EXO_TITLE).getString() : null;
    if (StringUtils.isBlank(title)) {
      if (!node.isNodeType(NodeTypeConstants.EXO_RSS_ENABLE) && node.canAddMixin(NodeTypeConstants.EXO_RSS_ENABLE)) {
        node.addMixin(NodeTypeConstants.EXO_RSS_ENABLE);
      }
      node.setProperty(NodeTypeConstants.EXO_TITLE, PERCENT_NAME);
    }
  }

  /**
   * Gives the new path to the restore path of each trashed item that is an old
   * path or starts with it and a separator, in the session's pending changes.
   *
   * @param items the trashed items
   * @param moved the new path of each old path, in the order they are applied:
   *          the longest old path first
   * @return the items whose restore path was rewritten
   */
  private List<TrashedItem> rewriteRestorePaths(List<TrashedItem> items, Map<String, String> moved) throws RepositoryException {
    List<TrashedItem> rewritten = new ArrayList<>();
    for (TrashedItem item : items) {
      String movedPath = item.restorePath();
      for (Map.Entry<String, String> entry : moved.entrySet()) {
        movedPath = WebDavMappingsMover.moved(movedPath, entry.getKey(), entry.getValue());
      }
      if (!item.restorePath().equals(movedPath)) {
        item.node().setProperty(NodeTypeConstants.RESTORE_PATH, movedPath);
        rewritten.add(item);
      }
    }
    return rewritten;
  }

  /**
   * The items under the trash home that have a restore path and are restored
   * into the workspace of the folders
   */
  private List<TrashedItem> trashedItems(Session session, TrashHome trash, String workspace) throws RepositoryException {
    List<TrashedItem> items = new ArrayList<>();
    Query query = session.getWorkspace()
                         .getQueryManager()
                         .createQuery(TRASHED_QUERY.formatted(JCRSQLUtil.escapePath(trash.path())), Query.SQL);
    NodeIterator nodes = query.execute().getNodes();
    while (nodes.hasNext()) {
      Node node = nodes.nextNode();
      String restorePath = stringProperty(node, NodeTypeConstants.RESTORE_PATH);
      if (restorePath != null && workspace.equals(stringProperty(node, NodeTypeConstants.RESTORE_WORKSPACE))) {
        items.add(new TrashedItem(node, restorePath));
      }
    }
    return items;
  }

  private String stringProperty(Node node, String name) throws RepositoryException {
    return node.hasProperty(name) ? node.getProperty(name).getString() : null;
  }

  private void updateMappings(String oldPath, String newPath, PercentFolderNameReport report) {
    try {
      WebDavPathMappingStorage storage = getWebDavPathMappingStorage();
      if (storage == null) {
        if (!missingStorageLogged) {
          missingStorageLogged = true;
          LOG.warn("The WebDAV path mappings storage is not available: the mappings of the renamed folders are not updated. WebDAV rebuilds them when it lists the folders");
        }
        return;
      }
      report.mappingsRewritten(new WebDavMappingsMover(storage, oldPath, newPath).move());
    } catch (Exception e) {
      report.mappingUpdateFailure();
      LOG.warn("Cannot update the WebDAV path mappings of the folder {}, renamed to {}. WebDAV rebuilds them when it lists the folder",
               oldPath,
               newPath,
               e);
    }
  }

  private String defaultWorkspaceName() throws RepositoryException, RepositoryConfigurationException {
    return repositoryService.getDefaultRepository().getConfiguration().getDefaultWorkspaceName();
  }

  private Session openSession(String workspace) throws RepositoryException, RepositoryConfigurationException {
    ManageableRepository repository = repositoryService.getDefaultRepository();
    return repository.getSystemSession(workspace);
  }

  /**
   * The trash home and its workspace, as the trash storage is configured with
   * them. When that cannot be read, {@code /Trash} in the default workspace,
   * which is logged once.
   */
  private TrashHome trashHome() {
    TrashStorage storage = null;
    RuntimeException failure = null;
    try {
      storage = getTrashStorage();
    } catch (RuntimeException e) {
      failure = e;
    }
    if (storage instanceof TrashStorageImpl trashStorage
        && StringUtils.isNotBlank(trashStorage.getTrashHome())
        && StringUtils.isNotBlank(trashStorage.getTrashWorkspace())) {
      return new TrashHome(StringUtils.removeEnd(trashStorage.getTrashHome(), "/"), trashStorage.getTrashWorkspace());
    }
    if (!missingTrashConfigurationLogged) {
      missingTrashConfigurationLogged = true;
      LOG.warn("The trash configuration cannot be read: the trash home '{}' of the default workspace is assumed",
               DEFAULT_TRASH_HOME,
               failure);
    }
    return new TrashHome(DEFAULT_TRASH_HOME, null);
  }

  TrashStorage getTrashStorage() {
    return ExoContainerContext.getService(TrashStorage.class);
  }

  WebDavPathMappingStorage getWebDavPathMappingStorage() {
    if (webDavPathMappingStorage == null) {
      webDavPathMappingStorage = ExoContainerContext.getService(WebDavPathMappingStorage.class);
    }
    return webDavPathMappingStorage;
  }

}
