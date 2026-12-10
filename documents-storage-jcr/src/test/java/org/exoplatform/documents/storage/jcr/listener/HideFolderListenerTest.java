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
package org.exoplatform.documents.storage.jcr.listener;

import static org.exoplatform.documents.storage.jcr.util.JCRSQLTestSupport.RICH_NAME;
import static org.exoplatform.documents.storage.jcr.util.JCRSQLTestSupport.parsedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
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

import org.junit.jupiter.api.Test;

import org.exoplatform.services.listener.Event;

/**
 * The statement that lists the content of a folder to hide or show keeps the
 * folder's path as the folders it names, when their names hold quotes. How the
 * engine evaluates the path predicate is not covered by this suite.
 */
class HideFolderListenerTest {

  private static final String FOLDER_PATH = "/Groups/spaces/space_a/Documents/" + RICH_NAME;

  @Test
  void theContentOfAFolderIsListedUnderItWhenItsNameHoldsQuotes() throws Exception {
    List<String> statements = new ArrayList<>();
    Session session = mock(Session.class);
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    Query query = mock(Query.class);
    QueryResult queryResult = mock(QueryResult.class);
    when(session.getWorkspace()).thenReturn(workspace);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    when(queryManager.createQuery(anyString(), eq(Query.SQL))).thenAnswer(invocation -> {
      statements.add(invocation.getArgument(0));
      return query;
    });
    when(query.execute()).thenReturn(queryResult);
    when(queryResult.getNodes()).thenReturn(mock(NodeIterator.class));
    Node folder = mock(Node.class);
    when(folder.getPath()).thenReturn(FOLDER_PATH);
    when(folder.getSession()).thenReturn(session);

    new HideFolderListener().onEvent(new Event<>("hide_folder_event", folder, true));

    assertEquals(1, statements.size());
    assertEquals(FOLDER_PATH + "/%", parsedPath(statements.get(0)));
    verify(folder).save();
  }

}
