/*
 * Copyright (C) 2022 eXo Platform SAS.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, see<http://www.gnu.org/licenses/>.
 */
package org.exoplatform.documents.storage.jcr.util;

import static org.mockito.ArgumentMatchers.any;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.jcr.AccessDeniedException;
import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Property;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.Value;
import javax.jcr.ValueFormatException;
import javax.jcr.nodetype.NodeType;
import javax.jcr.version.Version;
import javax.jcr.version.VersionHistory;

import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.commons.utils.PropertyManager;
import org.exoplatform.documents.constant.DocumentSortField;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.DocumentFolderFilter;
import org.exoplatform.documents.model.DownloadTooLargeException;
import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.model.FileVersion;
import org.exoplatform.documents.model.NodePermission;
import org.exoplatform.documents.model.TrashElementNode;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.documents.storage.jcr.model.DownloadBudget;
import org.exoplatform.documents.storage.jcr.search.DocumentFileSearchResult;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.jcr.access.AccessControlEntry;
import org.exoplatform.services.jcr.access.AccessControlList;
import org.exoplatform.services.jcr.access.AccessManager;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.jcr.impl.core.SessionImpl;
import org.exoplatform.services.jcr.impl.core.value.StringValue;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.organization.Group;
import org.exoplatform.services.organization.GroupHandler;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.social.space.security.model.SpaceSecuritySettings;
import io.meeds.social.space.security.service.SpaceSecurityService;

@RunWith(MockitoJUnitRunner.Silent.class)
public class JCRDocumentsUtilTest {

  private static final MockedStatic<CommonsUtils>        COMMONS_UTILS_UTIL    = mockStatic(CommonsUtils.class);

  @AfterClass
  public static void afterRunBare() throws Exception { // NOSONAR
    COMMONS_UTILS_UTIL.close();
  }

  @Before
  public void setUp() throws Exception {
    JCRDeleteFileStorage jcrDeleteFileStorage = mock(JCRDeleteFileStorage.class);
    COMMONS_UTILS_UTIL.when(() -> CommonsUtils.getService(JCRDeleteFileStorage.class)).thenReturn(jcrDeleteFileStorage);
  }

  @Test
  public void testComputeDocumentAclCanManageAccess() throws Exception {
    NodeImpl node = mock(NodeImpl.class);
    when(node.getACL()).thenReturn(new AccessControlList("root",
                                                         List.of(new AccessControlEntry("mary", PermissionType.READ),
                                                                 new AccessControlEntry("mary", PermissionType.SET_PROPERTY),
                                                                 new AccessControlEntry("john", PermissionType.READ))));
    when(node.getPath()).thenReturn("/Groups/spaces/team/Documents/report.docx");
    IdentityManager identityManager = mock(IdentityManager.class);
    SpaceService spaceService = mock(SpaceService.class);
    Space space = new Space();
    space.setId(7L);
    SpaceSecuritySettings settings = new SpaceSecuritySettings();
    settings.setLimitAccessManagement(true);
    SpaceSecurityService spaceSecurityService = mock(SpaceSecurityService.class);
    when(spaceSecurityService.getDisplaySettings(space)).thenReturn(settings);
    COMMONS_UTILS_UTIL.when(() -> CommonsUtils.getService(SpaceSecurityService.class)).thenReturn(spaceSecurityService);
    DocumentSpaceGuard guard = mock(DocumentSpaceGuard.class);
    when(guard.getDocumentSpace(node)).thenReturn(space);

    try (MockedStatic<DocumentSpaceGuard> guards = mockStatic(DocumentSpaceGuard.class)) {
      guards.when(DocumentSpaceGuard::getInstance).thenReturn(guard);

      // an editor the space refuses
      FileNode document = new FileNode();
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), identityManager, spaceService);
      assertTrue(document.getAcl().isCanEdit());
      assertFalse(document.getAcl().isCanManageAccess());

      // an editor the space allows
      when(spaceSecurityService.canManageDocumentsAccess(space, settings, "mary")).thenReturn(true);
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), identityManager, spaceService);
      assertTrue(document.getAcl().isCanManageAccess());

      // a reader never manages access
      when(spaceSecurityService.canManageDocumentsAccess(space, settings, "john")).thenReturn(true);
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("john"), identityManager, spaceService);
      assertFalse(document.getAcl().isCanEdit());
      assertFalse(document.getAcl().isCanManageAccess());

      // a document of no space
      when(guard.getDocumentSpace(node)).thenReturn(null);
      when(spaceSecurityService.canManageDocumentsAccess(space, settings, "mary")).thenReturn(false);
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), identityManager, spaceService);
      assertTrue(document.getAcl().isCanManageAccess());

      // a space that cannot be resolved is shown as refused
      when(guard.getDocumentSpace(node)).thenThrow(new RepositoryException("unreadable"));
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), identityManager, spaceService);
      assertFalse(document.getAcl().isCanManageAccess());
    }
  }

  /**
   * A listing decides once per space and user, not once per document.
   * Mutant: no shared decision asks the space for every document.
   */
  @Test
  public void testAListingDecidesAccessManagementOncePerSpace() throws Exception {
    NodeImpl node = mock(NodeImpl.class);
    when(node.getACL()).thenReturn(new AccessControlList("root",
                                                         List.of(new AccessControlEntry("mary", PermissionType.READ),
                                                                 new AccessControlEntry("mary", PermissionType.SET_PROPERTY))));
    Space space = new Space();
    space.setId(7L);
    SpaceSecuritySettings settings = new SpaceSecuritySettings();
    settings.setLimitAccessManagement(true);
    SpaceSecurityService spaceSecurityService = mock(SpaceSecurityService.class);
    when(spaceSecurityService.getDisplaySettings(space)).thenReturn(settings);
    when(spaceSecurityService.canManageDocumentsAccess(space, settings, "mary")).thenReturn(true);
    COMMONS_UTILS_UTIL.when(() -> CommonsUtils.getService(SpaceSecurityService.class)).thenReturn(spaceSecurityService);
    DocumentSpaceGuard guard = mock(DocumentSpaceGuard.class);
    when(guard.getDocumentSpace(node)).thenReturn(space);

    try (MockedStatic<DocumentSpaceGuard> guards = mockStatic(DocumentSpaceGuard.class)) {
      guards.when(DocumentSpaceGuard::getInstance).thenReturn(guard);
      FileNode first = new FileNode();
      FileNode second = new FileNode();
      try (AccessDecisionScope decisions = JCRDocumentsUtil.openAccessDecisions()) {
        JCRDocumentsUtil.computeDocumentAcl(node, first, new Identity("mary"), mock(IdentityManager.class), mock(SpaceService.class));
        JCRDocumentsUtil.computeDocumentAcl(node, second, new Identity("mary"), mock(IdentityManager.class), mock(SpaceService.class));
      }

      assertTrue(first.getAcl().isCanManageAccess());
      assertTrue(second.getAcl().isCanManageAccess());
      verify(spaceSecurityService, times(1)).canManageDocumentsAccess(space, settings, "mary");
      verify(spaceSecurityService, times(1)).isDocumentsKeptInside(settings);
    }
  }

  /**
   * A listing flags the documents of a space keeping its documents inside,
   * decided on the space's cached settings; a document of no space is not
   * flagged, and one whose space cannot be resolved is shown as kept inside.
   */
  @Test
  public void testComputeDocumentAclKeptInsideSpace() throws Exception {
    NodeImpl node = mock(NodeImpl.class);
    when(node.getACL()).thenReturn(new AccessControlList("root",
                                                         List.of(new AccessControlEntry("mary", PermissionType.READ),
                                                                 new AccessControlEntry("mary", PermissionType.SET_PROPERTY))));
    Space space = new Space();
    space.setId(7L);
    space.setPrettyName("projects");
    SpaceSecuritySettings settings = new SpaceSecuritySettings();
    settings.setKeepDocumentsInside(true);
    SpaceSecurityService spaceSecurityService = mock(SpaceSecurityService.class);
    when(spaceSecurityService.getDisplaySettings(space)).thenReturn(settings);
    when(spaceSecurityService.canManageDocumentsAccess(space, settings, "mary")).thenReturn(true);
    when(spaceSecurityService.isDocumentsKeptInside(settings)).thenReturn(true);
    COMMONS_UTILS_UTIL.when(() -> CommonsUtils.getService(SpaceSecurityService.class)).thenReturn(spaceSecurityService);
    DocumentSpaceGuard guard = mock(DocumentSpaceGuard.class);
    when(guard.getDocumentSpace(node)).thenReturn(space);

    try (MockedStatic<DocumentSpaceGuard> guards = mockStatic(DocumentSpaceGuard.class)) {
      guards.when(DocumentSpaceGuard::getInstance).thenReturn(guard);
      FileNode document = new FileNode();

      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), mock(IdentityManager.class), mock(SpaceService.class));
      assertTrue(document.getAcl().isKeptInsideSpace());
      assertTrue(document.getAcl().isCanManageAccess());
      assertEquals("projects", document.getAcl().getSpacePrettyName());
      verify(spaceSecurityService, never()).getSettings(anyLong());

      when(spaceSecurityService.isDocumentsKeptInside(settings)).thenReturn(false);
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), mock(IdentityManager.class), mock(SpaceService.class));
      assertFalse(document.getAcl().isKeptInsideSpace());
      assertEquals("projects", document.getAcl().getSpacePrettyName());

      // the space resolved, its settings unreadable: shown as refusing both, its name kept
      when(spaceSecurityService.getDisplaySettings(space)).thenThrow(new IllegalStateException("unreadable settings"));
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), mock(IdentityManager.class), mock(SpaceService.class));
      assertTrue(document.getAcl().isKeptInsideSpace());
      assertFalse(document.getAcl().isCanManageAccess());
      assertEquals("projects", document.getAcl().getSpacePrettyName());

      when(guard.getDocumentSpace(node)).thenReturn(null);
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), mock(IdentityManager.class), mock(SpaceService.class));
      assertFalse(document.getAcl().isKeptInsideSpace());
      assertTrue(document.getAcl().isCanManageAccess());
      assertNull(document.getAcl().getSpacePrettyName());

      when(guard.getDocumentSpace(node)).thenThrow(new RepositoryException("unreadable"));
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), mock(IdentityManager.class), mock(SpaceService.class));
      assertTrue(document.getAcl().isKeptInsideSpace());
      assertFalse(document.getAcl().isCanManageAccess());
      assertNull(document.getAcl().getSpacePrettyName());
    }
  }

  /**
   * A folder listing decides once per space and user, not once per document.
   * Mutant: a folder listing outside a decision scope asks the space for every
   * document.
   */
  @Test
  public void testAFolderListingDecidesAccessManagementOncePerSpace() throws Exception {
    NodeImpl first = listedFile("a.docx");
    NodeImpl second = listedFile("b.docx");
    NodeIterator nodes = mock(NodeIterator.class);
    when(nodes.hasNext()).thenReturn(true, true, false);
    when(nodes.nextNode()).thenReturn(first, second);
    DocumentFolderFilter filter = mock(DocumentFolderFilter.class);
    when(filter.getSortField()).thenReturn(DocumentSortField.NAME);
    when(filter.isAscending()).thenReturn(true);
    SpaceSecurityService spaceSecurityService = spaceLimitingAccessManagement();

    DocumentSpaceGuard guard = guardOfListedSpace();
    try (MockedStatic<DocumentSpaceGuard> guards = mockStatic(DocumentSpaceGuard.class)) {
      guards.when(DocumentSpaceGuard::getInstance).thenReturn(guard);

      List<AbstractNode> listed = JCRDocumentsUtil.toNodes(mock(IdentityManager.class),
                                                           mock(ExtendedSession.class),
                                                           nodes,
                                                           new Identity("mary"),
                                                           mock(SpaceService.class),
                                                           false,
                                                           filter);

      assertEquals(2, listed.size());
      assertTrue(listed.stream().allMatch(node -> node.getAcl().isCanManageAccess()));
      verify(spaceSecurityService, times(1)).canManageDocumentsAccess(any(), any(), eq("mary"));
    }
  }

  /**
   * The documents a search returns decide once per space and user. Mutant:
   * converting the results outside a decision scope asks the space for every
   * document.
   */
  @Test
  public void testSearchResultsDecideAccessManagementOncePerSpace() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    NodeImpl first = listedFile("a.docx");
    NodeImpl second = listedFile("b.docx");
    when(session.getNodeByIdentifier("a")).thenReturn(first);
    when(session.getNodeByIdentifier("b")).thenReturn(second);
    DocumentFileSearchResult firstResult = mock(DocumentFileSearchResult.class);
    when(firstResult.getId()).thenReturn("a");
    DocumentFileSearchResult secondResult = mock(DocumentFileSearchResult.class);
    when(secondResult.getId()).thenReturn("b");
    SpaceSecurityService spaceSecurityService = spaceLimitingAccessManagement();

    DocumentSpaceGuard guard = guardOfListedSpace();
    try (MockedStatic<DocumentSpaceGuard> guards = mockStatic(DocumentSpaceGuard.class)) {
      guards.when(DocumentSpaceGuard::getInstance).thenReturn(guard);

      List<FileNode> found = JCRDocumentsUtil.toSearchedFileNodes(mock(IdentityManager.class),
                                                                  session,
                                                                  new Identity("mary"),
                                                                  List.of(firstResult, secondResult),
                                                                  mock(SpaceService.class));

      assertEquals(2, found.size());
      assertTrue(found.stream().allMatch(node -> node.getAcl().isCanManageAccess()));
      verify(spaceSecurityService, times(1)).canManageDocumentsAccess(any(), any(), eq("mary"));
    }
  }

  /**
   * A file of the listed space that mary may edit
   */
  private NodeImpl listedFile(String name) throws RepositoryException {
    NodeImpl node = mock(NodeImpl.class);
    when(node.getName()).thenReturn(name);
    when(node.getIdentifier()).thenReturn(name);
    when(node.getPath()).thenReturn("/Groups/spaces/listed/Documents/" + name);
    when(node.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    // The delete right by ownership asks the workspace's access manager for the user's personal drive
    SessionImpl session = mock(SessionImpl.class);
    when(session.getAccessManager()).thenReturn(new AccessManager(null, null) {
    });
    when(node.getSession()).thenReturn(session);
    NodeType primaryType = mock(NodeType.class);
    when(primaryType.getName()).thenReturn("");
    when(node.getPrimaryNodeType()).thenReturn(primaryType);
    when(node.getACL()).thenReturn(new AccessControlList("root",
                                                         List.of(new AccessControlEntry("mary", PermissionType.READ),
                                                                 new AccessControlEntry("mary", PermissionType.SET_PROPERTY))));
    return node;
  }

  private Space listedSpace;

  private SpaceSecurityService spaceLimitingAccessManagement() {
    listedSpace = new Space();
    listedSpace.setId(7L);
    SpaceSecuritySettings settings = new SpaceSecuritySettings();
    settings.setLimitAccessManagement(true);
    SpaceSecurityService spaceSecurityService = mock(SpaceSecurityService.class);
    when(spaceSecurityService.getDisplaySettings(listedSpace)).thenReturn(settings);
    when(spaceSecurityService.canManageDocumentsAccess(listedSpace, settings, "mary")).thenReturn(true);
    COMMONS_UTILS_UTIL.when(() -> CommonsUtils.getService(SpaceSecurityService.class)).thenReturn(spaceSecurityService);
    return spaceSecurityService;
  }

  private DocumentSpaceGuard guardOfListedSpace() throws RepositoryException {
    DocumentSpaceGuard guard = mock(DocumentSpaceGuard.class);
    when(guard.getDocumentSpace(any())).thenReturn(listedSpace);
    return guard;
  }

  @Test
  public void testRetrieveFileProperties() throws IOException, RepositoryException {
    IdentityManager identityManager = mock(IdentityManager.class);
    NodeImpl node = mock(NodeImpl.class);
    Identity aclIdentity = mock(Identity.class);
    AbstractNode documentNode = mock(AbstractNode.class);
    SpaceService spaceService = mock(SpaceService.class);

    // Build node properties
    NodeImpl parentNode = mock(NodeImpl.class);
    when(((NodeImpl) parentNode).getIdentifier()).thenReturn("identifierOfParentNode");
    // The add rights read the node's and its parent's type and list (D-37)
    when(parentNode.getACL()).thenReturn(new AccessControlList());
    NodeType parentNodeType = nodeType(NodeTypeConstants.NT_FOLDER);
    when(parentNode.getPrimaryNodeType()).thenReturn(parentNodeType);
    NodeType nodePrimaryType = nodeType(NodeTypeConstants.NT_FILE);
    when(node.getPrimaryNodeType()).thenReturn(nodePrimaryType);
    when(node.getParent()).thenReturn(parentNode);
    when(node.getName()).thenReturn("NodeName.pdf");
    when(node.getPath()).thenReturn("/Users/root/Private/NodeName.pdf");
    Property property = mock(Property.class);
    when(((ExtendedNode) node).getACL()).thenReturn(new AccessControlList());
    when(node.isNodeType(NodeTypeConstants.MIX_VERSIONABLE)).thenReturn(true);
    Version baseVersion = mock(Version.class);
    when(baseVersion.getName()).thenReturn("1");
    when(node.getBaseVersion()).thenReturn(baseVersion);
    when(node.hasProperty(NodeTypeConstants.EXO_DATE_CREATED)).thenReturn(true);
    when(node.hasProperty(NodeTypeConstants.EXO_DATE_MODIFIED)).thenReturn(true);
    Property createdDateProperty = mock(Property.class);
    when(createdDateProperty.getDate()).thenReturn(Calendar.getInstance());
    Property modifiedDateProperty = mock(Property.class);
    when(modifiedDateProperty.getDate()).thenReturn(Calendar.getInstance());
    when(node.getProperty(NodeTypeConstants.EXO_DATE_CREATED)).thenReturn(createdDateProperty);
    when(node.getProperty(NodeTypeConstants.EXO_DATE_MODIFIED)).thenReturn(modifiedDateProperty);
    Property lasdtModifierProperty = mock(Property.class);
    when(lasdtModifierProperty.getString()).thenReturn("root");
    when(node.getProperty(NodeTypeConstants.EXO_LAST_MODIFIER)).thenReturn(lasdtModifierProperty);

    when(aclIdentity.getUserId()).thenReturn("root");

    // When
    when(node.getProperty(NodeTypeConstants.DC_DESCRIPTION)).thenReturn(property);
    when(node.hasProperty(NodeTypeConstants.DC_DESCRIPTION)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.DC_DESCRIPTION).getString()).thenThrow(new ValueFormatException());
    // Then
    try {
      JCRDocumentsUtil.retrieveFileProperties(identityManager, node, aclIdentity, documentNode, spaceService);
    } catch (Exception e) {
      // Exception should be catched
      fail();
    }

    // When
    when(node.getProperty(NodeTypeConstants.DC_DESCRIPTION).getValues()).thenReturn(new Value[0]);
    // Then
    JCRDocumentsUtil.retrieveFileProperties(identityManager, node, aclIdentity, documentNode, spaceService);
    verify(documentNode, times(0)).setDescription(anyString());

    // When
    when(node.getProperty(NodeTypeConstants.DC_DESCRIPTION).getValues()).thenReturn(new Value[1]);
    Value[] descriptionValues = new Value[]{new StringValue("File description !")};
    when(node.getProperty(NodeTypeConstants.DC_DESCRIPTION).getValues()).thenReturn(descriptionValues);


    JCRDocumentsUtil.retrieveFileProperties(identityManager, node, aclIdentity, documentNode, spaceService);
    // Then
    verify(documentNode, times(1)).setDescription(anyString());

  }

  @Test
  public void testToFileNodes() throws  RepositoryException {
    IdentityManager identityManager = mock(IdentityManager.class);
    Identity aclIdentity = mock(Identity.class);
    SpaceService spaceService = mock(SpaceService.class);

    // Initiating files

    // This file will be converted and returned
    NodeImpl file = mock(NodeImpl.class);
    NodeImpl fileContent = mock(NodeImpl.class);
    when(file.getName()).thenReturn("document-test.pdf");
    when(file.getIdentifier()).thenReturn("fileIdentifier");
    when(file.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(file.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(fileContent);
    when(fileContent.hasProperty(NodeTypeConstants.DC_DESCRIPTION)).thenReturn(false);
    when(fileContent.hasProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(true);
    Property mimeTypeProperty = mock(Property.class);
    when(mimeTypeProperty.getString()).thenReturn("application/pdf");
    when(fileContent.getProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(mimeTypeProperty);
    when(file.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(false);
    when(file.getACL()).thenReturn(new AccessControlList());
    // The add right reads the type of a node whose list grants it (D-37)
    NodeType fileType = nodeType(NodeTypeConstants.NT_FILE);
    when(file.getPrimaryNodeType()).thenReturn(fileType);

    // This file inside a folder's symlink will be converted and returned
    NodeImpl fileInFolderSymlink = mock(NodeImpl.class);
    when(fileInFolderSymlink.getName()).thenReturn("second-document-test.pdf");
    when(fileInFolderSymlink.getIdentifier()).thenReturn("fileIdentifierInsideSymlink");
    when(fileInFolderSymlink.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(fileInFolderSymlink.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(fileContent);
    when(fileInFolderSymlink.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(false);
    when(fileInFolderSymlink.getACL()).thenReturn(new AccessControlList());
    NodeType fileInFolderSymlinkType = nodeType(NodeTypeConstants.NT_FILE);
    when(fileInFolderSymlink.getPrimaryNodeType()).thenReturn(fileInFolderSymlinkType);

    // Folder where we search files
    NodeImpl folderNode = mock(NodeImpl.class);
    when(folderNode.getIdentifier()).thenReturn("folderIdentifier");
    when(folderNode.getPath()).thenReturn("/path/folderNode");
    when(folderNode.isNodeType("nt:folder")).thenReturn(true);

    // folder which symlink is inside FolderNode
    NodeImpl anotherFolderNode = mock(NodeImpl.class);
    when(anotherFolderNode.getIdentifier()).thenReturn("anotherFolderIdentifier");
    when(anotherFolderNode.getPath()).thenReturn("/path/antherFolder/anotherFolderNode");
    when(anotherFolderNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    NodeType anotherFolderPrimaryNT = mock(NodeType.class);
    when(anotherFolderPrimaryNT.getName()).thenReturn("nt:folder");
    when(anotherFolderNode.getPrimaryNodeType()).thenReturn(anotherFolderPrimaryNT);

    // Files iterator of anotherFolderNode
    NodeIterator anotherFolderNodeIterator = mock(NodeIterator.class);
    when(anotherFolderNodeIterator.hasNext()).thenReturn(true,false);
    when(anotherFolderNodeIterator.nextNode()).thenReturn(fileInFolderSymlink);
    when(anotherFolderNode.getNodes()).thenReturn(anotherFolderNodeIterator);

    NodeImpl anotherFolderLink = mock(NodeImpl.class);
    when(anotherFolderLink.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property anotherFolderSymlinkUUID = mock(Property.class);
    when(anotherFolderSymlinkUUID.getString()).thenReturn("anotherFolderIdentifier");
    when(anotherFolderLink.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(anotherFolderSymlinkUUID);
    when(anotherFolderLink.getPath()).thenReturn("/path/folderNode/anotherFolderLink.lnk");
    when(anotherFolderLink.getACL()).thenReturn(new AccessControlList());


    // this folder will be ignored since it is inside its source folder
    NodeImpl folderLink = mock(NodeImpl.class);
    folderLink.setProperty(NodeTypeConstants.EXO_SYMLINK_UUID,"test");
    when(folderLink.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property symlinkUUID = mock(Property.class);
    when(symlinkUUID.getString()).thenReturn("folderIdentifier");
    when(folderLink.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(symlinkUUID);
    when(folderLink.getPath()).thenReturn("/path/folderNode/folderLink.lnk");
    when(folderLink.getACL()).thenReturn(new AccessControlList());

    NodeImpl fileToDelete = mock(NodeImpl.class);
    when(fileToDelete.getIdentifier()).thenReturn("fileToDeleteIdentifier");

    // Files iterator of folderNode
    NodeIterator folderNodeIterator = mock(NodeIterator.class);
    when(folderNodeIterator.hasNext()).thenReturn(true,true, true, false);
    when(folderNodeIterator.nextNode()).thenReturn(file, folderLink, anotherFolderLink);

    ExtendedSession session = mock(ExtendedSession.class);
    when(session.getNodeByIdentifier("folderIdentifier")).thenReturn(folderNode);
    when(session.getNodeByIdentifier("anotherFolderIdentifier")).thenReturn(anotherFolderNode);

    List <FileNode> fileNodes = JCRDocumentsUtil.toFileNodes(identityManager, folderNodeIterator, aclIdentity, session, spaceService,false);
    assertEquals(2, fileNodes.size());
    assertEquals("document-test.pdf", fileNodes.get(0).getName());
    assertEquals("second-document-test.pdf", fileNodes.get(1).getName());
  }
  @Test
  public void testToNodes() throws RepositoryException {
    IdentityManager identityManager = mock(IdentityManager.class);
    SpaceService spaceService = mock(SpaceService.class);
    Identity identity = mock(Identity.class);
    NodeIterator nodeIterator = mock(NodeIterator.class);
    SessionImpl session= mock(SessionImpl.class);
    NodeImpl file1 = mock(NodeImpl.class);
    NodeImpl file2 = mock(NodeImpl.class);
    ExtendedSession extendedSession = mock(ExtendedSession.class);

    //when
    when(nodeIterator.hasNext()).thenReturn(true, false);
    when(nodeIterator.nextNode()).thenReturn(file1);
    when(file1.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property symlinkUUID1 = mock(Property.class);
    when(symlinkUUID1.getString()).thenReturn("file1Identifier");
    when(file1.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(symlinkUUID1);
    when(extendedSession.getNodeByIdentifier("file1Identifier")).thenReturn(null);
    //then
    List <AbstractNode> listNodes1 = JCRDocumentsUtil.toNodes(identityManager, extendedSession, nodeIterator, identity, spaceService,false, null);
    assertEquals(0, listNodes1.size());

    //when
    when(file2.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property symlinkUUID2 = mock(Property.class);
    when(symlinkUUID2.getString()).thenReturn("file2Identifier");
    when(file2.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(symlinkUUID2);
    when(extendedSession.getNodeByIdentifier("file2Identifier")).thenReturn(file2);
    when(file2.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(file2.getSession()).thenReturn(session);
    NodeType filePrimaryNT = mock(NodeType.class);
    when(file2.getPrimaryNodeType()).thenReturn(filePrimaryNT);
    when(file2.getPrimaryNodeType().getName()).thenReturn("");
    when(nodeIterator.hasNext()).thenReturn(true, true, false);
    AccessControlList accessControlList = mock(AccessControlList.class);
    when(accessControlList.getPermissionEntries()).thenReturn(new ArrayList<>());
    when(((ExtendedNode)file1).getACL()).thenReturn(accessControlList);
    when(((ExtendedNode)file2).getACL()).thenReturn(accessControlList);

    when(nodeIterator.nextNode()).thenReturn(file1, file2);
    //then
    List <AbstractNode> listNodes2 = JCRDocumentsUtil.toNodes(identityManager, extendedSession, nodeIterator, identity, spaceService,false, null);
    assertEquals(1, listNodes2.size());
  }

  /**
   * A shortcut whose target the caller skips is left out, a shortcut met inside
   * the folder another shortcut leads to included, and none is left out when the
   * caller skips none.
   */
  @Test
  public void toFileNodesLeavesOutAShortcutWhoseTargetIsSkipped() throws RepositoryException {
    IdentityManager identityManager = mock(IdentityManager.class);
    Identity aclIdentity = mock(Identity.class);
    SpaceService spaceService = mock(SpaceService.class);
    NodeImpl insideTrashedFolder = aPdfFile("inside-trashed-folder.pdf", "insideTrashedIdentifier");
    NodeImpl trashedFolder = aFolderHolding("trashedFolderIdentifier", "/path/trashed", () -> iteratorOf(insideTrashedFolder));
    NodeImpl nestedLink = aShortcutTo("trashedFolderIdentifier", "/path/live/nested.lnk");
    NodeImpl insideLiveFolder = aPdfFile("inside-live-folder.pdf", "insideLiveIdentifier");
    NodeImpl liveFolder = aFolderHolding("liveFolderIdentifier", "/path/live", () -> iteratorOf(insideLiveFolder, nestedLink));
    ExtendedSession session = mock(ExtendedSession.class);
    when(session.getNodeByIdentifier("trashedFolderIdentifier")).thenReturn(trashedFolder);
    when(session.getNodeByIdentifier("liveFolderIdentifier")).thenReturn(liveFolder);
    NodeImpl linkToLiveFolder = aShortcutTo("liveFolderIdentifier", "/path/links/live.lnk");
    NodeImpl linkToTrashedFolder = aShortcutTo("trashedFolderIdentifier", "/path/links/trashed.lnk");

    List<FileNode> kept = JCRDocumentsUtil.toFileNodes(identityManager,
                                                       iteratorOf(linkToLiveFolder, linkToTrashedFolder),
                                                       aclIdentity,
                                                       session,
                                                       spaceService,
                                                       false,
                                                       target -> target == trashedFolder);
    assertEquals(List.of("inside-live-folder.pdf"), kept.stream().map(FileNode::getName).toList());

    List<FileNode> all = JCRDocumentsUtil.toFileNodes(identityManager,
                                                      iteratorOf(linkToLiveFolder, linkToTrashedFolder),
                                                      aclIdentity,
                                                      session,
                                                      spaceService,
                                                      false,
                                                      target -> false);
    assertEquals(List.of("inside-live-folder.pdf", "inside-trashed-folder.pdf", "inside-trashed-folder.pdf"),
                 all.stream().map(FileNode::getName).toList());
  }

  /** A shortcut whose target the caller skips is not listed, as one whose target is gone is not. */
  @Test
  public void toNodesInRowOrderLeavesOutAShortcutWhoseTargetIsSkipped() throws RepositoryException {
    IdentityManager identityManager = mock(IdentityManager.class);
    Identity aclIdentity = mock(Identity.class);
    SpaceService spaceService = mock(SpaceService.class);
    NodeImpl liveFolder = aFolderHolding("liveFolderIdentifier", "/path/live", () -> iteratorOf());
    NodeImpl trashedFolder = aFolderHolding("trashedFolderIdentifier", "/path/trashed", () -> iteratorOf());
    ExtendedSession session = mock(ExtendedSession.class);
    when(session.getNodeByIdentifier("liveFolderIdentifier")).thenReturn(liveFolder);
    when(session.getNodeByIdentifier("trashedFolderIdentifier")).thenReturn(trashedFolder);
    NodeImpl linkToLiveFolder = aShortcutTo("liveFolderIdentifier", "/path/links/live.lnk");
    NodeImpl linkToTrashedFolder = aShortcutTo("trashedFolderIdentifier", "/path/links/trashed.lnk");

    assertEquals(1,
                 JCRDocumentsUtil.toNodesInRowOrder(identityManager,
                                                    session,
                                                    iteratorOf(linkToLiveFolder, linkToTrashedFolder),
                                                    aclIdentity,
                                                    spaceService,
                                                    false,
                                                    target -> target == trashedFolder)
                                 .size());
    assertEquals(2,
                 JCRDocumentsUtil.toNodesInRowOrder(identityManager,
                                                    session,
                                                    iteratorOf(linkToLiveFolder, linkToTrashedFolder),
                                                    aclIdentity,
                                                    spaceService,
                                                    false,
                                                    target -> false)
                                 .size());
    assertEquals(2,
                 JCRDocumentsUtil.toNodesInRowOrder(identityManager,
                                                    session,
                                                    iteratorOf(linkToLiveFolder, linkToTrashedFolder),
                                                    aclIdentity,
                                                    spaceService,
                                                    false)
                                 .size());
  }

  private NodeImpl aPdfFile(String name, String identifier) throws RepositoryException {
    NodeImpl file = mock(NodeImpl.class);
    NodeImpl content = mock(NodeImpl.class);
    when(file.getName()).thenReturn(name);
    when(file.getIdentifier()).thenReturn(identifier);
    when(file.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    NodeType fileType = mock(NodeType.class);
    when(fileType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(file.getPrimaryNodeType()).thenReturn(fileType);
    when(file.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(content);
    when(content.hasProperty(NodeTypeConstants.DC_DESCRIPTION)).thenReturn(false);
    when(content.hasProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(true);
    Property mimeType = mock(Property.class);
    when(mimeType.getString()).thenReturn("application/pdf");
    when(content.getProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(mimeType);
    when(file.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(false);
    when(file.getACL()).thenReturn(new AccessControlList());
    return file;
  }

  /** A folder whose children are read from the iterator the supplier gives, a new one at each read. */
  private NodeImpl aFolderHolding(String identifier,
                                  String path,
                                  java.util.function.Supplier<NodeIterator> children) throws RepositoryException {
    NodeImpl folder = mock(NodeImpl.class);
    when(folder.getIdentifier()).thenReturn(identifier);
    when(folder.getPath()).thenReturn(path);
    when(folder.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folder.getNodes()).thenAnswer(invocation -> children.get());
    return folder;
  }

  private NodeImpl aShortcutTo(String targetIdentifier, String path) throws RepositoryException {
    NodeImpl shortcut = mock(NodeImpl.class);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property targetProperty = mock(Property.class);
    when(targetProperty.getString()).thenReturn(targetIdentifier);
    when(shortcut.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(targetProperty);
    when(shortcut.getPath()).thenReturn(path);
    when(shortcut.getACL()).thenReturn(new AccessControlList());
    return shortcut;
  }

  private static NodeIterator iteratorOf(Node... nodes) {
    Iterator<Node> iterator = Arrays.asList(nodes).iterator();
    NodeIterator nodeIterator = mock(NodeIterator.class);
    when(nodeIterator.hasNext()).thenAnswer(invocation -> iterator.hasNext());
    when(nodeIterator.nextNode()).thenAnswer(invocation -> iterator.next());
    return nodeIterator;
  }

  @Test
  public void retrieveFileContentProperties() throws RepositoryException, IOException {
    Node contentNode = mock(Node.class);
    FileNode fileNode = mock(FileNode.class);

    lenient().when(contentNode.hasProperty(NodeTypeConstants.DC_DESCRIPTION)).thenReturn(true);
    lenient().when(contentNode.hasProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(true);
    lenient().when(contentNode.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(true);

    Property descriptionProperty = mock(Property.class);
    Property mimeTypeProperty = mock(Property.class);
    Property dataProperty = mock(Property.class);

    lenient().when(contentNode.getProperty(NodeTypeConstants.DC_DESCRIPTION)).thenReturn(descriptionProperty);
    lenient().when(contentNode.getProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(mimeTypeProperty);
    lenient().when(contentNode.getProperty(NodeTypeConstants.JCR_DATA)).thenReturn(dataProperty);

    lenient().when(descriptionProperty.getValues()).thenReturn(new Value[0]);
    lenient().when(mimeTypeProperty.getString()).thenReturn("application/pdf");
    lenient().when(dataProperty.getLength()).thenReturn(1024L);
    
    JCRDocumentsUtil.retrieveFileContentProperties(contentNode, fileNode);

    verify(fileNode, times(0)).setDescription(anyString());
    verify(fileNode, times(1)).setMimeType(anyString());
    verify(fileNode, times(1)).setSize(anyLong());

    lenient().when(descriptionProperty.getValues()).thenReturn(new Value[] { new StringValue("test description") });
    JCRDocumentsUtil.retrieveFileContentProperties(contentNode, fileNode);

    verify(fileNode, times(1)).setDescription(anyString());
  }

  @Test
  public void getIdentityRootNodeDeletedUserHasNoRootNode() throws Exception {
    NodeHierarchyCreator nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
    org.exoplatform.social.core.identity.model.Identity deletedIdentity =
                                                                        mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(deletedIdentity.isUser()).thenReturn(true);
    when(deletedIdentity.isDeleted()).thenReturn(true);
    when(deletedIdentity.getRemoteId()).thenReturn("deleted");

    assertThrows(ObjectNotFoundException.class,
                 () -> JCRDocumentsUtil.getIdentityRootNode(mock(SpaceService.class),
                                                            nodeHierarchyCreator,
                                                            deletedIdentity,
                                                            mock(Session.class)));
    assertThrows(ObjectNotFoundException.class,
                 () -> JCRDocumentsUtil.getIdentityRootNode(mock(SpaceService.class),
                                                            nodeHierarchyCreator,
                                                            "root",
                                                            deletedIdentity,
                                                            mock(SessionProvider.class)));
    verify(nodeHierarchyCreator, never()).getUserNode(any(SessionProvider.class), anyString());
  }

  @Test
  public void getIdentityRootNodeActiveUserHasRootNode() throws Exception {
    NodeHierarchyCreator nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
    org.exoplatform.social.core.identity.model.Identity activeIdentity =
                                                                       mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(activeIdentity.isUser()).thenReturn(true);
    when(activeIdentity.isDeleted()).thenReturn(false);
    when(activeIdentity.getRemoteId()).thenReturn("active");
    Node userNode = mock(Node.class);
    when(userNode.getPath()).thenReturn("/Users/a___/active");
    when(nodeHierarchyCreator.getUserNode(any(SessionProvider.class), eq("active"))).thenReturn(userNode);
    Session session = mock(Session.class);
    Node privateNode = mock(Node.class);
    when(session.itemExists("/Users/a___/active/Private")).thenReturn(true);
    when(session.getItem("/Users/a___/active/Private")).thenReturn(privateNode);

    assertEquals(privateNode,
                 JCRDocumentsUtil.getIdentityRootNode(mock(SpaceService.class), nodeHierarchyCreator, activeIdentity, session));
  }

  @Test
  public void isValidDocumentTitle() {
    assertFalse(JCRDocumentsUtil.isValidDocumentTitle("   "));
    assertFalse(JCRDocumentsUtil.isValidDocumentTitle("   .docx"));
    assertTrue(JCRDocumentsUtil.isValidDocumentTitle("test.docx"));
    assertFalse(JCRDocumentsUtil.isValidDocumentTitle("."));
    assertFalse(JCRDocumentsUtil.isValidDocumentTitle(".."));
    assertFalse(JCRDocumentsUtil.isValidDocumentTitle(" .. "));
    assertTrue(JCRDocumentsUtil.isValidDocumentTitle("..txt"));
    assertTrue(JCRDocumentsUtil.isValidDocumentTitle("a..b"));
  }

  @Test
  public void hasEditPermission() throws RepositoryException {
    Session session = mock(Session.class);
    Node node = mock(Node.class);
    when(node.getPath()).thenReturn("path");
    doNothing().when(session).checkPermission("path", PermissionType.SET_PROPERTY);
    assertTrue(JCRDocumentsUtil.hasEditPermission(session, node));
    doThrow(new RuntimeException()).when(session).checkPermission("path", PermissionType.SET_PROPERTY);
    assertFalse(JCRDocumentsUtil.hasEditPermission(session, node));
  }

  @Test
  public void testGroupToIdentity() throws Exception {
    OrganizationService organizationService = mock(OrganizationService.class);
    Group group = mock(Group.class);
    when(group.getGroupName()).thenReturn("users");
    when(group.getLabel()).thenReturn("Users");
    when(group.getId()).thenReturn("/platform/users");
    COMMONS_UTILS_UTIL.when(()-> CommonsUtils.getService(OrganizationService.class)).thenReturn(organizationService);
    GroupHandler groupHandler = mock(GroupHandler.class);
    when(organizationService.getGroupHandler()).thenReturn(groupHandler);
    when(groupHandler.findGroupById("/platform/users")).thenReturn(group);
    org.exoplatform.social.core.identity.model.Identity identity = JCRDocumentsUtil.groupToIdentity(group.getId());
    assertNotNull(identity);
    assertEquals("group:users", identity.getId());
    assertEquals(group.getId(), identity.getRemoteId());
    assertEquals("group", identity.getProviderId());
  }

  @Test
  public void testCleanName(){
    //legal document name
    String fileName = "fileName.text";
    String folderName = "folderName";
    assertEquals(fileName, JCRDocumentsUtil.cleanName(fileName, NodeTypeConstants.NT_FILE));
    assertEquals(folderName, JCRDocumentsUtil.cleanName(folderName, NodeTypeConstants.NT_FOLDER));

    // illegal document name
    String illeglFileName = "illegal&file#Name.text";
    String illegalFolderName = "illegal&folder#Name";
    assertEquals("illegal_file_Name.text", JCRDocumentsUtil.cleanName(illeglFileName, NodeTypeConstants.NT_FILE));
    assertEquals("illegal_folder_Name", JCRDocumentsUtil.cleanName(illegalFolderName, NodeTypeConstants.NT_FOLDER));

    // folder name with '.' character
    String folderNameWithPointChar = "folderNameWithPoint.char";
    assertEquals("folderNameWithPoint_char", JCRDocumentsUtil.cleanName(folderNameWithPointChar, NodeTypeConstants.NT_FOLDER));

    //folder name with '.' character followed by a special character
    String folderNameWithPointfollowedBySpChar = "folder&Name.followedBy#character";
    assertEquals("folder_Name_followedBy_character", JCRDocumentsUtil.cleanName(folderNameWithPointfollowedBySpChar, NodeTypeConstants.NT_FOLDER));
  }

  @Test
  public void testToFileVersionWithSystemAuthor() throws  RepositoryException {
    Version version = mock(Version.class);
    when(version.getName()).thenReturn("1");
    when(version.getCreated()).thenReturn(Calendar.getInstance());

    Version baseVersion = mock(Version.class);
    when(baseVersion.getName()).thenReturn("baseVersionName");

    Node frozenNode = mock(Node.class);
    when(version.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozenNode);

    Property property= mock(Property.class);
    when(property.getString()).thenReturn("__system");
    when(frozenNode.hasProperty(NodeTypeConstants.EXO_LAST_MODIFIER)).thenReturn(true);
    when(frozenNode.getProperty(NodeTypeConstants.EXO_LAST_MODIFIER)).thenReturn(property);


    Node node = mock(Node.class);
    when(node.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(false);
    when(node.getName()).thenReturn("nodeName");
    when(node.getBaseVersion()).thenReturn(baseVersion);

    VersionHistory versionHistory = mock(VersionHistory.class);
    String[] versionLabels = {"versionLabel"};
    when(versionHistory.getVersionLabels(version)).thenReturn(versionLabels);
    when(node.getVersionHistory()).thenReturn(versionHistory);

    IdentityManager identityManager = mock(IdentityManager.class);
    when(identityManager.getOrCreateIdentity(OrganizationIdentityProvider.NAME, "__system")).thenReturn(null);

    FileVersion fileVersion = JCRDocumentsUtil.toFileVersion(version,node,identityManager);


    assertEquals("__system",fileVersion.getAuthor());
    assertEquals("__system",fileVersion.getAuthorFullName());

  }

  @Test
  public void testCleanNameWithAccents(){
    String fileName = "filName";
    String fileNameWithAccent = "fileNameWithAccént";
    assertEquals("filName", JCRDocumentsUtil.cleanNameWithAccents(fileName, NodeTypeConstants.NT_FILE));
    assertEquals("fileNameWithAccent", JCRDocumentsUtil.cleanNameWithAccents(fileNameWithAccent, NodeTypeConstants.NT_FILE));
    //folder name with '.' character followed by a accented character
    String folderNameWithPointFollowedByAccent = "folderName.followedByAccént";
    assertEquals("folderName.followedByAccent", JCRDocumentsUtil.cleanNameWithAccents(folderNameWithPointFollowedByAccent, NodeTypeConstants.NT_FOLDER));
  }

  @Test
  public void testRetrieveTrashElementProperties() throws RepositoryException {
    NodeImpl mockNode = mock(NodeImpl.class);
    Node contentNode = mock(Node.class);
    Property mockProperty = mock(Property.class);
    NodeType nodeType = mock(NodeType.class);

    when(mockNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    when(mockNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(mockProperty);

    when(mockNode.hasProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE)).thenReturn(true);
    when(mockNode.getProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE)).thenReturn(mockProperty);
    Calendar calendar = Calendar.getInstance();
    calendar.set(2023, Calendar.JANUARY, 1);
    when(mockProperty.getDate()).thenReturn(calendar);

    when(mockNode.hasProperty(NodeTypeConstants.RESTORE_PATH)).thenReturn(true);
    when(mockNode.getProperty(NodeTypeConstants.RESTORE_PATH)).thenReturn(mockProperty);

    when(mockNode.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(true);
    when(mockNode.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(contentNode);
    when(contentNode.hasProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(true);
    when(contentNode.getProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(mockProperty);

    when(contentNode.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(true);
    when(contentNode.getProperty(NodeTypeConstants.JCR_DATA)).thenReturn(mockProperty);
    when(mockProperty.getLength()).thenReturn(1234L);
    when(mockProperty.getString()).thenReturn("Test Title").thenReturn("/restore/path").thenReturn("text/plain");
    when(mockNode.getName()).thenReturn("Test Node");
    when(mockNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(mockNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FOLDER);

    // Act
    TrashElementNode result = new TrashElementNode();
    JCRDocumentsUtil.retrieveTrashElementProperties(mockNode, result);

    // Assert
    assertEquals("Test Title", result.getName());
    assertEquals(calendar.getTimeInMillis(), result.getModifiedDate());
    assertEquals("/restore/path", result.getRestorePath());
    assertTrue(result.isFolder()); // Assuming isFolder returns true
    assertEquals("text/plain", result.getMimeType());
    assertEquals(1234L, result.getSize());
  }

  /**
   * A node is in the user's own personal drive when its path is the Private
   * folder of the user's personal folder, in the form the workspace's access
   * manager builds, or lies below it, segment by segment.
   */
  @Test
  public void testIsInOwnPersonalDrive() throws RepositoryException {
    NodeImpl node = nodeInSession(new AccessManager(null, null) {
    });

    String bobFolder = "/Users/b___/bo___/bob";
    for (String path : List.of(bobFolder + "/Private", bobFolder + "/Private/Documents/a.pdf", bobFolder + "/Private/Public/a.pdf")) {
      when(node.getPath()).thenReturn(path);
      assertTrue(path, JCRDocumentsUtil.isInOwnPersonalDrive(node, "bob"));
    }
    for (String path : List.of(bobFolder,
                               bobFolder + "/PrivateX/a.pdf",
                               bobFolder + "/Public/a.pdf",
                               "/Users/b___/bo___/bob___/bobby/Private/a.pdf",
                               "/Users/bob/Private/a.pdf",
                               "/Groups/spaces/team/Documents/a.pdf",
                               "/Users/a___/al___/ali___/alice/Private/Shared/a.pdf",
                               "/Users/a___/al___/ali___/alice/Private/Public/bob/Private/a.pdf")) {
      when(node.getPath()).thenReturn(path);
      assertFalse(path, JCRDocumentsUtil.isInOwnPersonalDrive(node, "bob"));
    }
    when(node.getPath()).thenReturn("/Users/a___/al___/ali___/alice/Private/Public/bob/Private/a.pdf");
    assertTrue(JCRDocumentsUtil.isInOwnPersonalDrive(node, "alice"));
    assertFalse(JCRDocumentsUtil.isInOwnPersonalDrive(node, " "));
    assertFalse(JCRDocumentsUtil.isInOwnPersonalDrive(null, "alice"));
  }

  /**
   * The personal folder is the one the workspace's access manager builds, in
   * the form it is configured with, and none when it cannot build one.
   */
  @Test
  public void testIsInOwnPersonalDriveTakesTheAccessManagersForm() throws RepositoryException {
    AccessManager accessManager = mock(AccessManager.class);
    when(accessManager.getPersonalFolderPath("bob")).thenReturn("/Users/bob");
    NodeImpl node = nodeInSession(accessManager);

    when(node.getPath()).thenReturn("/Users/bob/Private/a.pdf");
    assertTrue(JCRDocumentsUtil.isInOwnPersonalDrive(node, "bob"));
    when(node.getPath()).thenReturn("/Users/b___/bo___/bob/Private/a.pdf");
    assertFalse(JCRDocumentsUtil.isInOwnPersonalDrive(node, "bob"));

    when(accessManager.getPersonalFolderPath("bob")).thenReturn(null);
    assertFalse(JCRDocumentsUtil.isInOwnPersonalDrive(node, "bob"));

    // a session that exposes no access manager grants nothing
    Node outsideASession = mock(Node.class);
    when(outsideASession.getPath()).thenReturn("/Users/b___/bo___/bob/Private/a.pdf");
    when(outsideASession.getSession()).thenReturn(mock(Session.class));
    assertFalse(JCRDocumentsUtil.isInOwnPersonalDrive(outsideASession, "bob"));
  }

  @Test
  public void testGetSpaceDriveGroupId() {
    NodeHierarchyCreator nodeHierarchyCreator = mock(NodeHierarchyCreator.class);
    when(nodeHierarchyCreator.getJcrPath(JCRDocumentsUtil.GROUPS_PATH_ALIAS)).thenReturn("/Groups");

    assertEquals("/spaces/team", JCRDocumentsUtil.getSpaceDriveGroupId(nodeHierarchyCreator, "/Groups/spaces/team/Documents"));
    assertEquals("/spaces/team", JCRDocumentsUtil.getSpaceDriveGroupId(nodeHierarchyCreator, "/Groups/spaces/team/Documents/a/b.pdf"));
    for (String path : Arrays.asList("/Groups/spaces/team",
                                     "/Groups/spaces/team/ApplicationData/a",
                                     "/Groups/spaces/team/DocumentsX/a.pdf",
                                     "/Groups/spaces//Documents/a.pdf",
                                     "/Groups/platform/users/Documents/a.pdf",
                                     "/Users/b___/bo___/bob/Private/a.pdf",
                                     null)) {
      assertNull(path, JCRDocumentsUtil.getSpaceDriveGroupId(nodeHierarchyCreator, path));
    }
  }

  /**
   * The access drawer hides the creator's entry only where a save writes it:
   * in the creator's own personal drive.
   */
  @Test
  public void testComputeDocumentAclTellsWhetherTheNodeIsInItsCreatorsPersonalDrive() throws Exception {
    NodeImpl node = nodeInSession(new AccessManager(null, null) {
    });
    when(node.getACL()).thenReturn(new AccessControlList("bob", List.of(new AccessControlEntry("bob", PermissionType.READ))));
    Property owner = mock(Property.class);
    when(owner.getString()).thenReturn("bob");
    when(node.hasProperty(NodeTypeConstants.EXO_OWNER)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_OWNER)).thenReturn(owner);
    DocumentSpaceGuard guard = mock(DocumentSpaceGuard.class);

    try (MockedStatic<DocumentSpaceGuard> guards = mockStatic(DocumentSpaceGuard.class)) {
      guards.when(DocumentSpaceGuard::getInstance).thenReturn(guard);
      FileNode document = new FileNode();

      when(node.getPath()).thenReturn("/Users/b___/bo___/bob/Private/a.pdf");
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), mock(IdentityManager.class), mock(SpaceService.class));
      assertTrue(document.getAcl().isInCreatorPersonalDrive());

      when(node.getPath()).thenReturn("/Groups/spaces/team/Documents/a.pdf");
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), mock(IdentityManager.class), mock(SpaceService.class));
      assertFalse(document.getAcl().isInCreatorPersonalDrive());

      when(node.getPath()).thenReturn("/Users/b___/bo___/bob/Private/a.pdf");
      when(node.hasProperty(NodeTypeConstants.EXO_OWNER)).thenReturn(false);
      JCRDocumentsUtil.computeDocumentAcl(node, document, new Identity("mary"), mock(IdentityManager.class), mock(SpaceService.class));
      assertFalse(document.getAcl().isInCreatorPersonalDrive());
    }
  }

  private static NodeType nodeType(String name) {
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn(name);
    return nodeType;
  }

  private static NodeImpl nodeInSession(AccessManager accessManager) throws RepositoryException {
    SessionImpl session = mock(SessionImpl.class);
    when(session.getAccessManager()).thenReturn(accessManager);
    NodeImpl node = mock(NodeImpl.class);
    when(node.getSession()).thenReturn(session);
    return node;
  }

  /**
   * A node is in the user's private space when it is the Private folder of the
   * user's own personal folder, in the form the workspace's access manager
   * builds it, or lies below it.
   */
  @Test
  public void testIsInUserPrivateSpace() throws RepositoryException {
    NodeImpl node = nodeInSession(new AccessManager(null, null) {
    });
    String rootFolder = "/Users/r___/ro___/roo___/root";

    // The user's own personal drive.
    when(node.getPath()).thenReturn(rootFolder + "/Private/file.pdf");
    assertTrue(JCRDocumentsUtil.isInUserPrivateSpace(node, "root"));

    // The Private root itself.
    when(node.getPath()).thenReturn(rootFolder + "/Private");
    assertTrue(JCRDocumentsUtil.isInUserPrivateSpace(node, "root"));

    // Somebody else's personal drive.
    assertFalse(JCRDocumentsUtil.isInUserPrivateSpace(node, "bob"));

    // The user's Public drive is not their Private one.
    when(node.getPath()).thenReturn(rootFolder + "/Public/file.pdf");
    assertFalse(JCRDocumentsUtil.isInUserPrivateSpace(node, "root"));

    assertFalse(JCRDocumentsUtil.isInUserPrivateSpace(null, "root"));
    when(node.getPath()).thenReturn(rootFolder + "/Private/file.pdf");
    assertFalse(JCRDocumentsUtil.isInUserPrivateSpace(node, ""));
  }

  @Test
  public void testIsInUserPrivateSpaceIsNotAPathSubstringMatch() throws RepositoryException {
    NodeImpl node = nodeInSession(new AccessManager(null, null) {
    });

    // A folder named after another user, holding a "Private" folder, inside root's drive:
    // the drive belongs to root, not to bob.
    when(node.getPath()).thenReturn("/Users/r___/ro___/roo___/root/Private/bob/Private/file.pdf");
    assertTrue(JCRDocumentsUtil.isInUserPrivateSpace(node, "root"));
    assertFalse(JCRDocumentsUtil.isInUserPrivateSpace(node, "bob"));

    // The same folder shape in a space drive is not a personal drive at all.
    when(node.getPath()).thenReturn("/Groups/spaces/myspace/Documents/bob/Private/file.pdf");
    assertFalse(JCRDocumentsUtil.isInUserPrivateSpace(node, "bob"));
  }

  /**
   * A folder named after a user under another user's folder, holding a
   * Private folder, is not that user's private space: the private space is
   * the access manager's personal folder of the user, not a path a folder
   * name can spell (#28). Mutant: the private space read from the path, its
   * owner taken from the segment before the first Private segment, so that
   * /Users/a/Public/c/Private/doc is c's.
   */
  @Test
  public void testIsInUserPrivateSpaceIsNotAFolderNamedAfterTheUserUnderAnotherUsersDrive() throws RepositoryException {
    NodeImpl node = nodeInSession(new AccessManager(null, null) {
    });

    when(node.getPath()).thenReturn("/Users/a/Public/c/Private/doc");
    assertFalse(JCRDocumentsUtil.isInUserPrivateSpace(node, "c"));
    assertFalse(JCRDocumentsUtil.isInUserPrivateSpace(node, "a"));

    when(node.getPath()).thenReturn("/Users/a/Private/Public/c/Private/doc");
    assertFalse(JCRDocumentsUtil.isInUserPrivateSpace(node, "c"));
    assertTrue(JCRDocumentsUtil.isInUserPrivateSpace(node, "a"));

    when(node.getPath()).thenReturn("/Users/a/Private/doc");
    assertTrue(JCRDocumentsUtil.isInUserPrivateSpace(node, "a"));
    assertFalse(JCRDocumentsUtil.isInUserPrivateSpace(node, "c"));
  }

  /**
   * The entry {@code any} grants its permission to every user, as the
   * repository matches it. Mutant: matchesAclEntry without its {@code any}
   * branch.
   */
  @Test
  public void testMatchesAclEntryMatchesTheAnyEntry() {
    assertTrue(JCRDocumentsUtil.matchesAclEntry(IdentityConstants.ANY, new Identity("john")));
    assertFalse(JCRDocumentsUtil.matchesAclEntry(null, new Identity("john")));
  }

  /**
   * A membership entry grants its permission to a user holding that
   * membership, and only to one. Mutant: the membership branch answering
   * always true, or always false.
   */
  @Test
  public void testMatchesAclEntryMatchesAMembershipTheUserHolds() {
    Identity john = new Identity("john", List.of(new MembershipEntry("/spaces/team", "member")));

    assertTrue(JCRDocumentsUtil.matchesAclEntry("member:/spaces/team", john));
    assertFalse(JCRDocumentsUtil.matchesAclEntry("member:/spaces/other", john));
  }

  /**
   * An entry naming a user grants its permission to that user, and not to
   * another. Mutant: the user branch answering always true, or always false.
   */
  @Test
  public void testMatchesAclEntryMatchesTheUsersOwnName() {
    Identity john = new Identity("john", List.of(new MembershipEntry("/spaces/team", "member")));

    assertTrue(JCRDocumentsUtil.matchesAclEntry("john", john));
    assertFalse(JCRDocumentsUtil.matchesAclEntry("mary", john));
  }

  /**
   * The owner a node's list carries is the owner the repository grants every
   * right on a node of their own personal folder, in the form the
   * workspace's access manager builds it, whatever the length of the user
   * id (D-33).
   */
  @Test
  public void testIsOwnerInOwnPersonalFolderForTheOwnerInTheirFolder() throws RepositoryException {
    for (String[] user : List.of(new String[] { "a", "/Users/a" },
                                 new String[] { "bo", "/Users/b___/bo" },
                                 new String[] { "bob", "/Users/b___/bo___/bob" },
                                 new String[] { "john", "/Users/j___/jo___/joh___/john" })) {
      String userId = user[0];
      for (String path : List.of(user[1] + "/Private/doc", user[1] + "/Public/doc", user[1])) {
        NodeImpl node = aclNode(path, userId, NodeTypeConstants.NT_FOLDER);
        assertTrue(path, JCRDocumentsUtil.isOwnerInOwnPersonalFolder(node, userId));
      }
    }
  }

  /**
   * Outside the owner's own personal folder, the owner has only what the
   * entries give: a space drive, another user's folder. Mutant: the personal
   * folder term removed.
   */
  @Test
  public void testIsOwnerInOwnPersonalFolderIsFalseOutsideTheirFolder() throws RepositoryException {
    for (String path : List.of("/Groups/spaces/x/Documents/f",
                               "/Users/j___/jo___/joh___/john/Private/f",
                               "/Users/b___/bo___/bob___/bobby/Private/f")) {
      NodeImpl node = aclNode(path, "bob", NodeTypeConstants.NT_FOLDER);
      assertFalse(path, JCRDocumentsUtil.isOwnerInOwnPersonalFolder(node, "bob"));
    }
  }

  /**
   * A node of the user's own personal folder that someone else owns gives the
   * user no owner right. Mutant: the owner term removed.
   */
  @Test
  public void testIsOwnerInOwnPersonalFolderIsFalseForANodeSomeoneElseOwns() throws RepositoryException {
    NodeImpl node = aclNode("/Users/b___/bo___/bob/Private/f", "mary", NodeTypeConstants.NT_FOLDER);

    assertFalse(JCRDocumentsUtil.isOwnerInOwnPersonalFolder(node, "bob"));
    assertFalse(JCRDocumentsUtil.isOwnerInOwnPersonalFolder(node, " "));
    assertFalse(JCRDocumentsUtil.isOwnerInOwnPersonalFolder(null, "bob"));
  }

  /**
   * A session that exposes no access manager grants no owner right.
   */
  @Test
  public void testIsOwnerInOwnPersonalFolderIsFalseOnASessionThatIsNotASessionImpl() throws RepositoryException {
    ExtendedNode node = mock(ExtendedNode.class);
    when(node.getPath()).thenReturn("/Users/b___/bo___/bob/Private/f");
    when(node.getACL()).thenReturn(new AccessControlList("bob", new ArrayList<>()));
    when(node.getSession()).thenReturn(mock(Session.class));

    assertFalse(JCRDocumentsUtil.isOwnerInOwnPersonalFolder(node, "bob"));
  }

  /**
   * The add right on a folder needs add_node and set_property, both granted
   * by the one membership the user holds (D-37).
   */
  @Test
  public void testCanAddWithAddNodeAndSetPropertyFromOneMembership() throws RepositoryException {
    NodeImpl folder = aclNode("/Groups/spaces/x/Documents/f",
                              "mary",
                              NodeTypeConstants.NT_FOLDER,
                              new AccessControlEntry("member:/spaces/x", PermissionType.ADD_NODE),
                              new AccessControlEntry("member:/spaces/x", PermissionType.SET_PROPERTY));

    assertTrue(JCRDocumentsUtil.canAdd(folder, spaceMember("/spaces/x")));
  }

  /**
   * add_node and set_property may come from two memberships, one each, as the
   * repository finds each permission on any entry.
   */
  @Test
  public void testCanAddWithAddNodeAndSetPropertyFromTwoMemberships() throws RepositoryException {
    NodeImpl folder = aclNode("/Groups/spaces/x/Documents/f",
                              "mary",
                              NodeTypeConstants.NT_FOLDER,
                              new AccessControlEntry("member:/spaces/x", PermissionType.ADD_NODE),
                              new AccessControlEntry("member:/spaces/y", PermissionType.SET_PROPERTY));

    assertTrue(JCRDocumentsUtil.canAdd(folder, spaceMember("/spaces/x", "/spaces/y")));
  }

  /**
   * add_node alone gives no add right. Mutant: the set_property term removed.
   */
  @Test
  public void testCanAddIsFalseWithAddNodeAlone() throws RepositoryException {
    NodeImpl folder = aclNode("/Groups/spaces/x/Documents/f",
                              "mary",
                              NodeTypeConstants.NT_FOLDER,
                              new AccessControlEntry("member:/spaces/x", PermissionType.READ),
                              new AccessControlEntry("member:/spaces/x", PermissionType.ADD_NODE));

    assertFalse(JCRDocumentsUtil.canAdd(folder, spaceMember("/spaces/x")));
  }

  /**
   * set_property alone gives no add right. Mutant: the add_node term removed.
   */
  @Test
  public void testCanAddIsFalseWithSetPropertyAlone() throws RepositoryException {
    NodeImpl folder = aclNode("/Groups/spaces/x/Documents/f",
                              "mary",
                              NodeTypeConstants.NT_FOLDER,
                              new AccessControlEntry("member:/spaces/x", PermissionType.READ),
                              new AccessControlEntry("member:/spaces/x", PermissionType.SET_PROPERTY));

    assertFalse(JCRDocumentsUtil.canAdd(folder, spaceMember("/spaces/x")));
  }

  /**
   * Neither add_node nor set_property gives no add right, nor do the entries
   * of a membership the user does not hold. Mutant: the owner term always
   * true.
   */
  @Test
  public void testCanAddIsFalseWithNeither() throws RepositoryException {
    NodeImpl folder = aclNode("/Groups/spaces/x/Documents/f",
                              "john",
                              NodeTypeConstants.NT_FOLDER,
                              new AccessControlEntry("member:/spaces/x", PermissionType.READ),
                              new AccessControlEntry("member:/spaces/y", PermissionType.ADD_NODE),
                              new AccessControlEntry("member:/spaces/y", PermissionType.SET_PROPERTY));

    assertFalse(JCRDocumentsUtil.canAdd(folder, spaceMember("/spaces/x")));
    assertFalse(JCRDocumentsUtil.canAdd(null, spaceMember("/spaces/x")));
  }

  /**
   * The owner of a folder in their own personal folder may add to it with no
   * entry naming them (D-33). Mutant: the owner term removed.
   */
  @Test
  public void testCanAddForTheOwnerInTheirOwnPersonalFolder() throws RepositoryException {
    NodeImpl folder = aclNode("/Users/b___/bo___/bob/Private/f",
                              "bob",
                              NodeTypeConstants.NT_FOLDER,
                              new AccessControlEntry("mary", PermissionType.READ));

    assertTrue(JCRDocumentsUtil.canAdd(folder, new Identity("bob")));
  }

  /**
   * A file gives no add right, a file carrying exo:document included, even to
   * its owner in their own personal folder. Mutant: canAdd's folder test
   * removed.
   */
  @Test
  public void testCanAddIsFalseOnAFileTheOwnerHoldsInTheirOwnPersonalFolder() throws RepositoryException {
    NodeImpl file = aclNode("/Users/b___/bo___/bob/Private/f.docx",
                            "bob",
                            NodeTypeConstants.NT_FILE,
                            new AccessControlEntry("bob", PermissionType.ADD_NODE),
                            new AccessControlEntry("bob", PermissionType.SET_PROPERTY));
    when(file.isNodeType("exo:document")).thenReturn(true);

    assertFalse(JCRDocumentsUtil.canAdd(file, new Identity("bob")));
  }

  /**
   * A folder shortcut gives no add right, even to its owner in their own
   * Personal Documents: the shortcut node holds no child. Mutant: canAdd's
   * folder test removed.
   */
  @Test
  public void testCanAddIsFalseOnAFolderShortcutTheOwnerHoldsInTheirOwnPersonalDocuments() throws RepositoryException {
    NodeImpl shortcut = aclNode("/Users/b___/bo___/bob/Private/toFolder",
                                "bob",
                                NodeTypeConstants.EXO_SYMLINK,
                                new AccessControlEntry("bob", PermissionType.ADD_NODE),
                                new AccessControlEntry("bob", PermissionType.SET_PROPERTY));
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);

    assertFalse(JCRDocumentsUtil.canAdd(shortcut, new Identity("bob")));
  }

  /**
   * The owner holds every right on a node of their own personal folder with
   * no entry naming them, and only what the entries give in a space drive
   * (D-33). Mutant: computeDocumentAcl without the owner rule on canEdit, on
   * canDelete.
   */
  @Test
  public void testComputeDocumentAclGivesTheOwnerEveryRightInTheirOwnPersonalFolderOnly() throws Exception {
    // Public, outside Private, so that the delete right is the owner's, not the private drive's
    NodeImpl ownFolder = aclNode("/Users/b___/bo___/bob/Public/f",
                                 "bob",
                                 NodeTypeConstants.NT_FOLDER,
                                 new AccessControlEntry("mary", PermissionType.READ));
    NodeImpl spaceFolder = aclNode("/Groups/spaces/x/Documents/f",
                                   "bob",
                                   NodeTypeConstants.NT_FOLDER,
                                   new AccessControlEntry("mary", PermissionType.READ));

    NodePermission own = computedAcl(ownFolder, new Identity("bob"));
    assertTrue(own.isCanAdd());
    assertTrue(own.isCanEdit());
    assertTrue(own.isCanDelete());

    NodePermission inSpace = computedAcl(spaceFolder, new Identity("bob"));
    assertFalse(inSpace.isCanAdd());
    assertFalse(inSpace.isCanEdit());
    assertFalse(inSpace.isCanDelete());
  }

  /**
   * The entry {@code any} grants its permission to the user: set_property
   * from it gives the edit right. Mutant: matchesAclEntry without its
   * {@code any} branch.
   */
  @Test
  public void testComputeDocumentAclMatchesTheAnyEntry() throws Exception {
    NodeImpl editable = aclNode("/Groups/spaces/x/Documents/f.docx",
                                "root",
                                NodeTypeConstants.NT_FILE,
                                new AccessControlEntry(IdentityConstants.ANY, PermissionType.READ),
                                new AccessControlEntry(IdentityConstants.ANY, PermissionType.SET_PROPERTY));
    NodeImpl readable = aclNode("/Groups/spaces/x/Documents/g.docx",
                                "root",
                                NodeTypeConstants.NT_FILE,
                                new AccessControlEntry(IdentityConstants.ANY, PermissionType.READ));

    assertTrue(computedAcl(editable, new Identity("mary")).isCanEdit());
    assertFalse(computedAcl(readable, new Identity("mary")).isCanEdit());
  }

  /**
   * The add right on the node's parent, where a duplicate is written: true
   * from a parent granting add_node and set_property, false from one granting
   * add_node only. Mutant: parentCanAdd not set, or read from the node.
   */
  @Test
  public void testComputeDocumentAclTellsTheAddRightOnTheParent() throws Exception {
    NodeImpl document = aclNode("/Groups/spaces/x/Documents/f/a.docx",
                                "root",
                                NodeTypeConstants.NT_FILE,
                                new AccessControlEntry("member:/spaces/x", PermissionType.READ));
    NodeImpl writableParent = aclNode("/Groups/spaces/x/Documents/f",
                                      "root",
                                      NodeTypeConstants.NT_FOLDER,
                                      new AccessControlEntry("member:/spaces/x", PermissionType.ADD_NODE),
                                      new AccessControlEntry("member:/spaces/x", PermissionType.SET_PROPERTY));
    NodeImpl addOnlyParent = aclNode("/Groups/spaces/x/Documents/g",
                                     "root",
                                     NodeTypeConstants.NT_FOLDER,
                                     new AccessControlEntry("member:/spaces/x", PermissionType.ADD_NODE));

    when(document.getParent()).thenReturn(writableParent);
    assertTrue(computedAcl(document, spaceMember("/spaces/x")).isParentCanAdd());

    when(document.getParent()).thenReturn(addOnlyParent);
    assertFalse(computedAcl(document, spaceMember("/spaces/x")).isParentCanAdd());
  }

  /**
   * A parent the user may not read, as a timeline lists a document of, gives
   * no add right on it, and the document's rights are still computed.
   * Mutant: the parent read's catch answering true.
   */
  @Test
  public void testComputeDocumentAclGivesNoAddRightOnAParentTheUserMayNotRead() throws Exception {
    NodeImpl document = aclNode("/Groups/spaces/x/Documents/f/a.docx",
                                "root",
                                NodeTypeConstants.NT_FILE,
                                new AccessControlEntry("member:/spaces/x", PermissionType.READ),
                                new AccessControlEntry("member:/spaces/x", PermissionType.SET_PROPERTY));
    when(document.getParent()).thenThrow(new AccessDeniedException("f"));

    NodePermission acl = computedAcl(document, spaceMember("/spaces/x"));

    assertNotNull(acl);
    assertFalse(acl.isParentCanAdd());
    assertTrue(acl.isCanEdit());
  }

  /**
   * The owner may delete a node of their own home outside their private
   * drive, such as their Public folder, with no remove entry; another user
   * may not. Mutant: computeDocumentAcl without the owner term on canDelete.
   */
  @Test
  public void testComputeDocumentAclGivesTheOwnerTheDeleteRightInTheirHomeOutsidePrivate() throws Exception {
    NodeImpl document = aclNode("/Users/a/Public/doc",
                                "a",
                                NodeTypeConstants.NT_FILE,
                                new AccessControlEntry(IdentityConstants.ANY, PermissionType.READ));

    assertTrue(computedAcl(document, new Identity("a")).isCanDelete());
    assertFalse(computedAcl(document, new Identity("c")).isCanDelete());
  }

  /**
   * A node in the access manager's session, carrying the given list, owner
   * and primary type
   */
  private static NodeImpl aclNode(String path, String owner, String primaryType, AccessControlEntry... entries) throws RepositoryException {
    NodeImpl node = nodeInSession(new AccessManager(null, null) {
    });
    when(node.getPath()).thenReturn(path);
    when(node.getACL()).thenReturn(new AccessControlList(owner, new ArrayList<>(List.of(entries))));
    NodeType type = nodeType(primaryType);
    when(node.getPrimaryNodeType()).thenReturn(type);
    return node;
  }

  /**
   * A user named john holding the membership member of each group
   */
  private static Identity spaceMember(String... groups) {
    return new Identity("john", Arrays.stream(groups).map(group -> new MembershipEntry(group, "member")).toList());
  }

  /**
   * The rights computeDocumentAcl sets on a document of the node, the node
   * in no space
   */
  private static NodePermission computedAcl(NodeImpl node, Identity identity) throws Exception {
    try (MockedStatic<DocumentSpaceGuard> guards = mockStatic(DocumentSpaceGuard.class)) {
      guards.when(DocumentSpaceGuard::getInstance).thenReturn(mock(DocumentSpaceGuard.class));
      FileNode document = new FileNode();
      JCRDocumentsUtil.computeDocumentAcl(node, document, identity, mock(IdentityManager.class), mock(SpaceService.class));
      return document.getAcl();
    }
  }

  /**
   * The copy counter belongs before the extension. A name ending in the counter -
   * "report.docx (1)" - is no longer recognised as a .docx and does not open,
   * which is what EXO-89931 was reported for.
   */
  @Test
  public void getNewIndexedNameKeepsTheExtensionLast() {
    assertEquals("report (1).docx", JCRDocumentsUtil.getNewIndexedName("report.docx", " (1)"));
    // The LAST dot is the extension separator, so a dotted base name is preserved.
    assertEquals("my.report (2).docx", JCRDocumentsUtil.getNewIndexedName("my.report.docx", " (2)"));
    // No extension: the counter is simply appended, with no stray dot introduced.
    assertEquals("report (1)", JCRDocumentsUtil.getNewIndexedName("report", " (1)"));
    // A hidden file's leading dot is not an extension separator: splitting there
    // would open the name with the counter, which is why duplicateItem guards on
    // "dot > 0" before calling this rather than the helper doing it itself.
    assertEquals(" (1).gitignore", JCRDocumentsUtil.getNewIndexedName(".gitignore", " (1)"));
  }


  /**
   * The walk completes, with each file of the folder copied once.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersEndsEachBranch() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode folderB = folderNode("bId", "B", folderA);
    ExtendedNode fileA = fileNode("fId", "f.txt", folderA);
    ExtendedNode fileB = fileNode("gId", "g.txt", folderB);
    ExtendedNode shortcutToA = shortcutNode("linkId", "toA", folderB, folderA, session);
    childrenOf(folderA, fileA, folderB);
    childrenOf(folderB, fileB, shortcutToA);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
      assertEquals(Set.of("A/f.txt", "A/B/g.txt"), filesUnder(tempFolder));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A download walk has its filter decide each node it enters before it walks
   * or copies it: the folder, each child, a shortcut; a node it refuses ends
   * the walk before its copy. Mutant: the entered nodes not decided.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersDecidesEachNodeItEnters() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode folderB = folderNode("bId", "B", folderA);
    ExtendedNode fileA = fileNode("fId", "f.txt", folderA);
    ExtendedNode fileB = fileNode("gId", "g.txt", folderB);
    ExtendedNode shortcutToA = shortcutNode("linkId", "toA", folderB, folderA, session);
    childrenOf(folderA, fileA, folderB);
    childrenOf(folderB, fileB, shortcutToA);
    List<String> entered = new ArrayList<>();
    DownloadWalkFilter recording = new DownloadWalkFilter() {
      @Override
      public boolean test(Node target) {
        return false;
      }

      @Override
      public void enter(Node node) throws RepositoryException {
        entered.add(node.getName());
      }
    };

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents, recording,
                                                 DownloadBudget.fromConfiguration());
      assertEquals(List.of("A", "f.txt", "B", "g.txt", "toA"), entered);
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }

    DownloadWalkFilter refusingB = new DownloadWalkFilter() {
      @Override
      public boolean test(Node target) {
        return false;
      }

      @Override
      public void enter(Node node) throws RepositoryException {
        if ("B".equals(node.getName())) {
          throw new IllegalStateException("refused");
        }
      }
    };
    Path refusedFolder = Files.createTempDirectory("walk-test");
    try {
      assertThrows(IllegalStateException.class,
                   () -> JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", refusedFolder.toString(), documents,
                                                                    refusingB, DownloadBudget.fromConfiguration()));
      assertEquals(Set.of("A/f.txt"), filesUnder(refusedFolder));
    } finally {
      JCRDocumentsUtil.cleanFiles(refusedFolder.toFile());
    }
  }

  /**
   * A download of a document has its filter decide the document and, for a
   * shortcut, its target, each before it is copied. Mutant: the entered nodes
   * not decided.
   */
  @Test(timeout = 30000)
  public void createFileDecidesTheDocumentAndAShortcutsTarget() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode file = fileNode("fId", "f.txt", documents);
    ExtendedNode shortcut = shortcutNode("linkId", "toF", documents, file, session);
    List<String> entered = new ArrayList<>();
    DownloadWalkFilter recording = new DownloadWalkFilter() {
      @Override
      public boolean test(Node target) {
        return false;
      }

      @Override
      public void enter(Node node) throws RepositoryException {
        entered.add(node.getName());
      }
    };

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createFile(shortcut, "", "", tempFolder.toString(), documents, recording, DownloadBudget.fromConfiguration());
      assertEquals(List.of("toF", "f.txt"), entered);
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * The walked folder is not copied a second time inside its own copy.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersDoesNotWalkTheDownloadedFolderTwice() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode folderB = folderNode("bId", "B", folderA);
    ExtendedNode fileA = fileNode("fId", "a.txt", folderA);
    ExtendedNode fileB = fileNode("gId", "b.txt", folderB);
    ExtendedNode shortcutToA = shortcutNode("linkId", "toA", folderB, folderA, session);
    childrenOf(folderA, fileA, folderB);
    childrenOf(folderB, fileB, shortcutToA);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderB, "", "", tempFolder.toString(), folderA);
      assertEquals(Set.of("B/b.txt", "B/toA/a.txt"), filesUnder(tempFolder));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A shortcut's target folder is copied under the shortcut, as before, also
   * when the same folder is copied elsewhere in the same download.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersKeepsAShortcutToASiblingFolder() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode folderC = folderNode("cId", "C", folderA);
    ExtendedNode folderB = folderNode("bId", "B", folderA);
    ExtendedNode fileC = fileNode("fId", "c.txt", folderC);
    ExtendedNode shortcutToC = shortcutNode("linkId", "toC", folderB, folderC, session);
    childrenOf(folderA, folderC, folderB);
    childrenOf(folderC, fileC);
    childrenOf(folderB, shortcutToC);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
      assertEquals(Set.of("A/C/c.txt", "A/B/toC/c.txt"), filesUnder(tempFolder));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A folder titled ".." is left out of the download, with what it holds, and
   * the rest of the folder is copied.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersKeepsEveryCopyInTheDownloadFolder() throws Exception {
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode fileA = fileNode("fId", "kept.txt", folderA);
    ExtendedNode dotsOne = folderNode("dotsOneId", "..", folderA);
    ExtendedNode dotsTwo = folderNode("dotsTwoId", "..", dotsOne);
    ExtendedNode deep = folderNode("deepId", "deep", dotsTwo);
    ExtendedNode dotTitled = fileNode("eId", "dot-title.txt", deep);
    childrenOf(folderA, fileA, dotsOne);
    childrenOf(dotsOne, dotsTwo);
    childrenOf(dotsTwo, deep);
    childrenOf(deep, dotTitled);

    Path parentFolder = Files.createTempDirectory("dot-title-test");
    Path tempFolder = Files.createDirectory(parentFolder.resolve("download"));
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
      assertEquals(Set.of("download/A/kept.txt"), filesUnder(parentFolder));
      try (Stream<Path> entries = Files.list(parentFolder)) {
        assertEquals("the download folder is the only entry next to its parent",
                     List.of(tempFolder),
                     entries.toList());
      }
    } finally {
      JCRDocumentsUtil.cleanFiles(parentFolder.toFile());
    }
  }

  /**
   * A document titled ".." or with a blank title is left out, and the rest of
   * the folder is copied.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersLeavesOutADocumentTitledDotDot() throws Exception {
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode dotDot = fileNode("dId", "..", folderA);
    ExtendedNode blank = fileNode("bId", " ", folderA);
    ExtendedNode fileA = fileNode("fId", "kept.txt", folderA);
    childrenOf(folderA, dotDot, blank, fileA);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
      assertEquals(Set.of("A/kept.txt"), filesUnder(tempFolder));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A folder titled ".." inside the download is left out with what it holds:
   * nothing it holds replaces a document of another folder.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersKeepsEachDocumentInItsOwnFolder() throws Exception {
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode original = fileNode("oId", "report.txt", "original", folderA);
    ExtendedNode folderB = folderNode("bId", "B", folderA);
    ExtendedNode up = folderNode("upId", "..", folderB);
    ExtendedNode replacement = fileNode("rId", "report.txt", "replacement", up);
    childrenOf(folderA, original, folderB);
    childrenOf(folderB, up);
    childrenOf(up, replacement);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
      assertEquals(Set.of("A/report.txt"), filesUnder(tempFolder));
      assertEquals("original", Files.readString(tempFolder.resolve("A/report.txt")));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A folder whose titles repeat those of the downloaded folder's parent keeps
   * its documents in its own copy.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersKeepsAFolderNamedLikeAnAncestorInItsPlace() throws Exception {
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode original = fileNode("oId", "report.txt", "original", folderA);
    ExtendedNode namesake = folderNode("nId", "Documents", folderA);
    ExtendedNode copy = fileNode("cId", "report.txt", "copy", namesake);
    childrenOf(folderA, original, namesake);
    childrenOf(namesake, copy);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
      assertEquals(Set.of("A/report.txt", "A/Documents/report.txt"), filesUnder(tempFolder));
      assertEquals("original", Files.readString(tempFolder.resolve("A/report.txt")));
      assertEquals("copy", Files.readString(tempFolder.resolve("A/Documents/report.txt")));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A shortcut met inside another shortcut's target folder has its target
   * copied under it, in its place in the download.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersCopiesAShortcutInAShortcutTargetInItsPlace() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    ExtendedNode folderD = folderNode("dId", "D", documents);
    ExtendedNode folderA = folderNode("aId", "A", folderD);
    ExtendedNode folderS = folderNode("sId", "S", documents);
    ExtendedNode folderC = folderNode("cId", "C", documents);
    ExtendedNode fileS = fileNode("sfId", "s.txt", folderS);
    ExtendedNode fileC = fileNode("cfId", "c.txt", folderC);
    ExtendedNode shortcutToS = shortcutNode("l1Id", "L1", folderA, folderS, session);
    ExtendedNode shortcutToC = shortcutNode("l2Id", "L2", folderS, folderC, session);
    childrenOf(folderA, shortcutToS);
    childrenOf(folderS, fileS, shortcutToC);
    childrenOf(folderC, fileC);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), folderD);
      assertEquals(Set.of("A/L1/s.txt", "A/L1/L2/c.txt"), filesUnder(tempFolder));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * The own target of several shortcuts met inside other shortcuts' targets is
   * copied once for the downloaded folder, at the place of the first one.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersCopiesANestedShortcutTargetOnce() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode folder1 = folderNode("f1Id", "F1", documents);
    ExtendedNode folder2 = folderNode("f2Id", "F2", documents);
    ExtendedNode folder3 = folderNode("f3Id", "F3", documents);
    ExtendedNode leaf = fileNode("leafId", "leaf.txt", folder3);
    childrenOf(folderA, shortcutNode("a1Id", "a1", folderA, folder1, session), shortcutNode("a2Id", "a2", folderA, folder1, session));
    childrenOf(folder1,
               fileNode("f1fId", "f1.txt", folder1),
               shortcutNode("b1Id", "b1", folder1, folder2, session),
               shortcutNode("b2Id", "b2", folder1, folder2, session));
    childrenOf(folder2, shortcutNode("c1Id", "c1", folder2, folder3, session), shortcutNode("c2Id", "c2", folder2, folder3, session));
    childrenOf(folder3, leaf);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
      // each shortcut of the downloaded folder keeps its own copy of its target
      assertEquals(Set.of("A/a1/f1.txt", "A/a2/f1.txt", "A/a1/b1/c1/leaf.txt"), filesUnder(tempFolder));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A shortcut met inside another shortcut's target that has no place in the
   * download leaves its target to the next shortcut that has one.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersCopiesANestedShortcutTargetUnderTheFirstShortcutWithAPlace() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode folder1 = folderNode("f1Id", "F1", documents);
    ExtendedNode folder2 = folderNode("f2Id", "F2", documents);
    childrenOf(folderA, shortcutNode("a1Id", "a1", folderA, folder1, session));
    childrenOf(folder1, shortcutNode("b1Id", "..", folder1, folder2, session), shortcutNode("b2Id", "b2", folder1, folder2, session));
    childrenOf(folder2, fileNode("f2fId", "f2.txt", folder2));

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
      assertEquals(Set.of("A/a1/b2/f2.txt"), filesUnder(tempFolder));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * Shortcuts of the downloaded folder to the same shortcut each get a copy of
   * its target.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersCopiesTheTargetOfEachShortcutToAShortcut() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode folderT = folderNode("tId", "T", documents);
    ExtendedNode shortcutToT = shortcutNode("s0Id", "s0", documents, folderT, session);
    childrenOf(folderA, shortcutNode("s1Id", "s1", folderA, shortcutToT, session), shortcutNode("s2Id", "s2", folderA, shortcutToT, session));
    childrenOf(folderT, fileNode("tfId", "t.txt", folderT));

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
      assertEquals(Set.of("A/s1/t.txt", "A/s2/t.txt"), filesUnder(tempFolder));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A folder of a shortcut's target whose titles repeat the target's path keeps
   * its documents in its own copy.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersKeepsAFolderNamedLikeAShortcutTargetInItsPlace() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode folderT = folderNode("tId", "T", documents);
    ExtendedNode original = fileNode("oId", "report.txt", "original", folderT);
    ExtendedNode namesake = folderNode("nId", "Documents", folderT);
    ExtendedNode namesakeT = folderNode("ntId", "T", namesake);
    ExtendedNode copy = fileNode("cId", "report.txt", "copy", namesakeT);
    ExtendedNode shortcutToT = shortcutNode("linkId", "toT", folderA, folderT, session);
    childrenOf(folderA, shortcutToT);
    childrenOf(folderT, original, namesake);
    childrenOf(namesake, namesakeT);
    childrenOf(namesakeT, copy);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
      assertEquals(Set.of("A/toT/report.txt", "A/toT/Documents/T/report.txt"), filesUnder(tempFolder));
      assertEquals("original", Files.readString(tempFolder.resolve("A/toT/report.txt")));
      assertEquals("copy", Files.readString(tempFolder.resolve("A/toT/Documents/T/report.txt")));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A file whose title starts with ".." is left out of a download of files.
   */
  @Test
  public void createFileKeepsTheCopyInTheDownloadFolder() throws Exception {
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode dotTitled = fileNode("eId", "../dot-title.txt", documents);
    ExtendedNode kept = fileNode("fId", "kept.txt", documents);

    Path parentFolder = Files.createTempDirectory("dot-title-test");
    Path tempFolder = Files.createDirectory(parentFolder.resolve("download"));
    try {
      JCRDocumentsUtil.createFile(dotTitled, "", "", tempFolder.toString(), documents);
      JCRDocumentsUtil.createFile(kept, "", "", tempFolder.toString(), documents);
      assertEquals(Set.of("download/kept.txt"), filesUnder(parentFolder));
    } finally {
      JCRDocumentsUtil.cleanFiles(parentFolder.toFile());
    }
  }

  /**
   * A shortcut to a shortcut of a file is copied in the download under the
   * title of the downloaded shortcut.
   */
  @Test
  public void createFileCopiesAShortcutToAShortcutUnderItsTitle() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    ExtendedNode folderD = folderNode("dId", "D", documents);
    ExtendedNode folderS = folderNode("sId", "S", documents);
    ExtendedNode folderC = folderNode("cId", "C", documents);
    ExtendedNode file = fileNode("fId", "c.txt", "content", folderC);
    ExtendedNode shortcutToFile = shortcutNode("l2Id", "link2", folderS, file, session);
    ExtendedNode shortcut = shortcutNode("l1Id", "link1", folderD, shortcutToFile, session);

    Path tempFolder = Files.createTempDirectory("shortcut-test");
    try {
      JCRDocumentsUtil.createFile(shortcut, "", "", tempFolder.toString(), folderD);
      assertEquals(Set.of("link1"), filesUnder(tempFolder));
      assertEquals("content", Files.readString(tempFolder.resolve("link1")));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A shortcut whose own title gives it no place in the download is left out
   * with a warning that names the shortcut, not its target.
   */
  @Test
  public void createFileWarnsAboutAShortcutWithNoPlaceOfItsOwn() throws Exception {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    ExtendedNode folderD = folderNode("dId", "D", documents);
    ExtendedNode folderC = folderNode("cId", "C", documents);
    ExtendedNode file = fileNode("fId", "c.txt", "content", folderC);
    ExtendedNode shortcut = shortcutNode("l1Id", "..", folderD, file, session);

    ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(JCRDocumentsUtil.class);
    ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                                                                                             new ch.qos.logback.core.read.ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    Path tempFolder = Files.createTempDirectory("shortcut-test");
    try {
      JCRDocumentsUtil.createFile(shortcut, "", "", tempFolder.toString(), folderD);
      assertEquals(Set.of(), filesUnder(tempFolder));
      List<String> warnings = appender.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage).toList();
      assertEquals(1, warnings.size());
      assertTrue(warnings.get(0), warnings.get(0).startsWith("Shortcut "));
    } finally {
      logger.detachAppender(appender);
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A download is refused once its walk has visited more nodes than the item
   * limit allows, through every overload the download callers use.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersRefusesAWalkPastTheItemLimit() throws Throwable {
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    // 1 + 10 * (1 folder + 10 files) = 111 nodes
    ExtendedNode top = folderWithSubfolders(10, 10, documents);
    List<ThrowingRunnable> walks = new ArrayList<>();
    Path[] tempFolders = new Path[3];
    for (int i = 0; i < tempFolders.length; i++) {
      tempFolders[i] = Files.createTempDirectory("walk-test");
    }
    walks.add(() -> JCRDocumentsUtil.createTempFilesAndFolders(top, "", "", tempFolders[0].toString(), documents));
    walks.add(() -> JCRDocumentsUtil.createTempFilesAndFolders(top, "", "", tempFolders[1].toString(), "/Documents"));
    walks.add(() -> JCRDocumentsUtil.createTempFilesAndFolders(top, "", "", tempFolders[2].toString(), "/Documents", null));
    try {
      withDownloadLimits("50", "", () -> {
        for (int i = 0; i < walks.size(); i++) {
          DownloadTooLargeException refusal = assertThrows("overload " + i, DownloadTooLargeException.class, walks.get(i));
          assertTrue(refusal.getMessage(), refusal.getMessage().contains("50 items"));
          // the walk stops where it is refused: it has copied no more than the nodes it was let visit
          assertTrue("overload " + i, filesUnder(tempFolders[i]).size() <= 50);
        }
      });
    } finally {
      for (Path tempFolder : tempFolders) {
        JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
      }
    }
  }

  /**
   * The limit is passed by one node more, never by the last one it allows.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersAllowsAWalkOfExactlyTheItemLimit() throws Throwable {
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    // 1 + 2 * (1 folder + 3 files) = 9 nodes
    ExtendedNode top = folderWithSubfolders(2, 3, documents);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      withDownloadLimits("9", "", () -> {
        JCRDocumentsUtil.createTempFilesAndFolders(top, "", "", tempFolder.toString(), documents);
        assertEquals(6, filesUnder(tempFolder).size());
      });
      withDownloadLimits("8", "", () -> assertThrows(DownloadTooLargeException.class,
                                                     () -> JCRDocumentsUtil.createTempFilesAndFolders(top,
                                                                                                      "",
                                                                                                      "",
                                                                                                      tempFolder.toString(),
                                                                                                      documents)));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A shortcut and its target each count as one item of the walk.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersChargesAShortcutAndItsTargetEachAsAnItem() throws Throwable {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    ExtendedNode top = folderNode("topId", "Top", documents);
    ExtendedNode target = fileNode("targetId", "target.txt", documents);
    childrenOf(top, shortcutNode("linkId", "link", top, target, session));

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      // the folder, the shortcut and its target
      withDownloadLimits("3", "", () -> {
        JCRDocumentsUtil.createTempFilesAndFolders(top, "", "", tempFolder.toString(), documents);
        assertEquals(Set.of("Top/link"), filesUnder(tempFolder));
      });
      withDownloadLimits("2", "", () -> assertThrows(DownloadTooLargeException.class,
                                                     () -> JCRDocumentsUtil.createTempFilesAndFolders(top,
                                                                                                      "",
                                                                                                      "",
                                                                                                      tempFolder.toString(),
                                                                                                      documents)));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * The copy stops at the size limit: no more than it allows is written.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersRefusesAWalkPastTheSizeLimit() throws Throwable {
    ExtendedNode root = folderNode("rootId", "", null);
    ExtendedNode documents = folderNode("documentsId", "Documents", root);
    ExtendedNode top = folderNode("topId", "Top", documents);
    String content = "x".repeat(600 * 1024);
    childrenOf(top, fileNode("f1Id", "big1.txt", content, top), fileNode("f2Id", "big2.txt", content, top));

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      withDownloadLimits("", "1", () -> {
        DownloadTooLargeException refusal = assertThrows(DownloadTooLargeException.class,
                                                         () -> JCRDocumentsUtil.createTempFilesAndFolders(top,
                                                                                                          "",
                                                                                                          "",
                                                                                                          tempFolder.toString(),
                                                                                                          documents));
        assertTrue(refusal.getMessage(), refusal.getMessage().contains("1 MB"));
        assertTrue("no more is written than the limit allows", bytesUnder(tempFolder) <= 1024 * 1024);
      });
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * The size limit is passed by one byte more, never by the last one it allows.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersAllowsAWalkOfExactlyTheSizeLimit() throws Throwable {
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode top = folderNode("topId", "Top", documents);
    childrenOf(top, fileNode("fId", "exact.txt", "x".repeat(1024 * 1024), top));
    ExtendedNode over = folderNode("overId", "Over", documents);
    childrenOf(over, fileNode("gId", "over.txt", "x".repeat(1024 * 1024 + 1), over));

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      withDownloadLimits("", "1", () -> {
        JCRDocumentsUtil.createTempFilesAndFolders(top, "", "", tempFolder.toString(), documents);
        assertEquals(1024 * 1024, bytesUnder(tempFolder));
        assertThrows(DownloadTooLargeException.class,
                     () -> JCRDocumentsUtil.createTempFilesAndFolders(over, "", "", tempFolder.toString(), documents));
      });
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * The folders of one bulk download share their budget: each is within the
   * limit alone, and the download as a whole is refused past it.
   */
  @Test(timeout = 30000)
  public void createTempFilesAndFoldersBoundsFoldersThatShareABudgetAsAWhole() throws Throwable {
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode folderA = folderNode("aId", "A", documents);
    ExtendedNode folderB = folderNode("bId", "B", documents);
    childrenOf(folderA, fileNode("a1Id", "a1.txt", folderA), fileNode("a2Id", "a2.txt", folderA));
    childrenOf(folderB, fileNode("b1Id", "b1.txt", folderB), fileNode("b2Id", "b2.txt", folderB));

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      withDownloadLimits("4", "", () -> {
        // 3 nodes each: alone, each folder is within the limit
        JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents);
        JCRDocumentsUtil.createTempFilesAndFolders(folderB, "", "", tempFolder.toString(), documents);
        assertEquals(4, filesUnder(tempFolder).size());

        DownloadBudget shared = DownloadBudget.fromConfiguration();
        JCRDocumentsUtil.createTempFilesAndFolders(folderA, "", "", tempFolder.toString(), documents, shared);
        assertThrows(DownloadTooLargeException.class,
                     () -> JCRDocumentsUtil.createTempFilesAndFolders(folderB, "", "", tempFolder.toString(), documents, shared));
      });
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * The documents of one bulk download, with no folder among them, share one
   * budget: each is one item, its bytes count, and the download as a whole is
   * refused past either limit, before the copy that passes it is written.
   */
  @Test(timeout = 30000)
  public void createFileBoundsTheDocumentsThatShareABudgetAsAWhole() throws Throwable {
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    String content = "x".repeat(600 * 1024);
    ExtendedNode file1 = fileNode("f1Id", "one.txt", content, documents);
    ExtendedNode file2 = fileNode("f2Id", "two.txt", content, documents);
    ExtendedNode file3 = fileNode("f3Id", "three.txt", content, documents);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      withDownloadLimits("2", "", () -> {
        DownloadBudget shared = DownloadBudget.fromConfiguration();
        JCRDocumentsUtil.createFile(file1, "", "", tempFolder.toString(), documents, shared);
        JCRDocumentsUtil.createFile(file2, "", "", tempFolder.toString(), documents, shared);
        DownloadTooLargeException refusal = assertThrows(DownloadTooLargeException.class,
                                                         () -> JCRDocumentsUtil.createFile(file3,
                                                                                           "",
                                                                                           "",
                                                                                           tempFolder.toString(),
                                                                                           documents,
                                                                                           shared));
        assertTrue(refusal.getMessage(), refusal.getMessage().contains("2 items"));
        assertEquals(Set.of("one.txt", "two.txt"), filesUnder(tempFolder));
      });
      withDownloadLimits("", "1", () -> {
        DownloadBudget shared = DownloadBudget.fromConfiguration();
        JCRDocumentsUtil.createFile(file1, "", "", tempFolder.toString(), documents, shared);
        DownloadTooLargeException refusal = assertThrows(DownloadTooLargeException.class,
                                                         () -> JCRDocumentsUtil.createFile(file2,
                                                                                           "",
                                                                                           "",
                                                                                           tempFolder.toString(),
                                                                                           documents,
                                                                                           shared));
        assertTrue(refusal.getMessage(), refusal.getMessage().contains("1 MB"));
        assertTrue("no more is written than the limit allows", bytesUnder(tempFolder) <= 1024 * 1024);
      });
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A shortcut and its target each count as one item of the documents' budget.
   */
  @Test(timeout = 30000)
  public void createFileChargesAShortcutAndItsTargetEachAsAnItem() throws Throwable {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode folderD = folderNode("dId", "D", documents);
    ExtendedNode file = fileNode("fId", "c.txt", "content", documents);
    ExtendedNode shortcut = shortcutNode("l1Id", "link", folderD, file, session);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      withDownloadLimits("2", "", () -> {
        JCRDocumentsUtil.createFile(shortcut, "", "", tempFolder.toString(), folderD, DownloadBudget.fromConfiguration());
        assertEquals(Set.of("link"), filesUnder(tempFolder));
      });
      withDownloadLimits("1", "", () -> assertThrows(DownloadTooLargeException.class,
                                                     () -> JCRDocumentsUtil.createFile(shortcut,
                                                                                       "",
                                                                                       "",
                                                                                       tempFolder.toString(),
                                                                                       folderD,
                                                                                       DownloadBudget.fromConfiguration())));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A copy asked with no budget is bounded by the configured limits.
   */
  @Test(timeout = 30000)
  public void createFileWithNoBudgetIsBoundedByTheConfiguredLimits() throws Throwable {
    ExtendedSession session = mock(ExtendedSession.class);
    ExtendedNode documents = folderNode("documentsId", "Documents", null);
    ExtendedNode big = fileNode("fId", "big.txt", "x".repeat(2 * 1024 * 1024), documents);
    ExtendedNode small = fileNode("sId", "small.txt", "content", documents);
    ExtendedNode shortcut = shortcutNode("lId", "link", documents, small, session);

    Path tempFolder = Files.createTempDirectory("walk-test");
    try {
      withDownloadLimits("", "1", () -> assertThrows(DownloadTooLargeException.class,
                                                     () -> JCRDocumentsUtil.createFile(big,
                                                                                       "",
                                                                                       "",
                                                                                       tempFolder.toString(),
                                                                                       documents)));
      withDownloadLimits("1", "", () -> assertThrows(DownloadTooLargeException.class,
                                                     () -> JCRDocumentsUtil.createFile(shortcut,
                                                                                       "",
                                                                                       "",
                                                                                       tempFolder.toString(),
                                                                                       documents)));
    } finally {
      JCRDocumentsUtil.cleanFiles(tempFolder.toFile());
    }
  }

  /**
   * A folder holding {@code subfolders} sub-folders of {@code files} files each.
   */
  private static ExtendedNode folderWithSubfolders(int subfolders, int files, ExtendedNode documents) throws RepositoryException {
    ExtendedNode top = folderNode("topId", "Top", documents);
    Node[] folders = new Node[subfolders];
    for (int i = 0; i < subfolders; i++) {
      ExtendedNode folder = folderNode("folder" + i + "Id", "folder" + i, top);
      Node[] children = new Node[files];
      for (int j = 0; j < files; j++) {
        children[j] = fileNode("file" + i + "-" + j + "Id", "file" + j + ".txt", folder);
      }
      childrenOf(folder, children);
      folders[i] = folder;
    }
    childrenOf(top, folders);
    return top;
  }

  /**
   * Runs {@code body} with the download limits set, an empty value leaving the
   * default, and resets them.
   */
  private static void withDownloadLimits(String maxItems, String maxSizeMb, ThrowingRunnable body) throws Throwable {
    PropertyManager.setProperty(DownloadBudget.MAX_ITEMS_PROPERTY, maxItems);
    PropertyManager.setProperty(DownloadBudget.MAX_SIZE_MB_PROPERTY, maxSizeMb);
    try {
      body.run();
    } finally {
      PropertyManager.setProperty(DownloadBudget.MAX_ITEMS_PROPERTY, "");
      PropertyManager.setProperty(DownloadBudget.MAX_SIZE_MB_PROPERTY, "");
    }
  }

  private static long bytesUnder(Path folder) throws IOException {
    try (Stream<Path> paths = Files.walk(folder)) {
      return paths.filter(Files::isRegularFile).mapToLong(path -> path.toFile().length()).sum();
    }
  }

  private static ExtendedNode folderNode(String id, String name, ExtendedNode parent) throws RepositoryException {
    ExtendedNode node = namedNode(id, name, parent, NodeTypeConstants.NT_FOLDER);
    childrenOf(node);
    return node;
  }

  private static ExtendedNode fileNode(String id, String name, ExtendedNode parent) throws RepositoryException {
    return fileNode(id, name, name, parent);
  }

  private static ExtendedNode fileNode(String id, String name, String text, ExtendedNode parent) throws RepositoryException {
    ExtendedNode node = namedNode(id, name, parent, NodeTypeConstants.NT_FILE);
    Node content = mock(Node.class);
    Property data = mock(Property.class);
    when(node.getNode("jcr:content")).thenReturn(content);
    when(content.getProperty("jcr:data")).thenReturn(data);
    when(data.getStream()).thenAnswer(invocation -> new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    return node;
  }

  private static ExtendedNode shortcutNode(String id,
                                           String name,
                                           ExtendedNode parent,
                                           ExtendedNode target,
                                           ExtendedSession session) throws RepositoryException {
    ExtendedNode node = namedNode(id, name, parent, NodeTypeConstants.EXO_SYMLINK);
    when(node.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property targetId = mock(Property.class);
    String targetIdentifier = target.getIdentifier();
    when(targetId.getString()).thenReturn(targetIdentifier);
    when(node.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(targetId);
    when(node.getSession()).thenReturn(session);
    when(session.getNodeByIdentifier(targetIdentifier)).thenReturn(target);
    return node;
  }

  private static ExtendedNode namedNode(String id, String name, ExtendedNode parent, String primaryType) throws RepositoryException {
    ExtendedNode node = mock(ExtendedNode.class);
    when(node.getIdentifier()).thenReturn(id);
    when(node.getName()).thenReturn(name);
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn(primaryType);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
    if (parent == null) {
      when(node.getParent()).thenThrow(new ItemNotFoundException("root"));
    } else {
      when(node.getParent()).thenReturn(parent);
    }
    return node;
  }

  private static void childrenOf(ExtendedNode folder, Node... children) throws RepositoryException {
    when(folder.getNodes()).thenAnswer(invocation -> new ChildNodeIterator(Arrays.asList(children)));
  }

  private static Set<String> filesUnder(Path folder) throws IOException {
    try (Stream<Path> paths = Files.walk(folder)) {
      return paths.filter(Files::isRegularFile)
                  .map(path -> folder.relativize(path).toString().replace(File.separatorChar, '/'))
                  .collect(Collectors.toSet());
    }
  }

  private static AbstractNode computeAcl(String userId, AccessControlList acl) throws RepositoryException {
    ExtendedNode node = mock(ExtendedNode.class);
    when(node.getACL()).thenReturn(acl);
    Identity aclIdentity = new Identity(userId);
    AbstractNode documentNode = new FileNode();
    JCRDocumentsUtil.computeDocumentAcl(node,
                                        documentNode,
                                        aclIdentity,
                                        mock(IdentityManager.class),
                                        mock(SpaceService.class));
    return documentNode;
  }

  @Test
  public void computeDocumentAclDoesNotGiveAShortcutItsCreatorTheOwnersRights() throws Exception {
    // In its creator's own personal folder, where the owner holds every right (D-33), outside Private so that
    // the private drive gives no delete right either: owned by its creator, with the read-only entry
    // copied from its target
    NodeImpl symlink = aclNode("/Users/b___/bo___/bob/Public/link",
                               "bob",
                               NodeTypeConstants.NT_FILE,
                               new AccessControlEntry("bob", PermissionType.READ));
    when(symlink.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);

    NodePermission rights = computedAcl(symlink, new Identity("bob"));

    assertFalse(rights.isCanEdit());
    assertFalse(rights.isCanDelete());
  }

  @Test
  public void computeDocumentAclCountsAnAnyEntryForEveryUser() throws RepositoryException {
    AccessControlList acl = new AccessControlList("john",
                                                  Arrays.asList(new org.exoplatform.services.jcr.access.AccessControlEntry(org.exoplatform.services.security.IdentityConstants.ANY,
                                                                                                                           PermissionType.SET_PROPERTY),
                                                                new org.exoplatform.services.jcr.access.AccessControlEntry(org.exoplatform.services.security.IdentityConstants.ANY,
                                                                                                                           PermissionType.REMOVE)));
    AbstractNode other = computeAcl("mary", acl);
    assertTrue(other.getAcl().isCanEdit());
    assertTrue(other.getAcl().isCanDelete());
  }

  private static class ChildNodeIterator implements NodeIterator {

    private final List<Node>     children;

    private final Iterator<Node> iterator;

    private int                  position;

    ChildNodeIterator(List<Node> children) {
      this.children = children;
      this.iterator = children.iterator();
    }

    @Override
    public Node nextNode() {
      position++;
      return iterator.next();
    }

    @Override
    public boolean hasNext() {
      return iterator.hasNext();
    }

    @Override
    public Object next() {
      return nextNode();
    }

    @Override
    public void skip(long skipNum) {
      for (long i = 0; i < skipNum; i++) {
        nextNode();
      }
    }

    @Override
    public long getSize() {
      return children.size();
    }

    @Override
    public long getPosition() {
      return position;
    }
  }

  @Test
  public void getIdentityRootNodeClosesTheSystemProviderOfTheUserNodeLookup() throws Exception {
    org.exoplatform.social.core.identity.model.Identity owner = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(owner.isUser()).thenReturn(true);
    when(owner.getRemoteId()).thenReturn("owner");
    org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator hierarchyCreator =
                                                                                     mock(org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator.class);
    org.exoplatform.services.jcr.ext.common.SessionProvider systemProvider =
                                                                           mock(org.exoplatform.services.jcr.ext.common.SessionProvider.class);
    Node userNode = mock(Node.class);
    when(userNode.getPath()).thenReturn("/Users/owner");
    when(hierarchyCreator.getUserNode(systemProvider, "owner")).thenReturn(userNode);
    Node privateNode = mock(Node.class);
    Session session = mock(Session.class);
    when(session.itemExists("/Users/owner/Private")).thenReturn(true);
    when(session.getItem("/Users/owner/Private")).thenReturn(privateNode);
    org.exoplatform.services.jcr.ext.common.SessionProvider userProvider =
                                                                         mock(org.exoplatform.services.jcr.ext.common.SessionProvider.class);
    when(userProvider.getSession(any(), any())).thenReturn(session);

    try (MockedStatic<org.exoplatform.services.jcr.ext.common.SessionProvider> providers =
                                                                                         mockStatic(org.exoplatform.services.jcr.ext.common.SessionProvider.class)) {
      providers.when(org.exoplatform.services.jcr.ext.common.SessionProvider::createSystemProvider).thenReturn(systemProvider);

      assertEquals(privateNode,
                   JCRDocumentsUtil.getIdentityRootNode(mock(SpaceService.class), hierarchyCreator, "owner", owner, userProvider));
      assertEquals(privateNode, JCRDocumentsUtil.getIdentityRootNode(mock(SpaceService.class), hierarchyCreator, owner, session));
    }

    verify(systemProvider, times(2)).close();
  }

  @Test
  public void getIdentityRootNodeClosesTheSystemProviderWhenTheLookupFails() throws Exception {
    org.exoplatform.social.core.identity.model.Identity owner = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(owner.isUser()).thenReturn(true);
    when(owner.getRemoteId()).thenReturn("owner");
    org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator hierarchyCreator =
                                                                                     mock(org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator.class);
    org.exoplatform.services.jcr.ext.common.SessionProvider systemProvider =
                                                                           mock(org.exoplatform.services.jcr.ext.common.SessionProvider.class);
    when(hierarchyCreator.getUserNode(systemProvider, "owner")).thenThrow(new RepositoryException("down"));

    try (MockedStatic<org.exoplatform.services.jcr.ext.common.SessionProvider> providers =
                                                                                         mockStatic(org.exoplatform.services.jcr.ext.common.SessionProvider.class)) {
      providers.when(org.exoplatform.services.jcr.ext.common.SessionProvider::createSystemProvider).thenReturn(systemProvider);
      Session session = mock(Session.class);

      assertThrows(RepositoryException.class,
                   () -> JCRDocumentsUtil.getIdentityRootNode(mock(SpaceService.class), hierarchyCreator, owner, session));
    }

    verify(systemProvider).close();
  }

  @Test
  public void retrieveTrashElementPropertiesOfASymlinkClosesTheSystemProvider() throws Exception {
    NodeImpl symlink = mock(NodeImpl.class);
    Property modified = mock(Property.class);
    Calendar linkDate = Calendar.getInstance();
    linkDate.set(2023, Calendar.JANUARY, 1);
    Calendar targetDate = Calendar.getInstance();
    targetDate.set(2024, Calendar.JANUARY, 1);
    when(modified.getDate()).thenReturn(linkDate);
    Property uuid = mock(Property.class);
    when(uuid.getString()).thenReturn("target");
    when(symlink.hasProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE)).thenReturn(true);
    when(symlink.getProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE)).thenReturn(modified);
    when(symlink.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    when(symlink.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(uuid);
    when(symlink.getName()).thenReturn("link");
    when(symlink.getPath()).thenReturn("/link");
    when(symlink.getIdentifier()).thenReturn("linkId");
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(symlink.getPrimaryNodeType()).thenReturn(nodeType);
    Node target = mock(Node.class);
    Property targetModified = mock(Property.class);
    when(targetModified.getDate()).thenReturn(targetDate);
    when(target.getProperty(NodeTypeConstants.EXO_LAST_MODIFIED_DATE)).thenReturn(targetModified);
    org.exoplatform.services.jcr.core.ManageableRepository repository =
                                                                      mock(org.exoplatform.services.jcr.core.ManageableRepository.class);
    org.exoplatform.services.jcr.config.RepositoryEntry entry = mock(org.exoplatform.services.jcr.config.RepositoryEntry.class);
    when(repository.getConfiguration()).thenReturn(entry);
    when(entry.getDefaultWorkspaceName()).thenReturn("collaboration");
    org.exoplatform.services.jcr.RepositoryService repositoryService = mock(org.exoplatform.services.jcr.RepositoryService.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    COMMONS_UTILS_UTIL.when(() -> CommonsUtils.getService(org.exoplatform.services.jcr.RepositoryService.class))
                      .thenReturn(repositoryService);
    org.exoplatform.services.jcr.ext.common.SessionProvider systemProvider =
                                                                           mock(org.exoplatform.services.jcr.ext.common.SessionProvider.class);
    ExtendedSession systemSession = mock(ExtendedSession.class);
    java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
    org.mockito.Mockito.doAnswer(invocation -> {
      closed.set(true);
      return null;
    }).when(systemProvider).close();
    when(systemProvider.getSession("collaboration", repository)).thenReturn(systemSession);
    when(systemSession.getNodeByIdentifier("target")).thenAnswer(invocation -> {
      assertFalse("The session is read after its provider closed", closed.get());
      return target;
    });
    // the source node's dates are read through the system session: dead once its provider closed
    when(targetModified.getDate()).thenAnswer(invocation -> {
      assertFalse("The source node is read after its provider closed", closed.get());
      return targetDate;
    });

    TrashElementNode result = new TrashElementNode();
    try (MockedStatic<org.exoplatform.services.jcr.ext.common.SessionProvider> providers =
                                                                                         mockStatic(org.exoplatform.services.jcr.ext.common.SessionProvider.class)) {
      providers.when(org.exoplatform.services.jcr.ext.common.SessionProvider::createSystemProvider).thenReturn(systemProvider);

      JCRDocumentsUtil.retrieveTrashElementProperties(symlink, result);
    }

    assertEquals(targetDate.getTimeInMillis(), result.getModifiedDate());
    verify(systemProvider).close();
  }
}
