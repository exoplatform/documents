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
package org.exoplatform.documents.storage.jcr.arrival;

import java.util.Collection;
import java.util.Set;

/**
 * The paths at which a restore puts back the nodes it names as back in the
 * drive they were deleted from, held for the thread that persists the
 * restore's moves. The Recycle Bin's restore names the item of a drive, and
 * each shortcut restored with an item, of a drive or of none, which goes back
 * to its own folder as it was, wherever that folder now lies; the trash's
 * restores and the quarantine's release, moving through the Recycle Bin's
 * drive mark ({@link JCRRecycleBinDriveMark}), name a node whose Recycle Bin
 * owner (exo:recycleBinOwner, the drive it was taken from) is the owner of the
 * drive its restore path lies in (481621). The move listener reads them, since
 * the move carries no mark. A restore into that drive is no arrival
 * (Architects Lead, 481581). The restore sets them just before its save, or
 * its workspace move, and clears them once it is over, whatever its outcome;
 * nothing else on the thread reads them. The listener runs in it, on that
 * thread: the repository defers it to a global JTA transaction's completion
 * only, and no caller restores inside one, since none begins one or opens an
 * XA session of the repository, and the persistence units are not JTA ones.
 */
public final class RestoreToOwnDrive {

  private static final ThreadLocal<Set<String>> PATHS = new ThreadLocal<>();

  private RestoreToOwnDrive() {
  }

  /**
   * @param destinationPaths the paths at which the restore saved on this
   *          thread puts back the nodes it brings back to their own drive
   */
  public static void hold(Collection<String> destinationPaths) {
    PATHS.set(Set.copyOf(destinationPaths));
  }

  /**
   * @param destinationPath the path a node was moved to, with the index a
   *          workspace move gives a name its folder already holds
   * @return true when the restore saved on this thread put the node back
   *         there and named it as back in the drive it was deleted from
   */
  public static boolean holds(String destinationPath) {
    Set<String> paths = PATHS.get();
    return paths != null && destinationPath != null
        && (paths.contains(destinationPath) || paths.contains(withoutIndex(destinationPath)));
  }

  /**
   * Clears the paths once the restore's save is over.
   */
  public static void clear() {
    PATHS.remove();
  }

  /** The path without the same-name index of its last segment. */
  private static String withoutIndex(String path) {
    int separator = path.lastIndexOf('/');
    int bracket = path.lastIndexOf('[');
    if (bracket <= separator || !path.endsWith("]")) {
      return path;
    }
    String index = path.substring(bracket + 1, path.length() - 1);
    return !index.isEmpty() && index.chars().allMatch(Character::isDigit) ? path.substring(0, bracket) : path;
  }

}
