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
package org.exoplatform.documents.storage.jcr.upgrade;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.query.Query;

import org.springframework.stereotype.Service;

import org.exoplatform.commons.search.index.IndexingService;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.JCRSpaceDocumentsExposureStorage;
import org.exoplatform.documents.storage.jcr.constant.CreatorAccessUpgradeRunStatus;
import org.exoplatform.documents.storage.jcr.constant.UpgradeNodeResult;
import org.exoplatform.documents.storage.jcr.lock.HeldRunLock;
import org.exoplatform.documents.storage.jcr.lock.RepositoryRunLock;
import org.exoplatform.documents.storage.jcr.model.CreatorAccessUpgradeRun;
import org.exoplatform.documents.storage.jcr.model.CreatorAccessUpgradeRunState;
import org.exoplatform.documents.storage.jcr.model.CreatorAccessUpgradeState;
import org.exoplatform.documents.storage.jcr.model.UpgradeUnitProgress;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.services.cms.documents.security.ArrivalFailureCase;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.documents.security.NodeArrivalOutcome;
import org.exoplatform.services.cms.documents.security.NodeArrivalRequest;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * The upgrade step that removes, from the documents already in the spaces,
 * their creators' own access (55581, The upgrade step (TR-U4); 55210 TR-U4):
 * run once by {@link CreatorAccessUpgradePlugin}, asynchronously after startup,
 * one run at a time across the cluster ({@link RepositoryRunLock}, a lock node
 * of its own beside the retry's).
 * <p>
 * The units are the space drives, listed once, as the children of the groups'
 * {@code spaces} node, and the trash with the quarantine as one last unit. A
 * drive is recorded by its node's identifier, never its group name, which can
 * be longer than a settings key allows. In a drive, the Listing's statement
 * ({@link JCRSpaceDocumentsExposureStorage#ACCESS_LISTS_QUERY}) on the space's
 * {@code Documents} node selects the nodes that carry their own access list,
 * documents, folders and shortcuts alike; in the trash and the quarantine, the
 * same statement on each root, every result resolved to the space its restore
 * path leads to, by path segments ({@link DocumentSpaceGuard#getStoredDriveRoot}),
 * a result leading to no space skipped. A selection is read whole before the
 * first node's turn: no page is read while nodes are written.
 * <p>
 * Each node is handled at its turn through ecms' helper
 * ({@link DocumentArrival#handleNode}, rule {@code MEMBER_KEEP}, source
 * {@code upgrade}), which reads it again by id through a system session, checks
 * that it still belongs to the space, removes its creator's permissions but
 * those its folder grants them by name, keeps them for a creator still a member
 * whom no other entry matches (480367), and logs CREATOR_ACCESS_REMOVED. A node
 * of the trash or the quarantine is decided on its list plus the access it
 * keeps for its restore (EXO-95007): the all-users read the Recycle Bin's own
 * upgrade ({@code RecycleBinItemsUpgradePlugin}) takes off the items already
 * in the trash is either still on its list or kept for its restore, so the
 * verdict is the same whichever of the two runs first; a node of a drive is
 * decided on its list alone. Before
 * that, the retry's records of the node are read: a node holding an arrival's
 * or a D-41 restore's record is read again by its id, and left to the retry
 * when it lies, by its own path, in a drive such a record names, whichever
 * unit selected it; a node trashed since its record is the step's. A node
 * whose records, its read or its handling fail is left as it is and recorded
 * in the unit's progress ({@link CreatorAccessUpgradeProgress}). One window
 * remains per node, the spec's: a record written, or a move or a change of the
 * node's list committed, between that check and the helper's write.
 * <p>
 * After a drive's walk, a reindex of every file under its {@code Documents}
 * node is queued, a document with no list of its own carrying its creator in
 * the index with no permission change to trigger one; after the trash and the
 * quarantine, an unindex of every file under the quarantine, which DLP keeps
 * out of the index and which the step's writes queued again (ecms
 * FileIndexerAction reindexes a node whose permissions change outside the
 * trash); a quarantined file the step writes, or fails on, is also unindexed
 * at once, after its turn, the unit's unindex standing as the net for a run
 * that does not end it. A quarantined file restored after its unindex was
 * decided can be left out of the index until it changes again
 * ({@code unindexIfQuarantinedFile} states when). The lock is checked before
 * each node's turn and before a walked unit's progress is written; at least
 * every minute while the units are listed and first recorded, a selection is
 * read or the index queued; and once more before the units are marked listed.
 * A run that lost it stops, writes nothing more, and leaves it.
 */
@Service
public class CreatorAccessUpgradeService {

  public static final String           LOCK_NAME           = "DocumentCreatorAccessUpgradeLock";

  /** The key prefix of a drive's unit, followed by its group node's identifier */
  public static final String           DRIVE_UNIT_PREFIX   = "drive:";

  /** The key of the trash and quarantine unit, walked after every drive */
  public static final String           TRASH_UNIT          = "trash";

  /** The files' index connector type, ecms FileindexingConnector.TYPE */
  public static final String           FILE_INDEXING_TYPE  = "file";

  /** Selects the files under a path, the path's {@code '} doubled */
  public static final String           FILES_QUERY         = "SELECT * FROM nt:file WHERE jcr:path LIKE '%s/%%'";

  static final Duration                LOCK_CHECK_INTERVAL = Duration.ofMinutes(1);

  static final String                  DOCUMENTS_NODE      = "Documents";

  static final String                  NT_FILE             = "nt:file";

  /**
   * The operations (a node's turn that writes nothing and fails on nothing, a file queued,
   * a unit listed) after which the upgrade's run restarts its thread's request lifecycle
   */
  static final int                     RESTART_EVERY       = 500;

  private static final String          SPACES_GROUP_PREFIX = JCRDocumentsUtil.SPACES_GROUP_PATH + "/";

  private static final Log             LOG                 = ExoLogger.getLogger(CreatorAccessUpgradeService.class);

  Clock                                clock               = Clock.systemUTC();

  int                                  restartEvery        = RESTART_EVERY;

  private final RepositoryService      repositoryService;

  private final NodeHierarchyCreator   nodeHierarchyCreator;

  private final TrashStorage           trashStorage;

  private final SpaceService           spaceService;

  private final IndexingService        indexingService;

  private final RepositoryRunLock      runLock;

  private final CreatorAccessUpgradeProgress progress;

  public CreatorAccessUpgradeService(RepositoryService repositoryService,
                                     NodeHierarchyCreator nodeHierarchyCreator,
                                     TrashStorage trashStorage,
                                     SpaceService spaceService,
                                     IndexingService indexingService,
                                     RepositoryRunLock runLock,
                                     CreatorAccessUpgradeProgress progress) {
    this.repositoryService = repositoryService;
    this.nodeHierarchyCreator = nodeHierarchyCreator;
    this.trashStorage = trashStorage;
    this.spaceService = spaceService;
    this.indexingService = indexingService;
    this.runLock = runLock;
    this.progress = progress;
  }

  /**
   * Runs the step once: nothing written when another run holds the lock, or
   * when the completion marker is found. The units are listed into the
   * progress the first time; then each unit not done is walked in full, or,
   * walked to its end before, has only its failed nodes retried, or only its
   * index queued. The trash and the quarantine are walked in full again, after
   * the drives, by any run that starts with a drive not done: a node trashed
   * since the last run from that drive lies where no drive's walk reaches it.
   * A run that reaches every unit releases the lock; it ends COMPLETED, the
   * progress replaced by the completion marker, when every unit is done,
   * FAILED otherwise. The entry for a caller outside the upgrade's thread: it
   * never restarts the request lifecycle ({@link #runAsUpgrade()} does).
   *
   * @return how the run ended, with its figures
   * @throws RepositoryException when the lock node cannot be read, created or
   *           locked, or the repository cannot be read to list the drives or to
   *           read the trash's failed nodes: the run changed no document
   * @throws RuntimeException when the progress cannot be read or written: the
   *           run stops there, its lock released
   */
  public CreatorAccessUpgradeRun run() throws RepositoryException {
    return run(false);
  }

  /**
   * Runs the step as {@link #run()} does, on a thread whose request lifecycle
   * the upgrade service began for the whole run: that lifecycle is restarted
   * after each node the run writes or fails on, after each walked unit's
   * progress write, and once {@code RESTART_EVERY} (500) other operations
   * were counted (a node's turn that writes nothing and fails on nothing, a
   * file queued, a unit listed). Each index-queue and settings row the run
   * commits otherwise stays in the thread's one EntityManager, which every
   * later commit flushes whole. One limit stays: a folder's write makes ecms'
   * FileIndexerAction queue a reindex row per file below it that inherits its
   * list, all in that one turn, whose commits flush each other; no restart
   * between turns splits it. Never from a request a caller's lifecycle holds:
   * the restart would commit and end it.
   *
   * @return how the run ended, with its figures
   * @throws RepositoryException as {@link #run()} throws it
   */
  public CreatorAccessUpgradeRun runAsUpgrade() throws RepositoryException {
    return run(true);
  }

  /**
   * Restarts the thread's request lifecycle, releasing its EntityManager and
   * what it holds; a no-op on a thread with none begun.
   */
  protected void restartRequestLifecycle() {
    RequestLifeCycle.restartTransaction();
  }

  private CreatorAccessUpgradeRun run(boolean restartingRequests) throws RepositoryException {
    HeldRunLock lock = runLock.tryLock(LOCK_NAME);
    if (lock == null) {
      LOG.info("The upgrade step that removes the creators' own access is run by another server: this run writes nothing");
      return CreatorAccessUpgradeRun.of(CreatorAccessUpgradeRunStatus.LOCK_HELD);
    }
    CreatorAccessUpgradeRunState state = new CreatorAccessUpgradeRunState(lock, clock.instant(), restartingRequests);
    CreatorAccessUpgradeRun result;
    try {
      result = walk(state);
    } catch (RepositoryException | RuntimeException e) {
      lock.release();
      throw e;
    }
    if (result.status() != CreatorAccessUpgradeRunStatus.LOCK_LOST) {
      lock.release();
    }
    return result;
  }

  protected DocumentArrival getDocumentArrival() {
    return DocumentArrival.getInstance();
  }

  protected DocumentSpaceGuard getDocumentSpaceGuard() {
    return DocumentSpaceGuard.getInstance();
  }

  protected ArrivalFailureRecorder getArrivalFailureRecorder() {
    return ArrivalFailureRecorder.getInstance();
  }

  /**
   * Runs a JCR-SQL statement through the session given.
   *
   * @param session a system session
   * @param statement the statement
   * @return the nodes it selects
   * @throws RepositoryException when the statement fails
   */
  protected NodeIterator execute(Session session, String statement) throws RepositoryException {
    return session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL).execute().getNodes();
  }

  /**
   * @param path a path
   * @return the Listing's statement selecting the nodes under that path that
   *         carry their own list, the path's {@code '} doubled
   */
  static String getAccessListsStatement(String path) {
    return String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, escape(path));
  }

  /**
   * @param path a path
   * @return the statement selecting the files under that path, the path's
   *         {@code '} doubled
   */
  static String getFilesStatement(String path) {
    return String.format(FILES_QUERY, escape(path));
  }

  private CreatorAccessUpgradeRun walk(CreatorAccessUpgradeRunState state) throws RepositoryException {
    CreatorAccessUpgradeState recorded = progress.read();
    if (recorded.completed()) {
      LOG.info("The upgrade step that removes the creators' own access was completed by an earlier run: nothing to do");
      return CreatorAccessUpgradeRun.of(CreatorAccessUpgradeRunStatus.ALREADY_COMPLETED);
    }
    Map<String, UpgradeUnitProgress> units = new LinkedHashMap<>();
    if (recorded.listed()) {
      units.putAll(recorded.units());
    } else {
      List<String> listed = listUnits(state);
      if (listed == null) {
        return lockLost(state);
      }
      // the units before the key telling they were listed: a listing stopped
      // half way is listed again
      for (String unit : listed) {
        if (!checkLockWhenDue(state)) {
          return lockLost(state);
        }
        progress.save(unit, UpgradeUnitProgress.NOT_WALKED);
        countOperation(state);
        units.put(unit, UpgradeUnitProgress.NOT_WALKED);
      }
      if (!checkLock(state)) {
        return lockLost(state);
      }
      progress.markListed();
    }
    if (units.containsKey(TRASH_UNIT) && !UpgradeUnitProgress.NOT_WALKED.equals(units.get(TRASH_UNIT))
        && units.entrySet().stream().anyMatch(unit -> !TRASH_UNIT.equals(unit.getKey()) && !unit.getValue().isDone())) {
      // a node trashed since an earlier run, from a drive that run left, is
      // reached by no drive's walk any more: recorded before the walk, so that
      // a trash walk this run does not end is walked again by the next one
      if (!checkLock(state)) {
        return lockLost(state);
      }
      progress.save(TRASH_UNIT, UpgradeUnitProgress.NOT_WALKED);
      units.put(TRASH_UNIT, UpgradeUnitProgress.NOT_WALKED);
    }
    List<String> order = new ArrayList<>(units.keySet());
    order.sort(Comparator.comparing((String unit) -> TRASH_UNIT.equals(unit)).thenComparing(Comparator.naturalOrder()));
    LOG.info("The upgrade step that removes the creators' own access walks {} unit(s), {} done before",
             units.size(),
             units.values().stream().filter(UpgradeUnitProgress::isDone).count());
    for (String unit : order) {
      UpgradeUnitProgress before = units.get(unit);
      if (before.isDone()) {
        continue;
      }
      UpgradeUnitProgress after = handleUnit(unit, before, state);
      if (after == null || !checkLock(state)) {
        return lockLost(state);
      }
      if (!after.equals(before)) {
        progress.save(unit, after);
        restartRequest(state);
        units.put(unit, after);
      }
    }
    long left = units.values().stream().filter(unit -> !unit.isDone()).count();
    if (left == 0) {
      if (!checkLock(state)) {
        return lockLost(state);
      }
      progress.complete(units.keySet());
    }
    LOG.info("The upgrade step that removes the creators' own access ran: {} unit(s) of {} done, {} node(s) written, "
        + "{} left to the retry, {} failed, {} trashed or quarantined node(s) leading to no space; {}",
             units.size() - left,
             units.size(),
             state.getWritten(),
             state.getHeldByRetry(),
             state.getFailed(),
             state.getWithoutSpace(),
             left == 0 ? "it is complete" : "the next startup runs it again for the units left");
    return new CreatorAccessUpgradeRun(left == 0 ? CreatorAccessUpgradeRunStatus.COMPLETED
                                                 : CreatorAccessUpgradeRunStatus.FAILED,
                                       state.getWritten(),
                                       state.getFailed(),
                                       state.getHeldByRetry(),
                                       state.getWithoutSpace());
  }

  /**
   * @return the drives' units, by their keys' order, then the trash's; null
   *         when the run lost its lock while reading them
   */
  private List<String> listUnits(CreatorAccessUpgradeRunState state) throws RepositoryException {
    String spacesPath = nodeHierarchyCreator.getJcrPath(JCRDocumentsUtil.GROUPS_PATH_ALIAS)
        + JCRDocumentsUtil.SPACES_GROUP_PATH;
    List<String> units = new ArrayList<>();
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      Session session = getSession(systemProvider);
      if (session.itemExists(spacesPath)) {
        NodeIterator drives = ((Node) session.getItem(spacesPath)).getNodes();
        while (drives.hasNext()) {
          if (!checkLockWhenDue(state)) {
            return null;
          }
          units.add(DRIVE_UNIT_PREFIX + ((ExtendedNode) drives.nextNode()).getIdentifier());
        }
      }
    } finally {
      systemProvider.close();
    }
    units.sort(Comparator.naturalOrder());
    units.add(TRASH_UNIT);
    return units;
  }

  /**
   * @return the unit's progress after this run: unchanged when its selection
   *         could not be read, null when the run lost its lock
   */
  private UpgradeUnitProgress handleUnit(String unit,
                                         UpgradeUnitProgress before,
                                         CreatorAccessUpgradeRunState state) throws RepositoryException {
    if (TRASH_UNIT.equals(unit)) {
      return handleTrashUnit(before, state);
    }
    String driveId = unit.substring(DRIVE_UNIT_PREFIX.length());
    String groupName;
    Space space;
    try {
      groupName = readName(driveId);
      if (groupName == null) {
        LOG.info("Drive {} was deleted since it was listed: it is done", driveId);
        return UpgradeUnitProgress.DONE;
      }
      space = spaceService.getSpaceByGroupId(SPACES_GROUP_PREFIX + groupName);
    } catch (RepositoryException | RuntimeException e) {
      LOG.error("Drive {} or its space could not be read: the drive is walked again at the next run", driveId, e);
      return before;
    }
    if (space == null) {
      LOG.info("Drive {} belongs to no space: its nodes are no space's documents, it is skipped", groupName);
      return UpgradeUnitProgress.DONE;
    }
    String documentsPath = getDocumentSpaceGuard().getDriveRoot(space) + "/" + DOCUMENTS_NODE;
    Collection<String> nodeIds;
    if (before.walked()) {
      nodeIds = before.failedIds();
    } else {
      try {
        nodeIds = select(getAccessListsStatement(documentsPath), state);
      } catch (RepositoryException | RuntimeException e) {
        LOG.error("The nodes of drive {} could not be selected: the drive is walked again at the next run", groupName, e);
        return before;
      }
      if (nodeIds == null) {
        return null;
      }
    }
    Set<String> failed = new LinkedHashSet<>();
    for (String nodeId : nodeIds) {
      UpgradeNodeResult result = handleTurn(nodeId, space, documentsPath, state);
      if (result == UpgradeNodeResult.LOCK_LOST) {
        return null;
      } else if (result == UpgradeNodeResult.FAILED) {
        failed.add(nodeId);
      }
    }
    Boolean queued = queueFiles(documentsPath, false, state);
    return queued == null ? null : new UpgradeUnitProgress(true, failed, queued);
  }

  private UpgradeUnitProgress handleTrashUnit(UpgradeUnitProgress before,
                                              CreatorAccessUpgradeRunState state) throws RepositoryException {
    Map<String, Space> spacesByDrive = new HashMap<>();
    Set<String> failed = new LinkedHashSet<>();
    Map<String, Space> selected = new LinkedHashMap<>();
    if (before.walked()) {
      if (!resolveFailedTrashedNodes(before.failedIds(), spacesByDrive, selected, failed, state)) {
        return null;
      }
    } else {
      for (String root : List.of(trashStorage.getTrashHomePath(), TrashStorage.QUARANTINE_ROOT)) {
        try {
          if (!selectTrashed(root, spacesByDrive, selected, failed, state)) {
            return null;
          }
        } catch (RepositoryException | RuntimeException e) {
          LOG.error("The nodes under {} could not be selected: the trash and the quarantine are walked again at the next run",
                    root,
                    e);
          return before;
        }
      }
    }
    for (Map.Entry<String, Space> node : selected.entrySet()) {
      UpgradeNodeResult result = handleTurn(node.getKey(), node.getValue(), null, state);
      if (result == UpgradeNodeResult.LOCK_LOST) {
        return null;
      }
      if (result == UpgradeNodeResult.FAILED) {
        failed.add(node.getKey());
      }
      if (result == UpgradeNodeResult.WRITTEN || result == UpgradeNodeResult.FAILED) {
        unindexIfQuarantinedFile(node.getKey());
      }
    }
    Boolean queued = queueFiles(TrashStorage.QUARANTINE_ROOT, true, state);
    return queued == null ? null : new UpgradeUnitProgress(true, failed, queued);
  }

  /**
   * Reads a trash or quarantine statement's results and the space each one's
   * restore path leads to.
   *
   * @return false when the run lost its lock while reading them
   */
  private boolean selectTrashed(String root,
                                Map<String, Space> spacesByDrive,
                                Map<String, Space> selected,
                                Set<String> failed,
                                CreatorAccessUpgradeRunState state) throws RepositoryException {
    DocumentSpaceGuard guard = getDocumentSpaceGuard();
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      NodeIterator nodes = execute(getSession(systemProvider), getAccessListsStatement(root));
      while (nodes.hasNext()) {
        if (!checkLockWhenDue(state)) {
          return false;
        }
        Node node = nodes.nextNode();
        String nodeId = ((ExtendedNode) node).getIdentifier();
        String drive;
        try {
          drive = guard.getStoredDriveRoot(node);
        } catch (RepositoryException | RuntimeException e) {
          LOG.error("The restore path of node {} could not be read: the node is left as it is, the next run tries it again",
                    nodeId,
                    e);
          state.addFailed();
          failed.add(nodeId);
          continue;
        }
        addTrashed(nodeId, drive, spacesByDrive, selected, failed, state);
      }
      return true;
    } finally {
      systemProvider.close();
    }
  }

  /**
   * Reads the trashed or quarantined nodes a run left failed, each by its id,
   * and the space its restore path leads to; a node gone since is done.
   *
   * @return false when the run lost its lock while reading them
   */
  private boolean resolveFailedTrashedNodes(Set<String> nodeIds,
                                            Map<String, Space> spacesByDrive,
                                            Map<String, Space> selected,
                                            Set<String> failed,
                                            CreatorAccessUpgradeRunState state) throws RepositoryException {
    DocumentSpaceGuard guard = getDocumentSpaceGuard();
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedSession session = (ExtendedSession) getSession(systemProvider);
      for (String nodeId : nodeIds) {
        if (!checkLockWhenDue(state)) {
          return false;
        }
        String drive;
        try {
          drive = guard.getStoredDriveRoot(session.getNodeByIdentifier(nodeId));
        } catch (ItemNotFoundException e) {
          LOG.debug("Node {} is gone, nothing left to upgrade", nodeId);
          continue;
        } catch (RepositoryException | RuntimeException e) {
          LOG.error("Node {} could not be read: it is left as it is, the next run tries it again", nodeId, e);
          state.addFailed();
          failed.add(nodeId);
          continue;
        }
        addTrashed(nodeId, drive, spacesByDrive, selected, failed, state);
      }
      return true;
    } finally {
      systemProvider.close();
    }
  }

  private void addTrashed(String nodeId,
                          String drive,
                          Map<String, Space> spacesByDrive,
                          Map<String, Space> selected,
                          Set<String> failed,
                          CreatorAccessUpgradeRunState state) {
    Space space;
    try {
      space = getDriveSpace(drive, spacesByDrive);
    } catch (RuntimeException e) {
      LOG.error("The space of node {} could not be read: the node is left as it is, the next run tries it again", nodeId, e);
      state.addFailed();
      failed.add(nodeId);
      return;
    }
    if (space == null) {
      LOG.debug("Node {} in the trash or the quarantine leads to no space ({}): it is skipped", nodeId, drive);
      state.addWithoutSpace();
    } else {
      selected.put(nodeId, space);
    }
  }

  /**
   * @param drive a space drive's path, as {@link DocumentSpaceGuard#getStoredDriveRoot} reads it
   * @return the space whose drive it is, read once per drive in a unit, null for
   *         no drive or no space
   */
  private Space getDriveSpace(String drive, Map<String, Space> spacesByDrive) {
    if (drive == null) {
      return null;
    }
    if (!spacesByDrive.containsKey(drive)) {
      Space space = spaceService.getSpaceByGroupId(SPACES_GROUP_PREFIX + drive.substring(drive.lastIndexOf('/') + 1));
      spacesByDrive.put(drive, space != null && drive.equals(getDocumentSpaceGuard().getDriveRoot(space)) ? space : null);
    }
    return spacesByDrive.get(drive);
  }

  /**
   * Handles one node at its turn.
   *
   * @param underPath the drive's {@code Documents} node, which a node of a
   *          drive's unit must still lie under; null in the trash and the
   *          quarantine, where the helper checks the restore path
   */
  private UpgradeNodeResult handleTurn(String nodeId,
                                       Space space,
                                       String underPath,
                                       CreatorAccessUpgradeRunState state) {
    if (!checkLock(state)) {
      return UpgradeNodeResult.LOCK_LOST;
    }
    UpgradeNodeResult result = upgradeNode(nodeId, space, underPath);
    if (result == UpgradeNodeResult.WRITTEN || result == UpgradeNodeResult.FAILED) {
      // a failed save may follow the permission change that queued the rows
      restartRequest(state);
    } else {
      countOperation(state);
    }
    switch (result) {
    case WRITTEN -> state.addWritten();
    case HELD_BY_RETRY -> state.addHeldByRetry();
    case FAILED -> state.addFailed();
    default -> {
      // nothing to count
    }
    }
    return result;
  }

  private UpgradeNodeResult upgradeNode(String nodeId, Space space, String underPath) {
    Map<String, ArrivalFailureRecord> records;
    try {
      records = getArrivalFailureRecorder().getRecords(nodeId);
    } catch (RuntimeException e) {
      LOG.error("The retry's records of node {} could not be read: the node is left as it is, the next run tries it again",
                nodeId,
                e);
      return UpgradeNodeResult.FAILED;
    }
    Set<String> retryDrives = getRetryDrives(records);
    if (!retryDrives.isEmpty()) {
      String path;
      try {
        path = readPath(nodeId);
      } catch (RepositoryException | RuntimeException e) {
        LOG.error("Node {} could not be read: it is left as it is, the next run tries it again", nodeId, e);
        return UpgradeNodeResult.FAILED;
      }
      if (path == null) {
        LOG.debug("Node {} is gone, nothing left to upgrade", nodeId);
        return UpgradeNodeResult.LEFT;
      }
      if (retryDrives.contains(getDocumentSpaceGuard().getDriveRootOf(path))) {
        LOG.debug("Node {} holds a failed arrival or restore of the retry in the drive it lies in: the retry handles it",
                  nodeId);
        return UpgradeNodeResult.HELD_BY_RETRY;
      }
    }
    // a node of the trash or the quarantine, selected with no drive path, counts the access it keeps for its restore
    boolean keptAccessCounts = underPath == null;
    NodeArrivalOutcome outcome;
    try {
      outcome = getDocumentArrival().handleNode(new NodeArrivalRequest(getWorkspace(),
                                                                       nodeId,
                                                                       space,
                                                                       underPath,
                                                                       List.of(NodeArrivalStep.memberKeep()),
                                                                       DocumentArrival.SOURCE_UPGRADE,
                                                                       null,
                                                                       false,
                                                                       null,
                                                                       keptAccessCounts));
    } catch (RepositoryException | RuntimeException e) {
      LOG.error("Node {} could not be handled: it is left as it is, the next run tries it again", nodeId, e);
      return UpgradeNodeResult.FAILED;
    }
    return switch (outcome.status()) {
    case WRITTEN -> UpgradeNodeResult.WRITTEN;
    case UNCHANGED, GONE, MOVED_OUT, NO_LIST -> UpgradeNodeResult.LEFT;
    case FAILED -> UpgradeNodeResult.FAILED;
    default -> {
      LOG.error("Node {} was answered {}: it is left as it is, the next run tries it again", nodeId, outcome.status());
      yield UpgradeNodeResult.FAILED;
    }
    };
  }

  /**
   * @return the drives the node's arrival and D-41 restore records name, where
   *         the retry handles it; a version restore's record leaves the node to
   *         the step
   */
  private static Set<String> getRetryDrives(Map<String, ArrivalFailureRecord> records) {
    if (records == null || records.isEmpty()) {
      return Set.of();
    }
    return records.values()
                  .stream()
                  .filter(record -> record.failureCase() == ArrivalFailureCase.ARRIVAL
                      || record.failureCase() == ArrivalFailureCase.RESTORE)
                  .map(ArrivalFailureRecord::drive)
                  .filter(Objects::nonNull)
                  .collect(Collectors.toSet());
  }

  /**
   * @return the path of the node of that id, read through a system session,
   *         null when no node has that id any more
   */
  private String readPath(String nodeId) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      return ((ExtendedSession) getSession(systemProvider)).getNodeByIdentifier(nodeId).getPath();
    } catch (ItemNotFoundException e) {
      return null;
    } finally {
      systemProvider.close();
    }
  }

  /**
   * @return the name of the node of that id, read through a system session,
   *         null when no node has that id any more
   */
  private String readName(String nodeId) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      return ((ExtendedSession) getSession(systemProvider)).getNodeByIdentifier(nodeId).getName();
    } catch (ItemNotFoundException e) {
      return null;
    } finally {
      systemProvider.close();
    }
  }

  /**
   * Reads a statement's results whole, their ids in the order it returns them.
   *
   * @return the ids, null when the run lost its lock while reading them
   */
  private List<String> select(String statement, CreatorAccessUpgradeRunState state) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      NodeIterator nodes = execute(getSession(systemProvider), statement);
      List<String> nodeIds = new ArrayList<>();
      while (nodes.hasNext()) {
        if (!checkLockWhenDue(state)) {
          return null;
        }
        nodeIds.add(((ExtendedNode) nodes.nextNode()).getIdentifier());
      }
      return nodeIds;
    } finally {
      systemProvider.close();
    }
  }

  /**
   * Queues a reindex, or an unindex, of every file under a path.
   *
   * @return whether it was queued, null when the run lost its lock on the way
   */
  private Boolean queueFiles(String path, boolean unindex, CreatorAccessUpgradeRunState state) {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      NodeIterator files = execute(getSession(systemProvider), getFilesStatement(path));
      int queued = 0;
      while (files.hasNext()) {
        if (!checkLockWhenDue(state)) {
          return null;
        }
        String fileId = ((ExtendedNode) files.nextNode()).getIdentifier();
        if (unindex) {
          indexingService.unindex(FILE_INDEXING_TYPE, fileId);
        } else {
          indexingService.reindex(FILE_INDEXING_TYPE, fileId);
        }
        queued++;
        countOperation(state);
      }
      LOG.debug("The upgrade step queued the {} of {} file(s) under {}", unindex ? "unindex" : "reindex", queued, path);
      return true;
    } catch (RepositoryException | RuntimeException e) {
      LOG.error("The {} of the files under {} could not be queued: the next run queues it again",
                unindex ? "unindex" : "reindex",
                path,
                e);
      return false;
    } finally {
      systemProvider.close();
    }
  }

  /**
   * Queues the unindex of a quarantined file right after the step wrote it, or
   * failed on it: the helper's permission change fires ecms' FileIndexerAction,
   * which queues its reindex before the save, so a failed save leaves it queued
   * too; the index would otherwise serve the file until the unit's own unindex
   * of the quarantine. Read again at its turn, a node restored since is not
   * unindexed. One restored after that read stays out of the index until it
   * changes again when its reindex was queued before this unindex, or is
   * processed in the same indexing batch as it, the batch running its deletes
   * first and dropping that batch's updates of the same file (commons ledger
   * indexing-batch-runs-deletes-first-and-drops-every-update). The unit's
   * unindex of the quarantine opens that window for every quarantined file.
   */
  private void unindexIfQuarantinedFile(String nodeId) {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      Node node = ((ExtendedSession) getSession(systemProvider)).getNodeByIdentifier(nodeId);
      if (node.getPath().startsWith(TrashStorage.QUARANTINE_ROOT + "/") && node.isNodeType(NT_FILE)) {
        indexingService.unindex(FILE_INDEXING_TYPE, nodeId);
      }
    } catch (ItemNotFoundException e) {
      LOG.debug("Node {} is gone, nothing to unindex", nodeId);
    } catch (RepositoryException | RuntimeException e) {
      LOG.warn("Whether node {} is a quarantined file could not be read: the unit's unindex of the quarantine covers it",
               nodeId,
               e);
    } finally {
      systemProvider.close();
    }
  }

  /**
   * Counts an operation that may have left a row or a few in the thread's
   * EntityManager, restarting the request lifecycle of an upgrade's run once
   * {@link #restartEvery} of them were counted; a node written or failed on
   * restarts it at once ({@link #runAsUpgrade()} states the limit of a folder's write).
   */
  private void countOperation(CreatorAccessUpgradeRunState state) {
    if (state.isRestartingRequests() && state.addOperation() >= restartEvery) {
      restartRequest(state);
    }
  }

  private void restartRequest(CreatorAccessUpgradeRunState state) {
    if (state.isRestartingRequests()) {
      restartRequestLifecycle();
      state.resetOperations();
    }
  }

  private boolean checkLock(CreatorAccessUpgradeRunState state) {
    state.setLastLockCheck(clock.instant());
    return state.getLock().check();
  }

  private boolean checkLockWhenDue(CreatorAccessUpgradeRunState state) {
    if (Duration.between(state.getLastLockCheck(), clock.instant()).compareTo(LOCK_CHECK_INTERVAL) < 0) {
      return true;
    }
    return checkLock(state);
  }

  private CreatorAccessUpgradeRun lockLost(CreatorAccessUpgradeRunState state) {
    LOG.warn("The upgrade step that removes the creators' own access lost its lock and stops, {} node(s) written: "
        + "the next startup runs it again", state.getWritten());
    return new CreatorAccessUpgradeRun(CreatorAccessUpgradeRunStatus.LOCK_LOST,
                                       state.getWritten(),
                                       state.getFailed(),
                                       state.getHeldByRetry(),
                                       state.getWithoutSpace());
  }

  private Session getSession(SessionProvider systemProvider) throws RepositoryException {
    return systemProvider.getSession(getWorkspace(), repositoryService.getCurrentRepository());
  }

  private String getWorkspace() throws RepositoryException {
    ManageableRepository repository = repositoryService.getCurrentRepository();
    return repository.getConfiguration().getDefaultWorkspaceName();
  }

  private static String escape(String path) {
    return path.replace("'", "''");
  }

}
