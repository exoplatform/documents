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

/**
 * One node a restore from the trash or the quarantine brings back into a
 * space's drive, as the restore selected it, and what the restore decided and
 * did on it at its turn. The nodes below it read it as an ancestor: a node the
 * space keeps, handled, gives its entries to an arriving node below it.
 */
public class RestoredNode {

  private final String id;

  private final String path;

  /** The node carries no list of its own, or is gone or moved out since */
  private boolean      skipped;

  /**
   * A read of the node failed, the restore's own or the helper's: its children
   * wait whole, the folder exception reading its list
   */
  private boolean      readFailed;

  /** The node waits whole on its parent, whose read failed: no verdict */
  private boolean      waiting;

  /** D-41's verdict: the space keeps the node; null while not decided */
  private Boolean      kept;

  /** The node's list was written, or left as the rules leave it */
  private boolean      handled;

  /**
   * @param id the node's id
   * @param path the node's path when the restore selected it
   */
  public RestoredNode(String id, String path) {
    this.id = id;
    this.path = path;
  }

  public String getId() {
    return id;
  }

  public String getPath() {
    return path;
  }

  public boolean isSkipped() {
    return skipped;
  }

  public void setSkipped(boolean skipped) {
    this.skipped = skipped;
  }

  public boolean isReadFailed() {
    return readFailed;
  }

  public void setReadFailed(boolean readFailed) {
    this.readFailed = readFailed;
  }

  public boolean isWaiting() {
    return waiting;
  }

  public void setWaiting(boolean waiting) {
    this.waiting = waiting;
  }

  /**
   * @return true when no verdict is known for the node, its read having failed
   *         or its parent's
   */
  public boolean isVerdictUnknown() {
    return kept == null && (readFailed || waiting);
  }

  public Boolean getKept() {
    return kept;
  }

  public void setKept(Boolean kept) {
    this.kept = kept;
  }

  public boolean isHandled() {
    return handled;
  }

  public void setHandled(boolean handled) {
    this.handled = handled;
  }

  /**
   * @param ancestor another node of the restore
   * @return true when that node lies above this one
   */
  public boolean isBelow(RestoredNode ancestor) {
    return path.startsWith(ancestor.path + "/");
  }

  /**
   * @param other another node of the restore
   * @return true when that node is this one's parent
   */
  public boolean isChildOf(RestoredNode other) {
    return isBelow(other) && path.indexOf('/', other.path.length() + 1) < 0;
  }

}
