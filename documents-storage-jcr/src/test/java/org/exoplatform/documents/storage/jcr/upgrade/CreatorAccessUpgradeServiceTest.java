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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.search.index.IndexingService;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.JCRSpaceDocumentsExposureStorage;
import org.exoplatform.documents.storage.jcr.constant.CreatorAccessUpgradeRunStatus;
import org.exoplatform.documents.storage.jcr.lock.HeldRunLock;
import org.exoplatform.documents.storage.jcr.lock.RepositoryRunLock;
import org.exoplatform.documents.storage.jcr.model.CreatorAccessUpgradeRun;
import org.exoplatform.documents.storage.jcr.model.UpgradeUnitProgress;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.ArrivalOrigin;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.documents.security.NodeArrivalOutcome;
import org.exoplatform.services.cms.documents.security.NodeArrivalRequest;
import org.exoplatform.services.cms.documents.security.NodeArrivalRule;
import org.exoplatform.services.cms.documents.security.NodeArrivalStatus;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.LocationFactory;
import org.exoplatform.services.jcr.impl.core.NamespaceRegistryImpl;
import org.exoplatform.services.jcr.impl.core.query.DefaultQueryNodeFactory;
import org.exoplatform.services.jcr.impl.core.query.LocationStepQueryNode;
import org.exoplatform.services.jcr.impl.core.query.NodeTypeQueryNode;
import org.exoplatform.services.jcr.impl.core.query.QueryRootNode;
import org.exoplatform.services.jcr.impl.core.query.RelationQueryNode;
import org.exoplatform.services.jcr.impl.core.query.TraversingQueryNodeVisitor;
import org.exoplatform.services.jcr.impl.core.query.sql.JCRSQLQueryBuilder;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * The upgrade step's walk, against mocked repository reads, statement results
 * and helper outcomes, and a settings store kept in memory, so that two runs
 * in a row read the progress the first one wrote. What the helper decides for
 * a node (480367, the parent's entries by name, the administrators' entry) is
 * ecms' and pinned there; {@code CreatorAccessUpgradeRepositoryTest} runs the
 * step over the real helper and repository.
 */
@ExtendWith(MockitoExtension.class)
class CreatorAccessUpgradeServiceTest {

  private static final String               WS         = "collaboration";

  private static final String               DRIVE      = "/Groups/spaces/team";

  private static final String               DOCUMENTS  = DRIVE + "/Documents";

  private static final String               OTHER      = "/Groups/spaces/other";

  /** Who brought the nodes an arrival's record names, and from where: the step reads none of it */
  private static final ArrivalOrigin        MOVED      = ArrivalOrigin.recorded("john", WS, "/Users/j___/john/Private/doc");

  private static final String               TRASH      = "/Trash";

  private static final String               QUARANTINE = "/Quarantine";

  @Mock
  private RepositoryService                 repositoryService;

  @Mock
  private ManageableRepository              repository;

  @Mock
  private RepositoryEntry                   repositoryEntry;

  @Mock
  private ExtendedSession                   session;

  @Mock
  private NodeHierarchyCreator              nodeHierarchyCreator;

  @Mock
  private TrashStorage                      trashStorage;

  @Mock
  private SpaceService                      spaceService;

  @Mock
  private IndexingService                   indexingService;

  @Mock
  private RepositoryRunLock                 runLock;

  @Mock
  private HeldRunLock                       heldLock;

  @Mock
  private DocumentArrival                   arrival;

  @Mock
  private DocumentSpaceGuard                guard;

  @Mock
  private ArrivalFailureRecorder            recorder;

  @Mock
  private SettingService                    settingService;

  @Mock
  private Node                              spacesNode;

  private Space                             space;

  /** The settings store, by key */
  private final Map<String, String>         stored     = new TreeMap<>();

  /** Each statement's results; a statement absent selects nothing */
  private final Map<String, List<Node>>     results    = new HashMap<>();

  private final Set<String>                 failing    = new HashSet<>();

  private final List<String>                executed   = new ArrayList<>();

  private final Map<String, NodeArrivalStatus> statuses = new HashMap<>();

  private final Map<String, Map<String, ArrivalFailureRecord>> records = new HashMap<>();

  private final List<NodeArrivalRequest>    requests   = new ArrayList<>();

  /** Called after each settings write */
  private Runnable                          onSet        = () -> {
                                                         };

  /** Called before each result is handed out */
  private Runnable                          onNextResult = () -> {
                                                         };

  private final TestClock                   clock      = new TestClock();

  /** How many times the run restarted the thread's request lifecycle */
  private int                               restarts;

  private CreatorAccessUpgradeService       service;

  @BeforeEach
  void setUp() throws Exception {
    space = new Space();
    space.setId("1");
    space.setGroupId("/spaces/team");
    lenient().when(repositoryService.getCurrentRepository()).thenReturn(repository);
    lenient().when(repository.getConfiguration()).thenReturn(repositoryEntry);
    lenient().when(repositoryEntry.getDefaultWorkspaceName()).thenReturn(WS);
    lenient().when(repository.getSystemSession(WS)).thenReturn(session);
    lenient().when(nodeHierarchyCreator.getJcrPath("groupsPath")).thenReturn("/Groups");
    lenient().when(session.itemExists("/Groups/spaces")).thenReturn(true);
    lenient().when(session.getItem("/Groups/spaces")).thenReturn(spacesNode);
    lenient().when(trashStorage.getTrashHomePath()).thenReturn(TRASH);
    lenient().when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(space);
    lenient().when(guard.getDriveRoot(space)).thenReturn(DRIVE);
    lenient().when(runLock.tryLock(CreatorAccessUpgradeService.LOCK_NAME)).thenReturn(heldLock);
    lenient().when(heldLock.check()).thenReturn(true);
    lenient().doAnswer(invocation -> {
      stored.put(invocation.getArgument(2), String.valueOf(invocation.<SettingValue<?>> getArgument(3).getValue()));
      onSet.run();
      return null;
    })
             .when(settingService)
             .set(eq(Context.GLOBAL), eq(CreatorAccessUpgradeProgress.SCOPE), anyString(), any());
    lenient().doAnswer(invocation -> stored.remove(invocation.<String> getArgument(2)))
             .when(settingService)
             .remove(eq(Context.GLOBAL), eq(CreatorAccessUpgradeProgress.SCOPE), anyString());
    lenient().when(settingService.getSettingsByContextAndScope(Context.GLOBAL.getName(),
                                                               Context.GLOBAL.getId(),
                                                               CreatorAccessUpgradeProgress.SCOPE.getName(),
                                                               CreatorAccessUpgradeProgress.SCOPE.getId()))
             .thenAnswer(invocation -> {
               Map<String, SettingValue> settings = new HashMap<>();
               stored.forEach((key, value) -> settings.put(key, SettingValue.create(value)));
               return settings;
             });
    lenient().when(recorder.getRecords(anyString())).thenAnswer(invocation -> {
      String nodeId = invocation.getArgument(0);
      if (failing.contains("records:" + nodeId)) {
        throw new IllegalStateException("settings store down");
      }
      return records.getOrDefault(nodeId, Map.of());
    });
    lenient().when(arrival.handleNode(any())).thenAnswer(invocation -> {
      NodeArrivalRequest request = invocation.getArgument(0);
      requests.add(request);
      return NodeArrivalOutcome.of(statuses.getOrDefault(request.nodeId(), NodeArrivalStatus.WRITTEN), null);
    });
    drives("team");
    service = new CreatorAccessUpgradeService(repositoryService,
                                              nodeHierarchyCreator,
                                              trashStorage,
                                              spaceService,
                                              indexingService,
                                              runLock,
                                              new CreatorAccessUpgradeProgress(settingService)) {
      @Override
      protected DocumentArrival getDocumentArrival() {
        return arrival;
      }

      @Override
      protected DocumentSpaceGuard getDocumentSpaceGuard() {
        return guard;
      }

      @Override
      protected ArrivalFailureRecorder getArrivalFailureRecorder() {
        return recorder;
      }

      @Override
      protected void restartRequestLifecycle() {
        restarts++;
      }

      @Override
      protected NodeIterator execute(Session executing, String statement) throws RepositoryException {
        executed.add(statement);
        if (failing.contains(statement)) {
          throw new RepositoryException("statement failed");
        }
        return iterator(results.getOrDefault(statement, List.of()));
      }
    };
    service.clock = clock;
  }

  /**
   * The startup plugin finds the service through the Kernel
   * (CommonsUtils#getService), to which the Kernel-Spring bridge exports only
   * an {@code @Service} class: with {@code @Component} instead, the context
   * starts, the plugin's lookup returns null and the step never runs. Kills
   * that mutant.
   */
  @Test
  void testTheServiceIsExportedToTheKernelForTheStartupPlugin() {
    assertTrue(CreatorAccessUpgradeService.class.isAnnotationPresent(Service.class));
  }

  /**
   * A first run lists the drives into the progress, walks each drive's nodes
   * through the helper, queues a reindex of the drive's files, then walks the
   * trash and the quarantine and queues an unindex of the quarantine's files;
   * every unit done, the completion marker replaces the progress and the lock
   * is released. Mutants: the reindex or the unindex not queued, or swapped;
   * the trash unit walked first; the marker not written.
   */
  @Test
  void testAFirstRunWalksEachDriveThenTheTrashQueuesTheIndexAndCompletes() throws Exception {
    selects(DOCUMENTS, "n1", "n2");
    files(DOCUMENTS, "f1");
    files(QUARANTINE, "q1");
    Node trashed = node("t1");
    when(guard.getStoredDriveRoot(trashed)).thenReturn(DRIVE);
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(TRASH), List.of(trashed));

    CreatorAccessUpgradeRun run = service.run();

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, run.status());
    assertEquals(3, run.written());
    assertEquals(List.of("n1", "n2", "t1"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
    verify(indexingService).reindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "f1");
    verify(indexingService).unindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "q1");
    verify(indexingService, never()).unindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "f1");
    verify(indexingService, never()).reindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "q1");
    assertEquals(Map.of(CreatorAccessUpgradeProgress.COMPLETED_KEY, "true"), stored);
    verify(heldLock).release();
  }

  /**
   * Each node goes to the helper with the member-keep rule alone, as the
   * upgrade, unguarded and from its current list; a drive's node must still
   * lie under the drive's Documents node, a trashed one under no path, the
   * helper checking its restore path; a trashed node alone is decided on the
   * access it keeps for its restore (EXO-95007). Mutants: another rule or
   * source; a guarded request; the path dropped, or given in the trash pass;
   * the access kept for a restore counted in a drive, or not in the trash.
   */
  @Test
  void testEachNodeIsHandledByTheHelperWithTheMemberKeepRuleAsTheUpgrade() throws Exception {
    selects(DOCUMENTS, "n1");
    Node trashed = node("t1");
    when(guard.getStoredDriveRoot(trashed)).thenReturn(DRIVE);
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(QUARANTINE), List.of(trashed));

    service.run();

    NodeArrivalRequest inDrive = requests.get(0);
    assertEquals(WS, inDrive.workspace());
    assertSame(space, inDrive.space());
    assertEquals(DOCUMENTS, inDrive.underPath());
    assertEquals(List.of(NodeArrivalRule.MEMBER_KEEP), inDrive.steps().stream().map(step -> step.rule()).toList());
    assertEquals(DocumentArrival.SOURCE_UPGRADE, inDrive.source());
    assertFalse(inDrive.guarded());
    assertNull(inDrive.startingList());
    assertFalse(inDrive.keptAccessCounts());
    NodeArrivalRequest inTrash = requests.get(1);
    assertEquals("t1", inTrash.nodeId());
    assertSame(space, inTrash.space());
    assertNull(inTrash.underPath());
    assertTrue(inTrash.keptAccessCounts());
  }

  /** Another run holds the lock: nothing is read or written. */
  @Test
  void testARunThatFindsTheLockHeldReadsAndWritesNothing() throws Exception {
    when(runLock.tryLock(CreatorAccessUpgradeService.LOCK_NAME)).thenReturn(null);

    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_HELD, service.run().status());

    verify(settingService, never()).getSettingsByContextAndScope(anyString(), anyString(), anyString(), anyString());
    verify(arrival, never()).handleNode(any());
    assertTrue(stored.isEmpty());
  }

  /**
   * A run started after another completed every unit finds the marker,
   * writes nothing, releases the lock and returns, so that it is recorded.
   * Mutant: the marker not read (the units listed and walked again).
   */
  @Test
  void testARunThatFindsTheCompletionMarkerWritesNothing() throws Exception {
    stored.put(CreatorAccessUpgradeProgress.COMPLETED_KEY, "true");
    selects(DOCUMENTS, "n1");

    assertEquals(CreatorAccessUpgradeRunStatus.ALREADY_COMPLETED, service.run().status());

    verify(arrival, never()).handleNode(any());
    verify(settingService, never()).set(any(), any(), anyString(), any());
    verify(heldLock).release();
  }

  /**
   * A failed read of the progress is never taken for no progress: the run
   * writes nothing, releases its lock and throws, unrecorded. Mutant: the
   * failure read as an empty scope (the units listed and walked).
   */
  @Test
  void testAFailedProgressReadWritesNothingReleasesTheLockAndThrows() throws Exception {
    IllegalStateException failure = new IllegalStateException("store down");
    when(settingService.getSettingsByContextAndScope(anyString(), anyString(), anyString(), anyString())).thenThrow(failure);

    assertSame(failure, assertThrows(IllegalStateException.class, () -> service.run()));

    verify(arrival, never()).handleNode(any());
    verify(settingService, never()).set(any(), any(), anyString(), any());
    verify(heldLock).release();
  }

  /**
   * A node the helper fails on is left as it is and recorded in its unit,
   * walked to its end and reindexed; the run ends FAILED. The next run
   * selects nothing again in that unit: it retries the failed node alone,
   * queues the reindex again, walks the trash again, and completes. Mutants:
   * the failed node not recorded; the unit walked in full again.
   */
  @Test
  void testAFailedNodeIsRecordedAndOnlyItIsRetriedAtTheNextRun() throws Exception {
    selects(DOCUMENTS, "n1", "n2");
    files(DOCUMENTS, "f1");
    statuses.put("n2", NodeArrivalStatus.FAILED);

    CreatorAccessUpgradeRun first = service.run();

    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, first.status());
    assertEquals(1, first.written());
    assertEquals(1, first.failed());
    assertEquals(new UpgradeUnitProgress(true, Set.of("n2"), true), unit("drive:id-team"));
    assertTrue(unit("trash").isDone());
    verify(heldLock).release();

    statuses.remove("n2");
    requests.clear();
    executed.clear();
    CreatorAccessUpgradeRun second = service.run();

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, second.status());
    assertEquals(List.of("n2"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
    assertEquals(CreatorAccessUpgradeService.getFilesStatement(DOCUMENTS), executed.get(0));
    assertFalse(executed.contains(CreatorAccessUpgradeService.getAccessListsStatement(DOCUMENTS)));
    verify(indexingService, times(2)).reindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "f1");
    assertEquals(Map.of(CreatorAccessUpgradeProgress.COMPLETED_KEY, "true"), stored);
  }

  /**
   * A node whose read of the retry's records throws is left as it is and
   * counted as a failure: the helper is not called for it. Mutant: the throw
   * read as no record (the node written).
   */
  @Test
  void testAFailedReadOfTheRetrysRecordsLeavesTheNodeAsAFailure() throws Exception {
    selects(DOCUMENTS, "n1", "n2");
    failing.add("records:n1");

    CreatorAccessUpgradeRun run = service.run();

    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, run.status());
    assertEquals(List.of("n2"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
    assertEquals(Set.of("n1"), unit("drive:id-team").failedIds());
  }

  /**
   * A node holding an arrival's or a D-41 restore's record is read again by its
   * id and left to the retry when it lies, by its own path, in a drive such a
   * record names, whichever unit selected it: a trashed node restored into its
   * drive since its selection too. A version restore's record, a record of
   * another drive, and a node trashed since its record leave it to the step; a
   * node gone at that read is done, one whose read fails is a failure.
   * Mutants: the check dropped; a version restore's record skipping; the drive
   * not compared; the check made from the selecting unit or in the drive pass
   * alone; a failed read skipped or written.
   */
  @Test
  void testANodeLyingInADriveItsRetryRecordNamesIsLeftToTheRetry() throws Exception {
    selects(DOCUMENTS, "arrival", "restore", "versionRestore", "elsewhere", "trashedSince", "goneAtRead", "unreadable");
    records.put("arrival", Map.of("k1", ArrivalFailureRecord.arrival("arrival", WS, DRIVE, "folder", Map.of(), MOVED)));
    located("arrival", DOCUMENTS + "/arrival", DRIVE);
    records.put("restore", Map.of("k2", ArrivalFailureRecord.restore("restore", WS, DRIVE, Map.of(), "folder", null, ArrivalOrigin.recorded(null, null, null))));
    located("restore", DOCUMENTS + "/restore", DRIVE);
    records.put("versionRestore",
                Map.of("k3", ArrivalFailureRecord.versionRestore("versionRestore", WS, DRIVE, Map.of(), Map.of())));
    records.put("elsewhere", Map.of("k4", ArrivalFailureRecord.arrival("elsewhere", WS, OTHER, "folder", Map.of(), MOVED)));
    located("elsewhere", DOCUMENTS + "/elsewhere", DRIVE);
    records.put("trashedSince", Map.of("k5", ArrivalFailureRecord.arrival("trashedSince", WS, DRIVE, "folder", Map.of(), MOVED)));
    located("trashedSince", TRASH + "/trashedSince", null);
    records.put("goneAtRead", Map.of("k6", ArrivalFailureRecord.arrival("goneAtRead", WS, DRIVE, "folder", Map.of(), MOVED)));
    when(session.getNodeByIdentifier("goneAtRead")).thenThrow(new ItemNotFoundException("gone"));
    records.put("unreadable", Map.of("k7", ArrivalFailureRecord.arrival("unreadable", WS, DRIVE, "folder", Map.of(), MOVED)));
    when(session.getNodeByIdentifier("unreadable")).thenThrow(new RepositoryException("read failed"));
    Node trashed = node("trashed");
    Node restoredMeanwhile = node("restoredMeanwhile");
    when(guard.getStoredDriveRoot(trashed)).thenReturn(DRIVE);
    when(guard.getStoredDriveRoot(restoredMeanwhile)).thenReturn(DRIVE);
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(TRASH), List.of(trashed, restoredMeanwhile));
    records.put("trashed", Map.of("k8", ArrivalFailureRecord.arrival("trashed", WS, DRIVE, "folder", Map.of(), MOVED)));
    located("trashed", TRASH + "/trashed", null);
    records.put("restoredMeanwhile",
                Map.of("k9", ArrivalFailureRecord.restore("restoredMeanwhile", WS, DRIVE, Map.of(), "folder", null, ArrivalOrigin.recorded(null, null, null))));
    located("restoredMeanwhile", DOCUMENTS + "/restoredMeanwhile", DRIVE);

    CreatorAccessUpgradeRun run = service.run();

    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, run.status());
    assertEquals(List.of("versionRestore", "elsewhere", "trashedSince", "trashed"),
                 requests.stream().map(NodeArrivalRequest::nodeId).toList());
    assertEquals(4, run.written());
    assertEquals(1, run.failed());
    assertEquals(3, run.heldByRetry());
    assertEquals(Set.of("unreadable"), unit("drive:id-team").failedIds());
    assertTrue(unit("trash").isDone());
  }

  /**
   * A record written while the unit is walked, here during an earlier node's
   * handling, is seen at the later node's turn: the records are read at each
   * turn, never with the selection. Mutant: the records read once, before the
   * first turn.
   */
  @Test
  void testARecordWrittenDuringTheWalkIsSeenAtTheNodesTurn() throws Exception {
    selects(DOCUMENTS, "n1", "n2");
    located("n2", DOCUMENTS + "/n2", DRIVE);
    doAnswer(invocation -> {
      NodeArrivalRequest request = invocation.getArgument(0);
      requests.add(request);
      if ("n1".equals(request.nodeId())) {
        records.put("n2", Map.of("k1", ArrivalFailureRecord.arrival("n2", WS, DRIVE, "folder", Map.of(), MOVED)));
      }
      return NodeArrivalOutcome.of(NodeArrivalStatus.WRITTEN, null);
    }).when(arrival).handleNode(any());

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());
    assertEquals(List.of("n1"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
  }

  /**
   * A drive is recorded by its node's identifier, whatever its group name's
   * length: the settings key fits the store's 200 characters. A listed drive
   * gone at its turn is done; one whose node cannot be read is walked again at
   * the next run. Mutants: the key built from the group name; a gone drive
   * read as a failure; a failed read read as gone.
   */
  @Test
  void testADriveIsRecordedByItsNodesIdentifier() throws Exception {
    String longName = "s".repeat(255);
    drives("team", longName, "gone", "unreadable");
    when(session.getNodeByIdentifier("id-gone")).thenThrow(new ItemNotFoundException("deleted"));
    when(session.getNodeByIdentifier("id-unreadable")).thenThrow(new RepositoryException("read failed"));

    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, service.run().status());

    assertTrue(stored.keySet().stream().allMatch(key -> key.length() <= 200), stored.keySet().toString());
    verify(spaceService).getSpaceByGroupId("/spaces/" + longName);
    assertTrue(unit("drive:id-long").isDone());
    assertTrue(unit("drive:id-gone").isDone());
    assertEquals(UpgradeUnitProgress.NOT_WALKED, unit("drive:id-unreadable"));
  }

  /**
   * A drive whose statement fails is left not walked, nothing recorded for
   * it, while the others are walked; the run ends FAILED, and the next run
   * walks it in full, then the trash again. Mutants: the unit recorded as
   * walked; the run stopped at the failure.
   */
  @Test
  void testAFailedSelectionLeavesTheUnitToBeWalkedInFullAtTheNextRun() throws Exception {
    selects(DOCUMENTS, "n1");
    failing.add(CreatorAccessUpgradeService.getAccessListsStatement(DOCUMENTS));
    Node trashed = node("t1");
    when(guard.getStoredDriveRoot(trashed)).thenReturn(DRIVE);
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(TRASH), List.of(trashed));

    CreatorAccessUpgradeRun first = service.run();

    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, first.status());
    assertEquals(UpgradeUnitProgress.NOT_WALKED, unit("drive:id-team"));
    assertEquals(List.of("t1"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
    assertTrue(unit("trash").isDone());

    failing.clear();
    requests.clear();
    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());
    assertEquals(List.of("n1", "t1"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
  }

  /**
   * A drive whose every node succeeded but whose reindex could not be queued
   * is recorded walked, not reindexed; the next run queues the reindex alone,
   * selecting no node. Mutants: the failure recorded as queued; the unit
   * walked again.
   */
  @Test
  void testAFailedReindexIsTheOnlyThingQueuedAgainAtTheNextRun() throws Exception {
    selects(DOCUMENTS, "n1");
    files(DOCUMENTS, "f1");
    failing.add(CreatorAccessUpgradeService.getFilesStatement(DOCUMENTS));

    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, service.run().status());
    assertEquals(new UpgradeUnitProgress(true, Set.of(), false), unit("drive:id-team"));

    failing.clear();
    requests.clear();
    executed.clear();
    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());
    assertTrue(requests.isEmpty());
    assertEquals(CreatorAccessUpgradeService.getFilesStatement(DOCUMENTS), executed.get(0));
    assertFalse(executed.contains(CreatorAccessUpgradeService.getAccessListsStatement(DOCUMENTS)));
    verify(indexingService).reindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "f1");
  }

  /**
   * A listed drive whose group resolves to no space (an administrator's group
   * under /spaces, a space deleted with its drive left) is done with nothing
   * selected, and the run completes; a space read that fails leaves the drive
   * to be walked again. Mutants: no space read as a failure; a failed read
   * read as no space.
   */
  @Test
  void testADriveWithNoSpaceIsDoneAndOneWhoseSpaceCannotBeReadIsWalkedAgain() throws Exception {
    drives("team", "orphan");
    when(spaceService.getSpaceByGroupId("/spaces/orphan")).thenReturn(null);

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());
    assertFalse(executed.contains(CreatorAccessUpgradeService.getAccessListsStatement("/Groups/spaces/orphan/Documents")));

    stored.clear();
    when(spaceService.getSpaceByGroupId("/spaces/orphan")).thenThrow(new IllegalStateException("social down"));

    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, service.run().status());
    assertEquals(UpgradeUnitProgress.NOT_WALKED, unit("drive:id-orphan"));
  }

  /**
   * The trash pass resolves each node to the space its restore path leads
   * to, by the drive's last segment ({@code x2} is x2's, not x's); a node
   * leading to no drive, or to a drive that is not its space's, is skipped;
   * one whose restore path cannot be read is a failure. Mutants: the space
   * read by a prefix; the drive check dropped; a failed read skipped.
   */
  @Test
  void testTheTrashPassResolvesEachNodeToTheSpaceItsRestorePathLeadsTo() throws Exception {
    Space x2 = new Space();
    x2.setId("2");
    x2.setGroupId("/spaces/x2");
    when(spaceService.getSpaceByGroupId("/spaces/x2")).thenReturn(x2);
    when(guard.getDriveRoot(x2)).thenReturn("/Groups/spaces/x2");
    Space renamed = new Space();
    renamed.setGroupId("/spaces/renamed");
    when(spaceService.getSpaceByGroupId("/spaces/moved")).thenReturn(renamed);
    when(guard.getDriveRoot(renamed)).thenReturn("/Groups/spaces/renamed");
    Node inX2 = node("inX2");
    Node personal = node("personal");
    Node mismatched = node("mismatched");
    Node unreadable = node("unreadable");
    when(guard.getStoredDriveRoot(inX2)).thenReturn("/Groups/spaces/x2");
    when(guard.getStoredDriveRoot(personal)).thenReturn(null);
    when(guard.getStoredDriveRoot(mismatched)).thenReturn("/Groups/spaces/moved");
    when(guard.getStoredDriveRoot(unreadable)).thenThrow(new RepositoryException("restore path unreadable"));
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(TRASH), List.of(inX2, personal, mismatched, unreadable));

    CreatorAccessUpgradeRun run = service.run();

    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, run.status());
    assertEquals(List.of("inX2"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
    assertSame(x2, requests.get(0).space());
    assertEquals(2, run.withoutSpace());
    assertEquals(1, run.failed());
    assertEquals(Set.of("unreadable"), unit("trash").failedIds());
  }

  /**
   * A node trashed between two runs, from a drive the first run left not
   * done, is reached by the second: a run that starts with a drive not done
   * walks the trash and the quarantine in full again, though the first run
   * walked them to their end. Mutant: the trash unit skipped as done.
   */
  @Test
  void testANodeTrashedBetweenRunsFromADriveLeftIsReached() throws Exception {
    failing.add(CreatorAccessUpgradeService.getAccessListsStatement(DOCUMENTS));
    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, service.run().status());
    assertTrue(unit("trash").isDone());

    failing.clear();
    Node trashedSince = node("trashedSince");
    when(guard.getStoredDriveRoot(trashedSince)).thenReturn(DRIVE);
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(TRASH), List.of(trashedSince));

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());
    assertEquals(List.of("trashedSince"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
  }

  /**
   * The trash walked again is recorded as not walked before its walk: a run
   * that completes the last drive but not the trash walk leaves the trash to
   * the next run, which reaches the node trashed meanwhile. Mutant: the reset
   * kept in memory only (the third run skips the trash and completes).
   */
  @Test
  void testATrashWalkAgainThatFailsIsWalkedByTheNextRun() throws Exception {
    failing.add(CreatorAccessUpgradeService.getAccessListsStatement(DOCUMENTS));
    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, service.run().status());
    assertTrue(unit("trash").isDone());

    failing.clear();
    failing.add(CreatorAccessUpgradeService.getAccessListsStatement(TRASH));
    Node trashedSince = node("trashedSince");
    when(guard.getStoredDriveRoot(trashedSince)).thenReturn(DRIVE);
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(TRASH), List.of(trashedSince));
    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, service.run().status());
    assertTrue(unit("drive:id-team").isDone());
    assertEquals(UpgradeUnitProgress.NOT_WALKED, unit("trash"));

    failing.clear();
    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());
    assertEquals(List.of("trashedSince"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
  }

  /**
   * The same when the run loses its lock during the trash walk again, after
   * the last drive was recorded done: the trash stays recorded not walked and
   * the next run reaches the node trashed meanwhile. Mutant: the trash's
   * progress saved from memory after its walk instead of before it.
   */
  @Test
  void testATrashWalkAgainThatLosesTheLockIsWalkedByTheNextRun() throws Exception {
    failing.add(CreatorAccessUpgradeService.getAccessListsStatement(DOCUMENTS));
    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, service.run().status());

    failing.clear();
    Node trashedSince = node("trashedSince");
    when(guard.getStoredDriveRoot(trashedSince)).thenReturn(DRIVE);
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(TRASH), List.of(trashedSince));
    // the reset, the drive's progress, then the trashed node's turn
    when(heldLock.check()).thenReturn(true, true, false, true);
    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_LOST, service.run().status());
    assertTrue(unit("drive:id-team").isDone());
    assertEquals(UpgradeUnitProgress.NOT_WALKED, unit("trash"));

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());
    assertEquals(List.of("trashedSince"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
  }

  /**
   * The lock is checked before the trash is recorded as not walked: a run that
   * lost it writes nothing, the trash left as it was stored. Mutant: the check
   * dropped (the reset written by a run that no longer holds the lock).
   */
  @Test
  void testARunThatLostItsLockDoesNotRecordTheTrashWalkAgain() throws Exception {
    failing.add(CreatorAccessUpgradeService.getAccessListsStatement(DOCUMENTS));
    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, service.run().status());
    failing.clear();
    when(heldLock.check()).thenReturn(false);

    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_LOST, service.run().status());

    assertTrue(unit("trash").isDone());
    assertEquals(UpgradeUnitProgress.NOT_WALKED, unit("drive:id-team"));
  }

  /**
   * A trashed node left failed is read again by its id at the next run: a
   * node gone since is done, one found is resolved and handled. Mutant: the
   * failed ids handed to the helper with no space resolved.
   */
  @Test
  void testAFailedTrashedNodeIsReadAgainByIdAtTheNextRun() throws Exception {
    stored.put(CreatorAccessUpgradeProgress.LISTED_KEY, "true");
    stored.put("drive:id-team", CreatorAccessUpgradeProgress.format(UpgradeUnitProgress.DONE));
    stored.put("trash", CreatorAccessUpgradeProgress.format(new UpgradeUnitProgress(true, Set.of("gone", "back"), true)));
    when(session.getNodeByIdentifier("gone")).thenThrow(new ItemNotFoundException("gone"));
    Node back = node("back");
    when(session.getNodeByIdentifier("back")).thenReturn(back);
    when(guard.getStoredDriveRoot(back)).thenReturn(DRIVE);

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());
    assertEquals(List.of("back"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
    assertFalse(executed.contains(CreatorAccessUpgradeService.getAccessListsStatement(TRASH)));
    verify(spacesNode, never()).getNodes();
  }

  /**
   * What the helper answers decides the node: left (nothing to write, gone,
   * moved out, no list of its own) or failed, including the answers an
   * unguarded member-keep request cannot get. Mutants: FAILED, CHANGED or
   * FOLDER_OUTSIDE read as done; a skip read as a failure.
   */
  @Test
  void testTheHelpersAnswersLeaveOrFailTheNode() throws Exception {
    selects(DOCUMENTS, "unchanged", "gone", "movedOut", "noList", "failed", "changed", "folderOutside", "thrown");
    statuses.put("unchanged", NodeArrivalStatus.UNCHANGED);
    statuses.put("gone", NodeArrivalStatus.GONE);
    statuses.put("movedOut", NodeArrivalStatus.MOVED_OUT);
    statuses.put("noList", NodeArrivalStatus.NO_LIST);
    statuses.put("failed", NodeArrivalStatus.FAILED);
    statuses.put("changed", NodeArrivalStatus.CHANGED);
    statuses.put("folderOutside", NodeArrivalStatus.FOLDER_OUTSIDE);
    doAnswer(invocation -> {
      NodeArrivalRequest request = invocation.getArgument(0);
      if ("thrown".equals(request.nodeId())) {
        throw new IllegalStateException("helper failed");
      }
      return NodeArrivalOutcome.of(statuses.get(request.nodeId()), null);
    }).when(arrival).handleNode(any());

    CreatorAccessUpgradeRun run = service.run();

    assertEquals(0, run.written());
    assertEquals(4, run.failed());
    assertEquals(Set.of("failed", "changed", "folderOutside", "thrown"), unit("drive:id-team").failedIds());
  }

  /**
   * A run that loses its lock before a node's turn stops there: the node is
   * not handled, its unit's progress not written, the lock not released.
   * Mutants: the check dropped before the turn; the lock released.
   */
  @Test
  void testARunThatLosesItsLockBeforeANodesTurnStopsAndKeepsIt() throws Exception {
    selects(DOCUMENTS, "n1", "n2");
    when(heldLock.check()).thenReturn(true, true, false);

    CreatorAccessUpgradeRun run = service.run();

    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_LOST, run.status());
    assertEquals(List.of("n1"), requests.stream().map(NodeArrivalRequest::nodeId).toList());
    assertEquals(UpgradeUnitProgress.NOT_WALKED, unit("drive:id-team"));
    verify(heldLock, never()).release();
  }

  /**
   * A run that loses its lock after a unit's walk writes no progress for it,
   * the next run walking it in full. Mutant: the check dropped before the
   * progress write.
   */
  @Test
  void testARunThatLosesItsLockBeforeAProgressWriteWritesNoProgress() throws Exception {
    selects(DOCUMENTS, "n1");
    // listing, the node's turn, then the check before the unit's progress
    when(heldLock.check()).thenReturn(true, true, false);

    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_LOST, service.run().status());

    assertEquals(UpgradeUnitProgress.NOT_WALKED, unit("drive:id-team"));
    verify(heldLock, never()).release();
  }

  /**
   * While a selection is read, the lock is checked once a minute has passed
   * since the last check, not at each result. Mutants: the minute check
   * dropped (no check while reading); a check at each result.
   */
  @Test
  void testTheLockIsCheckedEveryMinuteWhileASelectionIsRead() throws Exception {
    selects(DOCUMENTS, "n1", "n2", "n3");
    onNextResult = () -> clock.advance(Duration.ofSeconds(35));
    when(heldLock.check()).thenReturn(true);

    service.run();

    // the listing, three turns, the drive's and the trash's progress, the
    // marker, and one check during the selection, at its third result
    verify(heldLock, times(8)).check();
  }

  /**
   * The units are recorded before the key telling they were listed, the lock
   * checked once a minute has passed while they are written: a run that loses
   * it there stops, the units not written yet and the listed key left out.
   * Mutants: the check dropped while the units are written; the listed key
   * written first.
   */
  @Test
  void testTheListingChecksTheLockWhileItWritesTheUnits() throws Exception {
    drives("a", "b", "c");
    onSet = () -> clock.advance(Duration.ofSeconds(35));
    when(heldLock.check()).thenReturn(false);

    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_LOST, service.run().status());

    assertEquals(List.of("drive:id-a", "drive:id-b"), List.copyOf(stored.keySet()));
    verify(heldLock, never()).release();
  }

  /**
   * A quarantined file the trash pass writes, or fails on, is unindexed after
   * its turn, the unit's unindex of the quarantine standing as the net; a
   * written node that is no quarantined file, a trashed file, or a node
   * restored since, and a node left, are not. Mutants: the unindex at the turn
   * dropped; it queued for every written node; queued for a node left; not
   * queued for a failed one.
   */
  @Test
  void testAQuarantinedFileTheStepWritesIsUnindexedAtItsTurn() throws Exception {
    List<Node> selected = new ArrayList<>();
    for (String id : List.of("quarantinedFile",
                             "quarantinedFolder",
                             "trashedFile",
                             "restoredSince",
                             "leftFile",
                             "failedFile")) {
      Node node = node(id);
      when(guard.getStoredDriveRoot(node)).thenReturn(DRIVE);
      selected.add(node);
    }
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(QUARANTINE), selected);
    statuses.put("leftFile", NodeArrivalStatus.UNCHANGED);
    statuses.put("failedFile", NodeArrivalStatus.FAILED);
    quarantined("quarantinedFile", QUARANTINE + "/a.txt", true);
    quarantined("quarantinedFolder", QUARANTINE + "/folder", false);
    quarantined("trashedFile", TRASH + "/b.txt", true);
    quarantined("restoredSince", DOCUMENTS + "/c.txt", true);
    quarantined("leftFile", QUARANTINE + "/d.txt", true);
    quarantined("failedFile", QUARANTINE + "/e.txt", true);

    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, service.run().status());

    verify(indexingService).unindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "quarantinedFile");
    verify(indexingService).unindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "failedFile");
    verify(indexingService, times(2)).unindex(anyString(), anyString());
  }

  /**
   * The unindex is queued at the quarantined file's own turn, before the next
   * node's: a run that loses its lock at the next turn has queued it. Mutant:
   * the written ids unindexed after the walk (the run returns before).
   */
  @Test
  void testTheUnindexOfAQuarantinedFileIsQueuedBeforeTheNextTurn() throws Exception {
    Node file = node("quarantinedFile");
    Node next = node("next");
    when(guard.getStoredDriveRoot(file)).thenReturn(DRIVE);
    when(guard.getStoredDriveRoot(next)).thenReturn(DRIVE);
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(QUARANTINE), List.of(file, next));
    quarantined("quarantinedFile", QUARANTINE + "/a.txt", true);
    // the listed key, the drive's progress, the file's turn, then the next turn
    when(heldLock.check()).thenReturn(true, true, true, false);

    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_LOST, service.run().status());

    verify(indexingService).unindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "quarantinedFile");
  }

  /**
   * A unit done by an earlier run is left untouched by a later one: its drive
   * is not read, its nodes not selected, its files not queued again. Mutant:
   * the skip of a unit done removed.
   */
  @Test
  void testAUnitDoneIsLeftUntouchedByALaterRun() throws Exception {
    Space other = new Space();
    other.setId("2");
    other.setGroupId("/spaces/other");
    when(spaceService.getSpaceByGroupId("/spaces/other")).thenReturn(other);
    when(guard.getDriveRoot(other)).thenReturn(OTHER);
    drives("team", "other");
    stored.put(CreatorAccessUpgradeProgress.LISTED_KEY, "true");
    stored.put("drive:id-team", CreatorAccessUpgradeProgress.format(UpgradeUnitProgress.DONE));
    stored.put("drive:id-other", CreatorAccessUpgradeProgress.format(UpgradeUnitProgress.NOT_WALKED));
    stored.put("trash", CreatorAccessUpgradeProgress.format(UpgradeUnitProgress.DONE));
    selects(DOCUMENTS, "n1");
    files(DOCUMENTS, "f1");

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());

    assertFalse(executed.contains(CreatorAccessUpgradeService.getAccessListsStatement(DOCUMENTS)));
    assertFalse(executed.contains(CreatorAccessUpgradeService.getFilesStatement(DOCUMENTS)));
    assertTrue(executed.contains(CreatorAccessUpgradeService.getAccessListsStatement(OTHER + "/Documents")));
    verify(indexingService, never()).reindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "f1");
    verify(session, never()).getNodeByIdentifier("id-team");
  }

  /**
   * While the drives are listed, the lock is checked once a minute has
   * passed: a run that loses it there reads no further drive and records
   * nothing. Mutant: the check dropped from the listing.
   */
  @Test
  void testTheLockIsCheckedEveryMinuteWhileTheDrivesAreListed() throws Exception {
    drives("a", "b", "c");
    Node third = session.getNodeByIdentifier("id-c");
    onNextResult = () -> clock.advance(Duration.ofSeconds(35));
    when(heldLock.check()).thenReturn(false);

    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_LOST, service.run().status());

    assertTrue(stored.isEmpty());
    verify((ExtendedNode) third, never()).getIdentifier();
  }

  /**
   * While the trash and the quarantine are selected, the lock is checked once
   * a minute has passed: a run that loses it there resolves no further node
   * and handles none. Mutant: the check dropped from the trash's selection.
   */
  @Test
  void testTheLockIsCheckedEveryMinuteWhileTheTrashIsSelected() throws Exception {
    List<Node> trashed = new ArrayList<>();
    for (String id : List.of("t1", "t2", "t3")) {
      Node node = node(id);
      lenient().when(guard.getStoredDriveRoot(node)).thenReturn(DRIVE);
      trashed.add(node);
    }
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(TRASH), trashed);
    onNextResult = () -> clock.advance(Duration.ofSeconds(35));
    // the listed key, the drive's progress, then the trash's selection
    when(heldLock.check()).thenReturn(true, true, false);

    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_LOST, service.run().status());

    assertTrue(requests.isEmpty());
    verify(guard, never()).getStoredDriveRoot(trashed.get(2));
    assertEquals(UpgradeUnitProgress.NOT_WALKED, unit("trash"));
  }

  /**
   * While the trash's failed nodes are read again, the lock is checked once a
   * minute has passed: a run that loses it there reads no further node.
   * Mutant: the check dropped from that read.
   */
  @Test
  void testTheLockIsCheckedEveryMinuteWhileTheTrashsFailedNodesAreRead() throws Exception {
    stored.put(CreatorAccessUpgradeProgress.LISTED_KEY, "true");
    stored.put("drive:id-team", CreatorAccessUpgradeProgress.format(UpgradeUnitProgress.DONE));
    stored.put("trash", CreatorAccessUpgradeProgress.format(new UpgradeUnitProgress(true, Set.of("f1", "f2", "f3"), true)));
    for (String id : List.of("f1", "f2", "f3")) {
      Node node = node(id);
      lenient().when(guard.getStoredDriveRoot(node)).thenReturn(DRIVE);
      lenient().when(session.getNodeByIdentifier(id)).thenAnswer(invocation -> {
        clock.advance(Duration.ofSeconds(35));
        return node;
      });
    }
    when(heldLock.check()).thenReturn(false);

    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_LOST, service.run().status());

    verify(session, times(2)).getNodeByIdentifier(org.mockito.ArgumentMatchers.startsWith("f"));
    assertTrue(requests.isEmpty());
  }

  /**
   * While a drive's reindex is queued, the lock is checked once a minute has
   * passed: a run that loses it there queues no further file and records no
   * progress for the drive. Mutant: the check dropped from the queueing.
   */
  @Test
  void testTheLockIsCheckedEveryMinuteWhileTheIndexIsQueued() throws Exception {
    files(DOCUMENTS, "f1", "f2", "f3");
    onNextResult = () -> clock.advance(Duration.ofSeconds(35));
    // the listed key, then the queueing
    when(heldLock.check()).thenReturn(true, false);

    assertEquals(CreatorAccessUpgradeRunStatus.LOCK_LOST, service.run().status());

    verify(indexingService).reindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "f1");
    verify(indexingService).reindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "f2");
    verify(indexingService, never()).reindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, "f3");
    assertEquals(UpgradeUnitProgress.NOT_WALKED, unit("drive:id-team"));
  }

  /**
   * An upgrade's run restarts its thread's request lifecycle after each node
   * it writes or fails on, after each walked unit's progress write, and once
   * every {@code restartEvery} other operations, here 2: the two units listed
   * (1), the node written (2), the node failed (3), the two nodes left (4),
   * the two files (5), the drive's progress (6), the trash's progress (7).
   * Mutants: the restart dropped; no restart after a node written, or failed
   * on; a node left, a file or a unit listed not counted; no restart after a
   * unit's progress.
   */
  @Test
  void testAnUpgradesRunRestartsItsRequestLifecycleOnTheWay() throws Exception {
    service.restartEvery = 2;
    selects(DOCUMENTS, "n1", "n2", "n3", "n4");
    statuses.put("n2", NodeArrivalStatus.FAILED);
    statuses.put("n3", NodeArrivalStatus.UNCHANGED);
    statuses.put("n4", NodeArrivalStatus.UNCHANGED);
    files(DOCUMENTS, "f1", "f2");

    assertEquals(CreatorAccessUpgradeRunStatus.FAILED, service.runAsUpgrade().status());

    assertEquals(7, restarts);
  }

  /**
   * A run another caller makes never restarts the thread's request
   * lifecycle, which would commit and end the caller's. No production code
   * calls run() today, the plugin calling runAsUpgrade(): the pin keeps the
   * public entry of an exported service from ending the lifecycle of a caller
   * in a request should one call it. Mutant: the restart made whatever the
   * run.
   */
  @Test
  void testARunOutsideTheUpgradeNeverRestartsTheRequestLifecycle() throws Exception {
    service.restartEvery = 2;
    selects(DOCUMENTS, "n1", "n2", "n3");
    files(DOCUMENTS, "f1", "f2");

    assertEquals(CreatorAccessUpgradeRunStatus.COMPLETED, service.run().status());

    assertEquals(0, restarts);
  }

  /**
   * A later run reads the listed units from the progress: the drives are not
   * listed again. Mutant: the listing read at each run.
   */
  @Test
  void testTheDrivesAreListedOnce() throws Exception {
    selects(DOCUMENTS, "n1");
    statuses.put("n1", NodeArrivalStatus.FAILED);
    service.run();
    drives("team", "late");

    service.run();

    verify(spacesNode, times(1)).getNodes();
    assertFalse(stored.containsKey("drive:id-late"));
  }

  /**
   * The statements the step runs are parsed by the repository's JCR-SQL
   * grammar for a path holding a quote, the quote doubled, the path's
   * segments read as its steps, the mixin compared by equality and the file
   * type selected; index usage on a real repository is not covered here.
   * Mutant: the quote not doubled (the statement does not parse).
   */
  @Test
  void testTheStatementsParseUnderTheRepositoryGrammar() throws Exception {
    String path = DRIVE + "/Documents/it's mine";

    QueryRootNode listing = parse(CreatorAccessUpgradeService.getAccessListsStatement(path));
    QueryRootNode files = parse(CreatorAccessUpgradeService.getFilesStatement(path));

    assertTrue(steps(listing).contains("it's mine"), steps(listing).toString());
    assertEquals(List.of("exo:privilegeable"), mixins(listing));
    assertTrue(steps(files).contains("it's mine"), steps(files).toString());
    assertEquals(List.of("file"), nodeTypes(files));
    assertEquals(String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, DRIVE + "/Documents/it''s mine"),
                 CreatorAccessUpgradeService.getAccessListsStatement(path));
  }

  // ---------------------------------------------------------------- helpers

  private UpgradeUnitProgress unit(String key) {
    return CreatorAccessUpgradeProgress.parse(key, stored.containsKey(key) ? SettingValue.create(stored.get(key)) : null);
  }

  /**
   * The children of the spaces' node, each readable by its id, {@code id-<name>},
   * or {@code id-long} for a name longer than 40 characters
   */
  private void drives(String... names) throws RepositoryException {
    List<Node> children = new ArrayList<>();
    for (String name : names) {
      String id = name.length() > 40 ? "id-long" : "id-" + name;
      ExtendedNode child = mock(ExtendedNode.class);
      lenient().when(child.getName()).thenReturn(name);
      lenient().when(child.getIdentifier()).thenReturn(id);
      lenient().when(session.getNodeByIdentifier(id)).thenReturn(child);
      children.add(child);
    }
    lenient().when(spacesNode.getNodes()).thenAnswer(invocation -> iterator(children));
  }

  private void selects(String path, String... ids) throws RepositoryException {
    List<Node> nodes = new ArrayList<>();
    for (String id : ids) {
      nodes.add(node(id));
    }
    results.put(CreatorAccessUpgradeService.getAccessListsStatement(path), nodes);
  }

  private void files(String path, String... ids) throws RepositoryException {
    List<Node> nodes = new ArrayList<>();
    for (String id : ids) {
      nodes.add(node(id));
    }
    results.put(CreatorAccessUpgradeService.getFilesStatement(path), nodes);
  }

  /** A node read by its id after its write, lying at that path, a file or not */
  private void quarantined(String id, String path, boolean file) throws RepositoryException {
    Node node = node(id);
    lenient().when(node.getPath()).thenReturn(path);
    lenient().when(node.isNodeType("nt:file")).thenReturn(file);
    lenient().when(session.getNodeByIdentifier(id)).thenReturn(node);
  }

  /** A node read again by its id at its turn, lying at that path, in that drive by its own path */
  private void located(String id, String path, String drive) throws RepositoryException {
    Node node = node(id);
    lenient().when(node.getPath()).thenReturn(path);
    lenient().when(session.getNodeByIdentifier(id)).thenReturn(node);
    lenient().when(guard.getDriveRootOf(path)).thenReturn(drive);
  }

  private static Node node(String id) throws RepositoryException {
    ExtendedNode node = mock(ExtendedNode.class);
    lenient().when(node.getIdentifier()).thenReturn(id);
    return node;
  }

  private NodeIterator iterator(List<Node> nodes) {
    Iterator<Node> iterator = new ArrayList<>(nodes).iterator();
    NodeIterator nodeIterator = mock(NodeIterator.class);
    lenient().when(nodeIterator.hasNext()).thenAnswer(invocation -> iterator.hasNext());
    lenient().when(nodeIterator.nextNode()).thenAnswer(invocation -> {
      onNextResult.run();
      return iterator.next();
    });
    return nodeIterator;
  }

  private static QueryRootNode parse(String statement) throws RepositoryException {
    return JCRSQLQueryBuilder.createQuery(statement,
                                          new LocationFactory(new NamespaceRegistryImpl()),
                                          new DefaultQueryNodeFactory());
  }

  private static List<String> steps(QueryRootNode root) throws RepositoryException {
    List<String> steps = new ArrayList<>();
    root.accept(new TraversingQueryNodeVisitor() {
      @Override
      public Object visit(LocationStepQueryNode node, Object data) throws RepositoryException {
        if (node.getNameTest() != null) {
          steps.add(node.getNameTest().getName());
        }
        return super.visit(node, data);
      }
    }, null);
    return steps;
  }

  private static List<String> mixins(QueryRootNode root) throws RepositoryException {
    List<String> mixins = new ArrayList<>();
    root.accept(new TraversingQueryNodeVisitor() {
      @Override
      public Object visit(RelationQueryNode node, Object data) {
        if ("mixinTypes".equals(node.getRelativePath().getName().getName())) {
          mixins.add(node.getStringValue());
        }
        return data;
      }
    }, null);
    return mixins;
  }

  private static List<String> nodeTypes(QueryRootNode root) throws RepositoryException {
    List<String> types = new ArrayList<>();
    root.accept(new TraversingQueryNodeVisitor() {
      @Override
      public Object visit(NodeTypeQueryNode node, Object data) {
        types.add(node.getValue().getName());
        return data;
      }
    }, null);
    return types;
  }

  /** A clock the test moves forward */
  private static final class TestClock extends Clock {

    private Instant now = Instant.parse("2026-12-07T10:00:00Z");

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }

  }

}
