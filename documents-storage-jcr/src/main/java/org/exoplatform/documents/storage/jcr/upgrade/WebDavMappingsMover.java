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
package org.exoplatform.documents.storage.jcr.upgrade;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.documents.storage.jcr.webdav.entity.WebDavPathMappingEntity;
import org.exoplatform.documents.storage.jcr.webdav.storage.WebDavPathMappingStorage;

/**
 * Gives the WebDAV path mappings of a renamed folder, and of the nodes mapped
 * below it, the JCR paths they have after the rename.
 * <p>
 * {@code WebDavPathMappingUpdaterAction} refreshes the moved folder's own
 * mapping during the save of the move, before this class runs. This class
 * rewrites the mappings below the folder, plus the folder's own if the listener
 * left it.
 * <p>
 * A mapping is addressed by its parent's JCR path and its visible name, so a
 * mapping below the folder changes its identifier too: the new one is saved
 * before the old one is deleted. The WebDAV path and the visible name stay,
 * the name the WebDAV client sees being the folder's title. The mappings below
 * the folder are found through their parent's path, folder by folder. A folder
 * with more mapped children than the index's result window fails the update,
 * logged.
 */
public class WebDavMappingsMover {

  private final WebDavPathMappingStorage storage;

  private final String                   oldPath;

  private final String                   newPath;

  /**
   * @param storage the WebDAV path mappings
   * @param oldPath the JCR path of the folder before the rename
   * @param newPath the JCR path of the folder after the rename
   */
  public WebDavMappingsMover(WebDavPathMappingStorage storage, String oldPath, String newPath) {
    this.storage = storage;
    this.oldPath = oldPath;
    this.newPath = newPath;
  }

  /**
   * Rewrites the mapping of the folder, if it is still under the old path, then
   * those below it. A mapping that is not under the old path is left as it is,
   * so a second run changes nothing.
   *
   * @return how many mappings were rewritten
   */
  public int move() {
    int rewritten = 0;
    Optional<WebDavPathMappingEntity> folderMapping = storage.findByJcrPath(oldPath);
    if (folderMapping.isPresent()) {
      rewrite(folderMapping.get());
      rewritten++;
    }
    Set<String> visited = new HashSet<>();
    Deque<String> parents = new ArrayDeque<>();
    parents.add(oldPath);
    while (!parents.isEmpty()) {
      String parentPath = parents.poll();
      if (!visited.add(parentPath)) {
        continue;
      }
      for (WebDavPathMappingEntity mapping : storage.findByParentJcrPath(parentPath)) {
        String mappingOldPath = mapping.getJcrPath();
        rewrite(mapping);
        rewritten++;
        if (StringUtils.isNotBlank(mappingOldPath)) {
          parents.add(mappingOldPath);
        }
      }
    }
    return rewritten;
  }

  /**
   * @param path a JCR path
   * @param oldPath the JCR path of the renamed folder before the rename
   * @param newPath the JCR path of the renamed folder after the rename
   * @return the path after the rename: the folder's own path, or a path below
   *         it, which keeps what follows the folder's path and a separator;
   *         any other path, a sibling whose name starts like the folder's
   *         included, is returned as it is
   */
  static String moved(String path, String oldPath, String newPath) {
    if (oldPath.equals(path)) {
      return newPath;
    }
    if (path != null && path.startsWith(oldPath + "/")) {
      return newPath + path.substring(oldPath.length());
    }
    return path;
  }

  private void rewrite(WebDavPathMappingEntity mapping) {
    String oldId = mapping.getId();
    boolean folder = oldPath.equals(mapping.getJcrPath());
    mapping.setJcrPath(moved(mapping.getJcrPath()));
    mapping.setParentJcrPath(moved(mapping.getParentJcrPath()));
    if (folder) {
      mapping.setTechnicalName(StringUtils.substringAfterLast(newPath, "/"));
    }
    mapping.setId(WebDavPathMappingEntity.buildId(mapping.getParentJcrPath(), mapping.getNormalizedVisibleName()));
    mapping.touch();
    storage.save(mapping);
    if (StringUtils.isNotBlank(oldId) && !oldId.equals(mapping.getId())) {
      storage.deleteById(oldId);
    }
  }

  private String moved(String path) {
    return moved(path, oldPath, newPath);
  }

}
