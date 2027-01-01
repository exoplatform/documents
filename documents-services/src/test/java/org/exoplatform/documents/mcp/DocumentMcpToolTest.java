/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.exoplatform.documents.mcp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

import org.junit.Before;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.mcp.model.BreadcrumbItemModel;
import org.exoplatform.documents.mcp.model.DocumentAccessModel;
import org.exoplatform.documents.mcp.model.DocumentCollaboratorModel;
import org.exoplatform.documents.mcp.model.DocumentFileModel;
import org.exoplatform.documents.mcp.model.DocumentFolderModel;
import org.exoplatform.documents.mcp.model.DocumentModel;
import org.exoplatform.documents.mcp.model.DocumentPublicLinkModel;
import org.exoplatform.documents.mcp.model.DocumentTreeItemModel;
import org.exoplatform.documents.mcp.model.DocumentVersionModel;
import org.exoplatform.documents.mcp.model.DocumentsSizeModel;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.BreadCrumbItem;
import org.exoplatform.documents.model.DocumentNameMatch;
import org.exoplatform.documents.model.DocumentTextContent;
import org.exoplatform.documents.model.DocumentsSize;
import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.model.TranscriptionState;
import org.exoplatform.documents.constant.TranscriptionStatus;
import org.exoplatform.documents.model.FileVersion;
import org.exoplatform.documents.model.DocumentIndexInfo;
import org.exoplatform.documents.model.DocumentNameLookupHit;
import org.exoplatform.documents.model.DocumentNameLookupRequest;
import org.exoplatform.documents.model.FolderNode;
import org.exoplatform.documents.service.DocumentNameLookupPlugin;
import org.exoplatform.documents.model.DocumentTimelineFilter;
import org.exoplatform.documents.model.FullTreeItem;
import org.exoplatform.documents.model.NodePermission;
import org.exoplatform.documents.model.PermissionEntry;
import org.exoplatform.documents.model.PermissionRole;
import org.exoplatform.documents.model.PublicDocumentAccess;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.PublicDocumentAccessService;
import org.exoplatform.documents.service.RecycleBinUnavailableException;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.services.attachments.service.AttachmentService;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.metadata.favorite.FavoriteService;
import org.exoplatform.social.metadata.favorite.model.Favorite;
import org.exoplatform.upload.UploadService;

import io.meeds.mcp.server.constant.Origin;
import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.tool.util.UploadToolUtils;
import io.meeds.mcp.server.util.McpToolUtils;
import io.meeds.social.translation.service.TranslationService;
import static org.junit.Assert.assertArrayEquals;
import static org.mockito.Mockito.doAnswer;
import java.util.HashMap;
import java.util.Map;
import org.mockito.ArgumentCaptor;
import org.exoplatform.documents.constant.DocumentUploadLimit;
import org.exoplatform.documents.constant.UploadConflictAction;
import org.exoplatform.documents.mcp.model.DocumentUploadModel;

public class DocumentMcpToolTest {

  private static final String            USERNAME     = "testuser1";

  private static final long              USER_IDENTITY_ID = 100L;

  private static final long              SPACE_ID     = 3L;

  private static final String            DOCUMENT_ID  = "be0688cd7f00010134384ab7e1b15a48";

  private static final String            UNDO_REFUSED = "Document " + DOCUMENT_ID
      + " cannot be restored: it is not in the trash, or you may not add to the folder it was deleted from.";

  private static final String            FOLDER_ID    = "folder-42";

  /**
   * A transcript's segments: speaker 1 then 4 are the same person, 2 a guest, 3
   * and 5 nobody named (5 named after an identity that is gone in one test),
   * and one segment tells no speaker.
   */
  private static final String SPEAKER_SEGMENTS = """
      [{"start":0.4,"end":10,"text":"Bonjour.","speaker":"1"},{"start":10,"end":60,"text":"Le budget.","speaker":"1"},\
      {"start":60,"end":80,"text":"Merci.","speaker":"2"},{"start":80,"end":85,"text":"Une question.","speaker":"3"},\
      {"start":85,"end":90,"text":"Applause."},{"start":90,"end":105.5,"text":"Fin.","speaker":"4"},\
      {"start":150,"end":151,"text":"Au revoir.","speaker":"5"}]""";

  private DocumentFileService            documentFileService;

  private AttachmentService              attachmentService;

  private org.exoplatform.social.attachment.AttachmentService socialAttachmentService;

  private org.exoplatform.commons.file.services.FileService    fileService;

  private IdentityManager                identityManager;

  private SpaceService                   spaceService;

  private PublicDocumentAccessService    publicDocumentAccessService;

  private FavoriteService                favoriteService;

  private org.exoplatform.documents.service.RecycleBinService recycleBinService;

  private UserACL                        userAcl;

  private SettingService                 settingService;

  private Identity                       currentIdentity;

  private DocumentMcpTool                documentMcpTool;

  private Long                           scopeSpaceId;

  private boolean                        scopeUnreadable;

  private List<DocumentNameLookupPlugin> nameLookupPlugins = new java.util.ArrayList<>();

  @Before
  public void setUp() throws Exception {
    documentFileService = Mockito.mock(DocumentFileService.class);
    attachmentService = Mockito.mock(AttachmentService.class);
    socialAttachmentService = Mockito.mock(org.exoplatform.social.attachment.AttachmentService.class);
    fileService = Mockito.mock(org.exoplatform.commons.file.services.FileService.class);
    identityManager = Mockito.mock(IdentityManager.class);
    spaceService = Mockito.mock(SpaceService.class);
    TranslationService translationService = Mockito.mock(TranslationService.class);
    ProfilePropertyService profilePropertyService = Mockito.mock(ProfilePropertyService.class);
    userAcl = Mockito.mock(UserACL.class);
    settingService = Mockito.mock(SettingService.class);
    UserPortalConfigService portalConfigService = Mockito.mock(UserPortalConfigService.class);
    uploadService = Mockito.mock(UploadService.class);
    publicDocumentAccessService = Mockito.mock(PublicDocumentAccessService.class);
    favoriteService = Mockito.mock(FavoriteService.class);
    recycleBinService = Mockito.mock(org.exoplatform.documents.service.RecycleBinService.class);
    currentIdentity = new Identity(USERNAME);

    org.exoplatform.social.core.identity.model.Identity socialIdentity =
                                                                       new org.exoplatform.social.core.identity.model.Identity(String.valueOf(USER_IDENTITY_ID));
    lenient().when(identityManager.getOrCreateUserIdentity(USERNAME)).thenReturn(socialIdentity);
    // A folder a test writes into is writable unless the test says otherwise
    lenient().when(documentFileService.hasEditPermissionOnDocument(eq(FOLDER_ID), anyLong())).thenReturn(true);

    documentMcpTool = new DocumentMcpTool(documentFileService,
                                          attachmentService,
                                          socialAttachmentService,
                                          fileService,
                                          identityManager,
                                          spaceService,
                                          translationService,
                                          profilePropertyService,
                                          userAcl,
                                          portalConfigService,
                                          uploadService,
                                          publicDocumentAccessService,
                                          favoriteService,
                                          recycleBinService,
                                          settingService) {
      @Override
      public Identity getCurrentUserAclIdentity() {
        return currentIdentity;
      }

      @Override
      public Locale getCurrentUserLocale() {
        return Locale.ENGLISH;
      }

      @Override
      protected List<DocumentNameLookupPlugin> getNameLookupPlugins() {
        return nameLookupPlugins;
      }

      @Override
      protected Long getScopeSpaceId() {
        if (scopeUnreadable) {
          throw new IllegalStateException("No acting identity");
        }
        return scopeSpaceId;
      }
    };
  }

  /**
   * In a call limited to a space, a move, a copy or a shortcut goes only into
   * a folder of that space: a folder of another space, a folder in no space's
   * drive, and any folder when the call's space can't be read are refused
   * before the storage is touched. A call that isn't limited doesn't look the
   * destination's space up.
   * Mutants: the check removed from one of the three tools, the comparison
   * inverted, a destination in no space accepted, an unreadable space taken
   * as unlimited, or an unlimited call checked.
   *
   * @throws Exception never
   */
  @Test
  public void aCallLimitedToASpaceMovesCopiesAndLinksIntoThatSpaceOnly() throws Exception {
    String spaceFolder = "ae0688cd7f00010134384ab7e1b15a49";
    String otherSpaceFolder = "00000000000000000000000000000003";
    String driveLessFolder = "00000000000000000000000000000004";
    Space space = new Space();
    space.setId("12");
    Space otherSpace = new Space();
    otherSpace.setId("13");
    when(documentFileService.getDocumentSpaceGroupId(spaceFolder)).thenReturn("/spaces/legal");
    when(documentFileService.getDocumentSpaceGroupId(otherSpaceFolder)).thenReturn("/spaces/hr");
    when(documentFileService.getDocumentSpaceGroupId(driveLessFolder)).thenReturn(null);
    when(spaceService.getSpaceByGroupId("/spaces/legal")).thenReturn(space);
    when(spaceService.getSpaceByGroupId("/spaces/hr")).thenReturn(otherSpace);
    lenient().when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    lenient().when(documentFileService.getDocumentById(spaceFolder, USERNAME)).thenReturn(folderNode(spaceFolder));
    lenient().when(documentFileService.getDocumentById(otherSpaceFolder, USERNAME)).thenReturn(folderNode(otherSpaceFolder));
    lenient().when(documentFileService.getDocumentById(driveLessFolder, USERNAME)).thenReturn(folderNode(driveLessFolder));
    lenient().when(documentFileService.getRootFolderOwnerId(DOCUMENT_ID)).thenReturn(OWNER_ID);

    scopeSpaceId = 12L;
    for (String outside : List.of(otherSpaceFolder, driveLessFolder)) {
      assertThrows(IllegalAccessException.class, () -> documentMcpTool.moveDocument(DOCUMENT_ID, outside, null));
      assertThrows(IllegalAccessException.class, () -> documentMcpTool.copyDocument(DOCUMENT_ID, outside));
      assertThrows(IllegalAccessException.class, () -> documentMcpTool.createDocumentShortcut(DOCUMENT_ID, outside, null));
    }
    scopeUnreadable = true;
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.moveDocument(DOCUMENT_ID, spaceFolder, null));
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.copyDocument(DOCUMENT_ID, spaceFolder));
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.createDocumentShortcut(DOCUMENT_ID, spaceFolder, null));
    verify(documentFileService, never()).moveDocument(anyLong(), any(), any(), anyLong(), any());
    verify(documentFileService, never()).copyDocument(any(), any(), anyLong());
    verify(documentFileService, never()).createShortcut(any(), any(), any(), any());

    scopeUnreadable = false;
    documentMcpTool.moveDocument(DOCUMENT_ID, spaceFolder, null);
    documentMcpTool.createDocumentShortcut(DOCUMENT_ID, spaceFolder, null);
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong()))
        .thenReturn(Collections.emptyList())
        .thenReturn(List.of(fileNodeNamed("copy-1", "report.pdf")));
    assertEquals("copy-1", documentMcpTool.copyDocument(DOCUMENT_ID, spaceFolder).getId());
    verify(documentFileService).moveDocument(eq(OWNER_ID), eq(DOCUMENT_ID), any(), eq(USER_IDENTITY_ID), eq("keepBoth"));
    verify(documentFileService).createShortcut(eq(DOCUMENT_ID), any(), eq(USERNAME), eq("keepBoth"));
    verify(documentFileService).copyDocument(DOCUMENT_ID, spaceFolder, USER_IDENTITY_ID);

    scopeSpaceId = null;
    Mockito.clearInvocations(documentFileService);
    documentMcpTool.moveDocument(DOCUMENT_ID, spaceFolder, null);
    verify(documentFileService, never()).getDocumentSpaceGroupId(any());
  }

  /**
   * In a call limited to a space, a node the platform created for the space
   * (creator {@code __system}) is neither moved, copied, linked nor hidden, and
   * a file is neither hidden nor shown: only a folder is. A folder created by
   * a user is hidden. A call that isn't limited keeps the storage's own rules,
   * with no lookup of the node; one whose space can't be read is refused.
   * Mutants: the creator check removed or applied to one tool only, the
   * folder-only rule removed or applied to a move, an unlimited call checked,
   * or an unreadable space taken as unlimited.
   *
   * @throws Exception never
   */
  @Test
  public void aCallLimitedToASpaceLeavesThePlatformsNodesAndHidesFoldersOnly() throws Exception {
    String spaceFolder = "ae0688cd7f00010134384ab7e1b15a49";
    String systemFolderId = "ce0688cd7f00010134384ab7e1b15a50";
    String userFolderId = "de0688cd7f00010134384ab7e1b15a51";
    Space space = new Space();
    space.setId("12");
    FolderNode systemFolder = folderNode(systemFolderId);
    systemFolder.setCreatorUserName("__system");
    FolderNode userFolder = folderNode(userFolderId);
    userFolder.setCreatorUserName(USERNAME);
    FileNode userFile = fileNode(DOCUMENT_ID, "application/pdf");
    userFile.setCreatorUserName(USERNAME);
    lenient().when(documentFileService.getDocumentSpaceGroupId(spaceFolder)).thenReturn("/spaces/legal");
    lenient().when(spaceService.getSpaceByGroupId("/spaces/legal")).thenReturn(space);
    lenient().when(documentFileService.getDocumentById(spaceFolder, USERNAME)).thenReturn(folderNode(spaceFolder));
    when(documentFileService.getDocumentById(systemFolderId, USERNAME)).thenReturn(systemFolder);
    when(documentFileService.getDocumentById(userFolderId, USERNAME)).thenReturn(userFolder);
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(userFile);
    lenient().when(documentFileService.getRootFolderOwnerId(any())).thenReturn(OWNER_ID);

    scopeSpaceId = 12L;
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.moveDocument(systemFolderId, spaceFolder, null));
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.copyDocument(systemFolderId, spaceFolder));
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.createDocumentShortcut(systemFolderId, spaceFolder, null));
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.setDocumentVisibility(systemFolderId, true));
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.setDocumentVisibility(DOCUMENT_ID, true));
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.setDocumentVisibility(DOCUMENT_ID, false));
    verify(documentFileService, never()).moveDocument(anyLong(), any(), any(), anyLong(), any());
    verify(documentFileService, never()).copyDocument(any(), any(), anyLong());
    verify(documentFileService, never()).createShortcut(any(), any(), any(), any());
    verify(documentFileService, never()).setDocumentVisibility(anyLong(), any(), anyBoolean(), anyLong());

    documentMcpTool.setDocumentVisibility(userFolderId, true);
    documentMcpTool.moveDocument(DOCUMENT_ID, spaceFolder, null);
    verify(documentFileService).setDocumentVisibility(OWNER_ID, userFolderId, true, USER_IDENTITY_ID);
    verify(documentFileService).moveDocument(eq(OWNER_ID), eq(DOCUMENT_ID), any(), eq(USER_IDENTITY_ID), eq("keepBoth"));

    scopeSpaceId = null;
    scopeUnreadable = true;
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.setDocumentVisibility(userFolderId, false));

    scopeUnreadable = false;
    Mockito.clearInvocations(documentFileService);
    documentMcpTool.setDocumentVisibility(DOCUMENT_ID, true);
    documentMcpTool.moveDocument(systemFolderId, spaceFolder, null);
    verify(documentFileService).setDocumentVisibility(OWNER_ID, DOCUMENT_ID, true, USER_IDENTITY_ID);
    verify(documentFileService, never()).getDocumentById(eq(DOCUMENT_ID), any());
    verify(documentFileService, never()).getDocumentById(eq(systemFolderId), any());
  }

  /**
   * In a call limited to a space, a node the platform created for the space
   * (creator {@code __system}) is not duplicated, and a node a user created
   * is; a call that isn't limited duplicates either.
   * Mutants: the creator check removed from the duplicate, or run on an
   * unlimited call.
   *
   * @throws Exception never
   */
  @Test
  public void aCallLimitedToASpaceDuplicatesNoNodeOfThePlatform() throws Exception {
    FileNode systemFile = fileNode(DOCUMENT_ID, "application/pdf");
    systemFile.setCreatorUserName("__system");
    systemFile.setParentFolderId(FOLDER_ID);
    FileNode userFile = fileNode("fe0688cd7f00010134384ab7e1b15a52", "application/pdf");
    userFile.setCreatorUserName(USERNAME);
    userFile.setParentFolderId(FOLDER_ID);
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(systemFile);
    when(documentFileService.getDocumentById(userFile.getId(), USERNAME)).thenReturn(userFile);
    lenient().when(documentFileService.getRootFolderOwnerId(any())).thenReturn(OWNER_ID);
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong()))
        .thenReturn(List.of())
        .thenReturn(List.of(fileNodeNamed("dup-1", "report.pdf")))
        .thenReturn(List.of())
        .thenReturn(List.of(fileNodeNamed("dup-2", "report.pdf")));

    scopeSpaceId = 12L;
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.duplicateDocument(DOCUMENT_ID, null));
    verify(documentFileService, never()).duplicateDocument(anyLong(), any(), any(), anyLong());
    assertEquals("dup-1", documentMcpTool.duplicateDocument(userFile.getId(), null).getId());

    scopeSpaceId = null;
    assertEquals("dup-2", documentMcpTool.duplicateDocument(DOCUMENT_ID, null).getId());
    verify(documentFileService).duplicateDocument(OWNER_ID, DOCUMENT_ID, null, USER_IDENTITY_ID);
  }

  /**
   * In a call limited to a space, a node the platform created for the space
   * (creator {@code __system}) is not renamed, and a folder or a file a user
   * created is; a call that isn't limited renames either.
   * Mutants: the creator check removed from the rename, the rename checked as
   * a folder-only change, or every folder refused whatever its creator.
   *
   * @throws Exception never
   */
  @Test
  public void aCallLimitedToASpaceRenamesNoNodeOfThePlatform() throws Exception {
    FolderNode systemFolder = folderNode(FOLDER_ID);
    systemFolder.setCreatorUserName("__system");
    FileNode userFile = fileNode(DOCUMENT_ID, "application/pdf");
    userFile.setCreatorUserName(USERNAME);
    String userFolderId = "user-folder";
    FolderNode userFolder = folderNode(userFolderId);
    userFolder.setCreatorUserName(USERNAME);
    when(documentFileService.getDocumentById(userFolderId, USERNAME)).thenReturn(userFolder);
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(systemFolder);
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(userFile);
    lenient().when(documentFileService.getRootFolderOwnerId(any())).thenReturn(OWNER_ID);

    scopeSpaceId = 12L;
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.renameDocument(FOLDER_ID, "Minutes"));
    verify(documentFileService, never()).renameDocument(anyLong(), any(), any(), anyLong());
    documentMcpTool.renameDocument(DOCUMENT_ID, "contract.pdf");
    documentMcpTool.renameDocument(userFolderId, "Agreements");
    verify(documentFileService).renameDocument(OWNER_ID, DOCUMENT_ID, "contract.pdf", USER_IDENTITY_ID);
    verify(documentFileService).renameDocument(OWNER_ID, userFolderId, "Agreements", USER_IDENTITY_ID);

    scopeSpaceId = null;
    documentMcpTool.renameDocument(FOLDER_ID, "Minutes");
    verify(documentFileService).renameDocument(OWNER_ID, FOLDER_ID, "Minutes", USER_IDENTITY_ID);
  }

  /**
   * The space a call is limited to is the one its acting identity carries,
   * none for an identity without a scope or no identity, and an identity that
   * can't be read fails the read rather than passing for an unlimited call.
   * Runs the real {@code getScopeSpaceId}, which the other tests stub.
   * Mutants: the scope not read, or the read failure swallowed.
   */
  @Test
  public void theScopeSpaceIsTheOneTheActingIdentityCarries() {
    DocumentMcpTool realTool = new DocumentMcpTool(documentFileService,
                                                   attachmentService,
                                                   socialAttachmentService,
                                                   fileService,
                                                   identityManager,
                                                   spaceService,
                                                   Mockito.mock(TranslationService.class),
                                                   Mockito.mock(ProfilePropertyService.class),
                                                   Mockito.mock(UserACL.class),
                                                   Mockito.mock(UserPortalConfigService.class),
                                                   Mockito.mock(UploadService.class),
                                                   publicDocumentAccessService,
                                                   favoriteService,
                                                   recycleBinService,
                                                   settingService);
    ActingIdentity limited = ActingIdentity.agent("agent-docs", "DOCS", Origin.PROPOSAL, 7L);
    ActingIdentity unlimited = ActingIdentity.person(USERNAME, Origin.CHAT);
    try (MockedStatic<McpToolUtils> mocked = Mockito.mockStatic(McpToolUtils.class)) {
      mocked.when(McpToolUtils::getCurrentActingIdentity).thenReturn(limited);
      assertEquals(Long.valueOf(7L), realTool.getScopeSpaceId());
      mocked.when(McpToolUtils::getCurrentActingIdentity).thenReturn(unlimited);
      assertEquals(null, realTool.getScopeSpaceId());
      mocked.when(McpToolUtils::getCurrentActingIdentity).thenReturn(null);
      assertEquals(null, realTool.getScopeSpaceId());
      mocked.when(McpToolUtils::getCurrentActingIdentity).thenThrow(new IllegalStateException("refused"));
      assertThrows(IllegalStateException.class, realTool::getScopeSpaceId);
    }
  }

  private FileNode fileNode(String id, String mimeType) {
    FileNode fileNode = new FileNode();
    fileNode.setId(id);
    fileNode.setName("report.pdf");
    fileNode.setPath("/documents/report.pdf");
    fileNode.setMimeType(mimeType);
    fileNode.setSize(2048L);
    return fileNode;
  }

  private FolderNode folderNode(String id) {
    FolderNode folderNode = new FolderNode();
    folderNode.setId(id);
    folderNode.setName("Projects");
    folderNode.setPath("/documents/Projects");
    return folderNode;
  }

  @Test
  public void getRootFolderBySpace() throws Exception {
    when(documentFileService.getSpaceRootFolder(eq(SPACE_ID), eq(currentIdentity))).thenReturn(folderNode(FOLDER_ID));

    DocumentFolderModel model = documentMcpTool.getRootFolderBySpace(SPACE_ID, null);

    assertNotNull(model);
    assertEquals(FOLDER_ID, model.getId());
    assertEquals("Projects", model.getName());
    assertNotNull(model.getUrl());
  }

  @Test
  public void getRootFolderForUser() {
    when(documentFileService.getPersonalRootFolder(eq(currentIdentity))).thenReturn(folderNode(FOLDER_ID));

    DocumentFolderModel model = documentMcpTool.getRootFolderForUser();

    assertNotNull(model);
    assertEquals(FOLDER_ID, model.getId());
  }

  @Test
  public void getDocumentById() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));

    DocumentModel model = documentMcpTool.getDocumentById(DOCUMENT_ID);

    assertNotNull(model);
    assertEquals(DOCUMENT_ID, model.getId());
  }

  /**
   * A document named where its id is expected (EXO-95034): « Summarize
   * zz-8416-form.pdf » passed the file's name as document_id, the lookup
   * found nothing, and the assistant told the user the file did not exist.
   * The error now says the value is not an id and to find the id with a
   * search tool, which ai reads as a lookup failure to recover from by a
   * search. A name as long as an id, 33 or 34 characters of letters, digits
   * and dashes, is a name too. Mutants: the storage's error kept for a name;
   * « search tool » or « not an id » dropped from the message; any length
   * from 32 to 36 taken as an id.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentByIdGivenANameSaysToSearchForIt() throws Exception {
    for (String name : List.of("zz-8416-form.pdf",
                               "workflow",
                               "folder:workflow",
                               "Private/workflow",
                               // 33 characters of letters, digits and dashes: a name, though as long as an id
                               "Marketing-Campaign-Assets-Q4-2026",
                               "Marketing-Campaign-Assets-Q4-2026x")) {
      when(documentFileService.getDocumentById(name, USERNAME)).thenThrow(new ObjectNotFoundException("Node with id " + name
          + " not found"));

      ObjectNotFoundException error = assertThrows(ObjectNotFoundException.class, () -> documentMcpTool.getDocumentById(name));

      assertTrue(error.getMessage(), error.getMessage().startsWith("'" + name + "' is not an id, so no document was found with it"));
      assertTrue(error.getMessage(), error.getMessage().contains("with a search tool first: search_documents with its name as name finds the files and folders of that name"));
      assertTrue(error.getMessage(), error.getMessage().contains("When several match, name them and ask which one is meant"));
    }
  }

  /**
   * An id-shaped value that finds nothing keeps the storage's error: the
   * document is gone or the id is wrong, and a search would not help. The 32
   * characters of an eXo JCR id, and the 36 of a UUID, are id-shaped.
   * Mutant: every not-found error turned into the name's.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentByIdGivenAnUnknownIdKeepsTheStorageError() throws Exception {
    for (String id : List.of(DOCUMENT_ID, "00exo0jcr0root0uuid0000000000000", "3f2504e0-4f89-11d3-9a0c-0305e82c3301")) {
      when(documentFileService.getDocumentById(id, USERNAME)).thenThrow(new ObjectNotFoundException("Node with id " + id + " not found"));

      ObjectNotFoundException error = assertThrows(ObjectNotFoundException.class, () -> documentMcpTool.getDocumentById(id));

      assertEquals("Node with id " + id + " not found", error.getMessage());
    }
  }

  /**
   * The content, the rights and the outline of a named document say the
   * same, as every read through the document lookup does. Mutant: one of
   * them reading the storage directly.
   *
   * @throws Exception never
   */
  @Test
  public void everyDocumentReadGivenANameSaysToSearchForIt() throws Exception {
    String name = "zz-8416-form.pdf";
    when(documentFileService.getDocumentById(name, USERNAME)).thenThrow(new ObjectNotFoundException("Node with id " + name + " not found"));

    for (ThrowingRunnable read : List.<ThrowingRunnable> of(() -> documentMcpTool.getDocumentContentById(name),
                                                           () -> documentMcpTool.getDocumentPermissions(name),
                                                           () -> documentMcpTool.getDocumentOutline(name),
                                                           () -> documentMcpTool.getFolderBreadcrumb(name))) {
      ObjectNotFoundException error = assertThrows(ObjectNotFoundException.class, read);
      assertTrue(error.getMessage(), error.getMessage().contains("is not an id") && error.getMessage().contains("search tool"));
    }
    verify(documentFileService, never()).getFileTextContent(name);
  }

  /**
   * A folder listing given a folder's name lists nothing rather than failing,
   * so a named folder was answered as an empty one (EXO-95034): a value not
   * shaped as an id is looked up first, and a name no document has fails as
   * a lookup does, before any listing. Mutant: the lookup before the
   * listings removed.
   *
   * @throws Exception never
   */
  @Test
  public void aFolderListingGivenANameSaysToSearchForIt() throws Exception {
    String name = "workflow";
    when(documentFileService.getDocumentById(name, USERNAME)).thenThrow(new ObjectNotFoundException("Node with id " + name + " not found"));

    for (ThrowingRunnable listing : List.<ThrowingRunnable> of(() -> documentMcpTool.listFolderChildren(name, null, null, null),
                                                              () -> documentMcpTool.listFolderChildren(name, null, null, "2026-11-23"),
                                                              () -> documentMcpTool.getDocumentsByFolderId(name, null, null, null, null),
                                                              () -> documentMcpTool.getFolderTree(name, null))) {
      ObjectNotFoundException error = assertThrows(ObjectNotFoundException.class, listing);
      assertTrue(error.getMessage(), error.getMessage().startsWith("'workflow' is not an id"));
    }
    verify(documentFileService, never()).getFolderChildNodes(any(), anyInt(), anyInt(), anyLong());
    verify(documentFileService, never()).getFullTreeData(anyLong(), anyString(), any(), anyLong(), anyBoolean(), anyBoolean());
  }

  /**
   * An id-shaped folder id is listed with no lookup first: the check costs
   * nothing on the calls the tools make with the ids they returned. Mutant:
   * every folder id looked up.
   *
   * @throws Exception never
   */
  @Test
  public void aFolderListingGivenAnIdLooksNothingUpFirst() throws Exception {
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong())).thenReturn(List.of(folderNode(DOCUMENT_ID)));

    documentMcpTool.listFolderChildren(DOCUMENT_ID, null, null, null);

    verify(documentFileService, never()).getDocumentById(anyString(), anyString());
  }

  @Test
  public void getDocumentByIdWithBlankIdFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.getDocumentById("  "));
  }

  @Test
  public void getDocumentContentById() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));
    when(documentFileService.getFileTextContent(DOCUMENT_ID)).thenReturn(DocumentTextContent.of("Hello world",
                                                                                              DocumentTextContent.Status.INDEXED));

    assertEquals("Hello world", documentMcpTool.getDocumentContentById(DOCUMENT_ID));
  }

  @Test
  public void getDocumentContentByIdReturnsTheTextExtractedFromTheFile() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));
    when(documentFileService.getFileTextContent(DOCUMENT_ID)).thenReturn(DocumentTextContent.of("Freshly saved",
                                                                                              DocumentTextContent.Status.EXTRACTED));

    assertEquals("Freshly saved", documentMcpTool.getDocumentContentById(DOCUMENT_ID));
  }

  @Test
  public void getDocumentContentByIdChecksAccessBeforeReadingAnyText() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenThrow(new IllegalAccessException("denied"));

    assertThrows(IllegalAccessException.class, () -> documentMcpTool.getDocumentContentById(DOCUMENT_ID));
    verify(documentFileService, never()).getFileTextContent(anyString());
  }

  @Test
  public void getDocumentContentByIdStatesWhyThereIsNoText() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    assertNoTextMessage(DocumentTextContent.Status.UNSUPPORTED_FORMAT, "its format is not supported for text extraction.");
    assertNoTextMessage(DocumentTextContent.Status.NO_TEXT, "no text was found in the file");
    assertNoTextMessage(DocumentTextContent.Status.UNREADABLE, "the file could not be read.");
    assertNoTextMessage(DocumentTextContent.Status.NOT_A_FILE, "is not a file with a content, so it has no text.");
    assertNoTextMessage(DocumentTextContent.Status.BUSY, "too many documents are being read at the moment");
    assertNoTextMessage(DocumentTextContent.Status.TIMED_OUT, "reading the file took too long.");
  }

  @Test
  public void getDocumentContentByIdNeverClaimsTheFileIsBeingIndexed() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    for (DocumentTextContent.Status status : DocumentTextContent.Status.values()) {
      if (status == DocumentTextContent.Status.INDEXED || status == DocumentTextContent.Status.EXTRACTED) {
        continue;
      }
      when(documentFileService.getFileTextContent(DOCUMENT_ID)).thenReturn(DocumentTextContent.none(status));
      IllegalStateException e = assertThrows(IllegalStateException.class,
                                             () -> documentMcpTool.getDocumentContentById(DOCUMENT_ID));
      assertFalse(e.getMessage().toLowerCase().contains("index"));
      assertFalse(e.getMessage().toLowerCase().contains("try again"));
    }
  }

  @Test
  public void getDocumentContentByIdWithBlankTextRaisesRatherThanReturningNothing() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));
    when(documentFileService.getFileTextContent(DOCUMENT_ID)).thenReturn(null);

    IllegalStateException e = assertThrows(IllegalStateException.class,
                                           () -> documentMcpTool.getDocumentContentById(DOCUMENT_ID));
    assertTrue(e.getMessage().endsWith("the file could not be read."));
  }

  /**
   * Asserts the tool raises, for a document without text for the given reason,
   * an exception whose message names that reason.
   *
   * @param status why the document has no text
   * @param expected the part of the message stating that reason
   * @throws Exception when the call fails otherwise
   */
  private void assertNoTextMessage(DocumentTextContent.Status status, String expected) throws Exception {
    when(documentFileService.getFileTextContent(DOCUMENT_ID)).thenReturn(DocumentTextContent.none(status));
    IllegalStateException e = assertThrows(IllegalStateException.class,
                                           () -> documentMcpTool.getDocumentContentById(DOCUMENT_ID));
    assertTrue("'" + e.getMessage() + "' should state: " + expected, e.getMessage().contains(expected));
    assertTrue(e.getMessage().contains(DOCUMENT_ID));
  }

  @Test
  public void getDocumentTranscriptionById() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "audio/mp3"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");

    assertEquals("the transcription", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null));
  }

  /**
   * Asked with timestamps, a transcript with segments is given one segment per
   * line, each starting with its moment in minutes and seconds and in whole
   * seconds; past an hour the moment carries the hours.
   */
  @Test
  public void getDocumentTranscriptionByIdWithTimestampsGivesEachSegmentItsMoment() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "audio/mp3"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("Bonjour. Le pilote démarre.");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong())).thenReturn("""
        [{"start":0.1,"end":3.4,"text":"Bonjour."},{"start":754.6,"end":758,"text":" Le pilote démarre. "},\
        {"start":3725,"end":3730,"text":"Fin."}]""");

    assertEquals("[00:00 · 0s] Bonjour.\n[12:34 · 754s] Le pilote démarre.\n[1:02:05 · 3725s] Fin.",
                 documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, true));
  }

  /**
   * Segments with no text or no usable start are left out; when none is left,
   * the plain transcript is given.
   */
  @Test
  public void getDocumentTranscriptionByIdWithTimestampsSkipsUnusableSegments() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "audio/mp3"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong())).thenReturn("""
        [{"start":1,"text":"kept"},{"start":2,"text":"  "},{"text":"no start"},{"start":-1,"text":"negative"},\
        {"start":"x","text":"not a number"},42]""",
                                                                                               """
        [{"text":"no start"},{"start":2,"text":""}]""");

    assertEquals("[00:01 · 1s] kept", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, true));
    assertEquals("the transcription", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, true));
  }

  /**
   * Asked with timestamps, a transcript without segments, or with segments that
   * cannot be read, is given as without timestamps.
   */
  @Test
  public void getDocumentTranscriptionByIdWithTimestampsAndNoSegmentsGivesThePlainTranscript() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "audio/mp3"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong())).thenReturn(null, " ", "[]", "{not json");

    for (int i = 0; i < 4; i++) {
      assertEquals("the transcription", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, true));
    }
  }

  /**
   * Asked with timestamps, a transcript whose segments fail to be read from the
   * repository is given as without timestamps: the failure never takes the
   * transcript away.
   */
  @Test
  public void getDocumentTranscriptionByIdWithTimestampsWhenTheSegmentsReadFailsGivesThePlainTranscript() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "audio/mp3"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong())).thenThrow(new IllegalStateException("repository"));

    assertEquals("Expected a failure on the segments never to take the transcript away",
                 "the transcription",
                 documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, true));
  }

  /**
   * Without timestamps, a transcript whose segments do not tell who speaks, or
   * that has no segment, is given plain, and its speakers are never read.
   */
  @Test
  public void getDocumentTranscriptionByIdWithoutTimestampsNorSpeakersGivesThePlainTranscript() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "audio/mp3"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong()))
        .thenReturn("[{\"start\":0.2,\"end\":1,\"text\":\"Bonjour.\"},{\"start\":2,\"end\":3,\"text\":\" \",\"speaker\":\"1\"}]", null);

    assertEquals("the transcription", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, false));
    assertEquals("the transcription", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null));

    verify(documentFileService, never()).getTranscriptionSpeakers(anyString(), anyLong());
  }

  /**
   * Asked with timestamps, a transcript whose segments tell who speaks gives,
   * after its chapters, its speakers in the order they first speak with their
   * talk time, then each line with its moment and who said it: the person named
   * for the speaker, the guest's name, or Speaker N when nobody is named or the
   * person is gone. Two numbers named after the same person are one speaker
   * (EXO-92123).
   */
  @Test
  public void getDocumentTranscriptionByIdWithTimestampsGivesTheSpeakersThenEachLineItsSpeaker() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionChapters(eq(DOCUMENT_ID), anyLong()))
        .thenReturn("[{\"start\":0.0,\"index\":0,\"title\":\"Welcome\",\"summary\":\"Who is here.\"}]");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong())).thenReturn(SPEAKER_SEGMENTS);
    when(documentFileService.getTranscriptionSpeakers(eq(DOCUMENT_ID), anyLong()))
        .thenReturn(Map.of("1", "25", "2", "name:Jean-Luc", "4", "25", "5", "404"));
    mockFullName(25L, "Speakers Editor");

    assertEquals("""
        Chapters:
        - [00:00 · 0s] Welcome: Who is here.

        Speakers:
        - Speakers Editor (talk time 01:15)
        - Jean-Luc (talk time 00:20)
        - Speaker 3 (talk time 00:05)
        - Speaker 5 (talk time 00:01)

        Transcript:
        [00:00 · 0s] Speakers Editor: Bonjour.
        [00:10 · 10s] Speakers Editor: Le budget.
        [01:00 · 60s] Jean-Luc: Merci.
        [01:20 · 80s] Speaker 3: Une question.
        [01:25 · 85s] Applause.
        [01:30 · 90s] Speakers Editor: Fin.
        [02:30 · 150s] Speaker 5: Au revoir.""", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, true));
  }

  /**
   * Without timestamps, a transcript whose segments tell who speaks is given
   * one turn per line, Name: text, with no moment: the following segments of
   * one speaker make one turn (EXO-92123).
   */
  @Test
  public void getDocumentTranscriptionByIdWithoutTimestampsGivesOneTurnPerLine() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong())).thenReturn(SPEAKER_SEGMENTS);
    when(documentFileService.getTranscriptionSpeakers(eq(DOCUMENT_ID), anyLong()))
        .thenReturn(Map.of("1", "25", "2", "name:Jean-Luc", "4", "25"));
    mockFullName(25L, "Speakers Editor");

    assertEquals("""
        Speakers:
        - Speakers Editor (talk time 01:15)
        - Jean-Luc (talk time 00:20)
        - Speaker 3 (talk time 00:05)
        - Speaker 5 (talk time 00:01)

        Transcript:
        Speakers Editor: Bonjour. Le budget.
        Jean-Luc: Merci.
        Speaker 3: Une question.
        Applause.
        Speakers Editor: Fin.
        Speaker 5: Au revoir.""", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null));
  }

  /**
   * Speakers whose names cannot be read are given by their number: the
   * failure never takes the transcript away (EXO-92123).
   */
  @Test
  public void getDocumentTranscriptionByIdWhenTheSpeakersReadFailsGivesSpeakersByNumber() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong()))
        .thenReturn("[{\"start\":0,\"end\":2,\"text\":\"Bonjour.\",\"speaker\":\"1\"}]");
    when(documentFileService.getTranscriptionSpeakers(eq(DOCUMENT_ID), anyLong())).thenThrow(new IllegalStateException("repository"));

    assertEquals("""
        Speakers:
        - Speaker 1 (talk time 00:02)

        Transcript:
        Speaker 1: Bonjour.""", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, false));
  }

  /**
   * Two speaker numbers named after the same person who is gone, a deleted
   * identity still carrying its full name, are each a speaker of their own, by
   * their number, as the transcript's other readers show them, in the list as
   * in the lines and the turns; an identity that cannot be read gives its
   * speaker by its number (EXO-92123).
   */
  @Test
  public void getDocumentTranscriptionByIdGivesTheNumbersOfOneGonePersonByTheirNumber() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong())).thenReturn("""
        [{"start":0,"end":2,"text":"Bonjour.","speaker":"1"},{"start":2,"end":5,"text":"Encore moi.","speaker":"4"},\
        {"start":5,"end":6,"text":"Merci.","speaker":"2"}]""");
    when(documentFileService.getTranscriptionSpeakers(eq(DOCUMENT_ID), anyLong())).thenReturn(Map.of("1", "404", "4", "404", "2", "26"));
    mockFullName(404L, "Gone Person");
    when(identityManager.getIdentity(404L).isDeleted()).thenReturn(true);
    when(identityManager.getIdentity(26L)).thenThrow(new IllegalStateException("social"));

    assertEquals("""
        Speakers:
        - Speaker 1 (talk time 00:02)
        - Speaker 4 (talk time 00:03)
        - Speaker 2 (talk time 00:01)

        Transcript:
        [00:00 · 0s] Speaker 1: Bonjour.
        [00:02 · 2s] Speaker 4: Encore moi.
        [00:05 · 5s] Speaker 2: Merci.""", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, true));
    assertEquals("""
        Speakers:
        - Speaker 1 (talk time 00:02)
        - Speaker 4 (talk time 00:03)
        - Speaker 2 (talk time 00:01)

        Transcript:
        Speaker 1: Bonjour.
        Speaker 4: Encore moi.
        Speaker 2: Merci.""", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, false));
  }

  /**
   * A guest is known by its name, even a name that reads as a speaker's number:
   * two numbers named after that guest are one speaker (EXO-92123).
   */
  @Test
  public void getDocumentTranscriptionByIdGivesOneSpeakerToTheNumbersOfOneGuestNamedLikeANumber() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong()))
        .thenReturn("[{\"start\":0,\"end\":2,\"text\":\"Bonjour.\",\"speaker\":\"1\"},{\"start\":2,\"end\":5,\"text\":\"Encore moi.\",\"speaker\":\"3\"}]");
    when(documentFileService.getTranscriptionSpeakers(eq(DOCUMENT_ID), anyLong()))
        .thenReturn(Map.of("1", "name:Speaker 1", "3", "name:Speaker 1"));

    assertEquals("""
        Speakers:
        - Speaker 1 (talk time 00:05)

        Transcript:
        Speaker 1: Bonjour. Encore moi.""", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, false));
  }

  /**
   * A person who can be read is known by their name, even a name that reads as
   * a speaker's number: two numbers named after that person are one speaker
   * (EXO-92123).
   */
  @Test
  public void getDocumentTranscriptionByIdGivesOneSpeakerToTheNumbersOfOnePersonNamedLikeANumber() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong()))
        .thenReturn("[{\"start\":0,\"end\":2,\"text\":\"Bonjour.\",\"speaker\":\"1\"},{\"start\":2,\"end\":5,\"text\":\"Encore moi.\",\"speaker\":\"3\"}]");
    when(documentFileService.getTranscriptionSpeakers(eq(DOCUMENT_ID), anyLong()))
        .thenReturn(Map.of("1", "25", "3", "25"));
    mockFullName(25L, "Speaker 1");

    assertEquals("""
        Speakers:
        - Speaker 1 (talk time 00:05)

        Transcript:
        Speaker 1: Bonjour. Encore moi.""", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, false));
  }

  /**
   * Asked with timestamps, a transcript whose segments tell who speaks but
   * have no usable moment is given in turns, so that its lines still name who
   * said them (EXO-92123).
   */
  @Test
  public void getDocumentTranscriptionByIdWithTimestampsAndNoUsableMomentGivesTurns() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong()))
        .thenReturn("[{\"text\":\"Bonjour.\",\"speaker\":\"1\"},{\"start\":-1,\"text\":\"Merci.\",\"speaker\":\"2\"}]");

    assertEquals("""
        Speakers:
        - Speaker 1 (talk time 00:00)
        - Speaker 2 (talk time 00:00)

        Transcript:
        Speaker 1: Bonjour.
        Speaker 2: Merci.""", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, true));
  }

  /**
   * Gives the full name of a person from their identity id.
   *
   * @param identityId the person's identity id
   * @param fullName the person's full name
   */
  private void mockFullName(long identityId, String fullName) {
    org.exoplatform.social.core.identity.model.Identity identity =
                                                                Mockito.mock(org.exoplatform.social.core.identity.model.Identity.class);
    org.exoplatform.social.core.identity.model.Profile profile =
                                                              Mockito.mock(org.exoplatform.social.core.identity.model.Profile.class);
    when(identity.getProfile()).thenReturn(profile);
    when(profile.getFullName()).thenReturn(fullName);
    when(identityManager.getIdentity(identityId)).thenReturn(identity);
  }

  @Test
  public void toMomentWritesMinutesAndSecondsThenHours() {
    assertEquals("[00:00 · 0s]", DocumentMcpTool.toMoment(0));
    assertEquals("[00:59 · 59s]", DocumentMcpTool.toMoment(59));
    assertEquals("[59:59 · 3599s]", DocumentMcpTool.toMoment(3599));
    assertEquals("[1:00:00 · 3600s]", DocumentMcpTool.toMoment(3600));
    assertEquals("[10:00:01 · 36001s]", DocumentMcpTool.toMoment(36001));
  }

  /**
   * A transcript grouped into chapters is given after the list of its chapters,
   * each with the moment it starts, in the marker the assistant links from, its
   * title and its summary; a chapter with no title or no start is left out
   * (EXO-92122).
   */
  @Test
  public void getDocumentTranscriptionByIdStartsWithTheChapters() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");
    when(documentFileService.getTranscriptionChapters(eq(DOCUMENT_ID), anyLong()))
        .thenReturn("[{\"start\":0.0,\"index\":0,\"title\":\"Welcome\",\"summary\":\"Who is here.\"},"
            + "{\"start\":3725.6,\"index\":40,\"title\":\"Budget\",\"summary\":\"\"},"
            + "{\"index\":41,\"title\":\"No start\"},{\"start\":3800.0,\"title\":\" \"}]");

    assertEquals("""
        Chapters:
        - [00:00 · 0s] Welcome: Who is here.
        - [1:02:05 · 3725s] Budget

        Transcript:
        the transcription""", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null));
  }

  /**
   * Asked with timestamps, a transcript grouped into chapters gives its chapters,
   * then its segments, each starting with its moment (EXO-92112, EXO-92122).
   */
  @Test
  public void getDocumentTranscriptionByIdWithTimestampsGivesTheChaptersThenTheTimedSegments() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("Bonjour. Le budget.");
    when(documentFileService.getTranscriptionChapters(eq(DOCUMENT_ID), anyLong()))
        .thenReturn("[{\"start\":0.0,\"index\":0,\"title\":\"Welcome\",\"summary\":\"Who is here.\"}]");
    when(documentFileService.getTranscriptionSegments(eq(DOCUMENT_ID), anyLong()))
        .thenReturn("[{\"start\":0.2,\"end\":1,\"text\":\"Bonjour.\"},{\"start\":65.9,\"end\":70,\"text\":\"Le budget.\"}]");

    assertEquals("""
        Chapters:
        - [00:00 · 0s] Welcome: Who is here.

        Transcript:
        [00:00 · 0s] Bonjour.
        [01:05 · 65s] Le budget.""", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, true));
  }

  /**
   * Chapters that cannot be read, that hold no usable chapter, or whose read
   * fails, leave the transcript alone (EXO-92122).
   */
  @Test
  public void getDocumentTranscriptionByIdIgnoresUnreadableChapters() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn("the transcription");

    when(documentFileService.getTranscriptionChapters(eq(DOCUMENT_ID), anyLong())).thenReturn("not json");
    assertEquals("the transcription", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null));

    when(documentFileService.getTranscriptionChapters(eq(DOCUMENT_ID), anyLong())).thenReturn("[{\"summary\":\"untitled\"}]");
    assertEquals("the transcription", documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null));

    when(documentFileService.getTranscriptionChapters(eq(DOCUMENT_ID), anyLong())).thenThrow(new IllegalStateException("repository"));
    assertEquals("Expected a failure on the chapters never to take the transcript away",
                 "the transcription",
                 documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null));
  }

  @Test
  public void getDocumentTranscriptionByIdWhenPendingFails() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getAudioTranscription(eq(DOCUMENT_ID), anyLong())).thenReturn(null);

    assertThrows(IllegalStateException.class, () -> documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null));
  }

  @Test
  public void getDocumentTranscriptionByIdTellsAQueuedOrRunningTranscription() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getTranscriptionState(eq(DOCUMENT_ID), anyLong())).thenReturn(TranscriptionState.builder()
                                                                                                   .status(TranscriptionStatus.QUEUED)
                                                                                                   .updated(System.currentTimeMillis())
                                                                                                   .build(),
                                                                                         TranscriptionState.builder()
                                                                                                   .status(TranscriptionStatus.PROCESSING)
                                                                                                   .progress("3/9")
                                                                                                   .updated(System.currentTimeMillis())
                                                                                                   .build());

    assertTrue(assertThrows(IllegalStateException.class,
                            () -> documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null)).getMessage().contains("queued"));
    String running = assertThrows(IllegalStateException.class, () -> documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null)).getMessage();
    assertTrue(running, running.contains("in progress (3/9 pieces transcribed)"));
  }

  @Test
  public void getDocumentTranscriptionByIdTellsARunLostLongAgoAsStopped() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getTranscriptionState(eq(DOCUMENT_ID), anyLong())).thenReturn(TranscriptionState.builder()
                                                                                                   .status(TranscriptionStatus.PROCESSING)
                                                                                                   .progress("3/9")
                                                                                                   .updated(System.currentTimeMillis()
                                                                                                       - TranscriptionState.STALE_MILLIS
                                                                                                       - 1000)
                                                                                                   .build());

    String stopped = assertThrows(IllegalStateException.class, () -> documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null)).getMessage();

    assertTrue(stopped, stopped.contains("stopped without finishing"));
    assertFalse("Expected a lost run never told as in progress", stopped.contains("in progress"));
  }

  @Test
  public void getDocumentTranscriptionByIdTellsAFileQueuedForLongAsStillQueued() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getTranscriptionState(eq(DOCUMENT_ID), anyLong())).thenReturn(TranscriptionState.builder()
                                                                                                   .status(TranscriptionStatus.QUEUED)
                                                                                                   .updated(System.currentTimeMillis()
                                                                                                       - TranscriptionState.STALE_MILLIS
                                                                                                       - 1000)
                                                                                                   .build());

    String queued = assertThrows(IllegalStateException.class, () -> documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null)).getMessage();

    assertTrue("Expected a file waiting behind other runs told queued, not stopped: " + queued, queued.contains("queued"));
  }

  @Test
  public void getDocumentTranscriptionByIdTellsAFailedAttemptAsScheduledAgain() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getTranscriptionState(eq(DOCUMENT_ID), anyLong())).thenReturn(TranscriptionState.builder()
                                                                                                   .status(TranscriptionStatus.QUEUED)
                                                                                                   .error("provider.timeout")
                                                                                                   .updated(System.currentTimeMillis())
                                                                                                   .build());

    String retried = assertThrows(IllegalStateException.class, () -> documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null)).getMessage();

    assertTrue(retried, retried.contains("failed (the transcription service did not answer in time), and a new attempt is scheduled"));
    assertFalse("Expected a pending retry never told as failed for good", retried.contains("Tell the user it failed"));
  }

  @Test
  public void getDocumentTranscriptionByIdTellsAFailedTranscriptionAndWhy() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "video/mp4"));
    when(documentFileService.getTranscriptionState(eq(DOCUMENT_ID), anyLong())).thenReturn(TranscriptionState.builder()
                                                                                                   .status(TranscriptionStatus.FAILED)
                                                                                                   .error("ffmpeg.unavailable")
                                                                                                   .build());

    String failed = assertThrows(IllegalStateException.class, () -> documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null)).getMessage();

    assertTrue(failed, failed.contains("failed: the server has no tool to convert this recording, which its format or its size needs"));
    assertFalse("Expected a failed transcription never told as not ready yet", failed.contains("try again later"));
  }

  @Test
  public void getDocumentTranscriptionByIdTellsADisabledTranscriptionAsSwitchedOffOrUnavailable() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "audio/ogg"));
    when(documentFileService.getTranscriptionState(eq(DOCUMENT_ID), anyLong())).thenReturn(TranscriptionState.builder()
                                                                                                   .status(TranscriptionStatus.FAILED)
                                                                                                   .error("transcription.disabled")
                                                                                                   .build());

    String failed = assertThrows(IllegalStateException.class, () -> documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null)).getMessage();

    assertTrue(failed, failed.contains("transcription is switched off, or its transcription assistant is not available"));
  }

  @Test
  public void getDocumentTranscriptionByIdTellsATranscriptWithNoSpeech() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "audio/ogg"));
    when(documentFileService.getTranscriptionState(eq(DOCUMENT_ID), anyLong())).thenReturn(TranscriptionState.builder()
                                                                                                   .status(TranscriptionStatus.DONE)
                                                                                                   .build());

    assertTrue(assertThrows(IllegalStateException.class,
                            () -> documentMcpTool.getDocumentTranscriptionById(DOCUMENT_ID, null)).getMessage().contains("no speech"));
  }

  @Test
  public void getDocumentsByFolderId() throws Exception {
    List<AbstractNode> items = List.of(fileNode(DOCUMENT_ID, "application/pdf"), folderNode(FOLDER_ID));
    Mockito.<List<? extends AbstractNode>>when(documentFileService.getDocumentItems(any(), any(), anyInt(), anyInt(), anyLong(), anyBoolean()))
           .thenReturn(items);

    List<DocumentModel> models = documentMcpTool.getDocumentsByFolderId(FOLDER_ID, null, null, null, null);

    assertNotNull(models);
    assertEquals(2, models.size());
  }

  /**
   * A negative limit lists nothing and reads nothing, as list_folder_children
   * does: given to the storage, it would read every child of the folder.
   * Mutant: the clamp dropped.
   *
   * @throws Exception never
   */
  /**
   * A limit above the page bound reads at most that bound, on both folder
   * listings. Mutant: the bound dropped from either clamp.
   *
   * @throws Exception never
   */
  @Test
  public void folderListingsReadAtMostOneHundredChildren() throws Exception {
    documentMcpTool.listFolderChildren(FOLDER_ID, 0, 5000, null);
    documentMcpTool.getDocumentsByFolderId(FOLDER_ID, null, null, 0, 5000);

    verify(documentFileService).getFolderChildNodes(any(), eq(0), eq(DocumentMcpTool.MAX_PAGE_SIZE), anyLong());
    verify(documentFileService).getDocumentItems(any(), any(), eq(0), eq(DocumentMcpTool.MAX_PAGE_SIZE), anyLong(), anyBoolean());
  }

  @Test
  public void getDocumentsByFolderIdWithANegativeLimitListsNothing() throws Exception {
    assertEquals(List.of(), documentMcpTool.getDocumentsByFolderId(FOLDER_ID, null, null, null, -1));

    verify(documentFileService, never()).getDocumentItems(any(), any(), anyInt(), anyInt(), anyLong(), anyBoolean());
  }

  @Test
  public void getDocumentsByFolderIdFilesOnlyExcludesFolders() throws Exception {
    List<AbstractNode> items = List.of(fileNode(DOCUMENT_ID, "application/pdf"), folderNode(FOLDER_ID));
    Mockito.<List<? extends AbstractNode>>when(documentFileService.getDocumentItems(any(), any(), anyInt(), anyInt(), anyLong(), anyBoolean()))
           .thenReturn(items);

    List<DocumentModel> models = documentMcpTool.getDocumentsByFolderId(FOLDER_ID, Boolean.TRUE, null, null, null);

    // files_only=true must keep only the file, dropping the folder.
    assertEquals(1, models.size());
    assertEquals(DOCUMENT_ID, models.get(0).getId());
  }

  @Test
  public void getDocumentsByFolderIdFoldersOnlyExcludesFiles() throws Exception {
    List<AbstractNode> items = List.of(fileNode(DOCUMENT_ID, "application/pdf"), folderNode(FOLDER_ID));
    Mockito.<List<? extends AbstractNode>>when(documentFileService.getDocumentItems(any(), any(), anyInt(), anyInt(), anyLong(), anyBoolean()))
           .thenReturn(items);

    List<DocumentModel> models = documentMcpTool.getDocumentsByFolderId(FOLDER_ID, null, Boolean.TRUE, null, null);

    // folders_only=true must keep only the folder, dropping the file.
    assertEquals(1, models.size());
    assertEquals(FOLDER_ID, models.get(0).getId());
  }

  @Test
  public void searchDocuments() throws Exception {
    when(documentFileService.search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class),
                                    eq(currentIdentity),
                                    anyInt(),
                                    anyInt())).thenReturn(List.of(fileNode(DOCUMENT_ID, "application/pdf")));

    List<DocumentModel> models = documentMcpTool.searchDocuments("report", null, null, null, null, null, null, null, null);

    assertNotNull(models);
    assertEquals(1, models.size());
    assertEquals(DOCUMENT_ID, models.get(0).getId());
  }

  @Test
  public void searchDocumentsWithUnknownSpaceFails() {
    when(spaceService.getSpaceById(String.valueOf(SPACE_ID))).thenReturn(null);

    assertThrows(ObjectNotFoundException.class,
                 () -> documentMcpTool.searchDocuments("report", null, SPACE_ID, null, null, null, null, null, null));
  }

  @Test
  public void searchDocumentsInSpaceNotViewableFails() {
    Space space = new Space();
    space.setId(String.valueOf(SPACE_ID));
    space.setPrettyName("engineering");
    when(spaceService.getSpaceById(String.valueOf(SPACE_ID))).thenReturn(space);
    when(spaceService.canViewSpace(eq(space), eq(USERNAME))).thenReturn(false);

    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.searchDocuments("report", null, SPACE_ID, null, null, null, null, null, null));
  }

  /**
   * A name is looked up by the name lookup, never by the search index, which
   * holds files only, and each match says its drive and its folder. Kills the
   * mutant that ignores the name when no query is given.
   */
  @Test
  public void searchDocumentsByNameListsEachMatchWithItsDriveAndFolder() throws Exception {
    FolderNode spaceFolder = folderNode(FOLDER_ID);
    spaceFolder.setName("workflow");
    FolderNode personalFolder = folderNode("e958c8b2");
    personalFolder.setName("Workflow");
    when(documentFileService.findDocumentsByName("workflow", null, USER_IDENTITY_ID, DocumentMcpTool.MAX_NAME_MATCHES))
        .thenReturn(List.of(new DocumentNameMatch(spaceFolder, 200L, "/"),
                            new DocumentNameMatch(personalFolder, USER_IDENTITY_ID, "/projects")));
    org.exoplatform.social.core.identity.model.Identity spaceIdentity =
                                                                      new org.exoplatform.social.core.identity.model.Identity("space",
                                                                                                                              "f2_support");
    spaceIdentity.setId("200");
    when(identityManager.getIdentity("200")).thenReturn(spaceIdentity);
    org.exoplatform.social.core.identity.model.Identity userIdentity =
                                                                     new org.exoplatform.social.core.identity.model.Identity("organization",
                                                                                                                             USERNAME);
    userIdentity.setId(String.valueOf(USER_IDENTITY_ID));
    when(identityManager.getIdentity(String.valueOf(USER_IDENTITY_ID))).thenReturn(userIdentity);
    Space space = new Space();
    space.setDisplayName("F2 Support");
    when(spaceService.getSpaceByPrettyName("f2_support")).thenReturn(space);

    List<DocumentModel> models = documentMcpTool.searchDocuments(null, " workflow ", null, null, null, null, null, null, null);

    assertEquals(2, models.size());
    assertEquals(FOLDER_ID, models.get(0).getId());
    assertEquals("F2 Support", models.get(0).getSpaceName());
    assertEquals("/", models.get(0).getFolderPath());
    assertEquals(DocumentMcpTool.TYPE_FOLDER, models.get(0).getType());
    assertEquals(DocumentMcpTool.PERSONAL_DRIVE, models.get(1).getSpaceName());
    assertEquals("/projects", models.get(1).getFolderPath());
    verify(documentFileService, never()).search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class),
                                                any(),
                                                anyInt(),
                                                anyInt());
  }

  /**
   * A file found by its name says it is a file, as a type rather than an
   * is_* flag, which an assistant's data digest leaves out. Mutant: the type
   * left unset.
   */
  @Test
  public void searchDocumentsByNameTellsAFileIsNoFolder() throws Exception {
    when(documentFileService.findDocumentsByName("zz-8416-form.pdf", null, USER_IDENTITY_ID, DocumentMcpTool.MAX_NAME_MATCHES))
        .thenReturn(List.of(new DocumentNameMatch(fileNode(DOCUMENT_ID, "application/pdf"), 200L, "/workflow/12")));

    List<DocumentModel> models = documentMcpTool.searchDocuments(null, "zz-8416-form.pdf", null, null, null, null, null, null, null);

    assertEquals(1, models.size());
    assertEquals(DocumentMcpTool.TYPE_FILE, models.get(0).getType());
    assertEquals("/workflow/12", models.get(0).getFolderPath());
    verify(documentFileService, never()).search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class),
                                                any(),
                                                anyInt(),
                                                anyInt());
  }

  /**
   * A name no file or folder carries exactly falls back to the text search
   * for that name without its extension, in the same space, through the
   * same search and with the same cap, its hits returned as files. Whether
   * the index matches « zz-8416-form » against « zz-8416-form - Root Root -
   * 20261123.pdf » is the engine's, not checked here. The search reads as
   * the user, as a query does. Mutants: another identity passed;
   * the fallback removed; the extension kept; the space dropped; the cap
   * dropped.
   */
  @Test
  public void searchDocumentsByNameFallsBackToTheTextSearchWhenNoNameMatches() throws Exception {
    Space space = new Space();
    space.setId(String.valueOf(SPACE_ID));
    space.setPrettyName("f2_support");
    when(spaceService.getSpaceById(String.valueOf(SPACE_ID))).thenReturn(space);
    when(spaceService.canViewSpace(eq(space), eq(USERNAME))).thenReturn(true);
    org.exoplatform.social.core.identity.model.Identity spaceIdentity =
                                                                      new org.exoplatform.social.core.identity.model.Identity("space",
                                                                                                                              "f2_support");
    spaceIdentity.setId("200");
    when(identityManager.getOrCreateSpaceIdentity("f2_support")).thenReturn(spaceIdentity);
    when(documentFileService.findDocumentsByName("zz-8416-form.pdf", 200L, USER_IDENTITY_ID, 5)).thenReturn(List.of());
    when(documentFileService.search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class), any(), anyInt(), anyInt()))
        .thenReturn(List.of(fileNodeNamed(DOCUMENT_ID, "zz-8416-form - Root Root - 20261123.pdf")));

    List<DocumentModel> models = documentMcpTool.searchDocuments(null, "zz-8416-form.pdf", SPACE_ID, null, null, null, 5, null, null);

    ArgumentCaptor<org.exoplatform.documents.model.DocumentTimelineFilter> filter =
                                                                                ArgumentCaptor.forClass(org.exoplatform.documents.model.DocumentTimelineFilter.class);
    verify(documentFileService).search(filter.capture(), eq(currentIdentity), eq(0), eq(5));
    assertEquals("zz-8416-form", filter.getValue().getQuery());
    assertEquals(Long.valueOf(200L), filter.getValue().getOwnerId());
    assertEquals(1, models.size());
    assertEquals(DOCUMENT_ID, models.get(0).getId());
    assertEquals(DocumentMcpTool.TYPE_FILE, models.get(0).getType());
  }

  /**
   * A name no file carries and no title holds, « Contract QA-92501 », is
   * looked up in the other add-ons' data about files (EXO-95443): the file a
   * form of that name is filled in on comes back as a file, with what the
   * name matched and the values the form holds for it, read back with the
   * user's own rights. The contributor is asked as the user, with the trimmed
   * name, no space and the cap. Mutants: the contributors not asked; the hit
   * not read back as the user; matched_by or matched_values dropped; another
   * identity or name passed.
   *
   * @throws Exception never
   */
  @Test
  public void searchDocumentsByNameLooksANameNoFileCarriesUpInOtherData() throws Exception {
    when(documentFileService.findDocumentsByName("Contract QA-92501", null, USER_IDENTITY_ID, 5)).thenReturn(List.of());
    when(documentFileService.search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class), any(), anyInt(), anyInt()))
        .thenReturn(List.of());
    Map<String, String> values = new java.util.LinkedHashMap<>();
    values.put("Client", "Ville de Villejuif");
    values.put("Reviewer", "Argondicco");
    DocumentNameLookupPlugin plugin = Mockito.mock(DocumentNameLookupPlugin.class);
    when(plugin.findByName(any())).thenReturn(List.of(new DocumentNameLookupHit(DOCUMENT_ID, "form QA-92501 Contract", values)));
    nameLookupPlugins.add(plugin);
    when(documentFileService.describeForIndex(any())).thenReturn(Map.of(DOCUMENT_ID, indexInfo(DOCUMENT_ID, 0L)));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNodeNamed(DOCUMENT_ID, "qa-92501-root.txt"));

    List<DocumentModel> models = documentMcpTool.searchDocuments(null, " Contract QA-92501 ", null, null, null, null, 5, null, null);

    assertEquals(1, models.size());
    assertEquals(DOCUMENT_ID, models.get(0).getId());
    assertEquals(DocumentMcpTool.TYPE_FILE, models.get(0).getType());
    assertEquals("form QA-92501 Contract", models.get(0).getMatchedBy());
    assertEquals(values, models.get(0).getMatchedValues());
    ArgumentCaptor<DocumentNameLookupRequest> request = ArgumentCaptor.forClass(DocumentNameLookupRequest.class);
    verify(plugin).findByName(request.capture());
    assertEquals(currentIdentity, request.getValue().viewer());
    assertEquals("Contract QA-92501", request.getValue().name());
    assertNull(request.getValue().spaceId());
    assertEquals(5, request.getValue().limit());
    assertEquals(Locale.ENGLISH, request.getValue().locale());
    verify(documentFileService).getDocumentById(DOCUMENT_ID, USERNAME);
  }

  /**
   * A contributor never decides what the user sees (EXO-95443): of the ids
   * it names, only a file the user may read, out of the trash and in the
   * space searched comes back. An id the user may not read, one no node
   * carries, a file in the trash (which the index description leaves out),
   * a file of another space and a folder are dropped, and the cap, here one
   * file, counts only the files kept, so that five dropped ids ahead of the
   * readable one never take its place. Mutants: the read-back
   * as the user removed; the trash left in; the space not compared; a folder
   * kept; the cap applied before the filters.
   *
   * @throws Exception never
   */
  @Test
  public void searchDocumentsByNameKeepsOnlyTheContributedFilesTheUserMayRead() throws Exception {
    Space space = new Space();
    space.setId(String.valueOf(SPACE_ID));
    space.setPrettyName("f2_support");
    when(spaceService.getSpaceById(String.valueOf(SPACE_ID))).thenReturn(space);
    when(spaceService.canViewSpace(eq(space), eq(USERNAME))).thenReturn(true);
    org.exoplatform.social.core.identity.model.Identity spaceIdentity =
                                                                      new org.exoplatform.social.core.identity.model.Identity("space",
                                                                                                                              "f2_support");
    spaceIdentity.setId("200");
    when(identityManager.getOrCreateSpaceIdentity("f2_support")).thenReturn(spaceIdentity);
    when(documentFileService.findDocumentsByName("Contract QA-92501", 200L, USER_IDENTITY_ID, 1)).thenReturn(List.of());
    when(documentFileService.search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class), any(), anyInt(), anyInt()))
        .thenReturn(List.of());
    String unreadable = "aa0688cd7f00010134384ab7e1b15a41";
    String missing = "aa0688cd7f00010134384ab7e1b15a42";
    String trashed = "aa0688cd7f00010134384ab7e1b15a43";
    String otherSpace = "aa0688cd7f00010134384ab7e1b15a44";
    String folder = "aa0688cd7f00010134384ab7e1b15a45";
    DocumentNameLookupPlugin plugin = Mockito.mock(DocumentNameLookupPlugin.class);
    when(plugin.findByName(any())).thenReturn(List.of(hit(unreadable),
                                                      hit(missing),
                                                      hit(trashed),
                                                      hit(otherSpace),
                                                      hit(folder),
                                                      hit(DOCUMENT_ID)));
    nameLookupPlugins.add(plugin);
    Map<String, DocumentIndexInfo> described = new HashMap<>();
    for (String id : List.of(unreadable, missing, folder, DOCUMENT_ID)) {
      described.put(id, indexInfo(id, SPACE_ID));
    }
    described.put(otherSpace, indexInfo(otherSpace, SPACE_ID + 1));
    when(documentFileService.describeForIndex(any())).thenReturn(described);
    when(documentFileService.getDocumentById(unreadable, USERNAME)).thenThrow(new IllegalAccessException("no"));
    when(documentFileService.getDocumentById(missing, USERNAME)).thenThrow(new ObjectNotFoundException("gone"));
    lenient().when(documentFileService.getDocumentById(trashed, USERNAME)).thenReturn(fileNodeNamed(trashed, "trashed.txt"));
    lenient().when(documentFileService.getDocumentById(otherSpace, USERNAME)).thenReturn(fileNodeNamed(otherSpace, "other.txt"));
    when(documentFileService.getDocumentById(folder, USERNAME)).thenReturn(folderNode(folder));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNodeNamed(DOCUMENT_ID, "qa-92501-root.txt"));

    List<DocumentModel> models = documentMcpTool.searchDocuments(null, "Contract QA-92501", SPACE_ID, null, null, null, 1, null, null);

    assertEquals(List.of(DOCUMENT_ID), models.stream().map(DocumentModel::getId).toList());
    ArgumentCaptor<DocumentNameLookupRequest> request = ArgumentCaptor.forClass(DocumentNameLookupRequest.class);
    verify(plugin).findByName(request.capture());
    assertEquals(Long.valueOf(SPACE_ID), request.getValue().spaceId());
  }

  /**
   * The other add-ons are asked only when the name lookup and the title
   * search both found nothing; a failing contributor is skipped, a null
   * answer and a blank id are ignored, an id named twice comes back once, and
   * the hits stop at the cap, the ids read at MAX_CONTRIBUTED_IDS (EXO-95443).
   * Mutants: the contributors asked after a hit; the failure propagated; the
   * duplicate kept; the cap dropped; the described ids unbounded.
   *
   * @throws Exception never
   */
  @Test
  public void searchDocumentsByNameAsksOtherDataOnlyWhenNothingElseFoundAndBoundsIt() throws Exception {
    DocumentNameLookupPlugin failing = Mockito.mock(DocumentNameLookupPlugin.class);
    when(failing.findByName(any())).thenThrow(new IllegalStateException("down"));
    DocumentNameLookupPlugin silent = Mockito.mock(DocumentNameLookupPlugin.class);
    when(silent.findByName(any())).thenReturn(null);
    String second = "aa0688cd7f00010134384ab7e1b15a46";
    String third = "aa0688cd7f00010134384ab7e1b15a47";
    DocumentNameLookupPlugin answering = Mockito.mock(DocumentNameLookupPlugin.class);
    when(answering.findByName(any())).thenReturn(java.util.Arrays.asList(null,
                                                                         new DocumentNameLookupHit(" ", "form X", Map.of()),
                                                                         hit(DOCUMENT_ID),
                                                                         hit(DOCUMENT_ID),
                                                                         hit(second),
                                                                         hit(third)));
    nameLookupPlugins.addAll(List.of(failing, silent, answering));
    when(documentFileService.findDocumentsByName("Contract QA-92501", null, USER_IDENTITY_ID, 2)).thenReturn(List.of());
    when(documentFileService.findDocumentsByName("titled", null, USER_IDENTITY_ID, 2)).thenReturn(List.of());
    when(documentFileService.search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class), any(), anyInt(), anyInt()))
        .thenAnswer(invocation -> "titled".equals(((org.exoplatform.documents.model.DocumentTimelineFilter) invocation.getArgument(0)).getQuery())
            ? List.of(fileNodeNamed(DOCUMENT_ID, "titled.txt"))
            : List.of());
    when(documentFileService.describeForIndex(any())).thenAnswer(invocation -> {
      Map<String, DocumentIndexInfo> described = new HashMap<>();
      for (Object id : (java.util.Collection<?>) invocation.getArgument(0)) {
        described.put((String) id, indexInfo((String) id, 0L));
      }
      return described;
    });
    when(documentFileService.getDocumentById(any(), eq(USERNAME))).thenAnswer(invocation -> fileNodeNamed(invocation.getArgument(0), "f.txt"));

    List<DocumentModel> titled = documentMcpTool.searchDocuments(null, "titled", null, null, null, null, 2, null, null);
    assertEquals(1, titled.size());
    assertNull(titled.get(0).getMatchedBy());
    verify(answering, never()).findByName(any());

    List<DocumentModel> models = documentMcpTool.searchDocuments(null, "Contract QA-92501", null, null, null, null, 2, null, null);

    assertEquals(List.of(DOCUMENT_ID, second), models.stream().map(DocumentModel::getId).toList());
    List<DocumentNameLookupHit> many = new java.util.ArrayList<>();
    for (int index = 0; index < DocumentMcpTool.MAX_CONTRIBUTED_IDS + 20; index++) {
      many.add(hit(String.format("bb0688cd7f00010134384ab7e1b1%04d", index)));
    }
    when(answering.findByName(any())).thenReturn(many);
    ArgumentCaptor<java.util.Collection<String>> described = ArgumentCaptor.forClass(java.util.Collection.class);
    documentMcpTool.searchDocuments(null, "Contract QA-92501", null, null, null, null, 2, null, null);
    verify(documentFileService, org.mockito.Mockito.atLeastOnce()).describeForIndex(described.capture());
    assertEquals(DocumentMcpTool.MAX_CONTRIBUTED_IDS, described.getValue().size());
  }

  /**
   * @param fileId a node id
   * @return a contributed hit for it
   */
  private static DocumentNameLookupHit hit(String fileId) {
    return new DocumentNameLookupHit(fileId, "form QA-92501 Contract", Map.of("Client", "Ville de Villejuif"));
  }

  /**
   * @param id a file id
   * @param spaceId the space whose library holds it, 0 for none
   * @return its index description
   */
  private static DocumentIndexInfo indexInfo(String id, long spaceId) {
    return new DocumentIndexInfo(id, "f.txt", USERNAME, USERNAME, 0L, 0L, null, null, spaceId, List.of(), List.of());
  }

  /**
   * A name's extension is dropped for the text search, but a name made of an
   * extension alone, or with none, is searched as it is.
   */
  @Test
  public void aNameIsSearchedAsTextWithoutItsExtension() {
    assertEquals("zz-8416-form", DocumentMcpTool.withoutExtension("zz-8416-form.pdf"));
    assertEquals("report v1", DocumentMcpTool.withoutExtension("report v1.2"));
    assertEquals("workflow", DocumentMcpTool.withoutExtension("workflow"));
    assertEquals(".pdf", DocumentMcpTool.withoutExtension(".pdf"));
  }

  /**
   * The fallback's text drops the double quotes and backslashes a title
   * search does not take, and a name left empty searches nothing. Mutant:
   * the quotes kept.
   */
  @Test
  public void aNameSearchedAsTextLosesItsQuotesAndBackslashes() throws Exception {
    assertEquals("Rapport Q3", DocumentMcpTool.toTitleSearch("Rapport \"Q3\".docx"));
    assertEquals("a b", DocumentMcpTool.toTitleSearch("a\\b.txt"));
    assertEquals("", DocumentMcpTool.toTitleSearch("\"\".pdf"));

    assertTrue(documentMcpTool.searchDocuments(null, "\"\".pdf", null, null, null, null, null, null, null).isEmpty());
    verify(documentFileService, never()).search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class),
                                                any(),
                                                anyInt(),
                                                anyInt());
  }

  /**
   * The number of matches is capped at {@link DocumentMcpTool#MAX_NAME_MATCHES}
   * whatever limit is asked, and a smaller limit is kept.
   */
  @Test
  public void searchDocumentsByNameCapsTheMatches() throws Exception {
    documentMcpTool.searchDocuments(null, "workflow", null, null, null, null, 500, null, null);
    documentMcpTool.searchDocuments(null, "workflow", null, null, null, null, 5, null, null);

    verify(documentFileService).findDocumentsByName("workflow", null, USER_IDENTITY_ID, DocumentMcpTool.MAX_NAME_MATCHES);
    verify(documentFileService).findDocumentsByName("workflow", null, USER_IDENTITY_ID, 5);
  }

  /**
   * A name with a space searches that space's drive only, once the user may
   * view the space.
   */
  @Test
  public void searchDocumentsByNameInASpaceSearchesItsDriveOnly() throws Exception {
    Space space = new Space();
    space.setId(String.valueOf(SPACE_ID));
    space.setPrettyName("f2_support");
    when(spaceService.getSpaceById(String.valueOf(SPACE_ID))).thenReturn(space);
    when(spaceService.canViewSpace(eq(space), eq(USERNAME))).thenReturn(true);
    org.exoplatform.social.core.identity.model.Identity spaceIdentity =
                                                                      new org.exoplatform.social.core.identity.model.Identity("space",
                                                                                                                              "f2_support");
    spaceIdentity.setId("200");
    when(identityManager.getOrCreateSpaceIdentity("f2_support")).thenReturn(spaceIdentity);

    documentMcpTool.searchDocuments(null, "workflow", SPACE_ID, null, null, null, null, null, null);

    verify(documentFileService).findDocumentsByName("workflow", 200L, USER_IDENTITY_ID, DocumentMcpTool.MAX_NAME_MATCHES);
  }

  /**
   * A name in a space the user can't view is refused before any lookup.
   */
  @Test
  public void searchDocumentsByNameInASpaceNotViewableFails() throws Exception {
    Space space = new Space();
    space.setId(String.valueOf(SPACE_ID));
    space.setPrettyName("engineering");
    when(spaceService.getSpaceById(String.valueOf(SPACE_ID))).thenReturn(space);
    when(spaceService.canViewSpace(eq(space), eq(USERNAME))).thenReturn(false);

    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.searchDocuments(null, "workflow", SPACE_ID, null, null, null, null, null, null));
    verify(documentFileService, never()).findDocumentsByName(anyString(), any(), anyLong(), anyInt());
  }

  /**
   * A name combined with another kind of search is refused, saying what it
   * combines with and what to send instead; with a date, the refusal names
   * the second call that lists what changed in the found folder, once no
   * other argument is refused. Mutants: the date refused with the generic
   * message; the date checked before the other arguments.
   */
  @Test
  public void searchDocumentsByNameWithAnotherSearchFails() throws Exception {
    IllegalArgumentException withQuery =
                                       assertThrows(IllegalArgumentException.class,
                                                    () -> documentMcpTool.searchDocuments("report", "workflow", null, null, null, null, null, null, null));
    assertEquals(DocumentMcpTool.MSG_NAME_ALONE, withQuery.getMessage());
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.searchDocuments(null, "workflow", null, null, FOLDER_ID, null, null, null, null));
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.searchDocuments(null, "workflow", null, null, null, 20, null, null, null));
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.searchDocuments(null, "workflow", null, null, null, null, null, true, null));
    IllegalArgumentException withDate =
                                      assertThrows(IllegalArgumentException.class,
                                                   () -> documentMcpTool.searchDocuments(null, "workflow", null, null, null, null, null, null, "2026-11-23"));
    assertEquals(DocumentMcpTool.MSG_NAME_THEN_CHANGES, withDate.getMessage());
    assertTrue(withDate.getMessage(), withDate.getMessage().contains("document_id as parent_folder_id and with updated_since"));
    assertTrue(DocumentMcpTool.MSG_NAME_ALONE, DocumentMcpTool.MSG_NAME_ALONE.contains("pass query without name"));
    IllegalArgumentException withQueryAndDate =
                                              assertThrows(IllegalArgumentException.class,
                                                           () -> documentMcpTool.searchDocuments("report", "workflow", null, null, null, null, null, null, "2026-11-23"));
    assertEquals(DocumentMcpTool.MSG_NAME_ALONE, withQueryAndDate.getMessage());
    verify(documentFileService, never()).findDocumentsByName(anyString(), any(), anyLong(), anyInt());
  }

  @Test
  public void updateDocumentDescription() throws Exception {
    when(documentFileService.getRootFolderOwnerId(DOCUMENT_ID)).thenReturn(55L);

    documentMcpTool.updateDocumentDescription(DOCUMENT_ID, "<p>new</p>");

    verify(documentFileService).updateDocumentDescription(eq(55L), eq(DOCUMENT_ID), eq("<p>new</p>"), eq(USER_IDENTITY_ID));
  }

  @Test
  public void attachDocumentToContent() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));

    documentMcpTool.attachDocumentToContent(DOCUMENT_ID, "activity", 77L);

    verify(attachmentService).linkAttachmentToEntity(eq(USER_IDENTITY_ID), eq(77L), eq("activity"), eq(DOCUMENT_ID));
  }

  @Test
  public void attachDocumentToContentBlankIdFails() {
    // The nit: attach must apply the same id validation every sibling method does,
    // so a blank id fails cleanly before reaching the attachment service.
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.attachDocumentToContent("  ", "activity", 77L));
  }

  // ---------------------------------------------------------------------------
  // New folder-navigation and content-management tools
  // ---------------------------------------------------------------------------

  private static final long OWNER_ID = 55L;

  private FileVersion fileVersion() {
    FileVersion version = new FileVersion();
    version.setId("version-1");
    version.setVersionNumber(2);
    version.setTitle("report.pdf");
    version.setSummary("initial upload");
    version.setAuthor(USERNAME);
    version.setAuthorFullName("Test User");
    version.setCreatedDate(new Date());
    version.setCurrent(true);
    version.setSize(2048L);
    return version;
  }

  @Test
  public void listFolderChildren() throws Exception {
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong())).thenReturn(List.of(fileNode(DOCUMENT_ID,
                                                                                                                    "application/pdf"),
                                                                                                           folderNode(FOLDER_ID)));

    List<DocumentModel> models = documentMcpTool.listFolderChildren(FOLDER_ID, null, null, null);

    assertNotNull(models);
    assertEquals(2, models.size());
  }

  @Test
  public void listFolderChildrenBlankFolderFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.listFolderChildren(" ", null, null, null));
  }

  @Test
  public void getFolderBreadcrumb() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getRootFolderOwnerId(FOLDER_ID)).thenReturn(OWNER_ID);
    when(documentFileService.getBreadcrumb(eq(OWNER_ID), eq(FOLDER_ID), isNull(), eq(USER_IDENTITY_ID)))
        .thenReturn(List.of(new BreadCrumbItem(FOLDER_ID, "Projects", "Projects", "/documents/Projects", false, null)));

    List<BreadcrumbItemModel> models = documentMcpTool.getFolderBreadcrumb(FOLDER_ID);

    assertEquals(1, models.size());
    assertEquals(FOLDER_ID, models.get(0).id());
    assertEquals("Projects", models.get(0).name());
  }

  @Test
  public void getFolderBreadcrumbUnknownFolderFails() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenThrow(new ObjectNotFoundException("not found"));

    assertThrows(ObjectNotFoundException.class, () -> documentMcpTool.getFolderBreadcrumb(FOLDER_ID));
  }

  @Test
  public void getFolderTree() throws Exception {
    when(documentFileService.getRootFolderOwnerId(FOLDER_ID)).thenReturn(OWNER_ID);
    FullTreeItem child = new FullTreeItem("child-1", "Sub", "/documents/Projects/Sub", null, false, String.valueOf(OWNER_ID));
    FullTreeItem root = new FullTreeItem(FOLDER_ID, "Projects", "/documents/Projects", List.of(child), false, String.valueOf(OWNER_ID));
    when(documentFileService.getFullTreeData(eq(OWNER_ID), eq(FOLDER_ID), any(), eq(USER_IDENTITY_ID), anyBoolean(), anyBoolean()))
        .thenReturn(List.of(root));

    List<DocumentTreeItemModel> tree = documentMcpTool.getFolderTree(FOLDER_ID, true);

    assertEquals(1, tree.size());
    assertEquals(FOLDER_ID, tree.get(0).id());
    assertEquals(1, tree.get(0).children().size());
    assertEquals("child-1", tree.get(0).children().get(0).id());
  }

  @Test
  public void listDocumentVersions() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getFileVersions(DOCUMENT_ID, USERNAME)).thenReturn(List.of(fileVersion()));

    List<DocumentVersionModel> versions = documentMcpTool.listDocumentVersions(DOCUMENT_ID);

    assertEquals(1, versions.size());
    assertEquals("version-1", versions.get(0).id());
    assertTrue(versions.get(0).current());
  }

  @Test
  public void getDocumentsSizeDefaultsToCurrentUser() throws Exception {
    when(documentFileService.getDocumentsSizeStat(USER_IDENTITY_ID, USER_IDENTITY_ID)).thenReturn(new DocumentsSize(USER_IDENTITY_ID,
                                                                                                                    4096L,
                                                                                                                    0L,
                                                                                                                    0L,
                                                                                                                    0L,
                                                                                                                    true,
                                                                                                                    0L));

    DocumentsSizeModel model = documentMcpTool.getDocumentsSize(null);

    assertNotNull(model);
    assertEquals(USER_IDENTITY_ID, model.ownerId());
    assertEquals(4096L, model.sizeInBytes());
    // Fresh, non-zero, today's stat -> no on-demand compute needed.
    verify(documentFileService, never()).addDocumentsSizeStat(anyLong(), anyLong());
  }

  @Test
  public void getDocumentsSizeComputesWhenStatMissing() throws Exception {
    // No stat written yet -> getDocumentsSizeStat returns an empty (owner 0, size 0) value.
    when(documentFileService.getDocumentsSizeStat(USER_IDENTITY_ID, USER_IDENTITY_ID))
        .thenReturn(new DocumentsSize(0L, 0L, 0L, 0L, 0L, false, 0L));
    when(documentFileService.addDocumentsSizeStat(USER_IDENTITY_ID, USER_IDENTITY_ID))
        .thenReturn(new DocumentsSize(USER_IDENTITY_ID, 8192L, 0L, 0L, 0L, true, 0L));

    DocumentsSizeModel model = documentMcpTool.getDocumentsSize(null);

    // The tool must trigger the compute path and return the real size for the correct owner,
    // never the misleading owner_id 0 / size 0.
    verify(documentFileService).addDocumentsSizeStat(USER_IDENTITY_ID, USER_IDENTITY_ID);
    assertEquals(USER_IDENTITY_ID, model.ownerId());
    assertEquals(8192L, model.sizeInBytes());
  }

  @Test
  public void createFolder() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getRootFolderOwnerId(FOLDER_ID)).thenReturn(OWNER_ID);
    when(documentFileService.createFolder(eq(OWNER_ID), eq(FOLDER_ID), isNull(), eq("New"), eq(USER_IDENTITY_ID)))
        .thenReturn(folderNode("new-folder"));

    DocumentModel model = documentMcpTool.createFolder(FOLDER_ID, "New");

    assertNotNull(model);
    assertEquals("new-folder", model.getId());
  }

  @Test
  public void createFolderUnderRootFolderPassesNullFolderPath() throws Exception {
    // Reproduces the live bug: creating a folder under the user's ROOT folder
    // (e.g. "Private", whose absolute JCR path is /Users/.../root/Private). The
    // parent folder id already identifies the JCR node, so the storage-level
    // 'folderPath' must be null; passing the absolute path made the JCR storage
    // throw ObjectNotFoundException "Folder with path ... isn't found".
    FolderNode rootFolder = new FolderNode();
    rootFolder.setId(FOLDER_ID);
    rootFolder.setName("Private");
    rootFolder.setPath("/Users/t___/te___/tes___/testuser1/Private");
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(rootFolder);
    when(documentFileService.getRootFolderOwnerId(FOLDER_ID)).thenReturn(OWNER_ID);
    when(documentFileService.createFolder(eq(OWNER_ID), eq(FOLDER_ID), isNull(), eq("MCPJam-Test"), eq(USER_IDENTITY_ID)))
        .thenReturn(folderNode("new-folder"));

    DocumentModel model = documentMcpTool.createFolder(FOLDER_ID, "MCPJam-Test");

    assertNotNull(model);
    assertEquals("new-folder", model.getId());
    // folderPath must be null (not the absolute root path) so the storage resolves
    // the parent purely from the folder id.
    verify(documentFileService).createFolder(eq(OWNER_ID), eq(FOLDER_ID), isNull(), eq("MCPJam-Test"), eq(USER_IDENTITY_ID));
  }

  @Test
  public void createFolderBlankNameFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.createFolder(FOLDER_ID, " "));
  }

  /**
   * A path in the name is created by the documents service in one call,
   * starting from the given parent, its segments trimmed, and the call
   * answers the last folder: a folder tree then needs no id of a folder
   * created in the same round (EXO-91528). The walk, the reuse of an existing
   * folder and the title rule are the storage's, pinned in
   * {@code JCRDocumentFileStorageTest}. Mutants: the folders created one by
   * one here; a segment left untrimmed.
   *
   * @throws Exception when the tool fails
   */
  @Test
  public void createFolderPathAsksTheServiceForTheWholePath() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.createFolderPath(FOLDER_ID, List.of("Finances", "Factures", "Entrantes"), USER_IDENTITY_ID))
        .thenReturn(folderNode("entrantes-id"));

    DocumentModel model = documentMcpTool.createFolder(FOLDER_ID, " Finances / Factures/Entrantes ");

    assertEquals("entrantes-id", model.getId());
    verify(documentFileService, never()).createFolder(anyLong(), anyString(), any(), anyString(), anyLong());
  }

  /**
   * The leaf of a path that already exists keeps failing as a single name
   * does, so the user picks another name.
   *
   * @throws Exception when the tool fails
   */
  @Test
  public void createFolderPathWhoseLeafExistsFails() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.createFolderPath(FOLDER_ID, List.of("Projects", "Signés"), USER_IDENTITY_ID))
        .thenThrow(new ObjectAlreadyExistsException("Signés"));

    IllegalStateException error = assertThrows(IllegalStateException.class,
                                               () -> documentMcpTool.createFolder(FOLDER_ID, "Projects/Signés"));

    assertTrue(error.getMessage().contains("'Signés' already exists"));
  }

  /**
   * A path segment naming the folder itself or its parent is refused before
   * anything is created.
   *
   * @throws Exception when the tool fails
   */
  @Test
  public void createFolderPathWithDotSegmentFails() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.createFolder(FOLDER_ID, "Finances/../Budgets"));
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.createFolder(FOLDER_ID, " / "));
    verify(documentFileService, never()).createFolder(anyLong(), anyString(), any(), anyString(), anyLong());
    verify(documentFileService, never()).createFolderPath(anyString(), any(), anyLong());
  }

  /**
   * The storage's refusal of a segment, an invalid title or an item that
   * can't be reused as a folder, reaches the caller as the storage words it.
   *
   * @throws Exception when the tool fails
   */
  @Test
  public void createFolderPathPassesTheStorageRefusalOn() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.createFolderPath(FOLDER_ID, List.of("Finances", "Q1?"), USER_IDENTITY_ID))
        .thenThrow(new IllegalArgumentException("The folder name 'Q1?' is not valid"));

    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                                                  () -> documentMcpTool.createFolder(FOLDER_ID, "Finances/Q1?"));

    assertTrue(error.getMessage().contains("'Q1?' is not valid"));
  }

  /**
   * A parent folder id no folder has, such as one the model composed for a
   * folder it creates in the same round, is answered with what to do instead:
   * use a returned id, or pass the nested folders as a path (EXO-91528).
   *
   * @throws Exception when the tool fails
   */
  @Test
  public void createFolderUnderAnUnknownParentTellsToUseAReturnedIdOrAPath() throws Exception {
    String composedId = "26123e45c0a8004950b9ade0f1a2c3d4";
    when(documentFileService.getDocumentById(composedId, USERNAME))
        .thenThrow(new ObjectNotFoundException("Node with id " + composedId + " not found"));

    ObjectNotFoundException error = assertThrows(ObjectNotFoundException.class,
                                                 () -> documentMcpTool.createFolder(composedId, "Modèles"));

    assertTrue(error.getMessage().contains("No folder has the id " + composedId));
    assertTrue(error.getMessage().contains("never a composed one"));
    assertTrue(error.getMessage().contains("'Finances/Factures/Entrantes'"));
    assertTrue(error.getMessage().contains("get_root_folder_for_user"));
    verify(documentFileService, never()).createFolder(anyLong(), anyString(), any(), anyString(), anyLong());
  }

  private FileNode fileNodeNamed(String id, String name) {
    FileNode fileNode = new FileNode();
    fileNode.setId(id);
    fileNode.setName(name);
    fileNode.setPath("/documents/Projects/" + name);
    fileNode.setMimeType("text/plain");
    fileNode.setSize(16L);
    return fileNode;
  }



  @Test
  public void createDocumentBlankNameFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.createDocument(FOLDER_ID, " ", "body"));
  }

  @Test
  public void createDocumentMissingExtensionFails() {
    // A name with no extension (and a trailing-dot name, which also has no
    // extension) must fail: the extension drives the stored content type.
    for (String name : new String[] { "notes", "my.notes.", "report " }) {
      IllegalArgumentException ex =
                                  assertThrows(IllegalArgumentException.class,
                                               () -> documentMcpTool.createDocument(FOLDER_ID, name, "some content"));
      assertTrue(ex.getMessage().contains("must include a file extension"));
    }
  }

  @Test
  public void createDocumentWithMacOsMetadataNameFails() throws Exception {
    for (String name : new String[] { ".DS_Store", "._notes.md" }) {
      IllegalArgumentException ex =
                                  assertThrows(IllegalArgumentException.class,
                                               () -> documentMcpTool.createDocument(FOLDER_ID, name, "some content"));
      assertTrue(ex.getMessage().contains("'" + name + "' is a macOS metadata name"));
    }
    verify(documentFileService, never()).importFiles(any(), any(), any(), any(), any(), any(), anyLong());
  }

  @Test
  public void uploadDocumentWithMacOsMetadataNameFails() throws Exception {
    String base64 = java.util.Base64.getEncoder().encodeToString("hello".getBytes());
    for (String name : new String[] { "__MACOSX", "._photo.png", ".DS_Store" }) {
      IllegalArgumentException ex =
                                  assertThrows(IllegalArgumentException.class,
                                               () -> documentMcpTool.uploadDocument(FOLDER_ID, name, base64, null, null, null, null, null));
      assertTrue(ex.getMessage().contains("'" + name + "' is a macOS metadata name"));
    }
    verify(documentFileService, never()).importFiles(any(), any(), any(), any(), any(), any(), anyLong());
  }

  /**
   * A file sent in pieces is refused at its start under a macOS metadata
   * name, before its name is checked in the folder and before any upload is
   * opened, as a file sent in one call is.
   * Mutant: the refusal removed from the start.
   *
   * @throws Exception never
   */
  @Test
  public void startDocumentUploadWithMacOsMetadataNameFails() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    for (String name : new String[] { "__MACOSX", "._photo.png", ".DS_Store" }) {
      IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                                                 () -> documentMcpTool.startDocumentUpload(FOLDER_ID, name, 5L, null));
      assertTrue(ex.getMessage().contains("'" + name + "' is a macOS metadata name"));
    }
    verify(documentFileService, never()).checkUploadConflict(any(), any(), any(), anyLong());
  }

  @Test
  public void createDocumentOfficeExtensionFails() {
    // .docx / .xlsx / .pptx / .pdf are structured/binary formats that cannot be
    // built from a text string: fail up front with an LLM-directed message that
    // names the extension and points to upload_document.
    for (String name : new String[] { "report.docx", "budget.xlsx", "deck.pptx", "doc.pdf" }) {
      IllegalArgumentException ex =
                                   assertThrows(IllegalArgumentException.class,
                                                () -> documentMcpTool.createDocument(FOLDER_ID, name, "some content"));
      String ext = name.substring(name.lastIndexOf('.') + 1);
      assertTrue(ex.getMessage().contains("'" + ext + "'"));
      assertTrue(ex.getMessage().contains("upload_document"));
    }
  }

  @Test
  public void createDocumentBlankContentFails() {
    IllegalArgumentException nullContent =
                                         assertThrows(IllegalArgumentException.class,
                                                      () -> documentMcpTool.createDocument(FOLDER_ID, "notes.md", null));
    assertTrue(nullContent.getMessage().contains("content is required"));
    IllegalArgumentException blankContent =
                                          assertThrows(IllegalArgumentException.class,
                                                       () -> documentMcpTool.createDocument(FOLDER_ID, "notes.md", "  "));
    assertTrue(blankContent.getMessage().contains("content is required"));
  }

  @Test
  public void createDocumentFromTemplateSucceeds() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getRootFolderOwnerId(FOLDER_ID)).thenReturn(OWNER_ID);
    // ecms names the file after the title (with the extension), so the tool builds
    // "Q3 report.docx" and passes the normalized type "docx".
    when(documentFileService.createDocumentFromTemplate(eq(OWNER_ID),
                                                        eq(FOLDER_ID),
                                                        isNull(),
                                                        eq("Q3 report.docx"),
                                                        eq("docx"),
                                                        eq(USER_IDENTITY_ID)))
        .thenReturn(fileNodeNamed("doc-tpl", "q3 report.docx"));

    DocumentModel model = documentMcpTool.createDocumentFromTemplate(FOLDER_ID, "Q3 report", "docx");

    assertNotNull(model);
    assertEquals("doc-tpl", model.getId());
    verify(documentFileService).createDocumentFromTemplate(eq(OWNER_ID),
                                                           eq(FOLDER_ID),
                                                           isNull(),
                                                           eq("Q3 report.docx"),
                                                           eq("docx"),
                                                           eq(USER_IDENTITY_ID));
  }

  @Test
  public void createDocumentFromTemplateStripsDuplicateExtensionAndNormalizesType() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getRootFolderOwnerId(FOLDER_ID)).thenReturn(OWNER_ID);
    when(documentFileService.createDocumentFromTemplate(eq(OWNER_ID),
                                                        eq(FOLDER_ID),
                                                        isNull(),
                                                        eq("budget.xlsx"),
                                                        eq("xlsx"),
                                                        eq(USER_IDENTITY_ID)))
        .thenReturn(fileNodeNamed("doc-xls", "budget.xlsx"));

    // name already carries the extension and document_type is upper-cased with a
    // leading dot: the tool must not produce "budget.xlsx.xlsx" nor pass ".XLSX".
    DocumentModel model = documentMcpTool.createDocumentFromTemplate(FOLDER_ID, "budget.xlsx", ".XLSX");

    assertNotNull(model);
    assertEquals("doc-xls", model.getId());
    verify(documentFileService).createDocumentFromTemplate(eq(OWNER_ID),
                                                           eq(FOLDER_ID),
                                                           isNull(),
                                                           eq("budget.xlsx"),
                                                           eq("xlsx"),
                                                           eq(USER_IDENTITY_ID));
  }

  @Test
  public void createDocumentFromTemplateBlankNameFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.createDocumentFromTemplate(FOLDER_ID, " ", "docx"));
  }

  @Test
  public void createDocumentFromTemplateBlankTypeFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.createDocumentFromTemplate(FOLDER_ID, "report", " "));
  }

  @Test
  public void createDocumentFromTemplateUnsupportedTypeFails() {
    IllegalArgumentException ex =
                                assertThrows(IllegalArgumentException.class,
                                             () -> documentMcpTool.createDocumentFromTemplate(FOLDER_ID, "report", "pdf"));
    assertTrue(ex.getMessage().contains("Unsupported document_type"));
  }

  @Test
  public void createDocumentFromTemplateBlankFolderFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.createDocumentFromTemplate(" ", "report", "docx"));
  }

  @Test
  public void createDocumentFromTemplateBadFolderFails() throws Exception {
    when(documentFileService.getDocumentById("missing", USERNAME)).thenThrow(new ObjectNotFoundException("no node"));
    assertThrows(ObjectNotFoundException.class,
                 () -> documentMcpTool.createDocumentFromTemplate("missing", "report", "docx"));
  }

  @Test
  public void createDocumentFromTemplateNoEditPermissionFails() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getRootFolderOwnerId(FOLDER_ID)).thenReturn(OWNER_ID);
    when(documentFileService.createDocumentFromTemplate(anyLong(), anyString(), isNull(), anyString(), anyString(), anyLong()))
        .thenThrow(new IllegalAccessException("Permission to add document is missing"));
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.createDocumentFromTemplate(FOLDER_ID, "report", "docx"));
  }

  @Test
  public void createDocumentFromTemplateNameClashFails() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getRootFolderOwnerId(FOLDER_ID)).thenReturn(OWNER_ID);
    when(documentFileService.createDocumentFromTemplate(anyLong(), anyString(), isNull(), anyString(), anyString(), anyLong()))
        .thenThrow(new ObjectAlreadyExistsException("exists"));
    IllegalStateException ex =
                             assertThrows(IllegalStateException.class,
                                          () -> documentMcpTool.createDocumentFromTemplate(FOLDER_ID, "report", "docx"));
    assertTrue(ex.getMessage().contains("already exists"));
  }

  /**
   * A file sent whole is filed at once with the conflict action asked, its
   * bytes the decoded base64, and the staged upload is released; an unknown
   * conflict action is refused before anything is staged.
   * Mutants: the conflict action dropped or defaulted, the bytes not the
   * decoded ones, the upload not released, an unknown action accepted.
   *
   * @throws Exception never
   */
  @Test
  public void uploadDocumentFromBase64() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    fileUploadsAs(fileNodeNamed("upl-1", "hello.txt"));
    String base64 = java.util.Base64.getEncoder().encodeToString("hello".getBytes());

    DocumentModel model = documentMcpTool.uploadDocument(FOLDER_ID, "hello.txt", base64, null, null, null, "New_Version", null);

    assertEquals("upl-1", model.getId());
    ArgumentCaptor<String> uploadId = ArgumentCaptor.forClass(String.class);
    verify(documentFileService).saveUploadedDocument(eq(FOLDER_ID),
                                                     uploadId.capture(),
                                                     eq("hello.txt"),
                                                     eq(UploadConflictAction.NEW_VERSION),
                                                     eq(USER_IDENTITY_ID));
    assertArrayEquals("hello".getBytes(), filedBytes.get(uploadId.getValue()));
    verify(uploadService).removeUploadResource(uploadId.getValue());

    assertTrue(assertThrows(IllegalArgumentException.class,
                            () -> documentMcpTool.uploadDocument(FOLDER_ID, "hello.txt", base64, null, null, null, "merge", null)).getMessage()
                                                                                                                         .contains("keep_both"));
    verify(documentFileService).saveUploadedDocument(any(), any(), any(), any(), anyLong());
  }

  @Test
  public void uploadDocumentFromChatAttachment() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    fileUploadsAs(fileNodeNamed("upl-att", "screenshot.png"));
    // The client injects a platform attachment reference; the tool resolves its
    // bytes as the current user (ACL enforced) via the social AttachmentService.
    when(socialAttachmentService.getAttachmentFileIds(eq("activity"), eq("77"), eq(currentIdentity)))
        .thenReturn(List.of("999"));
    org.exoplatform.commons.file.model.FileItem fileItem = Mockito.mock(org.exoplatform.commons.file.model.FileItem.class);
    org.exoplatform.commons.file.model.FileInfo fileInfo = Mockito.mock(org.exoplatform.commons.file.model.FileInfo.class);
    when(fileItem.getAsByte()).thenReturn("PNGBYTES".getBytes());
    when(fileItem.getFileInfo()).thenReturn(fileInfo);
    when(fileInfo.getMimetype()).thenReturn("image/png");
    when(fileInfo.getName()).thenReturn("screenshot.png");
    when(fileService.getFile(999L)).thenReturn(fileItem);

    // name left blank -> reused from the resolved attachment file name.
    DocumentModel model = documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, "activity", "77", null, null);

    assertNotNull(model);
    assertEquals("upl-att", model.getId());
    verify(documentFileService).saveUploadedDocument(eq(FOLDER_ID),
                                                     anyString(),
                                                     eq("screenshot.png"),
                                                     eq(UploadConflictAction.KEEP_BOTH),
                                                     eq(USER_IDENTITY_ID));
  }

  @Test
  public void uploadDocumentUnknownAttachmentFails() throws Exception {
    when(socialAttachmentService.getAttachmentFileIds(eq("activity"), eq("77"), eq(currentIdentity)))
        .thenReturn(java.util.Collections.emptyList());

    assertThrows(ObjectNotFoundException.class,
                 () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, "activity", "77", null, null));
  }

  @Test
  public void uploadDocumentRequiresExactlyOneSource() {
    String base64 = java.util.Base64.getEncoder().encodeToString("hello".getBytes());
    // no source at all
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.uploadDocument(FOLDER_ID, "x.txt", null, null, null, null, null, null));
    // both base64 and url
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.uploadDocument(FOLDER_ID, "x.txt", base64, "https://example.com/x.txt", null, null, null, null));
    // both an attachment and base64
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.uploadDocument(FOLDER_ID, "x.txt", base64, null, "activity", "77", null, null));
  }

  @Test
  public void uploadDocumentBase64RequiresName() {
    String base64 = java.util.Base64.getEncoder().encodeToString("hello".getBytes());
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.uploadDocument(FOLDER_ID, " ", base64, null, null, null, null, null));
  }

  @Test
  public void renameDocument() throws Exception {
    when(documentFileService.getRootFolderOwnerId(DOCUMENT_ID)).thenReturn(OWNER_ID);

    documentMcpTool.renameDocument(DOCUMENT_ID, "renamed.pdf");

    verify(documentFileService).renameDocument(eq(OWNER_ID), eq(DOCUMENT_ID), eq("renamed.pdf"), eq(USER_IDENTITY_ID));
  }

  @Test
  public void moveDocumentDefaultsConflictActionToKeepBoth() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getRootFolderOwnerId(DOCUMENT_ID)).thenReturn(OWNER_ID);

    documentMcpTool.moveDocument(DOCUMENT_ID, FOLDER_ID, null);

    // "keepBoth" is the only rename-style conflict value the storage honours;
    // the old default "rename" was ignored (fell through to ObjectAlreadyExists).
    verify(documentFileService).moveDocument(eq(OWNER_ID),
                                             eq(DOCUMENT_ID),
                                             eq("/documents/Projects"),
                                             eq(USER_IDENTITY_ID),
                                             eq("keepBoth"));
  }

  @Test
  public void moveDocumentBlankDestinationFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.moveDocument(DOCUMENT_ID, " ", null));
  }

  @Test
  public void copyDocumentReturnsResolvedCopyNotDestinationFolder() throws Exception {
    // The storage copyDocument returns the DESTINATION FOLDER node (not the copy);
    // the tool must re-resolve the newly added file in the destination folder, by
    // name (the copy keeps the source's "report.pdf" name).
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.copyDocument(DOCUMENT_ID, FOLDER_ID, USER_IDENTITY_ID)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong()))
        .thenReturn(Collections.emptyList())
        .thenReturn(List.of(fileNodeNamed("copy-1", "report.pdf")));

    DocumentModel model = documentMcpTool.copyDocument(DOCUMENT_ID, FOLDER_ID);

    assertNotNull(model);
    // Must be the resolved copied file, NOT the destination folder id the storage returned.
    assertEquals("copy-1", model.getId());
    assertFalse(FOLDER_ID.equals(model.getId()));
  }

  /**
   * A copy into a folder already holding as many items as the scan reads is
   * refused before anything is copied: the copy would make one more, outside
   * the read made afterwards. The destination is read once and bounded, not
   * listed whole. Mutants: the bound tested with {@code >} instead of
   * {@code >=}; the copy run before the check; the duplicate's wording.
   *
   * @throws Exception when the tool fails
   */
  @Test
  public void copyDocumentIntoAFolderAtTheScanBoundIsRefusedBeforeCopying() throws Exception {
    when(documentFileService.getDocumentById(eq(DOCUMENT_ID), anyString())).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getDocumentById(eq(FOLDER_ID), anyString())).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getFolderChildNodes(any(), eq(0), eq(DocumentMcpTool.MAX_SCANNED_CHILDREN + 1), anyLong()))
        .thenReturn(scannedFiles(DocumentMcpTool.MAX_SCANNED_CHILDREN));

    IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                    () -> documentMcpTool.copyDocument(DOCUMENT_ID, FOLDER_ID));

    assertTrue(refusal.getMessage(), refusal.getMessage().startsWith("The target folder holds 1000 items or more"));
    assertTrue(refusal.getMessage(), refusal.getMessage().contains("nothing was copied"));
    verify(documentFileService, never()).copyDocument(anyString(), anyString(), anyLong());
  }

  /**
   * A duplicate in a folder already holding as many items as the scan reads is
   * refused before anything is duplicated, with advice the agent can follow:
   * duplicate takes no target folder. Mutants: the bound tested with {@code >};
   * the copy's wording.
   *
   * @throws Exception when the tool fails
   */
  @Test
  public void duplicateDocumentInAFolderAtTheScanBoundIsRefusedBeforeDuplicating() throws Exception {
    FileNode source = fileNode(DOCUMENT_ID, "application/pdf");
    source.setParentFolderId(FOLDER_ID);
    when(documentFileService.getDocumentById(eq(DOCUMENT_ID), anyString())).thenReturn(source);
    when(documentFileService.getFolderChildNodes(any(), eq(0), eq(DocumentMcpTool.MAX_SCANNED_CHILDREN + 1), anyLong()))
        .thenReturn(scannedFiles(DocumentMcpTool.MAX_SCANNED_CHILDREN));

    IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                    () -> documentMcpTool.duplicateDocument(DOCUMENT_ID, "Copy of"));

    assertTrue(refusal.getMessage(), refusal.getMessage().startsWith("The document's folder holds 1000 items or more"));
    assertTrue(refusal.getMessage(), refusal.getMessage().contains("nothing was duplicated"));
    assertTrue(refusal.getMessage(), refusal.getMessage().contains("copy_document"));
    verify(documentFileService, never()).duplicateDocument(anyLong(), any(), any(), anyLong());
  }

  /**
   * A copy into a folder one item under the bound goes through and is found:
   * the folder then holds exactly as many items as the scan reads. Mutant: the
   * read after the copy refused at {@code >=}.
   *
   * @throws Exception when the tool fails
   */
  @Test
  public void copyDocumentIntoAFolderJustUnderTheScanBoundIsFound() throws Exception {
    when(documentFileService.getDocumentById(eq(DOCUMENT_ID), anyString())).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getDocumentById(eq(FOLDER_ID), anyString())).thenReturn(folderNode(FOLDER_ID));
    List<AbstractNode> before = scannedFiles(DocumentMcpTool.MAX_SCANNED_CHILDREN - 1);
    List<AbstractNode> after = new ArrayList<>(before);
    after.add(fileNodeNamed("copy-1", "report.pdf"));
    when(documentFileService.getFolderChildNodes(any(), eq(0), eq(DocumentMcpTool.MAX_SCANNED_CHILDREN + 1), anyLong()))
        .thenReturn(before)
        .thenReturn(after);

    assertEquals("copy-1", documentMcpTool.copyDocument(DOCUMENT_ID, FOLDER_ID).getId());
  }

  /**
   * When the destination grows past the bound between the two reads (another
   * user adds an item), the copy has been made: the failure says so, names the
   * folder and the tool to find it, and never says nothing was copied.
   * Mutants: the overflow after the copy raised as the pre-copy refusal; the
   * check dropped, so a copy outside the read is reported as not found.
   *
   * @throws Exception when the tool fails
   */
  @Test
  public void aCopyMadeInAFolderThatGrewPastTheScanBoundSaysItWasMade() throws Exception {
    when(documentFileService.getDocumentById(eq(DOCUMENT_ID), anyString())).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getDocumentById(eq(FOLDER_ID), anyString())).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getFolderChildNodes(any(), eq(0), eq(DocumentMcpTool.MAX_SCANNED_CHILDREN + 1), anyLong()))
        .thenReturn(scannedFiles(DocumentMcpTool.MAX_SCANNED_CHILDREN - 1))
        .thenReturn(scannedFiles(DocumentMcpTool.MAX_SCANNED_CHILDREN + 1));

    IllegalStateException failure = assertThrows(IllegalStateException.class,
                                                  () -> documentMcpTool.copyDocument(DOCUMENT_ID, FOLDER_ID));

    assertTrue(failure.getMessage(), failure.getMessage().startsWith("The document was copied in folder " + FOLDER_ID));
    assertTrue(failure.getMessage(), failure.getMessage().contains("list_folder_children"));
    assertFalse(failure.getMessage(), failure.getMessage().contains("nothing was"));
    verify(documentFileService).copyDocument(DOCUMENT_ID, FOLDER_ID, USER_IDENTITY_ID);
  }

  /**
   * @param count the number of files
   * @return that many distinctly named files, as a folder read returns them
   */
  private List<AbstractNode> scannedFiles(int count) {
    return java.util.stream.IntStream.range(0, count)
                                     .mapToObj(i -> (AbstractNode) fileNodeNamed("f-" + i, "file" + i + ".pdf"))
                                     .toList();
  }

  @Test
  public void copyDocumentResolvesByNameIgnoringConcurrentDifferentFile() throws Exception {
    // Concurrency: while the copy of "report.pdf" is created, another user drops a
    // DIFFERENT-named file ("other.pdf") into the same destination. The old blind
    // folder-diff + reduce((a,b)->b) heuristic returns the last added id (here the
    // concurrent "other.pdf"); the name-aware resolver must return the real copy.
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.copyDocument(DOCUMENT_ID, FOLDER_ID, USER_IDENTITY_ID)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong()))
        .thenReturn(Collections.emptyList())
        .thenReturn(List.of(fileNodeNamed("copy-1", "report.pdf"), fileNodeNamed("concurrent-1", "other.pdf")));

    DocumentModel model = documentMcpTool.copyDocument(DOCUMENT_ID, FOLDER_ID);

    assertNotNull(model);
    assertEquals("copy-1", model.getId());
  }

  @Test
  public void copyDocumentThrowsWhenMultipleCandidatesMatch() throws Exception {
    // Ambiguity guard (B): two newly-added files both match the expected copy name
    // ("report.pdf" and its " (1)" counter variant). The resolver must refuse to
    // guess and throw a clear error rather than silently return one of them.
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.copyDocument(DOCUMENT_ID, FOLDER_ID, USER_IDENTITY_ID)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong()))
        .thenReturn(Collections.emptyList())
        .thenReturn(List.of(fileNodeNamed("copy-1", "report.pdf"), fileNodeNamed("copy-2", "report.pdf (1)")));

    IllegalStateException ex = assertThrows(IllegalStateException.class,
                                            () -> documentMcpTool.copyDocument(DOCUMENT_ID, FOLDER_ID));
    assertTrue(ex.getMessage().contains("multiple candidates"));
  }

  /**
   * A copied folder and a duplicated folder are found after the operation and
   * returned, by their kind and their name. A file of the same name added
   * meanwhile is not taken for the folder, and a
   * file is still resolved among files only.
   * Mutants: the copied node read among files only again, for the copy or the
   * duplicate, or the kind ignored.
   *
   * @throws Exception never
   */
  @Test
  public void aCopiedOrDuplicatedFolderIsFoundAfterTheOperation() throws Exception {
    FolderNode source = folderNode(DOCUMENT_ID);
    source.setParentFolderId(FOLDER_ID);
    FolderNode copied = folderNode("copy-folder");
    FolderNode duplicated = folderNode("dup-folder");
    duplicated.setName("Copy of Projects");
    FileNode sameNamedFile = fileNodeNamed("file-1", "Projects");
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(source);
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getRootFolderOwnerId(DOCUMENT_ID)).thenReturn(OWNER_ID);
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong()))
        .thenReturn(List.of())
        .thenReturn(List.of(sameNamedFile, copied))
        .thenReturn(List.of(source))
        .thenReturn(List.of(source, duplicated));

    assertEquals("copy-folder", documentMcpTool.copyDocument(DOCUMENT_ID, FOLDER_ID).getId());
    assertEquals("dup-folder", documentMcpTool.duplicateDocument(DOCUMENT_ID, "Copy of").getId());
  }

  @Test
  public void duplicateDocumentReturnsResolvedDuplicateNotParentFolder() throws Exception {
    // The storage duplicateDocument returns the PARENT FOLDER node (not the
    // duplicate); the tool must re-resolve the newly added file in the parent, by
    // name (the duplicate is named "<prefix> <source name>" = "Copy of report.pdf").
    FileNode source = fileNode(DOCUMENT_ID, "application/pdf");
    source.setParentFolderId(FOLDER_ID);
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(source);
    when(documentFileService.getRootFolderOwnerId(DOCUMENT_ID)).thenReturn(OWNER_ID);
    when(documentFileService.duplicateDocument(OWNER_ID, DOCUMENT_ID, "Copy of", USER_IDENTITY_ID)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong()))
        .thenReturn(List.of(source))
        .thenReturn(List.of(source, fileNodeNamed("dup-1", "Copy of report.pdf")));

    DocumentModel model = documentMcpTool.duplicateDocument(DOCUMENT_ID, "Copy of");

    assertNotNull(model);
    // Must be the resolved duplicate (the newly added file), NOT the parent folder.
    assertEquals("dup-1", model.getId());
    assertFalse(FOLDER_ID.equals(model.getId()));
  }

  @Test
  public void duplicateDocumentResolvesByNameIgnoringConcurrentDifferentFile() throws Exception {
    // Concurrency: while the "Copy of report.pdf" duplicate is created in the
    // parent folder, another differently-named file ("other.pdf") appears there.
    // The name-aware resolver must return the duplicate, not the concurrent file
    // (which reduce((a,b)->b) would wrongly return as the last added id).
    FileNode source = fileNode(DOCUMENT_ID, "application/pdf");
    source.setParentFolderId(FOLDER_ID);
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(source);
    when(documentFileService.getRootFolderOwnerId(DOCUMENT_ID)).thenReturn(OWNER_ID);
    when(documentFileService.duplicateDocument(OWNER_ID, DOCUMENT_ID, "Copy of", USER_IDENTITY_ID)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong()))
        .thenReturn(List.of(source))
        .thenReturn(List.of(source,
                            fileNodeNamed("dup-1", "Copy of report.pdf"),
                            fileNodeNamed("concurrent-1", "other.pdf")));

    DocumentModel model = documentMcpTool.duplicateDocument(DOCUMENT_ID, "Copy of");

    assertNotNull(model);
    assertEquals("dup-1", model.getId());
  }

  @Test
  public void deleteDocumentMovesToTrashImmediately() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));

    documentMcpTool.deleteDocument(DOCUMENT_ID);

    // favorite=true so a favorited file is also dropped from favorites on delete
    // (the storage cleanup uses object type "file").
    verify(documentFileService).deleteDocument(eq("/documents/report.pdf"),
                                               eq(DOCUMENT_ID),
                                               eq(true),
                                               eq(0L),
                                               eq(USER_IDENTITY_ID));
  }

  @Test
  public void deleteDocumentUnknownFails() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenThrow(new ObjectNotFoundException("not found"));

    assertThrows(ObjectNotFoundException.class, () -> documentMcpTool.deleteDocument(DOCUMENT_ID));
  }

  @Test
  public void undoDeleteDocumentAsksTheRecycleBinForTheCurrentUser() throws Exception {
    documentMcpTool.undoDeleteDocument(DOCUMENT_ID);

    verify(recycleBinService).undoDelete(DOCUMENT_ID, USERNAME);
    // Neither the former restore by path, which names no caller, nor the
    // cancellation of a delayed delete, which restores nothing.
    verify(documentFileService, never()).restoreDocumentFromTrash(anyString());
    verify(documentFileService, never()).undoDeleteDocument(anyString(), anyLong());
  }

  @Test
  public void undoDeleteDocumentRefusesAUserWhoMayNotRestoreIt() throws Exception {
    doThrow(new IllegalAccessException("recycleBin.restore.targetForbidden")).when(recycleBinService)
                                                                             .undoDelete(DOCUMENT_ID, USERNAME);

    IllegalStateException refused = assertThrows(IllegalStateException.class,
                                                 () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertEquals(UNDO_REFUSED, refused.getMessage());
  }

  @Test
  public void undoDeleteDocumentNotInTrashFails() throws Exception {
    doThrow(new ObjectNotFoundException("recycleBin.item.notFound")).when(recycleBinService).undoDelete(DOCUMENT_ID, USERNAME);

    // Never silently succeed, and answer as a refusal does: the answer tells nothing of the trash
    IllegalStateException notInTrash = assertThrows(IllegalStateException.class,
                                                    () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertEquals(UNDO_REFUSED, notInTrash.getMessage());
  }

  @Test
  public void undoDeleteDocumentTellsWhenTheFolderItWasDeletedFromIsGone() throws Exception {
    doThrow(new IllegalArgumentException("recycleBin.restore.locationMissing")).when(recycleBinService)
                                                                               .undoDelete(DOCUMENT_ID, USERNAME);

    IllegalStateException missing = assertThrows(IllegalStateException.class,
                                                 () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertTrue(missing.getMessage(), missing.getMessage().contains("the drive it was deleted from no longer exists"));

    org.mockito.Mockito.doThrow(new IllegalArgumentException("recycleBin.restore.folderMissing")).when(recycleBinService).undoDelete(DOCUMENT_ID, USERNAME);
    IllegalStateException folderMissing = assertThrows(IllegalStateException.class, () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertTrue(folderMissing.getMessage(), folderMissing.getMessage().contains("the folder it was deleted from no longer exists"));

    org.mockito.Mockito.doThrow(new IllegalArgumentException("recycleBin.restore.locationUnknown")).when(recycleBinService).undoDelete(DOCUMENT_ID, USERNAME);
    IllegalStateException unknown = assertThrows(IllegalStateException.class, () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertTrue(unknown.getMessage(), unknown.getMessage().contains("the folder it was deleted from is not known"));

    org.mockito.Mockito.doThrow(new IllegalArgumentException("recycleBin.restore.alreadyRestored")).when(recycleBinService).undoDelete(DOCUMENT_ID, USERNAME);
    IllegalStateException alreadyRestored = assertThrows(IllegalStateException.class, () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertTrue(alreadyRestored.getMessage(), alreadyRestored.getMessage().contains("has already been restored"));

    org.mockito.Mockito.doThrow(new IllegalArgumentException("recycleBin.restore.shortcutTargetInBin"))
                       .when(recycleBinService)
                       .undoDelete(DOCUMENT_ID, USERNAME);
    IllegalStateException targetInBin = assertThrows(IllegalStateException.class, () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertTrue(targetInBin.getMessage(), targetInBin.getMessage().contains("restore that document first"));

    org.mockito.Mockito.doThrow(new IllegalArgumentException("recycleBin.restore.shortcutTargetGone"))
                       .when(recycleBinService)
                       .undoDelete(DOCUMENT_ID, USERNAME);
    IllegalStateException targetGone = assertThrows(IllegalStateException.class, () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertTrue(targetGone.getMessage(), targetGone.getMessage().contains("the document it points to no longer exists"));
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.undoDeleteDocument(" "));
  }

  @Test
  public void undoDeleteDocumentKeepsTheEngineMessageOutOfItsAnswer() throws Exception {
    // What the Recycle Bin service throws when the repository fails the restore
    doThrow(new RecycleBinUnavailableException("The item 42 of the Recycle Bin cannot be restored",
                                               new javax.jcr.RepositoryException("Property not found exo:restorePath"))).when(recycleBinService)
                                                                                                                        .undoDelete(DOCUMENT_ID,
                                                                                                                                    USERNAME);
    IllegalStateException failed = assertThrows(IllegalStateException.class,
                                                () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertEquals("Could not restore document " + DOCUMENT_ID + " from the trash.", failed.getMessage());

    doThrow(new IllegalArgumentException("another reason")).when(recycleBinService).undoDelete(DOCUMENT_ID, USERNAME);
    failed = assertThrows(IllegalStateException.class, () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertEquals("Could not restore document " + DOCUMENT_ID + " from the trash.", failed.getMessage());

    doThrow(new IllegalStateException("an engine text")).when(recycleBinService).undoDelete(DOCUMENT_ID, USERNAME);
    failed = assertThrows(IllegalStateException.class, () -> documentMcpTool.undoDeleteDocument(DOCUMENT_ID));
    assertEquals("Could not restore document " + DOCUMENT_ID + " from the trash.", failed.getMessage());
  }

  @Test
  public void restoreDocumentVersion() throws Exception {
    when(documentFileService.restoreVersion("version-1", USERNAME)).thenReturn(fileVersion());

    DocumentVersionModel model = documentMcpTool.restoreDocumentVersion("version-1");

    assertNotNull(model);
    assertEquals("version-1", model.id());
  }

  @Test
  public void restoreDocumentVersionBlankFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.restoreDocumentVersion(" "));
  }

  @Test
  public void updateVersionSummaryRereadsFullVersion() {
    // Storage updateVersionSummary returns a near-empty FileVersion (only id + summary);
    // the tool must re-read the full version so number/author/dates/size are populated.
    FileVersion stamped = new FileVersion();
    stamped.setId("version-1");
    stamped.setSummary("new summary");
    when(documentFileService.updateVersionSummary(DOCUMENT_ID, "version-1", "new summary", USERNAME)).thenReturn(stamped);
    FileVersion full = fileVersion();
    full.setSummary("new summary");
    when(documentFileService.getFileVersions(DOCUMENT_ID, USERNAME)).thenReturn(List.of(full));

    DocumentVersionModel model = documentMcpTool.updateVersionSummary(DOCUMENT_ID, "version-1", "new summary");

    assertNotNull(model);
    assertEquals("new summary", model.summary());
    // Fields that only the full re-read carries:
    assertEquals(2, model.versionNumber());
    assertEquals("Test User", model.authorFullName());
    assertTrue(model.current());
  }

  @Test
  public void setDocumentVisibility() throws Exception {
    when(documentFileService.getRootFolderOwnerId(DOCUMENT_ID)).thenReturn(OWNER_ID);

    documentMcpTool.setDocumentVisibility(DOCUMENT_ID, Boolean.TRUE);

    verify(documentFileService).setDocumentVisibility(eq(OWNER_ID), eq(DOCUMENT_ID), eq(Boolean.TRUE), eq(USER_IDENTITY_ID));
  }

  @Test
  public void setDocumentVisibilityNullHiddenFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.setDocumentVisibility(DOCUMENT_ID, null));
  }

  // ---------------------------------------------------------------------------
  // Versioning, sharing, public links and favorites
  // ---------------------------------------------------------------------------

  @Test
  public void addDocumentVersionFromContent() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);

    DocumentModel model = documentMcpTool.addDocumentVersion(DOCUMENT_ID, "updated body", null, null, null, null, null, null);

    assertNotNull(model);
    assertEquals(DOCUMENT_ID, model.getId());
    verify(documentFileService).createNewVersion(eq(DOCUMENT_ID), eq(USERNAME), any());
    // No summary provided -> the version summary is not touched.
    verify(documentFileService, Mockito.never()).updateVersionSummary(any(), any(), any(), any());
  }

  @Test
  public void addDocumentVersionWithSummaryStampsCurrentVersion() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    when(documentFileService.getFileVersions(DOCUMENT_ID, USERNAME)).thenReturn(List.of(fileVersion()));

    documentMcpTool.addDocumentVersion(DOCUMENT_ID, "updated body", null, null, null, null, "reworded intro", null);

    verify(documentFileService).createNewVersion(eq(DOCUMENT_ID), eq(USERNAME), any());
    verify(documentFileService).updateVersionSummary(eq(DOCUMENT_ID), eq("version-1"), eq("reworded intro"), eq(USERNAME));
  }

  /**
   * A new version's text content is capped at the upload size limit a new
   * file is capped at, read from the same property: one byte over is refused
   * before anything is stored, the limit itself is accepted. A base64 one is
   * refused well below, by its length
   * ({@link #aBase64FileLongerThanOneCallIsRefusedBeforeItIsDecoded}).
   * Mutants: the cap removed, not the upload limit, or off by one.
   *
   * @throws Exception never
   */
  @Test
  public void aNewVersionsInlineContentIsCapped() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    int limit = 1024 * 1024;
    String overText = "a".repeat(limit + 1);

    org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "1");
    try {
      assertThrows(IllegalArgumentException.class,
                   () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, overText, null, null, null, null, null, null));
      verify(documentFileService, never()).createNewVersion(any(), any(), any());

      documentMcpTool.addDocumentVersion(DOCUMENT_ID, "a".repeat(limit), null, null, null, null, null, null);
    } finally {
      org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "");
    }
    verify(documentFileService).createNewVersion(eq(DOCUMENT_ID), eq(USERNAME), any());
  }

  /**
   * In a call limited to a space, a file the platform created for the space
   * (creator {@code __system}) gets no new version, as the Documents
   * application lets no space member who isn't an administrator edit it, and
   * a file a user created does; a call that isn't limited versions either,
   * and one whose space can't be read is refused.
   * Mutants: the creator check removed from the versioning, run on an
   * unlimited call, or an unreadable space taken as unlimited.
   *
   * @throws Exception never
   */
  @Test
  public void aCallLimitedToASpaceVersionsNoFileOfThePlatform() throws Exception {
    String userFileId = "fe0688cd7f00010134384ab7e1b15a52";
    FileNode systemFile = fileNode(DOCUMENT_ID, "text/plain");
    systemFile.setCreatorUserName("__system");
    FileNode userFile = fileNode(userFileId, "text/plain");
    userFile.setCreatorUserName("jane");
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(systemFile);
    when(documentFileService.getDocumentById(userFileId, USERNAME)).thenReturn(userFile);
    lenient().when(documentFileService.hasEditPermissionOnDocument(any(), eq(USER_IDENTITY_ID))).thenReturn(true);

    scopeSpaceId = 12L;
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, "body", null, null, null, null, null, null));
    verify(documentFileService, never()).createNewVersion(any(), any(), any());
    documentMcpTool.addDocumentVersion(userFileId, "body", null, null, null, null, null, null);
    verify(documentFileService).createNewVersion(eq(userFileId), eq(USERNAME), any());

    scopeSpaceId = null;
    scopeUnreadable = true;
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.addDocumentVersion(userFileId, "body", null, null, null, null, null, null));
    verify(documentFileService, times(1)).createNewVersion(eq(userFileId), any(), any());

    scopeUnreadable = false;
    documentMcpTool.addDocumentVersion(DOCUMENT_ID, "body", null, null, null, null, null, null);
    verify(documentFileService).createNewVersion(eq(DOCUMENT_ID), eq(USERNAME), any());
  }

  @Test
  public void addDocumentVersionNoSourceFails() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);

    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, null, null));
  }

  @Test
  public void addDocumentVersionOnFolderFails() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));

    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.addDocumentVersion(FOLDER_ID, "body", null, null, null, null, null, null));
  }

  @Test
  public void addDocumentVersionWithoutEditPermissionFails() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(false);

    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, "body", null, null, null, null, null, null));
  }

  @Test
  public void createPublicLink() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    Date expiration = new Date(1893456000000L);
    PublicDocumentAccess access = new PublicDocumentAccess(1L, DOCUMENT_ID, null, null, expiration);
    access.setDecodedPassword("s3cretPass");
    when(publicDocumentAccessService.createPublicDocumentAccess(eq(USER_IDENTITY_ID),
                                                               eq(DOCUMENT_ID),
                                                               eq("s3cretPass"),
                                                               anyLong(),
                                                               anyBoolean())).thenReturn(access);

    DocumentPublicLinkModel model = documentMcpTool.createPublicLink(DOCUMENT_ID, "s3cretPass", expiration.getTime());

    assertNotNull(model);
    assertEquals("/portal/download-document/" + DOCUMENT_ID, model.url());
    assertTrue(model.passwordProtected());
    assertFalse(model.toString().contains("s3cretPass"));
    assertNotNull(model.expirationDate());
  }

  @Test
  public void createPublicLinkCreatedAtTheSameTimeAsksToRetry() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    when(publicDocumentAccessService.createPublicDocumentAccess(anyLong(), eq(DOCUMENT_ID), any(), anyLong(), anyBoolean()))
        .thenThrow(new ObjectAlreadyExistsException("exists"));

    IllegalStateException error = assertThrows(IllegalStateException.class,
                                               () -> documentMcpTool.createPublicLink(DOCUMENT_ID, null, null));

    assertTrue(error.getMessage(), error.getMessage().contains("Retry"));
  }

  @Test
  public void createPublicLinkRejectsInvalidPassword() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);

    // Too short for the same password policy DocumentFileRest applies (min 9 chars).
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.createPublicLink(DOCUMENT_ID, "short", null));
    verify(publicDocumentAccessService, never()).createPublicDocumentAccess(anyLong(), anyString(), anyString(), anyLong(), anyBoolean());
  }

  @Test
  public void createPublicLinkWithoutEditPermissionFails() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(false);

    assertThrows(IllegalAccessException.class, () -> documentMcpTool.createPublicLink(DOCUMENT_ID, null, null));
  }

  @Test
  public void createDocumentShortcutDefaultsConflictToKeepBoth() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));

    documentMcpTool.createDocumentShortcut(DOCUMENT_ID, FOLDER_ID, null);

    // "keepBoth" is the only value the storage handleShortcutDocConflict honours;
    // the old default "rename" fell through to ObjectAlreadyExists on a clash.
    verify(documentFileService).createShortcut(eq(DOCUMENT_ID), eq("/documents/Projects"), eq(USERNAME), eq("keepBoth"));
  }

  @Test
  public void createDocumentShortcutBlankDestinationFails() {
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.createDocumentShortcut(DOCUMENT_ID, " ", null));
  }

  @Test
  public void shareDocumentWithUser() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    org.exoplatform.social.core.identity.model.Identity bob =
                                                             new org.exoplatform.social.core.identity.model.Identity("200");
    when(identityManager.getOrCreateUserIdentity("bob")).thenReturn(bob);

    documentMcpTool.shareDocument(DOCUMENT_ID, "bob", null, null, null);

    // Must route through updatePermissions (grant + share), not the bare shareDocument
    // that only copies the recipient's pre-existing permissions onto the symlink.
    verify(documentFileService).updatePermissions(eq(DOCUMENT_ID),
                                                  argThat((NodePermission np) -> np.getToShare().containsKey(200L)
                                                                                 && np.getToNotify().containsKey(200L)
                                                                                 && np.getPermissions()
                                                                                      .stream()
                                                                                      .anyMatch(p -> p.getIdentity()
                                                                                                      .getIdentityId() == 200L
                                                                                                     && "read".equals(p.getPermission()))),
                                                  eq(USER_IDENTITY_ID));
    verify(documentFileService, never()).shareDocument(anyString(), anyLong(), anyLong(), anyBoolean());
  }

  @Test
  public void shareDocumentWithSpace() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    Space space = new Space();
    space.setId(String.valueOf(SPACE_ID));
    space.setPrettyName("engineering");
    when(spaceService.getSpaceById(String.valueOf(SPACE_ID))).thenReturn(space);
    org.exoplatform.social.core.identity.model.Identity spaceIdentity =
                                                                       new org.exoplatform.social.core.identity.model.Identity("300");
    when(identityManager.getOrCreateSpaceIdentity("engineering")).thenReturn(spaceIdentity);

    documentMcpTool.shareDocument(DOCUMENT_ID, null, SPACE_ID, null, false);

    // notify=false -> the recipient is in toShare (granted access) but not in toNotify.
    verify(documentFileService).updatePermissions(eq(DOCUMENT_ID),
                                                  argThat((NodePermission np) -> np.getToShare().containsKey(300L)
                                                                                 && np.getToNotify().isEmpty()),
                                                  eq(USER_IDENTITY_ID));
  }

  @Test
  public void shareDocumentRequiresExactlyOneRecipient() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));

    // neither recipient
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.shareDocument(DOCUMENT_ID, null, null, null, null));
    // both recipients
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.shareDocument(DOCUMENT_ID, "bob", SPACE_ID, null, null));
  }

  @Test
  public void shareDocumentWithoutEditPermissionFails() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(false);

    assertThrows(IllegalAccessException.class, () -> documentMcpTool.shareDocument(DOCUMENT_ID, "bob", null, null, null));
  }

  @Test
  public void shareDocumentDoesNotDowngradeExistingEditor() throws Exception {
    // The recipient already collaborates on the document with EDIT (an "add_node"
    // raw JCR permission). Sharing must not append a (recipient,"read") entry after
    // the preserved (recipient,"edit"), which the storage's list-ordered write would
    // otherwise use to silently DOWNGRADE the recipient to read.
    org.exoplatform.social.core.identity.model.Identity bob =
                                                             new org.exoplatform.social.core.identity.model.Identity("200");
    bob.setProviderId("organization");
    bob.setRemoteId("bob");
    when(identityManager.getOrCreateUserIdentity("bob")).thenReturn(bob);

    org.exoplatform.social.core.identity.model.Identity bobInAcl =
                                                                  new org.exoplatform.social.core.identity.model.Identity("200");
    bobInAcl.setProviderId("organization");
    bobInAcl.setRemoteId("bob");
    FileNode node = fileNode(DOCUMENT_ID, "application/pdf");
    node.setAcl(new NodePermission(true,
                                   true,
                                   false,
                                   false,
                                   List.of(new PermissionEntry(bobInAcl, "add_node", PermissionRole.ALL.name())),
                                   new java.util.HashMap<>(),
                                   new java.util.HashMap<>(),
                                   null));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(node);
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);

    documentMcpTool.shareDocument(DOCUMENT_ID, "bob", null, null, null);

    verify(documentFileService).updatePermissions(eq(DOCUMENT_ID),
                                                  argThat((NodePermission np) -> np.getPermissions()
                                                                                   .stream()
                                                                                   .anyMatch(p -> p.getIdentity()
                                                                                                   .getIdentityId() == 200L
                                                                                                  && "edit".equals(p.getPermission()))
                                                                                 && np.getPermissions()
                                                                                      .stream()
                                                                                      .noneMatch(p -> p.getIdentity()
                                                                                                       .getIdentityId() == 200L
                                                                                                      && "read".equals(p.getPermission()))),
                                                  eq(USER_IDENTITY_ID));
  }

  @Test
  public void favoriteDocumentCreatesFavorite() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));

    documentMcpTool.favoriteDocument(DOCUMENT_ID);

    // Ground truth: file favorites are stored under object type "file" (the JCR node
    // id), which is what the app's favorite button / drawer read. Not "document".
    verify(favoriteService).createFavorite(argThat(f -> "file".equals(f.getObjectType())
                                                        && DOCUMENT_ID.equals(f.getObjectId())
                                                        && f.getUserIdentityId() == USER_IDENTITY_ID));
  }

  @Test
  public void favoriteFolderIsRejected() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));

    // Folders have no favorite surface in the app; favoriting one must throw rather
    // than writing a "folder" favorite that nothing ever shows.
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.favoriteDocument(FOLDER_ID));
    verify(favoriteService, never()).createFavorite(any());
  }

  @Test
  public void unfavoriteFolderIsRejected() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));

    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.unfavoriteDocument(FOLDER_ID));
    verify(favoriteService, never()).deleteFavorite(any());
  }

  @Test
  public void favoriteDocumentAlreadyFavoriteFails() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    doThrow(new ObjectAlreadyExistsException(DOCUMENT_ID)).when(favoriteService).createFavorite(any());

    assertThrows(IllegalStateException.class, () -> documentMcpTool.favoriteDocument(DOCUMENT_ID));
  }

  @Test
  public void unfavoriteDocumentDeletesFavorite() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));

    documentMcpTool.unfavoriteDocument(DOCUMENT_ID);

    verify(favoriteService).deleteFavorite(any());
  }

  @Test
  public void unfavoriteDocumentNotFavoriteFails() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    doThrow(new ObjectNotFoundException("not a favorite")).when(favoriteService).deleteFavorite(any());

    assertThrows(IllegalStateException.class, () -> documentMcpTool.unfavoriteDocument(DOCUMENT_ID));
  }

  /**
   * The root folder of a space is found by the space's name, whatever its
   * case and surrounding whitespace, among the user's spaces, and read by the
   * id the name resolves to.
   * Mutants: the name ignored, or resolved to another space.
   *
   * @throws Exception never
   */
  @Test
  public void getRootFolderBySpaceName() throws Exception {
    memberOfLegalAndMarketing();
    when(documentFileService.getSpaceRootFolder(eq(6L), eq(currentIdentity))).thenReturn(folderNode(FOLDER_ID));

    assertEquals(FOLDER_ID, documentMcpTool.getRootFolderBySpace(null, "  legal ").getId());
    assertEquals(FOLDER_ID, documentMcpTool.getRootFolderBySpace(0L, "LEGAL").getId());
  }

  /**
   * A space given both by id and by name, or by neither, is refused before
   * any space is read.
   * Mutants: one of the two taken silently, or a missing space read as 0.
   */
  @Test
  public void getRootFolderBySpaceTakesExactlyOneOfIdAndName() throws Exception {
    memberOfLegalAndMarketing();

    IllegalArgumentException both = assertThrows(IllegalArgumentException.class,
                                                 () -> documentMcpTool.getRootFolderBySpace(6L, "Legal"));
    assertTrue(both.getMessage(), both.getMessage().contains("not both"));
    IllegalArgumentException neither = assertThrows(IllegalArgumentException.class,
                                                    () -> documentMcpTool.getRootFolderBySpace(null, " "));
    assertTrue(neither.getMessage(), neither.getMessage().contains("space_name"));
    verify(documentFileService, never()).getSpaceRootFolder(anyLong(), any());
  }

  /**
   * An unknown space id is answered with how to find the space: by its name,
   * or with get_my_spaces.
   * Mutants: the storage's bare message passed through.
   *
   * @throws Exception never
   */
  @Test
  public void getRootFolderBySpaceWithUnknownIdSaysHowToFindTheSpace() throws Exception {
    when(documentFileService.getSpaceRootFolder(eq(7L), eq(currentIdentity))).thenThrow(new ObjectNotFoundException("Space with id 7 doesn't exist"));

    ObjectNotFoundException e = assertThrows(ObjectNotFoundException.class, () -> documentMcpTool.getRootFolderBySpace(7L, null));

    assertEquals("Space with id 7 doesn't exist. Pass space_name (the space's name) or find it with get_my_spaces.", e.getMessage());
  }

  /**
   * A name of a space the user isn't a member of, or of no space, is refused
   * with the user's closest spaces, and no root folder is read.
   * Mutants: a space searched outside the user's spaces.
   */
  @Test
  public void getRootFolderBySpaceNameOutsideTheUsersSpacesIsRefused() throws Exception {
    memberOfLegalAndMarketing();

    ObjectNotFoundException e = assertThrows(ObjectNotFoundException.class,
                                             () -> documentMcpTool.getRootFolderBySpace(null, "Finance"));

    assertTrue(e.getMessage(), e.getMessage().contains("'Legal' (space_id 6)"));
    verify(documentFileService, never()).getSpaceRootFolder(anyLong(), any());
  }

  /**
   * In a call limited to a space, a name of that space is read, a name of
   * another space of the user is refused as the space scope refuses another
   * space's id, before any root folder is read, and a name is refused when
   * the call's space can't be read.
   * Mutants: the scope not compared, the comparison inverted, or an
   * unreadable scope taken as unlimited.
   *
   * @throws Exception never
   */
  @Test
  public void aCallLimitedToASpaceNamesThatSpaceOnly() throws Exception {
    memberOfLegalAndMarketing();
    when(documentFileService.getSpaceRootFolder(eq(6L), eq(currentIdentity))).thenReturn(folderNode(FOLDER_ID));
    scopeSpaceId = 6L;

    assertEquals(FOLDER_ID, documentMcpTool.getRootFolderBySpace(null, "Legal").getId());
    IllegalAccessException e = assertThrows(IllegalAccessException.class,
                                            () -> documentMcpTool.getRootFolderBySpace(null, "Marketing"));
    assertTrue(e.getMessage(), e.getMessage().contains("limited to the space with id 6"));
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.searchDocuments("report", null, null, "Marketing", null, null, null, null, null));
    verify(documentFileService, never()).getSpaceRootFolder(eq(5L), any());

    scopeSpaceId = null;
    scopeUnreadable = true;
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.getRootFolderBySpace(null, "Legal"));
  }

  /**
   * A search in a space given by its name searches that space's documents.
   * Mutants: the name ignored.
   *
   * @throws Exception never
   */
  @Test
  public void searchDocumentsBySpaceName() throws Exception {
    Space legal = memberOfLegalAndMarketing();
    when(spaceService.getSpaceById("6")).thenReturn(legal);
    when(spaceService.canViewSpace(eq(legal), eq(USERNAME))).thenReturn(true);
    when(identityManager.getOrCreateSpaceIdentity("legal")).thenReturn(new org.exoplatform.social.core.identity.model.Identity("306"));
    when(documentFileService.search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class),
                                    eq(currentIdentity),
                                    anyInt(),
                                    anyInt())).thenReturn(List.of(fileNode(DOCUMENT_ID, "application/pdf")));

    assertEquals(1, documentMcpTool.searchDocuments("report", null, null, "legal", null, null, null, null, null).size());

    verify(documentFileService).search(argThat((org.exoplatform.documents.model.DocumentTimelineFilter filter) -> Long.valueOf(306L).equals(filter.getOwnerId())),
                                       eq(currentIdentity),
                                       anyInt(),
                                       anyInt());
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.searchDocuments("report", null, 6L, "legal", null, null, null, null, null));
  }

  /**
   * A document is shared with a space given by its name, and a name is one
   * more recipient: with a username or a space id, it is refused.
   * Mutants: the name ignored, or counted apart from the other recipients.
   *
   * @throws Exception never
   */
  @Test
  public void shareDocumentWithSpaceByName() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    Space legal = memberOfLegalAndMarketing();
    when(spaceService.getSpaceById("6")).thenReturn(legal);
    when(identityManager.getOrCreateSpaceIdentity("legal")).thenReturn(new org.exoplatform.social.core.identity.model.Identity("306"));

    documentMcpTool.shareDocument(DOCUMENT_ID, null, null, "Legal", false);

    verify(documentFileService).updatePermissions(eq(DOCUMENT_ID),
                                                  argThat((NodePermission np) -> np.getToShare().containsKey(306L)),
                                                  eq(USER_IDENTITY_ID));
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.shareDocument(DOCUMENT_ID, "bob", null, "Legal", null));
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.shareDocument(DOCUMENT_ID, null, 6L, "Legal", null));
  }

  /**
   * Makes the user a member of the spaces Legal (id 6) and Marketing (id 5).
   *
   * @return the Legal space
   */
  private Space memberOfLegalAndMarketing() {
    Space legal = new Space();
    legal.setId("6");
    legal.setDisplayName("Legal");
    legal.setPrettyName("legal");
    Space marketing = new Space();
    marketing.setId("5");
    marketing.setDisplayName("Marketing");
    marketing.setPrettyName("marketing");
    when(spaceService.getMemberSpaces(USERNAME)).thenReturn(SpaceNameResolverTest.listAccessOf(marketing, legal));
    return legal;
  }

  // ---------------------------------------------------------------------------
  // Reading a large document part by part, and its outline
  // ---------------------------------------------------------------------------

  /**
   * Builds a part of a document's text with an outline: "Intro" (level 1) at
   * 0, "Sub" (level 2) at 5, "Next" (level 1) at 12, over a 20-character
   * text.
   *
   * @param text the part's text
   * @param offset where it starts
   * @return the part
   */
  private static org.exoplatform.documents.model.DocumentTextPage textPage(String text, long offset) {
    return new org.exoplatform.documents.model.DocumentTextPage(text,
                                                               offset,
                                                               20,
                                                               false,
                                                               List.of(new org.exoplatform.documents.model.DocumentOutlineEntry(0, 1, "Intro", 0, null),
                                                                       new org.exoplatform.documents.model.DocumentOutlineEntry(1, 2, "Sub", 5, null),
                                                                       new org.exoplatform.documents.model.DocumentOutlineEntry(2, 1, "Next", 12, 3)),
                                                               DocumentTextContent.Status.EXTRACTED);
  }

  /**
   * read_document_text checks the user can read the document, then reads by
   * offset 40000 characters when no number is set, and gives where the next
   * part starts, none at the end of the text; a number past the largest is
   * brought back to it.
   * Mutants: the access check dropped, the default or the cap changed, the
   * next offset given at the end of the text.
   *
   * @throws Exception never
   */
  @Test
  public void readDocumentTextReadsByOffsetAndGivesTheNextOne() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getFileTextPage(DOCUMENT_ID, 0, DocumentMcpTool.DEFAULT_TEXT_PART_CHARS)).thenReturn(textPage("0123456789", 0));
    when(documentFileService.getFileTextPage(DOCUMENT_ID, 10, DocumentMcpTool.MAX_TEXT_PART_CHARS)).thenReturn(textPage("abcdefghij", 10));

    org.exoplatform.documents.mcp.model.DocumentTextPartModel first = documentMcpTool.readDocumentText(DOCUMENT_ID, null, null, null);
    org.exoplatform.documents.mcp.model.DocumentTextPartModel last = documentMcpTool.readDocumentText(DOCUMENT_ID, 10L, 999_999, null);

    assertEquals("0123456789", first.text());
    assertEquals(Long.valueOf(10), first.nextOffset());
    assertEquals(20, first.totalChars());
    assertEquals(20, last.endOffset());
    assertEquals(null, last.nextOffset());
    assertEquals(null, last.section());
    when(documentFileService.getDocumentById("ce0688cd7f00010134384ab7e1b15a49", USERNAME)).thenThrow(new IllegalAccessException("no"));
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.readDocumentText("ce0688cd7f00010134384ab7e1b15a49", null, null, null));
    verify(documentFileService, never()).getFileTextPage(eq("ce0688cd7f00010134384ab7e1b15a49"), anyLong(), anyInt());
  }

  /**
   * A section is read from its heading's offset up to the next heading of
   * the same or a higher level, a deeper one not ending it; the next offset it
   * gives, passed back unchanged, reads the rest of the section, and an offset
   * before the section starts at its heading; there is no next part past the
   * section's end.
   * Mutants: the section's start ignored, the offset counted from the
   * section's start, a deeper heading ending it, the read going past its end,
   * the next offset past it.
   *
   * @throws Exception never
   */
  @Test
  public void readDocumentTextReadsOneSectionUpToTheNextHeadingOfItsLevel() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    String text = "01234567890123456789";
    when(documentFileService.getFileTextPage(eq(DOCUMENT_ID), anyLong(), anyInt())).thenAnswer(invocation -> {
      int from = (int) Math.min((long) invocation.getArgument(1), text.length());
      int length = invocation.getArgument(2);
      return textPage(text.substring(from, Math.min(text.length(), from + length)), from);
    });

    org.exoplatform.documents.mcp.model.DocumentTextPartModel intro = documentMcpTool.readDocumentText(DOCUMENT_ID, 2L, 100, 0);
    org.exoplatform.documents.mcp.model.DocumentTextPartModel sub = documentMcpTool.readDocumentText(DOCUMENT_ID, null, 4, 1);
    org.exoplatform.documents.mcp.model.DocumentTextPartModel subEnd = documentMcpTool.readDocumentText(DOCUMENT_ID,
                                                                                                         sub.nextOffset(),
                                                                                                         100,
                                                                                                         1);
    org.exoplatform.documents.mcp.model.DocumentTextPartModel before = documentMcpTool.readDocumentText(DOCUMENT_ID, 1L, 4, 1);

    assertEquals("Intro", intro.section().title());
    assertEquals("2345678901", intro.text());
    assertEquals(12, intro.section().endOffset());
    assertEquals(null, intro.nextOffset());
    assertEquals("5678", sub.text());
    assertEquals(Long.valueOf(9), sub.nextOffset());
    assertEquals(12, sub.section().endOffset());
    assertEquals("901", subEnd.text());
    assertEquals(null, subEnd.nextOffset());
    assertEquals("5678", before.text());
  }

  /**
   * A section the outline doesn't have is refused with the number of
   * headings and the tool listing them.
   * Mutants: the bound check dropped or off by one.
   *
   * @throws Exception never
   */
  @Test
  public void readDocumentTextRefusesASectionTheOutlineDoesNotHave() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getFileTextPage(DOCUMENT_ID, 0, 0)).thenReturn(textPage("", 0));

    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                                                  () -> documentMcpTool.readDocumentText(DOCUMENT_ID, null, null, 3));
    assertTrue(error.getMessage().contains("3 headings"));
    assertTrue(error.getMessage().contains("get_document_outline"));
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.readDocumentText(DOCUMENT_ID, null, null, -1));
  }

  /**
   * get_document_outline lists the headings, each section ending at the
   * next heading of the same or a higher level or at the end of the text,
   * with its page when it has one.
   * Mutants: a section ended by a deeper heading, the last one not ending at
   * the text's end, the page dropped.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentOutlineListsTheHeadingsAndWhereTheirSectionsEnd() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getFileTextPage(DOCUMENT_ID, 0, 0)).thenReturn(textPage("", 0));

    org.exoplatform.documents.mcp.model.DocumentOutlineModel outline = documentMcpTool.getDocumentOutline(DOCUMENT_ID);

    assertEquals(20, outline.totalChars());
    assertEquals(List.of(12L, 12L, 20L), outline.headings().stream().map(h -> h.endOffset()).toList());
    assertEquals(Integer.valueOf(3), outline.headings().get(2).page());
  }

  /**
   * Two headings of one level starting at one offset, two bookmarks on one
   * PDF page, do not give the first an empty section: it ends at the next
   * heading starting after it.
   * Mutants: the section ended at a heading sharing its start.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentOutlineEndsASectionAtAHeadingStartingAfterIt() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getFileTextPage(DOCUMENT_ID, 0, 0))
        .thenReturn(new org.exoplatform.documents.model.DocumentTextPage("",
                                                                         0,
                                                                         20,
                                                                         false,
                                                                         List.of(new org.exoplatform.documents.model.DocumentOutlineEntry(0, 1, "One", 4, 2),
                                                                                 new org.exoplatform.documents.model.DocumentOutlineEntry(1, 1, "Two", 4, 2),
                                                                                 new org.exoplatform.documents.model.DocumentOutlineEntry(2, 1, "Three", 10, 3)),
                                                                         DocumentTextContent.Status.EXTRACTED));

    org.exoplatform.documents.mcp.model.DocumentOutlineModel outline = documentMcpTool.getDocumentOutline(DOCUMENT_ID);

    assertEquals(10, outline.headings().get(0).endOffset());
    assertEquals(10, outline.headings().get(1).endOffset());
    assertEquals(20, outline.headings().get(2).endOffset());
  }

  /**
   * A large document still being read, or waiting behind other large ones,
   * says to call again, one too large even for parts says so, and any other
   * reason is the one-shot tool's.
   * Mutants: the being-read answer worded as a failure or naming only this
   * document's reading, the reasons swapped.
   *
   * @throws Exception never
   */
  @Test
  public void readDocumentTextSaysWhyThereIsNoText() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getFileTextPage(eq(DOCUMENT_ID), anyLong(), anyInt()))
        .thenReturn(org.exoplatform.documents.model.DocumentTextPage.none(DocumentTextContent.Status.BUSY))
        .thenReturn(org.exoplatform.documents.model.DocumentTextPage.none(DocumentTextContent.Status.TOO_LARGE))
        .thenReturn(org.exoplatform.documents.model.DocumentTextPage.none(DocumentTextContent.Status.NO_TEXT));

    String busy = assertThrows(IllegalStateException.class,
                               () -> documentMcpTool.readDocumentText(DOCUMENT_ID, null, null, null)).getMessage();
    assertTrue(busy.contains("Call the same tool again"));
    assertTrue(busy.contains("or other large documents are"));
    assertTrue(assertThrows(IllegalStateException.class,
                            () -> documentMcpTool.getDocumentOutline(DOCUMENT_ID)).getMessage().contains("even part by part"));
    assertTrue(assertThrows(IllegalStateException.class,
                            () -> documentMcpTool.readDocumentText(DOCUMENT_ID, null, null, null)).getMessage()
                                                                                                    .contains("no text was found"));
  }

  /**
   * A file too large to be read in one go gives the first part read part by
   * part, with the text's length and the offset to read on; a text that fits
   * in that part comes whole, a cut one says so; a file too large even part
   * by part, or one still being read, says it.
   * Mutants: the refusal kept, the note dropped or with the wrong offset, a
   * part smaller than the largest, the cut not told, whether the whole text
   * fits in the part or not.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentContentByIdReadsTheFirstPartOfAFileTooLargeForOneGo() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getFileTextContent(DOCUMENT_ID)).thenReturn(DocumentTextContent.none(DocumentTextContent.Status.TOO_LARGE));
    when(documentFileService.getFileTextPage(DOCUMENT_ID, 0, DocumentMcpTool.MAX_TEXT_PART_CHARS))
        .thenReturn(new org.exoplatform.documents.model.DocumentTextPage("0123456789", 0, 500_000, false, List.of(), DocumentTextContent.Status.EXTRACTED))
        .thenReturn(new org.exoplatform.documents.model.DocumentTextPage("whole", 0, 5, false, List.of(), DocumentTextContent.Status.EXTRACTED))
        .thenReturn(new org.exoplatform.documents.model.DocumentTextPage("cut", 0, 3, true, List.of(), DocumentTextContent.Status.EXTRACTED))
        .thenReturn(new org.exoplatform.documents.model.DocumentTextPage("start", 0, 900, true, List.of(), DocumentTextContent.Status.EXTRACTED))
        .thenReturn(org.exoplatform.documents.model.DocumentTextPage.none(DocumentTextContent.Status.TOO_LARGE))
        .thenReturn(org.exoplatform.documents.model.DocumentTextPage.none(DocumentTextContent.Status.BUSY));

    String first = documentMcpTool.getDocumentContentById(DOCUMENT_ID);
    assertTrue(first.startsWith("0123456789\n\n["));
    assertTrue(first.contains("500000 characters long"));
    assertTrue(first.contains("read_document_text with offset=10"));
    assertEquals("whole", documentMcpTool.getDocumentContentById(DOCUMENT_ID));
    assertTrue(documentMcpTool.getDocumentContentById(DOCUMENT_ID).contains("it was cut at the most characters read"));
    String cutFirst = documentMcpTool.getDocumentContentById(DOCUMENT_ID);
    assertTrue(cutFirst.contains("900 characters long once cut at the most characters read"));
    assertTrue(cutFirst.contains("offset=5"));
    assertFalse(first.contains("once cut"));
    assertTrue(assertThrows(IllegalStateException.class,
                            () -> documentMcpTool.getDocumentContentById(DOCUMENT_ID)).getMessage().contains("even part by part"));
    assertTrue(assertThrows(IllegalStateException.class,
                            () -> documentMcpTool.getDocumentContentById(DOCUMENT_ID)).getMessage().contains("Call the same tool again"));
  }

  /**
   * The one-shot read says when its text was cut and where to read on.
   * Mutants: the cut not told, an offset given, the pointer dropped.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentContentByIdTellsACutTextAndPointsToThePartTools() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getFileTextContent(DOCUMENT_ID)).thenReturn(DocumentTextContent.truncated("0123456789"));

    String text = documentMcpTool.getDocumentContentById(DOCUMENT_ID);

    assertTrue(text.startsWith("0123456789"));
    assertTrue(text.contains("get_document_outline and read_document_text"));
    // this text's length is no position in the text read part by part, so none is given
    assertFalse(text.contains("offset 10"));
  }

  // ---------------------------------------------------------------------------
  // Rights on a document, and the documents changed since a date
  // ---------------------------------------------------------------------------

  /**
   * Builds a child of a folder last changed at the given time.
   *
   * @param id the child id
   * @param folder true for a folder, false for a file
   * @param modifiedDate the last change, in milliseconds
   * @return the child
   */
  private AbstractNode childChangedAt(String id, boolean folder, long modifiedDate) {
    AbstractNode node = folder ? folderNode(id) : fileNode(id, "application/pdf");
    node.setModifiedDate(modifiedDate);
    return node;
  }

  /**
   * Without a date, the page is the storage's, which pages over the listing
   * itself: the offset and the limit are passed through. A negative limit
   * asks nothing, the storage reading every child when given none.
   * Mutants: the offset or the limit not passed, the page cut again here, a
   * negative limit passed to the storage.
   *
   * @throws Exception never
   */
  @Test
  public void listFolderChildrenPassesThePageToTheStorage() throws Exception {
    when(documentFileService.getFolderChildNodes(any(), eq(2), eq(2), anyLong())).thenReturn(List.of(childChangedAt("c", false, 1L),
                                                                                                    childChangedAt("d", false, 1L)));

    List<DocumentModel> models = documentMcpTool.listFolderChildren(FOLDER_ID, 2, 2, null);

    assertEquals(List.of("c", "d"), models.stream().map(DocumentModel::getId).toList());
    assertEquals(0, documentMcpTool.listFolderChildren(FOLDER_ID, 0, -1, null).size());
    verify(documentFileService, times(1)).getFolderChildNodes(any(), anyInt(), anyInt(), anyLong());
  }

  /**
   * With updated_since, only the children changed since then are listed,
   * folders and files alike, the most recent first, the page cut after the
   * sort. A date alone, without a time, is the start of that day in UTC.
   * Mutants: the filter dropped or inverted, the sort dropped or reversed,
   * the page cut before the sort, the date read in another zone.
   *
   * @throws Exception never
   */
  @Test
  public void listFolderChildrenUpdatedSinceKeepsTheChangedOnesMostRecentFirst() throws Exception {
    long since = java.time.LocalDate.parse("2026-10-01").atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli();
    when(documentFileService.getFolderChildNodes(any(), eq(0), eq(DocumentMcpTool.MAX_SCANNED_CHILDREN + 1), anyLong()))
        .thenReturn(List.of(childChangedAt("old-folder", true, since - 1),
                            childChangedAt("new-folder", true, since + 10),
                            childChangedAt("same-time", false, since),
                            childChangedAt("newest", false, since + 50)));

    List<DocumentModel> models = documentMcpTool.listFolderChildren(FOLDER_ID, null, 2, "2026-10-01");

    assertEquals(List.of("newest", "new-folder"), models.stream().map(DocumentModel::getId).toList());
  }

  /**
   * A folder holding more children than the scan reads is refused with
   * updated_since, rather than answered with part of its changes, and the
   * refusal names the search to use instead.
   * Mutants: the bound check dropped, or applied at the bound itself.
   *
   * @throws Exception never
   */
  @Test
  public void listFolderChildrenUpdatedSinceRefusesAFolderTooLargeToScan() throws Exception {
    List<AbstractNode> children = new java.util.ArrayList<>();
    for (int i = 0; i <= DocumentMcpTool.MAX_SCANNED_CHILDREN; i++) {
      children.add(childChangedAt("child-" + i, false, 1L));
    }
    when(documentFileService.getFolderChildNodes(any(), eq(0), eq(DocumentMcpTool.MAX_SCANNED_CHILDREN + 1), anyLong()))
        .thenReturn(children)
        .thenReturn(children.subList(0, DocumentMcpTool.MAX_SCANNED_CHILDREN));

    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                                                  () -> documentMcpTool.listFolderChildren(FOLDER_ID, null, null, "2026-10-01"));
    assertTrue(error.getMessage().contains("search_documents"));
    assertEquals(0, documentMcpTool.listFolderChildren(FOLDER_ID, null, null, "2026-10-01").size());
  }

  /**
   * A date the tool can't read is refused with the accepted forms, never
   * taken as no date; a date-time with an offset is read with it.
   * Mutants: an unreadable date ignored, the offset dropped.
   *
   * @throws Exception never
   */
  @Test
  public void updatedSinceIsReadAsAnIsoDateOrRefused() throws Exception {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                                                  () -> documentMcpTool.listFolderChildren(FOLDER_ID, null, null, "last week"));
    assertTrue(error.getMessage().contains("ISO-8601"));
    // a year too far for a date in milliseconds is refused the same way, not with an overflow
    for (String farAway : List.of("+999999999-12-31", "+999999999-12-31T00:00:00Z", "+999999999-12-31T00:00:00")) {
      IllegalArgumentException overflow = assertThrows(IllegalArgumentException.class,
                                                       () -> documentMcpTool.listFolderChildren(FOLDER_ID, null, null, farAway));
      assertTrue(overflow.getMessage().contains("ISO-8601"));
    }

    long since = java.time.OffsetDateTime.parse("2026-10-01T10:00:00+02:00").toInstant().toEpochMilli();
    when(documentFileService.getFolderChildNodes(any(), eq(0), eq(DocumentMcpTool.MAX_SCANNED_CHILDREN + 1), anyLong()))
        .thenReturn(List.of(childChangedAt("before", false, since - 1), childChangedAt("after", false, since)));
    assertEquals(List.of("after"),
                 documentMcpTool.listFolderChildren(FOLDER_ID, null, null, "2026-10-01T10:00:00+02:00")
                                .stream()
                                .map(DocumentModel::getId)
                                .toList());
  }

  /**
   * search_documents with updated_since and no query searches the files
   * changed since then, the most recent first; with neither, it searches the
   * folder's files with no date, the most recent first, rather than refusing
   * (EXO-94927).
   * Mutants: the date not set on the filter, the sort not set or ascending,
   * the query still required, a date set with none given.
   *
   * @throws Exception never
   */
  @Test
  public void searchDocumentsUpdatedSinceSearchesTheChangedFilesMostRecentFirst() throws Exception {
    long since = java.time.Instant.parse("2026-10-01T00:00:00Z").toEpochMilli();
    when(documentFileService.search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class),
                                    eq(currentIdentity),
                                    anyInt(),
                                    anyInt())).thenReturn(List.of(fileNode(DOCUMENT_ID, "application/pdf")));

    assertEquals(1, documentMcpTool.searchDocuments(null, null, null, null, FOLDER_ID, null, null, null, "2026-10-01").size());

    verify(documentFileService).search(argThat((org.exoplatform.documents.model.DocumentTimelineFilter filter) -> Long.valueOf(since)
                                                                                                                       .equals(filter.getAfterDate())
        && filter.getSortField() == org.exoplatform.documents.constant.DocumentSortField.MODIFIED_DATE
        && !filter.isAscending()
        && FOLDER_ID.equals(filter.getParentFolderId())), eq(currentIdentity), anyInt(), anyInt());
    assertEquals(1, documentMcpTool.searchDocuments(" ", null, null, null, FOLDER_ID, null, null, null, null).size());
    verify(documentFileService).search(argThat((org.exoplatform.documents.model.DocumentTimelineFilter filter) -> filter.getAfterDate() == null
        && filter.getSortField() == org.exoplatform.documents.constant.DocumentSortField.MODIFIED_DATE
        && !filter.isAscending()
        && FOLDER_ID.equals(filter.getParentFolderId())), eq(currentIdentity), anyInt(), anyInt());
    verify(documentFileService, Mockito.times(2)).search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class),
                                                         any(),
                                                         anyInt(),
                                                         anyInt());
  }

  /**
   * search_documents given only a space and a limit, as the space-activity
   * summary asks, lists that space's files, the most recent first, with no
   * date and the limit asked (EXO-94927); a query keeps the search's own
   * relevance order, and a space the user can't view is still refused before
   * any search.
   * Mutants: the refusal kept, the sort not set or ascending, the newest-first
   * sort applied to a query, the space not set as the owner, the view check
   * dropped.
   *
   * @throws Exception never
   */
  @Test
  public void searchDocumentsWithOnlyASpaceListsItsFilesMostRecentFirst() throws Exception {
    Space space = new Space();
    space.setId(String.valueOf(SPACE_ID));
    space.setPrettyName("engineering");
    when(spaceService.getSpaceById(String.valueOf(SPACE_ID))).thenReturn(space);
    when(spaceService.canViewSpace(eq(space), eq(USERNAME))).thenReturn(true);
    when(identityManager.getOrCreateSpaceIdentity("engineering")).thenReturn(new org.exoplatform.social.core.identity.model.Identity("306"));
    when(documentFileService.search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class),
                                    eq(currentIdentity),
                                    anyInt(),
                                    anyInt())).thenReturn(List.of(fileNode(DOCUMENT_ID, "application/pdf")));

    assertEquals(1, documentMcpTool.searchDocuments(null, null, SPACE_ID, null, null, null, 3, null, null).size());

    verify(documentFileService).search(argThat((org.exoplatform.documents.model.DocumentTimelineFilter filter) -> (filter.getQuery() == null || filter.getQuery().isBlank())
        && filter.getAfterDate() == null
        && filter.getSortField() == org.exoplatform.documents.constant.DocumentSortField.MODIFIED_DATE
        && !filter.isAscending()
        && Long.valueOf(306L).equals(filter.getOwnerId())), eq(currentIdentity), anyInt(), eq(3));

    documentMcpTool.searchDocuments("report", null, SPACE_ID, null, null, null, 3, null, null);
    verify(documentFileService).search(argThat((org.exoplatform.documents.model.DocumentTimelineFilter filter) -> "report".equals(filter.getQuery())
        && filter.getSortField() == null), eq(currentIdentity), anyInt(), eq(3));

    when(spaceService.canViewSpace(eq(space), eq(USERNAME))).thenReturn(false);
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.searchDocuments(null, null, SPACE_ID, null, null, null, 3, null, null));
    verify(documentFileService, Mockito.times(2)).search(any(org.exoplatform.documents.model.DocumentTimelineFilter.class),
                                                         any(),
                                                         anyInt(),
                                                         anyInt());
  }

  /**
   * The listed folders and files carry the rights the storage computed for
   * the user, the owner's being all of them as the repository grants, and a
   * folder its last change; a document whose rights weren't computed leaves
   * them unknown rather than false.
   * Mutants: the rights not copied, edit and delete swapped, unknown rights
   * reported as false, the owner's rights left to the entries, the folder's
   * date dropped.
   *
   * @throws Exception never
   */
  @Test
  public void listedDocumentsCarryTheUsersRightsAndTheFoldersLastChange() throws Exception {
    AbstractNode folder = childChangedAt(FOLDER_ID, true, 1_000L);
    folder.setAcl(new NodePermission(true, true, false, false, null, null, null, null));
    AbstractNode file = childChangedAt(DOCUMENT_ID, false, 1L);
    file.setAcl(new NodePermission(true, false, true, false, null, null, null, null));
    AbstractNode unknown = childChangedAt("unknown", false, 1L);
    AbstractNode owned = childChangedAt("owned", true, 1L);
    owned.setCreatorUserName(USERNAME);
    owned.setAcl(new NodePermission(true, false, false, false, null, null, null, null));
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong())).thenReturn(List.of(folder,
                                                                                                           file,
                                                                                                           unknown,
                                                                                                           owned));

    List<DocumentModel> models;
    // the creator's user card is not what this test checks
    try (MockedStatic<io.meeds.mcp.server.tool.util.UserToolUtils> users = Mockito.mockStatic(io.meeds.mcp.server.tool.util.UserToolUtils.class)) {
      models = documentMcpTool.listFolderChildren(FOLDER_ID, null, null, null);
    }

    assertEquals(Boolean.TRUE, models.get(0).getCanEdit());
    assertEquals(Boolean.FALSE, models.get(0).getCanDelete());
    assertNotNull(((DocumentFolderModel) models.get(0)).getUpdatedDate());
    assertEquals(Boolean.FALSE, models.get(1).getCanEdit());
    assertEquals(Boolean.TRUE, models.get(1).getCanDelete());
    assertEquals(null, models.get(2).getCanEdit());
    assertEquals(null, models.get(2).getCanDelete());
    // the repository grants every right to the owner, whatever the entries say
    assertEquals(Boolean.TRUE, models.get(3).getCanEdit());
    assertEquals(Boolean.TRUE, models.get(3).getCanDelete());
  }

  /**
   * A shortcut listed in a folder carries no rights, its own not being its
   * target's, and names its target, whose id the agent uses to add documents
   * to the shortcut's folder, asking get_document_permissions for its rights
   * there; the other children keep theirs. The same for
   * get_documents_by_folder_id, which lists the same children.
   * Mutants: the shortcut's own rights copied, the target not named, the
   * rights of a plain child dropped.
   *
   * @throws Exception never
   */
  @Test
  public void listedShortcutsCarryTheirTargetAndNoRights() throws Exception {
    AbstractNode shortcut = childChangedAt("shortcut-id", true, 1L);
    shortcut.setSourceID("target-id");
    shortcut.setCreatorUserName(USERNAME);
    shortcut.setAcl(new NodePermission(true, true, true, false, null, null, null, null));
    AbstractNode file = childChangedAt(DOCUMENT_ID, false, 1L);
    file.setAcl(new NodePermission(true, true, false, false, null, null, null, null));
    when(documentFileService.getFolderChildNodes(any(), anyInt(), anyInt(), anyLong())).thenReturn(List.of(shortcut, file));
    Mockito.<List<? extends AbstractNode>>when(documentFileService.getDocumentItems(any(), any(), anyInt(), anyInt(), anyLong(), anyBoolean()))
           .thenReturn(List.of(shortcut, file));

    List<DocumentModel> listed;
    List<DocumentModel> byFolder;
    // the creator's user card is not what this test checks
    try (MockedStatic<io.meeds.mcp.server.tool.util.UserToolUtils> users = Mockito.mockStatic(io.meeds.mcp.server.tool.util.UserToolUtils.class)) {
      listed = documentMcpTool.listFolderChildren(FOLDER_ID, null, null, null);
      byFolder = documentMcpTool.getDocumentsByFolderId(FOLDER_ID, null, null, null, null);
    }

    for (List<DocumentModel> models : List.of(listed, byFolder)) {
      assertEquals("target-id", models.get(0).getShortcutTargetId());
      assertNull(models.get(0).getCanEdit());
      assertNull(models.get(0).getCanDelete());
      assertNull(models.get(1).getShortcutTargetId());
      assertEquals(Boolean.TRUE, models.get(1).getCanEdit());
      assertEquals(Boolean.FALSE, models.get(1).getCanDelete());
    }
  }

  /**
   * Every tool that writes in a folder through the storage's own node lookup
   * refuses a shortcut's id as that folder before writing anything, naming the
   * folder it points to and the argument to pass it as: create_folder,
   * create_document_from_template, move_document, copy_document and
   * create_document_shortcut. A shortcut's id resolves to its target for the
   * reads and the rights, while the storage would write under the shortcut
   * node itself. An upload files through a shortcut into its target:
   * {@link #aShortcutsRightIsItsTargetFolders}.
   * Mutants: the check dropped from any one of the tools, the argument not
   * named.
   *
   * @throws Exception never
   */
  @Test
  public void everyToolWritingInAFolderRefusesAFolderShortcutNamingItsTarget() throws Exception {
    when(documentFileService.getDocumentById("shortcut-id", USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.getRootFolderOwnerId(anyString())).thenReturn(OWNER_ID);

    assertRefusedAsAShortcut(() -> documentMcpTool.createFolder("shortcut-id", "New"), "parent_folder_id");
    assertRefusedAsAShortcut(() -> documentMcpTool.createFolder("shortcut-id", "A/B"), "parent_folder_id");
    assertRefusedAsAShortcut(() -> documentMcpTool.createDocumentFromTemplate("shortcut-id", "Q3 report", "docx"),
                             "parent_folder_id");
    assertRefusedAsAShortcut(() -> documentMcpTool.moveDocument(DOCUMENT_ID, "shortcut-id", null), "destination_folder_id");
    assertRefusedAsAShortcut(() -> documentMcpTool.copyDocument(DOCUMENT_ID, "shortcut-id"), "destination_folder_id");
    assertRefusedAsAShortcut(() -> documentMcpTool.createDocumentShortcut(DOCUMENT_ID, "shortcut-id", null),
                             "destination_folder_id");

    verify(documentFileService, never()).createFolder(anyLong(), any(), any(), any(), anyLong());
    verify(documentFileService, never()).getFolderChildNodes(any(), anyInt(), anyInt(), anyLong());
    verify(documentFileService, never()).createDocumentFromTemplate(anyLong(), any(), any(), any(), any(), anyLong());
    verify(documentFileService, never()).importFiles(any(), any(), any(), any(), any(), any(), anyLong());
    verify(documentFileService, never()).moveDocument(anyLong(), any(), any(), anyLong(), any());
    verify(documentFileService, never()).copyDocument(any(), any(), anyLong());
    verify(documentFileService, never()).createShortcut(any(), any(), any(), any());
  }

  /**
   * A shortcut to a file given as the folder a tool writes in is refused as no
   * folder, naming the file, never as a shortcut to a folder whose id the
   * agent would then pass.
   * Mutant: a shortcut to a file refused as a shortcut to a folder.
   *
   * @throws Exception never
   */
  @Test
  public void aFileShortcutGivenAsTheFolderIsRefusedAsNoFolder() throws Exception {
    when(documentFileService.getDocumentById("file-shortcut-id", USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));

    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                                                  () -> documentMcpTool.moveDocument(DOCUMENT_ID, "file-shortcut-id", null));

    assertTrue(error.getMessage(), error.getMessage().contains("shortcut to the file " + DOCUMENT_ID + ", not a folder"));
    assertTrue(error.getMessage(), error.getMessage().contains("destination_folder_id"));
    assertFalse(error.getMessage(), error.getMessage().contains("shortcut to the folder"));
    verify(documentFileService, never()).moveDocument(anyLong(), any(), any(), anyLong(), any());
  }

  /**
   * A file's own id given as the folder a move writes in is refused as no
   * folder before the move reaches the storage. An upload into a file is
   * {@link #anUploadIntoAFileIsRefused}.
   * Mutant: a node whose id is the one given returned as the folder whatever
   * its kind.
   *
   * @throws Exception never
   */
  @Test
  public void aFileGivenAsTheFolderIsRefusedAsNoFolder() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));

    IllegalArgumentException move = assertThrows(IllegalArgumentException.class,
                                                 () -> documentMcpTool.moveDocument(DOCUMENT_ID, DOCUMENT_ID, null));

    assertTrue(move.getMessage(), move.getMessage().contains("The id " + DOCUMENT_ID + " is a file, not a folder"));
    assertTrue(move.getMessage(), move.getMessage().contains("destination_folder_id"));
    verify(documentFileService, never()).moveDocument(anyLong(), any(), any(), anyLong(), any());
  }

  /**
   * In a call limited to a space, a folder shortcut given as the destination
   * of a move, a copy or a link is refused as a shortcut, naming the folder to
   * pass, not as a destination outside the space: a shortcut node belongs to
   * no space drive.
   * Mutant: the space checked before the destination is resolved.
   *
   * @throws Exception never
   */
  @Test
  public void aCallLimitedToASpaceRefusesAFolderShortcutAsAShortcut() throws Exception {
    String shortcutId = "00000000000000000000000000000005";
    when(documentFileService.getDocumentById(shortcutId, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    lenient().when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    // reached only if the space were checked first: a shortcut node belongs to no space drive
    lenient().when(documentFileService.getDocumentSpaceGroupId(shortcutId)).thenReturn(null);
    scopeSpaceId = 12L;

    for (ThrowingRunnable call : List.<ThrowingRunnable> of(() -> documentMcpTool.moveDocument(DOCUMENT_ID, shortcutId, null),
                                                            () -> documentMcpTool.copyDocument(DOCUMENT_ID, shortcutId),
                                                            () -> documentMcpTool.createDocumentShortcut(DOCUMENT_ID,
                                                                                                         shortcutId,
                                                                                                         null))) {
      IllegalArgumentException error = assertThrows(IllegalArgumentException.class, call);
      assertTrue(error.getMessage(), error.getMessage().contains(shortcutId + " is a shortcut to the folder " + FOLDER_ID));
      assertTrue(error.getMessage(), error.getMessage().contains("destination_folder_id"));
    }
    scopeSpaceId = null;
  }

  /**
   * A file shortcut's id is still taken where a tool acts on a document, not
   * on a folder: a move of that shortcut into a folder goes on. A version
   * added through it is {@link #aFileShortcutIsVersionedAsItsTarget}.
   * Mutant: the folder check applied to the document a tool acts on.
   *
   * @throws Exception never
   */
  @Test
  public void aFileShortcutIsStillTakenAsTheDocumentAToolActsOn() throws Exception {
    when(documentFileService.getDocumentById("file-shortcut-id", USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "text/plain"));
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getRootFolderOwnerId(anyString())).thenReturn(OWNER_ID);

    documentMcpTool.moveDocument("file-shortcut-id", FOLDER_ID, null);

    verify(documentFileService).moveDocument(eq(OWNER_ID),
                                             eq("file-shortcut-id"),
                                             eq("/documents/Projects"),
                                             eq(USER_IDENTITY_ID),
                                             eq("keepBoth"));
  }

  /**
   * Asserts a tool call is refused as given a folder shortcut's id, naming the
   * folder it points to and the argument to pass it as.
   *
   * @param call the tool call
   * @param argumentName the argument the refusal names
   */
  private void assertRefusedAsAShortcut(ThrowingRunnable call, String argumentName) {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, call);
    assertTrue(error.getMessage(), error.getMessage().contains("shortcut-id is a shortcut to the folder " + FOLDER_ID));
    assertTrue(error.getMessage(), error.getMessage().contains(argumentName));
  }

  /**
   * get_document_access lists who has access as the « Manage access » drawer
   * does (EXO-95034), from the drawer's own builder: a full grant, stored as
   * one entry per permission type, is one edit row; a read entry is a view
   * row; a space is one row by its display name, a group by its label; the
   * creator who holds edit is the owner, out of the rows; names only, never
   * an id, a username or an email. Mutants: edit winning over view removed;
   * the creator kept in the rows; an id or a username returned.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentAccessListsTheDrawerRowsByNameOnly() throws Exception {
    FolderNode folder = accessFolder("/Users/j___/john/Private/workflow");
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folder);
    org.exoplatform.social.core.space.model.Space space = new org.exoplatform.social.core.space.model.Space();
    space.setDisplayName("F2 Support");
    when(spaceService.getSpaceByPrettyName("f2_support")).thenReturn(space);

    DocumentAccessModel access = documentMcpTool.getDocumentAccess(FOLDER_ID);

    assertEquals(FOLDER_ID, access.getId());
    assertTrue(access.isFolder());
    assertTrue(access.isAccessShown());
    assertNull(access.getReason());
    assertNull("The user's rights are given beside the list", access.getYourRights());
    assertEquals("specific_collaborators", access.getVisibility());
    assertEquals("John Owner", access.getOwner());
    assertEquals(List.of(new DocumentCollaboratorModel("Alice Martin", "user", "edit"),
                         new DocumentCollaboratorModel("Bob Reader", "user", "view"),
                         new DocumentCollaboratorModel("F2 Support", "space", "edit"),
                         new DocumentCollaboratorModel("Human resources", "group", "view")),
                 access.getCollaborators());
    assertEquals(List.of("name", "type", "access"),
                 java.util.Arrays.stream(DocumentCollaboratorModel.class.getDeclaredFields())
                                 .filter(field -> !java.lang.reflect.Modifier.isStatic(field.getModifiers()))
                                 .map(java.lang.reflect.Field::getName)
                                 .toList());
  }

  /**
   * A document the user can't read is refused as every read is, and nothing
   * of its access is read. Mutant: the lookup's refusal swallowed.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentAccessRefusesADocumentTheUserCantRead() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenThrow(new IllegalAccessException("Node with id folder-42 not accessible to user testuser1"));

    assertThrows(IllegalAccessException.class, () -> documentMcpTool.getDocumentAccess(FOLDER_ID));
    verify(publicDocumentAccessService, never()).hasDocumentPublicAccess(anyString());
  }

  /**
   * A shortcut gets no « Manage access » in Documents: its access is its
   * target's, which the refusal names. Mutant: the shortcut answered with
   * its target's list.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentAccessShowsNoListForAShortcut() throws Exception {
    FolderNode folder = accessFolder("/documents/workflow");
    when(documentFileService.getDocumentById("shortcut-id", USERNAME)).thenReturn(folder);

    DocumentAccessModel access = assertNotShown("shortcut-id", "shortcut_target_id " + FOLDER_ID);
    assertEquals("The user's rights are not the target's", FOLDER_ID, access.getYourRights().getShortcutTargetId());
  }

  /**
   * While an administrator suspends document sharing, Documents offers no
   * « Manage access ». Mutant: the setting not read.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentAccessShowsNoListWhileSharingIsSuspended() throws Exception {
    FolderNode folder = accessFolder("/documents/workflow");
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folder);
    when(settingService.get(Context.GLOBAL.id("sharedDocumentStatus"),
                            Scope.APPLICATION.id("sharedDocumentStatus"),
                            "exo:sharedDocumentStatus")).thenReturn((SettingValue) SettingValue.create("true"));

    assertNotShown(FOLDER_ID, "suspended document sharing");
  }

  /**
   * A connected cloud drive folder gets no « Manage access ». Mutant: the
   * cloud drive check removed.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentAccessShowsNoListForACloudDriveFolder() throws Exception {
    FolderNode folder = accessFolder("/documents/drive");
    folder.setCloudDriveFolder(true);
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folder);

    assertNotShown(FOLDER_ID, "cloud drive folder");
  }

  /**
   * A reader whose entries on the document don't let them edit it sees no
   * list in Documents, only its sharing sign: refused on the drawer's own
   * condition, the node's acl.canEdit, even when the repository's edit check
   * says yes, as it does for the node's owner whatever its entries say.
   * Mutants: the edit check removed; the repository's check used instead.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentAccessShowsNoListToAUserWhoCantEdit() throws Exception {
    FolderNode folder = accessFolder("/documents/workflow");
    NodePermission acl = folder.getAcl();
    folder.setAcl(new NodePermission(true, false, false, false, acl.getPermissions(), null, null, null));
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folder);
    when(documentFileService.hasEditPermissionOnDocument(FOLDER_ID, USER_IDENTITY_ID)).thenReturn(true);

    DocumentAccessModel access = assertNotShown(FOLDER_ID, "its sharing gives you no edit right on it");
    assertTrue("The user's own rights are not the repository's", access.getYourRights().isCanEdit());

    folder.setAcl(null);
    assertNotShown(FOLDER_ID, "its sharing gives you no edit right on it");
  }

  /**
   * A node the platform created in a space gets « Manage access » for an
   * administrator only. Mutants: the system creator check removed; an
   * administrator refused too.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentAccessGivesASpaceSystemNodeToAnAdministratorOnly() throws Exception {
    FolderNode folder = accessFolder("/Groups/spaces/f2_support/Documents/Shared");
    folder.setCreatorUserName("__system");
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folder);

    assertNotShown(FOLDER_ID, "only an administrator manages its access");

    when(userAcl.isAdministrator(currentIdentity)).thenReturn(true);
    assertTrue("An administrator is not shown the list", documentMcpTool.getDocumentAccess(FOLDER_ID).isAccessShown());
  }

  /**
   * A news article's attachments get no « Manage access ». Mutant: the news
   * attachments check removed.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentAccessShowsNoListForANewsAttachment() throws Exception {
    FolderNode folder = accessFolder("/Groups/spaces/f2_support/News Attachments/x");
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folder);

    assertNotShown(FOLDER_ID, "news article's attachments");
  }

  /**
   * Checks a get_document_access answer that shows no list: an answer, not an
   * error, since ai replaces the answer of a turn whose read failed
   * (EXO-95034), with the reason, the user's own rights, and no field of the
   * list nor any name it holds.
   *
   * @param documentId the id get_document_access is given
   * @param reason a part of the reason it must give
   * @return the answer
   * @throws Exception never
   */
  private DocumentAccessModel assertNotShown(String documentId, String reason) throws Exception {
    DocumentAccessModel access = documentMcpTool.getDocumentAccess(documentId);
    assertFalse("The list is shown", access.isAccessShown());
    assertTrue(access.getReason(), access.getReason().contains(reason));
    assertNull(access.getVisibility());
    assertNull(access.getAllSpaceMembersCanEdit());
    assertNull(access.getOwner());
    assertNull(access.getCollaborators());
    assertNotNull("The user's own rights are not given", access.getYourRights());
    assertTrue(access.getYourRights().isCanRead());
    assertEquals(documentId, access.getYourRights().getId());
    String answer = access.toString();
    for (String name : List.of("Alice", "Bob", "Human resources", "F2 Support", "John Owner")) {
      assertFalse(answer, answer.contains(name));
    }
    return access;
  }

  /**
   * @param path the folder's path
   * @return a folder with the id {@link #FOLDER_ID}, created by John Owner,
   *         shared with Alice (a full grant, one entry per permission type),
   *         Bob (read), the F2 Support space (edit) and the Human resources
   *         group (read), its creator holding edit
   */
  private FolderNode accessFolder(String path) {
    FolderNode folder = folderNode(FOLDER_ID);
    folder.setName("workflow");
    folder.setPath(path);
    folder.setCreatorId(5L);
    folder.setCreatorUserName("john");
    org.exoplatform.social.core.identity.model.Identity john = socialIdentity("5", "organization", "john", "John Owner");
    org.exoplatform.social.core.identity.model.Identity alice = socialIdentity("11", "organization", "alice", "Alice Martin");
    org.exoplatform.social.core.identity.model.Identity bob = socialIdentity("12", "organization", "bob", "Bob Reader");
    org.exoplatform.social.core.identity.model.Identity f2 = socialIdentity("13", "space", "f2_support", "F2 Support");
    org.exoplatform.social.core.identity.model.Identity hr = socialIdentity("group:hr", "group", "/platform/hr", "Human resources");
    lenient().when(identityManager.getIdentity(5L)).thenReturn(john);
    List<PermissionEntry> entries = new java.util.ArrayList<>();
    for (String type : List.of("read", "add_node", "set_property", "remove")) {
      entries.add(new PermissionEntry(john, type, PermissionRole.ALL.name()));
      entries.add(new PermissionEntry(alice, type, PermissionRole.ALL.name()));
      entries.add(new PermissionEntry(f2, type, PermissionRole.ALL.name()));
    }
    entries.add(new PermissionEntry(bob, "read", PermissionRole.ALL.name()));
    entries.add(new PermissionEntry(hr, "read", PermissionRole.ALL.name()));
    folder.setAcl(new NodePermission(true, true, true, false, entries, null, null, null));
    // the documents service decides which entries the caller sees: an editor, to whom
    // the list is shown, sees every one
    lenient().when(documentFileService.getCollaborators(any(), any())).thenReturn(entries);
    return folder;
  }

  /**
   * @param id the identity id
   * @param providerId its provider
   * @param remoteId its remote id
   * @param fullName its profile's full name
   * @return the identity
   */
  private static org.exoplatform.social.core.identity.model.Identity socialIdentity(String id,
                                                                                   String providerId,
                                                                                   String remoteId,
                                                                                   String fullName) {
    org.exoplatform.social.core.identity.model.Identity identity = new org.exoplatform.social.core.identity.model.Identity(providerId, remoteId);
    identity.setId(id);
    org.exoplatform.social.core.identity.model.Profile profile = new org.exoplatform.social.core.identity.model.Profile(identity);
    profile.setProperty(org.exoplatform.social.core.identity.model.Profile.FULL_NAME, fullName);
    identity.setProfile(profile);
    return identity;
  }

  /**
   * get_document_permissions takes the edit right from the repository's
   * check for the user, not from the listing's computed flag, and the
   * delete right from the computed one.
   * Mutants: the edit right taken from the acl, the delete right dropped,
   * the folder flag dropped.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentPermissionsTellsTheEditRightTheRepositoryChecks() throws Exception {
    FolderNode folder = folderNode(FOLDER_ID);
    folder.setAcl(new NodePermission(true, true, true, false, null, null, null, null));
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folder);
    when(documentFileService.hasEditPermissionOnDocument(FOLDER_ID, USER_IDENTITY_ID)).thenReturn(false);

    org.exoplatform.documents.mcp.model.DocumentPermissionsModel permissions = documentMcpTool.getDocumentPermissions(FOLDER_ID);

    assertEquals(FOLDER_ID, permissions.getId());
    assertTrue(permissions.isFolder());
    assertTrue(permissions.isCanRead());
    assertFalse(permissions.isCanEdit());
    assertEquals(Boolean.TRUE, permissions.getCanDelete());
  }

  /**
   * get_document_permissions adds the owner's delete right as a listing
   * does, so both tell the same about a document the user owns whose entries
   * grant nothing.
   * Mutants: the owner's delete right left to the entries.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentPermissionsTellsTheOwnersDeleteRightAsAListingDoes() throws Exception {
    FileNode file = fileNode(DOCUMENT_ID, "application/pdf");
    file.setCreatorUserName(USERNAME);
    file.setAcl(new NodePermission(true, false, false, false, null, null, null, null));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(file);
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);

    org.exoplatform.documents.mcp.model.DocumentPermissionsModel permissions = documentMcpTool.getDocumentPermissions(DOCUMENT_ID);

    assertTrue(permissions.isCanEdit());
    assertEquals(Boolean.TRUE, permissions.getCanDelete());
  }

  /**
   * A document added to a folder the user can only read is refused before
   * anything is staged or filed, with a reason naming the folder and the
   * tool that tells the rights.
   * Mutants: the check dropped, or run after the filing.
   *
   * @throws Exception never
   */
  @Test
  public void createDocumentInAReadOnlyFolderIsRefusedBeforeTheImport() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getRootFolderOwnerId(FOLDER_ID)).thenReturn(OWNER_ID);
    when(documentFileService.hasEditPermissionOnDocument(FOLDER_ID, USER_IDENTITY_ID)).thenReturn(false);

    IllegalAccessException error = assertThrows(IllegalAccessException.class,
                                                () -> documentMcpTool.createDocument(FOLDER_ID, "notes.txt", "body"));

    assertTrue(error.getMessage().contains("get_document_permissions"));
    assertTrue(error.getMessage().contains("Projects"));
    verify(uploadService, never()).createUploadResource(any(org.exoplatform.upload.UploadResource.class));
    verify(documentFileService, never()).saveUploadedDocument(any(), any(), any(), any(), anyLong());
  }

  /**
   * get_document_permissions on a shortcut answers for the id asked, names
   * the target its rights are read on, checks the edit right on the target,
   * and leaves the delete right out, deleting the shortcut removing only the
   * shortcut.
   * Mutants: the target's id returned as the one asked, the edit right
   * checked on the shortcut, the target's delete right given.
   *
   * @throws Exception never
   */
  @Test
  public void getDocumentPermissionsOnAShortcutTellsTheTargetsEditRightAndNoDeleteRight() throws Exception {
    String shortcutId = "de0688cd7f00010134384ab7e1b15a40";
    FileNode target = fileNode(DOCUMENT_ID, "application/pdf");
    target.setAcl(new NodePermission(true, true, true, false, null, null, null, null));
    when(documentFileService.getDocumentById(shortcutId, USERNAME)).thenReturn(target);
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(target);
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);

    org.exoplatform.documents.mcp.model.DocumentPermissionsModel permissions = documentMcpTool.getDocumentPermissions(shortcutId);

    assertEquals(shortcutId, permissions.getId());
    assertEquals(DOCUMENT_ID, permissions.getShortcutTargetId());
    assertTrue(permissions.isCanEdit());
    assertEquals(null, permissions.getCanDelete());
    verify(documentFileService, never()).hasEditPermissionOnDocument(eq(shortcutId), anyLong());
    // get_document_by_id on the shortcut leaves its delete right out the same way
    assertEquals(null, documentMcpTool.getDocumentById(shortcutId).getCanDelete());
    assertEquals(Boolean.TRUE, documentMcpTool.getDocumentById(DOCUMENT_ID).getCanDelete());
  }

  private UploadService                  uploadService;

  /** The bytes of each upload filed, read when it is filed, by upload id. */
  private final Map<String, byte[]>      filedBytes   = new HashMap<>();

  /**
   * Stages the uploads the tool registers, and files each one as the given
   * document, keeping the bytes the staged file held when it was filed.
   *
   * @param document the document filed
   * @throws Exception never
   */
  private void fileUploadsAs(FileNode document) throws Exception {
    Map<String, String> locations = new HashMap<>();
    doAnswer(invocation -> {
      org.exoplatform.upload.UploadResource resource = invocation.getArgument(0);
      locations.put(resource.getUploadId(), resource.getStoreLocation());
      return null;
    }).when(uploadService).createUploadResource(any(org.exoplatform.upload.UploadResource.class));
    when(documentFileService.saveUploadedDocument(eq(FOLDER_ID), anyString(), anyString(), any(), eq(USER_IDENTITY_ID)))
        .thenAnswer(invocation -> {
          String uploadId = invocation.getArgument(1);
          filedBytes.put(uploadId, java.nio.file.Files.readAllBytes(java.nio.file.Path.of(locations.get(uploadId))));
          return document;
        });
  }

  /**
   * A text document is filed at once, as the Documents app files an upload,
   * under its name, keeping both files on a conflict, and the staged upload
   * is released.
   * Mutants: the text not the content, the name or the conflict action
   * changed, the upload not released.
   *
   * @throws Exception never
   */
  @Test
  public void createDocumentFilesTheTextAsAnUpload() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    fileUploadsAs(fileNodeNamed("doc-txt", "notes.txt"));

    DocumentModel model = documentMcpTool.createDocument(FOLDER_ID, "notes.txt", "plain text body");

    assertEquals("doc-txt", model.getId());
    ArgumentCaptor<String> uploadId = ArgumentCaptor.forClass(String.class);
    verify(documentFileService).saveUploadedDocument(eq(FOLDER_ID),
                                                     uploadId.capture(),
                                                     eq("notes.txt"),
                                                     eq(UploadConflictAction.KEEP_BOTH),
                                                     eq(USER_IDENTITY_ID));
    assertEquals("plain text body", new String(filedBytes.get(uploadId.getValue()), java.nio.charset.StandardCharsets.UTF_8));
    verify(uploadService).removeUploadResource(uploadId.getValue());
  }

  /**
   * A file over the upload size limit is refused before anything is staged,
   * the limit read from the property the upload forms read.
   * Mutants: the limit unchecked, or not read from the property.
   *
   * @throws Exception never
   */
  @Test
  public void aFileOverTheUploadLimitIsRefused() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    fileUploadsAs(fileNodeNamed("upl-big", "big.bin"));
    // an attached file, the source that carries a file of that size
    attachmentHolds("big.bin", new byte[1024 * 1024 + 1]);
    org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "1");
    try {
      assertTrue(assertThrows(IllegalArgumentException.class,
                              () -> documentMcpTool.uploadDocument(FOLDER_ID, "big.bin", null, null, "activity", "77", null, null)).getMessage()
                                                                                                                          .contains("1 MB"));
    } finally {
      org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "");
    }
    verify(uploadService, never()).createUploadResource(any(org.exoplatform.upload.UploadResource.class));
    verify(documentFileService, never()).saveUploadedDocument(any(), any(), any(), any(), anyLong());
  }

  /**
   * A file sent in pieces is filed by the piece that completes its size, into
   * the folder, under the name and with the conflict action its start
   * announced, the pieces joined in order; the staged upload is released, and
   * the last piece sent again returns the same document without filing it
   * again.
   * Mutants: a piece dropped or doubled, the folder, the name or the action
   * not the start's, the filing run early, twice or not at all, the upload
   * not released.
   *
   * @throws Exception never
   */
  @Test
  public void aFileSentInPiecesIsFiledByItsLastPiece() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    fileUploadsAs(fileNodeNamed("doc-xlsx", "grid.xlsx"));
    String content = java.util.Base64.getEncoder().encodeToString("0123456789".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    DocumentUploadModel upload = documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", 10L, "new_version");
    DocumentUploadModel first = documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 0, content.substring(0, 8));

    assertNull(first.document());
    verify(documentFileService, never()).saveUploadedDocument(any(), any(), any(), any(), anyLong());

    DocumentUploadModel last = documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 1, content.substring(8));

    assertEquals(10, last.receivedBytes());
    assertEquals(2, last.nextIndex());
    assertEquals("doc-xlsx", last.document().getId());
    ArgumentCaptor<String> uploadId = ArgumentCaptor.forClass(String.class);
    verify(documentFileService).saveUploadedDocument(eq(FOLDER_ID),
                                                     uploadId.capture(),
                                                     eq("grid.xlsx"),
                                                     eq(UploadConflictAction.NEW_VERSION),
                                                     eq(USER_IDENTITY_ID));
    assertEquals("0123456789", new String(filedBytes.get(uploadId.getValue()), java.nio.charset.StandardCharsets.UTF_8));
    verify(uploadService).removeUploadResource(uploadId.getValue());

    DocumentUploadModel again = documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 1, content.substring(8));

    assertEquals("doc-xlsx", again.document().getId());
    verify(documentFileService).saveUploadedDocument(any(), any(), any(), any(), anyLong());
  }

  /**
   * An upload is refused at its start, before any piece is sent, into a
   * folder the user can only read, without its size, over the upload size
   * limit, with an unknown conflict action, or with a conflict action the
   * name's existing document can't take.
   * Mutants: any of those checks dropped.
   *
   * @throws Exception never
   */
  @Test
  public void anUploadIsRefusedAtItsStart() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));

    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", null, null));
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", DocumentUploadLimit.getMaxBytes() + 1, null));
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", 10L, "rename"));
    // the handler's replacement deletes before it files: it is not offered
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", 10L, "replace"));
    doThrow(new IllegalArgumentException("A folder is named 'grid.xlsx' in this folder")).when(documentFileService)
                                                                                          .checkUploadConflict(FOLDER_ID,
                                                                                                               "grid.xlsx",
                                                                                                               UploadConflictAction.NEW_VERSION,
                                                                                                               USER_IDENTITY_ID);
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", 10L, "new_version"));
    assertEquals(0, documentMcpTool.getChunkedUploads().start(USERNAME, FOLDER_ID, "a.txt", 1, UploadConflictAction.KEEP_BOTH).nextIndex());
    when(documentFileService.hasEditPermissionOnDocument(FOLDER_ID, USER_IDENTITY_ID)).thenReturn(false);
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", 10L, null));
  }

  /**
   * A file that can't be filed ends its upload, its staged upload released,
   * and says so, whatever the refusal: a failure, a right lost before the
   * last piece, a name the conflict action can't take, or a folder gone.
   * Mutants: the upload kept after a failed filing, the upload not released,
   * the refusal swallowed.
   *
   * @throws Exception never
   */
  @Test
  public void aFileThatCantBeFiledEndsItsUpload() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.saveUploadedDocument(eq(FOLDER_ID), anyString(), anyString(), any(), eq(USER_IDENTITY_ID)))
        .thenThrow(new IllegalStateException("The file 'grid.xlsx' couldn't be filed"))
        .thenThrow(new IllegalAccessException("Permission to add a document to the folder is missing"))
        .thenThrow(new IllegalArgumentException("A folder is named 'grid.xlsx' in this folder"))
        .thenThrow(new ObjectNotFoundException("The folder folder-42 doesn't exist"));

    DocumentUploadModel upload = documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", 3L, null);
    IllegalStateException failure = assertThrows(IllegalStateException.class,
                                                  () -> documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 0, "AAAA"));

    assertTrue(failure.getMessage().contains("start it again"));
    verify(uploadService).removeUploadResource(anyString());
    assertTrue(assertThrows(IllegalArgumentException.class,
                            () -> documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 0, "AAAA")).getMessage()
                                                                                                          .contains("No upload"));

    DocumentUploadModel refused = documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", 3L, null);
    assertTrue(assertThrows(IllegalAccessException.class,
                            () -> documentMcpTool.appendDocumentUploadChunk(refused.uploadId(), 0, "AAAA")).getMessage()
                                                                                                         .contains("start it again"));
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.appendDocumentUploadChunk(refused.uploadId(), 0, "AAAA"));

    DocumentUploadModel clashing = documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", 3L, null);
    assertTrue(assertThrows(IllegalArgumentException.class,
                            () -> documentMcpTool.appendDocumentUploadChunk(clashing.uploadId(), 0, "AAAA")).getMessage()
                                                                                                          .contains("start it again"));

    DocumentUploadModel folderGone = documentMcpTool.startDocumentUpload(FOLDER_ID, "grid.xlsx", 3L, null);
    String gone = assertThrows(IllegalStateException.class,
                               () -> documentMcpTool.appendDocumentUploadChunk(folderGone.uploadId(), 0, "AAAA")).getMessage();
    assertTrue(gone.contains("is gone") && gone.contains("start it again"));
  }

  /**
   * A piece over the most base64 characters of one call is refused, as is
   * a piece without its number, a piece cut inside a 4-character group, and
   * a piece that isn't base64; a data: prefix and white space are left out,
   * as upload_document does, and a padded last piece is taken.
   * Mutants: the piece's size unchecked, the group check dropped or refusing
   * a padded piece.
   *
   * @throws Exception never
   */
  @Test
  public void aPieceIsReadAsUploadDocumentReadsBase64() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    fileUploadsAs(fileNodeNamed("doc-bin", "big.bin"));
    DocumentUploadModel upload = documentMcpTool.startDocumentUpload(FOLDER_ID, "big.bin", 10L, null);

    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 0, "A".repeat(DocumentMcpTool.MAX_CHUNK_CHARS + 4)));
    assertThrows(IllegalArgumentException.class, () -> documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), null, "AAAA"));
    assertEquals(3, documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 0, "data:application/octet-stream;base64,AA\nAA").receivedBytes());
    assertEquals(6, documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 1, "data:text/plain,BBBB").receivedBytes());
    assertTrue(assertThrows(IllegalArgumentException.class,
                            () -> documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 2, "aGVsbG")).getMessage()
                                                                                                          .contains("group of 4"));
    assertTrue(assertThrows(IllegalArgumentException.class,
                            () -> documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 2, "a$b!")).getMessage()
                                                                                                        .contains("not valid base64"));
    assertEquals(9, documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 2, "AAAA").receivedBytes());
    assertEquals("doc-bin", documentMcpTool.appendDocumentUploadChunk(upload.uploadId(), 3, "AA==").document().getId());
  }

  /**
   * A file's id given as the folder is refused before anything is staged or
   * sent, by the upload in pieces and by a file sent whole, with the tool that
   * adds a version named.
   * Mutants: the folder check dropped.
   *
   * @throws Exception never
   */
  @Test
  public void anUploadIntoAFileIsRefused() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    lenient().when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    String base64 = java.util.Base64.getEncoder().encodeToString("hello".getBytes());

    assertTrue(assertThrows(IllegalArgumentException.class,
                            () -> documentMcpTool.startDocumentUpload(DOCUMENT_ID, "a.pdf", 10L, null)).getMessage()
                                                                                                      .contains("add_document_version"));
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.uploadDocument(DOCUMENT_ID, "a.pdf", base64, null, null, null, null, null));
    verify(uploadService, never()).createUploadResource(any(org.exoplatform.upload.UploadResource.class));
    verify(documentFileService, never()).saveUploadedDocument(any(), any(), any(), any(), anyLong());
  }

  /**
   * A shortcut to a folder is written in as the folder it targets: the right
   * to add documents is checked on the target, not on the shortcut.
   * Mutants: the right checked on the id given.
   *
   * @throws Exception never
   */
  @Test
  public void aShortcutsRightIsItsTargetFolders() throws Exception {
    when(documentFileService.getDocumentById("shortcut-id", USERNAME)).thenReturn(folderNode("target-id"));
    when(documentFileService.hasEditPermissionOnDocument("target-id", USER_IDENTITY_ID)).thenReturn(true);

    DocumentUploadModel upload = documentMcpTool.startDocumentUpload("shortcut-id", "grid.xlsx", 10L, null);

    assertEquals("shortcut-id", upload.parentFolderId());
    verify(documentFileService, never()).hasEditPermissionOnDocument(eq("shortcut-id"), anyLong());
  }

  /**
   * A new version's content is checked by the upload validators as an
   * upload is, under the file's name and type, before it replaces the file's
   * content; a refusal stores nothing.
   * Mutants: the check dropped, or run after the version is stored.
   *
   * @throws Exception never
   */
  @Test
  public void aNewVersionsContentIsValidatedAsAnUpload() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "image/svg+xml"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    String svg = "<svg onload='alert(1)'/>";
    doThrow(new IllegalArgumentException("The file is refused: Infected file detected")).when(documentFileService)
                                                                                     .validateUploadedContent(anyString(),
                                                                                                              eq("image/svg+xml"),
                                                                                                              eq(svg.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, svg, null, null, null, null, null, null));
    verify(documentFileService, never()).createNewVersion(any(), any(), any());
  }

  /**
   * A file shortcut is versioned as the file it targets: its right is read
   * on the target and the version is stored on the target.
   * Mutants: the right read, or the version stored, on the shortcut's id.
   *
   * @throws Exception never
   */
  @Test
  public void aFileShortcutIsVersionedAsItsTarget() throws Exception {
    when(documentFileService.getDocumentById("shortcut-id", USERNAME)).thenReturn(fileNode("target-id", "text/plain"));
    when(documentFileService.getDocumentById("target-id", USERNAME)).thenReturn(fileNode("target-id", "text/plain"));
    when(documentFileService.hasEditPermissionOnDocument("target-id", USER_IDENTITY_ID)).thenReturn(true);

    documentMcpTool.addDocumentVersion("shortcut-id", "new text", null, null, null, null, null, null);

    verify(documentFileService).createNewVersion(eq("target-id"), eq(USERNAME), any());
    verify(documentFileService, never()).hasEditPermissionOnDocument(eq("shortcut-id"), anyLong());
  }

  /**
   * A new version read from a chat attachment is capped at the upload size
   * limit as the other sources are, the attachment being read unbounded.
   * Mutants: the attachment's size unchecked.
   *
   * @throws Exception never
   */
  @Test
  public void aNewVersionFromAnAttachmentIsCapped() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    when(socialAttachmentService.getAttachmentFileIds(eq("activity"), eq("77"), eq(currentIdentity))).thenReturn(List.of("999"));
    org.exoplatform.commons.file.model.FileItem fileItem = Mockito.mock(org.exoplatform.commons.file.model.FileItem.class);
    org.exoplatform.commons.file.model.FileInfo fileInfo = Mockito.mock(org.exoplatform.commons.file.model.FileInfo.class);
    when(fileItem.getAsByte()).thenReturn(new byte[1024 * 1024 + 1]);
    when(fileItem.getFileInfo()).thenReturn(fileInfo);
    when(fileInfo.getMimetype()).thenReturn("application/pdf");
    when(fileInfo.getName()).thenReturn("big.pdf");
    when(fileService.getFile(999L)).thenReturn(fileItem);

    org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "1");
    try {
      assertThrows(IllegalArgumentException.class,
                   () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, "activity", "77", null, null));
    } finally {
      org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "");
    }
    verify(documentFileService, never()).createNewVersion(any(), any(), any());
  }

  /**
   * Makes the attachment of the activity 77 the given file, readable by the
   * current user.
   *
   * @param name the file's name
   * @param bytes the file's bytes
   * @throws Exception never
   */
  private void attachmentHolds(String name, byte[] bytes) throws Exception {
    when(socialAttachmentService.getAttachmentFileIds(eq("activity"), eq("77"), eq(currentIdentity))).thenReturn(List.of("999"));
    org.exoplatform.commons.file.model.FileItem fileItem = Mockito.mock(org.exoplatform.commons.file.model.FileItem.class);
    org.exoplatform.commons.file.model.FileInfo fileInfo = Mockito.mock(org.exoplatform.commons.file.model.FileInfo.class);
    when(fileItem.getAsByte()).thenReturn(bytes);
    when(fileItem.getFileInfo()).thenReturn(fileInfo);
    lenient().when(fileInfo.getMimetype()).thenReturn("application/octet-stream");
    lenient().when(fileInfo.getName()).thenReturn(name);
    when(fileService.getFile(999L)).thenReturn(fileItem);
  }

  /**
   * A base64 file longer than one call carries is refused before it is
   * decoded, by upload_document and by add_document_version, each naming the
   * tool that sends it in pieces; one of exactly that length is filed. The
   * refused base64 is not valid base64, so a decode would fail with another
   * message, and the decoder is watched not to be called.
   * In a call limited to a space, which is not offered those tools, the
   * refusal of a new version says so instead.
   * Mutants: the guard removed from either tool, moved after the decode, off
   * by one, a refusal that names no tool to send the file in pieces, or one
   * that names them in a call limited to a space.
   *
   * @throws Exception never
   */
  @Test
  public void aBase64FileLongerThanOneCallIsRefusedBeforeItIsDecoded() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    fileUploadsAs(fileNodeNamed("upl-max", "max.bin"));
    String tooLong = "!".repeat(DocumentMcpTool.CHUNK_CHARS + 1);
    String longest = "A".repeat(DocumentMcpTool.CHUNK_CHARS);

    try (MockedStatic<UploadToolUtils> utils = Mockito.mockStatic(UploadToolUtils.class, Mockito.CALLS_REAL_METHODS)) {
      String uploadRefusal = assertThrows(IllegalArgumentException.class,
                                          () -> documentMcpTool.uploadDocument(FOLDER_ID, "big.bin", tooLong, null, null, null, null, null))
                                                                                                                                 .getMessage();
      assertTrue(uploadRefusal, uploadRefusal.contains("at most " + DocumentMcpTool.CHUNK_CHARS));
      assertTrue(uploadRefusal, uploadRefusal.contains("start_document_upload"));
      assertTrue(uploadRefusal, uploadRefusal.contains("append_document_upload_chunk"));
      assertTrue(uploadRefusal, uploadRefusal.contains("start_upload"));

      String versionRefusal = assertThrows(IllegalArgumentException.class,
                                           () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, tooLong, null, null, null, null, null))
                                                                                                                                  .getMessage();
      assertTrue(versionRefusal, versionRefusal.contains("at most " + DocumentMcpTool.CHUNK_CHARS));
      assertTrue(versionRefusal, versionRefusal.contains("start_document_upload"));
      assertTrue(versionRefusal, versionRefusal.contains("on_conflict=new_version"));
      assertTrue(versionRefusal, versionRefusal.contains("start_upload"));

      // a call limited to a space isn't offered the tools that send a file in pieces
      scopeSpaceId = 12L;
      String scopedRefusal = assertThrows(IllegalArgumentException.class,
                                          () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, tooLong, null, null, null, null, null))
                                                                                                                                 .getMessage();
      scopeSpaceId = null;
      assertTrue(scopedRefusal, scopedRefusal.contains("at most " + DocumentMcpTool.CHUNK_CHARS));
      assertTrue(scopedRefusal, scopedRefusal.contains("limited to a space"));
      assertFalse(scopedRefusal, scopedRefusal.contains("start_document_upload"));
      assertFalse(scopedRefusal, scopedRefusal.contains("start_upload"));

      utils.verify(() -> UploadToolUtils.decodeBase64(anyString()), never());
      verify(uploadService, never()).createUploadResource(any(org.exoplatform.upload.UploadResource.class));
      verify(documentFileService, never()).createNewVersion(any(), any(), any());

      documentMcpTool.uploadDocument(FOLDER_ID, "max.bin", longest, null, null, null, null, null);
      documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, longest, null, null, null, null, null);
    }
    verify(documentFileService).saveUploadedDocument(eq(FOLDER_ID), anyString(), eq("max.bin"), any(), eq(USER_IDENTITY_ID));
    verify(documentFileService).createNewVersion(eq(DOCUMENT_ID), eq(USERNAME), any());
  }

  /**
   * A file is read from a URL up to 15 MB, by upload_document and by
   * add_document_version alike, or up to the upload size limit when it is
   * lower; the fetcher's refusal of a larger file is completed with what to
   * do instead, and its other refusals are passed as they are.
   * Mutants: either tool asking the upload size limit, the limit not 15 MB, a
   * lower upload size limit not applied, the refusal of a larger file not
   * completed, or another refusal completed.
   *
   * @throws Exception never
   */
  @Test
  public void aFileIsReadFromAUrlUpTo15MB() throws Exception {
    assertEquals(15L * 1024 * 1024, DocumentUploadLimit.URL_FETCH_MAX_BYTES);
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    fileUploadsAs(fileNodeNamed("upl-url", "report.pdf"));
    String url = "https://example.com/report.pdf";
    String bigUrl = "https://example.com/big.pdf";
    String privateUrl = "https://intranet.example/report.pdf";
    String tooLarge = "The file exceeds the maximum allowed size (15 MB).";
    String privateHost = "URL host is not allowed (it points to a private or internal address).";

    try (MockedStatic<UploadToolUtils> utils = Mockito.mockStatic(UploadToolUtils.class, Mockito.CALLS_REAL_METHODS)) {
      utils.when(() -> UploadToolUtils.fetchUrl(eq(url), anyLong(), any()))
           .thenReturn(new UploadToolUtils.FetchedContent("PDF".getBytes(), "application/pdf", "report.pdf"));
      utils.when(() -> UploadToolUtils.fetchUrl(eq(bigUrl), anyLong(), any())).thenThrow(new IllegalArgumentException(tooLarge));
      utils.when(() -> UploadToolUtils.fetchUrl(eq(privateUrl), anyLong(), any()))
           .thenThrow(new IllegalArgumentException(privateHost));

      documentMcpTool.uploadDocument(FOLDER_ID, "report.pdf", null, url, null, null, null, null);
      documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, url, null, null, null, null);
      utils.verify(() -> UploadToolUtils.fetchUrl(eq(url), eq(DocumentUploadLimit.URL_FETCH_MAX_BYTES), any()), Mockito.times(2));

      for (String refusal : List.of(assertThrows(IllegalArgumentException.class,
                                                 () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, bigUrl, null, null, null, null))
                                                                                                                                .getMessage(),
                                    assertThrows(IllegalArgumentException.class,
                                                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, bigUrl, null, null, null, null))
                                                                                                                                    .getMessage())) {
        assertTrue(refusal, refusal.startsWith(tooLarge));
        assertTrue(refusal, refusal.contains("up to 15 MB"));
        assertTrue(refusal, refusal.contains("start_upload"));
        assertTrue(refusal, refusal.contains("upload_id"));
      }
      assertEquals(privateHost,
                   assertThrows(IllegalArgumentException.class,
                                () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, privateUrl, null, null, null, null)).getMessage());

      // an upload size limit below 15 MB bounds the read, for a new version as for a new file
      org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "1");
      try {
        documentMcpTool.uploadDocument(FOLDER_ID, "report.pdf", null, url, null, null, null, null);
        documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, url, null, null, null, null);
        String refusal = assertThrows(IllegalArgumentException.class,
                                      () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, bigUrl, null, null, null, null))
                                                                                                                              .getMessage();
        assertTrue(refusal, refusal.contains("up to 1 MB"));
      } finally {
        org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "");
      }
      utils.verify(() -> UploadToolUtils.fetchUrl(eq(url), eq(1024L * 1024), any()), Mockito.times(2));
    }
  }

  /** The files the tests staged as uploads, deleted after each test. */
  private final List<java.nio.file.Path> stagedFiles  = new java.util.ArrayList<>();

  /**
   * An attached file whose stored size is over the upload size limit is
   * refused before its bytes are read, by both tools.
   * Mutants: the stored size unchecked, the file read first.
   *
   * @throws Exception never
   */
  @Test
  public void anAttachmentOverTheLimitIsRefusedBeforeItIsRead() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    when(socialAttachmentService.getAttachmentFileIds(eq("activity"), eq("77"), eq(currentIdentity))).thenReturn(List.of("999"));
    org.exoplatform.commons.file.model.FileItem fileItem = Mockito.mock(org.exoplatform.commons.file.model.FileItem.class);
    org.exoplatform.commons.file.model.FileInfo fileInfo = Mockito.mock(org.exoplatform.commons.file.model.FileInfo.class);
    when(fileItem.getFileInfo()).thenReturn(fileInfo);
    when(fileInfo.getSize()).thenReturn(1024L * 1024 + 1);
    when(fileService.getFile(999L)).thenReturn(fileItem);

    org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "1");
    try {
      assertTrue(assertThrows(IllegalArgumentException.class,
                              () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, "activity", "77", null, null)).getMessage()
                                                                                                                             .contains("1 MB"));
      assertThrows(IllegalArgumentException.class,
                   () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, "activity", "77", null, null));
    } finally {
      org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "");
    }
    verify(fileItem, never()).getAsByte();
  }

  // ---------------------------------------------------------------------------
  // A file sent through an upload link (upload_id)
  // ---------------------------------------------------------------------------

  /**
   * Stages one of the current user's uploads: its file on disk holds the
   * given bytes, and the owner-checked accessor answers it for the current
   * user only.
   *
   * @param uploadId the upload id
   * @param fileName the name it was uploaded under
   * @param bytes the file's bytes
   * @param status the upload's status
   * @return the staged file
   * @throws Exception never
   */
  private java.nio.file.Path stagedUpload(String uploadId, String fileName, byte[] bytes, int status) throws Exception {
    java.nio.file.Path file = java.nio.file.Files.createTempFile("upload", ".bin");
    stagedFiles.add(file);
    java.nio.file.Files.write(file, bytes);
    org.exoplatform.upload.UploadResource resource = new org.exoplatform.upload.UploadResource(uploadId);
    resource.setFileName(fileName);
    resource.setMimeType("application/octet-stream");
    resource.setStoreLocation(file.toString());
    resource.setStatus(status);
    when(uploadService.getUploadResource(uploadId, USERNAME)).thenReturn(resource);
    return file;
  }

  /**
   * Deletes the files the tests staged.
   *
   * @throws Exception never
   */
  @org.junit.After
  public void deleteStagedFiles() throws Exception {
    for (java.nio.file.Path file : stagedFiles) {
      java.nio.file.Files.deleteIfExists(file);
    }
  }

  /**
   * A file sent through an upload link is filed from its staged file, by its
   * upload id, under the name it was uploaded under or the name given, with
   * the conflict action given: the tool never reads it nor stages a copy, and
   * releases it through the owner-checked remove once filed. The upload is
   * read through the owner-checked accessor only, its id trimmed, and takes
   * the name it is filed under, which the filing types the file from.
   * Mutants: the id not trimmed, the upload left under its own name, the
   * upload id not handed to the filing, a copy staged, the
   * upload's name or the given name ignored, the conflict action dropped,
   * the remove dropped or not owner-checked, the unchecked accessor used.
   *
   * @throws Exception never
   */
  @Test
  public void anUploadIsFiledFromItsStagedFileWithoutACopy() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    Map<String, String> typedAs = new HashMap<>();
    when(documentFileService.saveUploadedDocument(eq(FOLDER_ID), anyString(), anyString(), any(), eq(USER_IDENTITY_ID)))
        .thenAnswer(invocation -> {
          String uploadId = invocation.getArgument(1);
          typedAs.put(uploadId, uploadService.getUploadResource(uploadId, USERNAME).getFileName());
          return fileNodeNamed("up-doc", "deck.pptx");
        });
    stagedUpload("up-1", "deck.pptx", "PPTX".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
    stagedUpload("up-2", "deck.pptx", "PPTX".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);

    try (MockedStatic<UploadToolUtils> utils = Mockito.mockStatic(UploadToolUtils.class, Mockito.CALLS_REAL_METHODS)) {
      assertEquals("up-doc", documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, null, null, null, " up-1 ").getId());
      documentMcpTool.uploadDocument(FOLDER_ID, "Final deck.pdf", null, null, null, null, "new_version", "up-2");

      utils.verify(() -> UploadToolUtils.materialize(any(), any(), any(), any()), never());
      utils.verify(() -> UploadToolUtils.decodeBase64(any()), never());
    }
    verify(documentFileService).saveUploadedDocument(FOLDER_ID, "up-1", "deck.pptx", UploadConflictAction.KEEP_BOTH, USER_IDENTITY_ID);
    verify(documentFileService).saveUploadedDocument(FOLDER_ID,
                                                     "up-2",
                                                     "Final deck.pdf",
                                                     UploadConflictAction.NEW_VERSION,
                                                     USER_IDENTITY_ID);
    // the filing types the file from the upload's name, which must be the one it is filed under
    assertEquals(Map.of("up-1", "deck.pptx", "up-2", "Final deck.pdf"), typedAs);
    verify(uploadService, never()).createUploadResource(any(org.exoplatform.upload.UploadResource.class));
    verify(uploadService).removeUploadResource("up-1", USERNAME);
    verify(uploadService).removeUploadResource("up-2", USERNAME);
    verify(uploadService, never()).getUploadResource(anyString());
    verify(uploadService, never()).removeUploadResource(anyString());
  }

  /**
   * An upload filed from its upload id is refused under a macOS metadata
   * name, whether the name is the one given or the upload's own, and nothing
   * is filed, as a file sent in one call or in pieces is.
   * Mutant: the refusal removed from the staged-upload filing.
   *
   * @throws Exception never
   */
  @Test
  public void uploadDocumentFromAnUploadIdWithMacOsMetadataNameFails() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    for (String name : new String[] { "__MACOSX", "._photo.png", ".DS_Store" }) {
      stagedUpload("up-given", "deck.pptx", "PPTX".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
      IllegalArgumentException given = assertThrows(IllegalArgumentException.class,
                                                    () -> documentMcpTool.uploadDocument(FOLDER_ID,
                                                                                         name,
                                                                                         null,
                                                                                         null,
                                                                                         null,
                                                                                         null,
                                                                                         null,
                                                                                         "up-given"));
      assertTrue(given.getMessage().contains("'" + name + "' is a macOS metadata name"));

      stagedUpload("up-own", name, "PPTX".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
      IllegalArgumentException own = assertThrows(IllegalArgumentException.class,
                                                  () -> documentMcpTool.uploadDocument(FOLDER_ID,
                                                                                       null,
                                                                                       null,
                                                                                       null,
                                                                                       null,
                                                                                       null,
                                                                                       null,
                                                                                       "up-own"));
      assertTrue(own.getMessage().contains("'" + name + "' is a macOS metadata name"));
    }
    verify(documentFileService, never()).saveUploadedDocument(any(), any(), any(), any(), anyLong());
  }

  /**
   * An upload id the owner-checked accessor doesn't answer for the current
   * user, unknown or another user's, is refused alike by both tools, naming
   * start_upload and get_upload, before anything is filed or versioned, and
   * nothing is removed: another user's upload stays theirs.
   * Mutants: the accessor's answer unchecked, the unchecked accessor used, a
   * refusal naming neither tool, something removed.
   *
   * @throws Exception never
   */
  @Test
  public void anUnknownOrAnotherUsersUploadIsRefused() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    org.exoplatform.upload.UploadResource theirs = new org.exoplatform.upload.UploadResource("theirs");
    theirs.setStatus(org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
    lenient().when(uploadService.getUploadResource("theirs")).thenReturn(theirs);
    lenient().when(uploadService.getUploadResource("theirs", "mary")).thenReturn(theirs);

    for (String refusal : List.of(assertThrows(IllegalArgumentException.class,
                                               () -> documentMcpTool.uploadDocument(FOLDER_ID, "x.pdf", null, null, null, null, null, "theirs"))
                                                                                                                                    .getMessage(),
                                  assertThrows(IllegalArgumentException.class,
                                               () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, null, "theirs"))
                                                                                                                                         .getMessage(),
                                  assertThrows(IllegalArgumentException.class,
                                               () -> documentMcpTool.uploadDocument(FOLDER_ID, "x.pdf", null, null, null, null, null, "unknown"))
                                                                                                                                     .getMessage())) {
      assertTrue(refusal, refusal.contains("start_upload"));
      assertTrue(refusal, refusal.contains("get_upload"));
    }
    verify(documentFileService, never()).saveUploadedDocument(any(), any(), any(), any(), anyLong());
    verify(documentFileService, never()).createNewVersion(any(), any(), any());
    verify(uploadService, never()).removeUploadResource(anyString(), anyString());
    verify(uploadService, never()).removeUploadResource(anyString());
  }

  /**
   * An upload still being sent is refused and left in place for a later
   * call, removing it would delete a file still being written; one that
   * failed is refused and dropped; by both tools.
   * Mutants: the status unchecked, an upload being sent removed, a failed one
   * kept.
   *
   * @throws Exception never
   */
  @Test
  public void anUploadNotCompleteIsRefused() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    stagedUpload("sending", "x.pdf", "PDF".getBytes(), org.exoplatform.upload.UploadResource.UPLOADING_STATUS);
    stagedUpload("failed", "x.pdf", "PDF".getBytes(), org.exoplatform.upload.UploadResource.FAILED_STATUS);

    assertTrue(assertThrows(IllegalStateException.class,
                            () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, null, null, null, "sending")).getMessage()
                                                                                                                         .contains("get_upload"));
    assertThrows(IllegalStateException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, null, "sending"));
    verify(uploadService, never()).removeUploadResource(anyString(), anyString());

    assertTrue(assertThrows(IllegalStateException.class,
                            () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, null, null, null, "failed")).getMessage()
                                                                                                                        .contains("start_upload"));
    assertThrows(IllegalStateException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, null, "failed"));
    verify(uploadService, Mockito.times(2)).removeUploadResource("failed", USERNAME);
    verify(documentFileService, never()).saveUploadedDocument(any(), any(), any(), any(), anyLong());
    verify(documentFileService, never()).createNewVersion(any(), any(), any());
  }

  /**
   * An upload is capped at the upload size limit, measured on its staged
   * file, by both tools: one byte over is refused and dropped, the limit
   * itself is filed; an empty file is refused and dropped.
   * Mutants: the cap removed, off by one, not the upload limit, an empty
   * file filed, a refused upload kept.
   *
   * @throws Exception never
   */
  @Test
  public void anUploadOverTheLimitOrEmptyIsRefusedAndDropped() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    when(documentFileService.saveUploadedDocument(eq(FOLDER_ID), anyString(), anyString(), any(), eq(USER_IDENTITY_ID)))
        .thenReturn(fileNodeNamed("up-max", "max.bin"));
    int limit = 1024 * 1024;
    stagedUpload("over", "over.bin", new byte[limit + 1], org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
    stagedUpload("over-v", "over.bin", new byte[limit + 1], org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
    stagedUpload("max", "max.bin", new byte[limit], org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
    stagedUpload("empty", "empty.bin", new byte[0], org.exoplatform.upload.UploadResource.UPLOADED_STATUS);

    org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "1");
    try {
      assertTrue(assertThrows(IllegalArgumentException.class,
                              () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, null, null, null, "over")).getMessage()
                                                                                                                         .contains("1 MB"));
      assertThrows(IllegalArgumentException.class,
                   () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, null, "over-v"));
      assertThrows(IllegalArgumentException.class,
                   () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, null, null, null, "empty"));
      verify(documentFileService, never()).saveUploadedDocument(any(), any(), any(), any(), anyLong());
      verify(documentFileService, never()).createNewVersion(any(), any(), any());

      documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, null, null, null, "max");
    } finally {
      org.exoplatform.commons.utils.PropertyManager.setProperty(DocumentUploadLimit.PROPERTY_NAME, "");
    }
    verify(documentFileService).saveUploadedDocument(FOLDER_ID, "max", "max.bin", UploadConflictAction.KEEP_BOTH, USER_IDENTITY_ID);
    for (String uploadId : List.of("over", "over-v", "max", "empty")) {
      verify(uploadService).removeUploadResource(uploadId, USERNAME);
    }
  }

  /**
   * An upload id is one source among the others, exclusive of each, for both
   * tools: given with another one, the call is refused before the upload is
   * read, and the upload is left in place.
   * Mutants: the upload id not counted as a source, or read before the
   * count.
   *
   * @throws Exception never
   */
  @Test
  public void anUploadIdIsOneSourceAmongTheOthers() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    String base64 = java.util.Base64.getEncoder().encodeToString("hello".getBytes());

    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.uploadDocument(FOLDER_ID, "x.txt", base64, null, null, null, null, "up-1"));
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.uploadDocument(FOLDER_ID, "x.txt", null, "https://example.com/x.txt", null, null, null, "up-1"));
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, "activity", "77", null, "up-1"));
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, "text", null, null, null, null, null, "up-1"));
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, base64, null, null, null, null, "up-1"));
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, "activity", "77", null, "up-1"));

    verify(uploadService, never()).getUploadResource(anyString(), anyString());
    verify(uploadService, never()).removeUploadResource(anyString(), anyString());
    verify(documentFileService, never()).saveUploadedDocument(any(), any(), any(), any(), anyLong());
    verify(documentFileService, never()).createNewVersion(any(), any(), any());
  }

  /**
   * An upload refused at its filing (a validator, a conflict, the storage) is
   * dropped all the same; a folder the user can't write in is refused before
   * the upload is read, which leaves it in place.
   * Mutants: the remove not in a finally, the folder checked after the read.
   *
   * @throws Exception never
   */
  @Test
  public void anUploadIsDroppedWhenItsFilingFails() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.saveUploadedDocument(eq(FOLDER_ID), anyString(), anyString(), any(), eq(USER_IDENTITY_ID)))
        .thenThrow(new IllegalArgumentException("The file 'x.svg' is refused: Infected file detected"))
        .thenThrow(new IllegalStateException("The file 'x.svg' couldn't be filed"));
    stagedUpload("refused", "x.svg", "<svg/>".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
    stagedUpload("broken", "x.svg", "<svg/>".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
    stagedUpload("kept", "x.svg", "<svg/>".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);

    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, null, null, null, "refused"));
    assertThrows(IllegalStateException.class,
                 () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, null, null, null, "broken"));
    verify(uploadService).removeUploadResource("refused", USERNAME);
    verify(uploadService).removeUploadResource("broken", USERNAME);

    when(documentFileService.hasEditPermissionOnDocument(eq(FOLDER_ID), anyLong())).thenReturn(false);
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, null, null, null, "kept"));
    verify(uploadService, never()).getUploadResource("kept", USERNAME);
    verify(uploadService, never()).removeUploadResource("kept", USERNAME);
  }

  /**
   * A new version from an upload is checked by the upload validators on its
   * staged file, under the versioned file's name and type, then streamed
   * from that file into the version, never read into memory by the tool;
   * the upload is dropped once read, whether the version is added or
   * refused. A file the user can't edit is refused before the upload is
   * read.
   * Mutants: the staged file not validated or validated in memory, the
   * version given a byte array, another file streamed, the remove dropped,
   * the edit right checked after the read.
   *
   * @throws Exception never
   */
  @Test
  public void aNewVersionIsStreamedFromTheStagedUpload() throws Exception {
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    when(documentFileService.getFileVersions(DOCUMENT_ID, USERNAME)).thenReturn(List.of(fileVersion()));
    java.nio.file.Path staged = stagedUpload("up-v", "new.pdf", "PDF v2".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
    List<String> streamed = new java.util.ArrayList<>();
    doAnswer(invocation -> {
      java.io.InputStream content = invocation.getArgument(2);
      assertFalse(content instanceof java.io.ByteArrayInputStream);
      streamed.add(new String(content.readAllBytes()));
      return null;
    }).when(documentFileService).createNewVersion(eq(DOCUMENT_ID), eq(USERNAME), any());

    documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, "from my machine", "up-v");

    assertEquals(List.of("PDF v2"), streamed);
    verify(documentFileService).validateUploadedFile("report.pdf", "application/pdf", staged);
    verify(documentFileService, never()).validateUploadedContent(any(), any(), any());
    verify(documentFileService).updateVersionSummary(DOCUMENT_ID, "version-1", "from my machine", USERNAME);
    verify(uploadService).removeUploadResource("up-v", USERNAME);

    java.nio.file.Path refused = stagedUpload("up-svg", "x.svg", "<svg/>".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
    doThrow(new IllegalArgumentException("The file 'report.pdf' is refused: Infected file detected")).when(documentFileService)
                                                                                                   .validateUploadedFile(any(),
                                                                                                                         any(),
                                                                                                                         eq(refused));
    assertThrows(IllegalArgumentException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, null, "up-svg"));
    verify(uploadService).removeUploadResource("up-svg", USERNAME);
    assertEquals(1, streamed.size());

    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(false);
    stagedUpload("kept", "x.pdf", "PDF".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, null, "kept"));
    verify(uploadService, never()).getUploadResource("kept", USERNAME);
  }

  /**
   * In a call limited to a space, where start_upload is not offered, an
   * upload id is refused by both tools before the upload is read, and when
   * the call's space can't be read too; the upload is left in place. (The
   * server refuses the argument before the tool runs as well, its
   * declaration not accepting it: {@code DocumentToolDefinitionSpaceScopeTest}.)
   * Mutants: the scope unchecked, an unreadable scope taken as unlimited.
   *
   * @throws Exception never
   */
  @Test
  public void anUploadIdIsRefusedInACallLimitedToASpace() throws Exception {
    when(documentFileService.getDocumentById(FOLDER_ID, USERNAME)).thenReturn(folderNode(FOLDER_ID));
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(fileNode(DOCUMENT_ID, "application/pdf"));
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    stagedUpload("up-1", "x.pdf", "PDF".getBytes(), org.exoplatform.upload.UploadResource.UPLOADED_STATUS);

    scopeSpaceId = 12L;
    assertTrue(assertThrows(IllegalAccessException.class,
                            () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, null, "up-1")).getMessage()
                                                                                                                             .contains("limited to a space"));
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.uploadDocument(FOLDER_ID, null, null, null, null, null, null, "up-1"));
    scopeSpaceId = null;
    scopeUnreadable = true;
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, null, "up-1"));
    scopeUnreadable = false;

    verify(uploadService, never()).getUploadResource(anyString(), anyString());
    verify(uploadService, never()).removeUploadResource(anyString(), anyString());
    verify(documentFileService, never()).createNewVersion(any(), any(), any());
    verify(documentFileService, never()).saveUploadedDocument(any(), any(), any(), any(), anyLong());

    documentMcpTool.addDocumentVersion(DOCUMENT_ID, null, null, null, null, null, null, "up-1");
    verify(documentFileService).createNewVersion(eq(DOCUMENT_ID), eq(USERNAME), any());
  }

  /**
   * In a call limited to a space, a search covers that space only, whatever
   * the call names: no space or the scope's own id search the space's drive,
   * another space's id, any space name and a parent folder outside the space
   * are refused before the index is read, a parent folder of the space is
   * searched, a search by name reads the space's drive only, and a search
   * whose space can't be read is refused. A call that isn't limited searches
   * every drive when it names no space (EXO-95282).
   * Mutants: the scope not forced, another space's id let through, a space
   * name let through, the parent folder unchecked or checked inverted, the
   * name search left unscoped, an unreadable scope taken as unlimited.
   *
   * @throws Exception never
   */
  @Test
  public void aSearchLimitedToASpaceSearchesThatSpaceOnly() throws Exception {
    Space legal = new Space();
    legal.setId("12");
    legal.setPrettyName("legal");
    Space other = new Space();
    other.setId("13");
    when(spaceService.getSpaceById("12")).thenReturn(legal);
    when(spaceService.canViewSpace(legal, USERNAME)).thenReturn(true);
    org.exoplatform.social.core.identity.model.Identity legalIdentity = new org.exoplatform.social.core.identity.model.Identity("512");
    when(identityManager.getOrCreateSpaceIdentity("legal")).thenReturn(legalIdentity);
    String legalFolder = "ae0688cd7f00010134384ab7e1b15a49";
    String otherFolder = "fe0688cd7f00010134384ab7e1b15a52";
    when(documentFileService.getDocumentSpaceGroupId(legalFolder)).thenReturn("/spaces/legal");
    when(documentFileService.getDocumentSpaceGroupId(otherFolder)).thenReturn("/spaces/other");
    when(spaceService.getSpaceByGroupId("/spaces/legal")).thenReturn(legal);
    when(spaceService.getSpaceByGroupId("/spaces/other")).thenReturn(other);
    when(documentFileService.search(any(DocumentTimelineFilter.class), any(), anyInt(), anyInt())).thenReturn(List.of());
    ArgumentCaptor<DocumentTimelineFilter> filters = ArgumentCaptor.forClass(DocumentTimelineFilter.class);

    scopeSpaceId = 12L;
    documentMcpTool.searchDocuments("budget", null, null, null, null, null, null, null, null);
    documentMcpTool.searchDocuments("budget", null, 12L, null, null, null, null, null, null);
    documentMcpTool.searchDocuments("budget", null, null, null, legalFolder, null, null, null, null);
    verify(documentFileService, times(3)).search(filters.capture(), any(), anyInt(), anyInt());
    assertEquals(Long.valueOf(512L), filters.getAllValues().get(0).getOwnerId());
    assertEquals(Long.valueOf(512L), filters.getAllValues().get(1).getOwnerId());
    assertEquals(legalFolder, filters.getAllValues().get(2).getParentFolderId());

    Mockito.clearInvocations(documentFileService);
    assertTrue(assertThrows(IllegalAccessException.class,
                            () -> documentMcpTool.searchDocuments("budget", null, 13L, null, null, null, null, null, null))
                                                                                                                           .getMessage()
                                                                                                                           .contains("limited to the space with id 12"));
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.searchDocuments("budget", null, null, "Legal", null, null, null, null, null));
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.searchDocuments("budget", null, null, null, otherFolder, null, null, null, null));
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.searchDocuments(null, "budget.pdf", 13L, null, null, null, null, null, null));
    verify(documentFileService, never()).search(any(DocumentTimelineFilter.class), any(), anyInt(), anyInt());
    verify(documentFileService, never()).findDocumentsByName(any(), any(), anyLong(), anyInt());
    verify(documentFileService, never()).findDocumentsByName(any(), any(), anyLong(), anyInt(), any());

    documentMcpTool.searchDocuments(null, "budget.pdf", null, null, null, null, null, null, null);
    verify(documentFileService).findDocumentsByName(eq("budget.pdf"), eq(512L), eq(USER_IDENTITY_ID), anyInt(), any());

    scopeSpaceId = null;
    scopeUnreadable = true;
    Mockito.clearInvocations(documentFileService);
    assertThrows(IllegalAccessException.class,
                 () -> documentMcpTool.searchDocuments("budget", null, null, null, null, null, null, null, null));
    verify(documentFileService, never()).search(any(DocumentTimelineFilter.class), any(), anyInt(), anyInt());

    scopeUnreadable = false;
    documentMcpTool.searchDocuments("budget", null, null, null, null, null, null, null, null);
    verify(documentFileService).search(filters.capture(), any(), anyInt(), anyInt());
    assertNull(filters.getValue().getOwnerId());
  }

  /**
   * In a call limited to a space, a search names the files of that space only:
   * a search by query, or by a name found as text, asks the storage not to
   * follow the drive's shortcuts, whose targets may lie in another drive, and
   * the name lookup skips a match it answers through such a shortcut when its
   * file lies in another space, before the limit, so the match takes no
   * place in it; a call that isn't limited follows every shortcut and keeps
   * every match (EXO-95282).
   * Mutants: the query search left to follow shortcuts, the name's text
   * search left to, an unlimited call kept from them, a name match of
   * another space kept, every name match dropped, a scoped lookup left
   * unfiltered.
   *
   * @throws Exception never
   */
  @Test
  public void aSearchLimitedToASpaceNamesNoFileOutsideIt() throws Exception {
    Space legal = new Space();
    legal.setId("12");
    legal.setPrettyName("legal");
    when(spaceService.getSpaceById("12")).thenReturn(legal);
    when(spaceService.canViewSpace(legal, USERNAME)).thenReturn(true);
    when(identityManager.getOrCreateSpaceIdentity("legal")).thenReturn(new org.exoplatform.social.core.identity.model.Identity("512"));
    when(documentFileService.search(any(DocumentTimelineFilter.class), any(), anyInt(), anyInt())).thenReturn(List.of());
    ArgumentCaptor<DocumentTimelineFilter> filters = ArgumentCaptor.forClass(DocumentTimelineFilter.class);

    scopeSpaceId = 12L;
    documentMcpTool.searchDocuments("budget", null, null, null, null, null, null, null, null);
    documentMcpTool.searchDocuments(null, "budget.pdf", null, null, null, null, null, null, null);
    scopeSpaceId = null;
    documentMcpTool.searchDocuments("budget", null, null, null, null, null, null, null, null);
    verify(documentFileService, times(3)).search(filters.capture(), any(), anyInt(), anyInt());
    assertEquals(List.of(true, true, false),
                 filters.getAllValues().stream().map(DocumentTimelineFilter::isExcludeShortcutTargets).toList());

    String inSpace = "ae0688cd7f00010134384ab7e1b15a61";
    String elsewhere = "ae0688cd7f00010134384ab7e1b15a62";
    when(documentFileService.getDocumentSpaceGroupId(inSpace)).thenReturn("/spaces/legal");
    when(documentFileService.getDocumentSpaceGroupId(elsewhere)).thenReturn("/spaces/other");
    when(spaceService.getSpaceByGroupId("/spaces/legal")).thenReturn(legal);
    Space other = new Space();
    other.setId("13");
    when(spaceService.getSpaceByGroupId("/spaces/other")).thenReturn(other);
    List<DocumentNameMatch> found = List.of(new DocumentNameMatch(fileNode(inSpace, "application/pdf"), 512L, "/contracts"),
                                            new DocumentNameMatch(fileNode(elsewhere, "application/pdf"), 512L, "/links"));
    when(documentFileService.findDocumentsByName(eq("budget.pdf"), any(), anyLong(), anyInt())).thenReturn(found);
    when(documentFileService.findDocumentsByName(eq("budget.pdf"), any(), anyLong(), anyInt(), any()))
        .thenAnswer(invocation -> {
          Predicate<String> keep = invocation.getArgument(4);
          return found.stream().filter(match -> keep.test(match.document().getId())).toList();
        });

    scopeSpaceId = 12L;
    assertEquals(List.of(inSpace),
                 documentMcpTool.searchDocuments(null, "budget.pdf", null, null, null, null, null, null, null)
                                .stream()
                                .map(DocumentModel::getId)
                                .toList());
    scopeSpaceId = null;
    assertEquals(2, documentMcpTool.searchDocuments(null, "budget.pdf", null, null, null, null, null, null, null).size());
  }

  /**
   * In a call limited to a space, the folder tree keeps the folders of that
   * space's drive only: a folder a shortcut stands for in another drive is
   * left out with the folders under it, and so is a drive whose path only
   * starts like the space's. A call that isn't limited keeps the whole tree
   * and reads no root folder; one whose space can't be read is refused
   * (EXO-95282).
   * Mutants: the pruning removed, applied to the top level only, a path
   * prefix taken without its separator, an unreadable scope taken as
   * unlimited.
   *
   * @throws Exception never
   */
  @Test
  public void aFolderTreeLimitedToASpaceKeepsThatSpacesFolders() throws Exception {
    String drive = "/Groups/spaces/legal/Documents";
    when(documentFileService.getRootFolderOwnerId(FOLDER_ID)).thenReturn(OWNER_ID);
    FolderNode root = folderNode("root-1");
    root.setPath(drive);
    lenient().when(documentFileService.getSpaceRootFolder(eq(12L), eq(currentIdentity))).thenReturn(root);
    FullTreeItem elsewhere = new FullTreeItem("private-1", "Private", "/Users/m___/mary/Private/Plans", null, false, "1");
    FullTreeItem sub = new FullTreeItem("sub-1", "Sub", drive + "/Projects/Sub", List.of(elsewhere), false, "1");
    FullTreeItem otherSpace = new FullTreeItem("other-1",
                                               "Other",
                                               "/Groups/spaces/other/Documents/Plans",
                                               List.of(new FullTreeItem("other-2", "Deep", "/Groups/spaces/other/Documents/Plans/Deep", null, false, "1")),
                                               false,
                                               "1");
    FullTreeItem lookAlike = new FullTreeItem("alike-1", "Alike", drive + "2/Plans", null, false, "1");
    FullTreeItem projects = new FullTreeItem(FOLDER_ID, "Projects", drive + "/Projects", List.of(sub, otherSpace, lookAlike), false, "1");
    when(documentFileService.getFullTreeData(eq(OWNER_ID), eq(FOLDER_ID), any(), eq(USER_IDENTITY_ID), anyBoolean(), anyBoolean()))
                                                                                                                                 .thenReturn(List.of(projects));

    scopeSpaceId = 12L;
    List<DocumentTreeItemModel> tree = documentMcpTool.getFolderTree(FOLDER_ID, true);
    assertEquals(1, tree.size());
    assertEquals(List.of("sub-1"), tree.get(0).children().stream().map(DocumentTreeItemModel::id).toList());
    assertTrue(tree.get(0).children().get(0).children().isEmpty());

    scopeSpaceId = null;
    scopeUnreadable = true;
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.getFolderTree(FOLDER_ID, true));

    scopeUnreadable = false;
    Mockito.clearInvocations(documentFileService);
    tree = documentMcpTool.getFolderTree(FOLDER_ID, true);
    assertEquals(List.of("sub-1", "other-1", "alike-1"), tree.get(0).children().stream().map(DocumentTreeItemModel::id).toList());
    assertEquals(1, tree.get(0).children().get(0).children().size());
    verify(documentFileService, never()).getSpaceRootFolder(anyLong(), any());
  }

  /**
   * In a call limited to a space, a node the platform created for the space
   * (creator {@code __system}) is neither trashed, shared nor publicly
   * linked, as the Documents application keeps those actions from a space
   * member; a call whose space can't be read is refused; a call that isn't
   * limited keeps the storage's own rules (EXO-95280).
   * Mutants: the creator check removed from one of the three tools, an
   * unreadable scope taken as unlimited, an unlimited call checked.
   *
   * @throws Exception never
   */
  @Test
  public void aCallLimitedToASpaceNeitherTrashesNorSharesNorLinksThePlatformsNodes() throws Exception {
    FileNode systemFile = fileNode(DOCUMENT_ID, "application/pdf");
    systemFile.setCreatorUserName("__system");
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(systemFile);
    lenient().when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    Space legal = new Space();
    legal.setId("12");
    lenient().when(spaceService.getSpaceById("12")).thenReturn(legal);
    lenient().when(spaceService.isMember(legal, "mary")).thenReturn(true);

    for (boolean unreadable : List.of(false, true)) {
      scopeSpaceId = unreadable ? null : 12L;
      scopeUnreadable = unreadable;
      assertThrows(IllegalAccessException.class, () -> documentMcpTool.deleteDocument(DOCUMENT_ID));
      assertThrows(IllegalAccessException.class, () -> documentMcpTool.shareDocument(DOCUMENT_ID, "mary", null, null, null));
      assertThrows(IllegalAccessException.class, () -> documentMcpTool.createPublicLink(DOCUMENT_ID, null, null));
    }
    verify(documentFileService, never()).deleteDocument(any(), any(), anyBoolean(), anyLong(), anyLong());
    verify(documentFileService, never()).updatePermissions(any(), any(), anyLong());
    verify(publicDocumentAccessService, never()).createPublicDocumentAccess(anyLong(), any(), any(), anyLong(), anyBoolean());

    scopeSpaceId = null;
    scopeUnreadable = false;
    documentMcpTool.deleteDocument(DOCUMENT_ID);
    verify(documentFileService).deleteDocument(eq("/documents/report.pdf"), eq(DOCUMENT_ID), eq(true), eq(0L), eq(USER_IDENTITY_ID));
  }

  /**
   * In a call limited to a space, a document is shared with a member of that
   * space, or a super manager of spaces, and never with a user outside it
   * nor with a space, the scope's own included; a call that isn't limited
   * shares with anyone the storage lets it (EXO-95280).
   * Mutants: the membership check removed or inverted, the super manager
   * refused, a space recipient let through.
   *
   * @throws Exception never
   */
  @Test
  public void aShareLimitedToASpaceGoesToItsMembersOnly() throws Exception {
    FileNode file = fileNode(DOCUMENT_ID, "application/pdf");
    file.setCreatorUserName(USERNAME);
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(file);
    when(documentFileService.hasEditPermissionOnDocument(DOCUMENT_ID, USER_IDENTITY_ID)).thenReturn(true);
    Space legal = new Space();
    legal.setId("12");
    legal.setPrettyName("legal");
    when(spaceService.getSpaceById("12")).thenReturn(legal);
    when(spaceService.isMember(legal, "mary")).thenReturn(true);
    when(spaceService.isMember(legal, "john")).thenReturn(false);
    when(spaceService.isMember(legal, "root")).thenReturn(false);
    when(spaceService.isSuperManager(legal, "root")).thenReturn(true);
    when(identityManager.getOrCreateUserIdentity("mary")).thenReturn(new org.exoplatform.social.core.identity.model.Identity("201"));
    when(identityManager.getOrCreateUserIdentity("root")).thenReturn(new org.exoplatform.social.core.identity.model.Identity("202"));
    lenient().when(identityManager.getOrCreateUserIdentity("john")).thenReturn(new org.exoplatform.social.core.identity.model.Identity("203"));

    scopeSpaceId = 12L;
    assertTrue(assertThrows(IllegalAccessException.class,
                            () -> documentMcpTool.shareDocument(DOCUMENT_ID, "john", null, null, null)).getMessage()
                                                                                                       .contains("'john' isn't one"));
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.shareDocument(DOCUMENT_ID, null, 12L, null, null));
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.shareDocument(DOCUMENT_ID, null, null, "Legal", null));
    verify(documentFileService, never()).updatePermissions(any(), any(), anyLong());

    documentMcpTool.shareDocument(DOCUMENT_ID, "mary", null, null, false);
    documentMcpTool.shareDocument(DOCUMENT_ID, "root", null, null, false);
    verify(documentFileService).updatePermissions(eq(DOCUMENT_ID), argThat((NodePermission np) -> np.getToShare().containsKey(201L)), eq(USER_IDENTITY_ID));
    verify(documentFileService).updatePermissions(eq(DOCUMENT_ID), argThat((NodePermission np) -> np.getToShare().containsKey(202L)), eq(USER_IDENTITY_ID));

    scopeSpaceId = null;
    documentMcpTool.shareDocument(DOCUMENT_ID, "john", null, null, false);
    verify(documentFileService).updatePermissions(eq(DOCUMENT_ID), argThat((NodePermission np) -> np.getToShare().containsKey(203L)), eq(USER_IDENTITY_ID));
  }

  /**
   * In a call limited to a space, a version is restored only once its file
   * is known, read by the user and not one the platform created for the
   * space; a version of no file is not found; a call whose space can't be
   * read is refused; a call that isn't limited doesn't look the file up.
   * Mutants: the version's file not read, the creator check removed, an
   * unreadable scope taken as unlimited, an unlimited call checked.
   *
   * @throws Exception never
   */
  @Test
  public void aVersionRestoreLimitedToASpaceNeedsItsFile() throws Exception {
    String systemFileId = "ce0688cd7f00010134384ab7e1b15a50";
    FileNode file = fileNode(DOCUMENT_ID, "application/pdf");
    file.setCreatorUserName(USERNAME);
    FileNode systemFile = fileNode(systemFileId, "application/pdf");
    systemFile.setCreatorUserName("__system");
    when(documentFileService.getVersionDocumentId("version-1")).thenReturn(DOCUMENT_ID);
    when(documentFileService.getVersionDocumentId("version-2")).thenReturn(systemFileId);
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(file);
    when(documentFileService.getDocumentById(systemFileId, USERNAME)).thenReturn(systemFile);
    when(documentFileService.restoreVersion(anyString(), eq(USERNAME))).thenReturn(fileVersion());

    scopeSpaceId = 12L;
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.restoreDocumentVersion("version-2"));
    assertThrows(ObjectNotFoundException.class, () -> documentMcpTool.restoreDocumentVersion("version-3"));
    scopeSpaceId = null;
    scopeUnreadable = true;
    assertThrows(IllegalAccessException.class, () -> documentMcpTool.restoreDocumentVersion("version-1"));
    verify(documentFileService, never()).restoreVersion(any(), any());

    scopeUnreadable = false;
    Mockito.clearInvocations(documentFileService);
    documentMcpTool.restoreDocumentVersion("version-2");
    verify(documentFileService, never()).getVersionDocumentId(any());

    scopeSpaceId = 12L;
    assertEquals("version-1", documentMcpTool.restoreDocumentVersion("version-1").id());
    verify(documentFileService).restoreVersion("version-1", USERNAME);
  }

}
