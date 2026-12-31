/**
 * Copyright (C) 2025 eXo Platform SAS.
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
package org.exoplatform.documents.portlet;

import java.io.IOException;

import javax.portlet.*;

import org.json.JSONException;
import org.json.JSONObject;

import org.exoplatform.commons.api.portlet.GenericDispatchedViewPortlet;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.space.SpaceUtils;
import org.exoplatform.social.core.space.model.Space;

import io.meeds.social.space.plugin.SpaceAclPlugin;

public class DocumentPortlet extends GenericDispatchedViewPortlet {

  // the value portlet.xml ships for the settings of the block
  private static final String DEFAULT_SETTINGS = """
      {"enabledViewList":[],"defaultView":"timeline","expendedTreeView":true,
      "allowFilteringPerCategory":true,"categoryDepth":4,"categoryIds":[]}
      """;

  private UserACL         userAcl;

  @Override
  protected void doView(RenderRequest request, RenderResponse response) throws PortletException, IOException {
    boolean canModifySettings = canModifySettings();
    request.setAttribute("canEdit", canModifySettings);
    request.setAttribute("isAdministrator", isAdministrator());
    super.doView(request, response);
  }

  @Override
  public void processAction(ActionRequest request, ActionResponse response) throws IOException, PortletException {

    if (!canModifySettings()) {
      throw new PortletException("User is not allowed to save settings");
    }
    PortletPreferences preferences = request.getPreferences();
    String settings = request.getParameter("settings");
    preferences.setValue("settings", settings);
    preferences.store();
    response.setPortletMode(PortletMode.VIEW);
  }

  /**
   * @param settings the stored settings of the block, a JSON object, or null
   * @return the script object literal of these settings, every '&lt;' written as
   *         its unicode escape; the literal of the shipped settings when the
   *         stored text can't be read
   */
  public static String toScriptSettings(String settings) {
    JSONObject object;
    try {
      object = new JSONObject(settings == null ? DEFAULT_SETTINGS : settings);
    } catch (JSONException e) {
      object = new JSONObject(DEFAULT_SETTINGS);
    }
    return object.toString().replace("<", "\\u003c");
  }

  private Identity getCurrentIdentity() {
    return ConversationState.getCurrent() == null ? null : ConversationState.getCurrent().getIdentity();
  }

  private UserACL getUserAcl() {
    if (userAcl == null) {
      userAcl = ExoContainerContext.getService(UserACL.class);
    }
    return userAcl;
  }

  private boolean canModifySettings() {
    Space space = SpaceUtils.getSpaceByContext();
    Identity identity = getCurrentIdentity();
    if (identity == null || getUserAcl().isAnonymousUser(identity)) {
      return false;
    } else if (space == null) {
      return getUserAcl().isAdministrator(identity);
    } else {
      return getUserAcl().isAdministrator(identity) || getUserAcl().hasEditPermission(SpaceAclPlugin.OBJECT_TYPE,
              space.getId(),
              identity);
    }
  }

  /**
   * Computed here rather than read from {@code eXo.env.portal.isAdministrator}
   * on the client: that key is set only by the layout add-on's portlets, so a
   * page where none of them sets it has none.
   */
  private boolean isAdministrator() {
    Identity identity = getCurrentIdentity();
    return identity != null && getUserAcl().isAdministrator(identity);
  }

}
