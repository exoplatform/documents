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
package org.exoplatform.documents.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.model.DocumentReaders;
import org.exoplatform.documents.model.FolderNode;
import org.exoplatform.documents.model.PublicDocumentAccess;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.ExternalDownloadService;
import org.exoplatform.documents.service.PublicDocumentAccessService;

@ExtendWith(MockitoExtension.class)
class FolderContentLinkReadersTest {

  @Mock
  private DocumentFileService         documentFileService;

  @Mock
  private PublicDocumentAccessService publicDocumentAccessService;

  @Mock
  private ExternalDownloadService     externalDownloadService;

  @InjectMocks
  private FolderContentLinkPlugin     plugin;

  @Test
  void testAFoldersPublicLinkIsGivenOnlyWhenItsDownloadIsAccepted() throws Exception {
    FolderNode folder = mock(FolderNode.class);
    when(folder.getName()).thenReturn("Plans");
    when(documentFileService.getDocumentById("5")).thenReturn(folder);
    when(documentFileService.getDocumentReaders("5")).thenReturn(new DocumentReaders(true, Set.of()));
    when(publicDocumentAccessService.getPublicDocumentAccess("5")).thenReturn(new PublicDocumentAccess());

    assertEquals("/portal/download-document/5", plugin.getReaders("5", Locale.ENGLISH).address());

    doThrow(new ObjectNotFoundException("its creator left")).when(externalDownloadService).checkDocumentDownload("5");
    assertNull(plugin.getReaders("5", Locale.ENGLISH).address());
    assertEquals("Plans", plugin.getReaders("5", Locale.ENGLISH).title());
  }

}
