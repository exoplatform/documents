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

import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryRunStatus;

/**
 * How a run of the arrival retry ended, with the figures its log line gives.
 *
 * @param status how the run ended
 * @param handled the recorded nodes whose records it handled and removed
 * @param leftRecorded the recorded nodes it reached and left recorded
 * @param notReached the recorded nodes a run that lost its lock did not reach
 */
public record ArrivalRetryRun(ArrivalRetryRunStatus status, int handled, int leftRecorded, int notReached) {

  /**
   * @param status a run that reached no node
   * @return its result
   */
  public static ArrivalRetryRun of(ArrivalRetryRunStatus status) {
    return new ArrivalRetryRun(status, 0, 0, 0);
  }

}
