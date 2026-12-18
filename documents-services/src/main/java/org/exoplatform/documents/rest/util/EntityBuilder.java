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
package org.exoplatform.documents.rest.util;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.collections.MapUtils;
import org.apache.commons.lang3.StringUtils;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.model.*;
import org.exoplatform.documents.rest.model.*;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.PublicDocumentAccessService;
import org.exoplatform.documents.utils.DeletedUserUtils;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.metadata.MetadataService;
import org.exoplatform.social.metadata.model.MetadataItem;
import org.exoplatform.social.metadata.model.MetadataObject;
import org.exoplatform.social.rest.entity.MetadataItemEntity;

public class EntityBuilder {
  private static final Log    LOG                       = ExoLogger.getExoLogger(EntityBuilder.class);

  private static final String FILE_METADATA_OBJECT_TYPE = "file";

  private static final String        SPACE_PATH_PREFIX = "/Groups/spaces/";

  /** The roles a space collaborator can hold */
  private static final Set<String>   SPACE_ROLES       = Set.of(PermissionRole.ALL.name(),
                                                                  PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name());

  public static final String         USER_PRIVATE_ROOT_NODE           = "/Private";

  public static final String         USER_PUBLIC_ROOT_NODE           = "/Public";

  public static final String         GROUP_PROVIDER_ID               = "group";

  private EntityBuilder() {
  }

  public static List<AbstractNodeEntity> toDocumentItemEntities(DocumentFileService documentFileService,
                                                                IdentityManager identityManager,
                                                                SpaceService spaceService,
                                                                MetadataService metadataService,
                                                                PublicDocumentAccessService publicDocumentAccessService,
                                                                List<? extends AbstractNode> documents,
                                                                String expand,
                                                                long authenticatedUserId) {
    // The public access links of the whole page are read at once. Only a node
    // holding an access list shows whether it has one.
    List<String> nodeIds = documents.stream()
                                    .filter(document -> document.getAcl() != null)
                                    .map(AbstractNode::getId)
                                    .filter(Objects::nonNull)
                                    .toList();
    Set<String> linkedNodeIds = nodeIds.isEmpty() ? Collections.emptySet()
                                                  : publicDocumentAccessService.getDocumentIdsWithPublicAccess(nodeIds);
    return documents.stream()
                    .map(document -> toNodeEntity(documentFileService,
                                                  identityManager,
                                                  spaceService,
                                                  metadataService,
                                                  linkedNodeIds::contains,
                                                  document,
                                                  expand,
                                                  authenticatedUserId))
                    .collect(Collectors.toList());
  }

  public static List<AbstractNode> toAbstractNodes(List<AbstractNodeEntity> documents) {
    return documents.stream().map(EntityBuilder::toAbstractNode).toList();
  }

  public static AbstractNode toAbstractNode(AbstractNodeEntity document) {

    if (document.isFolder()) {
      AbstractNode node = new FolderNode();
      node.setId(document.getId());
      node.setPath(document.getPath());
      node.setName(document.getName());
      node.setHidden(document.isHidden());
      return node;
    } else {
      AbstractNode node = new FileNode();
      node.setId(document.getId());
      node.setPath(document.getPath());
      node.setName(document.getName());
      node.setHidden(document.isHidden());
      return node;
    }
  }

  public static AbstractNodeEntity toDocumentItemEntity(DocumentFileService documentFileService,
                                                        IdentityManager identityManager,
                                                        SpaceService spaceService,
                                                        MetadataService metadataService,
                                                        PublicDocumentAccessService publicDocumentAccessService,
                                                        AbstractNode document,
                                                        String expand,
                                                        long authenticatedUserId) {
    return toNodeEntity(documentFileService,
                        identityManager,
                        spaceService,
                        metadataService,
                        publicDocumentAccessService::hasDocumentPublicAccess,
                        document,
                        expand,
                        authenticatedUserId);
  }

  private static AbstractNodeEntity toNodeEntity(DocumentFileService documentFileService,
                                                 IdentityManager identityManager,
                                                 SpaceService spaceService,
                                                 MetadataService metadataService,
                                                 Predicate<String> hasPublicAccess,
                                                 AbstractNode document,
                                                 String expand,
                                                 long authenticatedUserId) {
    List<String> expandProperties =
                                  StringUtils.isBlank(expand) ? Collections.emptyList()
                                                              : Arrays.asList(StringUtils.split(expand.replaceAll(" ", ""), ","));

    if (document instanceof FileNode) {
      return toFileEntity(documentFileService,
                          identityManager,
                          spaceService,
                          metadataService,
                          hasPublicAccess,
                          (FileNode) document,
                          expandProperties,
                          authenticatedUserId);
    } else if (document instanceof FolderNode) {
      return toFolderEntity(documentFileService,
                            identityManager,
                            spaceService,
                            metadataService,
                            hasPublicAccess,
                            (FolderNode) document,
                            expandProperties,
                            authenticatedUserId);
    }
    return null;
  }

  public static FileNodeEntity toFileEntity(DocumentFileService documentFileService,
                                            IdentityManager identityManager,
                                            SpaceService spaceService,
                                            MetadataService metadataService,
                                            Predicate<String> hasPublicAccess,
                                            FileNode file,
                                            List<String> expandProperties,
                                            long authenticatedUserId) {
    FileNodeEntity fileEntity = new FileNodeEntity();
    toNode(documentFileService,
           identityManager,
           spaceService,
           metadataService,
           hasPublicAccess,
           file,
           fileEntity,
           expandProperties,
           authenticatedUserId);
    fileEntity.setLinkedFileId(file.getLinkedFileId());
    fileEntity.setVersionnedFileId(file.getVersionnedFileId());
    fileEntity.setMimeType(file.getMimeType());
    fileEntity.setSize(file.getSize());
    fileEntity.setSizeWithVersions(file.getSizeWithVersions());
    fileEntity.setViews(file.getViews());
    fileEntity.setCategoryIds(file.getCategoryIds());
    fileEntity.setHidden(file.isHidden());
    if (expandProperties.contains("versions")) {
      fileEntity.setVersions(toVersionEntities(identityManager,
                                               documentFileService.getFileVersions(file.getId(), RestUtils.getCurrentUser())));
    }
    return fileEntity;
  }

  public static FileVersionsEntity toVersionEntities(IdentityManager identityManager, List<FileVersion> versions) {
    List<FileVersionEntity> versionEntities = versions.stream()
                                                      .map(version -> toVersionEntity(identityManager, version))
                                                      .collect(Collectors.toList());
    return new FileVersionsEntity(versionEntities, versionEntities.size(), 0L, 0L);
  }
  
  public static FileVersionEntity toVersionEntity(IdentityManager identityManager, FileVersion fileVersion) {
    FileVersionEntity fileVersionEntity = new FileVersionEntity();
    fileVersionEntity.setId(fileVersion.getId());
    fileVersionEntity.setFrozenId(fileVersion.getFrozenId());
    fileVersionEntity.setOriginId(fileVersion.getOriginId());
    fileVersionEntity.setVersionNumber(fileVersion.getVersionNumber());
    fileVersionEntity.setTitle(fileVersion.getTitle());
    fileVersionEntity.setCreatedDate(fileVersion.getCreatedDate());
    fileVersionEntity.setSize(fileVersion.getSize());
    fileVersionEntity.setAuthor(fileVersion.getAuthor());
    Identity author = fileVersion.getAuthor() == null ? null : identityManager.getOrCreateUserIdentity(fileVersion.getAuthor());
    fileVersionEntity.setAuthorFullName(DeletedUserUtils.getFullName(author, fileVersion.getAuthorFullName()));
    fileVersionEntity.setSummary(fileVersion.getSummary());
    fileVersionEntity.setCurrent(fileVersion.isCurrent());
    return  fileVersionEntity;
  }
  public static FolderNodeEntity toFolderEntity(DocumentFileService documentFileService,
                                                IdentityManager identityManager,
                                                SpaceService spaceService,
                                                MetadataService metadataService,
                                                Predicate<String> hasPublicAccess,
                                                FolderNode folder,
                                                List<String> expandProperties,
                                                long authenticatedUser) {
    FolderNodeEntity folderEntity = new FolderNodeEntity();
    toNode(documentFileService,
           identityManager,
           spaceService,
           metadataService,
           hasPublicAccess,
           folder,
           folderEntity,
           expandProperties,
           authenticatedUser);
    return folderEntity;
  }

  public static List<BreadCrumbItemEntity> toBreadCrumbItemEntities(List<BreadCrumbItem> folders) {
    List<BreadCrumbItemEntity>  brList = new ArrayList<>();
    for(BreadCrumbItem breadCrumbItem : folders) {
      BreadCrumbItemEntity breadCrumbItemEntity = new BreadCrumbItemEntity(breadCrumbItem.getId(),
              breadCrumbItem.getName(),
              breadCrumbItem.getTechnicalName(),
              breadCrumbItem.getPath(),
              breadCrumbItem.isSymlink(),
              breadCrumbItem.getAccessList(),
              breadCrumbItem.getSourceID());

      brList.add(breadCrumbItemEntity);
      if(breadCrumbItem.isSymlink()) {
        for(int i = brList.size() - 1; i > 0 ; i--) {
          brList.get(i - 1).setPath(brList.get(i).getPath() + "/" + brList.get(i - 1).getTechnicalName());
        }
      }
    }
    Collections.reverse(brList);
    return brList;
  }

  public static List<FullTreeItemEntity> toFullTreeItemEntities(List<FullTreeItem> folders, long ownerId) {
    List<FullTreeItemEntity>  brList = new ArrayList<>();
    brList = folders.stream()
            .map(document -> {
              document.getChildren().forEach(child -> child.setOwnerId(String.valueOf(ownerId)));
              return new FullTreeItemEntity(
                      document.getId(),
                      document.getName(),
                      document.getPath(),
                      ownerId,
                      document.getChildren()
              );
            })
            .collect(Collectors.toList());
    Collections.reverse(brList);
    return brList;
  }

  private static void toNode(DocumentFileService documentFileService,
                             IdentityManager identityManager,
                             SpaceService spaceService,
                             MetadataService metadataService,
                             Predicate<String> hasPublicAccess,
                             AbstractNode node,
                             AbstractNodeEntity nodeEntity,
                             List<String> expandProperties,
                             long authenticatedUserId) {
    try {
      nodeEntity.setId(node.getId());
      nodeEntity.setPath(node.getPath());
      nodeEntity.setName(encodeName(node));
      nodeEntity.setDatasource(node.getDatasource());
      nodeEntity.setDescription(node.getDescription());
      nodeEntity.setAcl(toNodePermissionEntity(documentFileService,
                                               node,
                                               identityManager,
                                               spaceService,
                                               hasPublicAccess,
                                               getCurrentAclIdentity()));
      nodeEntity.setCreatedDate(node.getCreatedDate());
      nodeEntity.setCreatorUserName(node.getCreatorUserName());
      nodeEntity.setModifiedDate(node.getModifiedDate());
      nodeEntity.setParentFolderId(node.getParentFolderId());
      nodeEntity.setSourceID(node.getSourceID());
      nodeEntity.setCloudDriveFolder(node.isCloudDriveFolder());
      nodeEntity.setCloudDriveFile(node.isCloudDriveFile());
      nodeEntity.setVersionNumber(node.getVersionNumber());
      nodeEntity.setVersionable(node.isVersionable());
      nodeEntity.setHidden(node.isHidden());
      if ((node instanceof FolderNode)) {
        ((FolderNodeEntity)nodeEntity).setPath(((FolderNode)node).getPath());
      }

      if (expandProperties.contains("creator") && node.getCreatorId() > 0) {
        nodeEntity.setCreatorIdentity(toIdentityEntity(identityManager, spaceService, node.getCreatorId()));
      }
      if (expandProperties.contains("modifier") && node.getModifierId() > 0) {
        nodeEntity.setModifierIdentity(toIdentityEntity(identityManager, spaceService, node.getModifierId()));
      }
      if (expandProperties.contains("owner")) {
        long ownerId = node.getOwnerId();
        if (ownerId <= 0) {
          Identity ownerIdentity = getOwnerIdentityFromNodePath(node.getPath(), identityManager, spaceService);
          nodeEntity.setOwnerIdentity(toIdentityEntity(ownerIdentity, spaceService));
        } else {
          nodeEntity.setOwnerIdentity(toIdentityEntity(identityManager, spaceService, node.getOwnerId()));
        }
      }
      if (expandProperties.contains("auditTrails")) {
        // TODO (documentFileService.getNodeAuditTrails) think of using limit of
        // file auditTrails to retrieve. In listing, we need only latest activity,
        // so limit = 1
      }
      if (expandProperties.contains("metadatas")) {
        List<MetadataItem> metadataItems = metadataService.getMetadataItemsByObject(new MetadataObject(FILE_METADATA_OBJECT_TYPE,
                                                                                                       node.getId()));
        Map<String, List<MetadataItem>> metadatas = new HashMap<>();
        metadataItems.forEach(metadataItem -> {
          String type = metadataItem.getMetadata().getType().getName();
          if (metadatas.get(type) == null) {
            metadatas.put(type, new ArrayList<>());
          }
          metadatas.get(type).add(metadataItem);
        });
        nodeEntity.setFavorite(metadatas.containsKey("favorites"));
        nodeEntity.setMetadatas(retrieveMetadataItems(metadatas, authenticatedUserId));
      }

      if (expandProperties.contains("breadcrumb") && (node instanceof FolderNode)) {
        ((FolderNodeEntity)nodeEntity).setBreadcrumb(getBreadCrumbs(documentFileService, node, authenticatedUserId));
      }
    } catch (Exception e) {
      LOG.error("==== exception occured when converting node with ID = {} and name = {}", node.getId(), node.getName(), e);
    }
  }

  /**
   * Decode node name if it is already encoded
   * @param node its name
   * @return decoded node name
   */
  private static String encodeName(AbstractNode node) {
    String nodeName = node.getName();
    if(StringUtils.isNotBlank(nodeName)) {
      try {
        nodeName = URLDecoder.decode(nodeName.replace("+", "%2B"), StandardCharsets.UTF_8);
      } catch (IllegalArgumentException iae) {
        // nothing to do
      }
    }
    return nodeName;
  }

  /**
   * Builds the access entity of a node for the caller. Its {@code collaborators}
   * list is built from the entries
   * {@link DocumentFileService#getCollaborators(NodePermission, org.exoplatform.services.security.Identity)}
   * returns for the caller, the service deciding which entries of the node's
   * access the caller may see. The access flags and the visibility are computed
   * from the whole list of entries, whatever the caller sees of it.
   *
   * @param documentFileService the documents service
   * @param node the node whose access is built, holding the access computed for
   *          the caller
   * @param identityManager the identity manager
   * @param spaceService the space service
   * @param hasPublicAccess tells whether a node id has a public access link
   * @param aclIdentity the caller's security identity, {@code null} when there is
   *          none
   * @return the node's access entity, {@code null} when the node holds none
   */
  private static NodePermissionEntity toNodePermissionEntity(DocumentFileService documentFileService,
                                                             AbstractNode node,
                                                             IdentityManager identityManager,
                                                             SpaceService spaceService,
                                                             Predicate<String> hasPublicAccess,
                                                             org.exoplatform.services.security.Identity aclIdentity) {
    String path = node.getPath();
    NodePermission nodePermission = node.getAcl();
    if(nodePermission == null) return null;
    boolean allCanRead = false;
    boolean allCanEdit = false;
    Identity identity = getOwnerIdentityFromNodePath(path, identityManager, spaceService);
    List<PermissionEntry> permissions = nodePermission.getPermissions();
    // In its creator's own personal drive, JCRDocumentFileStorage#updatePermissions writes the
    // creator (exo:owner) with PermissionType.ALL on every save, which the JCR stores as one entry
    // per permission type (read, add_node, set_property, remove). There, a creator entry granting
    // edit is that default and is hidden; a creator holding only "read" was saved as a read
    // collaborator, and is listed. Elsewhere no save writes the creator's entry by default: an
    // entry naming the creator is an explicit share, listed so that a save keeps it.
    String creatorId = String.valueOf(node.getCreatorId());
    boolean creatorCanEdit = nodePermission.isInCreatorPersonalDrive()
        && permissions.stream()
                      .anyMatch(permissionEntry -> permissionEntry.getIdentity().getId().equals(creatorId)
                          && isEditPermission(permissionEntry.getPermission()));
    // The access flags come from the whole list of entries, whatever the caller sees of it.
    for(PermissionEntry permissionEntry : permissions){
      if (creatorCanEdit && permissionEntry.getIdentity().getId().equals(creatorId)) {
        continue;
      }
      if(identity != null && permissionEntry.getIdentity().getId().equals(identity.getId())){
        if (permissionEntry.getPermission().equals("read") && permissionEntry.getRole().equals(PermissionRole.ALL.name()) && identity.isSpace()) {
          allCanRead = true;
        }
        if (permissionEntry.getRole().equals(PermissionRole.ALL.name()) && isEditPermission(permissionEntry.getPermission()) && identity.isSpace()) {
          allCanEdit = true;
        }
      }
    }
    // The collaborators come from the entries the service gives the caller.
    List<PermissionEntry> visibleEntries = documentFileService.getCollaborators(nodePermission, aclIdentity);
    Map<String, PermissionEntryEntity> map = toCollaboratorEntities(visibleEntries,
                                                                    creatorCanEdit ? creatorId : null,
                                                                    identity,
                                                                    spaceService);
    boolean isPublic = nodePermission.isPublic();
    boolean hasPublicAccessLink = hasPublicAccess.test(node.getId());
    String visibilityChoice;
    if (isPublic && !hasPublicAccessLink) {
      visibilityChoice = Visibility.ANYONE.name();
    } else if (isPublic && hasPublicAccessLink) {
      visibilityChoice = Visibility.COLLABORATORS_AND_PUBLIC_ACCESS.name();
    } else if (allCanRead) {
      visibilityChoice = Visibility.ALL_MEMBERS.name();
    } else {
      visibilityChoice = Visibility.SPECIFIC_COLLABORATOR.name();
    }
    return new NodePermissionEntity(nodePermission.isCanAccess(),
                                    nodePermission.isCanEdit(),
                                    nodePermission.isCanDelete(),
                                    allCanEdit,
                                    visibilityChoice,
                                    new ArrayList<>(map.values()),
                                    nodePermission.isCanManageAccess(),
                                    nodePermission.isKeptInsideSpace(),
                                    nodePermission.getSpacePrettyName(),
                                    nodePermission.isCanAdd(),
                                    nodePermission.isParentCanAdd());
  }

  /**
   * Lists the collaborators of a node from the entries the caller may see, one
   * per identity. An identity that holds an edit entry is listed as an editor,
   * else as a reader, with the role of its widest entry and its other
   * roles beside it. The node's creator is left out when the creator holds
   * an edit entry, and so is the identity of the drive the node's path
   * belongs to.
   *
   * @param entries the entries the documents service gives the caller
   * @param hiddenCreatorId the identity id of the node's creator when the
   *          creator holds an edit entry, {@code null} when the creator is
   *          listed as any other identity
   * @param ownerIdentity the identity of the drive the node's path belongs to,
   *          {@code null} when the path belongs to none
   * @param spaceService the space service
   * @return the collaborators by provider id and remote id of their identity
   */
  private static Map<String, PermissionEntryEntity> toCollaboratorEntities(List<PermissionEntry> entries,
                                                                           String hiddenCreatorId,
                                                                           Identity ownerIdentity,
                                                                           SpaceService spaceService) {
    Map<String, PermissionEntryEntity> collaborators = new HashMap<>();
    // Whether each role of a collaborator grants edit, by collaborator
    Map<String, Map<String, Boolean>> rolesByCollaborator = new HashMap<>();
    for (PermissionEntry permissionEntry : entries) {
      String identityId = permissionEntry.getIdentity().getId();
      boolean hidden = identityId.equals(hiddenCreatorId) || (ownerIdentity != null && identityId.equals(ownerIdentity.getId()));
      if (!hidden) {
        // A user and a space may share a name: a collaborator is its provider and its name
        String collaboratorKey = permissionEntry.getIdentity().getProviderId() + ":" + permissionEntry.getIdentity().getRemoteId();
        rolesByCollaborator.computeIfAbsent(collaboratorKey, key -> new HashMap<>())
                           .merge(permissionEntry.getRole(), isEditPermission(permissionEntry.getPermission()), Boolean::logicalOr);
        PermissionEntryEntity listedEntry = collaborators.get(collaboratorKey);
        if (listedEntry == null || isWiderThanRow(permissionEntry, listedEntry)) {
          collaborators.put(collaboratorKey, toPermissionEntryEntity(permissionEntry, spaceService));
        }
      }
    }
    // A row shows one role: the collaborator's other roles ride along, so that a save writes them back
    collaborators.forEach((collaboratorKey, row) -> {
      Map<String, String> otherRoles = new HashMap<>();
      rolesByCollaborator.get(collaboratorKey).forEach((role, edit) -> {
        if (role != null && !role.equals(row.getRole())) {
          otherRoles.put(role, Boolean.TRUE.equals(edit) ? "edit" : "read");
        }
      });
      if (!otherRoles.isEmpty()) {
        row.setOtherRoles(otherRoles);
      }
    });
    return collaborators;
  }

  private static org.exoplatform.services.security.Identity getCurrentAclIdentity() {
    ConversationState conversationState = ConversationState.getCurrent();
    return conversationState == null ? null : conversationState.getIdentity();
  }

  private static PermissionEntryEntity toPermissionEntryEntity(PermissionEntry permissionEntry, SpaceService spaceService){
    if(permissionEntry == null) return null;
    String permission = "read";
    if(isEditPermission(permissionEntry.getPermission())){
      permission = "edit";
    }
    return new PermissionEntryEntity(toIdentityEntity(permissionEntry.getIdentity(),spaceService), permission, permissionEntry.getRole());
  }
  public static NodePermission toNodePermission(AbstractNodeEntity node, DocumentFileService documentFileService, SpaceService spaceService, IdentityManager identityManager){
    if(node.getAcl() == null) return null;
    NodePermissionEntity nodePermissionEntity = node.getAcl();
    Identity identity = getOwnerIdentityFromNodePath(node.getPath(), identityManager, spaceService);
    if(identity!=null){
      List<PermissionEntryEntity> collaborators = nodePermissionEntity.getCollaborators();
      List<PermissionEntry> permissions = new ArrayList<>();
      Map<Long,String> toShare = new HashMap<>();
      Map<Long,String> toNotify = new HashMap<>();
      String invitedGroupId = null;

      for(PermissionEntryEntity permissionEntryEntity : collaborators){
        if (permissionEntryEntity.getIdentity().getProviderId().equals("space")) {
          toShare.put(Long.valueOf(identityManager.getOrCreateSpaceIdentity(permissionEntryEntity.getIdentity().getRemoteId()).getId()), permissionEntryEntity.getPermission());
          PermissionEntry row = toPermissionEntry(permissionEntryEntity, identityManager);
          permissions.add(row);
          permissions.addAll(toOtherRoleEntries(permissionEntryEntity, row));
        } else if(permissionEntryEntity.getIdentity().getProviderId().equals("group")){
            permissions.add(toPermissionEntry(permissionEntryEntity, identityManager));
        } else {
          try {
            //check if the owner is a space and the destination is a member of this space
            if (identity.isSpace() && spaceService.isMember(spaceService.getSpaceByPrettyName(identity.getRemoteId()), permissionEntryEntity.getIdentity().getRemoteId())) {
              toNotify.put(Long.valueOf(identityManager.getOrCreateUserIdentity(permissionEntryEntity.getIdentity().getRemoteId()).getId()),permissionEntryEntity.getPermission());
              toShare.put(Long.valueOf(identityManager.getOrCreateUserIdentity(permissionEntryEntity.getIdentity().getRemoteId()).getId()),permissionEntryEntity.getPermission());
            } else {
              toShare.put(Long.valueOf(identityManager.getOrCreateUserIdentity(permissionEntryEntity.getIdentity().getRemoteId()).getId()),permissionEntryEntity.getPermission());
            }
            permissions.add(toPermissionEntry(permissionEntryEntity, identityManager));
          } catch (Exception exception) {
            LOG.error(exception.getMessage(), exception);
          }
        }
      }
      if (nodePermissionEntity.getVisibilityChoice().equals(Visibility.ALL_MEMBERS.name())
          || nodePermissionEntity.getVisibilityChoice().equals(Visibility.COLLABORATORS_AND_PUBLIC_ACCESS.name())
          || nodePermissionEntity.getVisibilityChoice().equals(Visibility.ANYONE.name())) {
        permissions.add(new PermissionEntry(identity,"read", PermissionRole.ALL.name()));
        if(nodePermissionEntity.isAllMembersCanEdit()){
          permissions.add(new PermissionEntry(identity,"edit",PermissionRole.ALL.name()));
        } else {
          permissions.add(new PermissionEntry(identity,"edit",PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name()));
        }
      }
      if (nodePermissionEntity.getVisibilityChoice().equals(Visibility.SPECIFIC_COLLABORATOR.name())) {
        permissions.add(new PermissionEntry(identity,"edit",PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name()));
      }
      return new NodePermission(nodePermissionEntity.isCanAccess(),
                                nodePermissionEntity.isCanEdit(),
                                nodePermissionEntity.isCanDelete(),
                                nodePermissionEntity.getVisibilityChoice()
                                                    .equals(Visibility.ANYONE.name())
                                                    || nodePermissionEntity.getVisibilityChoice()
                                                                           .equals(Visibility.COLLABORATORS_AND_PUBLIC_ACCESS.name()),
                                permissions,
                                toShare,
                                toNotify,
                                null);
    }
    return null;
  }

  public static Identity getOwnerIdentityFromNodePath(String path, IdentityManager identityManager, SpaceService spaceService){
    Identity identity = null;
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
  private static PermissionEntry toPermissionEntry(PermissionEntryEntity permissionEntryEntity, IdentityManager identityManager){
    if(permissionEntryEntity == null) return null;
    Identity identity = null;
    if(permissionEntryEntity.getIdentity().getProviderId().equals("space")){
      identity = identityManager.getOrCreateSpaceIdentity(permissionEntryEntity.getIdentity().getRemoteId());
    } else if (permissionEntryEntity.getIdentity().getProviderId().equals("group")) {
      identity = new Identity(permissionEntryEntity.getIdentity().getProviderId(), permissionEntryEntity.getIdentity().getRemoteId());
    } else {
      identity = identityManager.getOrCreateUserIdentity(permissionEntryEntity.getIdentity().getRemoteId());
    }
    if(identity == null) return null;
    // A collaborator read back as a space's managers, redactors and publishers is written back as them
    String role = PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name().equals(permissionEntryEntity.getRole()) ? PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name()
                                                                                                             : PermissionRole.ALL.name();
    return new PermissionEntry(identity, permissionEntryEntity.getPermission(), role);
  }

  /**
   * @param collaborator a space collaborator as the drawer sends it
   * @param row the entry of the collaborator's row
   * @return an entry for each other role of the collaborator: a role other
   *         than the row's, ALL or MANAGERS_REDACTORS_PUBLISHERS, at its
   *         permission, "read" or "edit", and at most at the row's, so that
   *         a row set to view sets every role of its collaborator to view
   */
  private static List<PermissionEntry> toOtherRoleEntries(PermissionEntryEntity collaborator, PermissionEntry row) {
    if (row == null || MapUtils.isEmpty(collaborator.getOtherRoles())) {
      return List.of();
    }
    List<PermissionEntry> entries = new ArrayList<>();
    collaborator.getOtherRoles().forEach((role, permission) -> {
      if (SPACE_ROLES.contains(role) && !role.equals(row.getRole()) && ("read".equals(permission) || "edit".equals(permission))) {
        entries.add(new PermissionEntry(row.getIdentity(), "read".equals(row.getPermission()) ? "read" : permission, role));
      }
    });
    return entries;
  }

  public static Map<String, List<MetadataItemEntity>> retrieveMetadataItems(Map<String, List<MetadataItem>> metadatas,
                                                                            long authentiatedUserId) {
    if (MapUtils.isEmpty(metadatas)) {
      return null;// NOSONAR
    }
    Map<String, List<MetadataItemEntity>> fileMetadatasToPublish = new HashMap<>();
    Set<Map.Entry<String, List<MetadataItem>>> metadataEntries = metadatas.entrySet();
    for (Map.Entry<String, List<MetadataItem>> metadataEntry : metadataEntries) {
      String metadataType = metadataEntry.getKey();
      List<MetadataItem> metadataItems = metadataEntry.getValue();
      if (MapUtils.isNotEmpty(metadatas)) {
        List<MetadataItemEntity> activityMetadataEntities =
                                                          metadataItems.stream()
                                                                       .filter(metadataItem -> metadataItem.getMetadata()
                                                                                                           .getAudienceId() == 0
                                                                           || metadataItem.getMetadata()
                                                                                          .getAudienceId() == authentiatedUserId)
                                                                       .map(metadataItem -> new MetadataItemEntity(metadataItem.getId(),
                                                                                                                   metadataItem.getMetadata()
                                                                                                                               .getName(),
                                                                                                                   metadataItem.getObjectType(),
                                                                                                                   metadataItem.getObjectId(),
                                                                                                                   metadataItem.getParentObjectId(),
                                                                                                                   metadataItem.getCreatorId(),
                                                                                                                   metadataItem.getMetadata()
                                                                                                                               .getAudienceId(),
                                                                                                                   metadataItem.getProperties()))
                                                                       .collect(Collectors.toList());
        if (CollectionUtils.isNotEmpty(activityMetadataEntities)) {
          fileMetadatasToPublish.put(metadataType, activityMetadataEntities);
        }
      }
    }
    return fileMetadatasToPublish;
  }

  public static List<BreadCrumbItemEntity> getBreadCrumbs (DocumentFileService documentFileService,
                                                           AbstractNode node,
                                                           long authenticatedUserId){
    try {
      return toBreadCrumbItemEntities(documentFileService.getBreadcrumb(0, node.getId(),"",authenticatedUserId));
    } catch (IllegalAccessException e) {
      LOG.error("Cannot get folder breadcrumb, Current user is not allowed to access the folder");
    } catch (ObjectNotFoundException e) {
      LOG.error("Cannot get folder breadcrumb, node folder not found");
    }
    return new ArrayList<>();
  }

  public static IdentityEntity toIdentityEntity(IdentityManager identityManager, SpaceService spaceService, long identityId) {
    Identity identity = identityManager.getIdentity(identityId);
    if (identity == null) {
      return null;
    }
    IdentityEntity identityEntity = new IdentityEntity();
    identityEntity.setId(identity.getId());
    identityEntity.setProviderId(identity.getProviderId());
    identityEntity.setRemoteId(identity.getRemoteId());
    if (identity.isUser()) {
      String fullName = DeletedUserUtils.getFullName(identity, identity.getProfile().getFullName());
      identityEntity.setName(fullName);
      identityEntity.setFullname(fullName);
      identityEntity.setAvatar(DeletedUserUtils.getAvatarUrl(identity, identity.getProfile().getAvatarUrl()));
    } else if (identity.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(identity.getRemoteId());
      if (space != null) {
        identityEntity.setName(space.getDisplayName());
        identityEntity.setAvatar(space.getAvatarUrl());
      }
    }
    return identityEntity;
  }

  public static IdentityEntity toIdentityEntity(Identity identity, SpaceService spaceService) {
    if (identity == null) {
      return null;
    }
    IdentityEntity identityEntity = new IdentityEntity();
    identityEntity.setId(identity.getId());
    identityEntity.setProviderId(identity.getProviderId());
    identityEntity.setRemoteId(identity.getRemoteId());
    if (identity.isUser()) {
      identityEntity.setName(DeletedUserUtils.getFullName(identity, identity.getProfile().getFullName()));
      identityEntity.setAvatar(DeletedUserUtils.getAvatarUrl(identity, identity.getProfile().getAvatarUrl()));
    } else if (identity.isSpace()) {
      Space space = spaceService.getSpaceByPrettyName(identity.getRemoteId());
      if (space != null) {
        identityEntity.setName(space.getDisplayName());
        identityEntity.setAvatar(space.getAvatarUrl());
      }
    } else if (identity.getProviderId().equals(GROUP_PROVIDER_ID))
      identityEntity.setName(identity.getProfile().getFullName());
    return identityEntity;
  }
  /**
   * @param entry an access entry of the collaborator the row shows
   * @param row the collaborator's row read so far
   * @return whether the entry gives more than the row: edit where the row
   *         has view, or, at the same permission, a space's whole group where
   *         the row has its managers, redactors and publishers, so that the
   *         row does not depend on the order the entries are stored in
   */
  private static boolean isWiderThanRow(PermissionEntry entry, PermissionEntryEntity row) {
    boolean edit = isEditPermission(entry.getPermission());
    if (edit != "edit".equals(row.getPermission())) {
      return edit;
    }
    return PermissionRole.ALL.name().equals(entry.getRole())
        && PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name().equals(row.getRole());
  }

  private static boolean isEditPermission(String permission){
    return  permission.contains("add_node") || permission.contains("set_property") || permission.contains("remove");
  }

  /**
   * The state asked for a document's public link: a link with no expiration
   * date never expires.
   */
  public static PublicLinkChange toPublicLinkChange(PublicLinkChangeEntity publicLinkChangeEntity) {
    if (publicLinkChangeEntity == null) {
      return null;
    }
    Long expirationDate = publicLinkChangeEntity.getExpirationDate();
    return new PublicLinkChange(publicLinkChangeEntity.isEnabled(),
                                publicLinkChangeEntity.getPassword(),
                                expirationDate == null ? 0L : expirationDate,
                                publicLinkChangeEntity.isHasPassword());
  }

  public static PublicDocumentAccessEntity toPublicDocumentAccessEntity(PublicDocumentAccess publicDocumentAccess) {
    PublicDocumentAccessEntity publicDocumentAccessEntity = new PublicDocumentAccessEntity();
    publicDocumentAccessEntity.setNodeId(publicDocumentAccess.getNodeId());
    publicDocumentAccessEntity.setExpirationDate(publicDocumentAccess.getExpirationDate());
    publicDocumentAccessEntity.setHasPassword(publicDocumentAccess.getPasswordHashKey() != null);
    publicDocumentAccessEntity.setDecodedPassword(publicDocumentAccess.getDecodedPassword());
    return publicDocumentAccessEntity;
  }

}
