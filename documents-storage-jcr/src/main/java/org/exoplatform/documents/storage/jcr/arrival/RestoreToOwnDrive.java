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
 * The paths at which a Recycle Bin restore puts back the nodes it names as
 * back in the drive they were deleted from, held for the thread that saves
 * the restore: the item of a drive, and each shortcut restored with an item,
 * of a drive or of none, which goes back to its own folder as it was,
 * wherever that folder now lies. The
 * move listener reads them, since the bin takes off a node's Recycle Bin owner
 * (exo:recycleBinOwner, the drive it was deleted from) and its restore
 * location before it moves the node back, and the move carries neither. A
 * restore into that drive is no arrival (Architects Lead, 481581). The bin
 * sets them just before its save and clears them once the save is over,
 * whatever its outcome; nothing else on the thread reads them. The listener
 * runs in that save, on that thread, only outside a global JTA transaction:
 * inside one, the repository notifies it once the transaction completes,
 * after the paths are cleared, and such a restore would arrive.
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
   * @param destinationPath the path a node was moved to
   * @return true when the restore saved on this thread put the node back
   *         there and named it as back in the drive it was deleted from
   */
  public static boolean holds(String destinationPath) {
    Set<String> paths = PATHS.get();
    return paths != null && destinationPath != null && paths.contains(destinationPath);
  }

  /**
   * Clears the paths once the restore's save is over.
   */
  public static void clear() {
    PATHS.remove();
  }

}
