/*
 * Copyright (C) 2003-2023 eXo Platform SAS.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, see<http://www.gnu.org/licenses/>.
 */
package org.exoplatform.documents.storage.jcr.bulkactions;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.picocontainer.Startable;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.util.concurrent.ThreadFactoryBuilder;

import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionStatus;
import org.exoplatform.documents.model.ActionType;
import org.exoplatform.documents.storage.BulkItemAction;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.Identity;
import org.exoplatform.upload.UploadService;

public class BulkStorageActionService implements Startable {

  public static final String            TEMP_DOWNLOAD_FOLDER_PREFIX = "temp_download";

  public static final String            TEMP_IMPORT_FOLDER_PREFIX   = "temp_import";

  private static final Log              LOG        = ExoLogger.getLogger(BulkStorageActionService.class.getName());

  private static final String           TEMP_DIRECTORY_PATH = "java.io.tmpdir";

  private static final String           ZIP_PREFIX          = "downloadzip";

  /**
   * How long the archive of a download waits for its page, which fetches it as
   * soon as it is told the archive is ready.
   */
  static final Duration                 DOWNLOAD_ARCHIVE_RETENTION  = Duration.ofHours(1);

  /** The actions going on, read and written by the threads of the requests and of the actions. */
  private static final List<ActionData> actionList = new CopyOnWriteArrayList<>();

  // test hook, run between the removal of the earlier entries and the add of the new one
  Runnable                              afterEarlierEntriesRemoved  = () -> {
                                                                    };

  /**
   * The user and identifier of the actions that are over, with nothing else of
   * them, for a cancellation that arrives late.
   */
  private final Cache<List<String>, Boolean> overActions = CacheBuilder.newBuilder()
                                                                       .expireAfterWrite(1, TimeUnit.HOURS)
                                                                       .maximumSize(10000)
                                                                       .build();

  private ExecutorService               bulkActionThreadPool;

  private ScheduledExecutorService      downloadExpiryExecutor;

  private long                          DEFAULT_ZIP_UPLOAD_LIMIT    = 3000;

  /**
   * Starts a bulk action on a thread of its own.
   *
   * @param repositoryService the repository service the action's thread opens
   *          its session with, the session of the action's identity, which the
   *          thread logs out when the action ends; null for an action that
   *          reads no session
   * @param documentFileStorage the storage the action works through
   * @param jcrDeleteFileStorage the delete storage the action works through
   * @param listenerService the listener service
   * @param uploadService the upload service
   * @param items the items the action is applied to
   * @param actionData the action
   * @param parentFolderId the identifier of the folder an import creates its
   *          documents in, which the thread reads through its own session; null
   *          for another action
   * @param params the action's parameters
   * @param authenticatedUserId the identity id of the user who started the action
   */
  public void executeBulkAction(RepositoryService repositoryService,
                                DocumentFileStorage documentFileStorage,
                                JCRDeleteFileStorage jcrDeleteFileStorage,
                                ListenerService listenerService,
                                UploadService uploadService,
                                List<AbstractNode> items,
                                ActionData actionData,
                                String parentFolderId,
                                Map<String,Object> params,
                                long authenticatedUserId) {
    actionData.setStatus(ActionStatus.STARTED.name());
    // an action identifier is unique per user in the list: the older entries are replaced
    // (the threads of those keep working on their own ActionData), but a running import,
    // whose size counts in the uploads limit, stays. The list is a copy-on-write one, read
    // on snapshots by every thread, and the replacement is made one start at a time.
    List<ActionData> toDiscard;
    synchronized (actionList) {
      List<ActionData> replaced = actionList.stream()
                                            .filter(older -> !ActionType.IMPORT_ZIP.name().equals(older.getActionType())
                                                && older.getActionId() != null
                                                && older.getActionId().equals(actionData.getActionId())
                                                && older.getIdentity() != null && actionData.getIdentity() != null
                                                && older.getIdentity()
                                                        .getUserId()
                                                        .equals(actionData.getIdentity().getUserId()))
                                            .toList();
      actionList.removeIf(entry -> replaced.stream().anyMatch(older -> older == entry));
      afterEarlierEntriesRemoved.run();
      actionList.add(actionData);
      toDiscard = replaced;
    }
    // after the removal, outside the lock: the thread of a download sets the path, then checks the list
    toDiscard.forEach(this::discardDownloadArchive);
    checkTotalUplaodsLimit(actionData.getIdentity(), true);
    execute(new ActionThread(documentFileStorage,
                             jcrDeleteFileStorage,
                             this,
                             listenerService,
                             uploadService,
                             actionData,
                             parentFolderId,
                             params,
                             repositoryService,
                             items,
                             authenticatedUserId));
  }

  /**
   * Starts a bulk action that applies one operation to each item of a list
   * of ids. The action is known by its id, for a cancellation to reach it,
   * until it is over.
   *
   * @param listenerService the service the end of the action is told through
   * @param actionData the action
   * @param itemIds the ids of its items
   * @param itemAction what is done to each item
   */
  public void executeItemAction(ListenerService listenerService, ActionData actionData, List<String> itemIds, BulkItemAction itemAction) {
    actionData.setStatus(ActionStatus.STARTED.name());
    actionList.add(actionData);
    try {
      execute(new ActionThread(this, listenerService, actionData, List.copyOf(itemIds), itemAction));
    } catch (RuntimeException e) {
      actionList.removeIf(entry -> entry == actionData);
      throw e;
    }
  }

  /** Forgets an action that is over. */
  void releaseActionData(ActionData actionData) {
    // remembered first, so that a cancellation never misses it in between
    if (actionData.getActionId() != null && actionData.getIdentity() != null) {
      overActions.put(List.of(actionData.getIdentity().getUserId(), actionData.getActionId()), Boolean.TRUE);
    }
    // by instance: ActionData compares by value and an equal entry of a newer action must stay
    actionList.removeIf(entry -> entry == actionData);
  }

  /**
   * Called when the thread of an action ends, whatever the end. The action is
   * forgotten and an archive it still holds is deleted, but a download whose
   * archive is ready waits for its page to fetch it, for
   * {@link #DOWNLOAD_ARCHIVE_RETENTION} at most.
   *
   * @param actionData the action
   */
  void endAction(ActionData actionData) {
    if (ActionStatus.DONE_SUCCESSFULLY.name().equals(actionData.getStatus()) && actionData.getDownloadZipPath() != null) {
      try {
        // the fetch or this task takes the archive's path, whichever comes first
        schedule(() -> forget(actionData), DOWNLOAD_ARCHIVE_RETENTION);
        return;
      } catch (RejectedExecutionException e) {
        LOG.debug("The service is stopped: the archive of the download {} is not kept", actionData.getActionId());
      }
    }
    forget(actionData);
  }

  private void forget(ActionData actionData) {
    discardDownloadArchive(actionData);
    releaseActionData(actionData);
  }

  void execute(Runnable action) {
    bulkActionThreadPool.execute(action);
  }

  void schedule(Runnable task, Duration delay) {
    downloadExpiryExecutor.schedule(task, delay.toMillis(), TimeUnit.MILLISECONDS);
  }

  @Override
  public void start() {
    bulkActionThreadPool = Executors.newCachedThreadPool(new ThreadFactoryBuilder().setNameFormat("documents-bulk-action-%d")
                                                                                   .build());
    downloadExpiryExecutor =
                           Executors.newSingleThreadScheduledExecutor(new ThreadFactoryBuilder().setNameFormat("documents-bulk-download-expiry-%d")
                                                                                                .setDaemon(true)
                                                                                                .build());
  }

  @Override
  public void stop() {
    if (bulkActionThreadPool != null) {
      bulkActionThreadPool.shutdownNow();
    }
    if (downloadExpiryExecutor != null) {
      // the archives still waiting are deleted below with the other temporary files
      downloadExpiryExecutor.shutdownNow();
    }
    File temp = new File(System.getProperty(TEMP_DIRECTORY_PATH));
    if (cleanTempFiles(temp)) {
      LOG.info("All temp files were deleted");
    }
  }

  private boolean cleanTempFiles(File file) {
    File[] files = file.listFiles();
    if (files != null) {
      for (File f : files) {
        cleanTempFiles(f);
      }
    }
    if (file.getName().startsWith(TEMP_DOWNLOAD_FOLDER_PREFIX) || file.getName().startsWith(TEMP_IMPORT_FOLDER_PREFIX)
        || file.getName().startsWith(ZIP_PREFIX)) {
      JCRDocumentsUtil.cleanFiles(file);
    }
    return true;
  }

  /**
   * @param id the action's identifier
   * @param userId the user who started the action
   * @return the most recent action with this identifier started by this user, or null
   */
  public ActionData getActionData(String id, String userId) {
    return actionList.stream()
                     .filter(resource -> id.equals(resource.getActionId()) && resource.getIdentity() != null
                         && resource.getIdentity().getUserId().equals(userId))
                     .reduce((older, newer) -> newer)
                     .orElse(null);
  }

  /**
   * @param actionId an action's identifier
   * @param userId a user
   * @return true when an action of this user with this identifier is over, as
   *         far as the actions that ended lately are remembered
   */
  public boolean isOver(String actionId, String userId) {
    return overActions.getIfPresent(List.of(userId, actionId)) != null;
  }

  /**
   * @param actionData an action
   * @return true when this very action is still in the running list, false once
   *         it was removed or replaced by a newer action of the same user and id
   */
  public boolean isListed(ActionData actionData) {
    return actionList.stream().anyMatch(entry -> entry == actionData);
  }

  /**
   * Deletes the archive of a download and clears its path; a second call, or
   * a reader that took the archive first, leaves nothing to delete.
   *
   * @param actionData a download action
   */
  public void discardDownloadArchive(ActionData actionData) {
    String zipPath = actionData.takeDownloadZipPath();
    if (zipPath != null) {
      try {
        Files.deleteIfExists(Path.of(zipPath));
      } catch (IOException e) {
        LOG.warn("Cannot delete the archive of a download", e);
      }
    }
  }

  public void removeActionData(ActionData actionData) {
    releaseActionData(actionData);
    checkTotalUplaodsLimit(actionData.getIdentity(), true);
  }

  public boolean checkTotalUplaodsLimit(Identity identity, boolean broadcast) {
    boolean canImport = true;
    ActionData actionData = new ActionData();
    actionData.setIdentity(identity);
    actionData.setActionType(ActionType.IMPORT_ZIP.name());
    if (actionList.isEmpty()) {
      actionData.setStatus(ActionStatus.IMPORT_LIMIT_NOT_EXCEEDED.name());
    } else {
      long totalUploadsLimit;
      try {
        totalUploadsLimit = Long.parseLong(System.getProperty("exo.import.zip.uploads.limit",
                                                              String.valueOf(DEFAULT_ZIP_UPLOAD_LIMIT)));
      } catch (Exception e) {
        totalUploadsLimit = DEFAULT_ZIP_UPLOAD_LIMIT;
      }
      double total = actionList.stream().mapToDouble(ActionData::getSize).sum();
      if (total > totalUploadsLimit * 1024 * 1024) {
        actionData.setStatus(ActionStatus.IMPORT_LIMIT_EXCEEDED.name());
        canImport = false;
      } else {
        actionData.setStatus(ActionStatus.IMPORT_LIMIT_NOT_EXCEEDED.name());
      }
    }
    if (broadcast) {
      try {
        ListenerService listenerService = CommonsUtils.getService(ListenerService.class);
        listenerService.broadcast("bulk_actions_document_event", actionData.getIdentity(), actionData);
      } catch (Exception e) {
        LOG.error("cannot broadcast bulk action event");
      }
    }
    return canImport;
  }

}
