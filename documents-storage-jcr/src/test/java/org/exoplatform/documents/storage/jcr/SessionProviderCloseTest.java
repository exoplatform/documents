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
package org.exoplatform.documents.storage.jcr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.PathNotFoundException;
import javax.jcr.Property;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.Workspace;
import javax.jcr.query.Query;
import javax.jcr.query.QueryManager;
import javax.jcr.query.QueryResult;
import javax.jcr.version.Version;
import javax.jcr.version.VersionHistory;
import javax.jcr.version.VersionIterator;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;

import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.BreadCrumbItem;
import org.exoplatform.documents.model.DocumentFileContent;
import org.exoplatform.documents.model.DocumentFolderFilter;
import org.exoplatform.documents.model.FileVersion;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkStorageActionService;
import org.exoplatform.documents.storage.jcr.search.DocumentSearchServiceConnector;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.jcr.impl.core.query.QueryImpl;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;

import io.meeds.portal.thumbnail.model.FileContent;

/**
 * The repository sessions a document operation opens are the ones its own
 * session provider holds: each operation that builds a provider closes it,
 * on the success path and on the failure path.
 */
@RunWith(MockitoJUnitRunner.Silent.class)
public class SessionProviderCloseTest {

  private static final String                            USER = "user";

  @Mock
  private SpaceService                                   spaceService;

  @Mock
  private RepositoryService                              repositoryService;

  @Mock
  private IdentityManager                                identityManager;

  @Mock
  private NodeHierarchyCreator                           nodeHierarchyCreator;

  @Mock
  private ListenerService                                listenerService;

  @Mock
  private UploadService                                  uploadService;

  @Mock
  private IdentityRegistry                               identityRegistry;

  @Mock
  private ActivityManager                                activityManager;

  @Mock
  private BulkStorageActionService                       bulkStorageActionService;

  @Mock
  private org.exoplatform.services.cms.documents.DocumentService documentService;

  @Mock
  private org.exoplatform.documents.storage.TrashStorage trashStorage;

  @Mock
  private DocumentSearchServiceConnector documentSearchServiceConnector;

  @Mock
  private ManageableRepository                           repository;

  @Mock
  private RepositoryEntry                                repositoryEntry;

  @Mock
  private SessionProvider                                sessionProvider;

  @Mock
  private Session                                        session;

  private org.exoplatform.services.security.Identity     aclIdentity;

  private MockedStatic<JCRDocumentsUtil>                 jcrDocumentsUtil;

  private MockedStatic<SessionProvider>                  sessionProviderStatic;

  private JCRDocumentFileStorage                         storage;

  /** The session of the system provider a path of the public folder is read through. */
  private Session                                        systemSession;

  /** Set once the provider is closed: its sessions are logged out and read nothing. */
  private final AtomicBoolean                            providerClosed = new AtomicBoolean();

  /** Set once the system provider is closed: the nodes of its session can't be read any more. */
  private final AtomicBoolean                            systemProviderClosed = new AtomicBoolean();

  @Before
  public void setUp() throws Exception {
    jcrDocumentsUtil = mockStatic(JCRDocumentsUtil.class);
    sessionProviderStatic = mockStatic(SessionProvider.class);
    aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(aclIdentity.getUserId()).thenReturn(USER);
    when(identityRegistry.getIdentity(USER)).thenReturn(aclIdentity);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                    .thenReturn(sessionProvider);
    sessionProviderStatic.when(SessionProvider::createSystemProvider).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    doAnswer(invocation -> {
      providerClosed.set(true);
      return null;
    }).when(sessionProvider).close();
    storage = new JCRDocumentFileStorage(nodeHierarchyCreator,
                                         repositoryService,
                                         documentSearchServiceConnector,
                                         identityManager,
                                         spaceService,
                                         listenerService,
                                         uploadService,
                                         identityRegistry,
                                         activityManager,
                                         bulkStorageActionService,
                                         documentService,
                                         trashStorage) {
      // no space keeps these documents inside: the storage's sessions are what these tests watch
      @Override
      protected DocumentSpaceGuard getDocumentSpaceGuard() {
        return mock(DocumentSpaceGuard.class);
      }
    };
  }

  @After
  public void tearDown() {
    jcrDocumentsUtil.close();
    sessionProviderStatic.close();
  }

  @Test
  public void getRootFolderOwnerIdClosesTheSystemProvider() throws Exception {
    org.exoplatform.social.core.identity.model.Identity owner = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(owner.getIdentityId()).thenReturn(42L);
    Node node = mock(Node.class);
    when(node.getPath()).thenReturn("/Users/u");
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(node);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getOwnerIdentityFromNodePath("/Users/u", identityManager, spaceService))
                    .thenReturn(owner);

    assertEquals(42L, storage.getRootFolderOwnerId("doc"));

    verify(sessionProvider).close();
  }

  /**
   * The owner of a file in the trash is not read from its path.
   */
  @Test
  public void getRootFolderOwnerIdIsZeroForANodeInTheTrash() throws Exception {
    org.exoplatform.social.core.identity.model.Identity owner = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(owner.getIdentityId()).thenReturn(42L);
    Node node = mock(Node.class);
    when(node.getPath()).thenReturn("/Trash/Private-report.docx");
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(node);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getOwnerIdentityFromNodePath("/Trash/Private-report.docx", identityManager, spaceService))
                    .thenReturn(owner);
    when(trashStorage.isInTrash(node)).thenReturn(true);

    assertEquals(0L, storage.getRootFolderOwnerId("doc"));

    when(trashStorage.isInTrash(node)).thenReturn(false);
    assertEquals(42L, storage.getRootFolderOwnerId("doc"));
  }

  /** The access to the versions of a file in the trash is closed to everyone but a platform administrator. */
  @Test
  public void getFileVersionsAnswersAFileInTheTrashToAdministratorsOnly() throws Exception {
    Node node = mock(Node.class);
    VersionHistory history = mock(VersionHistory.class);
    Version root = mock(Version.class);
    VersionIterator versions = mock(VersionIterator.class);
    when(session.getNodeByUUID("file")).thenReturn(node);
    when(node.getVersionHistory()).thenReturn(history);
    when(history.getRootVersion()).thenReturn(root);
    when(history.getAllVersions()).thenReturn(versions);
    when(versions.hasNext()).thenReturn(false);
    when(trashStorage.isInTrash(node)).thenReturn(true);
    org.exoplatform.services.security.Identity administrator =
        new org.exoplatform.services.security.Identity("root",
                                                       java.util.List.of(new org.exoplatform.services.security.MembershipEntry("/platform/administrators",
                                                                                                                                "member")));
    when(identityRegistry.getIdentity("root")).thenReturn(administrator);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, administrator)).thenReturn(sessionProvider);

    assertThrows(IllegalStateException.class, () -> storage.getFileVersions("file", USER));
    assertTrue(storage.getFileVersions("file", "root").isEmpty());

    when(trashStorage.isInTrash(node)).thenReturn(false);
    assertTrue(storage.getFileVersions("file", USER).isEmpty());
  }

  /** A user the registry does not know is no administrator: a file in the trash is closed to it. */
  @Test
  public void getFileVersionsAnswersAFileInTheTrashAsMissingToAnUnknownUser() throws Exception {
    Node node = mock(Node.class);
    when(session.getNodeByUUID("file")).thenReturn(node);
    when(trashStorage.isInTrash(node)).thenReturn(true);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, null)).thenReturn(sessionProvider);

    assertThrows(IllegalStateException.class, () -> storage.getFileVersions("file", "ghost"));
  }

  /** The path of a file in the trash in a drive is answered as one of a missing file, but for an administrator. */
  @Test
  public void getDocumentPathInDriveAnswersAFileInTheTrashAsMissing() throws Exception {
    org.exoplatform.social.core.identity.model.Identity owner = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(identityManager.getIdentity(7L)).thenReturn(owner);
    Node node = mock(Node.class);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(node);
    when(trashStorage.isInTrash(node)).thenReturn(true);

    org.exoplatform.commons.exception.ObjectNotFoundException refusal =
        assertThrows(org.exoplatform.commons.exception.ObjectNotFoundException.class,
                     () -> storage.getDocumentPathInDrive("doc", 7L, aclIdentity));
    // refused as a missing document, not later for want of a drive
    assertTrue(refusal.getMessage(), refusal.getMessage().contains("doc") && !refusal.getMessage().contains("Drive"));
  }

  @Test
  public void getRootFolderOwnerIdClosesTheSystemProviderWhenTheNodeIsMissing() {
    assertEquals(0L, storage.getRootFolderOwnerId("missing"));

    verify(sessionProvider).close();
  }

  @Test
  public void getFileVersionsClosesTheUserProvider() throws Exception {
    Node node = mock(Node.class);
    VersionHistory history = mock(VersionHistory.class);
    Version root = mock(Version.class);
    VersionIterator versions = mock(VersionIterator.class);
    when(session.getNodeByUUID("file")).thenAnswer(invocation -> {
      assertFalse("The session is read after its provider closed", providerClosed.get());
      return node;
    });
    when(node.getVersionHistory()).thenAnswer(invocation -> {
      assertFalse("The node is read after its provider closed", providerClosed.get());
      return history;
    });
    when(history.getRootVersion()).thenReturn(root);
    when(history.getAllVersions()).thenReturn(versions);
    when(versions.hasNext()).thenReturn(false);

    assertTrue(storage.getFileVersions("file", USER).isEmpty());

    verify(sessionProvider).close();
  }

  @Test
  public void getFileVersionsClosesTheUserProviderOnFailure() throws Exception {
    when(session.getNodeByUUID("file")).thenThrow(new RepositoryException("down"));

    assertThrows(IllegalStateException.class, () -> storage.getFileVersions("file", USER));

    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentByIdClosesTheUserProvider() throws Exception {
    AbstractNode expected = mock(AbstractNode.class);
    JCRDocumentFileStorage spied = spy(storage);
    doReturn(expected).when(spied).getDocumentById(eq(session), eq("doc"), eq(aclIdentity));

    assertEquals(expected, spied.getDocumentById("doc", USER));

    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentByIdClosesTheUserProviderWhenTheDocumentIsMissing() throws Exception {
    JCRDocumentFileStorage spied = spy(storage);
    doReturn(null).when(spied).getDocumentById(eq(session), eq("doc"), eq(aclIdentity));

    assertThrows(org.exoplatform.commons.exception.ObjectNotFoundException.class, () -> spied.getDocumentById("doc", USER));

    verify(sessionProvider).close();
  }

  /**
   * The decision a tool asks before a copy closes the user's provider it
   * opens, when it decides and when the folder is not found. Mutant: the
   * close in its finally removed.
   */
  @Test
  public void checkCanCopyIntoClosesTheUserProvider() throws Exception {
    Node source = mock(Node.class);
    Node folder = mock(Node.class);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(source);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "folder")).thenReturn(folder);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.isFolder(folder)).thenReturn(true);

    storage.checkCanCopyInto("doc", "folder", aclIdentity, "convert");

    verify(sessionProvider).close();
  }

  @Test
  public void checkCanCopyIntoClosesTheUserProviderWhenTheFolderIsMissing() throws Exception {
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(mock(Node.class));

    assertThrows(org.exoplatform.commons.exception.ObjectNotFoundException.class,
                 () -> storage.checkCanCopyInto("doc", "missing", aclIdentity, "convert"));

    verify(sessionProvider).close();
  }

  @Test
  public void updateVersionSummaryClosesTheUserProvider() throws Exception {
    Node node = mock(Node.class);
    Version version = mock(Version.class);
    Node frozen = mock(Node.class);
    VersionHistory history = mock(VersionHistory.class);
    when(session.getNodeByUUID("file")).thenReturn(node);
    when(session.getNodeByUUID("version")).thenReturn(version);
    when(version.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozen);
    when(version.getName()).thenReturn("1");
    when(node.getVersionHistory()).thenReturn(history);
    when(history.getVersionLabels(version)).thenReturn(new String[0]);

    FileVersion result = storage.updateVersionSummary("file", "version", "summary", USER);

    assertEquals("version", result.getId());
    assertEquals("summary", result.getSummary());
    verify(session).save();
    verify(sessionProvider).close();
  }

  @Test
  public void restoreVersionClosesTheUserProvider() throws Exception {
    Version version = mock(Version.class);
    when(session.getNodeByUUID("version")).thenReturn(version);
    when(version.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(null);

    assertTrue(storage.restoreVersion("version", USER) != null);

    verify(session).save();
    verify(sessionProvider).close();
  }

  @Test
  public void createNewVersionClosesTheUserProvider() throws Exception {
    Node node = mock(Node.class);
    when(session.getNodeByUUID("file")).thenReturn(node);
    when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(false);

    assertTrue(storage.createNewVersion("file", USER, new java.io.ByteArrayInputStream(new byte[0])) != null);

    verify(sessionProvider).close();
  }

  @Test
  public void createNewVersionClosesTheUserProviderOnFailure() throws Exception {
    when(session.getNodeByUUID("file")).thenThrow(new RepositoryException("down"));

    assertThrows(IllegalStateException.class,
                 () -> storage.createNewVersion("file", USER, new java.io.ByteArrayInputStream(new byte[0])));

    verify(sessionProvider).close();
  }

  @Test
  public void hasEditPermissionsClosesTheUserProvider() throws Exception {
    Node node = mock(Node.class);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenAnswer(invocation -> {
      assertFalse("The session is read after its provider closed", providerClosed.get());
      return node;
    });
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenAnswer(invocation -> {
      assertFalse("The permission is read after its provider closed", providerClosed.get());
      return true;
    });

    assertTrue(storage.hasEditPermissions("doc", aclIdentity));

    verify(sessionProvider).close();
  }

  @Test
  public void hasEditPermissionsClosesTheUserProviderOnFailure() throws Exception {
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc"))
                    .thenThrow(new IllegalStateException("down"));

    assertFalse(storage.hasEditPermissions("doc", aclIdentity));

    verify(sessionProvider).close();
  }

  @Test
  public void moveDocumentClosesTheUserProviderOfTheDriveRoot() throws Exception {
    org.exoplatform.social.core.identity.model.Identity owner = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(identityManager.getIdentity("7")).thenReturn(owner);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                     nodeHierarchyCreator,
                                                                     USER,
                                                                     owner,
                                                                     sessionProvider))
                    .thenReturn(null);

    storage.moveDocument(session, 7L, "", "dest", aclIdentity, null);

    verify(sessionProvider).close();
  }

  @Test
  public void moveDocumentClosesTheUserProviderOnFailure() throws Exception {
    org.exoplatform.social.core.identity.model.Identity owner = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(identityManager.getIdentity("7")).thenReturn(owner);
    Node node = mock(Node.class);
    when(node.canAddMixin(NodeTypeConstants.EXO_MODIFY)).thenThrow(new RepositoryException("down"));
    // The move is refused before it touches the node unless the user may add to the destination
    Node destination = mock(Node.class);
    when(session.getItem("dest")).thenReturn(destination);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.canAdd(destination, aclIdentity)).thenReturn(true);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                     nodeHierarchyCreator,
                                                                     USER,
                                                                     owner,
                                                                     sessionProvider))
                    .thenReturn(node);

    assertThrows(RepositoryException.class, () -> storage.moveDocument(session, 7L, "", "dest", aclIdentity, null));

    verify(sessionProvider).close();
  }

  @Test
  public void shareDocumentWithASpaceClosesBothProviders() throws Exception {
    SessionProvider userProvider = mock(SessionProvider.class);
    Session userSession = mock(Session.class);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                    .thenReturn(userProvider);
    when(userProvider.getSession("collaboration", repository)).thenReturn(userSession);
    org.exoplatform.social.core.identity.model.Identity dest = mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(identityManager.getIdentity("5")).thenReturn(dest);
    when(dest.getProviderId()).thenReturn("space");
    when(dest.isSpace()).thenReturn(true);
    Node current = mock(Node.class);
    org.exoplatform.services.jcr.core.ExtendedNode shared = mock(org.exoplatform.services.jcr.core.ExtendedNode.class);
    Node root = mock(Node.class);
    when(root.hasNode("Shared")).thenReturn(true);
    when(root.getNode("Shared")).thenReturn(shared);
    when(shared.getIdentifier()).thenReturn("sharedId");
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(current);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService, nodeHierarchyCreator, dest, session))
                    .thenReturn(root);
    // the shared folder is not visible to the sharing user: the share fails after both providers are open
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, "sharedId")).thenReturn(null);

    assertThrows(IllegalStateException.class, () -> storage.shareDocument("doc", 5L, aclIdentity, false));

    verify(userProvider).close();
    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentContentKeepsTheProviderOpenUntilTheStreamIsClosed() throws Exception {
    byte[] binary = "the content of a document".getBytes(StandardCharsets.UTF_8);
    mockContent("doc", binary);

    FileContent content = storage.getDocumentContent("doc", USER);

    assertEquals("The binary's size is not carried", binary.length, ((DocumentFileContent) content).getSize());
    assertFalse("The provider is closed before the content is read", providerClosed.get());
    InputStream stream = content.getContent();
    assertEquals("the ", new String(stream.readNBytes(4), StandardCharsets.UTF_8));
    assertFalse("The provider is closed while the content is read", providerClosed.get());
    stream.close();
    assertTrue("The provider is not closed with the stream", providerClosed.get());
    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentContentStreamReadsTheWholeBinaryAndThenReleasesTheProvider() throws Exception {
    byte[] binary = "the content of a document".getBytes(StandardCharsets.UTF_8);
    mockContent("doc", binary);

    FileContent content = storage.getDocumentContent("doc", USER);

    assertEquals("The binary is not read in full", new String(binary, StandardCharsets.UTF_8),
                 new String(content.getContent().readAllBytes(), StandardCharsets.UTF_8));
    assertTrue("The provider is not closed once the content is read to its end", providerClosed.get());
    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentContentClosesTheProviderWhenTheDocumentIsMissing() throws Exception {
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(null);

    assertNull(storage.getDocumentContent("doc", USER));

    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentContentClosesTheProviderWhenTheShortcutTargetIsMissing() throws Exception {
    Node shortcut = mock(Node.class);
    Property target = mock(Property.class);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    when(shortcut.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(target);
    when(target.getString()).thenReturn("gone");
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(shortcut);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "gone")).thenReturn(null);

    assertNull(storage.getDocumentContent("doc", USER));

    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentContentClosesTheProviderWhenTheDocumentHasNoContent() throws Exception {
    Node node = mock(Node.class);
    when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenThrow(new PathNotFoundException("no content"));
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(node);

    assertThrows(IllegalStateException.class, () -> storage.getDocumentContent("doc", USER));

    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentContentClosesTheProviderWhenTheItemIsNotFound() throws Exception {
    Node node = mock(Node.class);
    when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenThrow(new javax.jcr.ItemNotFoundException("gone"));
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc")).thenReturn(node);

    assertThrows(org.exoplatform.commons.exception.ObjectNotFoundException.class,
                 () -> storage.getDocumentContent("doc", USER));

    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentContentClosesTheProviderWhenTheBinaryCannotBeOpened() throws Exception {
    Property data = mockContent("doc", new byte[0]);
    when(data.getStream()).thenThrow(new RepositoryException("down"));

    assertThrows(IllegalStateException.class, () -> storage.getDocumentContent("doc", USER));

    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentContentClosesTheProviderWhenTheSizeCannotBeRead() throws Exception {
    Property data = mockContent("doc", new byte[0]);
    when(data.getLength()).thenThrow(new RepositoryException("down"));

    assertThrows(IllegalStateException.class, () -> storage.getDocumentContent("doc", USER));

    verify(sessionProvider).close();
    verify(data, never()).getStream();
  }

  @Test
  public void getBreadcrumbClosesTheSystemProviderOnceTheNodeIsRead() throws Exception {
    SessionProvider systemProvider = mockSystemProvider();
    mockPrivateRoot();
    NodeImpl userNode = publicFolder();
    NodeImpl publicNode = mockNode("Public", "/Users/u/us/user/Public", "publicId");
    NodeImpl folder = mockNode("sub", "/Users/u/us/user/Public/sub", "folderId");
    when(folder.getParent()).thenAnswer(invocation -> {
      assertFalse("The node is read after its provider closed", systemProviderClosed.get());
      return publicNode;
    });
    when(userNode.hasNode("Public/sub")).thenReturn(true);
    when(userNode.getNode("Public/sub")).thenReturn(folder);
    JCRDocumentFileStorage spied = spy(storage);
    doReturn(Map.of()).when(spied).countNodeAccessList(any(), eq(aclIdentity));

    List<BreadCrumbItem> breadcrumb = spied.getBreadcrumb(7L, "privateId", "Public/sub", aclIdentity);

    assertEquals(2, breadcrumb.size());
    assertEquals("/Users/u/us/user/Public/sub", breadcrumb.get(0).getPath());
    assertTrue("The system provider is not closed", systemProviderClosed.get());
    assertTrue("The user provider is not closed", providerClosed.get());
    verify(systemProvider).close();
    verify(sessionProvider).close();
  }

  @Test
  public void getBreadcrumbClosesBothProvidersWhenThePathIsNotFound() throws Exception {
    SessionProvider systemProvider = mockSystemProvider();
    mockPrivateRoot();
    NodeImpl publicParent = publicFolder();
    when(publicParent.hasNode("Public/sub")).thenThrow(new RepositoryException("down"));

    assertThrows(org.exoplatform.commons.exception.ObjectNotFoundException.class,
                 () -> storage.getBreadcrumb(7L, "privateId", "Public/sub", aclIdentity));

    verify(systemProvider).close();
    verify(sessionProvider).close();
  }

  @Test
  public void getBreadcrumbOpensNoSystemProviderForAPrivatePath() throws Exception {
    SessionProvider systemProvider = mockSystemProvider();
    NodeImpl privateRoot = mockPrivateRoot();
    NodeImpl folder = mockNode("sub", "/Users/u/us/user/Private/sub", "folderId");
    when(privateRoot.hasNode("sub")).thenReturn(true);
    when(privateRoot.getNode("sub")).thenReturn(folder);
    when(folder.getParent()).thenReturn(privateRoot);
    when(privateRoot.getPath()).thenReturn("/Users/u/us/user/Private");
    JCRDocumentFileStorage spied = spy(storage);
    doReturn(Map.of()).when(spied).countNodeAccessList(any(), eq(aclIdentity));

    assertEquals(2, spied.getBreadcrumb(7L, "privateId", "sub", aclIdentity).size());

    sessionProviderStatic.verify(SessionProvider::createSystemProvider, never());
    verify(systemProvider, never()).close();
    verify(sessionProvider).close();
  }

  @Test
  public void getFolderChildNodesClosesTheSystemProviderOnceTheFolderIsRead() throws Exception {
    SessionProvider systemProvider = mockSystemProvider();
    mockPrivateRoot();
    NodeImpl publicParent = publicFolder();
    NodeImpl folder = mockNode("sub", "/Users/u/us/user/Public/sub", "folderId");
    when(publicParent.hasNode("Public/sub")).thenReturn(true);
    when(publicParent.getNode("Public/sub")).thenReturn(folder);
    mockEmptyListing();
    DocumentFolderFilter filter = new DocumentFolderFilter("privateId", "Public/sub", 7L, "");

    assertTrue(storage.getFolderChildNodes(filter, aclIdentity, 0, 10).isEmpty());

    assertTrue("The system provider is not closed", systemProviderClosed.get());
    assertTrue("The user provider is not closed", providerClosed.get());
    verify(systemProvider).close();
    verify(sessionProvider).close();
  }

  @Test
  public void getFolderChildNodesClosesBothProvidersWhenThePathIsNotFound() throws Exception {
    SessionProvider systemProvider = mockSystemProvider();
    mockPrivateRoot();
    NodeImpl publicParent = publicFolder();
    when(publicParent.hasNode("Public/sub")).thenThrow(new RepositoryException("down"));
    DocumentFolderFilter filter = new DocumentFolderFilter("privateId", "Public/sub", 7L, "");

    assertThrows(org.exoplatform.commons.exception.ObjectNotFoundException.class,
                 () -> storage.getFolderChildNodes(filter, aclIdentity, 0, 10));

    verify(systemProvider).close();
    verify(sessionProvider).close();
  }

  @Test
  public void getFolderChildNodesClosesBothProvidersWhenTheListingFails() throws Exception {
    SessionProvider systemProvider = mockSystemProvider();
    mockPrivateRoot();
    NodeImpl publicParent = publicFolder();
    NodeImpl folder = mockNode("sub", "/Users/u/us/user/Public/sub", "folderId");
    when(publicParent.hasNode("Public/sub")).thenReturn(true);
    when(publicParent.getNode("Public/sub")).thenReturn(folder);
    when(session.getWorkspace()).thenThrow(new IllegalStateException("down"));
    DocumentFolderFilter filter = new DocumentFolderFilter("privateId", "Public/sub", 7L, "");

    assertThrows(IllegalStateException.class, () -> storage.getFolderChildNodes(filter, aclIdentity, 0, 10));

    verify(systemProvider).close();
    verify(sessionProvider).close();
  }

  @Test
  public void importFilesClosesTheRequestProviderBeforeTheImportStarts() throws Exception {
    NodeImpl parent = mock(NodeImpl.class);
    when(parent.getName()).thenReturn("Documents");
    when(parent.getIdentifier()).thenReturn("parent-id");
    importIsReadyToStart(parent);
    doAnswer(invocation -> {
      assertTrue("The request's provider is still open when the import starts", providerClosed.get());
      return null;
    }).when(bulkStorageActionService)
      .executeBulkAction(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyLong());

    storage.importFiles("import", null, USER, null, null, null, aclIdentity, "5", 1L);

    verify(sessionProvider).close();
    verify(bulkStorageActionService).executeBulkAction(eq(repositoryService),
                                                       eq(storage),
                                                       isNull(),
                                                       eq(listenerService),
                                                       eq(uploadService),
                                                       isNull(),
                                                       any(),
                                                       eq("parent-id"),
                                                       isNull(),
                                                       eq(1L));
  }

  @Test
  public void importFilesClosesTheRequestProviderWhenTheFolderIsNotFound() throws Exception {
    NodeImpl parent = mock(NodeImpl.class);
    when(parent.getNode(anyString())).thenThrow(new PathNotFoundException("gone"));
    importIsReadyToStart(parent);

    assertThrows(PathNotFoundException.class,
                 () -> storage.importFiles("import", null, USER, null, "folder", null, aclIdentity, "5", 1L));

    verify(sessionProvider).close();
    verify(bulkStorageActionService, never()).executeBulkAction(any(),
                                                                any(),
                                                                any(),
                                                                any(),
                                                                any(),
                                                                any(),
                                                                any(),
                                                                any(),
                                                                any(),
                                                                anyLong());
  }

  /** The import's upload is there and the root folder of the user's drive is {@code parent}. */
  private void importIsReadyToStart(NodeImpl parent) {
    UploadResource uploadResource = mock(UploadResource.class);
    when(uploadService.getUploadResource("import")).thenReturn(uploadResource);
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getIdentityRootNode(eq(spaceService),
                                                                     eq(nodeHierarchyCreator),
                                                                     eq(USER),
                                                                     any(),
                                                                     eq(sessionProvider)))
                    .thenReturn(parent);
  }

  /** Stubs a document whose binary is {@code binary}, read through the user's session. */
  private Property mockContent(String documentId, byte[] binary) throws Exception {
    Node node = mock(Node.class);
    Node content = mock(Node.class);
    Property data = mock(Property.class);
    when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(content);
    when(content.getProperty(NodeTypeConstants.JCR_DATA)).thenReturn(data);
    when(data.getLength()).thenReturn((long) binary.length);
    when(data.getStream()).thenAnswer(invocation -> {
      assertFalse("The binary is read after its provider closed", providerClosed.get());
      return new ByteArrayInputStream(binary);
    });
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, documentId)).thenReturn(node);
    return data;
  }

  /** The provider a path of the public folder is read through, apart from the user's. */
  private SessionProvider mockSystemProvider() throws Exception {
    SessionProvider systemProvider = mock(SessionProvider.class);
    systemSession = mock(Session.class);
    sessionProviderStatic.when(SessionProvider::createSystemProvider).thenReturn(systemProvider);
    when(sessionProvider.getCurrentWorkspace()).thenReturn("collaboration");
    when(sessionProvider.getCurrentRepository()).thenReturn(repository);
    when(systemProvider.getSession("collaboration", repository)).thenReturn(systemSession);
    doAnswer(invocation -> {
      systemProviderClosed.set(true);
      return null;
    }).when(systemProvider).close();
    return systemProvider;
  }

  /** The user's private folder, the drive the folder paths start from. */
  private NodeImpl mockPrivateRoot() throws Exception {
    NodeImpl privateRoot = mock(NodeImpl.class);
    when(privateRoot.getName()).thenReturn("Private");
    when(privateRoot.getPath()).thenReturn("/Users/u/us/user/Private");
    when(privateRoot.getIdentifier()).thenReturn("privateId");
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "privateId")).thenReturn(privateRoot);
    return privateRoot;
  }

  /**
   * The user's node that holds the private and public folders, as the system
   * session reads it: the node a path of the public folder is looked up on.
   */
  private NodeImpl publicFolder() throws Exception {
    Node selected = mock(Node.class);
    NodeImpl userNode = mockNode("user", "/Users/u/us/user", "userId");
    when(selected.getParent()).thenAnswer(invocation -> {
      assertFalse("The node is read after its provider closed", systemProviderClosed.get());
      return userNode;
    });
    jcrDocumentsUtil.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "privateId")).thenReturn(selected);
    return userNode;
  }

  /** A node of the system session: reading it after the system provider closed is a failure of the test. */
  private NodeImpl mockNode(String name, String path, String identifier) throws Exception {
    NodeImpl node = mock(NodeImpl.class);
    when(node.getName()).thenAnswer(invocation -> {
      assertFalse("The node is read after its provider closed", systemProviderClosed.get());
      return name;
    });
    when(node.getPath()).thenAnswer(invocation -> {
      assertFalse("The node is read after its provider closed", systemProviderClosed.get());
      return path;
    });
    when(node.getIdentifier()).thenReturn(identifier);
    return node;
  }

  /** The user's session lists no child under the folder. */
  private void mockEmptyListing() throws Exception {
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    QueryImpl query = mock(QueryImpl.class);
    QueryResult result = mock(QueryResult.class);
    NodeIterator nodes = mock(NodeIterator.class);
    when(session.getWorkspace()).thenReturn(workspace);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    when(queryManager.createQuery(anyString(), eq(Query.SQL))).thenReturn(query);
    when(query.execute()).thenReturn(result);
    when(result.getNodes()).thenReturn(nodes);
    when(nodes.hasNext()).thenReturn(false);
  }
}
