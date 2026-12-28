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
package org.exoplatform.documents.storage.jcr.util;

import static org.exoplatform.documents.storage.jcr.util.NodeTypeConstants.DOCUMENT_CATEGORY_IDS;
import static org.exoplatform.documents.storage.jcr.util.NodeTypeConstants.EXO_DATE_MODIFIED;
import static org.exoplatform.documents.storage.jcr.util.NodeTypeConstants.EXO_LAST_MODIFIED_DATE;
import static org.exoplatform.documents.storage.jcr.util.NodeTypeConstants.JCR_CONTENT;
import static org.exoplatform.documents.storage.jcr.util.NodeTypeConstants.JCR_LAST_MODIFIED;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.jcr.*;
import javax.jcr.version.Version;
import javax.jcr.version.VersionHistory;
import javax.jcr.version.VersionIterator;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;

import com.ibm.icu.text.Transliterator;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.commons.utils.HTMLSanitizer;
import org.exoplatform.documents.constant.DocumentSortField;
import org.exoplatform.documents.legacy.search.data.SearchResult;
import org.exoplatform.documents.model.*;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.documents.storage.jcr.model.DownloadBudget;
import org.exoplatform.documents.storage.jcr.search.DocumentFileSearchResult;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessControlEntry;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.RepositoryServiceImpl;
import org.exoplatform.services.jcr.impl.WorkspaceContainer;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.jcr.impl.core.SessionImpl;
import org.exoplatform.services.jcr.util.Text;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.organization.Group;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.service.LinkProvider;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.social.space.security.model.SpaceSecuritySettings;
import io.meeds.social.space.security.service.SpaceSecurityService;

import lombok.SneakyThrows;

public class JCRDocumentsUtil {

  /**
   * The permissions an add to a folder needs, as a session's check takes them:
   * the ones {@link #canAdd} reads on the folder's entries.
   */
  public static final String                   ADD_PERMISSIONS                 = PermissionType.ADD_NODE + "," + PermissionType.SET_PROPERTY;

  /** The decisions of the listing the thread runs, by space and user */
  private static final ThreadLocal<Map<String, Boolean>> ACCESS_DECISIONS = new ThreadLocal<>();

  /**
   * Suffix of the key of a space's "Keep documents inside the space" decision,
   * beside its users' "space id/user name" keys: no user name holds a '#'
   */
  private static final String                           KEPT_INSIDE_DECISION_SUFFIX = "#keptInside";

  private static final Log                              LOG                           =
                                                            ExoLogger.getLogger(JCRDocumentsUtil.class);

  private static final String                           DEFAULT_GROUPS_HOME_PATH      = "/Groups";                             // NOSONAR

  private static final String                           DEFAULT_USERS_HOME_PATH       = "/Users";                              // NOSONAR

  public static final String                            GROUPS_PATH_ALIAS             = "groupsPath";

  public static final String                            USERS_PATH_ALIAS              = "usersPath";

  public static final String                            DOCUMENTS_NODE                = "Documents";

  /** The parent group of every space's group, under which the groups home holds their drives */
  public static final String                            SPACES_GROUP_PATH             = "/spaces";

  private static final String                           JCR_DATASOURCE_NAME           = "jcr";

  public static final String                           USER_PRIVATE_ROOT_NODE           = "Private";

  public static final String                           USER_PUBLIC_ROOT_NODE           = "Public";

  private static final String                          SPACE_PATH_PREFIX = "/Groups/spaces/";

  private static final String                          SPACES_GROUP_PREFIX = "/spaces/";

  private static final Object                          RECYCLE_BIN_FOLDER_LOCK = new Object();

  public static final String MIX_VERSIONABLE  = "mix:versionable";


  protected static final Map<DocumentSortField, String> SORT_FIELDS_ES_CORRESPONDING  = new EnumMap<>(DocumentSortField.class);

  protected static final Map<DocumentSortField, String> SORT_FIELDS_JCR_CORRESPONDING = new EnumMap<>(DocumentSortField.class);
  static {
    SORT_FIELDS_JCR_CORRESPONDING.put(DocumentSortField.NAME, NodeTypeConstants.EXO_TITLE);
    SORT_FIELDS_JCR_CORRESPONDING.put(DocumentSortField.CREATED_DATE, NodeTypeConstants.EXO_DATE_CREATED);
    SORT_FIELDS_JCR_CORRESPONDING.put(DocumentSortField.MODIFIED_DATE, NodeTypeConstants.EXO_DATE_MODIFIED);

    SORT_FIELDS_ES_CORRESPONDING.put(DocumentSortField.NAME, "title");
    SORT_FIELDS_ES_CORRESPONDING.put(DocumentSortField.CREATED_DATE, "createdDate");
    SORT_FIELDS_ES_CORRESPONDING.put(DocumentSortField.MODIFIED_DATE, "lastUpdatedDate");
  }

  private static String groupsPath = null;

  private static String usersPath = null;

  private JCRDocumentsUtil() {
    // Utils class, no constructor will be needed
  }

  public static Node getGroupNode(NodeHierarchyCreator nodeHierarchyCreator,
                                  Session session,
                                  String groupId) throws RepositoryException {
    String groupsHomePath = getGroupsPath(nodeHierarchyCreator);
    String groupPath = groupsHomePath + groupId + "/" + DOCUMENTS_NODE; // NOSONAR
    if (session.itemExists(groupPath)) {
      return (Node) session.getItem(groupPath);
    }
    return null;
  }

  public static String getGroupsPath(NodeHierarchyCreator nodeHierarchyCreator) {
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
   * @param nodeHierarchyCreator the service resolving the groups home
   * @param space a space
   * @return the path of the space's drive root, its group's Documents folder
   */
  public static String getSpaceDriveRootPath(NodeHierarchyCreator nodeHierarchyCreator, Space space) {
    return getGroupsPath(nodeHierarchyCreator) + space.getGroupId() + "/" + DOCUMENTS_NODE;
  }

  /**
   * @return the JCR path holding every user's home node, e.g. {@code /Users}.
   */
  public static String getUsersPath() {
    if (usersPath != null) {
      return usersPath;
    }
    NodeHierarchyCreator nodeHierarchyCreator = CommonsUtils.getService(NodeHierarchyCreator.class);
    usersPath = nodeHierarchyCreator == null ? null : nodeHierarchyCreator.getJcrPath(USERS_PATH_ALIAS);
    if (StringUtils.isBlank(usersPath)) {
      usersPath = DEFAULT_USERS_HOME_PATH;
    }
    return usersPath;
  }

  public static List<FileNode> toFileNodes(IdentityManager identityManager,
                                           NodeIterator nodeIterator,
                                           Identity aclIdentity,
                                           Session session,
                                           SpaceService spaceService,
                                           boolean includeHiddenFiles) throws RepositoryException {
    return toFileNodes(identityManager, nodeIterator, aclIdentity, session, spaceService, includeHiddenFiles, null);
  }

  /**
   * Same as
   * {@link #toFileNodes(IdentityManager, NodeIterator, Identity, Session, SpaceService, boolean)},
   * leaving out the shortcuts whose target satisfies {@code skipTarget}, those
   * met inside the folders the shortcuts lead to included.
   *
   * @param skipTarget tests the target of a shortcut, a target it accepts is
   *          neither listed nor entered; null skips none
   */
  public static List<FileNode> toFileNodes(IdentityManager identityManager,
                                           NodeIterator nodeIterator,
                                           Identity aclIdentity,
                                           Session session,
                                           SpaceService spaceService,
                                           boolean includeHiddenFiles,
                                           Predicate<Node> skipTarget) throws RepositoryException {
    try (AccessDecisionScope decisions = openAccessDecisions()) {
      return listFileNodes(identityManager, nodeIterator, aclIdentity, session, spaceService, includeHiddenFiles, skipTarget);
    }
  }

  /**
   * Converts search results to file nodes, in one listing scope
   *
   * @return the file nodes of the results whose node is found, in their order
   */
  public static List<FileNode> toSearchedFileNodes(IdentityManager identityManager,
                                                   Session session,
                                                   Identity aclIdentity,
                                                   Collection<? extends SearchResult> searchResults,
                                                   SpaceService spaceService) {
    try (AccessDecisionScope decisions = openAccessDecisions()) {
      return searchResults.stream()
                          .map(result -> toFileNode(identityManager, session, aclIdentity, result, spaceService))
                          .filter(Objects::nonNull)
                          .collect(Collectors.toList());
    }
  }

  /**
   * Opens the scope of a listing, whose documents decide whether their space
   * lets the user manage their access once per space and user rather than once
   * per document; a scope opened inside another shares its decisions.
   *
   * @return the scope, to close in a try-with-resources statement
   */
  public static AccessDecisionScope openAccessDecisions() {
    if (ACCESS_DECISIONS.get() != null) {
      return () -> {
        // the enclosing scope closes the decisions
      };
    }
    ACCESS_DECISIONS.set(new HashMap<>());
    return ACCESS_DECISIONS::remove;
  }

  private static List<FileNode> listFileNodes(IdentityManager identityManager,
                                              NodeIterator nodeIterator,
                                              Identity aclIdentity,
                                              Session session,
                                              SpaceService spaceService,
                                              boolean includeHiddenFiles,
                                              Predicate<Node> skipTarget) throws RepositoryException {
    List<FileNode> fileNodes = new ArrayList<>();
    JCRDeleteFileStorage jCRDeleteFileStorage =  CommonsUtils.getService(JCRDeleteFileStorage.class);
    Map<String, String> documetsToDelete = jCRDeleteFileStorage.getDocumentsToDelete();
    while (nodeIterator.hasNext()) {
      String sourceID = "";
      String sourceMimeType = "";
      Node node = nodeIterator.nextNode();
      // Check if the node is in the queue of documents to be deleted
      if(documetsToDelete.containsKey(((NodeImpl) node).getIdentifier())) continue;
      try {
        Node sourceNode = null;
        if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
          sourceID = node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
          sourceNode = getNodeByIdentifier(session, sourceID);
          if (sourceNode == null || (skipTarget != null && skipTarget.test(sourceNode))) {
            continue;
          }
          if (sourceNode.isNodeType(NodeTypeConstants.NT_FOLDER) || sourceNode.isNodeType(NodeTypeConstants.NT_UNSTRUCTURED)) {
            //if the link is inside its source folder, we ignore its content
            if(node.getPath().contains(sourceNode.getPath())) {
              continue;
            }
            List<FileNode> files = toFileNodes(identityManager,
                                               sourceNode.getNodes(),
                                               aclIdentity,
                                               session,
                                               spaceService,
                                               includeHiddenFiles,
                                               skipTarget);
            if (!files.isEmpty()) {
              fileNodes.addAll(files);
            }
          } else {
            if (sourceNode.isNodeType(NodeTypeConstants.EXO_HIDDENABLE) && !includeHiddenFiles) {
              continue;
            }
            sourceMimeType = getMimeType(sourceNode);
            FileNode fileNode = toFileNode(identityManager, aclIdentity, node, sourceID, spaceService);
            if (StringUtils.isNotBlank(sourceMimeType)) {
              fileNode.setMimeType(sourceMimeType);
            }
            if (StringUtils.isNotBlank(fileNode.getMimeType())) {
              fileNodes.add(fileNode);
            }
          }
        } else {
          if (node.isNodeType(NodeTypeConstants.EXO_HIDDENABLE) && !includeHiddenFiles) {
            continue;
          }
          FileNode fileNode = toFileNode(identityManager, aclIdentity, node, sourceID, spaceService);
          if (StringUtils.isNotBlank(fileNode.getMimeType())) {
            fileNodes.add(fileNode);
          }
        }
      } catch (RepositoryException repositoryException) {
        LOG.warn("Cannot check if the current node is a symlink");
      }
    }
    return fileNodes;
  }

  /**
   * Converts query rows to the folders and files they list, as
   * {@link #toNodesInRowOrder} does, then sorts them, folders first, by the
   * filter's sort field and direction.
   *
   * @param identityManager the identity manager
   * @param session the user's session
   * @param nodeIterator the rows
   * @param aclIdentity the user's identity
   * @param spaceService the space service
   * @param includeHiddenFiles whether hidden children are listed
   * @param filter the filter holding the sort field and direction
   * @return the folders and files, sorted
   */
  public static List<AbstractNode> toNodes(IdentityManager identityManager,
                                           Session session,
                                           NodeIterator nodeIterator,
                                           Identity aclIdentity,
                                           SpaceService spaceService,
                                           boolean includeHiddenFiles,
                                           DocumentFolderFilter filter) {
    List<AbstractNode> fileNodes = toNodesInRowOrder(identityManager,
                                                     session,
                                                     nodeIterator,
                                                     aclIdentity,
                                                     spaceService,
                                                     includeHiddenFiles);
    fileNodes.sort((o1, o2) -> {
      if ((o1.isFolder() && o2.isFolder()) || (!o1.isFolder() && !o2.isFolder())) {
        if (filter.getSortField().equals(DocumentSortField.MODIFIED_DATE)) {
          Date modifiedDateO1 = new Date(o1.getModifiedDate());
          Date modifiedDateO2 = new Date(o2.getModifiedDate());
          if (filter.isAscending()) {
            return modifiedDateO1.compareTo(modifiedDateO2);
          } else {
            return modifiedDateO1.compareTo(modifiedDateO1);
          }
        } else if (filter.getSortField().equals(DocumentSortField.CREATED_DATE)) {
          Date createdDateO1 = new Date(o1.getCreatedDate());
          Date createdDateO2 = new Date(o2.getCreatedDate());
          if (filter.isAscending()) {
            return createdDateO1.compareTo(createdDateO2);
          } else {
            return createdDateO2.compareTo(createdDateO1);
          }
        } else {
          if (filter.isAscending()) {
            return o1.getName().toLowerCase().compareTo(o2.getName().toLowerCase());
          } else {
            return o2.getName().toLowerCase().compareTo(o1.getName().toLowerCase());
          }
        }
      } else if (o1.isFolder()) {
        return -1;
      } else {
        return 1;
      }
    });
    return fileNodes;
  }

  /**
   * Converts the rows of a folder query to the folders and files they list,
   * in the order the rows come in: a shortcut is converted with its target's
   * kind, and a shortcut whose target is gone or can't be read, a hidden child
   * when hidden children are not listed, and a node neither a folder nor a
   * file are left out. A listing paged over the rows of a sorted query keeps
   * that query's order, so that a longer read extends a shorter one.
   *
   * @param identityManager the identity manager
   * @param session the user's session
   * @param nodeIterator the rows
   * @param aclIdentity the user's identity
   * @param spaceService the space service
   * @param includeHiddenFiles whether hidden children are listed
   * @return the folders and files, in the rows' order
   */
  public static List<AbstractNode> toNodesInRowOrder(IdentityManager identityManager,
                                                     Session session,
                                                     NodeIterator nodeIterator,
                                                     Identity aclIdentity,
                                                     SpaceService spaceService,
                                                     boolean includeHiddenFiles) {
    return toNodesInRowOrder(identityManager, session, nodeIterator, aclIdentity, spaceService, includeHiddenFiles, null);
  }

  /**
   * Same as
   * {@link #toNodesInRowOrder(IdentityManager, Session, NodeIterator, Identity, SpaceService, boolean)},
   * leaving out the shortcuts whose target satisfies {@code skipTarget}, as it
   * leaves out one whose target is gone.
   *
   * @param skipTarget tests the target of a shortcut, a target it accepts is not
   *          listed; null skips none
   */
  public static List<AbstractNode> toNodesInRowOrder(IdentityManager identityManager,
                                                     Session session,
                                                     NodeIterator nodeIterator,
                                                     Identity aclIdentity,
                                                     SpaceService spaceService,
                                                     boolean includeHiddenFiles,
                                                     Predicate<Node> skipTarget) {
    List<AbstractNode> fileNodes = new ArrayList<>();
    try (AccessDecisionScope decisions = openAccessDecisions()) {
      while (nodeIterator.hasNext()) {
        Node node = nodeIterator.nextNode();
        String sourceID = "";
        Node sourceNode = node;
        try {
          if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
            sourceID = node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
            sourceNode = getNodeByIdentifier(session, sourceID);
            if (sourceNode == null || (skipTarget != null && skipTarget.test(sourceNode))) {
              continue;
            }
          }
          if ((sourceNode.isNodeType(NodeTypeConstants.NT_FOLDER) || sourceNode.isNodeType(NodeTypeConstants.NT_UNSTRUCTURED))
              && (!node.isNodeType(NodeTypeConstants.EXO_HIDDENABLE) || includeHiddenFiles)) {
            FolderNode folderNode = toFolderNode(identityManager, aclIdentity, node, sourceID, spaceService);
            fileNodes.add(folderNode);
          }
          if ((sourceNode.isNodeType(NodeTypeConstants.NT_FILE))
              && (!node.isNodeType(NodeTypeConstants.EXO_HIDDENABLE) || includeHiddenFiles)) {
            FileNode fileNode = toFileNode(identityManager, aclIdentity, node, sourceID, spaceService);
            fileNode.setMimeType(getMimeType(sourceNode));
            fileNodes.add(fileNode);
          }
        } catch (RepositoryException e) {
          LOG.warn("Error getting Folder Node for search result with path {}", node, e);
        }
      }
    }
    return fileNodes;
  }

  public static FolderNode toFolderNode(IdentityManager identityManager,
                                 Identity aclIdentity,
                                 Node node,
                                 String sourceID,
                                 SpaceService spaceService) {
    try {
      if (node == null) {
        return null;
      }
      FolderNode folderNode = new FolderNode();
      if(StringUtils.isNotBlank(sourceID)){
        folderNode.setSourceID(sourceID);
      }
      folderNode.setDatasource(JCR_DATASOURCE_NAME);
      folderNode.setPath(node.getPath());
      folderNode.setCloudDriveFolder(node.hasProperty("ecd:connected"));

      retrieveFileProperties(identityManager, node, aclIdentity, folderNode, spaceService);

      return folderNode;
    } catch (Exception e) {
      try {
        LOG.warn("Error computing Folder Node for search result with path {}", node.getPath(), e);
      } catch (Exception e1) {
        LOG.warn("Error computing Folder Node for search result with path {}", node, e);
      }
      return null;
    }
  }

  public static FileNode toFileNode(IdentityManager identityManager,
                                    Session session,
                                    Identity aclIdentity,
                                    SearchResult searchResult,
                                    SpaceService spaceService) {
    DocumentFileSearchResult fileSearchResult = (DocumentFileSearchResult) searchResult;
    try {
      FileNode fileNode = new FileNode();
      Node node = getNode(session, fileNode, fileSearchResult);
      if (node == null) {
        return null;
      } else {
        toFileNode(identityManager, aclIdentity, node, fileNode, spaceService);
        return fileNode;
      }
    } catch (Exception e) {
      LOG.warn("Error computing File Node for search result with id {}", fileSearchResult.getId(), e);
      return null;
    }
  }

  public static FileNode toFileNode(IdentityManager identityManager,
                                    Identity aclIdentity,
                                    Node node,
                                    String sourceID,
                                    SpaceService spaceService) {
    if (node == null) {
      return null;
    }
    FileNode fileNode = new FileNode();
    if(StringUtils.isNotBlank(sourceID)){
      fileNode.setSourceID(sourceID);
    }

    toFileNode(identityManager, aclIdentity, node, fileNode , spaceService);
    return fileNode;
  }
  
  public static void toFileNode(IdentityManager identityManager,
                                Identity aclIdentity,
                                Node node,
                                FileNode fileNode,
                                SpaceService spaceService) {
    try {
      fileNode.setDatasource(JCR_DATASOURCE_NAME);
      fileNode.setCloudDriveFile(node.hasProperty("ecd:driveUUID"));
      retrieveFileProperties(identityManager, node, aclIdentity, fileNode, spaceService);
      if (node.isNodeType(NodeTypeConstants.NT_RESOURCE)) {
        retrieveFileContentProperties(node, fileNode);
      } else if (node.isNodeType(NodeTypeConstants.NT_FILE)) {
        Node content = node.getNode(NodeTypeConstants.JCR_CONTENT);
        retrieveFileContentProperties(content, fileNode);
      } else if (node.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)) {
        if (node.hasNode(NodeTypeConstants.JCR_CONTENT)) {
          Node content = node.getNode(NodeTypeConstants.JCR_CONTENT);
          retrieveFileContentProperties(content, fileNode);
        }
      } else if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        if (StringUtils.isEmpty(fileNode.getSourceID())) {
          String sourceID = node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
          fileNode.setSourceID(sourceID);
        }
        Node source = getNodeByIdentifier(node.getSession(), fileNode.getSourceID());
        if (source != null) {
          if (source.hasNode(NodeTypeConstants.JCR_CONTENT)) {
            Node content = source.getNode(NodeTypeConstants.JCR_CONTENT);
            retrieveFileContentProperties(content, fileNode);
          }
        }
      }
      retrieveViewsProperty(node, fileNode);
      retrieveCategoryIdsProperty(node, fileNode);
    } catch (Exception e) {
      try {
        LOG.warn("Error computing File Node for search result with path {}", node.getPath(), e);
      } catch (Exception e1) {
        LOG.warn("Error computing File Node for search result with path {}", node, e);
      }
    }
  }
  
  private static void retrieveViewsProperty(Node node, FileNode fileNode) throws RepositoryException {
    long views = 0L;
    if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
      node = getNodeByIdentifier(node.getSession(), fileNode.getSourceID());
    }
    if (node != null && node.hasProperty(NodeTypeConstants.DOCUMENT_VIEWS_PROPERTY)) {
      views = node.getProperty(NodeTypeConstants.DOCUMENT_VIEWS_PROPERTY).getLong();
    }
    fileNode.setViews(views);
  }

  private static void retrieveCategoryIdsProperty(Node node, FileNode fileNode) throws RepositoryException {
    List<Long> idsList = new ArrayList<>();
    if (node != null && node.hasProperty(NodeTypeConstants.DOCUMENT_CATEGORY_IDS)) {
      Value[] categoryIds = node.getProperty(DOCUMENT_CATEGORY_IDS).getValues();
      idsList = Arrays.stream(categoryIds).map(v -> {
        try {
          return v.getLong();
        } catch (RepositoryException e) {
          return null;
        }
      }).filter(Objects::nonNull).collect(Collectors.toList());
    }
    fileNode.setCategoryIds(idsList);
  }

  public static Node getNode(Session session,
                             FileNode fileNode,
                             DocumentFileSearchResult fileSearchResult) throws RepositoryException {
    Node node = getNodeByIdentifier(session, fileSearchResult.getId());
    if (node == null) {
      node = getNodeByPath(session, fileSearchResult.getNodePath());
    }
    if (node == null) {
      return null;
    }
    if (node.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)) {
      String originalNodeId = node.getProperty(NodeTypeConstants.JCR_FROZEN_UUID).getString();
      fileNode.setVersionnedFileId(originalNodeId);
    }
    if (node.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)) {
      String targetNodeId = node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
      fileNode.setLinkedFileId(targetNodeId);
      return getNodeByIdentifier(session, targetNodeId);
    }
    return node;
  }

  public static void retrieveFileProperties(IdentityManager identityManager,
                                            Node node,
                                            Identity aclIdentity,
                                            AbstractNode documentNode,
                                            SpaceService spaceService) throws RepositoryException {
    documentNode.setId(((NodeImpl) node).getIdentifier());
    documentNode.setPath(node.getPath());
    if (node.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)) {
      documentNode.setVersion(true);
    }

    try {
      Node parent = node.getParent();
      if(parent != null){
        documentNode.setParentFolderId(((NodeImpl) parent).getIdentifier());
      }
    } catch (RepositoryException repositoryException) {
      //Do noting, it means that the current user don't have access to the parent node
    }

    Node versionNode = node;
    if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
      Node sourceNode = getNodeByIdentifier(node.getSession(), documentNode.getSourceID());
      if (sourceNode != null) {
        versionNode = sourceNode;
      }
    }
    if (node.isNodeType(NodeTypeConstants.EXO_HIDDENABLE)) {
      documentNode.setHidden(true);
    } else {
      documentNode.setHidden(false);
    }
    if (versionNode.isNodeType(NodeTypeConstants.MIX_VERSIONABLE) && versionNode.getBaseVersion() != null) {
      documentNode.setVersionable(true);
      Version version = versionNode.getBaseVersion();
      if (StringUtils.isNumeric(version.getName())) {
        documentNode.setVersionNumber(version.getName());
      }
    }

    documentNode.setName(getTitle(node));
    if (node.hasProperty(NodeTypeConstants.EXO_DATE_CREATED)) {
      long createdDate = node.getProperty(NodeTypeConstants.EXO_DATE_CREATED)
                             .getDate()
                             .getTimeInMillis();
      documentNode.setCreatedDate(createdDate);
    }
    if (node.hasProperty(NodeTypeConstants.EXO_OWNER)) {
      String owner = node.getProperty(NodeTypeConstants.EXO_OWNER).getString();
      documentNode.setCreatorUserName(owner);
      documentNode.setCreatorId(getUserIdentityId(identityManager, owner));
    }
    long lastModifiedDate = getLastModifiedDate(Objects.requireNonNullElse(versionNode, node));
    documentNode.setModifiedDate(lastModifiedDate == 0l ? documentNode.getCreatedDate() : lastModifiedDate);
    String modifierUsername = getLastModifier(Objects.requireNonNullElse(versionNode, node));
    documentNode.setModifierId(modifierUsername == null ? documentNode.getCreatorId() : getUserIdentityId(identityManager, modifierUsername));
    if (node.hasProperty(NodeTypeConstants.DC_DESCRIPTION)) {
      try {
        documentNode.setDescription(node.getProperty(NodeTypeConstants.DC_DESCRIPTION).getString());
      } catch (ValueFormatException e) {
        Value[] descriptionValues = node.getProperty(NodeTypeConstants.DC_DESCRIPTION).getValues();
        if(descriptionValues != null && descriptionValues.length > 0) {
          documentNode.setDescription(descriptionValues[0].getString());
        }
      }
    }
    if (node.isNodeType(NodeTypeConstants.DC_DESCRIPTION)) {
      documentNode.setDescription(node.getProperty(NodeTypeConstants.DC_DESCRIPTION).getString());
    }
    if (aclIdentity != null) {
      computeDocumentAcl(node, documentNode, aclIdentity,identityManager, spaceService);
    }
  }

  public static void retrieveFileContentProperties(Node content, FileNode fileNode) throws RepositoryException {
    if (content.hasProperty(NodeTypeConstants.DC_DESCRIPTION)
        && content.getProperty(NodeTypeConstants.DC_DESCRIPTION).getValues().length > 0) {
      String description = HTMLSanitizer.sanitize(content.getProperty(NodeTypeConstants.DC_DESCRIPTION).getValues()[0].getString());
      fileNode.setDescription(description);
    }
    if (content.hasProperty(NodeTypeConstants.JCR_MIME_TYPE)) {
      fileNode.setMimeType(content.getProperty(NodeTypeConstants.JCR_MIME_TYPE).getString());
    } else if (content.hasProperty("jcr:frozenPrimaryType") && content.getProperty("jcr:frozenPrimaryType").getString().equals(NodeTypeConstants.NT_RESOURCE)) {
      if (content.hasProperty(NodeTypeConstants.JCR_MIME_TYPE)) {
        fileNode.setMimeType(content.getProperty(NodeTypeConstants.JCR_MIME_TYPE).getString());
      }
    }
    if (content.hasProperty(NodeTypeConstants.JCR_DATA)) {
      long fileSize = content.getProperty(NodeTypeConstants.JCR_DATA).getLength();
      fileNode.setSize(fileSize);

      boolean computeVersionSize = Boolean.parseBoolean(System.getProperty("documents.content.compute.version.size","true"));

      if (computeVersionSize) {
        long versionsFileSize = computeVersionsSize(content.getParent());
        fileNode.setSizeWithVersions(fileSize+versionsFileSize);
      } else {
        fileNode.setSizeWithVersions(fileSize);
      }

    }
  }

  public static long getLastModifiedDate(Node node) throws RepositoryException { // NOSONAR
    Calendar modifiedCalendar = Stream.of("jcr:content/jcr:lastModified",
                                          "jcr:content/exo:dateModified",
                                          "jcr:content/exo:lastModifiedDate",
                                          "jcr:lastModified",
                                          "exo:dateModified",
                                          "exo:lastModifiedDate")
                                      .filter(p -> hasProperty(node, p))
                                      .map(p -> getPropertyDate(node, p))
                                      .findFirst()
                                      .orElse(null);
    return modifiedCalendar == null ? 0l : modifiedCalendar.getTimeInMillis();
  }

  public static String getLastModifierOrCreator(Node node) throws RepositoryException {
    String lastModifier = getLastModifier(node);
    if (lastModifier != null) {
      return lastModifier;
    } else if (node.hasProperty(NodeTypeConstants.EXO_OWNER)) {
      return node.getProperty(NodeTypeConstants.EXO_OWNER).getString();
    } else {
      return null;
    }
  }

  public static String getLastModifier(Node node) throws RepositoryException {
    if (node.hasProperty(NodeTypeConstants.EXO_LAST_MODIFIER)) {
      return node.getProperty(NodeTypeConstants.EXO_LAST_MODIFIER).getString();
    } else {
      return null;
    }
  }

  public static long computeVersionsSize(Node node) {
    long versionSize=0;
    try {
      if (node.isNodeType(MIX_VERSIONABLE)) {
        VersionHistory versionHistory = node.getVersionHistory();
        VersionIterator iterator = versionHistory.getAllVersions();
        while (iterator.hasNext()) {
          Version version = iterator.nextVersion();
          try {
            if (version.hasNode("jcr:frozenNode")) {
              Node frozen = version.getNode("jcr:frozenNode");
              if (frozen.hasNode("jcr:content")) {
                long currentVersionSize = frozen.getNode("jcr:content").getProperty("jcr:data").getLength();
                versionSize += currentVersionSize;
              }
            }
          } catch (Exception e) {
            LOG.error("Unable to read version {}", version.getPath(), e);
          }
        }
      }
    }catch (Exception e) {
      versionSize=0;
    }
    return versionSize;
  }

  /**
   * Computes the user's rights on a listed node, as the repository grants
   * them: an entry matches the user as {@link #matchesAclEntry} matches it,
   * and the node's owner holds every right on a node in their own personal
   * folder ({@link #isOwnerInOwnPersonalFolder}), but on a shortcut, which
   * keeps what its entries give. canEdit counts
   * set_property, canDelete remove, canAdd the add right of
   * {@link #canAdd}; parentCanAdd is the add right on the node's parent
   * folder, false when the user may not read it.
   */
  public static void computeDocumentAcl(Node node, AbstractNode documentNode, Identity aclIdentity, IdentityManager identityManager, SpaceService spaceService) throws RepositoryException {
    boolean canEdit = false;
    boolean canDelete = false;
    boolean isPublic = false;
    List<PermissionEntry> permissions = new ArrayList<>();
    String userId = aclIdentity.getUserId();
    ExtendedNode extendedNode = (ExtendedNode) node;
    List<AccessControlEntry> permsList = extendedNode.getACL().getPermissionEntries();
    for (AccessControlEntry accessControlEntry : permsList) {
      String nodeAclIdentity = accessControlEntry.getIdentity();
      MembershipEntry membershipEntry = accessControlEntry.getMembershipEntry();
      isPublic = isPublic || StringUtils.equals(IdentityConstants.ANY, nodeAclIdentity);
      if (matchesAclEntry(nodeAclIdentity, aclIdentity)) {
        canEdit = canEdit || accessControlEntry.getPermission().contains(PermissionType.SET_PROPERTY);
        canDelete = canDelete || accessControlEntry.getPermission().contains(PermissionType.REMOVE);
      }
      if(membershipEntry!=null && StringUtils.isNotEmpty(membershipEntry.getGroup())){
        Space space = spaceService.getSpaceByGroupId(membershipEntry.getGroup());
        if(space!=null){
          org.exoplatform.social.core.identity.model.Identity identity = identityManager.getOrCreateSpaceIdentity(space.getPrettyName());
          if(identity!=null){
            permissions.add(new PermissionEntry(identity, accessControlEntry.getPermission(),getPermissionRole(accessControlEntry.getMembershipEntry().getMembershipType())));
          }
        } else if (groupToIdentity(membershipEntry.getGroup()) != null) {
          UserACL userACL = CommonsUtils.getService(UserACL.class);
          if (membershipEntry.getGroup().equals(userACL.getAdminGroups()) && !aclIdentity.isMemberOf(membershipEntry)) {
            continue;
          }
          permissions.add(new PermissionEntry(groupToIdentity(membershipEntry.getGroup()), accessControlEntry.getPermission(),PermissionRole.ALL.name()));
        }
      } else{
        org.exoplatform.social.core.identity.model.Identity identity = identityManager.getOrCreateUserIdentity(nodeAclIdentity);
        if(identity!=null){
          permissions.add(new PermissionEntry(identity, accessControlEntry.getPermission(),PermissionRole.ALL.name()));
        }
      }

    }
    // A shortcut's owner is whoever created it: its rights are its entries', copied from its target
    boolean owner = isOwnerInOwnPersonalFolder(node, userId) && !node.isNodeType(NodeTypeConstants.EXO_SYMLINK);
    canEdit = canEdit || owner;
    // Owning the containing space outranks a node's own ACL for delete purposes — see
    // isInUserPrivateSpace.
    canDelete = canDelete || owner || isInUserPrivateSpace(node, userId);
    NodePermission nodePermission = new NodePermission(true, canEdit, canDelete, isPublic, permissions, null, null, null);
    nodePermission.setCanAdd(canAdd(node, aclIdentity));
    nodePermission.setParentCanAdd(canAddToParent(node, aclIdentity));
    nodePermission.setInCreatorPersonalDrive(node.hasProperty(NodeTypeConstants.EXO_OWNER)
        && isInOwnPersonalDrive(node, node.getProperty(NodeTypeConstants.EXO_OWNER).getString()));
    setAccessManagementFlags(node, nodePermission, canEdit, userId);
    documentNode.setAcl(nodePermission);
  }

  /**
   * Whether an access list entry grants its permission to the user, as the
   * repository matches it (AccessManager#isPermissionMatch): the entry
   * {@code any}, an entry naming the user, or a membership the user holds.
   *
   * @param entryIdentity the identity of the entry
   * @param identity the user
   * @return true when the entry applies to the user
   */
  public static boolean matchesAclEntry(String entryIdentity, Identity identity) {
    if (entryIdentity == null || identity == null) {
      return false;
    }
    if (IdentityConstants.ANY.equals(entryIdentity)) {
      return true;
    }
    if (entryIdentity.indexOf(':') < 0) {
      return entryIdentity.equals(identity.getUserId());
    }
    MembershipEntry membershipEntry = MembershipEntry.parse(entryIdentity);
    return membershipEntry != null && identity.isMemberOf(membershipEntry);
  }

  /**
   * Whether the user is the node's owner on a node of their own personal
   * folder, where the repository grants its owner every right (D-33): the
   * owner its access list carries is the user, and the node lies in the
   * user's personal folder as the access manager of its session tests it
   * ({@code AccessManager#isInOwnPersonalFolder}). Outside that folder, the
   * owner has only what the entries give them.
   *
   * @param node the node
   * @param userId the user, compared case-sensitively
   * @return false when the user id is blank or the node's session exposes no
   *         access manager
   * @throws RepositoryException when the node's path or access list cannot be
   *           read
   */
  public static boolean isOwnerInOwnPersonalFolder(Node node, String userId) throws RepositoryException {
    if (node == null || StringUtils.isBlank(userId) || !(node.getSession() instanceof SessionImpl session)) {
      return false;
    }
    return userId.equals(((ExtendedNode) node).getACL().getOwner())
        && session.getAccessManager().isInOwnPersonalFolder(node.getPath(), userId);
  }

  /**
   * Whether the user may add to the node (D-37): it is a folder
   * ({@link #isFolder}: a file, whatever its mixins, and a folder shortcut are
   * not), and the entries matching the user grant add_node and set_property,
   * each from any of them, as the repository requires every permission an add
   * needs and finds each one on any entry; or the user owns it in their own
   * personal folder ({@link #isOwnerInOwnPersonalFolder}).
   *
   * @param node the node, null for none
   * @param identity the user
   * @return true when the user may add to it
   * @throws RepositoryException when the node's access list or type cannot be
   *           read
   */
  public static boolean canAdd(Node node, Identity identity) throws RepositoryException {
    if (node == null || identity == null) {
      return false;
    }
    boolean canAddNode = false;
    boolean canSetProperty = false;
    for (AccessControlEntry accessControlEntry : ((ExtendedNode) node).getACL().getPermissionEntries()) {
      if (matchesAclEntry(accessControlEntry.getIdentity(), identity)) {
        canAddNode = canAddNode || accessControlEntry.getPermission().contains(PermissionType.ADD_NODE);
        canSetProperty = canSetProperty || accessControlEntry.getPermission().contains(PermissionType.SET_PROPERTY);
      }
    }
    return (canAddNode && canSetProperty || isOwnerInOwnPersonalFolder(node, identity.getUserId())) && isFolder(node);
  }

  /**
   * The add right on the node's parent folder, where a duplicate of the node
   * is written. A parent the user may not read, as a timeline or a filtered
   * view can list a document of, gives false.
   */
  private static boolean canAddToParent(Node node, Identity identity) {
    try {
      return canAdd(node.getParent(), identity);
    } catch (RepositoryException e) {
      LOG.debug("A parent folder that {} cannot read gives no add right on it", identity.getUserId(), e);
      return false;
    }
  }

  /**
   * Sets the pretty name of the space holding the node (a link's target's),
   * then whether that space lets the user change its access list and whether
   * it keeps its documents inside, both decided for display on the space's
   * cached settings, once per space in a listing: a refusal of a change itself
   * reads the committed ones. A space that cannot be resolved, or whose
   * settings cannot be read, is shown as refusing both; in the second case its
   * name is kept.
   */
  private static void setAccessManagementFlags(Node node, NodePermission nodePermission, boolean canEdit, String username) {
    try {
      Space space = DocumentSpaceGuard.getInstance().getDocumentSpace(node);
      if (space == null) {
        nodePermission.setCanManageAccess(canEdit);
        return;
      }
      nodePermission.setSpacePrettyName(space.getPrettyName());
      Map<String, Boolean> decisions = ACCESS_DECISIONS.get();
      String accessDecisionKey = space.getId() + "/" + username;
      String keptInsideDecisionKey = space.getId() + KEPT_INSIDE_DECISION_SUFFIX;
      Boolean canManageAccess = decisions == null ? null : decisions.get(accessDecisionKey);
      Boolean keptInside = decisions == null ? null : decisions.get(keptInsideDecisionKey);
      if (canManageAccess == null || keptInside == null) {
        SpaceSecurityService spaceSecurityService = CommonsUtils.getService(SpaceSecurityService.class);
        SpaceSecuritySettings settings = spaceSecurityService.getDisplaySettings(space);
        canManageAccess = spaceSecurityService.canManageDocumentsAccess(space, settings, username);
        keptInside = spaceSecurityService.isDocumentsKeptInside(settings);
        if (decisions != null) {
          decisions.put(accessDecisionKey, canManageAccess);
          decisions.put(keptInsideDecisionKey, keptInside);
        }
      }
      nodePermission.setCanManageAccess(canEdit && canManageAccess);
      nodePermission.setKeptInsideSpace(keptInside);
    } catch (Exception e) {
      LOG.debug("Access management of node {} could not be decided: shown as refused", node, e);
      nodePermission.setCanManageAccess(false);
      nodePermission.setKeptInsideSpace(true);
    }
  }

  private static String getPermissionRole (String membershipType){
    if(membershipType.equals("manager") || membershipType.equals("redactor") || membershipType.equals("publisher") ){
      return PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name();
    }
    return PermissionRole.ALL.name();
  }

  public static Node getNodeByIdentifier(Session session, String nodeId) {
    try {
      return ((ExtendedSession) session).getNodeByIdentifier(nodeId);
    } catch (PathNotFoundException e) {
      LOG.info("Node with identifier {} is not found. Ignore search result.", nodeId);
    } catch (RepositoryException e) {
      LOG.debug("Error retrieving node with identifier {}. Will attempt to retrieve it by path", nodeId, e);
    }
    return null;
  }

  public static Node getNodeById(Session session, String nodeId) {
    return getNodeByIdentifier(session, nodeId);
  }

  public static Node getNodeByPath(Session session, String nodePath) {
    try {
      if (StringUtils.isNotBlank(nodePath) && session.itemExists(nodePath)) {
        return (Node) session.getItem(nodePath);
      }
    } catch (PathNotFoundException e) {
      LOG.info("Node with path {} is not found. Ignore search result.", nodePath);
    } catch (RepositoryException e) {
      LOG.debug("Error retrieving node with path {}", nodePath, e);
    }
    return null;
  }

  /**
   * Whether the node sits inside {@code username}'s own Personal Documents ("Private")
   * space.
   * <p>
   * Whoever owns the containing space must always be able to manage what is inside it,
   * even a node whose own explicit ACL does not grant them {@code REMOVE}/
   * {@code SET_PROPERTY} — an ACE that never named the space's owner (e.g. a node
   * created there on somebody else's behalf) must not outrank ownership of the space
   * itself.
   *
   * @param node the node to check
   * @param username the user whose private space to check against
   * @return true when the node is the user's own personal drive or lies below
   *         it, tested as {@link #isInOwnPersonalDrive} tests it: under the
   *         user's own personal folder, then Private, by path segments, so
   *         that a folder named after a user under another user's drive is
   *         never that user's
   * @throws RepositoryException if the node's path cannot be read
   */
  public static boolean isInUserPrivateSpace(Node node, String username) throws RepositoryException {
    return isInOwnPersonalDrive(node, username);
  }

  /**
   * Whether the node is the user's own personal drive, the {@code Private}
   * folder of the user's own personal folder, or lies below it, comparing path
   * segments, never a string prefix. The personal folder is built by the
   * access manager of the node's workspace, in the one form it is configured
   * with, as the repository's owner rule builds it
   * ({@code AccessManager#getPersonalFolderPath}). Reads only the node's path.
   *
   * @param node the node to test
   * @param userId the user, compared case-sensitively
   * @return false when the user id is blank, when the node's session exposes
   *         no access manager, or when the access manager cannot build the
   *         user's personal folder
   * @throws RepositoryException when the node's path cannot be read
   */
  public static boolean isInOwnPersonalDrive(Node node, String userId) throws RepositoryException {
    if (node == null || StringUtils.isBlank(userId) || !(node.getSession() instanceof SessionImpl session)) {
      return false;
    }
    String personalFolderPath = session.getAccessManager().getPersonalFolderPath(userId);
    if (personalFolderPath == null) {
      return false;
    }
    String personalDrivePath = personalFolderPath + "/" + USER_PRIVATE_ROOT_NODE;
    String path = node.getPath();
    return path.equals(personalDrivePath) || path.startsWith(personalDrivePath + "/");
  }

  /**
   * The group of the space whose drive holds the path, read from the path
   * alone.
   *
   * @param nodeHierarchyCreator the service resolving the groups home
   * @param path a node's path
   * @return the space's group, such as {@code /spaces/team}, when the path is a
   *         space's drive root ({@code <groups home>/spaces/team/Documents}) or
   *         lies below it; null otherwise
   */
  public static String getSpaceDriveGroupId(NodeHierarchyCreator nodeHierarchyCreator, String path) {
    String spacesPath = getGroupsPath(nodeHierarchyCreator) + SPACES_GROUP_PATH + "/";
    if (path == null || !path.startsWith(spacesPath)) {
      return null;
    }
    String groupName = StringUtils.substringBefore(path.substring(spacesPath.length()), "/");
    if (StringUtils.isBlank(groupName)) {
      return null;
    }
    String driveRootPath = spacesPath + groupName + "/" + DOCUMENTS_NODE;
    return path.equals(driveRootPath) || path.startsWith(driveRootPath + "/") ? SPACES_GROUP_PATH + "/" + groupName : null;
  }

  public static Node getIdentityRootNode(SpaceService spaceService,
                                         NodeHierarchyCreator nodeHierarchyCreator,
                                         String username,
                                         org.exoplatform.social.core.identity.model.Identity ownerIdentity,
                                         SessionProvider sessionProvider) throws Exception {
    Node identityRootNode = null;
    if (ownerIdentity.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(ownerIdentity.getRemoteId());
      Session session = sessionProvider.getSession(sessionProvider.getCurrentWorkspace(), sessionProvider.getCurrentRepository());
      identityRootNode = getGroupNode(nodeHierarchyCreator, session, space.getGroupId());
    } else if (ownerIdentity.isUser()) {
      checkNotDeleted(ownerIdentity);
      SessionProvider systemSession = SessionProvider.createSystemProvider();
      try {
        Node identityNode = nodeHierarchyCreator.getUserNode(systemSession, ownerIdentity.getRemoteId());
        Session session = sessionProvider.getSession(sessionProvider.getCurrentWorkspace(), sessionProvider.getCurrentRepository());
        if(username.equals(ownerIdentity.getRemoteId())){
          String privatePathNode = identityNode.getPath()+"/"+USER_PRIVATE_ROOT_NODE;
          if (session.itemExists(privatePathNode)) {
            identityRootNode = (Node) session.getItem(privatePathNode);
          }
        }else{
          String publicPathNode = identityNode.getPath()+"/"+USER_PUBLIC_ROOT_NODE;
          identityRootNode = (Node) session.getItem(publicPathNode);
        }
      } finally {
        systemSession.close();
      }

    }
    return identityRootNode;
  }
  public static Node getIdentityRootNode(SpaceService spaceService,
                                         NodeHierarchyCreator nodeHierarchyCreator,
                                         org.exoplatform.social.core.identity.model.Identity ownerIdentity,
                                         Session session) throws Exception {
    Node identityRootNode = null;
    if (ownerIdentity.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(ownerIdentity.getRemoteId());
      identityRootNode = getGroupNode(nodeHierarchyCreator, session, space.getGroupId());
    } else if (ownerIdentity.isUser()) {
      checkNotDeleted(ownerIdentity);
      SessionProvider systemSession = SessionProvider.createSystemProvider();
      try {
        Node identityNode = nodeHierarchyCreator.getUserNode(systemSession, ownerIdentity.getRemoteId());
        String privatePathNode = identityNode.getPath()+"/"+USER_PRIVATE_ROOT_NODE;
        if (session.itemExists(privatePathNode)) {
          identityRootNode = (Node) session.getItem(privatePathNode);
        }
      } finally {
        systemSession.close();
      }
     }
    return identityRootNode;
  }

  private static void checkNotDeleted(org.exoplatform.social.core.identity.model.Identity ownerIdentity) throws ObjectNotFoundException {
    if (ownerIdentity.isDeleted()) {
      throw new ObjectNotFoundException("Identity with id %s not found".formatted(ownerIdentity.getId()));
    }
  }

  public static String getSortDirection(DocumentNodeFilter filter) {
    return filter.isAscending() ? "ASC" : "DESC";
  }

  public static String getSortField(DocumentNodeFilter filter, boolean isJcr) {
    DocumentSortField sortField = filter.getSortField();
    if (isJcr) {
      return SORT_FIELDS_JCR_CORRESPONDING.get(sortField);
    } else {
      return SORT_FIELDS_ES_CORRESPONDING.get(sortField);
    }
  }

  public static SessionProvider getUserSessionProvider(RepositoryService repositoryService, Identity aclIdentity) {
    SessionProvider sessionProvider = new SessionProvider(new ConversationState(aclIdentity));
    try {
      ManageableRepository repository = repositoryService.getCurrentRepository();
      String workspace = repository.getConfiguration().getDefaultWorkspaceName();

      sessionProvider.setCurrentRepository(repository);
      sessionProvider.setCurrentWorkspace(workspace);
      return sessionProvider;
    } catch (RepositoryException e) {
      throw new IllegalStateException("Can't build a SessionProvider", e);
    }
  }

  /**
   * Opens a session of the default workspace that carries the given identity,
   * whatever the identity of the current thread. A session of
   * {@link #getUserSessionProvider(RepositoryService, Identity)} carries the
   * current thread's identity instead, the JCR login reading
   * {@link ConversationState#getCurrent()}: it is the given user's only on that
   * user's own request. The caller logs the session out.
   *
   * @param repositoryService the repository service
   * @param aclIdentity the identity whose rights the session applies
   * @return the session
   * @throws RepositoryException when the session cannot be opened
   */
  public static Session openUserSession(RepositoryService repositoryService, Identity aclIdentity) throws RepositoryException {
    if (!(repositoryService instanceof RepositoryServiceImpl repositoryServiceImpl)) {
      throw new RepositoryException("A session of a given identity needs the repository's own service");
    }
    ManageableRepository repository = repositoryService.getCurrentRepository();
    String workspaceName = repository.getConfiguration().getDefaultWorkspaceName();
    WorkspaceContainer workspaceContainer = repositoryServiceImpl.getRepositoryContainer(repository.getConfiguration().getName())
                                                                 .getWorkspaceContainer(workspaceName);
    return new SessionImpl(workspaceName, new ConversationState(aclIdentity), workspaceContainer);
  }

  public static long getUserIdentityId(IdentityManager identityManager, String username) {
    if (StringUtils.equals(IdentityConstants.ANONIM, username)
        || StringUtils.equals(IdentityConstants.SYSTEM, username)
        || StringUtils.equals(IdentityConstants.ANY, username)) {
      return 0;
    }
    org.exoplatform.social.core.identity.model.Identity identity = identityManager.getOrCreateUserIdentity(username);
    if (identity != null) {
      return Long.parseLong(identity.getId());
    }
    return 0;
  }

  /**
   * Clean string.
   *
   * @param oldName the str
   *
   * @return the string
   */
  public static String cleanName(String oldName) {
    return cleanName(oldName, NodeTypeConstants.NT_FILE);
  }
  public static String cleanName(String oldName, String nodeType) {
    if (org.apache.commons.lang3.StringUtils.isEmpty(oldName)) return oldName;
    String extension = "" ;
    if(nodeType.equals(NodeTypeConstants.NT_FILE) && oldName.lastIndexOf(".") > -1){
      extension = oldName.substring(oldName.lastIndexOf("."));
      oldName = oldName.substring(0,oldName.lastIndexOf(".")) ;
    }
    oldName = oldName.trim();
    String specialChar = "&#*.'\"\t\r\n$\\><:;[]/|’";
    StringBuilder ret = new StringBuilder();
    for (int i = 0; i < oldName.length(); i++) {
      char currentChar = oldName.charAt(i);
      if (specialChar.indexOf(currentChar) > -1) {
        ret.append('_');
      } else {
        ret.append(currentChar);
      }
    }
    ret.append(extension);
    return ret.toString();
  }
  public static String cleanNameWithAccents(String fileName, String nodeType) {
    Transliterator accentsconverter = Transliterator.getInstance("Latin; NFD; [:Nonspacing Mark:] Remove; NFC;");
    if (NodeTypeConstants.NT_FILE.equals(nodeType) && fileName.indexOf('.') > 0) {
      String ext = fileName.substring(fileName.lastIndexOf('.'));
      fileName = accentsconverter.transliterate(fileName.substring(0, fileName.lastIndexOf('.'))).concat(ext);
    } else {
      fileName = accentsconverter.transliterate(fileName);
    }
    return Text.escapeIllegalJcrChars(fileName);
  }

  public static boolean isValidDocumentTitle(String name) {
    if (StringUtils.isBlank(FilenameUtils.getBaseName(name))) {
      return false;
    }
    String strippedName = StringUtils.strip(name);
    if (".".equals(strippedName) || "..".equals(strippedName)) {
      return false;
    }
    Pattern regex = Pattern.compile("[<\\\\>:\"/|?*]");
    Matcher matcher = regex.matcher(name);
    return !matcher.find();
  }

  public static String getMimeType(Node node) {
    try {
      if (node.getPrimaryNodeType().getName().equals(NodeTypeConstants.NT_FILE) && node.hasNode(NodeTypeConstants.JCR_CONTENT)) {
          return node.getNode(NodeTypeConstants.JCR_CONTENT)
                  .getProperty(NodeTypeConstants.JCR_MIME_TYPE)
                  .getString();
      }
    } catch (RepositoryException e) {
      LOG.error(e.getMessage(), e);
    }
    return "";
  }

  public static org.exoplatform.social.core.identity.model.Identity getOwnerIdentityFromNodePath(String path, IdentityManager identityManager, SpaceService spaceService){
    org.exoplatform.social.core.identity.model.Identity identity = null;
    if (path.contains(SPACE_PATH_PREFIX)) {
      String[] pathParts = path.split(SPACE_PATH_PREFIX)[1].split("/");
      String groupId = "/spaces/" + pathParts[0];
      Space space = spaceService.getSpaceByGroupId(groupId);
      if(space != null){
        identity = identityManager.getOrCreateSpaceIdentity(space.getPrettyName());
      }
    } else if(path.contains(USER_PRIVATE_ROOT_NODE)) {
      String[] pathParts = path.split(USER_PRIVATE_ROOT_NODE)[0].split("/");
      String userName = pathParts[pathParts.length-1];
      identity = identityManager.getOrCreateUserIdentity(userName);
    } else if(path.contains(USER_PUBLIC_ROOT_NODE)) {
      String[] pathParts = path.split(USER_PUBLIC_ROOT_NODE)[0].split("/");
      String userName = pathParts[pathParts.length-1];
      identity = identityManager.getOrCreateUserIdentity(userName);
    }
    return identity;
  }

  public static FileVersion toFileVersion(Version version, Node node, IdentityManager identityManager) throws RepositoryException {
    FileVersion versionFileNode = new FileVersion();
    String currentVersionName = node.getBaseVersion().getName();
    Node frozen = version.getNode(NodeTypeConstants.JCR_FROZEN_NODE);
    versionFileNode.setTitle(getTitle(node));
    String userName = getLastModifierOrCreator(frozen);
    org.exoplatform.social.core.identity.model.Identity identity = userName != null ?
                                                                                    identityManager.getOrCreateUserIdentity(userName) :
                                                                                    null;
    Profile profile = identity != null ? identity.getProfile() : null;
    String[] summary = node.getVersionHistory().getVersionLabels(version);
    if (summary.length > 0) {
      versionFileNode.setSummary(summary[0]);
    }
    versionFileNode.setId(version.getUUID());
    versionFileNode.setFrozenId(frozen.getUUID());
    versionFileNode.setOriginId(node.getUUID());
    versionFileNode.setAuthor(userName);
    versionFileNode.setAuthorFullName(profile != null ? profile.getFullName() : userName);
    versionFileNode.setCreatedDate(version.getCreated().getTime());
    versionFileNode.setVersionNumber(Integer.parseInt(version.getName()));
    if (version.getName().equals(currentVersionName)) {
      versionFileNode.setCurrent(true);
    }
    return versionFileNode;
  }

  /**
   * Reads a document's own access list, to put it back after a change that
   * resets it, such as a version restore
   *
   * @param node the document
   * @return its own permissions by identity, or null when it has no list of
   *         its own and reads its folder's
   * @throws RepositoryException when the document can't be read
   */
  public static Map<String, String[]> getOwnPermissions(Node node) throws RepositoryException {
    if (!node.isNodeType(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
      return null; // NOSONAR null means no list of its own: the repository holds no empty one
    }
    return toPermissions((ExtendedNode) node);
  }

  /**
   * Reads the own access list of every node below a document that a restore
   * of the document brings back with it, to put them back as well, parents
   * before their children. The walk goes down through the non-versionable
   * nodes only, since a versionable node keeps its own history and is not
   * touched by the restore.
   *
   * @param node the document
   * @return the own permissions by identity of those nodes, by node id, null
   *         for a node that has no list of its own
   * @throws RepositoryException when a node can't be read
   */
  public static Map<String, Map<String, String[]>> getDescendantsOwnPermissions(Node node) throws RepositoryException {
    Map<String, Map<String, String[]>> descendants = new LinkedHashMap<>();
    collectDescendantsOwnPermissions(node, descendants);
    return descendants;
  }

  private static void collectDescendantsOwnPermissions(Node node,
                                                       Map<String, Map<String, String[]>> descendants) throws RepositoryException {
    NodeIterator children = node.getNodes();
    while (children.hasNext()) {
      Node child = children.nextNode();
      if (child.isNodeType(NodeTypeConstants.MIX_VERSIONABLE)) {
        continue;
      }
      descendants.put(((ExtendedNode) child).getIdentifier(), getOwnPermissions(child));
      collectDescendantsOwnPermissions(child, descendants);
    }
  }

  /**
   * @param node a node
   * @return the access list in effect on the node, its own or the one it reads
   *         from its folder, as the permission API takes one
   */
  public static Map<String, String[]> toPermissions(ExtendedNode node) throws RepositoryException {
    Map<String, List<String>> permissions = new LinkedHashMap<>();
    for (AccessControlEntry entry : node.getACL().getPermissionEntries()) {
      permissions.computeIfAbsent(entry.getIdentity(), identity -> new ArrayList<>()).add(entry.getPermission());
    }
    Map<String, String[]> permissionsByIdentity = new LinkedHashMap<>();
    permissions.forEach((identity, types) -> permissionsByIdentity.put(identity, types.toArray(new String[0])));
    return permissionsByIdentity;
  }

  /**
   * Gives a document back the access list read by
   * {@link #getOwnPermissions(Node)}, through a system session, so that a
   * user who may edit the document without changing its access can restore it.
   * The document must be checked out when the private-access mixin has to be
   * added or removed on it or on a node below it, as told by
   * {@link #needsMixinChange}; only the lists change otherwise. The lists are
   * saved in several steps: when one fails, the nodes whose list is not put
   * back yet are logged with the error, which is rethrown.
   *
   * @param repository the repository holding the document
   * @param workspace the document's workspace
   * @param nodeUuid the document's UUID
   * @param ownPermissions its own permissions, or null when it had no list of
   *          its own
   * @param descendantsPermissions the own permissions of the nodes below it, by
   *          node id, as read by {@link #getDescendantsOwnPermissions(Node)}
   * @throws RepositoryException when a list can't be put back
   */
  public static void putBackOwnPermissions(ManageableRepository repository,
                                           String workspace,
                                           String nodeUuid,
                                           Map<String, String[]> ownPermissions,
                                           Map<String, Map<String, String[]>> descendantsPermissions) throws RepositoryException {
    Session systemSession = repository.getSystemSession(workspace);
    // The nodes whose list is not put back yet, named in the log when a save fails
    Set<String> notPutBack = new LinkedHashSet<>();
    notPutBack.add(nodeUuid);
    notPutBack.addAll(descendantsPermissions.keySet());
    try {
      ExtendedNode node = (ExtendedNode) systemSession.getNodeByUUID(nodeUuid);
      if (ownPermissions != null) {
        if (!node.isNodeType(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
          node.addMixin(NodeTypeConstants.EXO_PRIVILEGEABLE);
        }
        node.setPermissions(ownPermissions);
      } else if (node.isNodeType(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
        // Removing the mixin keeps the list in effect: its folder's is set first
        node.setPermissions(toPermissions((ExtendedNode) node.getParent()));
        systemSession.save();
        node.removeMixin(NodeTypeConstants.EXO_PRIVILEGEABLE);
      }
      systemSession.save();
      notPutBack.remove(nodeUuid);
      // After the document's own list: a node that reads its folder's list reads the one just put back
      putBackDescendantsPermissions(systemSession, descendantsPermissions, notPutBack);
      systemSession.save();
    } catch (RepositoryException | RuntimeException e) {
      LOG.error("After the restore of a version of document {}, the access lists of the nodes {} were not put back: they may keep the lists of the restored version",
                nodeUuid,
                notPutBack,
                e);
      throw e;
    } finally {
      systemSession.logout();
    }
  }

  /**
   * Records, for the retry, a version restore of a document whose put-back by
   * {@link #putBackOwnPermissions} failed, with the list the document holds
   * now, read through a system session of its own, which the failed session's
   * pending changes do not reach. Nothing is recorded when the document holds
   * its own list again: only lists below it failed, which a record, holding
   * one node's list, cannot carry.
   *
   * @param recorder the recorder of the failures the retry finishes
   * @param guard reads the list as the record holds it
   * @param repositoryService the service of the repository holding the
   *          document
   * @param workspace the document's workspace
   * @param nodeUuid the document's UUID
   * @param drive the path of the space drive the document lies in by its own
   *          path, read before the restore; null when it could not be read
   * @param ownPermissions the own permissions to put back, as read by
   *          {@link #getOwnPermissions(Node)} before the restore
   */
  public static void recordFailedPutBack(ArrivalFailureRecorder recorder,
                                         DocumentSpaceGuard guard,
                                         RepositoryService repositoryService,
                                         String workspace,
                                         String nodeUuid,
                                         String drive,
                                         Map<String, String[]> ownPermissions) {
    Map<String, List<String>> before = toAccessList(ownPermissions);
    Map<String, List<String>> held;
    try {
      held = readAccessList(guard, repositoryService, workspace, nodeUuid);
    } catch (RepositoryException | RuntimeException e) {
      LOG.debug("Access list of document {} not readable after its put-back failed", nodeUuid, e);
      recorder.record(ArrivalFailureRecord.versionRestore(nodeUuid, workspace, drive, before, null));
      return;
    }
    if (!Objects.equals(held, before)) {
      recorder.record(ArrivalFailureRecord.versionRestore(nodeUuid, workspace, drive, before, held));
    }
  }

  private static Map<String, List<String>> readAccessList(DocumentSpaceGuard guard,
                                                          RepositoryService repositoryService,
                                                          String workspace,
                                                          String nodeUuid) throws RepositoryException {
    Session systemSession = repositoryService.getCurrentRepository().getSystemSession(workspace);
    try {
      return guard.getAccessList(systemSession.getNodeByUUID(nodeUuid));
    } finally {
      systemSession.logout();
    }
  }

  /**
   * @return own permissions by identity in the form of
   *         {@link DocumentSpaceGuard#getAccessList}, null for none
   */
  private static Map<String, List<String>> toAccessList(Map<String, String[]> permissions) {
    if (permissions == null) {
      return null; // NOSONAR null means no list of its own, as the guard reads it
    }
    Map<String, List<String>> accessList = new LinkedHashMap<>();
    permissions.forEach((identity, types) -> accessList.put(identity, List.of(types)));
    return accessList;
  }

  /**
   * Tells whether putting the access lists back adds or removes the
   * private-access mixin on the document or on a node below it, which needs
   * the document to be checked out
   *
   * @param repository the repository holding the document
   * @param workspace the document's workspace
   * @param nodeUuid the document's UUID
   * @param ownPermissions the document's own permissions to put back, or null
   * @param descendantsPermissions the permissions of the nodes below it, by node
   *          id
   * @return true when a mixin has to change
   * @throws RepositoryException when a node can't be read
   */
  public static boolean needsMixinChange(ManageableRepository repository,
                                         String workspace,
                                         String nodeUuid,
                                         Map<String, String[]> ownPermissions,
                                         Map<String, Map<String, String[]>> descendantsPermissions) throws RepositoryException {
    Session systemSession = repository.getSystemSession(workspace);
    try {
      if (systemSession.getNodeByUUID(nodeUuid).isNodeType(NodeTypeConstants.EXO_PRIVILEGEABLE) != (ownPermissions != null)) {
        return true;
      }
      for (String descendantId : descendantsPermissions.keySet()) {
        try {
          boolean hasOwnList = ((ExtendedSession) systemSession).getNodeByIdentifier(descendantId)
                                                                .isNodeType(NodeTypeConstants.EXO_PRIVILEGEABLE);
          if (hasOwnList != (descendantsPermissions.get(descendantId) != null)) {
            return true;
          }
        } catch (ItemNotFoundException e) {
          // the restore did not bring this node back
        }
      }
      return false;
    } finally {
      systemSession.logout();
    }
  }

  private static void putBackDescendantsPermissions(Session systemSession,
                                                    Map<String, Map<String, String[]>> descendantsPermissions,
                                                    Set<String> notPutBack) throws RepositoryException {
    // The lists are put back first and saved once: a node that reads its
    // folder's list only sees a list changed in this session after a save
    for (Map.Entry<String, Map<String, String[]>> descendant : descendantsPermissions.entrySet()) {
      ExtendedNode child = findNode(systemSession, descendant.getKey());
      if (child == null) {
        notPutBack.remove(descendant.getKey()); // the restore did not bring this node back
        continue;
      }
      if (descendant.getValue() == null) {
        continue; // it has no list to put back: its list, if any, is removed below
      }
      if (!child.isNodeType(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
        child.addMixin(NodeTypeConstants.EXO_PRIVILEGEABLE);
      }
      child.setPermissions(descendant.getValue());
    }
    systemSession.save();
    descendantsPermissions.forEach((nodeId, permissions) -> {
      if (permissions != null) {
        notPutBack.remove(nodeId);
      }
    });
    // Then the lists that are gone are removed, parents first, each removal saved
    for (Map.Entry<String, Map<String, String[]>> descendant : descendantsPermissions.entrySet()) {
      if (descendant.getValue() != null) {
        continue;
      }
      ExtendedNode child = findNode(systemSession, descendant.getKey());
      if (child != null && child.isNodeType(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
        // Removing the mixin keeps the list in effect: its folder's is set first
        child.setPermissions(toPermissions((ExtendedNode) child.getParent()));
        systemSession.save();
        child.removeMixin(NodeTypeConstants.EXO_PRIVILEGEABLE);
        systemSession.save();
      }
      notPutBack.remove(descendant.getKey());
    }
  }

  private static ExtendedNode findNode(Session systemSession, String nodeId) throws RepositoryException {
    try {
      return (ExtendedNode) ((ExtendedSession) systemSession).getNodeByIdentifier(nodeId);
    } catch (ItemNotFoundException e) {
      return null;
    }
  }

  public static String increaseNameIndex(String origin, int count) {
    int index = origin.indexOf('.');
    if (index == -1) {
      return origin + "(" + count + ")";
    }
    return origin.substring(0, index) + "(" + count + ")" + origin.substring(index);
  }

  public static String getNewIndexedName(String exoTitle, String newNameSuffix) {
    int pointIndex = exoTitle.lastIndexOf(".");
    String extension = pointIndex != -1 ? exoTitle.substring(pointIndex) : "";
    exoTitle = pointIndex != -1 ? exoTitle.substring(0, pointIndex).concat(newNameSuffix).concat(extension)
                                : exoTitle.concat(newNameSuffix);
    return exoTitle;
  }

  public static boolean isFolder(Node node) throws RepositoryException {
    String primaryType = node.getPrimaryNodeType().getName();
    if (NodeTypeConstants.NT_FROZEN_NODE.equals(primaryType)) {
      primaryType = node.getProperty("jcr:frozenPrimaryType").getString();
    }
    return NodeTypeConstants.NT_FOLDER.equals(primaryType) || NodeTypeConstants.NT_UNSTRUCTURED.equals(primaryType);
  }

  public static boolean isFile(Node node) throws RepositoryException {
    String primaryType = node.getPrimaryNodeType().getName();
    if (NodeTypeConstants.NT_FROZEN_NODE.equals(primaryType)) {
      primaryType = node.getProperty("jcr:frozenPrimaryType").getString();
    }
    return NodeTypeConstants.NT_FILE.equals(primaryType) || NodeTypeConstants.NT_RESOURCE.equals(primaryType);
  }

  public static boolean hasEditPermission(Session session, Node node) {
    try {
      session.checkPermission(node.getPath(), PermissionType.SET_PROPERTY);
    } catch (Exception e) {
      return false;
    }
    return true;
  }
  /*
  * Build a group to identity model to display it on the manage access drawer collaborators .
  * Like the built model by the identity suggester for group suggester .
  */
  public static org.exoplatform.social.core.identity.model.Identity groupToIdentity(String groupId){

    OrganizationService organizationService = CommonsUtils.getService(OrganizationService.class);
    try {
      Group group = organizationService.getGroupHandler().findGroupById(groupId);
      org.exoplatform.social.core.identity.model.Identity identity = new org.exoplatform.social.core.identity.model.Identity();
      Profile profile = new Profile();
      profile.setProperty("fullName", group.getLabel());
      identity.setId("group:"+group.getGroupName());
      identity.setRemoteId(groupId);
      identity.setProviderId("group");
      identity.setProfile(profile);
      return identity;
    } catch (Exception e){
      return null ;
    }
  }
  
  public static DownloadItem toDownloadItem(Node node) throws Exception {
    ByteArrayOutputStream byteArrayOutputStream = null;
    String mimeType = null;
    if (node.hasNode(NodeTypeConstants.JCR_CONTENT)) {
      Node content = node.getNode(NodeTypeConstants.JCR_CONTENT);
      if (content != null && content.hasProperty(NodeTypeConstants.JCR_DATA)) {
        InputStream inputStream = content.getProperty(NodeTypeConstants.JCR_DATA).getStream();
        byteArrayOutputStream = write(inputStream);
        mimeType = Utils.getStringProperty(content, NodeTypeConstants.JCR_MIME_TYPE);
      }
    }
    return new DownloadItem(((NodeImpl) node).getIdentifier(),
                            getTitle(node),
                            byteArrayOutputStream,
                            mimeType);
  }

  /**
   * Builds a {@link DownloadItem} holding the node's identifier, title and mime
   * type, with no content: the {@code jcr:data} property is neither read nor
   * tested, whatever the document's size.
   *
   * @param node the document node
   * @return the {@link DownloadItem}, its content null, its mime type null for
   *         a node without {@code jcr:content}
   * @throws RepositoryException when a property cannot be read
   */
  public static DownloadItem toDownloadInfo(Node node) throws RepositoryException {
    String mimeType = null;
    if (node.hasNode(NodeTypeConstants.JCR_CONTENT)) {
      mimeType = Utils.getStringProperty(node.getNode(NodeTypeConstants.JCR_CONTENT), NodeTypeConstants.JCR_MIME_TYPE);
    }
    return new DownloadItem(((NodeImpl) node).getIdentifier(), getTitle(node), null, mimeType);
  }

  private static ByteArrayOutputStream write(InputStream is) throws Exception {
    ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
    int length;
    byte[] buffer = new byte[1024];
    while ((length = is.read(buffer, 0, buffer.length)) != -1) {
      outputStream.write(buffer, 0, length);
    }
    return outputStream;
  }

  /**
   * Copies a document, or the target of a shortcut, under
   * {@code tempFolderPath}, within the limits of
   * {@link DownloadBudget#fromConfiguration()}.
   *
   * @throws DownloadTooLargeException when the copy passes the limits
   */
  public static void createFile(Node node,
                                 String symlinkPath,
                                 String sourcePath,
                                 String tempFolderPath,
                                 Node parentNode) throws RepositoryException, IOException {
    createFile(node, symlinkPath, sourcePath, tempFolderPath, parentNode, DownloadBudget.fromConfiguration());
  }

  /**
   * Same as {@link #createFile(Node, String, String, String, Node)}, charging
   * {@code budget}, which the documents of one download share so that it is
   * bounded as a whole: each document is one item, a shortcut and its target
   * included, and every byte copied counts.
   *
   * @param budget what the download may still visit and copy
   * @throws DownloadTooLargeException when the download passes the budget
   */
  public static void createFile(Node node,
                                 String symlinkPath,
                                 String sourcePath,
                                 String tempFolderPath,
                                 Node parentNode,
                                 DownloadBudget budget) throws RepositoryException, IOException {
    createFile(node, symlinkPath, sourcePath, tempFolderPath, parentNode, null, budget);
  }

  /**
   * Same as {@link #createFile(Node, String, String, String, Node, DownloadBudget)},
   * leaving out the shortcuts whose target {@code filter} accepts, and
   * deciding with it each node the walk enters.
   *
   * @param filter tests the target of a shortcut, a target it accepts is not
   *          copied, and decides each node the walk enters; null skips and
   *          decides none
   * @param budget what the download may still visit and copy
   * @throws DownloadTooLargeException when the download passes the budget
   */
  public static void createFile(Node node,
                                 String symlinkPath,
                                 String sourcePath,
                                 String tempFolderPath,
                                 Node parentNode,
                                 DownloadWalkFilter filter,
                                 DownloadBudget budget) throws RepositoryException, IOException {
    if (node == null) {
      return;
    }
    createFile(node, symlinkPath, sourcePath, tempFolderPath, getPathWithTitles(parentNode), filter, budget);
  }

  private static void createFile(Node node,
                                 String symlinkPath,
                                 String sourcePath,
                                 String tempFolderPath,
                                 String parentPath,
                                 DownloadWalkFilter filter,
                                 DownloadBudget budget) throws RepositoryException, IOException {
    if (node == null) {
      return;
    }
    if (filter != null) {
      filter.enter(node);
    }
    budget.chargeItem();
    if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
      String sourceID = node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
      Node sourceNode = getNodeByIdentifier(node.getSession(), sourceID);
      String shortcutPath = getDownloadPath(node, symlinkPath, sourcePath);
      if (sourceNode == null || (filter != null && filter.test(sourceNode))) {
        return;
      }
      if (toTempFolderPath(tempFolderPath, getRelativePath(node, symlinkPath, sourcePath, parentPath)) == null) {
        LOG.warn("Shortcut {} left out of the download: its path is not a path in the download folder", node.getPath());
      } else {
        createFile(sourceNode, shortcutPath, getPathWithTitles(sourceNode), tempFolderPath, parentPath, filter, budget);
      }
      return;
    }
    copyDocument(node, symlinkPath, sourcePath, tempFolderPath, parentPath, budget);
  }

  /**
   * Copies the content of a document, charging each chunk written to
   * {@code budget} before it is written; the node itself is charged by the
   * caller.
   */
  private static void copyDocument(Node node,
                                   String symlinkPath,
                                   String sourcePath,
                                   String tempFolderPath,
                                   String parentPath,
                                   DownloadBudget budget) throws RepositoryException, IOException {
    Path filePath = toTempFolderPath(tempFolderPath, getRelativePath(node, symlinkPath, sourcePath, parentPath));
    if (filePath == null) {
      LOG.warn("Document {} left out of the download: its path is not a path in the download folder", node.getPath());
      return;
    }
    Node jrcNode = node.getNode("jcr:content");
    try (InputStream inputStream = jrcNode.getProperty("jcr:data").getStream();
         OutputStream outputStream = new FileOutputStream(filePath.toFile())) {
      byte[] buffer = new byte[1024];
      int length;
      while ((length = inputStream.read(buffer)) > 0) {
        budget.chargeBytes(length);
        outputStream.write(buffer, 0, length);
      }
    }
  }

  public static String getPathWithTitles(Node node){
    boolean hasParent = true;
    List<String> parents = new ArrayList<>();
    while (hasParent) {
      try {
        parents.add(getTitle(node));
        node = node.getParent();
      } catch (RepositoryException e) {
        hasParent = false;
      }
    }
    Collections.reverse(parents);
    return String.join("/", parents);
  }

  public static void createTempFilesAndFolders(Node node,
                                               String symlinkPath,
                                               String sourcePath,
                                               String tempFolderPath,
                                               Node parentNode) throws Exception {
    createTempFilesAndFolders(node, symlinkPath, sourcePath, tempFolderPath, parentNode, DownloadBudget.fromConfiguration());
  }

  /**
   * Same as {@link #createTempFilesAndFolders(Node, String, String, String, Node)},
   * charging {@code budget}, which a download of several folders shares so that
   * it is bounded as a whole.
   *
   * @param budget what the download may still visit and copy
   * @throws DownloadTooLargeException when the download passes the budget
   */
  public static void createTempFilesAndFolders(Node node,
                                               String symlinkPath,
                                               String sourcePath,
                                               String tempFolderPath,
                                               Node parentNode,
                                               DownloadBudget budget) throws Exception {
    createTempFilesAndFolders(node, symlinkPath, sourcePath, tempFolderPath, parentNode, null, budget);
  }

  /**
   * Same as {@link #createTempFilesAndFolders(Node, String, String, String, Node, DownloadBudget)},
   * leaving out the shortcuts whose target {@code filter} accepts, and
   * deciding with it each node the walk enters.
   *
   * @param filter tests the target of a shortcut met in the walk, a target
   *          it accepts is not copied, and decides each node the walk enters;
   *          null skips and decides none
   * @param budget what the download may still visit and copy
   * @throws DownloadTooLargeException when the download passes the budget
   */
  public static void createTempFilesAndFolders(Node node,
                                               String symlinkPath,
                                               String sourcePath,
                                               String tempFolderPath,
                                               Node parentNode,
                                               DownloadWalkFilter filter,
                                               DownloadBudget budget) throws Exception {
    if (node == null) {
      return;
    }
    createTempFilesAndFolders(node,
                              symlinkPath,
                              sourcePath,
                              tempFolderPath,
                              getPathWithTitles(parentNode),
                              filter,
                              budget);
  }

  /**
   * Copies the tree under a node, following shortcuts to their targets, each
   * one at its titles path ({@link #getPathWithTitles(Node)}) less
   * {@code parentPath}, under {@code tempFolderPath}.
   *
   * @param parentPath the titles path the walk strips from each node's: the
   *          parent's, or "" when the walking session cannot read the parent,
   *          the node's own titles path then starting at the node, with no
   *          leading separator
   */
  public static void createTempFilesAndFolders(Node node,
                                               String symlinkPath,
                                               String sourcePath,
                                               String tempFolderPath,
                                               String parentPath) throws Exception {
    createTempFilesAndFolders(node, symlinkPath, sourcePath, tempFolderPath, parentPath, null);
  }

  /**
   * Same as {@link #createTempFilesAndFolders(Node, String, String, String, String)},
   * leaving out the shortcuts whose target {@code filter} accepts, and
   * deciding with it each node the walk enters.
   *
   * @param filter tests the target of a shortcut met in the walk, a target
   *          it accepts is not copied, and decides each node the walk enters;
   *          null skips and decides none
   * @throws DownloadTooLargeException when the walk passes the limits of
   *           {@link DownloadBudget#fromConfiguration()}
   */
  public static void createTempFilesAndFolders(Node node,
                                               String symlinkPath,
                                               String sourcePath,
                                               String tempFolderPath,
                                               String parentPath,
                                               DownloadWalkFilter filter) throws Exception {
    createTempFilesAndFolders(node,
                              symlinkPath,
                              sourcePath,
                              tempFolderPath,
                              parentPath,
                              filter,
                              DownloadBudget.fromConfiguration());
  }

  private static void createTempFilesAndFolders(Node node,
                                                String symlinkPath,
                                                String sourcePath,
                                                String tempFolderPath,
                                                String parentPath,
                                                DownloadWalkFilter filter,
                                                DownloadBudget budget) throws Exception {
    createTempFilesAndFolders(node,
                              symlinkPath,
                              sourcePath,
                              tempFolderPath,
                              parentPath,
                              new HashSet<>(),
                              new HashSet<>(),
                              filter,
                              budget);
  }

  /**
   * Copies the tree under a node, following shortcuts to their targets.
   * {@code walkPath} holds the identifiers of the nodes on the current branch of
   * the walk, so a node is walked at most once on any one branch.
   * {@code nestedTargets} holds the identifiers of the own targets of the
   * shortcuts met inside another shortcut's target: each one is copied once for
   * each downloaded folder, at the place of the first such shortcut that has a
   * place in the download. A shortcut whose target {@code filter} accepts is
   * left out, and {@code filter} decides each node the walk enters first.
   * Every node visited is charged to {@code budget}, a shortcut's target as
   * well as the shortcut.
   */
  private static void createTempFilesAndFolders(Node node,
                                                String symlinkPath,
                                                String sourcePath,
                                                String tempFolderPath,
                                                String parentPath,
                                                Set<String> walkPath,
                                                Set<String> nestedTargets,
                                                DownloadWalkFilter filter,
                                                DownloadBudget budget) throws Exception {
    if (node == null) {
      return;
    }
    String nodeId = ((ExtendedNode) node).getIdentifier();
    if (!walkPath.add(nodeId)) {
      return;
    }
    try {
      if (filter != null) {
        filter.enter(node);
      }
      budget.chargeItem();
      if (JCRDocumentsUtil.isFolder(node)) {
        Path folderPath = toTempFolderPath(tempFolderPath, getRelativePath(node, symlinkPath, sourcePath, parentPath));
        if (folderPath == null) {
          LOG.warn("Folder {} left out of the download: its path is not a path in the download folder", node.getPath());
          return;
        }
        Files.createDirectories(folderPath);
        NodeIterator nodeIterator = node.getNodes();
        while (nodeIterator.hasNext()) {
          Node child = nodeIterator.nextNode();
          createTempFilesAndFolders(child,
                                    symlinkPath,
                                    sourcePath,
                                    tempFolderPath,
                                    parentPath,
                                    walkPath,
                                    nestedTargets,
                                    filter,
                                    budget);
        }
      } else {
        if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
          String sourceID = node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
          Node sourceNode = JCRDocumentsUtil.getNodeByIdentifier(node.getSession(), sourceID);
          String shortcutPath = getDownloadPath(node, symlinkPath, sourcePath);
          if (sourceNode == null || (filter != null && filter.test(sourceNode))) {
            return;
          } else if (toTempFolderPath(tempFolderPath, getRelativePath(node, symlinkPath, sourcePath, parentPath)) == null) {
            LOG.warn("Shortcut {} left out of the download: its path is not a path in the download folder", node.getPath());
          } else if (isInShortcutTarget(node, symlinkPath, sourcePath) && !nestedTargets.add(sourceID)) {
            LOG.warn("Shortcut {} left out of the download: its target is already in the download", node.getPath());
          } else {
            createTempFilesAndFolders(sourceNode,
                                      shortcutPath,
                                      getPathWithTitles(sourceNode),
                                      tempFolderPath,
                                      parentPath,
                                      walkPath,
                                      nestedTargets,
                                      filter,
                                      budget);
          }
        } else {
          copyDocument(node, symlinkPath, sourcePath, tempFolderPath, parentPath, budget);
        }
      }
    } finally {
      walkPath.remove(nodeId);
    }
  }

  /**
   * @return true when the node lies inside the target folder of the shortcut
   *         that led to it, false when it is in the downloaded tree itself or
   *         is that shortcut's target
   */
  private static boolean isInShortcutTarget(Node node, String symlinkPath, String sourcePath) throws RepositoryException {
    return StringUtils.isNotEmpty(symlinkPath) && !StringUtils.equals(getPathWithTitles(node), sourcePath);
  }

  /**
   * @return the node's titles path in the download, less the downloaded
   *         folder's parent; null when that parent's path does not lead it
   */
  private static String getRelativePath(Node node, String symlinkPath, String sourcePath, String parentPath) {
    String nodePath = getDownloadPath(node, symlinkPath, sourcePath);
    return nodePath == null ? null : stripLeadingPath(nodePath, parentPath);
  }

  /**
   * @return the node's titles path, placed under the shortcut that led to it,
   *         if any; null when the shortcut's target path does not lead the
   *         node's
   */
  private static String getDownloadPath(Node node, String symlinkPath, String sourcePath) {
    String nodePath = getPathWithTitles(node);
    if (StringUtils.isNotEmpty(symlinkPath) || StringUtils.isNotEmpty(sourcePath)) {
      String targetPath = stripLeadingPath(nodePath, sourcePath);
      nodePath = targetPath == null ? null : symlinkPath + targetPath;
    }
    return nodePath;
  }

  private static String stripLeadingPath(String path, String leadingPath) {
    if (StringUtils.isEmpty(leadingPath)) {
      return path;
    } else if (path.equals(leadingPath)) {
      return "";
    } else {
      return path.startsWith(leadingPath + "/") ? path.substring(leadingPath.length()) : null;
    }
  }

  /**
   * @param relativePath the copied item's titles path in the download
   * @return the copied item's path, or null when one of its titles is blank,
   *         "." or "..", or when it is not below the download folder: each item
   *         keeps its own place in the download
   */
  private static Path toTempFolderPath(String tempFolderPath, String relativePath) {
    if (relativePath == null) {
      return null;
    }
    String[] titles = relativePath.split("/", -1);
    for (int i = 0; i < titles.length; i++) {
      String strippedTitle = titles[i].strip();
      // the path starts with a separator, but for a folder read without its parent
      boolean leadingSeparator = i == 0 && titles[i].isEmpty();
      if ((strippedTitle.isEmpty() && !leadingSeparator) || ".".equals(strippedTitle) || "..".equals(strippedTitle)) {
        return null;
      }
    }
    Path tempFolder = Paths.get(tempFolderPath).toAbsolutePath().normalize();
    Path itemPath = Paths.get(tempFolderPath + relativePath).toAbsolutePath().normalize();
    return itemPath.startsWith(tempFolder) && !itemPath.equals(tempFolder) ? itemPath : null;
  }

  public static void cleanFiles(File file) {
    File[] files = file.listFiles();
    if (files != null) {
      for (File f : files) {
        cleanFiles(f);
      }
    }
    try {
      Files.delete(file.toPath());
    } catch (IOException e) {
      LOG.warn("Cannot delete {}", file.toPath(), e);
    }
  }

  public static void zipFiles(String zipFilePath, String tempFolderPath) throws Exception {
    try (FileOutputStream fos = new FileOutputStream(zipFilePath)) {
      try (ZipOutputStream zos = new ZipOutputStream(fos)) {
        File folder = new File(tempFolderPath);
        zipFolder(folder, "", zos);
      }
    }
  }

  private static String getFolderName(File file, String folderName) {
    return StringUtils.isNotEmpty(folderName) ? folderName + "/" + file.getName() : file.getName();
  }
  
  private static void zipFolder(File folder, String folderName, ZipOutputStream zipOutputStream) throws Exception {
    File[] files = folder.listFiles();
    if (files == null) {
      return;
    }
    for (File file : files) {
      if (file.isDirectory()) {
        zipFolder(file, getFolderName(file, folderName), zipOutputStream);
      } else {
        byte[] buffer = new byte[1024];
        try (FileInputStream fis = new FileInputStream(file)) {
          zipOutputStream.putNextEntry(new ZipEntry(getFolderName(file, folderName)));
          int length;
          while ((length = fis.read(buffer)) > 0) {
            zipOutputStream.write(buffer, 0, length);
          }
          zipOutputStream.closeEntry();
        }
      }
    }
  }

  public static String getFolderLink(Node node, Space space) throws RepositoryException {
    StringBuilder stringBuilder = new StringBuilder();
    String portalOwner = CommonsUtils.getCurrentPortalOwner();
    String domain = CommonsUtils.getCurrentDomain();
    stringBuilder.append(domain).append("/").append(LinkProvider.getPortalName(null)).append("/");
    if (space != null) {
      stringBuilder.append("s/").append(space.getId()).append("/documents");
    } else {
      stringBuilder.append(portalOwner).append("/documents");
    }
    stringBuilder.append("?folderId=");
    stringBuilder.append(((NodeImpl) node).getIdentifier());
    return stringBuilder.toString();
  }

  public static void retrieveTrashElementProperties(Node node, TrashElementNode trashElementNode) throws RepositoryException {
    trashElementNode.setId(((NodeImpl) node).getIdentifier());
    trashElementNode.setName(getTitle(node));
    trashElementNode.setPath(node.getPath());
    if (node.hasProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE)) {
      Node nodeToModify = node;
      if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)) {
        RepositoryService repositoryService = CommonsUtils.getService(RepositoryService.class);
        SessionProvider sessionProvider = SessionProvider.createSystemProvider();
        try {
          ManageableRepository repository = repositoryService.getCurrentRepository();
          Session systemSession = sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
          String sourceNodeId = node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID).getString();
          Node sourceNode = getNodeByIdentifier(systemSession, sourceNodeId);
          if (sourceNode != null && sourceNode.getProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE)
                                              .getDate()
                                              .compareTo(node.getProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE).getDate()) > 0) {
            nodeToModify = sourceNode;
          }
          long modifiedDate = nodeToModify.getProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE).getDate().getTimeInMillis();
          trashElementNode.setModifiedDate(modifiedDate);
        } finally {
          sessionProvider.close();
        }
      } else {
        long modifiedDate = nodeToModify.getProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE).getDate().getTimeInMillis();
        trashElementNode.setModifiedDate(modifiedDate);
      }
    }
    if (node.hasProperty(NodeTypeConstants.RESTORE_PATH)) {
      trashElementNode.setRestorePath(node.getProperty(NodeTypeConstants.RESTORE_PATH).getString());
    }
    trashElementNode.setFolder(isFolder(node));
    if (node.hasNode(NodeTypeConstants.JCR_CONTENT)) {
      Node content = node.getNode(NodeTypeConstants.JCR_CONTENT);
      if (content.hasProperty(NodeTypeConstants.JCR_MIME_TYPE)) {
        trashElementNode.setMimeType(content.getProperty(NodeTypeConstants.JCR_MIME_TYPE).getString());
      }
      if (content.hasProperty(NodeTypeConstants.JCR_DATA)) {
        long fileSize = content.getProperty(NodeTypeConstants.JCR_DATA).getLength();
        trashElementNode.setSize(fileSize);
      }
    }
  }

  public static String getTitle(Node node) throws RepositoryException {
    String title = null;
    if (node.hasProperty(NodeTypeConstants.EXO_TITLE)) {
      title = node.getProperty(NodeTypeConstants.EXO_TITLE).getString();
    }
    if (StringUtils.isBlank(title)) {
      return node.getName();
    } else {
      return title;
    }
  }

  /**
   * Resolves the drive a path belongs to, as the Recycle Bin understands it:
   * the personal drive of a user (the Private and Public folders of the user's
   * home) or the Documents folder of a space. A drive's path is matched
   * followed by a slash, so john's drive does not hold johnny's documents.
   *
   * @param path absolute path of a node
   * @param nodeHierarchyCreator used to read the users and groups home paths
   *          and a user's home
   * @param identityManager used to resolve the identity of the drive's owner
   * @param spaceService used to resolve a space from its group
   * @param systemProvider system session provider used to read a user's home
   * @return the identity id of the drive's owner, or null when the path is in
   *         no personal or space drive or when its owner no longer exists
   * @throws RepositoryException when the home of an existing user cannot be read
   */
  public static String resolveRecycleBinOwner(String path,
                                              NodeHierarchyCreator nodeHierarchyCreator,
                                              IdentityManager identityManager,
                                              SpaceService spaceService,
                                              SessionProvider systemProvider) throws RepositoryException {
    if (StringUtils.isBlank(path)) {
      return null;
    }
    String usersHomePath = getUsersPath();
    if (path.startsWith(usersHomePath + "/")) {
      String username = getPersonalDriveCandidate(path, usersHomePath);
      if (username == null) {
        return null;
      }
      // The identity is resolved before the home is read: reading the home of
      // a user who does not exist would create it.
      org.exoplatform.social.core.identity.model.Identity identity = identityManager.getOrCreateUserIdentity(username);
      if (identity == null || identity.isDeleted()) {
        return null;
      }
      String userHomePath = getUserHomePath(nodeHierarchyCreator, systemProvider, username);
      boolean inDrive = path.startsWith(userHomePath + "/" + USER_PRIVATE_ROOT_NODE + "/")
          || path.startsWith(userHomePath + "/" + USER_PUBLIC_ROOT_NODE + "/");
      return inDrive ? identity.getId() : null;
    }
    String spacesHomePath = getGroupsPath(nodeHierarchyCreator) + SPACES_GROUP_PREFIX;
    if (path.startsWith(spacesHomePath)) {
      int groupNameEnd = path.indexOf('/', spacesHomePath.length());
      if (groupNameEnd <= spacesHomePath.length()) {
        return null;
      }
      String groupName = path.substring(spacesHomePath.length(), groupNameEnd);
      if (!path.startsWith(spacesHomePath + groupName + "/" + DOCUMENTS_NODE + "/")) {
        return null;
      }
      Space space = spaceService.getSpaceByGroupId(SPACES_GROUP_PREFIX + groupName);
      if (space == null) {
        return null;
      }
      org.exoplatform.social.core.identity.model.Identity identity =
                                                                   identityManager.getOrCreateSpaceIdentity(space.getPrettyName());
      return identity == null || identity.isDeleted() ? null : identity.getId();
    }
    return null;
  }

  /**
   * Returns the bin folder of a drive: the folder under the trash home, at the
   * home path of the drive's owner, where the items deleted from that drive
   * are stored. Each level carries the exo:recycleBinFolder marker and is
   * recognised by it, never by its name: a deleted folder that happens to be
   * named like a level is left aside. The first level is readable by the
   * system only, and the levels below inherit from it.
   *
   * @param ownerIdentity identity of the drive's owner, a user or a space
   * @param systemSession system session on the trash workspace; a level this
   *          method creates is saved through it at once
   * @param trashHomePath path of the trash home
   * @param nodeHierarchyCreator used to read the owner's home path
   * @param spaceService used to resolve a space's group
   * @param systemProvider system session provider used to read a user's home
   * @param create whether to create the levels that do not exist yet
   * @return the bin folder, or null when it does not exist and create is
   *         false, or when the owner is a space that no longer exists
   * @throws RepositoryException when a level cannot be read or created
   */
  public static Node getRecycleBinFolder(org.exoplatform.social.core.identity.model.Identity ownerIdentity, // NOSONAR
                                         Session systemSession,
                                         String trashHomePath,
                                         NodeHierarchyCreator nodeHierarchyCreator,
                                         SpaceService spaceService,
                                         SessionProvider systemProvider,
                                         boolean create) throws RepositoryException {
    String ownerHomePath;
    if (ownerIdentity.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(ownerIdentity.getRemoteId());
      if (space == null) {
        return null;
      }
      ownerHomePath = getGroupsPath(nodeHierarchyCreator) + space.getGroupId();
    } else {
      ownerHomePath = getUserHomePath(nodeHierarchyCreator, systemProvider, ownerIdentity.getRemoteId());
    }
    Node binFolder = walkRecycleBinFolder(systemSession, trashHomePath, ownerHomePath, false);
    if (binFolder != null || !create) {
      return binFolder;
    }
    // A level is missing: the levels are walked again under the lock, so that
    // two first deletions of a drive never create the same level twice.
    synchronized (RECYCLE_BIN_FOLDER_LOCK) {
      return walkRecycleBinFolder(systemSession, trashHomePath, ownerHomePath, true);
    }
  }

  private static Node walkRecycleBinFolder(Session systemSession,
                                           String trashHomePath,
                                           String ownerHomePath,
                                           boolean create) throws RepositoryException {
    Node level = (Node) systemSession.getItem(trashHomePath);
    String levelNodeType = level.getPrimaryNodeType().getName();
    boolean firstLevel = true;
    for (String levelName : ownerHomePath.split("/")) {
      if (levelName.isEmpty()) {
        continue;
      }
      Node nextLevel = findRecycleBinFolderLevel(level, levelName);
      if (nextLevel == null) {
        if (!create) {
          return null;
        }
        nextLevel = createRecycleBinFolderLevel(systemSession, level, levelName, levelNodeType, firstLevel);
      }
      level = nextLevel;
      firstLevel = false;
    }
    return level;
  }

  private static Node findRecycleBinFolderLevel(Node parent, String levelName) throws RepositoryException {
    NodeIterator sameNameNodes = parent.getNodes(levelName);
    while (sameNameNodes.hasNext()) {
      Node sameNameNode = sameNameNodes.nextNode();
      if (sameNameNode.isNodeType(NodeTypeConstants.EXO_RECYCLE_BIN_FOLDER)) {
        return sameNameNode;
      }
    }
    return null;
  }

  private static Node createRecycleBinFolderLevel(Session systemSession,
                                                  Node parent,
                                                  String levelName,
                                                  String levelNodeType,
                                                  boolean firstLevel) throws RepositoryException {
    try {
      Node level = parent.addNode(levelName, levelNodeType);
      level.addMixin(NodeTypeConstants.EXO_RECYCLE_BIN_FOLDER);
      if (firstLevel) {
        // Adding the mixin copies the parent's entries, which setPermissions
        // then replaces: a permission map cannot be empty.
        level.addMixin(NodeTypeConstants.EXO_PRIVILEGEABLE);
        Map<String, String[]> systemOnly = new HashMap<>();
        systemOnly.put(IdentityConstants.SYSTEM, PermissionType.ALL);
        ((ExtendedNode) level).setPermissions(systemOnly);
      }
      systemSession.save();
      // A node added under the trash home may be marked as a deleted item by
      // an action of the repository: a bin folder is never one, and a marked
      // one would be cleaned with the deleted items. The action writes in a
      // session of its own during the save, which the node read before the
      // save does not show: the level is read again through the session.
      level = (Node) systemSession.getItem(level.getPath());
      if (level.isNodeType(NodeTypeConstants.EXO_RESTORE_LOCATION)) {
        level.removeMixin(NodeTypeConstants.EXO_RESTORE_LOCATION);
        systemSession.save();
      }
      return level;
    } catch (RepositoryException | RuntimeException e) {
      systemSession.refresh(false);
      throw e;
    }
  }

  private static String getPersonalDriveCandidate(String path, String usersHomePath) {
    int privateIndex = path.indexOf("/" + USER_PRIVATE_ROOT_NODE + "/", usersHomePath.length());
    int publicIndex = path.indexOf("/" + USER_PUBLIC_ROOT_NODE + "/", usersHomePath.length());
    int driveIndex;
    if (privateIndex < 0) {
      driveIndex = publicIndex;
    } else if (publicIndex < 0) {
      driveIndex = privateIndex;
    } else {
      driveIndex = Math.min(privateIndex, publicIndex);
    }
    if (driveIndex <= usersHomePath.length()) {
      return null;
    }
    String userHomePath = path.substring(0, driveIndex);
    return userHomePath.substring(userHomePath.lastIndexOf('/') + 1);
  }

  /** The path of the home of a user, read with the system provider given. */
  public static String getUserHomePath(NodeHierarchyCreator nodeHierarchyCreator,
                                        SessionProvider systemProvider,
                                        String username) throws RepositoryException {
    try {
      return nodeHierarchyCreator.getUserNode(systemProvider, username).getPath();
    } catch (RepositoryException e) {
      throw e;
    } catch (Exception e) {
      throw new RepositoryException("Can't read the home of user " + username, e);
    }
  }

  @SneakyThrows
  private static boolean hasProperty(Node node, String propertyName) {
    return node.hasProperty(propertyName);
  }

  @SneakyThrows
  private static Calendar getPropertyDate(Node node, String propertyName) {
    return node.getProperty(propertyName).getDate();
  }

}
