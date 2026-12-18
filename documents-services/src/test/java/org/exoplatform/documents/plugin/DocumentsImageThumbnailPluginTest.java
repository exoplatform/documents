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
package org.exoplatform.documents.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import org.junit.jupiter.api.Test;

import io.meeds.social.image.plugin.StoredSourceThumbnailPlugin;

class DocumentsImageThumbnailPluginTest {

  /**
   * A document's image thumbnail is read from the document's stored file
   * itself: the plugin declares it, so that social's thumbnail service stores
   * no copy of a source its resize returns unscaled (55581 #21). Mutant: the
   * marker removed, which lets a 0x0 read store a whole copy of the file.
   */
  @Test
  void itsSourceIsTheStoredFileItself() {
    DocumentsImageThumbnailPlugin plugin = new DocumentsImageThumbnailPlugin();

    assertInstanceOf(StoredSourceThumbnailPlugin.class, plugin);
    assertEquals(DocumentsImageThumbnailPlugin.DOCUMENTS_IMAGE, plugin.getFileType());
  }

}
