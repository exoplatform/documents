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
 */
package org.exoplatform.documents.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mortbay.cometd.continuation.EXoContinuationBayeux;

import org.exoplatform.documents.model.ActionData;
import org.exoplatform.services.security.Identity;
import org.exoplatform.ws.frameworks.cometd.ContinuationService;

/**
 * What a bulk action's event carries to the pages of its user, built by the
 * real message and its JSON writer.
 */
class DocumentWebSocketServiceTest {

  /**
   * A download's event carries the action without the nodes its download
   * recorded for the fetch: a selection of the spaces root records one entry
   * per drive, pushed at each event to every page of the user otherwise.
   * Mutant: the record not transient.
   */
  @Test
  void aDownloadsEventLeavesOutTheNodesItsDownloadRecorded() {
    ContinuationService continuationService = mock(ContinuationService.class);
    EXoContinuationBayeux continuationBayeux = mock(EXoContinuationBayeux.class);
    when(continuationBayeux.getCometdContextName()).thenReturn("cometd");
    when(continuationService.isPresent("john")).thenReturn(true);
    ActionData actionData = new ActionData();
    actionData.setActionId("7");
    actionData.setActionType("download");
    actionData.getReadSpaces().put("recorded-document-id", 1L);

    new DocumentWebSocketService(continuationService, continuationBayeux).sendMessage("bulk_action_download",
                                                                                      actionData,
                                                                                      new Identity("john"));

    ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
    verify(continuationService).sendMessage(eq("john"), eq(DocumentWebSocketService.COMETD_CHANNEL), message.capture());
    assertTrue(message.getValue().contains("actionId"), message.getValue());
    assertTrue(message.getValue().contains("download"), message.getValue());
    assertFalse(message.getValue().contains("readSpaces"), message.getValue());
    assertFalse(message.getValue().contains("recorded-document-id"), message.getValue());
  }

}
