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

import javax.jcr.lock.Lock;

import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * A {@link RepositoryRunLock} held by a run. The lock expires when it is not
 * refreshed for the workspace's lock time-out, and a node start's lock sweep
 * may remove it: the run calls {@link #check} before each node's write (each
 * node's turn) and at least every minute otherwise, and stops at the first
 * check that fails. Only a run that completed, its lock still its own,
 * releases it: a run that stopped leaves the lock to its holder or to its
 * expiry.
 */
public class HeldRunLock {

  private static final Log        LOG = ExoLogger.getLogger(HeldRunLock.class);

  private final RepositoryRunLock runLock;

  private final Lock              lock;

  private final String            path;

  private final String            runId;

  private boolean                 lost;

  HeldRunLock(RepositoryRunLock runLock, Lock lock, String path, String runId) {
    this.runLock = runLock;
    this.lock = lock;
    this.path = path;
    this.runId = runId;
  }

  /**
   * Renews the lock's lifetime, then reads the run id on the lock node: the
   * product's lock manager checks no token on a refresh, so the run id is what
   * tells a run that another one took the lock over.
   *
   * @return true while this run holds the lock; once false, false at every
   *         later call
   */
  public boolean check() {
    if (lost) {
      return false;
    }
    try {
      lock.refresh();
      String holder = runLock.readRunId(path);
      if (!runId.equals(holder)) {
        LOG.warn("The lock {} is now held by another run, this run stops", path);
        lost = true;
      }
    } catch (Exception e) {
      LOG.warn("The lock {} could not be refreshed, this run stops", path, e);
      lost = true;
    }
    return !lost;
  }

  /**
   * Unlocks the lock node when this run still holds it, at the end of a run
   * that completed; a run that lost it leaves it as it is. The unlock goes
   * through a fresh system session, which a system session's unlock lets
   * through whatever the lock's token: the session that took the lock was
   * closed once the lock was taken, the lock, open-scoped, outliving it, and
   * a refresh never needing it.
   */
  public void release() {
    if (check()) {
      try {
        runLock.unlock(path);
      } catch (Exception e) {
        LOG.warn("The lock {} could not be released, it is left to its expiry or to a node start's lock sweep", path, e);
      }
    }
  }

  /**
   * @return this run's id, written on the lock node
   */
  public String getRunId() {
    return runId;
  }

}
