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
package org.exoplatform.documents.storage.jcr.constant;

/**
 * How a run of the arrival retry ended
 */
public enum ArrivalRetryRunStatus {

  /** No failure is recorded: the run took no lock and did nothing */
  NOTHING_RECORDED,

  /** Another run holds the lock: this one wrote nothing */
  LOCK_HELD,

  /**
   * The run lost its lock on the way, to its expiry, a node start's lock sweep
   * or another run: it stopped, leaving the nodes it had not reached recorded
   */
  LOCK_LOST,

  /**
   * The run went through every recorded node; a node it could not handle stays
   * recorded for the next run
   */
  COMPLETED

}
