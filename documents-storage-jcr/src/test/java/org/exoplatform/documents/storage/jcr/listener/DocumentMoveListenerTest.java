/*
 * Copyright (C) 2026 eXo Platform SAS
 *
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.storage.jcr.listener;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Workspace;
import javax.jcr.nodetype.NodeType;
import javax.jcr.observation.Event;
import javax.jcr.observation.EventIterator;
import javax.jcr.observation.ObservationManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.arrival.DocumentArrivalHandler;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.impl.core.observation.EventImpl;
import org.exoplatform.services.jcr.observation.ExtendedEvent;

import jakarta.annotation.PostConstruct;

class DocumentMoveListenerTest {

  private static final String    WORKSPACE  = "collaboration";

  private static final String    TRASH_HOME = "/Trash";

  private static final String    SOURCE     = "/Users/j___/john/Private/folder";

  private static final String    DESTINATION = "/Groups/spaces/team/Documents/folder";

  private TrashStorage           trashStorage;

  private DocumentArrivalHandler arrivalHandler;

  private ExtendedSession        session;

  private ObservationManager     observationManager;

  private DocumentMoveListener   listener;

  @BeforeEach
  void setUp() throws Exception {
    trashStorage = mock(TrashStorage.class);
    arrivalHandler = mock(DocumentArrivalHandler.class);
    RepositoryService repositoryService = mock(RepositoryService.class);
    ManageableRepository repository = mock(ManageableRepository.class);
    RepositoryEntry configuration = mock(RepositoryEntry.class);
    session = mock(ExtendedSession.class);
    Workspace workspace = mock(Workspace.class);
    observationManager = mock(ObservationManager.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(configuration);
    when(configuration.getName()).thenReturn("repository");
    when(configuration.getDefaultWorkspaceName()).thenReturn(WORKSPACE);
    when(repository.getSystemSession(WORKSPACE)).thenReturn(session);
    when(session.getWorkspace()).thenReturn(workspace);
    when(workspace.getObservationManager()).thenReturn(observationManager);
    when(trashStorage.getTrashHomePath()).thenReturn(TRASH_HOME);
    listener = new DocumentMoveListener(trashStorage, arrivalHandler, repositoryService);
    listener.init();
  }

  /**
   * Registered deep on the workspace root, for the moves only, with no
   * node-type filter, which the repository tests against the moved node's
   * parent. The registration is the framework's call: the annotation-removed
   * mutant leaves the listener unregistered, which only the reflective check
   * sees.
   */
  @Test
  void registersOnTheWorkspaceRootForEveryMove() throws Exception {
    verify(observationManager).addEventListener(listener, ExtendedEvent.NODE_MOVED, "/", true, null, null, false);
    assertTrue(DocumentMoveListener.class.getMethod("init").isAnnotationPresent(PostConstruct.class));
  }

  /**
   * A folder moved outside the trash, an nt:folder or an nt:unstructured, keeps
   * its trashed and quarantined descendants' restore paths, whatever the
   * mover; and the move goes to the arrival. Mutant: the restore-path call
   * dropped, or limited to nt:folder.
   */
  @Test
  void aFolderMoveRewritesTheRestorePathsAndGoesToTheArrival() throws Exception {
    for (String type : new String[] { "nt:folder", "nt:unstructured" }) {
      movedNode(DESTINATION, type);

      listener.onEvent(events(move(SOURCE, DESTINATION)));

      verify(trashStorage).updateRestorePath(SOURCE, DESTINATION);
      verify(arrivalHandler).handleMove(WORKSPACE, SOURCE, DESTINATION);
      setUp();
    }
  }

  /**
   * A file's move runs no restore-path statement. Mutant: no folder test.
   */
  @Test
  void aFileMoveRunsNoRestorePathStatement() throws Exception {
    movedNode(DESTINATION + "/report.docx", "nt:file");

    listener.onEvent(events(move(SOURCE + "/report.docx", DESTINATION + "/report.docx")));

    verify(trashStorage, never()).updateRestorePath(anyString(), anyString());
    verify(arrivalHandler).handleMove(WORKSPACE, SOURCE + "/report.docx", DESTINATION + "/report.docx");
  }

  /**
   * A move into the trash and a restore out of it read no node and run no
   * restore-path statement, each end tested; the restore goes to the arrival,
   * which applies D-41. Mutants: either end's test dropped.
   */
  @Test
  void aMoveIntoOrOutOfTheTrashRunsNoRestorePathStatement() throws Exception {
    listener.onEvent(events(move(SOURCE, TRASH_HOME + "/folder"), move(TRASH_HOME + "/folder", DESTINATION)));

    verify(session, never()).getItem(anyString());
    verify(trashStorage, never()).updateRestorePath(anyString(), anyString());
    verify(arrivalHandler).handleMove(WORKSPACE, TRASH_HOME + "/folder", DESTINATION);
  }

  /**
   * A reorder fires NODE_MOVED with no source path: nothing is read, nothing
   * handled. Mutant: the source path's test dropped (a null source path
   * reaches the handlers).
   */
  @Test
  void aReorderIsLeftAlone() throws Exception {
    EventImpl reorder = new EventImpl(ExtendedEvent.NODE_MOVED,
                                      DESTINATION,
                                      "john",
                                      Map.of(ExtendedEvent.SRC_CHILD_REL_PATH, "folder", ExtendedEvent.DEST_CHILD_REL_PATH, "other"));

    listener.onEvent(events(reorder));

    verify(session, never()).getItem(anyString());
    verify(trashStorage, never()).updateRestorePath(any(), any());
    verify(arrivalHandler, never()).handleMove(any(), isNull(), any());
    verify(arrivalHandler, never()).handleMove(any(), anyString(), any());
  }

  /**
   * A rewrite that fails, or an arrival that throws, is logged: the move is
   * not reported failed, the arrival still runs, and the next event is
   * handled. Mutants: either part's catch dropped.
   */
  @Test
  void aFailureIsCaughtPerEventAndPart() throws Exception {
    movedNode(DESTINATION, "nt:folder");
    movedNode("/Groups/spaces/team/Documents/other", "nt:folder");
    doThrow(new RepositoryException("down")).when(trashStorage).updateRestorePath(SOURCE, DESTINATION);
    doThrow(new IllegalStateException("down")).when(arrivalHandler).handleMove(WORKSPACE, SOURCE, DESTINATION);

    assertDoesNotThrow(() -> listener.onEvent(events(move(SOURCE, DESTINATION),
                                                     move(SOURCE + "2", "/Groups/spaces/team/Documents/other"))));

    verify(arrivalHandler).handleMove(WORKSPACE, SOURCE, DESTINATION);
    verify(trashStorage).updateRestorePath(SOURCE + "2", "/Groups/spaces/team/Documents/other");
    verify(arrivalHandler).handleMove(WORKSPACE, SOURCE + "2", "/Groups/spaces/team/Documents/other");
  }

  private void movedNode(String path, String type) throws Exception {
    Node node = mock(Node.class);
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn(type);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
    when(session.getItem(path)).thenReturn(node);
  }

  private static EventImpl move(String source, String destination) {
    return new EventImpl(ExtendedEvent.NODE_MOVED, destination, "john", Map.of(ExtendedEvent.SRC_ABS_PATH, source));
  }

  private static EventIterator events(Event... events) {
    Iterator<Event> iterator = Arrays.asList(events).iterator();
    EventIterator eventIterator = mock(EventIterator.class);
    when(eventIterator.hasNext()).thenAnswer(invocation -> iterator.hasNext());
    when(eventIterator.nextEvent()).thenAnswer(invocation -> iterator.next());
    return eventIterator;
  }

}
