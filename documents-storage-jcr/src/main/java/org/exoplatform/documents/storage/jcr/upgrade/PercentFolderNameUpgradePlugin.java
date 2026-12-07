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

import org.exoplatform.commons.upgrade.UpgradePluginException;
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
 * Stores every folder whose node name is {@code %} alone under the node name
 * the Documents app gives such a folder, {@code %25}
 * ({@link NodeNameUtil#appNodeName}), and gives the WebDAV path mappings of the
 * folder and of what is mapped below it the folder's new JCR path
 * ({@link WebDavMappingsMover}).
 * <p>
 * Why: the statements built from the path of such a folder do not read the
 * folder as listed, within the reading user's rights.
 * <p>
 * The plugin selects the folders by node name through the search index, under
 * the trees the WebDAV mappings cover, and handles them in chunks. It can run
 * again: a renamed folder no longer matches. A folder is left as it is, and
 * logged, when its parent already holds a node named {@code %25}, and when its
 * rename fails; only the second case makes the run end in an exception, which
 * the upgrade service runs again at the next start. A failed mapping update is
 * logged: WebDAV rebuilds the mappings of a node when it lists it, as for any
 * node that was moved without them.
 */
public class PercentFolderNameUpgradePlugin extends UpgradeProductPlugin {

  private static final Log        LOG                = ExoLogger.getLogger(PercentFolderNameUpgradePlugin.class);

  /**
   * The folders handled in one session, then the search is run again
   */
  static final int                CHUNK_SIZE         = 100;

  /**
   * The folders named {@code %} under a tree. The search function
   * {@code fn:name()} reads its literal as an XML name, with ISO 9075 encoding
   * for the characters that are not one: {@code %} is written {@code _x0025_}.
   */
  private static final String     PERCENT_NAME_QUERY =
                                                     "SELECT * FROM nt:base WHERE jcr:path LIKE '%s/%%' AND fn:name() = '_x0025_'";

  private static final String     PERCENT_NAME       = "%";

  private final RepositoryService repositoryService;

  private WebDavPathMappingStorage webDavPathMappingStorage;

  public PercentFolderNameUpgradePlugin(InitParams initParams, RepositoryService repositoryService) {
    super(initParams);
    this.repositoryService = repositoryService;
  }

  @Override
  public void processUpgrade(String oldVersion, String newVersion) {
    PercentFolderNameReport report = upgrade();
    LOG.info("Folders named '%': {}", report);
    if (report.getFailed() > 0) {
      throw new UpgradePluginException("Some folders named '%%' were not renamed. They will be re-attempted next startup. Report: %s".formatted(report));
    }
  }

  /**
   * Renames the folders named {@code %} and updates the WebDAV mappings below
   * them.
   *
   * @return what was done
   */
  PercentFolderNameReport upgrade() {
    PercentFolderNameReport report = new PercentFolderNameReport();
    Set<String> handled = new HashSet<>();
    for (String treePath : WebDavPathMappingUpdaterAction.SUPPORTED_PATHS) {
      boolean hasMore;
      do {
        hasMore = upgradeChunk(treePath, handled, report);
      } while (hasMore);
    }
    return report;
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
      LOG.warn("Cannot select the folders named '%' under {}. Re-attempted next startup", treePath, e);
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
      session.save();
      report.folderRenamed();
      updateMappings(path, newPath, report);
    } catch (Exception e) {
      report.failure();
      LOG.warn("Cannot rename the folder {} to '{}'. Re-attempted next startup", path, newName, e);
    }
  }

  private void updateMappings(String oldPath, String newPath, PercentFolderNameReport report) {
    try {
      WebDavPathMappingStorage storage = getWebDavPathMappingStorage();
      if (storage == null) {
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
