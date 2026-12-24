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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.services.attachments.service.AttachmentEntityTypePlugin;
import org.exoplatform.social.core.activity.model.ActivityStream;
import org.exoplatform.social.core.activity.model.ActivityStreamImpl;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.activity.model.ExoSocialActivityImpl;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.social.space.security.service.SpaceSecurityService;

/**
 * An activity lies in its stream's space, a comment in its activity's; when
 * its poster or its user, or a comment's, is not a committed member of that
 * space, it lies in no space alone, as a task does. A user's stream, an
 * activity that is not found or cannot be read lie in none; a viewer that
 * cannot be told stays outside (eXip 7.3.0.51, row #13). Mutants: the viewers
 * not read, the comment's own poster left out, a space identity counted as a
 * user, the read failure rethrown.
 */
class ActivityAttachmentEntityTypePluginTest {

  private static final long          OUTSIDE              = AttachmentEntityTypePlugin.OUTSIDE_SPACES;

  private final ActivityManager      activityManager      = mock(ActivityManager.class);

  private final IdentityManager      identityManager      = mock(IdentityManager.class);

  private final SpaceService         spaceService         = mock(SpaceService.class);

  private final SpaceSecurityService spaceSecurityService = mock(SpaceSecurityService.class);

  private ActivityAttachmentEntityTypePlugin plugin;

  @BeforeEach
  void setUp() {
    plugin = new ActivityAttachmentEntityTypePlugin(activityManager, identityManager, spaceService, spaceSecurityService);
    Space space = new Space();
    space.setId(7L);
    when(spaceService.getSpaceByPrettyName("team")).thenReturn(space);
    user("1", "member");
    user("2", "outsider");
    Identity spaceIdentity = new Identity("space", "team");
    spaceIdentity.setId("3");
    when(identityManager.getIdentity("3")).thenReturn(spaceIdentity);
    when(spaceSecurityService.getCommittedMembers(any(Long.class), any())).thenAnswer(invocation -> {
      Collection<String> usernames = invocation.getArgument(1);
      return usernames.stream().filter("member"::equals).collect(Collectors.toSet());
    });
  }

  @Test
  void anActivityLiesInItsStreamSpaceAlonePostedByAMember() {
    when(activityManager.getActivity("10")).thenReturn(activity(null, "1", "1", ActivityStream.Type.SPACE, "team"));
    when(activityManager.getActivity("11")).thenReturn(activity(null, "2", "1", ActivityStream.Type.SPACE, "team"));
    when(activityManager.getActivity("12")).thenReturn(activity(null, "1", "2", ActivityStream.Type.SPACE, "team"));
    when(activityManager.getActivity("13")).thenReturn(activity(null, "3", "1", ActivityStream.Type.SPACE, "team"));
    when(activityManager.getActivity("14")).thenReturn(activity(null, "1", "1", ActivityStream.Type.USER, "member"));
    when(activityManager.getActivity("15")).thenReturn(activity(null, "9", "1", ActivityStream.Type.SPACE, "team"));
    when(activityManager.getActivity("16")).thenThrow(new IllegalStateException("unreadable"));

    assertEquals("activity", plugin.getEntityType());
    assertEquals(Set.of(7L), plugin.getEntitySpaceIds(10));
    // a poster or a user out of the space sees it too
    assertEquals(Set.of(7L, OUTSIDE), plugin.getEntitySpaceIds(11));
    assertEquals(Set.of(7L, OUTSIDE), plugin.getEntitySpaceIds(12));
    // a space posting in its own stream is no user
    assertEquals(Set.of(7L), plugin.getEntitySpaceIds(13));
    // a user's stream
    assertEquals(Set.of(), plugin.getEntitySpaceIds(14));
    // a poster that cannot be told
    assertEquals(Set.of(7L, OUTSIDE), plugin.getEntitySpaceIds(15));
    // not found, unreadable
    assertEquals(Set.of(), plugin.getEntitySpaceIds(17));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(16));
  }

  @Test
  void aCommentLiesInItsActivityStreamSpace() {
    when(activityManager.getActivity("10")).thenReturn(activity(null, "1", "1", ActivityStream.Type.SPACE, "team"));
    when(activityManager.getActivity("20")).thenReturn(activity("10", "1", "1", null, null));
    when(activityManager.getActivity("21")).thenReturn(activity("10", "2", "2", null, null));
    when(activityManager.getActivity("22")).thenReturn(activity("missing", "1", "1", null, null));
    when(activityManager.getActivity("11")).thenReturn(activity(null, "2", "2", ActivityStream.Type.SPACE, "team"));
    when(activityManager.getActivity("23")).thenReturn(activity("11", "1", "1", null, null));

    assertEquals(Set.of(7L), plugin.getEntitySpaceIds(20));
    // the comment's own poster out of the space
    assertEquals(Set.of(7L, OUTSIDE), plugin.getEntitySpaceIds(21));
    // its activity's poster out of the space
    assertEquals(Set.of(7L, OUTSIDE), plugin.getEntitySpaceIds(23));
    // its activity not found
    assertEquals(Set.of(), plugin.getEntitySpaceIds(22));
  }

  private void user(String id, String username) {
    Identity identity = new Identity("organization", username);
    identity.setId(id);
    when(identityManager.getIdentity(id)).thenReturn(identity);
  }

  private static ExoSocialActivity activity(String parentId, String posterId, String userId, ActivityStream.Type type, String prettyId) {
    ExoSocialActivity activity = new ExoSocialActivityImpl();
    activity.setParentId(parentId);
    activity.setPosterId(posterId);
    activity.setUserId(userId);
    if (type != null) {
      ActivityStream stream = new ActivityStreamImpl();
      stream.setType(type);
      stream.setPrettyId(prettyId);
      activity.setActivityStream(stream);
    }
    return activity;
  }

}
