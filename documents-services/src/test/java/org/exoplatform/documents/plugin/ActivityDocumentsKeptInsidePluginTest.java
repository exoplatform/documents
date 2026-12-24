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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Modifier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.stereotype.Service;

import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.activity.model.ExoSocialActivityImpl;
import org.exoplatform.social.core.identity.model.Identity;

import io.meeds.social.space.security.exception.ActivityAttachmentRefusedException;
import io.meeds.social.space.security.plugin.ActivityDocumentsGuardPlugin;

@ExtendWith(MockitoExtension.class)
class ActivityDocumentsKeptInsidePluginTest {

  @Mock
  private DocumentFileService               documentFileService;

  @InjectMocks
  private ActivityDocumentsKeptInsidePlugin plugin;

  @Test
  void theDocumentsAreDecidedByTheDocumentsService() {
    Identity streamOwner = new Identity("space", "team");
    ExoSocialActivity activity = new ExoSocialActivityImpl();
    ExoSocialActivity storedActivity = new ExoSocialActivityImpl();

    plugin.checkActivityDocuments(streamOwner, activity, storedActivity);

    // whichever user the thread carries: the next test pins it
    verify(documentFileService).checkActivityDocuments(eq(streamOwner), eq(activity), eq(storedActivity), any());
  }

  /**
   * Social passes no user: the plugin passes the user acting in the thread,
   * whose session reads the documents, and none when no user acts, in a
   * thread with no conversation or the system's (eXip 7.3.0.51, row #11).
   * Mutants: no user passed; the system's identity passed; a thread with no
   * conversation failing.
   */
  @Test
  void theDocumentsAreReadAsTheUserActingInTheThread() {
    Identity streamOwner = new Identity("space", "team");
    ExoSocialActivity activity = new ExoSocialActivityImpl();
    ConversationState current = ConversationState.getCurrent();
    try {
      org.exoplatform.services.security.Identity john = new org.exoplatform.services.security.Identity("john");
      ConversationState.setCurrent(new ConversationState(john));
      plugin.checkActivityDocuments(streamOwner, activity, null);
      verify(documentFileService).checkActivityDocuments(streamOwner, activity, null, john);

      ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity(IdentityConstants.SYSTEM)));
      plugin.checkActivityDocuments(streamOwner, activity, null);
      ConversationState.setCurrent(null);
      plugin.checkActivityDocuments(streamOwner, activity, null);
      verify(documentFileService, times(2)).checkActivityDocuments(streamOwner, activity, null, null);
    } finally {
      ConversationState.setCurrent(current);
    }
  }

  @Test
  void aRefusalReachesSocialAsIs() {
    ExoSocialActivity activity = new ExoSocialActivityImpl();
    ActivityAttachmentRefusedException refusal =
                                               new ActivityAttachmentRefusedException(ActivityAttachmentRefusedException.KEPT_INSIDE_ATTACH,
                                                                                      7L,
                                                                                      "doc",
                                                                                      ActivityAttachmentRefusedException.ATTACH_ACTION);
    doThrow(refusal).when(documentFileService).checkActivityDocuments(isNull(), eq(activity), isNull(), any());

    assertSame(refusal, assertThrows(ActivityAttachmentRefusedException.class, () -> plugin.checkActivityDocuments(null, activity, null)));
  }

  /**
   * Social collects the plugin among every addon's beans only when it carries
   * {@code @Service} under a name of its own and can be proxied: kills the
   * annotation-removed mutant, which a test calling the method cannot
   */
  @Test
  void thePluginIsAServiceOtherAddonsCanCollect() {
    Service service = ActivityDocumentsKeptInsidePlugin.class.getAnnotation(Service.class);
    assertNotNull(service);
    assertEquals(ActivityDocumentsKeptInsidePlugin.BEAN_NAME, service.value());
    assertFalse(Modifier.isFinal(ActivityDocumentsKeptInsidePlugin.class.getModifiers()));
    assertEquals(ActivityDocumentsGuardPlugin.class, ActivityDocumentsKeptInsidePlugin.class.getInterfaces()[0]);
  }

}
