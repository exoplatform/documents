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
package org.exoplatform.documents.storage.jcr.arrival;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;

import org.springframework.stereotype.Service;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryRunStatus;
import org.exoplatform.documents.storage.jcr.constant.NodeRetryResult;
import org.exoplatform.documents.storage.jcr.lock.HeldRunLock;
import org.exoplatform.documents.storage.jcr.lock.RepositoryRunLock;
import org.exoplatform.documents.storage.jcr.model.ArrivalRetryPlan;
import org.exoplatform.documents.storage.jcr.model.ArrivalRetryRun;
import org.exoplatform.documents.storage.jcr.model.ArrivalRetryRunState;
import org.exoplatform.documents.storage.jcr.model.NodeTurn;
import org.exoplatform.documents.storage.jcr.model.RecordedNode;
import org.exoplatform.services.cms.documents.security.ArrivalFailureCase;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.documents.security.NodeArrivalOutcome;
import org.exoplatform.services.cms.documents.security.NodeArrivalRequest;
import org.exoplatform.services.cms.documents.security.NodeArrivalRule;
import org.exoplatform.services.cms.documents.security.NodeArrivalStatus;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.social.space.security.SpaceSecurityAudit;

/**
 * Retries the failures recorded on nodes of the space drives (55581, The retry
 * of a failed arrival): an arrival whose removal or re-check failed, a restore
 * from the trash or the quarantine whose handling failed, a version restore
 * whose put-back failed. The startup plugin ({@link ArrivalRetryUpgradePlugin})
 * and the job ({@link ArrivalRetryJob}) run it, one run at a time across the
 * cluster ({@link RepositoryRunLock}). Each recorded node is read by its id
 * through a system session at its turn, its records read again then and folded
 * ({@link ArrivalRecordFold}), and handled through ecms' helper
 * ({@link DocumentArrival#handleNode}), or, for a node whose own list a version
 * restore gave it, by taking that list away through
 * {@link DocumentSpaceGuard#restoreAccessList}, source {@code retry}; the keys
 * read at its turn are removed once it is handled, a failure recorded after
 * them staying for the next run. A node that fails again stays recorded,
 * logged at ERROR with its id. A node whose records hold a restore from the
 * trash or the quarantine is decided, as the restore decides it, on its list
 * plus the access it keeps for that restore (EXO-95007): its creator's verdict
 * and its restorer's read are taken on the same list whether its turn comes
 * before or after the Recycle Bin gives that access back, and on access it
 * does not get on the paths {@link DocumentArrivalHandler} names.
 */
@Service
public class ArrivalRetryService {

  public static final String     LOCK_NAME = "DocumentArrivalRetryLock";

  private static final String    SPACES_GROUP_PREFIX = "/spaces/";

  private static final Log       LOG       = ExoLogger.getLogger(ArrivalRetryService.class);

  private final TrashStorage      trashStorage;

  private final RepositoryService repositoryService;

  private final SettingService    settingService;

  private final RepositoryRunLock runLock;

  private final SpaceService      spaceService;

  public ArrivalRetryService(TrashStorage trashStorage,
                             RepositoryService repositoryService,
                             SettingService settingService,
                             RepositoryRunLock runLock,
                             SpaceService spaceService) {
    this.trashStorage = trashStorage;
    this.repositoryService = repositoryService;
    this.settingService = settingService;
    this.runLock = runLock;
    this.spaceService = spaceService;
  }

  /**
   * Asks the settings store whether the recorder's scope holds a key, through a
   * read that throws when it fails, never one that answers a failure as an
   * absence.
   *
   * @return true when a failure is recorded
   */
  public boolean hasRecords() {
    return hasRecords(settingService);
  }

  /**
   * @param settingService the settings service
   * @return true when the recorder's scope holds a key, read as
   *         {@link #hasRecords()} reads it
   */
  public static boolean hasRecords(SettingService settingService) {
    @SuppressWarnings("rawtypes")
    Map<String, SettingValue> settings = settingService.getSettingsByContextAndScope(Context.GLOBAL.getName(),
                                                                                      Context.GLOBAL.getId(),
                                                                                      ArrivalFailureRecorder.SCOPE.getName(),
                                                                                      ArrivalFailureRecorder.SCOPE.getId());
    return settings != null && !settings.isEmpty();
  }

  /**
   * Runs the retry once: nothing, and no lock taken, when no failure is
   * recorded; nothing written when another run holds the lock. The paths of
   * the selected nodes restored from the trash or the quarantine are read
   * first, and the nodes handled in their ids' order, a restored node after
   * its selected ancestors with a restore record (D-41: a kept ancestor whose
   * write failed, or one the restore could not decide), whose entries it may
   * take. A node whose merge waits on an ancestor still recorded is tried
   * again in this run when a node was handled since it was deferred, for as
   * long as those tries handle a node. The lock is checked before each node's
   * turn: a run that lost it stops there and leaves it as it is. The run logs
   * how many nodes it handled, left recorded and did not reach.
   *
   * @return how the run ended, with those figures
   * @throws RepositoryException when the lock node cannot be read or locked
   */
  public ArrivalRetryRun retry() throws RepositoryException {
    if (!hasRecords()) {
      return ArrivalRetryRun.of(ArrivalRetryRunStatus.NOTHING_RECORDED);
    }
    HeldRunLock lock = runLock.tryLock(LOCK_NAME);
    if (lock == null) {
      return ArrivalRetryRun.of(ArrivalRetryRunStatus.LOCK_HELD);
    }
    Map<String, List<ArrivalFailureRecord>> recordsByNode = new LinkedHashMap<>();
    getArrivalFailureRecorder().getRecords()
                               .values()
                               .forEach(record -> recordsByNode.computeIfAbsent(record.nodeId(), id -> new ArrayList<>())
                                                               .add(record));
    ArrivalRetryRunState state = readRestoredNodes(recordsByNode);
    Map<String, Set<String>> dependencies = getDependencies(recordsByNode, state);
    int handled = 0;
    int leftRecorded = 0;
    // a deferred node, by the number of nodes handled when it was deferred
    Map<String, Integer> deferred = new LinkedHashMap<>();
    for (String nodeId : order(recordsByNode.keySet(), dependencies)) {
      if (!lock.check()) {
        return lockLost(recordsByNode.size(), handled, leftRecorded + deferred.size());
      }
      switch (retryNodeTurn(nodeId, state)) {
      case HANDLED -> handled++;
      case MERGE_DEFERRED -> deferred.put(nodeId, handled);
      default -> leftRecorded++;
      }
    }
    boolean progress = true;
    while (progress) {
      progress = false;
      for (Iterator<Map.Entry<String, Integer>> nodes = deferred.entrySet().iterator(); nodes.hasNext();) {
        Map.Entry<String, Integer> deferredNode = nodes.next();
        if (deferredNode.getValue() == handled) {
          continue;
        }
        if (!lock.check()) {
          return lockLost(recordsByNode.size(), handled, leftRecorded + deferred.size());
        }
        NodeRetryResult result = retryNodeTurn(deferredNode.getKey(), state);
        if (result == NodeRetryResult.HANDLED) {
          handled++;
          progress = true;
          nodes.remove();
        } else if (result == NodeRetryResult.LEFT_RECORDED) {
          leftRecorded++;
          nodes.remove();
        }
      }
    }
    leftRecorded += deferred.size();
    LOG.info("The retry of the failed arrivals ran: {} node(s) handled, {} left recorded", handled, leftRecorded);
    lock.release();
    return new ArrivalRetryRun(ArrivalRetryRunStatus.COMPLETED, handled, leftRecorded, 0);
  }

  private static ArrivalRetryRun lockLost(int selected, int handled, int leftRecorded) {
    ArrivalRetryRun run = new ArrivalRetryRun(ArrivalRetryRunStatus.LOCK_LOST,
                                              handled,
                                              leftRecorded,
                                              selected - handled - leftRecorded);
    LOG.warn("The retry of the failed arrivals lost its lock and stopped: {} node(s) handled, {} left recorded, {} not reached",
             run.handled(),
             run.leftRecorded(),
             run.notReached());
    return run;
  }

  /**
   * @return true when the node's records read at its turn are handled and
   *         removed
   */
  boolean retryNode(String nodeId) {
    return retryNodeTurn(nodeId, new ArrivalRetryRunState()) == NodeRetryResult.HANDLED;
  }

  /**
   * Handles one recorded node at its turn. A node restored from the trash or
   * the quarantine depends on its kept ancestor (D-41) and on any ancestor
   * below that one the restore could not decide: while such an ancestor is
   * still recorded, its retry having failed in this run or not having run
   * yet, the node loses its creator's entry now and stays recorded, only its
   * merge waiting; an undecided ancestor whose handling succeeded this run
   * without deferring its merge, with its {@link NodeTurn#keptApplied} set,
   * gives it its entries, the nearest one, any other such ancestor gives none,
   * and one whose merge was deferred, recording no verdict, makes it wait. A
   * node the space keeps merges nothing and is handled at once, and so is a
   * node whose restore was named as back to its own drive
   * (481581), and a moved or copied node, whatever its records' order (#28c).
   * One window remains: a failure recorded on the ancestor between the query
   * at the node's turn and the node's write, the merge then taking the
   * ancestor's list as that failure left it.
   *
   * @param nodeId the node's id
   * @param state what the run knows of the restored nodes it selected
   * @return what the node's turn ended with
   */
  NodeRetryResult retryNodeTurn(String nodeId, ArrivalRetryRunState state) {
    Map<String, ArrivalFailureRecord> records;
    try {
      records = getArrivalFailureRecorder().getRecords(nodeId);
    } catch (RuntimeException e) {
      LOG.error("Node {}: its recorded failures could not be read, it is left as it is", nodeId, e);
      return NodeRetryResult.LEFT_RECORDED;
    }
    if (records.isEmpty()) {
      return NodeRetryResult.HANDLED;
    }
    String workspace = records.values().iterator().next().workspace();
    RecordedNode node;
    try {
      node = readNode(workspace, nodeId);
    } catch (Exception e) {
      LOG.error("Node {} could not be read, it is left as it is with its recorded failures", nodeId, e);
      return NodeRetryResult.LEFT_RECORDED;
    }
    if (node == null) {
      LOG.debug("Node {} is gone, its recorded failures are cleared", nodeId);
      return removeRecords(nodeId, records.keySet()) ? NodeRetryResult.HANDLED : NodeRetryResult.LEFT_RECORDED;
    }
    List<ArrivalFailureRecord> restores = records.values()
                                                 .stream()
                                                 .filter(record -> record.failureCase() == ArrivalFailureCase.RESTORE)
                                                 .toList();
    if (!restores.isEmpty()) {
      state.addRestoredNode(nodeId, node.path(), restores.stream().anyMatch(record -> record.accessList() == null));
    }
    List<String> outside = new ArrayList<>();
    List<ArrivalFailureRecord> kept = new ArrayList<>();
    records.forEach((key, record) -> {
      if (isOutside(record, node)) {
        outside.add(key);
      } else {
        kept.add(record);
      }
    });
    if (kept.isEmpty() || (node.accessList() == null && kept.stream().noneMatch(ArrivalRetryService::isVersionRestore))) {
      LOG.debug("Node {} left the drive of its recorded failures, or carries no list of its own: they are cleared", nodeId);
      return removeRecords(nodeId, records.keySet()) ? NodeRetryResult.HANDLED : NodeRetryResult.LEFT_RECORDED;
    }
    Predicate<Map<String, List<String>>> keptBySpace = list -> getDocumentArrival().isKeptBySpace(list, node.space());
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(kept, node.owner(), node.accessList(), keptBySpace);
    Set<String> waited = getWaitedAncestors(nodeId, kept);
    Map<String, String> nearer = new HashMap<>();
    Set<String> landingFolderIds = getLandingFolderIds(kept);
    kept.stream()
        .filter(record -> record.failureCase() == ArrivalFailureCase.RESTORE)
        .map(ArrivalRecordFold::getFolderId)
        .filter(Objects::nonNull)
        .distinct()
        .filter(folderId -> !waited.contains(folderId))
        .forEach(folderId -> placeUndecidedAncestors(node, folderId, landingFolderIds, state, waited, nearer));
    // a restore's node is decided on the access it keeps for that restore too, before or after the bin gives it back,
    // and on the paths where nothing gives it back (DocumentArrivalHandler)
    boolean keptAccessCounts = kept.stream().anyMatch(record -> record.failureCase() == ArrivalFailureCase.RESTORE);
    NodeTurn turn = new NodeTurn(node, plan, keptBySpace, waited, nearer, keptAccessCounts);
    boolean handled = switch (plan.kind()) {
    case FOLD -> conclude(turn, handleNode(turn, plan.steps(), plan.startingList(), plan.expectedList()));
    case CURRENT_LIST_TEST -> testCurrentList(turn, node.accessList());
    case DROP_OWN_LIST -> dropOwnList(turn);
    };
    if (!handled) {
      removeRecords(nodeId, outside);
      LOG.error("Node {} failed again, it stays recorded for the next run", nodeId);
      return NodeRetryResult.LEFT_RECORDED;
    }
    if (turn.mergeDeferred().get()) {
      removeRecords(nodeId, outside);
      LOG.warn("Node {}: its creator's entry is handled, the entries it takes wait on an ancestor still recorded, at or below {}: it stays recorded",
               nodeId,
               turn.waitedAncestors());
      return NodeRetryResult.MERGE_DEFERRED;
    }
    if (state.getUndecided().containsKey(nodeId)) {
      state.setVerdict(nodeId, turn.keptApplied().get());
    }
    return removeRecords(nodeId, records.keySet()) ? NodeRetryResult.HANDLED : NodeRetryResult.LEFT_RECORDED;
  }

  /**
   * Looks, between a restored node and the folder its record names (its kept
   * ancestor, or the folder the restore landed in), for the nearest selected
   * ancestor the restore could not decide: one whose handling succeeded this
   * run without deferring its merge, with its {@link NodeTurn#keptApplied}
   * set, gives the node its entries instead; one whose verdict this run
   * recorded false, or one cleared with no verdict, is passed; one still
   * recorded with no verdict, its merge deferred included, makes the merge
   * wait. A folder gone since is left to the helper, whose merge then finds it
   * outside the drive and removes the creator's entry alone. A read that fails
   * never widens the search: an undecided node of the same restore whose path
   * still cannot be read, read again here, makes the merge wait while it is
   * recorded, and so does a folder whose path cannot be read while an
   * undecided node lies above the restored node.
   */
  private void placeUndecidedAncestors(RecordedNode node,
                                       String folderId,
                                       Set<String> landingFolderIds,
                                       ArrivalRetryRunState state,
                                       Set<String> waited,
                                       Map<String, String> nearer) {
    if (!placeSameRestoreUnplaced(node, landingFolderIds, state)) {
      waited.add(folderId);
      return;
    }
    String bound;
    boolean boundRead = true;
    if (state.getRestorePaths().containsKey(folderId)) {
      bound = state.getRestorePaths().get(folderId);
    } else {
      try {
        bound = readPathOrNull(node.workspace(), folderId);
        if (bound == null) {
          return;
        }
      } catch (Exception e) {
        LOG.warn("The path of folder {}, whose entries node {} takes, could not be read", folderId, node.id(), e);
        bound = null;
        boundRead = false;
      }
    }
    String boundPath = bound;
    List<Map.Entry<String, String>> ancestors = state.getUndecided()
                                                     .entrySet()
                                                     .stream()
                                                     .filter(entry -> !entry.getKey().equals(node.id())
                                                         && isAtOrBelow(node.path(), entry.getValue())
                                                         && (boundPath == null || entry.getValue().startsWith(boundPath + "/")))
                                                     .sorted(Comparator.comparingInt((Map.Entry<String, String> entry) -> entry.getValue()
                                                                                                                       .length())
                                                                       .reversed())
                                                     .toList();
    if (!boundRead && !ancestors.isEmpty()) {
      waited.add(folderId);
      return;
    }
    for (Map.Entry<String, String> ancestor : ancestors) {
      Boolean verdict = state.getVerdict(ancestor.getKey());
      if (verdict == null) {
        if (isRecorded(ancestor.getKey())) {
          waited.add(folderId);
          return;
        }
      } else if (verdict) {
        nearer.put(folderId, ancestor.getKey());
        return;
      }
    }
  }

  /**
   * Reads again the paths of the undecided nodes of the node's restore that
   * could not be placed, placing those it reads.
   *
   * @return false when one of them is still recorded and its path still
   *         cannot be read
   */
  private boolean placeSameRestoreUnplaced(RecordedNode node, Set<String> landingFolderIds, ArrivalRetryRunState state) {
    List<Map.Entry<String, Set<String>>> unplaced = state.getUnplaced()
                                                         .entrySet()
                                                         .stream()
                                                         .filter(entry -> !entry.getKey().equals(node.id())
                                                             && !Collections.disjoint(entry.getValue(), landingFolderIds))
                                                         .toList();
    for (Map.Entry<String, Set<String>> entry : unplaced) {
      String unplacedId = entry.getKey();
      try {
        String path = readPathOrNull(node.workspace(), unplacedId);
        if (path != null) {
          state.addRestoredNode(unplacedId, path, true);
        }
        continue;
      } catch (Exception e) {
        LOG.debug("The path of restored node {} still cannot be read", unplacedId, e);
      }
      if (isRecorded(unplacedId)) {
        return false;
      }
    }
    return true;
  }

  private static Set<String> getLandingFolderIds(List<ArrivalFailureRecord> records) {
    Set<String> ids = new HashSet<>();
    records.stream()
           .filter(record -> record.failureCase() == ArrivalFailureCase.RESTORE)
           .map(ArrivalFailureRecord::destinationFolderId)
           .filter(Objects::nonNull)
           .forEach(ids::add);
    return ids;
  }

  private boolean conclude(NodeTurn turn, NodeArrivalOutcome outcome) {
    return switch (outcome.status()) {
    case CHANGED -> {
      if (turn.plan().versionRestoresOnly()) {
        warnChangedList(turn.node(), outcome.listRead());
        yield true;
      }
      yield testCurrentList(turn, outcome.listRead());
    }
    case FOLDER_OUTSIDE -> foldWithoutMerges(turn);
    case FAILED -> false;
    default -> true;
    };
  }

  /**
   * The test applied to a list changed since the last failure, or to the
   * node's current list when the last failure recorded none (480498,
   * 480551): a list that gives the space's managers every right reads as saved
   * and gets 480367's rule, merging nothing; any other gets #28c's rule with the
   * folder the last arrival or restore record names, unless that record is a
   * restore named as back to the node's own drive, whose list,
   * any list, gets 480367's rule. Written while the list is the one read,
   * decided again when it changed.
   */
  private boolean testCurrentList(NodeTurn turn, Map<String, List<String>> current) {
    RecordedNode node = turn.node();
    ArrivalRetryPlan plan = turn.plan();
    Map<String, List<String>> list = current;
    for (int attempt = 1;; attempt++) {
      if (list == null) {
        LOG.debug("Node {} carries no list of its own any more, nothing is retried", node.id());
        return true;
      }
      NodeArrivalStep step = ArrivalRecordFold.currentListStep(plan, list, turn.keptBySpace());
      NodeArrivalOutcome outcome = handleNode(turn, List.of(step), null, list);
      if (outcome.status() == NodeArrivalStatus.CHANGED && attempt < DocumentArrivalHandler.MAX_ATTEMPTS) {
        list = outcome.listRead();
        continue;
      }
      return switch (outcome.status()) {
      case CHANGED -> {
        LOG.error("Node {}: its access list kept changing during its retry, it is left as it is", node.id());
        yield false;
      }
      case FOLDER_OUTSIDE -> removeOnly(node, getMergedFolderIds(turn, List.of(step)), outcome.listRead());
      case FAILED -> false;
      default -> true;
      };
    }
  }

  /**
   * A folder the fold merges is gone, trashed or now in another drive: the
   * fold is written again with every merge replaced by the creator's removal
   * alone, from the list it starts from and while the node holds the list the
   * last failure left, so that a version restore among the records still puts
   * its list back; a list changed since gets the removal alone on it.
   */
  private boolean foldWithoutMerges(NodeTurn turn) {
    RecordedNode node = turn.node();
    ArrivalRetryPlan plan = turn.plan();
    List<String> folderIds = getMergedFolderIds(turn, plan.steps());
    List<NodeArrivalStep> removals = plan.steps()
                                         .stream()
                                         .map(step -> step.rule() == NodeArrivalRule.ARRIVAL ? NodeArrivalStep.removal() : step)
                                         .toList();
    NodeArrivalOutcome outcome = handleNode(node.workspace(),
                                            node.id(),
                                            node.space(),
                                            removals,
                                            plan.startingList(),
                                            plan.expectedList(),
                                            turn.keptAccessCounts());
    return switch (outcome.status()) {
    case CHANGED -> removeOnly(node, folderIds, outcome.listRead());
    case GONE, MOVED_OUT -> {
      LOG.debug("Node {} is gone or left the drive before its creator's entry was removed", node.id());
      yield true;
    }
    case FAILED -> {
      LOG.error("Node {}: the folder whose entries it takes left its drive, and its creator's entry could not be removed",
                node.id());
      yield false;
    }
    default -> {
      warnFolderOutside(node, folderIds);
      yield true;
    }
    };
  }

  /**
   * The folder a merge takes its entries from is gone, trashed or now in
   * another drive: the creator's entry goes alone, erring on removal (D-36),
   * and the merge is dropped, never taken from the node's current parent in
   * its stead.
   */
  private boolean removeOnly(RecordedNode node, List<String> folderIds, Map<String, List<String>> current) {
    Map<String, List<String>> list = current;
    for (int attempt = 1;; attempt++) {
      if (list == null) {
        return true;
      }
      // a removal alone takes no verdict: no access kept for a restore to count
      NodeArrivalOutcome outcome = handleNode(node.workspace(),
                                              node.id(),
                                              node.space(),
                                              List.of(NodeArrivalStep.removal()),
                                              null,
                                              list,
                                              false);
      if (outcome.status() == NodeArrivalStatus.CHANGED && attempt < DocumentArrivalHandler.MAX_ATTEMPTS) {
        list = outcome.listRead();
        continue;
      }
      if (outcome.status() == NodeArrivalStatus.CHANGED || outcome.status() == NodeArrivalStatus.FAILED) {
        LOG.error("Node {}: the folder whose entries it takes left its drive, and its creator's entry could not be removed",
                  node.id());
        return false;
      }
      if (outcome.status() == NodeArrivalStatus.GONE || outcome.status() == NodeArrivalStatus.MOVED_OUT) {
        LOG.debug("Node {} is gone or left the drive before its creator's entry was removed", node.id());
        return true;
      }
      warnFolderOutside(node, folderIds);
      return true;
    }
  }

  private static void warnFolderOutside(RecordedNode node, List<String> folderIds) {
    LOG.warn("Node {}: a folder whose entries it takes ({}) is gone or left the drive of space {}: its creator's entry is removed, no entry is merged",
             node.id(),
             folderIds,
             node.space().getSpaceId());
  }

  /**
   * The first record that holds a starting list, from the last one whose list
   * another writer changed when there is one, is a version restore of a
   * document that read its parent's list: the node's own list is taken away
   * while it is the one the last failure left. A list changed since is kept
   * with a WARN when every record is a version restore's, and gets the
   * current-list test when an arrival or a restore is among the records.
   */
  private boolean dropOwnList(NodeTurn turn) {
    RecordedNode node = turn.node();
    ArrivalRetryPlan plan = turn.plan();
    Map<String, List<String>> changed;
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedSession session = (ExtendedSession) systemProvider.getSession(node.workspace(),
                                                                            repositoryService.getCurrentRepository());
      ExtendedNode stored = (ExtendedNode) session.getNodeByIdentifier(node.id());
      Map<String, List<String>> current = getDocumentSpaceGuard().getAccessList(stored);
      if (!ArrivalRecordFold.isSameList(current, plan.expectedList())) {
        if (plan.versionRestoresOnly()) {
          warnChangedList(node, current);
          return true;
        }
        changed = current;
      } else {
        String owner = stored.getACL().getOwner();
        getDocumentSpaceGuard().restoreAccessList(stored, null);
        if (current != null && current.containsKey(owner)) {
          SpaceSecurityAudit.creatorAccessRemoved(node.space().getSpaceId(), node.id(), owner, DocumentArrival.SOURCE_RETRY);
        }
        return true;
      }
    } catch (ItemNotFoundException e) {
      LOG.debug("Node {} is gone before its list was taken away", node.id());
      return true;
    } catch (Exception e) {
      LOG.error("Node {}: the list its version restore left could not be taken away", node.id(), e);
      return false;
    } finally {
      systemProvider.close();
    }
    // an arrival or a restore among the records: a list changed since gets the current-list test (480498, 480551)
    return testCurrentList(turn, changed);
  }

  /**
   * A node whose records are all version restores' keeps a list changed since,
   * as that change decided (480498): its records are cleared with no write.
   */
  private void warnChangedList(RecordedNode node, Map<String, List<String>> current) {
    if (current != null && node.owner() != null && current.containsKey(node.owner())) {
      LOG.warn("Node {}: its access list changed since its version restore and is kept, its creator {} keeping an entry on it",
               node.id(),
               node.owner());
    } else {
      LOG.warn("Node {}: its access list changed since its version restore and is kept", node.id());
    }
  }

  /**
   * Handles the node with the steps given, a merge of a kept ancestor still
   * recorded deferred: the creator's entry goes, the merge waits.
   */
  private NodeArrivalOutcome handleNode(NodeTurn turn,
                                        List<NodeArrivalStep> steps,
                                        Map<String, List<String>> startingList,
                                        Map<String, List<String>> expectedList) {
    List<NodeArrivalStep> applied = steps.stream().map(step -> place(step, turn)).toList();
    RecordedNode node = turn.node();
    NodeArrivalOutcome outcome = handleNode(node.workspace(),
                                            node.id(),
                                            node.space(),
                                            applied,
                                            startingList,
                                            expectedList,
                                            turn.keptAccessCounts());
    if (outcome.status() == NodeArrivalStatus.WRITTEN || outcome.status() == NodeArrivalStatus.UNCHANGED) {
      if (applied.stream().anyMatch(step -> step.rule() == NodeArrivalRule.REMOVAL)
          && steps.stream().noneMatch(step -> step.rule() == NodeArrivalRule.REMOVAL)) {
        turn.mergeDeferred().set(true);
      }
      if (applied.stream().anyMatch(step -> step.rule() == NodeArrivalRule.MEMBER_KEEP)) {
        turn.keptApplied().set(true);
      }
    }
    return outcome;
  }

  /**
   * @return the folders the steps merge as the node's turn places them, "the
   *         folder it is stored in" for a step that names none
   */
  private static List<String> getMergedFolderIds(NodeTurn turn, List<NodeArrivalStep> steps) {
    return steps.stream()
                .map(step -> place(step, turn))
                .filter(step -> step.rule() == NodeArrivalRule.ARRIVAL)
                .map(step -> step.folderId() == null ? "the folder it is stored in" : step.folderId())
                .toList();
  }

  /**
   * @return the step as the node's turn places it: a merge whose folder waits
   *         becomes the removal alone; a merge whose folder a nearer kept
   *         ancestor replaces takes that ancestor's entries, for the same
   *         origin
   */
  private static NodeArrivalStep place(NodeArrivalStep step, NodeTurn turn) {
    if (step.rule() != NodeArrivalRule.ARRIVAL || step.folderId() == null) {
      return step;
    }
    if (turn.waitedAncestors().contains(step.folderId())) {
      return NodeArrivalStep.removal();
    }
    String nearer = turn.nearerFolders().get(step.folderId());
    return nearer == null ? step : step.withFolder(nearer);
  }

  private NodeArrivalOutcome handleNode(String workspace,
                                        String nodeId,
                                        Space space,
                                        List<NodeArrivalStep> steps,
                                        Map<String, List<String>> startingList,
                                        Map<String, List<String>> expectedList,
                                        boolean keptAccessCounts) {
    return getDocumentArrival().handleNode(new NodeArrivalRequest(workspace,
                                                                  nodeId,
                                                                  space,
                                                                  null,
                                                                  steps,
                                                                  DocumentArrival.SOURCE_RETRY,
                                                                  startingList,
                                                                  true,
                                                                  expectedList,
                                                                  keptAccessCounts));
  }

  /**
   * @return the node as the retry reads it at its turn, null when no node has
   *         that id any more; told apart from a read that fails, which throws
   */
  private RecordedNode readNode(String workspace, String nodeId) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedSession session = (ExtendedSession) systemProvider.getSession(workspace, repositoryService.getCurrentRepository());
      ExtendedNode node;
      try {
        node = (ExtendedNode) session.getNodeByIdentifier(nodeId);
      } catch (ItemNotFoundException e) {
        return null;
      }
      DocumentSpaceGuard guard = getDocumentSpaceGuard();
      String path = node.getPath();
      boolean trashed = isAtOrBelow(path, trashStorage.getTrashHomePath()) || isAtOrBelow(path, TrashStorage.QUARANTINE_ROOT);
      String drive = guard.getStoredDriveRoot(node);
      return new RecordedNode(nodeId,
                              workspace,
                              path,
                              getDriveSpace(guard, drive),
                              drive,
                              trashed,
                              guard.getAccessList(node),
                              node.getACL().getOwner());
    } finally {
      systemProvider.close();
    }
  }

  /**
   * @return the space whose drive the node lies in where it is stored, a
   *         shortcut where it lies, never by its target; null for none
   */
  private Space getDriveSpace(DocumentSpaceGuard guard, String drive) {
    if (drive == null) {
      return null;
    }
    Space space = spaceService.getSpaceByGroupId(SPACES_GROUP_PREFIX + drive.substring(drive.lastIndexOf('/') + 1));
    return space != null && drive.equals(guard.getDriveRoot(space)) ? space : null;
  }

  /**
   * @return true for a record the node has left since, or one that names no
   *         drive: it no longer belongs to a space, or to the drive the record
   *         names, or it lies in the trash or the quarantine, where only a
   *         version restore's record is folded, a later restore deciding the
   *         rest
   */
  private static boolean isOutside(ArrivalFailureRecord record, RecordedNode node) {
    if (node.space() == null || record.drive() == null || !record.drive().equals(node.drive())) {
      return true;
    }
    return node.trashed() && !isVersionRestore(record);
  }

  /**
   * @return the kept ancestors a node's restore records name that are still
   *         recorded at its turn, their retry having failed in this run or not
   *         having run yet; a query that fails reads as recorded
   */
  private Set<String> getWaitedAncestors(String nodeId, List<ArrivalFailureRecord> records) {
    Set<String> waited = new LinkedHashSet<>();
    for (String ancestorId : getKeptAncestorIds(nodeId, records)) {
      if (isRecorded(ancestorId)) {
        waited.add(ancestorId);
      }
    }
    return waited;
  }

  private boolean isRecorded(String nodeId) {
    try {
      return !getArrivalFailureRecorder().getRecords(nodeId).isEmpty();
    } catch (RuntimeException e) {
      LOG.warn("Whether node {} is still recorded could not be read: the merge of its entries waits", nodeId, e);
      return true;
    }
  }

  /**
   * @return for each recorded node, the selected nodes it may take entries
   *         from: those its records name as their kept ancestor, which only a
   *         restore's record holds, the selected restored nodes the restore
   *         could not decide that lie above it, and, for a node whose path was
   *         read, those of its restore whose path was not; read from the
   *         selection, which orders the run. Two undecided nodes whose paths
   *         were not read come in their ids' order, a lower one coming first
   *         being deferred and tried again once the other is handled
   */
  private static Map<String, Set<String>> getDependencies(Map<String, List<ArrivalFailureRecord>> recordsByNode,
                                                          ArrivalRetryRunState state) {
    Map<String, Set<String>> dependencies = new HashMap<>();
    recordsByNode.forEach((nodeId, records) -> {
      Set<String> ancestors = getKeptAncestorIds(nodeId, records);
      Set<String> landingFolderIds = getLandingFolderIds(records);
      state.getUnplaced().forEach((unplacedId, landings) -> {
        if (!state.getUnplaced().containsKey(nodeId) && !Collections.disjoint(landings, landingFolderIds)) {
          ancestors.add(unplacedId);
        }
      });
      String path = state.getRestorePaths().get(nodeId);
      if (path != null) {
        state.getUndecided()
             .forEach((undecidedId, undecidedPath) -> {
               if (!undecidedId.equals(nodeId) && isAtOrBelow(path, undecidedPath)) {
                 ancestors.add(undecidedId);
               }
             });
      }
      ancestors.retainAll(recordsByNode.keySet());
      dependencies.put(nodeId, ancestors);
    });
    return dependencies;
  }

  /**
   * Reads, once, through a system session per node, the paths of the selected
   * nodes with a restore record, those the restore could not decide marked; a
   * node whose path cannot be read is left out and read again at its own
   * turn, and one the restore could not decide is marked unplaced with the
   * folders its restores landed in.
   */
  private ArrivalRetryRunState readRestoredNodes(Map<String, List<ArrivalFailureRecord>> recordsByNode) {
    ArrivalRetryRunState state = new ArrivalRetryRunState();
    recordsByNode.forEach((nodeId, records) -> {
      List<ArrivalFailureRecord> restores = records.stream()
                                                   .filter(record -> record.failureCase() == ArrivalFailureCase.RESTORE)
                                                   .toList();
      if (!restores.isEmpty()) {
        boolean undecided = restores.stream().anyMatch(record -> record.accessList() == null);
        try {
          String path = readPathOrNull(restores.get(0).workspace(), nodeId);
          if (path != null) {
            state.addRestoredNode(nodeId, path, undecided);
          }
        } catch (Exception e) {
          LOG.warn("The path of restored node {} could not be read before the run", nodeId, e);
          if (undecided) {
            state.addUnplaced(nodeId, getLandingFolderIds(restores));
          }
        }
      }
    });
    return state;
  }

  /**
   * @return the node's path, read by its id through a system session; null
   *         when no node has that id any more
   * @throws RepositoryException when it cannot be read
   */
  private String readPathOrNull(String workspace, String nodeId) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedSession session = (ExtendedSession) systemProvider.getSession(workspace, repositoryService.getCurrentRepository());
      return session.getNodeByIdentifier(nodeId).getPath();
    } catch (ItemNotFoundException e) {
      return null;
    } finally {
      systemProvider.close();
    }
  }

  private static Set<String> getKeptAncestorIds(String nodeId, List<ArrivalFailureRecord> records) {
    Set<String> ancestors = new LinkedHashSet<>();
    records.stream()
           .map(ArrivalFailureRecord::keptAncestorId)
           .filter(id -> id != null && !id.equals(nodeId))
           .forEach(ancestors::add);
    return ancestors;
  }

  /**
   * @return the nodes in their ids' order, each after the recorded nodes it
   *         takes entries from; a cycle is broken where it is met
   */
  private static List<String> order(Set<String> nodeIds, Map<String, Set<String>> dependencies) {
    List<String> ordered = new ArrayList<>();
    Set<String> visited = new HashSet<>();
    nodeIds.forEach(nodeId -> visit(nodeId, dependencies, visited, ordered));
    return ordered;
  }

  private static void visit(String nodeId, Map<String, Set<String>> dependencies, Set<String> visited, List<String> ordered) {
    if (!visited.add(nodeId)) {
      return;
    }
    dependencies.get(nodeId).forEach(dependency -> visit(dependency, dependencies, visited, ordered));
    ordered.add(nodeId);
  }

  private boolean removeRecords(String nodeId, Iterable<String> keys) {
    boolean removed = true;
    for (String key : keys) {
      try {
        getArrivalFailureRecorder().remove(key);
      } catch (RuntimeException e) {
        LOG.error("Node {}: its handled record {} could not be removed, the next run handles it again", nodeId, key, e);
        removed = false;
      }
    }
    return removed;
  }

  private static boolean isVersionRestore(ArrivalFailureRecord record) {
    return record.failureCase() == ArrivalFailureCase.VERSION_RESTORE;
  }

  private static boolean isAtOrBelow(String path, String root) {
    return root != null && (path.equals(root) || path.startsWith(root + "/"));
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

}
