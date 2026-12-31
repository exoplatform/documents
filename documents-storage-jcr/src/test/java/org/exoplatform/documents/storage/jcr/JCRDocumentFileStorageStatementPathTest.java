/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.storage.jcr;

import static org.exoplatform.documents.storage.jcr.util.JCRSQLTestSupport.RICH_NAME;
import static org.exoplatform.documents.storage.jcr.util.JCRSQLTestSupport.parsedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Session;
import javax.jcr.Workspace;
import javax.jcr.query.Query;
import javax.jcr.query.QueryManager;
import javax.jcr.query.QueryResult;
import javax.jcr.query.RowIterator;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import org.exoplatform.documents.constant.DocumentSortField;
import org.exoplatform.documents.model.DocumentFolderFilter;
import org.exoplatform.documents.model.DocumentTimelineFilter;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.impl.core.query.QueryImpl;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * Each site that writes a folder's path into a JCR SQL statement keeps the
 * path when the names of its folders hold quotes: the statement the site hands
 * to the repository parses, under the repository's own grammar, to the same
 * folders. How the engine evaluates the path predicate and which index it uses
 * are not covered by this suite.
 */
class JCRDocumentFileStorageStatementPathTest {

  private static final String            ROOT_PATH   = "/Users/u___/us___/use___/user/Private";

  private static final String            FOLDER_PATH = ROOT_PATH + "/" + RICH_NAME;

  private final List<String>             statements  = new ArrayList<>();

  private final List<QueryImpl>          queries     = new ArrayList<>();

  private MockedStatic<JCRDocumentsUtil> jcrDocumentsUtil;

  private RepositoryService              repositoryService;

  private IdentityManager                identityManager;

  private Session                        session;

  private SessionProvider                sessionProvider;

  private Identity                       aclIdentity;

  private JCRDocumentFileStorage         storage;

  @BeforeEach
  void setUp() throws Exception {
    repositoryService = mock(RepositoryService.class);
    identityManager = mock(IdentityManager.class);
    aclIdentity = mock(Identity.class);
    when(aclIdentity.getUserId()).thenReturn("user");
    storage = new JCRDocumentFileStorage(null,
                                         repositoryService,
                                         null,
                                         identityManager,
                                         mock(SpaceService.class),
                                         null,
                                         null,
                                         null,
                                         null,
                                         null,
                                         null,
                                         // a live folder: nothing the test reads is in the trash
                                         mock(TrashStorage.class));

    ManageableRepository repository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");

    session = mock(Session.class);
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    when(session.getWorkspace()).thenReturn(workspace);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    when(queryManager.createQuery(anyString(), eq(Query.SQL))).thenAnswer(invocation -> {
      statements.add(invocation.getArgument(0));
      QueryImpl query = mock(QueryImpl.class);
      queries.add(query);
      QueryResult result = mock(QueryResult.class);
      when(query.execute()).thenReturn(result);
      when(result.getNodes()).thenReturn(mock(NodeIterator.class));
      when(result.getRows()).thenReturn(mock(RowIterator.class));
      return query;
    });

    sessionProvider = mock(SessionProvider.class);
    when(sessionProvider.getSession(anyString(), any())).thenReturn(session);
    jcrDocumentsUtil = mockStatic(JCRDocumentsUtil.class);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity)).thenReturn(sessionProvider);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getSortField(any(), anyBoolean())).thenCallRealMethod();
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getSortDirection(any())).thenCallRealMethod();
  }

  @AfterEach
  void tearDown() {
    jcrDocumentsUtil.close();
  }

  @Test
  void hasFolderNodesProbesTheChildrenOfAFolderWhoseNameHoldsQuotes() throws Exception {
    Node folder = folderNode(FOLDER_PATH);

    storage.hasFolderNodes(folder, false);

    assertEquals(1, statements.size());
    assertEquals(FOLDER_PATH + "/%", parsedPath(statements.get(0)));
  }

  @Test
  void hasFolderNodesStopsAtTheFirstSubFolder() throws Exception {
    Node folder = folderNode(FOLDER_PATH);

    storage.hasFolderNodes(folder, false);

    InOrder order = inOrder(queries.get(0));
    order.verify(queries.get(0)).setLimit(1);
    order.verify(queries.get(0)).execute();
  }

  @Test
  void theFolderListingReadsTheChildrenOfAFolderWhoseNameHoldsQuotes() throws Exception {
    Node folder = folderNode(FOLDER_PATH);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "folderId")).thenReturn(folder);
    DocumentFolderFilter filter = new DocumentFolderFilter("folderId", null, 1L, null);
    filter.setSortField(DocumentSortField.NAME);
    filter.setAscending(true);

    storage.getFolderChildNodes(filter, aclIdentity, 0, 10);

    // the folders, then the files
    assertEquals(2, statements.size());
    for (String statement : statements) {
      assertEquals(FOLDER_PATH + "/%", parsedPath(statement));
    }
  }

  @Test
  void theTimelineFromAFolderReadsTheDocumentsUnderItWhenItsNameHoldsQuotes() throws Exception {
    Node folder = folderNode(FOLDER_PATH);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "folderId")).thenReturn(folder);
    when(identityManager.getIdentity("1")).thenReturn(mock(org.exoplatform.social.core.identity.model.Identity.class));
    DocumentTimelineFilter filter = new DocumentTimelineFilter();
    filter.setOwnerId(1L);
    filter.setParentFolderId("folderId");
    filter.setSortField(DocumentSortField.MODIFIED_DATE);

    storage.getFilesTimeline(filter, aclIdentity, 0, 10);

    assertEquals(1, statements.size());
    assertEquals(FOLDER_PATH + "/%", parsedPath(statements.get(0)));
  }

  @Test
  void theTimelineSizesCountTheDocumentsUnderTheRootWhenItsNameHoldsQuotes() throws Exception {
    org.exoplatform.social.core.identity.model.Identity owner = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(identityManager.getIdentity("1")).thenReturn(owner);
    Node root = folderNode(FOLDER_PATH);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getIdentityRootNode(any(), any(), anyString(), any(), any(SessionProvider.class)))
                    .thenReturn(root);
    DocumentTimelineFilter filter = new DocumentTimelineFilter();
    filter.setOwnerId(1L);

    storage.getGroupDocumentsCount(filter, aclIdentity);

    assertFalse(statements.isEmpty());
    for (String statement : statements) {
      assertEquals(FOLDER_PATH + "/%", parsedPath(statement));
    }
  }

  @Test
  void theCategoriesOfADriveAreReadUnderItsRootWhenItsNameHoldsQuotes() throws Exception {
    org.exoplatform.social.core.identity.model.Identity owner = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(owner.getRemoteId()).thenReturn("user");
    when(identityManager.getIdentity(1L)).thenReturn(owner);
    Node root = folderNode(FOLDER_PATH);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getIdentityRootNode(any(), any(), anyString(), any(), any(SessionProvider.class)))
                    .thenReturn(root);

    storage.getDocumentCategoryIds(1L, aclIdentity);

    assertEquals(1, statements.size());
    assertEquals(FOLDER_PATH + "/%", parsedPath(statements.get(0)));
  }

  private Node folderNode(String path) throws Exception {
    Node folder = mock(Node.class);
    when(folder.getPath()).thenReturn(path);
    when(folder.getSession()).thenReturn(session);
    return folder;
  }

}
