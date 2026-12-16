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
package org.exoplatform.documents.rest.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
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

import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.model.FileVersion;
import org.exoplatform.documents.model.NodePermission;
import org.exoplatform.documents.model.PermissionEntry;
import org.exoplatform.documents.model.PermissionRole;
import org.exoplatform.documents.rest.model.AbstractNodeEntity;
import org.exoplatform.documents.rest.model.FileVersionEntity;
import org.exoplatform.documents.rest.model.FileVersionsEntity;
import org.exoplatform.documents.rest.model.IdentityEntity;
import org.exoplatform.documents.rest.model.PermissionEntryEntity;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.PublicDocumentAccessService;
import org.exoplatform.portal.application.localization.LocalizationFilter;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.service.LinkProvider;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.metadata.MetadataService;

import io.meeds.portal.security.service.SecuritySettingService;

/**
 * What the REST entities of a document show of a deleted creator, modifier,
 * owner and collaborator: the platform's rule for a deleted user, the one
 * social's own user entities apply, whatever the identity is read from (its
 * id, or the path of the document).
 */
public class EntityBuilderDeletedUserTest {

  private static final String                DELETED_LABEL  = "Deleted user";

  private static final String                REAL_AVATAR    = "/portal/rest/v1/social/users/%s/avatar";

  private DocumentFileService                documentFileService;

  private SpaceService                       spaceService;

  private IdentityManager                    identityManager;

  private MetadataService                    metadataService;

  private PublicDocumentAccessService        publicDocumentAccessService;

  private SecuritySettingService             securitySettingService;

  private MockedStatic<ExoContainerContext>  containerContext;

  private MockedStatic<LocalizationFilter>   localizationFilter;

  @BeforeEach
  public void setUp() {
    documentFileService = mock(DocumentFileService.class);
    spaceService = mock(SpaceService.class);
    identityManager = mock(IdentityManager.class);
    metadataService = mock(MetadataService.class);
    publicDocumentAccessService = mock(PublicDocumentAccessService.class);
    securitySettingService = mock(SecuritySettingService.class);
    when(securitySettingService.getDeletedUserLabel(any())).thenReturn(DELETED_LABEL);
    containerContext = Mockito.mockStatic(ExoContainerContext.class);
    containerContext.when(() -> ExoContainerContext.getService(SecuritySettingService.class)).thenReturn(securitySettingService);
    localizationFilter = Mockito.mockStatic(LocalizationFilter.class);
    localizationFilter.when(LocalizationFilter::getCurrentLocale).thenReturn(Locale.FRENCH);
  }

  @AfterEach
  public void tearDown() {
    localizationFilter.close();
    containerContext.close();
  }

  /**
   * With the anonymization enabled, the creator, the modifier and the owner
   * of a document, read from their identity id, show the administrator's
   * label read in the language of the request and the default avatar, and
   * keep their ids.
   * Mutants: the label not applied in the name or in the full name, the
   * avatar kept, the deleted flag not read, the language of the request not
   * used.
   */
  @Test
  public void aDeletedCreatorModifierAndOwnerAreAnonymizedWhenTheOptionIsOn() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    FileNode file = file(11, 12, 13);
    stubById(11, user("11", "creator", true));
    stubById(12, user("12", "modifier", true));
    stubById(13, user("13", "owner", true));

    AbstractNodeEntity entity = toEntity(file);

    assertAnonymized(entity.getCreatorIdentity(), "11", "creator", true);
    assertAnonymized(entity.getModifierIdentity(), "12", "modifier", true);
    assertAnonymized(entity.getOwnerIdentity(), "13", "owner", true);
    Mockito.verify(securitySettingService, Mockito.atLeastOnce()).getDeletedUserLabel(Locale.FRENCH);
  }

  /**
   * With the anonymization disabled, a deleted user keeps its name and only
   * its avatar becomes the default one.
   * Mutants: the label applied whatever the option, the avatar kept.
   */
  @Test
  public void aDeletedCreatorModifierAndOwnerKeepTheirNameButNotTheirAvatarWhenTheOptionIsOff() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(false);
    FileNode file = file(11, 12, 13);
    stubById(11, user("11", "creator", true));
    stubById(12, user("12", "modifier", true));
    stubById(13, user("13", "owner", true));

    AbstractNodeEntity entity = toEntity(file);

    assertAnonymized(entity.getCreatorIdentity(), "11", "creator", false);
    assertAnonymized(entity.getModifierIdentity(), "12", "modifier", false);
    assertAnonymized(entity.getOwnerIdentity(), "13", "owner", false);
    Mockito.verify(securitySettingService, never()).getDeletedUserLabel(any());
  }

  /**
   * A live creator, modifier and owner keep their name and their avatar, and
   * the anonymization setting is not even read.
   * Mutants: the rule applied to every user, whatever its deleted flag.
   */
  @Test
  public void aLiveCreatorModifierAndOwnerAreShownAsTheyAre() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    FileNode file = file(11, 12, 13);
    stubById(11, user("11", "creator", false));
    stubById(12, user("12", "modifier", false));
    stubById(13, user("13", "owner", false));

    AbstractNodeEntity entity = toEntity(file);

    for (IdentityEntity shown : List.of(entity.getCreatorIdentity(), entity.getModifierIdentity(), entity.getOwnerIdentity())) {
      assertEquals("Jane " + shown.getRemoteId(), shown.getFullname());
      assertEquals("Jane " + shown.getRemoteId(), shown.getName());
      assertEquals(REAL_AVATAR.formatted(shown.getRemoteId()), shown.getAvatar());
    }
    containerContext.verify(() -> ExoContainerContext.getService(SecuritySettingService.class), never());
  }

  /**
   * The owner of a document that stores no owner id is the user whose drive
   * holds it, read from the document's path: a deleted user is anonymized
   * there too.
   * Mutants: the rule dropped from the identity-to-entity conversion that
   * path owners and collaborators go through.
   */
  @Test
  public void aDeletedOwnerReadFromThePathIsAnonymized() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    FileNode file = file(0, 0, 0);
    file.setPath("/Users/o___/ow___/own___/owner/Private/Documents/report.docx");
    Identity owner = user("13", "owner", true);
    when(identityManager.getOrCreateUserIdentity("owner")).thenReturn(owner);

    AbstractNodeEntity entity = toEntity(file);

    assertAnonymized(entity.getOwnerIdentity(), "13", "owner", true);
  }

  /**
   * A deleted user stays in the access list of a document: it shows
   * anonymized there, next to a live collaborator shown as it is.
   * Mutants: the rule dropped from the identity-to-entity conversion that
   * path owners and collaborators go through, the deleted flag read on the
   * wrong collaborator.
   */
  @Test
  public void aDeletedCollaboratorIsAnonymizedInTheAccessListNextToALiveOne() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    FileNode file = file(0, 0, 0);
    file.setPath("/Users/o___/ow___/own___/owner/Private/Documents/report.docx");
    Identity owner = user("13", "owner", false);
    when(identityManager.getOrCreateUserIdentity("owner")).thenReturn(owner);
    Identity deleted = user("21", "gone", true);
    Identity live = user("22", "here", false);
    file.setAcl(new NodePermission(true,
                                   true,
                                   true,
                                   false,
                                   List.of(new PermissionEntry(deleted, "read", PermissionRole.ALL.name()),
                                           new PermissionEntry(live, "read", PermissionRole.ALL.name())),
                                   null,
                                   null,
                                   null));
    // the caller can edit the document: the service gives them every entry
    when(documentFileService.getCollaborators(any(), any())).thenAnswer(invocation -> ((NodePermission) invocation.getArgument(0)).getPermissions());

    AbstractNodeEntity entity = toEntity(file);

    List<PermissionEntryEntity> collaborators = entity.getAcl().getCollaborators();
    assertEquals(2, collaborators.size());
    IdentityEntity shownDeleted = collaborators.stream()
                                               .map(PermissionEntryEntity::getIdentity)
                                               .filter(i -> "gone".equals(i.getRemoteId()))
                                               .findFirst()
                                               .orElseThrow();
    IdentityEntity shownLive = collaborators.stream()
                                            .map(PermissionEntryEntity::getIdentity)
                                            .filter(i -> "here".equals(i.getRemoteId()))
                                            .findFirst()
                                            .orElseThrow();
    assertEquals(DELETED_LABEL, shownDeleted.getName());
    assertEquals(LinkProvider.PROFILE_DEFAULT_AVATAR_URL, shownDeleted.getAvatar());
    assertEquals("Jane here", shownLive.getName());
    assertEquals(REAL_AVATAR.formatted("here"), shownLive.getAvatar());
  }

  /**
   * The author of a version who was deleted since shows the administrator's
   * label, read in the language of the request, in place of its name when the
   * anonymization of deleted accounts is enabled; its login stays.
   * Mutants: the author's identity not read, the deleted flag not read, the
   * label not applied, the language of the request not used.
   */
  @Test
  public void theAuthorOfAVersionWhoWasDeletedShowsTheLabelWhenTheOptionIsOn() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    Identity gone = user("21", "gone", true);
    when(identityManager.getOrCreateUserIdentity("gone")).thenReturn(gone);

    FileVersionEntity version = EntityBuilder.toVersionEntity(identityManager, version("gone", "Jane gone"));

    assertEquals("gone", version.getAuthor());
    assertEquals(DELETED_LABEL, version.getAuthorFullName());
    Mockito.verify(securitySettingService).getDeletedUserLabel(Locale.FRENCH);
  }

  /**
   * With the anonymization disabled, the author of a version who was deleted
   * since keeps its name.
   * Mutants: the label applied whatever the option.
   */
  @Test
  public void theAuthorOfAVersionWhoWasDeletedKeepsTheNameWhenTheOptionIsOff() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(false);
    Identity gone = user("21", "gone", true);
    when(identityManager.getOrCreateUserIdentity("gone")).thenReturn(gone);

    FileVersionEntity version = EntityBuilder.toVersionEntity(identityManager, version("gone", "Jane gone"));

    assertEquals("gone", version.getAuthor());
    assertEquals("Jane gone", version.getAuthorFullName());
    Mockito.verify(securitySettingService, never()).getDeletedUserLabel(any());
  }

  /**
   * The versions of a file show each author as it is: the one who was deleted
   * with the label, a live one and a version with no author with their name.
   * Mutants: the rule dropped from the list conversion, the label applied to
   * every author, an author's identity read for a version with no author.
   */
  @Test
  public void theVersionsOfAFileShowEachAuthorAsItIs() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    Identity gone = user("21", "gone", true);
    Identity here = user("22", "here", false);
    when(identityManager.getOrCreateUserIdentity("gone")).thenReturn(gone);
    when(identityManager.getOrCreateUserIdentity("here")).thenReturn(here);

    FileVersionsEntity versions = EntityBuilder.toVersionEntities(identityManager,
                                                                  List.of(version("gone", "Jane gone"),
                                                                          version("here", "Jane here"),
                                                                          version(null, "Unknown")));

    assertEquals(3, versions.getVersions().size());
    assertEquals(DELETED_LABEL, versions.getVersions().get(0).getAuthorFullName());
    assertEquals("Jane here", versions.getVersions().get(1).getAuthorFullName());
    assertEquals("Unknown", versions.getVersions().get(2).getAuthorFullName());
    Mockito.verify(identityManager, never()).getOrCreateUserIdentity(null);
  }

  private FileVersion version(String author, String authorFullName) {
    FileVersion version = new FileVersion();
    version.setId("version-" + author);
    version.setAuthor(author);
    version.setAuthorFullName(authorFullName);
    return version;
  }

  private AbstractNodeEntity toEntity(FileNode file) {
    AbstractNodeEntity entity = EntityBuilder.toDocumentItemEntity(documentFileService,
                                                                   identityManager,
                                                                   spaceService,
                                                                   metadataService,
                                                                   publicDocumentAccessService,
                                                                   file,
                                                                   "creator,modifier,owner",
                                                                   1L);
    assertNotNull(entity);
    return entity;
  }

  private void assertAnonymized(IdentityEntity shown, String id, String remoteId, boolean anonymizedName) {
    assertNotNull(shown);
    assertEquals(id, shown.getId());
    assertEquals(remoteId, shown.getRemoteId());
    assertEquals(OrganizationIdentityProvider.NAME, shown.getProviderId());
    String expectedName = anonymizedName ? DELETED_LABEL : "Jane " + remoteId;
    assertEquals(expectedName, shown.getName());
    if (shown.getFullname() != null) {
      assertEquals(expectedName, shown.getFullname());
    }
    assertEquals(LinkProvider.PROFILE_DEFAULT_AVATAR_URL, shown.getAvatar());
  }

  private FileNode file(long creatorId, long modifierId, long ownerId) {
    FileNode file = new FileNode();
    file.setId("fileId");
    file.setPath("/Groups/spaces/team/Documents/report.docx");
    file.setCreatorId(creatorId);
    file.setModifierId(modifierId);
    file.setOwnerId(ownerId);
    return file;
  }

  private void stubById(long id, Identity identity) {
    when(identityManager.getIdentity(id)).thenReturn(identity);
  }

  private Identity user(String id, String remoteId, boolean deleted) {
    Identity identity = new Identity(OrganizationIdentityProvider.NAME, remoteId);
    identity.setId(id);
    identity.setDeleted(deleted);
    Profile profile = mock(Profile.class);
    when(profile.getFullName()).thenReturn("Jane " + remoteId);
    when(profile.getAvatarUrl()).thenReturn(REAL_AVATAR.formatted(remoteId));
    identity.setProfile(profile);
    return identity;
  }

}
