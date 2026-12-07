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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import javax.jcr.ItemExistsException;
import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.documents.storage.jcr.JcrAclRepository;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ManageableRepository;

/**
 * The run lock on a real repository and its real lock manager (the product's
 * ISPN cacheable one, as the collaboration workspace configures it).
 */
class RepositoryRunLockRepositoryTest {

  private static ManageableRepository repository;

  private static RepositoryService    repositoryService;

  private RepositoryRunLock           runLock;

  private String                      name;

  private String                      path;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repository = JcrAclRepository.start();
    repositoryService = JcrAclRepository.repositoryService();
    Session session = repository.getSystemSession(RepositoryRunLock.WORKSPACE);
    try {
      if (!session.itemExists(RepositoryRunLock.LOCK_PARENT_PATH)) {
        session.getRootNode().addNode(RepositoryRunLock.LOCK_PARENT_PATH.substring(1), "nt:unstructured");
        session.save();
      }
    } finally {
      session.logout();
    }
  }

  @BeforeEach
  void setUp() {
    runLock = new RepositoryRunLock(repositoryService);
    name = "lock" + UUID.randomUUID().toString().replace("-", "");
    path = RepositoryRunLock.LOCK_PARENT_PATH + "/" + name;
  }

  @Test
  void testTheFirstRunCreatesTheNodeLocksItAndWritesItsRunId() throws Exception {
    HeldRunLock held = runLock.tryLock(name);
    assertNotNull(held);
    Session session = repository.getSystemSession(RepositoryRunLock.WORKSPACE);
    try {
      Node node = (Node) session.getItem(path);
      assertTrue(node.isNodeType(RepositoryRunLock.MIX_LOCKABLE));
      assertTrue(node.isLocked());
      assertEquals(held.getRunId(), node.getProperty(RepositoryRunLock.RUN_ID).getString());
    } finally {
      session.logout();
    }
    assertTrue(held.check());
  }

  @Test
  void testASecondRunFindsTheLockHeldUntilTheFirstReleasesIt() throws Exception {
    HeldRunLock first = runLock.tryLock(name);
    assertNull(runLock.tryLock(name));
    first.release();
    HeldRunLock second = runLock.tryLock(name);
    assertNotNull(second);
    assertNotEquals(first.getRunId(), second.getRunId());
  }

  @Test
  void testAnotherRunIdOnTheNodeStopsTheRunWhichLeavesTheLockInPlace() throws Exception {
    HeldRunLock held = runLock.tryLock(name);
    writeRunId("another run");
    assertFalse(held.check());
    held.release();
    assertTrue(isLocked());
  }

  @Test
  void testARunThatLostTheLockNeverHoldsItAgainNorReleasesIt() throws Exception {
    HeldRunLock held = runLock.tryLock(name);
    writeRunId("another run");
    assertFalse(held.check());
    writeRunId(held.getRunId());
    assertFalse(held.check());
    held.release();
    assertTrue(isLocked());
  }

  /**
   * The engine facts the release relies on: once the session that took it is
   * gone, the lock, open-scoped, stays, is refreshed, and is released through
   * another system session. RepositoryRunLockTest pins that the session is
   * closed and that the release does not go through it.
   */
  @Test
  void testACompletedRunWhoseLockingSessionWentAwayStillReleasesTheLock() throws Exception {
    HeldRunLock held = runLock.tryLock(name);
    assertTrue(isLocked());
    assertTrue(held.check());

    held.release();

    assertFalse(isLocked());
  }

  @Test
  void testALockRemovedUnderTheRunStopsItAtItsNextCheck() throws Exception {
    HeldRunLock held = runLock.tryLock(name);
    Session session = repository.getSystemSession(RepositoryRunLock.WORKSPACE);
    try {
      ((Node) session.getItem(path)).unlock();
    } finally {
      session.logout();
    }
    assertFalse(held.check());
    assertFalse(held.check());
  }

  @Test
  void testTheLockableMixinANodeStartRemovedIsAddedAgain() throws Exception {
    HeldRunLock first = runLock.tryLock(name);
    first.release();
    // what ecms LockServiceImpl does at a node start: unlock, then strip mix:lockable
    Session session = repository.getSystemSession(RepositoryRunLock.WORKSPACE);
    try {
      Node node = (Node) session.getItem(path);
      node.removeMixin(RepositoryRunLock.MIX_LOCKABLE);
      node.save();
      assertFalse(((Node) session.getItem(path)).isNodeType(RepositoryRunLock.MIX_LOCKABLE));
    } finally {
      session.logout();
    }
    HeldRunLock second = runLock.tryLock(name);
    assertNotNull(second);
    assertTrue(isLocked());
  }

  /**
   * The engine fact the lock node's creation relies on: two runs adding the
   * node at once, the second save is refused with ItemExistsException.
   */
  @Test
  void testTheSecondOfTwoConcurrentCreationsIsRefused() throws Exception {
    Session first = repository.getSystemSession(RepositoryRunLock.WORKSPACE);
    Session second = repository.getSystemSession(RepositoryRunLock.WORKSPACE);
    try {
      ((Node) first.getItem(RepositoryRunLock.LOCK_PARENT_PATH)).addNode(name, "nt:unstructured");
      Node secondParent = (Node) second.getItem(RepositoryRunLock.LOCK_PARENT_PATH);
      secondParent.addNode(name, "nt:unstructured");
      first.save();
      assertThrows(ItemExistsException.class, secondParent::save);
    } finally {
      first.logout();
      second.logout();
    }
  }

  private void writeRunId(String runId) throws Exception {
    Session session = repository.getSystemSession(RepositoryRunLock.WORKSPACE);
    try {
      Node node = (Node) session.getItem(path);
      node.setProperty(RepositoryRunLock.RUN_ID, runId);
      node.save();
    } finally {
      session.logout();
    }
  }

  private boolean isLocked() throws Exception {
    Session session = repository.getSystemSession(RepositoryRunLock.WORKSPACE);
    try {
      return ((Node) session.getItem(path)).isLocked();
    } finally {
      session.logout();
    }
  }

}
