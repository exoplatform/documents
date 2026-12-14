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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;

/**
 * The statement that selects the items a user trashed is run by the
 * repository's own engine, on the in-memory repository with its search index
 * that the access-list tests start ({@link JcrAclTestContainer}): which nodes
 * it returns is the engine's answer, which a mocked query cannot give.
 */
class TrashStorageImplQueryTest {

  private static final String         USER        = "trashuser";

  private static final AtomicInteger  COUNTER     = new AtomicInteger();

  private static RepositoryService    repositoryService;

  private static ManageableRepository repository;

  private final List<String>          createdRoots = new ArrayList<>();

  private Session                     session;

  private String                      tag;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repositoryService = JcrAclTestContainer.start().getComponentInstanceOfType(RepositoryService.class);
    repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
  }

  @BeforeEach
  void setUp() throws Exception {
    session = repository.getSystemSession(workspace());
    tag = "trq" + COUNTER.incrementAndGet();
    createdRoots.clear();
  }

  @AfterEach
  void removeTheTree() throws Exception {
    session.refresh(false);
    for (String path : createdRoots) {
      if (session.itemExists(path)) {
        session.getItem(path).remove();
      }
    }
    session.save();
    session.logout();
  }

  /**
   * A node that carries {@code exo:restorePath} is not in the trash for that
   * reason alone: other add-ons write the property on nodes of their own, for
   * instance on a file they quarantine. Only what is under the trash home is
   * returned, at any depth, and not what is under a node whose name starts like
   * the trash home's.
   */
  @Test
  void aNodeOutsideTheTrashHomeThatCarriesARestorePathIsNotReturned() throws Exception {
    Node home = root(tag + "bin's");
    Node quarantine = root(tag + "quarantine");
    Node sibling = root(tag + "bin's2");
    Node inside = trashed(home, "inside", USER);
    Node deeper = trashed(inside, "deeper", USER);
    trashed(quarantine, "outside", USER);
    trashed(sibling, "siblingOfTheHome", USER);
    session.save();

    List<String> paths = paths(home.getPath(), USER);

    assertEquals(List.of(inside.getPath(), deeper.getPath()), paths);
  }

  /**
   * What the user last modified is still selected: the path constraint comes
   * with the user's, it does not replace it
   */
  @Test
  void onlyTheItemsTheUserLastModifiedAreReturned() throws Exception {
    Node home = root(tag + "trash");
    Node mine = trashed(home, "mine", USER);
    trashed(home, "theirs", "anotheruser");
    session.save();

    assertEquals(List.of(mine.getPath()), paths(home.getPath(), USER));
  }

  @Test
  void aTrashHomeWrittenWithATrailingSlashIsRead() throws Exception {
    Node home = root(tag + "trash");
    Node mine = trashed(home, "mine", USER);
    session.save();

    assertEquals(List.of(mine.getPath()), paths(home.getPath() + "/", USER));
  }

  private List<String> paths(String trashHome, String user) throws Exception {
    List<String> paths = new ArrayList<>();
    SessionProvider provider = SessionProvider.createSystemProvider();
    try {
      for (Node node : trashStorage(trashHome).getAllNodeInTrashByUser(provider, user)) {
        paths.add(node.getPath());
      }
    } catch (RepositoryException e) {
      throw new AssertionError("The repository refuses the statement", e);
    } finally {
      provider.close();
    }
    return paths.stream().sorted().toList();
  }

  private static String workspace() {
    return repository.getConfiguration().getDefaultWorkspaceName();
  }

  private Node root(String name) throws Exception {
    Node node = session.getRootNode().addNode(name, "nt:unstructured");
    createdRoots.add(node.getPath());
    return node;
  }

  private Node trashed(Node parent, String name, String lastModifier) throws Exception {
    Node node = parent.addNode(name, "nt:unstructured");
    node.setProperty("exo:restorePath", "/Users/" + tag + "/" + name);
    node.setProperty("exo:restoreWorkspace", workspace());
    node.setProperty("exo:lastModifier", lastModifier);
    return node;
  }

  private TrashStorageImpl trashStorage(String home) throws Exception {
    InitParams params = new InitParams();
    params.addParameter(valueParam("trashWorkspace", workspace()));
    params.addParameter(valueParam("trashHomeNodePath", home));
    return new TrashStorageImpl(repositoryService,
                                mock(SessionProviderService.class),
                                mock(ListenerService.class),
                                mock(NodeHierarchyCreator.class),
                                mock(IdentityManager.class),
                                mock(SpaceService.class),
                                mock(TrashService.class),
                                params);
  }

  private static ValueParam valueParam(String name, String value) {
    ValueParam param = new ValueParam();
    param.setName(name);
    param.setValue(value);
    return param;
  }

}
