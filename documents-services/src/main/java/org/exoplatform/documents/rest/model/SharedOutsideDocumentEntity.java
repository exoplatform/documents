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

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A document or a folder of a space shared outside the space. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SharedOutsideDocumentEntity {

  private String                             id;

  private String                             name;

  /** The file's mime type, {@link ExposedDocumentEntity#FOLDER_TYPE} for a folder */
  private String                             fileType;

  /** Whether it lies in the trash or in the quarantine: it is listed and revoked, not opened */
  private boolean                            trashed;

  private List<SharedOutsideRecipientEntity> recipients;

}
