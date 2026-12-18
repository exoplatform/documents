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
package org.exoplatform.documents.storage.jcr.listener;

import java.util.Map;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.observation.Event;
import javax.jcr.observation.EventIterator;
import javax.jcr.observation.EventListener;

import org.springframework.stereotype.Component;

import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.arrival.DocumentArrivalHandler;
import org.exoplatform.documents.storage.jcr.arrival.RestoreToOwnDrive;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkActionActor;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.impl.core.observation.EventImpl;
import org.exoplatform.services.jcr.observation.ExtendedEvent;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;

import jakarta.annotation.PostConstruct;

/**
 * Follows every move of the workspace, whatever its channel (the Documents
 * app, both WebDAVs, a restore from the trash or the quarantine, another
 * addon), through JCR observation: registered deep on the workspace root,
 * since the repository tests a listener's path against the moved node's new
 * path, with no node-type filter, which it tests against the type of the moved
 * node's parent. A move fires one event, for the moved node only. Outside a
 * global JTA transaction, the listener runs on the mover's thread, inside the
 * call that persists the move, after its commit; inside one, once the
 * transaction completes. Each event's failure is caught and logged, so that a committed
 * move is never reported failed, nor the event kept from the listeners after
 * this one. An event without a source path, a reorder, is left alone.
 * <ul>
 * <li>A folder moved outside the trash keeps the restore paths of the
 * trashed and quarantined nodes taken from below it
 * ({@link TrashStorage#updateRestorePath}).</li>
 * <li>A node reaching a space's drive from outside it is handed the space's
 * access ({@link DocumentArrivalHandler#handleMove}), for the user who moved
 * it: the user of the session that saved the move, through the thread's
 * identity when it names them, else built from their id, as for a bulk move
 * a pool thread makes with the user's session; for a system session, the
 * thread's user, as for a move a service makes on a user's request, else on
 * a documents bulk-action thread the user the action runs for
 * ({@link BulkActionActor}); no identified user otherwise, an anonymous one
 * included. A node a restore names as back in the drive it was deleted from
 * ({@link RestoreToOwnDrive}: for the Recycle Bin, an item of a drive, or any
 * shortcut restored with an item; for the trash's restores and the
 * quarantine's release, a node whose recorded drive holds its restore path)
 * does not arrive.</li>
 * </ul>
 */
@Component
public class DocumentMoveListener implements EventListener {

  private static final Log             LOG = ExoLogger.getLogger(DocumentMoveListener.class);

  private final TrashStorage           trashStorage;

  private final DocumentArrivalHandler arrivalHandler;

  private final RepositoryService      repositoryService;

  private final UserACL                userACL;

  private String                       workspace;

  public DocumentMoveListener(TrashStorage trashStorage,
                              DocumentArrivalHandler arrivalHandler,
                              RepositoryService repositoryService,
                              UserACL userACL) {
    this.trashStorage = trashStorage;
    this.arrivalHandler = arrivalHandler;
    this.repositoryService = repositoryService;
    this.userACL = userACL;
  }

  /**
   * Registers the listener on the default workspace's root, deep, for the
   * moves only
   *
   * @throws RepositoryException when the workspace cannot be observed
   */
  @PostConstruct
  public void init() throws RepositoryException {
    ManageableRepository repository = repositoryService.getCurrentRepository();
    workspace = repository.getConfiguration().getDefaultWorkspaceName();
    Session session = repository.getSystemSession(workspace);
    try {
      session.getWorkspace().getObservationManager().addEventListener(this, ExtendedEvent.NODE_MOVED, "/", true, null, null, false);
    } finally {
      session.logout();
    }
  }

  @Override
  public void onEvent(EventIterator events) {
    while (events.hasNext()) {
      Event event = events.nextEvent();
      String sourcePath = getSourcePath(event);
      if (sourcePath == null) {
        continue;
      }
      String destinationPath;
      try {
        destinationPath = event.getPath();
      } catch (RepositoryException e) {
        LOG.warn("A move from {} could not be followed: its destination could not be read", sourcePath, e);
        continue;
      }
      updateRestorePaths(sourcePath, destinationPath);
      try {
        arrivalHandler.handleMove(workspace,
                                  sourcePath,
                                  destinationPath,
                                  getMover(event),
                                  RestoreToOwnDrive.holds(destinationPath));
      } catch (RuntimeException e) {
        LOG.error("The move from {} to {} could not be handled as an arrival in a space", sourcePath, destinationPath, e);
      }
    }
  }

  /**
   * Rewrites the restore paths below a folder moved outside the trash: the
   * moved node is read through a system session, and a file's move runs no
   * statement
   */
  private void updateRestorePaths(String sourcePath, String destinationPath) {
    String trashHome = trashStorage.getTrashHomePath();
    if (isAtOrBelow(sourcePath, trashHome) || isAtOrBelow(destinationPath, trashHome)) {
      return;
    }
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      Session session = systemProvider.getSession(workspace, repositoryService.getCurrentRepository());
      if (JCRDocumentsUtil.isFolder((Node) session.getItem(destinationPath))) {
        trashStorage.updateRestorePath(sourcePath, destinationPath);
      }
    } catch (Exception e) {
      LOG.warn("The restore paths below the folder moved from {} to {} could not be updated", sourcePath, destinationPath, e);
    } finally {
      systemProvider.close();
    }
  }

  /**
   * @return who made a move: the user of the session that saved it, through
   *         the thread's identity when it names them, else built from their
   *         id; for a system session, the thread's user, else, on a documents
   *         bulk-action thread, the user the action runs for
   *         ({@link BulkActionActor}), built from their id; null for no user, an
   *         anonymous one, or an identity that cannot be built, which the
   *         platform's identity cache answers with null, or with a failure of
   *         its own read
   */
  private Identity getMover(Event event) {
    String userId = event.getUserID();
    ConversationState state = ConversationState.getCurrent();
    Identity current = state == null ? null : state.getIdentity();
    if (IdentityConstants.SYSTEM.equals(userId)) {
      if (current != null && isUser(current.getUserId())) {
        return current;
      }
      String bulkActor = BulkActionActor.get();
      return isUser(bulkActor) ? buildIdentity(bulkActor) : null;
    }
    if (!isUser(userId)) {
      return null;
    }
    if (current != null && userId.equals(current.getUserId())) {
      return current;
    }
    return buildIdentity(userId);
  }

  private Identity buildIdentity(String userId) {
    try {
      return userACL.getUserIdentity(userId);
    } catch (RuntimeException e) {
      LOG.warn("The identity of user {}, who made a move, could not be read: it is handled for no identified user", userId, e);
      return null;
    }
  }

  /**
   * @return the moved node's path before the move, null for an event that
   *         carries none, a reorder among them
   */
  private static String getSourcePath(Event event) {
    if (event.getType() != ExtendedEvent.NODE_MOVED || !(event instanceof EventImpl eventImpl)) {
      return null;
    }
    try {
      Map<String, String> info = eventImpl.getInfo();
      return info == null ? null : info.get(ExtendedEvent.SRC_ABS_PATH);
    } catch (RepositoryException e) {
      LOG.warn("A move could not be followed: its source path could not be read", e);
      return null;
    }
  }

  private static boolean isUser(String userId) {
    return userId != null && !IdentityConstants.SYSTEM.equals(userId) && !IdentityConstants.ANONIM.equals(userId);
  }

  private static boolean isAtOrBelow(String path, String root) {
    return root != null && (path.equals(root) || path.startsWith(root + "/"));
  }

}
