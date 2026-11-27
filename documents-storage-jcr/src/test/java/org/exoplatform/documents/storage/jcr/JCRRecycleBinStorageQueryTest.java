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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Set;

import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;

/**
 * The statements of the Recycle Bin that select what leaves it, run on the
 * engine the platform queries with: the eXo JCR and its search index, where
 * JCRRecycleBinStorageTest only parses them.
 */
class JCRRecycleBinStorageQueryTest {

  /** The mixin ecms gives a node in the trash, reduced to the property the bin reads here. */
  private static final String RESTORE_LOCATION_NODE_TYPE = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"exo:restoreLocation\" isMixin=\"true\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<propertyDefinitions>"
      + "<propertyDefinition name=\"exo:trashId\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "</propertyDefinitions></nodeType></nodeTypes>";

  /** Deleted at 08:00 UTC, written with an offset of two hours. */
  private static final String EXPIRED                    = "0f8fad5b-d9cb-469f-a165-70867728950e";

  /** Deleted at 09:00 UTC, written with an offset of two hours. */
  private static final String KEPT                       = "7c9e6679-7425-40de-944b-e07fc1f90ae7";

  /** Deleted at the very instant the purge selects before. */
  private static final String AT_THE_INSTANT             = "16fd2706-8baf-433b-82eb-8c7fada847da";

  /** In the bin of another drive, deleted a year earlier. */
  private static final String OF_ANOTHER_DRIVE           = "886313e1-3b8a-4372-9b90-0c9aee199e5d";

  /** Marked as an item, outside the trash. */
  private static final String OUTSIDE_THE_TRASH          = "d9428888-122b-41f5-a5cf-1d6c8e1e6b0c";

  /** The instant the purge selects before: 08:30 UTC. */
  private static final Instant PURGE_BEFORE              = Instant.parse("2001-06-01T08:30:00Z");

  private static Session       systemSession;

  private static JCRRecycleBinStorage storage;

  @BeforeAll
  static void setUpRepository() throws Exception {
    RepositoryService repositoryService = JcrAclContainer.start().getComponentInstanceOfType(RepositoryService.class);
    ManageableRepository repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    systemSession = repository.getSystemSession(repository.getConfiguration().getDefaultWorkspaceName());
    ExtendedNodeTypeManager nodeTypes = (ExtendedNodeTypeManager) systemSession.getWorkspace().getNodeTypeManager();
    nodeTypes.registerNodeTypes(new ByteArrayInputStream(RESTORE_LOCATION_NODE_TYPE.getBytes(StandardCharsets.UTF_8)),
                                ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                "text/xml");
    try (InputStream documentsNodeTypes = JCRRecycleBinStorageQueryTest.class.getResourceAsStream("/conf/documents-nodetypes.xml")) {
      nodeTypes.registerNodeTypes(documentsNodeTypes, ExtendedNodeTypeManager.IGNORE_IF_EXISTS, "text/xml");
    }

    Node root = systemSession.getRootNode();
    Node trash = root.addNode("Trash", "nt:folder");
    Node johnBin = trash.addNode("Users", "nt:folder").addNode("john", "nt:folder");
    item(johnBin, "expired.txt", EXPIRED, "7", "2001-06-01T10:00:00+02:00");
    item(johnBin, "kept.txt", KEPT, "7", "2001-06-01T11:00:00+02:00");
    item(johnBin, "at-the-instant.txt", AT_THE_INSTANT, "7", "2001-06-01T08:30:00Z");
    Node marketingBin = trash.addNode("Groups", "nt:folder").addNode("marketing", "nt:folder");
    item(marketingBin, "theirs.txt", OF_ANOTHER_DRIVE, "9", "2000-06-01T08:00:00Z");
    item(root.addNode("Elsewhere", "nt:folder"), "out.txt", OUTSIDE_THE_TRASH, "7", "2000-06-01T08:00:00Z");
    systemSession.save();

    TrashStorage trashStorage = mock(TrashStorage.class);
    when(trashStorage.getTrashHomeNode()).thenReturn(trash);
    storage = new JCRRecycleBinStorage(repositoryService, trashStorage, null, null, null);
  }

  @AfterAll
  static void closeSession() {
    if (systemSession != null) {
      systemSession.logout();
    }
  }

  @Test
  void thePurgeSelectsTheItemsOfEveryBinDeletedStrictlyBeforeTheInstantWhateverTheOffsetTheyWereWrittenWith() throws Exception {
    List<String> ids = storage.getIdsDeletedBefore(PURGE_BEFORE);

    assertEquals(2, ids.size(), ids::toString);
    assertEquals(Set.of(EXPIRED, OF_ANOTHER_DRIVE), Set.copyOf(ids));
  }

  @Test
  void theIdsOfABinAreTheItemsOfItsDriveInTheTrash() throws Exception {
    List<String> ids = storage.getItemIds(7);

    assertEquals(3, ids.size(), ids::toString);
    assertEquals(Set.of(EXPIRED, KEPT, AT_THE_INSTANT), Set.copyOf(ids));
  }

  private static void item(Node bin, String name, String id, String ownerId, String deletedDate) throws Exception {
    Node item = bin.addNode(name, "nt:folder");
    item.addMixin("exo:recycleBinItem");
    item.addMixin("exo:restoreLocation");
    item.setProperty("exo:trashId", id);
    item.setProperty("exo:recycleBinOwner", ownerId);
    item.setProperty("exo:deletedDate", GregorianCalendar.from(ZonedDateTime.parse(deletedDate)));
  }
}
