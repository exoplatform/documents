/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2026 Meeds Association contact@meeds.io
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.
 */
package org.exoplatform.documents.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.documents.model.DocumentReaders;
import org.exoplatform.documents.model.PublicDocumentAccess;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.PublicDocumentAccessService;

import io.meeds.social.cms.model.ContentLinkReaders;

@ExtendWith(MockitoExtension.class)
class DocumentLinkReadersUtilsTest {

  private static final String         ID = "0123456789abcdef0123456789abcdef";

  @Mock
  private DocumentFileService         documentFileService;

  @Mock
  private PublicDocumentAccessService publicDocumentAccessService;

  @Test
  void testOnlyAPublicLinkWithNoPasswordNorEndedOpensWithNoSignIn() {
    when(documentFileService.getDocumentReaders(ID)).thenReturn(new DocumentReaders(false, Set.of("/spaces/sales")));
    PublicDocumentAccess access = new PublicDocumentAccess();
    when(publicDocumentAccessService.getPublicDocumentAccess(ID)).thenReturn(access);

    assertEquals(new ContentLinkReaders(false, List.of("/spaces/sales"), "a.pdf", "/portal/download-document/" + ID), readers("a.pdf"));

    access.setPasswordHashKey("key");
    assertNull(readers("a.pdf").address());
    access.setPasswordHashKey(null);
    access.setEncodedPassword("hash");
    assertNull(readers("a.pdf").address());
    access.setEncodedPassword(null);
    when(publicDocumentAccessService.isPublicDocumentAccessExpired(ID)).thenReturn(true);
    assertNull(readers("a.pdf").address());
  }

  /** In the trash, a public link kept with it opens nothing */
  @Test
  void testAMissingOneOrOneInTheTrashIsUnknown() {
    assertEquals(ContentLinkReaders.UNKNOWN, readers("a.pdf"));
    assertEquals(ContentLinkReaders.UNKNOWN, readers(null));
  }

  private ContentLinkReaders readers(String title) {
    return DocumentLinkReadersUtils.getReaders(ID, title, documentFileService, publicDocumentAccessService);
  }

}
