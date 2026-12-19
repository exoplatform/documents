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
 *
*/
package org.exoplatform.documents.constant;

/**
 * How a document's content is asked for, which decides what a space keeping
 * its documents inside lets through: its documents are read, never
 * downloaded, and a reading route serves only what the browser displays.
 */
public enum ContentReadKind {

  /** The content asked as a file: refused whatever its type */
  DOWNLOAD,

  /**
   * The content read by the browser preview and the attachments' players:
   * served when its stored type is an image, a video or an audio
   */
  DISPLAY,

  /** The content read as an image: served when its stored type is an image */
  IMAGE

}
