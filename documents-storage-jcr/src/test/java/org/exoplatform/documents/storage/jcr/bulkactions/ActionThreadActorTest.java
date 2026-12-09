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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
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
 * A bulk action runs on a pool thread that carries no ConversationState: its
 * user is held in {@link BulkActionActor} while it runs, for the moves it
 * saves through a system session, a bulk restore from the trash among them.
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
   * Each item is restored with the action's user held, the thread's
   * ConversationState left as it is, and the holder cleared once the action
   * ends. Mutants: the holder not set; not cleared.
   */
  @Test
  void aBulkRestoreHoldsItsUserWhileItRunsAndClearsItAfter() throws Exception {
    ActionThread thread = restoreThread();

    try (MockedStatic<PortalContainer> portal = mockStatic(PortalContainer.class);
        MockedStatic<RequestLifeCycle> cycle = mockStatic(RequestLifeCycle.class)) {
      thread.run();
    }

    assertEquals(List.of("admin", "admin"), actors);
    assertEquals(Arrays.asList(null, null), threadUsers);
    assertNull(BulkActionActor.get());
  }

  /**
   * The holder is cleared even when the end of the request's life cycle
   * fails, the pool reusing its threads. Mutant: the clear outside a finally
   * of its own.
   */
  @Test
  void theHolderIsClearedWhenTheRequestCycleFailsToEnd() throws Exception {
    ActionThread thread = restoreThread();

    try (MockedStatic<PortalContainer> portal = mockStatic(PortalContainer.class);
        MockedStatic<RequestLifeCycle> cycle = mockStatic(RequestLifeCycle.class)) {
      cycle.when(RequestLifeCycle::end).thenThrow(new IllegalStateException("end"));
      assertThrows(IllegalStateException.class, thread::run);
    }

    assertNull(BulkActionActor.get());
  }

  private ActionThread restoreThread() throws Exception {
    ActionData actionData = new ActionData();
    actionData.setActionType(ActionType.RESTORE.name());
    actionData.setStatus(ActionStatus.IN_PROGRESS.name());
    actionData.setIdentity(new Identity("admin"));
    JCRDeleteFileStorage deleteStorage = mock(JCRDeleteFileStorage.class);
    doAnswer(invocation -> {
      actors.add(BulkActionActor.get());
      threadUsers.add(ConversationState.getCurrent());
      return null;
    }).when(deleteStorage).restoreFromTrash(anyString());
    return new ActionThread(null,
                            deleteStorage,
                            null,
                            mock(ListenerService.class),
                            null,
                            actionData,
                            (Node) null,
                            null,
                            (Session) null,
                            List.of(item("/Trash/a.docx"), item("/Trash/b.docx")),
                            1L);
  }

  private static AbstractNode item(String path) {
    AbstractNode item = mock(AbstractNode.class);
    when(item.getPath()).thenReturn(path);
    return item;
  }

}
