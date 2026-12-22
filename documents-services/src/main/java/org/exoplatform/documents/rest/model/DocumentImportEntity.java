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
package org.exoplatform.documents.rest.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The body of a document import: the upload holding the file, the folder, the
 * name, and the original author, dates and last modifier, each optional.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DocumentImportEntity {

  /** Id of the upload holding the file, uploaded by the caller. */
  private String uploadId;

  /** Id of the folder, or of a shortcut to it. */
  private String folderId;

  /** Title of the document. */
  private String name;

  /** User name of the author; the caller when absent. */
  private String author;

  /** ISO 8601 creation date with its time zone; the modification date, else now, when absent. */
  private String createdDate;

  /** User name of the last modifier; the author when absent. */
  private String lastModifier;

  /** ISO 8601 modification date with its time zone; now when absent. */
  private String modifiedDate;

}
