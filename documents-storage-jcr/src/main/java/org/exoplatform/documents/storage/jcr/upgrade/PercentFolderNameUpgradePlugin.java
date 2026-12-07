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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
import org.exoplatform.documents.storage.jcr.model.PercentFolderNameReport;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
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
 * again: a renamed folder no longer matches. A folder is left as it is, and
 * logged, when its parent already holds a node named {@code %25}, and when its
 * rename fails; only the second case makes the run end in an exception. The
 * plugin runs asynchronously, so a folder named {@code %25} created in the
 * parent between that check and the move makes the save fail: the folder is
 * counted as failed and retried.
 * <p>
 * A run that ends in an exception is retried at the next start, whatever the
 * product version: the plugin overrides the three-argument
 * {@code shouldProceedToUpgrade} (see
 * {@link #shouldProceedToUpgrade(String, String, UpgradePluginExecutionContext)}),
 * so {@code plugin.upgrade.target.version} no longer gates it. A run that ends
 * normally is not run again, as {@code plugin.upgrade.execute.once} says.
 * <p>
 * A folder that has no title is shown under its node name, which is now
 * {@code %25}: the save of the rename gives it the title {@code %}.
 * <p>
 * A trashed item is restored to the exact path it was trashed from, which
 * needs that path's parent. The save of the rename gives the restore paths of
 * the items trashed from below the folder (a restore path that is the folder's
 * old path, or starts with it and a separator) the folder's new path; a sibling
 * whose name starts like the folder's is left as it is. A folder named
 * {@code %} that is in the trash is not under the trees the search covers: its
 * restore path, when it is under one of them, is given {@code %25} as its last
 * segment, so that restoring it does not bring back a folder named
 * {@code %}. The trashed items are the nodes that carry
 * {@code exo:restoreLocation} under the trash home ({@code /Trash}).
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
   * The items in the trash: the trash home is the one the Documents trash
   * storage is configured with, in the workspace the folders are in
   */
  private static final String     TRASHED_QUERY      = "SELECT * FROM exo:restoreLocation WHERE jcr:path LIKE '/Trash/%'";

  private static final String     PERCENT_NAME       = "%";

  private final RepositoryService repositoryService;

  private WebDavPathMappingStorage webDavPathMappingStorage;

  private boolean                  missingStorageLogged;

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
      throw new UpgradePluginException("Some folders named '%%' were not renamed. They are retried at the next start, whatever the product version. Report: %s".formatted(report));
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
    upgradeTrashedPercentFolders(report);
    Set<String> handled = new HashSet<>();
    for (String treePath : WebDavPathMappingUpdaterAction.SUPPORTED_PATHS) {
      boolean hasMore;
      do {
        hasMore = upgradeChunk(treePath, handled, report);
      } while (hasMore);
    }
    return report;
  }

  /**
   * Gives the restore path of each folder named {@code %} in the trash
   * {@code %25} as its last segment
   */
  private void upgradeTrashedPercentFolders(PercentFolderNameReport report) {
    Session session = null;
    try {
      session = openSession();
      int rewritten = 0;
      NodeIterator trashed = trashedNodes(session);
      while (trashed.hasNext()) {
        Node node = trashed.nextNode();
        String restorePath = restorePath(node);
        if (isRestoredAsPercentFolder(node, restorePath)) {
          node.setProperty(NodeTypeConstants.RESTORE_PATH,
                           StringUtils.substringBeforeLast(restorePath, "/") + "/" + NodeNameUtil.appNodeName(PERCENT_NAME));
          rewritten++;
        }
      }
      session.save();
      report.restorePathsRewritten(rewritten);
    } catch (Exception e) {
      report.failure();
      LOG.warn("Cannot give the restore paths of the trashed folders named '%' the name '{}'. Retried at the next start",
               NodeNameUtil.appNodeName(PERCENT_NAME),
               e);
    } finally {
      if (session != null) {
        session.logout();
      }
    }
  }

  private boolean isRestoredAsPercentFolder(Node trashed, String restorePath) throws RepositoryException {
    return restorePath != null
        && PERCENT_NAME.equals(StringUtils.substringAfterLast(restorePath, "/"))
        && WebDavPathMappingUpdaterAction.SUPPORTED_PATHS.stream().anyMatch(treePath -> restorePath.startsWith(treePath + "/"))
        && JCRDocumentsUtil.isFolder(trashed);
  }

  private boolean upgradeChunk(String treePath, Set<String> handled, PercentFolderNameReport report) {
    Session session = null;
    try {
      session = openSession();
      List<String> paths = selectChunk(session, treePath, handled);
      for (String path : paths) {
        handled.add(path);
        upgradeFolder(session, path, report);
      }
      return !paths.isEmpty();
    } catch (Exception e) {
      report.failure();
      LOG.warn("Cannot select the folders named '%' under {}. Retried at the next start", treePath, e);
      return false;
    } finally {
      if (session != null) {
        session.logout();
      }
    }
  }

  private List<String> selectChunk(Session session, String treePath, Set<String> handled) throws RepositoryException {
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

  private void upgradeFolder(Session session, String path, PercentFolderNameReport report) {
    String newName = NodeNameUtil.appNodeName(PERCENT_NAME);
    try {
      session.refresh(false);
      if (!session.itemExists(path)) {
        return;
      }
      Node node = (Node) session.getItem(path);
      if (!JCRDocumentsUtil.isFolder(node)) {
        return;
      }
      String parentPath = node.getParent().getPath();
      String newPath = ("/".equals(parentPath) ? "" : parentPath) + "/" + newName;
      if (session.itemExists(newPath)) {
        report.folderKeptUnderItsName();
        LOG.warn("The folder {} keeps its name: its parent already holds a node named '{}'. Rename one of them", path, newName);
        return;
      }
      session.move(path, newPath);
      if (node.hasProperty(NodeTypeConstants.EXO_NAME)) {
        node.setProperty(NodeTypeConstants.EXO_NAME, newName);
      }
      giveTitleIfMissing(node);
      int restorePaths = rewriteRestorePaths(session, path, newPath);
      session.save();
      report.folderRenamed();
      report.restorePathsRewritten(restorePaths);
      updateMappings(path, newPath, report);
    } catch (Exception e) {
      report.failure();
      LOG.warn("Cannot rename the folder {} to '{}'. Retried at the next start", path, newName, e);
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
   * Gives the new path to the restore path of each trashed item that is the
   * folder's old path or starts with it and a separator, in the session's
   * pending changes
   *
   * @return how many restore paths were rewritten
   */
  private int rewriteRestorePaths(Session session, String oldPath, String newPath) throws RepositoryException {
    int rewritten = 0;
    NodeIterator trashed = trashedNodes(session);
    while (trashed.hasNext()) {
      Node node = trashed.nextNode();
      String restorePath = restorePath(node);
      String movedPath = WebDavMappingsMover.moved(restorePath, oldPath, newPath);
      if (restorePath != null && !restorePath.equals(movedPath)) {
        node.setProperty(NodeTypeConstants.RESTORE_PATH, movedPath);
        rewritten++;
      }
    }
    return rewritten;
  }

  private NodeIterator trashedNodes(Session session) throws RepositoryException {
    return session.getWorkspace().getQueryManager().createQuery(TRASHED_QUERY, Query.SQL).execute().getNodes();
  }

  private String restorePath(Node trashed) throws RepositoryException {
    return trashed.hasProperty(NodeTypeConstants.RESTORE_PATH) ? trashed.getProperty(NodeTypeConstants.RESTORE_PATH).getString() : null;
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

  private Session openSession() throws RepositoryException, RepositoryConfigurationException {
    ManageableRepository repository = repositoryService.getDefaultRepository();
    return repository.getSystemSession(repository.getConfiguration().getDefaultWorkspaceName());
  }

  WebDavPathMappingStorage getWebDavPathMappingStorage() {
    if (webDavPathMappingStorage == null) {
      webDavPathMappingStorage = ExoContainerContext.getService(WebDavPathMappingStorage.class);
    }
    return webDavPathMappingStorage;
  }

}
