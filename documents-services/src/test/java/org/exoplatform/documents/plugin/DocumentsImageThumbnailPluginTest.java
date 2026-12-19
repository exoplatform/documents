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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Date;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.documents.exception.DocumentContentRefusedException;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.DocumentContentRead;
import org.exoplatform.documents.service.DocumentFileService;

import io.meeds.portal.thumbnail.model.FileContent;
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

  /**
   * The thumbnail's source is read as the browser displays it, never handed as
   * a download: an image of a space keeping its documents inside is read; a
   * refusal of its space surfaces carrying it. Mutant: the source read as a
   * download (the two-argument read), which refuses a protected image.
   */
  @Test
  void itsSourceIsReadAsTheBrowserDisplaysIt() throws Exception {
    DocumentFileService service = mock(DocumentFileService.class);
    FileContent image = new FileContent("image", "photo.png", "image/png", null, new Date());
    when(service.getDocumentContent("image", "user", false)).thenReturn(new DocumentContentRead(image, true));
    DocumentSharingRefusedException refusal = new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                                                  7L,
                                                                                  "docx",
                                                                                  DocumentSharingRefusedException.DOWNLOAD_ACTION);
    when(service.getDocumentContent("docx", "user", false)).thenThrow(refusal);
    DocumentsImageThumbnailPlugin plugin = new DocumentsImageThumbnailPlugin();

    try (MockedStatic<CommonsUtils> utils = mockStatic(CommonsUtils.class)) {
      utils.when(() -> CommonsUtils.getService(DocumentFileService.class)).thenReturn(service);

      assertSame(image, plugin.getImage("image", "user"));
      assertSame(refusal, assertThrows(DocumentContentRefusedException.class, () -> plugin.getImage("docx", "user")).getRefusal());
    }
    verify(service, never()).getDocumentContent(anyString(), anyString());
  }

}
