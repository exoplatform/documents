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

import java.util.UUID;

import javax.jcr.ItemExistsException;
import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.lock.Lock;
import javax.jcr.lock.LockException;

import org.springframework.stereotype.Component;

import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * A lock that lets one run of a job work at a time, across the servers of a
 * cluster: a node of its own under {@link #LOCK_PARENT_PATH} in the
 * collaboration workspace, locked open-scoped by the run that holds it. Nothing
 * else makes an upgrade plugin or a job run on one server only (commons ledger
 * an-upgrade-plugin-can-run-on-two-nodes-of-a-cluster). The lock cannot keep the
 * run's own writes out, made through a system session, which no lock refuses:
 * the run checks it holds the lock before each node's write (each node's turn)
 * instead
 * ({@link HeldRunLock#check}).
 */
@Component
public class RepositoryRunLock {

  public static final String  WORKSPACE        = "collaboration";

  public static final String  LOCK_PARENT_PATH = "/exo:applications";

  static final String         RUN_ID           = "runId";

  static final String         MIX_LOCKABLE     = "mix:lockable";

  private static final Log    LOG              = ExoLogger.getLogger(RepositoryRunLock.class);

  private final RepositoryService repositoryService;

  public RepositoryRunLock(RepositoryService repositoryService) {
    this.repositoryService = repositoryService;
  }

  /**
   * Takes the lock of a job: its node is created the first time, with
   * {@code mix:lockable}, which is added again when a node start's lock sweep
   * (ecms {@code LockServiceImpl}) removed it, then locked open-scoped, and the
   * run's own id written on it right after.
   *
   * @param name the lock node's name, one per job
   * @return the lock held by this run, or null when another run holds it, or
   *         creates its node at the same time
   * @throws RepositoryException when the lock node cannot be read, created or
   *           locked for another reason
   */
  public HeldRunLock tryLock(String name) throws RepositoryException {
    String path = LOCK_PARENT_PATH + "/" + name;
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      Session session = systemProvider.getSession(WORKSPACE, repositoryService.getCurrentRepository());
      Node node = getLockNode(session, path);
      if (node == null) {
        return null;
      }
      Lock lock;
      try {
        lock = node.lock(false, false);
      } catch (LockException e) {
        LOG.debug("The lock {} is held by another run", path, e);
        return null;
      }
      String runId = UUID.randomUUID().toString();
      try {
        node.setProperty(RUN_ID, runId);
        node.save();
      } catch (RepositoryException | RuntimeException e) {
        session.refresh(false);
        node.unlock();
        throw e;
      }
      return new HeldRunLock(this, lock, path, runId);
    } finally {
      // the lock is open-scoped: it outlives the session that took it, which nothing uses again
      systemProvider.close();
    }
  }

  /**
   * Reads a lock node's run id through a fresh system session, so that a run id
   * another run wrote since is seen whatever this run's session holds.
   *
   * @param path the lock node's path
   * @return the run id the lock node carries, null when it carries none
   * @throws RepositoryException when it cannot be read
   */
  String readRunId(String path) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      Session session = systemProvider.getSession(WORKSPACE, repositoryService.getCurrentRepository());
      Node node = (Node) session.getItem(path);
      return node.hasProperty(RUN_ID) ? node.getProperty(RUN_ID).getString() : null;
    } finally {
      systemProvider.close();
    }
  }

  /**
   * Unlocks a lock node through a fresh system session.
   *
   * @param path the lock node's path
   * @throws RepositoryException when it cannot be unlocked
   */
  void unlock(String path) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      Session session = systemProvider.getSession(WORKSPACE, repositoryService.getCurrentRepository());
      ((Node) session.getItem(path)).unlock();
    } finally {
      systemProvider.close();
    }
  }

  private Node getLockNode(Session session, String path) throws RepositoryException {
    if (!session.itemExists(path)) {
      Node parent = (Node) session.getItem(LOCK_PARENT_PATH);
      try {
        Node created = parent.addNode(path.substring(path.lastIndexOf('/') + 1), "nt:unstructured");
        created.addMixin(MIX_LOCKABLE);
        parent.save();
      } catch (ItemExistsException e) {
        LOG.debug("The lock node {} is being created by another run", path, e);
        session.refresh(false);
        return null;
      }
    }
    Node node = (Node) session.getItem(path);
    if (!node.isNodeType(MIX_LOCKABLE)) {
      node.addMixin(MIX_LOCKABLE);
      node.save();
    }
    return node;
  }

}
