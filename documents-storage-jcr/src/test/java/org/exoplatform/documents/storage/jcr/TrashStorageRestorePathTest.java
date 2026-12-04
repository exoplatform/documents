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
package org.exoplatform.documents.storage.jcr;

import static org.exoplatform.documents.storage.jcr.util.NodeTypeConstants.RESTORE_PATH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
import java.util.regex.Pattern;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Property;
import javax.jcr.Workspace;
import javax.jcr.query.Query;
import javax.jcr.query.QueryManager;
import javax.jcr.query.QueryResult;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.exoplatform.container.ExoContainer;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.impl.core.LocationFactory;
import org.exoplatform.services.jcr.impl.core.NamespaceRegistryImpl;
import org.exoplatform.services.jcr.impl.core.query.DefaultQueryNodeFactory;
import org.exoplatform.services.jcr.impl.core.query.QueryRootNode;
import org.exoplatform.services.jcr.impl.core.query.RelationQueryNode;
import org.exoplatform.services.jcr.impl.core.query.TraversingQueryNodeVisitor;
import org.exoplatform.services.jcr.impl.core.query.lucene.Util;
import org.exoplatform.services.jcr.impl.core.query.sql.JCRSQLQueryBuilder;
import org.exoplatform.services.listener.ListenerService;

/**
 * {@link TrashStorageImpl#updateRestorePath}: the trashed and quarantined
 * nodes taken from below a moved folder follow it, compared with its old path
 * as a literal. The statements are parsed by the repository's own JCR-SQL
 * grammar and their pattern read through the engine's own LIKE conversion;
 * index usage on a real repository is not covered here.
 */
class TrashStorageRestorePathTest {

  private static final String   TRASH_HOME = "/Trash";

  private static final String   WORKSPACE  = "collaboration";

  private ExtendedSession       session;

  private QueryManager          queryManager;

  private final List<String>    statements = new ArrayList<>();

  private final Map<String, List<Node>> selections = new HashMap<>();

  private TrashStorageImpl      trashStorage;

  private ExoContainer          container;

  @BeforeEach
  void setUp() throws Exception {
    RepositoryService repositoryService = mock(RepositoryService.class);
    ManageableRepository repository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    session = mock(ExtendedSession.class);
    Workspace workspace = mock(Workspace.class);
    queryManager = mock(QueryManager.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getName()).thenReturn("repository");
    when(repository.getSystemSession(WORKSPACE)).thenReturn(session);
    when(session.getWorkspace()).thenReturn(workspace);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    when(queryManager.createQuery(anyString(), eq(Query.SQL))).thenAnswer(invocation -> {
      String statement = invocation.getArgument(0);
      statements.add(statement);
      Query query = mock(Query.class);
      QueryResult result = mock(QueryResult.class);
      when(query.execute()).thenReturn(result);
      NodeIterator nodes = iterator(selections.getOrDefault(statement.contains(TRASH_HOME) ? TRASH_HOME
                                                                                         : TrashStorage.QUARANTINE_ROOT,
                                                            List.of()));
      when(result.getNodes()).thenReturn(nodes);
      return query;
    });
    // a current container for the constructor's lookup: without one, the
    // kernel boots a root container, which keeps the repository tests sharing
    // this JVM from starting their own. Held by a field: the kernel keeps the
    // current container through a weak reference only
    container = mock(ExoContainer.class);
    ExoContainerContext.setCurrentContainer(container);
    try {
      trashStorage = new TrashStorageImpl(repositoryService,
                                          mock(SessionProviderService.class),
                                          mock(ListenerService.class),
                                          params());
    } finally {
      ExoContainerContext.setCurrentContainer(null);
    }
  }

  /**
   * Each restore path below the old path takes the new one as a literal
   * prefix, under the trash home and under the quarantine root alike, in one
   * save. A name holding regular expression characters is rewritten as is.
   * Mutants: a {@code replaceFirst} on the old path (the parentheses and the
   * plus read as a pattern, nothing rewritten); the quarantine root dropped
   * from the homes (its node keeps its path).
   */
  @Test
  void rewritesTheRestorePathsBelowTheOldPathInBothHomes() throws Exception {
    String oldPath = "/Groups/spaces/team/Documents/c++ (draft)";
    Node trashed = restoreLocation(oldPath + "/x.docx");
    Node nested = restoreLocation(oldPath + "/sub/y.docx");
    Node quarantined = restoreLocation(oldPath + "/z.pdf");
    selections.put(TRASH_HOME, List.of(trashed, nested));
    selections.put(TrashStorage.QUARANTINE_ROOT, List.of(quarantined));

    trashStorage.updateRestorePath(oldPath, "/Groups/spaces/other/Documents/c++ (final)");

    verify(trashed).setProperty(RESTORE_PATH, "/Groups/spaces/other/Documents/c++ (final)/x.docx");
    verify(nested).setProperty(RESTORE_PATH, "/Groups/spaces/other/Documents/c++ (final)/sub/y.docx");
    verify(quarantined).setProperty(RESTORE_PATH, "/Groups/spaces/other/Documents/c++ (final)/z.pdf");
    verify(session).save();
    assertEquals(List.of(TrashStorageImpl.getRestorePathStatement(TRASH_HOME, oldPath + "/"),
                         TrashStorageImpl.getRestorePathStatement(TrashStorage.QUARANTINE_ROOT, oldPath + "/")),
                 statements);
  }

  /**
   * A node the statement selects whose restore path is the old path itself,
   * another node's, or a sibling folder's sharing its prefix, keeps its path,
   * and nothing is saved. Mutants: {@code startsWith(oldPath)} without the
   * slash (the sibling is rewritten); no comparison at all (both are).
   */
  @Test
  void leavesTheOldPathItselfAndASiblingSharingItsPrefix() throws Exception {
    String oldPath = "/Groups/spaces/team/Documents/a";
    Node itself = restoreLocation(oldPath);
    Node sibling = restoreLocation("/Groups/spaces/team/Documents/ab/x.docx");
    selections.put(TRASH_HOME, List.of(itself, sibling));

    trashStorage.updateRestorePath(oldPath, "/Groups/spaces/team/Documents/b");

    verify(itself, never()).setProperty(eq(RESTORE_PATH), anyString());
    verify(sibling, never()).setProperty(eq(RESTORE_PATH), anyString());
    verify(session, never()).save();
  }

  /**
   * A name holding the LIKE's wildcards and its escape character stands for
   * itself. The engine keeps a backslash before a letter or a digit as a
   * backslash, so the name's backslash precedes a parenthesis. Mutants: each of
   * the three escapes dropped, and the ESCAPE clause dropped.
   */
  @Test
  @DisplayName("Each statement parses under the repository's grammar, and its pattern, as the engine reads a LIKE, selects only below the old path")
  void statementSelectsOnlyBelowTheOldPathAsALiteral() throws Exception {
    String oldPath = "/Users/j___/Private/it's 100%_done\\(x";
    for (String home : List.of(TRASH_HOME, TrashStorage.QUARANTINE_ROOT)) {
      Pattern pattern = Util.createRegexp(restorePathPattern(TrashStorageImpl.getRestorePathStatement(home, oldPath + "/")));

      assertTrue(pattern.matcher(oldPath + "/report.docx").matches());
      assertTrue(pattern.matcher(oldPath + "/sub/report.docx").matches());
      assertFalse(pattern.matcher(oldPath).matches());
      assertFalse(pattern.matcher("/Users/jabc/Private/it's 100%_done\\(x/report.docx").matches());
      assertFalse(pattern.matcher("/Users/j___/Private/it's 100abc_done\\(x/report.docx").matches());
      assertFalse(pattern.matcher("/Users/j___/Private/it's 100%Xdone\\(x/report.docx").matches());
      assertFalse(pattern.matcher("/Users/j___/Private/it's 100%_done(x/report.docx").matches());
    }
  }

  private static String restorePathPattern(String statement) throws Exception {
    QueryRootNode root = JCRSQLQueryBuilder.createQuery(statement,
                                                        new LocationFactory(new NamespaceRegistryImpl()),
                                                        new DefaultQueryNodeFactory());
    List<String> values = new ArrayList<>();
    root.accept(new TraversingQueryNodeVisitor() {
      @Override
      public Object visit(RelationQueryNode node, Object data) {
        if ("restorePath".equals(node.getRelativePath().getName().getName())) {
          assertEquals(RelationQueryNode.OPERATION_LIKE, node.getOperation());
          values.add(node.getStringValue());
        }
        return data;
      }
    }, null);
    assertEquals(1, values.size(), statement);
    return values.get(0);
  }

  private static Node restoreLocation(String restorePath) throws Exception {
    Node node = mock(Node.class);
    Property property = mock(Property.class);
    when(node.hasProperty(RESTORE_PATH)).thenReturn(true);
    when(node.getProperty(RESTORE_PATH)).thenReturn(property);
    when(property.getString()).thenReturn(restorePath);
    return node;
  }

  private static NodeIterator iterator(List<Node> nodes) {
    Iterator<Node> iterator = nodes.iterator();
    NodeIterator nodeIterator = mock(NodeIterator.class);
    when(nodeIterator.hasNext()).thenAnswer(invocation -> iterator.hasNext());
    when(nodeIterator.nextNode()).thenAnswer(invocation -> iterator.next());
    return nodeIterator;
  }

  private static InitParams params() {
    InitParams params = new InitParams();
    for (String[] param : Arrays.asList(new String[] { "trashWorkspace", WORKSPACE },
                                        new String[] { "trashHomeNodePath", TRASH_HOME })) {
      ValueParam valueParam = new ValueParam();
      valueParam.setName(param[0]);
      valueParam.setValue(param[1]);
      params.addParameter(valueParam);
    }
    return params;
  }

}
