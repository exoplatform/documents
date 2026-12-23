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
package org.exoplatform.documents.service;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;

import io.meeds.analytics.api.service.AnalyticsService;
import io.meeds.portal.thumbnail.model.FileContent;
import org.exoplatform.documents.exception.DocumentContentRefusedException;
import io.meeds.social.space.security.SpaceSecurityAudit;
import io.meeds.social.space.security.exception.ActivityAttachmentRefusedException;
import org.mockito.MockedStatic;
import io.meeds.social.space.security.model.SpaceSecuritySettings;
import io.meeds.social.space.security.service.SpaceSecurityService;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.exception.DownloadEndedRefusedException;
import org.exoplatform.commons.file.model.FileInfo;
import org.exoplatform.commons.file.model.FileItem;
import org.exoplatform.documents.constant.ContentReadKind;
import org.exoplatform.documents.constant.FileListingType;
import org.exoplatform.documents.listener.AttachmentsActivityCacheUpdater;
import org.exoplatform.documents.model.*;
import org.exoplatform.documents.rest.model.AbstractNodeEntity;
import org.exoplatform.documents.rest.model.FileNodeEntity;
import org.exoplatform.documents.rest.util.EntityBuilder;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.services.listener.Event;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Authenticator;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.services.thumbnail.ImageThumbnailService;
import org.exoplatform.social.core.activity.model.ActivityFile;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.activity.model.ExoSocialActivityImpl;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.identity.provider.SpaceIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.core.storage.cache.CachedActivityStorage;

import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;

public class DocumentFileServiceTest {

  private static final String     OWNER          = "owner";

  private static final String     ADMINISTRATORS = "*:/platform/administrators";

  private static final String     TEAM_MEMBERS   = "*:/spaces/team";

  private static final String     TEAM_DRIVE     = "/Groups/spaces/team/Documents";

  private DocumentFileStorage     documentFileStorage;

  private IdentityManager         identityManager;

  private SpaceService            spaceService;

  private IdentityRegistry        identityRegistry;

  private Authenticator           authenticator;

  private DocumentFileServiceImpl documentFileService;

  private JCRDeleteFileStorage    jcrDeleteFileStorage;

  private ListenerService         listenerService;

  private ImageThumbnailService   imageThumbnailService;

  private CachedActivityStorage   cachedActivityStorage;

  private AnalyticsService        analyticsService;

  private RepositoryService       repositoryService;

  private NodeHierarchyCreator    nodeHierarchyCreator;

  private SessionProviderService  sessionProviderService;

  private Identity                currentIdentity;

  String                          userName       = "testuser";

  long                            currentOwnerId = 2;

  @Before
  public void setUp() {
    spaceService = mock(SpaceService.class);
    identityManager = mock(IdentityManager.class);
    identityRegistry = mock(IdentityRegistry.class);
    authenticator = mock(Authenticator.class);
    documentFileStorage = mock(DocumentFileStorage.class);
    listenerService = mock(ListenerService.class);
    jcrDeleteFileStorage = mock(JCRDeleteFileStorage.class);
    cachedActivityStorage = mock(CachedActivityStorage.class);
    analyticsService = mock(AnalyticsService.class);
    imageThumbnailService = mock(ImageThumbnailService.class);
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

    currentIdentity = new Identity(OrganizationIdentityProvider.NAME, userName);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(userName);
    when(identityRegistry.getIdentity(userName)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getOrCreateIdentity(eq(OrganizationIdentityProvider.NAME), eq(userName))).thenReturn(currentIdentity);
    // the users changing access in these tests may edit the documents
    when(documentFileStorage.hasEditPermissions(anyString(), any())).thenReturn(true);
  }

  /**
   * The decision a tool asks before writing a document's content into another
   * folder is the storage's, made for the user the identity id names, and its
   * refusal reaches the caller. Mutant: another user's identity passed.
   */
  @Test
  public void checkCanCopyIntoDecidesForTheUser() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = identityRegistry.getIdentity(userName);
    DocumentSharingRefusedException refusal = new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT,
                                                                                  7L,
                                                                                  "doc",
                                                                                  "convert");
    doThrow(refusal).when(documentFileStorage).checkCanCopyInto("doc", "outside", aclIdentity, "convert");

    documentFileService.checkCanCopyInto("doc", "inside", currentOwnerId, "convert");

    verify(documentFileStorage).checkCanCopyInto("doc", "inside", aclIdentity, "convert");
    assertSame(refusal,
               assertThrows(DocumentSharingRefusedException.class,
                            () -> documentFileService.checkCanCopyInto("doc", "outside", currentOwnerId, "convert")));
  }

  @Test
  public void testClearActivityCacheWhenFileRenamed() throws Exception {

    String documentID = "2";
    Event<String, String> renameFileEvent = new Event<>("rename_file_event", null, documentID);
    lenient().doNothing().when(documentFileStorage).renameDocument(anyLong(), anyString(), anyString(), any());
    documentFileService.renameDocument(1, documentID, "newName", currentOwnerId);
    cachedActivityStorage = mock(CachedActivityStorage.class);
    AttachmentsActivityCacheUpdater attachmentsActivityCacheUpdater = new AttachmentsActivityCacheUpdater(cachedActivityStorage);
    attachmentsActivityCacheUpdater.onEvent(renameFileEvent);
    verify(cachedActivityStorage, times(1)).clearActivityCachedByAttachmentId(documentID);
  }

  @Test
  public void testGetDocumentItems() throws Exception {
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, userName);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(userName);
    DocumentTimelineFilter filter = null;
    Exception exception = assertThrows(IllegalArgumentException.class, () -> {
      documentFileService.getDocumentItems(FileListingType.TIMELINE, null, 0, 0, Long.valueOf(currentIdentity.getId()), false);
    });
    assertEquals(exception.getMessage(), "File filter is mandatory");

    filter = new DocumentTimelineFilter(0L, null);
    DocumentTimelineFilter finalFilter1 = filter;
    exception = assertThrows(IllegalArgumentException.class, () -> {
      documentFileService.getDocumentItems(FileListingType.TIMELINE,
                                           finalFilter1,
                                           0,
                                           0,
                                           Long.valueOf(currentIdentity.getId()),
                                           false);
    });
    assertEquals(exception.getMessage(), "OwnerId is mandatory");

    filter = new DocumentTimelineFilter(Long.valueOf(currentIdentity.getId()), null);
    DocumentTimelineFilter finalFilter = filter;
    exception = assertThrows(IllegalAccessException.class, () -> {
      documentFileService.getDocumentItems(FileListingType.TIMELINE, finalFilter, 0, 0, 0, false);
    });
    assertEquals(exception.getMessage(), "User Identity is mandatory");

    DocumentFolderFilter docFilter = new DocumentFolderFilter("", "", 0L, "");
    DocumentFolderFilter finalDocFilter = docFilter;
    exception = assertThrows(IllegalArgumentException.class, () -> {
      documentFileService.getDocumentItems(FileListingType.TIMELINE,
                                           finalDocFilter,
                                           0,
                                           0,
                                           Long.valueOf(currentIdentity.getId()),
                                           false);
    });
    assertEquals(exception.getMessage(), "filter must be an instance of DocumentTimelineFilter");

    exception = assertThrows(IllegalArgumentException.class, () -> {
      documentFileService.getDocumentItems(FileListingType.FOLDER,
                                           finalFilter,
                                           0,
                                           0,
                                           Long.valueOf(currentIdentity.getId()),
                                           false);
    });
    assertEquals(exception.getMessage(), "filter must be an instance of DocumentFolderFilter");

    exception = assertThrows(IllegalArgumentException.class, () -> {
      documentFileService.getDocumentItems(FileListingType.FOLDER,
                                           finalDocFilter,
                                           0,
                                           0,
                                           Long.valueOf(currentIdentity.getId()),
                                           false);
    });
    assertEquals(exception.getMessage(), "ParentFolderId or OwnerId is mandatory");

    when(identityRegistry.getIdentity(userName)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getOrCreateIdentity(eq(OrganizationIdentityProvider.NAME), eq(userName))).thenReturn(currentIdentity);

    String spacePrettyName = "spacetest";
    currentIdentity.setRemoteId(spacePrettyName);
    Space space = new Space();
    org.exoplatform.services.security.Identity spaceID = new org.exoplatform.services.security.Identity(spacePrettyName);
    when(identityRegistry.getIdentity(spacePrettyName)).thenReturn(spaceID);
    when(spaceService.getSpaceByPrettyName(eq(spacePrettyName))).thenReturn(space);
    when(spaceService.hasAccessPermission(space, userName)).thenReturn(true);

    List<FileNode> files = new ArrayList<>();

    FileNode file1 = new FileNode();
    FileNode file2 = new FileNode();
    FileNode file3 = new FileNode();
    FileNode file4 = new FileNode();

    files.add(file1);
    files.add(file2);
    files.add(file3);
    files.add(file4);

    when(documentFileStorage.getFilesTimeline(filter, spaceID, 0, 0)).thenReturn(files);
    List<? extends AbstractNode> documentItems = documentFileService.getDocumentItems(FileListingType.TIMELINE,
                                                                                      filter,
                                                                                      0,
                                                                                      0,
                                                                                      Long.parseLong(currentIdentity.getId()),
                                                                                      false);
    assertEquals(documentItems.size(), 4);
  }

  @Test
  public void testGetFilesTimeline() throws Exception { // NOSONAR

    String username = "testuser";
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);
    DocumentTimelineFilter filter = new DocumentTimelineFilter(Long.valueOf(currentIdentity.getId()), null);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getOrCreateIdentity(eq(OrganizationIdentityProvider.NAME), eq(username))).thenReturn(currentIdentity);

    DocumentTimelineFilter filter_ = new DocumentTimelineFilter(0L, null);
    DocumentTimelineFilter finalFilter1 = filter_;
    Exception exception = assertThrows(ObjectNotFoundException.class, () -> {
      documentFileService.getFilesTimeline(finalFilter1, 0, 0, Long.valueOf(currentIdentity.getId()));
    });
    assertEquals(exception.getMessage(), "Owner Identity with id : " + finalFilter1.getOwnerId() + " isn't found");

    String spacePrettyName = "spacetest";
    currentIdentity.setRemoteId(spacePrettyName);
    Space space = new Space();
    org.exoplatform.services.security.Identity spaceID = new org.exoplatform.services.security.Identity(spacePrettyName);
    when(identityRegistry.getIdentity(spacePrettyName)).thenReturn(spaceID);
    when(spaceService.getSpaceByPrettyName(eq(spacePrettyName))).thenReturn(space);
    when(spaceService.hasAccessPermission(space, username)).thenReturn(true);

    List<FileNode> files = new ArrayList<>();

    FileNode file1 = new FileNode();
    FileNode file2 = new FileNode();
    FileNode file3 = new FileNode();
    FileNode file4 = new FileNode();

    files.add(file1);
    files.add(file2);
    files.add(file3);
    files.add(file4);

    when(documentFileStorage.getFilesTimeline(filter, spaceID, 0, 0)).thenReturn(files);
    List<FileNode> files_ = new ArrayList<>();
    files_ = documentFileService.getFilesTimeline(filter, 0, 0, Long.valueOf(currentIdentity.getId()));
    assertEquals(files_.size(), 4);
  }

  @Test
  public void testGetGroupDocumentsCount() throws Exception { // NOSONAR

    String username = "testuser";
    long currentOwnerId = 2;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    Profile currentProfile = new Profile();
    currentProfile.setProperty(Profile.FULL_NAME, username);
    currentIdentity.setProfile(currentProfile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);
    DocumentTimelineFilter filter = new DocumentTimelineFilter(Long.valueOf(currentIdentity.getId()), null);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getOrCreateIdentity(eq(OrganizationIdentityProvider.NAME), eq(username))).thenReturn(currentIdentity);

    DocumentTimelineFilter filter_ = new DocumentTimelineFilter(0L, null);
    DocumentTimelineFilter finalFilter1 = filter_;
    Exception exception = assertThrows(ObjectNotFoundException.class, () -> {
      documentFileService.getFilesTimeline(finalFilter1, 0, 0, Long.valueOf(currentIdentity.getId()));
    });
    assertEquals(exception.getMessage(), "Owner Identity with id : " + finalFilter1.getOwnerId() + " isn't found");

    String spacePrettyName = "spacetest";
    currentIdentity.setRemoteId(spacePrettyName);
    Space space = new Space();
    org.exoplatform.services.security.Identity spaceID = new org.exoplatform.services.security.Identity(spacePrettyName);
    when(identityRegistry.getIdentity(spacePrettyName)).thenReturn(spaceID);
    when(spaceService.getSpaceByPrettyName(eq(spacePrettyName))).thenReturn(space);
    when(spaceService.hasAccessPermission(space, username)).thenReturn(true);

    DocumentGroupsSize documentGroupsSize = new DocumentGroupsSize();
    documentGroupsSize.setThisDay(4);

    when(documentFileStorage.getGroupDocumentsCount(filter, spaceID)).thenReturn(documentGroupsSize);
    DocumentGroupsSize documentGroupsSize_ = new DocumentGroupsSize();
    documentGroupsSize_ = documentFileService.getGroupDocumentsCount(filter, Long.valueOf(currentIdentity.getId()));

    currentIdentity.setProviderId("space");
    when(spaceService.getSpaceByPrettyName(spacePrettyName)).thenReturn(space);
    when(spaceService.hasAccessPermission(space, spacePrettyName)).thenReturn(true);
    DocumentGroupsSize documentGroupsSize_2 = documentFileService.getGroupDocumentsCount(filter,
                                                                                         Long.valueOf(currentIdentity.getId()));

    assertEquals(4, documentGroupsSize_.getThisDay());
    assertEquals(4, documentGroupsSize_2.getThisDay());

  }

  @Test
  public void testGetFolderChildNodes() throws Exception { // NOSONAR
    String username = "testuser";
    long currentOwnerId = 2;
    long spaceIdentityId = 4;
    Identity currentIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    currentIdentity.setId(String.valueOf(currentOwnerId));
    String user2name = "testuser2";
    long user2Id = 3;
    Identity user2Identity = new Identity(OrganizationIdentityProvider.NAME, user2name);
    user2Identity.setId(String.valueOf(user2Id));
    Profile user2Profile = new Profile();
    user2Profile.setProperty(Profile.FULL_NAME, user2name);
    user2Identity.setProfile(user2Profile);

    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity(username);
    org.exoplatform.services.security.Identity user2ID = new org.exoplatform.services.security.Identity(user2name);

    when(identityRegistry.getIdentity(username)).thenReturn(userID);
    when(identityManager.getIdentity(currentOwnerId)).thenReturn(currentIdentity);
    when(identityManager.getOrCreateIdentity(eq(OrganizationIdentityProvider.NAME), eq(username))).thenReturn(currentIdentity);

    when(identityRegistry.getIdentity(user2name)).thenReturn(user2ID);
    when(identityManager.getIdentity(user2Id)).thenReturn(user2Identity);
    when(identityManager.getOrCreateIdentity(eq(OrganizationIdentityProvider.NAME), eq(user2name))).thenReturn(user2Identity);

    DocumentFolderFilter filter_ = new DocumentFolderFilter(null, null, 0L, "");
    DocumentFolderFilter finalFilter1 = filter_;
    Exception exception = assertThrows(ObjectNotFoundException.class, () -> {
      documentFileService.getFolderChildNodes(finalFilter1, 0, 0, Long.valueOf(currentIdentity.getId()));
    });
    assertEquals(exception.getMessage(), "Owner Identity with id : " + finalFilter1.getOwnerId() + " isn't found");

    String spacePrettyName = "spacetest";

    Space space = new Space();
    org.exoplatform.services.security.Identity spaceID = new org.exoplatform.services.security.Identity(spacePrettyName);

    Identity spaceIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    spaceIdentity.setId(String.valueOf(spaceIdentityId));
    spaceIdentity.setRemoteId(spacePrettyName);
    spaceIdentity.setProviderId(SpaceIdentityProvider.NAME);

    when(identityRegistry.getIdentity(spacePrettyName)).thenReturn(spaceID);
    when(identityManager.getIdentity(spaceIdentityId)).thenReturn(spaceIdentity);
    when(spaceService.getSpaceByPrettyName(eq(spacePrettyName))).thenReturn(space);
    when(spaceService.hasAccessPermission(space, username)).thenReturn(true);
    when(spaceService.hasAccessPermission(space, user2name)).thenReturn(false);

    filter_ = new DocumentFolderFilter(null, null, Long.valueOf(spaceIdentity.getId()), "");
    DocumentFolderFilter finalFilter2 = filter_;
    List<AbstractNode> files = new ArrayList<>();

    AbstractNode file1 = new FileNode();
    AbstractNode file2 = new FileNode();
    AbstractNode file3 = new FileNode();
    AbstractNode file4 = new FileNode();

    files.add(file1);
    files.add(file2);
    files.add(file3);
    files.add(file4);

    exception = assertThrows(IllegalAccessException.class, () -> {
      documentFileService.getFolderChildNodes(finalFilter2, 0, 0, Long.valueOf(user2Identity.getId()));
    });
    assertEquals(exception.getMessage(),
                 "User " + user2name + " attempts to access documents of space " + space.getDisplayName()
                     + "while it's not a member");

    when(documentFileStorage.getFolderChildNodes(finalFilter2, userID, 0, 0)).thenReturn(files);
    List<AbstractNode> files_ = new ArrayList<>();
    files_ = documentFileService.getFolderChildNodes(finalFilter2, 0, 0, Long.valueOf(currentIdentity.getId()));
    assertEquals(files_.size(), 4);
  }

  @Test
  public void testGetBreadCrumbs() throws Exception { // NOSONAR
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

    List<BreadCrumbItem> breadCrumbItems_ = new ArrayList<>();

    when(documentFileStorage.getBreadcrumb(2, "Folder1", "", userID)).thenReturn(breadCrumbItems);

    Exception exception = assertThrows(IllegalAccessException.class, () -> {
      documentFileService.getBreadcrumb(0, "", "", 0);
    });
    assertEquals(exception.getMessage(), "Can't find user identity with id 0");

    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(currentIdentity);
    breadCrumbItems_ = documentFileService.getBreadcrumb(Long.valueOf(2), "Folder1", "", 2);
    assertEquals(breadCrumbItems_.size(), 4);
    assertEquals(breadCrumbItems_.get(0).getId(), "1");
    assertEquals(breadCrumbItems_.get(0).getName(), "Folder1");
  }

  @Test
  public void testUpdatePermissionsRefusedWhenTheSpaceLimitsAccessManagement() throws Exception {
    NodePermission nodePermission = new NodePermission();
    nodePermission.setToShare(Map.of(1L, "read"));
    SpaceSecurityService spaceSecurityService = limitAccessManagement("username", false);

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> documentFileService.updatePermissions("123",
                                                                                                       nodePermission,
                                                                                                       1L));

    assertEquals(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED, refusal.getMessageCode());
    assertEquals(7L, refusal.getSpaceId());
    assertEquals("123", refusal.getDocumentId());
    assertEquals(DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION, refusal.getAction());
    verify(spaceSecurityService).getSettings(7L);
    verify(documentFileStorage, never()).updatePermissions(anyString(), any(), any(), any());
    verify(documentFileStorage, never()).shareDocument(anyString(), anyLong(), any(), anyBoolean());
  }

  /**
   * The save shares the document with each user it posts, but never with the
   * user saving it, whom the access drawer lists when they are one of its
   * collaborators.
   */
  @Test
  public void testUpdatePermissionsAllowedWhenTheSpaceLetsTheUserManageAccess() throws Exception {
    NodePermission nodePermission = new NodePermission();
    nodePermission.setToShare(Map.of(1L, "edit", 5L, "read"));
    limitAccessManagement("username", true);
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("username");
    when(identityRegistry.getIdentity("username")).thenReturn(aclIdentity);

    documentFileService.updatePermissions("123", nodePermission, 1L);

    verify(documentFileStorage).updatePermissions("123", nodePermission, aclIdentity, Map.of());
    verify(documentFileStorage).shareDocument("123", 5L, aclIdentity, false);
    verify(documentFileStorage, never()).shareDocument(eq("123"), eq(1L), any(), anyBoolean());
  }

  @Test
  public void testShareDocumentRefusedWhenTheSpaceLimitsAccessManagement() throws Exception {
    limitAccessManagement("username", false);

    assertThrows(DocumentSharingRefusedException.class, () -> documentFileService.shareDocument("123", 5L, 1L, false));

    verify(documentFileStorage, never()).shareDocument(anyString(), anyLong(), any(), anyBoolean());
  }

  @Test
  public void testShareDocumentAllowedWhenTheSpaceLetsTheUserManageAccess() throws Exception {
    limitAccessManagement("username", true);
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("username");
    when(identityRegistry.getIdentity("username")).thenReturn(aclIdentity);

    documentFileService.shareDocument("123", 5L, 1L, true);

    verify(documentFileStorage).shareDocument("123", 5L, aclIdentity, true);
  }

  @Test
  public void testCheckCanManageAccess() throws Exception {
    SpaceSecurityService spaceSecurityService = limitAccessManagement("username", false);
    assertThrows(DocumentSharingRefusedException.class,
                 () -> documentFileService.checkCanManageAccess("123", 1L, DocumentSharingRefusedException.REVOKE_PUBLIC_LINK_ACTION));

    when(spaceSecurityService.canManageDocumentsAccess(any(), any(), eq("username"))).thenReturn(true);
    documentFileService.checkCanManageAccess("123", 1L, DocumentSharingRefusedException.REVOKE_PUBLIC_LINK_ACTION);
  }

  @Test
  public void testCheckCanManageAccessOfADocumentOutsideEverySpace() throws Exception {
    SpaceSecurityService spaceSecurityService = limitAccessManagement("username", false);
    when(documentFileStorage.getDocumentSpace("123")).thenReturn(null);

    documentFileService.checkCanManageAccess("123", 1L, DocumentSharingRefusedException.REVOKE_PUBLIC_LINK_ACTION);
    verify(spaceSecurityService, never()).getSettings(anyLong());
  }

  @Test
  public void testCheckCanManageAccessRefusedWhenTheSpaceIsGone() throws Exception {
    SpaceSecurityService spaceSecurityService = limitAccessManagement("username", true);
    when(spaceSecurityService.getSettings(7L)).thenThrow(new ObjectNotFoundException("gone"));

    DocumentSharingRefusedException refusal =
                                            assertThrows(DocumentSharingRefusedException.class,
                                                         () -> documentFileService.checkCanManageAccess("123",
                                                                                                        1L,
                                                                                                        DocumentSharingRefusedException.REVOKE_PUBLIC_LINK_ACTION));
    assertEquals(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED, refusal.getMessageCode());
  }

  /**
   * Document 123 lies in space 7, whose settings limit access management;
   * the space lets the user manage access or not.
   */
  private SpaceSecurityService limitAccessManagement(String username, boolean allowed) throws Exception {
    Identity socialIdentity = new Identity(OrganizationIdentityProvider.NAME, username);
    socialIdentity.setId("1");
    when(identityManager.getIdentity(1L)).thenReturn(socialIdentity);
    Space space = new Space();
    space.setId(7L);
    when(documentFileStorage.getDocumentSpace("123")).thenReturn(space);
    SpaceSecuritySettings settings = new SpaceSecuritySettings();
    settings.setLimitAccessManagement(true);
    SpaceSecurityService spaceSecurityService = mock(SpaceSecurityService.class);
    when(spaceSecurityService.getSettings(7L)).thenReturn(settings);
    when(spaceSecurityService.canManageDocumentsAccess(space, settings, username)).thenReturn(allowed);
    documentFileService = spy(documentFileService);
    doReturn(spaceSecurityService).when(documentFileService).getSpaceSecurityService();
    return spaceSecurityService;
  }

  @Test
  public void testUpdatePermissions() throws IllegalAccessException {
    NodePermission nodePermission = new NodePermission();
    Map<Long, String> toShare = new HashMap<>();
    toShare.put(2L, "read");
    nodePermission.setToShare(toShare);
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Identity socialIdentity = mock(Identity.class);
    when(identityRegistry.getIdentity("username")).thenReturn(identity);
    when(socialIdentity.getRemoteId()).thenReturn("username");
    when(identityManager.getIdentity(1)).thenReturn(socialIdentity);
    documentFileService.updatePermissions("123", nodePermission, 1L);
    verify(documentFileStorage, times(1)).updatePermissions("123", nodePermission, identity, Map.of());
    verify(documentFileStorage, times(1)).shareDocument("123", 2L, identity, false);
    //
    Map<Long, String> toNotify = new HashMap<>();
    toNotify.put(2L, "read");
    nodePermission.setToNotify(toNotify);
    documentFileService.updatePermissions("123", nodePermission, 1L);
    verify(documentFileStorage, atLeast(1)).updatePermissions("123", nodePermission, identity, Map.of());
    verify(documentFileStorage, atLeast(1)).shareDocument("123", 2L, identity, true);

  }

  /**
   * The shares a permission update stops are stopped on behalf of the user who
   * updates it, never through the call that carries no user.
   */
  @Test
  public void updatePermissionsStopsTheSharesOnBehalfOfTheAuthenticatedUser() throws Exception {
    NodePermission nodePermission = new NodePermission();
    nodePermission.setToShare(new HashMap<>());
    Map<Long, String> toUnShare = new HashMap<>();
    toUnShare.put(2L, "read");
    nodePermission.setToUnShare(toUnShare);
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Identity socialIdentity = mock(Identity.class);
    when(identityRegistry.getIdentity("username")).thenReturn(identity);
    when(socialIdentity.getRemoteId()).thenReturn("username");
    when(identityManager.getIdentity(1)).thenReturn(socialIdentity);

    documentFileService.updatePermissions("123", nodePermission, 1L);

    verify(documentFileStorage, times(1)).unShareDocument("123", 2L, identity);
    verify(documentFileStorage, never()).unShareDocument(anyString(), anyLong());
  }

  /** The folder is resolved for the user who asks, never through the call that carries no user. */
  @Test
  @SuppressWarnings("deprecation")
  public void getNewNameResolvesTheFolderForTheAuthenticatedUser() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Identity socialIdentity = mock(Identity.class);
    when(identityRegistry.getIdentity("username")).thenReturn(identity);
    when(socialIdentity.getRemoteId()).thenReturn("username");
    when(identityManager.getIdentity(1)).thenReturn(socialIdentity);
    when(documentFileStorage.getNewName(1L, "folder", "path", "title", identity)).thenReturn("title (1)");

    assertEquals("title (1)", documentFileService.getNewName(1L, "folder", "path", "title", 1L));
    verify(documentFileStorage, never()).getNewName(anyLong(), anyString(), anyString(), anyString());
  }

  @Test
  public void testDeleteDocuments() throws IllegalAccessException {

    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Identity socialIdentity = mock(Identity.class);
    when(identityRegistry.getIdentity("username")).thenReturn(identity);
    when(socialIdentity.getRemoteId()).thenReturn("username");
    when(identityManager.getIdentity(1)).thenReturn(socialIdentity);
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

    nodeEntities.add(file1);
    nodeEntities.add(file2);
    nodeEntities.add(file3);
    List<AbstractNode> nodes = EntityBuilder.toAbstractNodes(nodeEntities);

    documentFileService.deleteDocuments(123456, nodes, 1L);
    verify(jcrDeleteFileStorage, times(1)).deleteDocuments(123456, nodes, identity, 1L);
  }

  @Test
  public void testDownloadDocuments() throws IllegalAccessException, ObjectNotFoundException {

    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Identity socialIdentity = mock(Identity.class);
    when(identityRegistry.getIdentity("username")).thenReturn(identity);
    when(socialIdentity.getRemoteId()).thenReturn("username");
    when(identityManager.getIdentity(1)).thenReturn(socialIdentity);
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

    nodeEntities.add(file1);
    nodeEntities.add(file2);
    nodeEntities.add(file3);
    List<AbstractNode> nodes = EntityBuilder.toAbstractNodes(nodeEntities);
    doNothing().when(documentFileStorage).downloadDocuments(123456, nodes, identity, 1L);
    documentFileService.downloadDocuments(123456, nodes, 1L);
    verify(documentFileStorage, times(1)).downloadDocuments(123456, nodes, identity, 1L);
  }

  @Test
  public void testGetDownloadZipBytes() throws IOException {

    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Identity socialIdentity = mock(Identity.class);
    when(identityRegistry.getIdentity("username")).thenReturn(identity);
    when(socialIdentity.getRemoteId()).thenReturn("username");
    when(identityManager.getIdentity(1)).thenReturn(socialIdentity);

    when(documentFileStorage.getDownloadZipBytes(123456, "userName")).thenReturn(null);
    documentFileService.getDownloadZipBytes(123456, "userName");
    verify(documentFileStorage, times(1)).getDownloadZipBytes(123456, "userName");
  }

  @Test
  public void getAclUserIdentity() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(null);
    when(authenticator.createIdentity("user")).thenReturn(identity);
    org.exoplatform.services.security.Identity aclIdentity = documentFileService.getAclUserIdentity("user");
    assertNotNull(aclIdentity);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    org.exoplatform.services.security.Identity aclIdentity1 = documentFileService.getAclUserIdentity("user");
    assertNotNull(aclIdentity1);
  }

  @Test
  public void testCreateShortcut() throws Exception {
    String docId = "11111111";
    String docPath = "/Groups/spaces/test/Documents/test";
    documentFileService.createShortcut(docId, "/Groups/spaces/test/Documents/test", "user", "keepBoth");
    verify(documentFileStorage, times(1)).createShortcut(docId, docPath, "user", "keepBoth");
  }

  @Test
  public void getFileVersions() {
    Throwable exception =
                        assertThrows(IllegalArgumentException.class, () -> this.documentFileService.getFileVersions(null, null));
    assertEquals("file node id is mandatory", exception.getMessage());
    verify(documentFileStorage, times(0)).getFileVersions(anyString(), anyString());
    this.documentFileService.getFileVersions("5456456456", "user");
    verify(documentFileStorage, times(1)).getFileVersions("5456456456", "user");
  }

  @Test
  public void updateVersionSummary() {
    Throwable exception = assertThrows(IllegalArgumentException.class,
                                       () -> this.documentFileService.updateVersionSummary("123", null, "test", "user"));
    assertEquals("version id is mandatory", exception.getMessage());
    verify(documentFileStorage, times(0)).updateVersionSummary(anyString(), anyString(), anyString(), anyString());
    Throwable exception1 = assertThrows(IllegalArgumentException.class,
                                        () -> this.documentFileService.updateVersionSummary(null, "333", "test", "user"));
    assertEquals("original file id is mandatory", exception1.getMessage());
    verify(documentFileStorage, times(0)).updateVersionSummary(anyString(), anyString(), anyString(), anyString());
    this.documentFileService.updateVersionSummary("5456456456", "333erf", "new summary", "user");
    verify(documentFileStorage, times(1)).updateVersionSummary(anyString(), anyString(), anyString(), anyString());
  }

  @Test
  public void restoreVersion() {
    Throwable exception =
                        assertThrows(IllegalArgumentException.class, () -> this.documentFileService.restoreVersion(null, "user"));
    assertEquals("version id is mandatory", exception.getMessage());
    verify(documentFileStorage, times(0)).restoreVersion(anyString(), anyString(), anyBoolean());
    documentFileService.restoreVersion("123", "user");
    verify(documentFileStorage, times(1)).restoreVersion("123", "user", false);
  }

  /**
   * A version restore of every document of a space records a put-back that
   * fails for the retry, whatever the space's settings and whoever restores
   * (US14); a document outside every space records none, and one whose space
   * cannot be read records it. Mutants: recorded only while the space keeps its
   * documents inside or for a user who may not manage access; the answer when
   * undecidable inverted.
   */
  @Test
  public void restoreVersionRecordsAFailedPutBackForEveryDocumentOfASpace() throws Exception {
    SpaceSecurityService spaceSecurityService = limitAccessManagement("username", true);

    documentFileService.restoreVersion("123", "username");
    verify(documentFileStorage).restoreVersion("123", "username", true);
    verify(spaceSecurityService, never()).getSettings(anyLong());

    when(documentFileStorage.getDocumentSpace("123")).thenReturn(null);
    documentFileService.restoreVersion("123", "username");
    verify(documentFileStorage).restoreVersion("123", "username", false);

    when(documentFileStorage.getDocumentSpace("123")).thenThrow(new IllegalStateException("unreadable"));
    documentFileService.restoreVersion("123", "username");
    verify(documentFileStorage, times(2)).restoreVersion("123", "username", true);
  }

  @Test
  public void createNewVersion() {
    Throwable exception = assertThrows(IllegalArgumentException.class,
                                       () -> this.documentFileService.createNewVersion(null, null, null));
    assertEquals("node id is mandatory", exception.getMessage());
    exception = assertThrows(IllegalArgumentException.class, () -> this.documentFileService.createNewVersion("123", null, null));
    assertEquals("User identity id is mandatory", exception.getMessage());
    verify(documentFileStorage, times(0)).createNewVersion(anyString(), anyString(), any());
    InputStream newContent = new ByteArrayInputStream("test".getBytes());
    documentFileService.createNewVersion("123", "user", newContent);
    verify(documentFileStorage, times(1)).createNewVersion("123", "user", newContent);
  }

  @Test
  public void moveDocument() throws IllegalAccessException {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Identity userIdentity = mock(Identity.class);
    AbstractNode abstractNode = mock(AbstractNode.class);
    List<AbstractNode> documents = List.of(abstractNode);
    when(identityManager.getIdentity(anyLong())).thenReturn(userIdentity);
    when(userIdentity.getRemoteId()).thenReturn("user");
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    documentFileService.moveDocuments(1, 1L, documents, "destPath", 1L);
    verify(documentFileStorage, times(1)).moveDocuments(1, 1L, documents, "destPath", identity, 1L);
  }

  @Test
  public void getDocumentsSizeStats() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Exception exception = assertThrows(ObjectNotFoundException.class, () -> {
      documentFileService.getDocumentsSizeStat(1, 1);
    });
    assertEquals("Owner Identity with id : 1 isn't found", exception.getMessage());
    Identity ownerIdentity = mock(Identity.class);
    Identity currentUserIdentity = mock(Identity.class);
    when(identityManager.getIdentity(1)).thenReturn(ownerIdentity);
    when(identityManager.getIdentity(2)).thenReturn(currentUserIdentity);
    when(ownerIdentity.getRemoteId()).thenReturn("user");
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    when(ownerIdentity.isUser()).thenReturn(true);
    when(ownerIdentity.isSpace()).thenReturn(false);
    exception = assertThrows(IllegalAccessException.class, () -> {
      documentFileService.getDocumentsSizeStat(1, 2);
    });
    assertEquals("Current user with identity id : 2 attempts to get the size of private documents of user  with identity id  1",
                 exception.getMessage());
    when(ownerIdentity.isUser()).thenReturn(false);
    when(ownerIdentity.isSpace()).thenReturn(true);
    when(identity.getUserId()).thenReturn("user");
    when(currentUserIdentity.getRemoteId()).thenReturn("user");
    when(ownerIdentity.getRemoteId()).thenReturn("test1");
    Space space = new Space();
    space.setPrettyName("test1");
    space.setDisplayName("test1");
    when(spaceService.getSpaceByPrettyName("test1")).thenReturn(space);
    when(spaceService.hasAccessPermission(space, currentUserIdentity.getRemoteId())).thenReturn(false);
    exception = assertThrows(IllegalAccessException.class, () -> {
      documentFileService.getDocumentsSizeStat(1, 2);
    });
    assertEquals("Current user with identity id : 2 attempts to get size of documents of space with identity id 1 while it's not a member",
                 exception.getMessage());
    when(spaceService.hasAccessPermission(space, currentUserIdentity.getRemoteId())).thenReturn(true);
    documentFileService.getDocumentsSizeStat(1, 2);
    verify(analyticsService, times(1)).retrieveData(any());
  }

  @Test
  public void addDocumentsSizeStat() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Exception exception = assertThrows(ObjectNotFoundException.class, () -> {
      documentFileService.addDocumentsSizeStat(1, 1);
    });
    assertEquals("Owner Identity with id : 1 isn't found", exception.getMessage());
    Identity ownerIdentity = mock(Identity.class);
    Identity currentUserIdentity = mock(Identity.class);
    when(identityManager.getIdentity(1)).thenReturn(ownerIdentity);
    when(identityManager.getIdentity(2)).thenReturn(currentUserIdentity);
    when(ownerIdentity.getRemoteId()).thenReturn("user");
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    when(ownerIdentity.isUser()).thenReturn(true);
    when(ownerIdentity.isSpace()).thenReturn(false);
    exception = assertThrows(IllegalAccessException.class, () -> {
      documentFileService.addDocumentsSizeStat(1, 2);
    });
    assertEquals("Current user with identity id : 2 attempts to calculate the size of private documents of user  with identity id  1",
                 exception.getMessage());
    when(ownerIdentity.isUser()).thenReturn(false);
    when(ownerIdentity.isSpace()).thenReturn(true);
    when(identity.getUserId()).thenReturn("user");
    when(currentUserIdentity.getRemoteId()).thenReturn("user");
    when(ownerIdentity.getRemoteId()).thenReturn("test1");
    Space space = new Space();
    space.setPrettyName("test1");
    space.setDisplayName("test1");
    when(spaceService.getSpaceByPrettyName("test1")).thenReturn(space);
    when(spaceService.hasAccessPermission(space, currentUserIdentity.getRemoteId())).thenReturn(false);
    exception = assertThrows(IllegalAccessException.class, () -> {
      documentFileService.addDocumentsSizeStat(1, 2);
    });
    assertEquals("Current user with identity id : 2 attempts to calculate size of documents of space with identity id 1 while it's not a member",
                 exception.getMessage());
    when(spaceService.hasAccessPermission(space, currentUserIdentity.getRemoteId())).thenReturn(true);
    documentFileService.addDocumentsSizeStat(1, 2);
    verify(documentFileStorage, times(1)).calculateFilesSize(1L, identity);
  }

  @Test
  public void hasEditPermissionOnDocument() throws IllegalAccessException {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Identity userIdentity = mock(Identity.class);
    when(identityManager.getIdentity(anyLong())).thenReturn(userIdentity);
    when(userIdentity.getRemoteId()).thenReturn("user");
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    when(documentFileStorage.hasEditPermissions("123", identity)).thenReturn(true, false);
    assertTrue(documentFileService.hasEditPermissionOnDocument("123", 1L));
    assertFalse(documentFileService.hasEditPermissionOnDocument("123", 1L));
  }

  @Test
  public void importDocuments() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Exception exception = assertThrows(ObjectNotFoundException.class, () -> {
      documentFileService.importFiles("1", null, null, "1", "ignore", identity, 1L);
    });
    assertEquals("Owner Identity with id : 1 isn't found", exception.getMessage());
    Identity ownerIdentity = mock(Identity.class);
    when(identityManager.getIdentity(anyLong())).thenReturn(ownerIdentity);
    when(ownerIdentity.getRemoteId()).thenReturn("user");
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    documentFileService.importFiles("1", null, null, "1", "ignore", identity, 1L);
    verify(documentFileStorage, times(1)).importFiles("1", null, "", null, null, "ignore", identity, "1", 1L);
    when(ownerIdentity.isUser()).thenReturn(true);
    when(ownerIdentity.getRemoteId()).thenReturn("test");
    when(identity.getUserId()).thenReturn("test1");
    exception = assertThrows(IllegalAccessException.class, () -> {
      documentFileService.importFiles("1", null, null, "1", "ignore", identity, 1L);
    });
    assertEquals("User test1 attempts to access private documents of user test", exception.getMessage());
    when(ownerIdentity.isSpace()).thenReturn(true);
    when(identity.getUserId()).thenReturn("user");
    when(ownerIdentity.getRemoteId()).thenReturn("test1");
    Space space = new Space();
    space.setPrettyName("test1");
    space.setDisplayName("test1");
    when(spaceService.getSpaceByPrettyName("test1")).thenReturn(space);
    when(spaceService.hasAccessPermission(space, identity.getUserId())).thenReturn(false);
    exception = assertThrows(IllegalAccessException.class, () -> {
      documentFileService.importFiles("1", null, null, "1", "ignore", identity, 1L);
    });
    assertEquals("User user attempts to access documents of space test1 while it's not a member", exception.getMessage());
  }

  @Test
  public void testGetImageThumbnailContentChecksDocumentAccess() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(aclIdentity);

    assertThrows(IllegalAccessException.class,
                 () -> documentFileService.getImageThumbnailContent("file", "12", "user", 0, 0));
    verify(imageThumbnailService, never()).getOrCreateThumbnail(anyString(), anyString(), anyString(), anyInt(), anyInt());

    when(documentFileStorage.canAccess("docId", aclIdentity)).thenReturn(true);
    FileItem fileItem = mock(FileItem.class);
    FileInfo fileInfo = new FileInfo(3L, "image.png", "image/png", "documents", 10, new Date(), "user", null, false);
    when(fileItem.getFileInfo()).thenReturn(fileInfo);
    when(imageThumbnailService.getOrCreateThumbnail("imageThumbnail", "docId", "user", 250, 250)).thenReturn(fileItem);
    FileContent thumbnail = documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 250, 250);
    assertEquals("image.png", thumbnail.getName());
  }

  /**
   * Under "Keep documents inside the space" an image thumbnail serves an image
   * only: the space's decision on the document (ContentReadKind.IMAGE) runs
   * after the access check and before any thumbnail is read, stored or not,
   * and only for the imageThumbnail type. Mutants: the check removed; run
   * after the thumbnail read; run for every type.
   */
  @Test
  public void testGetImageThumbnailContentIsDecidedByItsSpaceBeforeAnyThumbnailIsRead() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(aclIdentity);
    when(documentFileStorage.canAccess("docx", aclIdentity)).thenReturn(true);
    DocumentSharingRefusedException refusal = new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                                                  7L,
                                                                                  "docx",
                                                                                  DocumentSharingRefusedException.DOWNLOAD_ACTION);
    when(documentFileStorage.checkContentRead("docx", "user", ContentReadKind.IMAGE)).thenThrow(refusal);

    assertSame(refusal,
               assertThrows(DocumentSharingRefusedException.class,
                            () -> documentFileService.getImageThumbnailContent("imageThumbnail", "docx", "user", 0, 0)));
    verify(imageThumbnailService, never()).getOrCreateThumbnail(anyString(), anyString(), anyString(), anyInt(), anyInt());
    verify(imageThumbnailService, never()).getThumbnail(anyString(), anyInt(), anyInt());

    when(documentFileStorage.canAccess("docId", aclIdentity)).thenReturn(true);
    FileItem fileItem = mock(FileItem.class);
    FileInfo fileInfo = new FileInfo(3L, "image.png", "image/png", "documents", 10, new Date(), "user", null, false);
    when(fileItem.getFileInfo()).thenReturn(fileInfo);
    when(imageThumbnailService.getOrCreateThumbnail(anyString(), eq("docId"), eq("user"), eq(250), eq(250))).thenReturn(fileItem);
    assertNotNull(documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 0, 0));
    InOrder inOrder = inOrder(documentFileStorage, imageThumbnailService);
    inOrder.verify(documentFileStorage).canAccess("docId", aclIdentity);
    inOrder.verify(documentFileStorage).checkContentRead("docId", "user", ContentReadKind.IMAGE);
    inOrder.verify(imageThumbnailService).getOrCreateThumbnail("imageThumbnail", "docId", "user", 250, 250);

    // an office or a video thumbnail is a derived image, read under the setting
    assertNotNull(documentFileService.getImageThumbnailContent("officeThumbnail", "docId", "user", 0, 0));
    assertNotNull(documentFileService.getImageThumbnailContent("videoThumbnail", "docId", "user", 0, 0));
    verify(documentFileStorage, times(1)).checkContentRead(eq("docId"), anyString(), any());
  }

  /**
   * An image thumbnail's read carries its space's decision, the one taken
   * before the thumbnail is read: whether the document's space keeps its
   * documents inside, so that its answer is never stored; another thumbnail
   * type, not decided on the space, carries false. Mutants: the decision's
   * answer dropped (always false); true for every type.
   */
  @Test
  public void testGetImageThumbnailReadCarriesItsSpaceDecision() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(aclIdentity);
    when(documentFileStorage.canAccess(anyString(), eq(aclIdentity))).thenReturn(true);
    when(documentFileStorage.checkContentRead("image", "user", ContentReadKind.IMAGE)).thenReturn(true);
    when(documentFileStorage.checkContentRead("free", "user", ContentReadKind.IMAGE)).thenReturn(false);
    FileItem fileItem = mock(FileItem.class);
    FileInfo fileInfo = new FileInfo(3L, "image.png", "image/png", "documents", 10, new Date(), "user", null, false);
    when(fileItem.getFileInfo()).thenReturn(fileInfo);
    when(imageThumbnailService.getOrCreateThumbnail(anyString(), anyString(), eq("user"), eq(250), eq(250))).thenReturn(fileItem);

    DocumentContentRead protectedRead = documentFileService.getImageThumbnailRead("imageThumbnail", "image", "user", 0, 0);
    assertTrue(protectedRead.keptInsideSpace());
    assertEquals("image.png", protectedRead.content().getName());
    assertFalse(documentFileService.getImageThumbnailRead("imageThumbnail", "free", "user", 0, 0).keptInsideSpace());
    assertFalse(documentFileService.getImageThumbnailRead("videoThumbnail", "image", "user", 0, 0).keptInsideSpace());
  }

  /**
   * The documents REST's read of a content is decided by its space before the
   * content is opened: a refused read opens nothing; a read it lets through is
   * answered with whether the space keeps its documents inside; download=true
   * is decided as a download, the plain form as a display. Mutants: the kind
   * swapped; the content opened before the decision; the flag dropped.
   */
  @Test
  public void testGetDocumentContentIsDecidedByItsSpaceBeforeItIsOpened() throws Exception {
    DocumentSharingRefusedException refusal = new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                                                  7L,
                                                                                  "docx",
                                                                                  DocumentSharingRefusedException.DOWNLOAD_ACTION);
    when(documentFileStorage.checkContentRead("docx", "user", ContentReadKind.DISPLAY)).thenThrow(refusal);
    assertSame(refusal,
               assertThrows(DocumentSharingRefusedException.class,
                            () -> documentFileService.getDocumentContent("docx", "user", false)));
    verify(documentFileStorage, never()).getDocumentContent(anyString(), anyString());

    FileContent image = new FileContent("image", "photo.png", "image/png", null, new Date());
    when(documentFileStorage.checkContentRead("image", "user", ContentReadKind.DISPLAY)).thenReturn(true);
    when(documentFileStorage.getDocumentContent("image", "user")).thenReturn(image);
    DocumentContentRead read = documentFileService.getDocumentContent("image", "user", false);
    assertSame(image, read.content());
    assertTrue(read.keptInsideSpace());

    when(documentFileStorage.checkContentRead("image", "user", ContentReadKind.DOWNLOAD)).thenThrow(refusal);
    assertThrows(DocumentSharingRefusedException.class, () -> documentFileService.getDocumentContent("image", "user", true));
    verify(documentFileStorage, times(1)).getDocumentContent("image", "user");

    FileContent free = new FileContent("free", "plan.docx", "application/msword", null, new Date());
    when(documentFileStorage.getDocumentContent("free", "user")).thenReturn(free);
    read = documentFileService.getDocumentContent("free", "user", true);
    assertSame(free, read.content());
    assertFalse(read.keptInsideSpace());
    verify(documentFileStorage).checkContentRead("free", "user", ContentReadKind.DOWNLOAD);

    assertNull(documentFileService.getDocumentContent("missing", "user", false));
  }

  /**
   * A content the two-argument read hands to a caller is a download: refused
   * for a document of a space keeping its documents inside whatever its type,
   * before the content is opened, the refusal logged on the MCP channel and
   * carried unchecked; a document its space lets go is read. Mutants: the
   * decision removed; decided as a display; the refusal not logged.
   */
  @Test
  public void testGetDocumentContentHandedToACallerIsDecidedAsADownload() throws Exception {
    DocumentSharingRefusedException refusal = new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                                                  7L,
                                                                                  "image",
                                                                                  DocumentSharingRefusedException.DOWNLOAD_ACTION);
    when(documentFileStorage.checkContentRead("image", "user", ContentReadKind.DOWNLOAD)).thenThrow(refusal);
    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      DocumentContentRefusedException refused = assertThrows(DocumentContentRefusedException.class,
                                                             () -> documentFileService.getDocumentContent("image", "user"));
      assertSame(refusal, refused.getRefusal());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "image",
                                                          DocumentSharingRefusedException.DOWNLOAD_ACTION,
                                                          "user",
                                                          DocumentSharingRefusedException.MCP_CHANNEL));
    }
    verify(documentFileStorage, never()).getDocumentContent(anyString(), anyString());

    FileContent free = new FileContent("free", "plan.docx", "application/msword", null, new Date());
    when(documentFileStorage.getDocumentContent("free", "user")).thenReturn(free);
    assertSame(free, documentFileService.getDocumentContent("free", "user"));
    verify(documentFileStorage).checkContentRead("free", "user", ContentReadKind.DOWNLOAD);
  }

  /**
   * The stream another addon reads a document's bytes through is a download
   * too: refused for a document of a space keeping its documents inside,
   * before the stream is opened, and decided for the very identity the stream
   * is then read with, the one built for a user the registry does not hold
   * included, so that an administrator's reading of the trash is the same in
   * both. Mutants: the stream handed undecided; decided for another identity.
   */
  @Test
  public void testGetFileContentAsStreamIsDecidedAsADownload() throws Exception {
    org.exoplatform.services.security.Identity registered = identityRegistry.getIdentity(userName);
    DocumentSharingRefusedException refusal = new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                                                  7L,
                                                                                  "protected",
                                                                                  DocumentSharingRefusedException.DOWNLOAD_ACTION);
    when(documentFileStorage.checkContentRead("protected", registered, ContentReadKind.DOWNLOAD)).thenThrow(refusal);
    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      assertSame(refusal,
                 assertThrows(DocumentContentRefusedException.class,
                              () -> documentFileService.getFileContentAsStream("protected", currentOwnerId)).getRefusal());
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "protected",
                                                          DocumentSharingRefusedException.DOWNLOAD_ACTION,
                                                          userName,
                                                          DocumentSharingRefusedException.MCP_CHANNEL));
    }
    verify(documentFileStorage, never()).getFileContentAsStream(eq("protected"), any());

    // a user the registry does not hold: the identity built for the read is the one decided
    org.exoplatform.services.security.Identity built = new org.exoplatform.services.security.Identity(userName);
    when(identityRegistry.getIdentity(userName)).thenReturn(null);
    when(authenticator.createIdentity(userName)).thenReturn(built);
    java.io.InputStream stream = new java.io.ByteArrayInputStream(new byte[0]);
    when(documentFileStorage.getFileContentAsStream("free", built)).thenReturn(stream);
    assertSame(stream, documentFileService.getFileContentAsStream("free", currentOwnerId));
    verify(documentFileStorage).checkContentRead("free", built, ContentReadKind.DOWNLOAD);
  }

  /** The archive of a download is handed by the storage, whose refusals reach the caller. */
  @Test
  public void testTakeDownloadArchiveIsTheStorages() throws Exception {
    java.nio.file.Path archive = java.nio.file.Path.of("downloadzip1.zip");
    when(documentFileStorage.takeDownloadArchive(5, "user")).thenReturn(archive);
    assertSame(archive, documentFileService.takeDownloadArchive(5, "user"));

    when(documentFileStorage.takeDownloadArchive(6, "user")).thenThrow(new DownloadEndedRefusedException());
    assertThrows(DownloadEndedRefusedException.class, () -> documentFileService.takeDownloadArchive(6, "user"));
  }

  @Test
  public void testGetImageThumbnailContentChecksAnonymousAccess() throws Exception {
    assertThrows(IllegalAccessException.class,
                 () -> documentFileService.getImageThumbnailContent("imageThumbnail", "docId", IdentityConstants.ANONIM, 0, 0));
    verify(authenticator, never()).createIdentity(anyString());
    verify(imageThumbnailService, never()).getOrCreateThumbnail(anyString(), anyString(), anyString(), anyInt(), anyInt());

    when(documentFileStorage.canAccess(eq("docId"),
                                       argThat(identity -> IdentityConstants.ANONIM.equals(identity.getUserId())))).thenReturn(true);
    FileItem fileItem = mock(FileItem.class);
    FileInfo fileInfo = new FileInfo(3L, "image.png", "image/png", "documents", 10, new Date(), "user", null, false);
    when(fileItem.getFileInfo()).thenReturn(fileInfo);
    when(imageThumbnailService.getOrCreateThumbnail("imageThumbnail", "docId", IdentityConstants.ANONIM, 250, 250)).thenReturn(fileItem);
    assertNotNull(documentFileService.getImageThumbnailContent("imageThumbnail", "docId", IdentityConstants.ANONIM, 250, 250));
  }

  /**
   * Two first reads of a preview at the same moment create and store it once:
   * the second waits for the first.
   */
  @Test
  public void testGetImageThumbnailContentJoinsReadsRunningAtTheSameMoment() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(aclIdentity);
    when(documentFileStorage.canAccess("docId", aclIdentity)).thenReturn(true);
    FileItem fileItem = mock(FileItem.class);
    when(fileItem.getFileInfo()).thenReturn(new FileInfo(3L, "image.png", "image/png", "documents", 10, new Date(), "user", null, false));
    java.util.concurrent.CountDownLatch firstReadRunning = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
    when(imageThumbnailService.getOrCreateThumbnail(anyString(), anyString(), anyString(), anyInt(), anyInt())).thenAnswer(invocation -> {
      firstReadRunning.countDown();
      release.await(10, java.util.concurrent.TimeUnit.SECONDS);
      return fileItem;
    });

    java.util.concurrent.ExecutorService readers = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      java.util.concurrent.Future<FileContent> first = readers.submit(() -> documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 250, 250));
      assertTrue(firstReadRunning.await(10, java.util.concurrent.TimeUnit.SECONDS));
      Thread[] secondThread = new Thread[1];
      java.util.concurrent.Future<FileContent> second = readers.submit(() -> {
        secondThread[0] = Thread.currentThread();
        return documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 250, 250);
      });
      long deadline = System.currentTimeMillis() + 10_000;
      while ((secondThread[0] == null || secondThread[0].getState() != Thread.State.WAITING) && System.currentTimeMillis() < deadline) {
        Thread.sleep(10); // NOSONAR
      }
      release.countDown();
      assertNotNull(first.get(10, java.util.concurrent.TimeUnit.SECONDS));
      assertNotNull(second.get(10, java.util.concurrent.TimeUnit.SECONDS));
    } finally {
      readers.shutdownNow();
    }
    verify(imageThumbnailService, times(1)).getOrCreateThumbnail("imageThumbnail", "docId", "user", 250, 250);
  }

  /**
   * A read joined to another user's read that fails runs its own read: it gets
   * its own preview, never the other user's failure.
   */
  @Test
  public void testGetImageThumbnailContentJoinedToAFailedReadRunsItsOwnRead() throws Exception {
    for (String user : new String[] { "first", "second" }) {
      org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity(user);
      when(identityRegistry.getIdentity(user)).thenReturn(aclIdentity);
      when(documentFileStorage.canAccess("docId", aclIdentity)).thenReturn(true);
    }
    FileItem fileItem = mock(FileItem.class);
    when(fileItem.getFileInfo()).thenReturn(new FileInfo(3L, "image.png", "image/png", "documents", 10, new Date(), "second", null, false));
    java.util.concurrent.CountDownLatch firstReadRunning = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
    when(imageThumbnailService.getOrCreateThumbnail(eq("imageThumbnail"), eq("docId"), eq("first"), anyInt(), anyInt())).thenAnswer(invocation -> {
      firstReadRunning.countDown();
      release.await(10, java.util.concurrent.TimeUnit.SECONDS);
      throw new IllegalAccessException("first may not read it");
    });
    when(imageThumbnailService.getOrCreateThumbnail(eq("imageThumbnail"), eq("docId"), eq("second"), anyInt(), anyInt())).thenReturn(fileItem);

    java.util.concurrent.ExecutorService readers = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      java.util.concurrent.Future<FileContent> first = readers.submit(() -> documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "first", 250, 250));
      assertTrue(firstReadRunning.await(10, java.util.concurrent.TimeUnit.SECONDS));
      Thread[] secondThread = new Thread[1];
      java.util.concurrent.Future<FileContent> second = readers.submit(() -> {
        secondThread[0] = Thread.currentThread();
        return documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "second", 250, 250);
      });
      awaitWaiting(secondThread);
      release.countDown();
      java.util.concurrent.ExecutionException firstFailure = assertThrows(java.util.concurrent.ExecutionException.class,
                                                                          () -> first.get(10, java.util.concurrent.TimeUnit.SECONDS));
      assertTrue(firstFailure.getCause() instanceof IllegalAccessException);
      assertNotNull(second.get(10, java.util.concurrent.TimeUnit.SECONDS));
    } finally {
      readers.shutdownNow();
    }
    verify(imageThumbnailService, times(1)).getOrCreateThumbnail("imageThumbnail", "docId", "second", 250, 250);
  }

  /**
   * A joined read interrupted while it waits reports the interruption, not a
   * missing preview.
   */
  @Test
  public void testGetImageThumbnailContentInterruptedWhileJoinedReportsTheInterruption() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(aclIdentity);
    when(documentFileStorage.canAccess("docId", aclIdentity)).thenReturn(true);
    FileItem fileItem = mock(FileItem.class);
    when(fileItem.getFileInfo()).thenReturn(new FileInfo(3L, "image.png", "image/png", "documents", 10, new Date(), "user", null, false));
    java.util.concurrent.CountDownLatch firstReadRunning = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
    when(imageThumbnailService.getOrCreateThumbnail(anyString(), anyString(), anyString(), anyInt(), anyInt())).thenAnswer(invocation -> {
      firstReadRunning.countDown();
      release.await(10, java.util.concurrent.TimeUnit.SECONDS);
      return fileItem;
    });

    java.util.concurrent.ExecutorService readers = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      java.util.concurrent.Future<FileContent> first = readers.submit(() -> documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 250, 250));
      assertTrue(firstReadRunning.await(10, java.util.concurrent.TimeUnit.SECONDS));
      Thread[] secondThread = new Thread[1];
      java.util.concurrent.Future<FileContent> second = readers.submit(() -> {
        secondThread[0] = Thread.currentThread();
        return documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 250, 250);
      });
      awaitWaiting(secondThread);
      secondThread[0].interrupt();
      java.util.concurrent.ExecutionException secondFailure = assertThrows(java.util.concurrent.ExecutionException.class,
                                                                           () -> second.get(10, java.util.concurrent.TimeUnit.SECONDS));
      assertTrue(secondFailure.getCause() instanceof InterruptedException);
      release.countDown();
      assertNotNull(first.get(10, java.util.concurrent.TimeUnit.SECONDS));
    } finally {
      readers.shutdownNow();
    }
  }

  private static void awaitWaiting(Thread[] thread) throws InterruptedException {
    long deadline = System.currentTimeMillis() + 10_000;
    while ((thread[0] == null || thread[0].getState() != Thread.State.WAITING) && System.currentTimeMillis() < deadline) {
      Thread.sleep(10); // NOSONAR
    }
  }

  /**
   * A preview read that fails throws its own exception, and is not run twice.
   */
  @Test
  public void testGetImageThumbnailContentThrowsTheReadOwnFailure() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(aclIdentity);
    when(documentFileStorage.canAccess("docId", aclIdentity)).thenReturn(true);
    when(imageThumbnailService.getOrCreateThumbnail(anyString(), anyString(), anyString(), anyInt(), anyInt())).thenThrow(new IllegalArgumentException("no access"));

    assertThrows(IllegalArgumentException.class,
                 () -> documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 250, 250));
    verify(imageThumbnailService, times(1)).getOrCreateThumbnail("imageThumbnail", "docId", "user", 250, 250);
  }

  /**
   * 250x250 is the size every documents client asks for a preview
   * (DocumentsUtils.getThumbnailUrl callers): any other size asked is served
   * and stored at that one size, so a read never stores a preview at a new size.
   */
  @Test
  public void testGetImageThumbnailContentStoresOnlyThePreviewSize() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(aclIdentity);
    when(documentFileStorage.canAccess("docId", aclIdentity)).thenReturn(true);
    FileItem fileItem = mock(FileItem.class);
    FileInfo fileInfo = new FileInfo(3L, "image.png", "image/png", "documents", 10, new Date(), "user", null, false);
    when(fileItem.getFileInfo()).thenReturn(fileInfo);
    when(imageThumbnailService.getOrCreateThumbnail(anyString(), anyString(), anyString(), anyInt(), anyInt())).thenReturn(fileItem);

    assertNotNull(documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 250, 250));
    verify(imageThumbnailService, times(1)).getOrCreateThumbnail("imageThumbnail", "docId", "user", 250, 250);

    assertNotNull(documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 500, 500));
    assertNotNull(documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 0, 0));
    assertNotNull(documentFileService.getImageThumbnailContent("imageThumbnail", "docId", "user", 250, 99999));
    assertNotNull(documentFileService.getImageThumbnailContent("officeThumbnail", "docId", "user", 1, 1));

    verify(imageThumbnailService, times(4)).getOrCreateThumbnail("imageThumbnail", "docId", "user", 250, 250);
    verify(imageThumbnailService, times(1)).getOrCreateThumbnail("officeThumbnail", "docId", "user", 250, 250);
    verify(imageThumbnailService, never()).getOrCreateThumbnail(anyString(),
                                                                anyString(),
                                                                anyString(),
                                                                intThat(width -> width != 250),
                                                                anyInt());
    verify(imageThumbnailService, never()).getOrCreateThumbnail(anyString(),
                                                                anyString(),
                                                                anyString(),
                                                                anyInt(),
                                                                intThat(height -> height != 250));
  }

  @Test
  public void testCreateThumbnailChecksTypeAndEditPermission() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(aclIdentity);
    FileContent content = new FileContent("docId", "docId", "image/jpeg", new ByteArrayInputStream(new byte[] { 1 }));
    when(documentFileStorage.hasEditPermissions("docId", aclIdentity)).thenReturn(true);

    IllegalArgumentException typeException = assertThrows(IllegalArgumentException.class,
                                                           () -> documentFileService.createThumbnail("file", content, "user", 250, 250));
    assertEquals("thumbnail_type_not_supported", typeException.getMessage());
    verify(imageThumbnailService, never()).deleteThumbnails(anyString(), anyString());
    verify(imageThumbnailService, never()).createThumbnail(anyString(), any(), anyString(), anyInt(), anyInt());

    when(documentFileStorage.hasEditPermissions("docId", aclIdentity)).thenReturn(false);
    assertThrows(IllegalAccessException.class,
                 () -> documentFileService.createThumbnail("videoThumbnail", content, "user", 250, 250));
    verify(imageThumbnailService, never()).deleteThumbnails(anyString(), anyString());
    verify(imageThumbnailService, never()).createThumbnail(anyString(), any(), anyString(), anyInt(), anyInt());

    when(documentFileStorage.hasEditPermissions("docId", aclIdentity)).thenReturn(true);
    documentFileService.createThumbnail("videoThumbnail", content, "user", 250, 250);
    verify(imageThumbnailService).createThumbnail("videoThumbnaildocId", content, "user", 250, 250);
  }

  @Test
  public void testCreateDocumentFromTemplateDocumentDelegatesWithTheUserAcl() throws Exception {
    FileNode created = new FileNode();
    created.setId("new-1");
    when(documentFileStorage.createDocumentFromTemplateDocument(eq(1L), eq("tpl"), eq("dest"), eq("Report"), any())).thenReturn(created);

    AbstractNode result = documentFileService.createDocumentFromTemplateDocument(1L, "tpl", "dest", "Report", currentOwnerId);

    assertEquals("new-1", result.getId());
    verify(documentFileStorage).createDocumentFromTemplateDocument(eq(1L),
                                                                   eq("tpl"),
                                                                   eq("dest"),
                                                                   eq("Report"),
                                                                   argThat(acl -> userName.equals(acl.getUserId())));
  }

  /**
   * POST /{fileType}/{documentId} takes its size from the query: whatever is
   * asked, the thumbnail is looked up, replaced and stored at the 250x250
   * preview size the read serves, so a new size never adds a stored copy.
   */
  @Test
  public void testCreateThumbnailStoresOnlyThePreviewSize() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(aclIdentity);
    when(documentFileStorage.hasEditPermissions("docId", aclIdentity)).thenReturn(true);
    FileContent content = new FileContent("docId", "docId", "image/jpeg", new ByteArrayInputStream(new byte[] { 1 }));
    when(imageThumbnailService.getThumbnail("videoThumbnaildocId", 250, 250)).thenReturn(mock(FileItem.class));

    documentFileService.createThumbnail("videoThumbnail", content, "user", 500, 99999);
    documentFileService.createThumbnail("videoThumbnail", content, "user", 0, 0);

    verify(imageThumbnailService, times(2)).getThumbnail("videoThumbnaildocId", 250, 250);
    verify(imageThumbnailService, times(2)).deleteThumbnails("videoThumbnail", "docId");
    verify(imageThumbnailService, times(2)).createThumbnail("videoThumbnaildocId", content, "user", 250, 250);
    verify(imageThumbnailService, never()).getThumbnail(anyString(), intThat(width -> width != 250), anyInt());
    verify(imageThumbnailService, never()).getThumbnail(anyString(), anyInt(), intThat(height -> height != 250));
    verify(imageThumbnailService, never()).createThumbnail(anyString(),
                                                           any(),
                                                           anyString(),
                                                           intThat(width -> width != 250),
                                                           anyInt());
    verify(imageThumbnailService, never()).createThumbnail(anyString(),
                                                           any(),
                                                           anyString(),
                                                           anyInt(),
                                                           intThat(height -> height != 250));
  }

  /**
   * An editor needs the whole access list to manage the node: every entry, in
   * its order, whoever the editor is and even with no security identity.
   */
  @Test
  public void testGetCollaboratorsGivesAnEditorEveryEntry() {
    NodePermission nodePermission = nodeSharedWithSeveralIdentities(true);

    List<PermissionEntry> forReader = documentFileService.getCollaborators(nodePermission, readerAclIdentity());
    List<PermissionEntry> forStranger =
                                      documentFileService.getCollaborators(nodePermission,
                                                                           new org.exoplatform.services.security.Identity("stranger"));
    List<PermissionEntry> withoutIdentity = documentFileService.getCollaborators(nodePermission, null);

    assertEquals(nodePermission.getPermissions(), forReader);
    assertEquals(nodePermission.getPermissions(), forStranger);
    assertEquals(nodePermission.getPermissions(), withoutIdentity);
  }

  /**
   * A caller who cannot edit gets the entries of their own access: their own
   * user, the space they are a member of and the group they are a member of.
   * Every other user, space and group is left out, a user who holds the same
   * grant as the caller included.
   */
  @Test
  public void testGetCollaboratorsGivesAReaderTheEntriesOfTheirOwnAccess() {
    NodePermission nodePermission = nodeSharedWithSeveralIdentities(false);

    List<PermissionEntry> result = documentFileService.getCollaborators(nodePermission, readerAclIdentity());

    assertEquals(Set.of("reader", "myspace", "/platform/users"), remoteIds(result));
    assertEquals(entriesOf(nodePermission, "reader", "myspace", "/platform/users"), result);
  }

  /**
   * The membership type does not matter: a manager of a space, or the holder of
   * any role in a group, belongs to it.
   */
  @Test
  public void testGetCollaboratorsGivesAReaderTheSpacesAndGroupsOfAnyMembershipType() {
    NodePermission nodePermission = nodeSharedWithSeveralIdentities(false);
    org.exoplatform.services.security.Identity caller =
                                                      new org.exoplatform.services.security.Identity("stranger",
                                                                                                     List.of(new MembershipEntry("/spaces/otherspace",
                                                                                                                                 "manager"),
                                                                                                             new MembershipEntry("/organization/finance",
                                                                                                                                 "validator")));

    List<PermissionEntry> result = documentFileService.getCollaborators(nodePermission, caller);

    assertEquals(Set.of("otherspace", "/organization/finance"), remoteIds(result));
    assertEquals(entriesOf(nodePermission, "otherspace", "/organization/finance"), result);
  }

  @Test
  public void testGetCollaboratorsGivesNoEntryToACallerOfNoEntryOfTheList() {
    NodePermission nodePermission = nodeSharedWithSeveralIdentities(false);

    assertTrue(documentFileService.getCollaborators(nodePermission, new org.exoplatform.services.security.Identity("stranger"))
                                  .isEmpty());
    // a member of a space or a group the node is not shared with
    assertTrue(documentFileService.getCollaborators(nodePermission,
                                                    new org.exoplatform.services.security.Identity("stranger",
                                                                                                   List.of(new MembershipEntry("/spaces/unrelated",
                                                                                                                               "member"),
                                                                                                           new MembershipEntry("/platform/administrators",
                                                                                                                               "*"))))
                                  .isEmpty());
  }

  /**
   * A caller whose security identity holds no user id is nobody: it matches no
   * user entry, not even one whose remote id is as blank as its own.
   */
  @Test
  public void testGetCollaboratorsGivesNoEntryToACallerWithABlankUserId() {
    for (String blank : new String[] { "", " ", null }) {
      NodePermission nodePermission =
                                    new NodePermission(true,
                                                       false,
                                                       false,
                                                       false,
                                                       List.of(new PermissionEntry(new Identity(OrganizationIdentityProvider.NAME,
                                                                                                blank),
                                                                                   "read",
                                                                                   PermissionRole.ALL.name()),
                                                               new PermissionEntry(userIdentity("50", "reader"),
                                                                                   "read",
                                                                                   PermissionRole.ALL.name())),
                                                       null,
                                                       null,
                                                       null);

      List<PermissionEntry> result = documentFileService.getCollaborators(nodePermission,
                                                                          new org.exoplatform.services.security.Identity(blank));

      assertEquals("A caller whose user id is '" + blank + "' matched a user entry", 0, result.size());
    }
  }

  @Test
  public void testGetCollaboratorsGivesNoEntryWhenTheCallerCannotEditAndHasNoIdentity() {
    assertTrue(documentFileService.getCollaborators(nodeSharedWithSeveralIdentities(false), null).isEmpty());
  }

  @Test
  public void testGetCollaboratorsGivesNoEntryWithoutAccess() {
    assertTrue(documentFileService.getCollaborators(null, readerAclIdentity()).isEmpty());
    assertTrue(documentFileService.getCollaborators(null, null).isEmpty());
    NodePermission withoutList = new NodePermission(true, true, true, false, null, null, null, null);
    assertTrue(documentFileService.getCollaborators(withoutList, readerAclIdentity()).isEmpty());
  }

  /**
   * A grant is stored as one entry per permission type: the entries of an
   * identity are all returned or all left out, whatever their types and roles.
   */
  @Test
  public void testGetCollaboratorsKeepsTheEntriesOfAnIdentityTogether() {
    NodePermission nodePermission = nodeSharedWithSeveralIdentities(false);
    Set<String> fullGrant = Set.of("read", "add_node", "set_property", "remove");

    List<PermissionEntry> forMember = documentFileService.getCollaborators(nodePermission, readerAclIdentity());
    List<PermissionEntry> forOtherSpaceMember =
                                              documentFileService.getCollaborators(nodePermission,
                                                                                   new org.exoplatform.services.security.Identity("stranger",
                                                                                                                                  List.of(new MembershipEntry("/spaces/otherspace",
                                                                                                                                                              "member"))));

    // myspace: read for everyone, and the three edit permissions for its managers
    assertEquals(fullGrant, permissionTypesOf(forMember, "myspace"));
    assertEquals(4, forMember.stream().filter(entry -> "myspace".equals(entry.getIdentity().getRemoteId())).count());
    // /platform/users: read for everyone, and one edit permission for its managers
    assertEquals(Set.of("read", "add_node"), permissionTypesOf(forMember, "/platform/users"));
    // otherspace: the four entries of a full grant, all left out of the member of another space, all kept for its own
    assertTrue(permissionTypesOf(forMember, "otherspace").isEmpty());
    assertEquals(fullGrant, permissionTypesOf(forOtherSpaceMember, "otherspace"));
    assertEquals(4, forOtherSpaceMember.size());
  }

  /**
   * The space is a member of the caller's own access through its group: a
   * space unknown to the space service, or with no group, is none.
   */
  @Test
  public void testGetCollaboratorsLeavesOutASpaceThatHasNoGroup() {
    Identity ghostSpace = new Identity(SpaceIdentityProvider.NAME, "ghost");
    Identity groupLessSpace = new Identity(SpaceIdentityProvider.NAME, "groupless");
    Space groupLess = new Space();
    groupLess.setPrettyName("groupless");
    when(spaceService.getSpaceByPrettyName("groupless")).thenReturn(groupLess);
    NodePermission nodePermission = new NodePermission(true,
                                                       false,
                                                       false,
                                                       false,
                                                       List.of(new PermissionEntry(ghostSpace, "read", PermissionRole.ALL.name()),
                                                               new PermissionEntry(groupLessSpace, "read", PermissionRole.ALL.name())),
                                                       null,
                                                       null,
                                                       null);
    org.exoplatform.services.security.Identity caller =
                                                      new org.exoplatform.services.security.Identity("reader",
                                                                                                     List.of(new MembershipEntry("/spaces/ghost",
                                                                                                                                 "member"),
                                                                                                             new MembershipEntry("/spaces/groupless",
                                                                                                                                 "member")));

    assertTrue(documentFileService.getCollaborators(nodePermission, caller).isEmpty());
  }

  /**
   * Only a user, a space and a group can be the caller's own access: an
   * identity of any other provider is left out, even when its remote id is the
   * caller's user id.
   */
  @Test
  public void testGetCollaboratorsLeavesOutAnIdentityOfAnotherProvider() {
    PermissionEntry ownEntry = new PermissionEntry(userIdentity("50", "reader"), "read", PermissionRole.ALL.name());
    PermissionEntry unknownProviderEntry =
                                         new PermissionEntry(new Identity("unknown", "reader"), "read", PermissionRole.ALL.name());
    NodePermission nodePermission = new NodePermission(true,
                                                       false,
                                                       false,
                                                       false,
                                                       List.of(unknownProviderEntry, ownEntry),
                                                       null,
                                                       null,
                                                       null);

    List<PermissionEntry> result = documentFileService.getCollaborators(nodePermission, readerAclIdentity());

    assertEquals(List.of(ownEntry), result);
  }

  /**
   * An entry with no identity names nobody: it is left out, with no failure,
   * and does not hide the entries of the caller's own access.
   */
  @Test
  public void testGetCollaboratorsLeavesOutAnEntryWithoutIdentity() {
    PermissionEntry ownEntry = new PermissionEntry(userIdentity("50", "reader"), "read", PermissionRole.ALL.name());
    PermissionEntry withoutIdentity = new PermissionEntry(null, "read", PermissionRole.ALL.name());
    NodePermission nodePermission = new NodePermission(true,
                                                       false,
                                                       false,
                                                       false,
                                                       List.of(withoutIdentity, ownEntry),
                                                       null,
                                                       null,
                                                       null);

    List<PermissionEntry> result = documentFileService.getCollaborators(nodePermission, readerAclIdentity());

    assertEquals(List.of(ownEntry), result);
  }

  /**
   * The node's access is the caller's own: it still holds every entry once the
   * view is read, and the view is a list of its own.
   */
  @Test
  public void testGetCollaboratorsLeavesTheNodePermissionUnchanged() {
    for (boolean canEdit : new boolean[] { true, false }) {
      NodePermission nodePermission = nodeSharedWithSeveralIdentities(canEdit);
      List<PermissionEntry> permissions = nodePermission.getPermissions();
      List<PermissionEntry> before = new ArrayList<>(permissions);

      List<PermissionEntry> result = documentFileService.getCollaborators(nodePermission, readerAclIdentity());
      result.clear();

      assertSame(permissions, nodePermission.getPermissions());
      assertEquals(before, permissions);
      assertEquals(canEdit, nodePermission.isCanEdit());
    }
  }

  /**
   * A node of a space's drive shared with other users, spaces and groups, the
   * reader, the space {@code myspace} (read for its members, edit for its
   * managers) and the group {@code /platform/users} being the reader's own
   * access.
   */
  private NodePermission nodeSharedWithSeveralIdentities(boolean canEdit) {
    Identity raul = userIdentity("43", "raul");
    Identity reader = userIdentity("50", "reader");
    Identity mySpace = spaceIdentity("60", "myspace", "/spaces/myspace");
    Identity otherSpace = spaceIdentity("61", "otherspace", "/spaces/otherspace");
    Identity myGroup = groupIdentity("/platform/users");
    Identity otherGroup = groupIdentity("/organization/finance");

    List<PermissionEntry> entries = new ArrayList<>();
    addFullGrant(entries, raul);
    addFullGrant(entries, otherSpace);
    addFullGrant(entries, otherGroup);
    entries.add(new PermissionEntry(reader, "read", PermissionRole.ALL.name()));
    entries.add(new PermissionEntry(mySpace, "read", PermissionRole.ALL.name()));
    for (String permissionType : List.of("add_node", "set_property", "remove")) {
      entries.add(new PermissionEntry(mySpace, permissionType, PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name()));
    }
    entries.add(new PermissionEntry(myGroup, "read", PermissionRole.ALL.name()));
    entries.add(new PermissionEntry(myGroup, "add_node", PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name()));
    return new NodePermission(true, canEdit, canEdit, false, entries, null, null, null);
  }

  private void addFullGrant(List<PermissionEntry> entries, Identity identity) {
    for (String permissionType : List.of("read", "add_node", "set_property", "remove")) {
      entries.add(new PermissionEntry(identity, permissionType, PermissionRole.ALL.name()));
    }
  }

  private org.exoplatform.services.security.Identity readerAclIdentity() {
    return new org.exoplatform.services.security.Identity("reader",
                                                          List.of(new MembershipEntry("/spaces/myspace", "member"),
                                                                  new MembershipEntry("/platform/users", "member")));
  }

  private Identity userIdentity(String id, String userName) {
    Identity identity = new Identity(OrganizationIdentityProvider.NAME, userName);
    identity.setId(id);
    return identity;
  }

  private Identity spaceIdentity(String id, String prettyName, String groupId) {
    Identity identity = new Identity(SpaceIdentityProvider.NAME, prettyName);
    identity.setId(id);
    Space space = new Space();
    space.setPrettyName(prettyName);
    space.setGroupId(groupId);
    when(spaceService.getSpaceByPrettyName(prettyName)).thenReturn(space);
    return identity;
  }

  private Identity groupIdentity(String groupId) {
    Identity identity = new Identity("group", groupId);
    identity.setId("group:" + groupId);
    return identity;
  }

  private Set<String> remoteIds(List<PermissionEntry> entries) {
    Set<String> remoteIds = new HashSet<>();
    entries.forEach(entry -> remoteIds.add(entry.getIdentity().getRemoteId()));
    return remoteIds;
  }

  private Set<String> permissionTypesOf(List<PermissionEntry> entries, String remoteId) {
    Set<String> permissionTypes = new HashSet<>();
    entries.stream()
           .filter(entry -> remoteId.equals(entry.getIdentity().getRemoteId()))
           .forEach(entry -> permissionTypes.add(entry.getPermission()));
    return permissionTypes;
  }

  private List<PermissionEntry> entriesOf(NodePermission nodePermission, String... remoteIds) {
    Set<String> wanted = Set.of(remoteIds);
    return nodePermission.getPermissions()
                         .stream()
                         .filter(entry -> wanted.contains(entry.getIdentity().getRemoteId()))
                         .toList();
  }

  @Test
  public void testUpdatePermissionsRefusedWhenItGivesEveryoneTheDocumentOfASpaceKeepingItsDocumentsInside() throws Exception {
    assertSharingRefused(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS), Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "any"));
  }

  @Test
  public void testUpdatePermissionsRefusedWhenItSharesWithAnotherSpace() throws Exception {
    assertSharingRefused(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS), Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/other"));
  }

  @Test
  public void testUpdatePermissionsRefusedWhenItSharesWithTheManagersOfASubSpace() throws Exception {
    // A sub-space has a group of its own, outside its parent space
    assertSharingRefused(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS),
                         Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "manager:/spaces/team_sub", "redactor:/spaces/team_sub"));
  }

  @Test
  public void testUpdatePermissionsRefusedWhenItSharesWithAPlatformGroup() throws Exception {
    assertSharingRefused(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS), Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/platform/users"));
  }

  @Test
  public void testUpdatePermissionsRefusedWhenItSharesWithAUserWhoIsNotAMember() throws Exception {
    SpaceSecurityService spaceSecurityService = assertSharingRefused(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS),
                                                                     Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "outsider"));
    verify(spaceSecurityService).getCommittedMembers(7L, Set.of("outsider"));
  }

  /**
   * The check a caller runs before writing something else with the access
   * refuses what the save refuses, with the same code and action, and writes
   * nothing, whether it refuses or not.
   */
  @Test
  public void testCheckCanUpdatePermissionsRefusesAsTheSaveAndWritesNothing() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS), Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/other"));
    NodePermission refused = request();

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> documentFileService.checkCanUpdatePermissions("123", refused, 1L));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_SHARE, refusal.getMessageCode());
    assertEquals(DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION, refusal.getAction());

    // The same request, now adding nobody outside the space, passes
    Space space = documentFileStorage.getDocumentSpace("123");
    when(documentFileStorage.getAccessChange(eq("123"), eq(space), any(), any())).thenReturn(new DocumentAccessChange(Set.of(OWNER,
                                                                                                                             ADMINISTRATORS,
                                                                                                                             TEAM_MEMBERS),
                                                                                                                     Set.of(OWNER,
                                                                                                                            ADMINISTRATORS,
                                                                                                                            TEAM_MEMBERS),
                                                                                                                     Set.of(TEAM_MEMBERS,
                                                                                                                            ADMINISTRATORS)));
    documentFileService.checkCanUpdatePermissions("123", request(), 1L);

    verify(documentFileStorage, never()).updatePermissions(anyString(), any(), any(), any());
    verify(documentFileStorage, never()).shareDocument(anyString(), anyLong(), any(), anyBoolean());
    verify(documentFileStorage, never()).unShareDocument(anyString(), anyLong(), any());
  }

  /**
   * The document's creator is inside only as a member: an entry giving the
   * document back to its creator once they have left the space is a share
   * outside it.
   */
  @Test
  public void testUpdatePermissionsRefusedWhenItSharesWithTheFormerMemberWhoCreatedTheDocument() throws Exception {
    SpaceSecurityService spaceSecurityService = assertSharingRefused(Set.of(ADMINISTRATORS, TEAM_MEMBERS),
                                                                     Set.of(ADMINISTRATORS, TEAM_MEMBERS, OWNER));
    verify(spaceSecurityService).getCommittedMembers(7L, Set.of(OWNER));
  }

  /**
   * Nobody is exempt: the space's manager, who is also a platform
   * administrator, is refused as any member is.
   */
  @Test
  public void testUpdatePermissionsRefusedToTheSpaceManagerAndPlatformAdministrator() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS),
                                                                    Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "any"));
    when(spaceSecurityService.getMemberStatuses(anyLong(), anyString())).thenReturn(Set.of(io.meeds.social.space.constant.SpaceMembershipStatus.MANAGER));
    when(spaceSecurityService.canManageSpace(any(), anyString())).thenReturn(true);

    assertThrows(DocumentSharingRefusedException.class, () -> documentFileService.updatePermissions("123", request(), 1L));

    verify(documentFileStorage, never()).updatePermissions(anyString(), any(), any(), any());
  }

  @Test
  public void testUpdatePermissionsAllowedWhenItSharesWithAMember() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS), Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "member"));

    NodePermission nodePermission = request();
    documentFileService.updatePermissions("123", nodePermission, 1L);

    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), any());
  }

  @Test
  public void testUpdatePermissionsAllowedWhenItRemovesOneOfTwoSharesOutsideTheSpace() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/other", "outsider"),
                        Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "outsider"));

    NodePermission nodePermission = request();
    documentFileService.updatePermissions("123", nodePermission, 1L);

    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), any());
  }

  /**
   * A share outside the space the stored access list already holds is kept
   * and shared again, while an entry inside the space is edited.
   */
  @Test
  public void testUpdatePermissionsAllowedWhenItEditsAnInsideEntryOfADocumentSharedOutside() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/other", "member"),
                        Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/other", "member"));
    shareDestination(5L, SpaceIdentityProvider.NAME, "other", "/spaces/other");

    NodePermission nodePermission = request();
    nodePermission.setToShare(Map.of(5L, "read"));
    documentFileService.updatePermissions("123", nodePermission, 1L);

    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), any());
    verify(documentFileStorage).shareDocument(eq("123"), eq(5L), any(), anyBoolean());
  }

  @Test
  public void testUpdatePermissionsAllowedWhenItKeepsEveryoneTheDocumentAlreadyGives() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "any"), Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "any"));

    NodePermission nodePermission = request();
    documentFileService.updatePermissions("123", nodePermission, 1L);

    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), any());
  }

  /**
   * A share destination the request does not list among its entries is still
   * decided: its share would place the document in the other space's drive.
   */
  @Test
  public void testUpdatePermissionsRefusedWhenItSharesWithASpaceTheAccessListDoesNotHold() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS), Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS));
    shareDestination(5L, SpaceIdentityProvider.NAME, "other", "/spaces/other");
    NodePermission nodePermission = request();
    nodePermission.setToShare(Map.of(5L, "read"));

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> documentFileService.updatePermissions("123", nodePermission, 1L));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_SHARE, refusal.getMessageCode());
    verify(documentFileStorage, never()).updatePermissions(anyString(), any(), any(), any());
    verify(documentFileStorage, never()).shareDocument(anyString(), anyLong(), any(), anyBoolean());
  }

  @Test
  public void testUpdatePermissionsDecidesOnTheCommittedSettingsReadOnce() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS),
                                                                    Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "member"));
    shareDestination(5L, OrganizationIdentityProvider.NAME, "member", null);
    shareDestination(6L, SpaceIdentityProvider.NAME, "team", "/spaces/team");
    NodePermission nodePermission = request();
    nodePermission.setToShare(Map.of(5L, "read", 6L, "read"));

    documentFileService.updatePermissions("123", nodePermission, 1L);

    verify(spaceSecurityService, times(1)).getSettings(7L);
    verify(spaceSecurityService, never()).getDisplaySettings(any());
    verify(spaceSecurityService, times(1)).getCommittedMembers(anyLong(), anyCollection());
    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), any());
  }

  @Test
  public void testUpdatePermissionsAllowedWhenTheSpaceDoesNotKeepItsDocumentsInside() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER), Set.of(OWNER, "any"));
    when(spaceSecurityService.isDocumentsKeptInside(any())).thenReturn(false);

    NodePermission nodePermission = request();
    documentFileService.updatePermissions("123", nodePermission, 1L);

    verify(documentFileStorage, never()).getAccessChange(anyString(), any(), any(), any());
    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), any());
  }

  @Test
  public void testUpdatePermissionsOfADocumentOutsideEverySpaceIsNotDecided() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER), Set.of(OWNER, "any"));
    when(documentFileStorage.getDocumentSpace("123")).thenReturn(null);

    NodePermission nodePermission = request();
    documentFileService.updatePermissions("123", nodePermission, 1L);

    verify(spaceSecurityService, never()).getSettings(anyLong());
    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), any());
  }

  @Test
  public void testUpdatePermissionsWritesNothingWhenTheStoredAccessCannotBeRead() throws Exception {
    keepDocumentsInside(Set.of(OWNER), Set.of(OWNER));
    when(documentFileStorage.getAccessChange(anyString(), any(), any(), any())).thenThrow(new IllegalStateException("unreadable"));

    assertThrows(IllegalStateException.class, () -> documentFileService.updatePermissions("123", request(), 1L));

    verify(documentFileStorage, never()).updatePermissions(anyString(), any(), any(), any());
  }

  @Test
  public void testShareDocumentRefusedWhenTheDestinationIsOutsideAndNotInTheAccessList() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS), Set.of());
    shareDestination(5L, OrganizationIdentityProvider.NAME, "outsider", null);

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> documentFileService.shareDocument("123", 5L, 1L, false));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_SHARE, refusal.getMessageCode());
    assertEquals(DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION, refusal.getAction());
    verify(documentFileStorage).getAccessChange(eq("123"), any(), isNull(), isNull());
    verify(documentFileStorage, never()).shareDocument(anyString(), anyLong(), any(), anyBoolean());
  }

  @Test
  public void testShareDocumentAllowedWhenTheAccessListHoldsTheDestination() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/other"), Set.of());
    shareDestination(5L, SpaceIdentityProvider.NAME, "other", "/spaces/other");

    documentFileService.shareDocument("123", 5L, 1L, false);

    verify(documentFileStorage).shareDocument(eq("123"), eq(5L), any(), eq(false));
  }

  @Test
  public void testShareDocumentAllowedWhenTheDestinationIsAMember() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS), Set.of());
    shareDestination(5L, OrganizationIdentityProvider.NAME, "member", null);

    documentFileService.shareDocument("123", 5L, 1L, true);

    verify(documentFileStorage).shareDocument(eq("123"), eq(5L), any(), eq(true));
  }

  @Test
  public void testShareDocumentRefusedWhenTheDestinationIsUnknown() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS), Set.of());

    assertThrows(DocumentSharingRefusedException.class, () -> documentFileService.shareDocument("123", 404L, 1L, false));

    verify(documentFileStorage, never()).shareDocument(anyString(), anyLong(), any(), anyBoolean());
  }

  @Test
  public void testCheckCanCreatePublicLinkRefusedWhenTheSpaceKeepsItsDocumentsInside() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER), Set.of());

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> documentFileService.checkCanCreatePublicLink("123", 1L));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_PUBLIC_LINK, refusal.getMessageCode());
    assertEquals(DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION, refusal.getAction());
    assertEquals(7L, refusal.getSpaceId());
    verify(spaceSecurityService, times(1)).getSettings(7L);
  }

  @Test
  public void testCheckCanCreatePublicLinkAllowedWhenTheSpaceDoesNotKeepItsDocumentsInside() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER), Set.of());
    when(spaceSecurityService.isDocumentsKeptInside(any())).thenReturn(false);

    documentFileService.checkCanCreatePublicLink("123", 1L);
  }

  /**
   * With both settings on, "Limit Access Management" refuses a user it
   * refuses first, under its own code.
   */
  @Test
  public void testCheckCanCreatePublicLinkRefusesOnLimitedAccessManagementFirst() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER), Set.of());
    when(spaceSecurityService.canManageDocumentsAccess(any(), any(), eq("username"))).thenReturn(false);

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> documentFileService.checkCanCreatePublicLink("123", 1L));

    assertEquals(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED, refusal.getMessageCode());
  }

  @Test
  public void testIsKeptInsideSpace() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER), Set.of());
    assertTrue(documentFileService.isKeptInsideSpace("123"));

    when(spaceSecurityService.isDocumentsKeptInside(any())).thenReturn(false);
    assertFalse(documentFileService.isKeptInsideSpace("123"));
    verify(spaceSecurityService, never()).getDisplaySettings(any());

    when(documentFileStorage.getDocumentSpace("123")).thenReturn(null);
    assertFalse(documentFileService.isKeptInsideSpace("123"));
  }

  /**
   * Under "Keep documents inside the space", an activity, a comment or a share
   * copy that adds a document of a space keeping its documents inside to
   * another space's stream, a user's, or a stream that cannot be told, is
   * refused, whatever names the document: a file, an upload's destination
   * folder, the id, nodeUUID, DOCPATH or nodePath parameter, whatever the case
   * of its key (eXip 7.3.0.51, row #11). In the document's own space's stream
   * it is accepted. Mutants: the stream's space not compared, a stream that
   * cannot be told accepted, each reference kind left out, the keys matched by
   * case, the values not split.
   */
  @Test
  public void testCheckActivityDocumentsRefusesADocumentKeptInsideFromAnotherStream() {
    Identity teamStream = keepTeamDocumentsInside();
    Identity otherStream = new Identity(SpaceIdentityProvider.NAME, "other");
    Identity userStream = new Identity(OrganizationIdentityProvider.NAME, "john");
    Map<String, ExoSocialActivity> activities = new LinkedHashMap<>();
    activities.put("file", activity(List.of(new ActivityFile("doc", null, null, null)), Map.of()));
    activities.put("id parameter", activity(List.of(), Map.of("id", "unknown|@|doc")));
    activities.put("nodeUUID parameter", activity(List.of(), Map.of("nodeUUID", "doc")));
    activities.put("DOCPATH parameter", activity(List.of(), Map.of("DOCPATH", TEAM_DRIVE + "/a.pdf")));
    activities.put("nodePath parameter", activity(List.of(), Map.of("nodePath", TEAM_DRIVE + "/a.pdf")));
    activities.put("lower-cased docpath key", activity(List.of(), Map.of("docpath", TEAM_DRIVE + "/a.pdf")));
    activities.put("lower-cased nodeuuid key", activity(List.of(), Map.of("nodeuuid", "doc")));
    activities.put("upload destination", activity(List.of(new ActivityFile(null, "upload", null, TEAM_DRIVE + "/folder")), Map.of()));

    activities.forEach((kind, activity) -> {
      for (Identity stream : Arrays.asList(otherStream, userStream, null)) {
        ActivityAttachmentRefusedException refusal =
                                                   assertThrows(kind,
                                                                ActivityAttachmentRefusedException.class,
                                                                () -> documentFileService.checkActivityDocuments(stream,
                                                                                                                 activity,
                                                                                                                 null));
        assertEquals(kind, ActivityAttachmentRefusedException.KEPT_INSIDE_ATTACH, refusal.getMessageCode());
        assertEquals(kind, 7L, refusal.getSpaceId());
        assertEquals(kind, ActivityAttachmentRefusedException.ATTACH_ACTION, refusal.getAction());
        assertEquals(kind, kind.equals("upload destination") ? "folder" : "doc", refusal.getDocumentId());
      }
      documentFileService.checkActivityDocuments(teamStream, activity, null);
    });
  }

  /**
   * Only what the activity adds is decided: what its stored version, or the
   * activity a copy shares, already names is not decided again, nor the
   * originalActivityId and Shared_* parameters; a document no space keeping
   * its documents inside holds, or that does not exist, is accepted. Mutants:
   * the stored version not subtracted, the Shared_* parameters decided.
   */
  @Test
  public void testCheckActivityDocumentsDecidesOnlyWhatTheActivityAdds() {
    keepTeamDocumentsInside();
    Identity otherStream = new Identity(SpaceIdentityProvider.NAME, "other");
    ExoSocialActivity stored = activity(List.of(), Map.of("id", "doc", "DOCPATH", TEAM_DRIVE + "/a.pdf"));

    // an update that keeps the stored documents, as a file and as a parameter
    documentFileService.checkActivityDocuments(otherStream,
                                               activity(List.of(new ActivityFile("doc", null, null, null)),
                                                        Map.of("DOCPATH", TEAM_DRIVE + "/a.pdf")),
                                               stored);
    // a share copy names the activity shared, and its documents under Shared_*
    documentFileService.checkActivityDocuments(otherStream,
                                               activity(List.of(), Map.of("originalActivityId", "1", "Shared_id", "doc2")),
                                               stored);
    verify(documentFileStorage, never()).getKeptInsideDocuments(any(), any(), any());

    // an update that adds a document is decided on it alone
    documentFileService.checkActivityDocuments(otherStream, activity(List.of(), Map.of("id", "doc|@|free")), stored);
    verify(documentFileStorage).getKeptInsideDocuments(eq(Set.of("free")), eq(Set.of()), any());
  }

  /**
   * A document or a space that cannot be read is no "no space": the failure
   * reaches social, which stores nothing (fails closed).
   */
  @Test
  public void testCheckActivityDocumentsFailsWhenADocumentCannotBeRead() {
    keepTeamDocumentsInside();
    doThrow(new IllegalStateException("unreadable")).when(documentFileStorage).getKeptInsideDocuments(any(), any(), any());

    assertThrows(IllegalStateException.class,
                 () -> documentFileService.checkActivityDocuments(new Identity(SpaceIdentityProvider.NAME, "team"),
                                                                  activity(List.of(), Map.of("id", "doc")),
                                                                  null));
  }

  /**
   * The documents an activity names are read through the session of the user
   * acting in the thread, so that a refusal tells the user nothing of a
   * document they cannot read; a thread no user acts in, or the system's,
   * reads them through a system session (eXip 7.3.0.51, row #11). Mutants: no
   * user passed, the system's identity passed, a thread with no conversation
   * failing.
   */
  @Test
  public void testCheckActivityDocumentsReadsThemAsTheActingUser() {
    keepTeamDocumentsInside();
    Identity otherStream = new Identity(SpaceIdentityProvider.NAME, "other");
    ExoSocialActivity activity = activity(List.of(), Map.of("id", "free"));
    ConversationState current = ConversationState.getCurrent();
    try {
      org.exoplatform.services.security.Identity john = new org.exoplatform.services.security.Identity("john");
      ConversationState.setCurrent(new ConversationState(john));
      documentFileService.checkActivityDocuments(otherStream, activity, null);
      verify(documentFileStorage).getKeptInsideDocuments(Set.of("free"), Set.of(), john);

      ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity(IdentityConstants.SYSTEM)));
      documentFileService.checkActivityDocuments(otherStream, activity, null);
      ConversationState.setCurrent(null);
      documentFileService.checkActivityDocuments(otherStream, activity, null);
      verify(documentFileStorage, times(2)).getKeptInsideDocuments(Set.of("free"), Set.of(), null);
    } finally {
      ConversationState.setCurrent(current);
    }
  }

  @Test
  public void testIsKeptInsideSpaceWhenItsSettingsCannotBeRead() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER), Set.of());
    when(spaceSecurityService.isDocumentsKeptInside(any())).thenReturn(false);

    when(spaceSecurityService.getSettings(7L)).thenThrow(new ObjectNotFoundException("gone"));
    assertTrue(documentFileService.isKeptInsideSpace("123"));

    when(documentFileStorage.getDocumentSpace("123")).thenThrow(new IllegalStateException("unreadable"));
    assertTrue(documentFileService.isKeptInsideSpace("123"));
  }

  /**
   * A user who cannot edit the document is refused before anything of its
   * stored access or of its space's settings is read: the answer is the same
   * whatever its access list and its space's settings.
   */
  @Test
  public void testChangingAccessIsRefusedToANonEditorBeforeAnyRead() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER, TEAM_MEMBERS, "*:/spaces/other"),
                                                                    Set.of(OWNER, TEAM_MEMBERS, "*:/spaces/other"));
    when(documentFileStorage.hasEditPermissions(eq("123"), any())).thenReturn(false);
    shareDestination(5L, SpaceIdentityProvider.NAME, "other", "/spaces/other");

    IllegalAccessException refusal = assertThrows(IllegalAccessException.class,
                                                  () -> documentFileService.updatePermissions("123", request(), 1L));
    assertFalse(refusal instanceof DocumentSharingRefusedException);
    assertThrows(IllegalAccessException.class, () -> documentFileService.shareDocument("123", 5L, 1L, false));
    assertThrows(IllegalAccessException.class, () -> documentFileService.shareDocument("123", 404L, 1L, false));
    // The check a caller runs before writing something else with the access refuses the same user, the same way
    IllegalAccessException checkRefusal = assertThrows(IllegalAccessException.class,
                                                       () -> documentFileService.checkCanUpdatePermissions("123", request(), 1L));
    assertFalse(checkRefusal instanceof DocumentSharingRefusedException);

    verify(documentFileStorage, never()).getAccessChange(anyString(), any(), any(), any());
    verify(documentFileStorage, never()).getDocumentSpace(anyString());
    verify(spaceSecurityService, never()).getSettings(anyLong());
    verify(documentFileStorage, never()).updatePermissions(anyString(), any(), any(), any());
    verify(documentFileStorage, never()).shareDocument(anyString(), anyLong(), any(), anyBoolean());
  }

  /**
   * A save asks for a stored "member:" membership of an outside space as the
   * whole group ("*:"), and for a stored "manager:" one as managers, redactors
   * and publishers, the roles the drawer reads them back as: each is unchanged
   * and written in its stored form.
   */
  @Test
  public void testUpdatePermissionsWritesAnUnchangedOutsideGroupInItsStoredForm() throws Exception {
    spaceGroups("/spaces/q", "/spaces/r");
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "member:/spaces/q", "manager:/spaces/r"),
                        Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "member", "*:/spaces/q",
                               "manager:/spaces/r", "redactor:/spaces/r", "publisher:/spaces/r"));
    NodePermission nodePermission = request();

    documentFileService.updatePermissions("123", nodePermission, 1L);
    Set<String> managerForm = Set.of("manager:/spaces/r");
    verify(documentFileStorage).updatePermissions(eq("123"),
                                                  eq(nodePermission),
                                                  any(),
                                                  eq(Map.of("*:/spaces/q",
                                                            Set.of("member:/spaces/q"),
                                                            "manager:/spaces/r",
                                                            managerForm,
                                                            "redactor:/spaces/r",
                                                            managerForm,
                                                            "publisher:/spaces/r",
                                                            managerForm)));
  }

  /**
   * A stored "manager:" membership of an outside space, saved unchanged from
   * the drawer, keeps only that membership; asked as the whole group, it
   * reaches more of that space and is refused, the list unchanged.
   */
  @Test
  public void testUpdatePermissionsKeepsAStoredManagerMembershipAsIs() throws Exception {
    spaceGroups("/spaces/b");
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "manager:/spaces/b"),
                        Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS,
                               "manager:/spaces/b", "redactor:/spaces/b", "publisher:/spaces/b"));
    NodePermission nodePermission = request();

    documentFileService.updatePermissions("123", nodePermission, 1L);
    Set<String> managerForm = Set.of("manager:/spaces/b");
    verify(documentFileStorage).updatePermissions(eq("123"),
                                                  eq(nodePermission),
                                                  any(),
                                                  eq(Map.of("manager:/spaces/b",
                                                            managerForm,
                                                            "redactor:/spaces/b",
                                                            managerForm,
                                                            "publisher:/spaces/b",
                                                            managerForm)));
  }

  @Test
  public void testUpdatePermissionsRefusesAStoredManagerMembershipWidenedToTheWholeGroup() throws Exception {
    spaceGroups("/spaces/b");
    assertSharingRefused(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "manager:/spaces/b"),
                         Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/b"));
  }

  /**
   * Every membership of a group that is not a space's, a "manager:" one
   * included, reads back as the whole group: saved unchanged, it is written as
   * stored.
   */
  @Test
  public void testUpdatePermissionsKeepsAStoredPlatformGroupMembershipAsIs() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "manager:/platform/x"),
                        Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/platform/x"));
    NodePermission nodePermission = request();

    documentFileService.updatePermissions("123", nodePermission, 1L);
    verify(documentFileStorage).updatePermissions(eq("123"),
                                                  eq(nodePermission),
                                                  any(),
                                                  eq(Map.of("*:/platform/x", Set.of("manager:/platform/x"))));
  }

  /**
   * An outside space stored as its members (read) and its managers (edit),
   * asked as the whole group only: the whole group's role is unchanged and
   * written as the stored "member:" membership, the managers' role is removed.
   */
  @Test
  public void testUpdatePermissionsComparesEachRoleOfAnOutsideSpaceApart() throws Exception {
    spaceGroups("/spaces/b");
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "member:/spaces/b", "manager:/spaces/b"),
                        Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/b"));
    NodePermission nodePermission = request();

    documentFileService.updatePermissions("123", nodePermission, 1L);
    verify(documentFileStorage).updatePermissions(eq("123"),
                                                  eq(nodePermission),
                                                  any(),
                                                  eq(Map.of("*:/spaces/b", Set.of("member:/spaces/b"))));
  }

  /**
   * An outside space the stored list holds whole, narrowed to its managers,
   * redactors and publishers: they reach no one new, and are written as asked.
   */
  @Test
  public void testUpdatePermissionsNarrowsAnOutsideSpaceHeldWholeToItsManagers() throws Exception {
    spaceGroups("/spaces/b");
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/b"),
                        Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS,
                               "manager:/spaces/b", "redactor:/spaces/b", "publisher:/spaces/b"));
    NodePermission nodePermission = request();

    documentFileService.updatePermissions("123", nodePermission, 1L);
    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), eq(Map.of()));
  }

  /**
   * An outside space held whole, with its managers editing, saved unchanged
   * from the drawer with both roles: the whole group adds no one, and the
   * managers' role is written as sent, as its managers, redactors and
   * publishers, never in its stored form.
   */
  @Test
  public void testUpdatePermissionsWritesTheManagersOfAnOutsideSpaceHeldWholeAsSent() throws Exception {
    spaceGroups("/spaces/b");
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/b", "manager:/spaces/b"),
                        Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/b",
                               "manager:/spaces/b", "redactor:/spaces/b", "publisher:/spaces/b"));
    NodePermission nodePermission = request();

    documentFileService.updatePermissions("123", nodePermission, 1L);
    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), eq(Map.of()));
  }

  /**
   * The space's own group is inside: asked as managers, redactors and
   * publishers where only "manager:" is stored, it is written as asked, as
   * when the space does not keep its documents inside.
   */
  @Test
  public void testUpdatePermissionsWritesTheSpaceOwnGroupAsAsked() throws Exception {
    spaceGroups("/spaces/team");
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, "manager:/spaces/team"),
                        Set.of(OWNER, ADMINISTRATORS,
                               "manager:/spaces/team", "redactor:/spaces/team", "publisher:/spaces/team"));
    NodePermission nodePermission = request();

    documentFileService.updatePermissions("123", nodePermission, 1L);
    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), eq(Map.of()));
  }

  /**
   * The drawer shares a document with each space collaborator on every save:
   * an outside space stored as its managers, saved unchanged, is shared again,
   * its role written in its stored form.
   */
  @Test
  public void testUpdatePermissionsKeepsSharingAnOutsideSpaceItsRequestWritesInItsStoredForm() throws Exception {
    spaceGroups("/spaces/b");
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "manager:/spaces/b"),
                        Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS,
                               "manager:/spaces/b", "redactor:/spaces/b", "publisher:/spaces/b"));
    shareDestination(5L, SpaceIdentityProvider.NAME, "b", "/spaces/b");
    NodePermission nodePermission = request();
    nodePermission.setToShare(Map.of(5L, "read"));

    documentFileService.updatePermissions("123", nodePermission, 1L);
    verify(documentFileStorage).updatePermissions(eq("123"), eq(nodePermission), any(), argThat(storedForms -> storedForms.size() == 3));
    verify(documentFileStorage).shareDocument(eq("123"), eq(5L), any(), anyBoolean());
  }

  /**
   * A share to a space writes its whole group: a stored "manager:" membership
   * of that space does not hold it.
   */
  @Test
  public void testShareDocumentRefusesASpaceTheStoredListReachesOnlyThroughItsManagers() throws Exception {
    spaceGroups("/spaces/b");
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "manager:/spaces/b"), Set.of());
    shareDestination(5L, SpaceIdentityProvider.NAME, "b", "/spaces/b");

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> documentFileService.shareDocument("123", 5L, 1L, false));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_SHARE, refusal.getMessageCode());
    verify(documentFileStorage, never()).shareDocument(anyString(), anyLong(), any(), anyBoolean());
  }

  @Test
  public void testShareDocumentKeepsASpaceTheStoredListReachesWhole() throws Exception {
    spaceGroups("/spaces/q");
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "member:/spaces/q"), Set.of());
    shareDestination(5L, SpaceIdentityProvider.NAME, "q", "/spaces/q");

    documentFileService.shareDocument("123", 5L, 1L, false);
    verify(documentFileStorage).shareDocument(eq("123"), eq(5L), any(), eq(false));
  }

  @Test
  public void testUpdatePermissionsRefusesAGroupTheStoredListDoesNotReach() throws Exception {
    // a group whose id starts like a stored one is another group
    assertSharingRefused(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "member:/spaces/q"),
                         Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "*:/spaces/q", "*:/spaces/qq"));
  }

  /**
   * A group is matched whole: a stored membership of a group whose id only
   * ends with the requested group's id keeps nothing, as an entry or as a share
   * destination. Mutant: the ':' dropped from the matched suffix.
   */
  @Test
  public void testUpdatePermissionsMatchesAStoredGroupWhole() throws Exception {
    assertSharingRefused(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "member:/partners/spaces/q"),
                         Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "member:/partners/spaces/q", "*:/spaces/q"));
  }

  @Test
  public void testShareDocumentMatchesAStoredGroupWhole() throws Exception {
    keepDocumentsInside(Set.of(OWNER, ADMINISTRATORS, TEAM_MEMBERS, "member:/partners/spaces/q"), Set.of());
    shareDestination(5L, SpaceIdentityProvider.NAME, "q", "/spaces/q");

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> documentFileService.shareDocument("123", 5L, 1L, false));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_SHARE, refusal.getMessageCode());
    verify(documentFileStorage, never()).shareDocument(anyString(), anyLong(), any(), anyBoolean());
  }

  @Test
  public void testGetSpaceAccessReadsTheSettingsOnce() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER), Set.of());

    DocumentSpaceAccess spaceAccess = documentFileService.getSpaceAccess("123", 1L);
    assertTrue(spaceAccess.canManageAccess());
    assertTrue(spaceAccess.keptInsideSpace());
    verify(spaceSecurityService, times(1)).getSettings(7L);
    verify(documentFileStorage, times(1)).getDocumentSpace("123");

    when(spaceSecurityService.canManageDocumentsAccess(any(), any(), eq("username"))).thenReturn(false);
    when(spaceSecurityService.isDocumentsKeptInside(any())).thenReturn(false);
    spaceAccess = documentFileService.getSpaceAccess("123", 1L);
    assertFalse(spaceAccess.canManageAccess());
    assertFalse(spaceAccess.keptInsideSpace());

    when(documentFileStorage.getDocumentSpace("123")).thenReturn(null);
    spaceAccess = documentFileService.getSpaceAccess("123", 1L);
    assertTrue(spaceAccess.canManageAccess());
    assertFalse(spaceAccess.keptInsideSpace());

    when(documentFileStorage.getDocumentSpace("123")).thenThrow(new IllegalStateException("unreadable"));
    spaceAccess = documentFileService.getSpaceAccess("123", 1L);
    assertFalse(spaceAccess.canManageAccess());
    assertTrue(spaceAccess.keptInsideSpace());
  }

  @Test
  public void testGetSpaceAccessOfAGoneSpaceRefusesBoth() throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(Set.of(OWNER), Set.of());
    when(spaceSecurityService.getSettings(7L)).thenThrow(new ObjectNotFoundException("gone"));

    DocumentSpaceAccess spaceAccess = documentFileService.getSpaceAccess("123", 1L);
    assertFalse(spaceAccess.canManageAccess());
    assertTrue(spaceAccess.keptInsideSpace());
  }

  private SpaceSecurityService assertSharingRefused(Set<String> storedIdentities, Set<String> requestedIdentities) throws Exception {
    SpaceSecurityService spaceSecurityService = keepDocumentsInside(storedIdentities, requestedIdentities);
    Space space = documentFileStorage.getDocumentSpace("123");
    NodePermission nodePermission = request();

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> documentFileService.updatePermissions("123", nodePermission, 1L));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_SHARE, refusal.getMessageCode());
    assertEquals(7L, refusal.getSpaceId());
    assertEquals("123", refusal.getDocumentId());
    assertEquals(DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION, refusal.getAction());
    verify(documentFileStorage).getAccessChange(eq("123"), eq(space), eq(nodePermission), argThat(saver -> "username".equals(saver.getUserId())));
    verify(documentFileStorage, never()).updatePermissions(anyString(), any(), any(), any());
    verify(documentFileStorage, never()).shareDocument(anyString(), anyLong(), any(), anyBoolean());
    return spaceSecurityService;
  }

  /**
   * Document 123 lies in space 7 (group /spaces/team), whose committed
   * settings keep its documents inside and let the user manage access. Its
   * stored access list is the given one, a save of the request writes the
   * given identities, its space's drive root holds the
   * space's members and the platform administrators, and "member" is the one
   * enabled member among the users asked for.
   */
  private SpaceSecurityService keepDocumentsInside(Set<String> storedIdentities, Set<String> requestedIdentities) throws Exception {
    Identity socialIdentity = new Identity(OrganizationIdentityProvider.NAME, "username");
    socialIdentity.setId("1");
    when(identityManager.getIdentity(1L)).thenReturn(socialIdentity);
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("username");
    when(identityRegistry.getIdentity("username")).thenReturn(aclIdentity);
    Space space = new Space();
    space.setId(7L);
    space.setGroupId("/spaces/team");
    when(documentFileStorage.getDocumentSpace("123")).thenReturn(space);
    SpaceSecuritySettings settings = new SpaceSecuritySettings();
    settings.setKeepDocumentsInside(true);
    SpaceSecurityService spaceSecurityService = mock(SpaceSecurityService.class);
    when(spaceSecurityService.getSettings(7L)).thenReturn(settings);
    when(spaceSecurityService.canManageDocumentsAccess(space, settings, "username")).thenReturn(true);
    when(spaceSecurityService.isDocumentsKeptInside(settings)).thenReturn(true);
    when(spaceSecurityService.getCommittedMembers(eq(7L), anyCollection())).thenAnswer(invocation -> {
      Collection<String> usernames = invocation.getArgument(1);
      return usernames.contains("member") ? Set.of("member") : Set.of();
    });
    when(documentFileStorage.getAccessChange(eq("123"), eq(space), any(), any())).thenReturn(new DocumentAccessChange(storedIdentities,
                                                                                                                     requestedIdentities,
                                                                                                                     Set.of(TEAM_MEMBERS,
                                                                                                                            ADMINISTRATORS)));
    documentFileService = spy(documentFileService);
    doReturn(spaceSecurityService).when(documentFileService).getSpaceSecurityService();
    return spaceSecurityService;
  }

  /** A request sharing with nobody, as the drawer sends it */
  private static NodePermission request() {
    NodePermission nodePermission = new NodePermission();
    nodePermission.setToShare(new HashMap<>());
    return nodePermission;
  }

  /** These groups are spaces' groups: their manager memberships read back as managers, redactors and publishers */
  private void spaceGroups(String... groupIds) {
    for (String groupId : groupIds) {
      Space groupSpace = new Space();
      groupSpace.setGroupId(groupId);
      when(spaceService.getSpaceByGroupId(groupId)).thenReturn(groupSpace);
    }
  }

  private void shareDestination(long identityId, String providerId, String remoteId, String groupId) {
    Identity destination = new Identity(providerId, remoteId);
    destination.setId(String.valueOf(identityId));
    when(identityManager.getIdentity(identityId)).thenReturn(destination);
    if (groupId != null) {
      Space destinationSpace = new Space();
      destinationSpace.setPrettyName(remoteId);
      destinationSpace.setGroupId(groupId);
      when(spaceService.getSpaceByPrettyName(remoteId)).thenReturn(destinationSpace);
    }
  }

  /**
   * The space "team" (7) keeps its documents inside and holds "doc", "doc2", the file
   * at TEAM_DRIVE/a.pdf and the folder TEAM_DRIVE/folder; any other node is in
   * none.
   *
   * @return the team space's stream owner
   */
  private Identity keepTeamDocumentsInside() {
    Space team = new Space();
    team.setId(7L);
    team.setPrettyName("team");
    Space other = new Space();
    other.setId(8L);
    other.setPrettyName("other");
    when(spaceService.getSpaceByPrettyName("team")).thenReturn(team);
    when(spaceService.getSpaceByPrettyName("other")).thenReturn(other);
    when(documentFileStorage.getKeptInsideDocuments(any(), any(), any())).thenAnswer(invocation -> {
      Collection<String> documentIds = invocation.getArgument(0);
      Collection<String> paths = invocation.getArgument(1);
      List<KeptInsideDocument> documents = new ArrayList<>();
      if (documentIds.contains("doc")) {
        documents.add(new KeptInsideDocument("doc", "doc", 7L));
      }
      if (documentIds.contains("doc2")) {
        documents.add(new KeptInsideDocument("doc2", "doc2", 7L));
      }
      if (paths.contains(TEAM_DRIVE + "/a.pdf")) {
        documents.add(new KeptInsideDocument(TEAM_DRIVE + "/a.pdf", "doc", 7L));
      }
      if (paths.contains(TEAM_DRIVE + "/folder")) {
        documents.add(new KeptInsideDocument(TEAM_DRIVE + "/folder", "folder", 7L));
      }
      return documents;
    });
    return new Identity(SpaceIdentityProvider.NAME, "team");
  }

  private static ExoSocialActivity activity(List<ActivityFile> files, Map<String, String> templateParams) {
    ExoSocialActivity activity = new ExoSocialActivityImpl();
    activity.setFiles(new ArrayList<>(files));
    activity.setTemplateParams(new HashMap<>(templateParams));
    return activity;
  }

}
