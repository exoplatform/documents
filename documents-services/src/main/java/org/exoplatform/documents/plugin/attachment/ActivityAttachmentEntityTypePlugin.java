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
package org.exoplatform.documents.plugin.attachment;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.services.attachments.service.AttachmentEntityTypePlugin;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.activity.model.ActivityStream;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.social.space.security.service.SpaceSecurityService;

/**
 * Names the space an activity's attachment lies in: the space of the stream it
 * is posted in, a comment's being its activity's. Its poster and its user, and
 * a comment's, see it even out of the space (ActivityManagerImpl#isActivityViewable):
 * when one of them is not a committed member of the space, the activity lies in
 * no space alone ({@link #OUTSIDE_SPACES}), as a task does (eXip 7.3.0.51, row
 * #13). A user's stream lies in no space, and so does an activity that cannot
 * be read. The wider audience an activity type plugin may give is not read.
 */
public class ActivityAttachmentEntityTypePlugin extends AttachmentEntityTypePlugin {

  public static final String   ENTITY_TYPE = "activity";

  private static final Log     LOG         = ExoLogger.getLogger(ActivityAttachmentEntityTypePlugin.class);

  private ActivityManager      activityManager;

  private IdentityManager      identityManager;

  private SpaceService         spaceService;

  private SpaceSecurityService spaceSecurityService;

  public ActivityAttachmentEntityTypePlugin() {
  }

  ActivityAttachmentEntityTypePlugin(ActivityManager activityManager,
                                     IdentityManager identityManager,
                                     SpaceService spaceService,
                                     SpaceSecurityService spaceSecurityService) {
    this.activityManager = activityManager;
    this.identityManager = identityManager;
    this.spaceService = spaceService;
    this.spaceSecurityService = spaceSecurityService;
  }

  @Override
  public String getEntityType() {
    return ENTITY_TYPE;
  }

  @Override
  public Set<Long> getEntitySpaceIds(long entityId) {
    try {
      ExoSocialActivity activity = getActivityManager().getActivity(String.valueOf(entityId));
      if (activity == null) {
        return Set.of();
      }
      Set<String> viewerIds = new LinkedHashSet<>();
      addViewers(viewerIds, activity);
      ExoSocialActivity streamActivity = activity;
      if (StringUtils.isNotBlank(activity.getParentId())) {
        streamActivity = getActivityManager().getActivity(activity.getParentId());
        if (streamActivity == null) {
          return Set.of();
        }
        addViewers(viewerIds, streamActivity);
      }
      ActivityStream stream = streamActivity.getActivityStream();
      Space space = stream != null && ActivityStream.Type.SPACE.equals(stream.getType()) ? getSpaceService().getSpaceByPrettyName(stream.getPrettyId())
                                                                                          : null;
      if (space == null) {
        return Set.of();
      }
      Set<String> usernames = new HashSet<>();
      for (String viewerId : viewerIds) {
        Identity identity = getIdentityManager().getIdentity(viewerId);
        if (identity == null) {
          // a viewer that cannot be told stays outside the space
          return Set.of(space.getSpaceId(), OUTSIDE_SPACES);
        } else if (identity.isUser()) {
          usernames.add(identity.getRemoteId());
        }
      }
      if (!usernames.isEmpty() && !getSpaceSecurityService().getCommittedMembers(space.getSpaceId(), usernames).containsAll(usernames)) {
        return Set.of(space.getSpaceId(), OUTSIDE_SPACES);
      }
      return Set.of(space.getSpaceId());
    } catch (RuntimeException e) {
      LOG.warn("The space of activity {} could not be read: a document its space keeps inside is not attached to it", entityId, e);
      return Set.of();
    }
  }

  private void addViewers(Set<String> viewerIds, ExoSocialActivity activity) {
    if (StringUtils.isNotBlank(activity.getPosterId())) {
      viewerIds.add(activity.getPosterId());
    }
    if (StringUtils.isNotBlank(activity.getUserId())) {
      viewerIds.add(activity.getUserId());
    }
  }

  private ActivityManager getActivityManager() {
    if (activityManager == null) {
      activityManager = ExoContainerContext.getService(ActivityManager.class);
    }
    return activityManager;
  }

  private IdentityManager getIdentityManager() {
    if (identityManager == null) {
      identityManager = ExoContainerContext.getService(IdentityManager.class);
    }
    return identityManager;
  }

  private SpaceService getSpaceService() {
    if (spaceService == null) {
      spaceService = ExoContainerContext.getService(SpaceService.class);
    }
    return spaceService;
  }

  private SpaceSecurityService getSpaceSecurityService() {
    if (spaceSecurityService == null) {
      spaceSecurityService = ExoContainerContext.getService(SpaceSecurityService.class);
    }
    return spaceSecurityService;
  }

}
