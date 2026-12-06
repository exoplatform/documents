/**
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
package org.exoplatform.documents.mcp;

import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.plugin.SpaceScopeResolver;

/**
 * Tells which space a file version belongs to, for the space scope of
 * {@code restore_document_version}: the space whose {@code Documents} drive
 * holds the file the version is a version of, by the version's id (32
 * lowercase hexadecimal digits), as the {@value DocumentSpaceScopeResolver#NAME}
 * resolver tells it for that file. A version of a file of a personal drive,
 * of the trash or of any other place, an id that names no version, a space
 * that no longer exists and an id that isn't a node id belong to no space.
 * Read as the system, for the space scope decision only.
 */
@Service("documentVersionSpaceScopeResolver")
@Profile("mcp-server")
public class DocumentVersionSpaceScopeResolver implements SpaceScopeResolver {

  /** The name the version restore's {@code space_scope.resolver} gives. */
  public static final String        NAME    = "document_version";

  /** Logger. */
  private static final Log          LOG     = ExoLogger.getLogger(DocumentVersionSpaceScopeResolver.class);

  /** A version id, as the space scope hands it over. */
  private static final Pattern      NODE_ID = Pattern.compile("[0-9a-f]{32}");

  /** Reads the file of a version and the space drive that holds it. */
  private final DocumentFileService documentFileService;

  /** Reads the space of a group. */
  private final SpaceService        spaceService;

  /** Tells whether a user may change a version's file in person. */
  private final DocumentSpaceScopeResolver fileResolver;

  /**
   * @param documentFileService reads the file of a version and the space
   *          drive that holds it
   * @param spaceService reads the space of a group
   */
  public DocumentVersionSpaceScopeResolver(DocumentFileService documentFileService, SpaceService spaceService) {
    this.documentFileService = documentFileService;
    this.spaceService = spaceService;
    this.fileResolver = new DocumentSpaceScopeResolver(documentFileService, spaceService);
  }

  /**
   * @return {@value #NAME}
   */
  @Override
  public String getName() {
    return NAME;
  }

  /**
   * @param objectId the version id
   * @return the id of the space whose {@code Documents} drive holds the
   *         version's file, or null for an id that names no version, a file
   *         outside the drive of a space, a missing space or one with no id,
   *         an id that isn't a node id, or a lookup that fails
   */
  @Override
  public Long spaceOf(String objectId) {
    if (objectId == null || !NODE_ID.matcher(objectId).matches()) {
      return null;
    }
    try {
      String documentId = documentFileService.getVersionDocumentId(objectId);
      String groupId = StringUtils.isBlank(documentId) ? null : documentFileService.getDocumentSpaceGroupId(documentId);
      Space space = StringUtils.isBlank(groupId) ? null : spaceService.getSpaceByGroupId(groupId);
      Long spaceId = space != null && StringUtils.isNumeric(space.getId()) ? Long.valueOf(space.getId()) : null;
      return spaceId != null && spaceId > 0 ? spaceId : null;
    } catch (RuntimeException e) {
      LOG.debug("The space of version '{}' couldn't be read", objectId, e);
      return null;
    }
  }

  /**
   * Tells whether a user may restore a version in person: whether they may
   * change the version's file, as {@link DocumentSpaceScopeResolver#canEdit}
   * answers for it, so a file the platform created for the space or one the
   * user can't edit is never rolled back on their word.
   *
   * @param objectId the version id
   * @param userName the user asking
   * @return true when the user may edit the version's file, false for an id
   *         that isn't a version of a file, or when a lookup fails
   */
  @Override
  public Boolean canEdit(String objectId, String userName) {
    if (objectId == null || !NODE_ID.matcher(objectId).matches()) {
      return false;
    }
    try {
      String documentId = documentFileService.getVersionDocumentId(objectId);
      return StringUtils.isNotBlank(documentId) && Boolean.TRUE.equals(fileResolver.canEdit(documentId, userName));
    } catch (RuntimeException e) {
      LOG.debug("Whether '{}' may restore version '{}' couldn't be told", userName, objectId, e);
      return false;
    }
  }

}
