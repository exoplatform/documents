/**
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
package org.exoplatform.documents.mcp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.Before;
import org.junit.Test;

import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * Pins what the trashed-document and version resolvers tell a space scope:
 * a trashed node is placed in the space it was deleted from, a version in
 * its file's space, and anything else in none (EXO-95280).
 */
public class DocumentObjectSpaceScopeResolversTest {

  private static final String               NODE_ID    = "0123456789abcdef0123456789abcdef";

  private static final String               FILE_ID    = "fedcba9876543210fedcba9876543210";

  private DocumentFileService               documentFileService;

  private SpaceService                      spaceService;

  private TrashedDocumentSpaceScopeResolver trashed;

  private DocumentVersionSpaceScopeResolver versions;

  /**
   * Builds both resolvers over mocked services, with a space 12 for the
   * group {@code /spaces/team}.
   */
  @Before
  public void setUp() {
    documentFileService = mock(DocumentFileService.class);
    spaceService = mock(SpaceService.class);
    trashed = new TrashedDocumentSpaceScopeResolver(documentFileService, spaceService);
    versions = new DocumentVersionSpaceScopeResolver(documentFileService, spaceService);
    Space space = new Space();
    space.setId("12");
    when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(space);
  }

  /**
   * The resolvers are named as the tool definitions call them.
   * Mutant: a name changed.
   */
  @Test
  public void namesAreTheOnesTheToolDefinitionsGive() {
    assertEquals("trashed_document", trashed.getName());
    assertEquals("document_version", versions.getName());
  }

  /**
   * A trashed node gives the space it was deleted from; a node in no trash
   * (the storage answers null), a group with no space, a failing lookup and
   * an id that isn't a node id give none, and that id is never looked up.
   * Mutants: the trash location not read (the node's current one read
   * instead), a failing lookup let through, the id check removed.
   */
  @Test
  public void aTrashedNodeGivesTheSpaceItWasDeletedFrom() {
    when(documentFileService.getTrashedDocumentSpaceGroupId(NODE_ID)).thenReturn("/spaces/team");
    when(documentFileService.getDocumentSpaceGroupId(any())).thenReturn("/spaces/other");
    assertEquals(Long.valueOf(12L), trashed.spaceOf(NODE_ID));

    when(documentFileService.getTrashedDocumentSpaceGroupId(NODE_ID)).thenReturn(null);
    assertNull(trashed.spaceOf(NODE_ID));
    when(documentFileService.getTrashedDocumentSpaceGroupId(NODE_ID)).thenReturn("/spaces/gone");
    assertNull(trashed.spaceOf(NODE_ID));
    when(documentFileService.getTrashedDocumentSpaceGroupId(NODE_ID)).thenThrow(new IllegalStateException("repository down"));
    assertNull(trashed.spaceOf(NODE_ID));

    assertNull(trashed.spaceOf(null));
    assertNull(trashed.spaceOf(NODE_ID.toUpperCase()));
    assertNull(trashed.spaceOf(NODE_ID + "0"));
    verify(documentFileService, never()).getTrashedDocumentSpaceGroupId(NODE_ID.toUpperCase());
    verify(documentFileService, never()).getTrashedDocumentSpaceGroupId(NODE_ID + "0");
  }

  /**
   * A version gives its file's space; a version of no file, a file in no
   * space, a failing lookup and an id that isn't a node id give none.
   * Mutants: the version's own id looked up as a file, the file's space not
   * read, a failing lookup let through, the id check removed.
   */
  @Test
  public void aVersionGivesItsFilesSpace() {
    when(documentFileService.getVersionDocumentId(NODE_ID)).thenReturn(FILE_ID);
    when(documentFileService.getDocumentSpaceGroupId(FILE_ID)).thenReturn("/spaces/team");
    when(documentFileService.getDocumentSpaceGroupId(NODE_ID)).thenReturn("/spaces/other");
    assertEquals(Long.valueOf(12L), versions.spaceOf(NODE_ID));

    when(documentFileService.getDocumentSpaceGroupId(FILE_ID)).thenReturn(null);
    assertNull(versions.spaceOf(NODE_ID));
    when(documentFileService.getVersionDocumentId(NODE_ID)).thenReturn(null);
    assertNull(versions.spaceOf(NODE_ID));
    verify(documentFileService, never()).getDocumentSpaceGroupId(null);
    when(documentFileService.getVersionDocumentId(NODE_ID)).thenThrow(new IllegalStateException("repository down"));
    assertNull(versions.spaceOf(NODE_ID));

    assertNull(versions.spaceOf(" " + NODE_ID));
    assertNull(versions.spaceOf("7"));
    verify(documentFileService, never()).getVersionDocumentId(" " + NODE_ID);
    verify(documentFileService, never()).getVersionDocumentId("7");
  }

  /**
   * A user may restore a version in person only when they may edit its file:
   * never a version of a file the platform created for the space, of a file
   * they can't edit, of no file, nor for an id that isn't a node id or when a
   * lookup fails; the trashed-node resolver answers no for everyone, so a
   * manager asks for a restore from the trash (EXO-95280).
   * Mutants: the file's right not read (the version's own id checked), the
   * creator check lost, a failing lookup let through, the id check removed.
   *
   * @throws Exception never
   */
  @Test
  public void aVersionIsRestoredOnTheWordOfWhoMayEditItsFile() throws Exception {
    Identity mary = new Identity("mary");
    Identity john = new Identity("john");
    when(documentFileService.getAclUserIdentity("mary")).thenReturn(mary);
    when(documentFileService.getAclUserIdentity("john")).thenReturn(john);
    FileNode file = new FileNode();
    file.setId(FILE_ID);
    file.setCreatorUserName("mary");
    when(documentFileService.getVersionDocumentId(NODE_ID)).thenReturn(FILE_ID);
    when(documentFileService.getVersionDocumentId(NODE_ID.toUpperCase())).thenReturn(FILE_ID);
    when(documentFileService.getDocumentSpaceGroupId(FILE_ID)).thenReturn("/spaces/team");
    when(documentFileService.getDocumentById(FILE_ID)).thenReturn(file);
    when(documentFileService.getDocumentById(NODE_ID)).thenReturn(file);
    when(documentFileService.hasEditPermissionOnDocumentAsIdentity(FILE_ID, mary)).thenReturn(true);
    when(documentFileService.hasEditPermissionOnDocumentAsIdentity(NODE_ID, john)).thenReturn(true);

    assertTrue(versions.canEdit(NODE_ID, "mary"));
    assertFalse(versions.canEdit(NODE_ID, "john"));
    assertFalse(versions.canEdit(NODE_ID.toUpperCase(), "mary"));
    assertFalse(trashed.canEdit(NODE_ID, "mary"));

    file.setCreatorUserName("__system");
    assertFalse(versions.canEdit(NODE_ID, "mary"));
    file.setCreatorUserName("mary");

    when(documentFileService.getVersionDocumentId(NODE_ID)).thenReturn(null);
    assertFalse(versions.canEdit(NODE_ID, "mary"));
    when(documentFileService.getVersionDocumentId(NODE_ID)).thenThrow(new IllegalStateException("repository down"));
    assertFalse(versions.canEdit(NODE_ID, "mary"));
  }

}
