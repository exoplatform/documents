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
import java.util.HashMap;
import java.util.HashSet;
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
import org.exoplatform.documents.storage.jcr.lock.HeldRunLock;
import org.exoplatform.documents.storage.jcr.lock.RepositoryRunLock;
import org.exoplatform.documents.storage.jcr.model.ArrivalRetryPlan;
import org.exoplatform.documents.storage.jcr.model.RecordedNode;
import org.exoplatform.services.cms.documents.security.ArrivalFailureCase;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.documents.security.NodeArrivalOutcome;
import org.exoplatform.services.cms.documents.security.NodeArrivalRequest;
import org.exoplatform.services.cms.documents.security.NodeArrivalStatus;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.space.model.Space;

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
 * ({@link DocumentArrival#handleNode}), source {@code retry}; the keys read at
 * its turn are removed once it is handled, a failure recorded after them staying
 * for the next run. A node that fails again stays recorded, logged at ERROR with
 * its id.
 */
@Service
public class ArrivalRetryService {

  public static final String     LOCK_NAME = "DocumentArrivalRetryLock";

  private static final Log       LOG       = ExoLogger.getLogger(ArrivalRetryService.class);

  private final TrashStorage      trashStorage;

  private final RepositoryService repositoryService;

  private final SettingService    settingService;

  private final RepositoryRunLock runLock;

  public ArrivalRetryService(TrashStorage trashStorage,
                             RepositoryService repositoryService,
                             SettingService settingService,
                             RepositoryRunLock runLock) {
    this.trashStorage = trashStorage;
    this.repositoryService = repositoryService;
    this.settingService = settingService;
    this.runLock = runLock;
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
   * recorded; nothing written when another run holds the lock. The nodes are
   * handled in their ids' order, a node whose merge takes the entries of a
   * recorded node coming after it, and waiting, still recorded, while that one
   * fails again (D-41's kept ancestor). The lock is checked before each node:
   * a run that lost it stops there and leaves it as it is.
   *
   * @return how the run ended
   * @throws RepositoryException when the lock node cannot be read or locked
   */
  public ArrivalRetryRunStatus retry() throws RepositoryException {
    if (!hasRecords()) {
      return ArrivalRetryRunStatus.NOTHING_RECORDED;
    }
    HeldRunLock lock = runLock.tryLock(LOCK_NAME);
    if (lock == null) {
      return ArrivalRetryRunStatus.LOCK_HELD;
    }
    try {
      Map<String, List<ArrivalFailureRecord>> recordsByNode = new LinkedHashMap<>();
      getArrivalFailureRecorder().getRecords()
                                 .values()
                                 .forEach(record -> recordsByNode.computeIfAbsent(record.nodeId(), id -> new ArrayList<>())
                                                                 .add(record));
      Map<String, Set<String>> dependencies = getDependencies(recordsByNode);
      Set<String> leftRecorded = new HashSet<>();
      for (String nodeId : order(recordsByNode.keySet(), dependencies)) {
        if (!lock.check()) {
          return ArrivalRetryRunStatus.LOCK_LOST;
        }
        Set<String> waitedOn = new LinkedHashSet<>(dependencies.get(nodeId));
        waitedOn.retainAll(leftRecorded);
        if (!waitedOn.isEmpty()) {
          LOG.warn("Node {}: the entries it takes wait on recorded node(s) {}, whose retry failed: it stays recorded",
                   nodeId,
                   waitedOn);
          leftRecorded.add(nodeId);
        } else if (!retryNode(nodeId)) {
          leftRecorded.add(nodeId);
        }
      }
      lock.release();
      return ArrivalRetryRunStatus.COMPLETED;
    } finally {
      lock.close();
    }
  }

  /**
   * Handles one recorded node at its turn.
   *
   * @return true when the node's records read at its turn are handled and
   *         removed; false when they stay recorded
   */
  boolean retryNode(String nodeId) {
    Map<String, ArrivalFailureRecord> records;
    try {
      records = getArrivalFailureRecorder().getRecords(nodeId);
    } catch (RuntimeException e) {
      LOG.error("Node {}: its recorded failures could not be read, it is left as it is", nodeId, e);
      return false;
    }
    if (records.isEmpty()) {
      return true;
    }
    String workspace = records.values().iterator().next().workspace();
    RecordedNode node;
    try {
      node = readNode(workspace, nodeId);
    } catch (Exception e) {
      LOG.error("Node {} could not be read, it is left as it is with its recorded failures", nodeId, e);
      return false;
    }
    if (node == null) {
      LOG.debug("Node {} is gone, its recorded failures are cleared", nodeId);
      return removeRecords(nodeId, records.keySet());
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
      return removeRecords(nodeId, records.keySet());
    }
    Predicate<Map<String, List<String>>> keptBySpace = list -> getDocumentArrival().isKeptBySpace(list, node.space());
    ArrivalRetryPlan plan = ArrivalRecordFold.fold(kept, keptBySpace);
    boolean handled = switch (plan.kind()) {
    case FOLD -> conclude(node,
                          plan,
                          keptBySpace,
                          handleNode(workspace,
                                     nodeId,
                                     node.space(),
                                     plan.steps(),
                                     plan.startingList(),
                                     plan.expectedList()));
    case CURRENT_LIST_TEST -> testCurrentList(node, plan, keptBySpace, node.accessList());
    case DROP_OWN_LIST -> dropOwnList(node, plan);
    };
    if (!handled) {
      removeRecords(nodeId, outside);
      LOG.error("Node {} failed again, it stays recorded for the next run", nodeId);
      return false;
    }
    return removeRecords(nodeId, records.keySet());
  }

  private boolean conclude(RecordedNode node,
                           ArrivalRetryPlan plan,
                           Predicate<Map<String, List<String>>> keptBySpace,
                           NodeArrivalOutcome outcome) {
    return switch (outcome.status()) {
    case CHANGED -> {
      if (plan.versionRestoresOnly()) {
        warnChangedList(node, outcome.listRead());
        yield true;
      }
      yield testCurrentList(node, plan, keptBySpace, outcome.listRead());
    }
    case FOLDER_OUTSIDE -> removeOnly(node, plan, outcome.listRead());
    case FAILED -> false;
    default -> true;
    };
  }

  /**
   * The test applied to a list changed since the last failure, or to the
   * node's current list when the last failure recorded none (480498,
   * 480551): a list that gives the space's managers every right reads as saved
   * and gets 480367's rule, merging nothing; any other gets #28c's rule with the
   * folder the last arrival or restore record names. Written while the list is
   * the one read, decided again when it changed.
   */
  private boolean testCurrentList(RecordedNode node,
                                  ArrivalRetryPlan plan,
                                  Predicate<Map<String, List<String>>> keptBySpace,
                                  Map<String, List<String>> current) {
    Map<String, List<String>> list = current;
    for (int attempt = 1;; attempt++) {
      if (list == null) {
        LOG.debug("Node {} carries no list of its own any more, nothing is retried", node.id());
        return true;
      }
      NodeArrivalStep step = ArrivalRecordFold.currentListStep(plan, list, keptBySpace);
      NodeArrivalOutcome outcome = handleNode(node.workspace(), node.id(), node.space(), List.of(step), null, list);
      if (outcome.status() == NodeArrivalStatus.CHANGED && attempt < DocumentArrivalHandler.MAX_ATTEMPTS) {
        list = outcome.listRead();
        continue;
      }
      return switch (outcome.status()) {
      case CHANGED -> {
        LOG.error("Node {}: its access list kept changing during its retry, it is left as it is", node.id());
        yield false;
      }
      case FOLDER_OUTSIDE -> removeOnly(node, plan, outcome.listRead());
      case FAILED -> false;
      default -> true;
      };
    }
  }

  /**
   * The folder a merge takes its entries from is gone, trashed or now in
   * another drive: the creator's entry goes alone, erring on removal (D-36),
   * and the merge is dropped, never taken from the node's current parent in
   * its stead.
   */
  private boolean removeOnly(RecordedNode node, ArrivalRetryPlan plan, Map<String, List<String>> current) {
    Map<String, List<String>> list = current;
    for (int attempt = 1;; attempt++) {
      if (list == null) {
        return true;
      }
      NodeArrivalOutcome outcome = handleNode(node.workspace(),
                                              node.id(),
                                              node.space(),
                                              List.of(NodeArrivalStep.removal()),
                                              null,
                                              list);
      if (outcome.status() == NodeArrivalStatus.CHANGED && attempt < DocumentArrivalHandler.MAX_ATTEMPTS) {
        list = outcome.listRead();
        continue;
      }
      if (outcome.status() == NodeArrivalStatus.CHANGED || outcome.status() == NodeArrivalStatus.FAILED) {
        LOG.error("Node {}: the folder whose entries it takes left its drive, and its creator's entry could not be removed",
                  node.id());
        return false;
      }
      LOG.warn("Node {}: the folder whose entries it takes ({}) is gone or left the drive of space {}: its creator's entry is removed, no entry is merged",
               node.id(),
               plan.testFolderId(),
               node.space().getSpaceId());
      return true;
    }
  }

  /**
   * Version restores only, the first of a document that read its parent's
   * list: the node's own list is taken away, while it is the one the last
   * restore brought back.
   */
  private boolean dropOwnList(RecordedNode node, ArrivalRetryPlan plan) {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedSession session = (ExtendedSession) systemProvider.getSession(node.workspace(),
                                                                            repositoryService.getCurrentRepository());
      ExtendedNode stored = (ExtendedNode) session.getNodeByIdentifier(node.id());
      Map<String, List<String>> current = getDocumentSpaceGuard().getAccessList(stored);
      if (!isSameList(current, plan.expectedList())) {
        warnChangedList(node, current);
        return true;
      }
      String owner = stored.getACL().getOwner();
      getDocumentSpaceGuard().restoreAccessList(stored, null);
      if (current != null && current.containsKey(owner)) {
        SpaceSecurityAudit.creatorAccessRemoved(node.space().getSpaceId(), node.id(), owner, DocumentArrival.SOURCE_RETRY);
      }
      return true;
    } catch (ItemNotFoundException e) {
      LOG.debug("Node {} is gone before its list was taken away", node.id());
      return true;
    } catch (Exception e) {
      LOG.error("Node {}: the list its version restore brought back could not be taken away", node.id(), e);
      return false;
    } finally {
      systemProvider.close();
    }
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

  private NodeArrivalOutcome handleNode(String workspace,
                                        String nodeId,
                                        Space space,
                                        List<NodeArrivalStep> steps,
                                        Map<String, List<String>> startingList,
                                        Map<String, List<String>> expectedList) {
    return getDocumentArrival().handleNode(new NodeArrivalRequest(workspace,
                                                                  nodeId,
                                                                  space,
                                                                  null,
                                                                  steps,
                                                                  DocumentArrival.SOURCE_RETRY,
                                                                  startingList,
                                                                  true,
                                                                  expectedList));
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
      return new RecordedNode(nodeId,
                              workspace,
                              guard.getDocumentSpace(node),
                              guard.getStoredDriveRoot(node),
                              trashed,
                              guard.getAccessList(node),
                              node.getACL().getOwner());
    } finally {
      systemProvider.close();
    }
  }

  /**
   * @return true for a record the node has left since: it no longer belongs to
   *         a space, or to the drive the record names, or it lies in the trash
   *         or the quarantine, where only a version restore's record is folded,
   *         a later restore deciding the rest
   */
  private static boolean isOutside(ArrivalFailureRecord record, RecordedNode node) {
    if (node.space() == null || (record.drive() != null && !record.drive().equals(node.drive()))) {
      return true;
    }
    return node.trashed() && !isVersionRestore(record);
  }

  /**
   * @return for each recorded node, the recorded nodes whose entries its
   *         records may merge, read from the records alone before any node's
   *         turn, every restore read as an arrival
   */
  private static Map<String, Set<String>> getDependencies(Map<String, List<ArrivalFailureRecord>> recordsByNode) {
    Map<String, Set<String>> dependencies = new HashMap<>();
    recordsByNode.forEach((nodeId, records) -> {
      Set<String> folders = new LinkedHashSet<>(ArrivalRecordFold.fold(records, list -> false).getMergedFolderIds());
      folders.retainAll(recordsByNode.keySet());
      folders.remove(nodeId);
      dependencies.put(nodeId, folders);
    });
    return dependencies;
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

  /**
   * Compares two lists identity by identity, whatever the order of their
   * permissions; null, a node with no list of its own, equals only null
   */
  private static boolean isSameList(Map<String, List<String>> first, Map<String, List<String>> second) {
    return Objects.equals(asSets(first), asSets(second));
  }

  private static Map<String, Set<String>> asSets(Map<String, List<String>> list) {
    if (list == null) {
      return null; // NOSONAR a node with no list of its own is told apart from an empty list
    }
    Map<String, Set<String>> sets = new HashMap<>();
    list.forEach((identity, permissions) -> sets.put(identity, new HashSet<>(permissions)));
    return sets;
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
