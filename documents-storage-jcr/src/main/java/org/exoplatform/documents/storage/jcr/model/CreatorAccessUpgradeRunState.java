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
package org.exoplatform.documents.storage.jcr.model;

import java.time.Instant;

import org.exoplatform.documents.storage.jcr.lock.HeldRunLock;

/**
 * What a run of the upgrade step holds while it walks: its lock, when it last
 * checked it, and the figures its log line gives.
 */
public class CreatorAccessUpgradeRunState {

  private final HeldRunLock lock;

  private Instant           lastLockCheck;

  private int               written;

  private int               failed;

  private int               heldByRetry;

  private int               withoutSpace;

  public CreatorAccessUpgradeRunState(HeldRunLock lock, Instant lockedAt) {
    this.lock = lock;
    this.lastLockCheck = lockedAt;
  }

  public HeldRunLock getLock() {
    return lock;
  }

  public Instant getLastLockCheck() {
    return lastLockCheck;
  }

  public void setLastLockCheck(Instant lastLockCheck) {
    this.lastLockCheck = lastLockCheck;
  }

  public int getWritten() {
    return written;
  }

  public int getFailed() {
    return failed;
  }

  public int getHeldByRetry() {
    return heldByRetry;
  }

  public int getWithoutSpace() {
    return withoutSpace;
  }

  public void addWritten() {
    written++;
  }

  public void addFailed() {
    failed++;
  }

  public void addHeldByRetry() {
    heldByRetry++;
  }

  public void addWithoutSpace() {
    withoutSpace++;
  }

}
