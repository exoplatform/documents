/*
 * Copyright (C) 2022 eXo Platform SAS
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

import java.security.AccessControlException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import javax.jcr.*;
import javax.jcr.lock.LockException;
import javax.jcr.version.VersionException;

import org.apache.commons.lang3.StringUtils;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.documents.model.TrashElementNode;
import org.exoplatform.documents.model.TrashElementNodeFilter;
import org.picocontainer.Startable;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionType;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkStorageActionService;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.metadata.favorite.FavoriteService;
import org.exoplatform.social.metadata.favorite.model.Favorite;
import org.exoplatform.documents.storage.jcr.JCRDocumentFileStorage;

public class JCRDeleteFileStorageImpl implements JCRDeleteFileStorage, Startable {

  private static final Log LOG = ExoLogger.getLogger(JCRDeleteFileStorageImpl.class.getName());

  /** Seconds a stop waits for a deletion running at that moment */
  private static final long STOP_TIMEOUT = 10;

  private RepositoryService repositoryService;

  private IdentityManager identityManager;

  private TrashStorage trashStorage;

  private FavoriteService favoriteService;

  private ScheduledExecutorService scheduledExecutor;

  private PortalContainer container;

  private SessionProviderService sessionProviderService;

  private ListenerService listenerService;

  private final BulkStorageActionService  bulkStorageActionService;

  /**
   * The documents deleted with a delay, not yet deleted, by id, with the
   * identity id of the user who deleted each. Written by the request threads
   * and by the delayed deletion: whichever removes an entry first owns it.
   */
  public static final  Map<String, String> documentsToDeleteQueue = new ConcurrentHashMap<>();

  /**
   * The deletions waiting in {@link #documentsToDeleteQueue}, by document id;
   * package-private for the tests
   */
  final Map<String, Runnable> pendingDeletions = new ConcurrentHashMap<>();

  public JCRDeleteFileStorageImpl(RepositoryService repositoryService,
                                  IdentityManager identityManager,
                                  TrashStorage trashStorage,
                                  FavoriteService favoriteService,
                                  PortalContainer container,
                                  SessionProviderService sessionProviderService,
                                  ListenerService listenerService,
                                  BulkStorageActionService bulkStorageActionService) {
    this.repositoryService = repositoryService;
    this.identityManager = identityManager;
    this.trashStorage = trashStorage;
    this.favoriteService = favoriteService;
    this.container = container;
    this.sessionProviderService = sessionProviderService;
    this.listenerService = listenerService;
    this.bulkStorageActionService = bulkStorageActionService;
  }

  @Override
  public void start() {
    ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
    // The deletions still waiting for their delay at stop are run by stop
    executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    scheduledExecutor = executor;
  }

  @Override
  public void stop() {
    if (scheduledExecutor != null) {
      // A deletion running now ends: interrupted, it would be lost
      scheduledExecutor.shutdown();
      try {
        if (!scheduledExecutor.awaitTermination(STOP_TIMEOUT, TimeUnit.SECONDS)) {
          LOG.warn("A document deletion did not end within {} seconds of the stop", STOP_TIMEOUT);
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    // A deletion still waiting for its delay would be lost with this node: it
    // runs now, its undo no longer possible
    new ArrayList<>(pendingDeletions.keySet()).forEach(this::deletePendingDocument);
  }

  @Override
  public void undoDelete(String documentId, long userIdentityId) {
    String originalModifierUser = documentsToDeleteQueue.get(documentId);
    if (originalModifierUser != null) {
      if (!originalModifierUser.equals(String.valueOf(userIdentityId))) {
        LOG.warn("User {} attempts to cancel deletion of a document deleted by user {}", userIdentityId, originalModifierUser);
        return;
      }
      // Removed here, the delayed deletion finds nothing to delete; removed
      // there first, the document is deleted already
      if (documentsToDeleteQueue.remove(documentId, originalModifierUser)) {
        pendingDeletions.remove(documentId);
      }
    }
  }

  @Override
  public Map<String, String> getDocumentsToDelete(){
    return documentsToDeleteQueue;
  }
  @Override
  public void deleteDocument(String folderPath, String documentId, boolean favorite, boolean checkToMoveToTrash, long delay, Identity identity, long userIdentityId) throws IllegalAccessException {
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(), manageableRepository);
      deleteDocument(session, folderPath, documentId, favorite, checkToMoveToTrash, delay, identity, userIdentityId);
    } catch (PathNotFoundException path) {
      LOG.error("The document with this path is not found" + folderPath, path);
    } catch (AccessDeniedException accessDenied) {
      // Surfaced rather than logged-and-ignored: a permission refusal must reach the REST
      // layer as a real 401, not as a silent no-op "success".
      throw new IllegalAccessException("User " + identity.getUserId() + " is not allowed to delete document "
          + documentId);
    } catch (Exception e) {
      LOG.error("Error when deleting the document" + folderPath, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public void deleteDocument(Session session,
                             String folderPath,
                             String documentId,
                             boolean favorite,
                             boolean checkToMoveToTrash,
                             long delay,
                             Identity identity,
                             long userIdentityId) throws ObjectNotFoundException, RepositoryException {
    Node nodeToDelete = JCRDocumentsUtil.getNodeByIdentifier(session, documentId);
    boolean isSymlink = nodeToDelete != null && nodeToDelete.isNodeType(NodeTypeConstants.EXO_SYMLINK);
    if (folderPath == null) {
      folderPath = nodeToDelete.getPath();
    }
    // The user deleting is resolved while the request is at hand: the delayed
    // task below runs on a thread that knows no user.
    String deletedBy = getUsername(userIdentityId);
    if (delay > 0) {
      String finalFolderPath = folderPath;
      pendingDeletions.put(documentId, () -> {
        ExoContainerContext.setCurrentContainer(container);
        RequestLifeCycle.begin(container);
        // The request's session is closed once the request ends, long before the
        // delay: the deletion reads through a session of its own
        Session deletionSession = null;
        try {
          deletionSession = openDeletionSession(identity);
          moveToTrash(finalFolderPath, deletionSession, userIdentityId, favorite, !isSymlink && checkToMoveToTrash, deletedBy);
        } catch (Exception e) {
          LOG.error("Error when deleting the document with path" + finalFolderPath, e);
        } finally {
          if (deletionSession != null) {
            deletionSession.logout();
          }
          RequestLifeCycle.end();
        }
      });
      documentsToDeleteQueue.put(documentId, String.valueOf(userIdentityId));
      scheduledExecutor.schedule(() -> deletePendingDocument(documentId), delay, TimeUnit.SECONDS);
    } else {
      moveToTrash(folderPath, session, userIdentityId, favorite, !isSymlink && checkToMoveToTrash, deletedBy);
    }
    if (isSymlink) {
      clearSymlinksNavHistory();
    }
  }

  @Override
  public void deleteDocuments(int actionId, List<AbstractNode> items, Identity identity, long authenticatedUserId) {
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
                                                   manageableRepository);

      ActionData actionData = new ActionData();
      actionData.setActionId(String.valueOf(actionId));
      actionData.setActionType(ActionType.DELETE.name());
      actionData.setIdentity(identity);
      bulkStorageActionService.executeBulkAction(session,
                                                 null,
                                                 this,
                                                 listenerService,
                                                 null,
                                                 items,
                                                 actionData,
                                                 null,
                                                 null,
                                                 authenticatedUserId);
    } catch (RepositoryException e) {
      LOG.error("Error execute bulk delete", e);
    }

  }

  @Override
  public List<TrashElementNode> getDeletedDocuments(TrashElementNodeFilter filter) throws RepositoryException {
    List<Node> nodes = trashStorage.getTrashElements(filter);
    List<TrashElementNode> result = nodes.stream().map(node -> {
      TrashElementNode trashElementNode = new TrashElementNode();
        try {
            JCRDocumentsUtil.retrieveTrashElementProperties(node, trashElementNode);
        } catch (RepositoryException e) {
            LOG.error("Error retrieving trash element properties with path {}", node, e);
        }
        return trashElementNode;
    }).filter(Objects::nonNull).collect(Collectors.toList());
    return result;
  }

  @Override
  public int countDeletedDocuments() {
    return trashStorage.countDeletedDocuments();
  }

  @Override
  public void restoreFromTrash(String trashNodePath) throws RepositoryException {
    SessionProvider sessionProvider = sessionProviderService.getSystemSessionProvider(null);
    Node trashNode = JCRDocumentsUtil.getNodeByPath(trashStorage.getTrashHomeNode().getSession(), trashNodePath);
    // Only a node of the trash is restored: a quarantined node carries a restore path too
    if (trashNode == null || !trashStorage.isInTrash(trashNode)) {
      throw new PathNotFoundException("No node exists in trash with path " + trashNodePath);
    }
    trashStorage.restoreFromTrash(trashNode.getPath(), sessionProvider);
  }

  @Override
  public void restoreFromTrash(String trashNodeId, Identity aclIdentity) throws ObjectNotFoundException,
                                                                           IllegalAccessException,
                                                                           RepositoryException {
    SessionProvider systemSessionProvider = sessionProviderService.getSystemSessionProvider(null);
    Node trashNode = JCRDocumentsUtil.getNodeByIdentifier(trashStorage.getTrashHomeNode().getSession(), trashNodeId);
    // Only a root of the trash carries its restore location: a node inside a trashed folder returns with that folder
    if (trashNode == null || !trashStorage.isInTrash(trashNode) || !trashNode.hasProperty(NodeTypeConstants.RESTORE_PATH)
        || !trashNode.hasProperty(NodeTypeConstants.RESTORE_WORKSPACE)) {
      throw new ObjectNotFoundException("No document " + trashNodeId + " in the trash");
    }
    String restorePath = trashNode.getProperty(NodeTypeConstants.RESTORE_PATH).getString();
    String restoreWorkspace = trashNode.getProperty(NodeTypeConstants.RESTORE_WORKSPACE).getString();
    String restoreFolderPath = StringUtils.defaultIfEmpty(StringUtils.substringBeforeLast(restorePath, "/"), "/");
    // A session of aclIdentity itself, whoever the thread's user is
    Session userSession = JCRDocumentsUtil.openUserSession(repositoryService, aclIdentity);
    try {
      if (!restoreWorkspace.equals(userSession.getWorkspace().getName())) {
        throw new IllegalAccessException("Document " + trashNodeId + " returns to another workspace: " + restoreWorkspace);
      }
      userSession.checkPermission(restoreFolderPath, PermissionType.ADD_NODE);
    } catch (AccessControlException e) {
      throw new IllegalAccessException("User " + aclIdentity.getUserId() + " may not restore document " + trashNodeId
          + " to its folder");
    } finally {
      userSession.logout();
    }
    trashStorage.restoreFromTrash(trashNode.getPath(), systemSessionProvider);
  }

  @Override
  public void deleteDocumentPermanently(String trashNodePath) throws ObjectNotFoundException, RepositoryException {
    deleteDocumentPermanently(trashNodePath, null);
  }

  @Override
  public void deleteDocumentPermanently(String trashNodePath, String trashNodeId) throws ObjectNotFoundException, RepositoryException {
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = sessionProviderService.getSystemSessionProvider(null);
      Session session = sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(), manageableRepository);
      Node nodeToBeDeleted = null;
      if (trashNodeId != null) {
        // Fetch the node by its identifier as a fallback,
        // since JCR renumbers sibling nodes with the same name after one is removed.
        nodeToBeDeleted = JCRDocumentsUtil.getNodeByIdentifier(session, trashNodeId);
      }
      if (nodeToBeDeleted == null) {
        nodeToBeDeleted = JCRDocumentsUtil.getNodeByPath(session,trashNodePath);
      }
      if (nodeToBeDeleted == null || !trashStorage.isInTrash(nodeToBeDeleted)) {
        throw new ObjectNotFoundException("No node exist in trash with path " + trashNodePath);
      }
      processRemoveNode(nodeToBeDeleted);
    } catch (RepositoryException | ObjectNotFoundException exception) {
      throw exception;
    }
  }

  @Override
  public void deleteDocumentsPermanently(int actionId,
                                         List<AbstractNode> trashElementNodes,
                                         Identity aclUserIdentity) {
    ActionData actionData = new ActionData();
    actionData.setActionId(String.valueOf(actionId));
    actionData.setActionType(ActionType.PERMANENTLY_DELETE.name());
    actionData.setIdentity(aclUserIdentity);
    bulkStorageActionService.executeBulkAction(null,
                                               null,
                                               this,
                                               listenerService,
                                               null,
                                               trashElementNodes,
                                               actionData,
                                               null,
                                               null,
                                               0);
  }

  @Override
  public void restoreDocuments(int actionId, List<AbstractNode> trashElementNodes, Identity aclUserIdentity) {
    ActionData actionData = new ActionData();
    actionData.setActionId(String.valueOf(actionId));
    actionData.setActionType(ActionType.RESTORE.name());
    actionData.setIdentity(aclUserIdentity);
    bulkStorageActionService.executeBulkAction(null,
                                               null,
                                               this,
                                               listenerService,
                                               null,
                                               trashElementNodes,
                                               actionData,
                                               null,
                                               null,
                                               0);
  }

  /**
   * Opens the session a delayed deletion reads through: one that applies the
   * rights of the given identity whatever the thread it runs on. The caller logs
   * it out.
   *
   * @param identity the identity that deletes the document
   * @return the session
   * @throws RepositoryException when the session cannot be opened
   */
  Session openDeletionSession(Identity identity) throws RepositoryException {
    return JCRDocumentsUtil.openUserSession(repositoryService, identity);
  }

  private void deletePendingDocument(String documentId) {
    Runnable deletion = pendingDeletions.remove(documentId);
    if (documentsToDeleteQueue.remove(documentId) != null && deletion != null) {
      deletion.run();
    }
    // Otherwise undone, or deleted already
  }

  private String getUsername(long userIdentityId) {
    org.exoplatform.social.core.identity.model.Identity userIdentity = identityManager.getIdentity(String.valueOf(userIdentityId));
    return userIdentity == null ? null : userIdentity.getRemoteId();
  }

  private void moveToTrash(String folderPath, Session session, long userIdentityId, boolean favorite, boolean checkToMoveToTrash, String deletedBy) throws RepositoryException, ObjectNotFoundException  {
    Node node = null;
    String trashId;
    if(StringUtils.isNotBlank(folderPath)){
      node = JCRDocumentsUtil.getNodeByPath(session, folderPath);
    }
    if (node != null) {
      if (favorite) {
        Favorite favoriteDocument = new Favorite("file", ((NodeImpl) node).getIdentifier(), null, userIdentityId);
        try {
          favoriteService.deleteFavorite(favoriteDocument);
        } catch (ObjectNotFoundException e) {
          LOG.warn("no Favorite to remove for node {}", node.getName());
        }
      }
      trashId = processRemoveOrMoveToTrash(node, checkToMoveToTrash, deletedBy);
      if (trashId.equals("-1")) {
        LOG.error("an unexpected error occurs while removing or moving the node to trash");
      }
    }
  }

  /**
   * Remove or MoveToTrash
   *
   * @param node
   * @param checkToMoveToTrash
   * @return
   *  0: node removed
   * -1: move to trash failed
   * trashId: moved to trash successfully
   * @throws RepositoryException
   */
  private String processRemoveOrMoveToTrash(Node node, boolean checkToMoveToTrash, String deletedBy) throws RepositoryException {
    String trashId;
    if (!checkToMoveToTrash || trashStorage.isInTrash(node)) {
      processRemoveNode( node);
      return "0";
    }else {
      trashId = moveToTrash(node, deletedBy);
      if (!trashId.equals("-1")) {
        //Broadcast the event when delete folder, in case deleting file, Thrash service will broadcast event
        node = trashStorage.getNodeByTrashId(trashId);
        if(!node.getPrimaryNodeType().getName().equals(NodeTypeConstants.NT_FILE)){
          Queue<Node> queue = new LinkedList<>();
          queue.add(node);

          //Broadcast event to remove file activities
          Node tempNode = null;
          try {
            while (!queue.isEmpty()) {
              tempNode = queue.poll();
              if (tempNode.getPrimaryNodeType().getName().equals(NodeTypeConstants.NT_FILE)) {
                listenerService.broadcast(TrashStorage.FILE_REMOVE_ACTIVITY, tempNode.getParent(), tempNode);
              } else {
                for (NodeIterator iter = tempNode.getNodes(); iter.hasNext(); ) {
                  Node childNode = iter.nextNode();
                  if(childNode.isNodeType(NodeTypeConstants.NT_UNSTRUCTURED) ||
                          childNode.isNodeType(NodeTypeConstants.NT_FOLDER))
                    queue.add(childNode);
                }
              }
            }
          } catch (Exception e) {
            if (LOG.isWarnEnabled()) {
              LOG.warn(e.getMessage());
            }
          }
        }
      }
    }
    return trashId;
  }

  private void processRemoveNode(Node node)
          throws RepositoryException {
    Node parentNode = node.getParent();
    try {
      //Remove symlinks
      if(!node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        for(Node symlink : trashStorage.getAllLinks(node, NodeTypeConstants.EXO_SYMLINK)) {
          symlink.remove();
          symlink.getSession().save();
        }
      }
      node.remove();
      parentNode.save();
    } catch (AccessDeniedException e) {
      // Not swallowed like the other failure modes here: this method returning normally
      // is what makes the caller report "0" (node removed), so a permission refusal has
      // to surface as a real error instead of a silent false success.
      if (LOG.isErrorEnabled()) {
        LOG.error("access denied, can't remove node:" + node.getPath());
      }
      throw e;
    } catch (AccessControlException e) {
      // The same refusal, raised by the session's permission check rather than by the
      // removal itself. Normalized so that it reaches the caller as the one exception
      // type the delete flow maps to a failure response.
      if (LOG.isErrorEnabled()) {
        LOG.error("access denied, can't remove node:" + node.getPath());
      }
      throw new AccessDeniedException("access denied, can't remove node:" + node.getPath(), e);
    } catch (Exception e) {
      if (LOG.isErrorEnabled()) {
        LOG.error("an unexpected error occurs while removing the node", e);
      }
    }
  }


  /**
   * Move Node to Trash
   * Return -1: move failed
   * Return trashId: move successfully with trashId
   * @param node
   * @return
   * @throws RepositoryException
   */
  private String moveToTrash(Node node, String deletedBy) throws RepositoryException {
    boolean ret = true;
    String trashId = null;
    try {
      if (!node.isCheckedOut())
        throw new VersionException("node is locked, can't move to trash node :" + node.getPath());
      if (!canRemoveNode(node))
        throw new AccessDeniedException("access denied, can't move to trash node:" + node.getPath());
      SessionProvider sessionProvider = sessionProviderService.getSystemSessionProvider(null);
      trashId = trashStorage.moveToTrash(node, sessionProvider, deletedBy);

    } catch (PathNotFoundException e) {
      if (LOG.isErrorEnabled()) {
        LOG.error("Error to find node with the path :" + node.getPath());
      }
      ret = false;
    } catch (LockException e) {
      if (LOG.isErrorEnabled()) {
        LOG.error("node is locked, can't move to trash node :" + node.getPath());
      }
      ret = false;
    } catch (VersionException e) {
      if (LOG.isErrorEnabled()) {
        LOG.error("node is checked in, can't move to trash node:" + node.getPath());
      }
      removeMixinRestoreLocation(node);
      ret = false;
    } catch (AccessDeniedException e) {
      // Not swallowed like the other failure modes here: a permission refusal must reach
      // the caller as an actual error rather than a logged-and-ignored "-1", so that it
      // surfaces as a real failure response instead of a false "moved to trash".
      if (LOG.isErrorEnabled()) {
        LOG.error("access denied, can't move to trash node:" + node.getPath());
      }
      throw e;
    } catch (Exception e) {
      if (LOG.isErrorEnabled()) {
        LOG.error("an unexpected error occurs", e);
      }
      ret = false;
    }
    return (ret)?trashId:"-1";
  }

  public static boolean canRemoveNode(Node node) throws RepositoryException {
    // A user must always be able to clear their own Personal Documents space, even when
    // a node inside it carries an ACL that does not grant them REMOVE (e.g. a node
    // created there on somebody else's behalf) — see JCRDocumentsUtil#isInUserPrivateSpace.
    return checkPermission(node, PermissionType.REMOVE)
        || JCRDocumentsUtil.isInUserPrivateSpace(node, node.getSession().getUserID());
  }

  private static boolean checkPermission(Node node,String permissionType) throws RepositoryException {
    try {
      ((ExtendedNode)node).checkPermission(permissionType);
      return true;
    } catch(AccessControlException e) {
      return false;
    }
  }

  private void removeMixinRestoreLocation(Node node) throws RepositoryException {
    if (node.isNodeType(NodeTypeConstants.EXO_RESTORE_LOCATION)) {
      node.removeMixin(NodeTypeConstants.EXO_RESTORE_LOCATION);
      node.save();
    }
  }

  private void clearSymlinksNavHistory() {
    JCRDocumentFileStorage jCRDocumentFileStorage = CommonsUtils.getService(JCRDocumentFileStorage.class);
    jCRDocumentFileStorage.clearSymlinksNavHistory();
  }

}
