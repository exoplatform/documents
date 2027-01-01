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
package org.exoplatform.documents.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A document to import into a folder, as the caller sends it: the dates are
 * the ISO 8601 texts received, checked by the service.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DocumentImport {

  /** Id of the upload holding the file, uploaded by the caller. */
  private String uploadId;

  /** Id of the folder, or of a shortcut to it. */
  private String folderId;

  /** Title of the document, which its node name is computed from. */
  private String name;

  /** User name of the author, who owns the document; the caller when null. */
  private String author;

  /** Creation date, with its time zone; the modification date, else now, when null. */
  private String createdDate;

  /** User name of the last modifier; the author when null. */
  private String lastModifier;

  /** Modification date, with its time zone; now when null. */
  private String modifiedDate;

}
