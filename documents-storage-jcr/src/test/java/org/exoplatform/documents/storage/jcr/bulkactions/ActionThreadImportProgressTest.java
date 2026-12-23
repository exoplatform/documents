/*
 * Copyright (C) 2026 eXo Platform SAS.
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
package org.exoplatform.documents.storage.jcr.bulkactions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionStatus;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;

/** What the progress of an archive import tells: its number of files, and their paths inside the archive. */
class ActionThreadImportProgressTest {

  @TempDir
  Path tempDir;

  @Test
  void theCreationOfTheDocumentsStartsWithTheNumberOfFiles() throws Exception {
    Path archive = tempDir.resolve("archive.zip");
    try (OutputStream output = Files.newOutputStream(archive); ZipOutputStream zip = new ZipOutputStream(output)) {
      for (String name : List.of("first.txt", "docs/second.txt")) {
        zip.putNextEntry(new ZipEntry(name));
        zip.write('a');
        zip.closeEntry();
      }
    }
    UploadService uploadService = mock(UploadService.class);
    UploadResource uploadResource = mock(UploadResource.class);
    when(uploadService.getUploadResource("1")).thenReturn(uploadResource);
    when(uploadResource.getStoreLocation()).thenReturn(archive.toString());
    ActionData actionData = new ActionData();
    actionData.setActionId("1");
    actionData.setConflict("ignore");
    actionData.setTempFolderPath(tempDir.resolve("import").toString());
    List<Integer> counts = new ArrayList<>();
    ListenerService listenerService = mock(ListenerService.class);
    doAnswer(invocation -> {
      if (ActionStatus.CREATING_DOCUMENTS.name().equals(actionData.getStatus())) {
        counts.add(actionData.getNumberOfItems());
      }
      return null;
    }).when(listenerService).broadcast(anyString(), any(), any());

    thread(actionData, listenerService, uploadService, existingEverything()).importFromZip();

    assertEquals(2, counts.get(0));
  }

  @Test
  void thePathsOfTheFilesAreToldWithoutTheTemporaryFolder() throws Exception {
    Path folder = Files.createDirectory(tempDir.resolve("import"));
    Path file = Files.writeString(folder.resolve("first.txt"), "data");
    ActionData actionData = new ActionData();
    actionData.setConflict("ignore");
    actionData.setFiles(List.of(file.toString()));

    thread(actionData, mock(ListenerService.class), null, existingEverything())
        .createItems(tempDir + File.separator + File.separator + "import");

    assertEquals("/first.txt", actionData.getDocumentInProgress());
    assertEquals(List.of("/first.txt"), actionData.getIgnoredFiles());
  }

  /** A folder that has every document already, so that each file of the archive is ignored. */
  private Node existingEverything() throws Exception {
    Node parent = mock(Node.class);
    Node child = mock(Node.class);
    when(parent.hasNode(anyString())).thenReturn(true);
    when(parent.getNode(anyString())).thenReturn(child);
    return parent;
  }

  private ActionThread thread(ActionData actionData, ListenerService listenerService, UploadService uploadService, Node parent) {
    return new ActionThread(null,
                            null,
                            mock(BulkStorageActionService.class),
                            listenerService,
                            uploadService,
                            actionData,
                            parent,
                            null,
                            mock(Session.class),
                            null,
                            1L);
  }
}
