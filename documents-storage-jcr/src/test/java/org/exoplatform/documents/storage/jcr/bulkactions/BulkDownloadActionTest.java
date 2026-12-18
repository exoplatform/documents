/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, see<http://www.gnu.org/licenses/>.
 */
package org.exoplatform.documents.storage.jcr.bulkactions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;

import org.exoplatform.container.ExoContainer;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionStatus;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.ActionType;
import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.model.DownloadTooLargeException;
import org.exoplatform.documents.model.FolderNode;
import org.exoplatform.documents.storage.jcr.model.DownloadBudget;
import org.exoplatform.documents.storage.jcr.util.DownloadWalkFilter;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Identity;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class BulkDownloadActionTest {

  private BulkStorageActionService service;

  private final List<ActionData>   actions = new ArrayList<>();

  @TempDir
  Path                         tempDir;

  private String                   previousTempDirectory;

  private ExoContainer             container;

  @BeforeEach
  void setUp() throws Exception {
    previousTempDirectory = System.getProperty("java.io.tmpdir");
    // the archives of the tests are created here, nothing else shares this directory
    System.setProperty("java.io.tmpdir", tempDir.toString());
    // held by the test: the context does not keep a mock alive, and a collected one makes the
    // lookups fall back to the root container
    container = mock(ExoContainer.class);
    when(container.getComponentInstanceOfType(ListenerService.class)).thenReturn(mock(ListenerService.class));
    bindContainer();
    service = new BulkStorageActionService();
    // the threads are run by the tests themselves
    Field pool = BulkStorageActionService.class.getDeclaredField("bulkActionThreadPool");
    pool.setAccessible(true);
    pool.set(service, mock(ExecutorService.class));
  }

  @AfterEach
  void tearDown() throws Exception {
    for (ActionData action : actions) {
      service.removeActionData(action);
    }
    System.setProperty("java.io.tmpdir", previousTempDirectory);
    ExoContainerContext.setCurrentContainer(null);
  }

  @Test
  void aDownloadIsFoundOnlyForTheUserWhoStartedIt() {
    ActionData alicesDownload = startDownload("7", "alice");
    ActionData bobsDownload = startDownload("7", "bob");

    assertSame(alicesDownload, service.getActionData("7", "alice"));
    assertSame(bobsDownload, service.getActionData("7", "bob"));
    assertNull(service.getActionData("7", "carol"));
    assertNull(service.getActionData("8", "alice"));
  }

  @Test
  void aDownloadSharingAnotherUsersIdUpdatesOnlyItsOwnAction() throws Exception {
    ActionData alicesDownload = startDownload("7", "alice");
    ActionData bobsDownload = startDownload("7", "bob");

    runAction(bobsDownload);

    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), bobsDownload.getStatus());
    assertNotNull(bobsDownload.getDownloadZipPath());
    assertEquals(ActionStatus.STARTED.name(), alicesDownload.getStatus());
    assertNull(alicesDownload.getDownloadZipPath());
  }

  @Test
  void twoDownloadsWithTheSameIdGetTwoArchives() throws Exception {
    ActionData alicesDownload = startDownload("7", "alice");
    ActionData bobsDownload = startDownload("7", "bob");

    runAction(alicesDownload);
    runAction(bobsDownload);

    assertNotEquals(alicesDownload.getDownloadZipPath(), bobsDownload.getDownloadZipPath());
    assertTrue(Files.exists(Path.of(alicesDownload.getDownloadZipPath())));
    assertTrue(Files.exists(Path.of(bobsDownload.getDownloadZipPath())));
  }

  @Test
  void aBulkDeleteSharingAnotherUsersIdUpdatesOnlyItsOwnAction() throws Exception {
    ActionData alicesDownload = startDownload("7", "alice");
    ActionData bobsDelete = startAction("7", "bob", ActionType.DELETE);

    runAction(bobsDelete);

    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), bobsDelete.getStatus());
    assertEquals(ActionStatus.STARTED.name(), alicesDownload.getStatus());
    assertNull(alicesDownload.getDownloadZipPath());
  }

  @Test
  void aNewActionRunsItsOwnTypeWhenTheSameUserHasAnOlderActionWithTheSameId() throws Exception {
    ActionData olderDelete = startAction("7", "alice", ActionType.DELETE);
    ActionData newDownload = startDownload("7", "alice");

    runAction(newDownload);

    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), newDownload.getStatus());
    assertNotNull(newDownload.getDownloadZipPath());
    assertEquals(ActionStatus.STARTED.name(), olderDelete.getStatus());
  }

  @Test
  void theNewestActionOfTheUserIsTheOneFoundForCancelAndFetch() throws Exception {
    ActionData olderDownload = startDownload("7", "alice");
    ActionData newDownload = startDownload("7", "alice");

    assertSame(newDownload, service.getActionData("7", "alice"));

    runAction(newDownload);
    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), service.getActionData("7", "alice").getStatus());
    assertNotNull(service.getActionData("7", "alice").getDownloadZipPath());
    assertEquals(ActionStatus.STARTED.name(), olderDownload.getStatus());
  }

  @Test
  void aNewActionReplacesTheEarlierEntriesOfTheSameUserAndIdWhateverTheirType() throws Exception {
    ActionData alicesDownload = startDownload("7", "alice");
    ActionData bobsDownload = startDownload("7", "bob");
    ActionData alicesDelete = startAction("7", "alice", ActionType.DELETE);

    List<ActionData> listed = listedActions();
    assertEquals(2, listed.stream().filter(a -> a == alicesDelete || a == bobsDownload).count());
    assertTrue(listed.stream().noneMatch(a -> a == alicesDownload));
    assertSame(alicesDelete, service.getActionData("7", "alice"));
    assertSame(bobsDownload, service.getActionData("7", "bob"));
  }

  @Test
  void theOlderActionRemovingItselfKeepsTheNewerEqualEntry() throws Exception {
    ActionData older = startDownload("7", "alice");
    ActionData newer = startDownload("7", "alice");

    service.removeActionData(older);

    assertSame(newer, service.getActionData("7", "alice"));
  }

  @Test
  void aRunningImportKeepsItsEntryWhenAnotherActionOfTheUserHasTheSameId() throws Exception {
    ActionData alicesImport = startAction("7", "alice", ActionType.IMPORT_ZIP);
    ActionData alicesDownload = startDownload("7", "alice");

    assertTrue(listedActions().stream().anyMatch(a -> a == alicesImport));
    assertTrue(listedActions().stream().anyMatch(a -> a == alicesDownload));
    assertSame(alicesDownload, service.getActionData("7", "alice"));
  }

  @Test
  void concurrentStartsAndRemovalsLeaveOneEntryPerUserAndId() throws Exception {
    int threads = 4;
    ExecutorService executor = Executors.newFixedThreadPool(threads + 1);
    try {
      for (int round = 100; round < 160; round++) {
        String id = String.valueOf(round);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> running = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
          ActionData action = newAction(id, "alice", ActionType.DELETE);
          actions.add(action);
          running.add(executor.submit(() -> {
            bindContainer();
            go.await();
            service.executeBulkAction(null, null, null, null, null, Collections.emptyList(), action, null,
                                      Collections.emptyMap(), 1L);
            return null;
          }));
        }
        ActionData other = startAction("1", "bob", ActionType.DELETE);
        running.add(executor.submit(() -> {
          bindContainer();
          go.await();
          service.removeActionData(other);
          return null;
        }));
        go.countDown();
        for (Future<?> future : running) {
          future.get(30, TimeUnit.SECONDS);
        }
        assertEquals(1, listedActions().stream().filter(a -> id.equals(a.getActionId())).count());
      }
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void aStartWaitingBetweenTheRemovalAndTheAddCannotLetAnotherStartInterleave() throws Exception {
    CountDownLatch parked = new CountDownLatch(1);
    CountDownLatch secondDone = new CountDownLatch(1);
    AtomicBoolean firstCall = new AtomicBoolean(true);
    service.afterEarlierEntriesRemoved = () -> {
      if (firstCall.compareAndSet(true, false)) {
        parked.countDown();
        try {
          // a second start can only complete here when nothing makes it wait for this one
          secondDone.await(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
    };
    ActionData first = newAction("7", "alice", ActionType.DELETE);
    ActionData second = newAction("7", "alice", ActionType.DELETE);
    actions.add(first);
    actions.add(second);
    Thread firstStarter = new Thread(() -> {
      bindContainer();
      service.executeBulkAction(null, null, null, null, null, Collections.emptyList(),
                                                                     first, null, Collections.emptyMap(), 1L);
    });
    firstStarter.start();
    assertTrue(parked.await(10, TimeUnit.SECONDS));

    service.executeBulkAction(null, null, null, null, null, Collections.emptyList(), second, null, Collections.emptyMap(), 1L);
    secondDone.countDown();
    firstStarter.join(10000);

    assertEquals(1, listedActions().stream().filter(a -> "7".equals(a.getActionId())).count());
    assertSame(second, service.getActionData("7", "alice"));
  }

  @Test
  void aReplacedDownloadDoesNotKeepItsArchive() throws Exception {
    ActionData replaced = startDownload("7", "alice");
    ActionData current = startDownload("7", "alice");
    Set<String> before = archivesInTempDirectory();

    runAction(replaced);

    assertNull(replaced.getDownloadZipPath());
    assertEquals(before, archivesInTempDirectory());

    runAction(current);
    assertNotNull(current.getDownloadZipPath());
    assertTrue(Files.exists(Path.of(current.getDownloadZipPath())));
  }

  @Test
  void aDownloadReplacedAfterItsArchiveIsFinishedDoesNotKeepItsArchive() throws Exception {
    ActionData finished = startDownload("7", "alice");
    runAction(finished);
    Path finishedArchive = Path.of(finished.getDownloadZipPath());
    assertTrue(Files.exists(finishedArchive));

    ActionData current = startDownload("7", "alice");

    assertNull(finished.getDownloadZipPath());
    assertFalse(Files.exists(finishedArchive));
    runAction(current);
    assertNotNull(current.getDownloadZipPath());
    assertTrue(Files.exists(Path.of(current.getDownloadZipPath())));
  }

  @Test
  void anArchiveThatCannotBeBuiltIsDeleted() throws Exception {
    ActionData download = startDownload("7", "alice");
    Set<String> before = archivesInTempDirectory();

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.zipFiles(anyString(), anyString()))
          .thenThrow(new IOException("cannot build the archive"));
      runAction(download);
    }

    assertEquals(ActionStatus.FAILED.name(), download.getStatus());
    assertNull(download.getDownloadZipPath());
    assertEquals(before, archivesInTempDirectory());
  }

  @Test
  void noArchiveIsBuiltForADownloadWhoseCopiesFailed() throws Exception {
    ActionData download = startDownload("7", "alice");
    FileNode item = new FileNode();
    item.setId("1");
    ActionThread thread = newThread(download, List.of(item));
    Node node = mock(Node.class);
    when(node.getParent()).thenReturn(mock(Node.class));
    Set<String> before = archivesInTempDirectory();

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
      util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                  anyString(),
                                                  anyString(),
                                                  anyString(),
                                                  any(Node.class),
                                                  any(),
                                                  any(DownloadBudget.class)))
          .thenThrow(new IOException("cannot copy the document"));
      thread.processAction();
    }

    assertEquals(ActionStatus.FAILED.name(), download.getStatus());
    assertNull(download.getDownloadZipPath());
    assertEquals(before, archivesInTempDirectory());
  }

  @Test
  void aReplacedDownloadWhoseCopiesFailedStaysSilentAndKeepsNoArchive() throws Exception {
    ActionData replaced = startDownload("7", "alice");
    ActionData current = startDownload("7", "alice");
    FileNode item = new FileNode();
    item.setId("1");
    Node node = mock(Node.class);
    when(node.getParent()).thenReturn(mock(Node.class));
    ListenerService listener = mock(ListenerService.class);
    // the status is read when the event is sent: the action is mutable
    List<String> broadcastStatuses = new ArrayList<>();
    doAnswer(invocation -> {
      broadcastStatuses.add(((ActionData) invocation.getArgument(2)).getStatus());
      return null;
    }).when(listener).broadcast(anyString(), any(), any());
    Set<String> before = archivesInTempDirectory();

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
      util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                  anyString(),
                                                  anyString(),
                                                  anyString(),
                                                  any(Node.class),
                                                  any(),
                                                  any(DownloadBudget.class)))
          .thenThrow(new IOException("cannot copy the document"));
      newThread(replaced, List.of(item), listener).processAction();
    }

    assertFalse(broadcastStatuses.contains(ActionStatus.FAILED.name()));
    assertNull(replaced.getDownloadZipPath());
    assertEquals(before, archivesInTempDirectory());
    assertEquals(ActionStatus.STARTED.name(), current.getStatus());
  }

  /**
   * The selected folders are walked with one budget, so that the limits bound
   * the download as a whole: the budget itself is pinned in
   * {@code JCRDocumentsUtilTest}.
   */
  @Test
  void theFoldersOfADownloadAreWalkedWithOneBudget() throws Exception {
    FolderNode first = new FolderNode();
    first.setId("1");
    FolderNode second = new FolderNode();
    second.setId("2");

    List<DownloadBudget> budgets = budgetsChargedByADownloadOf(List.of(first, second));

    assertEquals(2, budgets.size());
    assertSame(budgets.get(0), budgets.get(1));
  }

  /**
   * The documents selected with no folder among them are copied with one
   * budget as well.
   */
  @Test
  void theDocumentsOfADownloadAreCopiedWithOneBudget() throws Exception {
    FileNode first = new FileNode();
    first.setId("1");
    FileNode second = new FileNode();
    second.setId("2");

    List<DownloadBudget> budgets = budgetsChargedByADownloadOf(List.of(first, second));

    assertEquals(2, budgets.size());
    assertSame(budgets.get(0), budgets.get(1));
  }

  /**
   * A download past the limits fails, builds no archive and is logged by one
   * warning that names the limit reached, with no stack trace.
   */
  @Test
  void aDownloadOfDocumentsPastTheLimitsFailsWithOneWarningAndNoArchive() throws Exception {
    FileNode item = new FileNode();
    item.setId("1");

    assertRefusedDownloadFailsWithOneWarning(item);
  }

  @Test
  void aDownloadOfFoldersPastTheLimitsFailsWithOneWarningAndNoArchive() throws Exception {
    FolderNode item = new FolderNode();
    item.setId("1");

    assertRefusedDownloadFailsWithOneWarning(item);
  }

  @Test
  void noArchiveIsBuiltForADownloadCancelledDuringItsCopies() throws Exception {
    ActionData download = startDownload("7", "alice");
    FileNode item = new FileNode();
    item.setId("1");
    ActionThread thread = newThread(download, List.of(item));
    Node node = mock(Node.class);
    when(node.getParent()).thenReturn(mock(Node.class));
    Set<String> before = archivesInTempDirectory();

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
      util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                  anyString(),
                                                  anyString(),
                                                  anyString(),
                                                  any(Node.class),
                                                  any(),
                                                  any(DownloadBudget.class)))
          .thenAnswer(invocation -> {
            download.setStatus(ActionStatus.CANCELED.name());
            return null;
          });
      thread.processAction();
    }

    assertEquals(ActionStatus.CANCELED.name(), download.getStatus());
    assertNull(download.getDownloadZipPath());
    assertEquals(before, archivesInTempDirectory());
  }

  /**
   * A shortcut target of a space keeping its documents inside, met by the
   * walk, ends the download refused: no archive, no temporary copy, the
   * refusal logged once in the space security audit for the download's user on
   * the REST channel and never as a warning; the action stays listed, ended,
   * for its fetch to answer the refusal, and its end is told with the REFUSED
   * status. Mutants: the walk's targets not decided; the refusal caught as a
   * failure; an archive built; the refusal not logged; the action forgotten.
   */
  @Test
  void aWalkThatMeetsAProtectedTargetEndsRefusedWithNoArchive() throws Exception {
    ActionData download = startDownload("7", "alice");
    FileNode item = new FileNode();
    item.setId("1");
    Node node = mock(Node.class);
    when(node.getParent()).thenReturn(mock(Node.class));
    Node target = mock(Node.class);
    DocumentSharingRefusedException refusal = spy(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                                                      3L,
                                                                                      "target",
                                                                                      DocumentSharingRefusedException.DOWNLOAD_ACTION));
    doNothing().when(refusal).audit(anyString(), anyString());
    DownloadSpaceCheck spaceCheck = mock(DownloadSpaceCheck.class);
    when(spaceCheck.check(target)).thenReturn(refusal);
    ListenerService listener = mock(ListenerService.class);
    List<String> broadcastStatuses = new ArrayList<>();
    doAnswer(invocation -> {
      ActionData told = invocation.getArgument(2);
      broadcastStatuses.add(told.getStatus() + (told.isEnded() ? "/ended" : ""));
      return null;
    }).when(listener).broadcast(anyString(), any(), any());
    Set<String> before = archivesInTempDirectory();
    Logger logger = (Logger) LoggerFactory.getLogger(ActionThread.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
      util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                  anyString(),
                                                  anyString(),
                                                  anyString(),
                                                  any(Node.class),
                                                  any(),
                                                  any(DownloadBudget.class)))
          .thenAnswer(invocation -> {
            // the walk meets the shortcut's target and tests it
            Files.writeString(Path.of(invocation.getArgument(3, String.class), "copied.txt"), "copied");
            invocation.<Predicate<Node>> getArgument(5).test(target);
            return null;
          });
      newThread(download, List.of(item), listener, Map.of(ActionThread.DOWNLOAD_SPACE_CHECK, spaceCheck)).processAction();
    } finally {
      logger.detachAppender(appender);
    }

    assertEquals(ActionStatus.REFUSED.name(), download.getStatus());
    assertNull(download.getDownloadZipPath());
    assertEquals(before, archivesInTempDirectory());
    assertEquals(Set.of(), temporaryFoldersInTempDirectory());
    verify(refusal).audit("alice", DocumentSharingRefusedException.REST_CHANNEL);
    assertTrue(appender.list.stream().noneMatch(event -> event.getLevel().isGreaterOrEqual(Level.WARN)),
               appender.list::toString);
    assertTrue(service.isListed(download), "kept for its fetch");
    assertTrue(download.isEnded());
    assertEquals(ActionStatus.REFUSED.name() + "/ended", broadcastStatuses.get(broadcastStatuses.size() - 1));
  }

  /**
   * A node the walk enters in a space keeping its documents inside, a space's
   * drive, a deleted item or a version, ends the download refused as a
   * protected target does, logged once; a node whose space cannot be read
   * fails it closed. Mutants: the entered nodes not decided; the refusal
   * caught as a failure.
   */
  @Test
  void aWalkThatEntersAProtectedSpaceEndsRefused() throws Exception {
    ActionData download = startDownload("7", "alice");
    ActionData unreadable = startDownload("8", "alice");
    FileNode item = new FileNode();
    item.setId("1");
    Node node = mock(Node.class);
    when(node.getParent()).thenReturn(mock(Node.class));
    Node drive = mock(Node.class);
    Node unknown = mock(Node.class);
    DocumentSharingRefusedException refusal = spy(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                                                      3L,
                                                                                      "drive",
                                                                                      DocumentSharingRefusedException.DOWNLOAD_ACTION));
    doNothing().when(refusal).audit(anyString(), anyString());
    DownloadSpaceCheck spaceCheck = mock(DownloadSpaceCheck.class);
    when(spaceCheck.checkEntered(drive)).thenReturn(refusal);
    when(spaceCheck.checkEntered(unknown)).thenThrow(new javax.jcr.RepositoryException("unreadable"));
    java.util.concurrent.atomic.AtomicInteger walks = new java.util.concurrent.atomic.AtomicInteger();
    Set<String> before = archivesInTempDirectory();

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
      util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                  anyString(),
                                                  anyString(),
                                                  anyString(),
                                                  any(Node.class),
                                                  any(),
                                                  any(DownloadBudget.class)))
          .thenAnswer(invocation -> {
            // the walk enters the node the download is about to walk or copy: the first download a drive, the second an unreadable node
            invocation.<DownloadWalkFilter> getArgument(5).enter(walks.getAndIncrement() == 0 ? drive : unknown);
            return null;
          });
      newThread(download, List.of(item), mock(ListenerService.class), Map.of(ActionThread.DOWNLOAD_SPACE_CHECK, spaceCheck))
                                                                                                                     .processAction();
      newThread(unreadable, List.of(item), mock(ListenerService.class), Map.of(ActionThread.DOWNLOAD_SPACE_CHECK, spaceCheck))
                                                                                                                       .processAction();
    }

    assertEquals(ActionStatus.REFUSED.name(), download.getStatus());
    assertNull(download.getDownloadZipPath());
    verify(refusal).audit("alice", DocumentSharingRefusedException.REST_CHANNEL);
    assertEquals(ActionStatus.FAILED.name(), unreadable.getStatus());
    assertNull(unreadable.getDownloadZipPath());
    assertEquals(before, archivesInTempDirectory());
  }

  /**
   * A target whose space cannot be read fails the download closed: no
   * archive, no temporary copy, the download forgotten. Mutant: the failure
   * caught as a refusal, or the target followed.
   */
  @Test
  void aWalkThatCannotReadATargetsSpaceFailsWithNoArchive() throws Exception {
    ActionData download = startDownload("7", "alice");
    FileNode item = new FileNode();
    item.setId("1");
    Node node = mock(Node.class);
    when(node.getParent()).thenReturn(mock(Node.class));
    Node target = mock(Node.class);
    DownloadSpaceCheck spaceCheck = mock(DownloadSpaceCheck.class);
    when(spaceCheck.check(target)).thenThrow(new javax.jcr.RepositoryException("unreadable"));
    Set<String> before = archivesInTempDirectory();

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
      util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                  anyString(),
                                                  anyString(),
                                                  anyString(),
                                                  any(Node.class),
                                                  any(),
                                                  any(DownloadBudget.class)))
          .thenAnswer(invocation -> {
            invocation.<Predicate<Node>> getArgument(5).test(target);
            return null;
          });
      newThread(download, List.of(item), mock(ListenerService.class), Map.of(ActionThread.DOWNLOAD_SPACE_CHECK, spaceCheck))
                                                                                                                     .processAction();
    }

    assertEquals(ActionStatus.FAILED.name(), download.getStatus());
    assertNull(download.getDownloadZipPath());
    assertEquals(before, archivesInTempDirectory());
    assertEquals(Set.of(), temporaryFoldersInTempDirectory());
    assertFalse(service.isListed(download));
    assertTrue(download.isEnded());
  }

  /**
   * A target the download leaves out is not decided; any other is decided by
   * the walk's check, then followed. Mutants: the left-out target decided; the
   * decided target not followed.
   */
  @Test
  void aWalkDecidesEveryTargetItFollows() throws Exception {
    ActionData download = startDownload("7", "alice");
    FileNode item = new FileNode();
    item.setId("1");
    Node node = mock(Node.class);
    when(node.getParent()).thenReturn(mock(Node.class));
    Node trashed = mock(Node.class);
    Node followed = mock(Node.class);
    DownloadSpaceCheck spaceCheck = mock(DownloadSpaceCheck.class);
    List<Boolean> skipped = new ArrayList<>();

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
      util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                  anyString(),
                                                  anyString(),
                                                  anyString(),
                                                  any(Node.class),
                                                  any(),
                                                  any(DownloadBudget.class)))
          .thenAnswer(invocation -> {
            Predicate<Node> walkTarget = invocation.getArgument(5);
            skipped.add(walkTarget.test(trashed));
            skipped.add(walkTarget.test(followed));
            return null;
          });
      newThread(download,
                List.of(item),
                mock(ListenerService.class),
                Map.of(ActionThread.DOWNLOAD_SKIP_TARGET,
                       (Predicate<Node>) candidate -> candidate == trashed,
                       ActionThread.DOWNLOAD_SPACE_CHECK,
                       spaceCheck)).processAction();
    }

    assertEquals(List.of(true, false), skipped);
    verify(spaceCheck, never()).check(trashed);
    verify(spaceCheck).check(followed);
    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), download.getStatus());
  }

  /**
   * A download that failed, or was cancelled, leaves nothing to fetch: it is
   * forgotten before its end is told, ended; a finished one is told ended and
   * stays listed for its fetch. Mutants: the failed or cancelled action kept
   * listed; the end told before the mark.
   */
  @Test
  void aFailedOrCancelledDownloadIsForgottenBeforeItsEndIsTold() throws Exception {
    for (String outcome : List.of("failed", "cancelled", "done")) {
      ActionData download = startDownload("7", "alice");
      FileNode item = new FileNode();
      item.setId("1");
      Node node = mock(Node.class);
      when(node.getParent()).thenReturn(mock(Node.class));
      ListenerService listener = mock(ListenerService.class);
      List<String> told = new ArrayList<>();
      doAnswer(invocation -> {
        ActionData action = invocation.getArgument(2);
        told.add(action.getStatus() + "/" + action.isEnded() + "/" + service.isListed(action));
        return null;
      }).when(listener).broadcast(anyString(), any(), any());

      try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
        util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
        util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                    anyString(),
                                                    anyString(),
                                                    anyString(),
                                                    any(Node.class),
                                                    any(),
                                                    any(DownloadBudget.class)))
            .thenAnswer(invocation -> {
              if (outcome.equals("failed")) {
                throw new IOException("cannot copy the document");
              } else if (outcome.equals("cancelled")) {
                download.setStatus(ActionStatus.CANCELED.name());
              }
              return null;
            });
        newThread(download, List.of(item), listener).processAction();
      }

      String last = told.get(told.size() - 1);
      switch (outcome) {
      case "failed" -> assertEquals(ActionStatus.FAILED.name() + "/true/false", last, outcome);
      case "cancelled" -> assertEquals(ActionStatus.CANCELED.name() + "/true/false", last, outcome);
      default -> assertEquals(ActionStatus.DONE_SUCCESSFULLY.name() + "/true/true", last, outcome);
      }
      assertEquals(1, told.stream().filter(status -> status.contains("/true/")).count(), "its end is told once: " + told);
      service.discardDownloadArchive(download);
    }
  }

  @Test
  void theTemporaryCopiesOfADownloadWhoseArchiveCannotBeBuiltAreDeleted() throws Exception {
    ActionData download = startDownload("7", "alice");
    FileNode item = new FileNode();
    item.setId("1");
    ActionThread thread = newThread(download, List.of(item));
    Node node = mock(Node.class);
    when(node.getParent()).thenReturn(mock(Node.class));
    AtomicBoolean copiesWritten = new AtomicBoolean();

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
      // a copy at the root of the download folder and one in a sub-folder
      util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                  anyString(),
                                                  anyString(),
                                                  anyString(),
                                                  any(Node.class),
                                                  any(),
                                                  any(DownloadBudget.class)))
          .thenAnswer(invocation -> {
            Path folder = Path.of((String) invocation.getArgument(3));
            Files.writeString(folder.resolve("copy.txt"), "content");
            Files.createDirectories(folder.resolve("sub"));
            Files.writeString(folder.resolve("sub").resolve("copy.txt"), "content");
            return null;
          });
      util.when(() -> JCRDocumentsUtil.zipFiles(anyString(), anyString())).thenAnswer(invocation -> {
        Path folder = Path.of((String) invocation.getArgument(1));
        copiesWritten.set(Files.exists(folder.resolve("copy.txt")) && Files.exists(folder.resolve("sub").resolve("copy.txt")));
        throw new IOException("cannot build the archive");
      });
      thread.processAction();
    }

    // the copies existed when the archive failed, so the folder was not empty
    assertTrue(copiesWritten.get());
    // the folder is created by Files.createTempDirectory, which may not follow the test's tmpdir
    Field folder = ActionThread.class.getDeclaredField("tempFolderPath");
    folder.setAccessible(true);
    String tempFolderPath = (String) folder.get(thread);
    assertNotNull(tempFolderPath);
    assertFalse(Files.exists(Path.of(tempFolderPath)));
  }

  private List<DownloadBudget> budgetsChargedByADownloadOf(List<AbstractNode> items) throws Exception {
    ActionData download = startDownload("7", "alice");
    ActionThread thread = newThread(download, items);
    Node node = mock(Node.class);
    when(node.getParent()).thenReturn(mock(Node.class));
    List<DownloadBudget> budgets = new ArrayList<>();

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
      util.when(() -> JCRDocumentsUtil.createTempFilesAndFolders(any(Node.class),
                                                                 anyString(),
                                                                 anyString(),
                                                                 anyString(),
                                                                 any(Node.class),
                                                                 any(),
                                                                 any(DownloadBudget.class)))
          .thenAnswer(invocation -> {
            budgets.add(invocation.getArgument(6));
            return null;
          });
      util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                  anyString(),
                                                  anyString(),
                                                  anyString(),
                                                  any(Node.class),
                                                  any(),
                                                  any(DownloadBudget.class)))
          .thenAnswer(invocation -> {
            budgets.add(invocation.getArgument(6));
            return null;
          });
      thread.processAction();
    }
    return budgets;
  }

  private void assertRefusedDownloadFailsWithOneWarning(AbstractNode item) throws Exception {
    ActionData download = startDownload("7", "alice");
    ActionThread thread = newThread(download, List.of(item));
    Node node = mock(Node.class);
    when(node.getParent()).thenReturn(mock(Node.class));
    Set<String> before = archivesInTempDirectory();
    DownloadTooLargeException refusal = new DownloadTooLargeException("The download visits more than 5 items");
    Logger logger = (Logger) LoggerFactory.getLogger(ActionThread.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.getNodeByIdentifier(any(), anyString())).thenReturn(node);
      util.when(() -> JCRDocumentsUtil.createTempFilesAndFolders(any(Node.class),
                                                                 anyString(),
                                                                 anyString(),
                                                                 anyString(),
                                                                 any(Node.class),
                                                                 any(),
                                                                 any(DownloadBudget.class)))
          .thenThrow(refusal);
      util.when(() -> JCRDocumentsUtil.createFile(any(Node.class),
                                                  anyString(),
                                                  anyString(),
                                                  anyString(),
                                                  any(Node.class),
                                                  any(),
                                                  any(DownloadBudget.class)))
          .thenThrow(refusal);
      thread.processAction();
    } finally {
      logger.detachAppender(appender);
    }

    assertEquals(ActionStatus.FAILED.name(), download.getStatus());
    assertNull(download.getDownloadZipPath());
    assertEquals(before, archivesInTempDirectory());
    List<ILoggingEvent> problems = appender.list.stream().filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN)).toList();
    assertEquals(1, problems.size(), problems::toString);
    assertEquals(Level.WARN, problems.get(0).getLevel());
    assertTrue(problems.get(0).getFormattedMessage().contains("more than 5 items"), problems.get(0).getFormattedMessage());
    assertNull(problems.get(0).getThrowableProxy(), "a refusal is logged without a stack trace");
  }

  @SuppressWarnings("unchecked")
  private List<ActionData> listedActions() throws Exception {
    Field list = BulkStorageActionService.class.getDeclaredField("actionList");
    list.setAccessible(true);
    return new ArrayList<>((List<ActionData>) list.get(null));
  }

  private ActionData startDownload(String actionId, String userId) {
    return startAction(actionId, userId, ActionType.DOWNLOAD);
  }

  private Set<String> archivesInTempDirectory() throws Exception {
    try (Stream<Path> files = Files.list(tempDir)) {
      return files.map(path -> path.getFileName().toString())
                  .filter(name -> name.startsWith("downloadzip") && name.endsWith(".zip"))
                  .collect(Collectors.toSet());
    }
  }

  private Set<String> temporaryFoldersInTempDirectory() throws Exception {
    try (Stream<Path> files = Files.list(tempDir)) {
      return files.map(path -> path.getFileName().toString())
                  .filter(name -> name.startsWith(BulkStorageActionService.TEMP_DOWNLOAD_FOLDER_PREFIX))
                  .collect(Collectors.toSet());
    }
  }

  private void bindContainer() {
    ExoContainerContext.setCurrentContainer(container);
  }

  private ActionData newAction(String actionId, String userId, ActionType actionType) {
    ActionData action = new ActionData();
    action.setActionId(actionId);
    action.setActionType(actionType.name());
    action.setIdentity(new Identity(userId));
    return action;
  }

  private ActionData startAction(String actionId, String userId, ActionType actionType) {
    ActionData action = newAction(actionId, userId, actionType);
    actions.add(action);
    service.executeBulkAction(null,
                              null,
                              null,
                              null,
                              null,
                              Collections.emptyList(),
                              action,
                              null,
                              Collections.emptyMap(),
                              1L);
    return action;
  }

  private void runAction(ActionData action) throws Exception {
    newThread(action, Collections.emptyList()).processAction();
  }

  private ActionThread newThread(ActionData action, List<AbstractNode> items) {
    return newThread(action, items, mock(ListenerService.class));
  }

  private ActionThread newThread(ActionData action, List<AbstractNode> items, ListenerService listenerService) {
    return newThread(action, items, listenerService, Collections.emptyMap());
  }

  private ActionThread newThread(ActionData action,
                                 List<AbstractNode> items,
                                 ListenerService listenerService,
                                 Map<String, Object> params) {
    return new ActionThread(null,
                     null,
                     service,
                     listenerService,
                     null,
                     action,
                     null,
                     params,
                     mock(Session.class),
                     items,
                     1L);
  }
}
