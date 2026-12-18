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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Workspace;
import javax.jcr.nodetype.NodeType;
import javax.jcr.observation.Event;
import javax.jcr.observation.EventIterator;
import javax.jcr.observation.ObservationManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.arrival.DocumentArrivalHandler;
import org.exoplatform.documents.storage.jcr.arrival.RestoreToOwnDrive;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkActionActor;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.impl.core.observation.EventImpl;
import org.exoplatform.services.jcr.observation.ExtendedEvent;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;

import jakarta.annotation.PostConstruct;

class DocumentMoveListenerTest {

  private static final String    WORKSPACE  = "collaboration";

  private static final String    TRASH_HOME = "/Trash";

  private static final String    SOURCE     = "/Users/j___/john/Private/folder";

  private static final String    DESTINATION = "/Groups/spaces/team/Documents/folder";

  /** john's identity as the platform builds it from his id */
  private static final Identity  JOHN        = new Identity("john");

  private TrashStorage           trashStorage;

  private DocumentArrivalHandler arrivalHandler;

  private ExtendedSession        session;

  private ObservationManager     observationManager;

  private DocumentMoveListener   listener;

  private UserACL                userACL;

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
    userACL = mock(UserACL.class);
    when(userACL.getUserIdentity("john")).thenReturn(JOHN);
    listener = new DocumentMoveListener(trashStorage, arrivalHandler, repositoryService, userACL);
    listener.init();
    ConversationState.setCurrent(null);
  }

  @AfterEach
  void tearDown() {
    ConversationState.setCurrent(null);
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
      verify(arrivalHandler).handleMove(WORKSPACE, SOURCE, DESTINATION, JOHN, false);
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
    verify(arrivalHandler).handleMove(WORKSPACE, SOURCE + "/report.docx", DESTINATION + "/report.docx", JOHN, false);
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
    verify(arrivalHandler).handleMove(WORKSPACE, TRASH_HOME + "/folder", DESTINATION, JOHN, false);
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
    verify(arrivalHandler, never()).handleMove(any(), isNull(), any(), any(), anyBoolean());
    verify(arrivalHandler, never()).handleMove(any(), anyString(), any(), any(), anyBoolean());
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
    doThrow(new IllegalStateException("down")).when(arrivalHandler).handleMove(WORKSPACE, SOURCE, DESTINATION, JOHN, false);

    assertDoesNotThrow(() -> listener.onEvent(events(move(SOURCE, DESTINATION),
                                                     move(SOURCE + "2", "/Groups/spaces/team/Documents/other"))));

    verify(arrivalHandler).handleMove(WORKSPACE, SOURCE, DESTINATION, JOHN, false);
    verify(trashStorage).updateRestorePath(SOURCE + "2", "/Groups/spaces/team/Documents/other");
    verify(arrivalHandler).handleMove(WORKSPACE, SOURCE + "2", "/Groups/spaces/team/Documents/other", JOHN, false);
  }

  /**
   * A node the Recycle Bin puts back in the drive it was deleted from goes to
   * the arrival named so, by the path it is put back at; another move of the
   * same save does not (481581). Mutants: the mark never passed; the mark read
   * by the source path.
   */
  @Test
  void aNodeTheBinPutsBackInItsOwnDriveGoesToTheArrivalNamedSo() {
    // the second move's source is held, its destination is not: a mark read by the source would invert both
    RestoreToOwnDrive.hold(List.of(DESTINATION, TRASH_HOME + "/other"));
    try {
      listener.onEvent(events(move(TRASH_HOME + "/folder", DESTINATION),
                              move(TRASH_HOME + "/other", "/Groups/spaces/team/Documents/other")));
    } finally {
      RestoreToOwnDrive.clear();
    }

    verify(arrivalHandler).handleMove(WORKSPACE, TRASH_HOME + "/folder", DESTINATION, JOHN, true);
    verify(arrivalHandler).handleMove(WORKSPACE, TRASH_HOME + "/other", "/Groups/spaces/team/Documents/other", JOHN, false);
  }

  /**
   * A move saved through a user's session, on a thread whose identity is
   * that user's, the request's: the move is that identity's, with the
   * memberships the request runs with, nothing built. Mutant: the thread's
   * identity ignored (the identity built again).
   */
  @Test
  void aUsersMoveIsTheirsThroughTheThreadsIdentity() throws Exception {
    Identity requestIdentity = new Identity("john");
    ConversationState.setCurrent(new ConversationState(requestIdentity));

    listener.onEvent(events(move(SOURCE, TRASH_HOME + "/folder", "john")));

    verify(arrivalHandler).handleMove(eq(WORKSPACE), eq(SOURCE), eq(TRASH_HOME + "/folder"), same(requestIdentity), eq(false));
    verifyNoInteractions(userACL);
  }

  /**
   * A move saved through a user's session on a thread whose identity is
   * another's, or none, as a bulk move on a pool thread: the move is the
   * session's user's, their identity built from their id. Mutant: the
   * thread's identity taken whoever it names.
   */
  @Test
  void aUsersMoveOnAThreadOfAnotherIsTheirsBuiltFromTheirId() throws Exception {
    ConversationState.setCurrent(new ConversationState(new Identity("mary")));

    listener.onEvent(events(move(SOURCE, TRASH_HOME + "/folder", "john")));

    verify(arrivalHandler).handleMove(WORKSPACE, SOURCE, TRASH_HOME + "/folder", JOHN, false);
  }

  /**
   * A move saved through a system session, on a thread whose identity is a
   * user's (a service's move made on that user's request): the move is that
   * user's. The repository gives a system session's event the system user,
   * pinned by {@code DocumentMoveRepositoryTest}. Mutant: a system session's
   * move read as nobody's.
   */
  @Test
  void aSystemSessionMoveIsTheThreadsUsers() throws Exception {
    Identity requestIdentity = new Identity("john");
    ConversationState.setCurrent(new ConversationState(requestIdentity));

    listener.onEvent(events(move(SOURCE, TRASH_HOME + "/folder", IdentityConstants.SYSTEM)));

    verify(arrivalHandler).handleMove(eq(WORKSPACE), eq(SOURCE), eq(TRASH_HOME + "/folder"), same(requestIdentity), eq(false));
  }

  /**
   * A move saved through a system session on a documents bulk-action thread,
   * which carries no ConversationState, a bulk restore from the trash, is the
   * action's user's, built from their id (55581 D-26's holder; 55581 #28c, the restore); the
   * thread's user, when there is one, comes first; an anonymous actor is
   * nobody. Mutants: the holder not read; the holder read before the
   * thread's user; its user taken without checking it is a user's.
   */
  @Test
  void aSystemSessionMoveOnABulkActionThreadIsTheActionsUsers() throws Exception {
    BulkActionActor.set("john");
    try {
      listener.onEvent(events(move(SOURCE, TRASH_HOME + "/folder", IdentityConstants.SYSTEM)));
      verify(arrivalHandler).handleMove(eq(WORKSPACE), eq(SOURCE), eq(TRASH_HOME + "/folder"), same(JOHN), eq(false));

      Identity requestIdentity = new Identity("mary");
      ConversationState.setCurrent(new ConversationState(requestIdentity));
      listener.onEvent(events(move(SOURCE, TRASH_HOME + "/other", IdentityConstants.SYSTEM)));
      verify(arrivalHandler).handleMove(eq(WORKSPACE), eq(SOURCE), eq(TRASH_HOME + "/other"), same(requestIdentity), eq(false));

      ConversationState.setCurrent(null);
      BulkActionActor.set(IdentityConstants.ANONIM);
      listener.onEvent(events(move(SOURCE, TRASH_HOME + "/third", IdentityConstants.SYSTEM)));
      verify(arrivalHandler).handleMove(eq(WORKSPACE), eq(SOURCE), eq(TRASH_HOME + "/third"), isNull(), eq(false));
      verify(userACL, never()).getUserIdentity(IdentityConstants.ANONIM);
    } finally {
      BulkActionActor.clear();
    }
  }

  /**
   * A move saved through a system session on a thread with no user, with an
   * anonymous one or with the system's, and a move saved by an anonymous
   * session: no user is identified, nothing built. Mutants: the
   * thread's identity taken without checking it is a user's; an anonymous
   * event user read as a user.
   */
  @Test
  void aMoveWithNoUserIsNobodys() throws Exception {
    for (Identity threadIdentity : new Identity[] { null,
                                                    new Identity(IdentityConstants.ANONIM),
                                                    new Identity(IdentityConstants.SYSTEM) }) {
      for (String eventUser : new String[] { IdentityConstants.SYSTEM, IdentityConstants.ANONIM }) {
        ConversationState.setCurrent(threadIdentity == null ? null : new ConversationState(threadIdentity));

        listener.onEvent(events(move(SOURCE, TRASH_HOME + "/folder", eventUser)));

        verify(arrivalHandler).handleMove(eq(WORKSPACE), eq(SOURCE), eq(TRASH_HOME + "/folder"), isNull(), eq(false));
        verifyNoInteractions(userACL);
        setUp();
      }
    }
  }

  /**
   * A mover whose identity cannot be built is nobody: the platform's identity
   * cache answers null when the authenticator fails, and the move goes to the
   * arrival for no identified user, whose nodes then keep their lists. A
   * failure of the cache's own read is caught the same way, and the move is
   * not reported failed. Mutant: that failure not caught where the identity
   * is read (the arrival never runs).
   */
  @Test
  void aMoverWhoseIdentityCannotBeBuiltIsNobody() throws Exception {
    when(userACL.getUserIdentity("john")).thenReturn(null);

    listener.onEvent(events(move(SOURCE, TRASH_HOME + "/folder")));

    verify(arrivalHandler).handleMove(eq(WORKSPACE), eq(SOURCE), eq(TRASH_HOME + "/folder"), isNull(), eq(false));

    setUp();
    when(userACL.getUserIdentity("john")).thenThrow(new IllegalStateException("cache down"));

    assertDoesNotThrow(() -> listener.onEvent(events(move(SOURCE, TRASH_HOME + "/folder"))));

    verify(arrivalHandler).handleMove(eq(WORKSPACE), eq(SOURCE), eq(TRASH_HOME + "/folder"), isNull(), eq(false));
  }

  private void movedNode(String path, String type) throws Exception {
    Node node = mock(Node.class);
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn(type);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
    when(session.getItem(path)).thenReturn(node);
  }

  private static EventImpl move(String source, String destination) {
    return move(source, destination, "john");
  }

  private static EventImpl move(String source, String destination, String userId) {
    return new EventImpl(ExtendedEvent.NODE_MOVED, destination, userId, Map.of(ExtendedEvent.SRC_ABS_PATH, source));
  }

  private static EventIterator events(Event... events) {
    Iterator<Event> iterator = Arrays.asList(events).iterator();
    EventIterator eventIterator = mock(EventIterator.class);
    when(eventIterator.hasNext()).thenAnswer(invocation -> iterator.hasNext());
    when(eventIterator.nextEvent()).thenAnswer(invocation -> iterator.next());
    return eventIterator;
  }

}
