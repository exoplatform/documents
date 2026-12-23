/*
 * Copyright (C) 2021 eXo Platform SAS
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
package org.exoplatform.documents.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import javax.jcr.AccessDeniedException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.PathNotFoundException;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.commons.cache.future.FutureCache;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.utils.DocumentUtils;
import org.exoplatform.documents.webdav.model.OperationCancelledException;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.commons.file.model.FileInfo;
import org.exoplatform.commons.file.model.FileItem;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.commons.utils.HTMLSanitizer;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.documents.constant.ContentReadKind;
import org.exoplatform.documents.constant.DocumentSortField;
import org.exoplatform.documents.constant.FileListingType;
import org.exoplatform.documents.constant.RecycleBinSortField;
import org.exoplatform.documents.constant.UploadConflictAction;
import org.exoplatform.documents.exception.DocumentContentRefusedException;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.exception.DownloadArchiveNotReadyException;
import org.exoplatform.documents.model.*;
import org.exoplatform.documents.plugin.DocumentCategoryPlugin;
import org.exoplatform.documents.plugin.DocumentsImageThumbnailPlugin;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.documents.storage.RecycleBinStorage;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.Authenticator;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.thumbnail.ImageThumbnailService;
import org.exoplatform.social.core.activity.model.ActivityFile;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.provider.SpaceIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.analytics.api.service.AnalyticsService;
import io.meeds.analytics.model.StatisticData;
import io.meeds.analytics.model.filter.AnalyticsFilter;
import io.meeds.analytics.utils.AnalyticsUtils;
import io.meeds.portal.thumbnail.model.FileContent;
import io.meeds.social.category.model.CategoryObject;
import io.meeds.social.category.service.CategoryLinkService;
import io.meeds.social.space.security.exception.ActivityAttachmentRefusedException;
import io.meeds.social.space.security.model.SpaceSecuritySettings;
import io.meeds.social.space.security.service.SpaceSecurityService;
import io.meeds.social.space.security.util.SpaceAccessClassifier;
import lombok.SneakyThrows;

public class DocumentFileServiceImpl implements DocumentFileService {

  private static final Log      LOG               = ExoLogger.getLogger(DocumentFileServiceImpl.class);

  private static final String   RENAME_FILE_EVENT = "rename_file_event";

  /** The membership of a whole group, as an access list writes it */
  private static final String   SPACE_GROUP_MEMBERSHIP_PREFIX = "*:";

  /** The membership types the access drawer reads back as a space's managers, redactors and publishers */
  private static final Set<String> MANAGING_MEMBERSHIP_TYPES = Set.of("manager", "redactor", "publisher");

  private static final String   VIDEO_THUMBNAIL_TYPE = "videoThumbnail";

  /** The separator of the values an activity template parameter holds */
  private static final String   ACTIVITY_PARAM_SEPARATOR = "|@|";

  /**
   * The activity template parameters naming a document by its identifier, in
   * lower case: their readers also accept the lower-cased key
   */
  private static final Set<String> ACTIVITY_DOCUMENT_ID_PARAMS = Set.of("id", "nodeuuid");

  /**
   * The activity template parameters naming a document by its path, in lower
   * case: ecms reads nodePath when DOCPATH is absent, and either key lower-cased
   */
  private static final Set<String> ACTIVITY_DOCUMENT_PATH_PARAMS = Set.of("docpath", "nodepath");

  /** The provider id of the identities of a group of the organization. */
  private static final String   GROUP_PROVIDER_ID    = "group";

  /** The one preview size the documents clients display, width and height. */
  private static final int      PREVIEW_SIZE         = 250;

  /**
   * Joins the reads of a document's preview that run at the same moment, so
   * that one creates and stores the preview while the others wait for it:
   * otherwise two first reads would each store a copy. Nothing is kept once
   * the read is over: the stored preview is what later reads find. A read
   * joined to another one that failed runs its own read, outside the join: see
   * {@link #readPreview(String, String, String)}. So when the first of several
   * joined reads fails, each of the others runs its own read and may store its
   * own copy.
   */
  private final FutureCache<String, FileItem, PreviewRead> previewReads = new FutureCache<>(
      (previewRead, key) -> {
        previewRead.ranTheRead().set(true);
        return this.createPreview(previewRead);
      }) {
    @Override
    protected FileItem get(String key) {
      return null;
    }

    @Override
    protected void put(String key, FileItem value) {
      // Nothing kept: see previewReads
    }

    @Override
    protected void putOnly(String key, FileItem value) {
      // Nothing kept: see previewReads
    }
  };

  /**
   * @param ranTheRead set when this read is the one that ran the preview's
   *          creation, false when it was joined to another read
   */
  private record PreviewRead(String fileType, String documentId, String userName, AtomicBoolean ranTheRead) {
  }

  private DocumentFileStorage   documentFileStorage;

  private IdentityManager       identityManager;

  private SpaceService          spaceService;

  private IdentityRegistry      identityRegistry;

  private Authenticator         authenticator;

  private JCRDeleteFileStorage  jcrDeleteFileStorage;

  private ListenerService       listenerService;

  private AnalyticsService      analyticsService;

  private ImageThumbnailService imageThumbnailService;

  private CategoryLinkService   categoryLinkService;

  private SpaceSecurityService  spaceSecurityService;

  private RepositoryService      repositoryService;

  private NodeHierarchyCreator   nodeHierarchyCreator;

  private static final String    DEFAULT_GROUPS_HOME_PATH = "/Groups";

  private static final String    GROUPS_PATH_ALIAS        = "groupsPath";

  private static final String    DOCUMENTS_NODE           = "Documents";

  private static String          groupsPath               = null;

  String                         dateFormat               = "MM-dd-yyyy";

  SimpleDateFormat               simpleDateFormat         = new SimpleDateFormat(dateFormat);

  public DocumentFileServiceImpl(DocumentFileStorage documentFileStorage, // NOSONAR
                                 JCRDeleteFileStorage jcrDeleteFileStorage,
                                 Authenticator authenticator,
                                 SpaceService spaceService,
                                 IdentityManager identityManager,
                                 IdentityRegistry identityRegistry,
                                 ListenerService listenerService,
                                 AnalyticsService analyticsService,
                                 ImageThumbnailService imageThumbnailService,
                                 RepositoryService repositoryService,
                                 NodeHierarchyCreator nodeHierarchyCreator,
                                 SessionProviderService sessionProviderService) {
    this.documentFileStorage = documentFileStorage;
    this.jcrDeleteFileStorage = jcrDeleteFileStorage;
    this.spaceService = spaceService;
    this.identityManager = identityManager;
    this.identityRegistry = identityRegistry;
    this.authenticator = authenticator;
    this.listenerService = listenerService;
    this.analyticsService = analyticsService;
    this.imageThumbnailService = imageThumbnailService;
    this.repositoryService = repositoryService;
    this.nodeHierarchyCreator = nodeHierarchyCreator;
  }

  @Override
  @SneakyThrows
  public FolderNode getSpaceRootFolder(long spaceId, org.exoplatform.services.security.Identity userAclIdentity) throws ObjectNotFoundException, IllegalAccessException {
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw new ObjectNotFoundException("Space with id %s doesn't exist".formatted(spaceId));
    } else if (!spaceService.canViewSpace(space, userAclIdentity.getUserId())) {
      throw new IllegalAccessException("Space with id %s isn't accessible for user %s".formatted(spaceId,
                                                                                                 userAclIdentity.getUserId()));
    }
    return documentFileStorage.getSpaceRootFolder(spaceId, userAclIdentity);
  }
  @Override
  @SneakyThrows
  public FolderNode getPersonalRootFolder(org.exoplatform.services.security.Identity userAclIdentity) {
    return documentFileStorage.getPersonalRootFolder(userAclIdentity);
  }

  @Override
  @SneakyThrows
  public long getRootFolderOwnerId(String documentId) {
    return documentFileStorage.getRootFolderOwnerId(documentId);
  }

  @Override
  @SneakyThrows
  public String getFileContentAsText(String docId) {
    return documentFileStorage.getFileContentAsText(docId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public DocumentTextContent getFileTextContent(String documentId) {
    return documentFileStorage.getFileTextContent(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public DocumentTextPage getFileTextPage(String documentId, long offset, int maxChars) {
    return documentFileStorage.getFileTextPage(documentId, offset, maxChars);
  }

  @Override
  @SneakyThrows
  public InputStream getFileContentAsStream(String docId, long userIdentityId) {
    org.exoplatform.services.security.Identity aclIdentity = getAclUserIdentity(userIdentityId);
    // decided for the identity the stream is then read with
    try {
      documentFileStorage.checkContentRead(docId, aclIdentity, ContentReadKind.DOWNLOAD);
    } catch (DocumentSharingRefusedException e) {
      throw refusedHandedContent(e, aclIdentity.getUserId());
    }
    return documentFileStorage.getFileContentAsStream(docId, aclIdentity);
  }

  @Override
  public List<? extends AbstractNode> getDocumentItems(FileListingType listingType,
                                                       DocumentNodeFilter filter,
                                                       int offset,
                                                       int limit,
                                                       long userIdentityId,
                                                       boolean showHiddenFiles) throws IllegalAccessException,
  ObjectNotFoundException {
    if (filter == null) {
      throw new IllegalArgumentException("File filter is mandatory");
    }
    if (userIdentityId <= 0) {
      throw new IllegalAccessException("User Identity is mandatory");
    }
    
    switch (listingType) {
    case TIMELINE:
      if (!(filter instanceof DocumentTimelineFilter)) {
        throw new IllegalArgumentException("filter must be an instance of DocumentTimelineFilter");
      }
      DocumentTimelineFilter timelinefilter = (DocumentTimelineFilter) filter;
      timelinefilter.setIncludeHiddenFiles(showHiddenFiles);
      if (timelinefilter.getOwnerId() == null || timelinefilter.getOwnerId() <= 0) {
        throw new IllegalArgumentException("OwnerId is mandatory");
      }
      List<FileNode> files = getFilesTimeline(timelinefilter, offset, limit, userIdentityId);
      return new ArrayList<>(files);
    case FOLDER:
      if (!(filter instanceof DocumentFolderFilter)) {
        throw new IllegalArgumentException("filter must be an instance of DocumentFolderFilter");
      }
      DocumentFolderFilter folderFilter = (DocumentFolderFilter) filter;
      folderFilter.setIncludeHiddenFiles(showHiddenFiles);
      if (StringUtils.isBlank(folderFilter.getParentFolderId())&&(folderFilter.getOwnerId() == null || folderFilter.getOwnerId() <= 0)) {
        throw new IllegalArgumentException("ParentFolderId or OwnerId is mandatory");
      }
      return getFolderChildNodes(folderFilter, offset, limit, userIdentityId);
    default:
      return Collections.emptyList();
    }
  }

  @Override
  public List<String> getFavoriteFileIds(DocumentNodeFilter filter,
                                         int offset,
                                         int limit,
                                         long userIdentityId) throws IllegalAccessException {
    if (filter == null) {
      throw new IllegalArgumentException("File filter is mandatory");
    }
    if (userIdentityId <= 0) {
      throw new IllegalAccessException("User Identity is mandatory");
    }
    return documentFileStorage.getFavoriteFileIds(filter, getAclUserIdentity(userIdentityId), offset, limit);
  }

  @Override
  public List<FileNode> search(String keyword, org.exoplatform.services.security.Identity identity, int offset, int limit) {
    return documentFileStorage.search(keyword, identity, offset, limit);
  }

  @Override
  public List<FileNode> search(DocumentTimelineFilter filter, org.exoplatform.services.security.Identity identity, int offset, int limit) {
    return documentFileStorage.search(filter, identity, offset, limit);
  }

  @Override
  public List<FileNode> getFilesTimeline(DocumentTimelineFilter filter,
                                         int offset,
                                         int limit,
                                         long userIdentityId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity aclIdentity = getAclUserIdentity(userIdentityId);
    String username = aclIdentity.getUserId();
    Long ownerId = filter.getOwnerId();
    org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(ownerId);
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException("Owner Identity with id : " + ownerId + " isn't found");
    }
    if (ownerIdentity.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(ownerIdentity.getRemoteId());
      if (!spaceService.hasAccessPermission(space, username)) {
        throw new IllegalAccessException("User " + username
            + " attempts to access documents of space " + space.getDisplayName()
            + "while it's not a member");
      }
    } else if (ownerIdentity.isUser() && !StringUtils.equals(ownerIdentity.getRemoteId(), username)) {
      throw new IllegalAccessException("User " + username
          + " attempts to access private documents of user " + ownerIdentity.getRemoteId());
    }
    if (filter.getSortField() == null) {
      filter.setSortField(DocumentSortField.MODIFIED_DATE);
    }
    return documentFileStorage.getFilesTimeline(filter, aclIdentity, offset, limit);
  }

  @Override
  public List<AbstractNode> getBiggestDocuments(long ownerId, Identity userIdentity, int offset, int limit) throws
                                                                                                     IllegalAccessException,
                                                                                                     ObjectNotFoundException {

    org.exoplatform.services.security.Identity aclIdentity = getAclUserIdentity(userIdentity.getRemoteId());
    return documentFileStorage.getBiggestDocuments(ownerId,aclIdentity,offset,limit);
  }

  @Override
  public DocumentGroupsSize getGroupDocumentsCount(DocumentTimelineFilter filter,
                                         long userIdentityId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity aclIdentity = getAclUserIdentity(userIdentityId);
    String username = aclIdentity.getUserId();
    Long ownerId = filter.getOwnerId();
    org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(ownerId);
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException("Owner Identity with id : " + ownerId + " isn't found");
    }
    if (ownerIdentity.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(ownerIdentity.getRemoteId());
      if (!spaceService.hasAccessPermission(space, username)) {
        throw new IllegalAccessException("User " + username
            + " attempts to access documents of space " + space.getDisplayName()
            + "while it's not a member");
      }
    } else if (ownerIdentity.isUser() && !StringUtils.equals(ownerIdentity.getRemoteId(), username)) {
      throw new IllegalAccessException("User " + username
          + " attempts to access private documents of user " + ownerIdentity.getRemoteId());
    }
    if (filter.getSortField() == null) {
      filter.setSortField(DocumentSortField.MODIFIED_DATE);
    }
    return documentFileStorage.getGroupDocumentsCount(filter, aclIdentity);
  }

  @Override
  public List<AbstractNode> getFolderChildNodes(DocumentFolderFilter filter,
                                                int offset,
                                                int limit,
                                                long userIdentityId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity aclIdentity = getAclUserIdentity(userIdentityId);
    if(StringUtils.isBlank(filter.getParentFolderId())){
      String username = aclIdentity.getUserId();
      Long ownerId = filter.getOwnerId();
      String userId = filter.getUserId();
      org.exoplatform.social.core.identity.model.Identity ownerIdentity = null;
      if(StringUtils.isNotEmpty(userId)){
        ownerIdentity = identityManager.getOrCreateUserIdentity(userId);
      } else{
        ownerIdentity = identityManager.getIdentity(ownerId);
      }
      if (ownerIdentity == null) {
        throw new ObjectNotFoundException("Owner Identity with id : " + ownerId + " isn't found");
      }
      if (ownerIdentity.isSpace()) {
        Space space = spaceService.getSpaceByPrettyName(ownerIdentity.getRemoteId());
        if (!spaceService.hasAccessPermission(space, username)) {
          throw new IllegalAccessException("User " + username
                  + " attempts to access documents of space " + space.getDisplayName()
                  + "while it's not a member");
        }
      }
    }


    if (filter.getSortField() == null) {
      filter.setSortField(DocumentSortField.NAME);
    }
    return documentFileStorage.getFolderChildNodes(filter, aclIdentity, offset, limit);
  }

  @Override
  public List<BreadCrumbItem> getBreadcrumb(long ownerId, String folderId, String folderPath, long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException {
    return documentFileStorage.getBreadcrumb(ownerId, folderId, folderPath, getAclUserIdentity(authenticatedUserId));
  }
  @Override
  public List<FullTreeItem> getFullTreeData(long ownerId, String folderId, String destinationFolderPath, long authenticatedUserId, boolean withChildren, boolean showHidden) throws IllegalAccessException, ObjectNotFoundException {
    return documentFileStorage.getFullTreeData(ownerId, folderId, destinationFolderPath, getAclUserIdentity(authenticatedUserId), withChildren, showHidden);
  }

  @Override
  public AbstractNode duplicateDocument(long ownerId, String fileId, String prefixClone, long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException {
    return documentFileStorage.duplicateDocument(ownerId, fileId, prefixClone, getAclUserIdentity(authenticatedUserId));
  }

  @Override
  public AbstractNode copyDocument(String nodeId, String destintionNodeId, long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException {
    return documentFileStorage.copyDocument(nodeId, destintionNodeId, getAclUserIdentity(authenticatedUserId));
  }

  @Override
  public void checkCanCopyInto(String sourceId,
                               String destinationFolderId,
                               long userIdentityId,
                               String action) throws IllegalAccessException, ObjectNotFoundException {
    documentFileStorage.checkCanCopyInto(sourceId, destinationFolderId, getAclUserIdentity(userIdentityId), action);
  }

  @Override
  public AbstractNode createDocumentFromTemplateDocument(long ownerId,
                                                         String templateDocumentId,
                                                         String destinationFolderId,
                                                         String title,
                                                         long authenticatedUserId) throws IllegalAccessException,
                                                                                   ObjectNotFoundException,
                                                                                   ObjectAlreadyExistsException {
    return documentFileStorage.createDocumentFromTemplateDocument(ownerId,
                                                                  templateDocumentId,
                                                                  destinationFolderId,
                                                                  title,
                                                                  getAclUserIdentity(authenticatedUserId));
  }

  @Override
  public void moveDocument(long ownerId, String fileId, String destPath, long authenticatedUserId, String conflictAction) throws IllegalAccessException, ObjectNotFoundException, ObjectAlreadyExistsException {
     documentFileStorage.moveDocument(ownerId, fileId, destPath, getAclUserIdentity(authenticatedUserId), conflictAction);
  }

  @Override
  public AbstractNode createFolder(long ownerId, String folderId, String folderPath, String name, long authenticatedUserId) throws IllegalAccessException, ObjectAlreadyExistsException, ObjectNotFoundException {
   return documentFileStorage.createFolder(ownerId, folderId, folderPath, name, getAclUserIdentity(authenticatedUserId));
  }

  @Override
  public AbstractNode createFolderPath(String folderId,
                                       List<String> titles,
                                       long authenticatedUserId) throws IllegalAccessException,
                                                                 ObjectAlreadyExistsException,
                                                                 ObjectNotFoundException {
    return documentFileStorage.createFolderPath(folderId, titles, getAclUserIdentity(authenticatedUserId));
  }

  @Override
  public AbstractNode createDocumentFromTemplate(long ownerId, String folderId, String folderPath, String title, String documentType, long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException, ObjectAlreadyExistsException {
    return documentFileStorage.createDocumentFromTemplate(ownerId, folderId, folderPath, title, documentType, getAclUserIdentity(authenticatedUserId));
  }

  @Override
  public void validateUploadedContent(String fileName, String mimeType, byte[] content) {
    documentFileStorage.validateUploadedContent(fileName, mimeType, content);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void validateUploadedFile(String fileName, String mimeType, Path file) {
    documentFileStorage.validateUploadedFile(fileName, mimeType, file);
  }

  @Override
  public void checkUploadConflict(String folderId,
                                  String name,
                                  UploadConflictAction conflictAction,
                                  long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException {
    documentFileStorage.checkUploadConflict(folderId, name, conflictAction, getAclUserIdentity(authenticatedUserId));
  }

  @Override
  public AbstractNode saveUploadedDocument(String folderId,
                                           String uploadId,
                                           String name,
                                           UploadConflictAction conflictAction,
                                           long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException {
    return documentFileStorage.saveUploadedDocument(folderId, uploadId, name, conflictAction, getAclUserIdentity(authenticatedUserId));
  }

  @Override
  @Deprecated(since = "7.3.x")
  public String getNewName(long ownerId, String folderId, String folderPath, String name) throws IllegalAccessException, ObjectAlreadyExistsException, ObjectNotFoundException {
    return documentFileStorage.getNewName(ownerId, folderId, folderPath, name);
  }

  @Override
  public String getNewName(long ownerId,
                           String folderId,
                           String folderPath,
                           String name,
                           long authenticatedUserId) throws IllegalAccessException,
                                                     ObjectAlreadyExistsException,
                                                     ObjectNotFoundException {
    return documentFileStorage.getNewName(ownerId, folderId, folderPath, name, getAclUserIdentity(authenticatedUserId));
  }

  @Override
  public void renameDocument(long ownerId, String documentID, String name, long authenticatedUserId) throws IllegalAccessException, ObjectAlreadyExistsException, ObjectNotFoundException {
    documentFileStorage.renameDocument(ownerId, documentID, name, getAclUserIdentity(authenticatedUserId));
    try {
      listenerService.broadcast(RENAME_FILE_EVENT,this,documentID);
    }
    catch (Exception e){
      LOG.error("cannot broadcast rename_file_event");
    }
  }

  @Override
  public void deleteDocument(String folderPath,String documentId, boolean favorite,long delay, long authenticatedUserId) throws IllegalAccessException {
    jcrDeleteFileStorage.deleteDocument(folderPath, documentId, favorite, true, delay, getAclUserIdentity(authenticatedUserId), authenticatedUserId);
  }

  @Override
  public void undoDeleteDocument(String documentId, long authenticatedUserId) {
    jcrDeleteFileStorage.undoDelete(documentId, authenticatedUserId);
  }

  @Override
  public void deleteDocuments(int actionId,
                              List<AbstractNode> documents,
                              long authenticatedUserId) throws IllegalAccessException {
    jcrDeleteFileStorage.deleteDocuments(actionId, documents, getAclUserIdentity(authenticatedUserId), authenticatedUserId);
  }

  @Override
  public void downloadDocuments(int actionId,
                                List<AbstractNode> documents,
                                long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException {
    documentFileStorage.downloadDocuments(actionId, documents, getAclUserIdentity(authenticatedUserId), authenticatedUserId);
  }

  @Override
  public void updatePermissions(String documentId,  NodePermission nodePermissionEntity, long authenticatedUserId) throws IllegalAccessException {
    Map<String, Set<String>> storedForms = decideAccessChange(documentId, nodePermissionEntity, authenticatedUserId);
    org.exoplatform.services.security.Identity aclIdentity = getAclUserIdentity(authenticatedUserId);
    documentFileStorage.updatePermissions(documentId, nodePermissionEntity, aclIdentity, storedForms);
    nodePermissionEntity.getToShare().keySet().forEach(destId-> {
      if (destId == authenticatedUserId) {
        // A save never shares the document with the user saving it: the access drawer
        // posts back every user it lists, the saver kept as a collaborator included
        return;
      }
      try {
        boolean notifyMember = nodePermissionEntity.getToNotify() != null && nodePermissionEntity.getToNotify().containsKey(destId);
        documentFileStorage.shareDocument(documentId, destId, aclIdentity, notifyMember);
      } catch (IllegalAccessException e) {
        throw new IllegalStateException("Error updating sharing of document'" + documentId + " to identity " + destId, e);
      }
    });
    if (nodePermissionEntity.getToUnShare() != null) {
      nodePermissionEntity.getToUnShare().keySet().forEach(destId -> {
        try {
          documentFileStorage.unShareDocument(documentId, destId, getAclUserIdentity(authenticatedUserId));
        } catch (Exception e) {
          throw new IllegalStateException("Error when unsharing the document " + documentId + "with identity " + destId, e);
        }
      });
    }
  }

  @Override
  public void checkCanUpdatePermissions(String documentId,
                                        NodePermission nodePermissionEntity,
                                        long authenticatedUserId) throws IllegalAccessException {
    decideAccessChange(documentId, nodePermissionEntity, authenticatedUserId);
  }

  @Override
  public void shareDocument(String documentId, long destId, long authenticatedUserId, boolean notifyMember) throws IllegalAccessException {
    checkCanEdit(documentId, authenticatedUserId);
    checkCanChangeAccess(documentId,
                         authenticatedUserId,
                         DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION,
                         (space, settings) -> refuseOutsideShare(documentId, null, null, List.of(destId), space, settings, new HashMap<>()));
    documentFileStorage.shareDocument(documentId, destId, getAclUserIdentity(authenticatedUserId), notifyMember );
  }

  @Override
  public void unShareDocument(String documentId, long destId) throws RepositoryException {
    documentFileStorage.unShareDocument(documentId, destId);
  }

  @Override
  public void notifyMember(String documentId, long destId) throws IllegalAccessException {
    documentFileStorage.notifyMember(documentId, destId);
  }

  @Override
  public boolean canAccess(String documentID, org.exoplatform.services.security.Identity aclIdentity) {
    return documentFileStorage.canAccess(documentID, aclIdentity);
  }

  @Override
  public List<PermissionEntry> getCollaborators(NodePermission nodePermission,
                                                org.exoplatform.services.security.Identity aclIdentity) {
    if (nodePermission == null || nodePermission.getPermissions() == null) {
      return new ArrayList<>();
    } else if (nodePermission.isCanEdit()) {
      return new ArrayList<>(nodePermission.getPermissions());
    } else if (aclIdentity == null) {
      return new ArrayList<>();
    }
    return nodePermission.getPermissions()
                         .stream()
                         .filter(permissionEntry -> isCallerAccess(permissionEntry.getIdentity(), aclIdentity))
                         .collect(Collectors.toCollection(ArrayList::new));
  }

  @Override
  public void checkCanManageAccess(String documentId, long userIdentityId, String action) throws IllegalAccessException {
    checkCanChangeAccess(documentId, userIdentityId, action, (space, settings) -> null);
  }

  @Override
  public void checkCanCreatePublicLink(String documentId, long userIdentityId) throws IllegalAccessException {
    checkCanChangeAccess(documentId,
                         userIdentityId,
                         DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION,
                         (space, settings) -> getSpaceSecurityService().isDocumentsKeptInside(settings) ? DocumentSharingRefusedException.KEPT_INSIDE_PUBLIC_LINK
                                                                                                         : null);
  }

  @Override
  public boolean isKeptInsideSpace(String documentId) {
    try {
      Space space = documentFileStorage.getDocumentSpace(documentId);
      if (space == null) {
        return false;
      }
      SpaceSecurityService securityService = getSpaceSecurityService();
      return securityService.isDocumentsKeptInside(securityService.getSettings(space.getSpaceId()));
    } catch (ObjectNotFoundException e) {
      return true;
    } catch (RuntimeException e) {
      LOG.warn("Whether the space of document {} keeps its documents inside could not be read: shown kept inside", documentId, e);
      return true;
    }
  }

  @Override
  public void checkActivityDocuments(Identity streamOwner, ExoSocialActivity activity, ExoSocialActivity storedActivity) {
    Set<String> documentIds = getActivityDocumentIds(activity);
    Set<String> paths = getActivityDocumentPaths(activity);
    if (storedActivity != null) {
      documentIds.removeAll(getActivityDocumentIds(storedActivity));
      paths.removeAll(getActivityDocumentPaths(storedActivity));
    }
    if (documentIds.isEmpty() && paths.isEmpty()) {
      return;
    }
    Space streamSpace = streamOwner != null && streamOwner.isSpace() ? spaceService.getSpaceByPrettyName(streamOwner.getRemoteId())
                                                                     : null;
    for (KeptInsideDocument document : documentFileStorage.getKeptInsideDocuments(documentIds, paths, getActingAclIdentity())) {
      if (streamSpace == null || streamSpace.getSpaceId() != document.spaceId()) {
        throw new ActivityAttachmentRefusedException(ActivityAttachmentRefusedException.KEPT_INSIDE_ATTACH,
                                                     document.spaceId(),
                                                     document.documentId(),
                                                     ActivityAttachmentRefusedException.ATTACH_ACTION);
      }
    }
  }

  @Override
  public DocumentSpaceAccess getSpaceAccess(String documentId, long userIdentityId) {
    try {
      Identity userIdentity = identityManager.getIdentity(userIdentityId);
      Space space = documentFileStorage.getDocumentSpace(documentId);
      if (space == null) {
        return new DocumentSpaceAccess(userIdentity != null, false);
      }
      SpaceSecurityService securityService = getSpaceSecurityService();
      SpaceSecuritySettings settings = securityService.getSettings(space.getSpaceId());
      return new DocumentSpaceAccess(userIdentity != null
          && securityService.canManageDocumentsAccess(space, settings, userIdentity.getRemoteId()),
                                     securityService.isDocumentsKeptInside(settings));
    } catch (ObjectNotFoundException e) {
      return new DocumentSpaceAccess(false, true);
    } catch (RuntimeException e) {
      LOG.warn("The space settings of document {} could not be read: access shown refused", documentId, e);
      return new DocumentSpaceAccess(false, true);
    }
  }

  /**
   * Decides a change of the document's access on its space's committed
   * settings, read once: "Limit Access Management" first, then the rule of
   * "Keep documents inside the space" the change applies.
   *
   * @param keptInsideRefusal answers the code of the refusal "Keep documents
   *          inside the space" makes for the change, null when it lets it
   *          through
   */
  private void checkCanChangeAccess(String documentId,
                                    long userIdentityId,
                                    String action,
                                    BiFunction<Space, SpaceSecuritySettings, String> keptInsideRefusal) throws IllegalAccessException {
    Identity userIdentity = identityManager.getIdentity(userIdentityId);
    if (userIdentity == null) {
      throw new IllegalAccessException("Can't find user identity with id " + userIdentityId);
    }
    Space space = documentFileStorage.getDocumentSpace(documentId);
    if (space == null) {
      return;
    }
    SpaceSecurityService securityService = getSpaceSecurityService();
    SpaceSecuritySettings settings;
    try {
      settings = securityService.getSettings(space.getSpaceId());
    } catch (ObjectNotFoundException e) {
      // The space was deleted meanwhile: refuse rather than decide on no settings
      throw new DocumentSharingRefusedException(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED,
                                                space.getSpaceId(),
                                                documentId,
                                                action);
    }
    if (!securityService.canManageDocumentsAccess(space, settings, userIdentity.getRemoteId())) {
      throw new DocumentSharingRefusedException(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED,
                                                space.getSpaceId(),
                                                documentId,
                                                action);
    }
    String refusalCode = keptInsideRefusal.apply(space, settings);
    if (refusalCode != null) {
      throw new DocumentSharingRefusedException(refusalCode, space.getSpaceId(), documentId, action);
    }
  }

  /**
   * Under "Keep documents inside the space", refuses a change that adds an
   * identity outside the space to the document's stored access list: one the
   * requested permissions write, or a share destination the list does not hold.
   * An identity the stored list already holds is kept as it is; removing one is
   * no addition, and neither is a membership of a group the list holds whole.
   * The memberships the request gives a group outside the space are compared
   * with the stored ones role by role, each membership with the role the access
   * drawer reads it back as: a role the stored list already gives that group
   * is unchanged, and is written back in its stored form; a role it does not
   * give that group adds its memberships.
   *
   * @param aclIdentity the user who saves the requested permissions, null when
   *          none are requested
   * @param storedForms filled with the stored form of each requested membership
   *          of an unchanged role, which the save writes in its place
   * @return the refusal's code, null when the change adds nothing outside
   */
  private String refuseOutsideShare(String documentId,
                                    NodePermission permissions,
                                    org.exoplatform.services.security.Identity aclIdentity,
                                    Collection<Long> destinationIds,
                                    Space space,
                                    SpaceSecuritySettings settings,
                                    Map<String, Set<String>> storedForms) {
    SpaceSecurityService securityService = getSpaceSecurityService();
    if (!securityService.isDocumentsKeptInside(settings)) {
      return null;
    }
    DocumentAccessChange accessChange = documentFileStorage.getAccessChange(documentId, space, permissions, aclIdentity);
    Set<String> storedIdentities = accessChange.storedIdentities();
    Set<String> addedIdentities = new HashSet<>(accessChange.requestedIdentities());
    addedIdentities.removeAll(storedIdentities);
    Map<String, Set<String>> requestedMembershipsByGroup = accessChange.requestedIdentities()
                                                                       .stream()
                                                                       .filter(DocumentFileServiceImpl::isMembership)
                                                                       .collect(Collectors.groupingBy(DocumentFileServiceImpl::getMembershipGroup,
                                                                                                      Collectors.toSet()));
    for (Long destinationId : destinationIds) {
      String destination = getShareDestination(destinationId);
      if (destination == null) {
        // A destination that cannot be resolved cannot be told inside
        return DocumentSharingRefusedException.KEPT_INSIDE_SHARE;
      } else if (!holdsDestination(storedIdentities, requestedMembershipsByGroup.keySet(), destination)) {
        addedIdentities.add(destination);
      }
    }
    Set<String> users = addedIdentities.stream()
                                       .filter(identity -> !isMembership(identity) && !IdentityConstants.ANY.equals(identity))
                                       .collect(Collectors.toSet());
    Set<String> members = users.isEmpty() ? Set.of() : securityService.getCommittedMembers(space.getSpaceId(), users);
    SpaceAccessClassifier classifier = new SpaceAccessClassifier(space.getGroupId(),
                                                                 members::contains,
                                                                 accessChange.driveRootIdentities());
    requestedMembershipsByGroup.forEach((group, requestedMemberships) -> {
      Set<String> storedMemberships = getStoredMemberships(storedIdentities, group);
      if (storedMemberships.contains(SPACE_GROUP_MEMBERSHIP_PREFIX + group)) {
        // The whole group reaches every membership of it
        addedIdentities.removeAll(requestedMemberships);
        return;
      }
      boolean spaceGroup = spaceService.getSpaceByGroupId(group) != null;
      Map<String, Set<String>> storedByRole = groupByReadBackRole(storedMemberships, spaceGroup);
      groupByReadBackRole(requestedMemberships, spaceGroup).forEach((role, requestedPart) -> {
        Set<String> storedPart = storedByRole.get(role);
        if (storedPart != null
            && requestedPart.stream().anyMatch(membership -> addedIdentities.contains(membership)
                && classifier.isOutside(membership))) {
          addedIdentities.removeAll(requestedPart);
          requestedPart.forEach(membership -> storedForms.put(membership, storedPart));
        }
      });
    });
    return classifier.hasOutsideEntry(addedIdentities) ? DocumentSharingRefusedException.KEPT_INSIDE_SHARE : null;
  }

  /**
   * @return the identity a share to this social identity reaches, as an
   *         access list writes it: a space's whole group ({@code *:<group>})
   *         or a user name; null when it cannot be resolved
   */
  private String getShareDestination(long destinationId) {
    Identity destination = identityManager.getIdentity(destinationId);
    if (destination == null) {
      return null;
    } else if (SpaceIdentityProvider.NAME.equals(destination.getProviderId())) {
      Space destinationSpace = spaceService.getSpaceByPrettyName(destination.getRemoteId());
      return destinationSpace == null ? null : SPACE_GROUP_MEMBERSHIP_PREFIX + destinationSpace.getGroupId();
    } else {
      return destination.getRemoteId();
    }
  }

  /**
   * @param requestedGroups the groups the requested permissions write
   *          memberships of, which decide a share to their space
   * @return whether the stored access list holds the destination: a user's own
   *         entry, or a membership of a space's group that reads back as the
   *         whole group, as a share to the space writes it
   */
  private boolean holdsDestination(Set<String> storedIdentities, Set<String> requestedGroups, String destination) {
    if (!destination.startsWith(SPACE_GROUP_MEMBERSHIP_PREFIX)) {
      return storedIdentities.contains(destination);
    }
    String group = getMembershipGroup(destination);
    return requestedGroups.contains(group)
        || groupByReadBackRole(getStoredMemberships(storedIdentities, group), true).containsKey(PermissionRole.ALL.name());
  }

  /**
   * @return whether the access entry's identity is a group membership, such as
   *         {@code manager:/spaces/team}
   */
  private static boolean isMembership(String identity) {
    return identity.indexOf(':') > 0;
  }

  /**
   * @param membership a membership, such as {@code manager:/spaces/team}
   * @return its group, {@code /spaces/team}
   */
  private static String getMembershipGroup(String membership) {
    return membership.substring(membership.indexOf(':') + 1);
  }

  /**
   * @return the stored memberships, of any type, of exactly this group
   */
  private static Set<String> getStoredMemberships(Set<String> storedIdentities, String group) {
    return storedIdentities.stream()
                           .filter(identity -> isMembership(identity) && getMembershipGroup(identity).equals(group))
                           .collect(Collectors.toSet());
  }

  /**
   * @param memberships memberships of one group
   * @param spaceGroup whether the group is a space's
   * @return the memberships by the role the access drawer reads them back as,
   *         as JCRDocumentsUtil#computeDocumentAcl does: a manager, redactor
   *         or publisher membership of a space's group as
   *         MANAGERS_REDACTORS_PUBLISHERS; any other membership, and every
   *         membership of a group that is not a space's, as ALL
   */
  private static Map<String, Set<String>> groupByReadBackRole(Set<String> memberships, boolean spaceGroup) {
    return memberships.stream()
                      .collect(Collectors.groupingBy(membership -> spaceGroup
                          && MANAGING_MEMBERSHIP_TYPES.contains(membership.substring(0, membership.indexOf(':'))) ? PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name()
                                                                                                                 : PermissionRole.ALL.name(),
                                                     Collectors.toSet()));
  }

  /**
   * Decides an access change before any write: refuses it as
   * {@link #updatePermissions(String, NodePermission, long)} does, and returns
   * the stored forms of the requested memberships the write keeps.
   */
  private Map<String, Set<String>> decideAccessChange(String documentId,
                                                     NodePermission nodePermissionEntity,
                                                     long authenticatedUserId) throws IllegalAccessException {
    // Only an editor's request is decided: nothing of the document's stored
    // access is read for a user who cannot edit it
    checkCanEdit(documentId, authenticatedUserId);
    // Decided once for the whole request, before any write
    Collection<Long> destinationIds = nodePermissionEntity.getToShare() == null ? List.of()
                                                                                : nodePermissionEntity.getToShare().keySet();
    Map<String, Set<String>> storedForms = new HashMap<>();
    org.exoplatform.services.security.Identity aclIdentity = getAclUserIdentity(authenticatedUserId);
    checkCanChangeAccess(documentId,
                         authenticatedUserId,
                         DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION,
                         (space, settings) -> refuseOutsideShare(documentId,
                                                                 nodePermissionEntity,
                                                                 aclIdentity,
                                                                 destinationIds,
                                                                 space,
                                                                 settings,
                                                                 storedForms));
    return storedForms;
  }

  /**
   * Refuses a change of the document's access to a user who cannot edit it,
   * before anything of its stored access is read: the answer is the same
   * whatever its access list and its space's settings.
   */
  private void checkCanEdit(String documentId, long userIdentityId) throws IllegalAccessException {
    if (!hasEditPermissionOnDocument(documentId, userIdentityId)) {
      throw new IllegalAccessException("User " + userIdentityId + " cannot edit document " + documentId);
    }
  }

  /**
   * Answers the user acting in the thread, whose session reads the documents
   * an activity names; null when no user acts, in a job's thread or the
   * system's.
   */
  private org.exoplatform.services.security.Identity getActingAclIdentity() {
    ConversationState conversationState = ConversationState.getCurrent();
    org.exoplatform.services.security.Identity aclIdentity = conversationState == null ? null : conversationState.getIdentity();
    return aclIdentity == null || IdentityConstants.SYSTEM.equals(aclIdentity.getUserId()) ? null : aclIdentity;
  }

  private org.exoplatform.services.security.Identity getAclUserIdentity(long userIdentityId) throws IllegalAccessException{
    Identity userIdentity = identityManager.getIdentity(userIdentityId);
    if (userIdentity == null) {
      throw new IllegalAccessException("Can't find user identity with id " + userIdentityId);
    }
    String username = userIdentity.getRemoteId();
    org.exoplatform.services.security.Identity aclIdentity = identityRegistry.getIdentity(username);
    if (aclIdentity == null) {
      try {
        aclIdentity = authenticator.createIdentity(username);
      } catch (Exception e) {
        throw new IllegalAccessException("Error retrieving user ACL identity with name : " + username);
      }
    }
    return aclIdentity;
  }
  @Override
  public org.exoplatform.services.security.Identity getAclUserIdentity(String username) throws IllegalAccessException{

    org.exoplatform.services.security.Identity aclIdentity = identityRegistry.getIdentity(username);
    if (aclIdentity == null) {
      try {
        aclIdentity = authenticator.createIdentity(username);
      } catch (Exception e) {
        throw new IllegalAccessException("Error retrieving user ACL identity with name : " + username);
      }
    }
    return aclIdentity;
  }

  private org.exoplatform.services.security.Identity getViewerAclIdentity(String username) throws IllegalAccessException {
    if (StringUtils.isBlank(username) || IdentityConstants.ANONIM.equals(username)) {
      return new org.exoplatform.services.security.Identity(IdentityConstants.ANONIM);
    }
    return getAclUserIdentity(username);
  }

  /**
   * Whether an access entry names the caller's own access: the caller, a space
   * the caller is a member of or a group the caller is a member of, whatever
   * the membership type. Only the identity decides, never the entry's
   * permission type, so every entry of an identity gets the same answer.
   *
   * @param identity the identity of the access entry
   * @param aclIdentity the caller's security identity
   * @return true when the identity is the caller or one the caller belongs to
   */
  private boolean isCallerAccess(Identity identity, org.exoplatform.services.security.Identity aclIdentity) {
    if (identity == null) {
      return false;
    } else if (identity.isUser()) {
      return StringUtils.isNotBlank(aclIdentity.getUserId()) && StringUtils.equals(identity.getRemoteId(), aclIdentity.getUserId());
    } else if (identity.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(identity.getRemoteId());
      return space != null && StringUtils.isNotBlank(space.getGroupId()) && aclIdentity.isMemberOf(space.getGroupId());
    } else if (GROUP_PROVIDER_ID.equals(identity.getProviderId())) {
      return StringUtils.isNotBlank(identity.getRemoteId()) && aclIdentity.isMemberOf(identity.getRemoteId());
    }
    return false;
  }

  @Override
  public void updateDocumentDescription(long ownerId,
                                        String documentID,
                                        String description,
                                        long aclIdentity) throws IllegalStateException, IllegalAccessException, RepositoryException {
    description = HTMLSanitizer.sanitize(description);
    documentFileStorage.updateDocumentDescription(ownerId, documentID, description, getAclUserIdentity(aclIdentity));
  }

  @Override
  public void updateAudioTranscription(String documentId, String transcription, long aclIdentity) throws IllegalAccessException {
    documentFileStorage.updateAudioTranscription(documentId, transcription, getAclUserIdentity(aclIdentity));
  }

  @Override
  public void updateAudioTranscription(String documentId, String transcription) {
    documentFileStorage.updateAudioTranscription(documentId, transcription);
  }

  @Override
  public String getAudioTranscription(String documentId, long aclIdentity) throws IllegalAccessException {
    return documentFileStorage.getAudioTranscription(documentId, getAclUserIdentity(aclIdentity));
  }

  @Override
  public String getAudioTranscription(String documentId) {
    return documentFileStorage.getAudioTranscription(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public TranscriptionState getTranscriptionState(String documentId,
                                                  long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    return documentFileStorage.getTranscriptionState(documentId, getAclUserIdentity(aclIdentity));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public TranscriptionState getTranscriptionState(String documentId) throws ObjectNotFoundException {
    return documentFileStorage.getTranscriptionState(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void updateTranscriptionState(String documentId, TranscriptionState state) throws ObjectNotFoundException {
    documentFileStorage.updateTranscriptionState(documentId, state);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean markTranscriptionQueued(String documentId) throws ObjectNotFoundException {
    return documentFileStorage.markTranscriptionQueued(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean clearTranscriptionState(String documentId) throws ObjectNotFoundException {
    return documentFileStorage.clearTranscriptionState(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void completeTranscription(String documentId,
                                    String transcription,
                                    String segments,
                                    TranscriptionState state) throws ObjectNotFoundException {
    documentFileStorage.completeTranscription(documentId, transcription, segments, state);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getTranscriptionSegments(String documentId,
                                         long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    return documentFileStorage.getTranscriptionSegments(documentId, getAclUserIdentity(aclIdentity));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getTranscriptionSegments(String documentId) throws ObjectNotFoundException {
    return documentFileStorage.getTranscriptionSegments(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean saveTranscriptionChapters(String documentId,
                                           String chapters,
                                           long transcriptUpdated) throws ObjectNotFoundException {
    return documentFileStorage.saveTranscriptionChapters(documentId, chapters, transcriptUpdated);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getTranscriptionChapters(String documentId,
                                         long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    return documentFileStorage.getTranscriptionChapters(documentId, getAclUserIdentity(aclIdentity));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public Map<String, String> getTranscriptionSpeakers(String documentId,
                                                      long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    return documentFileStorage.getTranscriptionSpeakers(documentId, getAclUserIdentity(aclIdentity));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void setTranscriptionSpeaker(String documentId,
                                      String speaker,
                                      String identityId,
                                      long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    documentFileStorage.setTranscriptionSpeaker(documentId, speaker, identityId, getAclUserIdentity(aclIdentity));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public DocumentAudience getDocumentAudience(String documentId) throws ObjectNotFoundException {
    return documentFileStorage.getDocumentAudience(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean saveTranscriptionSpeakerSuggestions(String documentId,
                                                     List<TranscriptionSpeakerSuggestion> suggestions,
                                                     long transcriptUpdated) throws ObjectNotFoundException {
    return documentFileStorage.saveTranscriptionSpeakerSuggestions(documentId, suggestions, transcriptUpdated);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public List<TranscriptionSpeakerSuggestion> getTranscriptionSpeakerSuggestions(String documentId,
                                                                                 long aclIdentity) throws IllegalAccessException,
                                                                                                   ObjectNotFoundException {
    return documentFileStorage.getTranscriptionSpeakerSuggestions(documentId, getAclUserIdentity(aclIdentity));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void removeTranscriptionSpeakerSuggestion(String documentId,
                                                   String speaker,
                                                   long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    documentFileStorage.removeTranscriptionSpeakerSuggestion(documentId, speaker, getAclUserIdentity(aclIdentity));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean applyTranscriptionSpeakerSuggestion(String documentId,
                                                     TranscriptionSpeakerSuggestion suggestion,
                                                     long transcriptUpdated,
                                                     long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    return documentFileStorage.applyTranscriptionSpeakerSuggestion(documentId, suggestion, transcriptUpdated, getAclUserIdentity(aclIdentity));
  }

  @Override
  public void createShortcut(String documentId, String destPath, String aclIdentity, String conflictAction) throws IllegalAccessException, ObjectAlreadyExistsException {
    documentFileStorage.createShortcut(documentId, destPath, aclIdentity, conflictAction);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public List<FileVersion> getFileVersions(String fileNodeId, String aclIdentity) {
    if (fileNodeId == null) {
      throw new IllegalArgumentException("file node id is mandatory");
    }
    return documentFileStorage.getFileVersions(fileNodeId, aclIdentity);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public FileVersion updateVersionSummary(String originFileId, String versionId, String summary, String aclIdentity) {
    if (versionId == null) {
      throw new IllegalArgumentException("version id is mandatory");
    }
    if (originFileId == null) {
      throw new IllegalArgumentException("original file id is mandatory");
    }
    return documentFileStorage.updateVersionSummary(originFileId, versionId, summary, aclIdentity);
  }

  /**
   * {@inheritDoc}
   *
   * @return
   */
  @Override
  public FileVersion restoreVersion(String versionId, String aclIdentity) {
    if (versionId == null) {
      throw new IllegalArgumentException("version id is mandatory");
    }
    // The version's content is restored, and the document keeps its current
    // access list; a list not put back on a document of a space is recorded
    // for the retry
    return documentFileStorage.restoreVersion(versionId, aclIdentity, recordsFailedPutBack(versionId));
  }

  /**
   * Decides whether a version restore whose access list cannot be put back is
   * recorded for the retry: for every document of a space (US14), since the
   * version's list is the one the document held when the version was taken,
   * which may name its creator, or lack the entries the space gave it since,
   * or hold an entry outside the space removed since. Recorded when it cannot
   * be decided.
   *
   * @param documentId a document's identifier, or one of its versions'
   */
  private boolean recordsFailedPutBack(String documentId) {
    try {
      return documentFileStorage.getDocumentSpace(documentId) != null;
    } catch (Exception e) {
      LOG.warn("The space of document {} could not be read: a failed put-back of its access list is recorded for the retry",
               documentId,
               e);
      return true;
    }
  }

  @Override
  public boolean canAddDocument(String spaceId, String currentUserName) {
    Space space = spaceService.getSpaceById(spaceId);
    boolean canAdd = false;
    if (space != null) {
      canAdd = spaceService.canRedactOnSpace(space, currentUserName);
    }
    return canAdd;
  }

  @Override
  @Deprecated(since = "7.3.0", forRemoval = true)
  public byte[] getDownloadZipBytes(int actionId, String userName) throws IOException {
    return documentFileStorage.getDownloadZipBytes(actionId,userName);
  }

  @Override
  public Path takeDownloadArchive(int actionId,
                                  String userName) throws ObjectNotFoundException,
                                                   DownloadArchiveNotReadyException,
                                                   IllegalAccessException {
    return documentFileStorage.takeDownloadArchive(actionId, userName);
  }
  @Override
  public void cancelBulkAction(String actionId, String userName) throws ObjectNotFoundException {
    documentFileStorage.cancelBulkAction(actionId, userName);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public FileVersion createNewVersion(String nodeId, String aclIdentity, InputStream newContent) {
    if (nodeId == null) {
      throw new IllegalArgumentException("node id is mandatory");
    }
    if (aclIdentity == null) {
      throw new IllegalArgumentException("User identity id is mandatory");
    }
    return documentFileStorage.createNewVersion(nodeId, aclIdentity, newContent);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void moveDocuments(int actionId, long ownerId, List<AbstractNode> documents, String destPath, long userIdentityId) throws IllegalAccessException {
    documentFileStorage.moveDocuments(actionId, ownerId, documents, destPath, getAclUserIdentity(userIdentityId), userIdentityId);
  }


  public boolean canImport(org.exoplatform.services.security.Identity identity) {
    return documentFileStorage.canImport(identity);
  }

  @Override
  public DocumentsSize getDocumentsSizeStat(long ownerId, long userIdentityId) throws IllegalAccessException,
                                                                               ObjectNotFoundException {
    Identity currentUserIdentity = identityManager.getIdentity(userIdentityId);
    Identity ownerIdentity = identityManager.getIdentity(ownerId);
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException("Owner Identity with id : " + ownerId + " isn't found");
    }
    if (ownerIdentity.isUser() && ownerId != userIdentityId) {
      throw new IllegalAccessException("Current user with identity id : " + userIdentityId
          + " attempts to get the size of private documents of user  with identity id  " + ownerId);
    }
    if (ownerIdentity.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(ownerIdentity.getRemoteId());
      if (!spaceService.hasAccessPermission(space, currentUserIdentity.getRemoteId())) {
        throw new IllegalAccessException("Current user with identity id : " + userIdentityId
            + " attempts to get size of documents of space with identity id " + ownerId + " while it's not a member");
      }
    }
    DocumentsSize documentsSize = new DocumentsSize();
    LocalDate toLocalDate = LocalDate.now();
    LocalDate fromLocalDate = toLocalDate.minusDays(30);
    LocalDateTime from = fromLocalDate.atTime(LocalTime.MIN);
    LocalDateTime to = toLocalDate.atTime(LocalTime.MAX);
    AnalyticsFilter filter = new AnalyticsFilter();
    filter.addEqualFilter("ownerId", String.valueOf(ownerId));
    filter.addEqualFilter("operation", "documentsSize");
    ZonedDateTime zdtStart = ZonedDateTime.of(from, ZoneId.systemDefault());
    ZonedDateTime zdtEnd = ZonedDateTime.of(to, ZoneId.systemDefault());
    filter.addRangeFilter("timestamp",
                          String.valueOf(zdtStart.toInstant().toEpochMilli()),
                          String.valueOf(zdtEnd.toInstant().toEpochMilli()));
    List<StatisticData> stats = analyticsService.retrieveData(filter);
    if (!stats.isEmpty()) {
      StatisticData toStat = stats.get(0);
      documentsSize.setOwnerId(ownerId);
      documentsSize.setToSize(Long.parseLong(String.valueOf(getStatisticParameter(toStat, "size"))));
      documentsSize.setToSizeDate(toStat.getTimestamp());
      documentsSize.setTodaySize(simpleDateFormat.format(new Date())
                                                 .equals(simpleDateFormat.format(new Date(toStat.getTimestamp()))));
      if (stats.size() > 1) {
        StatisticData fromStat = stats.get(stats.size() - 1);
        documentsSize.setFromSize(Long.parseLong(String.valueOf(getStatisticParameter(fromStat, "size"))));
        documentsSize.setFromSizeDate(fromStat.getTimestamp());
        LocalDateTime date = LocalDateTime.ofInstant(Instant.ofEpochMilli(fromStat.getTimestamp()), ZoneId.systemDefault());
        long diff = ChronoUnit.DAYS.between(date, to);
        documentsSize.setDiffDays(diff);
      }
    }
    return documentsSize;
  }

  @Override
  public DocumentsSize addDocumentsSizeStat(long ownerId, long userIdentityId) throws IllegalAccessException,
                                                                               ObjectNotFoundException {
    Identity currentUserIdentity = identityManager.getIdentity(userIdentityId);
    Identity ownerIdentity = identityManager.getIdentity(ownerId);
    StatisticData statisticData = new StatisticData();
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException("Owner Identity with id : " + ownerId + " isn't found");
    }
    if (ownerIdentity.isUser()) {
      if (ownerId != userIdentityId) {
        throw new IllegalAccessException("Current user with identity id : " + userIdentityId
            + " attempts to calculate the size of private documents of user  with identity id  " + ownerId);
      }
      statisticData.setUserId(userIdentityId);
    }
    if (ownerIdentity.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(ownerIdentity.getRemoteId());
      statisticData.setSpaceId(space.getSpaceId());
      if (!spaceService.hasAccessPermission(space, currentUserIdentity.getRemoteId())) {
        throw new IllegalAccessException("Current user with identity id : " + userIdentityId
            + " attempts to calculate size of documents of space with identity id " + ownerId + " while it's not a member");
      }
    }
    org.exoplatform.services.security.Identity aclIdentity = getAclUserIdentity(userIdentityId);
    long size = documentFileStorage.calculateFilesSize(ownerId, aclIdentity);
    statisticData.setModule("Drive");
    statisticData.setSubModule("Documents");
    statisticData.setOperation("documentsSize");
    statisticData.setTimestamp(new Date().getTime());
    statisticData.addKeyword("ownerId", ownerId);
    statisticData.addLong("size", size);
    AnalyticsUtils.addStatisticData(statisticData);
    DocumentsSize documentsSize = getDocumentsSizeStat(ownerId, userIdentityId);
    documentsSize.setTodaySize(true);
    documentsSize.setToSize(size);
    return documentsSize;
  }


  /**
   * {@inheritDoc}
   */
  @Override
  public boolean hasEditPermissionOnDocument(String nodeId, long userIdentityId) throws IllegalAccessException {
    return hasEditPermissionOnDocument(nodeId, getAclUserIdentity(userIdentityId));
  }

  @Override
  public boolean hasEditPermissionOnDocument(String nodeId, org.exoplatform.services.security.Identity aclIdentity) {
    return documentFileStorage.hasEditPermissions(nodeId, aclIdentity);
  }

  @Override
  public void importFiles(String ownerId,
                          String folderId,
                          String folderPath,
                          String uploadId,
                          String conflict,
                          org.exoplatform.services.security.Identity identity,
                          long authenticatedUserId) throws Exception {

    String userName = "";
    Space space = null;
    org.exoplatform.social.core.identity.model.Identity ownerIdentity = StringUtils.isBlank(ownerId) ? null : identityManager.getIdentity(Long.parseLong(ownerId));
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException("Owner Identity with id : " + ownerId + " isn't found");
    }
    if (ownerIdentity.isSpace()) {
      space = spaceService.getSpaceByPrettyName(ownerIdentity.getRemoteId());
      if (!spaceService.hasAccessPermission(space, identity.getUserId())) {
        throw new IllegalAccessException("User " + identity.getUserId() + " attempts to access documents of space "
            + space.getDisplayName() + " while it's not a member");
      }
    } else if (ownerIdentity.isUser()) {
      if (!StringUtils.equals(ownerIdentity.getRemoteId(), identity.getUserId())) {
        throw new IllegalAccessException("User " + identity.getUserId() + " attempts to access private documents of user "
            + ownerIdentity.getRemoteId());
      }
      userName = ownerIdentity.getRemoteId();
    }
    documentFileStorage.importFiles(uploadId,
                                    space,
                                    userName,
                                    folderId,
                                    folderPath,
                                    conflict,
                                    identity,
                                    ownerId,
                                    authenticatedUserId);
  }

  @Override
  @Deprecated(since = "7.3.0", forRemoval = false)
  public List<TrashElementNode> getDeletedDocuments(TrashElementNodeFilter filter) throws RepositoryException {
    String username = getRecycleBinCaller();
    RecycleBinSortField sortField = filter != null && filter.getSortField() == DocumentSortField.NAME ? RecycleBinSortField.NAME
                                                                                                      : RecycleBinSortField.DELETED_DATE;
    RecycleBinFilter binFilter = filter == null ? new RecycleBinFilter()
                                                : new RecycleBinFilter(0, null, sortField, filter.isAscending(), filter.getOffset(), filter.getLimit());
    try {
      return getRecycleBinService().getItems(RecycleBinScope.user(), binFilter, username)
                                   .stream()
                                   .map(DocumentFileServiceImpl::toTrashElement)
                                   .toList();
    } catch (ObjectNotFoundException | IllegalAccessException e) {
      throw new AccessDeniedException(e.getMessage());
    } catch (RecycleBinUnavailableException e) {
      throw new RepositoryException(e.getMessage(), e);
    }
  }

  @Override
  @Deprecated(since = "7.3.0", forRemoval = false)
  public int countDeletedDocuments() {
    try {
      return getRecycleBinService().countItems(RecycleBinScope.user(), null, getRecycleBinCaller());
    } catch (ObjectNotFoundException | IllegalAccessException | AccessDeniedException | RecycleBinUnavailableException e) {
      throw new IllegalStateException("The Recycle Bin of the current user cannot be counted", e);
    }
  }

  @Override
  @Deprecated(since = "7.3.0", forRemoval = false)
  public void restoreDocumentFromTrash(String trashNodePath) throws RepositoryException {
    String username = getRecycleBinCaller();
    RecycleBinItem item = getRecycleBinStorage().getItemAt(trashNodePath);
    if (item == null) {
      throw new PathNotFoundException("No item of a Recycle Bin is at the path " + trashNodePath);
    }
    try {
      getRecycleBinService().restoreItem(item.getId(), getHeldScope(item), username);
    } catch (ObjectNotFoundException e) {
      throw new PathNotFoundException("No item of a Recycle Bin is at the path " + trashNodePath);
    } catch (IllegalAccessException e) {
      throw new AccessDeniedException(e.getMessage());
    } catch (IllegalArgumentException e) {
      // A refused restore: its code is the message of the cause.
      throw new RepositoryException(e.getMessage(), e);
    } catch (RecycleBinUnavailableException e) {
      throw new RepositoryException(e.getMessage(), e);
    }
  }

  @Override
  public void restoreDocumentFromTrash(String documentId, long userIdentityId) throws ObjectNotFoundException,
                                                                                IllegalAccessException,
                                                                                RepositoryException {
    jcrDeleteFileStorage.restoreFromTrash(documentId, getAclUserIdentity(userIdentityId));
  }

  @Override
  @Deprecated(since = "7.3.0", forRemoval = false)
  public void deleteDocumentPermanently(String documentPath) throws ObjectNotFoundException, RepositoryException {
    String username = getRecycleBinCaller();
    RecycleBinItem item = getRecycleBinStorage().getItemAt(documentPath);
    if (item == null) {
      throw new ObjectNotFoundException("No item of a Recycle Bin is at the path " + documentPath);
    }
    try {
      getRecycleBinService().deleteItem(item.getId(), getHeldScope(item), username);
    } catch (IllegalAccessException e) {
      throw new AccessDeniedException(e.getMessage());
    } catch (RecycleBinUnavailableException e) {
      throw new RepositoryException(e.getMessage(), e);
    }
  }

  /**
   * The Recycle Bin service is looked for when it is needed and never kept:
   * it lives in a container that starts after this component.
   */
  RecycleBinService getRecycleBinService() {
    return ExoContainerContext.getService(RecycleBinService.class);
  }

  RecycleBinStorage getRecycleBinStorage() {
    return CommonsUtils.getService(RecycleBinStorage.class);
  }

  /** The user of the current conversation state: the former trash methods name no caller. */
  private static String getRecycleBinCaller() throws AccessDeniedException {
    ConversationState state = ConversationState.getCurrent();
    String username = state == null || state.getIdentity() == null ? null : state.getIdentity().getUserId();
    if (StringUtils.isBlank(username) || IdentityConstants.ANONIM.equals(username)) {
      throw new AccessDeniedException("A Recycle Bin is opened by a user of the platform only");
    }
    return username;
  }

  /**
   * The bin an item is in, as its holder names it: the caller's own for an
   * item of a personal drive, the space's for an item of a space. The bin of
   * any drive an administrator may open is never one of them.
   */
  private RecycleBinScope getHeldScope(RecycleBinItem item) throws AccessDeniedException {
    Identity owner = item.getOwnerId() == null ? null : identityManager.getIdentity(String.valueOf(item.getOwnerId()));
    if (owner != null && owner.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(owner.getRemoteId());
      if (space != null) {
        return RecycleBinScope.space(Long.parseLong(space.getId()));
      }
    } else if (owner != null && owner.isUser()) {
      return RecycleBinScope.user();
    }
    throw new AccessDeniedException("The item " + item.getId() + " is in no Recycle Bin a user holds");
  }

  private static TrashElementNode toTrashElement(RecycleBinItem item) {
    TrashElementNode trashElement = new TrashElementNode();
    trashElement.setId(item.getDocumentId());
    trashElement.setName(item.getName());
    trashElement.setPath(item.getPath());
    trashElement.setRestorePath(item.getRestorePath());
    trashElement.setMimeType(item.getMimeType());
    trashElement.setSize(item.getSize());
    trashElement.setFolder(item.isFolder());
    if (item.getDeletedDate() != null) {
      trashElement.setModifiedDate(item.getDeletedDate());
    }
    return trashElement;
  }

  @Override
  @Deprecated(since = "7.3.0", forRemoval = false)
  public void deleteDocumentsPermanently(int actionId, List<AbstractNode> trashElementNodes, long userIdentityId) throws IllegalAccessException {
    startTrashBulkAction(actionId, ActionType.PERMANENTLY_DELETE, trashElementNodes, userIdentityId);
  }

  @Override
  @Deprecated(since = "7.3.0", forRemoval = false)
  public void restoreDocuments(int actionId, List<AbstractNode> trashElementNodes, long userIdentityId) throws IllegalAccessException {
    startTrashBulkAction(actionId, ActionType.RESTORE, trashElementNodes, userIdentityId);
  }

  /**
   * The former bulk actions of the trash name their items by path and no
   * bin: each item is looked for at its turn and acted on through the bin
   * the user holds it in.
   */
  private void startTrashBulkAction(int actionId,
                                    ActionType actionType,
                                    List<AbstractNode> trashElementNodes,
                                    long userIdentityId) throws IllegalAccessException {
    org.exoplatform.services.security.Identity aclIdentity = getAclUserIdentity(userIdentityId);
    String username = aclIdentity.getUserId();
    if (StringUtils.isBlank(username) || IdentityConstants.ANONIM.equals(username)) {
      throw new IllegalAccessException("A Recycle Bin is opened by a user of the platform only");
    }
    // Looked for here, on the thread of the request: the action runs on another.
    RecycleBinService recycleBinService = getRecycleBinService();
    RecycleBinStorage recycleBinStorage = getRecycleBinStorage();
    Map<String, String> pathsByKey = new LinkedHashMap<>();
    for (AbstractNode node : trashElementNodes) {
      pathsByKey.put(node.getId() == null ? node.getPath() : node.getId(), node.getPath());
    }
    ActionData actionData = new ActionData();
    actionData.setActionId(String.valueOf(actionId));
    actionData.setActionType(actionType.name());
    actionData.setIdentity(aclIdentity);
    actionData.setUserName(username);
    actionData.setNumberOfItems(pathsByKey.size());
    jcrDeleteFileStorage.executeBulkAction(actionData, new ArrayList<>(pathsByKey.keySet()), key -> {
      RecycleBinItem item = recycleBinStorage.getItemAt(pathsByKey.get(key));
      if (item == null) {
        return false;
      }
      try {
        if (actionType == ActionType.RESTORE) {
          recycleBinService.restoreItem(item.getId(), getHeldScope(item), username);
        } else {
          recycleBinService.deleteItem(item.getId(), getHeldScope(item), username);
        }
        return true;
      } catch (ObjectNotFoundException e) {
        return false;
      }
    });
  }

  @Override
  public AbstractNode getDocumentById(String documentId, String aclIdentity) throws IllegalAccessException, ObjectNotFoundException{
    return documentFileStorage.getDocumentById(documentId, aclIdentity);
  }

  @Override
  public FileContent getDocumentContent(String documentId, String aclIdentity) throws ObjectNotFoundException {
    // a content handed to a caller is a download, decided for the user the read is then made for
    try {
      documentFileStorage.checkContentRead(documentId, aclIdentity, ContentReadKind.DOWNLOAD);
    } catch (DocumentSharingRefusedException e) {
      throw refusedHandedContent(e, aclIdentity);
    }
    return documentFileStorage.getDocumentContent(documentId, aclIdentity);
  }

  /**
   * Logs the refusal of a content handed to a caller that may do anything with
   * it, a download, on the MCP channel: every caller of these reads is an MCP
   * tool, the e-mail drafts'.
   *
   * @return the refusal to throw, carried unchecked
   */
  private static DocumentContentRefusedException refusedHandedContent(DocumentSharingRefusedException refusal, String username) {
    refusal.audit(username, DocumentSharingRefusedException.MCP_CHANNEL);
    return new DocumentContentRefusedException(refusal);
  }

  @Override
  public DocumentContentRead getDocumentContent(String documentId,
                                                String aclIdentity,
                                                boolean download) throws ObjectNotFoundException, IllegalAccessException {
    // decided before the content is opened: a refused read opens nothing
    boolean keptInsideSpace = documentFileStorage.checkContentRead(documentId,
                                                                   aclIdentity,
                                                                   download ? ContentReadKind.DOWNLOAD : ContentReadKind.DISPLAY);
    FileContent content = documentFileStorage.getDocumentContent(documentId, aclIdentity);
    return content == null ? null : new DocumentContentRead(content, keptInsideSpace);
  }

  @Override
  @Deprecated(since = "7.3.0", forRemoval = true)
  public FileContent getImageThumbnailContent(String fileType,
                                              String documentId,
                                              String userName,
                                              int width,
                                              int height) throws Exception {
    return getImageThumbnailRead(fileType, documentId, userName, width, height).content();
  }

  @Override
  public DocumentContentRead getImageThumbnailRead(String fileType,
                                                   String documentId,
                                                   String userName,
                                                   int width,
                                                   int height) throws Exception {
    if (!canAccess(documentId, getViewerAclIdentity(userName))) {
      throw new IllegalAccessException("User " + userName + " can't access document " + documentId);
    }
    boolean keptInsideSpace = false;
    if (DocumentsImageThumbnailPlugin.DOCUMENTS_IMAGE.equals(fileType)) {
      // decided before any thumbnail, stored or not, is read: under "Keep
      // documents inside the space" an image thumbnail serves an image only,
      // in an answer no cache stores
      keptInsideSpace = documentFileStorage.checkContentRead(documentId, userName, ContentReadKind.IMAGE);
    }
    FileItem image = readPreview(fileType, documentId, userName);
    if (image != null) {
      FileInfo imageInfo = image.getFileInfo();
      return new DocumentContentRead(new FileContent(String.valueOf(imageInfo.getId()),
                                                     imageInfo.getName(),
                                                     imageInfo.getMimetype(),
                                                     image.getAsStream(),
                                                     imageInfo.getUpdatedDate()),
                                     keptInsideSpace);
    } else
      throw new ObjectNotFoundException("Image with id : " + documentId + " isn't found");
  }

  /**
   * Reads the preview through {@link #previewReads}. A read joined to another
   * user's read that failed does not take that read's failure: it runs its own
   * read, so that its outcome is its own.
   */
  private FileItem readPreview(String fileType, String documentId, String userName) throws Exception {
    PreviewRead previewRead = new PreviewRead(fileType, documentId, userName, new AtomicBoolean());
    FileItem image;
    try {
      image = previewReads.get(previewRead, fileType + "/" + documentId);
    } catch (IllegalStateException e) {
      if (!previewRead.ranTheRead().get()) {
        return createPreview(previewRead);
      }
      // The read's own failure, unwrapped from the join
      if (e.getCause() instanceof ExecutionException executionException
          && executionException.getCause() instanceof Exception cause) {
        throw cause;
      }
      throw e;
    }
    if (image == null && Thread.currentThread().isInterrupted()) {
      throw new InterruptedException("Preview read of document " + documentId + " interrupted");
    }
    return image;
  }

  private FileItem createPreview(PreviewRead previewRead) throws Exception {
    return imageThumbnailService.getOrCreateThumbnail(previewRead.fileType(),
                                                      previewRead.documentId(),
                                                      previewRead.userName(),
                                                      PREVIEW_SIZE,
                                                      PREVIEW_SIZE);
  }

  @Override
  public FileItem createThumbnail(String fileType, FileContent file, String userName, int width, int height) throws Exception {
    if (!VIDEO_THUMBNAIL_TYPE.equals(fileType)) {
      throw new IllegalArgumentException("thumbnail_type_not_supported");
    }
    if (!hasEditPermissionOnDocument(file.getId(), getAclUserIdentity(userName))) {
      throw new IllegalAccessException("User " + userName + " can't edit document " + file.getId());
    }
    FileItem image = imageThumbnailService.getThumbnail(fileType + file.getId(), PREVIEW_SIZE, PREVIEW_SIZE);
    if (image != null) {
      imageThumbnailService.deleteThumbnails(fileType, file.getId());
    }
    return imageThumbnailService.createThumbnail(fileType + file.getId(), file, userName, PREVIEW_SIZE, PREVIEW_SIZE);
  }

  public AbstractNode getDocumentById(String documentId) {
    return documentFileStorage.getDocumentById(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getDocumentSpaceGroupId(String documentId) {
    return documentFileStorage.getDocumentSpaceGroupId(documentId);
  }

  @Override
  public String getDocumentPathInDrive(String documentId,
                                       long ownerId,
                                       long authenticatedUserId) throws ObjectNotFoundException, IllegalAccessException {
    return documentFileStorage.getDocumentPathInDrive(documentId, ownerId, getAclUserIdentity(authenticatedUserId));
  }

  @Override
  public void setDocumentVisibility(long ownerId, String documentID, Boolean hidden, long authenticatedUserId) throws Exception {
    documentFileStorage.setDocumentVisibility(ownerId, documentID, hidden, getAclUserIdentity(authenticatedUserId));
  }

  @Override
  public List<Long> getDocumentCategoryIds(String documentId) {
    return getCategoryLinkService().getLinkedIds(new CategoryObject(DocumentCategoryPlugin.OBJECT_TYPE,
            String.valueOf(documentId),
            0L));
  }

  @SneakyThrows
  @Override
  public List<Long> getDocumentCategoryIds(long spaceIdentityId, String userName) {
    return documentFileStorage.getDocumentCategoryIds(spaceIdentityId, getAclUserIdentity(userName));
  }

  private Object getStatisticParameter(StatisticData statisticData, String fieldName) {
    if (statisticData == null || statisticData.getParameters() == null || StringUtils.isBlank(fieldName)) {
      return null;
    }
    Map<String, Object> parameters = statisticData.getParameters();
    for (int i = AnalyticsUtils.MAX_ALTERNATIVE_FIELD_COUNT; i >= 1; i--) {
      String alternativeFieldName = AnalyticsUtils.getAlternativeFieldName(fieldName, i);
      if (parameters.containsKey(alternativeFieldName)) {
        return parameters.get(alternativeFieldName);
      }
    }
    return parameters.get(fieldName);
  }

  protected SpaceSecurityService getSpaceSecurityService() {
    if (spaceSecurityService == null) {
      spaceSecurityService = CommonsUtils.getService(SpaceSecurityService.class);
    }
    return spaceSecurityService;
  }

  private CategoryLinkService getCategoryLinkService() {
    if (categoryLinkService == null) {
      categoryLinkService = CommonsUtils.getService(CategoryLinkService.class);
    }
    return categoryLinkService;
  }

  @Override
  public void synchronizeSpacePermissions(Space space) {
    synchronizeSpacePermissions(space, isRedactionalSpace(space));
  }

  public void synchronizeSpacePermissions(Space space, boolean targetRedactionalMode) {
    if (space == null) {
      return;
    }
    Session session = null;
    try {
      ManageableRepository repository = repositoryService.getCurrentRepository();
      session = repository.getSystemSession(repository.getConfiguration().getDefaultWorkspaceName());
      Node spaceRootNode = getGroupNode(session, space.getGroupId());
      if (spaceRootNode != null) {
        synchronizeNodePermissions(space, targetRedactionalMode, spaceRootNode);
        synchronizeChildrenPermissions(space, targetRedactionalMode, spaceRootNode);
      }
    } catch (OperationCancelledException e) {
      LOG.info("Permission update cancelled for space width id '{}'", space.getId());
    } catch (Exception e) {
      LOG.error("Error updating permissions of space width id '{}'", space.getId(), e);
    } finally {
      if (session != null) {
        session.logout();
      }
    }
  }

  private void synchronizeChildrenPermissions(Space space,
                                              boolean targetRedactionalMode,
                                              Node parentNode) throws RepositoryException,
          OperationCancelledException {
    NodeIterator children = parentNode.getNodes();
    while (children.hasNext()) {
      Node child = children.nextNode();
      try {
        synchronizeNodePermissions(space, targetRedactionalMode, child);
        synchronizeChildrenPermissions(space, targetRedactionalMode, child);
      } catch (OperationCancelledException e) {
        throw e;
      } catch (Exception e) {
        LOG.warn("Error applying permissions to a child node in space width id '{}', continuing", space.getId(), e);
      }
    }
  }

  private void synchronizeNodePermissions(Space space,
                                          boolean targetRedactionalMode,
                                          Node node) throws RepositoryException,
          OperationCancelledException {
    assertRedactionalModeStillExpected(space, targetRedactionalMode);
    if (DocumentUtils.shouldRewriteSpacePermissions(node, space.getGroupId(), targetRedactionalMode)) {
      Map<String, String[]> permissions = DocumentUtils.buildPermissionsForTargetMode(node, space.getGroupId(), targetRedactionalMode);
      ((ExtendedNode) node).setPermissions(permissions);
      node.save();
    }
  }

  private void assertRedactionalModeStillExpected(Space space,
                                                  boolean expectedRedactionalMode) throws OperationCancelledException {
    Space currentSpace = spaceService.getSpaceById(space.getSpaceId());
    if (isRedactionalSpace(currentSpace) != expectedRedactionalMode) {
      throw new OperationCancelledException();
    }
  }

  private boolean isRedactionalSpace(Space space) {
    return space != null && spaceService.hasRedactor(space);
  }

  private Node getGroupNode(Session session, String groupId) throws RepositoryException {
    String groupsHomePath = getGroupsPath();
    String groupPath = groupsHomePath + groupId + "/" + DOCUMENTS_NODE;
    if (session.itemExists(groupPath)) {
      return (Node) session.getItem(groupPath);
    }
    return null;
  }

  private String getGroupsPath() {
    if (groupsPath != null) {
      return groupsPath;
    }
    groupsPath = nodeHierarchyCreator.getJcrPath(GROUPS_PATH_ALIAS);
    if (StringUtils.isBlank(groupsPath)) {
      groupsPath = DEFAULT_GROUPS_HOME_PATH;
    }
    return groupsPath;
  }

  /**
   * @return the identifiers of the documents an activity names: its files' and
   *         those of its {@code id} and {@code nodeUUID} parameters
   */
  private Set<String> getActivityDocumentIds(ExoSocialActivity activity) {
    Set<String> documentIds = new LinkedHashSet<>();
    if (activity.getFiles() != null) {
      activity.getFiles()
              .stream()
              .map(ActivityFile::getId)
              .filter(StringUtils::isNotBlank)
              .forEach(documentIds::add);
    }
    documentIds.addAll(getActivityParamValues(activity, ACTIVITY_DOCUMENT_ID_PARAMS));
    return documentIds;
  }

  /**
   * @return the paths an activity names: those of its {@code DOCPATH} and
   *         {@code nodePath} parameters, and the destination folder of a file
   *         it uploads, whose space holds the document the upload creates
   */
  private Set<String> getActivityDocumentPaths(ExoSocialActivity activity) {
    Set<String> paths = new LinkedHashSet<>(getActivityParamValues(activity, ACTIVITY_DOCUMENT_PATH_PARAMS));
    if (activity.getFiles() != null) {
      activity.getFiles()
              .stream()
              .filter(file -> StringUtils.isBlank(file.getId()) && StringUtils.isNotBlank(file.getUploadId()))
              .map(ActivityFile::getDestinationFolder)
              .filter(StringUtils::isNotBlank)
              .forEach(paths::add);
    }
    return paths;
  }

  /**
   * @param params the parameter names, in lower case, matched whatever the
   *          case of the activity's keys
   */
  private List<String> getActivityParamValues(ExoSocialActivity activity, Set<String> params) {
    if (activity.getTemplateParams() == null) {
      return List.of();
    }
    return activity.getTemplateParams()
                   .entrySet()
                   .stream()
                   .filter(param -> param.getKey() != null && params.contains(param.getKey().toLowerCase(Locale.ROOT)))
                   .map(Map.Entry::getValue)
                   .filter(StringUtils::isNotBlank)
                   .flatMap(value -> Arrays.stream(StringUtils.splitByWholeSeparator(value, ACTIVITY_PARAM_SEPARATOR)))
                   .map(StringUtils::trim)
                   .filter(StringUtils::isNotBlank)
                   .toList();
  }

}
