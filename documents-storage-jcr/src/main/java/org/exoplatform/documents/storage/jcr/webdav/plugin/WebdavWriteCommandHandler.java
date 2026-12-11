/**
 * Copyright (C) 2025 eXo Platform SAS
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
package org.exoplatform.documents.storage.jcr.webdav.plugin;

import static org.exoplatform.documents.storage.jcr.util.NodeTypeConstants.*;
import static org.exoplatform.documents.storage.jcr.util.Utils.encodeNodeName;
import static org.exoplatform.documents.webdav.model.constant.PropertyConstants.getStatusDescription;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.security.AccessControlException;
import java.util.*;
import java.util.Map.Entry;

import javax.jcr.*;
import javax.jcr.lock.Lock;
import javax.jcr.lock.LockException;
import javax.jcr.version.Version;
import javax.xml.namespace.QName;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.MapUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.http.HttpStatus;
import org.springframework.stereotype.Component;

import org.exoplatform.common.http.HTTPStatus;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.commons.utils.MimeTypeResolver;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.webdav.model.WebDavException;
import org.exoplatform.documents.webdav.model.WebDavItemOrder;
import org.exoplatform.documents.webdav.model.WebDavItemProperty;
import org.exoplatform.documents.webdav.model.WebDavLockResponse;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.ArrivalOrigin;
import org.exoplatform.services.cms.documents.security.ArrivalOutcome;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.config.RepositoryConfigurationException;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.NodeTypeDataManager;
import org.exoplatform.services.jcr.core.nodetype.PropertyDefinitionData;
import org.exoplatform.services.jcr.core.nodetype.PropertyDefinitionDatas;
import org.exoplatform.services.jcr.datamodel.InternalQName;
import org.exoplatform.services.jcr.datamodel.NodeData;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.utils.VersionHistoryUtils;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.jcr.impl.core.SessionImpl;
import org.exoplatform.services.jcr.impl.core.WorkspaceImpl;
import org.exoplatform.services.jcr.webdav.util.InitParamsDefaults;
import org.exoplatform.services.jcr.webdav.util.PropertyConstants;
import org.exoplatform.services.jcr.webdav.util.TextUtil;
import org.exoplatform.services.jcr.webdav.xml.WebDavNamespaceContext;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.space.model.Space;

import jakarta.annotation.PostConstruct;
import lombok.SneakyThrows;

@Component
public class WebdavWriteCommandHandler {

  protected static final Log      LOG                            = ExoLogger.getLogger(WebdavWriteCommandHandler.class);

  private static final Set<QName> READ_ONLY_PROPS                = Collections.singleton(PropertyConstants.JCR_DATA);

  private static final Set<QName> NON_REMOVING_PROPS             = new HashSet<>(Arrays.asList(PropertyConstants.CREATIONDATE,
                                                                                               PropertyConstants.DISPLAYNAME,
                                                                                               PropertyConstants.GETCONTENTLANGUAGE,
                                                                                               PropertyConstants.GETCONTENTLENGTH,
                                                                                               PropertyConstants.GETCONTENTTYPE,
                                                                                               PropertyConstants.GETLASTMODIFIED,
                                                                                               PropertyConstants.JCR_DATA));

  /** The exo namespace a client may declare for exo:permissions. */
  private static final String     EXO_NAMESPACE_URI              = "http://www.exoplatform.com/jcr/exo/1.0";

  private static final String     EXO_PREFIX                     = "exo";

  private static final String     PERMISSIONS_LOCAL_NAME         = "permissions";

  /** The properties of an exo:symlink that name its target. */
  private static final Set<String> SHORTCUT_TARGET_LOCAL_NAMES   = Set.of("uuid", "workspace", "primaryType");

  private static final String     RESOURCE_WITH_PATH_S_NOT_FOUND = "Resource with path '%s' not found";

  private static final String     RESOURCE_WITH_PATH_S_CANT_BE_WRITTEN = "Resource with path '%s' can't be written";

  private static final String     PATH_AND_NAME_PATTERN          = "%s/%s";

  private static final String     COPY_ARRIVAL_FAILED            =
                                                      "The document could not be given the access of the space it was added to";

  private static final String     COPY_NOT_NAMED                 = "The copy's name could not be written";

  private static final String     COPY_NOT_READ                  = "The copy was made but could not be read";

  private static final Context    LOCK_CONTEXT                   = Context.GLOBAL.id("WebDav");

  private static final Scope      LOCK_SCOPE                     = Scope.APPLICATION.id("WebDavLock");

  private MimeTypeResolver        mimeTypeResolver               = new MimeTypeResolver();

  private RepositoryService       repositoryService;

  private TrashStorage            trashStorage;

  private SessionProviderService  sessionProviderService;

  private SettingService          settingService;

  private PathCommandHandler      pathCommandHandler;

  public WebdavWriteCommandHandler(SessionProviderService sessionProviderService,
                                   RepositoryService repositoryService,
                                   TrashStorage trashStorage,
                                   SettingService settingService,
                                   PathCommandHandler pathCommandHandler) {
    this.sessionProviderService = sessionProviderService;
    this.repositoryService = repositoryService;
    this.trashStorage = trashStorage;
    this.settingService = settingService;
    this.pathCommandHandler = pathCommandHandler;
  }

  @PostConstruct
  public void init() {
    this.mimeTypeResolver.setDefaultMimeType(InitParamsDefaults.FILE_MIME_TYPE);
  }

  @SneakyThrows
  public void createFolder(Session session,
                           String webDavPath,
                           List<String> mixinTypes) {
    checkNotRoot(webDavPath);
    checkNotDotName(webDavPath);
    String parentJcrPath = pathCommandHandler.resolveToJcrPath(session, getParentWebDavPath(webDavPath));
    String visibleName = pathCommandHandler.getLastVisibleSegment(webDavPath);
    String technicalName = pathCommandHandler.allocateTechnicalName(session, parentJcrPath, visibleName);
    String jcrPath = String.format(PATH_AND_NAME_PATTERN, parentJcrPath, technicalName);
    Node node = addNode(session, jcrPath, NT_FOLDER);
    if (node.canAddMixin(EXO_SORTABLE)) {
      node.addMixin(EXO_SORTABLE);
    }
    node.setProperty(EXO_NAME, getNodeName(node));
    node.setProperty(EXO_TITLE, visibleName);
    pathCommandHandler.saveMapping(session, webDavPath, visibleName, node);
    addMixins(node, mixinTypes);
    session.save();
  }

  @SneakyThrows
  public void saveFile(Session session,
                       String webDavPath,
                       String mediaType,
                       List<String> mixinTypes,
                       InputStream inputStream) {
    checkNotRoot(webDavPath);
    checkNotDotName(webDavPath);
    String jcrPath = null;
    Node node = null;
    try {
      jcrPath = pathCommandHandler.resolveToJcrPath(session, webDavPath);
    } catch (WebDavException e) {
      String parentJcrPath = pathCommandHandler.resolveToJcrPath(session, getParentWebDavPath(webDavPath));
      String visibleName = pathCommandHandler.getLastVisibleSegment(webDavPath);
      String technicalName = pathCommandHandler.allocateTechnicalName(session, parentJcrPath, visibleName);
      jcrPath = String.format(PATH_AND_NAME_PATTERN, parentJcrPath, technicalName);
    }
    if (session.itemExists(jcrPath)) {
      Node existingNode = (Node) session.getItem(jcrPath);
      String existingNodeWebDavPath = pathCommandHandler.getOrCreateWebDavPath(existingNode);
      if (StringUtils.equals(pathCommandHandler.decodeUrlString(existingNodeWebDavPath),
                             webDavPath)) {
        node = existingNode;
      } else {
        String parentJcrPath = pathCommandHandler.resolveToJcrPath(session, getParentWebDavPath(webDavPath));
        String visibleName = pathCommandHandler.getLastVisibleSegment(webDavPath);
        String technicalName = pathCommandHandler.allocateTechnicalName(session, parentJcrPath, visibleName);
        jcrPath = String.format(PATH_AND_NAME_PATTERN, parentJcrPath, technicalName);
      }
    }
    Calendar now = Calendar.getInstance();
    if (node == null) {
      node = addNode(session, jcrPath, NT_FILE);
      if (!node.hasNode(JCR_CONTENT)) {
        Node content = node.addNode(JCR_CONTENT, NT_RESOURCE);
        content.setProperty(JCR_LAST_MODIFIED, now);
      }
      if (node.canAddMixin(VersionHistoryUtils.MIX_VERSIONABLE)) {
        node.addMixin(VersionHistoryUtils.MIX_VERSIONABLE);
      }
      if (node.canAddMixin(EXO_SORTABLE)) {
        node.addMixin(EXO_SORTABLE);
      }
      String visibleName = pathCommandHandler.getLastVisibleSegment(webDavPath);
      node.setProperty(EXO_NAME, getNodeName(node));
      node.setProperty(EXO_TITLE, visibleName);
      pathCommandHandler.saveMapping(session, webDavPath, visibleName, node);
    } else {
      checkCanWrite(node, webDavPath);
      forceUnlock(node);
      VersionHistoryUtils.createVersion(node);
    }
    updateContent(node, mediaType, inputStream);
    addMixins(node, mixinTypes);
    session.save();
  }

  @SneakyThrows
  public Map<String, Collection<WebDavItemProperty>> saveProperties(Session session, // NOSONAR
                                                                    String webDavPath,
                                                                    List<WebDavItemProperty> propertiesToSave,
                                                                    List<WebDavItemProperty> propertiesToRemove) throws WebDavException {
    checkNotReadOnly(webDavPath);
    String jcrPath = pathCommandHandler.resolveToJcrPath(session, webDavPath);
    checkResourceExists(session, jcrPath);
    Node node = (Node) session.getItem(jcrPath);
    Map<String, Collection<WebDavItemProperty>> result = new HashMap<>();
    for (int i = 0; i < propertiesToSave.size(); i++) {
      WebDavItemProperty property = propertiesToSave.get(i);
      String statname = getStatusDescription(HTTPStatus.OK);
      try {
        if (property.getStringName().equals(JCR_CONTENT)) {
          for (WebDavItemProperty child : property.getChildren()) {
            if (child.getChildren().isEmpty()) {
              if (node.isNodeType(MIX_VERSIONABLE) && !node.isCheckedOut()) {
                node.checkout();
                node.save();
              }
              Node content = node.getNode(JCR_CONTENT);
              statname = setProperty(content, child);
              Collection<WebDavItemProperty> propSet = result.computeIfAbsent(statname, k -> new HashSet<>());
              WebDavItemProperty jcrContentProp = new WebDavItemProperty(PropertyConstants.JCR_CONTENT);
              jcrContentProp.addChild(new WebDavItemProperty(child.getName()));
              propSet.add(jcrContentProp);
            }
          }
        } else {
          statname = setProperty(node, property);
          Collection<WebDavItemProperty> propSet = result.computeIfAbsent(statname, k -> new HashSet<>());
          propSet.add(new WebDavItemProperty(property.getName()));
        }
      } catch (RepositoryException e) {
        statname = getStatusDescription(HTTPStatus.CONFLICT);
        Collection<WebDavItemProperty> propSet = result.computeIfAbsent(statname, k -> new HashSet<>());
        propSet.add(new WebDavItemProperty(property.getName()));
      }
    }

    for (int i = 0; i < propertiesToRemove.size(); i++) {
      WebDavItemProperty removeProperty = propertiesToRemove.get(i);

      if (NON_REMOVING_PROPS.contains(removeProperty.getName())
          || isAccessList(removeProperty.getName())
          || isShortcutTarget(node, removeProperty.getName())) {
        String statname = getStatusDescription(HTTPStatus.CONFLICT);
        Collection<WebDavItemProperty> propSet = result.computeIfAbsent(statname, k -> new HashSet<>());
        propSet.add(new WebDavItemProperty(removeProperty.getName()));
      } else if (removeProperty.getStringName().equals(JCR_CONTENT)) {
        for (WebDavItemProperty child : removeProperty.getChildren()) {
          Node content = node.getNode(JCR_CONTENT);
          String statname = removeProperty(content, child);
          Collection<WebDavItemProperty> propSet = result.computeIfAbsent(statname, k -> new HashSet<>());
          WebDavItemProperty jcrContentProp = new WebDavItemProperty(new QName(JCR_CONTENT));
          jcrContentProp.addChild(new WebDavItemProperty(child.getName()));
          propSet.add(jcrContentProp);
        }
      } else {
        String statname = removeProperty(node, removeProperty);
        Collection<WebDavItemProperty> propSet = result.computeIfAbsent(statname, k -> new HashSet<>());
        propSet.add(new WebDavItemProperty(removeProperty.getName()));
      }
    }
    return result;
  }

  @SneakyThrows
  public void delete(Session session,
                     String webDavPath) throws WebDavException {
    checkNotReadOnly(webDavPath);
    String jcrPath = pathCommandHandler.resolveToJcrPath(session, webDavPath);
    checkResourceExists(session, jcrPath);

    Node node = (Node) session.getItem(jcrPath);
    if (canRemoveNode(node)) {
      checkNoDescendantLockedByOther(node);
      forceUnlock(node);
      SessionProvider sessionProvider = new SessionProvider(((SessionImpl) session).getUserState());
      try {
        trashStorage.moveToTrash(node, sessionProvider, session.getUserID());
      } finally {
        sessionProvider.close();
      }
      pathCommandHandler.deleteMapping(jcrPath);
    } else {
      throw new WebDavException(HttpStatus.SC_FORBIDDEN, String.format("Resource with path '%s' can't be removed", webDavPath));
    }
    session.save();
  }

  @SneakyThrows
  public boolean move(Session session,
                      String webDavSourcePath,
                      String webDavTargetPath,
                      boolean overwrite) throws WebDavException {
    checkNotReadOnly(webDavSourcePath);
    checkNotRoot(webDavTargetPath);
    String sourceJcrPath = pathCommandHandler.resolveToJcrPath(session, webDavSourcePath);
    String targetParentJcrPath = pathCommandHandler.resolveToJcrPath(session, getParentWebDavPath(webDavTargetPath));
    String targetVisibleName = pathCommandHandler.getLastVisibleSegment(webDavTargetPath);
    checkResourceExists(session, sourceJcrPath);
    checkCanWriteTarget(session, sourceJcrPath, targetParentJcrPath, webDavTargetPath, true);
    checkTargetNameIsStorable(session, targetVisibleName, webDavTargetPath);
    // A source locked by another user, or a folder holding a document locked by
    // another user, is refused before an existing target is sent to the trash
    Node sourceNode = (Node) session.getItem(sourceJcrPath);
    checkLockedByCaller(sourceNode);
    checkNoDescendantLockedByOther(sourceNode);
    boolean itemExists = removeExistingTarget(session, sourceJcrPath, targetParentJcrPath, webDavTargetPath, overwrite);
    String targetTechnicalName = pathCommandHandler.allocateTechnicalName(session, targetParentJcrPath, targetVisibleName);
    String targetJcrPath = String.format(PATH_AND_NAME_PATTERN, targetParentJcrPath, targetTechnicalName);
    forceUnlock((Node) session.getItem(sourceJcrPath));
    session.move(sourceJcrPath, targetJcrPath);
    Node targetNode = (Node) session.getItem(targetJcrPath);
    // written with the move, in its one save: a node arriving in a space's
    // drive loses its creator's entry once the move has committed, which
    // would refuse a write made after it to a mover who created the node
    if (targetNode.isNodeType(EXO_SORTABLE)) {
      targetNode.setProperty(EXO_NAME, getNodeName(targetNode));
      targetNode.setProperty(EXO_TITLE, targetVisibleName);
    }
    session.save();
    pathCommandHandler.deleteMapping(sourceJcrPath);
    pathCommandHandler.saveMapping(session, webDavTargetPath, targetVisibleName, targetNode);
    session.save();
    return itemExists;
  }

  @SneakyThrows
  public void copy(Session session,
                   String webDavSourcePath,
                   String webDavTargetPath,
                   boolean overwrite,
                   boolean removeDestination) throws WebDavException {
    checkNotRoot(webDavSourcePath);
    checkNotRoot(webDavTargetPath);
    String sourceJcrPath = pathCommandHandler.resolveToJcrPath(session, webDavSourcePath);
    String targetParentJcrPath = pathCommandHandler.resolveToJcrPath(session, getParentWebDavPath(webDavTargetPath));
    String targetVisibleName = pathCommandHandler.getLastVisibleSegment(webDavTargetPath);
    checkResourceExists(session, sourceJcrPath);
    // the path the repository reports, read before anything is written, an
    // existing target's removal included: the resolved one may still carry
    // segments it normalises, such as '..'
    String sourcePath = ((Node) session.getItem(sourceJcrPath)).getPath();
    checkCanWriteTarget(session, sourceJcrPath, targetParentJcrPath, webDavTargetPath, false);
    checkTargetNameIsStorable(session, targetVisibleName, webDavTargetPath);
    boolean replaced = removeExistingTarget(session,
                                            sourceJcrPath,
                                            targetParentJcrPath,
                                            webDavTargetPath,
                                            overwrite || removeDestination);
    String targetTechnicalName = pathCommandHandler.allocateTechnicalName(session, targetParentJcrPath, targetVisibleName);
    String targetJcrPath = String.format(PATH_AND_NAME_PATTERN, targetParentJcrPath, targetTechnicalName);
    Workspace workspace = session.getWorkspace();
    workspace.copy(sourceJcrPath, targetJcrPath);
    String copyId;
    boolean namesWritten;
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      Session systemSession = systemProvider.getSession(workspace.getName(), repositoryService.getCurrentRepository());
      Node copy = (Node) systemSession.getItem(targetJcrPath);
      copyId = ((ExtendedNode) copy).getIdentifier();
      namesWritten = writeCopyNames(systemSession, copy, copyId, webDavTargetPath, targetVisibleName);
    } catch (RepositoryException e) {
      // not identified, so never deleted by its path, which may name another node by now: a known limit, as the
      // ecms WebDAV's copy that it cannot identify
      LOG.error("Copy added at {} could not be read: it keeps its source's access lists", targetJcrPath, e);
      throw new WebDavException(HttpStatus.SC_INTERNAL_SERVER_ERROR, COPY_NOT_READ);
    } finally {
      systemProvider.close();
    }
    // the identity the copy ran under: the arrival merges the space's entries only into what it could read
    ArrivalOrigin origin = ArrivalOrigin.of(((SessionImpl) session).getUserState().getIdentity(), workspace.getName(), sourcePath);
    if (!handleCopyArrival(workspace.getName(), origin, targetJcrPath, copyId, !replaced, namesWritten)) {
      throw new WebDavException(HttpStatus.SC_INTERNAL_SERVER_ERROR, COPY_ARRIVAL_FAILED);
    }
    if (!namesWritten) {
      throw new WebDavException(HttpStatus.SC_INTERNAL_SERVER_ERROR, COPY_NOT_NAMED);
    }
  }

  /**
   * Writes the copy's name, title and mapping through a system session, for
   * the copier, who chose them: the copy keeps its source's lists and owner
   * (<code>workspace.copy</code>), which may refuse that write to a copier who
   * no longer owns the source. Bounded to those three, on the node the copy
   * just added, at a destination the precheck accepted. A failed save's
   * changes are discarded.
   *
   * @return true when they are written
   */
  private boolean writeCopyNames(Session systemSession, Node copy, String copyId, String webDavTargetPath, String visibleName) {
    try {
      if (copy.isNodeType(EXO_SORTABLE)) {
        copy.setProperty(EXO_NAME, getNodeName(copy));
        copy.setProperty(EXO_TITLE, visibleName);
      }
      pathCommandHandler.saveMapping(systemSession, webDavTargetPath, visibleName, copy);
      systemSession.save();
      return true;
    } catch (Exception e) {
      LOG.error("Copy {} added at {}: its name, title and mapping could not be written", copyId, webDavTargetPath, e);
      try {
        systemSession.refresh(false);
      } catch (RepositoryException refreshException) {
        LOG.debug("The changes of the failed save could not be discarded", refreshException);
      }
      return false;
    }
  }

  /**
   * Runs the arrival on a copy that lands in a space's drive from outside it,
   * compared by path segments, nothing read otherwise: the copy keeps its
   * source's lists and owner (55581 #28c). When the copy's names could not be
   * written, a copy made onto a free name is deleted, and the arrival runs on
   * a copy kept over a replaced file, or whose deletion failed. When the
   * arrival fails on any node, or cannot be decided, its space or its read
   * failing, a copy made onto a free name is deleted through a system
   * session; one made over an existing file, which the Overwrite step sent to
   * the trash, is kept, so the user keeps a file, its failed nodes keeping
   * their creator's entry and recorded for the retry, as a copy whose
   * deletion fails is. Each node takes the space's entries only when its
   * copier could read it at its source, the others keeping their lists
   * without their owner's entries.
   *
   * @param origin the copier and the source's workspace and path, which the
   *          records of a failure keep for the retry
   * @return false when the arrival failed or could not be decided; a copy
   *         whose names could not be written fails the COPY on its own
   */
  private boolean handleCopyArrival(String workspace,
                                    ArrivalOrigin origin,
                                    String copyPath,
                                    String copyId,
                                    boolean deletable,
                                    boolean namesWritten) {
    boolean deletableNow = deletable;
    if (!namesWritten && deletable) {
      if (deleteCopy(workspace, copyId)) {
        LOG.error("Copy {} deleted: its name, title and mapping could not be written", copyId);
        return true;
      }
      deletableNow = false;
    }
    String sourcePath = origin.path();
    String drive = getDocumentSpaceGuard().getDriveRootOf(copyPath);
    if (drive == null || sourcePath.equals(drive) || sourcePath.startsWith(drive + "/")) {
      return true;
    }
    String folderId = null;
    Space space;
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedSession systemSession = (ExtendedSession) systemProvider.getSession(workspace,
                                                                                  repositoryService.getCurrentRepository());
      Node folder = systemSession.getNodeByIdentifier(copyId).getParent();
      folderId = ((ExtendedNode) folder).getIdentifier();
      space = getDocumentArrival().getArrivalSpace(sourcePath, folder);
    } catch (Exception e) {
      LOG.error("Copy {}: whether it arrives in a space could not be read", copyId, e);
      if (deletableNow && deleteCopy(workspace, copyId)) {
        LOG.error("Copy {} deleted: whether it arrives in a space could not be read", copyId);
      } else {
        getArrivalFailureRecorder().record(ArrivalFailureRecord.arrival(copyId, workspace, drive, folderId, null, origin));
      }
      return false;
    } finally {
      systemProvider.close();
    }
    if (space == null) {
      return true;
    }
    ArrivalOutcome outcome = getDocumentArrival().arrive(workspace, copyId, space, origin);
    if (outcome.isComplete()) {
      return true;
    }
    if (!deletable) {
      LOG.error("Copy {} kept, over the file it replaced, though its arrival failed on nodes {}", copyId, outcome.getFailedNodeIds());
    } else if (!deletableNow) {
      LOG.error("Copy {} kept, its deletion having failed, though its arrival failed on nodes {}",
                copyId,
                outcome.getFailedNodeIds());
    } else if (deleteCopy(workspace, copyId)) {
      LOG.error("Copy {} deleted after its arrival failed on nodes {}, undoing {} creator entry removals",
                copyId,
                outcome.getFailedNodeIds(),
                outcome.getRemovals());
    } else {
      LOG.error("Copy {}, whose arrival failed on nodes {}, keeps what the arrival left", copyId, outcome.getFailedNodeIds());
      getArrivalFailureRecorder().record(ArrivalFailureRecord.arrival(copyId, workspace, drive, folderId, null, origin));
    }
    return false;
  }

  /**
   * Deletes a copy by its id, through a system session
   *
   * @return true when it is deleted
   */
  private boolean deleteCopy(String workspace, String copyId) {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedSession systemSession = (ExtendedSession) systemProvider.getSession(workspace,
                                                                                  repositoryService.getCurrentRepository());
      systemSession.getNodeByIdentifier(copyId).remove();
      systemSession.save();
      return true;
    } catch (Exception e) {
      LOG.error("Copy {} could not be deleted", copyId, e);
      return false;
    } finally {
      systemProvider.close();
    }
  }

  @SneakyThrows
  public void enableVersioning(Session session,
                               String webDavPath) {
    checkNotReadOnly(webDavPath);
    String jcrPath = pathCommandHandler.resolveToJcrPath(session, webDavPath);
    checkResourceExists(session, jcrPath);
    Node node = (Node) session.getItem(jcrPath);
    checkCanWrite(node, webDavPath);
    forceUnlock(node);
    if (!node.isNodeType(MIX_VERSIONABLE)) {
      node.addMixin(MIX_VERSIONABLE);
      session.save();
    }
  }

  @SneakyThrows
  public void checkin(Session session,
                      String webDavPath) {
    checkNotReadOnly(webDavPath);
    String jcrPath = pathCommandHandler.resolveToJcrPath(session, webDavPath);
    checkResourceExists(session, jcrPath);
    Node node = session.getRootNode().getNode(TextUtil.relativizePath(jcrPath));
    checkCanWrite(node, webDavPath);
    forceUnlock(node);
    node.checkin();
  }

  @SneakyThrows
  public void checkout(Session session,
                       String webDavPath) throws WebDavException {
    checkNotReadOnly(webDavPath);
    String jcrPath = pathCommandHandler.resolveToJcrPath(session, webDavPath);
    checkResourceExists(session, jcrPath);
    Node node = session.getRootNode().getNode(TextUtil.relativizePath(jcrPath));
    node.checkout();
  }

  @SneakyThrows
  public void uncheckout(Session session,
                         String webDavPath) throws WebDavException {
    checkNotReadOnly(webDavPath);
    String jcrPath = pathCommandHandler.resolveToJcrPath(session, webDavPath);
    checkResourceExists(session, jcrPath);
    Node node = session.getRootNode().getNode(TextUtil.relativizePath(jcrPath));
    Version restoreVersion = node.getBaseVersion();
    // The restore brings back the version's content, but the document and the
    // nodes below it keep the access lists they have now
    Map<String, String[]> ownPermissions = JCRDocumentsUtil.getOwnPermissions(node);
    Map<String, Map<String, String[]>> descendantsPermissions = JCRDocumentsUtil.getDescendantsOwnPermissions(node);
    // The drive the document lies in by its own path, read before the restore,
    // which a put-back failure names: such a failure is recorded for the retry
    // in a space drive, or with no drive when that drive cannot be read
    String drive = null;
    boolean recordsFailure = true;
    try {
      drive = getDocumentSpaceGuard().getStoredDriveRoot(node);
      recordsFailure = drive != null;
    } catch (RepositoryException | RuntimeException e) {
      LOG.debug("The drive of {} could not be read", jcrPath, e);
    }
    node.restore(restoreVersion, true);
    keepAccessLists(session, node, ownPermissions, descendantsPermissions, recordsFailure, drive);
  }

  /**
   * Puts back the access lists read before a restore, through a system
   * session. The restored document is checked in: it is checked out, and
   * checked in again, only when the private-access mixin has to be added or
   * removed on it or on a node below it, which a checked-in node refuses. A
   * failure is rethrown, and recorded for the retry when told to.
   */
  @SneakyThrows
  private void keepAccessLists(Session session,
                               Node node,
                               Map<String, String[]> ownPermissions,
                               Map<String, Map<String, String[]>> descendantsPermissions,
                               boolean recordsFailure,
                               String drive) {
    String uuid = node.getUUID();
    String workspace = session.getWorkspace().getName();
    try {
      ManageableRepository repository = repositoryService.getDefaultRepository();
      // The restore changed the mixins that the user's session still holds
      boolean mixinChange = JCRDocumentsUtil.needsMixinChange(repository,
                                                              workspace,
                                                              uuid,
                                                              ownPermissions,
                                                              descendantsPermissions);
      session.refresh(false);
      if (mixinChange) {
        node.checkout();
      }
      JCRDocumentsUtil.putBackOwnPermissions(repository, workspace, uuid, ownPermissions, descendantsPermissions);
      if (mixinChange) {
        session.refresh(false);
        node.checkin();
      }
    } catch (RepositoryException | RepositoryConfigurationException | RuntimeException e) {
      LOG.error("Checkout of document {} cancelled, but its access list could not be kept: check its access", uuid, e);
      if (recordsFailure) {
        JCRDocumentsUtil.recordFailedPutBack(getArrivalFailureRecorder(),
                                             getDocumentSpaceGuard(),
                                             repositoryService,
                                             workspace,
                                             uuid,
                                             drive,
                                             ownPermissions);
      }
      throw e;
    }
  }

  /**
   * @return the helper handing a document that arrives in a space's drive the
   *         space's access
   */
  protected DocumentArrival getDocumentArrival() {
    return DocumentArrival.getInstance();
  }

  /**
   * @return the recorder of the failures the retry finishes
   */
  protected ArrivalFailureRecorder getArrivalFailureRecorder() {
    return ArrivalFailureRecorder.getInstance();
  }

  /**
   * @return the guard deciding whether a document's space lets a user change
   *         its access list
   */
  protected DocumentSpaceGuard getDocumentSpaceGuard() {
    return DocumentSpaceGuard.getInstance();
  }

  /**
   * exo:permissions is the access list: never written through a PROPPATCH,
   * whatever the namespace spelling the client uses.
   */
  private static boolean isAccessList(QName name) {
    return name != null && PERMISSIONS_LOCAL_NAME.equals(name.getLocalPart()) && isExoName(name);
  }

  /**
   * Whether a property write would repoint a shortcut: the target of an
   * exo:symlink is named by its exo:uuid, exo:workspace and exo:primaryType,
   * which its node type leaves writable. A shortcut is pointed at its target
   * where it is created, which decides whether that document may be linked
   * there; a property write never repoints it. A node whose type cannot be
   * read is taken for a shortcut.
   */
  private static boolean isShortcutTarget(Node node, QName name) {
    if (name == null || !SHORTCUT_TARGET_LOCAL_NAMES.contains(name.getLocalPart()) || !isExoName(name)) {
      return false;
    }
    try {
      return node.isNodeType(EXO_SYMLINK);
    } catch (RepositoryException e) {
      LOG.debug("The node type of a WebDAV property write could not be read: the write is refused", e);
      return true;
    }
  }

  private static boolean isExoName(QName name) {
    return EXO_PREFIX.equals(name.getPrefix())
           || EXO_NAMESPACE_URI.equals(name.getNamespaceURI())
           || (EXO_PREFIX + ":").equals(name.getNamespaceURI());
  }

  @SneakyThrows
  public WebDavLockResponse lock(Session session,
                                 String webDavPath,
                                 int depth,
                                 int lockTimeout,
                                 boolean bodyIsEmpty,
                                 String username) {
    checkNotReadOnly(webDavPath);
    String jcrPath = pathCommandHandler.resolveToJcrPath(session, webDavPath);
    checkResourceExists(session, jcrPath);
    Node node = (Node) session.getItem(jcrPath);
    if (!node.isNodeType(MIX_LOCKABLE) && node.canAddMixin(MIX_LOCKABLE)) {
      node.addMixin(MIX_LOCKABLE);
      session.save();
    }

    Lock lock;
    if (node.isLocked()) {
      lock = node.getLock();

      String lockOwner = lock.getLockOwner();
      if (StringUtils.equals(lockOwner, username)) {
        lock.refresh();
      } else {
        throw new WebDavException(HttpStatus.SC_LOCKED,
                                  String.format("Resource with path '%s' is already locked by a different owner %s",
                                                jcrPath,
                                                lockOwner));
      }
    } else {
      lock = node.lock(depth > 1, false);
    }
    saveLockTimeout(jcrPath, lockTimeout);
    return new WebDavLockResponse(lock.getLockToken(), username);
  }

  @SneakyThrows
  public void unlock(Session session, String webDavPath, List<String> lockTokens) {
    checkNotReadOnly(webDavPath);
    String jcrPath = pathCommandHandler.resolveToJcrPath(session, webDavPath);
    checkResourceExists(session, jcrPath);
    try {
      unlockNode(session, jcrPath);
    } catch (Exception e) {
      if (CollectionUtils.isNotEmpty(lockTokens)) {
        lockTokens.forEach(t -> unlockNode(session, jcrPath, t));
      }
    }
  }

  @SneakyThrows
  public void unlockNode(Session session, String jcrPath) {
    if (session.itemExists(jcrPath)) {
      Node node = (Node) session.getItem(jcrPath);
      if (node.isLocked()) {
        node.unlock();
        session.save();
      }
    }
    removeLockTimeout(jcrPath);
  }

  @SneakyThrows
  public boolean order(Session session, // NOSONAR
                       String webDavPath,
                       List<WebDavItemOrder> members) throws WebDavException {
    checkNotReadOnly(webDavPath);
    String jcrPath = pathCommandHandler.resolveToJcrPath(session, webDavPath);
    checkResourceExists(session, jcrPath);
    Node node = (Node) session.getItem(jcrPath);

    for (int i = 0; i < members.size(); i++) {
      WebDavItemOrder member = members.get(i);
      int status;
      try {
        if (node.hasNode(member.getSegment())) {
          if (new QName("DAV:", "last").equals(member.getPosition())) {
            status = HTTPStatus.OK;
          } else {
            String positionedNodeName = getPositionnedNode(node, member);
            if (positionedNodeName != null) {
              session.refresh(false);
              node.orderBefore(member.getSegment(), positionedNodeName);
              session.save();
              status = HTTPStatus.OK;
            } else {
              status = HTTPStatus.NOT_FOUND;
            }
          }
        } else {
          status = HTTPStatus.NOT_FOUND;
        }
      } catch (LockException e) {
        status = HTTPStatus.LOCKED;
      } catch (PathNotFoundException e) {
        status = HTTPStatus.NOT_FOUND;
      } catch (AccessDeniedException e) {
        status = HTTPStatus.FORBIDDEN;
      } catch (RepositoryException e) {
        status = HTTPStatus.INTERNAL_ERROR;
        LOG.warn("Error while ordering member '{}' inside path '{}'. Continue ordering other items.", member, e);
      }
      member.setStatus(status);
    }
    return members.stream().allMatch(m -> m.getStatus() == HTTPStatus.OK);
  }

  @SneakyThrows
  public void removeLockTimeout(String path) {
    settingService.remove(LOCK_CONTEXT, LOCK_SCOPE, path);
  }

  public void saveLockTimeout(String path, long lockTimeout) {
    settingService.set(LOCK_CONTEXT,
                       LOCK_SCOPE,
                       path,
                       SettingValue.create(String.valueOf(System.currentTimeMillis() + lockTimeout * 1000)));
  }

  public List<String> getOutdatedLockedNodePaths() {
    Map<Scope, Map<String, SettingValue<String>>> settings = settingService.getSettingsByContext(LOCK_CONTEXT);
    Map<String, SettingValue<String>> locks = MapUtils.isEmpty(settings) ? Collections.emptyMap() : settings.get(LOCK_SCOPE);
    if (MapUtils.isNotEmpty(locks)) {
      return locks.entrySet()
                  .stream()
                  .filter(e -> Long.parseLong(e.getValue().getValue()) < System.currentTimeMillis())
                  .map(Entry::getKey)
                  .toList();
    } else {
      return Collections.emptyList();
    }
  }

  private void checkNotReadOnly(String webDavPath) throws WebDavException {
    checkNotRoot(webDavPath);
    checkNotIdentityRoot(webDavPath);
  }

  private void checkNotRoot(String webDavPath) throws WebDavException {
    if (StringUtils.isBlank(webDavPath) || "/".equals(webDavPath)) {
      throw new WebDavException(HttpStatus.SC_FORBIDDEN,
                                String.format("Resource with path '%s' is in ReadOnly state",
                                              webDavPath));
    }
  }

  private void checkNotDotName(String webDavPath) throws WebDavException {
    if (isDotName(pathCommandHandler.getLastVisibleSegment(webDavPath))) {
      throw new WebDavException(HttpStatus.SC_FORBIDDEN,
                                String.format(RESOURCE_WITH_PATH_S_CANT_BE_WRITTEN, webDavPath));
    }
  }

  private static boolean isDotName(String name) {
    String strippedName = StringUtils.strip(name);
    return ".".equals(strippedName) || "..".equals(strippedName);
  }

  private void checkNotIdentityRoot(String webDavPath) throws WebDavException {
    if (pathCommandHandler.isIdentityRootWebDavPath(webDavPath)) {
      throw new WebDavException(HttpStatus.SC_FORBIDDEN,
                                String.format("Resource with path '%s' is in ReadOnly state",
                                              webDavPath));
    }
  }

  private void checkResourceExists(Session session, String jcrPath) throws RepositoryException, WebDavException {
    if (!session.itemExists(jcrPath)) {
      throw new WebDavException(HttpStatus.SC_NOT_FOUND, String.format(RESOURCE_WITH_PATH_S_NOT_FOUND, jcrPath));
    }
  }

  @SneakyThrows
  private void updateContent(Node node,
                             String mediaType,
                             InputStream inputStream) throws RepositoryException {
    String path = node.getPath();
    Node content = node.getNode(JCR_CONTENT);
    String encoding = null;
    if (StringUtils.contains(mediaType, ";")) {
      String[] mediaTypeParts = mediaType.split(";");
      encoding = mediaTypeParts[1].replace("charset", "")
                                  .replace("=", "")
                                  .replace("\"", "")
                                  .toUpperCase()
                                  .trim();
      mediaType = mediaTypeParts[0].trim();
    }
    String resolvedMimeType = mimeTypeResolver.getMimeType(getVisibleNodeName(node));
    if (StringUtils.isNotBlank(resolvedMimeType)
        && !StringUtils.equals(resolvedMimeType, mimeTypeResolver.getDefaultMimeType())) {
      handleJcrOperation(() -> content.setProperty(JCR_MIME_TYPE, resolvedMimeType), path);
    } else {
      String mediaTypeConstant = StringUtils.firstNonBlank(mediaType, mimeTypeResolver.getDefaultMimeType());
      handleJcrOperation(() -> content.setProperty(JCR_MIME_TYPE, mediaTypeConstant), path);
    }
    if (StringUtils.isNotBlank(encoding)) {
      String encodingConstant = encoding;
      handleJcrOperation(() -> content.setProperty(JCR_ENCODING, encodingConstant), path);
    }
    handleJcrOperation(() -> content.setProperty(JCR_LAST_MODIFIED, Calendar.getInstance()), path);
    ByteArrayInputStream byteArrayInputStream = new ByteArrayInputStream(IOUtils.toByteArray(inputStream));
    handleJcrOperation(() -> content.setProperty(JCR_DATA, byteArrayInputStream), path);
  }

  @SneakyThrows
  private Node addNode(Session session, String jcrPath, String nodeType) {
    List<String> pathParts = Arrays.stream(jcrPath.split("/")).filter(StringUtils::isNotBlank).toList();
    String name = pathParts.getLast();
    String parentPath = StringUtils.join(pathParts.subList(0, pathParts.size() - 1), "/");
    return ((Node) session.getItem("/" + parentPath)).addNode(encodeNodeName(name), nodeType);
  }

  @SneakyThrows
  private void addMixins(Node node, List<String> mixinTypes) {
    if (CollectionUtils.isNotEmpty(mixinTypes)) {
      for (int i = 0; i < mixinTypes.size(); i++) {
        String mixinType = mixinTypes.get(i);
        if (node.canAddMixin(mixinType)) {
          node.addMixin(mixinType);
        } else {
          LOG.warn("Can't add mixin '{}' in node '{}'. Ignore it.", mixinType, node.getPath());
        }
      }
    }
  }

  @SneakyThrows
  private String getPositionnedNode(Node node, WebDavItemOrder member) {
    NodeIterator nodeIter = node.getNodes();
    Node previousNode = null;
    while (nodeIter.hasNext()) {
      Node currentNode = nodeIter.nextNode();
      if (new QName("DAV:", "first").equals(member.getPosition())) {
        return getVisibleNodeName(currentNode);
      } else if (new QName("DAV:", "before").equals(member.getPosition())
                 && previousNode != null
                 && getVisibleNodeName(currentNode).equals(member.getPositionSegment())) {
        return getVisibleNodeName(previousNode);
      } else if (new QName("DAV:", "after").equals(member.getPosition())
                 && getVisibleNodeName(currentNode).equals(member.getPositionSegment())
                 && nodeIter.hasNext()) {
        return nodeIter.nextNode().getName();
      }
      previousNode = currentNode;
    }
    return null;
  }

  private String setProperty(Node node, WebDavItemProperty property) {
    String propertyName = WebDavNamespaceContext.createName(property.getName());
    if (READ_ONLY_PROPS.contains(property.getName())
        || isAccessList(property.getName())
        || isShortcutTarget(node, property.getName())) {
      return getStatusDescription(HTTPStatus.CONFLICT);
    }

    if (EXO_TITLE.equals(propertyName) && isDotName(property.getValue())) {
      return getStatusDescription(HTTPStatus.FORBIDDEN);
    }

    try {
      Workspace ws = node.getSession().getWorkspace();
      NodeTypeDataManager nodeTypeHolder = ((WorkspaceImpl) ws).getNodeTypesHolder();
      NodeData data = (NodeData) ((NodeImpl) node).getData();
      InternalQName propName = ((SessionImpl) node.getSession()).getLocationFactory()
                                                                .parseJCRName(propertyName)
                                                                .getInternalName();
      PropertyDefinitionDatas propdefs =
                                       nodeTypeHolder.getPropertyDefinitions(propName,
                                                                             data.getPrimaryTypeName(),
                                                                             data.getMixinTypeNames());
      if (propdefs == null) {
        throw new ItemNotFoundException();
      }

      PropertyDefinitionData propertyDefinitionData = propdefs.getAnyDefinition();
      if (propertyDefinitionData == null) {
        throw new ItemNotFoundException();
      }
      boolean isMultiValued = propertyDefinitionData.isMultiple();
      if (node.isNodeType(MIX_VERSIONABLE) && !node.isCheckedOut()) {
        node.checkout();
        node.save();
      }
      if (!isMultiValued) {
        node.setProperty(propertyName, property.getValue());
      } else {
        String[] value = new String[1];
        value[0] = property.getValue();
        node.setProperty(propertyName, value);
      }
      node.save();
      return getStatusDescription(HTTPStatus.OK);
    } catch (AccessDeniedException e) {
      return getStatusDescription(HTTPStatus.FORBIDDEN);
    } catch (RepositoryException e) {
      return getStatusDescription(HTTPStatus.NOT_FOUND);
    } catch (Exception e) {
      LOG.warn("Error while setting property '{}' value. Continue settings other properties", property.getName(), e);
      return getStatusDescription(HTTPStatus.NOT_FOUND);
    }
  }

  private String removeProperty(Node node, WebDavItemProperty property) {
    try {
      node.getProperty(property.getStringName()).remove();
      node.save();
      return getStatusDescription(HTTPStatus.OK);
    } catch (AccessDeniedException e) {
      return getStatusDescription(HTTPStatus.FORBIDDEN);
    } catch (PathNotFoundException | ItemNotFoundException e) {
      return getStatusDescription(HTTPStatus.NOT_FOUND);
    } catch (RepositoryException e) {
      return getStatusDescription(HTTPStatus.CONFLICT);
    }
  }

  @SneakyThrows
  private void unlockNode(Session session, String path, String token) {
    try {
      session.removeLockToken(token);
      removeLockTimeout(path);
    } catch (Exception ex) {
      LOG.warn("Can't unlock file '{}'. Attempt to force unlocking", path, ex);
      Node node = (Node) session.getItem(path);
      forceUnlock(node);
    }
  }

  /**
   * Removes the lock that a write replaces, for the request of the user who
   * owns it only. Any other user is refused, whatever the rights, and the lock
   * stays: a request's own session holds no lock token, so the removal goes
   * through a system session when the session's own unlock is refused, and
   * that session must never act for a user who does not own the lock. A write
   * checks the right it needs before calling it.
   *
   * @return true when the node was locked and its lock has been removed
   */
  @SneakyThrows
  private boolean forceUnlock(Node node) {
    checkLockedByCaller(node);
    if (node.isLocked()) {
      try {
        node.unlock();
        node.getSession().save();
      } catch (Exception e) {
        SessionProvider systemSessionProvider = sessionProviderService.getSystemSessionProvider(null);
        ManageableRepository repository = repositoryService.getDefaultRepository();
        Session systemSession = systemSessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(),
                                                                 repository);
        try {
          Node nodeWithSystemSession = (Node) systemSession.getItem(node.getPath());
          nodeWithSystemSession.unlock();
          systemSession.save();
        } finally {
          systemSession.logout();
          node.getSession().refresh(false);
        }
      }
      removeLockTimeout(node.getPath());
      return true;
    } else {
      return false;
    }
  }

  /**
   * Refuses, with a 423 and before anything is changed, a write on a document
   * that another user has locked.
   */
  @SneakyThrows
  private void checkLockedByCaller(Node node) {
    if (node.isLocked() && !StringUtils.equals(node.getLock().getLockOwner(), node.getSession().getUserID())) {
      throw new WebDavException(HttpStatus.SC_LOCKED, "The resource is locked by another user");
    }
  }

  /**
   * Refuses, with a 423 and before anything is changed, the delete, the move or
   * the replace of a folder that holds a document another user has locked. The
   * repository looks at the lock of the node written and of its ancestors only,
   * never of its descendants, and the move to the trash goes through a system
   * session. The folder is walked through a system session, so that a locked
   * document the user cannot see stops the request too; a document's own
   * content is not walked.
   */
  @SneakyThrows
  private void checkNoDescendantLockedByOther(Node node) {
    if (node.isNodeType(NT_FILE) || !node.hasNodes()) {
      return;
    }
    String userId = node.getSession().getUserID();
    Session systemSession = sessionProviderService.getSystemSessionProvider(null)
                                                  .getSession(node.getSession().getWorkspace().getName(),
                                                              repositoryService.getDefaultRepository());
    try {
      if (hasDescendantLockedByOther((Node) systemSession.getItem(node.getPath()), userId)) {
        throw new WebDavException(HttpStatus.SC_LOCKED, "The resource holds a document locked by another user");
      }
    } finally {
      systemSession.logout();
    }
  }

  private boolean hasDescendantLockedByOther(Node folder, String userId) throws RepositoryException {
    NodeIterator children = folder.getNodes();
    while (children.hasNext()) {
      Node child = children.nextNode();
      if (child.isNodeType(MIX_LOCKABLE)
          && child.isLocked()
          && !StringUtils.equals(child.getLock().getLockOwner(), userId)) {
        return true;
      }
      if (!child.isNodeType(NT_FILE) && hasDescendantLockedByOther(child, userId)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Refuses, with a 403, a write on a document the user may not modify, before
   * the lock that stands in its way is looked at.
   */
  private void checkCanWrite(Node node, String webDavPath) throws WebDavException {
    if (!checkPermission(node, PermissionType.SET_PROPERTY)) {
      throw new WebDavException(HttpStatus.SC_FORBIDDEN, String.format(RESOURCE_WITH_PATH_S_CANT_BE_WRITTEN, webDavPath));
    }
  }

  public String getParentWebDavPath(String webDavPath) {
    if (StringUtils.isBlank(webDavPath) || StringUtils.equals(webDavPath, "/")) {
      return "/";
    }
    String normalizedPath = StringUtils.removeEnd(webDavPath, "/");
    int index = normalizedPath.lastIndexOf('/');
    return index <= 0 ? "/" : normalizedPath.substring(0, index);
  }

  /**
   * Frees the WebDAV path a MOVE or a COPY writes to. The path is resolved the
   * way every other request resolves it, so that the document it currently
   * names is found whatever its technical node name. That document is replaced
   * only when overwriting is allowed and the user may delete it, through the
   * same steps as a WebDAV DELETE; otherwise the request is refused, and the
   * path keeps naming that document.
   *
   * @return true when the path named a document, which was moved to the trash
   */
  private boolean removeExistingTarget(Session session,
                                       String sourceJcrPath,
                                       String targetParentJcrPath,
                                       String webDavTargetPath,
                                       boolean overwrite) throws RepositoryException, WebDavException {
    // The new node's name mapping is keyed by the path the repository reports
    // for its parent and by the target name: a parent path spelled otherwise
    // ('.', '..'), or a target name the repository reads as a path, would let
    // the lookup below miss a document that mapping key already names
    String targetName = pathCommandHandler.getLastVisibleSegment(webDavTargetPath);
    if (isDotName(targetName)
        || StringUtils.contains(targetName, '/')
        || !StringUtils.equals(((Node) session.getItem(targetParentJcrPath)).getPath(), targetParentJcrPath)) {
      throw new WebDavException(HttpStatus.SC_FORBIDDEN,
                                String.format(RESOURCE_WITH_PATH_S_CANT_BE_WRITTEN, webDavTargetPath));
    }
    String targetJcrPath;
    try {
      targetJcrPath = pathCommandHandler.resolveToJcrPath(session, webDavTargetPath);
    } catch (WebDavException e) {
      if (e.getHttpError() == HttpStatus.SC_NOT_FOUND) {
        return false;
      }
      throw e;
    }
    if (!session.itemExists(targetJcrPath)) {
      throw new WebDavException(HttpStatus.SC_FORBIDDEN,
                                String.format("Resource with path '%s' can't be replaced", webDavTargetPath));
    }
    // Compare the paths the repository reports for the nodes: a resolved path
    // may still carry segments the repository normalises, such as '.' or '..'
    String targetPath = ((Node) session.getItem(targetJcrPath)).getPath();
    String sourcePath = ((Node) session.getItem(sourceJcrPath)).getPath();
    if (!StringUtils.equals(StringUtils.substringBeforeLast(targetPath, "/"), targetParentJcrPath)
        || !isInsideTargetDrive(targetPath, webDavTargetPath)) {
      throw new WebDavException(HttpStatus.SC_FORBIDDEN,
                                String.format("Resource with path '%s' can't be replaced", webDavTargetPath));
    }
    if (StringUtils.equals(targetPath, sourcePath)
        || StringUtils.startsWith(sourcePath, targetPath + "/")
        || StringUtils.startsWith(targetPath, sourcePath + "/")) {
      throw new WebDavException(HttpStatus.SC_FORBIDDEN,
                                String.format("Resource with path '%s' overlaps the source resource", webDavTargetPath));
    }
    if (!overwrite) {
      throw new WebDavException(HttpStatus.SC_CONFLICT,
                                String.format("Resource with path '%s' already exists", webDavTargetPath));
    }
    delete(session, webDavTargetPath);
    return true;
  }

  /**
   * Refuses a MOVE or a COPY that the repository would refuse on its own
   * permission checks, before an existing target is sent to the trash: the
   * repository runs those checks only when the operation itself starts. A move
   * needs ADD_NODE on the target parent and REMOVE on the source
   * (<code>SessionImpl#move</code>), a copy needs ADD_NODE on the target parent
   * (<code>WorkspaceImpl#copy</code>). The add right also needs SET_PROPERTY on
   * the target parent (D-37): the name, title and mapping the handler writes
   * after the repository's operation would otherwise be refused once it has
   * committed, leaving a half-written node. A target parent that is not a
   * folder, such as a file, whatever its mixins, or a folder shortcut, is
   * refused too.
   */
  private void checkCanWriteTarget(Session session,
                                   String sourceJcrPath,
                                   String targetParentJcrPath,
                                   String webDavTargetPath,
                                   boolean removesSource) throws RepositoryException, WebDavException {
    Node targetParent = (Node) session.getItem(targetParentJcrPath);
    if (!JCRDocumentsUtil.isFolder(targetParent)
        || !checkPermission(targetParent, PermissionType.ADD_NODE)
        || !checkPermission(targetParent, PermissionType.SET_PROPERTY)
        || (removesSource && !checkPermission((Node) session.getItem(sourceJcrPath), PermissionType.REMOVE))) {
      throw new WebDavException(HttpStatus.SC_FORBIDDEN,
                                String.format(RESOURCE_WITH_PATH_S_CANT_BE_WRITTEN, webDavTargetPath));
    }
  }

  /**
   * Refuses a MOVE or a COPY whose target the repository cannot store under
   * the node name the target gets, before an existing target is sent to the
   * trash: the repository parses the destination path only when the operation
   * itself starts (<code>LocationFactory#parseAbsPath</code>, the first step of
   * <code>SessionImpl#move</code> and <code>WorkspaceImpl#copy</code>), with
   * the same rule for each name as the one checked here. A name starting or
   * ending with a blank, or holding a tab or a line break, is such a name.
   */
  private void checkTargetNameIsStorable(Session session,
                                         String targetVisibleName,
                                         String webDavTargetPath) throws WebDavException {
    try {
      ((SessionImpl) session).getLocationFactory().parseRelPath(pathCommandHandler.toTechnicalName(targetVisibleName));
    } catch (RepositoryException e) {
      LOG.debug("WebDAV target name refused by the repository", e);
      throw new WebDavException(HttpStatus.SC_BAD_REQUEST,
                                String.format("Resource with path '%s' has a name that can't be stored", webDavTargetPath));
    }
  }

  private boolean isInsideTargetDrive(String targetPath, String webDavTargetPath) {
    String driveRootPath = pathCommandHandler.getIdentityBaseJcrPath(webDavTargetPath);
    return StringUtils.startsWith(targetPath, driveRootPath + "/");
  }

  @SneakyThrows
  private boolean canRemoveNode(Node node) {
    // A user must always be able to clear their own Personal Documents space, even when
    // a node inside it carries an ACL that does not grant them REMOVE (e.g. a node
    // created there on somebody else's behalf) — see JCRDocumentsUtil#isInUserPrivateSpace.
    return checkPermission(node, PermissionType.REMOVE)
        || JCRDocumentsUtil.isInUserPrivateSpace(node, node.getSession().getUserID());
  }

  private boolean checkPermission(Node node, String permissionType) {
    try {
      ((ExtendedNode) node).checkPermission(permissionType);
      return true;
    } catch (AccessControlException | RepositoryException e) {
      // ExtendedNode#checkPermission declares both: a denial normally surfaces as the
      // former, not the latter, and only catching RepositoryException let it escape
      // uncaught instead of being reported as a plain "can't remove".
      return false;
    }
  }

  @SneakyThrows
  private void handleJcrOperation(RunnableWithException r, String path) {
    try {
      r.run();
    } catch (RepositoryException e) {
      throw e;
    } catch (Exception e) {
      // Any other exception is a listener exception, thus not thrown
      LOG.warn("Unknown Error occurred while updating File '{}' Data. Continue storing file",
               path,
               e);
    }
  }

  private String getNodeName(Node node) throws RepositoryException {
    return node.getName();
  }

  private String getVisibleNodeName(Node node) throws RepositoryException {
    return pathCommandHandler.getVisibleName(node);
  }

  @FunctionalInterface
  public interface RunnableWithException {
    void run() throws RepositoryException;
  }

}
