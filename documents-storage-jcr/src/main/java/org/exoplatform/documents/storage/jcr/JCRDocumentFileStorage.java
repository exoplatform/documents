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
package org.exoplatform.documents.storage.jcr;

import static org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil.*;
import static org.exoplatform.documents.storage.jcr.util.NodeTypeConstants.DOCUMENT_CATEGORY_IDS;
import static org.exoplatform.documents.storage.jcr.util.NodeTypeConstants.EXO_SYMLINK;
import static org.gatein.common.net.URLTools.SLASH;

import java.io.*;
import java.net.URLDecoder;
import java.security.AccessControlException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.jcr.*;
import javax.jcr.query.Query;
import javax.jcr.query.QueryResult;
import javax.jcr.version.Version;
import javax.jcr.version.VersionIterator;
import javax.ws.rs.core.Response;
import javax.xml.transform.dom.DOMSource;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.fileupload2.core.FileUploadException;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.commons.comparators.NaturalComparator;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.commons.utils.PropertyManager;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.commons.utils.IOUtil;
import org.exoplatform.documents.constant.ContentReadKind;
import org.exoplatform.documents.constant.TranscriptionStatus;
import org.exoplatform.documents.constant.UploadConflictAction;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.exception.DownloadArchiveNotReadyException;
import org.exoplatform.documents.exception.DownloadEndedRefusedException;
import org.exoplatform.documents.model.*;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.bulkactions.ActionThread;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkStorageActionService;
import org.exoplatform.documents.storage.jcr.bulkactions.DownloadSpaceCheck;
import org.exoplatform.documents.storage.jcr.search.DocumentFileSearchResult;
import org.exoplatform.documents.storage.jcr.search.DocumentPagedTextExtractor;
import org.exoplatform.documents.storage.jcr.search.DocumentSearchServiceConnector;
import org.exoplatform.documents.storage.jcr.search.DocumentTextExtractor;
import org.exoplatform.documents.storage.jcr.util.ContentSource;
import org.exoplatform.documents.storage.jcr.util.DownloadWalkFilter;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.JCRSQLUtil;
import org.exoplatform.documents.storage.jcr.util.NodeNameUtil;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.documents.storage.jcr.util.SessionBoundInputStream;
import org.exoplatform.documents.storage.jcr.util.Utils;
import org.exoplatform.services.document.DocumentReaderService;
import org.exoplatform.services.cms.documents.DocumentService;
import org.exoplatform.services.context.DocumentContext;
import org.exoplatform.services.cms.documents.NewDocumentTemplate;
import org.exoplatform.services.cms.documents.NewDocumentTemplateProvider;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.BasePath;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.link.NodeFinder;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessControlEntry;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.ext.utils.VersionHistoryUtils;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.jcr.impl.core.SessionImpl;
import org.exoplatform.services.jcr.impl.core.query.QueryImpl;
import org.exoplatform.services.jcr.impl.util.EntityCollection;
import org.exoplatform.services.jcr.util.Text;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.metadata.tag.TagService;
import org.exoplatform.social.metadata.tag.model.TagName;
import org.exoplatform.social.metadata.tag.model.TagObject;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadFileValidator;
import org.exoplatform.upload.UploadService;
import org.exoplatform.wcm.connector.FileUploadHandler;

import io.meeds.portal.thumbnail.model.FileContent;
import lombok.SneakyThrows;

public class JCRDocumentFileStorage implements DocumentFileStorage {

  /** How long a request waits for a speaker lock, in milliseconds; shortened by the tests only. */
  static long                                       speakerLockWaitMillis       = 30_000;

  /** The refusal of a folder title the storage can't name a folder after */
  private static final String INVALID_FOLDER_NAME_MESSAGE    =
                                                          "The folder name '%s' is not valid: a folder name can't hold any of < \\ > : \" / | ? * and can't be only an extension. Ask the user for another name.";

  /** The refusal of a folder title whose node is taken by an item that is not a plain folder */
  private static final String UNREUSABLE_FOLDER_NAME_MESSAGE =
                                                             "An item named '%s' already exists in this folder but can't be reused as a folder (a file, a hidden folder or a shortcut): pick another folder name.";

  private static final String                       COLLABORATION               = "collaboration";

  /**
   * The fewest rows a folder listing reads at once, so a listing whose rows
   * hold children it leaves out isn't read one row at a time.
   */
  private static final int                          MIN_CHILDREN_ROWS_READ      = 20;

  private static final String                       ROOT_PATH                   = "/";

  private static final List<String>                 FOLDER_NODE_TYPES           = List.of(NodeTypeConstants.NT_UNSTRUCTURED,
                                                                                          NodeTypeConstants.NT_FOLDER,
                                                                                          NodeTypeConstants.EXO_SYMLINK,
                                                                                          NodeTypeConstants.CSS_FOLDER,
                                                                                          NodeTypeConstants.JS_FOLDER,
                                                                                          NodeTypeConstants.LINK_FOLDER,
                                                                                          NodeTypeConstants.WEB_FOLDER);

  private static final List<String>                 FILE_MIME_TYPES             = List.of("image/bmp",
                                                                                          "image/jpeg",
                                                                                          "image/webp",
                                                                                          "image/png",
                                                                                          "image/gif",
                                                                                          "image/avif",
                                                                                          "image/tiff",
                                                                                          "application/pdf",
                                                                                          "application/zip",
                                                                                          "application/vnd.rar",
                                                                                          "video/mp4",
                                                                                          "video/mpeg",
                                                                                          "video/ogg",
                                                                                          "video/webm",
                                                                                          "video/3gpp",
                                                                                          "video/x-msvideo",
                                                                                          "text/plain",
                                                                                          "application/rtf",
                                                                                          "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                                                                          "application/vnd.openxmlformats-officedocument.wordprocessingml.document.form",
                                                                                          "application/vnd.oasis.opendocument.text",
                                                                                          "application/vnd.ms-excel",
                                                                                          "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                                                                          "application/vnd.openxmlformats-officedocument.presentationml.presentation");

  /**
   * Files larger than this many MB are not read part by part: the largest
   * file a user can attach in the UI, so any file attached there can be read.
   */
  public static final String                        PAGED_TEXT_MAX_SIZE_MB_PROPERTY          = "exo.social.composer.maxFileSizeInMB";

  /** The text read part by part is cut at this many characters. */
  public static final String                        PAGED_TEXT_MAX_CHARS_PROPERTY            =
                                                                                         "exo.documents.textExtraction.paged.maxChars";

  /**
   * Extracting a file read part by part is abandoned after this many seconds.
   * A file read by a platform reader that builds its whole text before giving
   * any, an older Office, an Outlook or an OpenDocument file for instance, is
   * not stopped: it keeps the one extraction thread until it ends.
   */
  public static final String                        PAGED_TEXT_TIMEOUT_SECONDS_PROPERTY      =
                                                                                         "exo.documents.textExtraction.paged.timeoutSeconds";

  /** A caller waits this many seconds for a file's extraction before being told to ask again. */
  public static final String                        PAGED_TEXT_WAIT_SECONDS_PROPERTY         =
                                                                                         "exo.documents.textExtraction.paged.waitSeconds";

  /** The texts extracted to be read part by part take at most this many MB on disk. */
  public static final String                        PAGED_TEXT_CACHE_MAX_MB_PROPERTY         =
                                                                                         "exo.documents.textExtraction.paged.cacheMaxMb";

  /** The UI's own default for the largest file attached. */
  private static final long                         DEFAULT_PAGED_TEXT_MAX_SIZE_MB           = 200;

  private static final long                         DEFAULT_PAGED_TEXT_MAX_CHARS             = 20_000_000;

  private static final long                         DEFAULT_PAGED_TEXT_TIMEOUT_SECONDS       = 300;

  private static final long                         DEFAULT_PAGED_TEXT_WAIT_SECONDS          = 25;

  private static final long                         DEFAULT_PAGED_TEXT_CACHE_MAX_MB          = 512;

  private final SpaceService                        spaceService;

  private final RepositoryService                   repositoryService;

  private final IdentityManager                     identityManager;

  private final NodeHierarchyCreator                nodeHierarchyCreator;

  private final DocumentSearchServiceConnector      documentSearchServiceConnector;

  private final ListenerService                     listenerService;

  private final UploadService                       uploadService;

  private final IdentityRegistry                    identityRegistry;

  private final ActivityManager                     activityManager;

  private final BulkStorageActionService            bulkStorageActionService;

  private final DocumentService                     documentService;

  /** Tells a node in the trash, which a public link no longer serves. */
  private final TrashStorage                        trashStorage;

  private FileUploadHandler                         fileUploadHandler;

  /** Files of this many MB or larger are not read to extract their text on the fly. */
  public static final String                        TEXT_EXTRACTION_MAX_SIZE_MB_PROPERTY     =
                                                                                         "exo.documents.textExtraction.maxFileSizeMb";

  /** The text extracted on the fly is cut at this many characters. */
  public static final String                        TEXT_EXTRACTION_MAX_CHARS_PROPERTY       =
                                                                                         "exo.documents.textExtraction.maxChars";

  /** An on-the-fly text extraction taking longer than this many seconds is abandoned. */
  public static final String                        TEXT_EXTRACTION_TIMEOUT_SECONDS_PROPERTY =
                                                                                         "exo.documents.textExtraction.timeoutSeconds";

  // the same as the search index's own content extraction: FileindexingConnector's
  // documents.content.max.size.mb, not set by the platform configuration, so 10 MB
  private static final long                         DEFAULT_TEXT_EXTRACTION_MAX_SIZE_MB      = 10;

  private static final long                         DEFAULT_TEXT_EXTRACTION_MAX_CHARS        = 1_000_000;

  /**
   * The locks that serialize the naming of a file's speakers on this server, by
   * file (EXO-92123): a save rewrites all the names of the file from what it
   * read, so two at once would drop one, and a new transcript drops them, which
   * a save then must not bring back.
   */
  private static final ReentrantLock[]              SPEAKER_LOCKS                            =
                                                                  Stream.generate(ReentrantLock::new)
                                                                        .limit(64)
                                                                        .toArray(ReentrantLock[]::new);


  private static final long                         DEFAULT_TEXT_EXTRACTION_TIMEOUT_SECONDS  = 20;

  /** How a stored speaker proposal says its evidence is strong (EXO-92126). */
  private static final String                       SUGGESTION_STRONG                        = "strong";

  /** How a stored speaker proposal says its evidence is not strong. */
  private static final String                       SUGGESTION_LIKELY                        = "likely";

  /** How a stored speaker proposal says it was applied without waiting for a person. */
  private static final String                       SUGGESTION_AUTO                          = "auto";

  /** How a stored speaker proposal says it waits for a person. */
  private static final String                       SUGGESTION_MANUAL                        = "manual";

  private volatile DocumentTextExtractor            textExtractor;

  private volatile DocumentPagedTextExtractor       pagedTextExtractor;

  private final String                              EVENT_DOCUMENT_MOVED        = "exo-document-moved";

  private final String                              DEST_PATH                   = "destPath";

  private final String                              SRC_PATH                    = "srcPath";

  private final String                              DATE_FORMAT                 = "yyyy-MM-dd";

  private final String                              SPACE_PATH_PREFIX           = "/Groups/spaces/";

  private final SimpleDateFormat                    formatter                   = new SimpleDateFormat(DATE_FORMAT);

  private static final String                       GROUP_ADMINISTRATORS        = "*:/platform/administrators";

  private static final MembershipEntry              ADMINISTRATORS_MEMBERSHIP   = MembershipEntry.parse(GROUP_ADMINISTRATORS);
  /**
   * The message code of a move refused because the user may not add to its
   * destination (D-37)
   */
  private static final String                       CANNOT_ADD_TO_FOLDER        = "cannot_add_to_folder";

  /** The message code of a shortcut refused because its destination is not a folder */
  private static final String                       DESTINATION_IS_NOT_A_FOLDER = "destination_is_not_a_folder";

  /** The key of the add right in {@link #countNodeAccessList}, which a write's precheck reads (D-37) */
  private static final String                       CAN_ADD                     = "canAdd";

  /** The memberships of a space's group whose holders write its drive in every mode */
  private static final List<String>                 SPACE_WRITER_MEMBERSHIP_TYPES = List.of("manager", "redactor", "publisher");

  private static final String                       SPACE_PROVIDER_ID           = "space";

  private static final String                       SHARED_FOLDER_NAME          = "Shared";

  private static final String                       EOO_COMMENT_ID              = "eoo:commentId";

  private static final String                       NODE_NOT_FOUND_MESSAGE      = "Node with id %s not found";

  private static final String                       ADD_TAG_DOCUMENT            = "add_tag_document";

  private static final String                       KEEP_BOTH                   = "keepBoth";

  private static final String                       CREATE_NEW_VERSION          = "createNewVersion";

  /** The source the Documents app names when it files an upload. */
  private static final String                       UPLOAD_SOURCE_NEW_APP       = "newApp";

  private static final String                       ZIP_PREFIX                  = "downloadzip";

  public static final String                        TEMP_DOWNLOAD_FOLDER_PREFIX = "temp_download";

  public static final String                        TEMP_IMPORT_FOLDER_PREFIX   = "temp_import";

  /**
   * The event ecms broadcasts when a blank document is created from the
   * platform's templates (ecms {@code DocumentServiceImpl.CREATE_DOC_NEW_APP}),
   * registered on ecms-social-integration's {@code AnalyticsDocumentsListener},
   * which records it as the {@code documentCreated} operation. Broadcast here
   * for a document created from a template document, so both creation paths
   * record one creation.
   */
  public static final String                        CREATE_DOCUMENT_EVENT       = "exo.create.doc.newApp";

  private static final String                       ZIP_EXTENSION               = ".zip";

  static final String                               DOCUMENT_CATEGORY_IDS_QUERY = "SELECT exo:categoryIds FROM nt:base " +
      "WHERE 'mix:documentsCategory' IN jcr:mixinTypes " +
      "AND jcr:path LIKE '%s/%%' " +
      "AND (jcr:primaryType = 'nt:file' OR jcr:primaryType = 'exo:symlink')";

  static final String                               SYMLINKS_TARGETING_QUERY    = "SELECT * FROM exo:symlink " +
      "WHERE jcr:path LIKE '%s/%%' " +
      "AND (%s)";

  private static final String                       TEMP_DIRECTORY_PATH         = "java.io.tmpdir";

  private static Map<Long, List<SymlinkNavigation>> symlinksNavHistory          = new HashMap<>();

  private static final Log                          LOG                         =
                                                        ExoLogger.getLogger(JCRDocumentFileStorage.class);

  /** A node path in the {@code Documents} drive of a space, the space's group name captured. */
  private static final Pattern                      SPACE_DRIVE_PATH            = Pattern.compile("/Groups/spaces/([^/\\[\\]]+)/Documents(?:/.*)?");

  public JCRDocumentFileStorage(NodeHierarchyCreator nodeHierarchyCreator,
                                RepositoryService repositoryService,
                                DocumentSearchServiceConnector documentSearchServiceConnector,
                                IdentityManager identityManager,
                                SpaceService spaceService,
                                ListenerService listenerService,
                                UploadService uploadService,
                                IdentityRegistry identityRegistry,
                                ActivityManager activityManager,
                                BulkStorageActionService bulkStorageActionService,
                                DocumentService documentService,
                                TrashStorage trashStorage) {
    this.identityManager = identityManager;
    this.spaceService = spaceService;
    this.repositoryService = repositoryService;
    this.nodeHierarchyCreator = nodeHierarchyCreator;
    this.documentSearchServiceConnector = documentSearchServiceConnector;
    this.listenerService = listenerService;
    this.uploadService = uploadService;
    this.identityRegistry = identityRegistry;
    this.activityManager = activityManager;
    this.bulkStorageActionService = bulkStorageActionService;
    this.documentService = documentService;
    this.trashStorage = trashStorage;
  }

  @Override
  @SneakyThrows
  public FolderNode getSpaceRootFolder(long spaceId, Identity aclIdentity) throws ObjectNotFoundException {
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw new ObjectNotFoundException("Space with id %s doesn't exist".formatted(spaceId));
    }
    org.exoplatform.social.core.identity.model.Identity spaceIdentity =
                                                                      identityManager.getOrCreateSpaceIdentity(space.getPrettyName());
    SessionProvider sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      Session session = sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
                                                   manageableRepository);
      Node rootNode = JCRDocumentsUtil.getIdentityRootNode(spaceService, nodeHierarchyCreator, spaceIdentity, session);
      return toFolderNode(identityManager, aclIdentity, rootNode, "", spaceService);
    } finally {
      sessionProvider.close();
    }
  }

  @Override
  public Space getDocumentSpace(String documentId) {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      Node node;
      try {
        node = ((ExtendedSession) systemSession).getNodeByIdentifier(documentId);
      } catch (ItemNotFoundException | PathNotFoundException e) {
        return null;
      }
      if (node.isNodeType(NodeTypeConstants.NT_VERSION)) {
        node = node.getNode(NodeTypeConstants.JCR_FROZEN_NODE);
      }
      return getDocumentSpaceGuard().getDocumentSpace(node);
    } catch (RepositoryException e) {
      throw new IllegalStateException("The space of document " + documentId + " could not be resolved", e);
    } finally {
      sessionProvider.close();
    }
  }

  @Override
  public List<KeptInsideDocument> getKeptInsideDocuments(Collection<String> documentIds,
                                                         Collection<String> paths,
                                                         Identity aclIdentity) {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    SessionProvider userSessionProvider = aclIdentity == null ? null : getUserSessionProvider(repositoryService, aclIdentity);
    try {
      ManageableRepository repository = repositoryService.getCurrentRepository();
      String workspace = repository.getConfiguration().getDefaultWorkspaceName();
      Session systemSession = sessionProvider.getSession(workspace, repository);
      Session readingSession = userSessionProvider == null ? systemSession : userSessionProvider.getSession(workspace, repository);
      DocumentSpaceGuard guard = getDocumentSpaceGuard();
      Map<Long, Boolean> decided = new HashMap<>();
      List<KeptInsideDocument> documents = new ArrayList<>();
      for (String documentId : documentIds) {
        Node node = getReadNode(readingSession, systemSession, documentId);
        if (node != null) {
          addKeptInsideDocument(documents, documentId, node, guard, decided);
        }
      }
      for (String path : paths) {
        Item item = getReadItem(readingSession, systemSession, path);
        if (item != null && item.isNode()) {
          addKeptInsideDocument(documents, path, (Node) item, guard, decided);
        }
      }
      return documents;
    } catch (RepositoryException | RuntimeException e) {
      // the engine (a path's same-name index, a path climbing above the root)
      // and the space store also fail with runtime exceptions
      throw new IllegalStateException("Whether the spaces of documents " + documentIds + " and of paths " + paths
          + " keep their documents inside could not be read", e);
    } finally {
      sessionProvider.close();
      if (userSessionProvider != null) {
        userSessionProvider.close();
      }
    }
  }

  /**
   * {@inheritDoc}
   * <p>
   * The document is read as {@link #getDocumentContent} reads it, through the
   * user's session, a shortcut followed to its target; its space is decided by
   * {@link DocumentSpaceGuard#getKeptInsideSpace}, its stored media type by
   * {@link DocumentSpaceGuard#isStoredAs}.
   */
  @Override
  public boolean checkContentRead(String documentId,
                                  String aclIdentity,
                                  ContentReadKind readKind) throws DocumentSharingRefusedException {
    return checkContentRead(documentId, identityRegistry.getIdentity(String.valueOf(aclIdentity)), readKind);
  }

  @Override
  public boolean checkContentRead(String documentId,
                                  Identity identity,
                                  ContentReadKind readKind) throws DocumentSharingRefusedException {
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node node = getDecidedNode(session, documentId, identity);
      Node file = node;
      if (file != null && file.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        file = getDecidedNode(session, file.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString(), identity);
      }
      if (file == null) {
        // a document the user does not read: its read answers as such
        return false;
      }
      DocumentSpaceGuard guard = getDocumentSpaceGuard();
      Space space = guard.getKeptInsideSpace(node, new HashMap<>());
      if (space == null) {
        return false;
      }
      if (readKind == ContentReadKind.DOWNLOAD
          || !DocumentSpaceGuard.isStoredAs(file,
                                            readKind == ContentReadKind.IMAGE ? DocumentSpaceGuard.IMAGE_TYPES
                                                                              : DocumentSpaceGuard.MEDIA_TYPES)) {
        throw new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                  space.getSpaceId(),
                                                  guard.getDocumentIdentifier(node),
                                                  DocumentSharingRefusedException.DOWNLOAD_ACTION);
      }
      return true;
    } catch (RepositoryException e) {
      throw new IllegalStateException("Whether the space of document " + documentId + " lets it be read could not be decided", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  protected DocumentSpaceGuard getDocumentSpaceGuard() {
    return DocumentSpaceGuard.getInstance();
  }

  protected NodeFinder getNodeFinder() {
    return CommonsUtils.getService(NodeFinder.class);
  }

  /** @return the path of the folder holding the spaces' drives */
  protected String getSpacesRoot() {
    return nodeHierarchyCreator.getJcrPath(BasePath.CMS_GROUPS_PATH) + "/spaces";
  }

  @Override
  @SneakyThrows
  public long getRootFolderOwnerId(String documentId) {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      Node node = getNodeByIdentifier(systemSession, documentId);
      // a node in the trash belongs to no drive, whatever its name holds: the owner
      // is read from the path, which the trash home does not carry
      if (node != null && !isInTrashFailClosed(node)) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = getOwnerIdentityFromNodePath(node.getPath(),
                                                                                                         identityManager,
                                                                                                         spaceService);
        if (ownerIdentity != null) {
          return ownerIdentity.getIdentityId();
        }
      }
      return 0;
    } finally {
      sessionProvider.close();
    }
  }

  @Override
  @SneakyThrows
  public FolderNode getPersonalRootFolder(Identity aclIdentity) {
    org.exoplatform.social.core.identity.model.Identity userIdentity =
                                                                     identityManager.getOrCreateUserIdentity(aclIdentity.getUserId());
    SessionProvider sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      Session session = sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
                                                   manageableRepository);
      Node rootNode = JCRDocumentsUtil.getIdentityRootNode(spaceService, nodeHierarchyCreator, userIdentity, session);
      return toFolderNode(identityManager, aclIdentity, rootNode, "", spaceService);
    } finally {
      sessionProvider.close();
    }
  }

  @Override
  public List<FileNode> getFilesTimeline(DocumentTimelineFilter filter,
                                         Identity aclIdentity,
                                         int offset,
                                         int limit) throws ObjectNotFoundException {
    List<FileNode> files = null;
    String username = aclIdentity.getUserId();
    Long ownerId = filter.getOwnerId();
    boolean showHiddenFiles = filter.isIncludeHiddenFiles();
    org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException("Owner Identity with id : " + ownerId + " isn't found");
    }
    SessionProvider sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
    try {
      Node identityRootNode;
      if (StringUtils.isNotBlank(filter.getParentFolderId())) {
        ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
        Session session = sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
                                                     manageableRepository);
        identityRootNode = getUserNodeByIdentifier(session, filter.getParentFolderId(), aclIdentity);
        if (identityRootNode != null && identityRootNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
          String sourceNodeId = identityRootNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
          identityRootNode = getUserNodeByIdentifier(session, sourceNodeId, aclIdentity);
        }
      } else {
        identityRootNode = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
      }

      if (identityRootNode == null) {
        return Collections.emptyList();
      }

      Session session = identityRootNode.getSession();
      String rootPath = identityRootNode.getPath();
      if (StringUtils.isBlank(filter.getQuery()) && BooleanUtils.isNotTrue(filter.getFavorites())
          && StringUtils.isEmpty(filter.getFileTypes())
          && filter.getAfterDate() == null
          && filter.getBeforeDate() == null
          && filter.getMaxSize() == null
          && filter.getMinSize() == null) {
        String sortField = getSortField(filter, true);
        String sortDirection = getSortDirection(filter);
        String statement = getTimeLineQueryStatement(rootPath, sortField, sortDirection, filter, showHiddenFiles);
        Query jcrQuery = session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL);
        ((QueryImpl) jcrQuery).setOffset(offset);
        ((QueryImpl) jcrQuery).setLimit(limit);
        QueryResult queryResult = jcrQuery.execute();
        NodeIterator nodeIterator = queryResult.getNodes();
        files = toFileNodes(identityManager,
                            nodeIterator,
                            aclIdentity,
                            session,
                            spaceService,
                            showHiddenFiles,
                            target -> isHiddenInTrash(target, aclIdentity));
        return files;
      } else {
        String workspace = session.getWorkspace().getName();
        String sortField = getSortField(filter, false);
        String sortDirection = getSortDirection(filter);

        Collection<DocumentFileSearchResult> filesSearchList = searchUnderFolder(session,
                                                                                 aclIdentity,
                                                                                 workspace,
                                                                                 rootPath,
                                                                                 filter,
                                                                                 offset,
                                                                                 limit,
                                                                                 sortField,
                                                                                 sortDirection);
        List<FileNode> fileNodes = toSearchedFileNodes(identityManager, session, aclIdentity, filesSearchList, spaceService);
        return fileNodes.stream()
                        .filter(item -> !item.isHidden() || filter.isIncludeHiddenFiles())
                        .collect(Collectors.toList());
      }
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving User '" + username + "' parent node", e);
    } finally {
      sessionProvider.close();
    }
  }

  @Override
  public List<String> getFavoriteFileIds(DocumentNodeFilter filter,
                                         Identity aclIdentity,
                                         int offset,
                                         int limit) {
    String sortField = getSortField(filter, false);
    String sortDirection = getSortDirection(filter);

    Collection<DocumentFileSearchResult> filesSearchList = documentSearchServiceConnector.search(aclIdentity,
                                                                                                 COLLABORATION,
                                                                                                 "/",
                                                                                                 filter,
                                                                                                 offset,
                                                                                                 limit,
                                                                                                 sortField,
                                                                                                 sortDirection);
    return filesSearchList.stream()
                          .map(DocumentFileSearchResult::getId)
                          .toList();
  }

  @Override
  @SneakyThrows
  public List<FileNode> search(String keyword, Identity identity, int offset, int limit) {
    DocumentTimelineFilter filter = new DocumentTimelineFilter();
    filter.setQuery(keyword);
    filter.setMimeTypes(FILE_MIME_TYPES);

    return search(filter, identity, offset, limit);
  }

  @Override
  @SneakyThrows
  public List<FileNode> search(DocumentTimelineFilter filter,
                               Identity identity,
                               int offset,
                               int limit) {
    SessionProvider sessionProvider = null;
    try {
      sessionProvider = getUserSessionProvider(repositoryService, identity);
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session session = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      String path = ROOT_PATH;
      if (StringUtils.isNotBlank(filter.getParentFolderId())) {
        Node parent = getUserNodeByIdentifier(session, filter.getParentFolderId(), identity);
        if (parent != null && parent.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
          String sourceNodeId = parent.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
          parent = getUserNodeByIdentifier(session, sourceNodeId, identity);
        }
        if (parent == null) {
          return Collections.emptyList();
        }
        path = parent.getPath();
      } else if (filter.getOwnerId() != null && filter.getOwnerId() > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(filter.getOwnerId());
        Node identityRootNode = getIdentityRootNode(spaceService,
                                                    nodeHierarchyCreator,
                                                    identity.getUserId(),
                                                    ownerIdentity,
                                                    sessionProvider);
        if (identityRootNode == null) {
          return Collections.emptyList();
        }
        path = identityRootNode.getPath();
      }
      // the relevance order, unless the caller sorts by a field, such as the latest changes first
      boolean sorted = filter.getSortField() != null;
      Collection<DocumentFileSearchResult> results = searchUnderFolder(session,
                                                                       identity,
                                                                       COLLABORATION,
                                                                       path,
                                                                       filter,
                                                                       offset,
                                                                       limit,
                                                                       sorted ? getSortField(filter, false) : "_score",
                                                                       sorted ? getSortDirection(filter) : "DESC");
      return toSearchedFileNodes(identityManager, session, identity, results, spaceService);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Searches the files under the given folder and those the shortcuts under it
   * point to, as the session reads them. A shared document is such a shortcut
   * in its recipient's drive, while the document stays in its owner's drive.
   */
  private Collection<DocumentFileSearchResult> searchUnderFolder(Session session, // NOSONAR
                                                                 Identity aclIdentity,
                                                                 String workspace,
                                                                 String folderPath,
                                                                 DocumentNodeFilter filter,
                                                                 int offset,
                                                                 int limit,
                                                                 String sortField,
                                                                 String sortDirection) throws RepositoryException {
    List<String> folderPaths = new ArrayList<>();
    folderPaths.add(folderPath);
    List<String> filePaths = new ArrayList<>();
    if (!ROOT_PATH.equals(folderPath)) {
      // every shortcut target lies under the repository root, which the scope
      // already covers whole
      addSymlinkTargetPaths(session, aclIdentity, folderPath, folderPaths, filePaths);
    }
    return documentSearchServiceConnector.search(aclIdentity,
                                                 workspace,
                                                 folderPaths,
                                                 filePaths,
                                                 filter,
                                                 offset,
                                                 limit,
                                                 sortField,
                                                 sortDirection);
  }

  /**
   * Adds the target of every shortcut under the given path, as the session
   * reads it: a folder target to the folders whose descendants are searched, a
   * file target to the files searched as such. A target in the trash is left
   * out, unless the user is a platform administrator.
   */
  private void addSymlinkTargetPaths(Session session,
                                     Identity aclIdentity,
                                     String path,
                                     List<String> folderPaths,
                                     List<String> filePaths) throws RepositoryException {
    Query jcrQuery = session.getWorkspace().getQueryManager().createQuery(getSymlinksUnderPathStatement(path), Query.SQL);
    QueryResult queryResult = jcrQuery.execute();
    NodeIterator nodeIterator = queryResult.getNodes();
    Set<String> seen = new HashSet<>();
    while (nodeIterator.hasNext()) {
      Node symlink = nodeIterator.nextNode();
      try {
        Node targetNode = resolveSymlinks(session, aclIdentity, symlink);
        if (targetNode == null) {
          continue;
        }
        List<String> targetPaths;
        if (targetNode.isNodeType(NodeTypeConstants.NT_FILE)) {
          targetPaths = filePaths;
        } else if (targetNode.isNodeType(NodeTypeConstants.NT_UNSTRUCTURED)
            || targetNode.isNodeType(NodeTypeConstants.NT_FOLDER)) {
          targetPaths = folderPaths;
        } else {
          continue;
        }
        String targetPath = targetNode.getPath();
        if (seen.add(targetPath)) {
          targetPaths.add(targetPath);
        }
      } catch (RepositoryException e) {
        LOG.debug("Symlink target not found for symlink at {}", symlink.getPath(), e);
      }
    }
  }

  /**
   * A path predicate is parsed as a path, segment by segment, so its only
   * escape is the SQL one: a quote doubled, or it ends the string literal and
   * the statement is refused.
   */
  static String getSymlinksUnderPathStatement(String path) {
    return "SELECT * FROM exo:symlink WHERE jcr:path LIKE '" + JCRSQLUtil.escapePath(path) + "/%'";
  }

  @Override
  public List<AbstractNode> getBiggestDocuments(Long ownerId,
                                                Identity aclIdentity,
                                                int offset,
                                                int limit) throws ObjectNotFoundException {
    String username = aclIdentity.getUserId();
    org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException("Owner Identity with id : " + ownerId + " isn't found");
    }
    SessionProvider sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
    try {
      Node identityRootNode = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
      if (identityRootNode == null) {
        return new ArrayList<>();
      }
      Session session = identityRootNode.getSession();
      String rootPath = identityRootNode.getPath();
      String workspace = session.getWorkspace().getName();
      DocumentTimelineFilter filter = new DocumentTimelineFilter();
      Collection<DocumentFileSearchResult> results = documentSearchServiceConnector.search(aclIdentity,
                                                                                           workspace,
                                                                                           rootPath,
                                                                                           filter,
                                                                                           offset,
                                                                                           limit,
                                                                                           "fileSizeWithVersions",
                                                                                           "DESC");
      List<FileNode> fileNodes = toSearchedFileNodes(identityManager, session, aclIdentity, results, spaceService);
      return fileNodes.stream()
                      .map(AbstractNode.class::cast)
                      .filter(item -> !item.isHidden() || filter.isIncludeHiddenFiles())
                      .toList();
    } catch (ObjectNotFoundException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error when getting the documents size for identity " + ownerId, e);
    } finally {
      sessionProvider.close();
    }
  }

  @Override
  public long calculateFilesSize(Long ownerId, Identity aclIdentity) throws ObjectNotFoundException {
    String username = aclIdentity.getUserId();
    org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException("Owner Identity with id : " + ownerId + " isn't found");
    }
    SessionProvider sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
    try {
      Node identityRootNode = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
      if (identityRootNode == null) {
        return 0;
      }
      Session session = identityRootNode.getSession();
      String rootPath = identityRootNode.getPath();
      String workspace = session.getWorkspace().getName();
      return documentSearchServiceConnector.getTotalSize(aclIdentity, workspace, rootPath);
    } catch (Exception e) {
      throw new IllegalStateException("Error when getting the documents size for identity " + ownerId, e);
    } finally {
      sessionProvider.close();
    }
  }

  @Override
  public DocumentGroupsSize getGroupDocumentsCount(DocumentTimelineFilter filter,
                                                   Identity aclIdentity) throws ObjectNotFoundException {
    String username = aclIdentity.getUserId();
    Long ownerId = filter.getOwnerId();
    org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException("Owner Identity with id : " + ownerId + " isn't found");
    }
    SessionProvider sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
    DocumentGroupsSize documentGroupsSize = new DocumentGroupsSize();
    try {
      Node identityRootNode = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
      if (identityRootNode == null) {
        return documentGroupsSize;
      }
      Session session = identityRootNode.getSession();
      String rootPath = identityRootNode.getPath();
      if (StringUtils.isBlank(filter.getQuery())) {
        String statement = getTimeLineGroupeSizeQueryStatement(rootPath, null, new Date());
        Query jcrQuery = session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL);
        QueryResult queryResult = jcrQuery.execute();
        documentGroupsSize.setThisDay(queryResult.getRows().getSize());

        Calendar thisWeek = GregorianCalendar.getInstance();
        thisWeek.set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY);

        Calendar thisMonth = GregorianCalendar.getInstance();
        thisMonth.set(Calendar.DAY_OF_MONTH, 1);

        Calendar thisYear = GregorianCalendar.getInstance();
        thisYear.set(Calendar.DAY_OF_YEAR, 0);

        statement = getTimeLineGroupeSizeQueryStatement(rootPath, new Date(), thisWeek.getTime());
        jcrQuery = session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL);
        queryResult = jcrQuery.execute();
        documentGroupsSize.setThisWeek(queryResult.getRows().getSize());

        statement = getTimeLineGroupeSizeQueryStatement(rootPath, thisWeek.getTime(), thisMonth.getTime());
        jcrQuery = session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL);
        queryResult = jcrQuery.execute();
        documentGroupsSize.setThisMonth(queryResult.getRows().getSize());

        statement = getTimeLineGroupeSizeQueryStatement(rootPath, thisMonth.getTime(), thisYear.getTime());
        jcrQuery = session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL);
        queryResult = jcrQuery.execute();
        documentGroupsSize.setThisYear(queryResult.getRows().getSize());

        statement = getTimeLineGroupeSizeQueryStatement(rootPath, thisYear.getTime(), null);
        jcrQuery = session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL);
        queryResult = jcrQuery.execute();
        documentGroupsSize.setBeforeThisYear(queryResult.getRows().getSize());
        return documentGroupsSize;

      } else {
        return documentGroupsSize;
      }
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving User '" + username + "' parent node", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public List<AbstractNode> getFolderChildNodes(DocumentFolderFilter filter,
                                                Identity aclIdentity,
                                                int offset,
                                                int limit) throws IllegalAccessException, ObjectNotFoundException {
    String username = aclIdentity.getUserId();
    String parentFolderId = filter.getParentFolderId();
    String folderPath = filter.getFolderPath();
    boolean includeHiddenFiles = filter.isIncludeHiddenFiles();
    SessionProvider sessionProvider = null;
    List<SessionProvider> systemProviders = new ArrayList<>();
    try {
      Node parent = null;
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      if (StringUtils.isBlank(parentFolderId)) {
        Long ownerId = filter.getOwnerId();
        String userId = filter.getUserId();
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = null;
        if (StringUtils.isNotBlank(folderPath) && !folderPath.startsWith("/")) {
          folderPath = SLASH + folderPath;
        }
        if (StringUtils.isNotEmpty(filter.getUserId())) {
          ownerIdentity = identityManager.getOrCreateUserIdentity(userId);
          parent = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
        } else {
          ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
          parent = getIdentityRootNode(spaceService, nodeHierarchyCreator, ownerIdentity, session);
        }
        parentFolderId = ((NodeImpl) parent).getIdentifier();
      } else {
        parent = getUserNodeByIdentifier(session, parentFolderId, aclIdentity);
        if (parent != null && parent.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
          String sourceNodeId = parent.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
          parent = getUserNodeByIdentifier(session, sourceNodeId, aclIdentity);
        }
        if (filter.getSymlinkId() != null && !filter.getSymlinkId().isEmpty()) {
          List<SymlinkNavigation> history = symlinksNavHistory.get(filter.getOwnerId());
          SymlinkNavigation newEntry = new SymlinkNavigation(filter.getSymlinkId(), parentFolderId);
          if (history == null) {
            history = new ArrayList<>();
            history.add(newEntry);
          } else {
            if (!history.contains(newEntry)) {
              history.add(newEntry);
            }
          }
          symlinksNavHistory.put(filter.getOwnerId(), history);
        }
      }
      if (parent != null && StringUtils.isNotBlank(folderPath)) {
        Node relativeParent = getNodeByPath(parent, folderPath, sessionProvider, systemProviders, aclIdentity);
        if (relativeParent == null) {
          throw new ObjectNotFoundException("Parent Relative Folder '%s' under '%s' doesn't exist".formatted(folderPath, parent.getPath()));
        }
        parent = relativeParent;
      }
      if (parent == null) {
        throw new ObjectNotFoundException("Parent Folder '%s' doesn't exist".formatted(parentFolderId));
      } else {
        if (StringUtils.isBlank(filter.getQuery()) && BooleanUtils.isNotTrue(filter.getFavorites())
            && StringUtils.isEmpty(filter.getFileTypes())
            && filter.getAfterDate() == null
            && filter.getBeforeDate() == null
            && filter.getMaxSize() == null
            && filter.getMinSize() == null) {
          String sortField = getSortField(filter, true);
          String sortDirection = getSortDirection(filter);
          if (parent.isNodeType(EXO_SYMLINK)) {
            String sourceNodeId = parent.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
            parent = getUserNodeByIdentifier(session, sourceNodeId, aclIdentity);
            if (parent == null) {
              throw new ObjectNotFoundException("Parent Folder '%s' doesn't exist".formatted(parentFolderId));
            }
          }
          // the folders, shortcuts to folders included, then the files, shortcuts to files included,
          // paged over that sequence as listed; no limit, as for the JCR query, reads them all
          int wanted = limit <= 0 ? Integer.MAX_VALUE
                                  : (int) Math.min((long) Math.max(offset, 0) + limit, Integer.MAX_VALUE);
          String statementOfFolders = getFolderDocumentsQuery(parent.getPath(),
                                                              sortField,
                                                              sortDirection,
                                                              FOLDER_NODE_TYPES,
                                                              filter.getCategoryIds(),
                                                              filter.getExcludedCategoryIds(),
                                                              includeHiddenFiles);
          List<AbstractNode> fileItems = readListedChildren(session,
                                                            statementOfFolders,
                                                            AbstractNode::isFolder,
                                                            wanted,
                                                            aclIdentity,
                                                            includeHiddenFiles);
          if (fileItems.size() < wanted) {
            String statementOfFiles = getFolderDocumentsQuery(parent.getPath(),
                                                              sortField,
                                                              sortDirection,
                                                              List.of(NodeTypeConstants.NT_FILE, NodeTypeConstants.EXO_SYMLINK),
                                                              filter.getCategoryIds(),
                                                              filter.getExcludedCategoryIds(),
                                                              includeHiddenFiles);
            fileItems.addAll(readListedChildren(session,
                                                statementOfFiles,
                                                child -> !child.isFolder(),
                                                wanted - fileItems.size(),
                                                aclIdentity,
                                                includeHiddenFiles));
          }
          return offset >= fileItems.size() ? new ArrayList<>()
                                             : new ArrayList<>(fileItems.subList(Math.max(offset, 0), fileItems.size()));
        } else {
          String workspace = session.getWorkspace().getName();
          String sortField = getSortField(filter, false);
          String sortDirection = getSortDirection(filter);

          Collection<DocumentFileSearchResult> filesSearchList = searchUnderFolder(session,
                                                                                   aclIdentity,
                                                                                   workspace,
                                                                                   parent.getPath(),
                                                                                   filter,
                                                                                   offset,
                                                                                   limit,
                                                                                   sortField,
                                                                                   sortDirection);
          List<FileNode> fileNodes = toSearchedFileNodes(identityManager, session, aclIdentity, filesSearchList, spaceService);
          return fileNodes.stream()
                          .filter(item -> !item.isHidden() || filter.isIncludeHiddenFiles())
                          .collect(Collectors.toList());
        }

      }
    } catch (ObjectNotFoundException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving User '" + username + "' parent node", e);
    } finally {
      systemProviders.forEach(SessionProvider::close);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Reads the first children a folder query lists, keeping those of the kind
   * asked, until enough are kept or the query's rows run out. The query's rows
   * hold children the listing leaves out (a shortcut to a file among the
   * folders, a shortcut to a folder among the files, a shortcut whose target
   * is gone or can't be read, a hidden child), so its rows are read again past
   * the last one read whenever too few were kept: the children returned are a
   * prefix of the children listed, whatever the rows left out. The children
   * keep the query's order, names compared whatever their case by the query
   * itself: no sort after the rows are read, which would make a longer read
   * order its children otherwise than a shorter one.
   *
   * @param session the user's session
   * @param statement the JCR-SQL query of the folder's children, sorted
   * @param kind the kind of children kept
   * @param wanted the most children to keep
   * @param aclIdentity the user's identity
   * @param includeHiddenFiles whether hidden children are listed
   * @return at most {@code wanted} children, fewer only when the rows ran out
   * @throws RepositoryException when the query can't be run
   */
  private List<AbstractNode> readListedChildren(Session session,
                                                String statement,
                                                Predicate<AbstractNode> kind,
                                                int wanted,
                                                Identity aclIdentity,
                                                boolean includeHiddenFiles) throws RepositoryException {
    List<AbstractNode> children = new ArrayList<>();
    long rowsRead = 0;
    while (children.size() < wanted) {
      int rowsAsked = Math.max(wanted - children.size(), MIN_CHILDREN_ROWS_READ);
      Query jcrQuery = session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL);
      ((QueryImpl) jcrQuery).setOffset(rowsRead);
      ((QueryImpl) jcrQuery).setLimit(rowsAsked);
      // names sort as the listing shows them, whatever their case; the rows are kept in that order
      ((QueryImpl) jcrQuery).setCaseInsensitiveOrder(true);
      NodeIterator nodeIterator = jcrQuery.execute().getNodes();
      List<Node> rows = new ArrayList<>();
      while (nodeIterator.hasNext()) {
        rows.add(nodeIterator.nextNode());
      }
      toNodesInRowOrder(identityManager,
                        session,
                        new EntityCollection(rows),
                        aclIdentity,
                        spaceService,
                        includeHiddenFiles,
                        // a shortcut to a node in the trash is left out, as one to a missing node is,
                        // unless the user is a platform administrator
                        target -> isHiddenInTrash(target, aclIdentity)).stream().filter(kind).forEach(children::add);
      rowsRead += rows.size();
      if (rows.size() < rowsAsked) {
        break;
      }
    }
    return children.size() > wanted ? new ArrayList<>(children.subList(0, wanted)) : children;
  }

  @Override
  public List<BreadCrumbItem> getBreadcrumb(long ownerId,
                                            String folderId,
                                            String folderPath,
                                            Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    String username = aclIdentity.getUserId();
    SessionProvider sessionProvider = null;
    List<SessionProvider> systemProviders = new ArrayList<>();
    List<BreadCrumbItem> parents = new ArrayList<>();
    try {
      Node node = null;
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
      if (StringUtils.isBlank(folderId) && ownerId > 0) {
        node = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
        folderId = ((NodeImpl) node).getIdentifier();
      } else {
        node = getUserNodeByIdentifier(session, folderId, aclIdentity);
      }
      if (StringUtils.isNotBlank(folderPath)) {
        node = getNodeByPath(node, folderPath, sessionProvider, systemProviders, aclIdentity);
      }
      String homePath = "";
      if (node != null) {
        String nodeName =
                        node.hasProperty(NodeTypeConstants.EXO_TITLE) ?
                                                                      node.getProperty(NodeTypeConstants.EXO_TITLE).getString() :
                                                                      node.getName();
        parents.add(toBreadCrumbItem(session, node, nodeName, aclIdentity));
        if (node.getPath().contains(SPACE_PATH_PREFIX)) {
          String[] pathParts = node.getPath().split(SPACE_PATH_PREFIX)[1].split("/");
          homePath = SPACE_PATH_PREFIX + pathParts[0] + "/" + pathParts[1];
        }
        String userPrivatePathPrefix = username + "/" + USER_PRIVATE_ROOT_NODE;
        String userPublicPathPrefix = username + "/" + USER_PUBLIC_ROOT_NODE;
        if (node.getPath().contains(userPrivatePathPrefix)) {
          homePath = node.getPath()
                         .substring(0, node.getPath().lastIndexOf(userPrivatePathPrefix) + userPrivatePathPrefix.length());
        }
        if (node.getPath().contains(userPublicPathPrefix)) {
          homePath =
                   node.getPath().substring(0, node.getPath().lastIndexOf(userPublicPathPrefix) + userPublicPathPrefix.length());
        }
        while (node != null && (!node.getPath().equals(homePath) || node.getName().equals(USER_PUBLIC_ROOT_NODE))) {
          try {
            if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK) && node.getPath().contains(SPACE_PATH_PREFIX)) {
              String[] pathParts = node.getPath().split(SPACE_PATH_PREFIX)[1].split("/");
              String homePathSymlink = SPACE_PATH_PREFIX + pathParts[0] + "/" + pathParts[1];
              for (int i = 0; i < parents.size(); i++) {
                String pathActuel = parents.get(i).getPath();
                pathActuel = pathActuel.replace(homePath, homePathSymlink);
                parents.get(i).setPath(pathActuel);
              }
              homePath = homePathSymlink;
            }
            if (node.getName().equals(USER_PUBLIC_ROOT_NODE)) {
              node = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
              if (node != null) {
                nodeName =
                         node.hasProperty(NodeTypeConstants.EXO_TITLE) ?
                                                                       node.getProperty(NodeTypeConstants.EXO_TITLE).getString() :
                                                                       node.getName();
                parents.add(toBreadCrumbItem(session, node, nodeName, aclIdentity));
              }
              break;
            } else {
              Node parentNode = node.getParent();
              node = parentNode;
              node = checkSymlinkHistory(node, session, ownerId, aclIdentity);
              if (node != null) {
                nodeName =
                         node.hasProperty(NodeTypeConstants.EXO_TITLE) ?
                                                                       node.getProperty(NodeTypeConstants.EXO_TITLE).getString() :
                                                                       node.getName();
                String identifier = ((NodeImpl) node).getIdentifier();
                // If the symlink exists on the breadcrumb list, then the
                // required node is the non-symlink node
                if (parents.stream()
                           .anyMatch(breadCrumbItem -> breadCrumbItem.isSymlink() && breadCrumbItem.getId().equals(identifier))) {
                  node = parentNode;
                }
                parents.add(toBreadCrumbItem(session, node, nodeName, aclIdentity));
              }
            }
          } catch (RepositoryException repositoryException) {
            node = null;
          }
        }
      }
    } catch (ObjectNotFoundException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving folder'" + folderId + "' breadcrumb", e);
    } finally {
      systemProviders.forEach(SessionProvider::close);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
    return parents;
  }

  /**
   * A breadcrumb item, with the rights it carries: the node's own, but for a
   * folder shortcut the add right of its target, whose id it carries too
   * (sourceID, as a listed shortcut does). The Documents app adds to an open
   * folder shortcut through that target (a new folder by the target's id, an
   * upload by a path the upload follows), while a write given the link itself
   * is refused, the link holding no child.
   */
  private BreadCrumbItem toBreadCrumbItem(Session session, Node node, String nodeName, Identity aclIdentity) throws RepositoryException {
    Map<String, Boolean> accessList = countNodeAccessList(node, aclIdentity);
    boolean symlink = node.isNodeType(NodeTypeConstants.EXO_SYMLINK);
    String sourceId = null;
    if (symlink && node.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)) {
      sourceId = node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
      Node target = getNodeByIdentifier(session, sourceId);
      accessList.put(CAN_ADD, target != null && JCRDocumentsUtil.canAdd(target, aclIdentity));
    }
    return new BreadCrumbItem(((NodeImpl) node).getIdentifier(), nodeName, node.getName(), node.getPath(), symlink, accessList, sourceId);
  }

  /**
   * Replaces a folder of the breadcrumb by the shortcut the user navigated
   * through to reach it. The shortcut is the one the client sent, and it is
   * resolved with the user's identity: one the user can't read, or that is in the
   * trash for a user who is not a platform administrator, leaves the folder as it
   * is.
   */
  Node checkSymlinkHistory(Node node, Session session, Long ownerId, Identity aclIdentity) throws RepositoryException {
    List<SymlinkNavigation> history = symlinksNavHistory.get(ownerId);
    if (node != null && history != null && !history.isEmpty()) {
      String id = ((NodeImpl) node).getIdentifier();
      SymlinkNavigation symlink = history.stream().filter(item -> id.equals(item.getSourceId())).findAny().orElse(null);
      if (symlink != null) {
        Node symlinkNode = getUserNodeByIdentifier(session, symlink.getSymlinkId(), aclIdentity);
        if (symlinkNode != null) {
          node = symlinkNode;
        }
      }
    }
    return node;
  }

  @Override
  public List<FullTreeItem> getFullTreeData(long ownerId,
                                            String folderId,
                                            String destinationFolderPath,
                                            Identity aclIdentity,
                                            boolean withChildren,
                                            boolean showHidden) throws ObjectNotFoundException {
    String username = aclIdentity.getUserId();
    SessionProvider sessionProvider = null;
    List<FullTreeItem> parents = new ArrayList<>();
    try {
      Node node = null;
      Node destinationNode = null;
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      if (StringUtils.isBlank(folderId) && ownerId > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
        node = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
        folderId = ((NodeImpl) node).getIdentifier();
        if (StringUtils.isNotEmpty(destinationFolderPath)) {
          destinationFolderPath = URLDecoder.decode(destinationFolderPath, StandardCharsets.UTF_8);
          if (destinationFolderPath.contains(node.getName()) && !destinationFolderPath.endsWith(node.getName())) {
            destinationFolderPath = destinationFolderPath.split(node.getName())[1];
          }
          if (node.hasNode(destinationFolderPath)) {
            destinationNode = node.getNode(destinationFolderPath);
          }
        }
      } else {
        node = getUserNodeByIdentifier(session, folderId, aclIdentity);
      }
      if (node != null) {
        String nodeName =
                        node.hasProperty(NodeTypeConstants.EXO_TITLE) ?
                                                                      node.getProperty(NodeTypeConstants.EXO_TITLE).getString() :
                                                                      node.getName();
        List<FullTreeItem> children = getAllFolderInNode(node,
                                                         session,
                                                         aclIdentity,
                                                         destinationNode,
                                                         withChildren,
                                                         showHidden,
                                                         String.valueOf(ownerId));

        parents.add(new FullTreeItem(((NodeImpl) node).getIdentifier(),
                                     nodeName,
                                     node.getPath(),
                                     children,
                                     showHidden && node.isNodeType(NodeTypeConstants.EXO_HIDDENABLE),
                                     String.valueOf(ownerId)));
      }
    } catch (ObjectNotFoundException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving tree folder'" + folderId, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
    return parents;
  }

  private List<FullTreeItem> getAllFolderInNode(Node node,
                                                Session session,
                                                Identity aclIdentity,
                                                Node destinationNode,
                                                boolean withChildren,
                                                boolean showHidden,
                                                String ownerId) throws RepositoryException {
    List<FullTreeItem> folderListNodes = new ArrayList<>();
    NodeIterator nodeIter = node.getNodes();
    while (nodeIter.hasNext()) {
      Node childNode = nodeIter.nextNode();
      if (showHidden || !childNode.isNodeType(NodeTypeConstants.EXO_HIDDENABLE)
                        && (childNode.isNodeType(NodeTypeConstants.NT_UNSTRUCTURED)
                            || childNode.isNodeType(NodeTypeConstants.NT_FOLDER)
                            || childNode.isNodeType(NodeTypeConstants.EXO_SYMLINK))) {
        String nodeName = childNode.hasProperty(NodeTypeConstants.EXO_TITLE) ? childNode.getProperty(NodeTypeConstants.EXO_TITLE)
                                                                                        .getString() :
                                                                             childNode.getName();
        if (childNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
          // a target the user can't read, or that is in the trash for a user who
          // is not a platform administrator, is left out as a missing one is
          Node parentNode = getUserNodeByIdentifier(session,
                                                    childNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString(),
                                                    aclIdentity);
          // skip if the source is not a folder or that the symlink is inside
          // its source folder
          if (parentNode != null && (!parentNode.isNodeType(NodeTypeConstants.NT_UNSTRUCTURED)
                                     && !parentNode.isNodeType(NodeTypeConstants.NT_FOLDER)
                                     || childNode.getPath().contains(parentNode.getPath()))) {
            continue;
          } else {
            childNode = parentNode;
          }
        }
        if (childNode != null) {
          List<FullTreeItem> folderChildListNodes = new ArrayList<>();
          if (withChildren || (destinationNode != null && destinationNode.getPath().contains(childNode.getPath()))) {
            folderChildListNodes = getAllFolderInNode(childNode,
                                                      session,
                                                      aclIdentity,
                                                      destinationNode,
                                                      withChildren,
                                                      showHidden,
                                                      ownerId);
          } else if (!hasFolderNodes(childNode, showHidden)) {
            folderChildListNodes = null;
          }
          folderListNodes.add(new FullTreeItem(((NodeImpl) childNode).getIdentifier(),
                                               nodeName,
                                               childNode.getPath(),
                                               folderChildListNodes,
                                               showHidden && childNode.isNodeType(NodeTypeConstants.EXO_HIDDENABLE),
                                               ownerId));
        }

      }
    }
    return folderListNodes.stream()
                          .sorted((fullTreeItem1, fullTreeItem2) -> new NaturalComparator().compare(fullTreeItem1.getName(),
                                                                                                    fullTreeItem2.getName()))
                          .toList();
  }

  @Override
  public AbstractNode createFolder(long ownerId,
                                   String folderId,
                                   String folderPath,
                                   String title,
                                   Identity aclIdentity) throws ObjectAlreadyExistsException, IllegalAccessException, ObjectNotFoundException {
    if (!JCRDocumentsUtil.isValidDocumentTitle(title)) {
      throw new IllegalArgumentException(INVALID_FOLDER_NAME_MESSAGE.formatted(title));
    }
    String username = aclIdentity.getUserId();
    SessionProvider sessionProvider = null;
    try {
      Node node = null;
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      if (StringUtils.isBlank(folderId) && ownerId > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
        node = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
        folderId = ((NodeImpl) node).getIdentifier();
      } else {
        node = getUserNodeOrThrow(session, folderId, aclIdentity);
      }
      if (StringUtils.isNotBlank(folderPath)) {
        try {
          node = node.getNode(java.net.URLDecoder.decode(folderPath, StandardCharsets.UTF_8).replace("%", "%25"));
        } catch (RepositoryException repositoryException) {
          throw new ObjectNotFoundException("Folder with path : " + folderPath + " isn't found");
        }
        node = toShortcutTarget(session, node, folderPath);
      }
      // The add right (D-37), which a file's and a shortcut's id never give
      Map<String, Boolean> nodeAccessList = countNodeAccessList(node, aclIdentity);
      if (Boolean.FALSE.equals(nodeAccessList.get(CAN_ADD))) {
        throw new IllegalAccessException("Permission to add folder is missing");
      }
      // no need to this object later make it eligible to the garbage collactor
      nodeAccessList = null;
      String name = folderNodeName(title);
      if (node.hasNode(name)) {
        throw new ObjectAlreadyExistsException("Folder'" + name + "' already exist");
      }
      Node addedNode = node.addNode(name, NodeTypeConstants.NT_FOLDER);
      addedNode.setProperty(NodeTypeConstants.EXO_TITLE, title);
      if (addedNode.canAddMixin(NodeTypeConstants.MIX_REFERENCEABLE)) {
        addedNode.addMixin(NodeTypeConstants.MIX_REFERENCEABLE);
      }
      node.save();
      return toFolderNode(identityManager, aclIdentity, addedNode, "", spaceService);
    } catch (IllegalAccessException exception) {
      throw new IllegalAccessException(exception.getMessage());
    } catch (ObjectAlreadyExistsException e) {
      throw new ObjectAlreadyExistsException(e);
    } catch (ObjectNotFoundException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving folder'" + folderId + "' breadcrumb", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public AbstractNode createFolderPath(String folderId,
                                       List<String> titles,
                                       Identity aclIdentity) throws IllegalAccessException,
                                                             ObjectAlreadyExistsException,
                                                             ObjectNotFoundException {
    if (titles == null || titles.isEmpty()) {
      throw new IllegalArgumentException("The folder path holds no folder name.");
    }
    titles.stream().filter(title -> !JCRDocumentsUtil.isValidDocumentTitle(title)).findFirst().ifPresent(title -> {
      throw new IllegalArgumentException(INVALID_FOLDER_NAME_MESSAGE.formatted(title));
    });
    SessionProvider sessionProvider = null;
    try {
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getUserNodeByIdentifier(session, folderId, aclIdentity);
      if (node == null) {
        throw new ObjectNotFoundException("Folder '%s' doesn't exist".formatted(folderId));
      }
      for (String title : titles.subList(0, titles.size() - 1)) {
        node = getOrAddFolder(node, title, aclIdentity);
      }
      String title = titles.get(titles.size() - 1);
      if (node.hasNode(folderNodeName(title))) {
        throw new ObjectAlreadyExistsException("Folder '%s' already exists".formatted(title));
      }
      return toFolderNode(identityManager, aclIdentity, addFolder(node, title, aclIdentity), "", spaceService);
    } catch (IllegalAccessException | ObjectAlreadyExistsException | ObjectNotFoundException | IllegalArgumentException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error creating a folder path under folder '" + folderId + "'", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Gives the child folder of a folder named after a title, adding it when
   * the folder has none. A child of that node name is reused when it is a
   * folder as the storage lists one ({@code nt:folder} or
   * {@code nt:unstructured}), neither a shortcut nor hidden. A child added meanwhile by another call is found
   * again after the refused save and reused.
   *
   * @param parent the folder
   * @param title the child folder's title
   * @param aclIdentity the user
   * @return the child folder
   * @throws IllegalAccessException when the user can't add the missing folder
   * @throws RepositoryException when the folder can't be read or written
   */
  private Node getOrAddFolder(Node parent, String title, Identity aclIdentity) throws IllegalAccessException,
                                                                               RepositoryException {
    String name = folderNodeName(title);
    if (!parent.hasNode(name)) {
      try {
        return addFolder(parent, title, aclIdentity);
      } catch (ItemExistsException e) {
        parent.refresh(false);
      }
    }
    Node child = parent.getNode(name);
    if (!JCRDocumentsUtil.isFolder(child) || child.isNodeType(NodeTypeConstants.EXO_SYMLINK)
        || child.isNodeType(NodeTypeConstants.EXO_HIDDENABLE)) {
      throw new IllegalArgumentException(UNREUSABLE_FOLDER_NAME_MESSAGE.formatted(title));
    }
    return child;
  }

  /**
   * Adds a folder under a folder the user can edit, named and titled as
   * {@link #createFolder} does.
   *
   * @param parent the folder
   * @param title the new folder's title
   * @param aclIdentity the user
   * @return the folder added
   * @throws IllegalAccessException when the user can't add a folder there
   * @throws RepositoryException when it can't be added
   */
  private Node addFolder(Node parent, String title, Identity aclIdentity) throws IllegalAccessException, RepositoryException {
    Map<String, Boolean> nodeAccessList = countNodeAccessList(parent, aclIdentity);
    if (nodeAccessList == null || Boolean.FALSE.equals(nodeAccessList.get(CAN_ADD))) {
      throw new IllegalAccessException("Permission to add folder is missing");
    }
    Node addedNode = parent.addNode(folderNodeName(title), NodeTypeConstants.NT_FOLDER);
    addedNode.setProperty(NodeTypeConstants.EXO_TITLE, title);
    if (addedNode.canAddMixin(NodeTypeConstants.MIX_REFERENCEABLE)) {
      addedNode.addMixin(NodeTypeConstants.MIX_REFERENCEABLE);
    }
    parent.save();
    return addedNode;
  }

  /**
   * @param title a folder title
   * @return the node name {@link #createFolder} gives a folder of that title
   */
  private static String folderNodeName(String title) {
    return Text.escapeIllegalJcrChars(cleanName(title.toLowerCase(), NodeTypeConstants.NT_FOLDER));
  }

  @Override
  public AbstractNode createDocumentFromTemplate(long ownerId,
                                                 String folderId,
                                                 String folderPath,
                                                 String title,
                                                 String documentType,
                                                 Identity aclIdentity) throws IllegalAccessException,
                                                                       ObjectNotFoundException,
                                                                       ObjectAlreadyExistsException {
    if (!JCRDocumentsUtil.isValidDocumentTitle(title)) {
      throw new IllegalArgumentException("document title is not valid");
    }
    String extension = StringUtils.isBlank(documentType) ? "" : documentType.trim();
    if (extension.startsWith(".")) {
      extension = extension.substring(1);
    }
    String username = aclIdentity.getUserId();
    SessionProvider sessionProvider = null;
    try {
      Node node = null;
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      if (StringUtils.isBlank(folderId) && ownerId > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
        node = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
        folderId = ((NodeImpl) node).getIdentifier();
      } else {
        node = getUserNodeOrThrow(session, folderId, aclIdentity);
      }
      if (StringUtils.isNotBlank(folderPath)) {
        try {
          node = node.getNode(java.net.URLDecoder.decode(folderPath, StandardCharsets.UTF_8).replace("%", "%25"));
        } catch (RepositoryException repositoryException) {
          throw new ObjectNotFoundException("Folder with path : " + folderPath + " isn't found");
        }
      }
      // The add right (D-37), which a file's and a shortcut's id never give
      Map<String, Boolean> nodeAccessList = countNodeAccessList(node, aclIdentity);
      if (Boolean.FALSE.equals(nodeAccessList.get(CAN_ADD))) {
        throw new IllegalAccessException("Permission to add document is missing");
      }
      // no need to this object later make it eligible to the garbage collactor
      nodeAccessList = null;
      // Resolve the template from the installed document editor add-on providers
      NewDocumentTemplate template = null;
      List<String> availableExtensions = new ArrayList<>();
      for (NewDocumentTemplateProvider provider : documentService.getNewDocumentTemplateProviders()) {
        if (provider == null || provider.getTemplates() == null) {
          continue;
        }
        for (NewDocumentTemplate candidate : provider.getTemplates()) {
          if (candidate == null || candidate.getExtension() == null) {
            continue;
          }
          availableExtensions.add(candidate.getExtension());
          // onlyoffice stores extensions with a leading dot (".docx"); the
          // caller-provided extension is already dot-stripped above, so strip
          // the candidate's dot too before comparing.
          if (StringUtils.removeStart(candidate.getExtension(), ".").equalsIgnoreCase(extension)) {
            template = candidate;
            break;
          }
        }
        if (template != null) {
          break;
        }
      }
      if (template == null) {
        throw new ObjectNotFoundException("No document template found for extension '" + extension
            + "'. Available template extensions: " + availableExtensions);
      }
      Node createdNode = documentService.createDocumentFromTemplate(node, title, template);
      // defensive save (ecms saves internally, but the parent may still hold pending state)
      node.save();
      return toFileNode(identityManager, aclIdentity, createdNode, "", spaceService);
    } catch (IllegalAccessException exception) {
      throw new IllegalAccessException(exception.getMessage());
    } catch (ObjectNotFoundException e) {
      throw new ObjectNotFoundException(e.getMessage());
    } catch (javax.jcr.ItemExistsException e) {
      throw new ObjectAlreadyExistsException("A document named '" + title + "' already exists in the target folder");
    } catch (Exception e) {
      throw new IllegalStateException("Error creating document from template in folder '" + folderId + "'", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public void checkUploadConflict(String folderId,
                                  String name,
                                  UploadConflictAction conflictAction,
                                  Identity aclIdentity) throws ObjectNotFoundException {
    if (conflictAction == null || conflictAction == UploadConflictAction.KEEP_BOTH) {
      return;
    }
    SessionProvider sessionProvider = null;
    try {
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node folder = getUploadFolder(session, folderId, aclIdentity);
      toExistenceAction(folder, name, conflictAction);
    } catch (RepositoryException e) {
      LOG.debug("Error reading the folder {}", folderId, e);
      throw new IllegalStateException("The folder " + folderId + " can't be read");
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public FileNode saveUploadedDocument(String folderId,
                                       String uploadId,
                                       String name,
                                       UploadConflictAction conflictAction,
                                       Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    if (StringUtils.isBlank(name)) {
      throw new IllegalArgumentException("The file name is mandatory");
    }
    UploadResource upload = uploadService.getUploadResource(uploadId);
    if (upload == null) {
      throw new ObjectNotFoundException("The upload " + uploadId + " doesn't exist");
    }
    SessionProvider sessionProvider = null;
    try {
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node folder = getUploadFolder(session, folderId, aclIdentity);
      Map<String, Boolean> nodeAccessList = countNodeAccessList(folder, aclIdentity);
      if (nodeAccessList.containsKey("canEdit") && !nodeAccessList.get("canEdit").booleanValue()) {
        throw new IllegalAccessException("Permission to add a document to the folder is missing");
      }
      String existenceAction = toExistenceAction(folder, name, conflictAction);
      validateUploadedFile(upload, name);
      Response response = saveAsNTFile(folder, uploadId, name, aclIdentity.getUserId(), existenceAction);
      Node file = getNodeByIdentifier(session, getSavedFileId(response, name));
      if (file == null) {
        throw new IllegalStateException("The file '" + name + "' was filed but can't be read back");
      }
      return toFileNode(identityManager, aclIdentity, file, "", spaceService);
    } catch (IllegalAccessException | ObjectNotFoundException | IllegalArgumentException | IllegalStateException e) {
      throw e;
    } catch (Exception e) {
      LOG.debug("Error filing the upload {} into the folder {}", uploadId, folderId, e);
      throw new IllegalStateException("The file '" + name + "' couldn't be filed");
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Runs the platform's upload validators on an upload, as the platform runs
   * them on a file uploaded from a browser: each validator that supports the
   * file reads it from a fresh stream.
   *
   * @param upload the upload, its file on disk
   * @param name the name it is filed under
   * @throws IllegalArgumentException when a validator refuses the file, with
   *           its message
   * @throws IOException when the file can't be read
   */
  void validateUploadedFile(UploadResource upload, String name) throws IOException {
    validateFile(name, upload.getMimeType(), () -> Files.newInputStream(Path.of(upload.getStoreLocation())));
  }

  @Override
  public void validateUploadedContent(String fileName, String mimeType, byte[] content) {
    try {
      validateFile(fileName, mimeType, () -> new ByteArrayInputStream(content));
    } catch (IOException e) {
      throw new IllegalStateException("The file '" + fileName + "' couldn't be checked", e);
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void validateUploadedFile(String fileName, String mimeType, Path file) {
    try {
      validateFile(fileName, mimeType, () -> Files.newInputStream(file));
    } catch (IOException e) {
      throw new IllegalStateException("The file '" + fileName + "' couldn't be checked", e);
    }
  }

  /**
   * Runs every upload validator that supports a file on its content, each
   * from a fresh stream.
   *
   * @param name the file name
   * @param mimeType the file's type
   * @param content opens a stream at the start of the file's content
   * @throws IllegalArgumentException when a validator refuses the file, with
   *           its message
   * @throws IOException when the content can't be read
   */
  private void validateFile(String name, String mimeType, ContentSource content) throws IOException {
    for (UploadFileValidator validator : getUploadFileValidators()) {
      if (validator.supports(name, mimeType)) {
        try (InputStream inputStream = content.open()) {
          validator.validate(name, mimeType, inputStream);
        } catch (FileUploadException e) {
          throw new IllegalArgumentException("The file '" + name + "' is refused: " + e.getMessage());
        }
      }
    }
  }

  /**
   * The platform's upload validators, the container's components of that
   * type.
   *
   * @return the validators
   */
  List<UploadFileValidator> getUploadFileValidators() {
    return ExoContainerContext.getCurrentContainer().getComponentInstancesOfType(UploadFileValidator.class);
  }

  /**
   * Files an upload through the handler as the Documents app does: no file
   * activity is posted in the stream, which the app asks of the handler
   * through the thread's document context. The context outlives the request
   * on its thread, so its previous state is restored once the file is filed.
   *
   * @param folder the folder, read in the user's session
   * @param uploadId the upload
   * @param name the file name
   * @param userId the user filing it
   * @param existenceAction the handler's conflict action
   * @return the handler's answer
   * @throws Exception when the handler fails outside its own answer
   */
  private Response saveAsNTFile(Node folder, String uploadId, String name, String userId, String existenceAction) throws Exception {
    Map<String, Object> documentAttributes = DocumentContext.getCurrent().getAttributes();
    boolean hadSkip = documentAttributes.containsKey(DocumentContext.IS_SKIP_RAISE_ACT);
    Object previousSkip = documentAttributes.get(DocumentContext.IS_SKIP_RAISE_ACT);
    documentAttributes.put(DocumentContext.IS_SKIP_RAISE_ACT, true);
    try {
      return getFileUploadHandler().saveAsNTFile(COLLABORATION,
                                                 folder,
                                                 uploadId,
                                                 name,
                                                 Locale.ENGLISH.getLanguage(),
                                                 UPLOAD_SOURCE_NEW_APP,
                                                 null,
                                                 userId,
                                                 existenceAction);
    } finally {
      if (hadSkip) {
        documentAttributes.put(DocumentContext.IS_SKIP_RAISE_ACT, previousSkip);
      } else {
        documentAttributes.remove(DocumentContext.IS_SKIP_RAISE_ACT);
      }
    }
  }

  /**
   * The handler the Documents app files an upload through, built at first use:
   * it reads its services from the container when it is built. One handler
   * files every upload of this storage, since it files one at a time.
   *
   * @return the handler
   */
  synchronized FileUploadHandler getFileUploadHandler() {
    if (fileUploadHandler == null) {
      fileUploadHandler = new FileUploadHandler();
    }
    return fileUploadHandler;
  }

  /**
   * Maps a conflict action to the one the upload handler takes. A new version
   * needs a versioned file of that name, as the Documents app offers it only
   * then: the handler writes the upload over whatever node bears the name and
   * keeps a version only of a versioned file, so a folder, a shortcut or a
   * file that keeps no versions is refused rather than overwritten, and a new version
   * of a file that doesn't exist files the upload as a new one. The handler's
   * replacement, which deletes the existing node before filing, is never
   * asked for.
   *
   * @param folder the folder the upload is filed into
   * @param name the file name it is filed under
   * @param conflictAction the action asked, {@link UploadConflictAction#KEEP_BOTH}
   *          when null
   * @return {@link FileUploadHandler#KEEP_BOTH} or
   *         {@link FileUploadHandler#CREATE_VERSION}
   * @throws RepositoryException when the folder can't be read
   * @throws IllegalArgumentException when the action is a new version and the
   *           document of that name is not a file (a folder or a shortcut), or
   *           keeps no versions
   */
  static String toExistenceAction(Node folder, String name, UploadConflictAction conflictAction) throws RepositoryException {
    if (conflictAction == null || conflictAction == UploadConflictAction.KEEP_BOTH) {
      return FileUploadHandler.KEEP_BOTH;
    }
    // the node name the handler computes from the file name, to find the node it acts on
    String cleanedName = org.exoplatform.services.cms.impl.Utils.cleanNameWithAccents(name);
    cleanedName = org.exoplatform.services.cms.impl.Utils.cleanName(cleanedName.toLowerCase());
    String nodeName = org.exoplatform.ecm.utils.text.Text.escapeIllegalJcrChars(cleanedName);
    if (!folder.hasNode(nodeName)) {
      return FileUploadHandler.KEEP_BOTH;
    }
    Node existing = folder.getNode(nodeName);
    if (!existing.isNodeType(NodeTypeConstants.NT_FILE)) {
      throw new IllegalArgumentException("A document named '" + name + "' in this folder is not a file (a folder or a shortcut): "
          + "it can't get a version. Keep both files instead.");
    }
    if (!existing.isNodeType(NodeTypeConstants.MIX_VERSIONABLE)) {
      throw new IllegalArgumentException("The file '" + name + "' in this folder keeps no versions: a new version would overwrite "
          + "its content. Keep both files instead.");
    }
    return FileUploadHandler.CREATE_VERSION;
  }

  /**
   * Reads the id of the file the upload handler filed from its answer. The
   * handler answers every failure as a server error carrying the engine's
   * message, and a refusal as a message document: neither is shown as is.
   *
   * @param response the handler's answer
   * @param name the file name, for the messages
   * @return the filed file's id
   * @throws IllegalAccessException when the handler refused the upload
   */
  static String getSavedFileId(Response response, String name) throws IllegalAccessException {
    Object entity = response.getEntity();
    if (response.getStatus() == Response.Status.OK.getStatusCode() && entity instanceof DOMSource source
        && source.getNode() instanceof org.w3c.dom.Document document) {
      org.w3c.dom.Element root = document.getDocumentElement();
      if (root != null && "file".equals(root.getTagName()) && StringUtils.isNotBlank(root.getAttribute("UUID"))) {
        return root.getAttribute("UUID");
      }
      LOG.debug("The upload handler refused the file '{}': {}", name, root == null ? null : root.getTextContent());
      throw new IllegalAccessException("The file '" + name + "' can't be added to this folder");
    }
    LOG.debug("The upload handler failed to file '{}' with the status {}: {}", name, response.getStatus(), entity);
    throw new IllegalStateException("The file '" + name + "' couldn't be filed");
  }

  @Override
  public String getNewName(long ownerId,
                           String folderId,
                           String folderPath,
                           String title) throws IllegalAccessException,
                                         ObjectAlreadyExistsException,
                                         ObjectNotFoundException {
    SessionProvider systemSessionProvider = null;
    try {
      Node node = null;
      systemSessionProvider = SessionProvider.createSystemProvider();
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession =
                            systemSessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      if (StringUtils.isBlank(folderId) && ownerId > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
        node = getIdentityRootNode(spaceService, nodeHierarchyCreator, ownerIdentity, systemSession);
        folderId = ((NodeImpl) node).getIdentifier();
      } else {
        // the call carries no user, and a folder in the trash is read by the
        // platform administrators only: it is answered as a missing one
        node = getNodeOutsideTrash(systemSession, folderId);
        if (node == null) {
          throw new ObjectNotFoundException(String.format(NODE_NOT_FOUND_MESSAGE, folderId));
        }
      }
      if (StringUtils.isNotBlank(folderPath)) {
        node = toShortcutTarget(systemSession, getFolderAtPath(node, folderPath), folderPath);
        folderPath = null;
      }
      return nextFreeFolderTitle(node, folderPath, title);
    } catch (ObjectNotFoundException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving folder'" + folderId + "' breadcrumb", e);
    } finally {
      if (systemSessionProvider != null) {
        systemSessionProvider.close();
      }
    }
  }

  @Override
  public String getNewName(long ownerId,
                           String folderId,
                           String folderPath,
                           String title,
                           Identity aclIdentity) throws IllegalAccessException,
                                                 ObjectAlreadyExistsException,
                                                 ObjectNotFoundException {
    SessionProvider sessionProvider = null;
    try {
      Node node = null;
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      if (StringUtils.isBlank(folderId) && ownerId > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
        try {
          node = getIdentityRootNode(spaceService, nodeHierarchyCreator, aclIdentity.getUserId(), ownerIdentity, sessionProvider);
        } catch (PathNotFoundException | AccessDeniedException e) {
          node = null;
        }
        if (node == null) {
          throw new ObjectNotFoundException(String.format("Drive of owner %s not found", ownerId));
        }
        folderId = ((NodeImpl) node).getIdentifier();
      } else {
        // the folder is resolved with the user's identity and read permission: a
        // folder in the trash is read by the platform administrators only
        node = getUserNodeOrThrow(session, folderId, aclIdentity);
      }
      if (StringUtils.isNotBlank(folderPath)) {
        node = toShortcutTarget(session, getFolderAtPath(node, folderPath), folderPath);
        folderPath = null;
      }
      return nextFreeFolderTitle(node, folderPath, title);
    } catch (ObjectNotFoundException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving folder'" + folderId + "' breadcrumb", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * The title, or the title followed by the first number that is free, for a
   * folder under a folder, whose node name the title gives.
   *
   * @throws ObjectNotFoundException when the folder path doesn't lead to a
   *           folder under the folder
   */
  private String nextFreeFolderTitle(Node folder, String folderPath, String title) throws ObjectNotFoundException,
                                                                                    RepositoryException {
    Node node = StringUtils.isNotBlank(folderPath) ? getFolderAtPath(folder, folderPath) : folder;
    String name = Text.escapeIllegalJcrChars(cleanName(title.toLowerCase(), NodeTypeConstants.NT_FOLDER));
    int i = 0;
    String newName = name;
    String newTitle = title;
    while ((node.hasNode(newName))) {
      i++;
      newTitle = title + " (" + i + ")";
      newName = Text.escapeIllegalJcrChars(cleanName(newTitle.toLowerCase(), NodeTypeConstants.NT_FOLDER));
    }
    return newTitle;
  }

  /**
   * The node a folder path leads to under a folder.
   *
   * @throws ObjectNotFoundException when the path doesn't lead to a node under
   *           the folder
   */
  private Node getFolderAtPath(Node folder, String folderPath) throws ObjectNotFoundException {
    try {
      return folder.getNode(java.net.URLDecoder.decode(folderPath, StandardCharsets.UTF_8).replace("%", "%25"));
    } catch (RepositoryException repositoryException) {
      throw new ObjectNotFoundException("Folder with path : " + folderPath + " isn't found");
    }
  }

  @Override
  public void renameDocument(long ownerId,
                             String documentID,
                             String title,
                             Identity aclIdentity) throws ObjectAlreadyExistsException, ObjectNotFoundException {
    if (!JCRDocumentsUtil.isValidDocumentTitle(title)) {
      throw new IllegalArgumentException("document title is not valid");
    }
    String username = aclIdentity.getUserId();
    SessionProvider sessionProvider = null;
    try {
      Node node = null;
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      if (StringUtils.isBlank(documentID) && ownerId > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
        node = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
        documentID = ((NodeImpl) node).getIdentifier();
      } else {
        node = getUserNodeOrThrow(session, documentID, aclIdentity);
      }
      String name = cleanedNodeName(title, node.getPrimaryNodeType().getName());
      if (name.indexOf('.') == -1) {
        String oldName = node.getName().indexOf('.') == -1 && node.isNodeType(NodeTypeConstants.NT_FILE)
                         && node.hasProperty(NodeTypeConstants.EXO_TITLE) ?
                                                                          node.getProperty(NodeTypeConstants.EXO_TITLE)
                                                                              .getString() :
                                                                          node.getName();
        if (oldName.indexOf('.') != -1 && node.isNodeType(NodeTypeConstants.NT_FILE)) {
          String ext = oldName.substring(oldName.lastIndexOf('.'));
          title = title.concat(ext);
          name = name.concat(ext);
        }
      }

      checkNodeExistence(session, node, name);

      if (node.canAddMixin(NodeTypeConstants.EXO_MODIFY)) {
        node.addMixin(NodeTypeConstants.EXO_MODIFY);
      }
      Calendar now = Calendar.getInstance();
      node.setProperty(NodeTypeConstants.EXO_DATE_MODIFIED, now);
      node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE, now);
      node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIER, username);

      // Update exo:name
      if (node.canAddMixin(NodeTypeConstants.EXO_SORTABLE)) {
        node.addMixin(NodeTypeConstants.EXO_SORTABLE);
      }
      node.save();

      Node parent = node.getParent();
      String srcPath = node.getPath();
      String destPath = (parent.getPath().equals(SLASH) ? org.apache.commons.lang3.StringUtils.EMPTY :
                                                        parent.getPath()).concat(SLASH).concat(name);
      if (!srcPath.equals(destPath)) {
        node.getSession().getWorkspace().move(srcPath, destPath);
      }
      if (!node.isNodeType(NodeTypeConstants.EXO_RSS_ENABLE) && node.canAddMixin(NodeTypeConstants.EXO_RSS_ENABLE)) {
        node.addMixin(NodeTypeConstants.EXO_RSS_ENABLE);
      }
      node.setProperty(NodeTypeConstants.EXO_TITLE, title);
      node.setProperty(NodeTypeConstants.EXO_NAME, name);
      node.save();
      listenerService.broadcast(EVENT_DOCUMENT_MOVED,
                                Map.of(SRC_PATH, srcPath, DEST_PATH, destPath),
                                node.getPrimaryNodeType().getName());

    } catch (ObjectAlreadyExistsException e) {
      throw new ObjectAlreadyExistsException(e);
    } catch (ObjectNotFoundException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error renaming document'" + documentID, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public void setDocumentVisibility(long ownerId,
                                    String documentID,
                                    Boolean hidden,
                                    Identity aclIdentity) throws ObjectAlreadyExistsException, ObjectNotFoundException {
    if (hidden == null) {
      throw new IllegalArgumentException("Hidden value should not be null");
    }
    String username = aclIdentity.getUserId();
    SessionProvider sessionProvider = null;
    try {
      Node node = null;
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      if (StringUtils.isBlank(documentID) && ownerId > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
        node = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
        documentID = ((NodeImpl) node).getIdentifier();
      } else {
        node = getUserNodeOrThrow(session, documentID, aclIdentity);
      }
      boolean isAlreadyHidden = node.isNodeType(NodeTypeConstants.EXO_HIDDENABLE);
      if (hidden && !isAlreadyHidden) {
        node.addMixin(NodeTypeConstants.EXO_HIDDENABLE);
      } else if (hidden) {
        LOG.warn("current element is aleady hidden, nothing to do");
        return;
      } else if (isAlreadyHidden) {
        node.removeMixin(NodeTypeConstants.EXO_HIDDENABLE);
      } else {
        LOG.warn("current element is not hidden, nothing to do");
        return;
      }
      if (node.canAddMixin(NodeTypeConstants.EXO_MODIFY)) {
        node.addMixin(NodeTypeConstants.EXO_MODIFY);
      }
      Calendar now = Calendar.getInstance();
      node.setProperty(NodeTypeConstants.EXO_DATE_MODIFIED, now);
      node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE, now);
      node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIER, username);
      node.save();
      try {
        listenerService.broadcast("hide_folder_event", node, hidden);
      } catch (Exception e) {
        LOG.error("cannot broadcast hide folder event");
      }
    } catch (ObjectAlreadyExistsException e) {
      throw new ObjectAlreadyExistsException(e);
    } catch (ObjectNotFoundException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error hiding document'" + documentID, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  private void checkNodeExistence(Session session, Node node, String title) throws RepositoryException,
                                                                            ObjectAlreadyExistsException {
    Node current = node;
    if (current != null && current.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
      current = getNodeByIdentifier(session, current.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString());
    }
    if (current != null && node.getParent() != null && node.getParent().hasNode(title)) {
      Node existNode = node.getParent().getNode(title);
      Node existCurrent = existNode;
      if (existCurrent.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        existCurrent = getNodeByIdentifier(session, existCurrent.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString());
      }
      if (existCurrent != null) {
        String primaryType = existCurrent.getPrimaryNodeType().getName();
        if (node != existNode && current.getPrimaryNodeType().getName().equals(primaryType)) {
          throw new ObjectAlreadyExistsException("Document with same name already exist");
        }
      }
    }
  }

  @Override
  public AbstractNode duplicateDocument(long ownerId,
                                        String fileId,
                                        String prefixClone,
                                        Identity aclIdentity) throws IllegalAccessException,
                                                              ObjectNotFoundException {
    String username = aclIdentity.getUserId();
    SessionProvider sessionProvider = null;

    try {
      Node oldNode = null;
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      if (StringUtils.isBlank(fileId) && ownerId > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
        oldNode = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
        fileId = ((NodeImpl) oldNode).getIdentifier();
      } else {
        oldNode = getUserNodeOrThrow(session, fileId, aclIdentity);
      }
      Node parentNode = oldNode.getParent();
      Node newNode = null;

      if (oldNode != null) {
        // A duplicate stays in its source's folder, so it leaves no space but
        // when the source is a shortcut kept outside its target's space
        checkCanLeaveSpace(oldNode, parentNode, DocumentSharingRefusedException.COPY_ACTION);
        newNode = duplicateItem(oldNode, parentNode, parentNode, prefixClone);
        parentNode.save();
      }
      VersionHistoryUtils.createVersion(newNode);
      return toFileNode(identityManager, aclIdentity, parentNode, "", spaceService);
    } catch (ObjectNotFoundException | DocumentSharingRefusedException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving duplicate file'" + fileId, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public AbstractNode createDocumentFromTemplateDocument(long ownerId,
                                                         String templateDocumentId,
                                                         String destinationFolderId,
                                                         String title,
                                                         Identity aclIdentity) throws IllegalAccessException,
                                                                               ObjectNotFoundException,
                                                                               ObjectAlreadyExistsException {
    if (StringUtils.isBlank(templateDocumentId)) {
      throw new IllegalArgumentException("templateId_is_mandatory");
    }
    if (!isValidDocumentTitle(title)) {
      throw new IllegalArgumentException("title_is_not_valid");
    }
    String username = aclIdentity.getUserId();
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node templateNode = getUserNodeByIdentifier(session, templateDocumentId, aclIdentity);
      if (templateNode != null && templateNode.isNodeType(EXO_SYMLINK)) {
        // A shortcut template copies its target, so the new document holds the
        // content, not a link
        templateNode = getUserNodeByIdentifier(session,
                                               templateNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString(),
                                               aclIdentity);
      }
      if (templateNode == null || !templateNode.isNodeType(NodeTypeConstants.NT_FILE)) {
        throw new ObjectNotFoundException("Template document with id '" + templateDocumentId + "' not found");
      }
      Node destinationNode;
      if (StringUtils.isBlank(destinationFolderId) && ownerId > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
        destinationNode = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
        if (destinationNode == null) {
          throw new ObjectNotFoundException("Drive root of identity '" + ownerId + "' not found");
        }
      } else {
        // A folder shortcut is followed to its target and a node that is not a
        // folder is refused, before the right is checked and the document added
        try {
          destinationNode = getUploadFolder(session, destinationFolderId, aclIdentity);
        } catch (IllegalArgumentException e) {
          throw new IllegalArgumentException("destination_is_not_a_folder", e);
        }
      }
      // Decided on both ends as resolved, before the add right: the template's
      // target and the folder the copy lands in, the owner's drive root
      // included
      checkCanLeaveSpace(templateNode, destinationNode, DocumentSharingRefusedException.CREATE_FROM_TEMPLATE_ACTION);
      // The repository's own rule, the one it applies again at save: the
      // folder's owner holds every right, and add_node is the right an added
      // node needs
      session.checkPermission(destinationNode.getPath(), PermissionType.ADD_NODE);
      // The drawer shows the template's extension apart from the name field, so
      // a title typed without one takes the template's
      String documentTitle = title.trim();
      String templateName = templateNode.getName();
      if (documentTitle.lastIndexOf('.') <= 0 && templateName.lastIndexOf('.') > 0) {
        documentTitle = documentTitle.concat(templateName.substring(templateName.lastIndexOf('.')));
      }
      // The node name and exo:title come from the same string, through the
      // helper renameDocument uses, so a clash with a renamed document is seen
      String name = cleanedNodeName(documentTitle, NodeTypeConstants.NT_FILE);
      if (destinationNode.hasNode(name)) {
        throw new ObjectAlreadyExistsException("A document named '" + documentTitle + "' already exists in the target folder");
      }
      Node newNode = destinationNode.addNode(name, templateNode.getPrimaryNodeType().getName());
      addProperties(templateNode, newNode, documentTitle);
      destinationNode.save();
      try {
        VersionHistoryUtils.createVersion(newNode);
      } catch (Exception e) {
        // The document is saved: it exists without its first version, and its
        // creation is still announced
        LOG.warn("The first version of the document '{}' created from the template '{}' could not be created",
                 newNode.getPath(),
                 templateDocumentId,
                 e);
      }
      // One creation per document, whatever the name the user chose: the copy is
      // created under its final name, so no rename follows
      listenerService.broadcast(CREATE_DOCUMENT_EVENT, username, newNode);
      return toFileNode(identityManager, aclIdentity, newNode, "", spaceService);
    } catch (IllegalArgumentException | IllegalAccessException | ObjectNotFoundException | ObjectAlreadyExistsException e) {
      throw e;
    } catch (AccessControlException | AccessDeniedException e) {
      // The right is refused by the check before the copy, or by the repository
      // at the save of the added node: the same missing right
      throw new IllegalAccessException("Permission to add document is missing");
    } catch (Exception e) {
      throw new IllegalStateException("Error creating document from template '" + templateDocumentId + "'", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Reads the folder an upload is filed into, in the user's session: a
   * shortcut to a folder is the folder it targets, as the Documents app shows
   * it.
   *
   * @param session the user's session
   * @param folderId the folder's id, or a shortcut's
   * @param identity the user's identity, to compute the user's rights
   * @return the folder
   * @throws ObjectNotFoundException when no node has that id, or a shortcut's
   *           target is gone, or the folder is in the trash and the user is not
   *           a platform administrator
   * @throws IllegalArgumentException when the node is not a folder
   * @throws RepositoryException when the node can't be read
   */
  private Node getUploadFolder(Session session, String folderId, Identity identity) throws ObjectNotFoundException,
                                                                                    RepositoryException {
    Node folder = getUserNodeByIdentifier(session, folderId, identity);
    if (folder != null && folder.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
      folder = getUserNodeByIdentifier(session, folder.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString(), identity);
    }
    if (folder == null) {
      throw new ObjectNotFoundException("The folder " + folderId + " doesn't exist");
    }
    if (!JCRDocumentsUtil.isFolder(folder)) {
      throw new IllegalArgumentException("The document " + folderId + " is not a folder: a file is filed into a folder");
    }
    return folder;
  }

  @Override
  public AbstractNode copyDocument(String nodeId, String destintionNodeId, Identity aclIdentity) throws IllegalAccessException,
                                                                                                ObjectNotFoundException {
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node sourceNode = getUserNodeByIdentifier(session, nodeId, aclIdentity);
      if (sourceNode == null) {
        throw new ObjectNotFoundException("Source node with id '" + nodeId + "' not found");
      }
      Node destintionNode = getUserNodeByIdentifier(session, destintionNodeId, aclIdentity);
      if (destintionNode != null && destintionNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)
          && destintionNode.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)) {
        // A folder shortcut is the folder it leads to: the check and the copy
        // both use it, a link holding no child. A shortcut to a file stays the
        // link, which holds no child and refuses the copy; one whose target is gone,
        // unreadable or in the trash, which keeps its identifier, leads nowhere
        Node target = getNodeByIdentifier(session, destintionNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString());
        if (target == null || trashStorage.isInTrash(target)) {
          throw new ObjectNotFoundException("The folder shortcut '" + destintionNodeId + "' leads to no folder the user reads");
        }
        if (JCRDocumentsUtil.isFolder(target)) {
          destintionNode = target;
        }
      }
      if (destintionNode == null) {
        throw new ObjectNotFoundException("Destintion node with id '" + nodeId + "' not found");
      }
      checkCanLeaveSpace(sourceNode, destintionNode, DocumentSharingRefusedException.COPY_ACTION);
      Node newNode = null;
      newNode = duplicateItem(sourceNode, destintionNode, sourceNode.getParent(), "");
      destintionNode.save();
      VersionHistoryUtils.createVersion(newNode);
      return toFileNode(identityManager, aclIdentity, destintionNode, "", spaceService);
    } catch (ObjectNotFoundException | DocumentSharingRefusedException e) {
      throw e;
    } catch (Exception e) {
      throw new RuntimeException(e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }

  }

  @Override
  public void checkCanCopyInto(String sourceId,
                               String destinationFolderId,
                               Identity aclIdentity,
                               String action) throws IllegalAccessException, ObjectNotFoundException {
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node sourceNode = getNodeByIdentifier(session, sourceId);
      if (sourceNode == null) {
        throw new ObjectNotFoundException("Document with id '" + sourceId + "' not found");
      }
      // The folder an import files into: a folder shortcut is its target
      checkCanLeaveSpace(sourceNode, getUploadFolder(session, destinationFolderId, aclIdentity), action);
    } catch (IllegalArgumentException | ObjectNotFoundException | DocumentSharingRefusedException e) {
      throw e;
    } catch (RepositoryException e) {
      throw new IllegalStateException("Whether document " + sourceId + " may be copied into folder " + destinationFolderId
          + " could not be decided", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public void moveDocument(Session session,
                           long ownerId,
                           String fileId,
                           String destPath,
                           Identity aclIdentity,
                           String conflictAction) throws Exception {
    Node node;
    String username = aclIdentity.getUserId();
    SessionProvider sessionProvider = null;
    try {
      if (StringUtils.isBlank(fileId) && ownerId > 0) {
        org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(String.valueOf(ownerId));
        sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
        node = getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
      } else {
        node = getUserNodeByIdentifier(session, fileId, aclIdentity);
      }
      moveNode(session, node, username, aclIdentity, destPath, conflictAction);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  private void moveNode(Session session,
                        Node node,
                        String username,
                        Identity aclIdentity,
                        String destPath,
                        String conflictAction) throws Exception {
    if (node == null) {
      return;
    }
    checkCanMoveOutOfSpace(node, getNodeAt(session, destPath), username);
    checkCanMoveInto(session, destPath, aclIdentity);
    if (node.canAddMixin(NodeTypeConstants.EXO_MODIFY)) {
      node.addMixin(NodeTypeConstants.EXO_MODIFY);
    }
    Calendar now = Calendar.getInstance();
    node.setProperty(NodeTypeConstants.EXO_DATE_MODIFIED, now);
    node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE, now);
    node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIER, username);

    node.save();

    String srcPath = node.getPath();
    String nodeDestinationPath = destPath + SLASH + node.getName();
    if (session.itemExists(nodeDestinationPath)) {
      handleMoveDocConflict(session, node, srcPath, destPath, conflictAction);
    } else {
      node.getSession().getWorkspace().move(srcPath, nodeDestinationPath);
      node.save();
      listenerService.broadcast(EVENT_DOCUMENT_MOVED,
                                Map.of(SRC_PATH, srcPath, DEST_PATH, nodeDestinationPath),
                                node.getPrimaryNodeType().getName());
    }
  }

  /**
   * A folder given by its path whose last node is a folder shortcut is its
   * target, where the listing by path lists it: the Documents app reached by
   * a URL that ends on a shortcut (Personal Documents' Public, reloaded)
   * creates a new folder there. Only the last node is resolved: a shortcut at
   * a middle segment, which the listing of a space drive follows, is not, and
   * the import by path does not resolve one. Read in the given session, a
   * target it cannot read is not found. A shortcut's id is not resolved
   * either: createFolder given one with no path refuses it on its add right,
   * and a path given with it is read under the link, which holds no child,
   * so a child it names is not found; a path that leads back to the link
   * itself ({@code .}) reaches its target, on the target's add right.
   */
  private Node toShortcutTarget(Session session, Node node, String folderPath) throws RepositoryException,
                                                                                  ObjectNotFoundException {
    if (!node.isNodeType(NodeTypeConstants.EXO_SYMLINK) || !node.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)) {
      return node;
    }
    Node target = getNodeByIdentifier(session, node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString());
    if (target == null) {
      throw new ObjectNotFoundException("Folder with path : " + folderPath + " isn't found");
    }
    return target;
  }

  /**
   * Refuses a move into a destination the user may not add to (D-37), before
   * anything is written: its add right ({@link JCRDocumentsUtil#canAdd}) is
   * false on a folder whose entries do not give the user add_node and
   * set_property and that the user does not own in their own personal folder,
   * and on a node that is not a folder, such as a file or a folder shortcut.
   * The repository's own check on a move asks the destination for add_node
   * only.
   *
   * @throws IllegalAccessException with {@link #CANNOT_ADD_TO_FOLDER} when the
   *           user may not add there
   * @throws RepositoryException when the destination cannot be read
   */
  private void checkCanMoveInto(Session session, String destPath, Identity aclIdentity) throws IllegalAccessException,
                                                                                         RepositoryException {
    Item destination = session.getItem(destPath);
    if (!(destination instanceof Node destinationNode) || !JCRDocumentsUtil.canAdd(destinationNode, aclIdentity)) {
      throw new IllegalAccessException(CANNOT_ADD_TO_FOLDER);
    }
  }

  /**
   * Refuses a copy or a shortcut that would take a document out of a space
   * keeping its documents inside (§4.3 rows #5 and #7), as the space
   * guard decides it ({@link DocumentSpaceGuard#getLeftKeptInsideSpace}), on
   * the nodes the write uses: the source as the user's session read it, a
   * symlink deciding as its target, and the folder it goes to, a folder
   * shortcut deciding as its target and a trashed folder by its restore path.
   * Another space, a sub-space, a personal drive, a folder in no space and a
   * destination that cannot be read are outside it. Nobody is exempt. A move
   * is decided by {@link #checkCanMoveOutOfSpace}.
   *
   * @param source the document copied or linked to, read in the user's
   *          session: a document the user cannot read never reaches this check
   * @param destination the folder it goes to, null when it cannot be read
   * @param action the operation, reported when the refusal is logged
   * @throws DocumentSharingRefusedException with
   *           {@link DocumentSharingRefusedException#KEPT_INSIDE_COPY_MOVE_SHORTCUT},
   *           naming the document decided, a symlink's target
   * @throws RepositoryException when the source's space cannot be read: the
   *           caller writes nothing
   */
  private void checkCanLeaveSpace(Node source, Node destination, String action) throws DocumentSharingRefusedException,
                                                                                    RepositoryException {
    DocumentSpaceGuard guard = getDocumentSpaceGuard();
    refuseLeavingSpace(guard, guard.getLeftKeptInsideSpace(source, destination), source, action);
  }

  /**
   * Refuses a move as {@link #checkCanLeaveSpace} refuses a copy, but for a
   * shortcut that stays in the personal documents of the user who moves it
   * (D-13's reach): a shortcut to a protected space's document lying in that
   * user's personal drive may move to that drive's root or to any folder under
   * it, since it gives nobody new access there. The space guard decides it
   * ({@link DocumentSpaceGuard#getLeftKeptInsideSpaceOnMove}) by the paths the
   * repository reports, a folder shortcut as destination followed to its
   * target; moving it anywhere else is decided as its target.
   *
   * @param source the document moved, read in the user's session
   * @param destination the folder it goes to, null when it cannot be read
   * @param username the user who moves it: the user of the operation's
   *          identity, which the service builds from the authenticated user,
   *          never a value of the request
   * @throws DocumentSharingRefusedException with
   *           {@link DocumentSharingRefusedException#KEPT_INSIDE_COPY_MOVE_SHORTCUT}
   *           and {@link DocumentSharingRefusedException#MOVE_ACTION}, naming
   *           the document decided, a symlink's target
   * @throws RepositoryException when the source's space cannot be read: the
   *           caller writes nothing
   */
  private void checkCanMoveOutOfSpace(Node source, Node destination, String username) throws DocumentSharingRefusedException,
                                                                                         RepositoryException {
    DocumentSpaceGuard guard = getDocumentSpaceGuard();
    refuseLeavingSpace(guard,
                       guard.getLeftKeptInsideSpaceOnMove(source, destination, username),
                       source,
                       DocumentSharingRefusedException.MOVE_ACTION);
  }

  private static void refuseLeavingSpace(DocumentSpaceGuard guard,
                                         Space space,
                                         Node source,
                                         String action) throws DocumentSharingRefusedException, RepositoryException {
    if (space != null) {
      throw new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT,
                                                space.getSpaceId(),
                                                guard.getDocumentIdentifier(source),
                                                action);
    }
  }

  /**
   * @return the node at the path, in the given session; null when it holds no
   *         node the session reads
   */
  private Node getNodeAt(Session session, String path) throws RepositoryException {
    return session.itemExists(path) && session.getItem(path) instanceof Node node ? node : null;
  }

  @Override
  public void moveDocument(long ownerId,
                           String fileId,
                           String destPath,
                           Identity aclIdentity,
                           String conflictAction) throws ObjectAlreadyExistsException, ObjectNotFoundException, IllegalAccessException {
    SessionProvider sessionProvider = null;
    Session session;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      moveDocument(session, ownerId, fileId, destPath, aclIdentity, conflictAction);
    } catch (ObjectAlreadyExistsException e) {
      throw new ObjectAlreadyExistsException(e);
    } catch (ObjectNotFoundException e) {
      throw e;
    } catch (IllegalAccessException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error moving document's id " + fileId, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public List<Long> getDocumentCategoryIds(long ownerId, Identity aclIdentity) {
    org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(ownerId);
    if (ownerIdentity == null) {
      return Collections.emptyList();
    }
    SessionProvider sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
    try {
      Node identityRootNode = getIdentityRootNode(spaceService,
                                                  nodeHierarchyCreator,
                                                  ownerIdentity.getRemoteId(),
                                                  ownerIdentity,
                                                  sessionProvider);
      if (identityRootNode == null) {
        return Collections.emptyList();
      }
      Session session = identityRootNode.getSession();
      String rootPath = identityRootNode.getPath();
      String query = String.format(DOCUMENT_CATEGORY_IDS_QUERY, JCRSQLUtil.escapePath(rootPath));

      Query jcrQuery = session.getWorkspace().getQueryManager().createQuery(query, Query.SQL);
      QueryResult result = jcrQuery.execute();

      Set<Long> ids = new HashSet<>();
      NodeIterator nodes = result.getNodes();
      while (nodes.hasNext()) {
        Node node = nodes.nextNode();
        if (node.hasProperty(DOCUMENT_CATEGORY_IDS)) {
          Value[] values = node.getProperty(DOCUMENT_CATEGORY_IDS).getValues();
          for (Value value : values) {
            try {
              ids.add(Long.parseLong(value.getString()));
            } catch (NumberFormatException ignored) {
              // skip invalid entries
            }
          }
        }
      }
      return new ArrayList<>(ids);
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving associated document category ids", e);
    } finally {
      sessionProvider.close();
    }
  }

  private void handleMoveDocConflict(Session session,
                                     Node node,
                                     String srcPath,
                                     String destPath,
                                     String conflictAction) throws RepositoryException, ObjectAlreadyExistsException {
    int count = 0;
    String originName = node.getName();
    String name = originName;
    if (Objects.equals(conflictAction, KEEP_BOTH)) {
      while (session.itemExists(destPath + SLASH + name)) {
        name = increaseNameIndex(originName, ++count);
      }
      destPath = destPath + SLASH + name;
      node.getSession().getWorkspace().move(srcPath, destPath);
      writeKeptBothTitle(session.getWorkspace().getName(), destPath, count);

      listenerService.broadcast(EVENT_DOCUMENT_MOVED,
                                Map.of(SRC_PATH, srcPath, DEST_PATH, destPath),
                                node.getPrimaryNodeType().getName());
    } else if (Objects.equals(conflictAction, CREATE_NEW_VERSION)) {
      Node destNode = (Node) session.getItem(destPath + SLASH + name);
      Node scrNode = (Node) session.getItem(srcPath);
      if (destNode.isNodeType(NodeTypeConstants.MIX_VERSIONABLE)) {
        Node destContentNode = destNode.getNode(NodeTypeConstants.JCR_CONTENT);
        Node scrContentNode = scrNode.getNode(NodeTypeConstants.JCR_CONTENT);
        destContentNode.setProperty(NodeTypeConstants.JCR_DATA,
                                    scrContentNode.getProperty(NodeTypeConstants.JCR_DATA).getStream());
        destContentNode.setProperty(NodeTypeConstants.JCR_LAST_MODIFIED, Calendar.getInstance());
        if (destNode.isNodeType(NodeTypeConstants.EXO_MODIFY)) {
          destNode.setProperty(NodeTypeConstants.EXO_DATE_MODIFIED, Calendar.getInstance());
          destNode.setProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE, Calendar.getInstance());
        }
        destNode.save();
        scrNode.remove();
        if (!destNode.isCheckedOut()) {
          destNode.checkout();
        }
        destNode.checkin();
        destNode.checkout();
        destNode.getSession().save();
      }
    } else {
      Node destNode = (Node) session.getItem(destPath + SLASH + name);
      Map<String, Boolean> map = new HashMap<>();
      map.put("versionable", destNode.isNodeType(NodeTypeConstants.MIX_VERSIONABLE));
      throw new ObjectAlreadyExistsException(map);
    }
  }

  /**
   * Gives a node a keep-both move renamed the indexed title, through a system
   * session for the mover: the move has committed on its own, and a node
   * arriving in a space's drive has lost its creator's entry, which would
   * refuse the write to a mover who created it and leave it half-written.
   */
  private void writeKeptBothTitle(String workspace, String path, int count) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      Node destNode = (Node) systemProvider.getSession(workspace, repositoryService.getCurrentRepository()).getItem(path);
      if (destNode.hasProperty(NodeTypeConstants.EXO_TITLE)) {
        String exoTitle = getNewIndexedName(destNode.getProperty(NodeTypeConstants.EXO_TITLE).getString(), "(" + count + ")");
        destNode.setProperty(NodeTypeConstants.EXO_TITLE, exoTitle);
        destNode.save();
      }
    } finally {
      systemProvider.close();
    }
  }

  /**
   * Copies a node under {@code destinationNode}, recursing into a folder's
   * children.
   * <p>
   * When the destination already holds a node of the source's name - always
   * the case for a copy into the source's own parent, and for a copy into
   * another folder that holds a node of the same name - the copy cannot keep
   * that name, so a {@code " (n)"} counter is appended, {@code n} being the
   * first free index. For a file the counter is inserted <em>before</em> the
   * extension - {@code report (1).docx}, never {@code report.docx (1)}, which is
   * no longer recognised as a .docx and does not open - through the same
   * {@code getNewIndexedName} helper the move / keepBoth path uses. Folders keep
   * the trailing form - a dot in a folder name is part of the name, not an
   * extension - and so do hidden files, whose only dot opens the name.
   *
   * @param oldNode the node to copy
   * @param destinationNode the node the copy is added under
   * @param parentNode the source's parent, compared against the destination to
   *          decide whether the copy is an in-place duplicate, which takes the
   *          prefix and a lower-cased name
   * @param prefixClone optional prefix prepended to an in-place duplicate's
   *          name and title
   * @return the newly created node, or null for a thumbnails folder
   * @throws RepositoryException if the repository cannot be read or written
   * @throws UnsupportedEncodingException if the name cannot be URL-decoded
   */
  private Node duplicateItem(Node oldNode,
                             Node destinationNode,
                             Node parentNode,
                             String prefixClone) throws RepositoryException, UnsupportedEncodingException {
    if (oldNode.isNodeType(NodeTypeConstants.EXO_THUMBNAILS_FOLDER)) {
      return null;
    }
    if ((oldNode.isNodeType(NodeTypeConstants.NT_UNSTRUCTURED) || oldNode.isNodeType(NodeTypeConstants.NT_FOLDER))
        && !oldNode.getParent().getPath().equals(destinationNode.getPath())
        && oldNode.getPath().contains(destinationNode.getPath())) {
      // If the destination node is a child of the node to copy, we should not
      // duplicate it
      throw new IllegalStateException("Cannot duplicate a node into its own child");
    }
    Node newNode = null;
    String name = oldNode.getName();
    String title =
                 oldNode.hasProperty(NodeTypeConstants.EXO_TITLE) ? oldNode.getProperty(NodeTypeConstants.EXO_TITLE).getString() :
                                                                  oldNode.getName();
    boolean inPlace = ((NodeImpl) destinationNode).getIdentifier().equals(((NodeImpl) parentNode).getIdentifier());
    if (inPlace && StringUtils.isNotEmpty(prefixClone)) {
      name = prefixClone.concat(" ").concat(name);
      title = prefixClone.concat(" ").concat(title);
    }
    // A file's counter goes before the extension, a folder's at the end: see the
    // method javadoc. Both sides use one index so the node name and the title a
    // user sees stay in step. A dot at index 0 is not an extension separator but a
    // hidden-file marker (".gitignore"), and splitting there would yield a name
    // beginning with the counter, so those keep the trailing form - the same
    // "dot > 0" guard cleanNameWithAccents applies.
    boolean beforeExtension = !isFolder(oldNode) && name.lastIndexOf('.') > 0;
    // A name is taken when the destination holds it as it is (the source itself,
    // for an in-place duplicate) or as the node is added under, which addedName
    // computes for both the probe and addNode.
    boolean folder = oldNode.isNodeType(NodeTypeConstants.NT_FOLDER);
    String newName = name;
    int i = 0;
    while (destinationNode.hasNode(newName) || destinationNode.hasNode(addedName(newName, inPlace, folder))) {
      i++;
      newName = beforeExtension ? getNewIndexedName(name, " (" + i + ")") : name + " (" + i + ")";
    }
    name = addedName(newName, inPlace, folder);
    if (i > 0) {
      title = beforeExtension ? getNewIndexedName(title, " (" + i + ")") : title + " (" + i + ")";
    }
    if (folder) {
      newNode = destinationNode.addNode(name, NodeTypeConstants.NT_FOLDER);
      newNode.setProperty(NodeTypeConstants.EXO_TITLE, title);
      NodeIterator nodeIterator = oldNode.getNodes();
      while (nodeIterator.hasNext()) {
        Node node = nodeIterator.nextNode();
        duplicateItem(node, newNode, parentNode, prefixClone);
      }
    } else {
      newNode = destinationNode.addNode(name, oldNode.getPrimaryNodeType().getName());
      addProperties(oldNode, newNode, title);
    }
    return newNode;
  }

  /**
   * The node name a title gets, shared by the rename of a file or a folder and by
   * the creation from a template document: the special characters replaced, the
   * accents removed, the JCR-illegal characters escaped, then one URL-decoding,
   * which undoes the second escaping of {@code %} (and turns a {@code +} into a
   * space, as the rename always did). createFolder and getNewName compute a
   * folder's name apart.
   *
   * @param title the title the user gave
   * @param nodeType the node type, which decides whether an extension is kept apart
   * @return the node name
   * @throws UnsupportedEncodingException never, UTF-8 being always supported
   */
  private String cleanedNodeName(String title, String nodeType) throws UnsupportedEncodingException {
    String name = Text.escapeIllegalJcrChars(cleanName(title.toLowerCase(), nodeType));
    name = cleanNameWithAccents(name, nodeType);
    return URLDecoder.decode(name, "UTF-8");
  }

  /**
   * @param name the name a copy is given, counter included
   * @param inPlace true for a copy into the source's own folder
   * @param folder true for an {@code nt:folder}
   * @return the name the copy's node is added under: lower-cased for an
   *         in-place copy, then URL-decoded, then lower-cased for an
   *         {@code nt:folder}, so a percent-escape of an upper-case letter is
   *         lower-cased too, then {@code %25} for a name that is {@code %}
   *         alone ({@link NodeNameUtil#appNodeName})
   * @throws UnsupportedEncodingException never, UTF-8 being supported
   */
  private static String addedName(String name, boolean inPlace, boolean folder) throws UnsupportedEncodingException {
    String decoded = URLDecoder.decode(inPlace ? name.toLowerCase() : name, "UTF-8");
    return NodeNameUtil.appNodeName(folder ? decoded.toLowerCase() : decoded);
  }

  private void addProperties(Node oldNode, Node newNode, String title) throws RepositoryException {
    if (oldNode.isNodeType(NodeTypeConstants.MIX_VERSIONABLE) && !newNode.isNodeType(NodeTypeConstants.MIX_VERSIONABLE))
      newNode.addMixin(NodeTypeConstants.MIX_VERSIONABLE);

    if (oldNode.isNodeType(NodeTypeConstants.MIX_REFERENCEABLE) && !newNode.isNodeType(NodeTypeConstants.MIX_REFERENCEABLE))
      newNode.addMixin(NodeTypeConstants.MIX_REFERENCEABLE);

    if (oldNode.isNodeType(NodeTypeConstants.MIX_COMMENTABLE) && !newNode.isNodeType(NodeTypeConstants.MIX_COMMENTABLE))
      newNode.addMixin(NodeTypeConstants.MIX_COMMENTABLE);

    if (oldNode.isNodeType(NodeTypeConstants.MIX_VOTABLE) && !newNode.isNodeType(NodeTypeConstants.MIX_VOTABLE))
      newNode.addMixin(NodeTypeConstants.MIX_VOTABLE);

    if (oldNode.isNodeType(NodeTypeConstants.MIX_I18N) && !newNode.isNodeType(NodeTypeConstants.MIX_I18N))
      newNode.addMixin(NodeTypeConstants.MIX_I18N);

    newNode.setProperty(NodeTypeConstants.EXO_TITLE, title);
    if (oldNode.hasNode(NodeTypeConstants.JCR_CONTENT)) {
      Node resourceNode = newNode.addNode(NodeTypeConstants.JCR_CONTENT, NodeTypeConstants.NT_RESOURCE);

      Calendar now = Calendar.getInstance();
      resourceNode.setProperty(NodeTypeConstants.JCR_LAST_MODIFIED, now);
      resourceNode.setProperty(NodeTypeConstants.JCR_DATA,
                               oldNode.getNode(NodeTypeConstants.JCR_CONTENT)
                                      .getProperty(NodeTypeConstants.JCR_DATA)
                                      .getStream());
      resourceNode.setProperty(NodeTypeConstants.JCR_MIME_TYPE,
                               oldNode.getNode(NodeTypeConstants.JCR_CONTENT)
                                      .getProperty(NodeTypeConstants.JCR_MIME_TYPE)
                                      .getString());
      resourceNode.setProperty(NodeTypeConstants.EXO_DATE_MODIFIED, now);
    }

    if (oldNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
      newNode.setProperty(NodeTypeConstants.EXO_WORKSPACE, oldNode.getSession().getWorkspace().getName());
      newNode.setProperty(NodeTypeConstants.EXO_PRIMARY_TYPE, oldNode.getPrimaryNodeType().getName());
      newNode.setProperty(NodeTypeConstants.EXO_SYMLINK_UUID,
                          oldNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString());
    }
  }

  private String getTimeLineQueryStatement(String rootPath,
                                           String sortField,
                                           String sortDirection,
                                           DocumentTimelineFilter filter,
                                           boolean includeHiddenFiles) {
    String hiddenableQuery = includeHiddenFiles ? " " : " AND NOT jcr:mixinTypes LIKE 'exo:hiddenable'";

    if (CollectionUtils.isNotEmpty(filter.getCategoryIds()) && CollectionUtils.isNotEmpty(filter.getExcludedCategoryIds())) {
      filter.getCategoryIds().removeAll(filter.getExcludedCategoryIds());
    }

    StringBuilder categoryFilter = new StringBuilder();
    if (CollectionUtils.isNotEmpty(filter.getCategoryIds())) {
      String joinedConditions = filter.getCategoryIds()
                                      .stream()
                                      .map(id -> "exo:categoryIds = '" + id + "'")
                                      .collect(Collectors.joining(" OR "));

      categoryFilter.append(" AND 'mix:documentsCategory' IN jcr:mixinTypes AND (")
                    .append(joinedConditions)
                    .append(")");
    }

    // Exclude categories
    if (CollectionUtils.isNotEmpty(filter.getExcludedCategoryIds())) {
      String joinedExclude = filter.getExcludedCategoryIds()
                                   .stream()
                                   .map(id -> "NOT exo:categoryIds = '" + id + "'")
                                   .collect(Collectors.joining(" AND "));

      categoryFilter.append(" AND (")
                    .append(joinedExclude)
                    .append(")");
    }

    return new StringBuilder().append("SELECT * FROM ")
                              .append("nt:base")
                              .append(" WHERE jcr:path LIKE '")
                              .append(JCRSQLUtil.escapePath(rootPath))
                              .append("/%' ")
                              .append(" AND ( jcr:primaryType='exo:symlink' OR jcr:primaryType='nt:file')")
                              .append(hiddenableQuery)
                              .append(categoryFilter)
                              .append(" ORDER BY ")
                              .append(sortField)
                              .append(" ")
                              .append(sortDirection)
                              .toString();
  }

  private String getFolderDocumentsQuery(String folderPath,
                                         String sortField,
                                         String sortDirection,
                                         List<String> types,
                                         List<Long> categoryIds,
                                         List<Long> excludedCategoryIds,
                                         boolean includeHiddenFiles) {
    String hiddenableQuery = includeHiddenFiles ? " " : " AND NOT jcr:mixinTypes LIKE 'exo:hiddenable' ";

    if (CollectionUtils.isNotEmpty(categoryIds) && CollectionUtils.isNotEmpty(excludedCategoryIds)) {
      categoryIds.removeAll(excludedCategoryIds);
    }

    StringBuilder categoryFilter = new StringBuilder();
    if (CollectionUtils.isNotEmpty(categoryIds)) {
      String joinedConditions = categoryIds.stream()
                                           .map(id -> "exo:categoryIds = '" + id + "'")
                                           .collect(Collectors.joining(" OR "));

      categoryFilter.append(" AND 'mix:documentsCategory' IN jcr:mixinTypes AND (")
                    .append(joinedConditions)
                    .append(")");
    }

    // Exclude categories
    if (CollectionUtils.isNotEmpty(excludedCategoryIds)) {
      String joinedExclude = excludedCategoryIds.stream()
                                                .map(id -> "NOT exo:categoryIds = '" + id + "'")
                                                .collect(Collectors.joining(" AND "));

      categoryFilter.append(" AND (")
                    .append(joinedExclude)
                    .append(")");
    }

    String typesStatement = " and (jcr:primaryType ='" + String.join("' OR jcr:primaryType ='", types) + "') ";
    String sortQuery = StringUtils.isEmpty(sortField)
                       && StringUtils.isEmpty(sortDirection) ? " " : " ORDER BY " + sortField + " " + sortDirection;
    String escapedFolderPath = JCRSQLUtil.escapePath(folderPath);
    return new StringBuilder().append("SELECT * FROM nt:base")
                              .append(" WHERE jcr:path LIKE '")
                              .append(escapedFolderPath)
                              .append("/%'")
                              .append(" AND NOT jcr:path LIKE '")
                              .append(escapedFolderPath)
                              .append("/%/%' ")
                              .append(typesStatement)
                              .append(hiddenableQuery)
                              .append(categoryFilter)
                              .append(sortQuery)
                              .toString();
  }

  private String getTimeLineGroupeSizeQueryStatement(String rootPath, Date before, Date after) {
    StringBuilder sb = new StringBuilder().append("SELECT * FROM ")
                                          .append(NodeTypeConstants.NT_FILE)
                                          .append(" WHERE jcr:path LIKE '")
                                          .append(JCRSQLUtil.escapePath(rootPath))
                                          .append("/%'");
    if (before != null) {
      sb.append(" AND (")
        .append(NodeTypeConstants.EXO_DATE_MODIFIED)
        .append(" < TIMESTAMP '")
        .append(formatter.format(before))
        .append("T00:00:00.000')");
    }
    if (after != null) {
      sb.append(" AND (")
        .append(NodeTypeConstants.EXO_DATE_MODIFIED)
        .append(" > TIMESTAMP '")
        .append(formatter.format(after))
        .append("T00:00:00.000')");
    }

    return sb.toString();
  }

  /**
   * Resolves a folder path under a node. A path of the user's private folder
   * that names the public folder is read through a system session, and the node
   * returned belongs to it: the provider of that session is added to
   * {@code systemProviders}, and the caller closes it once it has read the node
   * for the last time. In a space drive, a shortcut met in the middle of the
   * path is followed to its target, and a target in the trash is answered as a
   * missing one unless the user is a platform administrator.
   *
   * @param node the node the path starts from
   * @param folderPath the folder path
   * @param sessionProvider the provider of the caller's session
   * @param systemProviders where the providers opened here are added
   * @param identity the user a target in the trash is answered for: a platform
   *          administrator reads it, anyone else finds it missing
   * @return the node, null when the path leads to none
   * @throws ObjectNotFoundException when the folder isn't found
   */
  private Node getNodeByPath(Node node,
                             String folderPath,
                             SessionProvider sessionProvider,
                             List<SessionProvider> systemProviders,
                             Identity identity) throws ObjectNotFoundException {
    String parentPath = "";
    try {
      parentPath = node.getPath();
      String cleanedFolderPath = java.net.URLDecoder.decode(folderPath.startsWith(SLASH) ? folderPath.substring(1) : folderPath,
                                                            StandardCharsets.UTF_8)
                                                    .replace("%", "%25");
      // The node is the personal drive, and the folder path does not start with
      // the user's root node name
      if ((node.getName().equals(USER_PRIVATE_ROOT_NODE) || node.getName().equals(USER_PUBLIC_ROOT_NODE))
          && node.hasNode(cleanedFolderPath)) {
        return node.getNode(cleanedFolderPath);
      }
      if ((node.getName().equals(USER_PRIVATE_ROOT_NODE))) {
        if (folderPath.startsWith(USER_PRIVATE_ROOT_NODE)) {
          folderPath = folderPath.split(USER_PRIVATE_ROOT_NODE + SLASH)[1];
          folderPath = java.net.URLDecoder.decode(folderPath, StandardCharsets.UTF_8).replace("%", "%25");
          if (node.hasNode(folderPath)) {
            return node.getNode(folderPath);
          } else {
            return node.getNode(folderPath.toLowerCase());
          }
        }
        if (folderPath.startsWith(USER_PUBLIC_ROOT_NODE)) {
          SessionProvider systemSessionProvides = SessionProvider.createSystemProvider();
          systemProviders.add(systemSessionProvides);
          Session systemSession = systemSessionProvides.getSession(sessionProvider.getCurrentWorkspace(),
                                                                   sessionProvider.getCurrentRepository());
          Node selectedNode = getNodeByIdentifier(systemSession, ((NodeImpl) node).getIdentifier());
          folderPath = java.net.URLDecoder.decode(folderPath, StandardCharsets.UTF_8).replace("%", "%25");
          if (selectedNode != null) {
            Node parent = selectedNode.getParent();
            if (parent.hasNode(folderPath)) {
              return parent.getNode(folderPath);
            } else {
              return parent.getNode(folderPath.toLowerCase());
            }
          }
        }
      } else if ((node.getName().equals(USER_PUBLIC_ROOT_NODE))) {
        if (folderPath.startsWith(USER_PRIVATE_ROOT_NODE + SLASH + USER_PUBLIC_ROOT_NODE)) {
          folderPath = folderPath.split(USER_PRIVATE_ROOT_NODE + SLASH + USER_PUBLIC_ROOT_NODE + SLASH)[1];
          folderPath = java.net.URLDecoder.decode(folderPath, StandardCharsets.UTF_8).replace("%", "%25");
          if (node.hasNode(folderPath)) {
            return node.getNode(folderPath);
          } else {
            return node.getNode(folderPath.toLowerCase());
          }
        }
        if (folderPath.startsWith(USER_PUBLIC_ROOT_NODE)) {
          folderPath = folderPath.split(USER_PUBLIC_ROOT_NODE + SLASH)[1];
          folderPath = java.net.URLDecoder.decode(folderPath, StandardCharsets.UTF_8).replace("%", "%25");
          if (node.hasNode(folderPath)) {
            return node.getNode(folderPath);
          } else {
            return node.getNode(folderPath.toLowerCase());
          }
        }
      } else {
        String[] splittedNodePath = folderPath.split(SLASH);
        if (splittedNodePath.length == 0) {
          return node;
        }
        Node currentNode = node;
        for (String nodeName : splittedNodePath) {
          if (StringUtils.isNotBlank(nodeName) && currentNode != null) {
            if (currentNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
              String sourceNodeId = currentNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
              currentNode = getUserNodeByIdentifier(currentNode.getSession(), sourceNodeId, identity);
            }
            nodeName = java.net.URLDecoder.decode(nodeName, StandardCharsets.UTF_8).replace("%", "%25");
            if (currentNode != null) {
              if (currentNode.hasNode(nodeName)) {
                currentNode = currentNode.getNode(nodeName);
              } else {
                currentNode = currentNode.getNode(nodeName.toLowerCase());
              }
            }
          }
        }
        return currentNode;
      }
    } catch (RepositoryException repositoryException) {
      throw new ObjectNotFoundException("Folder with path : " + parentPath + folderPath + " isn't found");
    }
    return null;
  }

  @Override
  public void updatePermissions(String documentID,
                                NodePermission nodePermissionEntity,
                                Identity aclIdentity,
                                Map<String, Set<String>> storedForms) {
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node node = getUserNodeOrThrow(session, documentID, aclIdentity);
      Map<String, String[]> permissions = toAccessList(node, nodePermissionEntity, storedForms, aclIdentity);
      if (node.canAddMixin(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
        node.addMixin(NodeTypeConstants.EXO_PRIVILEGEABLE);
      }
      Calendar now = Calendar.getInstance();
      node.setProperty(NodeTypeConstants.EXO_DATE_MODIFIED, now);
      node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE, now);
      node.save();
      Map<Long, String> toUnShare = new HashMap<>();
      ((ExtendedNode) node).getACL().getPermissionEntries().forEach(accessControlEntry -> {
        if (!permissions.containsKey(accessControlEntry.getIdentity())) {
          if (!accessControlEntry.getIdentity().startsWith("*:") && !accessControlEntry.getIdentity().startsWith("redactor:/")
              && !accessControlEntry.getIdentity().startsWith("manager:/")) {
            org.exoplatform.social.core.identity.model.Identity userIdentity =
                                                                             identityManager.getOrCreateUserIdentity(accessControlEntry.getIdentity());
            if (userIdentity != null) {
              toUnShare.put(Long.valueOf(userIdentity.getId()), accessControlEntry.getPermission());
            }
          } else if (accessControlEntry.getIdentity().startsWith("*:/spaces")) {
            Space space = spaceService.getSpaceByGroupId(accessControlEntry.getIdentity().substring(2));
            if (space != null) {
              toUnShare.put(Long.valueOf(identityManager.getOrCreateSpaceIdentity(space.getPrettyName()).getId()),
                            accessControlEntry.getPermission());
            }
          }
        }
      });
      nodePermissionEntity.setToUnShare(toUnShare);
      ((ExtendedNode) node).setPermissions(permissions);
      session.save();
    } catch (Exception e) {
      throw new IllegalStateException("Error updating permissi" +
          "ons of document'" + documentID, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public DocumentAccessChange getAccessChange(String documentId,
                                              Space space,
                                              NodePermission permissions,
                                              Identity aclIdentity) {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      Node node = ((ExtendedSession) systemSession).getNodeByIdentifier(documentId);
      Set<String> storedIdentities = new HashSet<>();
      for (AccessControlEntry entry : ((ExtendedNode) node).getACL().getPermissionEntries()) {
        storedIdentities.add(entry.getIdentity());
      }
      Set<String> requestedIdentities = permissions == null ? Set.of()
                                                            : toAccessList(node, permissions, Map.of(), aclIdentity).keySet();
      Set<String> driveRootIdentities = new HashSet<>();
      String driveRootPath = JCRDocumentsUtil.getSpaceDriveRootPath(nodeHierarchyCreator, space);
      if (systemSession.itemExists(driveRootPath)) {
        Map<String, List<String>> driveRootAccessList = getDocumentSpaceGuard().getAccessList((Node) systemSession.getItem(driveRootPath));
        if (driveRootAccessList != null) {
          driveRootIdentities.addAll(driveRootAccessList.keySet());
        }
      }
      return new DocumentAccessChange(storedIdentities, Set.copyOf(requestedIdentities), driveRootIdentities);
    } catch (RepositoryException e) {
      throw new IllegalStateException("The access of document " + documentId + " could not be read", e);
    } finally {
      sessionProvider.close();
    }
  }

  public void shareDocument(String documentId, long destId, Identity aclIdentity, boolean notifyMember) {
    Node rootNode = null;
    Node shared = null;
    SessionProvider sessionProvider = null;
    SessionProvider userSessionProvider = null;
    try {
      sessionProvider = SessionProvider.createSystemProvider();
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      Session session = systemSession;
      Node currentNode = getUserNodeOrThrow(session, documentId, aclIdentity);
      // add symlink to destination user
      org.exoplatform.social.core.identity.model.Identity destIdentity = identityManager.getIdentity(String.valueOf(destId));
      if (destIdentity != null && destIdentity.isDeleted()) {
        return;
      }
      rootNode = getIdentityRootNode(spaceService, nodeHierarchyCreator, destIdentity, session);
      if (!destIdentity.getProviderId().equals(SPACE_PROVIDER_ID)) {
        rootNode = rootNode.getNode("Documents");
      }
      if (!rootNode.hasNode(SHARED_FOLDER_NAME)) {
        shared = rootNode.addNode(SHARED_FOLDER_NAME);
        rootNode.save();
      } else {
        shared = rootNode.getNode(SHARED_FOLDER_NAME);
      }
      if (destIdentity.isSpace()) {
        userSessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
        session = userSessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
        shared = getNodeByIdentifier(session, ((ExtendedNode) shared).getIdentifier());
      }
      if (currentNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        String sourceNodeId = currentNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
        currentNode = getUserNodeOrThrow(session, sourceNodeId, aclIdentity);
      }
      Node linkNode = null;
      if (shared.hasNode(currentNode.getName())) {
        // link node already exist
        linkNode = shared.getNode(currentNode.getName());
        if (destIdentity.getProviderId().equals(SPACE_PROVIDER_ID)) {
          if (!isShortcutOf(linkNode, currentNode)) {
            LOG.debug("A shortcut of another document holds the name of the shared one in the space's Shared folder, it is left as it is");
            return;
          }
          if (!isDocumentSharedWithSamePermissions(currentNode, linkNode, destIdentity)) {
            linkNode = alignShortcutAccessList(systemSession, linkNode, currentNode);
            broadcastShare(documentId, destId, aclIdentity, destIdentity, linkNode, notifyMember);
          }
          return;
        }
        // check if the document is already shared with the same permissions
        if (isDocumentSharedWithSamePermissions(currentNode, linkNode, destIdentity)) {
          return;
        }
      } else {
        linkNode = shared.addNode(currentNode.getName(), NodeTypeConstants.EXO_SYMLINK);
      }
      linkNode.setProperty(NodeTypeConstants.EXO_WORKSPACE, repository.getConfiguration().getDefaultWorkspaceName());
      linkNode.setProperty(NodeTypeConstants.EXO_PRIMARY_TYPE, currentNode.getPrimaryNodeType().getName());
      linkNode.setProperty(NodeTypeConstants.EXO_SYMLINK_UUID, ((ExtendedNode) currentNode).getIdentifier());
      if (linkNode.canAddMixin(NodeTypeConstants.EXO_SORTABLE)) {
        linkNode.addMixin("exo:sortable");
      }
      if (currentNode.hasProperty(NodeTypeConstants.EXO_TITLE)) {
        linkNode.setProperty(NodeTypeConstants.EXO_TITLE, currentNode.getProperty(NodeTypeConstants.EXO_TITLE).getString());
      }
      linkNode.setProperty(NodeTypeConstants.EXO_NAME, currentNode.getName());
      String nodeMimeType = getMimeType(currentNode);
      linkNode.addMixin(NodeTypeConstants.MIX_FILE_TYPE);
      linkNode.setProperty(NodeTypeConstants.EXO_FILE_TYPE, nodeMimeType);
      session.save();
      Map<String, String[]> permissions = new HashMap<>();
      if (destIdentity.getProviderId().equals(SPACE_PROVIDER_ID)) {
        permissions.putAll(permissionsByIdentity(((ExtendedNode) currentNode).getACL().getPermissionEntries()));
      } else {
        List<AccessControlEntry> acc = ((ExtendedNode) currentNode).getACL().getPermissionEntries();
        List<String> accessControlEntryPermession = new ArrayList<>();
        acc.stream()
           .filter(accessControlEntry -> accessControlEntry.getIdentity().equals(destIdentity.getRemoteId()))
           .toList()
           .forEach(accessControlEntry -> {
             accessControlEntryPermession.add(accessControlEntry.getPermission());
             permissions.put(accessControlEntry.getIdentity(),
                             accessControlEntryPermession.toArray(new String[accessControlEntryPermession.size()]));
           });
      }
      if (linkNode.canAddMixin(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
        linkNode.addMixin(NodeTypeConstants.EXO_PRIVILEGEABLE);
      }
      ((ExtendedNode) linkNode).setPermissions(permissions);
      session.save();
      broadcastShare(documentId, destId, aclIdentity, destIdentity, linkNode, notifyMember);
    } catch (Exception e) {
      throw new IllegalStateException("Error updating sharing of document'" + documentId + " to identity " + destId, e);
    } finally {
      if (userSessionProvider != null) {
        userSessionProvider.close();
      }
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  private void broadcastShare(String documentId,
                              long destId,
                              Identity aclIdentity,
                              org.exoplatform.social.core.identity.model.Identity destIdentity,
                              Node linkNode,
                              boolean notifyMember) {
    if (notifyMember) {
      notifyMember(documentId, destId, aclIdentity);
    } else {
      Utils.broadcast(listenerService, "share_document_event", destIdentity, linkNode);
    }
  }

  /**
   * Aligns the access list of the shortcut a space already holds for a document
   * with the document's own list. The list is written in the given system
   * session, after the save of the document's access, which the storage checks
   * against the user's own rights on the document, has succeeded.
   *
   * @param systemSession the system session the share runs in
   * @param linkNode the shortcut, read in the sharer's session
   * @param document the shared document
   * @return the shortcut, in the system session
   * @throws RepositoryException when the access list cannot be written
   */
  private Node alignShortcutAccessList(Session systemSession, Node linkNode, Node document) throws RepositoryException {
    Node shortcut = getNodeByIdentifier(systemSession, ((ExtendedNode) linkNode).getIdentifier());
    if (shortcut.canAddMixin(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
      shortcut.addMixin(NodeTypeConstants.EXO_PRIVILEGEABLE);
    }
    ((ExtendedNode) shortcut).setPermissions(permissionsByIdentity(((ExtendedNode) document).getACL().getPermissionEntries()));
    systemSession.save();
    return shortcut;
  }

  /**
   * Tells whether the shortcut of a shared document holds the rights the
   * share would give it. The shortcut of a user carries the recipient's
   * entries of the document, so only those are compared. The shortcut of a
   * space carries the entries of every identity of the document, so the rights
   * of each identity are compared, an identity that is on only one side
   * included.
   *
   * @param currentNode the shared document
   * @param linkNode the shortcut already in the recipient's Shared folder
   * @param destinationIdentity the recipient, a user or a space
   * @return true when the shortcut holds what the share would write
   * @throws RepositoryException when an access list cannot be read
   */
  public boolean isDocumentSharedWithSamePermissions(Node currentNode,
                                                     Node linkNode,
                                                     org.exoplatform.social.core.identity.model.Identity destinationIdentity) throws RepositoryException {
    if (destinationIdentity.getProviderId().equals(SPACE_PROVIDER_ID)) {
      Map<String, Set<String>> documentRights = rightsByIdentity(((ExtendedNode) currentNode).getACL().getPermissionEntries());
      Map<String, Set<String>> shortcutRights = rightsByIdentity(((ExtendedNode) linkNode).getACL().getPermissionEntries());
      return documentRights.equals(shortcutRights);
    }
    String destinationRemoteId = destinationIdentity.getRemoteId();
    List<AccessControlEntry> currentNodeAcc = ((ExtendedNode) currentNode).getACL()
                                                                          .getPermissionEntries()
                                                                          .stream()
                                                                          .filter(accessControlEntry -> accessControlEntry.getIdentity()
                                                                                                                          .equals(destinationRemoteId))
                                                                          .toList();

    List<AccessControlEntry> linkNodeAcc = ((ExtendedNode) linkNode).getACL()
                                                                    .getPermissionEntries()
                                                                    .stream()
                                                                    .filter(accessControlEntry -> accessControlEntry.getIdentity()
                                                                                                                    .equals(destinationRemoteId))
                                                                    .toList();
    return currentNodeAcc.equals(linkNodeAcc);
  }

  /**
   * Groups the entries of an access list by identity, each identity keeping
   * its own entries in the order the list gives them.
   *
   * @param entries the entries of an access list
   * @return the permissions of each identity
   */
  static Map<String, String[]> permissionsByIdentity(List<AccessControlEntry> entries) {
    Map<String, String[]> permissions = new HashMap<>();
    entries.stream()
           .collect(Collectors.groupingBy(AccessControlEntry::getIdentity,
                                          Collectors.mapping(AccessControlEntry::getPermission, Collectors.toList())))
           .forEach((identity, identityPermissions) -> permissions.put(identity, identityPermissions.toArray(new String[0])));
    return permissions;
  }

  private static Map<String, Set<String>> rightsByIdentity(List<AccessControlEntry> entries) {
    return entries.stream()
                  .collect(Collectors.groupingBy(AccessControlEntry::getIdentity,
                                                 Collectors.mapping(AccessControlEntry::getPermission, Collectors.toSet())));
  }

  private static boolean isShortcutOf(Node linkNode, Node document) throws RepositoryException {
    return linkNode.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)
           && ((ExtendedNode) document).getIdentifier()
                                       .equals(linkNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString());
  }

  /**
   * Notifies the member a document is shared with. The call carries no user, so
   * a document in the trash is answered as a missing one, whoever asked.
   */
  public void notifyMember(String documentId, long destId) {
    notifyMember(documentId, destId, null);
  }

  /**
   * Notifies the member a document is shared with, on behalf of the user who
   * shares it: a document in the trash is answered as a missing one, unless the
   * user is a platform administrator.
   *
   * @param aclIdentity the user who shares the document, null when no user is
   *          behind the call
   */
  private void notifyMember(String documentId, long destId, Identity aclIdentity) {
    SessionProvider sessionProvider = null;
    try {
      sessionProvider = SessionProvider.createSystemProvider();
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      org.exoplatform.social.core.identity.model.Identity destIdentity = identityManager.getIdentity(String.valueOf(destId));
      // the notification names the document: none for one in the trash or missing
      Node currentNode = getUserNodeByIdentifier(systemSession, documentId, aclIdentity);
      if (currentNode == null) {
        throw notFound(documentId);
      }
      Utils.broadcast(listenerService, "share_document_event", destIdentity, currentNode);
    } catch (Exception e) {
      throw new IllegalStateException("Error updating sharing of document'" + documentId + " to identity " + destId, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  public boolean canAccess(String documentID, Identity aclIdentity) {
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node node = getUserNodeByIdentifier(session, documentID, aclIdentity);
      return node != null;
    } catch (AccessDeniedException | ItemNotFoundException e) {
      return false;
    } catch (Exception e) {
      throw new IllegalStateException("Error checking access rights for on document'" + documentID + " fro user " +
          aclIdentity.getUserId(), e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public String getAudioTranscription(String documentId, Identity aclIdentity) throws IllegalAccessException {
    SessionProvider sessionProvider = null;
    ConversationState previousState = ConversationState.getCurrent();
    try {
      makeCurrent(aclIdentity);
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getUserNodeByIdentifier(session, documentId, aclIdentity);
      if (node == null) {
        throw notFound(documentId);
      }
      if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION)
          && node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION)) {
        InputStream stream = node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION).getStream();
        return IOUtil.getStreamContentAsString(stream);
      } else {
        return null;
      }
    } catch (AccessDeniedException e) {
      throw new IllegalAccessException(e.getMessage());
    } catch (IllegalStateException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error renaming document'" + documentId, e);
    } finally {
      ConversationState.setCurrent(previousState);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public String getAudioTranscription(String documentId) {
    Session session = null;
    try {
      SessionProvider sessionProvider = SessionProvider.createSystemProvider();
      session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getNodeOutsideTrash(session, documentId);
      if (node == null) {
        throw notFound(documentId);
      }
      if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION)
          && node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION)) {
        InputStream stream = node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION).getStream();
        return IOUtil.getStreamContentAsString(stream);
      } else {
        return null;
      }
    } catch (Exception e) {
      throw new IllegalStateException("Error renaming document'" + documentId, e);
    } finally {
      if (session != null) {
        session.logout();
      }
    }
  }

  @Override
  public void updateAudioTranscription(String documentId,
                                       String transcription,
                                       Identity aclIdentity) throws IllegalAccessException {
    String path = null;
    SessionProvider sessionProvider = null;
    ConversationState previousState = ConversationState.getCurrent();
    try { // NOSONAR
      makeCurrent(aclIdentity);
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getUserNodeByIdentifier(session, documentId, aclIdentity);
      path = node == null ? null : node.getPath();
      if (node == null || !JCRDocumentsUtil.hasEditPermission(session, node)) {
        throw new IllegalAccessException("User doesn't have edit permission on file '%s'".formatted(path == null ? documentId :
                                                                                                                 path));
      }
      if (!node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION)) {
        node.addMixin(NodeTypeConstants.EXO_TRANSCRIPTION);
      }
      node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION, new ByteArrayInputStream(transcription.getBytes()));
      session.save();
    } catch (IllegalAccessException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error transcribing media file '%s'".formatted(path == null ? documentId : path), e);
    } finally {
      ConversationState.setCurrent(previousState);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public void updateAudioTranscription(String documentId, String transcription) {
    String path = null;
    SessionProvider sessionProvider = null;
    try { // NOSONAR
      sessionProvider = SessionProvider.createSystemProvider();
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      // no user: a file in the trash is answered as a missing one
      Node node = getNodeOutsideTrash(session, documentId);
      if (node == null) {
        throw new ObjectNotFoundException("File with id '%s' wasn't found".formatted(documentId));
      }
      path = node.getPath();
      if (!node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION)) {
        node.addMixin(NodeTypeConstants.EXO_TRANSCRIPTION);
      }
      node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION, new ByteArrayInputStream(transcription.getBytes()));
      session.save();
    } catch (Exception e) {
      throw new IllegalStateException("Error transcribing media file '%s'".formatted(path == null ? documentId : path), e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public TranscriptionState getTranscriptionState(String documentId,
                                                  Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    SessionProvider sessionProvider = null;
    ConversationState previousState = ConversationState.getCurrent();
    try {
      makeCurrent(aclIdentity);
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      return toTranscriptionState(getTranscribedNode(session, documentId, aclIdentity));
    } catch (AccessDeniedException e) {
      throw new IllegalAccessException(e.getMessage());
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error reading the transcription state of media file '%s'".formatted(documentId), e);
    } finally {
      ConversationState.setCurrent(previousState);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public TranscriptionState getTranscriptionState(String documentId) throws ObjectNotFoundException {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      return toTranscriptionState(getTranscribedNodeAsSystem(session, documentId));
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error reading the transcription state of media file '%s'".formatted(documentId), e);
    } finally {
      sessionProvider.close();
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void updateTranscriptionState(String documentId, TranscriptionState state) throws ObjectNotFoundException {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getTranscribedNodeAsSystem(session, documentId);
      writeTranscriptionState(node, state);
      session.save();
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error writing the transcription state of media file '%s'".formatted(documentId), e);
    } finally {
      sessionProvider.close();
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean markTranscriptionQueued(String documentId) throws ObjectNotFoundException {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getTranscribedNodeAsSystem(session, documentId);
      if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)) {
        return false;
      }
      writeTranscriptionState(node, TranscriptionState.builder().status(TranscriptionStatus.QUEUED).build());
      session.save();
      return true;
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error queueing the transcription of media file '%s'".formatted(documentId), e);
    } finally {
      sessionProvider.close();
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean clearTranscriptionState(String documentId) throws ObjectNotFoundException {
    ReentrantLock lock = speakerLock(documentId);
    // the names of the speakers go with the state: never while a speaker is being named
    lock.lock();
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getTranscribedNodeAsSystem(session, documentId);
      if (!node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)
          || toTranscriptionState(node).status() == TranscriptionStatus.DONE) {
        return false;
      }
      node.removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_STATE);
      forgetTranscriptAnnotations(node);
      session.save();
      return true;
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error removing the transcription state of media file '%s'".formatted(documentId), e);
    } finally {
      sessionProvider.close();
      lock.unlock();
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void completeTranscription(String documentId,
                                    String transcription,
                                    String segments,
                                    TranscriptionState state) throws ObjectNotFoundException {
    ReentrantLock lock = speakerLock(documentId);
    // the names of the speakers go with the old transcript: never while a speaker is being named
    lock.lock();
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getTranscribedNodeAsSystem(session, documentId);
      if (!node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION)) {
        node.addMixin(NodeTypeConstants.EXO_TRANSCRIPTION);
      }
      node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION,
                       new ByteArrayInputStream(Objects.toString(transcription, "").getBytes(StandardCharsets.UTF_8)));
      writeTranscriptionState(node, state.toBuilder().hasSegments(StringUtils.isNotBlank(segments)).build());
      // A new transcript numbers its speakers anew: the people named for the previous one no longer apply
      forgetTranscriptAnnotations(node);
      if (StringUtils.isBlank(segments)) {
        if (node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)) {
          node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS).remove();
        }
      } else {
        node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS,
                         new ByteArrayInputStream(segments.getBytes(StandardCharsets.UTF_8)));
      }
      if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS)) {
        node.removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS);
      }
      session.save();
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error writing the transcript of media file '%s'".formatted(documentId), e);
    } finally {
      sessionProvider.close();
      lock.unlock();
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getTranscriptionSegments(String documentId,
                                         Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    return readTranscriptionProperty(documentId,
                                     aclIdentity,
                                     NodeTypeConstants.EXO_TRANSCRIPTION_STATE,
                                     NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getTranscriptionSegments(String documentId) throws ObjectNotFoundException {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      return readBinaryProperty(getTranscribedNodeAsSystem(session, documentId),
                                NodeTypeConstants.EXO_TRANSCRIPTION_STATE,
                                NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS);
    } catch (RepositoryException | IOException e) {
      throw new IllegalStateException("Error reading the transcript segments of media file '%s'".formatted(documentId), e);
    } finally {
      sessionProvider.close();
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean saveTranscriptionChapters(String documentId,
                                           String chapters,
                                           long transcriptUpdated) throws ObjectNotFoundException {
    if (StringUtils.isBlank(chapters)) {
      throw new IllegalArgumentException("chapters are mandatory");
    }
    ReentrantLock lock = speakerLock(documentId);
    // the chapters mixin is written with the file's whole mixin list: never while a speaker is being named
    lock.lock();
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getTranscribedNodeAsSystem(session, documentId);
      TranscriptionState state = toTranscriptionState(node);
      if (state.status() != TranscriptionStatus.DONE || !Objects.equals(state.updated(), transcriptUpdated)) {
        return false;
      }
      if (!node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS)) {
        node.addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS);
      }
      node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS,
                       new ByteArrayInputStream(chapters.getBytes(StandardCharsets.UTF_8)));
      session.save();
      return true;
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error writing the transcript chapters of media file '%s'".formatted(documentId), e);
    } finally {
      sessionProvider.close();
      lock.unlock();
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getTranscriptionChapters(String documentId,
                                         Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    return readTranscriptionProperty(documentId,
                                     aclIdentity,
                                     NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS,
                                     NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS);
  }

  /**
   * Reads a Binary property of a transcribed file with the rights of a user.
   *
   * @param documentId the file's UUID
   * @param aclIdentity the user reading it
   * @param mixin the mixin that holds the property
   * @param property the property's name
   * @return its text, or null when the file has no such property
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  private String readTranscriptionProperty(String documentId,
                                           Identity aclIdentity,
                                           String mixin,
                                           String property) throws IllegalAccessException, ObjectNotFoundException {
    SessionProvider sessionProvider = null;
    ConversationState previousState = ConversationState.getCurrent();
    try {
      makeCurrent(aclIdentity);
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      return readBinaryProperty(getTranscribedNode(session, documentId, aclIdentity), mixin, property);
    } catch (AccessDeniedException e) {
      throw new IllegalAccessException(e.getMessage());
    } catch (RepositoryException | IOException e) {
      throw new IllegalStateException("Error reading the property %s of media file '%s'".formatted(property, documentId), e);
    } finally {
      ConversationState.setCurrent(previousState);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Makes a user the thread's current conversation state. A JCR session logs in
   * as the thread's current state, whatever its session provider was built with
   * ({@code SessionProvider#getSession} calls {@code repository.login}), so a read
   * or a write made with a user's rights runs with that user current. The caller
   * reads the thread's state before its {@code try}, calls this first inside it,
   * and restores the state in its {@code finally}, so that a failure here still
   * releases whatever the method took before (a speaker lock).
   *
   * @param aclIdentity the user
   */
  private static void makeCurrent(Identity aclIdentity) {
    ConversationState userState = new ConversationState(aclIdentity);
    if (aclIdentity.getSubject() != null) {
      userState.setAttribute(ConversationState.SUBJECT, aclIdentity.getSubject());
    }
    ConversationState.setCurrent(userState);
  }

  /**
   * Reads a Binary property of a node as UTF-8 text.
   *
   * @param node the node
   * @param mixin the mixin that holds the property
   * @param property the property's name
   * @return its text, or null when the node does not have it
   * @throws RepositoryException when the node cannot be read
   * @throws IOException when the value cannot be read
   */
  private String readBinaryProperty(Node node, String mixin, String property) throws RepositoryException, IOException {
    if (!node.isNodeType(mixin) || !node.hasProperty(property)) {
      return null;
    }
    try (InputStream stream = node.getProperty(property).getStream()) {
      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public Map<String, String> getTranscriptionSpeakers(String documentId,
                                                      Identity aclIdentity) throws IllegalAccessException,
                                                                            ObjectNotFoundException {
    SessionProvider sessionProvider = null;
    ConversationState previousState = ConversationState.getCurrent();
    try {
      makeCurrent(aclIdentity);
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      return readTranscriptionSpeakers(getTranscribedNode(session, documentId, aclIdentity));
    } catch (AccessDeniedException e) {
      throw new IllegalAccessException(e.getMessage());
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error reading the transcript speakers of media file '%s'".formatted(documentId), e);
    } finally {
      ConversationState.setCurrent(previousState);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void setTranscriptionSpeaker(String documentId,
                                      String speaker,
                                      String identityId,
                                      Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    ReentrantLock lock = speakerLock(documentId);
    if (!acquireOnRequest(lock)) {
      throw new TranscriptionBusyException("Timed out waiting to name a speaker of media file '%s'".formatted(documentId));
    }
    SessionProvider sessionProvider = null;
    ConversationState previousState = ConversationState.getCurrent();
    try {
      makeCurrent(aclIdentity);
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getTranscribedNode(session, documentId, aclIdentity);
      if (!JCRDocumentsUtil.hasEditPermission(session, node)) {
        throw new IllegalAccessException("User may not edit file '%s'".formatted(documentId));
      }
      Map<String, String> speakers = new TreeMap<>(readTranscriptionSpeakers(node));
      if (identityId == null) {
        speakers.remove(speaker);
      } else {
        speakers.put(speaker, identityId);
      }
      if (speakers.isEmpty()) {
        removeTranscriptionSpeakers(node);
      } else {
        if (!node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS)) {
          node.addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);
        }
        node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER,
                         speakers.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue()).toArray(String[]::new));
      }
      // a name a person gives, changes or clears is no longer the one the platform applied
      List<TranscriptionSpeakerSuggestion> suggestions = new ArrayList<>(readTranscriptionSpeakerSuggestions(node));
      if (suggestions.removeIf(suggestion -> suggestion.speaker().equals(speaker) && suggestion.autoApplied())) {
        writeTranscriptionSpeakerSuggestions(node, suggestions);
      }
      session.save();
    } catch (AccessDeniedException e) {
      throw new IllegalAccessException(e.getMessage());
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error naming a speaker of media file '%s'".formatted(documentId), e);
    } finally {
      ConversationState.setCurrent(previousState);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
      lock.unlock();
    }
  }

  /**
   * Takes a speaker lock for a request, which waits at most
   * {@link #speakerLockWaitMillis}: a request is never held by a save that
   * hangs.
   *
   * @param lock the lock
   * @return true once held, false when the wait timed out or was interrupted
   */
  private static boolean acquireOnRequest(ReentrantLock lock) {
    try {
      return lock.tryLock(speakerLockWaitMillis, TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  /**
   * The lock that serializes the naming of a file's speakers on this server.
   *
   * @param documentId the file's UUID
   * @return the file's lock, shared with the files of the same stripe
   */
  static ReentrantLock speakerLock(String documentId) {
    return SPEAKER_LOCKS[Math.floorMod(Objects.hashCode(documentId), SPEAKER_LOCKS.length)];
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public DocumentAudience getDocumentAudience(String documentId) throws ObjectNotFoundException {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      // no user: a file in the trash is answered as a missing one
      Node node = getNodeOutsideTrash(session, documentId);
      if (node == null) {
        throw new ObjectNotFoundException("File '%s' doesn't exist".formatted(documentId));
      }
      String owner = node.hasProperty(NodeTypeConstants.EXO_OWNER) ? node.getProperty(NodeTypeConstants.EXO_OWNER).getString() : null;
      Set<String> users = new LinkedHashSet<>();
      for (AccessControlEntry entry : ((ExtendedNode) node).getACL().getPermissionEntries()) {
        String identity = entry.getIdentity();
        if (entry.getMembershipEntry() == null
            && StringUtils.isNotBlank(identity)
            && !IdentityConstants.ANY.equals(identity)
            && !IdentityConstants.SYSTEM.equals(identity)) {
          users.add(identity);
        }
      }
      return new DocumentAudience(owner, new ArrayList<>(users), spaceGroupIdOfDrivePath(node.getPath()));
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error reading whom file '%s' is for".formatted(documentId), e);
    } finally {
      sessionProvider.close();
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean saveTranscriptionSpeakerSuggestions(String documentId,
                                                     List<TranscriptionSpeakerSuggestion> suggestions,
                                                     long transcriptUpdated) throws ObjectNotFoundException {
    ReentrantLock lock = speakerLock(documentId);
    // the same lock as a new transcript's, which forgets the proposals: never a stale one written after it
    lock.lock();
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getTranscribedNodeAsSystem(session, documentId);
      if (!isTranscriptAt(node, transcriptUpdated)) {
        return false;
      }
      writeTranscriptionSpeakerSuggestions(node, suggestions);
      session.save();
      return true;
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error writing the speaker proposals of media file '%s'".formatted(documentId), e);
    } finally {
      sessionProvider.close();
      lock.unlock();
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public List<TranscriptionSpeakerSuggestion> getTranscriptionSpeakerSuggestions(String documentId,
                                                                                 Identity aclIdentity) throws IllegalAccessException,
                                                                                                       ObjectNotFoundException {
    SessionProvider sessionProvider = null;
    ConversationState previousState = ConversationState.getCurrent();
    try {
      makeCurrent(aclIdentity);
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      return readTranscriptionSpeakerSuggestions(getTranscribedNode(session, documentId, aclIdentity));
    } catch (AccessDeniedException e) {
      throw new IllegalAccessException(e.getMessage());
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error reading the speaker proposals of media file '%s'".formatted(documentId), e);
    } finally {
      ConversationState.setCurrent(previousState);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void removeTranscriptionSpeakerSuggestion(String documentId,
                                                   String speaker,
                                                   Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    ReentrantLock lock = speakerLock(documentId);
    if (!acquireOnRequest(lock)) {
      throw new TranscriptionBusyException("Timed out waiting to dismiss a speaker proposal of media file '%s'".formatted(documentId));
    }
    SessionProvider sessionProvider = null;
    ConversationState previousState = ConversationState.getCurrent();
    try {
      makeCurrent(aclIdentity);
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getTranscribedNode(session, documentId, aclIdentity);
      if (!JCRDocumentsUtil.hasEditPermission(session, node)) {
        throw new IllegalAccessException("User may not edit file '%s'".formatted(documentId));
      }
      List<TranscriptionSpeakerSuggestion> suggestions = new ArrayList<>(readTranscriptionSpeakerSuggestions(node));
      if (suggestions.removeIf(suggestion -> suggestion.speaker().equals(speaker))) {
        writeTranscriptionSpeakerSuggestions(node, suggestions);
        session.save();
      }
    } catch (AccessDeniedException e) {
      throw new IllegalAccessException(e.getMessage());
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error dismissing a speaker proposal of media file '%s'".formatted(documentId), e);
    } finally {
      ConversationState.setCurrent(previousState);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
      lock.unlock();
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean applyTranscriptionSpeakerSuggestion(String documentId,
                                                     TranscriptionSpeakerSuggestion suggestion,
                                                     long transcriptUpdated,
                                                     Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    ReentrantLock lock = speakerLock(documentId);
    if (!acquireOnRequest(lock)) {
      throw new TranscriptionBusyException("Timed out waiting to name a speaker of media file '%s'".formatted(documentId));
    }
    SessionProvider sessionProvider = null;
    ConversationState previousState = ConversationState.getCurrent();
    try {
      makeCurrent(aclIdentity);
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getTranscribedNode(session, documentId, aclIdentity);
      if (!JCRDocumentsUtil.hasEditPermission(session, node)) {
        throw new IllegalAccessException("User may not edit file '%s'".formatted(documentId));
      }
      String identityId = String.valueOf(suggestion.identityId());
      List<TranscriptionSpeakerSuggestion> suggestions = new ArrayList<>(readTranscriptionSpeakerSuggestions(node));
      int stored = -1;
      for (int i = 0; i < suggestions.size() && stored < 0; i++) {
        if (suggestions.get(i).speaker().equals(suggestion.speaker()) && suggestions.get(i).identityId() == suggestion.identityId()) {
          stored = i;
        }
      }
      Map<String, String> speakers = new TreeMap<>(readTranscriptionSpeakers(node));
      if (suggestion.premiseSpeaker() != null
          || !isTranscriptAt(node, transcriptUpdated)
          || stored < 0
          || speakers.containsKey(suggestion.speaker())
          || speakers.containsValue(identityId)) {
        return false;
      }
      speakers.put(suggestion.speaker(), identityId);
      if (!node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS)) {
        node.addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);
      }
      node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER,
                       speakers.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue()).toArray(String[]::new));
      suggestions.set(stored, suggestions.get(stored).withAutoApplied(true));
      writeTranscriptionSpeakerSuggestions(node, suggestions);
      session.save();
      return true;
    } catch (AccessDeniedException e) {
      throw new IllegalAccessException(e.getMessage());
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error naming a speaker of media file '%s'".formatted(documentId), e);
    } finally {
      ConversationState.setCurrent(previousState);
      if (sessionProvider != null) {
        sessionProvider.close();
      }
      lock.unlock();
    }
  }

  @Override
  public void updateDocumentDescription(long ownerId,
                                        String documentId,
                                        String description,
                                        Identity aclIdentity) throws RepositoryException {
    String username = aclIdentity.getUserId();
    SessionProvider sessionProvider = null;
    try {
      Node node = null;
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      node = getUserNodeByIdentifier(session, documentId, aclIdentity);
      if (node == null || !JCRDocumentsUtil.hasEditPermission(session, node)) {
        throw new AccessDeniedException();
      }
      if (node.canAddMixin(NodeTypeConstants.EXO_MODIFY)) {
        node.addMixin(NodeTypeConstants.EXO_MODIFY);
      }
      Calendar now = Calendar.getInstance();
      node.setProperty(NodeTypeConstants.EXO_DATE_MODIFIED, now);
      node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE, now);
      node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIER, username);
      if (node.canAddMixin(NodeTypeConstants.DC_ELEMENT_SET) && !node.hasProperty(NodeTypeConstants.DC_DESCRIPTION)) {
        node.addMixin(NodeTypeConstants.DC_ELEMENT_SET);
      }
      try {
        node.setProperty(NodeTypeConstants.DC_DESCRIPTION, description);
      } catch (ValueFormatException e) {
        node.setProperty(NodeTypeConstants.DC_DESCRIPTION, new String[] { description });
      }
      if (node.hasNode(NodeTypeConstants.JCR_CONTENT)) {
        Node content = node.getNode(NodeTypeConstants.JCR_CONTENT);
        try {
          content.setProperty(NodeTypeConstants.DC_DESCRIPTION, description);
        } catch (ValueFormatException e) {
          content.setProperty(NodeTypeConstants.DC_DESCRIPTION, new String[] { description });
        }
      }
      node.getSession().save();
      // Create tags if the description contains
      TagService tagService = CommonsUtils.getService(TagService.class);
      Set<TagName> tagNames = tagService.detectTagNames(description);
      if (!tagNames.isEmpty()) {
        org.exoplatform.social.core.identity.model.Identity audienceIdentity = getOwnerIdentityFromNodePath(node.getPath(),
                                                                                                            identityManager,
                                                                                                            spaceService);
        long spaceId = 0;
        if (audienceIdentity.getProviderId().equals(SPACE_PROVIDER_ID)) {
          Space space = spaceService.getSpaceByPrettyName(audienceIdentity.getRemoteId());
          spaceId = Long.parseLong(space.getId());
        }
        tagService.saveTags(new TagObject("file", ((ExtendedNode) node).getIdentifier(), null, spaceId),
                            tagNames,
                            Long.parseLong(audienceIdentity.getId()),
                            Long.parseLong(identityManager.getOrCreateUserIdentity(username).getId()));
        listenerService.broadcast(ADD_TAG_DOCUMENT,
                                  new TagObject("Document", ((ExtendedNode) node).getIdentifier(), null, spaceId),
                                  tagNames);
      }

    } catch (AccessDeniedException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error renaming document'" + documentId, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public void createShortcut(String documentId,
                             String destPath,
                             String aclIdentity,
                             String conflictAction) throws IllegalAccessException, ObjectAlreadyExistsException {
    Node rootNode;
    SessionProvider sessionProvider = null;
    Identity identity = identityRegistry.getIdentity(aclIdentity);
    try {
      sessionProvider = getUserSessionProvider(repositoryService, identity);
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session session = sessionProvider.getSession(COLLABORATION, repository);
      Node currentNode = getUserNodeOrThrow(session, documentId, identity);
      // add symlink to destination document
      rootNode = (Node) session.getItem(destPath);
      if (!JCRDocumentsUtil.isFolder(rootNode)) {
        // A file, whatever its mixins, and a folder shortcut hold no shortcut:
        // refused before anything is written, the source's mixin included
        throw new IllegalArgumentException(DESTINATION_IS_NOT_A_FOLDER);
      }
      if (currentNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        String sourceNodeId = currentNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
        currentNode = getUserNodeOrThrow(session, sourceNodeId, identity);
      }
      if (currentNode != null) {
        checkCanLeaveSpace(currentNode, rootNode, DocumentSharingRefusedException.CREATE_SHORTCUT_ACTION);
      }
      // add referencable mixin to the node if isn't referencable
      if (!currentNode.isNodeType(NodeTypeConstants.MIX_REFERENCEABLE)
          && currentNode.canAddMixin(NodeTypeConstants.MIX_REFERENCEABLE)) {
        currentNode.addMixin(NodeTypeConstants.MIX_REFERENCEABLE);
        currentNode.save();
      }
      Node linkNode;
      if (rootNode.hasNode(currentNode.getName())) {
        linkNode = handleShortcutDocConflict(rootNode, currentNode, conflictAction);
      } else {
        linkNode = rootNode.addNode(currentNode.getName(), NodeTypeConstants.EXO_SYMLINK);
      }
      linkNode.setProperty(NodeTypeConstants.EXO_WORKSPACE, COLLABORATION);
      linkNode.setProperty(NodeTypeConstants.EXO_PRIMARY_TYPE, currentNode.getPrimaryNodeType().getName());
      linkNode.setProperty(NodeTypeConstants.EXO_SYMLINK_UUID, ((ExtendedNode) currentNode).getIdentifier());
      if (linkNode.canAddMixin(NodeTypeConstants.EXO_SORTABLE)) {
        linkNode.addMixin("exo:sortable");
      }
      if (currentNode.hasProperty(NodeTypeConstants.EXO_TITLE) && StringUtils.isBlank(conflictAction)) {
        linkNode.setProperty(NodeTypeConstants.EXO_TITLE, currentNode.getProperty(NodeTypeConstants.EXO_TITLE).getString());
      }
      linkNode.setProperty(NodeTypeConstants.EXO_NAME, currentNode.getName());
      String nodeMimeType = getMimeType(currentNode);
      linkNode.addMixin(NodeTypeConstants.MIX_FILE_TYPE);
      linkNode.setProperty(NodeTypeConstants.EXO_FILE_TYPE, nodeMimeType);
      rootNode.save();

      Map<String, String[]> perMap = new HashMap<>();
      List<String> permsList;
      List<String> idList = new ArrayList<>();
      for (AccessControlEntry accessEntry : ((ExtendedNode) currentNode).getACL().getPermissionEntries()) {
        if (!idList.contains(accessEntry.getIdentity())) {
          idList.add(accessEntry.getIdentity());
          permsList = ((ExtendedNode) currentNode).getACL().getPermissions(accessEntry.getIdentity());
          perMap.put(accessEntry.getIdentity(), permsList.toArray(new String[0]));
        }
      }
      writeShortcutAccessList(((ExtendedNode) linkNode).getIdentifier(), perMap);
    } catch (ObjectAlreadyExistsException e) {
      throw new ObjectAlreadyExistsException(e);
    } catch (DocumentSharingRefusedException e) {
      throw e;
    } catch (IllegalArgumentException e) {
      if (DESTINATION_IS_NOT_A_FOLDER.equals(e.getMessage())) {
        throw e;
      }
      throw new IllegalStateException("Error while creating a shortcut for document's id " + documentId + " to destination path" +
          destPath, e);
    } catch (Exception e) {
      throw new IllegalStateException("Error while creating a shortcut for document's id " + documentId + " to destination path" +
          destPath, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Writes a new shortcut's access list, a copy of its target's, through a
   * system session. Setting it needs add_node, set_property and remove on the
   * link (CHANGE_PERMISSION), which a folder giving add and edit without
   * delete does not give the user who adds the link there outside their own
   * personal folder (D-33); the list grants nothing its target does not. When
   * that write fails, the link is removed through a system session, so that no
   * link is left with its folder's list; when the removal fails too, the link
   * stays, logged at ERROR with its id.
   *
   * @param linkId the id of the link, committed
   * @param permissions the list to write
   * @throws RepositoryException when the list cannot be written
   */
  private void writeShortcutAccessList(String linkId, Map<String, String[]> permissions) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedNode link = (ExtendedNode) getSystemNode(systemProvider, linkId);
      if (link.canAddMixin(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
        link.addMixin(NodeTypeConstants.EXO_PRIVILEGEABLE);
      }
      link.setPermissions(permissions);
      link.getSession().save();
    } catch (RepositoryException | RuntimeException e) {
      removeShortcut(linkId);
      throw e;
    } finally {
      systemProvider.close();
    }
  }

  /**
   * Removes a link whose access list could not be written, through a fresh
   * system session: the session whose save failed still holds its changes.
   */
  private void removeShortcut(String linkId) {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      Node link = getSystemNode(systemProvider, linkId);
      Session systemSession = link.getSession();
      link.remove();
      systemSession.save();
    } catch (Exception e) {
      LOG.error("The shortcut {} has no access list of its own and could not be removed", linkId, e);
    } finally {
      systemProvider.close();
    }
  }

  private Node handleShortcutDocConflict(Node rootNode,
                                         Node currentNode,
                                         String conflictAction) throws ObjectAlreadyExistsException,
                                                                RepositoryException {
    Node linkNode = null;
    boolean created = false;
    int count = 0;
    String originName = currentNode.getName();
    String name = originName;
    boolean doIndexName = rootNode.hasNode(originName);
    if (Objects.equals(conflictAction, KEEP_BOTH)) {
      do {
        try {
          linkNode = rootNode.addNode(name, NodeTypeConstants.EXO_SYMLINK);
          created = true;
        } catch (ItemExistsException e) {
          name = increaseNameIndex(originName, ++count);
          doIndexName = false;
        }
      } while (!created);

      if (doIndexName) {
        String path = linkNode.getPath();
        String index = path.substring(StringUtils.lastIndexOf(path, name) + name.length());
        if (StringUtils.isNotBlank(index)) {
          count = Integer.parseInt(index.substring(1, index.lastIndexOf("]"))) - 1;
        }
      }
      if (linkNode.hasProperty(NodeTypeConstants.EXO_TITLE)) {
        String exoTitle =
                        getNewIndexedName(currentNode.getProperty(NodeTypeConstants.EXO_TITLE).getString(), "(" + (count) + ")");
        linkNode.setProperty(NodeTypeConstants.EXO_TITLE, exoTitle);
      }
    } else {
      throw new ObjectAlreadyExistsException("Document with same name already exists");
    }
    return linkNode;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public List<FileVersion> getFileVersions(String fileNodeId, String aclIdentity) {
    List<FileVersion> fileVersions = new ArrayList<>();
    Identity identity = identityRegistry.getIdentity(String.valueOf(aclIdentity));
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node node = session.getNodeByUUID(fileNodeId);
      if (isHiddenInTrash(node, identity)) {
        throw new ItemNotFoundException("Node with id " + fileNodeId + " not found");
      }
      Version rootVersion = node.getVersionHistory().getRootVersion();
      VersionIterator versionIterator = node.getVersionHistory().getAllVersions();
      while (versionIterator.hasNext()) {
        Version version = versionIterator.nextVersion();
        if (version.getUUID().equals(rootVersion.getUUID())) {
          continue;
        }
        fileVersions.add(JCRDocumentsUtil.toFileVersion(version, node, identityManager));
      }
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error while getting file versions", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
    fileVersions.sort(Collections.reverseOrder());
    return fileVersions;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public AbstractNode getDocumentById(String documentId, String username) throws ObjectNotFoundException, IllegalAccessException {
    Identity identity = identityRegistry.getIdentity(String.valueOf(username));
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      AbstractNode abstractNode = getDocumentById(session, documentId, identity);
      if (abstractNode == null) {
        throw new ObjectNotFoundException(String.format(NODE_NOT_FOUND_MESSAGE, documentId));
      }  else {
        return abstractNode;
      }
    } catch (ItemNotFoundException e) {
      throw new ObjectNotFoundException(String.format(NODE_NOT_FOUND_MESSAGE, documentId));
    } catch (RepositoryException e) {
      throw new IllegalAccessException(String.format("Node with id %s not accessible to user %s", documentId, username));
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Reads a document with a system session, for a call that carries no user: a
   * document in the trash, or a shortcut to one, is answered as a missing one,
   * whoever asked.
   *
   * @return the document, null when no node has the id, when it can't be read,
   *         or when it is in the trash
   */
  public AbstractNode getDocumentById(String documentId) {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      return readDocument(session, documentId, null);
    } catch (RepositoryException e) {
      return null;
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getDocumentPathInDrive(String documentId, long ownerId, Identity aclIdentity) throws ObjectNotFoundException {
    org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(ownerId);
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException(String.format("Owner identity with id %s not found", ownerId));
    }
    SessionProvider sessionProvider = null;
    try {
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getUserNodeByIdentifier(session, documentId, aclIdentity);
      if (node == null) {
        throw new ObjectNotFoundException(String.format(NODE_NOT_FOUND_MESSAGE, documentId));
      }
      Node driveRootNode = getDriveRootNode(ownerIdentity, aclIdentity.getUserId(), sessionProvider);
      if (driveRootNode == null) {
        throw new ObjectNotFoundException(String.format("Drive of owner %s not found", ownerId));
      }
      // A user drive's folder URL is resolved by getNodeByPath without following
      // a shortcut inside the path, so only a shortcut to the document or its
      // parent folder gives a URL the Documents app opens
      return getDocumentPathInDrive(session, node, driveRootNode.getPath(), ownerIdentity.isSpace());
    } catch (RepositoryException e) {
      throw new IllegalStateException(String.format("Error retrieving the path of node %s in the drive of owner %s",
                                                    documentId,
                                                    ownerId),
                                      e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Resolves the path of a node as reached from a drive: the node's own path
   * when it lies in the drive, else the path through the drive's shortcut
   * targeting its nearest ancestor (the node itself included). When
   * {@code anyAncestor} is false, only a shortcut targeting the node or its
   * parent folder is considered.
   */
  static String getDocumentPathInDrive(Session session,
                                       Node node,
                                       String drivePath,
                                       boolean anyAncestor) throws RepositoryException {
    String nodePath = node.getPath();
    if (nodePath.equals(drivePath) || nodePath.startsWith(drivePath + SLASH)) {
      return nodePath;
    }
    Map<String, String> ancestorPaths = getAncestorPathsById(node, anyAncestor ? Integer.MAX_VALUE : 2);
    if (ancestorPaths.isEmpty()) {
      return null;
    }
    Map<String, String> symlinkPathByTargetId = getSymlinkPathByTargetId(session, drivePath, ancestorPaths.keySet());
    for (Map.Entry<String, String> ancestorPath : ancestorPaths.entrySet()) {
      String symlinkPath = symlinkPathByTargetId.get(ancestorPath.getKey());
      if (symlinkPath != null) {
        return symlinkPath + nodePath.substring(ancestorPath.getValue().length());
      }
    }
    return null;
  }

  /**
   * Nearest ancestor first, so that the deepest shortcut target wins
   */
  private static Map<String, String> getAncestorPathsById(Node node, int maxAncestors) throws RepositoryException {
    Map<String, String> ancestorPaths = new LinkedHashMap<>();
    Node ancestor = node;
    while (ancestor != null && ancestorPaths.size() < maxAncestors) {
      String identifier = ((ExtendedNode) ancestor).getIdentifier();
      if (StringUtils.isNotBlank(identifier) && !identifier.contains("'")) {
        ancestorPaths.put(identifier, ancestor.getPath());
      }
      ancestor = getReadableParent(ancestor);
    }
    return ancestorPaths;
  }

  /**
   * The shortest path of the drive's shortcuts, by target identifier
   */
  private static Map<String, String> getSymlinkPathByTargetId(Session session,
                                                              String drivePath,
                                                              Collection<String> targetIds) throws RepositoryException {
    String targetsCondition = targetIds.stream()
                                       .map(id -> String.format("%s = '%s'", NodeTypeConstants.EXO_SYMLINK_UUID, id))
                                       .collect(Collectors.joining(" OR "));
    String statement = String.format(SYMLINKS_TARGETING_QUERY, JCRSQLUtil.escapePath(drivePath), targetsCondition);
    QueryResult queryResult = session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL).execute();
    NodeIterator symlinks = queryResult.getNodes();
    Map<String, String> symlinkPathByTargetId = new HashMap<>();
    while (symlinks.hasNext()) {
      Node symlink = symlinks.nextNode();
      symlinkPathByTargetId.merge(symlink.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString(),
                                  symlink.getPath(),
                                  (path1, path2) -> path1.length() <= path2.length() ? path1 : path2);
    }
    return symlinkPathByTargetId;
  }

  private static Node getReadableParent(Node node) throws RepositoryException {
    if (node.getDepth() == 0) {
      return null;
    }
    try {
      return node.getParent();
    } catch (AccessDeniedException | ItemNotFoundException e) {
      return null;
    }
  }

  private Node getDriveRootNode(org.exoplatform.social.core.identity.model.Identity ownerIdentity,
                                String username,
                                SessionProvider sessionProvider) {
    try {
      return getIdentityRootNode(spaceService, nodeHierarchyCreator, username, ownerIdentity, sessionProvider);
    } catch (Exception e) {
      LOG.debug("Drive of owner {} is not accessible to user {}", ownerIdentity.getId(), username, e);
      return null;
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getDocumentSpaceGroupId(String documentId) {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node node = getNodeByIdentifier(session, documentId);
      if (node == null || node.isNodeType(NodeTypeConstants.EXO_SYMLINK) || node.isNodeType(NodeTypeConstants.TAXONOMY_LINK)) {
        return null;
      }
      return spaceGroupIdOfDrivePath(node.getPath());
    } catch (RepositoryException | RuntimeException e) {
      LOG.debug("The space of document '{}' couldn't be read", documentId, e);
      return null;
    } finally {
      sessionProvider.close();
    }
  }

  /**
   * @param path a node path
   * @return the group id ({@code /spaces/<name>}) of the space whose
   *         {@code Documents} drive the path is, or lies in, null for any
   *         other path
   */
  static String spaceGroupIdOfDrivePath(String path) {
    Matcher matcher = path == null ? null : SPACE_DRIVE_PATH.matcher(path);
    return matcher != null && matcher.matches() ? "/spaces/" + matcher.group(1) : null;
  }

  /**
   * {@inheritDoc}
   * <p>
   * The content is read from the repository as the caller reads it, so its
   * stream keeps the session of the read open: the returned stream closes the
   * session's provider when it is closed, when it has been read to its end, or
   * when a read of it fails. The caller closes it when it stops reading before
   * the end. When no content is returned, the provider is closed here.
   */
  @Override
  public FileContent getDocumentContent(String documentId, String aclIdentity) throws ObjectNotFoundException {
    Identity identity = identityRegistry.getIdentity(String.valueOf(aclIdentity));
    SessionProvider sessionProvider = null;
    boolean handedToTheStream = false;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node node = getUserNodeByIdentifier(session, documentId, identity);
      if (node == null) {
        return null;
      }
      if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        node = getUserNodeByIdentifier(session, node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString(), identity);
        if (node == null) {
          return null;
        }
      }
      Node content = node.getNode(NodeTypeConstants.JCR_CONTENT);
      long lastModified = 0;
      if (node.hasProperty(NodeTypeConstants.EXO_DATE_MODIFIED)) {
        lastModified = node.getProperty(NodeTypeConstants.EXO_DATE_MODIFIED).getDate().getTimeInMillis();
      } else if (node.hasProperty(NodeTypeConstants.EXO_DATE_CREATED)) {
        lastModified = node.getProperty(NodeTypeConstants.EXO_DATE_CREATED).getDate().getTimeInMillis();
      }

      String mimeType = "";
      if (content.hasProperty(NodeTypeConstants.JCR_MIME_TYPE)) {
        mimeType = content.getProperty(NodeTypeConstants.JCR_MIME_TYPE).getString();
      }

      Property data = content.getProperty(NodeTypeConstants.JCR_DATA);
      String title = JCRDocumentsUtil.getTitle(node);
      long size = data.getLength();
      // Nothing that can fail comes after the stream is opened: it is the last read of the session
      InputStream stream = new SessionBoundInputStream(data.getStream(), sessionProvider);
      handedToTheStream = true;
      return new DocumentFileContent(documentId, title, mimeType, stream, new Date(lastModified), size);
    } catch (ItemNotFoundException e) {
      throw new ObjectNotFoundException("Document with id : " + documentId + " isn't found");
    } catch (RepositoryException e) {
      throw new IllegalStateException("Cannot get content from document with id : " + documentId, e);
    } finally {
      if (sessionProvider != null && !handedToTheStream) {
        sessionProvider.close();
      }
    }
  }

  private static String addVersionLabel(Node node, String label, Version version) throws RepositoryException {
    String[] olLabels = node.getVersionHistory().getVersionLabels(version);
    for (String oldLabel : olLabels) {
      if (label.equals(oldLabel)) {
        continue;
      }
      node.getVersionHistory().removeVersionLabel(oldLabel);
    }
    node.getVersionHistory().addVersionLabel(version.getName(), label, false);
    return label;
  }

  @Override
  public FileVersion updateVersionSummary(String originFileId, String versionId, String summary, String aclIdentity) {
    Identity identity = identityRegistry.getIdentity(String.valueOf(aclIdentity));
    FileVersion versionFileNode = new FileVersion();
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node node = session.getNodeByUUID(originFileId);
      Version version = (Version) session.getNodeByUUID(versionId);
      versionFileNode.setId(versionId);
      Node frozen = version.getNode(NodeTypeConstants.JCR_FROZEN_NODE);
      if (isHiddenInTrash(node, identity) || isHiddenInTrash(frozen, identity)) {
        throw new ItemNotFoundException("Node with id " + originFileId + " not found");
      }
      if (frozen.hasProperty(EOO_COMMENT_ID)) {
        String commentId = frozen.getProperty(EOO_COMMENT_ID).getString();
        if (StringUtils.isNotBlank(commentId)) {
          ExoSocialActivity activity = activityManager.getActivity(commentId);
          if (activity != null) {
            activity.setTitle(summary);
            activityManager.updateActivity(activity);
          }
        }
      }
      addVersionLabel(node, summary, version);
      versionFileNode.setSummary(summary);
      session.save();
    } catch (Exception e) {
      throw new IllegalStateException("Error while adding or updating version summary", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
    return versionFileNode;
  }

  /**
   * {@inheritDoc}
   *
   * @return
   */
  @Override
  public FileVersion restoreVersion(String versionId, String aclIdentity, boolean keepAccessList) {
    Identity identity = identityRegistry.getIdentity(String.valueOf(aclIdentity));
    FileVersion versionFileNode = new FileVersion();
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Version version = (Version) session.getNodeByUUID(versionId);
      Node frozen = version.getNode(NodeTypeConstants.JCR_FROZEN_NODE);
      Node node;
      if (frozen != null) {
        String frozenUuid = Utils.getStringProperty(frozen, NodeTypeConstants.JCR_FROZEN_UUID);
        node = session.getNodeByUUID(frozenUuid);
        if (node != null) {
          if (isHiddenInTrash(node, identity)) {
            throw new ItemNotFoundException("Node with id " + frozenUuid + " not found");
          }
          // The restore brings back the version, but the document keeps its
          // current access list, in the new version too
          Map<String, String[]> ownPermissions = JCRDocumentsUtil.getOwnPermissions(node);
          Map<String, Map<String, String[]>> descendantsPermissions = JCRDocumentsUtil.getDescendantsOwnPermissions(node);
          // read before the restore, so that a put-back failure names the drive the document was in
          String drive = keepAccessList ? getStoredDriveRoot(node) : null;
          String nodeUuid = node.getUUID();
          node.restore(version, true);
          try {
            if (!node.isCheckedOut()) {
              node.checkout();
            }
            JCRDocumentsUtil.putBackOwnPermissions(manageableRepository,
                                                  COLLABORATION,
                                                  nodeUuid,
                                                  ownPermissions,
                                                  descendantsPermissions);
          } catch (RepositoryException | RuntimeException e) {
            LOG.error("Version of document {} restored, but its access list could not be kept: check its access", nodeUuid, e);
            if (keepAccessList) {
              JCRDocumentsUtil.recordFailedPutBack(getArrivalFailureRecorder(),
                                                   getDocumentSpaceGuard(),
                                                   repositoryService,
                                                   COLLABORATION,
                                                   nodeUuid,
                                                   drive,
                                                   ownPermissions);
            }
            throw e;
          }
          Version newVersion = node.checkin();
          versionFileNode = JCRDocumentsUtil.toFileVersion(newVersion, node, identityManager);
          node.checkout();
          if (node.isNodeType(NodeTypeConstants.EXO_MODIFY)) {
            node.setProperty(NodeTypeConstants.EXO_DATE_MODIFIED, Calendar.getInstance());
            node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE, Calendar.getInstance());
          }
          session.save();
        }
      }
      session.save();
    } catch (RepositoryException e) {
      throw new IllegalStateException("Error while restoring version", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
    return versionFileNode;
  }

  /**
   * @return the path of the space drive a node lies in, null outside every
   *         space drive, or for a node or a path that cannot be read
   */
  private String getStoredDriveRoot(Node node) {
    try {
      return node == null ? null : getDocumentSpaceGuard().getStoredDriveRoot(node);
    } catch (Exception e) {
      LOG.debug("The drive of {} could not be read", node, e);
      return null;
    }
  }

  /**
   * @return the recorder of the failures the retry finishes
   */
  protected ArrivalFailureRecorder getArrivalFailureRecorder() {
    return ArrivalFailureRecorder.getInstance();
  }

  private Node getSystemNode(SessionProvider sessionProvider, String nodeId) throws RepositoryException {
    ManageableRepository repository = repositoryService.getCurrentRepository();
    Session systemSession = sessionProvider.getSession(COLLABORATION, repository);
    return ((ExtendedSession) systemSession).getNodeByIdentifier(nodeId);
  }

  /**
   * The user's rights on a node, as a folder's breadcrumb carries them, each
   * entry matched as the repository matches it
   * ({@link JCRDocumentsUtil#matchesAclEntry}): canAccess, canEdit (add_node or
   * set_property), canDelete, and canAdd, the add right
   * ({@link JCRDocumentsUtil#canAdd}). On a node of the user's own personal
   * folder that the user owns, every key is true, as the repository grants it
   * there (D-33), but canAdd on a node that is not a folder, and on a
   * shortcut, which keeps what its entries give.
   */
  public Map<String, Boolean> countNodeAccessList(Node node, Identity aclIdentity) throws RepositoryException {

    Map<String, Boolean> keyValuePermission = new HashMap<>();
    if (node == null)
      return keyValuePermission;
    boolean canAccess = false;
    boolean canEdit = false;
    boolean canDelete = false;
    boolean canAdd;
    try {
      ExtendedNode extendedNode = (ExtendedNode) node;
      List<AccessControlEntry> permsList = extendedNode.getACL().getPermissionEntries();
      for (AccessControlEntry accessControlEntry : permsList) {
        if (!JCRDocumentsUtil.matchesAclEntry(accessControlEntry.getIdentity(), aclIdentity)) {
          continue;
        }
        String permission = accessControlEntry.getPermission();
        MembershipEntry membershipEntry = accessControlEntry.getMembershipEntry();
        canEdit = canEdit || permission.contains(PermissionType.ADD_NODE) || permission.contains(PermissionType.SET_PROPERTY);
        canDelete = canDelete || permission.contains(PermissionType.REMOVE);
        // An entry given to "any" grants access only with read, as the repository does; an entry naming
        // the user, or a membership of a group other than the administrators', grants it by itself
        canAccess = canAccess || permission.contains(PermissionType.READ)
            || (membershipEntry == null ? !StringUtils.equals(IdentityConstants.ANY, accessControlEntry.getIdentity())
                                        : !StringUtils.equals(membershipEntry.toString(), GROUP_ADMINISTRATORS));
      }
      // A shortcut's owner is whoever created it: its rights are its entries', copied from its target
      boolean owner = JCRDocumentsUtil.isOwnerInOwnPersonalFolder(node, aclIdentity.getUserId())
          && !node.isNodeType(NodeTypeConstants.EXO_SYMLINK);
      canAccess = canAccess || owner;
      canEdit = canEdit || owner;
      canDelete = canDelete || owner;
      canAdd = JCRDocumentsUtil.canAdd(node, aclIdentity);
    } catch (Exception e) {
      throw new IllegalStateException("Error checking access permission for node'" + node.getUUID() + " for user " +
          aclIdentity.getUserId(), e);
    }
    keyValuePermission.put("canAccess", canAccess);
    keyValuePermission.put("canEdit", canEdit);
    keyValuePermission.put("canDelete", canDelete);
    keyValuePermission.put(CAN_ADD, canAdd);
    return keyValuePermission;
  }

  @Override
  public void downloadDocuments(int actionId,
                                List<AbstractNode> documents,
                                Identity identity,
                                long authenticatedUserId) throws ObjectNotFoundException, DocumentSharingRefusedException {
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
                                                   manageableRepository);
      // a missing document and one in the trash, which only the platform administrators
      // read, are left out alike
      List<AbstractNode> readable = new ArrayList<>();
      List<Node> readableNodes = new ArrayList<>();
      for (AbstractNode document : documents) {
        Node node = getUserNodeByIdentifier(session, document.getId(), identity);
        if (node != null) {
          readable.add(document);
          readableNodes.add(node);
        }
      }
      if (readable.isEmpty()) {
        LOG.debug("No document to download for user {}", identity == null ? null : identity.getUserId());
        throw new ObjectNotFoundException("No document to download");
      }
      ActionData actionData = new ActionData();
      // the selection is decided before the download starts: one document of a
      // space keeping its documents inside refuses it whole
      DownloadSpaceCheck selectionCheck = new DownloadSpaceCheck(getDocumentSpaceGuard(), getSpacesRoot(), actionData.getReadSpaces());
      for (Node node : readableNodes) {
        DocumentSharingRefusedException refusal = selectionCheck.check(node);
        if (refusal != null) {
          throw refusal;
        }
      }
      actionData.setActionId(String.valueOf(actionId));
      actionData.setActionType(ActionType.DOWNLOAD.name());
      actionData.setNumberOfItems(readable.size());
      actionData.setIdentity(identity);
      // The action's thread opens the repository session it works with, and logs it out when it ends;
      // the session above only tells the documents the user reads, and is closed here
      bulkStorageActionService.executeBulkAction(repositoryService,
                                                 this,
                                                 null,
                                                 listenerService,
                                                 null,
                                                 readable,
                                                 actionData,
                                                 null,
                                                 Map.of(ActionThread.DOWNLOAD_SKIP_TARGET,
                                                        (Predicate<Node>) target -> isHiddenInTrash(target, identity),
                                                        // the walk decides the targets it follows and the nodes it enters on settings it reads again
                                                        ActionThread.DOWNLOAD_SPACE_CHECK,
                                                        new DownloadSpaceCheck(getDocumentSpaceGuard(), getSpacesRoot(), actionData.getReadSpaces())),
                                                 authenticatedUserId);

    } catch (RepositoryException e) {
      // a download whose repository, or a selected document's space, cannot be read is not started
      throw new IllegalStateException("The download of documents could not be started", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  @Deprecated(since = "7.3.0", forRemoval = true)
  public byte[] getDownloadZipBytes(int actionId, String userName) throws IOException {
    Path archive;
    try {
      archive = takeDownloadArchive(actionId, userName);
    } catch (ObjectNotFoundException | DownloadArchiveNotReadyException | DocumentSharingRefusedException e) {
      LOG.debug("No archive of download {} served to user {}", actionId, userName, e);
      return new byte[0];
    }
    try {
      return Files.readAllBytes(archive);
    } finally {
      Files.deleteIfExists(archive);
    }
  }

  /**
   * {@inheritDoc}
   * <p>
   * A download refused, refused again or cancelled is forgotten here, its
   * archive deleted; one handed over is forgotten as well. A failed one was
   * forgotten by its thread.
   */
  @Override
  public Path takeDownloadArchive(int actionId,
                                  String userName) throws ObjectNotFoundException,
                                                   DownloadArchiveNotReadyException,
                                                   DocumentSharingRefusedException {
    ActionData actionData = bulkStorageActionService.getActionData(String.valueOf(actionId), userName);
    if (actionData == null || !ActionType.DOWNLOAD.name().equals(actionData.getActionType())) {
      throw new ObjectNotFoundException("No download of the user has this identifier");
    }
    if (!actionData.isEnded()) {
      throw new DownloadArchiveNotReadyException("The download has not ended");
    }
    String status = actionData.getStatus();
    if (ActionStatus.REFUSED.name().equals(status) || ActionStatus.CANCELED.name().equals(status)) {
      forgetDownload(actionData);
      if (ActionStatus.REFUSED.name().equals(status)) {
        throw new DownloadEndedRefusedException();
      }
      throw new ObjectNotFoundException("The download was cancelled");
    }
    String zipPath = actionData.takeDownloadZipPath();
    if (zipPath == null) {
      // another fetch took it, or a newer download of the same identifier discarded it
      throw new ObjectNotFoundException("The archive of the download is no longer available");
    }
    if (!Files.exists(Path.of(zipPath))) {
      bulkStorageActionService.removeActionData(actionData);
      throw new ObjectNotFoundException("The archive of the download was deleted");
    }
    try {
      checkReadSpaces(actionData);
    } catch (DocumentSharingRefusedException | RuntimeException e) {
      deleteArchive(zipPath);
      bulkStorageActionService.removeActionData(actionData);
      throw e;
    }
    bulkStorageActionService.removeActionData(actionData);
    return Path.of(zipPath);
  }

  /**
   * Decides again, on settings read now, the nodes the download recorded, the
   * selection at its start (a folder holding the spaces' drives by each of
   * those drives) and, at its walk, the shortcut targets followed and the
   * spaces' drives, deleted or quarantined items and versions entered: the
   * space each one lay in when it was recorded, and the space it lies in now, for one that still
   * exists. A document the walk copied from under a recorded
   * folder, at any depth, has no record of its own: only that folder's is
   * decided.
   *
   * @throws DocumentSharingRefusedException when one of them keeps its
   *           documents inside, or no longer exists
   * @throws IllegalStateException when a recorded node, or its space, cannot be
   *           read: the fetch fails closed
   */
  private void checkReadSpaces(ActionData actionData) throws DocumentSharingRefusedException {
    Map<String, Long> readSpaces = Map.copyOf(actionData.getReadSpaces());
    if (readSpaces.isEmpty()) {
      return;
    }
    DocumentSpaceGuard guard = getDocumentSpaceGuard();
    DownloadSpaceCheck check = new DownloadSpaceCheck(guard, getSpacesRoot(), new HashMap<>());
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      // each recorded space is read once
      Map<Long, Space> recordedSpaces = new HashMap<>();
      for (Map.Entry<String, Long> read : readSpaces.entrySet()) {
        long spaceId = read.getValue();
        if (spaceId != 0 && !recordedSpaces.containsKey(spaceId)) {
          recordedSpaces.put(spaceId, spaceService.getSpaceById(spaceId));
        }
        // a document deleted since is decided by the space it was recorded in; a
        // refusal names the document decided, a shortcut's target, or the recorded
        // node itself once it is gone
        Node node = getRecordedNode(systemSession, read.getKey());
        String documentId = node == null ? read.getKey() : guard.getDocumentIdentifier(node);
        DocumentSharingRefusedException refusal = check.check(documentId, spaceId, recordedSpaces.get(spaceId));
        if (refusal == null && node != null) {
          refusal = check.check(node);
        }
        if (refusal != null) {
          throw refusal;
        }
      }
    } catch (RepositoryException e) {
      throw new IllegalStateException("The documents of a download, or their spaces, could not be read", e);
    } finally {
      sessionProvider.close();
    }
  }

  /**
   * @return the node a download recorded, null when it was deleted since
   * @throws RepositoryException when it cannot be read: the fetch fails closed
   */
  private static Node getRecordedNode(Session session, String identifier) throws RepositoryException {
    try {
      return ((ExtendedSession) session).getNodeByIdentifier(identifier);
    } catch (ItemNotFoundException e) {
      return null;
    }
  }

  /** Forgets a download its fetch ends, deleting its archive when it has one. */
  private void forgetDownload(ActionData actionData) {
    bulkStorageActionService.discardDownloadArchive(actionData);
    bulkStorageActionService.removeActionData(actionData);
  }

  private static void deleteArchive(String zipPath) {
    try {
      Files.deleteIfExists(Path.of(zipPath));
    } catch (IOException e) {
      LOG.warn("The archive of a refused download could not be deleted", e);
    }
  }

  public void cancelBulkAction(String actionId, String userName) throws ObjectNotFoundException {
    ActionData actionData = bulkStorageActionService.getActionData(actionId, userName);
    if (actionData == null) {
      throw new ObjectNotFoundException("No action of the current user has this identifier");
    }
    actionData.setStatus(ActionStatus.CANCELED.name());
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public FileVersion createNewVersion(String nodeId, String aclIdentity, InputStream newContent) {
    Identity identity = identityRegistry.getIdentity(String.valueOf(aclIdentity));
    FileVersion fileVersion = new FileVersion();
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      Node node = session.getNodeByUUID(nodeId);
      if (isHiddenInTrash(node, identity)) {
        throw new ItemNotFoundException("Node with id " + nodeId + " not found");
      }
      if (node.hasNode(NodeTypeConstants.JCR_CONTENT)) {
        // Make the file versionable if it isn't yet: otherwise the whole write was
        // silently skipped and no version was ever created (mirror
        // ActionThread.createFile which adds mix:versionable on file creation).
        if (!node.isNodeType(NodeTypeConstants.MIX_VERSIONABLE) && node.canAddMixin(NodeTypeConstants.MIX_VERSIONABLE)) {
          node.addMixin(NodeTypeConstants.MIX_VERSIONABLE);
          node.save();
        }
        if (node.isNodeType(NodeTypeConstants.MIX_VERSIONABLE)) {
          if (!node.isCheckedOut()) {
            node.checkout();
          }
          Node contentNode = node.getNode(NodeTypeConstants.JCR_CONTENT);
          if (contentNode.hasProperty(NodeTypeConstants.JCR_DATA)) {
            contentNode.setProperty(NodeTypeConstants.JCR_DATA, newContent);
            contentNode.setProperty(NodeTypeConstants.JCR_LAST_MODIFIED, Calendar.getInstance());
          }
          if (node.isNodeType(NodeTypeConstants.EXO_MODIFY)) {
            node.setProperty(NodeTypeConstants.EXO_DATE_MODIFIED, Calendar.getInstance());
            node.setProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE, Calendar.getInstance());
          }
          node.save();
          VersionHistoryUtils.createVersion(node);
        }
      }
    } catch (Exception e) {
      throw new IllegalStateException("Error while creating new version", e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
    return fileVersion;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void moveDocuments(int actionId,
                            long ownerId,
                            List<AbstractNode> documents,
                            String destPath,
                            Identity userIdentity,
                            long identityId) {
    Map<String, Object> params = new HashMap<>();
    params.put("destPath", destPath);
    params.put("ownerId", ownerId);
    ActionData actionData = new ActionData();
    actionData.setActionId(String.valueOf(actionId));
    actionData.setActionType(ActionType.MOVE.name());
    actionData.setNumberOfItems(documents.size());
    actionData.setIdentity(userIdentity);
    // The action's thread opens the repository session it works with, and logs it out when it ends
    bulkStorageActionService.executeBulkAction(repositoryService,
                                               this,
                                               null,
                                               listenerService,
                                               null,
                                               documents,
                                               actionData,
                                               null,
                                               params,
                                               identityId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean hasEditPermissions(String nodeId, Identity aclUserIdentity) {
    SessionProvider sessionProvider = null;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclUserIdentity);
      Session session = sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
                                                   manageableRepository);
      Node node = getUserNodeByIdentifier(session, nodeId, aclUserIdentity);
      return node != null && JCRDocumentsUtil.hasEditPermission(session, node);
    } catch (Exception e) {
      LOG.error("Error while checking edit permissions on document {}", nodeId, e);
      return false;
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public DownloadItem getDocumentDownloadItem(String documentId) {
    return getDownloadItem(documentId, true);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public DownloadItem getDocumentDownloadInfo(String documentId) {
    return getDownloadItem(documentId, false);
  }

  /**
   * {@inheritDoc} Through a system session, which the content's stream owns
   * once it is opened.
   */
  @Override
  public DownloadContent openDocumentDownload(String documentId) {
    SessionProvider sessionProvider = null;
    boolean handedToTheStream = false;
    try {
      sessionProvider = SessionProvider.createSystemProvider();
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      // A node in the trash, at any depth, a version told by the file it
      // versions, is answered as a missing one: its public link serves again
      // once it is restored, under the same id.
      Node node = getNodeOutsideTrash(systemSession, documentId);
      if (node == null) {
        return null;
      }
      DownloadItem info = toDownloadInfo(node);
      if (!node.hasNode(NodeTypeConstants.JCR_CONTENT)
          || !node.getNode(NodeTypeConstants.JCR_CONTENT).hasProperty(NodeTypeConstants.JCR_DATA)) {
        return new DownloadContent(info.getItemId(), info.getItemName(), info.getMimeType(), -1, null);
      }
      Property data = node.getNode(NodeTypeConstants.JCR_CONTENT).getProperty(NodeTypeConstants.JCR_DATA);
      long size = data.getLength();
      // Nothing that can fail comes after the stream is opened: it is the last read of the session
      InputStream stream = new SessionBoundInputStream(data.getStream(), sessionProvider);
      handedToTheStream = true;
      return new DownloadContent(info.getItemId(), info.getItemName(), info.getMimeType(), size, stream);
    } catch (Exception e) {
      LOG.error("Error while opening the download of document {}", documentId, e);
      return null;
    } finally {
      if (sessionProvider != null && !handedToTheStream) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public boolean isDocumentInTrash(String documentId) {
    SessionProvider sessionProvider = null;
    try {
      sessionProvider = SessionProvider.createSystemProvider();
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      Node node;
      try {
        node = ((ExtendedSession) systemSession).getNodeByIdentifier(documentId);
      } catch (ItemNotFoundException e) {
        return false;
      }
      // A version is told by the file it versions, as the reads of a public
      // link tell it
      return isInTrashOrUnresolved(node);
    } catch (Exception e) {
      LOG.error("Error while checking whether document {} is in the trash", documentId, e);
      return true;
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Whether a node is in the trash, true when that cannot be told: a public
   * archive leaves out what it cannot prove is out of the trash.
   */
  private boolean isInTrashFailClosed(Node node) {
    try {
      return trashStorage.isInTrash(node);
    } catch (RepositoryException e) {
      LOG.error("Error while checking whether a node is in the trash", e);
      return true;
    }
  }

  /**
   * Whether a read by identifier on behalf of a user must answer as for a node
   * the user cannot access: the node is in the trash, which only the platform
   * administrators read until it is restored, and the user is not one of them.
   * A missing identity is not an administrator. A version of a file (a frozen
   * node, which lives under the version storage and not under the trash) is told
   * by the file it versions, and is hidden from anyone but an administrator when
   * that file cannot be found.
   */
  private boolean isHiddenInTrash(Node node, Identity identity) {
    return isInTrashOrUnresolved(node) && (identity == null || !identity.isMemberOf(ADMINISTRATORS_MEMBERSHIP));
  }

  /**
   * Whether a node is in the trash, a version being told by the node it
   * versions: true when that cannot be told, or when that node cannot be found.
   */
  private boolean isInTrashOrUnresolved(Node node) {
    try {
      if (!node.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)) {
        return isInTrashFailClosed(node);
      }
      String versionedId = node.getProperty(NodeTypeConstants.JCR_FROZEN_UUID).getString();
      return isInTrashFailClosed(node.getSession().getNodeByUUID(versionedId));
    } catch (ItemNotFoundException | PathNotFoundException | AccessDeniedException e) {
      LOG.debug("The node a version belongs to cannot be found, the version is not given", e);
      return true;
    } catch (RepositoryException e) {
      LOG.error("Error while checking whether a node is in the trash", e);
      return true;
    }
  }

  /**
   * Resolves a node by identifier for a user: null when no node has the
   * identifier, when the user can't read it, or when it is in the trash and the
   * user is not a platform administrator, so that a trashed node and a missing
   * one look alike. Named apart from {@link JCRDocumentsUtil#getNodeByIdentifier},
   * which this class imports statically and which a method of the same name
   * would shadow.
   */
  private Node getUserNodeByIdentifier(Session session, String documentId, Identity identity) {
    Node node = getNodeByIdentifier(session, documentId);
    return node == null || isHiddenInTrash(node, identity) ? null : node;
  }

  /**
   * Resolves a node for the decision on its read as
   * {@link #getUserNodeByIdentifier} resolves it for the read itself, but
   * failing where that read could answer otherwise a moment later: null when
   * no node has the identifier, when the user can't read it, or when it is in
   * the trash, a version told by the file it versions, and the user is not a
   * platform administrator.
   *
   * @throws RepositoryException when the node, or whether it is in the trash,
   *           cannot be read: the decision fails closed
   */
  private Node getDecidedNode(Session session, String documentId, Identity identity) throws RepositoryException {
    Node node;
    try {
      node = ((ExtendedSession) session).getNodeByIdentifier(documentId);
    } catch (ItemNotFoundException | PathNotFoundException | AccessDeniedException e) {
      return null;
    }
    if (identity != null && identity.isMemberOf(ADMINISTRATORS_MEMBERSHIP)) {
      return node;
    }
    Node told = node;
    if (node.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)) {
      try {
        told = node.getSession().getNodeByUUID(node.getProperty(NodeTypeConstants.JCR_FROZEN_UUID).getString());
      } catch (ItemNotFoundException | PathNotFoundException | AccessDeniedException e) {
        // the file a version belongs to cannot be found: the version is not given
        return null;
      }
    }
    return trashStorage.isInTrash(told) ? null : node;
  }

  /**
   * Resolves a node by identifier for a call that carries no user, in a system
   * session: the platform's own background work, or a public method whose
   * signature has no identity. No such call is a platform administrator, so a
   * node in the trash is answered as a missing one: null when no node has the
   * identifier or when it is in the trash.
   */
  private Node getNodeOutsideTrash(Session session, String documentId) {
    return getUserNodeByIdentifier(session, documentId, null);
  }

  /**
   * Resolves the node a write is aimed at, as
   * {@link #getUserNodeByIdentifier(Session, String, Identity)} does, and fails
   * when there is none: a node in the trash that the user may not read is
   * refused as a missing one is.
   *
   * @throws ObjectNotFoundException when no node has the identifier, when the
   *           user can't read it, or when it is in the trash and the user is
   *           not a platform administrator
   */
  private Node getUserNodeOrThrow(Session session, String documentId, Identity identity) throws ObjectNotFoundException {
    Node node = getUserNodeByIdentifier(session, documentId, identity);
    if (node == null) {
      throw new ObjectNotFoundException(String.format(NODE_NOT_FOUND_MESSAGE, documentId));
    }
    return node;
  }

  /**
   * The failure of a read by identifier that finds no node the user can read:
   * unchecked, the contract of these reads declaring no other, and caused by the
   * not found exception the other reads of this class throw.
   */
  private IllegalStateException notFound(String documentId) {
    String message = String.format(NODE_NOT_FOUND_MESSAGE, documentId);
    return new IllegalStateException(message, new ObjectNotFoundException(message));
  }

  private DownloadItem getDownloadItem(String documentId, boolean withContent) {
    SessionProvider sessionProvider = null;
    try {
      sessionProvider = SessionProvider.createSystemProvider();
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      // A node in the trash, at any depth, a version told by the file it
      // versions, is answered as a missing one: its public link serves again
      // once it is restored, under the same id.
      Node node = getNodeOutsideTrash(systemSession, documentId);
      if (node != null) {
        return withContent ? toDownloadItem(node) : toDownloadInfo(node);
      }
    } catch (Exception e) {
      LOG.error("Error while getting document: {}", documentId, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
    return null;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String downloadFolder(String folderId, Identity aclIdentity) throws ObjectNotFoundException {
    if (aclIdentity == null) {
      throw new IllegalArgumentException("the identity whose rights apply is mandatory");
    }
    Session userSession = null;
    try {
      // Not a getUserSessionProvider session: the visitor's request carries no
      // identity of aclIdentity's user
      userSession = JCRDocumentsUtil.openUserSession(repositoryService, aclIdentity);
      // The creator reads a trashed folder they own: the trash is tested here,
      // whatever the caller checked first.
      return zipFolder(readableFolder(userSession, folderId));
    } catch (ObjectNotFoundException | DownloadTooLargeException e) {
      throw e;
    } catch (Exception e) {
      LOG.error("Error while getting folder: {}", folderId, e);
    } finally {
      if (userSession != null) {
        userSession.logout();
      }
    }
    return null;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void checkFolderReadable(String folderId, Identity aclIdentity) throws ObjectNotFoundException {
    if (aclIdentity == null) {
      throw new IllegalArgumentException("the identity whose rights apply is mandatory");
    }
    Session userSession = null;
    try {
      userSession = JCRDocumentsUtil.openUserSession(repositoryService, aclIdentity);
      readableFolder(userSession, folderId);
    } catch (RepositoryException e) {
      throw new IllegalStateException("Folder " + folderId + " cannot be checked", e);
    } finally {
      if (userSession != null) {
        userSession.logout();
      }
    }
  }

  /** The folder a session reads under an id, out of the trash. */
  private Node readableFolder(Session userSession, String folderId) throws RepositoryException, ObjectNotFoundException {
    Node node = getNodeByIdentifier(userSession, folderId);
    if (node == null) {
      throw new ObjectNotFoundException("Folder " + folderId + " is not readable by the identity whose rights apply");
    }
    if (trashStorage.isInTrash(node)) {
      throw new ObjectNotFoundException("Folder " + folderId + " is in the trash");
    }
    return node;
  }

  /**
   * Copies a folder's tree into a temp folder of its own and zips it into a
   * file of its own, so that two downloads of the same folder at once never
   * share either, leaving out what {@link #publicArchiveFilter(String)} leaves
   * out. The temp folder is deleted whatever happens, and so is the zip when it
   * is not built.
   *
   * @return the zip's path, for the caller to delete once it is sent
   */
  private String zipFolder(Node node) throws Exception {
    Path tempFolder = Files.createTempDirectory(TEMP_DOWNLOAD_FOLDER_PREFIX); // NOSONAR
    Path zip = null;
    boolean built = false;
    try {
      String tempFolderPath = tempFolder.toString();
      String parentPath;
      String walkFolderPath;
      try {
        parentPath = JCRDocumentsUtil.getPathWithTitles(node.getParent());
        walkFolderPath = tempFolderPath;
      } catch (AccessDeniedException e) {
        // The user may read the folder and not its parent: the folder's titles
        // path then starts at the folder itself, with no leading separator, so
        // the walk strips nothing and the separator comes with the temp folder
        parentPath = "";
        walkFolderPath = tempFolderPath + "/";
      }
      // The archive is only built for a public link, which gives what the
      // linked folder holds and nothing else
      JCRDocumentsUtil.createTempFilesAndFolders(node,
                                                 "",
                                                 "",
                                                 walkFolderPath,
                                                 parentPath,
                                                 publicArchiveFilter(linkedPath(node)));
      zip = Files.createTempFile(ZIP_PREFIX, ZIP_EXTENSION); // NOSONAR
      zipFiles(zip.toString(), tempFolderPath);
      built = true;
      return zip.toString();
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
      if (!built && zip != null) {
        Files.deleteIfExists(zip);
      }
    }
  }

  /**
   * What the archive of a public link leaves out: a shortcut target outside
   * the linked node, whatever its space and whoever may read it, and a target
   * in the trash. A shortcut grants no access entry on its target, so a target
   * outside the link would give what the link does not name: a document of a
   * space that keeps its documents inside, through a shortcut made before the
   * space turned it on, a share not yet revoked or a task's attachment. A
   * target whose path cannot be read is left out.
   *
   * @param linkedPath the path of the node the link names, see
   *          {@link #linkedPath(Node)}
   */
  DownloadWalkFilter publicArchiveFilter(String linkedPath) {
    String linkedPrefix = linkedPath.endsWith("/") ? linkedPath : linkedPath + "/";
    return target -> {
      try {
        String targetPath = target.getPath();
        if (!targetPath.equals(linkedPath) && !targetPath.startsWith(linkedPrefix)) {
          return true;
        }
      } catch (RepositoryException e) {
        LOG.debug("A shortcut target is left out of a public link's archive: its path cannot be read", e);
        return true;
      }
      return isInTrashFailClosed(target);
    };
  }

  /**
   * @return the path of the node a public link names, or of its target when it
   *         names a shortcut: no screen creates a link on a shortcut, the REST
   *         accepts one, and its archive then holds the shortcut's target
   */
  static String linkedPath(Node node) throws RepositoryException {
    if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
      Node target = getNodeByIdentifier(node.getSession(), node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString());
      if (target != null) {
        return target.getPath();
      }
    }
    return node.getPath();
  }

  /**
   * {@inheritDoc} From the search index when it already holds it, else extracted
   * from the file itself; null when neither gives any text, see
   * {@link #getFileTextContent(String)} for why.
   */
  @Override
  public String getFileContentAsText(String documentId) {
    return getFileTextContent(documentId).text();
  }

  /**
   * {@inheritDoc} The search index is asked first, being the cheapest; a file
   * saved a few seconds ago, or never indexed, is not there yet, so its text is
   * then extracted from the file itself.
   */
  @Override
  public DocumentTextContent getFileTextContent(String documentId) {
    String indexedText;
    try {
      indexedText = documentSearchServiceConnector.getFileContentAsText(documentId);
    } catch (RuntimeException e) {
      // the index being unavailable is no reason not to read the file itself
      LOG.debug("Could not read the indexed text of document {}, extracting it from the file", documentId, e);
      indexedText = null;
    }
    if (StringUtils.isNotBlank(indexedText)) {
      return DocumentTextContent.of(indexedText, DocumentTextContent.Status.INDEXED);
    }
    return getTextExtractor().extract(documentId);
  }

  /**
   * {@inheritDoc} The whole text is extracted from the file once per version
   * of it, on this node, whatever the search index holds, so its parts and its
   * outline come from one reading.
   */
  @Override
  public DocumentTextPage getFileTextPage(String documentId, long offset, int maxChars) {
    return getPagedTextExtractor().getPage(documentId, offset, maxChars);
  }

  /**
   * The extractor reading a file's text part by part, created on first use
   * with its limits read from the platform properties.
   *
   * @return the paged text extractor
   */
  DocumentPagedTextExtractor getPagedTextExtractor() {
    DocumentPagedTextExtractor extractor = pagedTextExtractor;
    if (extractor == null) {
      synchronized (this) {
        extractor = pagedTextExtractor;
        if (extractor == null) {
          try {
            extractor = new DocumentPagedTextExtractor(repositoryService,
                                                       CommonsUtils.getService(DocumentReaderService.class),
                                                       getTextExtractor(),
                                                       getLongProperty(PAGED_TEXT_MAX_SIZE_MB_PROPERTY,
                                                                       DEFAULT_PAGED_TEXT_MAX_SIZE_MB) * 1024 * 1024,
                                                       getLongProperty(PAGED_TEXT_MAX_CHARS_PROPERTY, DEFAULT_PAGED_TEXT_MAX_CHARS),
                                                       getLongProperty(PAGED_TEXT_TIMEOUT_SECONDS_PROPERTY,
                                                                       DEFAULT_PAGED_TEXT_TIMEOUT_SECONDS) * 1000,
                                                       getLongProperty(PAGED_TEXT_WAIT_SECONDS_PROPERTY,
                                                                       DEFAULT_PAGED_TEXT_WAIT_SECONDS) * 1000,
                                                       getLongProperty(PAGED_TEXT_CACHE_MAX_MB_PROPERTY,
                                                                       DEFAULT_PAGED_TEXT_CACHE_MAX_MB) * 1024 * 1024,
                                                       Path.of(System.getProperty("java.io.tmpdir"), "documents-paged-text"));
          } catch (IOException e) {
            throw new IllegalStateException("The cache of the texts read part by part can't be created", e);
          }
          pagedTextExtractor = extractor;
        }
      }
    }
    return extractor;
  }

  /**
   * The extractor reading a file's text when the search index does not hold it,
   * created on first use with its limits read from the platform properties.
   *
   * @return the text extractor
   */
  DocumentTextExtractor getTextExtractor() {
    DocumentTextExtractor extractor = textExtractor;
    if (extractor == null) {
      synchronized (this) {
        extractor = textExtractor;
        if (extractor == null) {
          extractor = new DocumentTextExtractor(repositoryService,
                                                CommonsUtils.getService(DocumentReaderService.class),
                                                getLongProperty(TEXT_EXTRACTION_MAX_SIZE_MB_PROPERTY,
                                                                DEFAULT_TEXT_EXTRACTION_MAX_SIZE_MB) * 1024 * 1024,
                                                (int) Math.min(Integer.MAX_VALUE,
                                                               getLongProperty(TEXT_EXTRACTION_MAX_CHARS_PROPERTY,
                                                                               DEFAULT_TEXT_EXTRACTION_MAX_CHARS)),
                                                getLongProperty(TEXT_EXTRACTION_TIMEOUT_SECONDS_PROPERTY,
                                                                DEFAULT_TEXT_EXTRACTION_TIMEOUT_SECONDS) * 1000);
          textExtractor = extractor;
        }
      }
    }
    return extractor;
  }

  /**
   * Replaces the text extractor, for tests.
   *
   * @param textExtractor the extractor to use
   */
  void setTextExtractor(DocumentTextExtractor textExtractor) {
    this.textExtractor = textExtractor;
  }

  /**
   * Reads a positive whole-number platform property.
   *
   * @param name the property name
   * @param defaultValue the value when the property is absent or invalid
   * @return the property value
   */
  static long getLongProperty(String name, long defaultValue) {
    long value = NumberUtils.toLong(StringUtils.trim(PropertyManager.getProperty(name)), defaultValue);
    // zero, negative, or so large it would overflow once converted: invalid, like a non-number
    return value > 0 && value < Integer.MAX_VALUE ? value : defaultValue;
  }

  @Override
  public InputStream getFileContentAsStream(String documentId, Identity aclIdentity) throws IllegalAccessException {
    SessionProvider sessionProvider = null;
    try {
      sessionProvider = getUserSessionProvider(repositoryService, aclIdentity);
      Session session = sessionProvider.getSession(COLLABORATION, repositoryService.getCurrentRepository());
      Node node = getUserNodeByIdentifier(session, documentId, aclIdentity);
      if (node == null) {
        throw notFound(documentId);
      }
      if (node.isNodeType(NodeTypeConstants.NT_FILE)
          && node.hasNode(NodeTypeConstants.JCR_CONTENT)
          && node.getNode(NodeTypeConstants.JCR_CONTENT).hasProperty(NodeTypeConstants.JCR_DATA)) {
        return node.getNode(NodeTypeConstants.JCR_CONTENT).getProperty(NodeTypeConstants.JCR_DATA).getStream();
      } else {
        throw new IllegalStateException("File with id '%s' isn't a media file".formatted(documentId));
      }
    } catch (AccessDeniedException e) {
      throw new IllegalAccessException(e.getMessage());
    } catch (IllegalStateException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Error renaming document'" + documentId, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  /**
   * Stops the share of a document. The call carries no user, so a document in
   * the trash, or a shortcut to one, is answered as a missing one, whoever
   * asked.
   */
  @Override
  public void unShareDocument(String documentId, long destId) {
    unShareDocument(documentId, destId, null);
  }

  /**
   * Stops the share of a document on behalf of a user: a document in the trash,
   * or a shortcut to one, is answered as a missing one, unless the user is a
   * platform administrator.
   */
  @Override
  public void unShareDocument(String documentId, long destId, Identity aclIdentity) {
    Node rootNode = null;
    Node shared = null;
    SessionProvider sessionProvider = null;
    try {
      sessionProvider = SessionProvider.createSystemProvider();
      ManageableRepository repository = repositoryService.getCurrentRepository();
      Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
      // a document in the trash, or a shortcut to one, is answered as a missing one
      // unless the user is a platform administrator
      Node currentNode = getUserNodeByIdentifier(systemSession, documentId, aclIdentity);
      org.exoplatform.social.core.identity.model.Identity destIdentity = identityManager.getIdentity(String.valueOf(destId));
      if (destIdentity != null && destIdentity.isDeleted()) {
        return;
      }
      rootNode = getIdentityRootNode(spaceService, nodeHierarchyCreator, destIdentity, systemSession);
      if (!destIdentity.getProviderId().equals(SPACE_PROVIDER_ID)) {
        rootNode = rootNode.getNode("Documents");
      }
      if (!rootNode.hasNode(SHARED_FOLDER_NAME)) {
        return;
      } else {
        shared = rootNode.getNode(SHARED_FOLDER_NAME);
      }
      if (currentNode == null) {
        throw notFound(documentId);
      }
      if (currentNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        String sourceNodeId = currentNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
        currentNode = getUserNodeByIdentifier(systemSession, sourceNodeId, aclIdentity);
        if (currentNode == null) {
          throw notFound(sourceNodeId);
        }
      }
      if (shared.hasNode(currentNode.getName())
          && shared.getNode(currentNode.getName()).isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        Node link = shared.getNode(currentNode.getName());
        if (!isShortcutOf(link, currentNode)) {
          LOG.debug("A shortcut of another document holds the name of the unshared one in the Shared folder, it is left as it is");
          return;
        }
        link.remove();
        systemSession.save();
      }
    } catch (Exception e) {
      throw new IllegalStateException("Error when unsharing the document " + documentId + "with identity " + destId, e);
    } finally {
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
  }

  @Override
  public void importFiles(String importId,
                          Space space,
                          String userName,
                          String folderId,
                          String folderPath,
                          String conflict,
                          Identity identity,
                          String ownerId,
                          long authenticatedUserId) throws Exception {
    String tempFolderPath = System.getProperty(TEMP_DIRECTORY_PATH) + File.separator + TEMP_IMPORT_FOLDER_PREFIX + importId;
    org.exoplatform.social.core.identity.model.Identity ownerIdentity = identityManager.getIdentity(ownerId);
    ActionData actionData = new ActionData();
    actionData.setActionId(importId);
    actionData.setFolderPath(folderPath);
    actionData.setTempFolderPath(tempFolderPath);
    actionData.setUserName(userName);
    actionData.setIdentity(identity);
    actionData.setConflict(conflict);
    UploadResource uploadResource = uploadService.getUploadResource(importId);
    actionData.setSize(uploadResource.getEstimatedSize());
    bulkStorageActionService.checkTotalUplaodsLimit(identity, true);
    SessionProvider sessionProvider = null;
    String parentId;
    try {
      ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
      sessionProvider = getUserSessionProvider(repositoryService, identity);
      Session session = sessionProvider.getSession(COLLABORATION, manageableRepository);
      String path = folderPath;
      Node parent = getIdentityRootNode(spaceService, nodeHierarchyCreator, userName, ownerIdentity, sessionProvider);
      if (StringUtils.isNotEmpty(path)) {
        path = path.replace("Private/Public", "Public");
        parent = parent.getNode(java.net.URLDecoder.decode(path, StandardCharsets.UTF_8).replace("%", "%25"));
      }
      if (StringUtils.isNotEmpty(folderId)) {
        parent = ((ExtendedSession) session).getNodeByIdentifier(folderId);
        if (isHiddenInTrash(parent, identity)) {
          // refused as a missing folder, before the action is started
          throw new ObjectNotFoundException(String.format(NODE_NOT_FOUND_MESSAGE, folderId));
        }
      }
      actionData.setParentFolder(getFolderLink(parent, space));
      actionData.setParentFolderName(parent.getName());
      parentId = ((NodeImpl) parent).getIdentifier();
    } finally {
      // The import runs on its own thread, which opens a session of its own on the folder
      if (sessionProvider != null) {
        sessionProvider.close();
      }
    }
    actionData.setActionType(ActionType.IMPORT_ZIP.name());
    bulkStorageActionService.executeBulkAction(repositoryService,
                                               this,
                                               null,
                                               listenerService,
                                               uploadService,
                                               null,
                                               actionData,
                                               parentId,
                                               null,
                                               authenticatedUserId);
  }

  @Override
  public boolean canImport(Identity identity) {
    return bulkStorageActionService.checkTotalUplaodsLimit(identity, false);
  }

  public boolean hasFolderNodes(Node node, boolean showHidden) throws RepositoryException {
    String statementOfFolders = getFolderDocumentsQuery(node.getPath(), "", "", FOLDER_NODE_TYPES, null, null, showHidden);
    Query jcrQuery = node.getSession().getWorkspace().getQueryManager().createQuery(statementOfFolders, Query.SQL);
    QueryResult queryResult = jcrQuery.execute();
    return queryResult.getNodes().getSize() > 0;
  }

  @Override
  public void clearSymlinksNavHistory() {
    symlinksNavHistory.clear();
  }

  public boolean isPersonalDrive(Node node) throws RepositoryException {
    String nodePath = node.getPath();
    return StringUtils.startsWith(nodePath, "/Users") && StringUtils.contains(nodePath, "/Private");
  }

  /**
   * Writes each requested membership that has a stored form as that form: the
   * stored memberships, at the permission the request gives the membership.
   */
  private static Map<String, String[]> writeStoredForms(Map<String, String[]> permissions,
                                                        Map<String, Set<String>> storedForms) {
    Map<String, String[]> storedFormPermissions = new HashMap<>();
    storedForms.forEach((requestedMembership, storedMemberships) -> {
      String[] requestedPermission = permissions.remove(requestedMembership);
      if (requestedPermission != null) {
        storedMemberships.forEach(storedMembership -> storedFormPermissions.merge(storedMembership,
                                                                                  requestedPermission,
                                                                                  (first, second) -> first.length >= second.length ? first
                                                                                                                                   : second));
      }
    });
    permissions.putAll(storedFormPermissions);
    return permissions;
  }

  /**
   * The access list a save of these permissions by this user writes on the
   * node, identity by identity: the requested list, each requested membership
   * that has a stored form written as that form; then, in a space's drive, the
   * saving user with every right when the list leaves a member of the space
   * out (see {@link #isSavingMemberLeftOut}).
   */
  private Map<String, String[]> toAccessList(Node node,
                                             NodePermission nodePermission,
                                             Map<String, Set<String>> storedForms,
                                             Identity savingIdentity) throws RepositoryException {
    Map<String, String[]> permissions = writeStoredForms(toRequestedAccessList(node, nodePermission), storedForms);
    if (isSavingMemberLeftOut(node, permissions, savingIdentity)) {
      permissions.put(savingIdentity.getUserId(), PermissionType.ALL);
    }
    return permissions;
  }

  /**
   * Whether a save leaves out a member of the space who limits a document of
   * its drive to specific collaborators without naming themselves, and who
   * stays one of them: the saving user is a member of the space whose drive
   * holds the node, neither its manager, redactor nor publisher, and no entry
   * of the list matches them, as the repository matches an entry: one naming
   * them, a membership they hold, or everyone. Reads nothing: the space is read
   * from the node's path, the memberships from the identity.
   */
  private boolean isSavingMemberLeftOut(Node node,
                                        Map<String, String[]> permissions,
                                        Identity savingIdentity) throws RepositoryException {
    if (savingIdentity == null || StringUtils.isBlank(savingIdentity.getUserId())) {
      return false;
    }
    String spaceGroupId = JCRDocumentsUtil.getSpaceDriveGroupId(nodeHierarchyCreator, node.getPath());
    if (spaceGroupId == null || !savingIdentity.isMemberOf(spaceGroupId)
        || SPACE_WRITER_MEMBERSHIP_TYPES.stream().anyMatch(type -> savingIdentity.isMemberOf(spaceGroupId, type))) {
      return false;
    }
    return permissions.keySet().stream().noneMatch(entryIdentity -> JCRDocumentsUtil.matchesAclEntry(entryIdentity, savingIdentity));
  }

  /**
   * The access list the requested permissions describe, identity by identity:
   * the node's owner with every right, only when the node lies in the owner's
   * own personal drive; outside a personal drive, the platform administrators
   * with every right; everyone when the permissions are public; then each
   * requested entry. Elsewhere than in the owner's own personal drive, a
   * stored entry naming the owner that the request does not carry is not
   * written, like any collaborator's.
   */
  private Map<String, String[]> toRequestedAccessList(Node node, NodePermission nodePermission) throws RepositoryException {
    Map<String, String[]> permissions = new HashMap<>();
    List<PermissionEntry> permissionsList = nodePermission.getPermissions();
    if (node.hasProperty(NodeTypeConstants.EXO_OWNER)) {
      String owner = node.getProperty(NodeTypeConstants.EXO_OWNER).getString();
      if (JCRDocumentsUtil.isInOwnPersonalDrive(node, owner)) {
        permissions.put(owner, PermissionType.ALL);
      }
    }
    if (!isPersonalDrive(node)) {
      permissions.put(GROUP_ADMINISTRATORS, PermissionType.ALL);
    }
    if (nodePermission.isPublic()) {
      permissions.put("any", new String[] { PermissionType.READ });
    }
    for (PermissionEntry permission : permissionsList) {
      if (permission.getIdentity().getProviderId().equals(SPACE_PROVIDER_ID)) {
        Space space = spaceService.getSpaceByPrettyName(permission.getIdentity().getRemoteId());
        String groupId = space.getGroupId();
        if (permission.getPermission().equals("edit")) {
          if (permission.getRole().equals(PermissionRole.ALL.name())) {
            permissions.put("*:" + groupId, PermissionType.ALL);
          }
          if (permission.getRole().equals(PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name())) {
            permissions.put("manager:" + groupId, PermissionType.ALL);
            permissions.put("redactor:" + groupId, PermissionType.ALL);
            permissions.put("publisher:" + groupId, PermissionType.ALL);

          }
        }
        if (permission.getPermission().equals("read")) {
          if (permission.getRole().equals(PermissionRole.ALL.name())) {
            permissions.put("*:" + groupId, new String[] { PermissionType.READ });
          }
          if (permission.getRole().equals(PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name())) {
            permissions.put("manager:" + groupId, new String[] { PermissionType.READ });
            permissions.put("redactor:" + groupId, new String[] { PermissionType.READ });
            permissions.put("publisher:" + groupId, new String[] { PermissionType.READ });
          }
        }
      } else if (permission.getIdentity().getProviderId().equals("group")) {
        String groupId = permission.getIdentity().getRemoteId();
        if (permission.getPermission().equals("edit")) {
          permissions.put("*:" + groupId, PermissionType.ALL);
        }
        if (permission.getPermission().equals("read")) {
          permissions.put("*:" + groupId, new String[] { PermissionType.READ });
        }
      } else {
        if (permission.getPermission().equals("edit")) {
          permissions.put(permission.getIdentity().getRemoteId(), PermissionType.ALL);
        }
        if (permission.getPermission().equals("read")) {
          permissions.put(permission.getIdentity().getRemoteId(), new String[] { PermissionType.READ });
        }
      }
    }
    return permissions;
  }

  /**
   * Reads a document through the given session on behalf of a user. A shortcut
   * resolves to its target, carrying the shortcut's path. A document in the
   * trash is answered as one the user can't read, unless the user is a platform
   * administrator.
   *
   * @param session the session to read with, whose user's rights apply
   * @param documentId the document id
   * @param identity the user's identity, to compute the user's rights
   * @return the document, null when no node has the id or the session can't
   *         read it
   * @throws ItemNotFoundException when the node is neither a file nor a
   *           folder, or is a shortcut whose target is gone, can't be read or
   *           is in the trash
   * @throws RepositoryException when the repository can't be read
   */
  public AbstractNode getDocumentById(Session session, String documentId, Identity identity) throws RepositoryException {
    return readDocument(session, documentId, identity);
  }

  private AbstractNode readDocument(Session session, String documentId, Identity identity) throws RepositoryException {
    Node node = getNodeByIdentifier(session, documentId);
    if (node == null || isHiddenInTrash(node, identity)) {
      return null;
    } else {
      if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        String nodeId = node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
        if (StringUtils.isEmpty(nodeId)) {
          throw new ItemNotFoundException();
        } else {
          String symlinkPath = node.getPath();
          Node targetNode = getNodeByIdentifier(node.getSession(), nodeId);
          if (targetNode == null || isHiddenInTrash(targetNode, identity)) {
            // a target that is gone, that the session can't read or that is in
            // the trash for this user is answered as missing
            throw new ItemNotFoundException();
          } else if (JCRDocumentsUtil.isFile(targetNode)) {
            AbstractNode fileNode = toFileNode(identityManager, identity, targetNode, "", spaceService);
            fileNode.setPath(symlinkPath);
            return fileNode;
          } else if (JCRDocumentsUtil.isFolder(targetNode)) {
            AbstractNode folderNode = toFolderNode(identityManager, identity, targetNode, "", spaceService);
            folderNode.setPath(symlinkPath);
            return folderNode;
          } else {
            throw new ItemNotFoundException();
          }
        }
      }
      if (JCRDocumentsUtil.isFile(node)) {
        return toFileNode(identityManager, identity, node, "", spaceService);
      } else if (JCRDocumentsUtil.isFolder(node)) {
        return toFolderNode(identityManager, identity, node, "", spaceService);
      } else {
        throw new ItemNotFoundException();
      }
    }
  }

  /**
   * Follows a shortcut, and the shortcuts it points to, to the node the chain
   * ends at. A node of the chain that the session can't read, or that is in the
   * trash for a user who is not a platform administrator (a shortcut in the
   * middle of the chain included), stops the resolution as a missing one does.
   *
   * @param session the session to read with
   * @param identity the user whose rights apply
   * @param symlink the first shortcut
   * @return the node the chain ends at, null when a node of the chain is missing,
   *         can't be read or is in the trash for the user
   * @throws RepositoryException when the repository can't be read
   */
  private Node resolveSymlinks(Session session, Identity identity, Node symlink) throws RepositoryException {
    Node targetNode = getUserNodeByIdentifier(session,
                                              symlink.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString(),
                                              identity);
    if (targetNode == null) {
      return null;
    }
    List<String> nodeIds = new ArrayList<>();
    while (targetNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
      String nodeId = targetNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
      if (nodeIds.contains(nodeId)) {
        break;
      }
      nodeIds.add(nodeId);
      targetNode = getUserNodeByIdentifier(session, nodeId, identity);
      if (targetNode == null) {
        break;
      }
    }
    return targetNode;
  }


  /**
   * Reads who each named speaker of a file's transcript is.
   *
   * @param node the file
   * @return the stored value of each named speaker, by speaker number: an
   *         identity id, or a guest's name after
   *         {@link org.exoplatform.documents.model.TranscriptSpeakers#GUEST_PREFIX};
   *         empty when none is named
   * @throws RepositoryException when the file cannot be read
   */
  private Map<String, String> readTranscriptionSpeakers(Node node) throws RepositoryException {
    Map<String, String> speakers = new TreeMap<>();
    if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS) && node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER)) {
      for (Value value : node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER).getValues()) {
        String speaker = StringUtils.substringBefore(value.getString(), "=");
        String identityId = StringUtils.substringAfter(value.getString(), "=");
        if (StringUtils.isNotBlank(speaker) && StringUtils.isNotBlank(identityId)) {
          speakers.put(speaker, identityId);
        }
      }
    }
    return speakers;
  }

  /**
   * Forgets the people named for the speakers of a file's transcript, the save
   * being the caller's.
   *
   * @param node the file
   * @throws RepositoryException when the file cannot be written
   */
  private void removeTranscriptionSpeakers(Node node) throws RepositoryException {
    if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS)) {
      node.removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);
    }
  }

  /**
   * Forgets everything said about the speakers of a file's previous
   * transcript, the people named and the proposals (EXO-92126): a new transcript
   * numbers its speakers anew. The save is the caller's.
   *
   * @param node the file
   * @throws RepositoryException when the file cannot be written
   */
  private void forgetTranscriptAnnotations(Node node) throws RepositoryException {
    removeTranscriptionSpeakers(node);
    if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS)) {
      node.removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS);
    }
  }

  /**
   * Writes the proposals of who the speakers of a file's transcript are, the
   * save being the caller's; none removes them.
   *
   * @param node the file
   * @param suggestions the proposals
   * @throws RepositoryException when the file cannot be written
   */
  private void writeTranscriptionSpeakerSuggestions(Node node, List<TranscriptionSpeakerSuggestion> suggestions) throws RepositoryException {
    if (suggestions == null || suggestions.isEmpty()) {
      if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS)) {
        node.removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS);
      }
      return;
    }
    if (!node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS)) {
      node.addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS);
    }
    node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION,
                     suggestions.stream().map(JCRDocumentFileStorage::toSuggestionValue).toArray(String[]::new));
  }

  /**
   * Reads the proposals of who the speakers of a file's transcript are; a value
   * that cannot be read is skipped.
   *
   * @param node the file
   * @return the proposals, in the order they were written
   * @throws RepositoryException when the file cannot be read
   */
  private List<TranscriptionSpeakerSuggestion> readTranscriptionSpeakerSuggestions(Node node) throws RepositoryException {
    List<TranscriptionSpeakerSuggestion> suggestions = new ArrayList<>();
    if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS)
        && node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION)) {
      for (Value value : node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION).getValues()) {
        TranscriptionSpeakerSuggestion suggestion = toSuggestion(value.getString());
        if (suggestion != null) {
          suggestions.add(suggestion);
        }
      }
    }
    return suggestions;
  }

  /**
   * Tells whether a file's transcript is done and still the one of the given
   * update time.
   *
   * @param node the file
   * @param transcriptUpdated an update time of its transcription state, in
   *          milliseconds since the epoch
   * @return true when its state is done and was last updated then
   * @throws RepositoryException when the file cannot be read
   */
  private boolean isTranscriptAt(Node node, long transcriptUpdated) throws RepositoryException {
    if (!node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)) {
      return false;
    }
    TranscriptionState state = toTranscriptionState(node);
    return state.status() == TranscriptionStatus.DONE && Long.valueOf(transcriptUpdated).equals(state.updated());
  }

  /**
   * @param suggestion a proposal
   * @return its stored value:
   *         {@code <speaker>=<identity id>|strong|likely|auto|manual|<segment>,<segment>…|<premise speaker>=<premise identity id>},
   *         the premise empty for a proposal that follows from no other voice
   */
  static String toSuggestionValue(TranscriptionSpeakerSuggestion suggestion) {
    return suggestion.speaker() + "=" + suggestion.identityId()
        + "|" + (suggestion.strong() ? SUGGESTION_STRONG : SUGGESTION_LIKELY)
        + "|" + (suggestion.autoApplied() ? SUGGESTION_AUTO : SUGGESTION_MANUAL)
        + "|" + suggestion.evidence().stream().map(String::valueOf).collect(Collectors.joining(","))
        + "|" + (suggestion.premiseSpeaker() == null ? "" : suggestion.premiseSpeaker() + "=" + suggestion.premiseIdentityId());
  }

  /**
   * @param value a stored proposal, as {@link #toSuggestionValue} writes it
   * @return the proposal, or null when the value cannot be read
   */
  static TranscriptionSpeakerSuggestion toSuggestion(String value) {
    String[] parts = StringUtils.splitPreserveAllTokens(value, '|');
    if (parts == null || parts.length != 5) {
      return null;
    }
    String premiseSpeaker = StringUtils.trimToNull(StringUtils.substringBefore(parts[4], "="));
    String premiseIdentityId = StringUtils.substringAfter(parts[4], "=");
    if (premiseSpeaker != null && !StringUtils.isNumeric(premiseIdentityId)) {
      return null;
    }
    String speaker = StringUtils.substringBefore(parts[0], "=");
    String identityId = StringUtils.substringAfter(parts[0], "=");
    if (StringUtils.isBlank(speaker) || !StringUtils.isNumeric(identityId)) {
      return null;
    }
    List<Integer> evidence = new ArrayList<>();
    for (String index : StringUtils.split(parts[3], ',')) {
      if (!StringUtils.isNumeric(index)) {
        return null;
      }
      evidence.add(Integer.valueOf(index));
    }
    return new TranscriptionSpeakerSuggestion(speaker,
                                              Long.parseLong(identityId),
                                              SUGGESTION_STRONG.equals(parts[1]),
                                              SUGGESTION_AUTO.equals(parts[2]),
                                              evidence,
                                              premiseSpeaker,
                                              premiseSpeaker == null ? null : Long.valueOf(premiseIdentityId));
  }

  /**
   * The media file a transcription read or write of the platform's own
   * background work is about, in a system session: no user is behind the call,
   * so a file in the trash is missing, as it is for a user who is not a platform
   * administrator. A call made for a user takes
   * {@link #getTranscribedNode(Session, String, Identity)}.
   *
   * @param session the session to read it with
   * @param documentId the file's UUID
   * @return the file's node
   * @throws ObjectNotFoundException when the file does not exist or is in the
   *           trash
   */
  private Node getTranscribedNodeAsSystem(Session session, String documentId) throws ObjectNotFoundException {
    return requireTranscribedNode(getNodeOutsideTrash(session, documentId), documentId);
  }

  /**
   * The media file a transcription read or write for a user is about, a file
   * in the trash being missing for a user who is not a platform administrator.
   *
   * @param session the session to read it with, whose rights apply
   * @param documentId the file's UUID
   * @param identity the user reading it
   * @return the file's node
   * @throws ObjectNotFoundException when the file does not exist, the session
   *           cannot see it or it is in the trash and the user is not a platform
   *           administrator
   */
  private Node getTranscribedNode(Session session, String documentId, Identity identity) throws ObjectNotFoundException {
    return requireTranscribedNode(getUserNodeByIdentifier(session, documentId, identity), documentId);
  }

  private Node requireTranscribedNode(Node node, String documentId) throws ObjectNotFoundException {
    if (node == null) {
      throw new ObjectNotFoundException("File with id '%s' wasn't found".formatted(documentId));
    }
    return node;
  }

  /**
   * Reads the transcription state stored on a file. A file holding a non-empty
   * transcript but no state, transcribed before the state existed, reads as
   * done; the empty placeholder an earlier version wrote reads as never
   * transcribed.
   *
   * @param node the file
   * @return the state
   * @throws RepositoryException when the file cannot be read
   */
  private TranscriptionState toTranscriptionState(Node node) throws RepositoryException {
    boolean media = isMediaFile(node);
    if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)) {
      return TranscriptionState.builder()
                               .status(toTranscriptionStatus(getStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS)))
                               .progress(getStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_PROGRESS))
                               .error(getStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_ERROR))
                               .language(getStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_LANGUAGE))
                               .durationSeconds(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_DURATION) ?
                                                                                                             node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_DURATION)
                                                                                                                 .getLong() :
                                                                                                             null)
                               .updated(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED) ?
                                                                                                    node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED)
                                                                                                        .getDate()
                                                                                                        .getTimeInMillis() :
                                                                                                    null)
                               .hasSegments(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS))
                               .hasChapters(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS))
                               .media(media)
                               .build();
    } else if (node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION)
               && node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION)
               && node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION).getLength() > 0) {
      return TranscriptionState.builder().status(TranscriptionStatus.DONE).media(media).build();
    } else {
      return TranscriptionState.builder().media(media).build();
    }
  }

  /**
   * Writes every field of a transcription state on a file, removing those that
   * are null, and sets its update time to now. The caller saves the session.
   *
   * @param node the file
   * @param state the state to write
   * @throws RepositoryException when the file cannot be written
   */
  private void writeTranscriptionState(Node node, TranscriptionState state) throws RepositoryException {
    if (!node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)) {
      node.addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_STATE);
    }
    node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, state.status() == null ? null : state.status().name());
    node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_PROGRESS, state.progress());
    node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_ERROR, state.error());
    node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_LANGUAGE, state.language());
    if (state.durationSeconds() == null) {
      if (node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_DURATION)) {
        node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_DURATION).remove();
      }
    } else {
      node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_DURATION, state.durationSeconds().longValue());
    }
    node.setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED, Calendar.getInstance());
  }

  /**
   * Tells whether a node is an audio or a video file, the only files that can
   * be transcribed.
   *
   * @param node the node
   * @return true for an nt:file whose content has an audio or video type
   * @throws RepositoryException when the node cannot be read
   */
  private boolean isMediaFile(Node node) throws RepositoryException {
    if (!node.isNodeType(NodeTypeConstants.NT_FILE) || !node.hasNode(NodeTypeConstants.JCR_CONTENT)) {
      return false;
    }
    Node content = node.getNode(NodeTypeConstants.JCR_CONTENT);
    String mimeType = content.hasProperty(NodeTypeConstants.JCR_MIME_TYPE) ?
                                                                            content.getProperty(NodeTypeConstants.JCR_MIME_TYPE)
                                                                                   .getString() :
                                                                            null;
    return StringUtils.startsWithAny(mimeType, "audio/", "video/");
  }

  /**
   * Reads a string property of a node.
   *
   * @param node the node
   * @param name the property's name
   * @return its value, or null when the node does not have it
   * @throws RepositoryException when the node cannot be read
   */
  private String getStringProperty(Node node, String name) throws RepositoryException {
    return node.hasProperty(name) ? node.getProperty(name).getString() : null;
  }

  /**
   * Reads a stored transcription status.
   *
   * @param value the stored value
   * @return the status, or null when the value is blank or unknown
   */
  private TranscriptionStatus toTranscriptionStatus(String value) {
    try {
      return StringUtils.isBlank(value) ? null : TranscriptionStatus.valueOf(value);
    } catch (IllegalArgumentException e) {
      LOG.debug("Unknown transcription status {}", value, e);
      return null;
    }
  }

  /**
   * Answers the node a reference names, read through the system session once
   * the reading session reads it; null when it does not exist or the reading
   * session cannot read it, both answered alike.
   */
  private Node getReadNode(Session readingSession, Session systemSession, String documentId) throws RepositoryException {
    try {
      Node read = ((ExtendedSession) readingSession).getNodeByIdentifier(documentId);
      return readsDocument(readingSession, read) ? ((ExtendedSession) systemSession).getNodeByIdentifier(documentId) : null;
    } catch (ItemNotFoundException | PathNotFoundException | AccessDeniedException e) {
      return null;
    }
  }

  /**
   * Answers the item at a path, read through the system session once the
   * reading session reads it; null when it does not exist, or when the
   * reading session cannot read it, both answered alike. A path the reading
   * session does not find as written, or that crosses a property, which the
   * engine tells before any read check, is resolved as ecms resolves the
   * paths an activity names when it shows or files their documents (through
   * a folder shortcut, with escaped characters or an escaped quote): the node
   * found is the one decided, once the reading session reads it. Unlike
   * Session#itemExists, which answers false on any failure, a
   * repository failure of the read as written is thrown, and so is a path the
   * repository cannot parse, or an item whose stored data no longer matches
   * its node types, which the engine builds before its read check.
   */
  private Item getReadItem(Session readingSession, Session systemSession, String path) throws RepositoryException {
    try {
      Item read = readingSession.getItem(path);
      return readsDocument(readingSession, read) ? systemSession.getItem(path) : null;
    } catch (AccessDeniedException e) {
      return null;
    } catch (PathNotFoundException | org.exoplatform.services.jcr.datamodel.IllegalPathException e) {
      return getResolvedNode(readingSession, systemSession, path);
    }
  }

  /**
   * Answers the node ecms finds at a path, resolved through the system
   * session, a shortcut's target included, then read through the system
   * session by its identifier once the reading session reads it; null when
   * ecms finds nothing there, finds no node, or the reading session cannot
   * read the node found. A shortcut's target is read through a system
   * session, ecms' LinkManager taking the thread's system session provider
   * (creating one, left to the thread's request filter, when the thread holds
   * none), never through the thread's user session provider, which ecms reads
   * it with otherwise and which may be empty or another user's: so a node
   * reached through a shortcut the reading session cannot follow is still
   * decided when that session reads it.
   */
  private Node getResolvedNode(Session readingSession, Session systemSession, String path) throws RepositoryException {
    Item resolved;
    try {
      resolved = getNodeFinder().getItemTarget(systemSession, path, false, true);
    } catch (PathNotFoundException e) {
      return null;
    }
    if (resolved == null || !resolved.isNode()) {
      return null;
    }
    return getReadNode(readingSession, systemSession, ((ExtendedNode) resolved).getIdentifier());
  }

  /**
   * Tells whether the reading session reads the document an item it read
   * stands for. Every session reads a version, so a version, or its frozen
   * node, is read when the file it versions is, as the storage tells a version
   * elsewhere. A history's root version versions no content: it has no frozen
   * node, whose read throws PathNotFoundException, so it stands for none.
   */
  private boolean readsDocument(Session readingSession, Item item) throws RepositoryException {
    if (!item.isNode()) {
      return true;
    }
    Node node = (Node) item;
    if (node.isNodeType(NodeTypeConstants.NT_VERSION)) {
      node = node.getNode(NodeTypeConstants.JCR_FROZEN_NODE);
    }
    if (!node.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)) {
      return true;
    }
    try {
      readingSession.getNodeByUUID(node.getProperty(NodeTypeConstants.JCR_FROZEN_UUID).getString());
      return true;
    } catch (ItemNotFoundException | AccessDeniedException e) {
      return false;
    }
  }

  private void addKeptInsideDocument(List<KeptInsideDocument> documents,
                                     String reference,
                                     Node node,
                                     DocumentSpaceGuard guard,
                                     Map<Long, Boolean> decided) throws RepositoryException {
    // the guard reads a version by its frozen node, as getDocumentSpace hands it
    Node document = node.isNodeType(NodeTypeConstants.NT_VERSION) ? node.getNode(NodeTypeConstants.JCR_FROZEN_NODE) : node;
    Space space = guard.getKeptInsideSpace(document, decided);
    if (space != null) {
      documents.add(new KeptInsideDocument(reference, guard.getDocumentIdentifier(node), space.getSpaceId()));
    }
  }

}
