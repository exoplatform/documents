/*
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2027 Meeds Association contact@meeds.io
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
package org.exoplatform.documents.mcp;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.model.NodePermission;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;

import io.meeds.mcp.server.util.McpToolRights;

/**
 * A change of a file its user has no right to make is refused before they are
 * asked to approve it (EXO-98516).
 */
@ExtendWith(MockitoExtension.class)
class DocumentRightsPrecheckTest {

  private static final String    USER = "samuel";

  @Mock
  private DocumentFileService    documentFileService;

  @InjectMocks
  private DocumentRightsPrecheck precheck;

  private final FileNode         file   = new FileNode();

  private final Identity         samuel = new Identity(USER);

  @BeforeEach
  void setUp() throws Exception {
    file.setId("f1");
    file.setName("Prices.pdf");
    file.setCreatorUserName("mary");
    file.setAcl(new NodePermission());
    lenient().when(documentFileService.getAclUserIdentity(USER)).thenReturn(samuel);
    lenient().when(documentFileService.getDocumentByIdAsIdentity("f1", samuel)).thenReturn(file);
    lenient().when(documentFileService.getDocumentByIdAsIdentity("s1", samuel)).thenReturn(file);
  }

  /** Mutants: one tool forgotten; another one checked. */
  @Test
  void checksTheRightsOfTheFiveTools() {
    for (String tool : new String[] { "delete_document", "share_document", "create_public_link", "set_document_visibility",
                                      "move_document" }) {
      assertTrue(precheck.supports(tool), tool);
      assertTrue(precheck.checksRights(tool), tool);
    }
    assertFalse(precheck.supports("rename_document"));
    assertFalse(precheck.supports(null));
  }

  /** Who can edit it may share, publish, hide and move it, and no one else. */
  @ParameterizedTest
  @ValueSource(strings = { "share_document", "create_public_link", "set_document_visibility", "move_document" })
  void needsTheRightToEdit(String tool) throws Exception {
    String refusal = refusal(tool, "f1");
    assertTrue(refusal.contains("'Prices.pdf'. Someone who can edit it can."), refusal);
    when(documentFileService.hasEditPermissionOnDocumentAsIdentity("f1", samuel)).thenReturn(true);
    assertDoesNotThrow(() -> precheck.check(tool, Map.of("documentId", "f1"), USER));
  }

  /** The right to delete is the file's own, or its creator's; unknown, the store tells it. */
  @Test
  void deletingNeedsTheRightToDelete() {
    assertTrue(refusal("delete_document", "f1").contains("delete 'Prices.pdf'. Its creator, or someone who has the right to delete it, can."));
    file.getAcl().setCanDelete(true);
    assertDoesNotThrow(() -> precheck.check("delete_document", Map.of("documentId", "f1"), USER));
    file.setAcl(new NodePermission());
    file.setCreatorUserName(USER);
    assertDoesNotThrow(() -> precheck.check("delete_document", Map.of("documentId", "f1"), USER));
    file.setCreatorUserName("mary");
    file.setAcl(null);
    assertDoesNotThrow(() -> precheck.check("delete_document", Map.of("documentId", "f1"), USER));
  }

  /** A shortcut's own rights aren't its target's; sharing it shares the target. */
  @Test
  void aShortcutIsNotItsTarget() {
    for (String tool : new String[] { "delete_document", "set_document_visibility", "move_document" }) {
      assertDoesNotThrow(() -> precheck.check(tool, Map.of("documentId", "s1"), USER), tool);
    }
    assertTrue(refusal("share_document", "s1").contains("share 'Prices.pdf'"));
  }

  /** A file the user can't read and one that doesn't exist get one answer, with no name. */
  @Test
  void whatCannotBeReadAnswersAsWhatDoesNotExist() throws Exception {
    assertEquals(McpToolRights.NOT_FOUND, refusal("delete_document", "hidden"));
    when(documentFileService.getAclUserIdentity(USER)).thenThrow(new IllegalAccessException("unknown samuel")).thenReturn(null);
    assertEquals(McpToolRights.NOT_FOUND, refusal("delete_document", "f1"));
    assertEquals(McpToolRights.NOT_FOUND, refusal("delete_document", "f1"));
  }

  /** The rights read are those of the user it is asked about, with somebody else or nobody on the thread. Mutant: a read that acts as the thread's user. */
  @Test
  void theThreadsUserDoesNotCount() throws Exception {
    try {
      for (ConversationState state : new ConversationState[] { null, new ConversationState(new Identity("mary")) }) {
        ConversationState.setCurrent(state);
        assertTrue(refusal("share_document", "f1").contains("share 'Prices.pdf'"));
      }
      verify(documentFileService, never()).getDocumentById(any(), any());
      verify(documentFileService, never()).hasEditPermissionOnDocument(any(), anyLong());
    } finally {
      ConversationState.setCurrent(null);
    }
  }

  /** A call that names no file is left to the tool. */
  @Test
  void aCallThatNamesNothingIsLeftToTheTool() {
    assertDoesNotThrow(() -> precheck.check("delete_document", Map.of(), USER));
    assertDoesNotThrow(() -> precheck.check("delete_document", Map.of("documentId", " "), USER));
  }

  private String refusal(String tool, String documentId) {
    return assertThrows(IllegalArgumentException.class,
                        () -> precheck.check(tool, Map.of("documentId", documentId), USER)).getMessage();
  }

}
