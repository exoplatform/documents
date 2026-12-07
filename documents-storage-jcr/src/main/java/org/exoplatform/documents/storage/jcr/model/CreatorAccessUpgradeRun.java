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

import org.exoplatform.documents.storage.jcr.constant.CreatorAccessUpgradeRunStatus;

/**
 * How a run of the upgrade step ended, with the figures its log line gives.
 *
 * @param status how the run ended
 * @param written the nodes whose list the run wrote
 * @param failed the nodes left as they were by a failure, recorded for the
 *          next run
 * @param heldByRetry the nodes left to the retry, lying in a drive one of
 *          their arrival or D-41 restore records names
 * @param withoutSpace the trashed or quarantined nodes whose restore path
 *          leads to no space, skipped
 */
public record CreatorAccessUpgradeRun(CreatorAccessUpgradeRunStatus status,
                                      int written,
                                      int failed,
                                      int heldByRetry,
                                      int withoutSpace) {

  /**
   * @param status a run that wrote no node
   * @return its result
   */
  public static CreatorAccessUpgradeRun of(CreatorAccessUpgradeRunStatus status) {
    return new CreatorAccessUpgradeRun(status, 0, 0, 0, 0);
  }

}
