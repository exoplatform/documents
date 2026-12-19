/*
 * Copyright (C) 2023 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */


package org.exoplatform.documents.model;

public enum ActionStatus {
  STARTED, IN_PROGRESS, DONE_SUCCESSFULLY, DONE_WITH_ERRORS, CANCELED, FAILED, ZIP_FILE_CREATION, UNZIPPING, CREATING_DOCUMENTS, CANNOT_UNZIP_FILE, IMPORT_LIMIT_EXCEEDED, IMPORT_LIMIT_NOT_EXCEEDED,
  /**
   * A download that met a document of a space keeping its documents inside:
   * it ended with no archive, and its fetch answers the refusal.
   */
  REFUSED,
}
