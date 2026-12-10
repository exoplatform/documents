/*
 * Copyright (C) 2026 eXo Platform SAS
 *
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.storage.jcr.bulkactions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import javax.jcr.Session;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import org.exoplatform.container.PortalContainer;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionStatus;
import org.exoplatform.documents.model.ActionType;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Identity;

import io.meeds.social.space.security.SpaceSecurityAudit;

/**
 * A bulk move decides per item (55581 §4.3 row #6): an item whose space keeps
 * its documents inside and that the move would take out of it is that item's
 * failure, logged once on the REST channel the action came through, and the
 * other items move.
 */
class ActionThreadKeptInsideMoveTest {

  /**
   * The refused item is not counted as moved, the action ends with errors,
   * the next item moves and the refusal is logged with the action's user.
   * Mutants: the refusal caught as any other failure (no log line); the loop
   * stopped at the refusal (the second item not moved).
   */
  @Test
  void aRefusedItemIsThatItemsFailureAndIsLogged() throws Exception {
    Identity mary = new Identity("mary");
    ActionData actionData = new ActionData();
    actionData.setActionType(ActionType.MOVE.name());
    actionData.setStatus(ActionStatus.IN_PROGRESS.name());
    actionData.setIdentity(mary);
    Session session = mock(Session.class);
    DocumentFileStorage storage = mock(DocumentFileStorage.class);
    doThrow(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT,
                                                7L,
                                                "protected-target",
                                                DocumentSharingRefusedException.MOVE_ACTION)).when(storage)
                                                                                             .moveDocument(session,
                                                                                                           1L,
                                                                                                           "protected",
                                                                                                           "/dest",
                                                                                                           mary,
                                                                                                           "keepBoth");
    ActionThread thread = new ActionThread(storage,
                                           null,
                                           null,
                                           mock(ListenerService.class),
                                           null,
                                           actionData,
                                           null,
                                           Map.of("destPath", "/dest", "ownerId", 1L),
                                           session,
                                           List.of(item("protected"), item("free")),
                                           1L);

    try (MockedStatic<PortalContainer> portal = mockStatic(PortalContainer.class);
        MockedStatic<RequestLifeCycle> cycle = mockStatic(RequestLifeCycle.class);
        MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      thread.run();

      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "protected-target",
                                                          DocumentSharingRefusedException.MOVE_ACTION,
                                                          "mary",
                                                          DocumentSharingRefusedException.REST_CHANNEL));
      audit.verifyNoMoreInteractions();
    }

    verify(storage).moveDocument(session, 1L, "free", "/dest", mary, "keepBoth");
    assertEquals(List.of("free"), actionData.getTreatedItemsIds());
    assertEquals(ActionStatus.DONE_WITH_ERRORS.name(), actionData.getStatus());
  }

  private static AbstractNode item(String id) {
    AbstractNode item = mock(AbstractNode.class);
    when(item.getId()).thenReturn(id);
    when(item.getName()).thenReturn(id + ".docx");
    return item;
  }

}
