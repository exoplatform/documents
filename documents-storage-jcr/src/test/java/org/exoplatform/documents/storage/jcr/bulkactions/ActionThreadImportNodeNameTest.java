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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import org.exoplatform.documents.model.ActionData;
import org.exoplatform.services.listener.ListenerService;

/**
 * An archive import stores a folder or a file whose name is {@code %} alone
 * under {@code %25}, as folder creation does, and keeps {@code %} as its title.
 * What follows the creation of the node is not covered by these tests.
 */
class ActionThreadImportNodeNameTest {

  @TempDir
  Path tempDir;

  @Test
  void aFolderOfTheArchiveIsStoredUnderTheNodeNameTheAppGives() throws Exception {
    Node parent = mock(Node.class);
    Node folder = mock(Node.class);
    when(parent.addNode("%25", "nt:folder")).thenReturn(folder);

    importEntries(parent, write("%/inside.txt"));

    assertAddedUnderTheAppsNodeName(parent, "nt:folder");
    verify(folder).setProperty("exo:title", "%");
  }

  @Test
  void aFileOfTheArchiveIsStoredUnderTheNodeNameTheAppGives() throws Exception {
    Node parent = mock(Node.class);
    Node file = mock(Node.class);
    when(parent.addNode("%25", "nt:file")).thenReturn(file);

    importEntries(parent, write("%"));

    assertAddedUnderTheAppsNodeName(parent, "nt:file");
    verify(file).setProperty("exo:title", "%");
  }

  private void importEntries(Node parent, String... entries) throws Exception {
    ActionData actionData = new ActionData();
    actionData.setConflict("duplicate");
    actionData.setFiles(List.of(entries));
    ActionThread thread = new ActionThread(null,
                                           null,
                                           null,
                                           mock(ListenerService.class),
                                           null,
                                           actionData,
                                           parent,
                                           null,
                                           mock(Session.class),
                                           null,
                                           1L);

    thread.createItems(tempDir.toString());
  }

  private void assertAddedUnderTheAppsNodeName(Node parent, String nodeType) throws Exception {
    ArgumentCaptor<String> name = ArgumentCaptor.forClass(String.class);
    verify(parent).addNode(name.capture(), eq(nodeType));
    assertEquals("%25", name.getValue());
  }

  private String write(String relativePath) throws Exception {
    Path file = tempDir.resolve(relativePath);
    Files.createDirectories(file.getParent());
    Files.writeString(file, "data");
    return file.toString();
  }
}
