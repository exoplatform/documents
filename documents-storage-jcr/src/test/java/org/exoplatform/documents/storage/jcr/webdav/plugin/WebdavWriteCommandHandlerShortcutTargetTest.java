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
package org.exoplatform.documents.storage.jcr.webdav.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.Property;
import javax.jcr.Session;
import javax.xml.namespace.QName;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.JcrAclRepository;
import org.exoplatform.documents.webdav.model.WebDavItemProperty;
import org.exoplatform.documents.webdav.model.constant.PropertyConstants;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;

/**
 * A WebDAV PROPPATCH never repoints a shortcut: the properties that name an
 * {@code exo:symlink}'s target are answered 409 and left as they are, set or
 * removed, as {@code jcr:data} and {@code exo:permissions} are, on a real
 * repository with ecms's {@code exo:symlink} registered.
 */
class WebdavWriteCommandHandlerShortcutTargetTest {

  /** ecms's exo:symlink (nodetypes-config-extended.xml), exo:primaryType optional as in the other repository tests. */
  private static final String         SYMLINK_NODE_TYPE = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"exo:symlink\" isMixin=\"false\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<supertypes><supertype>nt:hierarchyNode</supertype></supertypes><propertyDefinitions>"
      + "<propertyDefinition name=\"exo:workspace\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "<propertyDefinition name=\"exo:uuid\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"true\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "<propertyDefinition name=\"exo:primaryType\" requiredType=\"Name\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "</propertyDefinitions></nodeType></nodeTypes>";

  /** A mixin of this test's own declaring exo:uuid, so that a node of another type than exo:symlink holds one. */
  private static final String         FIXTURE_MIXIN     = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"exo:webdavShortcutTargetFixture\" isMixin=\"true\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<propertyDefinitions>"
      + "<propertyDefinition name=\"exo:uuid\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
      + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>"
      + "</propertyDefinitions></nodeType></nodeTypes>";

  private static final String         WORKSPACE         = JcrAclRepository.WORKSPACE;

  private static final String         EXO_URI           = "http://www.exoplatform.com/jcr/exo/1.0";

  private static final String         CONFLICT          = PropertyConstants.getStatusDescription(409);

  private static final String         OK                = PropertyConstants.getStatusDescription(200);

  private static ManageableRepository repository;

  private String                      root;

  private Session                     session;

  private WebdavWriteCommandHandler   handler;

  @BeforeAll
  static void setUpRepository() throws Exception {
    repository = JcrAclRepository.start();
    Session system = repository.getSystemSession(WORKSPACE);
    try {
      ExtendedNodeTypeManager nodeTypeManager = (ExtendedNodeTypeManager) system.getWorkspace().getNodeTypeManager();
      nodeTypeManager.registerNodeTypes(new ByteArrayInputStream(SYMLINK_NODE_TYPE.getBytes(StandardCharsets.UTF_8)),
                                        ExtendedNodeTypeManager.REPLACE_IF_EXISTS,
                                        "text/xml");
      nodeTypeManager.registerNodeTypes(new ByteArrayInputStream(FIXTURE_MIXIN.getBytes(StandardCharsets.UTF_8)),
                                        ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                        "text/xml");
    } finally {
      system.logout();
    }
  }

  @BeforeEach
  void setUp() throws Exception {
    root = "/w" + UUID.randomUUID().toString().replace("-", "");
    session = repository.getSystemSession(WORKSPACE);
    Node folder = session.getRootNode().addNode(root.substring(1), "nt:unstructured");
    Node link = folder.addNode("link", "exo:symlink");
    link.setProperty("exo:uuid", "target-a");
    link.setProperty("exo:workspace", WORKSPACE);
    Node other = folder.addNode("other", "nt:folder");
    other.addMixin("exo:webdavShortcutTargetFixture");
    other.setProperty("exo:uuid", "kept");
    session.save();
    PathCommandHandler pathCommandHandler = mock(PathCommandHandler.class);
    when(pathCommandHandler.resolveToJcrPath(any(), eq("/john (5)/link"))).thenReturn(root + "/link");
    when(pathCommandHandler.resolveToJcrPath(any(), eq("/john (5)/other"))).thenReturn(root + "/other");
    handler = new WebdavWriteCommandHandler(mock(SessionProviderService.class),
                                            JcrAclRepository.repositoryService(),
                                            mock(TrashStorage.class),
                                            mock(SettingService.class),
                                            pathCommandHandler);
  }

  @AfterEach
  void tearDown() throws Exception {
    session.refresh(false);
    session.getItem(root).remove();
    session.save();
    session.logout();
  }

  /**
   * Setting a shortcut's exo:uuid, exo:workspace or exo:primaryType answers
   * 409 and stores nothing. Mutant: the shortcut target test removed from the
   * property write.
   */
  @Test
  void settingAShortcutsTargetIsRefused() throws Exception {
    Map<String, Collection<WebDavItemProperty>> result =
                                                       handler.saveProperties(session,
                                                                              "/john (5)/link",
                                                                              List.of(exo("uuid", "target-b"),
                                                                                      exo("workspace", "system"),
                                                                                      exo("primaryType", "nt:folder")),
                                                                              List.of());

    assertEquals(Set.of(CONFLICT), result.keySet(), result.toString());
    assertEquals(3, result.get(CONFLICT).size());
    assertEquals("target-a", ((Property) session.getItem(root + "/link/exo:uuid")).getString());
    assertEquals(WORKSPACE, ((Property) session.getItem(root + "/link/exo:workspace")).getString());
  }

  /**
   * Removing a shortcut's exo:workspace answers 409 and keeps it. Mutant: the
   * shortcut target test removed from the property removal.
   */
  @Test
  void removingAShortcutsTargetIsRefused() throws Exception {
    Map<String, Collection<WebDavItemProperty>> result = handler.saveProperties(session,
                                                                                "/john (5)/link",
                                                                                List.of(),
                                                                                List.of(exo("workspace", null)));

    assertEquals(Set.of(CONFLICT), result.keySet(), result.toString());
    assertEquals(1, result.get(CONFLICT).size());
    assertTrue(session.itemExists(root + "/link/exo:workspace"));
  }

  /**
   * The refusal is the shortcut's: a property of that name on a folder whose
   * mixin declares it is written. Mutant: the node type test removed.
   */
  @Test
  void theSamePropertyOnAnotherNodeIsWritten() throws Exception {
    Map<String, Collection<WebDavItemProperty>> result = handler.saveProperties(session,
                                                                                "/john (5)/other",
                                                                                List.of(exo("uuid", "changed")),
                                                                                List.of());

    assertEquals(Set.of(OK), result.keySet(), result.toString());
    assertEquals(1, result.get(OK).size());
    assertEquals("changed", ((Property) session.getItem(root + "/other/exo:uuid")).getString());
  }

  private static WebDavItemProperty exo(String localName, String value) {
    WebDavItemProperty property = new WebDavItemProperty(new QName(EXO_URI, localName, "exo"));
    if (value != null) {
      property.setValue(value);
    }
    return property;
  }

}
