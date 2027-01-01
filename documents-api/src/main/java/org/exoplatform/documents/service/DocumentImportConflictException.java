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

import org.exoplatform.documents.constant.DocumentImportError;

/**
 * The folder already holds an item whose title, whatever its case, or whose
 * node name is the one an import computes: the import is refused and the item
 * is left as it was. The item's id and title are given when the author can
 * read it, null otherwise.
 */
public class DocumentImportConflictException extends Exception {

  private static final long serialVersionUID = -3148275106412390718L;

  private final String      existingId;

  private final String      existingTitle;

  public DocumentImportConflictException(String existingId, String existingTitle) {
    super(DocumentImportError.NAME_EXISTS);
    this.existingId = existingId;
    this.existingTitle = existingTitle;
  }

  /**
   * @return the id of the item already in the folder, null when the author
   *         can't read it
   */
  public String getExistingId() {
    return existingId;
  }

  /**
   * @return the title of the item already in the folder, its node name when it
   *         has none, null when the author can't read it
   */
  public String getExistingTitle() {
    return existingTitle;
  }

}
