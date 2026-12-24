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
package org.exoplatform.documents.service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.model.DocumentImport;

/**
 * Imports a document into a folder with the author, the dates and the last
 * modifier it had where it comes from, for a platform administrator migrating
 * data. Each refusal carries a code of
 * {@link org.exoplatform.documents.constant.DocumentImportError} as its
 * message.
 */
public interface DocumentImportService {

  /**
   * Files the caller's upload into the folder as a document the author owns,
   * then deletes the upload.
   *
   * @param documentImport the document to import, as sent
   * @param username the caller's user name
   * @return the id of the document created
   * @throws IllegalAccessException when the caller is no platform
   *           administrator, with no code, or when the author can't read the
   *           folder or add a document to it
   * @throws IllegalArgumentException when a field is missing or invalid, when
   *           the author or the modifier can't be used, when the folder id
   *           names no folder or when a content check refuses the file
   * @throws ObjectNotFoundException when the folder is missing, in the trash or the trash's own folder,
   *           or when the upload is unknown, incomplete or the caller's not
   * @throws DocumentImportConflictException when the folder already holds an
   *           item of that title or node name
   */
  String importDocument(DocumentImport documentImport, String username) throws IllegalAccessException,
                                                                       ObjectNotFoundException,
                                                                       DocumentImportConflictException;

}
