/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.storage.jcr.model;

/**
 * What a run of the upgrade that stores the folders named {@code %} under
 * {@code %25}, or a suffixed name when that one is taken, did.
 */
public class PercentFolderNameReport {

  private int renamed;

  private int trashedRenamed;

  private int suffixed;

  private int failed;

  private int mappingsUpdated;

  private int mappingUpdatesFailed;

  private int restorePathsUpdated;

  /**
   * @return the folders under the two trees whose rename was saved; the trashed
   *         folders are counted by {@link #getTrashedRenamed()}
   */
  public int getRenamed() {
    return renamed;
  }

  /**
   * @return the trashed folders given a new name as the last segment of their
   *         restore path
   */
  public int getTrashedRenamed() {
    return trashedRenamed;
  }

  /**
   * @return the folders, and the trashed folders, given a suffixed name because
   *         their parent already holds a node named {@code %25}: a part of
   *         {@link #getRenamed()} and of {@link #getTrashedRenamed()}
   */
  public int getSuffixed() {
    return suffixed;
  }

  public int getFailed() {
    return failed;
  }

  public int getMappingsUpdated() {
    return mappingsUpdated;
  }

  public int getMappingUpdatesFailed() {
    return mappingUpdatesFailed;
  }

  public int getRestorePathsUpdated() {
    return restorePathsUpdated;
  }

  public void folderRenamed() {
    renamed++;
  }

  public void trashedFoldersRenamed(int count) {
    trashedRenamed += count;
  }

  public void folderSuffixed() {
    suffixed++;
  }

  public void failure() {
    failed++;
  }

  public void mappingsRewritten(int count) {
    mappingsUpdated += count;
  }

  public void mappingUpdateFailure() {
    mappingUpdatesFailed++;
  }

  public void restorePathsRewritten(int count) {
    restorePathsUpdated += count;
  }

  @Override
  public String toString() {
    return ("folders renamed %s, trashed folders renamed %s, folders and trashed folders given a suffixed name %s, "
        + "failed %s, WebDAV mappings updated %s, mapping updates failed %s, "
        + "restore paths updated %s").formatted(renamed,
                                               trashedRenamed,
                                               suffixed,
                                               failed,
                                               mappingsUpdated,
                                               mappingUpdatesFailed,
                                               restorePathsUpdated);
  }

}
