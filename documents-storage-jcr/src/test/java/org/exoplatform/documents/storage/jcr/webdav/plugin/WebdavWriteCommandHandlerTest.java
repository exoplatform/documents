/**
 * Copyright (C) 2025 eXo Platform SAS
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

import static org.exoplatform.documents.webdav.model.constant.PropertyConstants.getStatusDescription;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.security.AccessControlException;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.jcr.Node;
import javax.jcr.Property;
import javax.jcr.RepositoryException;
import javax.jcr.lock.Lock;
import javax.jcr.nodetype.NodeType;
import javax.jcr.version.Version;
import javax.xml.namespace.QName;

import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;

import org.exoplatform.common.http.HTTPStatus;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.common.http.HTTPStatus;
import org.exoplatform.documents.webdav.model.WebDavException;
import org.exoplatform.documents.webdav.model.WebDavItemProperty;
import org.exoplatform.documents.webdav.model.constant.PropertyConstants;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessManager;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.impl.core.LocationFactory;
import org.exoplatform.services.jcr.impl.core.NamespaceRegistryImpl;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.jcr.impl.core.SessionImpl;
import org.exoplatform.services.jcr.impl.core.WorkspaceImpl;
import org.exoplatform.services.security.ConversationState;

import lombok.SneakyThrows;

@RunWith(MockitoJUnitRunner.Silent.class)
public class WebdavWriteCommandHandlerTest {

  private static final MockedStatic<JCRDocumentsUtil> JCR_DOCUMENTS_UTIL = mockStatic(JCRDocumentsUtil.class);

  private static final String       JCR_CONTENT        = "jcr:content";

  private static final String       JCR_PATH           = "/jcr/path";                 // NOSONAR

  private static final String       PARENT_JCR_PATH    = "/jcr";                      // NOSONAR

  private static final String       WEBDAV_FILE_PATH   = "/John%20Doe%20%281%29/New%20File.txt";// NOSONAR

  private static final String       WEBDAV_PARENT_PATH = "/John%20Doe%20%281%29";     // NOSONAR

  private static final String       VISIBLE_NAME       = "New File.txt";
  private static final String       EM_SPACE           = "\u2003";

  private static final String       TECHNICAL_NAME     = "New_File.txt";

  private static final String       WEBDAV_SOURCE_PATH = "/John%20Doe%20%281%29/Source.txt";// NOSONAR

  private static final String       SOURCE_JCR_PATH    = "/jcr/folder/source";        // NOSONAR

  private static final String       TARGET_JCR_PATH    = "/jcr/existing";             // NOSONAR

  private static final String       NEW_TARGET_JCR_PATH = PARENT_JCR_PATH + "/" + TECHNICAL_NAME;

  private static final String       WEBDAV_DOT_FILE_PATH = WEBDAV_PARENT_PATH + "/./New%20File.txt";// NOSONAR

  @Mock
  private RepositoryService         repositoryService;

  @Mock
  private SessionProviderService    sessionProviderService;

  @Mock
  private TrashStorage              trashStorage;

  @Mock
  private SettingService            settingService;

  @Mock
  private PathCommandHandler        pathCommandHandler;

  @Mock
  private SessionImpl               session;

  @Mock
  private NodeImpl                  node;

  @Mock
  private NodeImpl                  parentNode;

  @Mock
  private Node                      contentNode;

  @Mock
  private Property                  property;

  @Mock
  private ConversationState         conversationState;

  @Mock
  private Lock                      lock;

  @Mock
  private Version                   version;

  @Mock
  private NodeImpl                  sourceNode;

  @Mock
  private NodeImpl                  existingNode;

  @Mock
  private WorkspaceImpl             workspace;

  @InjectMocks
  private WebdavWriteCommandHandler handler;

  @Mock
  private NodeImpl                  storedNode;

  private SessionImpl               uncheckoutSystemSession;

  private WebdavWriteCommandHandler spiedHandler;

  /** The spellings a client may use for exo:permissions. */
  private static final List<QName>  ACCESS_LIST_NAMES  = List.of(new QName("http://www.exoplatform.com/jcr/exo/1.0",
                                                                           "permissions",
                                                                           "exo"),
                                                                 new QName("http://www.exoplatform.com/jcr/exo/1.0",
                                                                           "permissions",
                                                                           "x"),
                                                                 new QName("exo:", "permissions"),
                                                                 new QName("urn:any", "permissions", "exo"));

  @AfterClass
  public static void afterRunBare() throws Exception { // NOSONAR
    JCR_DOCUMENTS_UTIL.close();
  }

  @Before
  @SneakyThrows
  public void setUp() {
    when(pathCommandHandler.resolveToJcrPath(eq(session), eq(JCR_PATH))).thenReturn(JCR_PATH);
    when(pathCommandHandler.resolveToJcrPath(eq(session), eq(WEBDAV_PARENT_PATH))).thenReturn(PARENT_JCR_PATH);
    when(pathCommandHandler.getLastVisibleSegment(anyString())).thenReturn(VISIBLE_NAME);
    when(pathCommandHandler.allocateTechnicalName(eq(session), eq(PARENT_JCR_PATH), anyString())).thenReturn(TECHNICAL_NAME);
    when(pathCommandHandler.getVisibleName(any(Node.class))).thenReturn(TECHNICAL_NAME);
    when(pathCommandHandler.getIdentityBaseJcrPath(anyString())).thenReturn(PARENT_JCR_PATH);
    when(pathCommandHandler.toTechnicalName(anyString())).thenReturn(TECHNICAL_NAME);
    when(session.getLocationFactory()).thenReturn(new LocationFactory(new NamespaceRegistryImpl()));

    when(session.itemExists(anyString())).thenReturn(true);
    when(session.getItem(JCR_PATH)).thenReturn(node);
    when(session.getItem(PARENT_JCR_PATH)).thenReturn(parentNode);
    when(session.getItem(PARENT_JCR_PATH + "/" + TECHNICAL_NAME)).thenReturn(node);

    when(parentNode.getPath()).thenReturn(PARENT_JCR_PATH);
    // A write's target parent must be a folder (D-37): the real folder test, on a folder
    givenFolderType(parentNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any())).thenCallRealMethod();
    when(parentNode.addNode(TECHNICAL_NAME, "nt:file")).thenReturn(node);
    when(parentNode.addNode(TECHNICAL_NAME, "nt:folder")).thenReturn(node);

    when(node.getSession()).thenReturn(session);
    when(node.getPath()).thenReturn(PARENT_JCR_PATH + "/" + TECHNICAL_NAME);
    when(node.getName()).thenReturn(TECHNICAL_NAME);
    when(node.getParent()).thenReturn(parentNode);
    when(node.hasNode(JCR_CONTENT)).thenReturn(false);
    when(node.addNode(JCR_CONTENT, "nt:resource")).thenReturn(contentNode);
    when(node.getNode(JCR_CONTENT)).thenReturn(contentNode);
    when(node.canAddMixin(anyString())).thenReturn(false);
    when(node.isLocked()).thenReturn(false);
    when(node.isNodeType(anyString())).thenReturn(false);
    when(node.setProperty(anyString(), anyString())).thenReturn(property);

    when(contentNode.setProperty(anyString(), anyString())).thenReturn(property);
    when(contentNode.setProperty(anyString(), any(InputStream.class))).thenReturn(property);
    when(contentNode.setProperty(eq("jcr:lastModified"), any(java.util.Calendar.class))).thenReturn(property);
  }

  @Test
  @SneakyThrows
  public void testSavePropertiesNeverWritesTheAccessList() {
    for (QName accessList : ACCESS_LIST_NAMES) {
      Map<String, Collection<WebDavItemProperty>> result =
                                                         handler.saveProperties(session,
                                                                                JCR_PATH,
                                                                                List.of(new WebDavItemProperty(accessList,
                                                                                                               "*:/spaces/other read")),
                                                                                Collections.emptyList());

      assertEquals(Set.of(getStatusDescription(HTTPStatus.CONFLICT)), result.keySet());
    }
    verify(node, never()).setProperty(eq("exo:permissions"), anyString());
    verify(node, never()).setProperty(eq("exo:permissions"), any(String[].class));
  }

  @Test
  @SneakyThrows
  public void testSavePropertiesLeavesOtherExoPropertiesToTheJcr() {
    Map<String, Collection<WebDavItemProperty>> result =
                                                       handler.saveProperties(session,
                                                                              JCR_PATH,
                                                                              List.of(new WebDavItemProperty(new QName("http://www.exoplatform.com/jcr/exo/1.0",
                                                                                                                       "title",
                                                                                                                       "exo"),
                                                                                                             "Report")),
                                                                              Collections.emptyList());

    assertFalse(result.containsKey(getStatusDescription(HTTPStatus.CONFLICT)));
  }

  @Test
  @SneakyThrows
  public void testSavePropertiesNeverRemovesTheAccessList() {
    for (QName accessList : ACCESS_LIST_NAMES) {
      Map<String, Collection<WebDavItemProperty>> result =
                                                         handler.saveProperties(session,
                                                                                JCR_PATH,
                                                                                Collections.emptyList(),
                                                                                List.of(new WebDavItemProperty(accessList)));

      assertEquals(Set.of(getStatusDescription(HTTPStatus.CONFLICT)), result.keySet());
    }
    verify(node, never()).getProperty(anyString());
  }

  @Test
  @SneakyThrows
  public void testUncheckoutLeavesTheAccessListToAUserTheSpaceAllows() {
    DocumentSpaceGuard guard = mockUncheckout(null);

    spiedHandler.uncheckout(session, JCR_PATH);

    verify(node).restore(version, true);
    verify(guard, never()).getAccessList(any());
    verify(guard, never()).restoreAccessList(any(), any());
  }

  @SneakyThrows
  private DocumentSpaceGuard mockUncheckout(String refusal) {
    Node rootNode = mock(Node.class);
    when(session.getRootNode()).thenReturn(rootNode);
    when(rootNode.getNode("jcr/path")).thenReturn(node);
    when(session.getUserID()).thenReturn("mary");
    WorkspaceImpl workspace = mock(WorkspaceImpl.class);
    when(workspace.getName()).thenReturn("collaboration");
    when(session.getWorkspace()).thenReturn(workspace);
    when(node.getBaseVersion()).thenReturn(version);
    when(node.getIdentifier()).thenReturn("documentId");
    ManageableRepository repository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = new RepositoryEntry();
    repositoryEntry.setName("repository");
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    uncheckoutSystemSession = mock(SessionImpl.class);
    when(repository.getSystemSession("collaboration")).thenReturn(uncheckoutSystemSession);
    when(uncheckoutSystemSession.getNodeByIdentifier("documentId")).thenReturn(storedNode);
    DocumentSpaceGuard guard = mock(DocumentSpaceGuard.class);
    when(guard.getAccessListChangeRefusal(node, "mary", null)).thenReturn(refusal);
    spiedHandler = spy(handler);
    doReturn(guard).when(spiedHandler).getDocumentSpaceGuard();
    return guard;
  }

  @Test
  @SneakyThrows
  public void testSaveFileCreatesMappingForNewVisiblePath() {
    when(pathCommandHandler.resolveToJcrPath(eq(session), eq(WEBDAV_FILE_PATH)))
                                                                                .thenThrow(new WebDavException(404, "missing"));
    when(session.itemExists(PARENT_JCR_PATH + "/" + TECHNICAL_NAME)).thenReturn(false);

    handler.saveFile(session,
                     WEBDAV_FILE_PATH,
                     "text/plain",
                     Collections.emptyList(),
                     new ByteArrayInputStream("data".getBytes()));

    verify(parentNode).addNode(TECHNICAL_NAME, "nt:file");
    verify(node).setProperty("exo:title", VISIBLE_NAME);
    verify(pathCommandHandler).saveMapping(session, WEBDAV_FILE_PATH, VISIBLE_NAME, node);
    verify(session, atLeastOnce()).save();
  }

  @Test
  @SneakyThrows
  public void testCreateFolderCreatesMappingForVisiblePath() {
    handler.createFolder(session, WEBDAV_FILE_PATH, Collections.emptyList());

    verify(parentNode).addNode(TECHNICAL_NAME, "nt:folder");
    verify(node).setProperty("exo:title", VISIBLE_NAME);
    verify(pathCommandHandler).saveMapping(session, WEBDAV_FILE_PATH, VISIBLE_NAME, node);
    verify(session).save();
  }

  @Test
  @SneakyThrows
  public void testDeleteDeletesPathMapping() {
    when(session.getUserState()).thenReturn(conversationState);
    when(node.getPath()).thenReturn(JCR_PATH);
    doNothing().when(node).checkPermission(PermissionType.REMOVE);

    handler.delete(session, JCR_PATH);

    verify(trashStorage).moveToTrash(eq(node), any(SessionProvider.class), any());
    verify(pathCommandHandler).deleteMapping(JCR_PATH);
    verify(session).save();
  }

  @Test
  @SneakyThrows
  public void testDeleteAllowedInsideOwnPrivateSpaceDespiteMissingAcl() {
    when(session.getUserState()).thenReturn(conversationState);
    when(node.getPath()).thenReturn(JCR_PATH);
    when(session.getUserID()).thenReturn("testuser");
    // The node's own ACL does not grant REMOVE, but it lives inside the acting user's
    // own Private space, which must be enough to move it to trash.
    doThrow(new AccessControlException("denied")).when(node).checkPermission(PermissionType.REMOVE);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isInUserPrivateSpace(node, "testuser")).thenReturn(true);

    handler.delete(session, JCR_PATH);

    // The user of the WebDAV session is named as the one who deleted it.
    verify(trashStorage).moveToTrash(eq(node), any(SessionProvider.class), eq("testuser"));
    verify(pathCommandHandler).deleteMapping(JCR_PATH);
  }

  @Test
  @SneakyThrows
  public void testDeleteDeniedOutsideOwnPrivateSpace() {
    when(node.getPath()).thenReturn(JCR_PATH);
    when(session.getUserID()).thenReturn("testuser");
    doThrow(new AccessControlException("denied")).when(node).checkPermission(PermissionType.REMOVE);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isInUserPrivateSpace(node, "testuser")).thenReturn(false);

    assertThrows(WebDavException.class, () -> handler.delete(session, JCR_PATH));

    verify(trashStorage, never()).moveToTrash(eq(node), any(SessionProvider.class), any());
  }

  @Test
  @SneakyThrows
  public void testEnableVersioningUsesResolvedJcrPath() {
    when(node.getPath()).thenReturn(JCR_PATH);
    when(node.isNodeType("mix:versionable")).thenReturn(false);

    handler.enableVersioning(session, JCR_PATH);

    verify(pathCommandHandler).resolveToJcrPath(session, JCR_PATH);
    verify(node).addMixin("mix:versionable");
    verify(session).save();
  }

  @Test
  @SneakyThrows
  public void testDeleteChecksThenTrashesThenDeletesMappingInOrder() {
    givenExistingTarget();

    handler.delete(session, WEBDAV_FILE_PATH);

    InOrder inOrder = inOrder(pathCommandHandler, existingNode, trashStorage, session);
    inOrder.verify(pathCommandHandler).isIdentityRootWebDavPath(WEBDAV_FILE_PATH);
    inOrder.verify(pathCommandHandler).resolveToJcrPath(session, WEBDAV_FILE_PATH);
    inOrder.verify(existingNode).checkPermission(PermissionType.REMOVE);
    inOrder.verify(trashStorage).moveToTrash(eq(existingNode), any(SessionProvider.class), any());
    inOrder.verify(pathCommandHandler).deleteMapping(TARGET_JCR_PATH);
    inOrder.verify(session).save();
  }

  @Test
  @SneakyThrows
  public void testMoveToFreeNameCreatesTheTarget() {
    givenMoveSource();
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenThrow(new WebDavException(404, "missing"));

    assertFalse(handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    verify(trashStorage, never()).moveToTrash(any(), any(), any());
    verify(session).move(SOURCE_JCR_PATH, NEW_TARGET_JCR_PATH);
    verify(pathCommandHandler).saveMapping(session, WEBDAV_FILE_PATH, VISIBLE_NAME, node);
  }

  @Test
  @SneakyThrows
  public void testMoveOntoExistingNameReplacesTheTargetWhenUserMayRemoveIt() {
    givenMoveSource();
    givenExistingTarget();

    assertTrue(handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    InOrder inOrder = inOrder(trashStorage, pathCommandHandler, session);
    inOrder.verify(trashStorage).moveToTrash(eq(existingNode), any(SessionProvider.class), any());
    inOrder.verify(pathCommandHandler).deleteMapping(TARGET_JCR_PATH);
    inOrder.verify(pathCommandHandler).allocateTechnicalName(session, PARENT_JCR_PATH, VISIBLE_NAME);
    inOrder.verify(session).move(SOURCE_JCR_PATH, NEW_TARGET_JCR_PATH);
    inOrder.verify(pathCommandHandler).saveMapping(session, WEBDAV_FILE_PATH, VISIBLE_NAME, node);
  }

  @Test
  @SneakyThrows
  public void testMoveOntoExistingNameIsRefusedWhenUserMayNotRemoveTheTarget() {
    givenMoveSource();
    givenExistingTarget();
    doThrow(new AccessControlException("denied")).when(existingNode).checkPermission(PermissionType.REMOVE);

    WebDavException exception = assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertFalse(exception.getMessage().contains(TARGET_JCR_PATH));
    assertTrue(exception.getMessage().contains(WEBDAV_FILE_PATH));
    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveOntoExistingNameIsRefusedWithoutOverwrite() {
    givenMoveSource();
    givenExistingTarget();

    assertStatus(409, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, false));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveOntoExistingNameIsRefusedBeforeTheTrashWhenUserMayNotAddToTheTargetParent() {
    givenMoveSource();
    givenExistingTarget();
    doThrow(new AccessControlException("denied")).when(parentNode).checkPermission(PermissionType.ADD_NODE);

    WebDavException exception = assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertFalse(exception.getMessage().contains(PARENT_JCR_PATH));
    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveOntoExistingNameIsRefusedBeforeTheTrashWhenUserMayNotRemoveTheSource() {
    givenMoveSource();
    givenExistingTarget();
    doThrow(new AccessControlException("denied")).when(sourceNode).checkPermission(PermissionType.REMOVE);

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveOntoNameOfADocumentTheUserCannotSeeIsRefused() {
    givenMoveSource();
    givenExistingTarget();
    when(session.itemExists(TARGET_JCR_PATH)).thenReturn(false);

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveOntoItselfIsRefused() {
    givenMoveSource();
    givenTargetParentAt(PARENT_JCR_PATH + "/folder");
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenReturn(SOURCE_JCR_PATH);

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveOntoAnAncestorOfTheSourceIsRefused() {
    givenMoveSource();
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenReturn(PARENT_JCR_PATH + "/folder");
    givenNodeAt(PARENT_JCR_PATH + "/folder", PARENT_JCR_PATH + "/folder");

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveOntoADescendantOfTheSourceIsRefused() {
    givenMoveSource();
    givenTargetParentAt(SOURCE_JCR_PATH);
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenReturn(SOURCE_JCR_PATH + "/child");
    givenNodeAt(SOURCE_JCR_PATH + "/child", SOURCE_JCR_PATH + "/child");

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveOntoTheRepositoryRootIsRefused() {
    givenMoveSource();
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenReturn("/");
    // the resolver answers the root only for a path outside every drive
    when(pathCommandHandler.getIdentityBaseJcrPath(WEBDAV_FILE_PATH)).thenAnswer(invocation -> {
      throw new WebDavException(404, "no drive"); // NOSONAR thrown by @SneakyThrows in production
    });
    givenNodeAt("/", "/");

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  /**
   * A drive root directly under the repository root: refused by the direct-child check,
   * which reads an empty parent path for it, before the drive guard.
   */
  @Test
  @SneakyThrows
  public void testMoveOntoADriveRootUnderTheRepositoryRootIsRefused() {
    givenMoveSource();
    givenTargetParentAt("/");
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenReturn(PARENT_JCR_PATH);
    givenNodeAt(PARENT_JCR_PATH, PARENT_JCR_PATH);

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  /**
   * Drive guard on its own. Only an intermediate name mapping that names a node outside
   * its drive leads here: consistent mappings never resolve the parent above the drive root.
   */
  @Test
  @SneakyThrows
  public void testMoveOntoTheTargetDriveRootNamedFromItsParentIsRefused() {
    givenMoveSource();
    givenExistingTarget();
    when(pathCommandHandler.getIdentityBaseJcrPath(WEBDAV_FILE_PATH)).thenReturn(TARGET_JCR_PATH);

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  /**
   * Drive guard on its own. Only an intermediate name mapping that names a node outside
   * its drive leads here: consistent mappings never resolve the parent outside the drive.
   */
  @Test
  @SneakyThrows
  public void testMoveOntoANodeOutsideTheTargetDriveIsRefused() {
    givenMoveSource();
    givenTargetParentAt("/home");
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenReturn("/home/file");
    givenNodeAt("/home/file", "/home/file");

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveOntoANodeThatIsNotAChildOfTheTargetParentIsRefused() {
    givenMoveSource();
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenReturn(PARENT_JCR_PATH + "/other/file");
    givenNodeAt(PARENT_JCR_PATH + "/other/file", PARENT_JCR_PATH + "/other/file");

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveOntoAnotherSpellingOfTheSourcePathIsRefused() {
    givenMoveSource();
    givenTargetParentAt(PARENT_JCR_PATH + "/folder");
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenReturn(PARENT_JCR_PATH + "/other/../folder/source");
    givenNodeAt(PARENT_JCR_PATH + "/other/../folder/source", SOURCE_JCR_PATH);

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testMoveUnderAParentPathSpelledOtherwiseIsRefused() {
    givenMoveSource();
    givenParentSpelledOtherwise();

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_DOT_FILE_PATH, false));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testCopyUnderAParentPathSpelledOtherwiseIsRefused() {
    givenCopySource();
    givenParentSpelledOtherwise();

    assertStatus(403, () -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_DOT_FILE_PATH, false, false));

    assertTargetUntouched();
    verify(workspace, never()).copy(anyString(), anyString());
  }

  @Test
  @SneakyThrows
  public void testMoveKeepsATargetResolutionFailureOtherThanNotFound() {
    givenMoveSource();
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenThrow(new WebDavException(400, "unsupported"));

    assertStatus(400, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testCopyToFreeNameCreatesTheTarget() {
    givenCopySource();
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenThrow(new WebDavException(404, "missing"));

    handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true, false);

    verify(trashStorage, never()).moveToTrash(any(), any(), any());
    verify(workspace).copy(SOURCE_JCR_PATH, NEW_TARGET_JCR_PATH);
    verify(pathCommandHandler).saveMapping(session, WEBDAV_FILE_PATH, VISIBLE_NAME, node);
  }

  @Test
  @SneakyThrows
  public void testCopyOntoExistingNameReplacesTheTargetWhenOverwriteIsAllowed() {
    givenCopySource();
    givenExistingTarget();

    handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true, false);

    assertTargetReplacedThenCopied();
  }

  /**
   * Pins the {@code removeDestination} flag of the
   * {@code DocumentWebDavService#copy} contract on its own. The WebDAV WAR does
   * not send this combination: {@code Overwrite: T} sets both flags.
   */
  @Test
  @SneakyThrows
  public void testCopyOntoExistingNameReplacesTheTargetWhenDestinationRemovalIsAsked() {
    givenCopySource();
    givenExistingTarget();

    handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, false, true);

    assertTargetReplacedThenCopied();
  }

  @Test
  @SneakyThrows
  public void testCopyOntoExistingNameIsRefusedWhenUserMayNotRemoveTheTarget() {
    givenCopySource();
    givenExistingTarget();
    doThrow(new AccessControlException("denied")).when(existingNode).checkPermission(PermissionType.REMOVE);

    assertStatus(403, () -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true, true));

    assertTargetUntouched();
    verify(workspace, never()).copy(anyString(), anyString());
  }

  @Test
  @SneakyThrows
  public void testCopyOntoExistingNameIsRefusedWithoutOverwrite() {
    givenCopySource();
    givenExistingTarget();

    assertStatus(409, () -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, false, false));

    assertTargetUntouched();
    verify(workspace, never()).copy(anyString(), anyString());
  }

  @Test
  @SneakyThrows
  public void testCopyOntoExistingNameIsRefusedBeforeTheTrashWhenUserMayNotAddToTheTargetParent() {
    givenCopySource();
    givenExistingTarget();
    doThrow(new AccessControlException("denied")).when(parentNode).checkPermission(PermissionType.ADD_NODE);

    assertStatus(403, () -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true, true));

    assertTargetUntouched();
    verify(workspace, never()).copy(anyString(), anyString());
  }

  /**
   * A copy leaves its source in place, so the repository asks no REMOVE on it
   * (<code>WorkspaceImpl#copy</code>) and neither does the check run before the
   * target is replaced.
   */
  @Test
  @SneakyThrows
  public void testCopyOntoExistingNameReplacesTheTargetWhenUserMayNotRemoveTheSource() {
    givenCopySource();
    givenExistingTarget();
    doThrow(new AccessControlException("denied")).when(sourceNode).checkPermission(PermissionType.REMOVE);

    handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true, true);

    assertTargetReplacedThenCopied();
  }

  @Test
  @SneakyThrows
  public void testCopyOntoNameOfADocumentTheUserCannotSeeIsRefused() {
    givenCopySource();
    givenExistingTarget();
    when(session.itemExists(TARGET_JCR_PATH)).thenReturn(false);

    assertStatus(403, () -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true, true));

    assertTargetUntouched();
    verify(workspace, never()).copy(anyString(), anyString());
  }

  @Test
  @SneakyThrows
  public void testCopyOntoItselfIsRefused() {
    givenCopySource();
    givenTargetParentAt(PARENT_JCR_PATH + "/folder");
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenReturn(SOURCE_JCR_PATH);

    assertStatus(403, () -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true, true));

    assertTargetUntouched();
    verify(workspace, never()).copy(anyString(), anyString());
  }

  /**
   * A move whose target parent gives add_node without set_property is
   * refused with 403 before anything is written: the name, title and mapping
   * written after the repository's move would be refused once it committed
   * (D-37). Mutant: checkCanWriteTarget without its SET_PROPERTY term.
   */
  @Test
  @SneakyThrows
  public void testMoveIsRefusedBeforeTheTrashWhenTheTargetParentGivesAddNodeWithoutSetProperty() {
    givenMoveSource();
    givenExistingTarget();
    doThrow(new AccessControlException("denied")).when(parentNode).checkPermission(PermissionType.SET_PROPERTY);

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  /**
   * The copy counterpart of
   * {@link #testMoveIsRefusedBeforeTheTrashWhenTheTargetParentGivesAddNodeWithoutSetProperty()}.
   */
  @Test
  @SneakyThrows
  public void testCopyIsRefusedBeforeTheTrashWhenTheTargetParentGivesAddNodeWithoutSetProperty() {
    givenCopySource();
    givenExistingTarget();
    doThrow(new AccessControlException("denied")).when(parentNode).checkPermission(PermissionType.SET_PROPERTY);

    assertStatus(403, () -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true, true));

    assertTargetUntouched();
    verify(workspace, never()).copy(anyString(), anyString());
  }

  /**
   * A move whose target parent is a file, one carrying exo:document
   * included, is refused with 403 before anything is written, though the
   * file gives add_node and set_property. Mutant: checkCanWriteTarget without
   * its isFolder term.
   */
  @Test
  @SneakyThrows
  public void testMoveIsRefusedBeforeTheTrashWhenTheTargetParentIsADocument() {
    givenMoveSource();
    givenExistingTarget();
    givenPrimaryType(parentNode, "nt:file");
    when(parentNode.isNodeType("exo:document")).thenReturn(true);

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true));

    assertTargetUntouched();
  }

  /**
   * The copy counterpart of
   * {@link #testMoveIsRefusedBeforeTheTrashWhenTheTargetParentIsADocument()}.
   */
  @Test
  @SneakyThrows
  public void testCopyIsRefusedBeforeTheTrashWhenTheTargetParentIsADocument() {
    givenCopySource();
    givenExistingTarget();
    givenPrimaryType(parentNode, "nt:file");
    when(parentNode.isNodeType("exo:document")).thenReturn(true);

    assertStatus(403, () -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true, true));

    assertTargetUntouched();
    verify(workspace, never()).copy(anyString(), anyString());
  }

  /**
   * A move into a folder giving add_node and set_property proceeds, both
   * asked on the target parent.
   */
  @Test
  @SneakyThrows
  public void testMoveProceedsWhenTheTargetParentGivesAddNodeAndSetProperty() {
    givenMoveSource();
    givenExistingTarget();

    assertTrue(allowed(() -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true)));

    verify(parentNode).checkPermission(PermissionType.ADD_NODE);
    verify(parentNode).checkPermission(PermissionType.SET_PROPERTY);
    verify(session).move(SOURCE_JCR_PATH, NEW_TARGET_JCR_PATH);
  }

  /**
   * A copy into a folder giving add_node and set_property proceeds, both
   * asked on the target parent.
   */
  @Test
  @SneakyThrows
  public void testCopyProceedsWhenTheTargetParentGivesAddNodeAndSetProperty() {
    givenCopySource();
    givenExistingTarget();

    allowed(() -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, true, true));

    verify(parentNode).checkPermission(PermissionType.ADD_NODE);
    verify(parentNode).checkPermission(PermissionType.SET_PROPERTY);
    assertTargetReplacedThenCopied();
  }

  /**
   * A node under another user's folder, in a folder named after the user
   * holding a Private folder, is not in the user's private space: a list
   * giving the user no remove keeps it from them (#28). Mutant:
   * isInUserPrivateSpace reading the private space from the path, its owner
   * taken from the segment before the first Private segment, so that
   * /Users/a/Public/c/Private/doc is c's.
   */
  @Test
  @SneakyThrows
  public void testDeleteDeniedUnderAFolderNamedAfterTheUserInAnotherUsersDrive() {
    givenRealPrivateSpace("c", "/Users/a/Public/c/Private/doc");
    doThrow(new AccessControlException("denied")).when(node).checkPermission(PermissionType.REMOVE);

    assertStatus(403, () -> handler.delete(session, JCR_PATH));

    verify(trashStorage, never()).moveToTrash(any(), any(), any());
  }

  /**
   * The counterpart: the user's own private drive, in the access manager's
   * form, lets them delete a node whose list gives them no remove.
   */
  @Test
  @SneakyThrows
  public void testDeleteAllowedInTheUsersOwnPrivateDriveDespiteMissingAcl() {
    givenRealPrivateSpace("c", "/Users/c/Private/doc");
    doThrow(new AccessControlException("denied")).when(node).checkPermission(PermissionType.REMOVE);

    allowed(() -> handler.delete(session, JCR_PATH));

    verify(trashStorage).moveToTrash(eq(node), any(SessionProvider.class), eq("c"));
  }

  /**
   * The node at {@link #JCR_PATH} lies at the path, the session is the
   * user's with a real access manager, and the private space is tested by
   * the real isInUserPrivateSpace and isInOwnPersonalDrive.
   */
  @SneakyThrows
  private void givenRealPrivateSpace(String userId, String path) {
    when(session.getUserState()).thenReturn(conversationState);
    when(session.getUserID()).thenReturn(userId);
    when(session.getAccessManager()).thenReturn(new AccessManager(null, null) {
    });
    when(node.getPath()).thenReturn(path);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isInUserPrivateSpace(node, userId)).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isInOwnPersonalDrive(node, userId)).thenCallRealMethod();
    // the users home, for a rule reading the path to find it as the platform configures it
    JCR_DOCUMENTS_UTIL.when(JCRDocumentsUtil::getUsersPath).thenReturn("/Users");
  }

  @SneakyThrows
  private void givenMoveSource() {
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_SOURCE_PATH)).thenReturn(SOURCE_JCR_PATH);
    when(session.getItem(SOURCE_JCR_PATH)).thenReturn(sourceNode);
    when(session.itemExists(SOURCE_JCR_PATH)).thenReturn(true);
    when(session.itemExists(NEW_TARGET_JCR_PATH)).thenReturn(false);
    when(sourceNode.getPath()).thenReturn(SOURCE_JCR_PATH);
    when(sourceNode.isLocked()).thenReturn(false);
  }

  @SneakyThrows
  private void givenTargetParentAt(String parentPath) {
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_PARENT_PATH)).thenReturn(parentPath);
    givenFolderType(givenNodeAt(parentPath, parentPath));
  }

  @SneakyThrows
  private void givenParentSpelledOtherwise() {
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_PARENT_PATH + "/.")).thenReturn(PARENT_JCR_PATH + "/.");
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_DOT_FILE_PATH)).thenThrow(new WebDavException(404, "missing"));
    givenFolderType(givenNodeAt(PARENT_JCR_PATH + "/.", PARENT_JCR_PATH));
  }

  @SneakyThrows
  private NodeImpl givenNodeAt(String resolvedPath, String nodePath) {
    NodeImpl resolvedNode = org.mockito.Mockito.mock(NodeImpl.class);
    when(resolvedNode.getPath()).thenReturn(nodePath);
    when(session.getItem(resolvedPath)).thenReturn(resolvedNode);
    return resolvedNode;
  }

  @SneakyThrows
  private static void givenFolderType(Node folder) {
    givenPrimaryType(folder, "nt:folder");
  }

  @SneakyThrows
  private static void givenPrimaryType(Node node, String primaryType) {
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn(primaryType);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
  }

  @Test
  @SneakyThrows
  public void testCreateFolderNamedWithDotsIsRefused() {
    for (String name : new String[] { ".", "..", " .. " }) {
      when(pathCommandHandler.getLastVisibleSegment(anyString())).thenReturn(name);
      assertStatus(403, () -> handler.createFolder(session, WEBDAV_FILE_PATH, Collections.emptyList()));
    }
    verify(parentNode, never()).addNode(anyString(), anyString());
    verify(session, never()).save();
  }

  @Test
  @SneakyThrows
  public void testSaveFileNamedWithDotsIsRefused() {
    for (String name : new String[] { ".", "..", " .. " }) {
      when(pathCommandHandler.getLastVisibleSegment(anyString())).thenReturn(name);
      assertStatus(403,
                   () -> handler.saveFile(session,
                                          WEBDAV_FILE_PATH,
                                          "text/plain",
                                          Collections.emptyList(),
                                          new ByteArrayInputStream("data".getBytes())));
    }
    verify(parentNode, never()).addNode(anyString(), anyString());
    verify(session, never()).save();
  }

  @Test
  @SneakyThrows
  public void testSavePropertiesRefusesTitleNamedWithDots() {
    when(pathCommandHandler.resolveToJcrPath(eq(session), eq(WEBDAV_FILE_PATH))).thenReturn(JCR_PATH);
    QName titleName = new QName("http://www.exoplatform.com/jcr/exo/1.0", "title", "exo");
    for (String title : new String[] { ".", "..", " .. " }) {
      Map<String, Collection<WebDavItemProperty>> result =
                                                         handler.saveProperties(session,
                                                                                WEBDAV_FILE_PATH,
                                                                                List.of(new WebDavItemProperty(titleName, title)),
                                                                                Collections.emptyList());
      assertEquals(Collections.singleton(PropertyConstants.getStatusDescription(HTTPStatus.FORBIDDEN)), result.keySet());
    }
    verify(node, never()).setProperty(eq("exo:title"), anyString());
    Map<String, Collection<WebDavItemProperty>> result =
                                                       handler.saveProperties(session,
                                                                              WEBDAV_FILE_PATH,
                                                                              List.of(new WebDavItemProperty(titleName,
                                                                                                             "..txt")),
                                                                              Collections.emptyList());
    assertFalse(result.containsKey(PropertyConstants.getStatusDescription(HTTPStatus.FORBIDDEN)));
  }

  /**
   * A move or copy onto a dot name padded with blanks is refused with a 403.
   */
  @Test
  @SneakyThrows
  public void testMoveOntoDotNamePaddedWithAnAcceptedBlankIsRefused() {
    givenMoveSource();
    givenTargetVisibleName(EM_SPACE + ".." + EM_SPACE);

    assertStatus(403, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, false));

    assertTargetUntouched();
  }

  @Test
  @SneakyThrows
  public void testCopyOntoDotNamePaddedWithAnAcceptedBlankIsRefused() {
    givenCopySource();
    givenTargetVisibleName(EM_SPACE + "." + EM_SPACE);

    assertStatus(403, () -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, false, false));

    verify(workspace, never()).copy(anyString(), anyString());
    assertTargetUntouched();
  }

  /**
   * A move or copy onto a dot name padded with spaces is refused with a 400
   * and leaves any existing target untouched.
   */
  @Test
  @SneakyThrows
  public void testMoveAndCopyOntoDotNamePaddedWithASpaceAreRefusedAsUnstorable() {
    givenCopySource();
    givenTargetVisibleName(" .. ");

    assertStatus(400, () -> handler.move(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, false));
    assertStatus(400, () -> handler.copy(session, WEBDAV_SOURCE_PATH, WEBDAV_FILE_PATH, false, false));

    verify(workspace, never()).copy(anyString(), anyString());
    assertTargetUntouched();
  }

  /**
   * Stubs the target name the way the real handler maps it: the visible name
   * of the path's last segment, and its technical name, which {@code Utils#encodeNodeName}
   * leaves as is for a name without {@code | [ ] *} or {@code :}.
   */
  @SneakyThrows
  private void givenTargetVisibleName(String visibleName) {
    when(pathCommandHandler.getLastVisibleSegment(anyString())).thenReturn(visibleName);
    when(pathCommandHandler.toTechnicalName(visibleName)).thenReturn(visibleName);
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenThrow(new WebDavException(404, "missing"));
  }

  @SneakyThrows
  private void givenCopySource() {
    givenMoveSource();
    when(session.getWorkspace()).thenReturn(workspace);
  }

  @SneakyThrows
  private void givenExistingTarget() {
    when(pathCommandHandler.resolveToJcrPath(session, WEBDAV_FILE_PATH)).thenReturn(TARGET_JCR_PATH);
    when(session.itemExists(TARGET_JCR_PATH)).thenReturn(true);
    when(session.getItem(TARGET_JCR_PATH)).thenReturn(existingNode);
    when(session.getUserState()).thenReturn(conversationState);
    when(existingNode.getPath()).thenReturn(TARGET_JCR_PATH);
    when(existingNode.getSession()).thenReturn(session);
    when(existingNode.isLocked()).thenReturn(false);
  }

  @SneakyThrows
  private void assertTargetReplacedThenCopied() {
    InOrder inOrder = inOrder(trashStorage, pathCommandHandler, workspace);
    inOrder.verify(trashStorage).moveToTrash(eq(existingNode), any(SessionProvider.class), any());
    inOrder.verify(pathCommandHandler).deleteMapping(TARGET_JCR_PATH);
    inOrder.verify(workspace).copy(SOURCE_JCR_PATH, NEW_TARGET_JCR_PATH);
    inOrder.verify(pathCommandHandler).saveMapping(session, WEBDAV_FILE_PATH, VISIBLE_NAME, node);
  }

  @SneakyThrows
  private void assertTargetUntouched() {
    verify(trashStorage, never()).moveToTrash(any(), any(), any());
    verify(pathCommandHandler, never()).deleteMapping(anyString());
    verify(session, never()).move(anyString(), anyString());
    verify(pathCommandHandler, never()).saveMapping(any(), anyString(), anyString(), any());
  }

  private WebDavException assertStatus(int status, org.junit.function.ThrowingRunnable runnable) {
    WebDavException exception = assertThrows(WebDavException.class, runnable);
    assertEquals(status, exception.getHttpError());
    return exception;
  }

  @Test
  @SneakyThrows
  public void testDeleteClosesTheSessionProviderItBuilds() {
    when(session.getUserState()).thenReturn(conversationState);
    when(node.getPath()).thenReturn(JCR_PATH);
    doNothing().when(node).checkPermission(PermissionType.REMOVE);

    try (org.mockito.MockedConstruction<SessionProvider> providers = org.mockito.Mockito.mockConstruction(SessionProvider.class)) {
      handler.delete(session, JCR_PATH);

      assertEquals(1, providers.constructed().size());
      verify(trashStorage).moveToTrash(eq(node), eq(providers.constructed().get(0)), any());
      verify(providers.constructed().get(0)).close();
    }
  }

  /**
   * Runs a call the pin expects to be allowed, a refusal failing the pin's
   * assertion rather than erroring the test.
   */
  private static <T> T allowed(java.util.concurrent.Callable<T> call) {
    try {
      return call.call();
    } catch (Exception e) {
      throw new AssertionError("refused: " + e, e);
    }
  }

  private static void allowed(org.junit.function.ThrowingRunnable call) {
    try {
      call.run();
    } catch (Throwable e) {
      throw new AssertionError("refused: " + e, e);
    }
  }
}
