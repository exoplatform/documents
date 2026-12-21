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
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.exoplatform.documents.portlet;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import javax.portlet.PortletConfig;
import javax.portlet.PortletContext;
import javax.portlet.PortletRequestDispatcher;
import javax.portlet.RenderRequest;
import javax.portlet.RenderResponse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.webui.application.UIPortlet;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.space.SpaceUtils;

/**
 * The Documents app hides the actions on a folder or a file the platform
 * created in a space from everyone but a platform administrator: the view must
 * tell the app whether the current user is one, whatever else the page holds.
 */
class DocumentPortletTest {

  private static final String            VIEW_PATH  = "/WEB-INF/jsp/document.jsp";

  private final RenderRequest            request    = mock(RenderRequest.class);

  private final RenderResponse           response   = mock(RenderResponse.class);

  private final UserACL                  userAcl    = mock(UserACL.class);

  private final PortletRequestDispatcher dispatcher = mock(PortletRequestDispatcher.class);

  private final DocumentPortlet          portlet    = new DocumentPortlet();

  @BeforeEach
  void setUp() throws Exception {
    PortletConfig config = mock(PortletConfig.class);
    PortletContext context = mock(PortletContext.class);
    when(config.getPortletContext()).thenReturn(context);
    when(config.getInitParameter("portlet-view-dispatched-file-path")).thenReturn(VIEW_PATH);
    when(context.getRequestDispatcher(VIEW_PATH)).thenReturn(dispatcher);
    portlet.init(config);
  }

  @AfterEach
  void tearDown() {
    ConversationState.setCurrent(null);
  }

  @Test
  void viewTellsTheAppThatAPlatformAdministratorIsOne() throws Exception {
    Identity identity = signIn("root");
    when(userAcl.isAdministrator(identity)).thenReturn(true);

    render();

    verify(request).setAttribute("isAdministrator", true);
  }

  @Test
  void viewTellsTheAppThatAnotherUserIsNotAnAdministrator() throws Exception {
    Identity identity = signIn("mary");
    when(userAcl.isAdministrator(identity)).thenReturn(false);

    render();

    verify(request).setAttribute("isAdministrator", false);
  }

  /**
   * No conversation state is set: the stub answers true for any identity, null
   * included, so that a view asking {@link UserACL#isAdministrator} without an
   * identity fails this test.
   */
  @Test
  void viewTellsTheAppThatARequestWithNoConversationStateIsNotAnAdministrator() throws Exception {
    when(userAcl.isAdministrator(any())).thenReturn(true);

    render();

    verify(request).setAttribute("isAdministrator", false);
  }

  private Identity signIn(String username) {
    Identity identity = new Identity(username);
    ConversationState.setCurrent(new ConversationState(identity));
    return identity;
  }

  private void render() throws Exception {
    UIPortlet uiPortlet = mock(UIPortlet.class);
    when(uiPortlet.getStorageId()).thenReturn("1");
    try (MockedStatic<ExoContainerContext> container = mockStatic(ExoContainerContext.class);
         MockedStatic<SpaceUtils> spaceUtils = mockStatic(SpaceUtils.class);
         MockedStatic<UIPortlet> uiPortlets = mockStatic(UIPortlet.class)) {
      container.when(() -> ExoContainerContext.getService(UserACL.class)).thenReturn(userAcl);
      uiPortlets.when(UIPortlet::getCurrentUIPortlet).thenReturn(uiPortlet);

      portlet.doView(request, response);
    }
    verify(dispatcher).include(request, response);
  }

}
