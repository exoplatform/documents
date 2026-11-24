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
package org.exoplatform.documents.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import org.exoplatform.documents.service.RecycleBinService;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.documents.mcp.model.DocumentFileModel;
import org.exoplatform.documents.mcp.model.DocumentVersionModel;
import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.model.FileVersion;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.PublicDocumentAccessService;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.services.attachments.service.AttachmentService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.metadata.favorite.FavoriteService;
import org.exoplatform.upload.UploadService;

import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.util.UserToolUtils;
import io.meeds.portal.security.service.SecuritySettingService;
import io.meeds.social.translation.service.TranslationService;

/**
 * The users the document tools return as the creator and the last modifier of
 * a document: a deleted user is never returned as a profile, but as the
 * platform shows it, its name replaced by the administrator's label when the
 * anonymization of deleted accounts is enabled; any other user is returned
 * through the user card, with its profile.
 */
public class DocumentMcpToolDeletedUserTest {

  private static final String               USERNAME      = "testuser1";

  private static final String               DOCUMENT_ID   = "be0688cd7f00010134384ab7e1b15a48";

  private static final String               DELETED_LABEL = "Deleted user";

  private static final long                 MODIFIER_ID   = 77L;

  private DocumentFileService               documentFileService;

  private IdentityManager                   identityManager;

  private SecuritySettingService            securitySettingService;

  private DocumentMcpTool                   documentMcpTool;

  private MockedStatic<UserToolUtils>       userToolUtils;

  private MockedStatic<ExoContainerContext> containerContext;

  @BeforeEach
  public void setUp() {
    documentFileService = mock(DocumentFileService.class);
    identityManager = mock(IdentityManager.class);
    securitySettingService = mock(SecuritySettingService.class);
    when(securitySettingService.getDeletedUserLabel(Locale.ENGLISH)).thenReturn(DELETED_LABEL);
    Identity currentUser = new Identity(OrganizationIdentityProvider.NAME, USERNAME);
    currentUser.setId("100");
    when(identityManager.getOrCreateUserIdentity(USERNAME)).thenReturn(currentUser);
    containerContext = Mockito.mockStatic(ExoContainerContext.class);
    containerContext.when(() -> ExoContainerContext.getService(SecuritySettingService.class)).thenReturn(securitySettingService);
    userToolUtils = Mockito.mockStatic(UserToolUtils.class);

    documentMcpTool = new DocumentMcpTool(documentFileService,
                                          mock(AttachmentService.class),
                                          mock(org.exoplatform.social.attachment.AttachmentService.class),
                                          mock(org.exoplatform.commons.file.services.FileService.class),
                                          identityManager,
                                          mock(SpaceService.class),
                                          mock(TranslationService.class),
                                          mock(ProfilePropertyService.class),
                                          mock(UserACL.class),
                                          mock(UserPortalConfigService.class),
                                          mock(UploadService.class),
                                          mock(PublicDocumentAccessService.class),
                                          mock(FavoriteService.class),
                                          mock(RecycleBinService.class),
                                          mock(SettingService.class)) {
      @Override
      public org.exoplatform.services.security.Identity getCurrentUserAclIdentity() {
        return new org.exoplatform.services.security.Identity(USERNAME);
      }

      @Override
      public Locale getCurrentUserLocale() {
        return Locale.ENGLISH;
      }
    };
  }

  @AfterEach
  public void tearDown() {
    userToolUtils.close();
    containerContext.close();
  }

  /**
   * The creator, read from its login, and the last modifier, read from its
   * identity id, are given as the minimal model of a deleted user, with the
   * label in place of the name: no user card is built for them, and nothing of
   * their profile reaches the agent.
   * Mutants: the deleted flag not read on the creator or on the modifier, the
   * profile still built for it, the label not applied, the profile fields
   * copied into the minimal model.
   *
   * @throws Exception never
   */
  @Test
  public void aDeletedCreatorAndModifierAreNotReturnedAsProfilesAndShowTheLabelWhenTheOptionIsOn() throws Exception {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    stubDocument("gone-creator");
    stubIdentity(MODIFIER_ID, "gone-modifier", true, false);
    stubIdentityByLogin("gone-creator", "gone-creator", 76L, true, false);

    DocumentFileModel model = (DocumentFileModel) documentMcpTool.getDocumentById(DOCUMENT_ID);

    assertMinimal(model.getCreatedUser(), "gone-creator", DELETED_LABEL);
    assertMinimal(model.getLastUpdaterUser(), "gone-modifier", DELETED_LABEL);
    userToolUtils.verifyNoInteractions();
  }

  /**
   * With the anonymization disabled, a deleted user keeps its name, as in the
   * platform's own entities, and still is never returned as a profile.
   * Mutants: the label applied whatever the option, the profile built.
   *
   * @throws Exception never
   */
  @Test
  public void aDeletedCreatorAndModifierKeepTheirNameWithoutTheirProfileWhenTheOptionIsOff() throws Exception {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(false);
    stubDocument("gone-creator");
    stubIdentity(MODIFIER_ID, "gone-modifier", true, false);
    stubIdentityByLogin("gone-creator", "gone-creator", 76L, true, false);

    DocumentFileModel model = (DocumentFileModel) documentMcpTool.getDocumentById(DOCUMENT_ID);

    assertMinimal(model.getCreatedUser(), "gone-creator", "Jane gone-creator");
    assertMinimal(model.getLastUpdaterUser(), "gone-modifier", "Jane gone-modifier");
    Mockito.verify(securitySettingService, never()).getDeletedUserLabel(any());
    userToolUtils.verifyNoInteractions();
  }

  /**
   * An account disabled before its deletion shows as deleted, whether or not
   * the identity says it is enabled: the deleted flag decides, never the
   * enabled one.
   * Mutants: the deleted check replaced by a check on the enabled flag.
   *
   * @throws Exception never
   */
  @Test
  public void aDeletedUserWhoseIdentityIsStillEnabledIsAlsoNotReturnedAsAProfile() throws Exception {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    stubDocument("gone-creator");
    stubIdentity(MODIFIER_ID, "gone-modifier", true, true);
    stubIdentityByLogin("gone-creator", "gone-creator", 76L, true, true);

    DocumentFileModel model = (DocumentFileModel) documentMcpTool.getDocumentById(DOCUMENT_ID);

    assertMinimal(model.getCreatedUser(), "gone-creator", DELETED_LABEL);
    assertMinimal(model.getLastUpdaterUser(), "gone-modifier", DELETED_LABEL);
  }

  /**
   * A live user, and a disabled one that is not deleted, are returned through
   * the user card, disabled users included: the anonymization setting is
   * not even read.
   * Mutants: the minimal model given to every user, the disabled users
   * excluded.
   *
   * @throws Exception never
   */
  @Test
  public void aLiveOrDisabledCreatorAndModifierAreReturnedWithTheirProfile() throws Exception {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    stubDocument("live-creator");
    stubIdentity(MODIFIER_ID, "disabled-modifier", false, false);
    stubIdentityByLogin("live-creator", "live-creator", 76L, false, true);
    UserModel liveCard = new UserModel();
    liveCard.setUsername("live-creator");
    UserModel disabledCard = new UserModel();
    disabledCard.setUsername("disabled-modifier");
    userToolUtils.when(() -> UserToolUtils.toUserModel(any(), any(), any(), any(), any(), eq("live-creator"), any(), any(), anyBoolean()))
                 .thenReturn(liveCard);
    userToolUtils.when(() -> UserToolUtils.toUserModel(any(), any(), any(), any(), any(), eq("disabled-modifier"), any(), any(), anyBoolean()))
                 .thenReturn(disabledCard);

    DocumentFileModel model = (DocumentFileModel) documentMcpTool.getDocumentById(DOCUMENT_ID);

    assertSame(liveCard, model.getCreatedUser());
    assertSame(disabledCard, model.getLastUpdaterUser());
    userToolUtils.verify(() -> UserToolUtils.toUserModel(any(), any(), any(), any(), any(), eq("live-creator"), any(), any(), eq(true)));
    userToolUtils.verify(() -> UserToolUtils.toUserModel(any(), any(), any(), any(), any(), eq("disabled-modifier"), any(), any(), eq(true)));
    containerContext.verify(() -> ExoContainerContext.getService(SecuritySettingService.class), never());
  }

  /**
   * The versions of a document name a deleted author with the label, read in
   * the language of the answer, with the other labels of the tool, when the
   * anonymization is enabled; a live author and a version with no author keep
   * their name.
   * Mutants: the author's identity not read, the label not applied, applied
   * to every author, the language of the request used in place of the tool's.
   *
   * @throws Exception never
   */
  @Test
  public void theVersionsOfADocumentShowADeletedAuthorWithTheLabelWhenTheOptionIsOn() throws Exception {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    stubDocument("someone");
    stubIdentityByLogin("gone", "gone", 76L, true, false);
    stubIdentityByLogin("here", "here", 78L, false, true);
    stubVersions(version("gone", "Jane gone"), version("here", "Jane here"), version(null, "Unknown"));

    List<DocumentVersionModel> versions = documentMcpTool.listDocumentVersions(DOCUMENT_ID);

    assertEquals(3, versions.size());
    assertEquals("gone", versions.get(0).author());
    assertEquals(DELETED_LABEL, versions.get(0).authorFullName());
    assertEquals("Jane here", versions.get(1).authorFullName());
    assertEquals("Unknown", versions.get(2).authorFullName());
    Mockito.verify(identityManager, never()).getOrCreateUserIdentity(null);
  }

  /**
   * With the anonymization disabled, a deleted author of a version keeps its
   * name.
   * Mutants: the label applied whatever the option.
   *
   * @throws Exception never
   */
  @Test
  public void theVersionsOfADocumentShowADeletedAuthorWithItsNameWhenTheOptionIsOff() throws Exception {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(false);
    stubDocument("someone");
    stubIdentityByLogin("gone", "gone", 76L, true, false);
    stubVersions(version("gone", "Jane gone"));

    List<DocumentVersionModel> versions = documentMcpTool.listDocumentVersions(DOCUMENT_ID);

    assertEquals("Jane gone", versions.get(0).authorFullName());
    Mockito.verify(securitySettingService, never()).getDeletedUserLabel(any());
  }

  private void stubVersions(FileVersion... versions) {
    when(documentFileService.getFileVersions(DOCUMENT_ID, USERNAME)).thenReturn(List.of(versions));
  }

  private FileVersion version(String author, String authorFullName) {
    FileVersion version = new FileVersion();
    version.setId("version-" + author);
    version.setAuthor(author);
    version.setAuthorFullName(authorFullName);
    return version;
  }

  private void assertMinimal(UserModel user, String login, String displayName) {
    assertNotNull(user);
    assertEquals(login, user.getUsername());
    assertEquals(login, user.getLoginId());
    assertEquals(displayName, user.getDisplayName());
    assertNull(user.getAvatarUrl());
    assertNull(user.getBannerUrl());
    assertNull(user.getAboutMe());
    assertNull(user.getProfilePageUrl());
    assertNull(user.getFirstName());
    assertNull(user.getLastName());
    assertNull(user.getCountry());
    assertNull(user.getCity());
    assertNull(user.getCompany());
    assertNull(user.getDepartment());
    assertNull(user.getTeam());
    assertNull(user.getPosition());
    assertNull(user.getExperiences());
    assertFalse(user.isGuest());
  }

  private void stubDocument(String creatorUserName) throws Exception {
    FileNode file = new FileNode();
    file.setId(DOCUMENT_ID);
    file.setName("report.pdf");
    file.setPath("/documents/report.pdf");
    file.setCreatorUserName(creatorUserName);
    file.setModifierId(MODIFIER_ID);
    when(documentFileService.getDocumentById(DOCUMENT_ID, USERNAME)).thenReturn(file);
  }

  private void stubIdentity(long id, String login, boolean deleted, boolean enabled) {
    Identity identity = user(String.valueOf(id), login, deleted, enabled);
    when(identityManager.getIdentity(id)).thenReturn(identity);
    when(identityManager.getOrCreateUserIdentity(login)).thenReturn(identity);
  }

  private void stubIdentityByLogin(String login, String remoteId, long id, boolean deleted, boolean enabled) {
    Identity identity = user(String.valueOf(id), remoteId, deleted, enabled);
    when(identityManager.getOrCreateUserIdentity(login)).thenReturn(identity);
  }

  private Identity user(String id, String login, boolean deleted, boolean enabled) {
    Identity identity = new Identity(OrganizationIdentityProvider.NAME, login);
    identity.setId(id);
    identity.setDeleted(deleted);
    identity.setEnable(enabled);
    Profile profile = mock(Profile.class);
    when(profile.getFullName()).thenReturn("Jane " + login);
    identity.setProfile(profile);
    return identity;
  }

}
