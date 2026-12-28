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
 *
*/
package org.exoplatform.documents.storage.jcr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Property;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.Value;
import javax.jcr.Workspace;
import javax.jcr.nodetype.NodeType;
import javax.jcr.query.Query;
import javax.jcr.query.QueryManager;
import javax.jcr.query.QueryResult;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import org.exoplatform.commons.search.index.IndexingService;
import org.exoplatform.documents.model.ExposedDocument;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.LocationFactory;
import org.exoplatform.services.jcr.impl.core.NamespaceRegistryImpl;
import org.exoplatform.services.jcr.impl.core.query.DefaultQueryNodeFactory;
import org.exoplatform.services.jcr.impl.core.query.sql.JCRSQLQueryBuilder;
import org.exoplatform.social.core.space.model.Space;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class JCRSpaceDocumentsExposureStorageTest {

  private static final String              DRIVE_ROOT = "/Groups/spaces/team/Documents";

  private static final String              TRASH_HOME = "/Trash";

  @Mock
  private RepositoryService                repositoryService;

  @Mock
  private NodeHierarchyCreator             nodeHierarchyCreator;

  @Mock
  private TrashStorage                     trashStorage;

  @Mock
  private TrashService                     trashService;

  @Mock
  private IndexingService                  indexingService;

  @Mock
  private DocumentSpaceGuard               guard;

  @Mock
  private ExtendedSession                  session;

  @Mock
  private QueryManager                     queryManager;

  private Space                            space;

  private Space                            otherSpace;

  private Map<String, List<Node>>          queryResults;

  private JCRSpaceDocumentsExposureStorage storage;

  @BeforeEach
  void setUp() throws Exception {
    space = new Space();
    space.setId("1");
    space.setGroupId("/spaces/team");
    space.setMembers(new String[] { "mary", "root" });
    space.setManagers(new String[] { "root" });
    otherSpace = new Space();
    otherSpace.setId("2");
    otherSpace.setGroupId("/spaces/other");

    when(nodeHierarchyCreator.getJcrPath(anyString())).thenReturn("/Groups");
    Workspace workspace = mock(Workspace.class);
    when(session.getWorkspace()).thenReturn(workspace);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    queryResults = new LinkedHashMap<>();
    when(queryManager.createQuery(anyString(), anyString())).thenAnswer(invocation -> {
      List<Node> nodes = queryResults.getOrDefault(invocation.getArgument(0), List.of());
      Query query = mock(Query.class);
      QueryResult result = mock(QueryResult.class);
      when(query.execute()).thenReturn(result);
      when(result.getNodes()).thenAnswer(nodesInvocation -> iterator(nodes));
      return query;
    });

    storage = new JCRSpaceDocumentsExposureStorage(repositoryService,
                                                   nodeHierarchyCreator,
                                                   trashStorage,
                                                   trashService,
                                                   indexingService) {
      @Override
      protected DocumentSpaceGuard getDocumentSpaceGuard() {
        return guard;
      }

      @Override
      protected Session getSystemSession(SessionProvider sessionProvider) {
        return session;
      }
    };
  }

  @Test
  @DisplayName("The statement parses under the repository's own JCR-SQL grammar for each root; index usage on a real repository is not covered here")
  void statementsParseUnderTheRepositoryGrammar() throws Exception {
    for (String root : List.of(DRIVE_ROOT, TRASH_HOME, JCRSpaceDocumentsExposureStorage.QUARANTINE_ROOT)) {
      assertNotNull(JCRSQLQueryBuilder.createQuery(String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, root),
                                                   new LocationFactory(new NamespaceRegistryImpl()),
                                                   new DefaultQueryNodeFactory()));
    }
    assertNotNull(JCRSQLQueryBuilder.createQuery(String.format(JCRSpaceDocumentsExposureStorage.TRASH_ACCESS_QUERY, TRASH_HOME),
                                                 new LocationFactory(new NamespaceRegistryImpl()),
                                                 new DefaultQueryNodeFactory()));
    // the items of the trash deleted from below a document, its folders
    // included, a quote in each literal
    assertNotNull(JCRSQLQueryBuilder.createQuery(TrashStorageImpl.getRestorePathStatement("/Tr'ash", DRIVE_ROOT + "/it's/"),
                                                 new LocationFactory(new NamespaceRegistryImpl()),
                                                 new DefaultQueryNodeFactory()));
  }

  @Test
  @DisplayName("Two jcr:path clauses joined by OR are refused by the JCR-SQL grammar: one query per root")
  void twoPathClausesJoinedByOrDoNotParse() {
    String joined = "SELECT * FROM nt:base WHERE (jcr:path LIKE '/Trash/%' OR jcr:path LIKE '/Quarantine/%')"
        + " AND jcr:mixinTypes = 'exo:privilegeable'";
    assertThrows(javax.jcr.query.InvalidQueryException.class,
                 () -> JCRSQLQueryBuilder.createQuery(joined,
                                                      new LocationFactory(new NamespaceRegistryImpl()),
                                                      new DefaultQueryNodeFactory()));
  }

  @Test
  void sharedOutsideListsTheNodesOfTheSpaceWithAnOutsideEntry() throws Exception {
    driveRoot("*:/spaces/team", "*:/platform/administrators");
    ExtendedNode sharedWithAUser = node("shared", DRIVE_ROOT + "/shared.pdf", "nt:file", "owner");
    accessList(sharedWithAUser, "manager:/spaces/team", "owner", "paul");
    ExtendedNode keptInside = node("inside", DRIVE_ROOT + "/inside.pdf", "nt:file", "owner");
    accessList(keptInside, "manager:/spaces/team", "owner", "mary", "root", "*:/platform/administrators");
    ExtendedNode shortcut = node("shortcut", DRIVE_ROOT + "/shortcut", "exo:symlink", "owner");
    when(shortcut.isNodeType("exo:symlink")).thenReturn(true);
    accessList(shortcut, "any");
    ExtendedNode publicFolder = node("folder", DRIVE_ROOT + "/folder", "nt:folder", "owner");
    accessList(publicFolder, "*:/spaces/team", "any");
    ExtendedNode inheriting = node("inheriting", DRIVE_ROOT + "/folder/child.pdf", "nt:file", "owner");
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, DRIVE_ROOT),
                     List.of(sharedWithAUser, keptInside, shortcut, publicFolder, inheriting));

    trashHome();
    ExtendedNode trashedOfTheSpace = node("trashed", TRASH_HOME + "/trashed.pdf", "nt:file", "owner");
    accessList(trashedOfTheSpace, "owner", "paul");
    when(guard.getDocumentSpace(trashedOfTheSpace)).thenReturn(space);
    ExtendedNode trashedOfAnotherSpace = node("otherTrashed", TRASH_HOME + "/other.pdf", "nt:file", "owner");
    accessList(trashedOfAnotherSpace, "any");
    when(guard.getDocumentSpace(trashedOfAnotherSpace)).thenReturn(otherSpace);
    ExtendedNode quarantined = node("quarantined", "/Quarantine/infected.pdf", "nt:file", "owner");
    accessList(quarantined, "*:/spaces/other");
    when(guard.getDocumentSpace(quarantined)).thenReturn(space);
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.TRASH_ACCESS_QUERY, TRASH_HOME),
                     List.of(trashedOfTheSpace, trashedOfAnotherSpace));
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, JCRSpaceDocumentsExposureStorage.QUARANTINE_ROOT),
                     List.of(quarantined));

    // the documents' creator is a member of the space
    List<ExposedDocument> documents = storage.getSharedOutsideDocuments(space, Set.of("mary", "root", "owner")::contains, Set.of());

    assertEquals(List.of("shared", "folder", "trashed", "quarantined"), documents.stream().map(ExposedDocument::id).toList());
    assertTrue(documents.get(1).folder());
    assertNull(documents.get(1).mimeType());
    assertFalse(documents.get(0).folder());
    assertEquals("owner", documents.get(0).owner());
  }

  /**
   * The document's creator is no entry of its own: an entry naming a creator
   * who has left the space is outside, one naming a creator who is a member is
   * inside as a member.
   */
  @Test
  void sharedOutsideListsADocumentWhoseEntryNamesItsCreatorWhoLeftTheSpace() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode createdByAFormerMember = node("created", DRIVE_ROOT + "/created.pdf", "nt:file", "owner");
    accessList(createdByAFormerMember, "manager:/spaces/team", "owner");
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, DRIVE_ROOT), List.of(createdByAFormerMember));
    trashHome();

    assertEquals(List.of("created"),
                 storage.getSharedOutsideDocuments(space, Set.of("mary")::contains, Set.of()).stream().map(ExposedDocument::id).toList());
    assertEquals(List.of(),
                 storage.getSharedOutsideDocuments(space, Set.of("mary", "owner")::contains, Set.of()));
  }

  @Test
  void sharedOutsideClassifiesTheDriveRootIdentitiesAsOutsideWhenTheDriveRootLacksThem() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode administratorsOnly = node("admins", DRIVE_ROOT + "/admins.pdf", "nt:file", "owner");
    accessList(administratorsOnly, "*:/platform/administrators");
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, DRIVE_ROOT),
                     List.of(administratorsOnly));
    trashHome();

    assertEquals(List.of("admins"), storage.getSharedOutsideDocuments(space, Set.of("mary", "root")::contains, Set.of()).stream().map(ExposedDocument::id).toList());
  }

  @Test
  void sharedOutsideClassifiesUsersWithTheMembershipItIsGivenNotTheSpaceFields() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode sharedWithMary = node("mary", DRIVE_ROOT + "/mary.pdf", "nt:file", "owner");
    accessList(sharedWithMary, "mary");
    ExtendedNode sharedWithPaul = node("paul", DRIVE_ROOT + "/paul.pdf", "nt:file", "owner");
    accessList(sharedWithPaul, "paul");
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, DRIVE_ROOT),
                     List.of(sharedWithMary, sharedWithPaul));
    trashHome();

    // the space's own fields list mary, the membership given lists paul
    List<ExposedDocument> documents = storage.getSharedOutsideDocuments(space, Set.of("paul")::contains, Set.of());

    assertEquals(List.of("mary"), documents.stream().map(ExposedDocument::id).toList());
  }

  @Test
  void sharedOutsideDoesNotCountTheEveryoneEntryOfTheDocumentsItIsGiven() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode everyoneOnlyGiven = node("everyoneOnlyGiven", DRIVE_ROOT + "/a.pdf", "nt:file", "owner");
    accessList(everyoneOnlyGiven, "manager:/spaces/team", "owner", "any");
    ExtendedNode everyoneOnlyNotGiven = node("everyoneOnlyNotGiven", DRIVE_ROOT + "/b.pdf", "nt:file", "owner");
    accessList(everyoneOnlyNotGiven, "manager:/spaces/team", "any");
    ExtendedNode everyoneAndPaulGiven = node("everyoneAndPaulGiven", DRIVE_ROOT + "/c.pdf", "nt:file", "owner");
    accessList(everyoneAndPaulGiven, "any", "paul");
    ExtendedNode everyoneFolderGiven = node("everyoneFolderGiven", DRIVE_ROOT + "/folder", "nt:folder", "owner");
    accessList(everyoneFolderGiven, "*:/spaces/team", "any");
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, DRIVE_ROOT),
                     List.of(everyoneOnlyGiven, everyoneOnlyNotGiven, everyoneAndPaulGiven, everyoneFolderGiven));
    trashHome();
    ExtendedNode trashedEveryoneOnlyGiven = node("trashedGiven", TRASH_HOME + "/d.pdf", "nt:file", "owner");
    accessList(trashedEveryoneOnlyGiven, "any");
    when(guard.getDocumentSpace(trashedEveryoneOnlyGiven)).thenReturn(space);
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.TRASH_ACCESS_QUERY, TRASH_HOME), List.of(trashedEveryoneOnlyGiven));
    ExtendedNode quarantinedEveryoneOnlyGiven = node("quarantinedGiven", "/Quarantine/e.pdf", "nt:file", "owner");
    accessList(quarantinedEveryoneOnlyGiven, "any");
    when(guard.getDocumentSpace(quarantinedEveryoneOnlyGiven)).thenReturn(space);
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, JCRSpaceDocumentsExposureStorage.QUARANTINE_ROOT),
                     List.of(quarantinedEveryoneOnlyGiven));

    List<ExposedDocument> documents = storage.getSharedOutsideDocuments(space,
                                                                        Set.of("mary", "root", "owner")::contains,
                                                                        Set.of("everyoneOnlyGiven",
                                                                               "everyoneAndPaulGiven",
                                                                               "everyoneFolderGiven",
                                                                               "trashedGiven",
                                                                               "quarantinedGiven"));

    // a given document keeps its other outside entries; one not given keeps
    // its everyone entry
    assertEquals(List.of("everyoneOnlyNotGiven", "everyoneAndPaulGiven"), documents.stream().map(ExposedDocument::id).toList());
  }

  /**
   * The trash takes the all-users access off a document's own list and keeps
   * it for the restore, as it keeps the shares made meanwhile: what is kept
   * counts as what is given, but for the everyone access of a document whose
   * link the caller is about to remove, and whether or not the node has a list
   * of its own. A mark left on a document out of the trash gives nothing.
   * Mutants: the access kept not read; the spaces kept not read; the mark of
   * a live document read; a node with no list of its own skipped.
   */
  @Test
  void sharedOutsideCountsTheAccessTheTrashKeepsForTheRestore() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode live = node("live", DRIVE_ROOT + "/live.pdf", "nt:file", "owner");
    accessList(live, "manager:/spaces/team");
    keptForRestore(live, List.of("any"), List.of());
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.ACCESS_LISTS_QUERY, DRIVE_ROOT), List.of(live));
    trashHome();
    ExtendedNode everyone = trashed("everyone");
    accessList(everyone, "manager:/spaces/team");
    keptForRestore(everyone, List.of("any"), List.of());
    ExtendedNode otherSpaceShare = trashed("otherSpaceShare");
    accessList(otherSpaceShare, "manager:/spaces/team");
    keptForRestore(otherSpaceShare, List.of(), List.of("/spaces/other"));
    ExtendedNode ownSpaceShare = trashed("ownSpaceShare");
    accessList(ownSpaceShare, "manager:/spaces/team");
    keptForRestore(ownSpaceShare, List.of("mary"), List.of("/spaces/team"));
    ExtendedNode withoutList = trashed("withoutList");
    keptForRestore(withoutList, List.of("any"), List.of());
    ExtendedNode linked = trashed("linked");
    accessList(linked, "manager:/spaces/team");
    keptForRestore(linked, List.of("any"), List.of());
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.TRASH_ACCESS_QUERY, TRASH_HOME),
                     List.of(everyone, otherSpaceShare, ownSpaceShare, withoutList, linked));

    List<ExposedDocument> documents = storage.getSharedOutsideDocuments(space, Set.of("mary", "owner")::contains, Set.of("linked"));

    assertEquals(List.of("everyone", "otherSpaceShare", "withoutList"), documents.stream().map(ExposedDocument::id).toList());
  }

  /**
   * A document of the trash with no list of its own keeps the entries it
   * inherited, its own list once restored to its drive's root: they count, but
   * the everyone entry it took from a document whose link the caller is about
   * to remove, which loses it with its own. Mutants: the inherited entries not
   * read; the everyone entry ignored below every path, or below none.
   */
  @Test
  void sharedOutsideCountsTheEntriesATrashedDocumentInherited() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode linked = node("linked", DRIVE_ROOT + "/linked", "nt:folder", "owner");
    when(guard.getDocumentSpace(linked)).thenReturn(space);
    accessList(linked, "manager:/spaces/team", "any");
    trashHome();
    ExtendedNode belowTheLink = trashed("belowTheLink");
    inherited(belowTheLink, DRIVE_ROOT + "/linked/sub/a.pdf", "any read", "*:/spaces/team read");
    ExtendedNode elsewhere = trashed("elsewhere");
    inherited(elsewhere, DRIVE_ROOT + "/linked2/b.pdf", "any read");
    ExtendedNode otherSpace = trashed("otherSpace");
    inherited(otherSpace, DRIVE_ROOT + "/linked/c.pdf", "*:/spaces/other read");
    ExtendedNode inside = trashed("inside");
    inherited(inside, DRIVE_ROOT + "/d.pdf", "*:/spaces/team read");
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.TRASH_ACCESS_QUERY, TRASH_HOME),
                     List.of(belowTheLink, elsewhere, otherSpace, inside));

    List<ExposedDocument> documents = storage.getSharedOutsideDocuments(space, Set.of("mary", "owner")::contains, Set.of("linked"));

    assertEquals(List.of("elsewhere", "otherSpace"), documents.stream().map(ExposedDocument::id).toList());
  }

  /**
   * A folder whose link the caller is about to remove, with no everyone entry
   * of its own and none kept for its restore, inherits everyone's access from
   * a folder that keeps it (D-29): the everyone entry a document of the trash
   * deleted from below it inherited still counts. Mutant: every document
   * given read as one that loses its everyone entry.
   */
  @Test
  void sharedOutsideCountsTheEveryoneEntryInheritedBelowADocumentThatHoldsNone() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode inheriting = node("inheriting", DRIVE_ROOT + "/public/linked", "nt:folder", "owner");
    when(guard.getDocumentSpace(inheriting)).thenReturn(space);
    when(guard.getAccessList(inheriting)).thenReturn(null);
    trashHome();
    ExtendedNode below = trashed("below");
    inherited(below, DRIVE_ROOT + "/public/linked/a.pdf", "any read", "*:/spaces/team read");
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.TRASH_ACCESS_QUERY, TRASH_HOME), List.of(below));

    List<ExposedDocument> documents = storage.getSharedOutsideDocuments(space, Set.of("mary", "owner")::contains, Set.of("inheriting"));

    assertEquals(List.of("below"), documents.stream().map(ExposedDocument::id).toList());
  }

  /**
   * A document of the trash that inherited everyone's access from a folder
   * with a list of its own, between a document whose link the caller is about
   * to remove and the folder it was deleted from, that folder included, keeps
   * it through that folder (D-29): it counts, whether the folder is live,
   * deleted as an item of its own, inside a deleted folder, or with the
   * document. One deleted from below a folder with no list of its own does
   * not. Mutants: the folders between not read; the live ones, the items of
   * the trash, or the document's own place in the trash not read.
   */
  @Test
  void sharedOutsideCountsTheEveryoneEntryInheritedThroughAFolderWithAListOfItsOwn() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode linked = node("linked", DRIVE_ROOT + "/linked", "nt:folder", "owner");
    when(guard.getDocumentSpace(linked)).thenReturn(space);
    accessList(linked, "manager:/spaces/team", "any");
    trashHome();
    ExtendedNode deletedLinked = trashedFolder("deletedLinked", DRIVE_ROOT + "/deletedLinked", false);
    when(guard.getDocumentSpace(deletedLinked)).thenReturn(space);
    keptForRestore(deletedLinked, List.of("any"), List.of());
    folder(DRIVE_ROOT + "/linked/private", true);
    folder(DRIVE_ROOT + "/linked/open", false);
    ExtendedNode archived = trashedFolder("archived", DRIVE_ROOT + "/linked/archived", true);
    ExtendedNode emptied = trashedFolder("emptied", DRIVE_ROOT + "/linked/emptied", false);
    folder(TRASH_HOME + "/emptied/private", true);
    folder(TRASH_HOME + "/deletedLinked/private", true);
    ExtendedNode throughLive = trashed("throughLive");
    inherited(throughLive, DRIVE_ROOT + "/linked/private/sub/a.pdf", "any read");
    ExtendedNode throughDeleted = trashed("throughDeleted");
    inherited(throughDeleted, DRIVE_ROOT + "/linked/archived/b.pdf", "any read");
    ExtendedNode throughNested = trashed("throughNested");
    inherited(throughNested, DRIVE_ROOT + "/linked/emptied/private/c.pdf", "any read");
    ExtendedNode throughDeletedWith = trashed("throughDeletedWith");
    inherited(throughDeletedWith, DRIVE_ROOT + "/deletedLinked/private/d.pdf", "any read");
    ExtendedNode throughOpen = trashed("throughOpen");
    inherited(throughOpen, DRIVE_ROOT + "/linked/open/e.pdf", "any read", "*:/spaces/team read");
    ExtendedNode inEmptied = trashed("inEmptied");
    inherited(inEmptied, DRIVE_ROOT + "/linked/emptied/f.pdf", "any read");
    ExtendedNode inDeletedLinked = trashed("inDeletedLinked");
    inherited(inDeletedLinked, DRIVE_ROOT + "/deletedLinked/g.pdf", "any read");
    queryResults.put(String.format(JCRSpaceDocumentsExposureStorage.TRASH_ACCESS_QUERY, TRASH_HOME),
                     List.of(throughLive, throughDeleted, throughNested, throughDeletedWith, throughOpen, inEmptied, inDeletedLinked));
    queryResults.put(TrashStorageImpl.getRestorePathStatement(TRASH_HOME, DRIVE_ROOT + "/linked/"),
                     List.of(archived, emptied, throughLive, throughDeleted, throughNested, throughOpen, inEmptied));
    queryResults.put(TrashStorageImpl.getRestorePathStatement(TRASH_HOME, DRIVE_ROOT + "/deletedLinked/"),
                     List.of(throughDeletedWith, inDeletedLinked));

    List<ExposedDocument> documents = storage.getSharedOutsideDocuments(space,
                                                                        Set.of("mary", "owner")::contains,
                                                                        Set.of("linked", "deletedLinked"));

    assertEquals(List.of("throughLive", "throughDeleted", "throughNested", "throughDeletedWith"),
                 documents.stream().map(ExposedDocument::id).toList());
  }

  @Test
  void sharedOutsideFailsWhenTheDocumentsCannotBeRead() throws Exception {
    driveRoot("*:/spaces/team");
    when(queryManager.createQuery(anyString(), anyString())).thenThrow(new RepositoryException("down"));

    assertThrows(IllegalStateException.class, () -> storage.getSharedOutsideDocuments(space, Set.of("mary", "root")::contains, Set.of()));
  }

  @Test
  void spaceDocumentsKeepsTheExistingDocumentsOfTheSpaceInOrder() throws Exception {
    ExtendedNode first = node("b", DRIVE_ROOT + "/b.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(first)).thenReturn(space);
    ExtendedNode second = node("a", TRASH_HOME + "/a.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(second)).thenReturn(space);
    ExtendedNode otherSpaceDocument = node("other", "/Groups/spaces/other/Documents/c.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(otherSpaceDocument)).thenReturn(otherSpace);
    ExtendedNode personalDocument = node("personal", "/Users/u___/user/Private/d.pdf", "nt:file", "user");
    when(guard.getDocumentSpace(personalDocument)).thenReturn(null);
    when(session.getNodeByIdentifier("gone")).thenThrow(new ItemNotFoundException("gone"));

    List<ExposedDocument> documents = storage.getSpaceDocuments(space, List.of("b", "gone", "other", "a", "personal"));

    assertEquals(List.of("b", "a"), documents.stream().map(ExposedDocument::id).toList());
  }

  @Test
  void aShortcutOrAVersionWhoseSourceIsGoneIsPlacedByItsOwnPath() throws Exception {
    ExtendedNode deadShortcutHere = node("deadHere", DRIVE_ROOT + "/folder/shortcut", "exo:symlink", "owner");
    when(guard.getDocumentSpace(deadShortcutHere)).thenThrow(new ItemNotFoundException("target gone"));
    ExtendedNode deadShortcutElsewhere = node("deadElsewhere", "/Groups/spaces/other/Documents/shortcut", "exo:symlink", "owner");
    when(guard.getDocumentSpace(deadShortcutElsewhere)).thenThrow(new ItemNotFoundException("target gone"));
    ExtendedNode siblingDrive = node("sibling", "/Groups/spaces/team/DocumentsArchive/shortcut", "exo:symlink", "owner");
    when(guard.getDocumentSpace(siblingDrive)).thenThrow(new ItemNotFoundException("target gone"));
    ExtendedNode orphanVersion = node("version", "/jcr:system/jcr:versionStorage/a/1/jcr:frozenNode", "nt:frozenNode", "owner");
    when(guard.getDocumentSpace(orphanVersion)).thenThrow(new ItemNotFoundException("document gone"));
    Property frozenPrimaryType = mock(Property.class);
    when(frozenPrimaryType.getString()).thenReturn("nt:file");
    when(orphanVersion.getProperty("jcr:frozenPrimaryType")).thenReturn(frozenPrimaryType);
    ExtendedNode live = node("live", DRIVE_ROOT + "/live.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(live)).thenReturn(space);

    List<ExposedDocument> documents = storage.getSpaceDocuments(space,
                                                                List.of("deadHere", "deadElsewhere", "sibling", "version", "live"));

    assertEquals(List.of("deadHere", "live"), documents.stream().map(ExposedDocument::id).toList());
    assertNotNull(storage.prepareLinkRemoval(space, "deadHere", false));
    assertNull(storage.prepareLinkRemoval(space, "deadElsewhere", false));
  }

  @Test
  void aReadErrorOtherThanAMissingSourceStillFails() throws Exception {
    ExtendedNode unreadable = node("unreadable", DRIVE_ROOT + "/unreadable.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(unreadable)).thenThrow(new RepositoryException("repository down"));

    assertThrows(IllegalStateException.class, () -> storage.getSpaceDocuments(space, List.of("unreadable")));
    assertThrows(IllegalStateException.class, () -> storage.prepareLinkRemoval(space, "unreadable", true));
  }

  @Test
  void spaceDocumentsFailsWhenADocumentCannotBeRead() throws Exception {
    when(session.getNodeByIdentifier("broken")).thenThrow(new RepositoryException("broken"));

    assertThrows(IllegalStateException.class, () -> storage.getSpaceDocuments(space, List.of("broken")));
  }

  /**
   * A revoke is one save: when one of its writes fails, the document is left
   * unsaved, the entries already taken off in the session included, and the
   * failure is passed on. Mutant: a save ahead of the last write.
   */
  @Test
  void aRevokeWhoseWriteFailsMidwayLeavesTheDocumentUnsaved() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode document = trashed("doc");
    accessList(document, "*:/spaces/team", "stranger");
    keptForRestore(document, List.of("any"), List.of());
    org.mockito.Mockito.doThrow(new javax.jcr.RepositoryException("locked")).when(trashService).dropReadAccess(document, "any");

    assertThrows(IllegalStateException.class, () -> storage.revokeOutsideAccess(space, "doc", Set.of("mary")::contains));

    verify(document).removePermission("stranger");
    verify(document, never()).save();
  }

  /**
   * A quarantined document is kept out of the index: the change of its list
   * queues its reindex as it is written, so its unindex is queued once the
   * revoke is saved. Mutants: no unindex queued; queued ahead of the write.
   */
  @Test
  void aRevokeOfAQuarantinedDocumentQueuesItsUnindexAfterTheSave() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode document = quarantined("doc");
    accessList(document, "*:/spaces/team", "stranger");

    storage.revokeOutsideAccess(space, "doc", Set.of("mary")::contains);

    InOrder order = inOrder(document, indexingService);
    order.verify(document).removePermission("stranger");
    order.verify(document).save();
    order.verify(indexingService).unindex("file", "doc");
  }

  /**
   * The reindex is queued by the write, ahead of the save: a revoke of a
   * quarantined document that fails still queues its unindex, and passes the
   * failure on. Mutant: the unindex queued on a saved revoke only.
   */
  @Test
  void aRevokeOfAQuarantinedDocumentThatFailsStillQueuesItsUnindex() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode document = quarantined("doc");
    accessList(document, "*:/spaces/team", "stranger");
    org.mockito.Mockito.doThrow(new javax.jcr.RepositoryException("refused")).when(document).save();

    assertThrows(IllegalStateException.class, () -> storage.revokeOutsideAccess(space, "doc", Set.of("mary")::contains));

    verify(document).removePermission("stranger");
    verify(indexingService).unindex("file", "doc");
  }

  /**
   * A document of the drive or of the trash is none of the quarantine's: its
   * revoke queues no unindex, and an unindex that cannot be queued does not
   * undo a revoke. Mutant: an unindex queued whatever the document's place.
   */
  @Test
  void aRevokeOutOfTheQuarantineQueuesNoUnindexAndAnUnindexRefusedLeavesTheRevokeStanding() throws Exception {
    driveRoot("*:/spaces/team");
    ExtendedNode live = node("live", DRIVE_ROOT + "/live.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(live)).thenReturn(space);
    accessList(live, "*:/spaces/team", "stranger");
    ExtendedNode deleted = trashed("deleted");
    accessList(deleted, "*:/spaces/team", "stranger");

    storage.revokeOutsideAccess(space, "live", Set.of("mary")::contains);
    storage.revokeOutsideAccess(space, "deleted", Set.of("mary")::contains);

    verify(live).save();
    verify(deleted).save();
    verify(indexingService, never()).unindex(anyString(), anyString());

    ExtendedNode document = quarantined("doc");
    accessList(document, "*:/spaces/team", "stranger");
    org.mockito.Mockito.doThrow(new IllegalStateException("queue down")).when(indexingService).unindex("file", "doc");

    assertEquals(List.of("stranger"), storage.revokeOutsideAccess(space, "doc", Set.of("mary")::contains).outsideIdentities());
    verify(document).save();
  }

  /**
   * The turn-on takes the everyone entry off a quarantined document that has a
   * public link: that write queues its reindex too, so its unindex is queued
   * after it, saved or refused; a document of the drive has none queued.
   * Mutant: no unindex queued.
   */
  @Test
  void linkRemovalQueuesTheUnindexOfAQuarantinedDocument() throws Exception {
    ExtendedNode document = quarantined("doc");
    accessList(document, "owner", "any");
    ExtendedNode live = node("live", DRIVE_ROOT + "/live.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(live)).thenReturn(space);
    accessList(live, "owner", "any");

    storage.prepareLinkRemoval(space, "doc", true);
    storage.prepareLinkRemoval(space, "live", true);

    InOrder order = inOrder(document, indexingService);
    order.verify(document).removePermission("any");
    order.verify(document).save();
    order.verify(indexingService).unindex("file", "doc");
    verify(live).save();
    verify(indexingService, never()).unindex("file", "live");

    ExtendedNode refused = quarantined("refused");
    accessList(refused, "owner", "any");
    org.mockito.Mockito.doThrow(new javax.jcr.RepositoryException("refused")).when(refused).save();
    assertThrows(IllegalStateException.class, () -> storage.prepareLinkRemoval(space, "refused", true));
    verify(indexingService).unindex("file", "refused");
  }

  @Test
  void linkRemovalTakesEveryoneOffOnATurnOn() throws Exception {
    ExtendedNode document = node("doc", DRIVE_ROOT + "/doc.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(document)).thenReturn(space);
    accessList(document, "owner", "any", "*:/spaces/team");

    ExposedDocument prepared = storage.prepareLinkRemoval(space, "doc", true);

    assertEquals("owner", prepared.owner());
    InOrder order = inOrder(document);
    order.verify(document).removePermission("any");
    order.verify(document).save();
    verify(document, never()).removePermission("owner");
    verify(document, never()).checkout();
    // 55210 §4.8: through the permission API only, never the raw property,
    // whatever setProperty overload, nor a cleared list
    verify(document, never()).clearACL();
    assertTrue(mockingDetails(document).getInvocations()
                                       .stream()
                                       .noneMatch(invocation -> "setProperty".equals(invocation.getMethod().getName())
                                           && "exo:permissions".equals(invocation.getArguments()[0])));
  }

  @Test
  void linkRemovalChecksOutACheckedInDocumentBeforeTakingEveryoneOff() throws Exception {
    ExtendedNode document = node("doc", DRIVE_ROOT + "/doc.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(document)).thenReturn(space);
    when(document.isCheckedOut()).thenReturn(false);
    accessList(document, "owner", "any");

    storage.prepareLinkRemoval(space, "doc", true);

    InOrder order = inOrder(document);
    order.verify(document).checkout();
    order.verify(document).removePermission("any");
    order.verify(document).save();
  }

  /**
   * A document in the trash no longer holds the everyone entry: the trash keeps
   * it for the restore, which gives it back with no check. A turn-on drops it
   * there. Mutant: the own list alone read (nothing is dropped).
   */
  @Test
  void linkRemovalDropsTheEveryoneAccessATrashedDocumentKeepsForItsRestore() throws Exception {
    ExtendedNode document = trashed("doc");
    accessList(document, "manager:/spaces/team");
    keptForRestore(document, List.of("any", "paul"), List.of("/spaces/other"));
    when(document.isCheckedOut()).thenReturn(false);

    assertNotNull(storage.prepareLinkRemoval(space, "doc", true));

    InOrder order = inOrder(document, trashService);
    order.verify(document).checkout();
    order.verify(trashService).dropReadAccess(document, "any");
    order.verify(document).save();
    verify(trashService, never()).dropReadAccess(document, "paul");
    verify(document, never()).removePermission(anyString());
  }

  /**
   * The items of the trash deleted from below a document whose link is
   * removed lose the everyone entry they inherited, which a restore to their
   * drive's root would give them as their own; an item of a sibling folder
   * sharing the name's start, one of another space, and the other entries are
   * left. Mutants: no item read; the restore folder not compared again.
   */
  @Test
  void linkRemovalTakesEveryoneOffTheEntriesTheItemsDeletedFromBelowTheDocumentInherited() throws Exception {
    ExtendedNode document = node("doc", DRIVE_ROOT + "/linked", "nt:folder", "owner");
    when(guard.getDocumentSpace(document)).thenReturn(space);
    accessList(document, "owner", "any");
    trashHome();
    ExtendedNode below = trashed("below");
    inherited(below, DRIVE_ROOT + "/linked/sub/a.pdf", "any read", "*:/spaces/team read");
    ExtendedNode sibling = trashed("sibling");
    inherited(sibling, DRIVE_ROOT + "/linked2/b.pdf", "any read");
    ExtendedNode ofAnotherSpace = trashed("ofAnotherSpace");
    inherited(ofAnotherSpace, DRIVE_ROOT + "/linked/c.pdf", "any read");
    when(guard.getDocumentSpace(ofAnotherSpace)).thenReturn(otherSpace);
    queryResults.put(TrashStorageImpl.getRestorePathStatement(TRASH_HOME, DRIVE_ROOT + "/linked/"), List.of(below, sibling, ofAnotherSpace));

    assertNotNull(storage.prepareLinkRemoval(space, "doc", true));

    verify(below).setProperty("exo:recycleBinPermissions", new String[] { "*:/spaces/team read" });
    verify(below).save();
    verify(sibling, never()).setProperty(eq("exo:recycleBinPermissions"), any(String[].class));
    verify(ofAnotherSpace, never()).setProperty(eq("exo:recycleBinPermissions"), any(String[].class));
  }

  /**
   * A folder whose link is removed with no everyone entry of its own, and
   * none kept for its restore, inherits everyone's access from a folder that
   * keeps it (D-29): the removal takes nothing off it, nor off the entries the
   * items deleted from below it inherited. Mutant: the items deleted from
   * below a document stripped whatever the removal took off it.
   */
  @Test
  void linkRemovalLeavesTheEntriesKeptBelowADocumentThatHoldsNoEveryoneEntry() throws Exception {
    ExtendedNode inheriting = node("inheriting", DRIVE_ROOT + "/public/linked", "nt:folder", "owner");
    when(guard.getDocumentSpace(inheriting)).thenReturn(space);
    when(guard.getAccessList(inheriting)).thenReturn(null);
    trashHome();
    ExtendedNode below = trashed("below");
    inherited(below, DRIVE_ROOT + "/public/linked/a.pdf", "any read", "*:/spaces/team read");
    queryResults.put(TrashStorageImpl.getRestorePathStatement(TRASH_HOME, DRIVE_ROOT + "/public/linked/"), List.of(below));

    assertNotNull(storage.prepareLinkRemoval(space, "inheriting", true));

    verify(inheriting, never()).save();
    verify(below, never()).setProperty(eq("exo:recycleBinPermissions"), any(String[].class));
    verify(below, never()).save();
  }

  /**
   * An item deleted from below a folder with a list of its own, between the
   * document whose link is removed and the folder the item was deleted from,
   * that folder included, inherited from that folder, which keeps its
   * everyone entry (D-29): the item keeps it, whether the folder is live,
   * deleted as an item of its own, or inside a deleted folder. One deleted
   * from below a folder with no list of its own, or from below one found
   * nowhere, loses it. Mutants: the folders between not read; the live ones,
   * or the items of the trash, not read.
   */
  @Test
  void linkRemovalLeavesTheEntriesAnItemInheritedThroughAFolderWithAListOfItsOwn() throws Exception {
    ExtendedNode document = node("doc", DRIVE_ROOT + "/linked", "nt:folder", "owner");
    when(guard.getDocumentSpace(document)).thenReturn(space);
    accessList(document, "owner", "any");
    folder(DRIVE_ROOT + "/linked/private", true);
    folder(DRIVE_ROOT + "/linked/open", false);
    trashHome();
    ExtendedNode archived = trashedFolder("archived", DRIVE_ROOT + "/linked/archived", true);
    ExtendedNode emptied = trashedFolder("emptied", DRIVE_ROOT + "/linked/emptied", false);
    folder(TRASH_HOME + "/emptied/private", true);
    ExtendedNode throughLive = trashed("throughLive");
    inherited(throughLive, DRIVE_ROOT + "/linked/private/sub/a.pdf", "any read");
    ExtendedNode throughDeleted = trashed("throughDeleted");
    inherited(throughDeleted, DRIVE_ROOT + "/linked/archived/b.pdf", "any read");
    ExtendedNode throughNested = trashed("throughNested");
    inherited(throughNested, DRIVE_ROOT + "/linked/emptied/private/c.pdf", "any read");
    ExtendedNode throughOpen = trashed("throughOpen");
    inherited(throughOpen, DRIVE_ROOT + "/linked/open/d.pdf", "any read", "*:/spaces/team read");
    ExtendedNode inEmptied = trashed("inEmptied");
    inherited(inEmptied, DRIVE_ROOT + "/linked/emptied/e.pdf", "any read");
    ExtendedNode throughGone = trashed("throughGone");
    inherited(throughGone, DRIVE_ROOT + "/linked/gone/f.pdf", "any read");
    queryResults.put(TrashStorageImpl.getRestorePathStatement(TRASH_HOME, DRIVE_ROOT + "/linked/"),
                     List.of(archived, emptied, throughLive, throughDeleted, throughNested, throughOpen, inEmptied, throughGone));

    assertNotNull(storage.prepareLinkRemoval(space, "doc", true));

    for (Node kept : List.of(throughLive, throughDeleted, throughNested)) {
      verify(kept, never()).setProperty(eq("exo:recycleBinPermissions"), any(String[].class));
    }
    verify(throughOpen).setProperty("exo:recycleBinPermissions", new String[] { "*:/spaces/team read" });
    verify(inEmptied).setProperty("exo:recycleBinPermissions", new String[0]);
    verify(throughGone).setProperty("exo:recycleBinPermissions", new String[0]);
  }

  /**
   * A folder deleted with its parent whose link is removed, and found with it
   * in the trash, is read there: an item that inherited from it, because it
   * carries a list of its own, keeps its everyone entry; one deleted from the
   * parent itself loses it, the removal having taken off the everyone access
   * the parent kept for its restore. Mutants: the document's own place in the
   * trash not read; the removal's guard reading the document's own list only.
   */
  @Test
  void linkRemovalReadsTheFoldersDeletedWithTheDocumentInTheTrash() throws Exception {
    trashHome();
    ExtendedNode document = trashedFolder("doc", DRIVE_ROOT + "/linked", false);
    when(guard.getDocumentSpace(document)).thenReturn(space);
    accessList(document, "owner");
    keptForRestore(document, List.of("any"), List.of());
    folder(TRASH_HOME + "/doc/private", true);
    ExtendedNode throughDeletedWith = trashed("throughDeletedWith");
    inherited(throughDeletedWith, DRIVE_ROOT + "/linked/private/a.pdf", "any read");
    ExtendedNode inLinked = trashed("inLinked");
    inherited(inLinked, DRIVE_ROOT + "/linked/b.pdf", "any read", "*:/spaces/team read");
    queryResults.put(TrashStorageImpl.getRestorePathStatement(TRASH_HOME, DRIVE_ROOT + "/linked/"), List.of(throughDeletedWith, inLinked));

    assertNotNull(storage.prepareLinkRemoval(space, "doc", true));

    verify(trashService).dropReadAccess(document, "any");
    verify(throughDeletedWith, never()).setProperty(eq("exo:recycleBinPermissions"), any(String[].class));
    verify(inLinked).setProperty("exo:recycleBinPermissions", new String[] { "*:/spaces/team read" });
  }

  @Test
  void linkRemovalWritesNothingOnATrashedDocumentThatKeepsNoEveryoneAccess() throws Exception {
    ExtendedNode document = trashed("doc");
    accessList(document, "manager:/spaces/team");
    keptForRestore(document, List.of("paul"), List.of());

    assertNotNull(storage.prepareLinkRemoval(space, "doc", true));

    verify(trashService, never()).dropReadAccess(any(), anyString());
    verify(document, never()).save();
  }

  @Test
  void linkRemovalLeavesEveryoneOnATurnOff() throws Exception {
    ExtendedNode document = node("doc", DRIVE_ROOT + "/doc.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(document)).thenReturn(space);
    accessList(document, "owner", "any");
    keptForRestore(document, List.of("any"), List.of());

    assertNotNull(storage.prepareLinkRemoval(space, "doc", false));

    verify(trashService, never()).dropReadAccess(any(), anyString());
    verify(document, never()).removePermission(anyString());
    verify(document, never()).save();
  }

  @Test
  void linkRemovalWritesNothingOnADocumentWithoutEveryone() throws Exception {
    ExtendedNode inheriting = node("inheriting", DRIVE_ROOT + "/inheriting.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(inheriting)).thenReturn(space);
    ExtendedNode restricted = node("restricted", DRIVE_ROOT + "/restricted.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(restricted)).thenReturn(space);
    accessList(restricted, "owner", "paul");

    assertNotNull(storage.prepareLinkRemoval(space, "inheriting", true));
    assertNotNull(storage.prepareLinkRemoval(space, "restricted", true));

    verify(inheriting, never()).removePermission(anyString());
    verify(inheriting, never()).save();
    verify(restricted, never()).removePermission(anyString());
    verify(restricted, never()).save();
  }

  @Test
  void linkRemovalChangesNothingOnADocumentMovedOutOfTheSpace() throws Exception {
    ExtendedNode document = node("doc", "/Groups/spaces/other/Documents/doc.pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(document)).thenReturn(otherSpace);
    accessList(document, "owner", "any");

    assertNull(storage.prepareLinkRemoval(space, "doc", true));

    verify(document, never()).removePermission(anyString());
    verify(document, never()).save();
  }

  @Test
  void linkRemovalChangesNothingOnADocumentGone() throws Exception {
    when(session.getNodeByIdentifier("gone")).thenThrow(new ItemNotFoundException("gone"));

    assertNull(storage.prepareLinkRemoval(space, "gone", true));
  }

  @Test
  void linkRemovalFailsWhenTheDocumentCannotBeRead() throws Exception {
    ExtendedNode document = node("doc", DRIVE_ROOT + "/doc.pdf", "nt:file", "owner");
    accessList(document, "owner", "any");
    when(guard.getDocumentSpace(document)).thenThrow(new RepositoryException("unreadable"));

    assertThrows(IllegalStateException.class, () -> storage.prepareLinkRemoval(space, "doc", true));

    verify(document, never()).removePermission(anyString());
    verify(document, never()).save();
  }

  private void driveRoot(String... identities) throws Exception {
    ExtendedNode driveRoot = mock(ExtendedNode.class);
    when(session.itemExists(DRIVE_ROOT)).thenReturn(true);
    when(session.getItem(DRIVE_ROOT)).thenReturn(driveRoot);
    accessList(driveRoot, identities);
  }

  private void trashHome() throws Exception {
    Node trashHome = mock(Node.class);
    when(trashHome.getPath()).thenReturn(TRASH_HOME);
    when(trashStorage.getTrashHomeNode()).thenReturn(trashHome);
  }

  /** A document of the space in the quarantine */
  private ExtendedNode quarantined(String id) throws Exception {
    ExtendedNode document = node(id, JCRSpaceDocumentsExposureStorage.QUARANTINE_ROOT + "/" + id + ".pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(document)).thenReturn(space);
    return document;
  }

  /** A document of the space in the trash */
  private ExtendedNode trashed(String id) throws Exception {
    ExtendedNode document = node(id, TRASH_HOME + "/Groups/spaces/team/" + id + ".pdf", "nt:file", "owner");
    when(guard.getDocumentSpace(document)).thenReturn(space);
    when(trashStorage.isInTrash(document)).thenReturn(true);
    return document;
  }

  /**
   * A folder deleted as an item of the trash, right under the trash home, with
   * a list of its own or none, and the path it is restored to
   */
  private ExtendedNode trashedFolder(String id, String restorePath, boolean listOfItsOwn) throws Exception {
    String path = TRASH_HOME + "/" + id;
    ExtendedNode item = node(id, path, "nt:folder", "owner");
    when(item.getSession()).thenReturn(session);
    when(trashStorage.isInTrash(item)).thenReturn(true);
    when(trashStorage.getTrashHomePath()).thenReturn(TRASH_HOME);
    when(item.isNodeType("exo:restoreLocation")).thenReturn(true);
    when(item.isNodeType("exo:privilegeable")).thenReturn(listOfItsOwn);
    restorePath(item, restorePath);
    when(session.itemExists(path)).thenReturn(true);
    when(session.getItem(path)).thenReturn(item);
    return item;
  }

  /** A folder at a path, in the drive or in the trash, with a list of its own or none */
  private void folder(String path, boolean listOfItsOwn) throws Exception {
    ExtendedNode folder = mock(ExtendedNode.class);
    when(folder.getPath()).thenReturn(path);
    when(folder.isNodeType("exo:privilegeable")).thenReturn(listOfItsOwn);
    when(session.itemExists(path)).thenReturn(true);
    when(session.getItem(path)).thenReturn(folder);
  }

  /** The entries a trashed document inherited, and the path it is restored to */
  private void inherited(Node node, String restorePath, String... entries) throws Exception {
    values(node, "exo:recycleBinPermissions", List.of(entries));
    restorePath(node, restorePath);
  }

  private void restorePath(Node node, String restorePath) throws Exception {
    Property path = mock(Property.class);
    when(path.getString()).thenReturn(restorePath);
    when(node.hasProperty("exo:restorePath")).thenReturn(true);
    when(node.getProperty("exo:restorePath")).thenReturn(path);
  }

  private void keptForRestore(Node node, List<String> readers, List<String> spaceGroupIds) throws Exception {
    when(node.isNodeType(TrashService.EXO_RESTORE_ACCESS)).thenReturn(true);
    values(node, TrashService.RESTORE_READERS, readers);
    values(node, TrashService.RESTORE_SPACES, spaceGroupIds);
  }

  private void values(Node node, String name, List<String> texts) throws Exception {
    Value[] values = new Value[texts.size()];
    for (int i = 0; i < values.length; i++) {
      values[i] = mock(Value.class);
      when(values[i].getString()).thenReturn(texts.get(i));
    }
    Property property = mock(Property.class);
    when(property.getValues()).thenReturn(values);
    when(node.hasProperty(name)).thenReturn(values.length > 0);
    when(node.getProperty(name)).thenReturn(property);
  }

  private void accessList(Node node, String... identities) throws Exception {
    Map<String, List<String>> accessList = new LinkedHashMap<>();
    for (String identity : identities) {
      accessList.computeIfAbsent(identity, key -> new ArrayList<>()).add("read");
    }
    when(guard.getAccessList(node)).thenReturn(accessList);
  }

  private ExtendedNode node(String id, String path, String primaryType, String owner) throws Exception {
    ExtendedNode node = mock(ExtendedNode.class);
    when(node.getIdentifier()).thenReturn(id);
    when(node.getPath()).thenReturn(path);
    when(node.getName()).thenReturn(path.substring(path.lastIndexOf('/') + 1));
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn(primaryType);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
    when(node.isCheckedOut()).thenReturn(true);
    if (owner != null) {
      Property ownerProperty = mock(Property.class);
      when(ownerProperty.getString()).thenReturn(owner);
      when(node.hasProperty("exo:owner")).thenReturn(true);
      when(node.getProperty("exo:owner")).thenReturn(ownerProperty);
    }
    when(session.getNodeByIdentifier(id)).thenReturn(node);
    return node;
  }

  private static NodeIterator iterator(List<Node> nodes) {
    Iterator<Node> iterator = nodes.iterator();
    NodeIterator nodeIterator = mock(NodeIterator.class);
    when(nodeIterator.hasNext()).thenAnswer(invocation -> iterator.hasNext());
    when(nodeIterator.nextNode()).thenAnswer(invocation -> iterator.next());
    return nodeIterator;
  }

}
