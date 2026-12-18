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

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * What a run of the arrival retry knows of the nodes restored from the trash
 * or the quarantine that it selected: their paths, read before the first
 * node's turn, then again at each node's own turn and, for one whose path
 * could not be read, at a dependent's turn; and, for those the restore could
 * not decide (their read failed, or their parent's), the verdict of their
 * turn in this run when its handling succeeded without deferring its merge,
 * whether its records were then removed or not: {@link NodeTurn#keptApplied}.
 */
public class ArrivalRetryRunState {

  private final Map<String, String>  restorePaths = new HashMap<>();

  private final Map<String, String>  undecided    = new HashMap<>();

  private final Map<String, Boolean> verdicts     = new HashMap<>();

  private final Map<String, Set<String>> unplaced = new HashMap<>();

  /**
   * @param nodeId a selected node with a restore record
   * @param path its path, the last one read
   * @param withoutVerdict true when one of its restore records holds no list
   */
  public void addRestoredNode(String nodeId, String path, boolean withoutVerdict) {
    unplaced.remove(nodeId);
    restorePaths.put(nodeId, path);
    if (withoutVerdict) {
      undecided.put(nodeId, path);
    }
  }

  /**
   * @param nodeId a selected node the restore could not decide, whose path
   *          could not be read
   * @param landingFolderIds the folders its restores landed in
   */
  public void addUnplaced(String nodeId, Set<String> landingFolderIds) {
    unplaced.put(nodeId, landingFolderIds);
  }

  /**
   * @return the selected nodes the restore could not decide whose path is not
   *         known, the folders their restores landed in by their ids
   */
  public Map<String, Set<String>> getUnplaced() {
    return unplaced;
  }

  /**
   * @return the selected restored nodes' paths, by their ids
   */
  public Map<String, String> getRestorePaths() {
    return restorePaths;
  }

  /**
   * @return the selected restored nodes the restore could not decide, their
   *         paths by their ids
   */
  public Map<String, String> getUndecided() {
    return undecided;
  }

  /**
   * @param nodeId a node the restore could not decide, handled in this run
   * @param kept its turn's {@link NodeTurn#keptApplied}
   */
  public void setVerdict(String nodeId, boolean kept) {
    verdicts.put(nodeId, kept);
  }

  /**
   * @param nodeId a node the restore could not decide
   * @return its turn's {@link NodeTurn#keptApplied} in this run, null when
   *         this run did not handle it
   */
  public Boolean getVerdict(String nodeId) {
    return verdicts.get(nodeId);
  }

}
