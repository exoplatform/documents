/*
 * Copyright (C) 2022 eXo Platform SAS.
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
package org.exoplatform.documents.notification.utils;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.documents.rest.util.EntityBuilder;
import org.exoplatform.documents.utils.DeletedUserUtils;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.service.LinkProvider;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

public class NotificationUtils {

  public static final String JCR_CONTENT      = "jcr:content";

  public static final String EXO_SYMLINK_UUID = "exo:uuid";

  public static final String NT_FILE          = "nt:file";

  private static final Pattern MESSAGE_PLACEHOLDER = Pattern.compile("\\{(\\d{1,9})}");

  public static String getDocumentLink(Node node, SpaceService spaceService, IdentityManager identityManager) throws RepositoryException {
    StringBuilder stringBuilder = new StringBuilder();
    Identity identity = EntityBuilder.getOwnerIdentityFromNodePath(node.getPath(), identityManager, spaceService);
    Space space = spaceService.getSpaceByPrettyName(identity.getRemoteId());
    String domain = CommonsUtils.getCurrentDomain();
    stringBuilder.append(domain).append("/").append(LinkProvider.getPortalName(null)).append("/");
    stringBuilder.append("s/").append(space.getId());
    if (node.hasNode(JCR_CONTENT)) {
      stringBuilder.append("/documents?documentPreviewId=");
    } else {
      stringBuilder.append("/documents?folderId=");
    }
    stringBuilder.append(((ExtendedNode) node).getIdentifier());

    return stringBuilder.toString() ;
  }

  public static String getSharedDocumentLink(Node sharedNode, SpaceService spaceService, String spacePrettyName) throws RepositoryException {
    StringBuilder stringBuilder = new StringBuilder();
    String portalOwner = CommonsUtils.getCurrentPortalOwner();
    String domain = CommonsUtils.getCurrentDomain();
    stringBuilder.append(domain)
                 .append("/")
                 .append(LinkProvider.getPortalName(null)).append("/");
    if (spaceService!= null && spacePrettyName != null) {
      Space space = spaceService.getSpaceByPrettyName(spacePrettyName);
      String groupId = space.getGroupId().replace("/", ":");
      stringBuilder.append("g/").append(groupId).append("/").append(spacePrettyName).append("/documents");
    } else {
      stringBuilder.append(portalOwner).append("/documents");
    }
    boolean isTargetNodeFile = isNodeFile(sharedNode);
    if (isTargetNodeFile) {
      stringBuilder.append("?documentPreviewId=");
    } else {
      stringBuilder.append("?folderId=");
    }
    stringBuilder.append(((NodeImpl) sharedNode).getIdentifier());
    return stringBuilder.toString();
  }

  public static String getDocumentTitle(Node node) throws RepositoryException {
    String title = null;
    if (node.hasProperty("exo:title")) {
      title = node.getProperty("exo:title").getValue().getString();
    }
    if (title == null && node.hasNode("jcr:content")) {
      Node content = node.getNode("jcr:content");
      if (content.hasProperty("dc:title")) {
        title = content.getProperty("dc:title").getValue().getString();
      }
    }
    if (title == null) {
      title = node.getName();
    }
    return title;
  }

  public static Profile getUserProfile(IdentityManager identityManager, String userName) {
    Identity identity = identityManager.getOrCreateIdentity(OrganizationIdentityProvider.NAME, userName);
    return identity.getProfile();
  }

  /**
   * @param userProfile the profile of the user a notification names
   * @param locale the language of the notification's receiver
   * @return the name to show for the user: the label of the administrator for a
   *         deleted user when the anonymization is enabled, else the full name
   */
  public static String getUserFullName(Profile userProfile, Locale locale) {
    return DeletedUserUtils.getFullName(userProfile.getIdentity(), userProfile.getFullName(), locale);
  }

  /**
   * @param userProfile the profile of the user a notification names
   * @return the avatar url to show for the user, with the domain: the default
   *         avatar for a deleted user, else the one of the profile when it
   *         has one
   */
  public static String getUserAvatarFullUrl(Profile userProfile) {
    String avatarUrl = DeletedUserUtils.getAvatarUrl(userProfile.getIdentity(), userProfile.getAvatarUrl());
    return CommonsUtils.getCurrentDomain() + (avatarUrl == null ? LinkProvider.PROFILE_DEFAULT_AVATAR_URL : avatarUrl);
  }

  /**
   * @param language the language a notification's receiver reads, as the
   *          platform stores it ({@code fr}, {@code pt_BR}...)
   * @return the matching locale with its region kept, or null when no language
   *         is given
   */
  public static Locale getLocale(String language) {
    return language == null || language.isBlank() ? null : Locale.forLanguageTag(language.replace('_', '-'));
  }

  /**
   * Fills the placeholders {@code {0}}, {@code {1}}... of a message in one
   * pass, so that a value which holds a placeholder is written as it is and
   * never filled in its turn.
   *
   * @param message the message with its placeholders
   * @param values the value of each placeholder, by its index
   * @return the message filled, a placeholder with no value kept as it is
   */
  public static String fillMessage(String message, String... values) {
    if (message == null) {
      return null;
    }
    Matcher matcher = MESSAGE_PLACEHOLDER.matcher(message);
    StringBuilder filled = new StringBuilder();
    while (matcher.find()) {
      int index = Integer.parseInt(matcher.group(1));
      String value = index < values.length ? values[index] : null;
      matcher.appendReplacement(filled, Matcher.quoteReplacement(value == null ? matcher.group() : value));
    }
    matcher.appendTail(filled);
    return filled.toString();
  }

  public static boolean isNodeFile(Node node) throws RepositoryException {
      Session session = node.getSession();
      Node targetNode = session.getNodeByUUID(node.getProperty(EXO_SYMLINK_UUID).getString());
      return targetNode.isNodeType(NT_FILE);

  }
}
