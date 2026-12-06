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
package org.exoplatform.documents.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.portal.application.localization.LocalizationFilter;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.identity.provider.SpaceIdentityProvider;
import org.exoplatform.social.core.service.LinkProvider;

import io.meeds.portal.security.service.SecuritySettingService;

/**
 * The display rule applied to a deleted user: the default avatar always, the
 * administrator's label for the name when the anonymization is enabled, the
 * real values otherwise and for any other identity.
 */
class DeletedUserUtilsTest {

  private static final String REAL_NAME   = "Jane Doe";

  private static final String REAL_AVATAR = "/portal/rest/v1/social/users/jdoe/avatar";

  private static final String LABEL       = "Deleted user";

  private SecuritySettingService      securitySettingService;

  private MockedStatic<ExoContainerContext> containerContext;

  private MockedStatic<LocalizationFilter>  localizationFilter;

  @BeforeEach
  void setUp() {
    securitySettingService = mock(SecuritySettingService.class);
    containerContext = Mockito.mockStatic(ExoContainerContext.class);
    containerContext.when(() -> ExoContainerContext.getService(SecuritySettingService.class)).thenReturn(securitySettingService);
    localizationFilter = Mockito.mockStatic(LocalizationFilter.class);
  }

  @AfterEach
  void tearDown() {
    localizationFilter.close();
    containerContext.close();
  }

  @Test
  void aDeletedUserShowsTheLabelWhenTheAnonymizationIsEnabled() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    when(securitySettingService.getDeletedUserLabel(Locale.FRENCH)).thenReturn(LABEL);

    assertEquals(LABEL, DeletedUserUtils.getFullName(user(true), REAL_NAME, Locale.FRENCH));
  }

  @Test
  void aDeletedUserKeepsItsNameWhenTheAnonymizationIsDisabled() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(false);

    assertEquals(REAL_NAME, DeletedUserUtils.getFullName(user(true), REAL_NAME, Locale.FRENCH));
    verify(securitySettingService, never()).getDeletedUserLabel(any());
  }

  @Test
  void aLiveUserKeepsItsNameWhateverTheAnonymizationSetting() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    when(securitySettingService.getDeletedUserLabel(any())).thenReturn(LABEL);

    assertEquals(REAL_NAME, DeletedUserUtils.getFullName(user(false), REAL_NAME, Locale.FRENCH));
    assertEquals(REAL_NAME, DeletedUserUtils.getFullName(null, REAL_NAME, Locale.FRENCH));
    assertEquals(REAL_NAME, DeletedUserUtils.getFullName(space(true), REAL_NAME, Locale.FRENCH));
    containerContext.verify(() -> ExoContainerContext.getService(SecuritySettingService.class), never());
  }

  @Test
  void theLabelIsReadInTheLanguageOfTheRequestWhenNoLanguageIsGiven() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    localizationFilter.when(LocalizationFilter::getCurrentLocale).thenReturn(Locale.GERMAN);
    when(securitySettingService.getDeletedUserLabel(Locale.GERMAN)).thenReturn(LABEL);
    when(securitySettingService.getDeletedUserLabel(Locale.FRENCH)).thenReturn("not this one");

    assertEquals(LABEL, DeletedUserUtils.getFullName(user(true), REAL_NAME));
    assertEquals(LABEL, DeletedUserUtils.getFullName(user(true), REAL_NAME, null));
    assertEquals("not this one", DeletedUserUtils.getFullName(user(true), REAL_NAME, Locale.FRENCH));
  }

  @Test
  void aDeletedUserAlwaysShowsTheDefaultAvatar() {
    // the anonymization setting does not matter to the avatar
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(false);

    assertEquals(LinkProvider.PROFILE_DEFAULT_AVATAR_URL, DeletedUserUtils.getAvatarUrl(user(true), REAL_AVATAR));
    verify(securitySettingService, never()).isAccountDeletionAnonymizationEnabled();
  }

  @Test
  void aLiveUserKeepsItsAvatar() {
    assertEquals(REAL_AVATAR, DeletedUserUtils.getAvatarUrl(user(false), REAL_AVATAR));
    assertEquals(REAL_AVATAR, DeletedUserUtils.getAvatarUrl(null, REAL_AVATAR));
    assertEquals(REAL_AVATAR, DeletedUserUtils.getAvatarUrl(space(true), REAL_AVATAR));
  }

  @Test
  void onlyAUserIdentityFlaggedDeletedIsADeletedUser() {
    assertTrue(DeletedUserUtils.isDeletedUser(user(true)));
    assertFalse(DeletedUserUtils.isDeletedUser(user(false)));
    assertFalse(DeletedUserUtils.isDeletedUser(space(true)));
    assertFalse(DeletedUserUtils.isDeletedUser(null));
  }

  private static Identity user(boolean deleted) {
    Identity identity = new Identity(OrganizationIdentityProvider.NAME, "jdoe");
    identity.setDeleted(deleted);
    return identity;
  }

  private static Identity space(boolean deleted) {
    Identity identity = new Identity(SpaceIdentityProvider.NAME, "marketing");
    identity.setDeleted(deleted);
    return identity;
  }

}
