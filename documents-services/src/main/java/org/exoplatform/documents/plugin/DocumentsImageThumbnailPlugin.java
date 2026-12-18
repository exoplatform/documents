/*
 * Copyright (C) 2025 eXo Platform SAS
 *
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */

package org.exoplatform.documents.plugin;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.documents.service.DocumentFileService;

import io.meeds.portal.thumbnail.model.FileContent;
import io.meeds.portal.thumbnail.plugin.ImageThumbnailPlugin;
import io.meeds.social.image.plugin.StoredSourceThumbnailPlugin;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;

/**
 * The image thumbnails of documents: its source is the document's stored file
 * itself ({@link StoredSourceThumbnailPlugin}), so a thumbnail the resize
 * returns unscaled is never stored as a copy of it.
 */
public class DocumentsImageThumbnailPlugin extends ImageThumbnailPlugin implements StoredSourceThumbnailPlugin {

  public static final String DOCUMENTS_IMAGE = "imageThumbnail";

  @Override
  public String getFileType() {
    return DOCUMENTS_IMAGE;
  }

  @Override
  public FileContent getImage(String fileId, String userName) throws ObjectNotFoundException {
    DocumentFileService documentFileService = CommonsUtils.getService(DocumentFileService.class);
    return documentFileService.getDocumentContent(fileId, userName);
  }

  @Override
  public boolean hasAccessPermission(String fileId, String username) {
    DocumentFileService documentFileService = CommonsUtils.getService(DocumentFileService.class);
    Identity identityAcl = CommonsUtils.getService(UserACL.class).getUserIdentity(username);
    if (identityAcl == null) {
      identityAcl = new Identity(IdentityConstants.ANONIM);
    }
    return documentFileService.canAccess(fileId, identityAcl);
  }
}
