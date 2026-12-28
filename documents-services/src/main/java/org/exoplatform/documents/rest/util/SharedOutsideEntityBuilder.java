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
 */
package org.exoplatform.documents.rest.util;

import org.exoplatform.documents.model.SharedOutsideDocument;
import org.exoplatform.documents.model.SharedOutsideRecipient;
import org.exoplatform.documents.rest.model.ExposedDocumentEntity;
import org.exoplatform.documents.rest.model.SharedOutsideDocumentEntity;
import org.exoplatform.documents.rest.model.SharedOutsideRecipientEntity;
import org.exoplatform.documents.utils.DeletedUserUtils;
import org.exoplatform.services.organization.Group;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * Builds what the shared-outside drawer reads from what the service returns:
 * each recipient with the name and the avatar a screen shows.
 */
public final class SharedOutsideEntityBuilder {

  private SharedOutsideEntityBuilder() {
  }

  /**
   * @param document a document shared outside its space
   * @param identityManager reads a user's name and avatar
   * @param spaceService reads a space's name and avatar
   * @param organizationService reads a group's label
   * @return the document as the drawer lists it
   */
  public static SharedOutsideDocumentEntity toEntity(SharedOutsideDocument document,
                                                     IdentityManager identityManager,
                                                     SpaceService spaceService,
                                                     OrganizationService organizationService) {
    return new SharedOutsideDocumentEntity(document.document().id(),
                                           document.document().name(),
                                           document.document().folder() ? ExposedDocumentEntity.FOLDER_TYPE
                                                                        : document.document().mimeType(),
                                           document.trashed(),
                                           document.recipients()
                                                   .stream()
                                                   .map(recipient -> toEntity(recipient,
                                                                              identityManager,
                                                                              spaceService,
                                                                              organizationService))
                                                   .toList());
  }

  /**
   * @return the recipient with its name and its avatar; one that no longer
   *         exists, or cannot be read, keeps its identifier as its name
   */
  private static SharedOutsideRecipientEntity toEntity(SharedOutsideRecipient recipient,
                                                       IdentityManager identityManager,
                                                       SpaceService spaceService,
                                                       OrganizationService organizationService) {
    SharedOutsideRecipientEntity entity = new SharedOutsideRecipientEntity(recipient.type().name(), recipient.id(), null, null);
    switch (recipient.type()) {
    case USER:
      Identity identity = identityManager.getOrCreateUserIdentity(recipient.id());
      if (identity != null && identity.getProfile() != null) {
        entity.setDisplayName(DeletedUserUtils.getFullName(identity, identity.getProfile().getFullName()));
        entity.setAvatarUrl(DeletedUserUtils.getAvatarUrl(identity, identity.getProfile().getAvatarUrl()));
      }
      break;
    case SPACE:
      Space space = spaceService.getSpaceByGroupId(recipient.id());
      if (space != null) {
        entity.setDisplayName(space.getDisplayName());
        entity.setAvatarUrl(space.getAvatarUrl());
      }
      break;
    case GROUP:
      entity.setDisplayName(getGroupLabel(recipient.id(), organizationService));
      break;
    default:
      // everyone has the screen's own label
      return entity;
    }
    if (entity.getDisplayName() == null) {
      entity.setDisplayName(recipient.id());
    }
    return entity;
  }

  private static String getGroupLabel(String groupId, OrganizationService organizationService) {
    try {
      Group group = organizationService.getGroupHandler().findGroupById(groupId);
      return group == null ? null : group.getLabel();
    } catch (Exception e) { // NOSONAR the handler declares Exception
      return null;
    }
  }

}
