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
 *
*/
package org.exoplatform.documents.storage.jcr.bulkactions;

import java.util.HashMap;
import java.util.Map;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.social.core.space.model.Space;

/**
 * Decides, for one step of a bulk download (its start, its walk, its fetch),
 * whether a document it reads lies in a space keeping its documents inside,
 * reading each space's committed setting once ({@link DocumentSpaceGuard}),
 * and records each document decided with its space, for the fetch to decide
 * them again. A folder that holds the spaces' drives, the spaces root or a
 * folder above it, lies in no space's drive itself, and its walk would copy
 * every drive the user reads there: its start is decided by each of those
 * drives, and its walk decides each drive, deleted or quarantined item and
 * version it enters ({@link #checkEntered}).
 */
public class DownloadSpaceCheck {

  private final DocumentSpaceGuard   guard;

  private final String               spacesRoot;

  private final Map<String, Long>    readSpaces;

  private final Map<Long, Boolean>   decided = new HashMap<>();

  /**
   * @param guard the guard reading the spaces and their settings
   * @param spacesRoot the path of the folder holding the spaces' drives
   * @param readSpaces where each document decided is recorded, by its own
   *          identifier, with its space's identifier, 0 for none
   */
  public DownloadSpaceCheck(DocumentSpaceGuard guard, String spacesRoot, Map<String, Long> readSpaces) {
    this.guard = guard;
    this.spacesRoot = spacesRoot;
    this.readSpaces = readSpaces;
  }

  /**
   * Decides a document the download reads, and records it.
   *
   * @param node a document, a folder or a shortcut, decided as its target; a
   *          shortcut whose target is gone is decided by its own path
   * @return the refusal of the download when the node's space keeps its
   *         documents inside, naming the space and the document decided, or,
   *         for a node holding the spaces' drives, when one of the drives its
   *         session reads does, naming that space and that drive; null
   *         otherwise
   * @throws RepositoryException when the node's space, or a drive it holds,
   *           cannot be read: the caller fails closed
   */
  public DocumentSharingRefusedException check(Node node) throws RepositoryException {
    if (holdsTheSpacesDrives(node.getPath())) {
      return checkSpacesDrives(node.getSession());
    }
    Space space = getSpace(node);
    readSpaces.put(((ExtendedNode) node).getIdentifier(), space == null ? 0L : space.getSpaceId());
    return isKeptInside(space) ? newRefusal(space.getSpaceId(), guard.getDocumentIdentifier(node)) : null;
  }

  /**
   * Decides a node a download's walk enters when it may lie in another space
   * than the folder the walk reached it from, and records it: a space's drive,
   * a child of the spaces root; a deleted or quarantined item, which carries
   * the path it is restored to, decided by the space it was taken from; a
   * version, decided by the document it versions. Any other node lies in the
   * space of the folder above it, which the start or the walk decided.
   *
   * @param node a folder or a document the walk enters
   * @return the refusal of the download as {@link #check(Node)} gives it, null
   *         when the node is not decided or passes
   * @throws RepositoryException when the node's space cannot be read: the
   *           caller fails closed
   */
  public DocumentSharingRefusedException checkEntered(Node node) throws RepositoryException {
    if (isSpaceDrive(node.getPath()) || node.hasProperty(NodeTypeConstants.RESTORE_PATH)
        || node.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)) {
      return check(node);
    }
    return null;
  }

  /**
   * Decides the space a download recorded a document in, by its identifier.
   *
   * @param documentId the document the refusal names: the recorded node read
   *          now, or its target for a shortcut; the recorded identifier once
   *          the node is gone
   * @param spaceId the space's identifier, 0 for none
   * @param space the space, null when it no longer exists
   * @return the refusal of the download, naming the space and the document,
   *         when the space keeps its documents inside or no longer exists;
   *         null otherwise
   */
  public DocumentSharingRefusedException check(String documentId, long spaceId, Space space) {
    if (spaceId == 0) {
      return null;
    } else if (space == null || isKeptInside(space)) {
      // a space deleted since cannot be told: refused
      return newRefusal(spaceId, documentId);
    } else {
      return null;
    }
  }

  /**
   * Decides each space's drive under the spaces root that the session reads,
   * as a walk from a folder holding them would read it, and records it.
   *
   * @param session the session the download reads the selection with
   * @return the refusal naming the first space keeping its documents inside
   *         and its drive, null when none does
   */
  private DocumentSharingRefusedException checkSpacesDrives(Session session) throws RepositoryException {
    if (!session.itemExists(spacesRoot)) {
      return null;
    }
    NodeIterator drives = ((Node) session.getItem(spacesRoot)).getNodes();
    while (drives.hasNext()) {
      DocumentSharingRefusedException refusal = check(drives.nextNode());
      if (refusal != null) {
        return refusal;
      }
    }
    return null;
  }

  /**
   * @return whether the path is a child of the spaces root: a space's drive
   */
  private boolean isSpaceDrive(String path) {
    return spacesRoot != null && path != null && path.startsWith(spacesRoot + "/")
        && path.indexOf('/', spacesRoot.length() + 1) < 0;
  }

  /**
   * @return whether the path is the spaces root or a folder above it: a
   *         folder no space's drive holds, which holds them all
   */
  private boolean holdsTheSpacesDrives(String path) {
    if (spacesRoot == null || path == null) {
      return false;
    }
    String folder = StringUtils.removeEnd(path, "/");
    return spacesRoot.equals(folder) || spacesRoot.startsWith(folder + "/");
  }

  private Space getSpace(Node node) throws RepositoryException {
    try {
      return guard.getDocumentSpace(node);
    } catch (ItemNotFoundException e) {
      return guard.getPathSpace(node.getPath());
    }
  }

  private boolean isKeptInside(Space space) {
    return space != null && decided.computeIfAbsent(space.getSpaceId(), spaceId -> guard.isDocumentsKeptInside(space));
  }

  private static DocumentSharingRefusedException newRefusal(long spaceId, String documentId) {
    return new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                               spaceId,
                                               documentId,
                                               DocumentSharingRefusedException.DOWNLOAD_ACTION);
  }

}
