/*
 * Copyright (C) 2026 eXo Platform SAS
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.commons.persistence.impl.EntityManagerService;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.documents.dao.PublicDocumentAccessDAO;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.PublicDocumentAccessService;
import org.exoplatform.documents.service.PublicDocumentAccessServiceImpl;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.web.security.codec.CodecInitializer;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

/**
 * A second creation of a document's link, refused by the unique index of the
 * changelog: the real service, storage and DAO, in a request's EntityManager,
 * over HSQLDB, which makes the insert at the commit.
 */
class PublicDocumentAccessCreationTest {

  private static final String           DOCUMENT = "document";

  private Connection                    connection;

  private EntityManagerFactory          factory;

  private EntityManagerService          entityManagerService;

  private MockedStatic<ExoContainerContext> containerContext;

  private PublicDocumentAccessStorage   storage;

  private PublicDocumentAccessService   service;

  @BeforeEach
  void openDatabase() throws Exception {
    String url = "jdbc:hsqldb:mem:documents-public-link-" + System.nanoTime();
    connection = DriverManager.getConnection(url, "sa", "");
    RecycleBinDriveChangelogTest.update(connection);
    connection.commit();
    factory = Persistence.createEntityManagerFactory("documents-public-link-test",
                                                     Map.of("jakarta.persistence.jdbc.url", url));
    entityManagerService = new EntityManagerService(factory, new Properties());
    containerContext = mockStatic(ExoContainerContext.class, CALLS_REAL_METHODS);
    containerContext.when(() -> ExoContainerContext.getService(EntityManagerService.class)).thenReturn(entityManagerService);

    IdentityManager identityManager = mock(IdentityManager.class);
    when(identityManager.getIdentity("1")).thenReturn(mock(Identity.class));
    when(identityManager.getIdentity("2")).thenReturn(mock(Identity.class));
    storage = spy(new PublicDocumentAccessStorageImpl(new PublicDocumentAccessDAO(), identityManager));
    service = new PublicDocumentAccessServiceImpl(storage, mock(DocumentFileStorage.class), mock(DocumentFileService.class), mock(CodecInitializer.class));
    entityManagerService.startRequest(null);
  }

  @AfterEach
  void closeDatabase() throws Exception {
    entityManagerService.endRequest(null);
    containerContext.close();
    factory.close();
    try (Statement statement = connection.createStatement()) {
      statement.execute("SHUTDOWN");
    }
    connection.close();
  }

  @Test
  void aSecondCreationOfADocumentsLinkIsReportedAsAlreadyExisting() throws Exception {
    service.createPublicDocumentAccess(1L, DOCUMENT, null, 0L, false);
    // The second request starts before the first one saved its link
    entityManagerService.endRequest(null);
    entityManagerService.startRequest(null);
    doReturn(null).when(storage).getPublicDocumentAccessByNodeId(anyString());

    assertThrows(ObjectAlreadyExistsException.class,
                 () -> service.createPublicDocumentAccess(2L, DOCUMENT, null, 0L, false));

    assertEquals(List.of(DOCUMENT + " by 1"), links());
  }

  @Test
  void anotherFailureGivesNoLink() throws Exception {
    assertNull(service.createPublicDocumentAccess(3L, DOCUMENT, null, 0L, false));

    assertEquals(List.of(), links());
  }

  private List<String> links() throws Exception {
    List<String> links = new ArrayList<>();
    try (Statement statement = connection.createStatement();
         ResultSet rows = statement.executeQuery("SELECT NODE_ID, CREATOR_ID FROM DOCUMENTS_PUBLIC_ACCESS")) {
      while (rows.next()) {
        links.add(rows.getString("NODE_ID") + " by " + rows.getLong("CREATOR_ID"));
      }
    }
    return links;
  }

}
