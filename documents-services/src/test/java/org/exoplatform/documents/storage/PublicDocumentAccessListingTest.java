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
package org.exoplatform.documents.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

import org.exoplatform.commons.persistence.impl.EntityManagerHolder;
import org.exoplatform.documents.dao.PublicDocumentAccessDAO;
import org.exoplatform.social.core.manager.IdentityManager;

/**
 * Runs the read of the public access links of a set of nodes through the real
 * DAO, Hibernate and HSQLDB, on the schema the changelog builds. MySQL and
 * PostgreSQL are not run here.
 */
class PublicDocumentAccessListingTest {

  private Connection                        keeper;

  private EntityManagerFactory              factory;

  private EntityManager                     entityManager;

  private EntityManager                     queries;

  private MockedStatic<EntityManagerHolder> entityManagerHolder;

  private PublicDocumentAccessStorage       storage;

  @BeforeEach
  void openDatabase() throws Exception {
    String url = "jdbc:hsqldb:mem:documents-public-access-" + System.nanoTime();
    keeper = DriverManager.getConnection(url, "sa", "");
    RecycleBinDriveChangelogTest.update(keeper);
    insertLink(1, "linked");
    insertLink(2, "expired");
    insertLink(3, "elsewhere");
    keeper.commit();
    factory = Persistence.createEntityManagerFactory("documents-public-access-test", Map.of("jakarta.persistence.jdbc.url", url));
    entityManager = factory.createEntityManager();
    entityManagerHolder = mockStatic(EntityManagerHolder.class);
    // Hands every call to the real entity manager, and records them
    queries = mock(EntityManager.class, delegatesTo(entityManager));
    entityManagerHolder.when(EntityManagerHolder::get).thenReturn(queries);
    storage = new PublicDocumentAccessStorageImpl(new PublicDocumentAccessDAO(), mock(IdentityManager.class));
  }

  @AfterEach
  void closeDatabase() throws Exception {
    if (entityManagerHolder != null) {
      entityManagerHolder.close();
    }
    if (entityManager != null && entityManager.isOpen()) {
      entityManager.close();
    }
    if (factory != null) {
      factory.close();
    }
    try (Statement statement = keeper.createStatement()) {
      statement.execute("SHUTDOWN");
    }
    keeper.close();
  }

  @Test
  void onlyTheAskedNodesThatHaveALinkAreGiven() {
    // An expired link counts, as it does for a single node
    assertEquals(Set.of("linked", "expired"), storage.getNodeIdsWithPublicAccess(List.of("linked", "expired", "notLinked")));
    assertEquals(Set.of(), storage.getNodeIdsWithPublicAccess(List.of("notLinked")));
    assertEquals(Set.of(), storage.getNodeIdsWithPublicAccess(List.of()));
  }

  /** A listing without a limit is read by slices of 1000 ids (EXO-97447). */
  @Test
  void aLongListIsReadBySlices() {
    List<String> nodeIds = new ArrayList<>(IntStream.range(0, 1000).mapToObj(i -> "notLinked" + i).toList());
    nodeIds.add("linked");

    assertEquals(Set.of("linked"), storage.getNodeIdsWithPublicAccess(nodeIds));

    verify(queries, times(2)).createQuery(anyString(), eq(String.class));
  }

  @Test
  void aRepeatedIdIsGivenOnceAcrossSlices() {
    List<String> nodeIds = new ArrayList<>(IntStream.range(0, 1000).mapToObj(i -> "notLinked" + i).toList());
    nodeIds.add(0, "linked");
    nodeIds.add("linked");

    assertEquals(List.of("linked"), new PublicDocumentAccessDAO().findNodeIdsWithPublicAccess(nodeIds));
  }

  private void insertLink(long id, String nodeId) throws Exception {
    String expiration = "expired".equals(nodeId) ? "TIMESTAMP '2020-01-01 00:00:00'" : "NULL";
    try (Statement statement = keeper.createStatement()) {
      statement.execute("INSERT INTO DOCUMENTS_PUBLIC_ACCESS (ID, NODE_ID, EXPIRATION_DATE) VALUES (" + id + ", '" + nodeId
          + "', " + expiration + ")");
    }
  }

}
