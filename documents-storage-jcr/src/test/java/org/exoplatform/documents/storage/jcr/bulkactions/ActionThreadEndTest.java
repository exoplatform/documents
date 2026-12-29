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
package org.exoplatform.documents.storage.jcr.bulkactions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import org.exoplatform.container.ExoContainer;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionStatus;
import org.exoplatform.documents.model.ActionType;
import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.documents.storage.jcr.JCRDocumentFileStorage;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Identity;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;

/**
 * What stays of a bulk action once its thread is over: the action leaves the
 * running list, but a download whose archive is ready, which waits for its page
 * a bounded time.
 */
class ActionThreadEndTest {

  @TempDir
  Path                                    tempDir;

  private final ListenerService           listener        = mock(ListenerService.class);

  private final DocumentFileStorage       documentStorage = mock(DocumentFileStorage.class);

  private final JCRDeleteFileStorage      deleteStorage   = mock(JCRDeleteFileStorage.class);

  private final List<Runnable>            started         = new ArrayList<>();

  private final List<Runnable>            scheduled       = new ArrayList<>();

  private final List<Duration>            delays          = new ArrayList<>();

  private final List<ActionData>          actions         = new ArrayList<>();

  private BulkStorageActionService        service;

  private ExoContainer                    container;

  private MockedStatic<PortalContainer>   portalContainer;

  private MockedStatic<RequestLifeCycle>  requestLifeCycle;

  private String                          previousTempDirectory;

  /** Whether the service is stopped: it takes no scheduled task any more. */
  private boolean                         stopped;

  @BeforeEach
  void setUp() {
    previousTempDirectory = System.getProperty("java.io.tmpdir");
    // the archives and the import folders of the tests are created here
    System.setProperty("java.io.tmpdir", tempDir.toString());
    portalContainer = mockStatic(PortalContainer.class);
    requestLifeCycle = mockStatic(RequestLifeCycle.class);
    container = mock(ExoContainer.class);
    when(container.getComponentInstanceOfType(ListenerService.class)).thenReturn(listener);
    ExoContainerContext.setCurrentContainer(container);
    // the threads and the scheduled tasks are run by the tests themselves
    service = new BulkStorageActionService() {
      @Override
      void execute(Runnable action) {
        started.add(action);
      }

      @Override
      void schedule(Runnable task, Duration delay) {
        if (stopped) {
          throw new RejectedExecutionException("stopped");
        }
        scheduled.add(task);
        delays.add(delay);
      }
    };
  }

  @AfterEach
  void tearDown() {
    actions.forEach(action -> {
      service.discardDownloadArchive(action);
      service.releaseActionData(action);
    });
    portalContainer.close();
    requestLifeCycle.close();
    ExoContainerContext.setCurrentContainer(null);
    System.setProperty("java.io.tmpdir", previousTempDirectory);
  }

  @Test
  void aDeleteLeavesTheListWhenItsThreadEnds() {
    ActionData delete = start(action("1", ActionType.DELETE), List.of(item("a")));
    assertTrue(service.isListed(delete));
    assertFalse(service.isOver("1", "john"));

    run(0);

    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), delete.getStatus());
    assertFalse(service.isListed(delete));
    assertTrue(scheduled.isEmpty());
    assertTrue(service.isOver("1", "john"));
    assertFalse(service.isOver("1", "mary"));
    assertFalse(service.isOver("2", "john"));
  }

  @Test
  void aMoveLeavesTheListWhenItsThreadEnds() {
    ActionData move = start(action("2", ActionType.MOVE), List.of(item("a")));

    run(0);

    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), move.getStatus());
    assertFalse(service.isListed(move));
  }

  @Test
  void aMoveWhoseItemFailsLeavesTheList() throws Exception {
    doThrow(new IllegalStateException("the move is refused")).when(documentStorage)
                                                             .moveDocument(any(), anyLong(), any(), any(), any(), any());
    ActionData move = start(action("2", ActionType.MOVE), List.of(item("a")));

    run(0);

    assertEquals(ActionStatus.DONE_WITH_ERRORS.name(), move.getStatus());
    assertFalse(service.isListed(move));
  }

  @Test
  void aMoveCancelledBetweenTwoItemsLeavesTheList() throws Exception {
    ActionData move = action("2", ActionType.MOVE);
    start(move, cancelledBeforeTheSecondItem(move));

    run(0);

    verify(documentStorage, times(1)).moveDocument(any(), anyLong(), any(), any(), any(), any());
    assertFalse(service.isListed(move));
  }

  @Test
  void aDeleteCancelledBetweenTwoItemsLeavesTheList() throws Exception {
    ActionData delete = action("1", ActionType.DELETE);
    start(delete, cancelledBeforeTheSecondItem(delete));

    run(0);

    verify(deleteStorage, times(1)).deleteDocument(any(),
                                                   anyString(),
                                                   anyString(),
                                                   anyBoolean(),
                                                   anyBoolean(),
                                                   anyLong(),
                                                   any(),
                                                   anyLong());
    assertFalse(service.isListed(delete));
  }

  @Test
  void anActionThatFailsLeavesTheList() {
    // no items at all: the loop over them fails
    ActionData delete = start(action("3", ActionType.DELETE), null);

    run(0);

    assertEquals(ActionStatus.FAILED.name(), delete.getStatus());
    assertFalse(service.isListed(delete));
  }

  @Test
  void anActionWhoseThreadBreaksOffLeavesTheList() throws Exception {
    doThrow(new StackOverflowError("the run breaks off")).when(deleteStorage)
                                                         .deleteDocument(any(),
                                                                         anyString(),
                                                                         anyString(),
                                                                         anyBoolean(),
                                                                         anyBoolean(),
                                                                         anyLong(),
                                                                         any(),
                                                                         anyLong());
    ActionData delete = start(action("4", ActionType.DELETE), List.of(item("a")));

    assertThrows(StackOverflowError.class, () -> run(0));

    assertFalse(service.isListed(delete));
  }

  @Test
  void anItemActionLeavesTheListWhenItsThreadEnds() {
    ActionData restore = action("5", ActionType.RESTORE);
    service.executeItemAction(listener, restore, List.of("a"), itemId -> true);
    assertTrue(service.isListed(restore));

    run(0);

    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), restore.getStatus());
    assertFalse(service.isListed(restore));
    assertTrue(service.isOver("5", "john"));
  }

  @Test
  void anItemActionWhoseItemFailsLeavesTheList() {
    ActionData restore = action("5", ActionType.RESTORE);
    service.executeItemAction(listener, restore, List.of("a"), itemId -> {
      throw new IllegalStateException("the item cannot be restored");
    });

    run(0);

    assertEquals(ActionStatus.DONE_WITH_ERRORS.name(), restore.getStatus());
    assertFalse(service.isListed(restore));
  }

  @Test
  void anItemActionCancelledBetweenTwoItemsLeavesTheList() {
    ActionData restore = action("5", ActionType.RESTORE);
    List<String> treated = new ArrayList<>();
    service.executeItemAction(listener, restore, List.of("a", "b"), itemId -> {
      restore.setStatus(ActionStatus.CANCELED.name());
      return treated.add(itemId);
    });

    run(0);

    assertEquals(List.of("a"), treated);
    assertEquals(ActionStatus.CANCELED.name(), restore.getStatus());
    assertFalse(service.isListed(restore));
  }

  @Test
  void aDownloadThatFailsLeavesTheListWithNoArchive() {
    ActionData download = start(action("6", ActionType.DOWNLOAD), List.of());

    try (MockedStatic<JCRDocumentsUtil> util = mockStatic(JCRDocumentsUtil.class, CALLS_REAL_METHODS)) {
      util.when(() -> JCRDocumentsUtil.zipFiles(anyString(), anyString()))
          .thenThrow(new IOException("cannot build the archive"));
      run(0);
    }

    assertEquals(ActionStatus.FAILED.name(), download.getStatus());
    assertFalse(service.isListed(download));
    assertTrue(scheduled.isEmpty());
    assertNull(download.getDownloadZipPath());
  }

  @Test
  void aCancelledDownloadLeavesTheList() {
    ActionData download = start(action("6", ActionType.DOWNLOAD), List.of());
    download.setStatus(ActionStatus.CANCELED.name());

    run(0);

    assertFalse(service.isListed(download));
    assertTrue(scheduled.isEmpty());
    assertNull(download.getDownloadZipPath());
  }

  @Test
  void aDownloadWhoseArchiveIsReadyWaitsForItsPageAnHour() {
    ActionData download = start(action("7", ActionType.DOWNLOAD), List.of());

    run(0);

    assertEquals(ActionStatus.DONE_SUCCESSFULLY.name(), download.getStatus());
    assertTrue(service.isListed(download));
    assertNotNull(download.getDownloadZipPath());
    assertTrue(Files.exists(Path.of(download.getDownloadZipPath())));
    assertEquals(List.of(Duration.ofHours(1)), delays);
  }

  @Test
  void anArchiveNobodyFetchesIsDeletedWithItsActionWhenItsTimeIsOver() {
    ActionData download = start(action("7", ActionType.DOWNLOAD), List.of());
    run(0);
    Path archive = Path.of(download.getDownloadZipPath());

    scheduled.get(0).run();

    assertFalse(Files.exists(archive));
    assertNull(download.getDownloadZipPath());
    assertFalse(service.isListed(download));
  }

  @Test
  void anArchiveBeingFetchedIsNotTouchedWhenItsTimeIsOver() {
    ActionData download = start(action("7", ActionType.DOWNLOAD), List.of());
    run(0);
    // what the fetch does before it reads the file
    Path archive = Path.of(download.takeDownloadZipPath());

    scheduled.get(0).run();

    assertTrue(Files.exists(archive));
    assertFalse(service.isListed(download));
  }

  @Test
  void aDownloadThatEndsOnceTheServiceIsStoppedKeepsNoArchive() throws Exception {
    ActionData download = action("7", ActionType.DOWNLOAD);
    List<String> ready = new ArrayList<>();
    onEvent(download, ActionStatus.DONE_SUCCESSFULLY, () -> ready.addAll(temporaryFiles("downloadzip")));
    start(download, List.of());
    stopped = true;

    run(0);

    assertEquals(1, ready.size(), ready::toString);
    assertTrue(temporaryFiles("downloadzip").isEmpty());
    assertNull(download.getDownloadZipPath());
    assertFalse(service.isListed(download));
  }

  @Test
  void aDownloadFetchedBeforeItsThreadEndsIsNotKept() throws Exception {
    ActionData download = action("7", ActionType.DOWNLOAD);
    onEvent(download, ActionStatus.DONE_SUCCESSFULLY, () -> {
      download.takeDownloadZipPath();
      service.removeActionData(download);
    });
    start(download, List.of());

    run(0);

    assertFalse(service.isListed(download));
    assertTrue(scheduled.isEmpty());
  }

  @Test
  void aDownloadCancelledAsItsArchiveIsToldReadyKeepsNone() throws Exception {
    ActionData download = action("7", ActionType.DOWNLOAD);
    List<Path> archives = new ArrayList<>();
    onEvent(download, ActionStatus.DONE_SUCCESSFULLY, () -> {
      archives.add(Path.of(download.getDownloadZipPath()));
      download.setStatus(ActionStatus.CANCELED.name());
    });
    start(download, List.of());

    run(0);

    assertEquals(1, archives.size());
    assertFalse(Files.exists(archives.get(0)));
    assertFalse(service.isListed(download));
    assertTrue(scheduled.isEmpty());
  }

  @Test
  void aCancellationDeletesTheArchiveOfADownloadThatWaitsForItsPage() throws Exception {
    ActionData download = start(action("7", ActionType.DOWNLOAD), List.of());
    run(0);
    Path archive = Path.of(download.getDownloadZipPath());
    JCRDocumentFileStorage storage = new JCRDocumentFileStorage(null,
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                listener,
                                                                null,
                                                                null,
                                                                null,
                                                                service,
                                                                null,
                                                                null);

    storage.cancelBulkAction("7", "john");

    assertFalse(Files.exists(archive));
    assertEquals(0, storage.getDownloadZipBytes(7, "john").length);
  }

  @Test
  void theEndOfAnActionKeepsTheNewerOneOfTheSameUserAndId() {
    ActionData earlier = start(action("8", ActionType.DELETE), List.of());
    ActionData later = start(action("8", ActionType.DELETE), List.of());

    run(0);

    assertFalse(service.isListed(earlier));
    assertTrue(service.isListed(later));
    assertSame(later, service.getActionData("8", "john"));
  }

  @Test
  void theEndOfAWaitingTimeKeepsTheNewerDownloadOfTheSameUserAndId() {
    start(action("9", ActionType.DOWNLOAD), List.of());
    run(0);
    ActionData later = start(action("9", ActionType.DOWNLOAD), List.of());
    run(1);

    scheduled.get(0).run();

    assertTrue(service.isListed(later));
    assertTrue(Files.exists(Path.of(later.getDownloadZipPath())));
  }

  @Test
  void anImportWorksInNewFoldersAndRemovesThemWhenItEnds() throws Exception {
    // an archive with no file: its corrected copy is built too
    Path archive = tempDir.resolve("archive.zip");
    try (OutputStream output = Files.newOutputStream(archive); ZipOutputStream zip = new ZipOutputStream(output)) {
      zip.putNextEntry(new ZipEntry("empty/"));
      zip.closeEntry();
    }
    UploadService uploadService = mock(UploadService.class);
    UploadResource uploadResource = mock(UploadResource.class);
    when(uploadService.getUploadResource("upload-7")).thenReturn(uploadResource);
    when(uploadResource.getStoreLocation()).thenReturn(archive.toString());
    ActionData imported = action("upload-7", ActionType.IMPORT_ZIP);
    imported.setConflict("ignore");
    List<String> folders = new ArrayList<>();
    onEvent(imported, ActionStatus.CREATING_DOCUMENTS, () -> folders.addAll(importFolders()));
    start(imported, null);

    new ActionThread(null,
                     null,
                     service,
                     listener,
                     uploadService,
                     imported,
                     mock(Node.class),
                     null,
                     mock(Session.class),
                     null,
                     1L).run();

    assertEquals(2, folders.size(), folders::toString);
    assertTrue(folders.stream().allMatch(name -> name.matches("temp_import\\d+")), folders::toString);
    assertTrue(importFolders().isEmpty());
    assertFalse(service.isListed(imported));
  }

  @Test
  void anImportThatFailsLeavesTheList() throws Exception {
    Path notAnArchive = Files.writeString(tempDir.resolve("archive.zip"), "not an archive");
    UploadService uploadService = mock(UploadService.class);
    UploadResource uploadResource = mock(UploadResource.class);
    when(uploadService.getUploadResource("upload-8")).thenReturn(uploadResource);
    when(uploadResource.getStoreLocation()).thenReturn(notAnArchive.toString());
    ActionData imported = action("upload-8", ActionType.IMPORT_ZIP);
    start(imported, null);

    new ActionThread(null,
                     null,
                     service,
                     listener,
                     uploadService,
                     imported,
                     mock(Node.class),
                     null,
                     mock(Session.class),
                     null,
                     1L).run();

    assertEquals(ActionStatus.CANNOT_UNZIP_FILE.name(), imported.getStatus());
    assertTrue(importFolders().isEmpty());
    assertFalse(service.isListed(imported));
  }

  @Test
  void theWaitingTimeRunsOnADaemonThreadStartedAndStoppedWithTheService() throws Exception {
    BulkStorageActionService running = new BulkStorageActionService();
    running.start();
    CountDownLatch ran = new CountDownLatch(1);
    AtomicBoolean daemon = new AtomicBoolean();

    running.schedule(() -> {
      daemon.set(Thread.currentThread().isDaemon());
      ran.countDown();
    }, Duration.ZERO);

    assertTrue(ran.await(10, TimeUnit.SECONDS));
    assertTrue(daemon.get());
    running.stop();
    assertThrows(RejectedExecutionException.class, () -> running.schedule(() -> {
    }, Duration.ZERO));
  }

  private void onEvent(ActionData actionData, ActionStatus status, Runnable reaction) throws Exception {
    doAnswer(invocation -> {
      if (invocation.getArgument(2) == actionData && status.name().equals(actionData.getStatus())) {
        reaction.run();
      }
      return null;
    }).when(listener).broadcast(anyString(), any(), any());
  }

  private List<String> importFolders() {
    return temporaryFiles("temp_import");
  }

  private List<String> temporaryFiles(String prefix) {
    try (Stream<Path> entries = Files.list(tempDir)) {
      return entries.map(entry -> entry.getFileName().toString()).filter(name -> name.startsWith(prefix)).toList();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private ActionData action(String id, ActionType actionType) {
    ActionData actionData = new ActionData();
    actionData.setActionId(id);
    actionData.setActionType(actionType.name());
    actionData.setIdentity(new Identity("john"));
    actions.add(actionData);
    return actionData;
  }

  private ActionData start(ActionData actionData, List<AbstractNode> items) {
    service.executeBulkAction(null,
                              documentStorage,
                              deleteStorage,
                              listener,
                              null,
                              items,
                              actionData,
                              null,
                              Map.of("ownerId", 1L, "destPath", "/Groups/spaces/marketing/Documents/Archive"),
                              1L);
    return actionData;
  }

  private void run(int index) {
    started.get(index).run();
  }

  /** Two items whose action the user cancels once the first one is treated. */
  private static List<AbstractNode> cancelledBeforeTheSecondItem(ActionData actionData) {
    return new AbstractList<>() {
      @Override
      public AbstractNode get(int index) {
        if (index == 1) {
          actionData.setStatus(ActionStatus.CANCELED.name());
        }
        return item(String.valueOf(index));
      }

      @Override
      public int size() {
        return 2;
      }
    };
  }

  private static AbstractNode item(String id) {
    FileNode file = new FileNode();
    file.setId(id);
    file.setPath("/Groups/spaces/marketing/Documents/" + id + ".txt");
    return file;
  }

}
