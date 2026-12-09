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

import java.util.Locale;

import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.portal.application.localization.LocalizationFilter;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.service.LinkProvider;

import io.meeds.portal.security.service.SecuritySettingService;

/**
 * Applies to a deleted user, in the REST and AI-tool entities and in the
 * collaborator notifications (push, mail, PWA), the display policy of the
 * platform's own user entities (social {@code EntityBuilder}, and
 * {@code LinkProvider#getProfileLink} for a profile link): a deleted user always
 * shows the neutral default avatar, and, when the administrator enabled the
 * account deletion anonymization, the label the administrator configured
 * (resolved against the language of the request) in place of the user's name.
 * Nothing is rewritten in the storage, which keeps the real values: the policy
 * is applied each time a name or an avatar is turned into what is shown.
 * <p>
 * A deleted user keeps its identity: {@code IdentityManager#getIdentity}
 * returns it with {@link Identity#isDeleted()} true, so a check on {@code null}
 * alone never tells it apart.
 */
public class DeletedUserUtils {

  private DeletedUserUtils() {
    // Utils
  }

  /**
   * @param identity an identity, may be null
   * @return true when the identity is the one of a deleted user
   */
  public static boolean isDeletedUser(Identity identity) {
    return identity != null && identity.isUser() && identity.isDeleted();
  }

  /**
   * @param identity the identity the name belongs to, may be null
   * @param fullName the real full name of the identity
   * @param locale the language to read the label in, null for the language of
   *          the current request, or the default one outside a request
   * @return the full name to show: the administrator's label for a deleted user
   *         when the anonymization is enabled, else the real full name
   */
  public static String getFullName(Identity identity, String fullName, Locale locale) {
    if (isDeletedUser(identity)) {
      SecuritySettingService securitySettingService = ExoContainerContext.getService(SecuritySettingService.class);
      if (securitySettingService.isAccountDeletionAnonymizationEnabled()) {
        return securitySettingService.getDeletedUserLabel(locale == null ? LocalizationFilter.getCurrentLocale() : locale);
      }
    }
    return fullName;
  }

  /**
   * @param identity the identity the name belongs to, may be null
   * @param fullName the real full name of the identity
   * @return the full name to show, read in the language of the current request
   * @see #getFullName(Identity, String, Locale)
   */
  public static String getFullName(Identity identity, String fullName) {
    return getFullName(identity, fullName, null);
  }

  /**
   * @param identity the identity the avatar belongs to, may be null
   * @param avatarUrl the real avatar url of the identity
   * @return the avatar url to show: the default avatar for a deleted user,
   *         whatever the anonymization setting, else the real avatar url
   */
  public static String getAvatarUrl(Identity identity, String avatarUrl) {
    return isDeletedUser(identity) ? LinkProvider.PROFILE_DEFAULT_AVATAR_URL : avatarUrl;
  }

}
