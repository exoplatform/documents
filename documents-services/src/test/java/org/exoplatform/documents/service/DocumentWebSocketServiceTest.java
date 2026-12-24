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
package org.exoplatform.documents.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mortbay.cometd.continuation.EXoContinuationBayeux;

import org.exoplatform.documents.model.ActionData;
import org.exoplatform.services.security.Identity;
import org.exoplatform.ws.frameworks.cometd.ContinuationService;
import org.exoplatform.ws.frameworks.json.impl.JsonException;
import org.exoplatform.ws.frameworks.json.impl.JsonGeneratorImpl;
import org.exoplatform.ws.frameworks.json.value.JsonValue;

class DocumentWebSocketServiceTest {

  private static final Set<String>       FIELDS              = Set.of("actionId",
                                                                      "status",
                                                                      "actionType",
                                                                      "message",
                                                                      "numberOfItems",
                                                                      "treatedItemsIds",
                                                                      "userName",
                                                                      "folderPath",
                                                                      "conflict",
                                                                      "documentInProgress",
                                                                      "parentFolder",
                                                                      "parentFolderName",
                                                                      "importedFilesCount",
                                                                      "duration",
                                                                      "size",
                                                                      "createdFiles",
                                                                      "ignoredFiles",
                                                                      "duplicatedFiles",
                                                                      "updatedFiles",
                                                                      "failedFiles");

  private final ContinuationService      continuationService = mock(ContinuationService.class);

  private final DocumentWebSocketService service             =
                                                 new DocumentWebSocketService(continuationService,
                                                                              mock(EXoContinuationBayeux.class));

  @Test
  void messageToOneUserHoldsTheExpectedFields() throws Exception {
    ActionData actionData = actionData();
    when(continuationService.isPresent("john")).thenReturn(true);

    service.sendMessage("event", actionData, actionData.getIdentity());

    ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
    verify(continuationService).sendMessage(eq("john"), eq(DocumentWebSocketService.COMETD_CHANNEL), message.capture());
    assertEquals(FIELDS, fieldsOf(message.getValue()));
  }

  @Test
  void broadcastMessageHoldsTheExpectedFields() throws Exception {
    service.sendBroadcastMessage("event", actionData());

    ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
    verify(continuationService).sendBroadcastMessage(eq(DocumentWebSocketService.COMETD_CHANNEL), message.capture());
    assertEquals(FIELDS, fieldsOf(message.getValue()));
  }

  /** An action with a value in each field, so that the message leaves none out for being empty. */
  private ActionData actionData() {
    ActionData actionData = new ActionData();
    actionData.setActionId("1");
    actionData.setStatus("status");
    actionData.setActionType("type");
    actionData.setMessage("message");
    actionData.setNumberOfItems(1);
    actionData.setTreatedItemsIds(List.of("id"));
    actionData.setDownloadZipPath("zip");
    actionData.setIdentity(new Identity("john"));
    actionData.setTempFolderPath("folder");
    actionData.setUserName("john");
    actionData.setFolderPath("path");
    actionData.setConflict("ignore");
    actionData.setFiles(List.of("file"));
    actionData.setDocumentInProgress("file");
    actionData.setParentFolder("parent");
    actionData.setParentFolderName("parent");
    return actionData;
  }

  private Set<String> fieldsOf(String message) throws JsonException {
    JsonValue actionData = new JsonGeneratorImpl().createJsonObjectFromString(message)
                                                  .getElement("message")
                                                  .getElement("actiondata");
    Set<String> fields = new HashSet<>();
    actionData.getKeys().forEachRemaining(fields::add);
    return fields;
  }
}
