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
package org.exoplatform.documents.storage.jcr.lock;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import javax.jcr.ItemExistsException;
import javax.jcr.Node;
import javax.jcr.Property;
import javax.jcr.RepositoryException;
import javax.jcr.lock.Lock;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;

/**
 * What a real repository does not show on demand: the failures of a
 * concurrent creation of the lock node and of a run id that cannot be
 * written, and which session the lock is taken, checked and released through.
 */
@ExtendWith(MockitoExtension.class)
class RepositoryRunLockTest {

  private static final String PATH = RepositoryRunLock.LOCK_PARENT_PATH + "/aLock";

  @Mock
  private RepositoryService    repositoryService;

  @Mock
  private ManageableRepository repository;

  @Mock
  private RepositoryEntry      repositoryEntry;

  @Mock
  private ExtendedSession      session;

  @Mock
  private Node                 parent;

  @Mock
  private Node                 node;

  private RepositoryRunLock    runLock;

  @BeforeEach
  void setUp() throws Exception {
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getName()).thenReturn("repository");
    when(repository.getSystemSession(RepositoryRunLock.WORKSPACE)).thenReturn(session);
    runLock = new RepositoryRunLock(repositoryService);
  }

  @Test
  void testALockNodeAnotherRunCreatesAtTheSameTimeMeansTheLockIsHeld() throws Exception {
    when(session.itemExists(PATH)).thenReturn(false);
    when(session.getItem(RepositoryRunLock.LOCK_PARENT_PATH)).thenReturn(parent);
    when(parent.addNode("aLock", "nt:unstructured")).thenReturn(node);
    doThrow(new ItemExistsException("created by another run")).when(parent).save();

    assertNull(runLock.tryLock("aLock"));

    verify(session).refresh(false);
    verify(node, never()).lock(anyBoolean(), anyBoolean());
    verify(session).logout();
  }

  /**
   * The session that took the lock is closed once the lock is taken, and the
   * release unlocks through a fresh system session: on the product, the
   * session registry expires a session unused for its max age (300 s), a
   * refresh never touching it, and an unlock through it then fails, leaving
   * the lock to its expiry. Kills a session kept open and a release through
   * it.
   */
  @Test
  void testTheLockingSessionIsClosedAndTheReleaseGoesThroughAFreshOne() throws Exception {
    ExtendedSession checking = mock(ExtendedSession.class);
    ExtendedSession releasing = mock(ExtendedSession.class);
    Node checked = mock(Node.class);
    Node released = mock(Node.class);
    Property runId = mock(Property.class);
    Lock lock = mock(Lock.class);
    when(repository.getSystemSession(RepositoryRunLock.WORKSPACE)).thenReturn(session, checking, releasing);
    when(session.itemExists(PATH)).thenReturn(true);
    when(session.getItem(PATH)).thenReturn(node);
    when(node.isNodeType(RepositoryRunLock.MIX_LOCKABLE)).thenReturn(true);
    when(node.lock(false, false)).thenReturn(lock);
    when(checking.getItem(PATH)).thenReturn(checked);
    when(checked.hasProperty(RepositoryRunLock.RUN_ID)).thenReturn(true);
    when(checked.getProperty(RepositoryRunLock.RUN_ID)).thenReturn(runId);
    when(releasing.getItem(PATH)).thenReturn(released);

    HeldRunLock held = runLock.tryLock("aLock");
    verify(session).logout();
    when(runId.getString()).thenReturn(held.getRunId());
    held.release();

    verify(lock).refresh();
    verify(released).unlock();
    verify(node, never()).unlock();
    verify(releasing).logout();
  }

  @Test
  void testARunIdThatCannotBeWrittenUnlocksTheNodeAgain() throws Exception {
    when(session.itemExists(PATH)).thenReturn(true);
    when(session.getItem(PATH)).thenReturn(node);
    when(node.isNodeType(RepositoryRunLock.MIX_LOCKABLE)).thenReturn(true);
    when(node.setProperty(anyString(), anyString())).thenThrow(new RepositoryException("write refused"));

    assertThrows(RepositoryException.class, () -> runLock.tryLock("aLock"));

    InOrder order = inOrder(node, session);
    order.verify(node).lock(false, false);
    order.verify(session).refresh(false);
    order.verify(node).unlock();
    verify(session).logout();
  }

}
