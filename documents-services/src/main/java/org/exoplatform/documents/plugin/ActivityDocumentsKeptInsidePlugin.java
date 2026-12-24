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
 *
*/
package org.exoplatform.documents.plugin;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.identity.model.Identity;

import io.meeds.social.space.security.plugin.ActivityDocumentsGuardPlugin;

/**
 * Decides, before social stores an activity, a comment or a share copy, the
 * documents it adds to a stream under "Keep documents inside the space"
 * (eXip 7.3.0.51, row #11), as
 * {@link DocumentFileService#checkActivityDocuments} decides them. Social
 * collects it from every addon's beans: it carries {@code @Service} under a
 * name of its own and is not final.
 */
@Service(ActivityDocumentsKeptInsidePlugin.BEAN_NAME)
public class ActivityDocumentsKeptInsidePlugin implements ActivityDocumentsGuardPlugin {

  public static final String  BEAN_NAME = "documentsActivityDocumentsGuardPlugin";

  @Autowired
  private DocumentFileService documentFileService;

  /**
   * {@inheritDoc} The documents are read through the session of the user
   * acting in the thread, a system session when no user acts, in a job's
   * thread or the system's: social passes no user.
   */
  @Override
  public void checkActivityDocuments(Identity streamOwner, ExoSocialActivity activity, ExoSocialActivity storedActivity) {
    documentFileService.checkActivityDocuments(streamOwner, activity, storedActivity, getActingAclIdentity());
  }

  /**
   * @return the security identity of the user acting in the thread; null when
   *         no user acts, in a job's thread or the system's
   */
  private static org.exoplatform.services.security.Identity getActingAclIdentity() {
    ConversationState conversationState = ConversationState.getCurrent();
    org.exoplatform.services.security.Identity aclIdentity = conversationState == null ? null : conversationState.getIdentity();
    return aclIdentity == null || IdentityConstants.SYSTEM.equals(aclIdentity.getUserId()) ? null : aclIdentity;
  }

}
