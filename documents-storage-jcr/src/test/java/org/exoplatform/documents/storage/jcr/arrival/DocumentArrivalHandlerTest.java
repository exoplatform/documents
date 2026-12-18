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
package org.exoplatform.documents.storage.jcr.arrival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.model.RestoredNode;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.ArrivalOrigin;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.documents.security.NodeArrivalOutcome;
import org.exoplatform.services.cms.documents.security.NodeArrivalRequest;
import org.exoplatform.services.cms.documents.security.NodeArrivalStatus;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.impl.core.LocationFactory;
import org.exoplatform.services.jcr.impl.core.NamespaceRegistryImpl;
import org.exoplatform.services.jcr.impl.core.query.DefaultQueryNodeFactory;
import org.exoplatform.services.jcr.impl.core.query.LocationStepQueryNode;
import org.exoplatform.services.jcr.impl.core.query.QueryConstants;
import org.exoplatform.services.jcr.impl.core.query.QueryRootNode;
import org.exoplatform.services.jcr.impl.core.query.RelationQueryNode;
import org.exoplatform.services.jcr.impl.core.query.TraversingQueryNodeVisitor;
import org.exoplatform.services.jcr.impl.core.query.sql.JCRSQLQueryBuilder;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.space.model.Space;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * {@link DocumentArrivalHandler} over a mocked repository and a mocked ecms
 * helper: which nodes it hands to {@link DocumentArrival}, with which rules,
 * in which order, and what it records. The helper's own rules are ecms's,
 * pinned there.
 */
class DocumentArrivalHandlerTest {

  private static final String              WORKSPACE  = "collaboration";

  private static final String              TRASH_HOME = "/Trash";

  private static final String              DRIVE      = "/Groups/spaces/team";

  private static final String              RESTORED   = DRIVE + "/Documents/restored";

  private static final String              SOURCE     = "/Users/j___/john/Private/report.docx";

  /** The user who moves the nodes */
  private static final Identity            JOHN       = new Identity("john");

  /** A list giving the space's managers every right: the space keeps the node */
  private static final Map<String, List<String>> KEPT_LIST = Map.of("manager:/spaces/team",
                                                                     List.of("read", "add_node", "set_property", "remove"),
                                                                     "john",
                                                                     List.of("read", "add_node", "set_property", "remove"));

  /** A personal document's list, shared with the space for reading */
  private static final Map<String, List<String>> PERSONAL_LIST = Map.of("john",
                                                                         List.of("read", "add_node", "set_property", "remove"),
                                                                         "*:/spaces/team",
                                                                         List.of("read"));

  private ExtendedSession                  session;

  private DocumentArrival                  arrival;

  private DocumentSpaceGuard               guard;

  private ArrivalFailureRecorder           recorder;

  private Space                            space;

  private final Map<String, ExtendedNode>  nodesById  = new HashMap<>();

  private final Map<String, Map<String, List<String>>> listsById = new HashMap<>();

  private final List<String>               failingReads = new ArrayList<>();

  private final List<NodeArrivalRequest>   requests   = new ArrayList<>();

  private final List<ArrivalFailureRecord> records    = new ArrayList<>();

  private Function<NodeArrivalRequest, NodeArrivalOutcome> outcomes;

  private List<RestoredNode>               selection;

  private boolean                          selectionFails;

  private DocumentArrivalHandler           handler;

  private final ListAppender<ILoggingEvent> logged    = new ListAppender<>();

  @BeforeEach
  void setUp() throws Exception {
    TrashStorage trashStorage = mock(TrashStorage.class);
    when(trashStorage.getTrashHomePath()).thenReturn(TRASH_HOME);
    RepositoryService repositoryService = mock(RepositoryService.class);
    ManageableRepository repository = mock(ManageableRepository.class);
    RepositoryEntry configuration = mock(RepositoryEntry.class);
    session = mock(ExtendedSession.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(configuration);
    when(configuration.getName()).thenReturn("repository");
    when(repository.getSystemSession(WORKSPACE)).thenReturn(session);
    when(session.getNodeByIdentifier(anyString())).thenAnswer(invocation -> {
      ExtendedNode node = nodesById.get(invocation.<String> getArgument(0));
      if (node == null) {
        throw new ItemNotFoundException(invocation.<String> getArgument(0));
      }
      return node;
    });
    arrival = mock(DocumentArrival.class);
    guard = mock(DocumentSpaceGuard.class);
    recorder = mock(ArrivalFailureRecorder.class);
    space = mock(Space.class);
    when(space.getSpaceId()).thenReturn(12L);
    when(guard.getDriveRootOf(anyString())).thenAnswer(invocation -> {
      String path = invocation.getArgument(0);
      return path.startsWith("/Groups/spaces/") ? "/Groups/spaces/" + path.split("/")[3] : null;
    });
    when(guard.getAccessList(any())).thenAnswer(invocation -> {
      String id = ((ExtendedNode) invocation.getArgument(0)).getIdentifier();
      if (failingReads.contains(id)) {
        throw new RepositoryException("read failed");
      }
      return listsById.get(id);
    });
    when(arrival.isKeptBySpace(any(), eq(space))).thenAnswer(invocation -> {
      Map<String, List<String>> list = invocation.getArgument(0);
      return list != null && list.containsKey("manager:/spaces/team");
    });
    when(arrival.handleNode(any())).thenAnswer(invocation -> {
      NodeArrivalRequest request = invocation.getArgument(0);
      requests.add(request);
      return outcomes.apply(request);
    });
    when(recorder.record(any())).thenAnswer(invocation -> {
      records.add(invocation.getArgument(0));
      return "key";
    });
    outcomes = request -> NodeArrivalOutcome.of(NodeArrivalStatus.WRITTEN, request.expectedList());
    logged.start();
    ((Logger) LoggerFactory.getLogger(DocumentArrivalHandler.class)).addAppender(logged);
    handler = new DocumentArrivalHandler(trashStorage, repositoryService) {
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
      List<RestoredNode> select(ExtendedSession systemSession, String restoredPath) throws RepositoryException {
        if (selectionFails) {
          throw new RepositoryException("no index");
        }
        return selection;
      }
    };
  }

  @AfterEach
  void tearDown() {
    ((Logger) LoggerFactory.getLogger(DocumentArrivalHandler.class)).detachAppender(logged);
  }

  // ---------------------------------------------------------------- moves

  /**
   * A move into a space's drive from outside it runs the arrival on the moved
   * node, in the space of its folder, for its mover, from its source path in
   * the move's workspace, no warning logged. Mutants: the arrival call
   * dropped; the origin built without the mover or with the destination
   * path.
   */
  @Test
  void aMoveIntoASpaceDriveArrives() throws Exception {
    ExtendedNode folder = node("folder", DRIVE + "/Documents", null);
    ExtendedNode moved = node("moved", DRIVE + "/Documents/report.docx", folder);
    when(session.getItem(moved.getPath())).thenReturn(moved);
    when(arrival.getArrivalSpace(SOURCE, folder)).thenReturn(space);

    handler.handleMove(WORKSPACE, SOURCE, moved.getPath(), JOHN);

    verify(arrival).arrive(WORKSPACE, "moved", space, ArrivalOrigin.of(JOHN, WORKSPACE, SOURCE));
    assertTrue(warnings().isEmpty(), warnings().toString());
  }

  /**
   * A move no user is identified for (a system session with no user on its
   * thread, an anonymous one) arrives for no identified user, every node
   * carrying its own list keeping it without its owner's entries, and a
   * warning names the move. Mutants: the arrival skipped for no user; the
   * warning dropped.
   */
  @Test
  void aMoveWithNoIdentifiedMoverArrivesForNoUserAndIsLogged() throws Exception {
    ExtendedNode folder = node("folder", DRIVE + "/Documents", null);
    ExtendedNode moved = node("moved", DRIVE + "/Documents/report.docx", folder);
    when(session.getItem(moved.getPath())).thenReturn(moved);
    when(arrival.getArrivalSpace(SOURCE, folder)).thenReturn(space);

    handler.handleMove(WORKSPACE, SOURCE, moved.getPath(), null);

    verify(arrival).arrive(WORKSPACE, "moved", space, ArrivalOrigin.of(null, WORKSPACE, SOURCE));
    List<String> warnings = warnings();
    assertEquals(1, warnings.size(), warnings.toString());
    assertTrue(warnings.get(0).contains(SOURCE) && warnings.get(0).contains(moved.getPath()), warnings.get(0));
  }

  /**
   * A move whose destination lies in no space's drive, or whose source lies in
   * the same drive (a rename, a move inside the drive), reads nothing. Mutant:
   * either test dropped (the node is read).
   */
  @Test
  void aMoveOutsideEveryDriveOrInsideItsDriveReadsNothing() throws Exception {
    handler.handleMove(WORKSPACE, DRIVE + "/Documents/a.docx", "/Users/j___/john/Private/a.docx", JOHN);
    handler.handleMove(WORKSPACE, DRIVE + "/Documents/a.docx", DRIVE + "/Documents/sub/a.docx", JOHN);

    verify(session, never()).getItem(anyString());
    verify(arrival, never()).arrive(any(), any(), any(), any());
  }

  /**
   * A move between two spaces arrives in the destination's: the drives are
   * compared by segment, not by prefix, whichever space's name starts the
   * other's. Mutant: a prefix test (a source in team2 reads as lying in
   * team's drive).
   */
  @Test
  void aMoveFromASpaceWhoseNameStartsTheSameArrives() throws Exception {
    ExtendedNode folder = node("folder", DRIVE + "/Documents", null);
    ExtendedNode moved = node("moved", DRIVE + "/Documents/a.docx", folder);
    when(session.getItem(moved.getPath())).thenReturn(moved);
    when(arrival.getArrivalSpace("/Groups/spaces/team2/Documents/a.docx", folder)).thenReturn(space);

    handler.handleMove(WORKSPACE, "/Groups/spaces/team2/Documents/a.docx", moved.getPath(), JOHN);

    verify(arrival).arrive(WORKSPACE, "moved", space, ArrivalOrigin.of(JOHN, WORKSPACE, "/Groups/spaces/team2/Documents/a.docx"));
  }

  /**
   * A node whose space cannot be resolved keeps its lists, and is recorded as
   * an arrival with its drive, its folder and its origin, the mover and the
   * source path, for the retry to decide again. Mutants: the record dropped;
   * recorded without its origin.
   */
  @Test
  void aMoveWhoseSpaceCannotBeResolvedIsRecorded() throws Exception {
    ExtendedNode folder = node("folder", DRIVE + "/Documents", null);
    ExtendedNode moved = node("moved", DRIVE + "/Documents/report.docx", folder);
    when(session.getItem(moved.getPath())).thenReturn(moved);
    when(arrival.getArrivalSpace(SOURCE, folder)).thenThrow(new RepositoryException("down"));

    handler.handleMove(WORKSPACE, SOURCE, moved.getPath(), JOHN);

    verify(arrival, never()).arrive(any(), any(), any(), any());
    assertEquals(List.of(ArrivalFailureRecord.arrival("moved", WORKSPACE, DRIVE, "folder", null, ArrivalOrigin.of(JOHN, WORKSPACE, SOURCE))),
                 records);
  }

  /**
   * A move whose folder lies in no space by its space's resolution arrives
   * nowhere. Mutant: the null test dropped.
   */
  @Test
  void aMoveWithNoArrivalSpaceRunsNoArrival() throws Exception {
    ExtendedNode folder = node("folder", DRIVE + "/Documents", null);
    ExtendedNode moved = node("moved", DRIVE + "/Documents/report.docx", folder);
    when(session.getItem(moved.getPath())).thenReturn(moved);

    handler.handleMove(WORKSPACE, SOURCE, moved.getPath(), JOHN);

    verify(arrival, never()).arrive(any(), any(), any(), any());
    assertTrue(records.isEmpty());
  }

  // ---------------------------------------------------------------- restores (D-41)

  /**
   * A restore from the trash or the quarantine is D-41's, never a plain
   * arrival: the node the space keeps keeps its list under 480367's rule,
   * source restore, written only while its list is the one read. Mutants:
   * either home's test dropped (the arrival runs), the verdict ignored.
   */
  @Test
  void aRestoreFromTheTrashOrTheQuarantineKeepsASpaceDocument() throws Exception {
    for (String source : List.of(TRASH_HOME + "/restored", TrashStorage.QUARANTINE_ROOT + "/restored")) {
      restoredFolder(true, KEPT_LIST);
      selection = List.of();

      handler.handleMove(WORKSPACE, source, RESTORED, JOHN);

      assertEquals(List.of(request("restored", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, KEPT_LIST)),
                   requests);
      verify(arrival, never()).arrive(any(), any(), any(), any());
      requests.clear();
    }
  }

  /**
   * A personal document carried in, shared read-only with the space, arrives:
   * the landing folder's entries, source arrival, for the user who restored
   * it, from its path in the trash, whose read of it decides the merge as for
   * a move (55581 #28c, the restore). Mutants: the verdict inverted; the restorer not passed;
   * the step naming no origin.
   */
  @Test
  void aRestoredPersonalDocumentArrivesWithTheLandingFolder() throws Exception {
    restoredFolder(true, PERSONAL_LIST);
    selection = List.of();

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertEquals(List.of(request("restored", NodeArrivalStep.arrival("landing", fromTrash("restored")), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST)),
                 requests);
  }

  /**
   * A restore by no identified user names no reader: its step merges nothing,
   * and the restore is logged. Mutant: the warning dropped.
   */
  @Test
  void aRestoreForNoIdentifiedUserNamesNoReader() throws Exception {
    restoredFolder(true, PERSONAL_LIST);
    selection = List.of();

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, null);

    assertEquals(List.of(request("restored",
                                 NodeArrivalStep.arrival("landing", ArrivalOrigin.of(null, WORKSPACE, TRASH_HOME + "/restored")),
                                 DocumentArrival.SOURCE_ARRIVAL,
                                 PERSONAL_LIST)),
                 requests);
    assertTrue(warnings().stream().anyMatch(warning -> warning.contains("for no identified user")), warnings().toString());
  }

  /**
   * Top-down, whatever order the statement answers in; an arriving node takes
   * the entries of its nearest ancestor the space keeps, an arriving ancestor
   * in between passed over, and one with no kept ancestor the landing
   * folder's; a node a wildcard segment selects outside the restored path is
   * left out. The restored folder carries no list: it is not handled. Each
   * node's list is served as the writes before it left it: an arriving node,
   * once merged, reads as the space's, so a node below it that took its
   * ancestors' verdicts from their lists read again would take its entries.
   * Mutants: no sort (a child before its folder), the nearest kept ancestor
   * replaced by the landing folder, the path filter dropped, the ancestors'
   * verdicts decided again at a descendant's turn.
   */
  @Test
  void aRestoreHandlesItsNodesTopDownFromTheirKeptAncestor() throws Exception {
    outcomes = request -> {
      if (request.steps().get(0).folderId() != null) {
        listsById.put(request.nodeId(), KEPT_LIST);
      }
      return NodeArrivalOutcome.of(NodeArrivalStatus.WRITTEN, request.expectedList());
    };
    restoredFolder(false, null);
    restored("kept", RESTORED + "/kept", KEPT_LIST);
    restored("arriving", RESTORED + "/kept/arriving", PERSONAL_LIST);
    restored("deep", RESTORED + "/kept/arriving/deep.docx", PERSONAL_LIST);
    restored("alone", RESTORED + "/alone.docx", PERSONAL_LIST);
    restored("outside", RESTORED + "x/outside.docx", PERSONAL_LIST);
    selection = new ArrayList<>(List.of(selected("deep"), selected("outside"), selected("alone"), selected("arriving"), selected("kept")));

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertEquals(List.of(request("alone", NodeArrivalStep.arrival("landing", fromTrash("alone")), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST),
                         request("kept", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, KEPT_LIST),
                         request("arriving", NodeArrivalStep.arrival("kept", fromTrash("arriving")), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST),
                         request("deep", NodeArrivalStep.arrival("kept", fromTrash("deep")), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST)),
                 requests);
    assertTrue(records.isEmpty());
  }

  // ---------------------------------------------------------------- restores to the node's own drive (481581)

  /**
   * The Recycle Bin bringing a subtree back to the drive it was deleted from
   * is no arrival: every node that carries its own list keeps it under
   * 480367's rule, source restore, whether the space keeps it or not, top-down,
   * none taking a folder's entries or waiting on a kept ancestor. Mutants: the
   * mark ignored (the arrival steps of D-41 come back); the kept test alone
   * deciding the step.
   */
  @Test
  void aRestoreToItsOwnDriveKeepsEveryListUnderTheCreatorRule() throws Exception {
    restoredFolder(false, null);
    restored("kept", RESTORED + "/kept", KEPT_LIST);
    restored("arriving", RESTORED + "/kept/arriving", PERSONAL_LIST);
    restored("deep", RESTORED + "/kept/arriving/deep.docx", PERSONAL_LIST);
    restored("alone", RESTORED + "/alone.docx", PERSONAL_LIST);
    selection = new ArrayList<>(List.of(selected("deep"), selected("alone"), selected("arriving"), selected("kept")));

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN, true);

    assertEquals(List.of(request("alone", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, PERSONAL_LIST),
                         request("kept", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, KEPT_LIST),
                         request("arriving", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, PERSONAL_LIST),
                         request("deep", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, PERSONAL_LIST)),
                 requests);
    assertTrue(records.isEmpty());
  }

  /**
   * Back to its own drive, a node's handling needs no restorer: no warning
   * names one missing. Mutant: the warning of D-41's restore kept.
   */
  @Test
  void aRestoreToItsOwnDriveForNoIdentifiedUserIsNotWarned() throws Exception {
    restoredFolder(true, PERSONAL_LIST);
    selection = List.of();

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, null, true);

    assertEquals(List.of(request("restored", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, PERSONAL_LIST)), requests);
    assertTrue(warnings().stream().noneMatch(warning -> warning.contains("for no identified user")), warnings().toString());
  }

  /**
   * A failure of a restore to the node's own drive is recorded as such, for
   * the retry to apply 480367's rule alone; so is a node whose read failed.
   * Mutants: the mark left out of either record.
   */
  @Test
  void aFailedRestoreToItsOwnDriveIsRecordedAsSuch() throws Exception {
    restoredFolder(true, PERSONAL_LIST);
    selection = List.of();
    outcomes = request -> NodeArrivalOutcome.of(NodeArrivalStatus.CHANGED, PERSONAL_LIST);

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN, true);

    assertEquals(List.of(ArrivalFailureRecord.restore("restored", WORKSPACE, DRIVE, PERSONAL_LIST, "landing", null, fromTrash("restored"), true)),
                 records);
    records.clear();
    outcomes = request -> NodeArrivalOutcome.of(NodeArrivalStatus.FAILED, null);

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN, true);

    assertEquals(List.of(ArrivalFailureRecord.restore("restored", WORKSPACE, DRIVE, null, "landing", null, fromTrash("restored"), true)),
                 records);
  }

  /**
   * Back to its own drive, a restore whose selection and walk fail records the
   * restored node as such. Mutant: the mark left out of that record.
   */
  @Test
  void aRestoreToItsOwnDriveWhoseSelectionAndWalkFailRecordsItAsSuch() throws Exception {
    ExtendedNode restored = restoredFolder(true, PERSONAL_LIST);
    when(restored.getNodes()).thenThrow(new RepositoryException("down"));
    selectionFails = true;

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN, true);

    assertTrue(requests.isEmpty());
    assertEquals(List.of(ArrivalFailureRecord.restore("restored", WORKSPACE, DRIVE, null, "landing", null, fromTrash("restored"), true)),
                 records);
  }

  /**
   * Back to its own drive, a node whose read fails is recorded as such, and so
   * is its child, which still waits whole: its creator's entry is decided on
   * its folder's list, the folder's own handled first. A node deeper down,
   * which takes no folder's entries, waits on no ancestor of unknown verdict:
   * it gets 480367's rule at once and nothing is recorded for it. Mutants: the
   * mark left out of either record; the dependency taken for a node back in
   * its own drive (the deeper node recorded).
   */
  @Test
  void aRestoreToItsOwnDriveRecordsAnUnreadNodeAndItsChildAsSuchAndWaitsOnNoOtherAncestor() throws Exception {
    restoredFolder(false, null);
    restored("unread", RESTORED + "/unread", PERSONAL_LIST);
    failingReads.add("unread");
    restored("child", RESTORED + "/unread/child", PERSONAL_LIST);
    restored("deep", RESTORED + "/unread/child/deep.docx", PERSONAL_LIST);
    restored("deepKept", RESTORED + "/unread/child/kept.docx", KEPT_LIST);
    selection = List.of(selected("unread"), selected("child"), selected("deep"), selected("deepKept"));

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN, true);

    assertEquals(List.of(request("deep", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, PERSONAL_LIST),
                         request("deepKept", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, KEPT_LIST)),
                 requests);
    assertEquals(List.of(ArrivalFailureRecord.restore("unread", WORKSPACE, DRIVE, null, "landing", null, fromTrash("unread"), true),
                         ArrivalFailureRecord.restore("child", WORKSPACE, DRIVE, null, "landing", null, fromTrash("child"), true)),
                 records);
  }

  /**
   * Back to its own drive, a kept folder whose write fails is recorded as
   * such, and the nodes below it, which take no folder's entries, are handled
   * at once with nothing recorded. Mutant: the dependency taken for a node
   * back in its own drive (the node below recorded as waiting on the folder).
   */
  @Test
  void aRestoreToItsOwnDriveWaitsOnNoKeptFolderWhoseWriteFails() throws Exception {
    restoredFolder(true, KEPT_LIST);
    restored("below", RESTORED + "/below.docx", PERSONAL_LIST);
    selection = List.of(selected("below"));
    outcomes = request -> "restored".equals(request.nodeId()) ? NodeArrivalOutcome.of(NodeArrivalStatus.FAILED, KEPT_LIST)
                                                              : NodeArrivalOutcome.of(NodeArrivalStatus.WRITTEN,
                                                                                      request.expectedList());

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN, true);

    assertEquals(List.of(request("restored", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, KEPT_LIST),
                         request("below", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, PERSONAL_LIST)),
                 requests);
    assertEquals(List.of(ArrivalFailureRecord.restore("restored", WORKSPACE, DRIVE, KEPT_LIST, "landing", null, fromTrash("restored"), true)),
                 records);
  }

  /**
   * When the statement fails, the subtree is walked: the restored node's
   * descendants that carry their own list are handled. Mutant: no walk.
   */
  @Test
  void aRestoreWalksTheSubtreeWhenTheStatementFails() throws Exception {
    ExtendedNode restored = restoredFolder(false, null);
    ExtendedNode child = restored("child", RESTORED + "/child.docx", PERSONAL_LIST);
    when(child.isNodeType("exo:privilegeable")).thenReturn(true);
    NodeIterator children = iterator(child);
    when(restored.getNodes()).thenReturn(children);
    NodeIterator none = iterator();
    when(child.getNodes()).thenReturn(none);
    selectionFails = true;

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertEquals(List.of(request("child", NodeArrivalStep.arrival("landing", fromTrash("child")), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST)),
                 requests);
  }

  /**
   * When the walk fails too, the restored node alone is recorded, with no
   * list and the landing folder: its descendants are neither handled nor
   * recorded. Mutant: the record dropped.
   */
  @Test
  void aRestoreWhoseSelectionAndWalkFailRecordsTheRestoredNode() throws Exception {
    ExtendedNode restored = restoredFolder(true, PERSONAL_LIST);
    when(restored.getNodes()).thenThrow(new RepositoryException("down"));
    selectionFails = true;

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertTrue(requests.isEmpty());
    assertEquals(List.of(ArrivalFailureRecord.restore("restored", WORKSPACE, DRIVE, null, "landing", null, fromTrash("restored"))), records);
  }

  /**
   * A restore whose landing folder resolves to no space handles nothing.
   * Mutant: the null test dropped.
   */
  @Test
  void aRestoreInNoSpaceHandlesNothing() throws Exception {
    restoredFolder(true, PERSONAL_LIST);
    when(guard.getDocumentSpace(any())).thenReturn(null);
    selection = List.of();

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertTrue(requests.isEmpty());
    assertTrue(records.isEmpty());
  }

  /**
   * A kept folder whose write fails: an arriving node below it loses its
   * creator's entry at once, its merge waits, recorded with that folder as its
   * kept ancestor; a kept node below it is handled at once. Mutants: the
   * dependency ignored (the arriving node merges the failed folder's
   * entries), no record.
   */
  @Test
  void aKeptFolderWhoseWriteFailsHoldsTheMergeOfTheNodesThatTakeItsEntries() throws Exception {
    restoredFolder(true, KEPT_LIST);
    restored("arriving", RESTORED + "/arriving.docx", PERSONAL_LIST);
    restored("keptChild", RESTORED + "/kept.docx", KEPT_LIST);
    selection = List.of(selected("arriving"), selected("keptChild"));
    outcomes = request -> "restored".equals(request.nodeId()) ? NodeArrivalOutcome.of(NodeArrivalStatus.FAILED, KEPT_LIST)
                                                              : NodeArrivalOutcome.of(NodeArrivalStatus.WRITTEN,
                                                                                      request.expectedList());

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertEquals(List.of(request("restored", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, KEPT_LIST),
                         request("arriving", NodeArrivalStep.removal(), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST),
                         request("keptChild", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, KEPT_LIST)),
                 requests);
    assertEquals(List.of(ArrivalFailureRecord.restore("restored", WORKSPACE, DRIVE, KEPT_LIST, "landing", null, fromTrash("restored")),
                         ArrivalFailureRecord.restore("arriving", WORKSPACE, DRIVE, PERSONAL_LIST, "landing", "restored", fromTrash("arriving"))),
                 records);
  }

  /**
   * A node whose read fails is recorded with no list, never handled; its
   * child waits whole, recorded, its removal included; a deeper arriving node
   * waits on it for its merge, its verdict unknown, and loses its creator's
   * entry at once; a kept node below it is handled. Mutants: the child
   * handled, the deeper node merging the landing folder.
   */
  @Test
  void aNodeWhoseReadFailsHoldsItsChildrenWholeAndTheMergeBelow() throws Exception {
    restoredFolder(false, null);
    restored("unread", RESTORED + "/unread", PERSONAL_LIST);
    failingReads.add("unread");
    restored("child", RESTORED + "/unread/child", PERSONAL_LIST);
    restored("deep", RESTORED + "/unread/child/deep.docx", PERSONAL_LIST);
    restored("deepKept", RESTORED + "/unread/child/kept.docx", KEPT_LIST);
    selection = List.of(selected("unread"), selected("child"), selected("deep"), selected("deepKept"));

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertEquals(List.of(request("deep", NodeArrivalStep.removal(), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST),
                         request("deepKept", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, KEPT_LIST)),
                 requests);
    assertEquals(List.of(ArrivalFailureRecord.restore("unread", WORKSPACE, DRIVE, null, "landing", null, fromTrash("unread")),
                         ArrivalFailureRecord.restore("child", WORKSPACE, DRIVE, null, "landing", null, fromTrash("child")),
                         ArrivalFailureRecord.restore("deep", WORKSPACE, DRIVE, PERSONAL_LIST, "landing", null, fromTrash("deep"))),
                 records);
  }

  /**
   * An arriving folder whose helper read fails holds its child whole; that
   * child's verdict is not known, so an arriving node below it waits on it
   * for its merge rather than taking the landing folder's entries, the child
   * possibly being the space's. Mutant: a waiting node not counted as a node
   * whose verdict is unknown.
   */
  @Test
  void aNodeBelowAWaitingNodeWaitsOnItForItsMerge() throws Exception {
    restoredFolder(false, null);
    restored("arrivingFolder", RESTORED + "/folder", PERSONAL_LIST);
    restored("waiting", RESTORED + "/folder/sub", KEPT_LIST);
    restored("deep", RESTORED + "/folder/sub/deep.docx", PERSONAL_LIST);
    selection = List.of(selected("arrivingFolder"), selected("waiting"), selected("deep"));
    outcomes = request -> "arrivingFolder".equals(request.nodeId()) ? NodeArrivalOutcome.of(NodeArrivalStatus.FAILED, null)
                                                                    : NodeArrivalOutcome.of(NodeArrivalStatus.WRITTEN,
                                                                                            request.expectedList());

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertEquals(List.of(request("arrivingFolder", NodeArrivalStep.arrival("landing", fromTrash("arrivingFolder")), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST),
                         request("deep", NodeArrivalStep.removal(), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST)),
                 requests);
    assertEquals(List.of(ArrivalFailureRecord.restore("arrivingFolder", WORKSPACE, DRIVE, null, "landing", null, fromTrash("arrivingFolder")),
                         ArrivalFailureRecord.restore("waiting", WORKSPACE, DRIVE, null, "landing", null, fromTrash("waiting")),
                         ArrivalFailureRecord.restore("deep", WORKSPACE, DRIVE, PERSONAL_LIST, "landing", null, fromTrash("deep"))),
                 records);
  }

  /**
   * A node whose list changed since it was read is decided again from the
   * list the helper read: a node that became the space's is kept. Mutant: no
   * second decision (the first request is the last).
   */
  @Test
  void aNodeWhoseListChangedIsDecidedAgain() throws Exception {
    restoredFolder(true, PERSONAL_LIST);
    selection = List.of();
    outcomes = request -> request.expectedList() == PERSONAL_LIST ? NodeArrivalOutcome.of(NodeArrivalStatus.CHANGED, KEPT_LIST)
                                                                   : NodeArrivalOutcome.of(NodeArrivalStatus.WRITTEN,
                                                                                           request.expectedList());

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertEquals(List.of(request("restored", NodeArrivalStep.arrival("landing", fromTrash("restored")), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST),
                         request("restored", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, KEPT_LIST)),
                 requests);
    assertTrue(records.isEmpty());
  }

  /**
   * A node whose list keeps changing is left after the last attempt and
   * recorded with the list last read. Mutant: the record dropped.
   */
  @Test
  void aNodeWhoseListKeepsChangingIsRecorded() throws Exception {
    restoredFolder(true, PERSONAL_LIST);
    selection = List.of();
    outcomes = request -> NodeArrivalOutcome.of(NodeArrivalStatus.CHANGED, PERSONAL_LIST);

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertEquals(DocumentArrivalHandler.MAX_ATTEMPTS, requests.size());
    assertEquals(List.of(ArrivalFailureRecord.restore("restored", WORKSPACE, DRIVE, PERSONAL_LIST, "landing", null, fromTrash("restored"))), records);
  }

  /**
   * An arriving node whose folder left the drive loses its creator's entry at
   * once and its merge is recorded. Mutant: no removal.
   */
  @Test
  void anArrivingNodeWhoseFolderLeftTheDriveLosesItsCreatorEntryNow() throws Exception {
    restoredFolder(true, PERSONAL_LIST);
    selection = List.of();
    outcomes = request -> request.steps().get(0).folderId() != null ? NodeArrivalOutcome.of(NodeArrivalStatus.FOLDER_OUTSIDE,
                                                                                            PERSONAL_LIST)
                                                                    : NodeArrivalOutcome.of(NodeArrivalStatus.WRITTEN,
                                                                                            PERSONAL_LIST);

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertEquals(List.of(request("restored", NodeArrivalStep.arrival("landing", fromTrash("restored")), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST),
                         request("restored", NodeArrivalStep.removal(), DocumentArrival.SOURCE_ARRIVAL, PERSONAL_LIST)),
                 requests);
    assertEquals(List.of(ArrivalFailureRecord.restore("restored", WORKSPACE, DRIVE, PERSONAL_LIST, "landing", null, fromTrash("restored"))), records);
  }

  /**
   * A node gone before its turn is neither handled nor recorded; a node whose
   * helper read failed is recorded with no list, and its children wait whole.
   * Mutants: a gone node recorded; the helper's failed read not holding the
   * children.
   */
  @Test
  void aGoneNodeIsSkippedAndAHelperReadFailureHoldsTheChildren() throws Exception {
    restoredFolder(false, null);
    selection = new ArrayList<>(List.of(new RestoredNode("gone", RESTORED + "/gone.docx")));
    restored("folder", RESTORED + "/folder", KEPT_LIST);
    restored("child", RESTORED + "/folder/child.docx", KEPT_LIST);
    selection.add(selected("folder"));
    selection.add(selected("child"));
    outcomes = request -> NodeArrivalOutcome.of(NodeArrivalStatus.FAILED, null);

    handler.handleMove(WORKSPACE, TRASH_HOME + "/restored", RESTORED, JOHN);

    assertEquals(List.of(request("folder", NodeArrivalStep.memberKeep(), DocumentArrival.SOURCE_RESTORE, KEPT_LIST)), requests);
    assertEquals(List.of(ArrivalFailureRecord.restore("folder", WORKSPACE, DRIVE, null, "landing", null, fromTrash("folder")),
                         ArrivalFailureRecord.restore("child", WORKSPACE, DRIVE, null, "landing", "folder", fromTrash("child"))),
                 records);
  }

  /**
   * The selection runs under the repository's own JCR-SQL grammar for a path
   * holding a quote, the quote doubled, the path's segments read as its
   * steps, the mixin compared by (multi-valued) equality; index usage on a real repository is
   * not covered here. Mutant: the quote not doubled (the statement does not
   * parse).
   */
  @Test
  void theSelectionStatementParsesForAPathHoldingAQuote() throws Exception {
    String statement = DocumentArrivalHandler.getSelectionStatement(DRIVE + "/Documents/it's mine");
    QueryRootNode root = JCRSQLQueryBuilder.createQuery(statement,
                                                        new LocationFactory(new NamespaceRegistryImpl()),
                                                        new DefaultQueryNodeFactory());
    List<String> steps = new ArrayList<>();
    List<String> mixins = new ArrayList<>();
    root.accept(new TraversingQueryNodeVisitor() {
      @Override
      public Object visit(LocationStepQueryNode node, Object data) throws RepositoryException {
        if (node.getNameTest() != null) {
          steps.add(node.getNameTest().getName());
        }
        return super.visit(node, data);
      }

      @Override
      public Object visit(RelationQueryNode node, Object data) {
        if ("mixinTypes".equals(node.getRelativePath().getName().getName())) {
          assertEquals(QueryConstants.OPERATION_EQ_GENERAL, node.getOperation());
          mixins.add(node.getStringValue());
        }
        return data;
      }
    }, null);
    assertTrue(steps.contains("it's mine"), steps.toString());
    assertEquals(List.of("exo:privilegeable"), mixins);
  }

  // ---------------------------------------------------------------- helpers

  private NodeArrivalRequest request(String nodeId, NodeArrivalStep step, String source, Map<String, List<String>> list) {
    return new NodeArrivalRequest(WORKSPACE, nodeId, space, RESTORED, List.of(step), source, null, true, list, true);
  }

  private ExtendedNode restoredFolder(boolean ownList, Map<String, List<String>> list) throws Exception {
    nodesById.clear();
    listsById.clear();
    requests.clear();
    records.clear();
    ExtendedNode landing = node("landing", DRIVE + "/Documents", null);
    ExtendedNode restored = node("restored", RESTORED, landing);
    when(restored.isNodeType("exo:privilegeable")).thenReturn(ownList);
    when(session.getItem(RESTORED)).thenReturn(restored);
    when(guard.getDocumentSpace(landing)).thenReturn(space);
    listsById.put("restored", list);
    return restored;
  }

  private ExtendedNode restored(String id, String path, Map<String, List<String>> list) throws Exception {
    ExtendedNode node = node(id, path, null);
    listsById.put(id, list);
    return node;
  }

  /**
   * @return the origin of a restored node: John, who restored it, from the
   *         node's own path in the trash
   */
  private ArrivalOrigin fromTrash(String id) throws Exception {
    return ArrivalOrigin.of(JOHN, WORKSPACE, TRASH_HOME + "/restored" + nodesById.get(id).getPath().substring(RESTORED.length()));
  }

  private RestoredNode selected(String id) throws Exception {
    return new RestoredNode(id, nodesById.get(id).getPath());
  }

  private ExtendedNode node(String id, String path, ExtendedNode parent) throws Exception {
    ExtendedNode node = mock(ExtendedNode.class);
    when(node.getIdentifier()).thenReturn(id);
    when(node.getPath()).thenReturn(path);
    when(node.getParent()).thenReturn(parent);
    nodesById.put(id, node);
    return node;
  }

  private static NodeIterator iterator(Node... nodes) {
    Iterator<Node> iterator = Arrays.asList(nodes).iterator();
    NodeIterator nodeIterator = mock(NodeIterator.class);
    when(nodeIterator.hasNext()).thenAnswer(invocation -> iterator.hasNext());
    when(nodeIterator.nextNode()).thenAnswer(invocation -> iterator.next());
    return nodeIterator;
  }

  private List<String> warnings() {
    return logged.list.stream().filter(event -> event.getLevel() == Level.WARN).map(ILoggingEvent::getFormattedMessage).toList();
  }

}
