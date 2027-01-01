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
package org.exoplatform.documents.constant;

/**
 * The codes a refused import of a document carries as the message of its
 * exception, for the integrator to tell the cases apart.
 */
public final class DocumentImportError {

  /** What every message code of the import starts with. */
  public static final String CODE_PREFIX               = "documents.import.";

  /** No upload id is given. */
  public static final String UPLOAD_ID_MANDATORY       = "documents.import.uploadIdMandatory";

  /** No folder id is given. */
  public static final String FOLDER_ID_MANDATORY       = "documents.import.folderIdMandatory";

  /** No name is given. */
  public static final String NAME_MANDATORY            = "documents.import.nameMandatory";

  /** The body holds a field the import doesn't know. */
  public static final String FIELD_UNKNOWN             = "documents.import.fieldUnknown";

  /** The name is not one a document may take. */
  public static final String NAME_INVALID              = "documents.import.nameInvalid";

  /** The creation date is malformed, has no time zone, is before 0001-01-01T00:00Z or in the future. */
  public static final String CREATED_DATE_INVALID      = "documents.import.createdDateInvalid";

  /** The modification date is malformed, has no time zone, is before 0001-01-01T00:00Z or in the future. */
  public static final String MODIFIED_DATE_INVALID     = "documents.import.modifiedDateInvalid";

  /** The creation date is later than the modification date. */
  public static final String DATES_INCONSISTENT        = "documents.import.datesInconsistent";

  /** The author is unknown, deleted or disabled. */
  public static final String AUTHOR_INVALID            = "documents.import.authorInvalid";

  /** The last modifier is unknown or deleted. */
  public static final String LAST_MODIFIER_INVALID     = "documents.import.lastModifierInvalid";

  /** The folder id names a node that is not a folder. */
  public static final String NOT_A_FOLDER              = "documents.import.notAFolder";

  /** A content check refuses the file. */
  public static final String FILE_REFUSED              = "documents.import.fileRefused";

  /** The author can't read the folder or add a document to it. */
  public static final String AUTHOR_CANNOT_ADD         = "documents.import.authorCannotAdd";

  /** The folder doesn't exist, is in the trash or is the trash's own folder. */
  public static final String FOLDER_NOT_FOUND          = "documents.import.folderNotFound";

  /** The upload is unknown, incomplete or owned by another account. */
  public static final String UPLOAD_NOT_FOUND          = "documents.import.uploadNotFound";

  /** The folder already holds an item of that title, whatever its case, or of that node name. */
  public static final String NAME_EXISTS               = "documents.import.nameExists";

  /** The server failed to import the document. */
  public static final String UNEXPECTED                = "documents.import.unexpected";

  private DocumentImportError() {
  }

}
