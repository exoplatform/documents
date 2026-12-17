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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryRunStatus;
import org.exoplatform.documents.storage.jcr.lock.HeldRunLock;
import org.exoplatform.documents.storage.jcr.lock.RepositoryRunLock;
import org.exoplatform.documents.storage.jcr.model.ArrivalRetryRun;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalOrigin;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.documents.security.NodeArrivalOutcome;
import org.exoplatform.services.cms.documents.security.NodeArrivalRequest;
import org.exoplatform.services.cms.documents.security.NodeArrivalStatus;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessControlList;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import io.meeds.social.space.security.SpaceSecurityAudit;

@ExtendWith(MockitoExtension.class)
class ArrivalRetryServiceTest {

  private static final String                    WS        = "collaboration";

  /** Who restored the node a restore record names, and from where in the trash */
  private static final ArrivalOrigin RESTORER = ArrivalOrigin.recorded("mary", WS, "/Trash/node");

  private static final String                    DRIVE     = "/Groups/spaces/team";

  private static final String                    OTHER     = "/Groups/spaces/other";

  private static final String                    MANAGERS  = "manager:/spaces/team";

  private static final Map<String, List<String>> SAVED     = Map.of(MANAGERS,
                                                                    List.of("read", "add_node", "set_property", "remove"),
                                                                    "john",
                                                                    List.of("read"));

  private static final Map<String, List<String>> ARRIVED   = Map.of("john", List.of("read", "remove"));

  private static final Map<String, List<String>> CHANGED   = Map.of("john", List.of("read"), "mary", List.of("read"));

  private static final Map<String, List<String>> BEFORE    = Map.of("*:/spaces/team", List.of("read"));

  private static final Map<String, List<String>> BROUGHT   = Map.of("john", List.of("read", "remove"),
                                                                    "*:/spaces/team",
                                                                    List.of("read"));

  @Mock
  private TrashStorage                           trashStorage;

  @Mock
  private RepositoryService                      repositoryService;

  @Mock
  private ManageableRepository                   repository;

  @Mock
  private RepositoryEntry                        repositoryEntry;

  @Mock
  private ExtendedSession                        session;

  @Mock
  private SettingService                         settingService;

  @Mock
  private RepositoryRunLock                      runLock;

  @Mock
  private HeldRunLock                            heldLock;

  @Mock
  private DocumentArrival                        arrival;

  @Mock
  private DocumentSpaceGuard                     guard;

  @Mock
  private ArrivalFailureRecorder                 recorder;

  @Mock
  private Space                                  space;

  @Mock
  private SpaceService                           spaceService;

  /** Every record, by key, as the recorder's store holds them */
  private final Map<String, ArrivalFailureRecord> store    = new LinkedHashMap<>();

  /** Records written once the run's selection is read */
  private final Map<String, ArrivalFailureRecord> recordedAfterSelection = new LinkedHashMap<>();

  private ArrivalRetryService                    service;

  @BeforeEach
  void setUp() throws Exception {
    service = new ArrivalRetryService(trashStorage, repositoryService, settingService, runLock, spaceService) {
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
    };
    lenient().when(repositoryService.getCurrentRepository()).thenReturn(repository);
    lenient().when(repository.getConfiguration()).thenReturn(repositoryEntry);
    lenient().when(repositoryEntry.getName()).thenReturn("repository");
    lenient().when(repository.getSystemSession(WS)).thenReturn(session);
    lenient().when(trashStorage.getTrashHomePath()).thenReturn("/Trash");
    lenient().when(space.getSpaceId()).thenReturn(7L);
    lenient().when(guard.getDriveRoot(space)).thenReturn(DRIVE);
    lenient().when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(space);
    lenient().when(arrival.isKeptBySpace(any(), eq(space))).thenAnswer(invocation -> {
      Map<?, ?> list = invocation.getArgument(0);
      return list != null && list.containsKey(MANAGERS);
    });
    lenient().when(runLock.tryLock(ArrivalRetryService.LOCK_NAME)).thenReturn(heldLock);
    lenient().when(heldLock.check()).thenReturn(true);
    lenient().when(settingService.getSettingsByContextAndScope(Context.GLOBAL.getName(),
                                                               Context.GLOBAL.getId(),
                                                               ArrivalFailureRecorder.SCOPE.getName(),
                                                               ArrivalFailureRecorder.SCOPE.getId()))
             .thenAnswer(invocation -> {
               Map<String, SettingValue<?>> settings = new HashMap<>();
               store.keySet().forEach(key -> settings.put(key, SettingValue.create("{}")));
               return settings;
             });
    lenient().when(recorder.getRecords()).thenAnswer(invocation -> {
      Map<String, ArrivalFailureRecord> selection = new LinkedHashMap<>(store);
      store.putAll(recordedAfterSelection);
      return selection;
    });
    lenient().doAnswer(invocation -> store.remove(invocation.<String> getArgument(0))).when(recorder).remove(anyString());
    lenient().when(recorder.getRecords(anyString())).thenAnswer(invocation -> {
      Map<String, ArrivalFailureRecord> records = new LinkedHashMap<>();
      store.forEach((key, record) -> {
        if (record.nodeId().equals(invocation.getArgument(0))) {
          records.put(key, record);
        }
      });
      return records;
    });
  }

  /**
   * The startup plugin finds the service through the Kernel
   * (CommonsUtils#getService), to which the Kernel-Spring bridge exports only
   * an {@code @Service} class: with {@code @Component} instead, the context
   * starts and the job runs, but every startup with a failure recorded fails
   * the plugin, and the startup retry never runs. Kills that mutant.
   */
  @Test
  void testTheServiceIsExportedToTheKernelForTheStartupPlugin() {
    assertTrue(ArrivalRetryService.class.isAnnotationPresent(Service.class));
  }

  @Test
  void testWithNothingRecordedTheRunTakesNoLock() throws Exception {
    assertFalse(service.hasRecords());
    assertEquals(ArrivalRetryRunStatus.NOTHING_RECORDED, service.retry().status());
    verify(runLock, never()).tryLock(anyString());
  }

  @Test
  void testALockHeldByAnotherRunWritesNothing() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    when(runLock.tryLock(ArrivalRetryService.LOCK_NAME)).thenReturn(null);

    assertTrue(service.hasRecords());
    assertEquals(ArrivalRetryRunStatus.LOCK_HELD, service.retry().status());

    verify(recorder, never()).getRecords();
    verify(arrival, never()).handleNode(any());
  }

  @Test
  void testAnArrivalIsFoldedAndWrittenWhileItsListIsTheRecordedOneThenItsKeysRemoved() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, ARRIVED));

    assertEquals(ArrivalRetryRunStatus.COMPLETED, service.retry().status());

    NodeArrivalRequest request = request();
    assertEquals("n1", request.nodeId());
    assertEquals(space, request.space());
    assertEquals(List.of(NodeArrivalStep.arrival("folder", origin("n1"))), request.steps());
    assertEquals(DocumentArrival.SOURCE_RETRY, request.source());
    assertEquals(ARRIVED, request.startingList());
    assertTrue(request.guarded());
    assertEquals(ARRIVED, request.expectedList());
    verify(recorder).remove("n1:ARRIVAL:1");
    InOrder order = inOrder(heldLock);
    order.verify(heldLock).check();
    order.verify(heldLock).release();
  }

  @Test
  void testOnlyTheKeysReadAtTheNodesTurnAreRemoved() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenAnswer(invocation -> {
      // a failure recorded on the node while the retry handles it
      store.put("n1:ARRIVAL:2", arrival("n1", ARRIVED, "folder"));
      return outcome(NodeArrivalStatus.WRITTEN, ARRIVED);
    });

    service.retry();

    verify(recorder).remove("n1:ARRIVAL:1");
    verify(recorder, never()).remove("n1:ARRIVAL:2");
  }

  @Test
  void testAGoneNodeHasItsRecordsClearedWithNoWrite() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    when(session.getNodeByIdentifier("n1")).thenThrow(new ItemNotFoundException("gone"));

    assertTrue(service.retryNode("n1"));

    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  @Test
  void testANodeWhoseReadFailsKeepsItsRecordsAndTheRunGoesOn() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    record("n2:ARRIVAL:1", arrival("n2", ARRIVED, "folder"));
    when(session.getNodeByIdentifier("n1")).thenThrow(new RepositoryException("read failed"));
    node("n2", DRIVE, ARRIVED, "/Groups/spaces/team/doc2");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, ARRIVED));

    assertEquals(ArrivalRetryRunStatus.COMPLETED, service.retry().status());

    verify(recorder, never()).remove("n1:ARRIVAL:1");
    verify(recorder).remove("n2:ARRIVAL:1");
  }

  @Test
  void testRecordsThatCannotBeReadLeaveTheNodeAsItIs() throws Exception {
    when(recorder.getRecords("n1")).thenThrow(new IllegalStateException("store down"));

    assertFalse(service.retryNode("n1"));

    verify(session, never()).getNodeByIdentifier(anyString());
  }

  @Test
  void testARecordOfAnotherDriveIsClearedAndTheOthersFolded() throws Exception {
    record("n1:ARRIVAL:1", arrivalIn("n1", OTHER, CHANGED, "otherFolder"));
    record("n1:ARRIVAL:2", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, ARRIVED));

    assertTrue(service.retryNode("n1"));

    assertEquals(List.of(NodeArrivalStep.arrival("folder", origin("n1"))), request().steps());
    assertEquals(ARRIVED, request().startingList());
    verify(recorder).remove("n1:ARRIVAL:1");
    verify(recorder).remove("n1:ARRIVAL:2");
  }

  @Test
  void testANodeMovedOutOfEverySpaceHasItsRecordsCleared() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", null, ARRIVED, "/Users/john/doc");

    assertTrue(service.retryNode("n1"));

    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  /**
   * A record that names no drive is cleared, the node lying in a space or not:
   * the space it failed in is not known, and the list it would put back may be
   * another space's.
   */
  @Test
  void testARecordWithNoDriveIsCleared() throws Exception {
    record("n1:VERSION_RESTORE:1", ArrivalFailureRecord.versionRestore("n1", WS, null, BEFORE, null));
    node("n1", DRIVE, null, "/Groups/spaces/team/doc");

    assertTrue(service.retryNode("n1"));

    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:VERSION_RESTORE:1");
  }

  /**
   * A shortcut is read where it lies: its space is its own drive's, never its
   * target's, whatever the target is (another space, a personal drive, gone).
   */
  @Test
  void testARecordedShortcutIsHandledInTheSpaceOfTheDriveItLiesIn() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    ExtendedNode shortcut = node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/link");
    lenient().when(guard.getDocumentSpace(shortcut)).thenThrow(new ItemNotFoundException("target gone"));
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, ARRIVED));

    assertTrue(service.retryNode("n1"));

    assertEquals(space, request().space());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  @Test
  void testADriveWhoseSpaceIsGoneIsOutsideEverySpace() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(null);
    // as the guard does: the drive of no space is a NullPointerException
    lenient().when(guard.getDriveRoot(isNull())).thenThrow(new NullPointerException("space"));

    assertTrue(service.retryNode("n1"));

    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  @Test
  void testADriveWhoseGroupNamesAnotherSpacesDriveIsOutsideEverySpace() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    Space renamed = mock(Space.class);
    when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(renamed);
    when(guard.getDriveRoot(renamed)).thenReturn("/Groups/spaces/team2");

    assertTrue(service.retryNode("n1"));

    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  @Test
  void testInTheTrashOnlyVersionRestoreRecordsAreFolded() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    record("n1:VERSION_RESTORE:2", versionRestore("n1", BEFORE, BROUGHT));
    node("n1", DRIVE, BROUGHT, "/Trash/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, BROUGHT));

    assertTrue(service.retryNode("n1"));

    assertEquals(BEFORE, request().startingList());
    assertEquals(List.of(), request().steps());
    assertEquals(BROUGHT, request().expectedList());
    verify(recorder).remove("n1:ARRIVAL:1");
    verify(recorder).remove("n1:VERSION_RESTORE:2");
  }

  @Test
  void testInTheQuarantineArrivalRecordsAreCleared() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, TrashStorage.QUARANTINE_ROOT + "/doc");

    assertTrue(service.retryNode("n1"));

    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  @Test
  void testANodeWithNoListOfItsOwnAndOnlyArrivalsIsCleared() throws Exception {
    record("n1:RESTORE:1", restore("n1", ARRIVED, "landing", null));
    node("n1", DRIVE, null, "/Groups/spaces/team/doc");

    assertTrue(service.retryNode("n1"));

    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:RESTORE:1");
  }

  @Test
  void testANodeWithNoListOfItsOwnGetsItsVersionRestorePutBack() throws Exception {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", BEFORE, null));
    node("n1", DRIVE, null, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, null));

    assertTrue(service.retryNode("n1"));

    assertEquals(BEFORE, request().startingList());
    assertNull(request().expectedList());
  }

  @Test
  void testAChangedListWithAnArrivalRecordGetsTheCurrentListTestOnTheListRead() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, CHANGED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.CHANGED, CHANGED),
                                               outcome(NodeArrivalStatus.WRITTEN, CHANGED));

    assertTrue(service.retryNode("n1"));

    List<NodeArrivalRequest> requests = requests(2);
    assertNull(requests.get(1).startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("folder", origin("n1"))), requests.get(1).steps());
    assertTrue(requests.get(1).guarded());
    assertEquals(CHANGED, requests.get(1).expectedList());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  @Test
  void testAChangedListThatGivesTheManagersEveryRightReadsAsSaved() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, SAVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.CHANGED, SAVED),
                                               outcome(NodeArrivalStatus.WRITTEN, SAVED));

    assertTrue(service.retryNode("n1"));

    assertEquals(List.of(NodeArrivalStep.memberKeep()), requests(2).get(1).steps());
  }

  @Test
  void testAListThatKeepsChangingIsDecidedAgainUpToTheLimitThenStaysRecorded() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, CHANGED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.CHANGED, CHANGED));

    assertFalse(service.retryNode("n1"));

    verify(arrival, times(1 + DocumentArrivalHandler.MAX_ATTEMPTS)).handleNode(any());
    verify(recorder, never()).remove(anyString());
  }

  /**
   * The WARN names the node and the creator entry left on it, the only trace
   * of the window 480498 accepts. Kills its removal and the creator dropped.
   */
  @Test
  void testAChangedListOfVersionRestoresOnlyIsKeptAndItsRecordsCleared() throws Throwable {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", BEFORE, BROUGHT));
    node("n1", DRIVE, CHANGED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.CHANGED, CHANGED));

    List<ILoggingEvent> warnings = logged(ArrivalRetryService.class, Level.WARN, () -> assertTrue(service.retryNode("n1")));

    assertEquals(1, warnings.size());
    assertTrue(warnings.get(0).getFormattedMessage().contains("n1"));
    assertTrue(warnings.get(0).getFormattedMessage().contains("its creator john keeping an entry"));

    verify(arrival, times(1)).handleNode(any());
    verify(recorder).remove("n1:VERSION_RESTORE:1");
  }

  @Test
  void testAChangedListOfVersionRestoresOnlyWithNoCreatorEntryIsLoggedWithoutOne() throws Throwable {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", BEFORE, BROUGHT));
    node("n1", DRIVE, BEFORE, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.CHANGED, BEFORE));

    List<ILoggingEvent> warnings = logged(ArrivalRetryService.class, Level.WARN, () -> assertTrue(service.retryNode("n1")));

    assertEquals(1, warnings.size());
    assertTrue(warnings.get(0).getFormattedMessage().contains("n1"));
    assertFalse(warnings.get(0).getFormattedMessage().contains("john"));
  }

  @Test
  void testALastArrivalWithNoListGetsTheCurrentListTestOnTheNodesList() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", null, "folder"));
    node("n1", DRIVE, CHANGED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, CHANGED));

    assertTrue(service.retryNode("n1"));

    assertNull(request().startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("folder", origin("n1"))), request().steps());
    assertEquals(CHANGED, request().expectedList());
  }

  /**
   * The WARN, the only trace of a merge dropped for good, names the node and
   * the folder. Kills its removal.
   */
  @Test
  void testAFolderThatLeftTheDriveRemovesTheCreatorsEntryAloneThenClears() throws Throwable {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.FOLDER_OUTSIDE, ARRIVED),
                                               outcome(NodeArrivalStatus.WRITTEN, ARRIVED));

    List<ILoggingEvent> warnings = logged(ArrivalRetryService.class, Level.WARN, () -> assertTrue(service.retryNode("n1")));

    assertEquals(1, warnings.size());
    assertTrue(warnings.get(0).getFormattedMessage().contains("n1"));
    assertTrue(warnings.get(0).getFormattedMessage().contains("[folder]"));

    NodeArrivalRequest removal = requests(2).get(1);
    assertEquals(List.of(NodeArrivalStep.removal()), removal.steps());
    assertEquals(ARRIVED, removal.startingList());
    assertEquals(ARRIVED, removal.expectedList());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  /**
   * A version restore folded after an arrival whose folder left the drive:
   * the fold is written with the merge replaced by the removal, from the list
   * it starts from, so the list from before the version restore is put back,
   * never the brought-back one with its creator's entry removed. Kills a
   * removal applied to the current list.
   */
  @Test
  void testAFolderThatLeftTheDriveStillPutsBackTheListFromBeforeAVersionRestore() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    record("n1:VERSION_RESTORE:2", versionRestore("n1", ARRIVED, BROUGHT));
    node("n1", DRIVE, BROUGHT, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.FOLDER_OUTSIDE, BROUGHT),
                                               outcome(NodeArrivalStatus.WRITTEN, BROUGHT));

    assertTrue(service.retryNode("n1"));

    NodeArrivalRequest removal = requests(2).get(1);
    assertEquals(ARRIVED, removal.startingList());
    assertEquals(List.of(NodeArrivalStep.removal()), removal.steps());
    assertEquals(BROUGHT, removal.expectedList());
    verify(recorder).remove("n1:ARRIVAL:1");
    verify(recorder).remove("n1:VERSION_RESTORE:2");
  }

  @Test
  void testAFolderThatLeftTheDriveAndAListChangedSinceGetTheRemovalOnTheCurrentList() throws Throwable {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.FOLDER_OUTSIDE, ARRIVED),
                                               outcome(NodeArrivalStatus.CHANGED, CHANGED),
                                               outcome(NodeArrivalStatus.WRITTEN, CHANGED));

    List<ILoggingEvent> warnings = logged(ArrivalRetryService.class, Level.WARN, () -> assertTrue(service.retryNode("n1")));

    assertEquals(1, warnings.size());
    assertTrue(warnings.get(0).getFormattedMessage().contains("n1"));
    assertTrue(warnings.get(0).getFormattedMessage().contains("[folder]"));

    NodeArrivalRequest removal = requests(3).get(2);
    assertNull(removal.startingList());
    assertEquals(List.of(NodeArrivalStep.removal()), removal.steps());
    assertEquals(CHANGED, removal.expectedList());
  }

  /**
   * The current-list test, a last arrival with no list, finds its folder gone:
   * the creator's entry is removed alone on the current list. Kills a
   * FOLDER_OUTSIDE that clears the records with nothing written.
   */
  @Test
  void testTheCurrentListTestWhoseFolderLeftTheDriveRemovesTheCreatorsEntryAlone() throws Throwable {
    record("n1:ARRIVAL:1", arrival("n1", null, "folder"));
    node("n1", DRIVE, CHANGED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.FOLDER_OUTSIDE, CHANGED),
                                               outcome(NodeArrivalStatus.WRITTEN, CHANGED));

    List<ILoggingEvent> warnings = logged(ArrivalRetryService.class, Level.WARN, () -> assertTrue(service.retryNode("n1")));

    assertEquals(1, warnings.size());
    assertTrue(warnings.get(0).getFormattedMessage().contains("n1"));
    assertTrue(warnings.get(0).getFormattedMessage().contains("[folder]"));

    NodeArrivalRequest removal = requests(2).get(1);
    assertEquals(List.of(NodeArrivalStep.removal()), removal.steps());
    assertNull(removal.startingList());
    assertEquals(CHANGED, removal.expectedList());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  /**
   * A node whose records hold a restore from the trash or the quarantine is
   * decided on the access it keeps for that restore in each request of its
   * turn, the fold without merges that a folder gone from the drive leads to
   * included; a node whose records hold an arrival alone is not (EXO-95007).
   * Mutants: the flag never set; set whatever the records; dropped from the
   * fold without merges.
   */
  @Test
  void testARestoredNodeIsDecidedOnTheAccessItKeepsForTheRestoreInEachRequestOfItsTurn() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", null));
    record("m:ARRIVAL:1", arrival("m", ARRIVED, "folder"));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/a");
    node("m", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    int[] calls = new int[1];
    doAnswer(invocation -> {
      NodeArrivalRequest request = invocation.getArgument(0);
      if (request.nodeId().equals("a") && calls[0]++ == 0) {
        return outcome(NodeArrivalStatus.FOLDER_OUTSIDE, ARRIVED);
      }
      return outcome(NodeArrivalStatus.WRITTEN, request.expectedList());
    }).when(arrival).handleNode(any());

    service.retry();

    List<NodeArrivalRequest> requests = requests(3);
    List<NodeArrivalRequest> restored = requests.stream().filter(request -> request.nodeId().equals("a")).toList();
    assertEquals(2, restored.size());
    assertEquals(NodeArrivalStep.arrival("landing", RESTORER), restored.get(0).steps().get(0));
    assertTrue(restored.get(0).keptAccessCounts());
    assertEquals(List.of(NodeArrivalStep.removal()), restored.get(1).steps());
    assertTrue(restored.get(1).keptAccessCounts());
    assertFalse(requests.stream().filter(request -> request.nodeId().equals("m")).findFirst().orElseThrow().keptAccessCounts());
  }

  /**
   * The folder found outside is the nearer kept ancestor the turn placed, not
   * the folder the record names: the WARN names the one the request merged.
   * Kills a WARN naming the record's folder.
   */
  @Test
  void testTheFolderOutsideWarningNamesTheFolderAsTheTurnPlacedIt() throws Throwable {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", null));
    record("f:RESTORE:1", restore("f", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("f", DRIVE, SAVED, "/Groups/spaces/team/landing/f");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f/a");
    int[] calls = new int[1];
    doAnswer(invocation -> {
      NodeArrivalRequest request = invocation.getArgument(0);
      if (request.nodeId().equals("a") && calls[0]++ == 0) {
        return outcome(NodeArrivalStatus.FOLDER_OUTSIDE, ARRIVED);
      }
      return outcome(NodeArrivalStatus.WRITTEN, request.expectedList());
    }).when(arrival).handleNode(any());

    List<ILoggingEvent> warnings = logged(ArrivalRetryService.class, Level.WARN, () -> service.retry());

    assertEquals(1, warnings.size());
    assertTrue(warnings.get(0).getFormattedMessage().contains("[f]"));
    assertFalse(warnings.get(0).getFormattedMessage().contains("landing"));
  }

  /**
   * A removal alone on a list changed since that keeps finding it changed, up
   * to the limit, keeps the records. Kills a last CHANGED read as done.
   */
  @Test
  void testARemovalAloneWhoseListKeepsChangingKeepsTheRecords() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.FOLDER_OUTSIDE, ARRIVED),
                                               outcome(NodeArrivalStatus.CHANGED, CHANGED));

    assertFalse(service.retryNode("n1"));

    verify(arrival, times(2 + DocumentArrivalHandler.MAX_ATTEMPTS)).handleNode(any());
    verify(recorder, never()).remove(anyString());
  }

  /**
   * A removal alone that finds the list changed decides again on the list it
   * read. Kills the retry disabled.
   */
  @Test
  void testARemovalAloneThatFindsTheListChangedIsDecidedAgainOnTheListRead() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.FOLDER_OUTSIDE, ARRIVED),
                                               outcome(NodeArrivalStatus.CHANGED, CHANGED),
                                               outcome(NodeArrivalStatus.CHANGED, SAVED),
                                               outcome(NodeArrivalStatus.WRITTEN, SAVED));

    assertTrue(service.retryNode("n1"));

    NodeArrivalRequest last = requests(4).get(3);
    assertEquals(List.of(NodeArrivalStep.removal()), last.steps());
    assertEquals(SAVED, last.expectedList());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  /**
   * A removal alone whose node lost its own list in between: nothing to
   * remove, the records cleared. Kills the no-list branch answering false.
   */
  @Test
  void testARemovalAloneOnANodeThatLostItsOwnListIsDone() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.FOLDER_OUTSIDE, ARRIVED),
                                               outcome(NodeArrivalStatus.CHANGED, null));

    assertTrue(service.retryNode("n1"));

    verify(arrival, times(2)).handleNode(any());
    verify(recorder).remove("n1:ARRIVAL:1");
  }

  /**
   * A removal alone that fails after a changed list keeps the records. Kills a
   * removal failure read as done.
   */
  @Test
  void testARemovalAloneThatFailsAfterAChangedListKeepsTheRecords() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.FOLDER_OUTSIDE, ARRIVED),
                                               outcome(NodeArrivalStatus.CHANGED, CHANGED),
                                               outcome(NodeArrivalStatus.FAILED, CHANGED));

    assertFalse(service.retryNode("n1"));

    verify(arrival, times(3)).handleNode(any());
    verify(recorder, never()).remove(anyString());
  }

  @Test
  void testAFolderThatLeftTheDriveAndARemovalThatFailsKeepTheRecords() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.FOLDER_OUTSIDE, ARRIVED),
                                               outcome(NodeArrivalStatus.FAILED, ARRIVED));

    assertFalse(service.retryNode("n1"));

    verify(recorder, never()).remove(anyString());
  }

  /**
   * A node that fails again stays recorded and is logged at ERROR with its id
   * (55581). Kills the ERROR removed.
   */
  @Test
  void testAFailedWriteKeepsTheRecordsButClearsThoseOfAnotherDrive() throws Throwable {
    record("n1:ARRIVAL:1", arrivalIn("n1", OTHER, CHANGED, "otherFolder"));
    record("n1:ARRIVAL:2", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.FAILED, ARRIVED));

    List<ILoggingEvent> errors = logged(ArrivalRetryService.class, Level.ERROR, () -> assertFalse(service.retryNode("n1")));

    assertEquals(1, errors.size());
    assertTrue(errors.get(0).getFormattedMessage().contains("n1"));

    verify(recorder).remove("n1:ARRIVAL:1");
    verify(recorder, never()).remove("n1:ARRIVAL:2");
  }

  @Test
  void testAVersionRestoreOfADocumentThatReadItsParentsListTakesItsOwnListAway() throws Exception {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, BROUGHT));
    ExtendedNode node = node("n1", DRIVE, BROUGHT, "/Groups/spaces/team/doc");

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      assertTrue(service.retryNode("n1"));
      audit.verify(() -> SpaceSecurityAudit.creatorAccessRemoved(7L, "n1", "john", DocumentArrival.SOURCE_RETRY));
    }

    verify(guard).restoreAccessList(node, null);
    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:VERSION_RESTORE:1");
  }

  @Test
  void testTwoVersionRestoresWhoseFirstHadNoListOfItsOwnTakeItAwayFromTheLastBroughtBack() throws Exception {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, BROUGHT));
    record("n1:VERSION_RESTORE:2", versionRestore("n1", BROUGHT, CHANGED));
    ExtendedNode node = node("n1", DRIVE, CHANGED, "/Groups/spaces/team/doc");

    assertTrue(service.retryNode("n1"));

    verify(guard).restoreAccessList(node, null);
    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:VERSION_RESTORE:1");
    verify(recorder).remove("n1:VERSION_RESTORE:2");
  }

  @Test
  void testAVersionRestoreWithNoBeforeThenAnArrivalTakeTheOwnListAway() throws Exception {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, ARRIVED));
    record("n1:ARRIVAL:2", arrival("n1", ARRIVED, "folder"));
    ExtendedNode node = node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc");

    assertTrue(service.retryNode("n1"));

    verify(guard).restoreAccessList(node, null);
    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:ARRIVAL:2");
  }

  @Test
  void testAnArrivalWithNoListThenAVersionRestoreWithNoBeforeTakeTheOwnListAway() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", null, "folder"));
    record("n1:VERSION_RESTORE:2", versionRestore("n1", null, BROUGHT));
    ExtendedNode node = node("n1", DRIVE, BROUGHT, "/Groups/spaces/team/doc");

    assertTrue(service.retryNode("n1"));

    verify(guard).restoreAccessList(node, null);
    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:ARRIVAL:1");
    verify(recorder).remove("n1:VERSION_RESTORE:2");
  }

  @Test
  void testAVersionRestoreWithNoBeforeThenAnArrivalOnAChangedListGetTheCurrentListTest() throws Exception {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, ARRIVED));
    record("n1:ARRIVAL:2", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, CHANGED, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, CHANGED));

    assertTrue(service.retryNode("n1"));

    verify(guard, never()).restoreAccessList(any(), any());
    assertEquals(List.of(NodeArrivalStep.arrival("folder", origin("n1"))), request().steps());
    assertEquals(CHANGED, request().expectedList());
    verify(recorder).remove("n1:ARRIVAL:2");
  }

  /**
   * A brought-back list that does not name the creator is taken away with no
   * CREATOR_ACCESS_REMOVED line. Kills the audit logged whatever the list.
   */
  @Test
  void testTakingAwayAListWithoutTheCreatorLogsNoRemoval() throws Exception {
    Map<String, List<String>> others = Map.of("mary", List.of("read"));
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, others));
    ExtendedNode node = node("n1", DRIVE, others, "/Groups/spaces/team/doc");

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      assertTrue(service.retryNode("n1"));
      audit.verify(() -> SpaceSecurityAudit.creatorAccessRemoved(anyLong(),
                                                                 nullable(String.class),
                                                                 nullable(String.class),
                                                                 nullable(String.class)),
                   never());
    }

    verify(guard).restoreAccessList(node, null);
    verify(recorder).remove("n1:VERSION_RESTORE:1");
  }

  /**
   * A version restore of a document with no list of its own whose list could
   * not be read once its put-back failed (both lists recorded null, the second
   * read literally as no list of its own): nothing to take away, no audit, the
   * record cleared. Kills the null check dropped, whose exception would keep
   * the node recorded for good.
   */
  @Test
  void testAVersionRestoreThatLeftNoListOfItsOwnIsClearedWithNoAudit() throws Exception {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, null));
    node("n1", DRIVE, null, "/Groups/spaces/team/doc");

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      assertTrue(service.retryNode("n1"));
      audit.verify(() -> SpaceSecurityAudit.creatorAccessRemoved(anyLong(),
                                                                 nullable(String.class),
                                                                 nullable(String.class),
                                                                 nullable(String.class)),
                   never());
    }

    verify(recorder).remove("n1:VERSION_RESTORE:1");
  }

  /**
   * A node whose own list a run already took away, its keys left: the drop
   * finds no list and the current-list test has nothing to retry. Kills the
   * no-list branch of the current-list test answering false.
   */
  @Test
  void testADropAlreadyDoneBeforeAnArrivalIsClearedWithNoWrite() throws Exception {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, ARRIVED));
    record("n1:ARRIVAL:2", arrival("n1", ARRIVED, "folder"));
    node("n1", DRIVE, null, "/Groups/spaces/team/doc");

    assertTrue(service.retryNode("n1"));

    verify(arrival, never()).handleNode(any());
    verify(guard, never()).restoreAccessList(any(), any());
    verify(recorder).remove("n1:VERSION_RESTORE:1");
    verify(recorder).remove("n1:ARRIVAL:2");
  }

  /**
   * Version restores only, the own list already taken away: kept as it is,
   * logged without a creator entry. Kills the null check dropped from the
   * WARN's guard.
   */
  @Test
  void testADropAlreadyDoneOfVersionRestoresOnlyIsLoggedWithoutACreatorEntry() throws Throwable {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, BROUGHT));
    node("n1", DRIVE, null, "/Groups/spaces/team/doc");

    List<ILoggingEvent> warnings = logged(ArrivalRetryService.class, Level.WARN, () -> assertTrue(service.retryNode("n1")));

    assertEquals(1, warnings.size());
    assertTrue(warnings.get(0).getFormattedMessage().contains("n1"));
    assertFalse(warnings.get(0).getFormattedMessage().contains("john"));
    verify(guard, never()).restoreAccessList(any(), any());
    verify(recorder).remove("n1:VERSION_RESTORE:1");
  }

  @Test
  void testTakingTheOwnListAwayWaitsForTheBroughtBackList() throws Exception {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, BROUGHT));
    ExtendedNode node = node("n1", DRIVE, CHANGED, "/Groups/spaces/team/doc");

    assertTrue(service.retryNode("n1"));

    verify(guard, never()).restoreAccessList(any(), any());
    verify(recorder).remove("n1:VERSION_RESTORE:1");
    verify(guard, times(2)).getAccessList(node);
  }

  @Test
  void testTakingTheOwnListAwayThatFailsKeepsTheRecord() throws Exception {
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, BROUGHT));
    ExtendedNode node = node("n1", DRIVE, BROUGHT, "/Groups/spaces/team/doc");
    doThrow(new RepositoryException("save refused")).when(guard).restoreAccessList(node, null);

    assertFalse(service.retryNode("n1"));

    verify(recorder, never()).remove(anyString());
  }

  @Test
  void testARestoredNodeWhoseKeptAncestorFailsAgainLosesItsCreatorsEntryAndOnlyItsMergeWaits() throws Exception {
    // "a" sorts before "b" by id, but "a" takes the entries of "b", its kept ancestor
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", "b"));
    record("b:RESTORE:1", restore("b", SAVED, "landing", null));
    node("b", DRIVE, SAVED, "/Groups/spaces/team/folder");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/folder/doc");
    handleNodeAnswers(Map.of("b", NodeArrivalStatus.FAILED, "a", NodeArrivalStatus.WRITTEN));

    assertEquals(new ArrivalRetryRun(ArrivalRetryRunStatus.COMPLETED, 0, 2, 0), service.retry());

    List<NodeArrivalRequest> requests = requests(2);
    assertEquals("b", requests.get(0).nodeId());
    assertEquals("a", requests.get(1).nodeId());
    assertEquals(List.of(NodeArrivalStep.removal()), requests.get(1).steps());
    assertEquals(ARRIVED, requests.get(1).startingList());
    assertEquals(ARRIVED, requests.get(1).expectedList());
    verify(recorder, never()).remove(anyString());
  }

  @Test
  void testARestoredNodeWhoseKeptAncestorIsHandledFirstTakesItsEntries() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", "b"));
    record("b:RESTORE:1", restore("b", SAVED, "landing", null));
    node("b", DRIVE, SAVED, "/Groups/spaces/team/folder");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/folder/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, SAVED));

    service.retry();

    List<NodeArrivalRequest> requests = requests(2);
    assertEquals("b", requests.get(0).nodeId());
    assertEquals("a", requests.get(1).nodeId());
    assertEquals(List.of(NodeArrivalStep.arrival("b", RESTORER)), requests.get(1).steps());
    verify(recorder).remove("a:RESTORE:1");
    verify(recorder).remove("b:RESTORE:1");
  }

  @Test
  void testANodeTheSpaceKeepsUnderAFailingKeptAncestorIsHandledAtOnce() throws Exception {
    record("a:RESTORE:1", restore("a", SAVED, "landing", "b"));
    record("b:RESTORE:1", restore("b", SAVED, "landing", null));
    node("b", DRIVE, SAVED, "/Groups/spaces/team/folder");
    node("a", DRIVE, SAVED, "/Groups/spaces/team/folder/doc");
    handleNodeAnswers(Map.of("b", NodeArrivalStatus.FAILED, "a", NodeArrivalStatus.WRITTEN));

    service.retry();

    assertEquals(List.of(NodeArrivalStep.memberKeep()), requests(2).get(1).steps());
    verify(recorder).remove("a:RESTORE:1");
    verify(recorder, never()).remove("b:RESTORE:1");
  }

  @Test
  void testAMovedNodeWhoseDestinationFolderIsRecordedAndFailingIsHandledAtOnce() throws Exception {
    // "b" sorts first and fails; "z" was moved into it: the order of a move's records does not matter
    record("b:ARRIVAL:1", arrival("b", ARRIVED, "folder"));
    record("z:ARRIVAL:1", arrival("z", ARRIVED, "b"));
    node("z", DRIVE, ARRIVED, "/Groups/spaces/team/folder/doc");
    node("b", DRIVE, ARRIVED, "/Groups/spaces/team/folder");
    handleNodeAnswers(Map.of("b", NodeArrivalStatus.FAILED, "z", NodeArrivalStatus.WRITTEN));

    service.retry();

    List<NodeArrivalRequest> requests = requests(2);
    assertEquals("b", requests.get(0).nodeId());
    assertEquals("z", requests.get(1).nodeId());
    assertEquals(List.of(NodeArrivalStep.arrival("b", origin("z"))), requests.get(1).steps());
    verify(recorder).remove("z:ARRIVAL:1");
    verify(recorder, never()).remove("b:ARRIVAL:1");
  }

  @Test
  void testTheCurrentListTestDefersTheMergeOfAKeptAncestorStillRecorded() throws Exception {
    record("a:RESTORE:1", restore("a", null, "landing", "b"));
    record("b:RESTORE:1", restore("b", SAVED, "landing", null));
    node("b", DRIVE, SAVED, "/Groups/spaces/team/folder");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/folder/doc");
    handleNodeAnswers(Map.of("b", NodeArrivalStatus.FAILED, "a", NodeArrivalStatus.WRITTEN));

    service.retry();

    NodeArrivalRequest request = requests(2).get(1);
    assertNull(request.startingList());
    assertEquals(List.of(NodeArrivalStep.removal()), request.steps());
    assertEquals(ARRIVED, request.expectedList());
    verify(recorder, never()).remove(anyString());
  }

  @Test
  void testAKeptAncestorRecordedAfterTheSelectionDefersTheMerge() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", "b"));
    recordedAfterSelection.put("b:RESTORE:1", restore("b", SAVED, "landing", null));
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/folder/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, ARRIVED));

    service.retry();

    assertEquals(List.of(NodeArrivalStep.removal()), request().steps());
    verify(recorder, never()).remove(anyString());
  }

  @Test
  void testAKeptAncestorWhoseRecordsCannotBeQueriedDefersTheMerge() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", "b"));
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/folder/doc");
    when(recorder.getRecords("b")).thenThrow(new IllegalStateException("store down"));
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, ARRIVED));

    service.retry();

    assertEquals(List.of(NodeArrivalStep.removal()), request().steps());
    verify(recorder, never()).remove(anyString());
  }

  @Test
  void testADeferredNodeThatIsGoneAtItsWriteHasItsRecordsCleared() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", "b"));
    recordedAfterSelection.put("b:RESTORE:1", restore("b", SAVED, "landing", null));
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/folder/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.GONE, null));

    service.retry();

    verify(recorder).remove("a:RESTORE:1");
  }

  @Test
  void testARecordNamingItsOwnNodeAsKeptAncestorDefersNothing() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", "a"));
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/folder/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, ARRIVED));

    service.retry();

    assertEquals(List.of(NodeArrivalStep.arrival("a", RESTORER)), request().steps());
    verify(recorder).remove("a:RESTORE:1");
  }

  /**
   * An ancestor the restore could not decide (its read failed): the node
   * below it, whose record names only the landing folder, waits on it.
   */
  @Test
  void testAnUndecidedAncestorThatFailsAgainDefersTheMergeOfTheNodeBelowIt() throws Exception {
    restoredUnderUndecidedAncestor(NodeArrivalStatus.FAILED, SAVED);

    service.retry();

    List<NodeArrivalRequest> requests = requests(2);
    assertEquals("f", requests.get(0).nodeId());
    assertEquals("a", requests.get(1).nodeId());
    assertEquals(List.of(NodeArrivalStep.removal()), requests.get(1).steps());
    verify(recorder, never()).remove(anyString());
  }

  /**
   * Paths are compared by segment: a sibling folder whose path is a prefix of
   * the node's folder ("f" beside "f2") is no ancestor, and gives no entries.
   * Kills a prefix comparison.
   */
  @Test
  void testAnUndecidedSiblingWhosePathIsAPrefixIsNoAncestor() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", null));
    record("f:RESTORE:1", restore("f", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("f", DRIVE, SAVED, "/Groups/spaces/team/landing/f");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f2/a");
    handleNodeAnswers(Map.of("f", NodeArrivalStatus.WRITTEN, "a", NodeArrivalStatus.WRITTEN));

    service.retry();

    NodeArrivalRequest request = requests(2).stream().filter(sent -> sent.nodeId().equals("a")).findFirst().orElseThrow();
    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), request.steps());
    verify(recorder).remove("a:RESTORE:1");
  }

  @Test
  void testAnUndecidedAncestorFoundKeptGivesTheNodeBelowItItsEntries() throws Exception {
    restoredUnderUndecidedAncestor(NodeArrivalStatus.WRITTEN, SAVED);

    ArrivalRetryRun run = service.retry();

    List<NodeArrivalRequest> requests = requests(2);
    assertEquals(List.of(NodeArrivalStep.memberKeep()), requests.get(0).steps());
    assertEquals(List.of(NodeArrivalStep.arrival("f", RESTORER)), requests.get(1).steps());
    verify(recorder).remove("a:RESTORE:1");
    assertEquals(new ArrivalRetryRun(ArrivalRetryRunStatus.COMPLETED, 2, 0, 0), run);
  }

  /**
   * A folder restored into the space whose restore could not decide it, and
   * a node below it whose two failures name the folder the restore landed
   * in: its restore's, then its arrival's, the folder having been moved out
   * of the drive and back since. Once the folder is found kept, both merges
   * take its entries instead, the arrival's still for the user who moved the
   * node, from where it came. Mutant: the placed merge rebuilt without its
   * origin (ArrivalRetryService#place), which merges whoever moved the node.
   */
  @Test
  void testAnArrivalsMergePlacedOnAKeptAncestorKeepsItsOrigin() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", null));
    record("a:ARRIVAL:2", arrival("a", ARRIVED, "landing"));
    record("f:RESTORE:1", restore("f", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("f", DRIVE, SAVED, "/Groups/spaces/team/landing/f");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f/a");
    handleNodeAnswers(Map.of("f", NodeArrivalStatus.WRITTEN, "a", NodeArrivalStatus.WRITTEN));

    service.retry();

    List<NodeArrivalRequest> requests = requests(2);
    assertEquals("a", requests.get(1).nodeId());
    assertEquals(List.of(NodeArrivalStep.arrival("f", RESTORER), NodeArrivalStep.arrival("f", origin("a"))), requests.get(1).steps());
    verify(recorder).remove("a:ARRIVAL:2");
  }

  @Test
  void testAnUndecidedAncestorFoundArrivingLeavesTheNodeBelowItItsRecordsFolder() throws Exception {
    restoredUnderUndecidedAncestor(NodeArrivalStatus.WRITTEN, ARRIVED);

    service.retry();

    List<NodeArrivalRequest> requests = requests(2);
    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), requests.get(0).steps());
    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), requests.get(1).steps());
    verify(recorder).remove("a:RESTORE:1");
  }

  @Test
  void testTheNearestUndecidedAncestorFoundKeptGivesItsEntriesWhateverAFartherOneDoes() throws Exception {
    twoUndecidedAncestors(NodeArrivalStatus.FAILED, SAVED, NodeArrivalStatus.WRITTEN, SAVED);

    service.retry();

    assertEquals(List.of(NodeArrivalStep.arrival("f2", RESTORER)), requests(3).get(2).steps());
    verify(recorder).remove("a:RESTORE:1");
  }

  @Test
  void testAnUndecidedAncestorFoundArrivingIsPassedForAFartherOneFoundKept() throws Exception {
    twoUndecidedAncestors(NodeArrivalStatus.WRITTEN, SAVED, NodeArrivalStatus.WRITTEN, ARRIVED);

    service.retry();

    assertEquals(List.of(NodeArrivalStep.arrival("f1", RESTORER)), requests(3).get(2).steps());
  }

  @Test
  void testADecidedArrivingAncestorThatFailsAgainIsNotWaitedOn() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", null));
    record("e:RESTORE:1", restore("e", ARRIVED, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("e", DRIVE, ARRIVED, "/Groups/spaces/team/landing/e");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/e/a");
    handleNodeAnswers(Map.of("e", NodeArrivalStatus.FAILED, "a", NodeArrivalStatus.WRITTEN));

    service.retry();

    NodeArrivalRequest request = requests(2).stream().filter(sent -> sent.nodeId().equals("a")).findFirst().orElseThrow();
    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), request.steps());
    verify(recorder).remove("a:RESTORE:1");
  }

  @Test
  void testAnUndecidedAncestorWhosePathFailsAtTheSelectionIsHandledFirstAndPlacedAtItsTurn() throws Exception {
    restoredUnderUndecidedAncestor(NodeArrivalStatus.WRITTEN, SAVED);
    ExtendedNode ancestor = (ExtendedNode) session.getNodeByIdentifier("f");
    when(session.getNodeByIdentifier("f")).thenThrow(new RepositoryException("read failed")).thenReturn(ancestor);

    service.retry();

    List<NodeArrivalRequest> requests = requests(2);
    assertEquals("f", requests.get(0).nodeId());
    assertEquals(List.of(NodeArrivalStep.arrival("f", RESTORER)), requests.get(1).steps());
  }

  @Test
  void testAnUndecidedNodeOfTheSameRestoreThatCannotBeReadDefersTheMerge() throws Exception {
    restoredUnderUndecidedAncestor(NodeArrivalStatus.WRITTEN, SAVED);
    when(session.getNodeByIdentifier("f")).thenThrow(new RepositoryException("read failed"));

    service.retry();

    assertEquals(List.of(NodeArrivalStep.removal()), request().steps());
    verify(recorder, never()).remove(anyString());
  }

  @Test
  void testAnUnplacedUndecidedNodeGoneAtItsTurnIsNotWaitedOn() throws Exception {
    restoredUnderUndecidedAncestor(NodeArrivalStatus.WRITTEN, SAVED);
    when(session.getNodeByIdentifier("f")).thenThrow(new RepositoryException("read failed"))
                                          .thenThrow(new ItemNotFoundException("gone"));

    service.retry();

    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), request().steps());
    verify(recorder).remove("f:RESTORE:1");
    verify(recorder).remove("a:RESTORE:1");
  }

  /**
   * The kept ancestor the record names is gone: the merge is left to the
   * helper, which finds the folder outside the drive, never to an undecided
   * node above the restored node.
   */
  @Test
  void testAGoneRecordFolderIsNotReplacedByAnUndecidedNodeFoundKept() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", "k"));
    record("f:RESTORE:1", restore("f", null, "landing", null));
    node("f", DRIVE, SAVED, "/Groups/spaces/team/landing/f");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f/a");
    when(session.getNodeByIdentifier("k")).thenThrow(new ItemNotFoundException("gone"));
    handleNodeAnswers(Map.of("f", NodeArrivalStatus.WRITTEN, "a", NodeArrivalStatus.WRITTEN));

    service.retry();

    assertEquals(List.of(NodeArrivalStep.arrival("k", RESTORER)), requests(2).get(1).steps());
  }

  @Test
  void testTwoUnplacedUndecidedNodesOfOneRestorePlaceEachOtherAtTheirTurn() throws Exception {
    record("f1:RESTORE:1", restore("f1", null, "landing", null));
    record("f2:RESTORE:1", restore("f2", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    ExtendedNode first = node("f1", DRIVE, SAVED, "/Groups/spaces/team/landing/f1");
    ExtendedNode second = node("f2", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f1/f2");
    when(session.getNodeByIdentifier("f1")).thenThrow(new RepositoryException("read failed")).thenReturn(first);
    when(session.getNodeByIdentifier("f2")).thenThrow(new RepositoryException("read failed")).thenReturn(second);
    when(arrival.handleNode(any())).thenAnswer(invocation -> outcome(NodeArrivalStatus.WRITTEN,
                                                                     invocation.<NodeArrivalRequest> getArgument(0).expectedList()));

    service.retry();

    List<NodeArrivalRequest> requests = requests(2);
    assertEquals("f1", requests.get(0).nodeId());
    assertEquals(List.of(NodeArrivalStep.memberKeep()), requests.get(0).steps());
    assertEquals(List.of(NodeArrivalStep.arrival("f1", RESTORER)), requests.get(1).steps());
    verify(recorder).remove("f1:RESTORE:1");
    verify(recorder).remove("f2:RESTORE:1");
  }

  /**
   * The upper unplaced node, arriving, reads the lower one's path again at its
   * turn and finds it below itself: its merge does not wait on it.
   */
  @Test
  void testAnUnplacedNodeWhosePathReadsAgainBelowTheNodeIsNotWaitedOn() throws Exception {
    record("f1:RESTORE:1", restore("f1", null, "landing", null));
    record("f2:RESTORE:1", restore("f2", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    ExtendedNode upper = node("f1", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f1");
    ExtendedNode lower = node("f2", DRIVE, SAVED, "/Groups/spaces/team/landing/f1/f2");
    when(session.getNodeByIdentifier("f1")).thenThrow(new RepositoryException("read failed")).thenReturn(upper);
    when(session.getNodeByIdentifier("f2")).thenThrow(new RepositoryException("read failed")).thenReturn(lower);
    when(arrival.handleNode(any())).thenAnswer(invocation -> outcome(NodeArrivalStatus.WRITTEN,
                                                                     invocation.<NodeArrivalRequest> getArgument(0).expectedList()));

    service.retry();

    List<NodeArrivalRequest> requests = requests(2);
    assertEquals("f1", requests.get(0).nodeId());
    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), requests.get(0).steps());
    verify(recorder).remove("f1:RESTORE:1");
    verify(recorder).remove("f2:RESTORE:1");
  }

  /**
   * The lower node comes first and its merge waits on the upper one, still
   * recorded; once the upper one is handled and found kept, the run tries the
   * lower one again, which takes its entries.
   */
  @Test
  void testADeferredNodeIsTriedAgainInTheRunOnceItsAncestorIsHandled() throws Exception {
    record("f1:RESTORE:1", restore("f1", null, "landing", null));
    record("f2:RESTORE:1", restore("f2", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    ExtendedNode upper = node("f2", DRIVE, SAVED, "/Groups/spaces/team/landing/f2");
    ExtendedNode lower = node("f1", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f2/f1");
    when(session.getNodeByIdentifier("f1")).thenThrow(new RepositoryException("read failed")).thenReturn(lower);
    when(session.getNodeByIdentifier("f2")).thenThrow(new RepositoryException("read failed")).thenReturn(upper);
    when(arrival.handleNode(any())).thenAnswer(invocation -> outcome(NodeArrivalStatus.WRITTEN,
                                                                     invocation.<NodeArrivalRequest> getArgument(0).expectedList()));

    ArrivalRetryRun run = service.retry();

    List<NodeArrivalRequest> requests = requests(3);
    assertEquals("f1", requests.get(0).nodeId());
    assertEquals(List.of(NodeArrivalStep.removal()), requests.get(0).steps());
    assertEquals("f2", requests.get(1).nodeId());
    assertEquals("f1", requests.get(2).nodeId());
    assertEquals(List.of(NodeArrivalStep.arrival("f2", RESTORER)), requests.get(2).steps());
    verify(recorder).remove("f1:RESTORE:1");
    verify(recorder).remove("f2:RESTORE:1");
    assertEquals(new ArrivalRetryRun(ArrivalRetryRunStatus.COMPLETED, 2, 0, 0), run);
  }

  @Test
  void testARunThatLosesItsLockAfterDeferringANodeCountsItLeftRecorded() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", "b"));
    record("b:RESTORE:1", restore("b", SAVED, "landing", null));
    record("n9:ARRIVAL:1", arrival("n9", ARRIVED, "folder"));
    node("b", DRIVE, SAVED, "/Groups/spaces/team/folder");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/folder/doc");
    when(heldLock.check()).thenReturn(true, true, false);
    handleNodeAnswers(Map.of("b", NodeArrivalStatus.FAILED, "a", NodeArrivalStatus.WRITTEN));

    assertEquals(new ArrivalRetryRun(ArrivalRetryRunStatus.LOCK_LOST, 0, 2, 1), service.retry());
  }

  @Test
  void testARunThatLosesItsLockWhileTryingADeferredNodeAgainStops() throws Exception {
    record("f1:RESTORE:1", restore("f1", null, "landing", null));
    record("f2:RESTORE:1", restore("f2", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    ExtendedNode upper = node("f2", DRIVE, SAVED, "/Groups/spaces/team/landing/f2");
    ExtendedNode lower = node("f1", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f2/f1");
    when(session.getNodeByIdentifier("f1")).thenThrow(new RepositoryException("read failed")).thenReturn(lower);
    when(session.getNodeByIdentifier("f2")).thenThrow(new RepositoryException("read failed")).thenReturn(upper);
    record("n0:ARRIVAL:1", arrival("n0", ARRIVED, "folder"));
    when(session.getNodeByIdentifier("n0")).thenThrow(new RepositoryException("read failed"));
    when(heldLock.check()).thenReturn(true, true, true, false);
    when(arrival.handleNode(any())).thenAnswer(invocation -> outcome(NodeArrivalStatus.WRITTEN,
                                                                     invocation.<NodeArrivalRequest> getArgument(0).expectedList()));

    assertEquals(new ArrivalRetryRun(ArrivalRetryRunStatus.LOCK_LOST, 1, 2, 0), service.retry());

    verify(arrival, times(2)).handleNode(any());
    verify(recorder, never()).remove("f1:RESTORE:1");
    verify(heldLock, never()).release();
  }

  /**
   * A decided restored node whose path cannot be read before the run gets no
   * order: coming before its undecided ancestor, it is deferred, then tried
   * again once that ancestor is handled.
   */
  @Test
  void testADecidedNodeWhosePathFailsBeforeTheRunIsTriedAgainAfterItsUndecidedAncestor() throws Exception {
    restoredUnderUndecidedAncestor(NodeArrivalStatus.WRITTEN, SAVED);
    ExtendedNode restored = (ExtendedNode) session.getNodeByIdentifier("a");
    when(session.getNodeByIdentifier("a")).thenThrow(new RepositoryException("read failed")).thenReturn(restored);

    service.retry();

    List<NodeArrivalRequest> requests = requests(3);
    assertEquals("a", requests.get(0).nodeId());
    assertEquals(List.of(NodeArrivalStep.removal()), requests.get(0).steps());
    assertEquals("f", requests.get(1).nodeId());
    assertEquals(List.of(NodeArrivalStep.arrival("f", RESTORER)), requests.get(2).steps());
    verify(recorder).remove("a:RESTORE:1");
  }

  @Test
  void testAGoneUnplacedNodeOfTheRestoreIsNotWaitedOn() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", null));
    record("g:RESTORE:1", restore("g", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/a");
    when(session.getNodeByIdentifier("g")).thenThrow(new RepositoryException("read failed"))
                                          .thenThrow(new ItemNotFoundException("gone"));
    // "g" stays recorded: its records cannot be read at its turn
    when(recorder.getRecords("g")).thenThrow(new IllegalStateException("store down"));
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, ARRIVED));

    service.retry();

    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), request().steps());
    verify(recorder).remove("a:RESTORE:1");
  }

  @Test
  void testAKeptAncestorWhosePathCannotBeReadDefersTheMergeBelowAnUndecidedNode() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", "k"));
    record("f:RESTORE:1", restore("f", null, "landing", null));
    node("f", DRIVE, SAVED, "/Groups/spaces/team/landing/f");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f/k/a");
    when(session.getNodeByIdentifier("k")).thenThrow(new RepositoryException("read failed"));
    // "f" is found kept: whether it lies below "k", giving "a" its entries, cannot be told
    handleNodeAnswers(Map.of("f", NodeArrivalStatus.WRITTEN, "a", NodeArrivalStatus.WRITTEN));

    service.retry();

    assertEquals(List.of(NodeArrivalStep.removal()), requests(2).get(1).steps());
    verify(recorder, never()).remove("a:RESTORE:1");
  }

  @Test
  void testAnUndecidedAncestorClearedWithNoVerdictIsPassed() throws Exception {
    restoredUnderUndecidedAncestor(NodeArrivalStatus.WRITTEN, null);

    service.retry();

    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), request().steps());
    verify(recorder).remove("f:RESTORE:1");
    verify(recorder).remove("a:RESTORE:1");
  }

  @Test
  void testAnUndecidedNodeAboveTheKeptAncestorIsNotWaitedOn() throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", "k"));
    record("f:RESTORE:1", restore("f", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("f", DRIVE, SAVED, "/Groups/spaces/team/landing/f");
    node("k", DRIVE, SAVED, "/Groups/spaces/team/landing/f/k");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f/k/a");
    handleNodeAnswers(Map.of("f", NodeArrivalStatus.FAILED, "a", NodeArrivalStatus.WRITTEN));

    ArrivalRetryRun run = service.retry();

    assertEquals(List.of(NodeArrivalStep.arrival("k", RESTORER)), requests(2).get(1).steps());
    verify(recorder).remove("a:RESTORE:1");
    assertEquals(new ArrivalRetryRun(ArrivalRetryRunStatus.COMPLETED, 1, 1, 0), run);
  }

  @Test
  void testAFailureRecordedAfterTheSelectionIsFoldedAtTheNodesTurn() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    recordedAfterSelection.put("n1:VERSION_RESTORE:2", versionRestore("n1", ARRIVED, BROUGHT));
    node("n1", DRIVE, BROUGHT, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, BROUGHT));

    service.retry();

    assertEquals(ARRIVED, request().startingList());
    assertEquals(BROUGHT, request().expectedList());
    verify(recorder).remove("n1:ARRIVAL:1");
    verify(recorder).remove("n1:VERSION_RESTORE:2");
  }

  /**
   * A list the creator saved through the drawer between a failed arrival and a
   * failed version restore, giving the managers every right, is the one the
   * retry starts from, 480367's rule applied: mary, whom the save took away,
   * does not come back. Kills the fold started from the arrival's list.
   */
  @Test
  void testAListSavedBetweenTwoFailuresIsWhatTheRetryStartsFrom() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", CHANGED, "folder"));
    record("n1:VERSION_RESTORE:2", versionRestore("n1", SAVED, BROUGHT));
    node("n1", DRIVE, BROUGHT, "/Groups/spaces/team/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, BROUGHT));

    assertTrue(service.retryNode("n1"));

    assertEquals(SAVED, request().startingList());
    assertEquals(List.of(NodeArrivalStep.memberKeep()), request().steps());
    assertEquals(BROUGHT, request().expectedList());
  }

  /**
   * A version restore's put-back failed, then a restore of the node whose
   * merge waited took its creator's entry away: the retry expects the node's
   * list as it holds it, so the put-back is written with the restore's merge.
   * Kills the node's list not given to the fold.
   */
  @Test
  void testAVersionRestoreThenARestoreWithoutItsCreatorPutTheListBack() throws Exception {
    Map<String, List<String>> withoutCreator = Map.of("mary", List.of("read"));
    record("n1:VERSION_RESTORE:1", versionRestore("n1", BEFORE, CHANGED));
    record("n1:RESTORE:2", restore("n1", CHANGED, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("n1", DRIVE, withoutCreator, "/Groups/spaces/team/landing/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, withoutCreator));

    assertTrue(service.retryNode("n1"));

    assertEquals(BEFORE, request().startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), request().steps());
    assertEquals(withoutCreator, request().expectedList());
  }

  /**
   * A version restore of a document that read its parent's list, then a
   * restore whose merge waited took its creator's entry away: the own list is
   * taken away, nothing merged. Kills the drop reading that list as changed.
   */
  @Test
  void testAVersionRestoreWithNoBeforeThenARestoreWithoutItsCreatorTakeTheOwnListAway() throws Exception {
    Map<String, List<String>> withoutCreator = Map.of("mary", List.of("read"));
    record("n1:VERSION_RESTORE:1", versionRestore("n1", null, CHANGED));
    record("n1:RESTORE:2", restore("n1", CHANGED, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    ExtendedNode node = node("n1", DRIVE, withoutCreator, "/Groups/spaces/team/landing/doc");

    assertTrue(service.retryNode("n1"));

    verify(guard).restoreAccessList(node, null);
    verify(arrival, never()).handleNode(any());
    verify(recorder).remove("n1:RESTORE:2");
  }

  /**
   * A restore whose merge waited took its creator's entry away before it
   * recorded the list it read: a version restore found the list without it,
   * which the retry reads as no change, the node's creator telling the entry
   * apart. Kills the fold given no owner.
   */
  @Test
  void testARestoreThatTookItsCreatorsEntryAwayIsNoChangeForTheRetry() throws Exception {
    Map<String, List<String>> withoutCreator = Map.of("mary", List.of("read"));
    record("n1:RESTORE:1", restore("n1", CHANGED, "landing", null));
    record("n1:VERSION_RESTORE:2", versionRestore("n1", withoutCreator, BROUGHT));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("n1", DRIVE, BROUGHT, "/Groups/spaces/team/landing/doc");
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, BROUGHT));

    assertTrue(service.retryNode("n1"));

    assertEquals(CHANGED, request().startingList());
    assertEquals(List.of(NodeArrivalStep.arrival("landing", RESTORER)), request().steps());
  }

  @Test
  void testARunThatLosesItsLockBetweenTwoNodesStopsAtTheNextOne() throws Exception {
    record("n0:ARRIVAL:1", arrival("n0", ARRIVED, "folder"));
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    record("n2:ARRIVAL:1", arrival("n2", ARRIVED, "folder"));
    record("n3:ARRIVAL:1", arrival("n3", ARRIVED, "folder"));
    record("n4:ARRIVAL:1", arrival("n4", ARRIVED, "folder"));
    record("n5:ARRIVAL:1", arrival("n5", ARRIVED, "folder"));
    when(session.getNodeByIdentifier("n0")).thenThrow(new RepositoryException("read failed"));
    node("n1", DRIVE, ARRIVED, "/Groups/spaces/team/doc1");
    node("n2", DRIVE, ARRIVED, "/Groups/spaces/team/doc2");
    node("n3", DRIVE, ARRIVED, "/Groups/spaces/team/doc3");
    when(heldLock.check()).thenReturn(true, true, true, true, false);
    when(arrival.handleNode(any())).thenReturn(outcome(NodeArrivalStatus.WRITTEN, ARRIVED));

    assertEquals(new ArrivalRetryRun(ArrivalRetryRunStatus.LOCK_LOST, 3, 1, 2), service.retry());

    verify(arrival, times(3)).handleNode(any());
    verify(recorder, never()).remove("n4:ARRIVAL:1");
    verify(heldLock, never()).release();
  }

  @Test
  void testARunThatLosesItsLockStopsAndLeavesItInPlace() throws Exception {
    record("n1:ARRIVAL:1", arrival("n1", ARRIVED, "folder"));
    when(heldLock.check()).thenReturn(false);

    assertEquals(ArrivalRetryRunStatus.LOCK_LOST, service.retry().status());

    verify(arrival, never()).handleNode(any());
    verify(heldLock, never()).release();
  }

  /**
   * "a" sorts before "f" but lies below it; "f"'s read failed at the restore
   * (a restore record with no list), "a" had its creator's entry removed and
   * names only the landing folder. "f" holds the list given at its turn.
   */
  private void restoredUnderUndecidedAncestor(NodeArrivalStatus ancestorStatus,
                                              Map<String, List<String>> ancestorList) throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", null));
    record("f:RESTORE:1", restore("f", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("f", DRIVE, ancestorList, "/Groups/spaces/team/landing/f");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f/a");
    handleNodeAnswers(Map.of("f", ancestorStatus, "a", NodeArrivalStatus.WRITTEN));
  }

  /**
   * "f1" above "f2" above "a", both undecided at the restore; each holds the
   * list given at its turn and ends with the status given.
   */
  private void twoUndecidedAncestors(NodeArrivalStatus farStatus,
                                     Map<String, List<String>> farList,
                                     NodeArrivalStatus nearStatus,
                                     Map<String, List<String>> nearList) throws Exception {
    record("a:RESTORE:1", restore("a", ARRIVED, "landing", null));
    record("f1:RESTORE:1", restore("f1", null, "landing", null));
    record("f2:RESTORE:1", restore("f2", null, "landing", null));
    node("landing", DRIVE, SAVED, "/Groups/spaces/team/landing");
    node("f1", DRIVE, farList, "/Groups/spaces/team/landing/f1");
    node("f2", DRIVE, nearList, "/Groups/spaces/team/landing/f1/f2");
    node("a", DRIVE, ARRIVED, "/Groups/spaces/team/landing/f1/f2/a");
    handleNodeAnswers(Map.of("f1", farStatus, "f2", nearStatus, "a", NodeArrivalStatus.WRITTEN));
  }

  private void handleNodeAnswers(Map<String, NodeArrivalStatus> statuses) {
    when(arrival.handleNode(any())).thenAnswer(invocation -> {
      NodeArrivalRequest request = invocation.getArgument(0);
      return outcome(statuses.get(request.nodeId()), request.expectedList());
    });
  }

  private void record(String key, ArrivalFailureRecord record) {
    store.put(key, record);
  }

  private ExtendedNode node(String id,
                            String drive,
                            Map<String, List<String>> list,
                            String path) throws RepositoryException {
    ExtendedNode node = mock(ExtendedNode.class);
    AccessControlList acl = mock(AccessControlList.class);
    lenient().when(session.getNodeByIdentifier(id)).thenReturn(node);
    lenient().when(node.getPath()).thenReturn(path);
    lenient().when(node.getACL()).thenReturn(acl);
    lenient().when(acl.getOwner()).thenReturn("john");
    lenient().when(guard.getStoredDriveRoot(node)).thenReturn(drive);
    lenient().when(guard.getAccessList(node)).thenReturn(list);
    return node;
  }

  private NodeArrivalRequest request() {
    ArgumentCaptor<NodeArrivalRequest> captor = ArgumentCaptor.forClass(NodeArrivalRequest.class);
    verify(arrival).handleNode(captor.capture());
    return captor.getValue();
  }

  private List<NodeArrivalRequest> requests(int count) {
    ArgumentCaptor<NodeArrivalRequest> captor = ArgumentCaptor.forClass(NodeArrivalRequest.class);
    verify(arrival, times(count)).handleNode(captor.capture());
    return captor.getAllValues();
  }

  private static NodeArrivalOutcome outcome(NodeArrivalStatus status, Map<String, List<String>> listRead) {
    return NodeArrivalOutcome.of(status, listRead);
  }

  private static ArrivalFailureRecord arrival(String nodeId, Map<String, List<String>> list, String folderId) {
    return arrivalIn(nodeId, DRIVE, list, folderId);
  }

  private static ArrivalFailureRecord arrivalIn(String nodeId, String drive, Map<String, List<String>> list, String folderId) {
    return ArrivalFailureRecord.arrival(nodeId, WS, drive, folderId, list, origin(nodeId));
  }

  /**
   * @return the origin a node's arrival records name: john, from a path of
   *         its own
   */
  private static ArrivalOrigin origin(String nodeId) {
    return ArrivalOrigin.recorded("john", WS, "/Users/j___/john/Private/" + nodeId);
  }

  private static ArrivalFailureRecord restore(String nodeId, Map<String, List<String>> list, String landingId, String keptAncestorId) {
    return ArrivalFailureRecord.restore(nodeId, WS, DRIVE, list, landingId, keptAncestorId, RESTORER);
  }

  private static ArrivalFailureRecord versionRestore(String nodeId,
                                                     Map<String, List<String>> before,
                                                     Map<String, List<String>> broughtBack) {
    return ArrivalFailureRecord.versionRestore(nodeId, WS, DRIVE, before, broughtBack);
  }

  /**
   * @return the events logged at the level given by the class given while the
   *         action ran
   */
  private static List<ILoggingEvent> logged(Class<?> loggingClass, Level level, Executable action) throws Throwable {
    Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    root.addAppender(appender);
    try {
      action.execute();
    } finally {
      root.detachAppender(appender);
    }
    return appender.list.stream()
                        .filter(event -> event.getLevel() == level && event.getLoggerName().equals(loggingClass.getName()))
                        .toList();
  }

}
