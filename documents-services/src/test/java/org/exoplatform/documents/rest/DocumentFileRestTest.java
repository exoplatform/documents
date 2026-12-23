/*
 * Copyright (C) 2021 eXo Platform SAS.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, see<http://www.gnu.org/licenses/>.
 */

package org.exoplatform.documents.rest;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.*;

import javax.jcr.AccessDeniedException;
import javax.jcr.RepositoryException;
import javax.ws.rs.core.EntityTag;
import javax.ws.rs.core.Request;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.StreamingOutput;
import javax.ws.rs.core.UriInfo;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.DocumentSortField;
import org.exoplatform.documents.constant.FileListingType;
import org.exoplatform.documents.exception.DocumentContentRefusedException;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.exception.PublicLinkRefusedException;
import org.exoplatform.documents.exception.DownloadArchiveNotReadyException;
import org.exoplatform.documents.exception.DownloadEndedRefusedException;
import org.exoplatform.documents.constant.PublicLinkAccess;
import org.exoplatform.documents.model.*;
import org.exoplatform.documents.rest.model.*;
import org.exoplatform.documents.rest.util.EntityBuilder;
import org.exoplatform.documents.rest.util.RestUtils;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.DocumentFileServiceImpl;
import org.exoplatform.documents.service.ExternalDownloadService;
import org.exoplatform.documents.service.PublicDocumentAccessService;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.documents.webdav.service.DocumentWebDavService;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Authenticator;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.services.thumbnail.ImageThumbnailService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.identity.provider.SpaceIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.metadata.MetadataService;
import org.exoplatform.social.metadata.model.Metadata;
import org.exoplatform.social.metadata.model.MetadataItem;
import org.exoplatform.social.metadata.model.MetadataObject;
import org.exoplatform.social.metadata.model.MetadataType;

import io.meeds.analytics.api.service.AnalyticsService;
import io.meeds.portal.thumbnail.model.FileContent;
import io.meeds.social.space.security.SpaceSecurityAudit;
import jakarta.servlet.http.HttpServletRequest;

@RunWith(MockitoJUnitRunner.Silent.class)
public class DocumentFileRestTest {

  private static MockedStatic<RestUtils>     REST_UTILS     = mockStatic(RestUtils.class);

  private static MockedStatic<EntityBuilder> ENTITY_BUILDER = mockStatic(EntityBuilder.class);

  private DocumentFileStorage                documentFileStorage;

  private IdentityManager                    identityManager;

  private SpaceService                       spaceService;

  private IdentityRegistry                   identityRegistry;

  private MetadataService                    metadataService;

  private Authenticator                      authenticator;

  private DocumentFileServiceImpl            documentFileService;

  private DocumentWebDavService              documentWebDavService;

  private DocumentFileRest                   documentFileRest;

  private JCRDeleteFileStorage               jcrDeleteFileStorage;

  private ListenerService                    listenerService;

  private SettingService                     settingService;

  private PublicDocumentAccessService        publicDocumentAccessService;

  private ExternalDownloadService            externalDownloadService;

  private ImageThumbnailService              imageThumbnailService;

  private AnalyticsService                   analyticsService;

  private RepositoryService                  repositoryService;

  private NodeHierarchyCreator               nodeHierarchyCreator;

  private SessionProviderService             sessionProviderService;

  @Before
  public void setUp() {
    spaceService = mock(SpaceService.class);
    identityManager = mock(IdentityManager.class);
    identityRegistry = mock(IdentityRegistry.class);
    metadataService = mock(MetadataService.class);
    authenticator = mock(Authenticator.class);
    documentFileStorage = mock(DocumentFileStorage.class);
    jcrDeleteFileStorage = mock(JCRDeleteFileStorage.class);
    listenerService = mock(ListenerService.class);
    settingService = mock(SettingService.class);
    publicDocumentAccessService = mock(PublicDocumentAccessService.class);
    externalDownloadService = mock(ExternalDownloadService.class);
    imageThumbnailService = mock(ImageThumbnailService.class);
    documentWebDavService = mock(DocumentWebDavService.class);
    repositoryService = mock(RepositoryService.class);
    nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
    sessionProviderService = mock(SessionProviderService.class);
    documentFileService = new DocumentFileServiceImpl(documentFileStorage,
                                                       jcrDeleteFileStorage,
                                                       authenticator,
                                                       spaceService,
                                                       identityManager,
                                                       identityRegistry,
                                                       listenerService,
                                                       analyticsService,
                                                       imageThumbnailService,
                                                       repositoryService,
                                                       nodeHierarchyCreator,
                                                       sessionProviderService);
    documentFileRest = new DocumentFileRest(documentFileService,
                                            spaceService,
                                            identityManager,
                                            metadataService,
                                            settingService,
                                            publicDocumentAccessService,
                                            externalDownloadService,
                                            documentWebDavService);
  }

  @After
  public void teardown() throws Exception { // NOSONAR
    if (REST_UTILS != null) {
      REST_UTILS.close();
      REST_UTILS = null;
    }
    if (ENTITY_BUILDER != null) {
      ENTITY_BUILDER.close();
      ENTITY_BUILDER = null;
    }
  }

  @Test
  public void testGetDocumentItems() throws Exception {
    String username = "testuser";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);
    DocumentTimelineFilter filter = null;
    filter = new DocumentTimelineFilter(Long.valueOf(currentIdentity.getId()), null);
    filter.setFavorites(false);
    filter.setFileTypes("");
    when(identityRegistry.getIdentity(username)).thenReturn(userID);

    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getOrCreateIdentity(eq(OrganizationIdentityProvider.NAME), eq(username))).thenReturn(currentIdentity);

    String spacePrettyName = "spacetest";
    currentIdentity.setRemoteId(spacePrettyName);
    Space space = new Space();
    space.setPrettyName(spacePrettyName);
    org.exoplatform.services.security.Identity spaceID = new org.exoplatform.services.security.Identity(spacePrettyName);
    when(identityRegistry.getIdentity(spacePrettyName)).thenReturn(spaceID);
    when(spaceService.getSpaceByPrettyName(eq(spacePrettyName))).thenReturn(space);
    when(spaceService.hasAccessPermission(space, username)).thenReturn(true);

    FileVersionsEntity fileVersionsEntity = new FileVersionsEntity();
    fileVersionsEntity.setSize(50);
    fileVersionsEntity.setLimit(0);
    fileVersionsEntity.setOffset(0);

    FileNodeEntity fileEntities = new FileNodeEntity();
    fileEntities.setVersions(fileVersionsEntity);
    fileEntities.hashCode();

    List<AbstractNodeEntity> nodesEntities = new ArrayList<>();
    nodesEntities.add(fileEntities);

    List<FileNode> files = new ArrayList<>();

    FileNode file1 = new FileNode();
    file1.setLinkedFileId("1");
    file1.setVersionnedFileId("1");
    file1.setMimeType(":file");
    file1.setSize(50);

    FileNode file2 = new FileNode();
    FileNode file3 = new FileNode();
    FileNode file4 = new FileNode();

    files.add(file1);
    files.add(file2);
    files.add(file3);
    files.add(file4);

    when(documentFileStorage.getFilesTimeline(filter, spaceID, 0, 0)).thenReturn(files);

    Response response1 = documentFileRest.getDocumentItems(null,
                                                           null,
                                                           null,
                                                           null,
                                                           FileListingType.TIMELINE,
                                                           null,
                                                           false,
                                                           null,
                                                           false,
                                                           "",
                                                           null,
                                                           false,
                                                           0,
                                                           0,
                                                           false,
                                                           "",
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response1.getStatus());

    Response response2 = documentFileRest.getDocumentItems(currentOwnerId,
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           false,
                                                           null,
                                                           false,
                                                           "",
                                                           null,
                                                           false,
                                                           0,
                                                           0,
                                                           false,
                                                           "",
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response2.getStatus());

    Response response3 = documentFileRest.getDocumentItems(currentOwnerId,
                                                           null,
                                                           null,
                                                           null,
                                                           FileListingType.TIMELINE,
                                                           null,
                                                           false,
                                                           null,
                                                           false,
                                                           "",
                                                           null,
                                                           false,
                                                           0,
                                                           0,
                                                           false,
                                                           "",
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null);
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response3.getStatus());

    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    List<? extends AbstractNode> files_ = documentFileService.getDocumentItems(FileListingType.TIMELINE,
                                                                               filter,
                                                                               0,
                                                                               0,
                                                                               Long.valueOf(currentIdentity.getId()),
                                                                               false);

    FileNodeEntity nodeEntity = new FileNodeEntity();
    nodeEntity.setLinkedFileId("1");
    nodeEntity.setVersionnedFileId("1");
    nodeEntity.setMimeType(":file");
    nodeEntity.setSize(50);

    assertEquals(files_.size(), 4);

    List<MetadataItem> metadataItems = new ArrayList<>();
    MetadataType metadataType = new MetadataType();
    metadataType.setId(1);
    metadataType.setName("favorites");
    MetadataObject metadataObject = new MetadataObject();
    metadataObject.setId("7694af9cc0a80104095f8da1bf22a7fb");
    metadataObject.setType("file");
    Metadata metadata = new Metadata();
    metadata.setId(1);
    metadata.setType(metadataType);
    metadata.setName("1");
    metadata.setAudienceId(2);
    metadata.setCreatorId(2);
    MetadataItem metadataItem = new MetadataItem();
    metadataItem.setMetadata(metadata);
    metadataItem.setObjectId(metadataObject.getId());
    metadataItem.setCreatorId(2);
    metadataItems.add(metadataItem);
    when(metadataService.getMetadataItemsByObject(any())).thenReturn(metadataItems);
    Response response4 = documentFileRest.getDocumentItems(currentOwnerId,
                                                           null,
                                                           null,
                                                           null,
                                                           FileListingType.TIMELINE,
                                                           null,
                                                           false,
                                                           null,
                                                           false,
                                                           "metadatas",
                                                           null,
                                                           false,
                                                           0,
                                                           0,
                                                           false,
                                                           "",
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null);
    assertEquals(Response.Status.OK.getStatusCode(), response4.getStatus());
    List<FileNodeEntity> filesNodeEntity = new ArrayList<>();
    filesNodeEntity = (List<FileNodeEntity>) response4.getEntity();
    assertNotNull(filesNodeEntity);
    assertNotNull(filesNodeEntity.get(0).hashCode());
    assertNotNull(filesNodeEntity.get(0).toString());
    assertEquals(filesNodeEntity.get(0).getMimeType(), ":file");
    assertEquals(filesNodeEntity.get(0).getVersionnedFileId(), "1");
    assertEquals(filesNodeEntity.get(0).getSize(), 50);
    assertTrue(filesNodeEntity.get(0).isFavorite());
    FileNodeEntity fileNodeEntity = filesNodeEntity.get(0);
    fileNodeEntity.setMetadatas(null);
    fileNodeEntity.setFavorite(false);
    assertTrue(nodeEntity.equals(fileNodeEntity));

  }

  @Test
  public void testGETDocumentGroupsCount() throws Exception {
    String username = "testuser";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);
    DocumentTimelineFilter filter = null;
    filter = new DocumentTimelineFilter(Long.valueOf(currentIdentity.getId()), null);
    filter.setFavorites(false);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);

    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getOrCreateIdentity(eq(OrganizationIdentityProvider.NAME), eq(username))).thenReturn(currentIdentity);

    String spacePrettyName = "spacetest";
    currentIdentity.setRemoteId(spacePrettyName);
    Space space = new Space();
    space.setPrettyName(spacePrettyName);
    org.exoplatform.services.security.Identity spaceID = new org.exoplatform.services.security.Identity(spacePrettyName);
    when(identityRegistry.getIdentity(spacePrettyName)).thenReturn(spaceID);
    when(spaceService.getSpaceByPrettyName(eq(spacePrettyName))).thenReturn(space);
    when(spaceService.hasAccessPermission(space, username)).thenReturn(true);

    DocumentGroupsSize documentGroupsSize = new DocumentGroupsSize();
    documentGroupsSize.setThisDay(4);

    when(documentFileService.getGroupDocumentsCount(filter, currentOwnerId)).thenReturn(documentGroupsSize);

    Response response1 = documentFileRest.getDocumentGroupsCount(null, "", null, false);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response1.getStatus());

    Response response2 = documentFileRest.getDocumentGroupsCount(currentOwnerId, "", null, false);
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response2.getStatus());

    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);

    Response response4 = documentFileRest.getDocumentGroupsCount(currentOwnerId, "", null, false);
    assertEquals(Response.Status.OK.getStatusCode(), response4.getStatus());

    assertEquals(((DocumentGroupsSize) response4.getEntity()).getThisDay(), 4);

    when(documentFileRest.getDocumentGroupsCount(currentOwnerId, "", null, false)).thenThrow(ObjectNotFoundException.class);
    Response response = documentFileRest.getDocumentGroupsCount(currentOwnerId, "", null, false);
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    when(documentFileRest.getDocumentGroupsCount(currentOwnerId, "", null, false)).thenThrow(RuntimeException.class);
    response = documentFileRest.getDocumentGroupsCount(currentOwnerId, "", null, false);
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }

  @Test
  public void testGetDocumentFolder() throws Exception {
    String username = "usera";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);
    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(currentOwnerId);

    String userbname = "userb";
    long userId = 3;
    Identity userIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    userIdentity.setId(String.valueOf(userId));
    Profile userProfile = new Profile();
    userProfile.setProperty(Profile.FULL_NAME, userbname);
    userIdentity.setProfile(userProfile);
    when(identityManager.getOrCreateUserIdentity(userbname)).thenReturn(userIdentity);

    String spacePrettyName = "spacetest";
    String groupId = "/spaces/spacetest";
    currentIdentity.setRemoteId(spacePrettyName);
    Space space = new Space();
    space.setPrettyName(spacePrettyName);
    org.exoplatform.services.security.Identity spaceID = new org.exoplatform.services.security.Identity(spacePrettyName);
    when(identityRegistry.getIdentity(spacePrettyName)).thenReturn(spaceID);
    when(spaceService.getSpaceByPrettyName(spacePrettyName)).thenReturn(space);
    when(spaceService.getSpaceByGroupId(groupId)).thenReturn(space);
    when(spaceService.hasAccessPermission(space, username)).thenReturn(true);

    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getIdentity(userId)).thenReturn(userIdentity);
    when(identityManager.getOrCreateSpaceIdentity(spacePrettyName)).thenReturn(currentIdentity);

    DocumentFolderFilter filter = null;
    filter = new DocumentFolderFilter(null, null, currentOwnerId, null);
    filter.setFavorites(false);
    filter.setSortField(DocumentSortField.NAME);
    filter.setFileTypes("");
    IdentityEntity identity1 = new IdentityEntity();
    IdentityEntity identity2 = new IdentityEntity("3", "userb", "userb", null, "organization", "spacetest");
    identity1.setId("2");
    identity1.setName("usera");
    identity1.setFullname("usera");
    identity1.setAvatar(null);
    identity1.setProviderId("organization");
    identity1.setRemoteId("spacetest");

    NodeAuditTrailItemEntity nodeAuditTrailItemEntity = new NodeAuditTrailItemEntity();
    nodeAuditTrailItemEntity.setId(11);
    nodeAuditTrailItemEntity.setActionType("actionType");
    nodeAuditTrailItemEntity.setUserIdentity(identity1);
    nodeAuditTrailItemEntity.setTargetIdentity(identity2);
    nodeAuditTrailItemEntity.setDate(1111);
    nodeAuditTrailItemEntity.hashCode();
    List<NodeAuditTrailItemEntity> trails = new ArrayList<>();
    trails.add(nodeAuditTrailItemEntity);

    NodeAuditTrailsEntity nodeAuditTrailsEntity = new NodeAuditTrailsEntity();
    nodeAuditTrailsEntity.setSize(50);
    nodeAuditTrailsEntity.setLimit(0);
    nodeAuditTrailsEntity.setOffset(0);
    nodeAuditTrailsEntity.setSize(50);
    nodeAuditTrailsEntity.setTrails(trails);
    nodeAuditTrailsEntity.hashCode();
    AbstractNodeEntity documentEntities = new AbstractNodeEntity(true);
    documentEntities.setId("2");
    documentEntities.setName("document");
    documentEntities.setDescription("description");
    documentEntities.setDatasource("datasource");
    documentEntities.setParentFolderId("1");
    documentEntities.setCreatorIdentity(identity1);
    documentEntities.setModifierIdentity(identity2);
    documentEntities.setCreatedDate(1111);
    documentEntities.setModifiedDate(2222);
    documentEntities.setFolder(true);
    documentEntities.setAuditTrails(nodeAuditTrailsEntity);

    List<AbstractNodeEntity> nodesEntities = new ArrayList<>();
    nodesEntities.add(documentEntities);

    List<AbstractNode> folder = new ArrayList<>();

    AbstractNode folder1 = new FolderNode();
    AbstractNode folder2 = new FolderNode();
    folder1.setId("2");
    folder1.setName("folder1");
    folder1.setCreatorId(currentOwnerId);
    folder1.setDatasource("datasource");
    folder1.setDescription("description");
    folder1.setCreatedDate(11111);
    folder1.setParentFolderId("1");
    folder1.setPath("/Groups/spaces/spacetest");

    PermissionEntry permissionEntry1 = new PermissionEntry(currentIdentity, "add_node", PermissionRole.ALL.name());
    PermissionEntry permissionEntry2 = new PermissionEntry(currentIdentity, "set_property", PermissionRole.ALL.name());
    PermissionEntry permissionEntry3 = new PermissionEntry(currentIdentity, "read", PermissionRole.ALL.name());
    PermissionEntry permissionEntry4 = new PermissionEntry(currentIdentity, "remove", PermissionRole.ALL.name());
    PermissionEntry permissionEntry5 = new PermissionEntry(userIdentity, "add_node", PermissionRole.ALL.name());
    PermissionEntry permissionEntry6 = new PermissionEntry(userIdentity, "set_property", PermissionRole.ALL.name());
    List<PermissionEntry> permissionEntries = new ArrayList<>();
    permissionEntries.add(permissionEntry1);
    permissionEntries.add(permissionEntry2);
    permissionEntries.add(permissionEntry3);
    permissionEntries.add(permissionEntry4);
    permissionEntries.add(permissionEntry5);
    permissionEntries.add(permissionEntry6);
    NodePermission nodePermission = new NodePermission(true, true, true,false, permissionEntries, null, null, null);
    folder1.setAcl(nodePermission);

    FolderNodeEntity folderEntity = new FolderNodeEntity();
    folderEntity.setId("2");
    folderEntity.setName("folder1");
    folderEntity.setCreatorIdentity(identity1);
    folderEntity.setDatasource("datasource");
    folderEntity.setDescription("description");
    folderEntity.setCreatedDate(11111);
    folderEntity.setParentFolderId("1");
    List<PermissionEntryEntity> collaborators = new ArrayList<>();
    PermissionEntryEntity permissionEntryEntity = new PermissionEntryEntity();
    PermissionEntryEntity permissionEntryEntity1 =
                                                 new PermissionEntryEntity(EntityBuilder.toIdentityEntity(identityManager,
                                                                                                          spaceService,
                                                                                                          Long.valueOf(userIdentity.getId())),
                                                                           "set_property");
    permissionEntryEntity.setPermission("add_node");
    permissionEntryEntity.setIdentity(EntityBuilder.toIdentityEntity(identityManager,
                                                                     spaceService,
                                                                     Long.valueOf(userIdentity.getId())));
    collaborators.add(permissionEntryEntity1);
    collaborators.add(permissionEntryEntity);
    NodePermissionEntity nodePermissionEntity = new NodePermissionEntity();
    nodePermissionEntity.setCanAccess(true);
    nodePermissionEntity.setCanDelete(true);
    nodePermissionEntity.setCanEdit(true);
    nodePermissionEntity.setAllMembersCanEdit(true);
    nodePermissionEntity.setVisibilityChoice(Visibility.ALL_MEMBERS.name());
    nodePermissionEntity.setCollaborators(collaborators);
    folderEntity.setAcl(nodePermissionEntity);

    String expand = "creator";

    folder.add(folder1);
    folder.add(folder2);

    when(documentFileStorage.getFolderChildNodes(filter, spaceID, 0, 0)).thenReturn(folder);

    Response response1 = documentFileRest.getDocumentItems(null,
                                                           null,
                                                           null,
                                                           null,
                                                           FileListingType.FOLDER,
                                                           null,
                                                           false,
                                                           null,
                                                           false,
                                                           "",
                                                           null,
                                                           false,
                                                           0,
                                                           0,
                                                           false,
                                                           "",
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response1.getStatus());

    Response response2 = documentFileRest.getDocumentItems(currentOwnerId,
                                                           "2",
                                                           null,
                                                           null,
                                                           FileListingType.FOLDER,
                                                           null,
                                                           false,
                                                           null,
                                                           false,
                                                           "",
                                                           null,
                                                           false,
                                                           0,
                                                           0,
                                                           false,
                                                           "",
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null);
    assertEquals(Response.Status.OK.getStatusCode(), response2.getStatus());

    Response response3 = documentFileRest.getDocumentItems(currentOwnerId,
                                                           null,
                                                           null,
                                                           null,
                                                           FileListingType.FOLDER,
                                                           null,
                                                           false,
                                                           null,
                                                           false,
                                                           expand,
                                                           null,
                                                           false,
                                                           0,
                                                           0,
                                                           false,
                                                           "",
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null,
                                                           null);
    assertEquals(Response.Status.OK.getStatusCode(), response3.getStatus());

    List<FolderNodeEntity> foldersNodeEntity = new ArrayList<>();
    foldersNodeEntity = (List<FolderNodeEntity>) response3.getEntity();
    assertNotNull(foldersNodeEntity);
    assertNotNull(foldersNodeEntity.get(0).hashCode());
    assertNotNull(foldersNodeEntity.get(0).toString());
    assertEquals(foldersNodeEntity.get(0).getName(), "folder1");
    assertEquals(identity1, foldersNodeEntity.get(0).getCreatorIdentity());
    assertEquals(foldersNodeEntity.get(0).getDatasource(), "datasource");
    assertEquals(foldersNodeEntity.get(0).getDescription(), "description");
    assertEquals(foldersNodeEntity.get(0).getCreatedDate(), 11111);
    assertEquals(foldersNodeEntity.get(0).getParentFolderId(), "1");
    NodePermissionEntity nodePermissionEntity1 = foldersNodeEntity.get(0).getAcl();
    assertEquals(nodePermissionEntity1.getVisibilityChoice(), Visibility.SPECIFIC_COLLABORATOR.name());
    assertEquals(nodePermissionEntity1.isAllMembersCanEdit(), false);
    assertEquals(nodePermissionEntity1.isCanAccess(), true);
    assertEquals(nodePermissionEntity1.isCanDelete(), true);
    assertEquals(nodePermissionEntity1.isCanDelete(), true);
    assertEquals(nodePermissionEntity1.getCollaborators().size(), 1);
    assertEquals(nodePermissionEntity1.getCollaborators().get(0).getPermission(), "edit");
    assertEquals(nodePermissionEntity1.getCollaborators().get(0).getIdentity().getId(), String.valueOf(userId));
  }

  @Test
  public void testGetDocumentGivesItsEditorEveryCollaboratorAndItsReaderOnlyTheirOwn() throws Exception {
    try {
      prepareCollaboratorsFixture();
      FileNode asReader = collaboratorsNode("fileAsReader", false);
      FileNode asEditor = collaboratorsNode("fileAsEditor", true);
      when(documentFileStorage.getDocumentById("fileAsReader", "reader")).thenReturn(asReader);
      when(documentFileStorage.getDocumentById("fileAsEditor", "reader")).thenReturn(asEditor);

      Response readerResponse = documentFileRest.getDocument("fileAsReader", null);
      assertEquals(Response.Status.OK.getStatusCode(), readerResponse.getStatus());
      assertNoStoreAndPrivate(readerResponse);
      NodePermissionEntity readerAcl = ((AbstractNodeEntity) readerResponse.getEntity()).getAcl();
      assertFalse(readerAcl.isCanEdit());
      assertEquals(Set.of("reader", "myspace"), collaboratorIds(readerAcl));
      assertEquals(Visibility.SPECIFIC_COLLABORATOR.name(), readerAcl.getVisibilityChoice());

      Response editorResponse = documentFileRest.getDocument("fileAsEditor", null);
      assertEquals(Response.Status.OK.getStatusCode(), editorResponse.getStatus());
      assertNoStoreAndPrivate(editorResponse);
      NodePermissionEntity editorAcl = ((AbstractNodeEntity) editorResponse.getEntity()).getAcl();
      assertTrue(editorAcl.isCanEdit());
      assertEquals(Set.of("reader", "userb", "myspace", "otherspace"), collaboratorIds(editorAcl));
      assertEquals(readerAcl.getVisibilityChoice(), editorAcl.getVisibilityChoice());
    } finally {
      ConversationState.setCurrent(null);
    }
  }

  @Test
  public void testGetDocumentItemsGiveTheirEditorEveryCollaboratorAndTheirReaderOnlyTheirOwn() throws Exception {
    try {
      prepareCollaboratorsFixture();
      FileNode asReader = collaboratorsNode("fileAsReader", false);
      FileNode asEditor = collaboratorsNode("fileAsEditor", true);
      when(documentFileStorage.getFilesTimeline(any(), any(), anyInt(), anyInt())).thenReturn(List.of(asReader, asEditor));

      Response response = documentFileRest.getDocumentItems(100L,
                                                            null,
                                                            null,
                                                            null,
                                                            FileListingType.TIMELINE,
                                                            null,
                                                            false,
                                                            null,
                                                            false,
                                                            "",
                                                            null,
                                                            false,
                                                            0,
                                                            0,
                                                            false,
                                                            "",
                                                            null,
                                                            null,
                                                            null,
                                                            null,
                                                            null,
                                                            null);

      assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
      assertNoStoreAndPrivate(response);
      List<AbstractNodeEntity> entities = (List<AbstractNodeEntity>) response.getEntity();
      assertEquals(2, entities.size());
      assertEquals("fileAsReader", entities.get(0).getId());
      assertEquals(Set.of("reader", "myspace"), collaboratorIds(entities.get(0).getAcl()));
      assertEquals("fileAsEditor", entities.get(1).getId());
      assertEquals(Set.of("reader", "userb", "myspace", "otherspace"), collaboratorIds(entities.get(1).getAcl()));
    } finally {
      ConversationState.setCurrent(null);
    }
  }

  @Test
  public void testGetBiggestDocumentsGiveTheirEditorEveryCollaboratorAndTheirReaderOnlyTheirOwn() throws Exception {
    try {
      prepareCollaboratorsFixture();
      FileNode asReader = collaboratorsNode("fileAsReader", false);
      FileNode asEditor = collaboratorsNode("fileAsEditor", true);
      when(documentFileStorage.getBiggestDocuments(eq(100L), any(), anyInt(), anyInt())).thenReturn(List.of(asReader, asEditor));

      Response response = documentFileRest.getBiggestDocuments(100L, 0, 10);

      assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
      assertNoStoreAndPrivate(response);
      List<AbstractNodeEntity> entities = (List<AbstractNodeEntity>) response.getEntity();
      assertEquals(2, entities.size());
      assertEquals(Set.of("reader", "myspace"), collaboratorIds(entities.get(0).getAcl()));
      assertEquals(Set.of("reader", "userb", "myspace", "otherspace"), collaboratorIds(entities.get(1).getAcl()));
    } finally {
      ConversationState.setCurrent(null);
    }
  }

  /**
   * A list or a document whose collaborators depend on the caller is never kept by a cache.
   */
  private void assertNoStoreAndPrivate(Response response) {
    javax.ws.rs.core.CacheControl cacheControl = (javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control");
    assertNotNull("The response carries a cache control", cacheControl);
    assertTrue(cacheControl.isNoStore());
    assertTrue(cacheControl.isPrivate());
  }

  /**
   * Serves the real {@link EntityBuilder} (a test of this class that runs first still holds
   * the static mock created with the class) and signs in {@code reader}, a member of the
   * space {@code myspace}, as the REST resolves them.
   */
  private void prepareCollaboratorsFixture() {
    if (ENTITY_BUILDER != null) {
      ENTITY_BUILDER.close();
      ENTITY_BUILDER = null;
    }
    org.exoplatform.services.security.Identity readerAclIdentity =
                                                                 new org.exoplatform.services.security.Identity("reader",
                                                                                                                List.of(new MembershipEntry("/spaces/myspace",
                                                                                                                                            "member")));
    ConversationState.setCurrent(new ConversationState(readerAclIdentity));
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(2L);
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("reader");
    when(identityRegistry.getIdentity("reader")).thenReturn(readerAclIdentity);

    Identity reader = collaboratorsUserIdentity("2", "reader");
    Identity userb = collaboratorsUserIdentity("3", "userb");
    Identity ownerSpace = collaboratorsSpaceIdentity("100", "spacetest", "/spaces/spacetest");
    Identity mySpace = collaboratorsSpaceIdentity("101", "myspace", "/spaces/myspace");
    Identity otherSpace = collaboratorsSpaceIdentity("102", "otherspace", "/spaces/otherspace");
    Space ownerSpaceEntity = spaceService.getSpaceByPrettyName("spacetest");
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentity(identityManager)).thenReturn(reader);
    when(identityManager.getIdentity(2L)).thenReturn(reader);
    when(identityManager.getOrCreateUserIdentity("reader")).thenReturn(reader);
    when(identityManager.getOrCreateUserIdentity("userb")).thenReturn(userb);
    when(identityManager.getIdentity(100L)).thenReturn(ownerSpace);
    when(identityManager.getOrCreateSpaceIdentity("spacetest")).thenReturn(ownerSpace);
    when(identityManager.getOrCreateSpaceIdentity("myspace")).thenReturn(mySpace);
    when(identityManager.getOrCreateSpaceIdentity("otherspace")).thenReturn(otherSpace);
    when(spaceService.getSpaceByGroupId("/spaces/spacetest")).thenReturn(ownerSpaceEntity);
    when(spaceService.hasAccessPermission(ownerSpaceEntity, "reader")).thenReturn(true);
  }

  /**
   * A file of the space {@code spacetest}'s drive shared with {@code userb} and
   * {@code otherspace} (a full grant each, stored as one entry per permission type),
   * with {@code reader} and with the space {@code myspace} (read only).
   */
  private FileNode collaboratorsNode(String id, boolean canEdit) {
    List<PermissionEntry> entries = new ArrayList<>();
    for (String permissionType : List.of("read", "add_node", "set_property", "remove")) {
      entries.add(new PermissionEntry(identityManager.getOrCreateUserIdentity("userb"), permissionType, PermissionRole.ALL.name()));
      entries.add(new PermissionEntry(identityManager.getOrCreateSpaceIdentity("otherspace"),
                                      permissionType,
                                      PermissionRole.ALL.name()));
    }
    entries.add(new PermissionEntry(identityManager.getOrCreateUserIdentity("reader"), "read", PermissionRole.ALL.name()));
    entries.add(new PermissionEntry(identityManager.getOrCreateSpaceIdentity("myspace"), "read", PermissionRole.ALL.name()));
    FileNode file = new FileNode();
    file.setId(id);
    file.setName(id + ".docx");
    file.setPath("/Groups/spaces/spacetest/Documents/" + id + ".docx");
    file.setCreatorId(99);
    file.setAcl(new NodePermission(true, canEdit, canEdit, false, entries, null, null, null));
    return file;
  }

  private Identity collaboratorsUserIdentity(String id, String username) {
    Identity identity = new Identity(OrganizationIdentityProvider.NAME, username);
    identity.setId(id);
    Profile profile = new Profile();
    profile.setProperty(Profile.FULL_NAME, username);
    identity.setProfile(profile);
    return identity;
  }

  private Identity collaboratorsSpaceIdentity(String id, String prettyName, String groupId) {
    Identity identity = new Identity(SpaceIdentityProvider.NAME, prettyName);
    identity.setId(id);
    Space space = new Space();
    space.setPrettyName(prettyName);
    space.setDisplayName(prettyName);
    space.setGroupId(groupId);
    when(spaceService.getSpaceByPrettyName(prettyName)).thenReturn(space);
    return identity;
  }

  private Set<String> collaboratorIds(NodePermissionEntity acl) {
    Set<String> ids = new HashSet<>();
    for (PermissionEntryEntity collaborator : acl.getCollaborators()) {
      ids.add(collaborator.getIdentity().getRemoteId());
    }
    return ids;
  }

  @Test
  public void testGetBreadCrumbs() throws Exception {
    String username = "testuser";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);

    BreadCrumbItem breadCrumbItem1 = new BreadCrumbItem("1", "Folder1", "Folder1", "", false, new HashMap<>());
    BreadCrumbItem breadCrumbItem2 = new BreadCrumbItem("2", "Folder2", "Folder1", "", false, new HashMap<>());
    BreadCrumbItem breadCrumbItem3 = new BreadCrumbItem();
    breadCrumbItem3.setId("3");
    breadCrumbItem3.setName("Folder3");
    BreadCrumbItem breadCrumbItem4 = new BreadCrumbItem();
    breadCrumbItem4.setId("4");
    breadCrumbItem4.setName("Folder4");

    List<BreadCrumbItem> breadCrumbItems = new ArrayList<>();
    breadCrumbItems.add(breadCrumbItem1);
    breadCrumbItems.add(breadCrumbItem2);
    breadCrumbItems.add(breadCrumbItem3);
    breadCrumbItems.add(breadCrumbItem4);

    List<BreadCrumbItemEntity> breadCrumbItemEntities = new ArrayList<>();

    when(documentFileStorage.getBreadcrumb(2, "Folder1", "", userID)).thenReturn(breadCrumbItems);

    Response response1 = documentFileRest.getBreadcrumb(null, null, "");
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response1.getStatus());

    Response response2 = documentFileRest.getBreadcrumb(Long.valueOf(2), "Folder1", "");

    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response2.getStatus());

    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    Response response3 = documentFileRest.getBreadcrumb(Long.valueOf(2), "Folder1", "");
    assertEquals(Response.Status.OK.getStatusCode(), response3.getStatus());
    breadCrumbItemEntities = (List<BreadCrumbItemEntity>) response3.getEntity();
    assertEquals(breadCrumbItemEntities.size(), 4);
    assertEquals(breadCrumbItemEntities.get(0).getId(), "4");
    assertEquals(breadCrumbItemEntities.get(0).getName(), "Folder4");

    when(documentFileRest.getBreadcrumb(1L, "123", "")).thenThrow(ObjectNotFoundException.class);
    Response response = documentFileRest.getBreadcrumb(1L, "123", "");
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    when(documentFileRest.getBreadcrumb(1L, "123", "")).thenThrow(RuntimeException.class);
    response = documentFileRest.getBreadcrumb(1L, "123", "");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }

  @Test
  public void testDuplicateDocument() throws Exception {
    String username = "testuser";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);

    FileNode file1 = new FileNode();
    file1.setId("1");
    file1.setName("oldFile");
    file1.setDatasource("datasource");
    file1.setMimeType(":file");
    file1.setSize(50);

    FileNode file2 = new FileNode();
    file2.setId("2");
    file2.setName("Copy of oldFile");
    file2.setDatasource("datasource");
    file2.setMimeType(":file");
    file2.setSize(50);

    when(documentFileStorage.duplicateDocument(2, "oldFile", "copy of", userID)).thenReturn(file2);

    Response response1 = documentFileRest.duplicateDocument(null, null, "", "copy of", "");
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response1.getStatus());

    Response response2 = documentFileRest.duplicateDocument(Long.valueOf(2), "oldFile", "", "copy of", "");

    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response2.getStatus());

    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    Response response3 = documentFileRest.duplicateDocument(Long.valueOf(2), "oldFile", "", "copy of", "");
    assertEquals(Response.Status.OK.getStatusCode(), response3.getStatus());
    AbstractNodeEntity fileNode = (AbstractNodeEntity) response3.getEntity();
    assertEquals(fileNode.getName(), "Copy of oldFile");
    assertEquals(fileNode.getId(), "2");

    when(documentFileRest.duplicateDocument(1L, "oldFile", "", "copy of", "")).thenThrow(ObjectNotFoundException.class);
    Response response = documentFileRest.duplicateDocument(1L, "oldFile", "", "copy of", "");
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    when(documentFileRest.duplicateDocument(1L, "oldFile", "", "copy of", "")).thenThrow(RuntimeException.class);
    response = documentFileRest.duplicateDocument(1L, "oldFile", "", "copy of", "");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());

  }

  @Test
  public void testCreateFolder() throws Exception {
    String username = "testuser";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(currentOwnerId);

    List<FullTreeItem> children = new ArrayList<>();
    FullTreeItem fullTreeItem = new FullTreeItem("11111222", "test", "path", null,false,null);
    children.add(fullTreeItem);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);

    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);

    Response response = documentFileRest.createFolder(null, null, null, "");
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("either_ownerId_or_parentid_is_mandatory", response.getEntity());

    response = documentFileRest.createFolder("11111111", null, null, "");
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("Folder Name should not be empty", response.getEntity());

    AbstractNode folder = new FolderNode();
    when(documentFileStorage.createFolder(2L, "11111111", null, "222", userID)).thenReturn(folder);
    response = documentFileRest.createFolder("11111111", null, 2L, "222");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    when(documentFileStorage.createFolder(2L, "11111111", null, "test", userID)).thenReturn(folder);
    response = documentFileRest.createFolder("11111111", null, 2L, "test");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());

    when(documentFileStorage.createFolder(2L, "11111111", null, "222", userID)).thenThrow(IllegalAccessException.class);
    response = documentFileRest.createFolder("11111111", null, 2L, "222");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());

    when(documentFileRest.createFolder("11111111", null, 2L, "test")).thenThrow(RuntimeException.class);
    response = documentFileRest.createFolder("11111111", null, 2L, "test");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());

    response = documentFileRest.updateDocument("name", null, null, "","", null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("either_ownerId_or_documentID_is_mandatory", response.getEntity());

    response = documentFileRest.updateDocument("name","11111111", 2L, "", "", null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("Document Name should not be empty", response.getEntity());

    doNothing().when(documentFileStorage).renameDocument(2L, "11111111", "renameTest", userID);
    Response response1 = documentFileRest.updateDocument("name","11111111", 2L, "renameTest", "", null);
    assertEquals(Response.Status.OK.getStatusCode(), response1.getStatus());

    when(documentFileStorage.getFullTreeData(2L, "11111111", "", userID, true, true)).thenReturn(children);
    Response response2 = documentFileRest.getFullTreeData(2L, "11111111",  "",true, true);
    assertEquals(Response.Status.OK.getStatusCode(), response2.getStatus());

    Response response3 = documentFileRest.moveDocument(null, null, "/Groups/spaces/test/Documents/test", null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response3.getStatus());
    assertEquals("either_ownerId_or_documentID_is_mandatory", response3.getEntity());

    Response response5 = documentFileRest.moveDocument("11111111", 2L, null, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response5.getStatus());

    doNothing().when(documentFileStorage).moveDocument(2L, "11111111", "/Groups/spaces/test/Documents/test", userID, "keepBoth");
    Response response6 = documentFileRest.moveDocument("11111111", 2L, "/Groups/spaces/test/Documents/test", "keepBoth");
    assertEquals(Response.Status.OK.getStatusCode(), response6.getStatus());

    when(documentFileRest.moveDocument("11111111",
                                       2L,
                                       "/Groups/spaces/test/Documents/test",
                                       null)).thenThrow(RuntimeException.class);
    response = documentFileRest.moveDocument("11111111", 2L, "/Groups/spaces/test/Documents/test", null);
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());

  }

  @Test
  public void testDeleteDocument() throws IllegalAccessException {
    String username = "testuser";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);

    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    FileNode file1 = new FileNode();
    file1.setId("1");
    file1.setName("oldFile");
    file1.setPath("/document/oldFile");
    file1.setDatasource("datasource");
    file1.setMimeType(":file");
    file1.setSize(50);

    Response response = documentFileRest.deleteDocument(null, "/document/oldFile", false, 6);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("document_id_is_mandatory", response.getEntity());

    doNothing().when(jcrDeleteFileStorage).deleteDocument("1", "/document/oldFile", false, true, 6, root, currentOwnerId);
    response = documentFileRest.deleteDocument("1", "/document/oldFile", false, 6);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
  }

  @Test
  public void testDeleteDocuments() throws IllegalAccessException {
    String username = "testuser";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);

    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(currentOwnerId);
    FileNodeEntity file1 = new FileNodeEntity();
    file1.setId("1");
    file1.setName("oldFile");
    file1.setPath("/document/oldFile");
    file1.setDatasource("datasource");
    file1.setMimeType(":file");
    file1.setSize(50);
    FileNodeEntity file2 = new FileNodeEntity();
    file2.setId("2");
    file2.setName("oldFile2");
    file2.setPath("/document/oldFile2");
    file2.setDatasource("datasource");
    file2.setMimeType(":file");
    file2.setSize(50);
    FileNodeEntity file3 = new FileNodeEntity();
    file3.setId("3");
    file3.setName("oldFile3");
    file3.setPath("/document/oldFile3");
    file3.setDatasource("datasource");
    file3.setMimeType(":file");
    file3.setSize(50);

    List<AbstractNodeEntity> nodeEntities = new ArrayList<>();

    Response response = documentFileRest.bulkDeleteDocuments(123456, nodeEntities);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("documents list is mandatory", response.getEntity());

    nodeEntities.add(file1);
    nodeEntities.add(file2);
    nodeEntities.add(file3);

    List<AbstractNode> nodes = EntityBuilder.toAbstractNodes(nodeEntities);

    doNothing().when(jcrDeleteFileStorage).deleteDocuments(123456, nodes, userID, currentOwnerId);
    response = documentFileRest.bulkDeleteDocuments(123456, nodeEntities);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
  }

  @Test
  public void testDownloadDocuments() throws Exception {
    String username = "testuser";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);

    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(currentOwnerId);
    FileNodeEntity file1 = new FileNodeEntity();
    file1.setId("1");
    file1.setName("oldFile");
    file1.setPath("/document/oldFile");
    file1.setDatasource("datasource");
    file1.setMimeType(":file");
    file1.setSize(50);
    FileNodeEntity file2 = new FileNodeEntity();
    file2.setId("2");
    file2.setName("oldFile2");
    file2.setPath("/document/oldFile2");
    file2.setDatasource("datasource");
    file2.setMimeType(":file");
    file2.setSize(50);
    FileNodeEntity file3 = new FileNodeEntity();
    file3.setId("3");
    file3.setName("oldFile3");
    file3.setPath("/document/oldFile3");
    file3.setDatasource("datasource");
    file3.setMimeType(":file");
    file3.setSize(50);

    List<AbstractNodeEntity> nodeEntities = new ArrayList<>();

    Response response = documentFileRest.downloadDocuments(123456, nodeEntities);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("documents list is mandatory", response.getEntity());

    nodeEntities.add(file1);
    nodeEntities.add(file2);
    nodeEntities.add(file3);

    List<AbstractNode> nodes = EntityBuilder.toAbstractNodes(nodeEntities);

    doNothing().when(documentFileStorage).downloadDocuments(123456, nodes, userID, currentOwnerId);
    response = documentFileRest.downloadDocuments(123456, nodeEntities);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());

    // none of the documents is one the user can download
    doThrow(new ObjectNotFoundException("No document to download")).when(documentFileStorage)
                                                                   .downloadDocuments(123456, nodes, userID, currentOwnerId);
    response = documentFileRest.downloadDocuments(123456, nodeEntities);
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());

    // a document of a space keeping its documents inside refuses the download before it starts
    doThrow(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                7L,
                                                "2",
                                                DocumentSharingRefusedException.DOWNLOAD_ACTION)).when(documentFileStorage)
                                                                                                 .downloadDocuments(123456,
                                                                                                                    nodes,
                                                                                                                    userID,
                                                                                                                    currentOwnerId);
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn(username);
    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      response = documentFileRest.downloadDocuments(123456, nodeEntities);

      assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
      assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, response.getEntity());
      assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "2",
                                                          DocumentSharingRefusedException.DOWNLOAD_ACTION,
                                                          username,
                                                          DocumentSharingRefusedException.REST_CHANNEL));
    }
  }

  @Test
  public void testGetDownloadZip() throws Exception {
    String username = "testuser";
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);
    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentity(identityManager)).thenReturn(currentIdentity);
    Request request = mock(Request.class);
    when(request.getMethod()).thenReturn("GET");

    when(documentFileStorage.takeDownloadArchive(123456, username)).thenThrow(new ObjectNotFoundException("none"));
    Response response = documentFileRest.getDownloadZip(request, 123456);
    assertEquals(Response.Status.GONE.getStatusCode(), response.getStatus());
    assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());

    reset(documentFileStorage);
    when(documentFileStorage.takeDownloadArchive(123456, username)).thenThrow(new DownloadArchiveNotReadyException("running"));
    response = documentFileRest.getDownloadZip(request, 123456);
    assertEquals(Response.Status.CONFLICT.getStatusCode(), response.getStatus());
    assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());

    reset(documentFileStorage);
    when(documentFileStorage.takeDownloadArchive(123456, username)).thenThrow(new IllegalStateException("failure"));
    response = documentFileRest.getDownloadZip(request, 123456);
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
    assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());

    reset(documentFileStorage);
    java.nio.file.Path archive = java.nio.file.Files.createTempFile("downloadzip", ".zip");
    java.nio.file.Files.writeString(archive, "zipped");
    when(documentFileStorage.takeDownloadArchive(123456, username)).thenReturn(archive);
    response = documentFileRest.getDownloadZip(request, 123456);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    javax.ws.rs.core.CacheControl zipCacheControl = (javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control");
    assertTrue(zipCacheControl.isNoStore());
    assertTrue(zipCacheControl.isPrivate());
    assertTrue(String.valueOf(response.getMetadata().getFirst("Content-Disposition")).startsWith("attachment; "));
    assertTrue("The archive is kept until it is written", java.nio.file.Files.exists(archive));
    ByteArrayOutputStream written = new ByteArrayOutputStream();
    ((StreamingOutput) response.getEntity()).write(written);
    assertEquals("zipped", written.toString());
    assertFalse("The archive is deleted once written", java.nio.file.Files.exists(archive));
  }

  /**
   * The archive is streamed from its file, which the writing deletes whether
   * it is read whole or not; a HEAD, whose entity the runtime drops, deletes it
   * at once. Mutants: no deletion when the writing fails; the HEAD's archive
   * left on disk.
   */
  @Test
  public void testGetDownloadZipDeletesTheArchiveWhateverEndsItsWriting() throws Exception {
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, "testuser");
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentity(identityManager)).thenReturn(currentIdentity);
    Request request = mock(Request.class);
    when(request.getMethod()).thenReturn("GET");
    java.nio.file.Path archive = java.nio.file.Files.createTempFile("downloadzip", ".zip");
    java.nio.file.Files.writeString(archive, "zipped");
    when(documentFileStorage.takeDownloadArchive(5, "testuser")).thenReturn(archive);

    StreamingOutput body = (StreamingOutput) documentFileRest.getDownloadZip(request, 5).getEntity();
    OutputStream failing = new OutputStream() {
      @Override
      public void write(int b) throws IOException {
        throw new IOException("client gone");
      }
    };
    assertThrows(IOException.class, () -> body.write(failing));
    assertFalse(java.nio.file.Files.exists(archive));

    java.nio.file.Path headArchive = java.nio.file.Files.createTempFile("downloadzip", ".zip");
    when(documentFileStorage.takeDownloadArchive(6, "testuser")).thenReturn(headArchive);
    when(request.getMethod()).thenReturn("HEAD");
    Response response = documentFileRest.getDownloadZip(request, 6);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    assertNull(response.getEntity());
    assertFalse(java.nio.file.Files.exists(headArchive));
  }

  /**
   * A refused archive answers 403 with the code: a refusal its fetch decides,
   * the space of a document it read keeping its documents inside now, is
   * logged on the REST channel; the fetch of a download whose walk was
   * refused, which the walk logged, is not logged again. Mutants: no 403; the
   * fetch's refusal not logged; the walk's refusal logged twice.
   */
  @Test
  public void testGetDownloadZipAnswersARefusalWithItsCode() throws Exception {
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, "testuser");
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentity(identityManager)).thenReturn(currentIdentity);
    Request request = mock(Request.class);
    when(request.getMethod()).thenReturn("GET");
    when(documentFileStorage.takeDownloadArchive(5, "testuser")).thenThrow(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                                                                                7L,
                                                                                                                "target",
                                                                                                                DocumentSharingRefusedException.DOWNLOAD_ACTION));
    when(documentFileStorage.takeDownloadArchive(6, "testuser")).thenThrow(new DownloadEndedRefusedException());

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      Response response = documentFileRest.getDownloadZip(request, 5);

      assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
      assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, response.getEntity());
      assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "target",
                                                          DocumentSharingRefusedException.DOWNLOAD_ACTION,
                                                          "testuser",
                                                          DocumentSharingRefusedException.REST_CHANNEL));

      response = documentFileRest.getDownloadZip(request, 6);

      assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
      assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, response.getEntity());
      audit.verifyNoMoreInteractions();
    }
  }

  @Test
  public void testCancelBulkActionAnswersNotFoundForAnActionTheUserDoesNotHave() throws Exception {
    String username = "testuser";
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId("2");
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentity(identityManager)).thenReturn(currentIdentity);

    Response response = documentFileRest.cancelBulkAction("7");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    assertNotStored(response);
    verify(documentFileStorage).cancelBulkAction("7", username);

    doThrow(new ObjectNotFoundException("no such action")).when(documentFileStorage).cancelBulkAction("8", username);
    response = documentFileRest.cancelBulkAction("8");
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    assertNotStored(response);

    doThrow(new IllegalStateException("failure")).when(documentFileStorage).cancelBulkAction("9", username);
    response = documentFileRest.cancelBulkAction("9");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
    assertNotStored(response);
  }

  @Test
  public void testUndoDeleteDocument() {
    String username = "testuser";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);

    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    FileNode file1 = new FileNode();
    file1.setId("2");
    file1.setName("oldFile");
    file1.setPath("/document/oldFile");
    file1.setDatasource("datasource");
    file1.setMimeType(":file");
    file1.setSize(50);

    Response response = documentFileRest.undoDeleteDocument(null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("document_id_is_mandatory", response.getEntity());

    doNothing().when(jcrDeleteFileStorage).undoDelete("2", currentOwnerId);
    response = documentFileRest.undoDeleteDocument("2");
    assertEquals(Response.Status.NO_CONTENT.getStatusCode(), response.getStatus());
  }

  @Test
  public void testUpdatePermissions() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    DocumentAccessEntity nodeEntity = new DocumentAccessEntity();
    NodePermission nodePermission = mock(NodePermission.class);
    NodePermissionEntity nodePermissionEntity = new NodePermissionEntity();
    Response response = documentFileRest1.updatePermissions(null, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    Response response1 = documentFileRest1.updatePermissions(null, nodeEntity);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response1.getStatus());
    nodeEntity.setAcl(nodePermissionEntity);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    nodeEntity.setId("123");
    mockEntityBuilder().when(() -> EntityBuilder.toNodePermission(nodeEntity, documentFileService, spaceService, identityManager))
                       .thenReturn(nodePermission);
    nodeEntity.getAcl().setVisibilityChoice(Visibility.COLLABORATORS_AND_PUBLIC_ACCESS.name());
    doNothing().when(documentFileService).updatePermissions("123", nodePermission, 1L);
    Response response2 = documentFileRest1.updatePermissions(null, nodeEntity);
    assertEquals(Response.Status.NO_CONTENT.getStatusCode(), response2.getStatus());
    doThrow(new IllegalAccessException()).when(documentFileService).updatePermissions("123", nodePermission, 1L);
    Response response3 = documentFileRest1.updatePermissions(null, nodeEntity);
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response3.getStatus());
    // assert forbidden response status when the share documents forbidden by
    // administrators
    when(settingService.get(Context.GLOBAL.id("sharedDocumentStatus"),
                            Scope.APPLICATION.id("sharedDocumentStatus"),
                            "exo:sharedDocumentStatus")).thenReturn((SettingValue) SettingValue.create("true"));
    Response response4 = documentFileRest1.updatePermissions(null, nodeEntity);
    assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response4.getStatus());

  }

  @Test
  public void testUpdatePermissionsRefusedWhenTheSpaceLimitsAccessManagement() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    DocumentAccessEntity nodeEntity = new DocumentAccessEntity();
    nodeEntity.setId("123");
    nodeEntity.setAcl(new NodePermissionEntity());
    NodePermission nodePermission = new NodePermission();
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    mockEntityBuilder().when(() -> EntityBuilder.toNodePermission(nodeEntity, documentFileService, spaceService, identityManager))
                       .thenReturn(nodePermission);
    doThrow(accessManagementRefusal(DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION)).when(documentFileService)
                                                                                           .updatePermissions("123",
                                                                                                              nodePermission,
                                                                                                              1L);

    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      Response response = documentFileRest1.updatePermissions(null, nodeEntity);

      assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
      assertEquals(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED, response.getEntity());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "123",
                                                          DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL));
    }
  }

  /**
   * The access drawer posts the link's state with the access: both go to the
   * one service call that decides them before writing either, and the access
   * is not saved on its own.
   */
  @Test
  public void testUpdatePermissionsWithTheLinkStateSavesBothInOneServiceCall() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = newDocumentFileRest(documentFileService);
    DocumentAccessEntity nodeEntity = newDocumentAccessEntity(new PublicLinkChangeEntity(true, "Password123456", null, true));
    NodePermission nodePermission = new NodePermission();
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    mockEntityBuilder().when(() -> EntityBuilder.toNodePermission(nodeEntity, documentFileService, spaceService, identityManager))
                       .thenReturn(nodePermission);
    mockEntityBuilder().when(() -> EntityBuilder.toPublicLinkChange(any())).thenCallRealMethod();

    Response response = documentFileRest1.updatePermissions(null, nodeEntity);

    assertEquals(Response.Status.NO_CONTENT.getStatusCode(), response.getStatus());
    verify(publicDocumentAccessService).updateDocumentAccess("123",
                                                             nodePermission,
                                                             new PublicLinkChange(true, "Password123456", 0L, true),
                                                             1L);
    verify(documentFileService, never()).updatePermissions(anyString(), any(), anyLong());

    nodeEntity.setPublicLink(new PublicLinkChangeEntity(false, null, null, false));
    response = documentFileRest1.updatePermissions(null, nodeEntity);

    assertEquals(Response.Status.NO_CONTENT.getStatusCode(), response.getStatus());
    verify(publicDocumentAccessService).updateDocumentAccess("123", nodePermission, new PublicLinkChange(false, null, 0L, false), 1L);
    verify(documentFileService, never()).updatePermissions(anyString(), any(), anyLong());
  }

  /**
   * A save that does not carry the link's state, as the drawer listing every
   * collaborator posts it, saves the access alone and leaves the link as it
   * is.
   */
  @Test
  public void testUpdatePermissionsWithoutTheLinkStateLeavesTheLink() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = newDocumentFileRest(documentFileService);
    DocumentAccessEntity nodeEntity = newDocumentAccessEntity(null);
    NodePermission nodePermission = new NodePermission();
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    mockEntityBuilder().when(() -> EntityBuilder.toNodePermission(nodeEntity, documentFileService, spaceService, identityManager))
                       .thenReturn(nodePermission);

    Response response = documentFileRest1.updatePermissions(null, nodeEntity);

    assertEquals(Response.Status.NO_CONTENT.getStatusCode(), response.getStatus());
    verify(documentFileService).updatePermissions("123", nodePermission, 1L);
    verify(publicDocumentAccessService, never()).updateDocumentAccess(anyString(), any(), any(), anyLong());
    verify(publicDocumentAccessService, never()).revokeDocumentPublicAccess(anyString(), anyLong());
  }

  /**
   * A link password the password rules refuse answers 400 before anything is
   * saved, the access included.
   */
  @Test
  public void testUpdatePermissionsWithARefusedLinkPasswordSavesNothing() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = newDocumentFileRest(documentFileService);
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getLocale()).thenReturn(new Locale("en"));
    DocumentAccessEntity nodeEntity = newDocumentAccessEntity(new PublicLinkChangeEntity(true, "12345678", null, true));
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);

    Response response = documentFileRest1.updatePermissions(request, nodeEntity);

    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    verify(publicDocumentAccessService, never()).updateDocumentAccess(anyString(), any(), any(), anyLong());
    verify(documentFileService, never()).updatePermissions(anyString(), any(), anyLong());
  }

  /**
   * A refusal of the one service call answers as the access save's own: 403
   * with the rule's code, audited once, and 401 for a user who cannot edit the
   * document.
   */
  @Test
  public void testUpdatePermissionsWithTheLinkStateAnswersTheServiceRefusals() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = newDocumentFileRest(documentFileService);
    DocumentAccessEntity nodeEntity = newDocumentAccessEntity(new PublicLinkChangeEntity(false, null, null, false));
    NodePermission nodePermission = new NodePermission();
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");
    mockEntityBuilder().when(() -> EntityBuilder.toNodePermission(nodeEntity, documentFileService, spaceService, identityManager))
                       .thenReturn(nodePermission);
    mockEntityBuilder().when(() -> EntityBuilder.toPublicLinkChange(any())).thenCallRealMethod();
    doThrow(accessManagementRefusal(DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION)).when(publicDocumentAccessService)
                                                                                           .updateDocumentAccess(eq("123"),
                                                                                                                 eq(nodePermission),
                                                                                                                 any(),
                                                                                                                 eq(1L));

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      Response response = documentFileRest1.updatePermissions(null, nodeEntity);

      assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
      assertEquals(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED, response.getEntity());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "123",
                                                          DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL));
    }

    doThrow(new IllegalAccessException("cannot edit")).when(publicDocumentAccessService)
                                                      .updateDocumentAccess(eq("123"), eq(nodePermission), any(), eq(1L));
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), documentFileRest1.updatePermissions(null, nodeEntity).getStatus());
  }

  private DocumentFileRest newDocumentFileRest(DocumentFileService documentFileService) {
    return new DocumentFileRest(documentFileService,
                                spaceService,
                                identityManager,
                                metadataService,
                                settingService,
                                publicDocumentAccessService,
                                externalDownloadService,
                                documentWebDavService);
  }

  private DocumentAccessEntity newDocumentAccessEntity(PublicLinkChangeEntity publicLink) {
    DocumentAccessEntity nodeEntity = new DocumentAccessEntity();
    nodeEntity.setId("123");
    nodeEntity.setAcl(new NodePermissionEntity());
    nodeEntity.setPublicLink(publicLink);
    return nodeEntity;
  }

  @Test
  public void testCreatePublicAccessLinkRefusedWhenTheSpaceLimitsAccessManagement() throws Exception {
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    when(documentFileService1.hasEditPermissionOnDocument("123", 1L)).thenReturn(true);
    when(publicDocumentAccessService.createDocumentPublicAccess(1L, "123", null, 0L, false))
                                                                                          .thenThrow(accessManagementRefusal(DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION));

    PublicDocumentAccessOptionsEntity options = new PublicDocumentAccessOptionsEntity();
    options.setExpirationDate(0L);
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      Response response = documentFileRest1.createPublicAccessLink(null, "123", options);

      assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
      assertEquals(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED, response.getEntity());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "123",
                                                          DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL));
    }
  }

  @Test
  public void testRevokePublicAccessLink() throws Exception {
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    when(documentFileService1.hasEditPermissionOnDocument("123", 1L)).thenReturn(true);

    Response response = documentFileRest1.revokePublicAccessLink("123");

    assertEquals(Response.Status.NO_CONTENT.getStatusCode(), response.getStatus());
    verify(publicDocumentAccessService).revokeDocumentPublicAccess("123", 1L);

    doThrow(accessManagementRefusal(DocumentSharingRefusedException.REVOKE_PUBLIC_LINK_ACTION)).when(publicDocumentAccessService)
                                                                                           .revokeDocumentPublicAccess("123",
                                                                                                                       1L);
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");
    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      response = documentFileRest1.revokePublicAccessLink("123");

      assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
      assertEquals(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED, response.getEntity());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "123",
                                                          DocumentSharingRefusedException.REVOKE_PUBLIC_LINK_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL));
    }
  }

  @Test
  public void testGetDocumentAnswersAccessManagementOnTheCommittedSettings() throws Exception {
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");
    FileNode document = new FileNode();
    when(documentFileService1.getDocumentById("123", "mary")).thenReturn(document);
    FileNodeEntity entity = new FileNodeEntity();
    // the cached space still lets the user manage access
    NodePermissionEntity acl = new NodePermissionEntity();
    acl.setCanEdit(true);
    entity.setAcl(acl);
    mockEntityBuilder().when(() -> EntityBuilder.toDocumentItemEntity(documentFileService1,
                                                                      identityManager,
                                                                      spaceService,
                                                                      metadataService,
                                                                      publicDocumentAccessService,
                                                                      document,
                                                                      null,
                                                                      1L))
                       .thenReturn(entity);
    when(documentFileService1.getSpaceAccess("123", 1L)).thenReturn(new DocumentSpaceAccess(false, false));

    Response response = documentFileRest1.getDocument("123", null);

    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    assertFalse(((AbstractNodeEntity) response.getEntity()).getAcl().isCanManageAccess());

    // a refusal the cached listing still says is turned back on by the committed decision
    entity.getAcl().setCanManageAccess(false);
    when(documentFileService1.getSpaceAccess("123", 1L)).thenReturn(new DocumentSpaceAccess(true, false));
    response = documentFileRest1.getDocument("123", null);
    assertTrue(((AbstractNodeEntity) response.getEntity()).getAcl().isCanManageAccess());

    // "Keep documents inside the space" is answered on the committed settings, whatever the cached listing said
    assertFalse(((AbstractNodeEntity) response.getEntity()).getAcl().isKeptInsideSpace());
    when(documentFileService1.getSpaceAccess("123", 1L)).thenReturn(new DocumentSpaceAccess(true, true));
    response = documentFileRest1.getDocument("123", null);
    assertTrue(((AbstractNodeEntity) response.getEntity()).getAcl().isKeptInsideSpace());
    entity.getAcl().setKeptInsideSpace(true);
    when(documentFileService1.getSpaceAccess("123", 1L)).thenReturn(new DocumentSpaceAccess(true, false));
    response = documentFileRest1.getDocument("123", null);
    assertFalse(((AbstractNodeEntity) response.getEntity()).getAcl().isKeptInsideSpace());

    // a user who may not edit the document never manages its access
    entity.getAcl().setCanEdit(false);
    response = documentFileRest1.getDocument("123", null);
    assertFalse(((AbstractNodeEntity) response.getEntity()).getAcl().isCanManageAccess());
  }

  @Test
  public void testUpdatePermissionsRefusedWhenTheSpaceKeepsItsDocumentsInside() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    DocumentAccessEntity nodeEntity = new DocumentAccessEntity();
    nodeEntity.setId("123");
    nodeEntity.setAcl(new NodePermissionEntity());
    NodePermission nodePermission = new NodePermission();
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    mockEntityBuilder().when(() -> EntityBuilder.toNodePermission(nodeEntity, documentFileService, spaceService, identityManager))
                       .thenReturn(nodePermission);
    doThrow(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_SHARE,
                                                7L,
                                                "123",
                                                DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION)).when(documentFileService)
                                                                                                           .updatePermissions("123",
                                                                                                                              nodePermission,
                                                                                                                              1L);
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      Response response = documentFileRest1.updatePermissions(null, nodeEntity);

      assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
      assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_SHARE, response.getEntity());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "123",
                                                          DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL));
    }
  }

  @Test
  public void testCreatePublicAccessLinkRefusedWhenTheSpaceKeepsItsDocumentsInside() throws Exception {
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    when(documentFileService1.hasEditPermissionOnDocument("123", 1L)).thenReturn(true);
    when(publicDocumentAccessService.createDocumentPublicAccess(1L, "123", null, 0L, false))
                                                                                          .thenThrow(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_PUBLIC_LINK,
                                                                                                                                         7L,
                                                                                                                                         "123",
                                                                                                                                         DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION));
    PublicDocumentAccessOptionsEntity options = new PublicDocumentAccessOptionsEntity();
    options.setExpirationDate(0L);
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      Response response = documentFileRest1.createPublicAccessLink(null, "123", options);

      assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
      assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_PUBLIC_LINK, response.getEntity());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "123",
                                                          DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL));
    }
  }

  private static DocumentSharingRefusedException accessManagementRefusal(String action) {
    return new DocumentSharingRefusedException(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED, 7L, "123", action);
  }

  @Test
  public void testCreateShortcut() throws Exception {
    mockRestUtils().when(() -> RestUtils.getCurrentUser()).thenReturn("user");
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);

    Response response = documentFileRest1.createShortcut(null, null, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("Document's id should not be empty", response.getEntity());
    response = documentFileRest1.createShortcut("11111111", null, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("Document destination path should not be empty", response.getEntity());

    doNothing().when(documentFileStorage).createShortcut("11111111", "/Groups/spaces/test/Documents/test", "user", null);
    response = documentFileRest.createShortcut("11111111", "/Groups/spaces/test/Documents/test", null);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());

    when(documentFileRest.createShortcut("11111111",
                                         "/Groups/spaces/test/Documents/test",
                                         null)).thenThrow(RuntimeException.class);
    response = documentFileRest.createShortcut("11111111", "/Groups/spaces/test/Documents/test", null);
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }

  @Test
  public void getFileVersions() {
    FileVersion fileVersion = new FileVersion();
    fileVersion.setCurrent(true);
    fileVersion.setTitle("test.docx");
    fileVersion.setVersionNumber(1);
    fileVersion.setId("4ezadazd465az4d");
    fileVersion.setCreatedDate(new Date());
    fileVersion.setAuthorFullName("user user");
    fileVersion.setAuthor("user");
    List<FileVersion> versions = new ArrayList<>();
    versions.add(fileVersion);
    Response response = documentFileRest.getFileVersions(null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(0L);
    mockRestUtils().when(() -> RestUtils.getCurrentUser()).thenReturn("user");
    response = documentFileRest.getFileVersions("3654654651");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    when(documentFileService.getFileVersions("655645ezfefzef6z54", "user")).thenReturn(versions);
    response = documentFileRest.getFileVersions("qsdqs54dq65sd");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    when(documentFileRest.getFileVersions("qsdqs54dq65sd")).thenThrow(IllegalArgumentException.class);
    response = documentFileRest.getFileVersions("qsdqs54dq65sd");
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    when(documentFileRest.getFileVersions("qsdqs54dq65sd")).thenThrow(RuntimeException.class);
    response = documentFileRest.getFileVersions("qsdqs54dq65sd");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }

  @Test
  public void getNewName() throws Exception {
    Response response = documentFileRest.getNewName(null, "patg", 1L, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    response = documentFileRest.getNewName("123", "patg", 1L, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    response = documentFileRest.getNewName("123", "patg", 1L, "125");
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    org.exoplatform.services.security.Identity userID = mockRestUserForOwnerNotFound();
    when(documentFileStorage.getNewName(1L, "123", "path", "test", userID)).thenReturn("new");
    response = documentFileRest.getNewName("123", "path", 1L, "test");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    assertEquals("new", response.getEntity());
    when(documentFileStorage.getNewName(1L, "123", "path", "test", userID)).thenThrow(RuntimeException.class);
    response = documentFileRest.getNewName("123", "path", 1L, "test");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }

  /** The folder is resolved for the user who asks, never through the call that carries no user. */
  @Test
  @SuppressWarnings("deprecation")
  public void getNewNameIsAskedOnBehalfOfTheCurrentUser() throws Exception {
    org.exoplatform.services.security.Identity userID = mockRestUserForOwnerNotFound();
    when(documentFileStorage.getNewName(1L, "123", "path", "test", userID)).thenReturn("new");

    Response response = documentFileRest.getNewName("123", "path", 1L, "test");

    assertEquals("new", response.getEntity());
    verify(documentFileStorage, times(1)).getNewName(1L, "123", "path", "test", userID);
    verify(documentFileStorage, never()).getNewName(anyLong(), anyString(), anyString(), anyString());
  }

  /** The answer depends on the caller's rights on the folder: a shared cache never stores it, the found one or the missing one. */
  @Test
  public void getNewNameIsNotStoredByASharedCache() throws Exception {
    org.exoplatform.services.security.Identity userID = mockRestUserForOwnerNotFound();
    when(documentFileStorage.getNewName(1L, "123", "path", "test", userID)).thenReturn("new");

    Response found = documentFileRest.getNewName("123", "path", 1L, "test");

    assertEquals(Response.Status.OK.getStatusCode(), found.getStatus());
    javax.ws.rs.core.CacheControl foundCacheControl = (javax.ws.rs.core.CacheControl) found.getMetadata().getFirst("Cache-Control");
    assertNotNull("the found answer carries a cache control", foundCacheControl);
    assertTrue(foundCacheControl.isNoStore());
    assertTrue(foundCacheControl.isPrivate());

    when(documentFileStorage.getNewName(1L, "123", "path", "test", userID)).thenThrow(new ObjectNotFoundException("not found"));

    Response missing = documentFileRest.getNewName("123", "path", 1L, "test");

    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), missing.getStatus());
    javax.ws.rs.core.CacheControl missingCacheControl = (javax.ws.rs.core.CacheControl) missing.getMetadata().getFirst("Cache-Control");
    assertNotNull("the missing answer carries a cache control", missingCacheControl);
    assertTrue(missingCacheControl.isNoStore());
    assertTrue(missingCacheControl.isPrivate());
  }

  @Test
  public void getNewNameOwnerNotFound() throws Exception {
    org.exoplatform.services.security.Identity userID = mockRestUserForOwnerNotFound();
    when(documentFileStorage.getNewName(1L, "123", "path", "test", userID)).thenThrow(new ObjectNotFoundException("not found"));
    Response response = documentFileRest.getNewName("123", "path", 1L, "test");
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
  }

  @Test
  public void createFolderOwnerNotFound() throws Exception {
    org.exoplatform.services.security.Identity userID = mockRestUserForOwnerNotFound();
    when(documentFileStorage.createFolder(2L, "11111111", null, "222", userID)).thenThrow(new ObjectNotFoundException("not found"));

    Response response = documentFileRest.createFolder("11111111", null, 2L, "222");
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
  }

  @Test
  public void getBiggestDocumentsOwnerNotFound() throws Exception {
    org.exoplatform.services.security.Identity userID = mockRestUserForOwnerNotFound();
    when(documentFileStorage.getBiggestDocuments(2L, userID, 0, 10)).thenThrow(new ObjectNotFoundException("not found"));

    Response response = documentFileRest.getBiggestDocuments(2L, 0, 10);
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
  }

  @Test
  public void moveDocumentOwnerNotFound() throws Exception {
    org.exoplatform.services.security.Identity userID = mockRestUserForOwnerNotFound();
    doThrow(new ObjectNotFoundException("not found")).when(documentFileStorage)
                                                     .moveDocument(2L, "11111111", "/dest", userID, "keepBoth");

    Response response = documentFileRest.moveDocument("11111111", 2L, "/dest", "keepBoth");
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
  }

  @Test
  public void renameDocumentOwnerNotFound() throws Exception {
    org.exoplatform.services.security.Identity userID = mockRestUserForOwnerNotFound();
    doThrow(new ObjectNotFoundException("not found")).when(documentFileStorage)
                                                     .renameDocument(2L, "11111111", "renameTest", userID);

    Response response = documentFileRest.updateDocument("name", "11111111", 2L, "renameTest", "", null);
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
  }

  @Test
  public void setDocumentVisibilityOwnerNotFound() throws Exception {
    org.exoplatform.services.security.Identity userID = mockRestUserForOwnerNotFound();
    doThrow(new ObjectNotFoundException("not found")).when(documentFileStorage)
                                                     .setDocumentVisibility(2L, "11111111", true, userID);

    Response response = documentFileRest.updateDocument("visibility", "11111111", 2L, null, null, true);
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
  }

  private org.exoplatform.services.security.Identity mockRestUserForOwnerNotFound() throws Exception {
    String username = "testuser";
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(userID));
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(currentOwnerId);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentity(identityManager)).thenReturn(currentIdentity);
    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    return userID;
  }

  @Test
  public void updateDocumentDescription() throws IllegalAccessException, RepositoryException {
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    doNothing().when(documentFileService1).updateDocumentDescription(1L, "123", "hello", 1L);
    Response response = documentFileRest1.updateDocument("description", "123", 1L,  "", "hello", null);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    doThrow(new AccessDeniedException()).when(documentFileService1).updateDocumentDescription(1L, "123", "hello", 1L);
    response = documentFileRest1.updateDocument("description", "123", 1L, "", "hello", null);
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    doThrow(new RuntimeException()).when(documentFileService1).updateDocumentDescription(1L, "123", "hello", 1L);
    response = documentFileRest1.updateDocument("description", "123", 1L, "", "hello", null);
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }
  @Test
  public void testUpdateDocumentVisibility() throws ObjectAlreadyExistsException, ObjectNotFoundException {
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    String username = "testuser";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(root));
    long currentOwnerId = 1;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(currentOwnerId);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);
    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    Response response = documentFileRest.updateDocument("visibility", null, null, "","", null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("either_ownerId_or_documentID_is_mandatory", response.getEntity());
    response = documentFileRest.updateDocument("visibility","11111111", 1L, "", "", null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("Document hidden value should not be empty", response.getEntity());
    doNothing().when(documentFileStorage).setDocumentVisibility(2L, "11111111", true, userID);
    response = documentFileRest.updateDocument("visibility","11111111", 1L, "", "", true);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
  }

  @Test
  public void getFullTreeData() {
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    Response response = documentFileRest1.getFullTreeData(null, null,  "",true,true);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    when(documentFileRest1.getFullTreeData(1L, "123",  "",true,true)).thenThrow(IllegalAccessException.class);
    response = documentFileRest1.getFullTreeData(1L, "123",  "",true,true);
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    when(documentFileRest1.getFullTreeData(1L, "123",  "",true,true)).thenThrow(ObjectNotFoundException.class);
    response = documentFileRest1.getFullTreeData(1L, "123",  "",true,true);
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    when(documentFileRest1.getFullTreeData(1L, "123",  "",true,true)).thenThrow(RuntimeException.class);
    response = documentFileRest1.getFullTreeData(1L, "123",  "",true,true);
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }

  @Test
  public void updateVersionSummary() {
    mockRestUtils().when(() -> RestUtils.getCurrentUser()).thenReturn("user");
    Map<String, String> summary = new HashMap<>();
    summary.put("value", "test");
    FileVersion fileVersion = new FileVersion();
    fileVersion.setCurrent(true);
    fileVersion.setTitle("test.docx");
    fileVersion.setVersionNumber(1);
    fileVersion.setId("4ezadazd465az4d");
    fileVersion.setCreatedDate(new Date());
    fileVersion.setAuthorFullName("user user");
    fileVersion.setAuthor("user");
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    Response response = documentFileRest1.updateVersionSummary(summary, null, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    response = documentFileRest1.updateVersionSummary(summary, "1225", null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(0L);
    response = documentFileRest1.updateVersionSummary(summary, "123", "123336");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    when(documentFileService1.updateVersionSummary(anyString(), anyString(), anyString(), anyString())).thenReturn(fileVersion);
    response = documentFileRest1.updateVersionSummary(summary, "123", "123336");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    when(documentFileService1.updateVersionSummary(anyString(),
                                                   anyString(),
                                                   anyString(),
                                                   anyString())).thenThrow(IllegalArgumentException.class);
    response = documentFileRest1.updateVersionSummary(summary, "123", "123336");
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
  }

  @Test
  public void shouldThrowServerErrorWhenUpdateSummary() {
    mockRestUtils().when(() -> RestUtils.getCurrentUser()).thenReturn("user");
    Map<String, String> summary = new HashMap<>();
    summary.put("value", "test");
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    when(documentFileService1.updateVersionSummary(anyString(),
                                                   anyString(),
                                                   anyString(),
                                                   anyString())).thenThrow(RuntimeException.class);
    Response response = documentFileRest1.updateVersionSummary(summary, "123", "123336");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }

  @Test
  public void restoreVersion() {
    mockRestUtils().when(() -> RestUtils.getCurrentUser()).thenReturn("user");
    FileVersion fileVersion = new FileVersion();
    fileVersion.setCurrent(true);
    fileVersion.setTitle("test.docx");
    fileVersion.setVersionNumber(1);
    fileVersion.setId("4ezadazd465az4d");
    fileVersion.setCreatedDate(new Date());
    fileVersion.setAuthorFullName("user user");
    fileVersion.setAuthor("user");
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    Response response = documentFileRest1.restoreVersion(null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(0L);
    response = documentFileRest1.restoreVersion("123");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    when(documentFileService1.restoreVersion(anyString(), anyString())).thenReturn(fileVersion);
    response = documentFileRest1.restoreVersion("123");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    doThrow(new RuntimeException()).when(documentFileService1).restoreVersion(anyString(), anyString());
    response = documentFileRest1.restoreVersion("123");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }

  @Test
  public void testRenameDocumentWithExistTitle() throws Exception {
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(2L);
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    doThrow(new ObjectAlreadyExistsException("exist")).when(documentFileService1).renameDocument(1L, "123", "test", 2L);
    Response response = documentFileRest1.updateDocument("name", "123", 1L, "test","", null);
    assertEquals(Response.Status.CONFLICT.getStatusCode(), response.getStatus());
  }

  @Test
  public void testMoveWithExistTitle() throws Exception {
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(2L);
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    doThrow(new ObjectAlreadyExistsException("exist")).when(documentFileService1).moveDocument(1L, "123", "test", 2L, "");
    Response response = documentFileRest1.moveDocument("123", 1L, "test", "");
    assertEquals(Response.Status.CONFLICT.getStatusCode(), response.getStatus());
  }

  /**
   * A move the storage refuses because the user may not add to its
   * destination answers 403 with the refusal's code as its body, for the UI
   * to tell it (D-37). Mutant: the IllegalAccessException catch removed, the
   * refusal answering 500.
   */
  @Test
  public void moveIntoADestinationTheUserMayNotAddToAnswers403WithItsCode() throws Exception {
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(2L);
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    doThrow(new IllegalAccessException("cannot_add_to_folder")).when(documentFileService1)
                                                               .moveDocument(1L, "123", "/dest", 2L, "keepBoth");

    Response response = documentFileRest1.moveDocument("123", 1L, "/dest", "keepBoth");

    assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
    assertEquals("cannot_add_to_folder", response.getEntity());
  }

  /**
   * A shortcut whose destination is not a folder answers 400 with the
   * refusal's code as its body. Mutant: the IllegalArgumentException catch
   * removed, the refusal answering 500.
   */
  @Test
  public void shortcutIntoADestinationThatIsNotAFolderAnswers400WithItsCode() throws Exception {
    mockRestUtils().when(() -> RestUtils.getCurrentUser()).thenReturn("user");
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    doThrow(new IllegalArgumentException("destination_is_not_a_folder")).when(documentFileService1)
                                                                        .createShortcut("123", "/dest/file.docx", "user", null);

    Response response = documentFileRest1.createShortcut("123", "/dest/file.docx", null);

    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertEquals("destination_is_not_a_folder", response.getEntity());
  }

  /**
   * A copy, a duplicate, a move, a shortcut and a template copy that would
   * take a document out of a space keeping its documents inside answer 403
   * with the rule's code as their body, and each logs one refusal on the REST
   * channel, naming the user. Mutants, one per endpoint: its refusal catch
   * removed (the duplicate answers 401, the shortcut 500, the move and the
   * template copy 403 with no log line).
   */
  @Test
  public void aCopyMoveOrShortcutOutOfAProtectedSpaceAnswers403WithItsCodeAndIsLogged() throws Exception {
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(2L);
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    when(documentFileService1.copyDocument("123", "dest", 2L)).thenThrow(keptInsideRefusal(DocumentSharingRefusedException.COPY_ACTION));
    when(documentFileService1.duplicateDocument(1L, "123", "Copy of", 2L)).thenThrow(keptInsideRefusal(DocumentSharingRefusedException.COPY_ACTION));
    doThrow(keptInsideRefusal(DocumentSharingRefusedException.MOVE_ACTION)).when(documentFileService1)
                                                                       .moveDocument(1L, "123", "/dest", 2L, "keepBoth");
    doThrow(keptInsideRefusal(DocumentSharingRefusedException.CREATE_SHORTCUT_ACTION)).when(documentFileService1)
                                                                                  .createShortcut("123", "/dest", "mary", null);
    when(documentFileService1.createDocumentFromTemplateDocument(0L, "123", "dest", "copy", 2L))
                                                                                              .thenThrow(keptInsideRefusal(DocumentSharingRefusedException.CREATE_FROM_TEMPLATE_ACTION));

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      assertKeptInsideRefusal(documentFileRest1.duplicateDocument(1L, "123", "dest", null, null));
      assertKeptInsideRefusal(documentFileRest1.duplicateDocument(1L, "123", null, "Copy of", null));
      assertKeptInsideRefusal(documentFileRest1.moveDocument("123", 1L, "/dest", "keepBoth"));
      assertKeptInsideRefusal(documentFileRest1.createShortcut("123", "/dest", null));
      assertKeptInsideRefusal(documentFileRest1.createDocumentFromTemplateDocument(null, "123", "dest", "copy", null));

      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "123",
                                                          DocumentSharingRefusedException.COPY_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL),
                   times(2));
      for (String action : List.of(DocumentSharingRefusedException.MOVE_ACTION,
                                   DocumentSharingRefusedException.CREATE_SHORTCUT_ACTION,
                                   DocumentSharingRefusedException.CREATE_FROM_TEMPLATE_ACTION)) {
        audit.verify(() -> SpaceSecurityAudit.actionRefused(7L, "123", action, "mary", DocumentSharingRefusedException.REST_CHANNEL));
      }
      audit.verifyNoMoreInteractions();
    }
  }

  private static DocumentSharingRefusedException keptInsideRefusal(String action) {
    return new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT, 7L, "123", action);
  }

  private static void assertKeptInsideRefusal(Response response) {
    assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT, response.getEntity());
  }

  private MockedStatic<RestUtils> mockRestUtils() {
    if (REST_UTILS == null) {
      REST_UTILS = mockStatic(RestUtils.class);
    }
    return REST_UTILS;
  }

  private MockedStatic<EntityBuilder> mockEntityBuilder() {
    if (ENTITY_BUILDER == null) {
      ENTITY_BUILDER = mockStatic(EntityBuilder.class);
    }
    return ENTITY_BUILDER;
  }

  @Test
  public void createNewVersion() {
    mockRestUtils().when(() -> RestUtils.getCurrentUser()).thenReturn("user");
    FileVersion fileVersion = new FileVersion();
    fileVersion.setCurrent(true);
    fileVersion.setTitle("test.docx");
    fileVersion.setVersionNumber(1);
    fileVersion.setId("123");
    fileVersion.setCreatedDate(new Date());
    fileVersion.setAuthorFullName("user user");
    fileVersion.setAuthor("user");
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    InputStream newContent = new ByteArrayInputStream("test".getBytes());
    Response response = documentFileRest1.createNewVersion(null, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(0L);
    response = documentFileRest1.createNewVersion(newContent, "123");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    when(documentFileService1.createNewVersion(anyString(), anyString(), any())).thenReturn(fileVersion);
    response = documentFileRest1.createNewVersion(newContent, "123");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    doThrow(new RuntimeException()).when(documentFileService1).createNewVersion(anyString(), anyString(), any());
    response = documentFileRest1.createNewVersion(newContent, "123");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }

  @Test
  public void moveDocuments() throws IllegalAccessException {
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("user");
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    AbstractNodeEntity abstractNodeEntity = mock(AbstractNodeEntity.class);
    List<AbstractNodeEntity> documents = List.of(abstractNodeEntity);
    Response response = documentFileRest1.moveDocuments(1, null, new ArrayList<>(), null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    response = documentFileRest1.moveDocuments(1, null, documents, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    response = documentFileRest1.moveDocuments(1, 1L, documents, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(0L);
    response = documentFileRest1.moveDocuments(1, 1L, documents, "destPath");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    mockEntityBuilder().when(() -> EntityBuilder.toAbstractNodes(documents)).thenReturn(new ArrayList<AbstractNode>());
    response = documentFileRest1.moveDocuments(1, 1L, documents, "destPath");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    doThrow(new RuntimeException()).when(documentFileService1)
                                   .moveDocuments(anyInt(), anyLong(), anyList(), anyString(), anyLong());
    response = documentFileRest1.moveDocuments(1, 1L, documents, "destPath");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }

  @Test
  public void getSize() throws IllegalAccessException, ObjectNotFoundException {
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    Response response = documentFileRest1.getSize(null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    when(documentFileService1.getDocumentsSizeStat(1L, 1L)).thenThrow(new RuntimeException());
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, "username");
    currentIdentity.setId(String.valueOf(currentOwnerId));
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentity(identityManager)).thenReturn(currentIdentity);
    response = documentFileRest1.getSize(1L);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
  }

  @Test
  public void updateSize() {
    String username = "user";
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    Response response = documentFileRest1.addSize(null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    response = documentFileRest1.addSize(1L);
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentity(identityManager)).thenReturn(currentIdentity);
    response = documentFileRest1.addSize(1L);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
  }

  @Test
  public void createPublicAccessLink() throws IllegalAccessException, ObjectAlreadyExistsException {
    long expirationDate = new Date().getTime();
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getLocale()).thenReturn(new Locale("en"));
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    publicDocumentAccess.setPasswordHashKey("hash");
    PublicDocumentAccessOptionsEntity params = new PublicDocumentAccessOptionsEntity();
    params.setPassword("12345678");
    params.setExpirationDate(expirationDate);
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(0L, 1L);
    when(documentFileService1.hasEditPermissionOnDocument("123", 1L)).thenReturn(false, true);
    Response response = documentFileRest1.createPublicAccessLink(request, null, params);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    response = documentFileRest1.createPublicAccessLink(request, "123", params);
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    response = documentFileRest1.createPublicAccessLink(request, "123", params);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    params.setPassword("Password123456");
    response = documentFileRest1.createPublicAccessLink(request, "123", params);
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    when(publicDocumentAccessService.createDocumentPublicAccess(1L,
                                                                "123",
                                                                "Password123456",
                                                                expirationDate,
                                                                false)).thenReturn(publicDocumentAccess);
    response = documentFileRest1.createPublicAccessLink(request, "123", params);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    when(publicDocumentAccessService.getPublicDocumentAccess("123")).thenReturn(null, publicDocumentAccess);
    response = documentFileRest1.createPublicAccessLink(request, "123", params);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    when(publicDocumentAccessService.createDocumentPublicAccess(1L,
                                                                "123",
                                                                "Password123456",
                                                                expirationDate,
                                                                false)).thenThrow(RuntimeException.class);
    ListAppender<ILoggingEvent> logs = new ListAppender<>();
    logs.start();
    Logger restLogger = (Logger) LoggerFactory.getLogger(DocumentFileRest.class.getName());
    restLogger.addAppender(logs);
    try {
      response = documentFileRest1.createPublicAccessLink(request, "123", params);
      assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
      assertEquals(1, errors(logs));

      // A link the service could not save: it has logged why, the endpoint adds
      // no error of its own
      logs.list.clear();
      doReturn(null).when(publicDocumentAccessService)
                    .createDocumentPublicAccess(1L, "123", "Password123456", expirationDate, false);
      response = documentFileRest1.createPublicAccessLink(request, "123", params);
      assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
      assertEquals(0, errors(logs));

      doThrow(new ObjectAlreadyExistsException("exists")).when(publicDocumentAccessService)
                                                         .createDocumentPublicAccess(1L,
                                                                                     "123",
                                                                                     "Password123456",
                                                                                     expirationDate,
                                                                                     false);
      response = documentFileRest1.createPublicAccessLink(request, "123", params);
      assertEquals(Response.Status.CONFLICT.getStatusCode(), response.getStatus());
      assertEquals(0, errors(logs));
    } finally {
      restLogger.detachAppender(logs);
    }
  }

  private static long errors(ListAppender<ILoggingEvent> logs) {
    return logs.list.stream().filter(event -> event.getLevel() == Level.ERROR).count();
  }

  @Test
  public void getPublicAccessLink() throws IllegalAccessException {
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    publicDocumentAccess.setNodeId("1233");
    publicDocumentAccess.setExpirationDate(new Date());
    publicDocumentAccess.setPasswordHashKey("100:test:test");
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(0L, 1L);
    Response response = documentFileRest1.getPublicAccessLink(null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertTrue(String.valueOf(response.getMetadata().getFirst("Cache-Control")).contains("no-store"));
    response = documentFileRest1.getPublicAccessLink("1233");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    assertTrue(String.valueOf(response.getMetadata().getFirst("Cache-Control")).contains("no-store"));
    when(publicDocumentAccessService.getPublicDocumentAccess("1233")).thenReturn(publicDocumentAccess);
    response = documentFileRest1.getPublicAccessLink("1233");
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    assertTrue(String.valueOf(response.getMetadata().getFirst("Cache-Control")).contains("no-store"));
    assertNull(response.getEntity());
    verify(publicDocumentAccessService, never()).getPublicDocumentAccess("1233");
    when(documentFileService1.hasEditPermissionOnDocument("1233", 1L)).thenReturn(true);
    when(publicDocumentAccessService.getPublicDocumentAccess("1233")).thenReturn(null);
    response = documentFileRest1.getPublicAccessLink("1233");
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    assertTrue(String.valueOf(response.getMetadata().getFirst("Cache-Control")).contains("no-store"));
    when(publicDocumentAccessService.getPublicDocumentAccess("1233")).thenReturn(publicDocumentAccess);
    response = documentFileRest1.getPublicAccessLink("1233");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    assertTrue(String.valueOf(response.getMetadata().getFirst("Cache-Control")).contains("no-store"));
    when(publicDocumentAccessService.getPublicDocumentAccess("1233")).thenThrow(new RuntimeException());
    response = documentFileRest1.getPublicAccessLink("1233");
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
    assertTrue(String.valueOf(response.getMetadata().getFirst("Cache-Control")).contains("no-store"));
  }

  @Test
  public void publicAccessDocumentWithoutPublicLink() throws ObjectNotFoundException {
    when(publicDocumentAccessService.getPublicDocumentInfo("123")).thenThrow(new ObjectNotFoundException("no public link"));
    Response response = documentFileRest.publicAccessDocument("123");
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    assertNull(response.getEntity());
    assertNotStored(response);
    verifyNoInteractions(externalDownloadService);
  }

  @Test
  public void publicAccessDocumentWithLockedPublicLink() throws ObjectNotFoundException {
    when(publicDocumentAccessService.getPublicDocumentInfo("123")).thenReturn(new PublicDocumentInfo("document.pdf",
                                                                                                     "application/pdf",
                                                                                                     true,
                                                                                                     false));

    Response response = documentFileRest.publicAccessDocument("123");

    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    JSONObject answer = new JSONObject((String) response.getEntity());
    assertEquals("123", answer.getString("nodeId"));
    assertTrue(answer.getBoolean("hasPublicLink"));
    assertTrue(answer.getBoolean("isAccessLocked"));
    assertFalse(answer.getBoolean("isAccessExpired"));
    assertEquals("document.pdf", answer.getString("documentName"));
    assertEquals("application/pdf", answer.getString("documentType"));
    assertNotStored(response);
    verifyNoInteractions(externalDownloadService);
    verify(publicDocumentAccessService, times(1)).getPublicDocumentInfo("123");
    verifyNoMoreInteractions(publicDocumentAccessService);
  }

  @Test
  public void publicAccessDocumentWithExpiredPublicLink() throws ObjectNotFoundException {
    when(publicDocumentAccessService.getPublicDocumentInfo("123")).thenReturn(new PublicDocumentInfo("document.pdf",
                                                                                                     "application/pdf",
                                                                                                     false,
                                                                                                     true));

    Response response = documentFileRest.publicAccessDocument("123");

    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    JSONObject answer = new JSONObject((String) response.getEntity());
    assertTrue(answer.getBoolean("hasPublicLink"));
    assertFalse(answer.getBoolean("isAccessLocked"));
    assertTrue(answer.getBoolean("isAccessExpired"));
    assertEquals("document.pdf", answer.getString("documentName"));
    assertNotStored(response);
  }

  @Test
  public void publicAccessDocumentWithoutNodeId() {
    Response response = documentFileRest.publicAccessDocument(" ");
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertNotStored(response);
    verifyNoInteractions(externalDownloadService, publicDocumentAccessService);
  }

  /**
   * A file of a public link is sent as it is read, never held whole in memory:
   * the answer is a stream that closes the file's content once it is sent.
   */
  @Test
  public void downloadDocument() throws Exception {
    Response response = documentFileRest.downloadDocument(null, null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertNoStore(response);
    when(externalDownloadService.openDocumentDownload("123", "late")).thenThrow(new PublicLinkRefusedException("123", PublicLinkAccess.EXPIRED));
    when(externalDownloadService.openDocumentDownload("123", "wrong")).thenThrow(new PublicLinkRefusedException("123",
                                                                                                                 PublicLinkAccess.INVALID_PASSWORD));
    response = documentFileRest.downloadDocument("123", "late");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    assertEquals("access expired", response.getEntity());
    assertNoStore(response);
    response = documentFileRest.downloadDocument("123", "wrong");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    assertEquals("access is not valid", response.getEntity());
    assertNoStore(response);
    java.util.concurrent.atomic.AtomicBoolean contentClosed = new java.util.concurrent.atomic.AtomicBoolean();
    DownloadContent file = new DownloadContent("123", "test file.pdf", "application/pdf", 4, new java.io.ByteArrayInputStream("test".getBytes()) {
      @Override
      public void close() {
        contentClosed.set(true);
      }
    });
    when(externalDownloadService.openDocumentDownload("123", null)).thenThrow(new ObjectNotFoundException("gone")).thenReturn(file);
    response = documentFileRest.downloadDocument("123", null);
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    assertNoStore(response);
    response = documentFileRest.downloadDocument("123", null);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    assertNoStore(response);
    assertEquals("application/pdf", String.valueOf(response.getMetadata().getFirst("Content-Type")));
    assertEquals("attachment; filename=\"test%20file.pdf\"; filename*=UTF-8''test%20file.pdf",
                 response.getMetadata().getFirst("Content-Disposition"));
    assertEquals("the browser shows the download's size", "4", String.valueOf(response.getMetadata().getFirst("Content-Length")));
    assertTrue("the file is sent as it is read", response.getEntity() instanceof javax.ws.rs.core.StreamingOutput);
    assertFalse("the content stays open until it is sent", contentClosed.get());
    ByteArrayOutputStream sent = new ByteArrayOutputStream();
    ((javax.ws.rs.core.StreamingOutput) response.getEntity()).write(sent);
    assertEquals("test", sent.toString());
    assertTrue("the content, and the session it is read through, are closed once sent", contentClosed.get());
    when(externalDownloadService.openDocumentDownload("123", null)).thenThrow(RuntimeException.class);
    response = documentFileRest.downloadDocument("123", null);
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
    assertNoStore(response);
  }

  /**
   * A folder download past the limits of the platform answers the error a
   * failed download answers, with no body, and is logged by one warning that
   * names the limit reached, with no stack trace.
   */
  @Test
  public void downloadFolderOfAPublicLinkPastTheLimitsAnswersAnErrorAndLogsOneWarning() throws Exception {
    when(externalDownloadService.openDocumentDownload("456", null)).thenThrow(new DownloadTooLargeException("The download visits more than 5 items"));
    ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(DocumentFileRest.class);
    ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                                                                                             new ch.qos.logback.core.read.ListAppender<>();
    appender.start();
    logger.addAppender(appender);

    Response response;
    try {
      response = documentFileRest.downloadDocument("456", null);
    } finally {
      logger.detachAppender(appender);
    }

    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
    assertNull(response.getEntity());
    assertNoStore(response);
    List<ch.qos.logback.classic.spi.ILoggingEvent> problems =
                                                            appender.list.stream()
                                                                         .filter(event -> event.getLevel()
                                                                                               .isGreaterOrEqual(ch.qos.logback.classic.Level.WARN))
                                                                         .toList();
    assertEquals(problems.toString(), 1, problems.size());
    assertEquals(ch.qos.logback.classic.Level.WARN, problems.get(0).getLevel());
    assertTrue(problems.get(0).getFormattedMessage(), problems.get(0).getFormattedMessage().contains("more than 5 items"));
    assertNull("a refusal is logged without a stack trace", problems.get(0).getThrowableProxy());
  }

  /**
   * A protected document's link is answered on every endpoint as a node with
   * no link: the downloads as an expired link, the public link page as 404,
   * each private and no-store, and the document is neither checked for a
   * download nor opened.
   */
  @Test
  public void aProtectedDocumentLinkIsAnsweredAsNoLinkOnEveryEndpoint() throws Exception {
    when(publicDocumentAccessService.getLinkAccess("123", "password")).thenReturn(PublicLinkAccess.NONE);
    when(externalDownloadService.openDocumentDownload("123", "password")).thenThrow(new PublicLinkRefusedException("123",
                                                                                                                   PublicLinkAccess.NONE));
    when(publicDocumentAccessService.getPublicDocumentInfo("123")).thenThrow(new ObjectNotFoundException("no link"));

    Response response = documentFileRest.downloadDocument("123", "password");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    assertEquals("access expired", response.getEntity());
    assertNoStore(response);

    response = documentFileRest.checkDocumentDownload("123", "password");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    assertNoStore(response);

    response = documentFileRest.publicAccessDocument("123");
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    assertNull(response.getEntity());
    assertNoStore(response);

    verify(externalDownloadService, never()).checkDocumentDownload(anyString());
    verify(publicDocumentAccessService, times(1)).getLinkAccess("123", "password");
  }

  private static void assertNoStore(Response response) {
    assertTrue("a download's answer, whatever its status, is never kept by a cache",
               String.valueOf(response.getMetadata().getFirst("Cache-Control")).contains("no-store"));
  }

  /**
   * A HEAD on a link answers the status the download would answer and neither
   * reads the document nor builds a folder's zip. The method is reached only
   * through its {@code @HEAD} annotation: without it, the engine answers a
   * HEAD by running the download, whose zip is then built for nothing.
   */
  @Test
  public void checkDocumentDownloadAnswersTheDownloadStatusWithoutBuildingTheZip() throws Exception {
    java.lang.reflect.Method head = DocumentFileRest.class.getMethod("checkDocumentDownload", String.class, String.class);
    assertTrue(head.isAnnotationPresent(javax.ws.rs.HEAD.class));
    assertEquals("/download", head.getAnnotation(javax.ws.rs.Path.class).value());

    when(publicDocumentAccessService.getLinkAccess("456", null)).thenReturn(PublicLinkAccess.GRANTED);
    Response response = documentFileRest.checkDocumentDownload("456", null);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    assertNull(response.getEntity());
    assertNoStore(response);
    verify(externalDownloadService).checkDocumentDownload("456");

    doThrow(ObjectNotFoundException.class).when(externalDownloadService).checkDocumentDownload("456");
    response = documentFileRest.checkDocumentDownload("456", null);
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    assertNoStore(response);

    when(publicDocumentAccessService.getLinkAccess("789", null)).thenReturn(PublicLinkAccess.EXPIRED);
    response = documentFileRest.checkDocumentDownload("789", null);
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    assertNoStore(response);
    verify(externalDownloadService, never()).checkDocumentDownload("789");

    // A password-protected link: the HEAD passes the caller's password on
    when(publicDocumentAccessService.getLinkAccess("321", "right")).thenReturn(PublicLinkAccess.GRANTED);
    response = documentFileRest.checkDocumentDownload("321", "right");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    assertNoStore(response);
    verify(externalDownloadService).checkDocumentDownload("321");

    // The same link asked with a wrong password
    when(publicDocumentAccessService.getLinkAccess("321", "wrong")).thenReturn(PublicLinkAccess.INVALID_PASSWORD);
    response = documentFileRest.checkDocumentDownload("321", "wrong");
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
    assertNoStore(response);
    verify(externalDownloadService, times(1)).checkDocumentDownload("321");

    response = documentFileRest.checkDocumentDownload("", null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    assertNoStore(response);
    verify(externalDownloadService, never()).openDocumentDownload(anyString(), nullable(String.class));
    verify(externalDownloadService, never()).downloadZippedFolder(anyString());
  }

  /**
   * A folder link the creator's rights cannot archive (no creator recorded,
   * creator gone or disabled, folder unreadable by the creator) answers 404;
   * a folder's zip is sent as it is read from its file, whose stream closing
   * deletes it (EXO-91530).
   */
  @Test
  public void downloadFolderOfAPublicLinkTheCreatorCannotArchiveIsNotFound() throws Exception {
    when(externalDownloadService.openDocumentDownload("456", null)).thenThrow(ObjectNotFoundException.class);

    Response response = documentFileRest.downloadDocument("456", null);
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    assertNoStore(response);

    reset(externalDownloadService);
    java.util.concurrent.atomic.AtomicBoolean zipClosed = new java.util.concurrent.atomic.AtomicBoolean();
    when(externalDownloadService.openDocumentDownload("456", null)).thenReturn(new DownloadContent("456",
                                                                                             "folder.zip",
                                                                                             "application/zip",
                                                                                             3,
                                                                                             new java.io.ByteArrayInputStream("zip".getBytes()) {
                                                                                               @Override
                                                                                               public void close() {
                                                                                                 zipClosed.set(true);
                                                                                               }
                                                                                             }));
    response = documentFileRest.downloadDocument("456", null);
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
    assertEquals("application/zip", String.valueOf(response.getMetadata().getFirst("Content-Type")));
    assertEquals("attachment; filename=\"folder.zip\"; filename*=UTF-8''folder.zip",
                 response.getMetadata().getFirst("Content-Disposition"));
    ByteArrayOutputStream zipSent = new ByteArrayOutputStream();
    ((javax.ws.rs.core.StreamingOutput) response.getEntity()).write(zipSent);
    assertEquals("zip", zipSent.toString());
    assertTrue("the zip's stream, whose closing deletes the zip, is closed once sent", zipClosed.get());
    assertTrue("a zip is never kept by a cache", String.valueOf(response.getMetadata().getFirst("Cache-Control")).contains("no-store"));
  }

  @Test
  public void importDocuments() throws Exception {
    String username = "user";
    org.exoplatform.services.security.Identity user = new org.exoplatform.services.security.Identity(username);
    ConversationState.setCurrent(new ConversationState(user));
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("user");
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);
    Response response = documentFileRest1.importDocuments("1", null, null, null, "ignore");
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    response = documentFileRest1.importDocuments(null, "1", null, null, "ignore");
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), response.getStatus());
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(1L);
    response = documentFileRest1.importDocuments("1", "1", null, null, "ignore");
    assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
  }

  @Test
  public void testGetSettings() {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService,
            spaceService,
            identityManager,
            metadataService,
            settingService,
            publicDocumentAccessService,
            externalDownloadService,
            documentWebDavService);
    String userName = "user";
    Long ownerId = 1L;
    Identity currentUserIdentity = mock(Identity.class);
    org.exoplatform.services.security.Identity user = new org.exoplatform.services.security.Identity(userName);
    ConversationState.setCurrent(new ConversationState(user));
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentity(identityManager)).thenReturn(currentUserIdentity);
    when(documentFileService.canImport(user)).thenReturn(true);

    Response response = documentFileRest1.getSettings(1L);
    assertEquals(200, response.getStatus());
    DocumentsUserSettings documentsUserSettings = (DocumentsUserSettings) response.getEntity();
    assertEquals(documentsUserSettings.getCanImport(), true);
  }

  @Test
  public void testGetDocumentsThumb() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest = new DocumentFileRest(documentFileService,
            spaceService,
            identityManager,
            metadataService,
            settingService,
            publicDocumentAccessService,
            externalDownloadService,
            documentWebDavService);
    Request request = mock(Request.class);
    UriInfo uriInfo = mock(UriInfo.class);
    Response response = documentFileRest.getDocumentContent(uriInfo, request, null, "imageThumbnail", null, null, false, null, null);
    assertEquals(400, response.getStatus());
    documentFileRest.getDocumentContent(uriInfo, request, "docId", null, null, null, false, null, null);
    assertEquals(400, response.getStatus());
    FileContent fileThumbnail = new FileContent(null, "testThumbnail", "image/mpeg", null, new Date());
    String userName = "user";
    org.exoplatform.services.security.Identity root = new org.exoplatform.services.security.Identity(userName);
    ConversationState.setCurrent(new ConversationState(root));
    when(documentFileService.getImageThumbnailRead("imageThumbnail", "docId", userName, 250, 250)).thenReturn(new DocumentContentRead(fileThumbnail,
                                                                                                                                      false));
    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "imageThumbnail", null, "250x250", false, null, null);
    assertEquals(200, response.getStatus());
    javax.ws.rs.core.CacheControl previewCacheControl =
                                                    (javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control");
    assertTrue(previewCacheControl.isPrivate());
    when(request.evaluatePreconditions(any(EntityTag.class))).thenReturn(Response.notModified());
    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "imageThumbnail", "1", "250x250", false, null, null);
    assertEquals(304, response.getStatus());
    previewCacheControl = (javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control");
    assertNotNull(previewCacheControl);
    assertTrue(previewCacheControl.isPrivate());
    when(request.evaluatePreconditions(any(EntityTag.class))).thenReturn(null);
    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "250x250", false, null, null);
    assertEquals(404, response.getStatus());
    when(documentFileService.getDocumentContent("docId", userName, false)).thenReturn(new DocumentContentRead(fileThumbnail, false));
    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "250x250", false, null, null);
    assertEquals(200, response.getStatus());
    when(documentFileService.getImageThumbnailRead("file", "12", userName, 0, 0)).thenThrow(IllegalAccessException.class);
    response = documentFileRest.getDocumentContent(uriInfo, request, "12", "file", null, "0x0", false, null, null);
    assertEquals(403, response.getStatus());
  }

  @Test
  public void testCreateVideoThumbnailRefusals() throws Exception {
    DocumentFileService thumbnailFileService = mock(DocumentFileService.class);
    DocumentFileRest thumbnailRest = new DocumentFileRest(thumbnailFileService,
                                                          spaceService,
                                                             identityManager,
                                                             metadataService,
                                                             settingService,
                                                             publicDocumentAccessService,
                                                             externalDownloadService,
                                                             documentWebDavService);
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity("user")));
    String data = Base64.getEncoder().encodeToString(new byte[] { 1 });

    Response response = thumbnailRest.createVideoThumbnail(null, "docId", "videoThumbnail", "axb", data);
    assertEquals(400, response.getStatus());
    assertEquals("size_invalid", response.getEntity());
    response = thumbnailRest.createVideoThumbnail(null, "docId", "videoThumbnail", "250x250", "not base64!");
    assertEquals(400, response.getStatus());
    assertEquals("data_not_base64", response.getEntity());
    verifyNoInteractions(thumbnailFileService);

    when(thumbnailFileService.createThumbnail(eq("file"), any(), eq("user"), anyInt(), anyInt())).thenThrow(new IllegalArgumentException("thumbnail_type_not_supported"));
    response = thumbnailRest.createVideoThumbnail(null, "12", "file", "250x250", data);
    assertEquals(400, response.getStatus());
    assertEquals("thumbnail_type_not_supported", response.getEntity());

    when(thumbnailFileService.createThumbnail(eq("videoThumbnail"), any(), eq("user"), anyInt(), anyInt())).thenThrow(IllegalAccessException.class);
    response = thumbnailRest.createVideoThumbnail(null, "docId", "videoThumbnail", "250x250", data);
    assertEquals(403, response.getStatus());
  }

  @Test
  public void testGetDocumentPathInDrive() throws Exception {
    long userIdentityId = 1;
    long spaceIdentityId = 2;
    String driveDocumentPath = "/Groups/spaces/space_b/Documents/folderA/docA";
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(userIdentityId);
    org.exoplatform.services.security.Identity userAclIdentity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(userAclIdentity);
    Identity userIdentity = new Identity(OrganizationIdentityProvider.NAME, "user");
    when(identityManager.getIdentity(userIdentityId)).thenReturn(userIdentity);

    Response response = documentFileRest.getDocumentPathInDrive(null, spaceIdentityId);
    assertEquals(400, response.getStatus());
    assertEquals("documentId_is_mandatory", response.getEntity());
    response = documentFileRest.getDocumentPathInDrive("docA", 0);
    assertEquals(400, response.getStatus());
    assertEquals("ownerId_is_mandatory", response.getEntity());

    when(documentFileStorage.getDocumentPathInDrive("docA", spaceIdentityId, userAclIdentity)).thenReturn(driveDocumentPath);
    response = documentFileRest.getDocumentPathInDrive("docA", spaceIdentityId);
    assertEquals(200, response.getStatus());
    assertEquals(driveDocumentPath, response.getEntity());
    assertNotStored(response);

    when(documentFileStorage.getDocumentPathInDrive("docA", spaceIdentityId, userAclIdentity)).thenReturn(null);
    response = documentFileRest.getDocumentPathInDrive("docA", spaceIdentityId);
    assertEquals(204, response.getStatus());
    assertNull(response.getEntity());
    assertNotStored(response);

    when(documentFileStorage.getDocumentPathInDrive("docA",
                                                    spaceIdentityId,
                                                    userAclIdentity)).thenThrow(new ObjectNotFoundException("Node with id docA not found"));
    response = documentFileRest.getDocumentPathInDrive("docA", spaceIdentityId);
    assertEquals(404, response.getStatus());
    assertEquals("document_or_drive_not_found", response.getEntity());
    assertNotStored(response);

    when(identityManager.getIdentity(userIdentityId)).thenReturn(null);
    response = documentFileRest.getDocumentPathInDrive("docA", spaceIdentityId);
    assertEquals(403, response.getStatus());
    assertEquals("user_identity_not_resolved", response.getEntity());
    assertNotStored(response);

    when(identityManager.getIdentity(userIdentityId)).thenReturn(userIdentity);
    doThrow(new IllegalStateException("Error")).when(documentFileStorage)
                                               .getDocumentPathInDrive("docA", spaceIdentityId, userAclIdentity);
    response = documentFileRest.getDocumentPathInDrive("docA", spaceIdentityId);
    assertEquals(500, response.getStatus());
    assertEquals("error_retrieving_document_path_in_drive", response.getEntity());
    assertNotStored(response);
  }

  private void assertNotStored(Response response) {
    javax.ws.rs.core.CacheControl cacheControl = (javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control");
    assertNotNull(cacheControl);
    assertTrue(cacheControl.isNoStore());
    assertTrue(cacheControl.isPrivate());
  }

  @Test
  public void testCreateDocumentFromTemplateDocument() throws Exception {
    mockRestUtils().when(() -> RestUtils.getCurrentUserIdentityId(identityManager)).thenReturn(2L);
    DocumentFileService documentFileService1 = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest1 = new DocumentFileRest(documentFileService1,
                                                              spaceService,
                                                              identityManager,
                                                              metadataService,
                                                              settingService,
                                                              publicDocumentAccessService,
                                                              externalDownloadService,
                                                              documentWebDavService);

    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(),
                 documentFileRest1.createDocumentFromTemplateDocument(1L, " ", "dest", "Report", null).getStatus());
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(),
                 documentFileRest1.createDocumentFromTemplateDocument(null, "tpl", "", "Report", null).getStatus());
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(),
                 documentFileRest1.createDocumentFromTemplateDocument(1L, "tpl", "dest", " ", null).getStatus());
    verify(documentFileService1, never()).createDocumentFromTemplateDocument(anyLong(), anyString(), anyString(), anyString(), anyLong());

    doThrow(new ObjectAlreadyExistsException("exists")).when(documentFileService1)
                                                        .createDocumentFromTemplateDocument(1L, "tpl", "dest", "Taken", 2L);
    assertEquals(Response.Status.CONFLICT.getStatusCode(),
                 documentFileRest1.createDocumentFromTemplateDocument(1L, "tpl", "dest", "Taken", null).getStatus());

    doThrow(new IllegalAccessException("denied")).when(documentFileService1)
                                                  .createDocumentFromTemplateDocument(1L, "tpl", "dest", "Denied", 2L);
    assertEquals(Response.Status.FORBIDDEN.getStatusCode(),
                 documentFileRest1.createDocumentFromTemplateDocument(1L, "tpl", "dest", "Denied", null).getStatus());

    doThrow(new ObjectNotFoundException("missing")).when(documentFileService1)
                                                    .createDocumentFromTemplateDocument(1L, "tpl", "dest", "Missing", 2L);
    assertEquals(Response.Status.NOT_FOUND.getStatusCode(),
                 documentFileRest1.createDocumentFromTemplateDocument(1L, "tpl", "dest", "Missing", null).getStatus());

    doThrow(new IllegalArgumentException("title_is_not_valid")).when(documentFileService1)
                                                               .createDocumentFromTemplateDocument(1L, "tpl", "dest", "a/b", 2L);
    Response invalid = documentFileRest1.createDocumentFromTemplateDocument(1L, "tpl", "dest", "a/b", null);
    assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), invalid.getStatus());
    // The body of a 400 is the refusal's message code
    assertEquals("title_is_not_valid", invalid.getEntity());

    doThrow(new IllegalStateException("boom")).when(documentFileService1)
                                               .createDocumentFromTemplateDocument(1L, "tpl", "dest", "Broken", 2L);
    assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(),
                 documentFileRest1.createDocumentFromTemplateDocument(1L, "tpl", "dest", "Broken", null).getStatus());

    FileNode created = new FileNode();
    created.setId("new-1");
    created.setName("report.docx");
    when(documentFileService1.createDocumentFromTemplateDocument(1L, "tpl", "dest", "Report", 2L)).thenReturn(created);
    FileNodeEntity entity = new FileNodeEntity();
    entity.setId("new-1");
    mockEntityBuilder().when(() -> EntityBuilder.toDocumentItemEntity(documentFileService1,
                                                                      identityManager,
                                                                      spaceService,
                                                                      metadataService,
                                                                      publicDocumentAccessService,
                                                                      created,
                                                                      null,
                                                                      2L))
                       .thenReturn(entity);
    Response ok = documentFileRest1.createDocumentFromTemplateDocument(1L, "tpl", "dest", "Report", null);
    assertEquals(Response.Status.OK.getStatusCode(), ok.getStatus());
    assertEquals("new-1", ((AbstractNodeEntity) ok.getEntity()).getId());

    // No owner: the destination alone names the folder, and the service gets 0 as owner
    when(documentFileService1.createDocumentFromTemplateDocument(0L, "tpl", "dest", "Report", 2L)).thenReturn(created);
    mockEntityBuilder().when(() -> EntityBuilder.toDocumentItemEntity(documentFileService1,
                                                                      identityManager,
                                                                      spaceService,
                                                                      metadataService,
                                                                      publicDocumentAccessService,
                                                                      created,
                                                                      null,
                                                                      2L))
                       .thenReturn(entity);
    assertEquals(Response.Status.OK.getStatusCode(),
                 documentFileRest1.createDocumentFromTemplateDocument(null, "tpl", "dest", "Report", null).getStatus());
  }

  /**
   * The content of a file is served whole with Accept-Ranges, or in the single
   * byte range the Range header asks for, so that a player can start a
   * recording anywhere; a range beyond the content answers 416.
   */
  @Test
  public void testGetDocumentContentRange() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest = new DocumentFileRest(documentFileService,
            spaceService,
            identityManager,
            metadataService,
            settingService,
            publicDocumentAccessService,
            externalDownloadService,
            documentWebDavService);
    Request request = mock(Request.class);
    UriInfo uriInfo = mock(UriInfo.class);
    String userName = "user";
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity(userName)));
    when(documentFileService.getDocumentContent("docId", userName, false)).thenAnswer(invocation -> new DocumentContentRead(new DocumentFileContent("docId",
                                                                                                                        "meeting.mp4",
                                                                                                                        "video/mp4",
                                                                                                                        new ByteArrayInputStream("0123456789".getBytes()),
                                                                                                                        new Date(1000L),
                                                                                                                        10), false));

    Response response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "0x0", false, null, null);
    assertEquals(200, response.getStatus());
    assertEquals("bytes", response.getMetadata().getFirst("Accept-Ranges"));

    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "0x0", false, "bytes=2-5", null);
    assertEquals(206, response.getStatus());
    assertEquals("bytes 2-5/10", response.getMetadata().getFirst("Content-Range"));
    assertEquals("2345", new String(((InputStream) response.getEntity()).readAllBytes()));

    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "0x0", false, "bytes=-3", null);
    assertEquals(206, response.getStatus());
    assertEquals("789", new String(((InputStream) response.getEntity()).readAllBytes()));

    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "0x0", false, "bytes=10-", null);
    assertEquals(416, response.getStatus());
    assertEquals("bytes */10", response.getMetadata().getFirst("Content-Range"));

    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "0x0", false, "bytes=2-5", "\"1000-0x0\"");
    assertEquals(206, response.getStatus());
    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "0x0", false, "bytes=2-5", "\"999-0x0\"");
    assertEquals(200, response.getStatus());
    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "0x0", false, "bytes=2-5", "W/\"1000-0x0\"");
    assertEquals(200, response.getStatus());
    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "0x0", false, "bytes=2-5", "Thu, 01 Jan 1970 00:00:01 GMT");
    assertEquals(200, response.getStatus());
  }

  /**
   * The content a document is opened with holds the repository session of its
   * read until it is closed: it is sent when the response is a 200 or a 206,
   * whose runtime closes it, and is closed here when it is not sent, because
   * the client's copy is current or the response fails.
   */
  @Test
  public void testGetDocumentContentClosesTheContentItDoesNotSend() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest = new DocumentFileRest(documentFileService,
                                                             spaceService,
                                                             identityManager,
                                                             metadataService,
                                                             settingService,
                                                             publicDocumentAccessService,
                                                             externalDownloadService,
                                                             documentWebDavService);
    Request request = mock(Request.class);
    UriInfo uriInfo = mock(UriInfo.class);
    String userName = "user";
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity(userName)));
    List<String> closed = new ArrayList<>();
    when(documentFileService.getDocumentContent("docId", userName, false)).thenAnswer(invocation -> new DocumentContentRead(contentClosingInto(closed,
                                                                                                                  "sent",
                                                                                                                  "meeting.mp4"), false));
    when(documentFileService.getDocumentContent("noName", userName, false)).thenAnswer(invocation -> new DocumentContentRead(contentClosingInto(closed,
                                                                                                                  "failed",
                                                                                                                  null), false));

    when(request.evaluatePreconditions(any(EntityTag.class))).thenReturn(null);
    Response response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "0x0", false, null, null);
    assertEquals(200, response.getStatus());
    assertTrue("The content is closed while it is sent", closed.isEmpty());

    when(request.evaluatePreconditions(any(EntityTag.class))).thenReturn(Response.notModified());
    response = documentFileRest.getDocumentContent(uriInfo, request, "docId", "content", null, "0x0", false, null, null);
    assertEquals(304, response.getStatus());
    assertEquals("The content is not closed when it is not sent", List.of("sent"), closed);

    when(request.evaluatePreconditions(any(EntityTag.class))).thenReturn(null);
    response = documentFileRest.getDocumentContent(uriInfo, request, "noName", "content", null, "0x0", false, null, null);
    assertEquals(500, response.getStatus());
    assertEquals("The content is not closed when the response fails", List.of("sent", "failed"), closed);

    when(documentFileService.getDocumentContent("headDoc", userName, false)).thenAnswer(invocation -> new DocumentContentRead(contentClosingInto(closed,
                                                                                                                   "head",
                                                                                                                   "meeting.mp4"), false));
    when(request.getMethod()).thenReturn("GET");
    response = documentFileRest.getDocumentContent(uriInfo, request, "headDoc", "content", null, "0x0", false, null, null);
    assertEquals(200, response.getStatus());
    assertEquals("The content is closed while it is sent to a GET", List.of("sent", "failed"), closed);

    when(request.getMethod()).thenReturn("HEAD");
    response = documentFileRest.getDocumentContent(uriInfo, request, "headDoc", "content", null, "0x0", false, null, null);
    assertEquals(200, response.getStatus());
    assertEquals("The content is not closed when a HEAD does not send it", List.of("sent", "failed", "head"), closed);
    assertEquals("bytes", response.getMetadata().getFirst("Accept-Ranges"));
    assertEquals(10L, response.getMetadata().getFirst("Content-Length"));
    assertNotNull(response.getMetadata().getFirst("ETag"));

    when(documentFileService.getDocumentContent("down", userName, false)).thenThrow(new IllegalStateException("down"));
    response = documentFileRest.getDocumentContent(uriInfo, request, "down", "content", null, "0x0", false, null, null);
    assertEquals("A failure to open the content is answered", 500, response.getStatus());
  }

  private DocumentFileRest restOn(DocumentFileService documentFileService) {
    return new DocumentFileRest(documentFileService,
                                spaceService,
                                identityManager,
                                metadataService,
                                settingService,
                                publicDocumentAccessService,
                                externalDownloadService,
                                documentWebDavService);
  }

  private static DocumentSharingRefusedException downloadRefusal(String documentId) {
    return new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                               7L,
                                               documentId,
                                               DocumentSharingRefusedException.DOWNLOAD_ACTION);
  }

  /**
   * The content asked as a file (download=true) is answered as an attachment;
   * the plain form inline, as today. Mutant: the attachment form not given.
   */
  @Test
  public void testGetDocumentContentAskedAsAFileIsAnAttachment() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest = restOn(documentFileService);
    Request request = mock(Request.class);
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity("user")));
    when(documentFileService.getDocumentContent("docId", "user", true)).thenAnswer(invocation -> new DocumentContentRead(contentClosingInto(new ArrayList<>(),
                                                                                                                                              "file",
                                                                                                                                              "plan.docx"),
                                                                                                                           false));
    when(documentFileService.getDocumentContent("docId", "user", false)).thenAnswer(invocation -> new DocumentContentRead(contentClosingInto(new ArrayList<>(),
                                                                                                                                               "inline",
                                                                                                                                               "plan.docx"),
                                                                                                                            false));

    Response response = documentFileRest.getDocumentContent(null, request, "docId", "content", null, "0x0", true, null, null);
    assertEquals(200, response.getStatus());
    assertTrue(String.valueOf(response.getMetadata().getFirst("Content-Disposition")).startsWith("attachment; filename=\"plan.docx\""));
    assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isPrivate());

    response = documentFileRest.getDocumentContent(null, request, "docId", "content", null, "0x0", false, null, null);
    assertTrue(String.valueOf(response.getMetadata().getFirst("Content-Disposition")).startsWith("filename=\"plan.docx\""));
  }

  /**
   * A refused read answers 403 with the download code, never stored, logged on
   * the REST channel; it is decided before the request's preconditions, so a
   * conditional request is refused rather than answered 304 (D-18, TR-S10).
   * Mutants: the refusal caught as a plain access refusal; not logged; decided
   * after the preconditions.
   */
  @Test
  public void testGetDocumentContentRefusedByItsSpaceAnswers403WithTheCode() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest = restOn(documentFileService);
    Request request = mock(Request.class);
    when(request.evaluatePreconditions(any(EntityTag.class))).thenReturn(Response.notModified());
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity("mary")));
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");
    when(documentFileService.getDocumentContent("docx", "mary", false)).thenThrow(downloadRefusal("docx"));
    when(documentFileService.getDocumentContent("docx", "mary", true)).thenThrow(downloadRefusal("docx"));

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      for (boolean download : List.of(false, true)) {
        Response response = documentFileRest.getDocumentContent(null, request, "docx", "content", "1", "0x0", download, null, null);

        assertEquals(403, response.getStatus());
        assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, response.getEntity());
        assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());
      }
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "docx",
                                                          DocumentSharingRefusedException.DOWNLOAD_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL),
                   times(2));
    }
  }

  /**
   * Every answer of a document of a space keeping its documents inside, a 200
   * and a 304, carries no-store and no Expires, even when the request names
   * its last modification; another document keeps its private, cacheable
   * answer (TR-S10). Mutants: CACHE_CONTROL kept for the protected 200 or 304;
   * an Expires sent.
   */
  @Test
  public void testGetDocumentContentOfAProtectedDocumentIsNeverStored() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest = restOn(documentFileService);
    Request request = mock(Request.class);
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity("user")));
    when(documentFileService.getDocumentContent("image", "user", false)).thenAnswer(invocation -> new DocumentContentRead(contentClosingInto(new ArrayList<>(),
                                                                                                                                               "image",
                                                                                                                                               "photo.png"),
                                                                                                                            true));
    when(documentFileService.getDocumentContent("free", "user", false)).thenAnswer(invocation -> new DocumentContentRead(contentClosingInto(new ArrayList<>(),
                                                                                                                                              "free",
                                                                                                                                              "photo.png"),
                                                                                                                           false));

    Response response = documentFileRest.getDocumentContent(null, request, "image", "content", "1", "0x0", false, null, null);
    assertEquals(200, response.getStatus());
    assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());
    assertNull(response.getMetadata().getFirst("Expires"));

    // a builder of its own for each request: building one consumes it
    when(request.evaluatePreconditions(any(EntityTag.class))).thenAnswer(invocation -> Response.notModified());
    response = documentFileRest.getDocumentContent(null, request, "image", "content", "1", "0x0", false, null, null);
    assertEquals(304, response.getStatus());
    assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());

    response = documentFileRest.getDocumentContent(null, request, "free", "content", "1", "0x0", false, null, null);
    assertEquals(304, response.getStatus());
    javax.ws.rs.core.CacheControl freeCacheControl = (javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control");
    assertTrue(freeCacheControl.isPrivate());
    assertFalse(freeCacheControl.isNoStore());
    assertNotNull(response.getMetadata().getFirst("Expires"));
  }

  /**
   * An image thumbnail of a document of a space keeping its documents inside,
   * a 200 and a 304, carries no-store and no Expires, even when the request
   * names its last modification; another document's thumbnail keeps its
   * private, cacheable answer (TR-S10). Mutants: the read's decision not taken
   * for the thumbnail; CACHE_CONTROL kept for the protected 200 or 304; an
   * Expires sent.
   */
  @Test
  public void testGetImageThumbnailOfAProtectedImageIsNeverStored() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest = restOn(documentFileService);
    Request request = mock(Request.class);
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity("user")));
    when(documentFileService.getImageThumbnailRead("imageThumbnail", "image", "user", 0, 0))
      .thenAnswer(invocation -> new DocumentContentRead(new FileContent("1", "photo.png", "image/png", null, new Date(1000)), true));
    when(documentFileService.getImageThumbnailRead("imageThumbnail", "free", "user", 0, 0))
      .thenAnswer(invocation -> new DocumentContentRead(new FileContent("2", "photo.png", "image/png", null, new Date(1000)), false));

    Response response = documentFileRest.getDocumentContent(null, request, "image", "imageThumbnail", "1", "0x0", false, null, null);
    assertEquals(200, response.getStatus());
    assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());
    assertNull(response.getMetadata().getFirst("Expires"));

    response = documentFileRest.getDocumentContent(null, request, "free", "imageThumbnail", "1", "0x0", false, null, null);
    assertEquals(200, response.getStatus());
    javax.ws.rs.core.CacheControl freeCacheControl = (javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control");
    assertTrue(freeCacheControl.isPrivate());
    assertFalse(freeCacheControl.isNoStore());
    assertNotNull(response.getMetadata().getFirst("Expires"));

    // a builder of its own for each request: building one consumes it
    when(request.evaluatePreconditions(any(EntityTag.class))).thenAnswer(invocation -> Response.notModified());
    response = documentFileRest.getDocumentContent(null, request, "image", "imageThumbnail", "1", "0x0", false, null, null);
    assertEquals(304, response.getStatus());
    assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());
    assertNull(response.getMetadata().getFirst("Expires"));

    response = documentFileRest.getDocumentContent(null, request, "free", "imageThumbnail", "1", "0x0", false, null, null);
    assertEquals(304, response.getStatus());
    freeCacheControl = (javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control");
    assertTrue(freeCacheControl.isPrivate());
    assertFalse(freeCacheControl.isNoStore());
  }

  /**
   * A thumbnail size that does not parse, is negative or is above 1200, the
   * largest a shipped caller asks (the info drawer's preview), answers 400
   * before anything is read; 0x0, 250x250 and 1200x1200 are read. Mutants: no
   * bound; the bound off by one; a non-number answered 500.
   */
  @Test
  public void testGetDocumentThumbnailBoundsTheSizeItIsAsked() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest = restOn(documentFileService);
    Request request = mock(Request.class);
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity("user")));
    FileContent thumbnail = new FileContent("1", "thumb", "image/png", null, new Date());
    when(documentFileService.getImageThumbnailRead(eq("imageThumbnail"), eq("docId"), eq("user"), anyInt(), anyInt())).thenReturn(new DocumentContentRead(thumbnail,
                                                                                                                                                        false));

    for (String size : List.of("1201x10", "10x1201", "-1x0", "0x-1", "axb", "10", "", "10x10x10", "1000000000x1")) {
      Response response = documentFileRest.getDocumentContent(null, request, "docId", "imageThumbnail", null, size, false, null, null);

      assertEquals(size, 400, response.getStatus());
      assertTrue(size, ((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());
    }
    verify(documentFileService, never()).getImageThumbnailRead(anyString(), anyString(), anyString(), anyInt(), anyInt());

    assertEquals(200, documentFileRest.getDocumentContent(null, request, "docId", "imageThumbnail", null, "0x0", false, null, null).getStatus());
    assertEquals(200, documentFileRest.getDocumentContent(null, request, "docId", "imageThumbnail", null, "250x250", false, null, null).getStatus());
    assertEquals(200, documentFileRest.getDocumentContent(null, request, "docId", "imageThumbnail", null, "1200x1200", false, null, null).getStatus());
    verify(documentFileService).getImageThumbnailRead("imageThumbnail", "docId", "user", 250, 250);
    verify(documentFileService).getImageThumbnailRead("imageThumbnail", "docId", "user", 1200, 1200);
  }

  /**
   * An image thumbnail its space refuses answers 403 with the download code,
   * logged on the REST channel, rather than the plain access refusal's
   * answer. Mutant: the refusal caught as a plain access refusal.
   */
  @Test
  public void testGetDocumentThumbnailRefusedByItsSpaceAnswers403WithTheCode() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest = restOn(documentFileService);
    Request request = mock(Request.class);
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity("mary")));
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");
    when(documentFileService.getImageThumbnailRead("imageThumbnail", "docx", "mary", 0, 0)).thenThrow(downloadRefusal("docx"));

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      Response response = documentFileRest.getDocumentContent(null, request, "docx", "imageThumbnail", null, "0x0", false, null, null);

      assertEquals(403, response.getStatus());
      assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, response.getEntity());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "docx",
                                                          DocumentSharingRefusedException.DOWNLOAD_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL));
    }
  }

  /**
   * A thumbnail whose source its space refuses after the thumbnail's own
   * decision answers the refusal's 403, never stored, logged on the REST
   * channel; a read that cannot be decided answers 500. Mutants: the carried
   * refusal answered as a failure; the refusal not logged.
   */
  @Test
  public void testGetDocumentThumbnailWhoseSourceIsRefusedAnswers403WithTheCode() throws Exception {
    DocumentFileService documentFileService = mock(DocumentFileService.class);
    DocumentFileRest documentFileRest = restOn(documentFileService);
    Request request = mock(Request.class);
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity("mary")));
    mockRestUtils().when(RestUtils::getCurrentUser).thenReturn("mary");
    when(documentFileService.getImageThumbnailRead("imageThumbnail", "docx", "mary", 0, 0))
      .thenThrow(new DocumentContentRefusedException(downloadRefusal("docx")));
    when(documentFileService.getImageThumbnailRead("imageThumbnail", "down", "mary", 0, 0))
      .thenThrow(new IllegalStateException("unreadable"));

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      Response response = documentFileRest.getDocumentContent(null, request, "docx", "imageThumbnail", null, "0x0", false, null, null);

      assertEquals(403, response.getStatus());
      assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, response.getEntity());
      assertTrue(((javax.ws.rs.core.CacheControl) response.getMetadata().getFirst("Cache-Control")).isNoStore());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "docx",
                                                          DocumentSharingRefusedException.DOWNLOAD_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL));
    }
    assertEquals(500,
                 documentFileRest.getDocumentContent(null, request, "down", "imageThumbnail", null, "0x0", false, null, null)
                                 .getStatus());
  }

  private DocumentFileContent contentClosingInto(List<String> closed, String name, String documentName) {
    return new DocumentFileContent("docId",
                                   documentName,
                                   "video/mp4",
                                   new ByteArrayInputStream("0123456789".getBytes()) {
                                     @Override
                                     public void close() throws IOException {
                                       closed.add(name);
                                       super.close();
                                     }
                                   },
                                   new Date(1000L),
                                   10);
  }
}
