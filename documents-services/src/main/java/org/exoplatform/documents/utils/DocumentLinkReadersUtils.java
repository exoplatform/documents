/*
 * Copyright (C) 2021 eXo Platform SAS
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
package org.exoplatform.documents.utils;

import java.util.List;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.documents.model.DocumentReaders;
import org.exoplatform.documents.model.PublicDocumentAccess;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.PublicDocumentAccessService;

import io.meeds.social.cms.model.ContentLinkReaders;

/**
 * Who may open the document or the folder a content link names
 */
public final class DocumentLinkReadersUtils {

  private static final String PUBLIC_DOCUMENT_PATH = "/portal/download-document/";

  private DocumentLinkReadersUtils() {
    // Utility class
  }

  /**
   * @param  documentId a document's or a folder's id
   * @param  title      its name, null for a missing one or one of another type
   * @return            who it is shared with, and the address of its public
   *                    link when that link opens with no password today
   */
  public static ContentLinkReaders getReaders(String documentId,
                                              String title,
                                              DocumentFileService documentFileService,
                                              PublicDocumentAccessService publicDocumentAccessService) {
    DocumentReaders readers = StringUtils.isBlank(title) ? null : documentFileService.getDocumentReaders(documentId);
    if (readers == null) {
      return ContentLinkReaders.UNKNOWN;
    }
    return new ContentLinkReaders(readers.allUsers(),
                                  List.copyOf(readers.groups()),
                                  title,
                                  isOpenToAnyone(documentId, publicDocumentAccessService) ? PUBLIC_DOCUMENT_PATH + documentId : null);
  }

  private static boolean isOpenToAnyone(String documentId, PublicDocumentAccessService publicDocumentAccessService) {
    if (publicDocumentAccessService.isPublicDocumentAccessExpired(documentId)) {
      return false;
    }
    PublicDocumentAccess access = publicDocumentAccessService.getPublicDocumentAccess(documentId);
    return access != null && StringUtils.isAllBlank(access.getPasswordHashKey(), access.getEncodedPassword(), access.getDecodedPassword());
  }

}
