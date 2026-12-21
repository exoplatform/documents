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
package org.exoplatform.documents.model;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;

/**
 * A document of a public link as it is sent: read from its source while it is
 * sent, never held whole in memory.
 *
 * @param itemId the document's identifier
 * @param itemName the name it is sent under
 * @param mimeType its mime type, null when the document records none
 * @param size the length of its content in bytes, -1 when it is not known
 * @param content its content, open until it is closed; null for a node that
 *          has no content of its own, a folder
 */
public record DownloadContent(String itemId, String itemName, String mimeType, long size, InputStream content) implements Closeable {

  /**
   * Closes the content, and what it is read from with it.
   */
  @Override
  public void close() throws IOException {
    if (content != null) {
      content.close();
    }
  }

}
