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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import org.exoplatform.container.PortalContainer;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionStatus;
import org.exoplatform.documents.model.ActionType;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;

/**
 * A bulk action runs on a pool thread that carries no ConversationState of its
 * own: its user is held in {@link BulkActionActor} while it runs, for the moves
 * it saves through a system session, whether it applies an operation to each
 * item, as a bulk restore from the Recycle Bin, or works through a session.
 */
class ActionThreadActorTest {

  private final List<String> actors      = new ArrayList<>();

  private final List<Object> threadUsers = new ArrayList<>();

  @AfterEach
  void tearDown() {
    BulkActionActor.clear();
    ConversationState.setCurrent(null);
  }

  /**
   * Each item of a Recycle Bin is restored with the action's user held and as
   * the thread's user, and both are cleared once the action ends. Mutants: the
   * holder set after the item actions return; not cleared.
   */
  @Test
  void aBulkRestoreHoldsItsUserWhileItRunsAndClearsItAfter() {
    ActionData actionData = actionData(ActionType.RESTORE);
    ActionThread thread = new ActionThread(mock(BulkStorageActionService.class),
                                           mock(ListenerService.class),
                                           actionData,
                                           List.of("a", "b"),
                                           itemId -> {
                                             recordUsers();
                                             return true;
                                           });

    try (MockedStatic<PortalContainer> portal = mockStatic(PortalContainer.class)) {
      thread.run();
    }

    assertEquals(List.of("admin", "admin"), actors);
    assertEquals(List.of("admin", "admin"), threadUsers);
    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), actionData.getStatus());
    assertNull(BulkActionActor.get());
    assertNull(ConversationState.getCurrent());
  }

  /**
   * An action that works through a session holds its user too. Mutants: the
   * holder not set; not cleared.
   */
  @Test
  void aBulkDeletionHoldsItsUserWhileItRunsAndClearsItAfter() throws Exception {
    ActionThread thread = deletionThread();

    try (MockedStatic<PortalContainer> portal = mockStatic(PortalContainer.class);
        MockedStatic<RequestLifeCycle> cycle = mockStatic(RequestLifeCycle.class)) {
      thread.run();
    }

    assertEquals(List.of("admin", "admin"), actors);
    assertNull(BulkActionActor.get());
  }

  /**
   * The holder is cleared even when the end of the request's life cycle
   * fails, the pool reusing its threads. Mutant: the clear outside a finally
   * of its own.
   */
  @Test
  void theHolderIsClearedWhenTheRequestCycleFailsToEnd() throws Exception {
    ActionThread thread = deletionThread();

    try (MockedStatic<PortalContainer> portal = mockStatic(PortalContainer.class);
        MockedStatic<RequestLifeCycle> cycle = mockStatic(RequestLifeCycle.class)) {
      cycle.when(RequestLifeCycle::end).thenThrow(new IllegalStateException("end"));
      assertThrows(IllegalStateException.class, thread::run);
    }

    assertNull(BulkActionActor.get());
  }

  private ActionThread deletionThread() throws Exception {
    JCRDeleteFileStorage deleteStorage = mock(JCRDeleteFileStorage.class);
    doAnswer(invocation -> {
      recordUsers();
      return null;
    }).when(deleteStorage)
      .deleteDocument(any(), any(), any(), anyBoolean(), anyBoolean(), anyLong(), any(), anyLong());
    return new ActionThread(null,
                            deleteStorage,
                            null,
                            mock(ListenerService.class),
                            null,
                            actionData(ActionType.DELETE),
                            (Node) null,
                            null,
                            (Session) null,
                            List.of(item("/Groups/spaces/a/Documents/a.docx"), item("/Groups/spaces/a/Documents/b.docx")),
                            1L);
  }

  private static ActionData actionData(ActionType actionType) {
    ActionData actionData = new ActionData();
    actionData.setActionType(actionType.name());
    actionData.setStatus(ActionStatus.IN_PROGRESS.name());
    actionData.setIdentity(new Identity("admin"));
    return actionData;
  }

  private void recordUsers() {
    actors.add(BulkActionActor.get());
    ConversationState state = ConversationState.getCurrent();
    threadUsers.add(state == null ? null : state.getIdentity().getUserId());
  }

  private static AbstractNode item(String path) {
    AbstractNode item = mock(AbstractNode.class);
    when(item.getPath()).thenReturn(path);
    return item;
  }

}
