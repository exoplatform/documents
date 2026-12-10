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
 * The trash home node, as the trash storage is configured with it.
 *
 * @param path the path of the trash home node
 * @param workspace the workspace of the trash home node, null for the default
 *          workspace
 */
public record TrashHome(String path, String workspace) {

  /**
   * @param folderWorkspace the workspace of the folders
   * @return true when the trash is in the workspace of the folders
   */
  public boolean isIn(String folderWorkspace) {
    return workspace == null || workspace.equals(folderWorkspace);
  }
}
