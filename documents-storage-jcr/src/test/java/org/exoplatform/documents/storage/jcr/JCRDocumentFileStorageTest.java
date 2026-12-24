package org.exoplatform.documents.storage.jcr;

import static org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil.getIdentityRootNode;
import static org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil.getNodeByIdentifier;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.security.AccessControlException;
import java.util.*;
import java.util.concurrent.Callable;

import javax.jcr.*;
import javax.jcr.nodetype.NodeType;
import javax.jcr.query.Query;
import javax.jcr.query.QueryManager;
import javax.jcr.query.QueryResult;
import javax.jcr.version.Version;
import javax.jcr.version.VersionHistory;
import javax.jcr.version.VersionIterator;

import org.junit.*;
import org.junit.runner.RunWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnitRunner;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.commons.utils.PropertyManager;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.exception.DownloadEndedRefusedException;
import org.exoplatform.documents.exception.DownloadArchiveNotReadyException;
import org.exoplatform.documents.constant.ContentReadKind;
import org.exoplatform.documents.constant.DocumentSortField;
import org.exoplatform.documents.model.*;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.bulkactions.ActionThread;
import org.exoplatform.documents.storage.jcr.bulkactions.DownloadSpaceCheck;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkStorageActionService;
import org.exoplatform.documents.storage.jcr.search.DocumentSearchServiceConnector;
import org.exoplatform.documents.storage.jcr.search.DocumentTextExtractor;
import org.exoplatform.documents.storage.jcr.util.DownloadWalkFilter;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.documents.storage.jcr.util.Utils;
import org.exoplatform.services.cms.documents.impl.DocumentServiceImpl;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessControlEntry;
import org.exoplatform.services.jcr.access.AccessControlList;
import org.exoplatform.services.jcr.access.AccessManager;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.jcr.ext.utils.VersionHistoryUtils;
import org.exoplatform.services.jcr.impl.core.LocationFactory;
import org.exoplatform.services.jcr.impl.core.NamespaceRegistryImpl;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.jcr.impl.core.SessionImpl;
import org.exoplatform.services.jcr.impl.core.WorkspaceImpl;
import org.exoplatform.services.jcr.impl.core.query.DefaultQueryNodeFactory;
import org.exoplatform.services.jcr.impl.core.query.QueryImpl;
import org.exoplatform.services.jcr.impl.core.query.sql.JCRSQLQueryBuilder;
import org.exoplatform.services.cms.documents.NewDocumentTemplate;
import org.exoplatform.services.cms.documents.NewDocumentTemplateProvider;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.link.NodeFinder;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.cms.link.impl.LinkManagerImpl;
import org.exoplatform.services.cms.link.impl.NodeFinderImpl;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.metadata.tag.TagService;
import org.exoplatform.social.metadata.tag.model.TagName;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;
import org.mockito.ArgumentCaptor;
import org.exoplatform.documents.constant.TranscriptionStatus;
import io.meeds.portal.thumbnail.model.FileContent;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

@RunWith(MockitoJUnitRunner.Silent.class)
public class JCRDocumentFileStorageTest {

  private static final MockedStatic<Utils>               UTILS                 = mockStatic(Utils.class);
  
  private static final MockedStatic<JCRDocumentsUtil>    JCR_DOCUMENTS_UTIL    = mockStatic(JCRDocumentsUtil.class);

  private static final MockedStatic<SessionProvider>     SESSION_PROVIDER      = mockStatic(SessionProvider.class);

  private static final MockedStatic<CommonsUtils>        COMMONS_UTILS_UTIL    = mockStatic(CommonsUtils.class);

  private static final MockedStatic<VersionHistoryUtils> VERSION_HISTORY_UTILS = mockStatic(VersionHistoryUtils.class);

  @Mock
  private SpaceService                   spaceService;

  @Mock
  private RepositoryService              repositoryService;

  @Mock
  private IdentityManager                identityManager;

  @Mock
  private NodeHierarchyCreator           nodeHierarchyCreator;

  @Mock
  private DocumentSearchServiceConnector documentSearchServiceConnector;

  @Mock
  private ListenerService                listenerService;

  @Mock
  private UploadService                                  uploadService;

  @Mock
  private IdentityRegistry               identityRegistry;

  @Mock
  private ActivityManager                activityManager;
  
  @Mock
  private TagService                     tagService;

  @Mock
  private BulkStorageActionService                       bulkStorageActionService;

  @Mock
  private org.exoplatform.services.cms.documents.DocumentService documentService;

  @Mock
  private TrashStorage                  trashStorage;


  private JCRDocumentFileStorage         jcrDocumentFileStorage;

  /**
   * The space guard the storage reads: it lets every copy, move and shortcut
   * leave its folder unless a test stubs its refusal
   */
  private DocumentSpaceGuard             spaceGuard;

  private NodeFinder                     nodeFinder;

  /** The user's session provider of a restore mocked by mockRestoreWhosePutBackFails */
  private SessionProvider                restoreSessionProvider;

  @AfterClass
  public static void afterRunBare() {
    JCR_DOCUMENTS_UTIL.close();
    UTILS.close();
    SESSION_PROVIDER.close();
    COMMONS_UTILS_UTIL.close();
    VERSION_HISTORY_UTILS.close();
  }

  @Before
  public void setUp() {
    this.spaceGuard = mock(DocumentSpaceGuard.class);
    // finds nothing unless a test says otherwise
    this.nodeFinder = mock(NodeFinder.class);
    this.jcrDocumentFileStorage = new JCRDocumentFileStorage(nodeHierarchyCreator,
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
      @Override
      protected DocumentSpaceGuard getDocumentSpaceGuard() {
        return spaceGuard;
      }

      @Override
      protected NodeFinder getNodeFinder() {
        return nodeFinder;
      }
    };
    // The rights the storage computes match the entries, the owner and the add
    // right as the repository does (D-37): the real rules, the node types they
    // read stubbed per test
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.matchesAclEntry(any(), any())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isOwnerInOwnPersonalFolder(any(), any())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.canAdd(any(), any())).thenCallRealMethod();
  }

  @Test
  public void getFileTextContentReadsTheSearchIndexFirst() {
    DocumentTextExtractor textExtractor = mock(DocumentTextExtractor.class);
    jcrDocumentFileStorage.setTextExtractor(textExtractor);
    when(documentSearchServiceConnector.getFileContentAsText("doc")).thenReturn("indexed text");

    DocumentTextContent content = jcrDocumentFileStorage.getFileTextContent("doc");

    assertEquals("indexed text", content.text());
    assertEquals(DocumentTextContent.Status.INDEXED, content.status());
    assertEquals("indexed text", jcrDocumentFileStorage.getFileContentAsText("doc"));
    verify(textExtractor, never()).extract(anyString());
  }

  @Test
  public void getFileTextContentExtractsTheTextFromTheFileWhenTheIndexHasNone() {
    DocumentTextExtractor textExtractor = mock(DocumentTextExtractor.class);
    jcrDocumentFileStorage.setTextExtractor(textExtractor);
    when(documentSearchServiceConnector.getFileContentAsText("doc")).thenReturn(null);
    when(textExtractor.extract("doc")).thenReturn(DocumentTextContent.of("extracted", DocumentTextContent.Status.EXTRACTED));

    assertEquals(DocumentTextContent.Status.EXTRACTED, jcrDocumentFileStorage.getFileTextContent("doc").status());
    assertEquals("extracted", jcrDocumentFileStorage.getFileContentAsText("doc"));
  }

  @Test
  public void getFileTextContentExtractsTheTextFromTheFileWhenTheIndexedTextIsBlank() {
    DocumentTextExtractor textExtractor = mock(DocumentTextExtractor.class);
    jcrDocumentFileStorage.setTextExtractor(textExtractor);
    when(documentSearchServiceConnector.getFileContentAsText("doc")).thenReturn("  ");
    when(textExtractor.extract("doc")).thenReturn(DocumentTextContent.of("extracted", DocumentTextContent.Status.EXTRACTED));

    assertEquals("extracted", jcrDocumentFileStorage.getFileTextContent("doc").text());
  }

  @Test
  public void getFileTextContentExtractsTheTextFromTheFileWhenTheIndexFails() {
    DocumentTextExtractor textExtractor = mock(DocumentTextExtractor.class);
    jcrDocumentFileStorage.setTextExtractor(textExtractor);
    when(documentSearchServiceConnector.getFileContentAsText("doc")).thenThrow(new IllegalStateException("ES down"));
    when(textExtractor.extract("doc")).thenReturn(DocumentTextContent.of("extracted", DocumentTextContent.Status.EXTRACTED));

    assertEquals("extracted", jcrDocumentFileStorage.getFileTextContent("doc").text());
  }

  @Test
  public void getFileContentAsTextIsNullWhenNeitherTheIndexNorTheFileGiveText() {
    DocumentTextExtractor textExtractor = mock(DocumentTextExtractor.class);
    jcrDocumentFileStorage.setTextExtractor(textExtractor);
    when(documentSearchServiceConnector.getFileContentAsText("doc")).thenReturn(null);
    when(textExtractor.extract("doc")).thenReturn(DocumentTextContent.none(DocumentTextContent.Status.UNSUPPORTED_FORMAT));

    assertNull(jcrDocumentFileStorage.getFileContentAsText("doc"));
    assertEquals(DocumentTextContent.Status.UNSUPPORTED_FORMAT, jcrDocumentFileStorage.getFileTextContent("doc").status());
  }

  @Test
  public void getLongPropertyFallsBackToTheDefaultOnAnInvalidValue() {
    assertEquals(5, JCRDocumentFileStorage.getLongProperty(property("5"), 10));
    assertEquals(10, JCRDocumentFileStorage.getLongProperty(property("abc"), 10));
    assertEquals(10, JCRDocumentFileStorage.getLongProperty(property("0"), 10));
    assertEquals(10, JCRDocumentFileStorage.getLongProperty(property("-3"), 10));
    assertEquals(10, JCRDocumentFileStorage.getLongProperty(property("99999999999999999999"), 10));
    assertEquals(10, JCRDocumentFileStorage.getLongProperty(property("3000000000"), 10));
    assertEquals(10, JCRDocumentFileStorage.getLongProperty("exo.documents.test.limit.absent", 10));
  }

  /**
   * Sets a platform property of its own name, the platform caching read values.
   *
   * @param value the property value
   * @return the property name
   */
  private static String property(String value) {
    String name = "exo.documents.test.limit." + UUID.randomUUID();
    PropertyManager.setProperty(name, value);
    return name;
  }

  @Test
  public void shareDocument() throws Exception {
    Session systemSession = mock(Session.class);
    Identity identity = mock(Identity.class);
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    Node rootNode = mock(Node.class);
    Node sharedNode = mock(Node.class);
    Node currentNode = Mockito.mock(ExtendedNode.class);
    ExtendedNode linkNode = mock(ExtendedNode.class);
    Property property = mock(Property.class);
    NodeType nodeType =  mock(NodeType.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
                                    manageableRepository)).thenReturn(systemSession);
    when(identityManager.getIdentity("1")).thenReturn(identity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(currentNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService, nodeHierarchyCreator,identity, systemSession)).thenReturn(rootNode);
    when(identity.getProviderId()).thenReturn("USER");
    when(rootNode.hasNode("Shared")).thenReturn(false);
    when(rootNode.getNode("Documents")).thenReturn(rootNode);
    when(rootNode.addNode("Shared")).thenReturn(sharedNode);
    when(rootNode.getNode("Shared")).thenReturn(sharedNode);
    when(currentNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(false);
    when(currentNode.getName()).thenReturn("test");
    when(sharedNode.hasNode("test")).thenReturn(false);
    when(sharedNode.addNode("test", NodeTypeConstants.EXO_SYMLINK)).thenReturn(linkNode);
    when(sharedNode.getNode("test")).thenReturn(linkNode);
    when(linkNode.canAddMixin("exo:sortable")).thenReturn(true);
    when(currentNode.hasProperty("exo:title")).thenReturn(true);
    when(currentNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(property);
    when(property.getString()).thenReturn("test");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getMimeType(currentNode)).thenReturn("testMimeType");
    when(currentNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn("nt:file");
    when(((ExtendedNode) currentNode).getIdentifier()).thenReturn("123");
    when(identity.getRemoteId()).thenReturn("username");
    AccessControlEntry accessControlEntry = new AccessControlEntry("username", "read");
    AccessControlList acl1 = new AccessControlList("username", Arrays.asList(accessControlEntry));
    when(((ExtendedNode) currentNode).getACL()).thenReturn(acl1);
    when(linkNode.canAddMixin(NodeTypeConstants.EXO_PRIVILEGEABLE)).thenReturn(true);
    jcrDocumentFileStorage.shareDocument("1", 1L,aclIdentity, false);

    UTILS.verify(() -> times(1));
    Utils.broadcast(listenerService, "share_document_event", identity, linkNode);
    verify(sessionProvider, times(1)).close();

    //assert that linkNode set  read only permissions
    verify(linkNode).setPermissions(argThat((Map<String, String[]> map) -> map.containsKey("username") && Arrays.equals(map.get("username"),new String[]{"read"})));

    //share document with edit permission
    AccessControlEntry accessControlEntry1 = new AccessControlEntry("username", "edit");
    AccessControlList acl = new AccessControlList("username", Arrays.asList(accessControlEntry1));
    when(((ExtendedNode) currentNode).getACL()).thenReturn(acl);
    jcrDocumentFileStorage.shareDocument("1", 1L,aclIdentity, false);

    //assert that the linkNode set edit permission
    verify(linkNode).setPermissions(argThat((Map<String, String[]> map) -> map.containsKey("username") && Arrays.equals(map.get("username"),new String[]{"edit"})));

    // case of space member
    boolean notifyMember = true ;
    jcrDocumentFileStorage.shareDocument("1", 1L,aclIdentity, notifyMember);
    //assert that the event broadcast with the target node as parameter
    UTILS.verify(() -> Utils.broadcast(listenerService, "share_document_event", identity, currentNode) ,atLeast(1));

    when(rootNode.hasNode("Shared")).thenReturn(true);
    when(rootNode.getNode("Shared")).thenReturn(sharedNode);
    when(sharedNode.hasNode(currentNode.getName())).thenReturn(true);
    when(sharedNode.getNode(currentNode.getName())).thenReturn(linkNode);
    when(linkNode.getACL()).thenReturn(acl);
    // no member
    jcrDocumentFileStorage.shareDocument("1", 1L,aclIdentity, false);

    // Assert that the shared document event was not broadcast
    UTILS.verify(() -> Utils.broadcast(listenerService, "share_document_event", identity, linkNode), atLeast(0));
    verify(sessionProvider, atLeast(1)).close();

    // space member
    jcrDocumentFileStorage.shareDocument("1", 1L,aclIdentity, notifyMember);
    // Assert that the shared document event was not broadcast for member
    UTILS.verify(() -> Utils.broadcast(listenerService, "share_document_event", identity, currentNode), atLeast(0));
    verify(sessionProvider, atLeast(1)).close();
  }

  /**
   * A folder path reuses the existing folder of a segment, found by the node
   * name its title gives whatever its place among its parent's children, an
   * {@code nt:unstructured} folder as well as an {@code nt:folder} one, and
   * creates the leaf under it. Mutants: the segment created again; an
   * {@code nt:unstructured} folder refused; the leaf created under the
   * starting folder.
   *
   * @throws Exception never
   */
  @Test
  public void createFolderPathReusesTheExistingFolderOfASegmentByItsNodeName() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    Session session = folderPathSession(aclIdentity);
    ExtendedNode parent = editableFolder();
    ExtendedNode contrats = editableFolder();
    withPrimaryType(contrats, NodeTypeConstants.NT_UNSTRUCTURED);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(parent);
    when(parent.hasNode("contrats")).thenReturn(true);
    when(parent.getNode("contrats")).thenReturn(contrats);
    Node signes = mock(Node.class);
    when(contrats.addNode("signés", NodeTypeConstants.NT_FOLDER)).thenReturn(signes);
    FolderNode expected = new FolderNode();
    expected.setId("signes-id");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFolderNode(identityManager, aclIdentity, signes, "", spaceService))
                      .thenReturn(expected);

    AbstractNode created = jcrDocumentFileStorage.createFolderPath("1", List.of("Contrats", "Signés"), aclIdentity);

    assertEquals("signes-id", created.getId());
    verify(parent, never()).addNode(anyString(), anyString());
    verify(signes).setProperty(NodeTypeConstants.EXO_TITLE, "Signés");
  }

  /**
   * A segment whose node is a shortcut, or a hidden folder, is refused, and
   * nothing is created; an invalid title is refused before the folder is
   * read. Mutants: a shortcut or a hidden folder reused; the title check
   * dropped.
   *
   * @throws Exception never
   */
  @Test
  public void createFolderPathRefusesAShortcutOrAHiddenSegmentAndAnInvalidTitle() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    Session session = folderPathSession(aclIdentity);
    ExtendedNode parent = editableFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(parent);
    ExtendedNode shortcut = mock(ExtendedNode.class);
    when(parent.hasNode("contrats")).thenReturn(true);
    when(parent.getNode("contrats")).thenReturn(shortcut);
    withPrimaryType(shortcut, NodeTypeConstants.NT_FOLDER);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    ExtendedNode hidden = mock(ExtendedNode.class);
    when(parent.hasNode("archives")).thenReturn(true);
    when(parent.getNode("archives")).thenReturn(hidden);
    withPrimaryType(hidden, NodeTypeConstants.NT_FOLDER);
    when(hidden.isNodeType(NodeTypeConstants.EXO_HIDDENABLE)).thenReturn(true);

    List<String> throughShortcut = List.of("Contrats", "Signés");
    List<String> throughHidden = List.of("Archives", "2026");
    List<String> invalid = List.of("Contrats", "a:b");
    assertThrows(IllegalArgumentException.class, () -> jcrDocumentFileStorage.createFolderPath("1", throughShortcut, aclIdentity));
    assertThrows(IllegalArgumentException.class, () -> jcrDocumentFileStorage.createFolderPath("1", throughHidden, aclIdentity));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle("a:b")).thenReturn(false);
    assertThrows(IllegalArgumentException.class, () -> jcrDocumentFileStorage.createFolderPath("1", invalid, aclIdentity));
    verify(parent, never()).addNode(anyString(), anyString());
    verify(shortcut, never()).addNode(anyString(), anyString());
    verify(hidden, never()).addNode(anyString(), anyString());
  }

  /**
   * @param aclIdentity the user
   * @return the user's session, the folder names their titles in lower
   *         case and every title valid
   * @throws Exception never
   */
  private Session folderPathSession(org.exoplatform.services.security.Identity aclIdentity) throws Exception {
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle(anyString())).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.cleanName(anyString(), anyString()))
                      .thenAnswer(invocation -> invocation.getArgument(0));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();
    return session;
  }

  /**
   * @param node a node mock
   * @param primaryType the primary node type it reports
   * @throws Exception never
   */
  private static void withPrimaryType(Node node, String primaryType) throws Exception {
    javax.jcr.nodetype.NodeType nodeType = mock(javax.jcr.nodetype.NodeType.class);
    when(nodeType.getName()).thenReturn(primaryType);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
  }

  /**
   * @return a folder node the test user can add a folder to: add_node and
   *         set_property, the add right (D-37)
   * @throws Exception never
   */
  private ExtendedNode editableFolder() throws Exception {
    ExtendedNode folder = mock(ExtendedNode.class);
    AccessControlEntry addEntry = new AccessControlEntry("john", PermissionType.ADD_NODE);
    AccessControlEntry editEntry = new AccessControlEntry("john", PermissionType.SET_PROPERTY);
    lenient().when(folder.getACL()).thenReturn(new AccessControlList("john", Arrays.asList(addEntry, editEntry)));
    return folder;
  }

  /**
   * @param userId the user the entries name
   * @param permissions the permissions they give
   * @return a folder whose list gives the user those permissions, the real
   *         folder test stubbed
   * @throws Exception never
   */
  private static ExtendedNode folderGranting(String userId, String... permissions) throws Exception {
    return nodeGranting(NodeTypeConstants.NT_FOLDER, userId, permissions);
  }

  /**
   * @param primaryType the node's primary type
   * @param userId the user the entries name
   * @param permissions the permissions they give
   * @return a node of that type whose list gives the user those permissions,
   *         the real folder test stubbed
   * @throws Exception never
   */
  private static ExtendedNode nodeGranting(String primaryType, String userId, String... permissions) throws Exception {
    ExtendedNode node = mock(ExtendedNode.class);
    List<AccessControlEntry> entries = new ArrayList<>();
    for (String permission : permissions) {
      entries.add(new AccessControlEntry(userId, permission));
    }
    when(node.getACL()).thenReturn(new AccessControlList("root", entries));
    withPrimaryType(node, primaryType);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any())).thenCallRealMethod();
    // an add the precheck lets through completes, for a pin to see it rather than a failure further on
    Node added = mock(Node.class);
    when(node.addNode(anyString(), anyString())).thenReturn(added);
    return node;
  }

  @Test
  public void createDocumentFromTemplateMatchesDottedExtension() throws Exception {
    // Regression: onlyoffice stores the template extension WITH a leading dot
    // (".docx"). The caller passes "docx" (dot-stripped). The match must normalize
    // the dot on both sides, otherwise ".docx".equalsIgnoreCase("docx") is always
    // false and every call wrongly throws ObjectNotFoundException.
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);

    ExtendedNode folderNode = mock(ExtendedNode.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(folderNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle("Q3 report.docx")).thenReturn(true);
    // Grant the user the add right so countNodeAccessList reports canAdd=true:
    // add_node and set_property on a folder (D-37).
    AccessControlEntry addEntry = new AccessControlEntry("john", PermissionType.ADD_NODE);
    AccessControlEntry editEntry = new AccessControlEntry("john", PermissionType.SET_PROPERTY);
    when(folderNode.getACL()).thenReturn(new AccessControlList("john", Arrays.asList(addEntry, editEntry)));
    withPrimaryType(folderNode, NodeTypeConstants.NT_FOLDER);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    // A template whose extension carries the leading dot, as onlyoffice stores it.
    NewDocumentTemplate template = mock(NewDocumentTemplate.class);
    when(template.getExtension()).thenReturn(".docx");
    NewDocumentTemplateProvider provider = mock(NewDocumentTemplateProvider.class);
    when(provider.getTemplates()).thenReturn(Arrays.asList(template));
    when(documentService.getNewDocumentTemplateProviders()).thenReturn(Arrays.asList(provider));

    Node createdNode = mock(Node.class);
    when(documentService.createDocumentFromTemplate(folderNode, "Q3 report.docx", template)).thenReturn(createdNode);
    FileNode expected = new FileNode();
    expected.setId("created-1");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(identityManager, aclIdentity, createdNode, "", spaceService))
                      .thenReturn(expected);

    AbstractNode result = jcrDocumentFileStorage.createDocumentFromTemplate(0L, "1", null, "Q3 report.docx", "docx", aclIdentity);

    // The dotted template must be matched (no ObjectNotFoundException) and used to
    // create the document.
    assertNotNull(result);
    assertEquals("created-1", result.getId());
    verify(documentService).createDocumentFromTemplate(folderNode, "Q3 report.docx", template);
  }

  @Test
  public void duplicateDocument() throws Exception {
    Session systemSession = mock(Session.class);
    Identity identity = mock(Identity.class);
    Node rootNode = mock(Node.class);
    NodeImpl currentNode = mock(NodeImpl.class);
    NodeImpl parentNode = mock(NodeImpl.class);

    Property property = mock(Property.class);
    NodeType nodeType =  mock(NodeType.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
            manageableRepository)).thenReturn(systemSession);
    when(identityManager.getIdentity("1")).thenReturn(identity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(currentNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService, nodeHierarchyCreator,identity, systemSession)).thenReturn(rootNode);
    when(identity.getProviderId()).thenReturn("USER");
    when(rootNode.getNode("Documents")).thenReturn(rootNode);
    when(currentNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(false);
    when(currentNode.getName()).thenReturn("test");
    when(currentNode.hasProperty("exo:title")).thenReturn(true);
    when(currentNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(property);
    when(property.getString()).thenReturn("test");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getMimeType(currentNode)).thenReturn("testMimeType");
    when(currentNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn("nt:file");
    when(currentNode.getUUID()).thenReturn("123");
    when(currentNode.getParent()).thenReturn(parentNode);
    when(currentNode.getIdentifier()).thenReturn("1");
    when(parentNode.getIdentifier()).thenReturn("1");
    when(currentNode.addNode("copy of test","nt:file")).thenReturn(currentNode);
    when(parentNode.addNode("copy of test", "nt:file")).thenReturn(currentNode);
    when(identity.getRemoteId()).thenReturn("username");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID)).thenReturn(sessionProvider);
    when(parentNode.getPath()).thenReturn("/Documents/Private/user");
    when(currentNode.getPath()).thenReturn("/Documents/Private/user/test");
    when(currentNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    Assert.assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.duplicateDocument(1L, "1", "copy of", userID));
    when(currentNode.getPath()).thenReturn("/Documents/Private");
    when(parentNode.getPath()).thenReturn("/Documents/Private/user/test");
    when(currentNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(false);
    jcrDocumentFileStorage.duplicateDocument(1L,"1","copy of",userID);
    verify(sessionProvider, times(2)).close();
  }

  /**
   * EXO-89931: duplicating "report.docx" into its own folder used to create
   * "report.docx (1)", a name no longer recognised as a .docx, so the copy would
   * not open. The counter must land before the extension.
   * <p>
   * {@code getNewIndexedName} and {@code isFolder} are stubbed to call the real
   * methods: this class mocks {@code JCRDocumentsUtil} statically, so leaving them
   * mocked would make the assertion pass against any implementation.
   */
  @Test
  public void duplicateDocumentPutsTheCopyCounterBeforeTheExtension() throws Exception {
    Session systemSession = mock(Session.class);
    NodeImpl currentNode = mock(NodeImpl.class);
    NodeImpl parentNode = mock(NodeImpl.class);
    Property property = mock(Property.class);
    NodeType nodeType = mock(NodeType.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID))
                      .thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(currentNode);
    // The naming helpers must be real here, or this test cannot fail.
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    when(currentNode.getName()).thenReturn("report.docx");
    when(currentNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    when(currentNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(property);
    when(property.getString()).thenReturn("report.docx");
    when(currentNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(currentNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(false);
    when(currentNode.getParent()).thenReturn(parentNode);
    when(currentNode.getIdentifier()).thenReturn("1");
    when(parentNode.getIdentifier()).thenReturn("1");
    when(currentNode.getPath()).thenReturn("/Documents/Private");
    when(parentNode.getPath()).thenReturn("/Documents/Private/user/report.docx");
    // The source itself occupies the name, so the counter loop runs exactly once.
    when(parentNode.hasNode("report.docx")).thenReturn(true);
    when(parentNode.hasNode("report (1).docx")).thenReturn(false);
    when(parentNode.addNode(anyString(), anyString())).thenReturn(currentNode);

    jcrDocumentFileStorage.duplicateDocument(1L, "1", "", userID);
    // the duplicate is decided on its source and the folder it is written in
    verify(spaceGuard).getLeftKeptInsideSpace(currentNode, parentNode);

    // Before the fix this was addNode("report.docx (1)", ...), which Mockito reports
    // verbatim as the actual invocation when this verification fails.
    verify(parentNode).addNode("report (1).docx", NodeTypeConstants.NT_FILE);
    // The listing and the MCP tools display exo:title, not the node name: the title
    // must carry the same "counter before the extension" form (round 3 of #2081).
    verify(currentNode).setProperty(NodeTypeConstants.EXO_TITLE, "report (1).docx");
  }

  @Test
  public void duplicateFolderKeepsTheCounterTrailing() throws Exception {
    Session systemSession = mock(Session.class);
    NodeImpl currentNode = mock(NodeImpl.class);
    NodeImpl parentNode = mock(NodeImpl.class);
    Property property = mock(Property.class);
    NodeType nodeType = mock(NodeType.class);
    NodeIterator emptyChildren = mock(NodeIterator.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID))
                      .thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(currentNode);
    // The naming helpers must be real here, or this test cannot fail.
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    // A dotted folder name: only reachable via WebDAV (MKCOL bypasses cleanName's
    // dot-stripping for nt:folder), but a real state duplicateItem must handle
    // (round 6 of #2081).
    when(currentNode.getName()).thenReturn("2026.Q1 reports");
    when(currentNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    when(currentNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(property);
    when(property.getString()).thenReturn("2026.Q1 reports");
    when(currentNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FOLDER);
    when(currentNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(currentNode.getParent()).thenReturn(parentNode);
    when(currentNode.getIdentifier()).thenReturn("1");
    when(parentNode.getIdentifier()).thenReturn("1");
    when(currentNode.getPath()).thenReturn("/Documents/Private");
    when(parentNode.getPath()).thenReturn("/Documents/Private/user/2026.Q1 reports");
    when(parentNode.hasNode("2026.q1 reports")).thenReturn(true);
    when(parentNode.hasNode("2026.q1 reports (1)")).thenReturn(false);
    when(parentNode.addNode(anyString(), anyString())).thenReturn(currentNode);
    // A folder recurses into its children; this one has none.
    when(currentNode.getNodes()).thenReturn(emptyChildren);

    jcrDocumentFileStorage.duplicateDocument(1L, "1", "", userID);

    // isFolder(oldNode) must keep the counter trailing for a folder even though its
    // name contains a dot: without that guard this would be "2026 (1).Q1 reports".
    verify(parentNode).addNode("2026.q1 reports (1)", NodeTypeConstants.NT_FOLDER);
    verify(currentNode).setProperty(NodeTypeConstants.EXO_TITLE, "2026.Q1 reports (1)");
  }

  @Test
  public void copyDocument() throws Exception {
    Session systemSession = mock(Session.class);
    Identity identity = mock(Identity.class);
    NodeImpl node = mock(NodeImpl.class);
    NodeImpl destinationNode = mock(NodeImpl.class);
    NodeImpl parentNode = mock(NodeImpl.class);
    NodeType nodeType = mock(NodeType.class);

    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID)).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
            manageableRepository)).thenReturn(systemSession);
    when(identityManager.getIdentity("1")).thenReturn(identity);
    Assert.assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.copyDocument("1", "2", userID));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(node);
    Assert.assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.copyDocument("1", "2", userID));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "2")).thenReturn(destinationNode);
    when(node.getPath()).thenReturn("/Documents/Private");
    when(destinationNode.getPath()).thenReturn("/Documents/Private/user/test");
    when(node.getParent()).thenReturn(parentNode);
    when(parentNode.getIdentifier()).thenReturn("123");
    when(node.getIdentifier()).thenReturn("12");
    when(destinationNode.getIdentifier()).thenReturn("12");
    when(node.getName()).thenReturn("nodeName");
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn("nt:file");
    when(destinationNode.addNode("nodeName", "nt:file")).thenReturn(node);
    jcrDocumentFileStorage.copyDocument("1", "2", userID);
    verify(sessionProvider, times(3)).close();
    // the copy is decided on its source and the folder it is written in
    verify(spaceGuard).getLeftKeptInsideSpace(node, destinationNode);
  }

  /**
   * A copy given a folder shortcut as its destination copies into the folder
   * the shortcut leads to, and "Keep documents inside the space" decides on
   * that folder: the link, which holds no child, is never written under nor
   * decided on. A shortcut to a file is not followed, so no copy lands inside
   * a file through it. Mutants: the shortcut not followed (the guard asked
   * about the link, the copy added under it); any shortcut followed (the copy
   * added under the file).
   */
  @Test
  public void aCopyIntoAFolderShortcutIsMadeAndDecidedInItsTarget() throws Exception {
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID)).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    NodeImpl source = mock(NodeImpl.class);
    NodeImpl sourceParent = mock(NodeImpl.class);
    NodeImpl link = mock(NodeImpl.class);
    NodeImpl target = mock(NodeImpl.class);
    NodeType nodeType = mock(NodeType.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "source")).thenReturn(source);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "link")).thenReturn(link);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "target")).thenReturn(target);
    when(link.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    when(link.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(true);
    Property uuid = mock(Property.class);
    when(uuid.getString()).thenReturn("target");
    when(link.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(uuid);
    when(source.getParent()).thenReturn(sourceParent);
    when(source.getPath()).thenReturn("/Groups/spaces/team/Documents/report.txt");
    when(source.getName()).thenReturn("report.txt");
    when(source.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn("nt:file");
    when(sourceParent.getIdentifier()).thenReturn("parent");
    when(target.getIdentifier()).thenReturn("target");
    when(target.getPath()).thenReturn("/Groups/spaces/team/Documents/sub");
    when(target.addNode("report.txt", "nt:file")).thenReturn(mock(NodeImpl.class));
    // the link answers like a node, so that a copy written under it fails on the assertions below
    when(link.getIdentifier()).thenReturn("link");
    when(link.getPath()).thenReturn("/Groups/spaces/team/Documents/to-sub");
    when(link.addNode("report.txt", "nt:file")).thenReturn(mock(NodeImpl.class));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(target)).thenReturn(true);

    jcrDocumentFileStorage.copyDocument("source", "link", userID);

    verify(spaceGuard).getLeftKeptInsideSpace(source, target);
    verify(spaceGuard, never()).getLeftKeptInsideSpace(source, link);
    verify(target).addNode("report.txt", "nt:file");
    verify(link, never()).addNode(anyString(), anyString());
    verify(target).save();

    // a shortcut to a file is not followed: nothing is ever copied into a file through it
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(target)).thenReturn(false);
    clearInvocations(target);

    jcrDocumentFileStorage.copyDocument("source", "link", userID);

    verify(target, never()).addNode(anyString(), anyString());
    verify(spaceGuard).getLeftKeptInsideSpace(source, link);

    // a shortcut whose target is in the trash, which keeps its identifier, or gone, or unreadable,
    // leads nowhere: not found, nothing decided nor copied
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(target)).thenReturn(true);
    when(trashStorage.isInTrash(target)).thenReturn(true);
    clearInvocations(spaceGuard, link, target);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.copyDocument("source", "link", userID));

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "target")).thenReturn(null);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.copyDocument("source", "link", userID));

    verifyNoInteractions(spaceGuard);
    verify(link, never()).addNode(anyString(), anyString());
    verify(target, never()).addNode(anyString(), anyString());
  }

  /**
   * A copy into another folder that already holds a file of the source's name
   * gets the same {@code " (n)"} counter as an in-place duplicate, before the
   * extension, on its node name and its title, and keeps the source's case and
   * no prefix.
   * Mutants: the counter limited to an in-place copy again, or the copy's name
   * lower-cased like an in-place duplicate.
   *
   * @throws Exception never
   */
  @Test
  public void copyIntoAnotherFolderHoldingTheSameNameGetsTheCopyCounter() throws Exception {
    Session systemSession = mock(Session.class);
    NodeImpl sourceNode = mock(NodeImpl.class);
    NodeImpl sourceParent = mock(NodeImpl.class);
    NodeImpl destinationNode = mock(NodeImpl.class);
    NodeImpl copyNode = mock(NodeImpl.class);
    Property property = mock(Property.class);
    NodeType nodeType = mock(NodeType.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID))
                      .thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(sourceNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "2")).thenReturn(destinationNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    when(sourceNode.getName()).thenReturn("Report.docx");
    when(sourceNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    when(sourceNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(property);
    when(property.getString()).thenReturn("Report.docx");
    when(sourceNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(sourceNode.getParent()).thenReturn(sourceParent);
    when(sourceParent.getIdentifier()).thenReturn("10");
    when(destinationNode.getIdentifier()).thenReturn("2");
    when(sourceNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Report.docx");
    when(sourceParent.getPath()).thenReturn("/Groups/spaces/legal/Documents");
    when(destinationNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Archive");
    when(destinationNode.hasNode("Report.docx")).thenReturn(true);
    when(destinationNode.hasNode("Report (1).docx")).thenReturn(false);
    when(destinationNode.addNode(anyString(), anyString())).thenReturn(copyNode);

    jcrDocumentFileStorage.copyDocument("1", "2", userID);

    verify(destinationNode).addNode("Report (1).docx", NodeTypeConstants.NT_FILE);
    verify(copyNode).setProperty(NodeTypeConstants.EXO_TITLE, "Report (1).docx");
  }

  /**
   * A folder stored as {@code %25}, copied into another folder, keeps that node
   * name.
   * Mutant: the node name of the copy not given through
   * {@code NodeNameUtil#appNodeName}.
   *
   * @throws Exception never
   */
  @Test
  public void copyOfAFolderIntoAnotherFolderKeepsTheNodeNameTheAppGaveIt() throws Exception {
    Session systemSession = mock(Session.class);
    NodeImpl sourceNode = mock(NodeImpl.class);
    NodeImpl sourceParent = mock(NodeImpl.class);
    NodeImpl destinationNode = mock(NodeImpl.class);
    NodeImpl copyNode = mock(NodeImpl.class);
    Property property = mock(Property.class);
    NodeType nodeType = mock(NodeType.class);
    NodeIterator noChildren = mock(NodeIterator.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID))
                      .thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(sourceNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "2")).thenReturn(destinationNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    when(sourceNode.getName()).thenReturn("%25");
    when(sourceNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    when(sourceNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(property);
    when(property.getString()).thenReturn("%");
    when(sourceNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FOLDER);
    when(sourceNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(sourceNode.getNodes()).thenReturn(noChildren);
    when(sourceNode.getParent()).thenReturn(sourceParent);
    when(sourceParent.getIdentifier()).thenReturn("10");
    when(destinationNode.getIdentifier()).thenReturn("2");
    when(sourceNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/%25");
    when(sourceParent.getPath()).thenReturn("/Groups/spaces/legal/Documents");
    when(destinationNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Archive");
    when(destinationNode.addNode(anyString(), anyString())).thenReturn(copyNode);

    jcrDocumentFileStorage.copyDocument("1", "2", userID);

    ArgumentCaptor<String> copyName = ArgumentCaptor.forClass(String.class);
    verify(destinationNode).addNode(copyName.capture(), eq(NodeTypeConstants.NT_FOLDER));
    Assert.assertEquals("%25", copyName.getValue());
    verify(copyNode).setProperty(NodeTypeConstants.EXO_TITLE, "%");
  }

  /**
   * A prefixed duplicate of a folder prefixes the folder only: its children
   * are copied under their own names into the new folder.
   * Mutant: the prefix applied to every copied node, not only to the
   * in-place duplicate.
   *
   * @throws Exception never
   */
  @Test
  public void aPrefixedFolderDuplicateKeepsItsChildrensNames() throws Exception {
    Session systemSession = mock(Session.class);
    NodeImpl folderNode = mock(NodeImpl.class);
    NodeImpl parentNode = mock(NodeImpl.class);
    NodeImpl newFolder = mock(NodeImpl.class);
    NodeImpl childNode = mock(NodeImpl.class);
    NodeImpl newChild = mock(NodeImpl.class);
    NodeType folderType = mock(NodeType.class);
    NodeType fileType = mock(NodeType.class);
    NodeIterator children = mock(NodeIterator.class);
    NodeIterator noChildren = mock(NodeIterator.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID))
                      .thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(folderNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    when(folderNode.getName()).thenReturn("contracts");
    when(folderNode.getPrimaryNodeType()).thenReturn(folderType);
    when(folderType.getName()).thenReturn(NodeTypeConstants.NT_FOLDER);
    when(folderNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folderNode.getParent()).thenReturn(parentNode);
    when(folderNode.getPath()).thenReturn("/Documents/contracts");
    when(parentNode.getPath()).thenReturn("/Documents");
    when(parentNode.getIdentifier()).thenReturn("10");
    when(parentNode.addNode(anyString(), anyString())).thenReturn(newFolder);
    when(newFolder.getIdentifier()).thenReturn("20");
    when(newFolder.getPath()).thenReturn("/Documents/copy contracts");
    when(folderNode.getNodes()).thenReturn(children);
    when(children.hasNext()).thenReturn(true, false);
    when(children.nextNode()).thenReturn(childNode);
    when(childNode.getName()).thenReturn("nda.txt");
    when(childNode.getPrimaryNodeType()).thenReturn(fileType);
    when(fileType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(childNode.getParent()).thenReturn(folderNode);
    when(childNode.getPath()).thenReturn("/Documents/contracts/nda.txt");
    when(newFolder.addNode(anyString(), anyString())).thenReturn(newChild);
    lenient().when(newChild.getNodes()).thenReturn(noChildren);

    jcrDocumentFileStorage.duplicateDocument(1L, "1", "copy", userID);

    verify(parentNode).addNode("copy contracts", NodeTypeConstants.NT_FOLDER);
    verify(newFolder).addNode("nda.txt", NodeTypeConstants.NT_FILE);
  }

  /**
   * A folder copied into another folder that already holds a folder of the
   * same name in another case gets the copy counter: a folder is added under
   * its lower-cased name, so the clash is probed on that name, not on the
   * source's mixed-case one, which no node holds.
   * Mutant: the probe on the name as it is.
   *
   * @throws Exception never
   */
  @Test
  public void aMixedCaseFolderCopiedOntoItsLowerCaseNameGetsTheCopyCounter() throws Exception {
    Session systemSession = mock(Session.class);
    NodeImpl sourceNode = mock(NodeImpl.class);
    NodeImpl sourceParent = mock(NodeImpl.class);
    NodeImpl destinationNode = mock(NodeImpl.class);
    NodeImpl copyNode = mock(NodeImpl.class);
    NodeType nodeType = mock(NodeType.class);
    NodeIterator noChildren = mock(NodeIterator.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID))
                      .thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(sourceNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "2")).thenReturn(destinationNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    when(sourceNode.getName()).thenReturn("Reports");
    when(sourceNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FOLDER);
    when(sourceNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(sourceNode.getParent()).thenReturn(sourceParent);
    when(sourceParent.getIdentifier()).thenReturn("10");
    when(destinationNode.getIdentifier()).thenReturn("2");
    when(sourceNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Reports");
    when(sourceParent.getPath()).thenReturn("/Groups/spaces/legal/Documents");
    when(destinationNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Archive");
    when(destinationNode.hasNode("reports")).thenReturn(true);
    when(destinationNode.addNode(anyString(), anyString())).thenReturn(copyNode);
    when(sourceNode.getNodes()).thenReturn(noChildren);

    jcrDocumentFileStorage.copyDocument("1", "2", userID);

    verify(destinationNode).addNode("reports (1)", NodeTypeConstants.NT_FOLDER);
    verify(copyNode).setProperty(NodeTypeConstants.EXO_TITLE, "Reports (1)");
  }

  /**
   * The copy counter takes a name as taken when the destination holds it as
   * it is or as the node is added under. An in-place duplicate of a
   * mixed-case file finds the source itself, then its earlier lower-cased
   * duplicate ({@code report (1).docx}), and is added as
   * {@code report (2).docx}; an escaped folder name ({@code 50%25 plan}) is
   * added URL-decoded, so it clashes with the decoded one.
   * Mutants: the probe on the name as it is only, on the added name only, the
   * in-place half of the lower-casing dropped, or the probe on the escaped
   * name.
   *
   * @throws Exception never
   */
  @Test
  public void theCopyCounterProbesTheDecodedLowerCasedName() throws Exception {
    Session systemSession = mock(Session.class);
    NodeImpl fileNode = mock(NodeImpl.class);
    NodeImpl folderNode = mock(NodeImpl.class);
    NodeImpl parentNode = mock(NodeImpl.class);
    NodeImpl destinationNode = mock(NodeImpl.class);
    NodeImpl copyNode = mock(NodeImpl.class);
    NodeType fileType = mock(NodeType.class);
    NodeType folderType = mock(NodeType.class);
    NodeIterator noChildren = mock(NodeIterator.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID))
                      .thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(fileNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "3")).thenReturn(folderNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "2")).thenReturn(destinationNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    when(fileNode.getName()).thenReturn("Report.docx");
    when(fileNode.getPrimaryNodeType()).thenReturn(fileType);
    when(fileType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(fileNode.getParent()).thenReturn(parentNode);
    when(fileNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Report.docx");
    when(parentNode.getIdentifier()).thenReturn("10");
    when(parentNode.getPath()).thenReturn("/Groups/spaces/legal/Documents");
    when(parentNode.hasNode("Report.docx")).thenReturn(true);
    when(parentNode.hasNode("report (1).docx")).thenReturn(true);
    when(parentNode.addNode(anyString(), anyString())).thenReturn(copyNode);

    jcrDocumentFileStorage.duplicateDocument(1L, "1", "", userID);

    verify(parentNode).addNode("report (2).docx", NodeTypeConstants.NT_FILE);
    verify(copyNode).setProperty(NodeTypeConstants.EXO_TITLE, "Report (2).docx");

    Property folderTitle = mock(Property.class);
    when(folderNode.getName()).thenReturn("50%25 plan");
    when(folderNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    when(folderNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(folderTitle);
    when(folderTitle.getString()).thenReturn("50% plan");
    when(folderNode.getPrimaryNodeType()).thenReturn(folderType);
    when(folderType.getName()).thenReturn(NodeTypeConstants.NT_FOLDER);
    when(folderNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folderNode.getParent()).thenReturn(parentNode);
    when(folderNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/50%25 plan");
    when(folderNode.getNodes()).thenReturn(noChildren);
    when(destinationNode.getIdentifier()).thenReturn("2");
    when(destinationNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Archive");
    when(destinationNode.hasNode("50% plan")).thenReturn(true);
    when(destinationNode.addNode(anyString(), anyString())).thenReturn(copyNode);

    jcrDocumentFileStorage.copyDocument("3", "2", userID);

    verify(destinationNode).addNode("50% plan (1)", NodeTypeConstants.NT_FOLDER);
    verify(copyNode).setProperty(NodeTypeConstants.EXO_TITLE, "50% plan (1)");
  }

  /**
   * An {@code nt:unstructured} folder copied into another folder that already
   * holds its name gets the trailing copy counter on its node name and its
   * title, and keeps its case: unlike an {@code nt:folder}, it is added under
   * its name as it is.
   * Mutants: the counter before a dot of the folder name, the counter on the
   * name but not the title, or an {@code nt:unstructured} folder lower-cased
   * like an {@code nt:folder}.
   *
   * @throws Exception never
   */
  @Test
  public void anUnstructuredFolderCopiedOntoItsNameGetsTheCopyCounter() throws Exception {
    Session systemSession = mock(Session.class);
    NodeImpl sourceNode = mock(NodeImpl.class);
    NodeImpl sourceParent = mock(NodeImpl.class);
    NodeImpl destinationNode = mock(NodeImpl.class);
    NodeImpl copyNode = mock(NodeImpl.class);
    Property property = mock(Property.class);
    NodeType nodeType = mock(NodeType.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID))
                      .thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(sourceNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "2")).thenReturn(destinationNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    when(sourceNode.getName()).thenReturn("Q1.Reports");
    when(sourceNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    when(sourceNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(property);
    when(property.getString()).thenReturn("Q1.Reports");
    when(sourceNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_UNSTRUCTURED);
    when(sourceNode.isNodeType(NodeTypeConstants.NT_UNSTRUCTURED)).thenReturn(true);
    when(sourceNode.getParent()).thenReturn(sourceParent);
    when(sourceParent.getIdentifier()).thenReturn("10");
    when(destinationNode.getIdentifier()).thenReturn("2");
    when(sourceNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Q1.Reports");
    when(sourceParent.getPath()).thenReturn("/Groups/spaces/legal/Documents");
    when(destinationNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Archive");
    when(destinationNode.hasNode("Q1.Reports")).thenReturn(true);
    when(destinationNode.hasNode("q1.reports")).thenReturn(true);
    when(destinationNode.addNode(anyString(), anyString())).thenReturn(copyNode);

    jcrDocumentFileStorage.copyDocument("1", "2", userID);

    verify(destinationNode).addNode("Q1.Reports (1)", NodeTypeConstants.NT_UNSTRUCTURED);
    verify(copyNode).setProperty(NodeTypeConstants.EXO_TITLE, "Q1.Reports (1)");
  }

  /**
   * A folder whose name escapes an upper-case letter ({@code %C3%89t%C3%A9})
   * is added URL-decoded then lower-cased ({@code été}), so the copy counter
   * probes that name: the destination holding {@code été} and
   * {@code été (1)}, the copy is added as {@code été (2)}.
   * Mutant: the probe lower-cases before decoding, finds {@code Été}, which
   * no node holds, and adds {@code été} again.
   *
   * @throws Exception never
   */
  @Test
  public void anEscapedUpperCaseFolderNameIsProbedAsItIsAdded() throws Exception {
    Session systemSession = mock(Session.class);
    NodeImpl sourceNode = mock(NodeImpl.class);
    NodeImpl sourceParent = mock(NodeImpl.class);
    NodeImpl destinationNode = mock(NodeImpl.class);
    NodeImpl copyNode = mock(NodeImpl.class);
    Property property = mock(Property.class);
    NodeType nodeType = mock(NodeType.class);
    NodeIterator noChildren = mock(NodeIterator.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID))
                      .thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(sourceNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "2")).thenReturn(destinationNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    when(sourceNode.getName()).thenReturn("%C3%89t%C3%A9");
    when(sourceNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    when(sourceNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(property);
    when(property.getString()).thenReturn("Été");
    when(sourceNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FOLDER);
    when(sourceNode.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(sourceNode.getParent()).thenReturn(sourceParent);
    when(sourceParent.getIdentifier()).thenReturn("10");
    when(destinationNode.getIdentifier()).thenReturn("2");
    when(sourceNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/%C3%89t%C3%A9");
    when(sourceParent.getPath()).thenReturn("/Groups/spaces/legal/Documents");
    when(destinationNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Archive");
    when(destinationNode.hasNode("été")).thenReturn(true);
    when(destinationNode.hasNode("été (1)")).thenReturn(true);
    when(destinationNode.addNode(anyString(), anyString())).thenReturn(copyNode);
    when(sourceNode.getNodes()).thenReturn(noChildren);

    jcrDocumentFileStorage.copyDocument("1", "2", userID);

    verify(destinationNode).addNode("été (2)", NodeTypeConstants.NT_FOLDER);
    verify(copyNode).setProperty(NodeTypeConstants.EXO_TITLE, "Été (2)");
  }

  /**
   * A file copied into another folder keeps its name and title when that
   * folder holds only its lower-cased name: a file copied out of place is
   * added under its name as it is, so the lower-cased one is no clash.
   * Mutant: every copy probed lower-cased.
   *
   * @throws Exception never
   */
  @Test
  public void aFileCopiedNextToItsLowerCasedNameKeepsItsName() throws Exception {
    Session systemSession = mock(Session.class);
    NodeImpl sourceNode = mock(NodeImpl.class);
    NodeImpl sourceParent = mock(NodeImpl.class);
    NodeImpl destinationNode = mock(NodeImpl.class);
    NodeImpl copyNode = mock(NodeImpl.class);
    Property property = mock(Property.class);
    NodeType nodeType = mock(NodeType.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    org.exoplatform.services.security.Identity userID = new org.exoplatform.services.security.Identity("username");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, userID))
                      .thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(sourceNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "2")).thenReturn(destinationNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any(Node.class))).thenCallRealMethod();

    when(sourceNode.getName()).thenReturn("Report.docx");
    when(sourceNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    when(sourceNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(property);
    when(property.getString()).thenReturn("Report.docx");
    when(sourceNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(sourceNode.getParent()).thenReturn(sourceParent);
    when(sourceParent.getIdentifier()).thenReturn("10");
    when(destinationNode.getIdentifier()).thenReturn("2");
    when(sourceNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Report.docx");
    when(sourceParent.getPath()).thenReturn("/Groups/spaces/legal/Documents");
    when(destinationNode.getPath()).thenReturn("/Groups/spaces/legal/Documents/Archive");
    when(destinationNode.hasNode("report.docx")).thenReturn(true);
    when(destinationNode.hasNode("Report.docx")).thenReturn(false);
    when(destinationNode.addNode(anyString(), anyString())).thenReturn(copyNode);

    jcrDocumentFileStorage.copyDocument("1", "2", userID);

    verify(destinationNode).addNode("Report.docx", NodeTypeConstants.NT_FILE);
    verify(copyNode).setProperty(NodeTypeConstants.EXO_TITLE, "Report.docx");
  }

  @Test
  public void getFolderChildNodes() throws Exception {
    Node parentNode = mock(Node.class);
    Session userSession = mock(Session.class);
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Identity ownerIdentity = mock(Identity.class);
    when(identity.getUserId()).thenReturn("user");
    DocumentFolderFilter filter = new DocumentFolderFilter("12e2", null, 1L, "");

    // mock session
    SessionProvider sessionProvider = mock(SessionProvider.class);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
                                    manageableRepository)).thenReturn(userSession);

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, filter.getParentFolderId())).thenReturn(parentNode);
    when(parentNode.getName()).thenReturn("documents");
    when(parentNode.getNode(filter.getFolderPath())).thenReturn(parentNode);
    filter.setSortField(DocumentSortField.MODIFIED_DATE);
    filter.setAscending(true);
    filter.setIncludeHiddenFiles(false);
    when(parentNode.getPath()).thenReturn("/documents/path");

    // mock the query creation and execution
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    QueryImpl jcrQuery = mock(QueryImpl.class);
    NodeIterator nodeIterator = mock(NodeIterator.class);
    QueryResult queryResult = mock(QueryResult.class);
    when(userSession.getWorkspace()).thenReturn(workspace);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    when(queryManager.createQuery(anyString(), anyString())).thenReturn(jcrQuery);
    when(jcrQuery.execute()).thenReturn(queryResult);
    when(queryResult.getNodes()).thenReturn(nodeIterator);

    // mock toNodes method
    FileNode file = new FileNode();
    file.setName("file1");
    FolderNode folder1 = new FolderNode();
    folder1.setName("folder1");
    FolderNode folder2 = new FolderNode();
    folder2.setName("folder2");
    FolderNode folderWithNumericName = new FolderNode();
    folderWithNumericName.setName("15");
    FolderNode folderWithSpecificName = new FolderNode();
    folderWithSpecificName.setName("15f");
    FolderNode folderWithSpecificName1 = new FolderNode();
    folderWithSpecificName1.setName("16L");
    NodeImpl fileNode = mock(NodeImpl.class);
    NodeImpl folderNode1 = mock(NodeImpl.class);
    NodeImpl folderNode2 = mock(NodeImpl.class);
    NodeImpl folderNode3 = mock(NodeImpl.class);
    NodeImpl folderNode4 = mock(NodeImpl.class);
    NodeImpl folderNode5 = mock(NodeImpl.class);
    when(fileNode.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    AccessControlList accessControlList = mock(AccessControlList.class);
    when(accessControlList.getPermissionEntries()).thenReturn(new ArrayList<>());
    when(((ExtendedNode)folderNode1).getACL()).thenReturn(accessControlList);
    when(((ExtendedNode)folderNode2).getACL()).thenReturn(accessControlList);
    when(((ExtendedNode)folderNode3).getACL()).thenReturn(accessControlList);
    when(((ExtendedNode)folderNode4).getACL()).thenReturn(accessControlList);
    when(((ExtendedNode)folderNode5).getACL()).thenReturn(accessControlList);
    when(folderNode1.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folderNode2.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folderNode3.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folderNode4.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folderNode5.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);

    when(nodeIterator.nextNode()).thenReturn(folderNode2, folderNode1);
    when(nodeIterator.hasNext()).thenReturn(true, true, false);

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.computeDocumentAcl(any(), any(), any(), any(), any())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFolderNode(identityManager, identity, folderNode1, "", spaceService)).thenReturn(folder1);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFolderNode(identityManager, identity, folderNode2, "", spaceService)).thenReturn(folder2);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFolderNode(identityManager, identity, folderNode3, "", spaceService)).thenReturn(folderWithNumericName);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFolderNode(identityManager, identity, folderNode4, "", spaceService)).thenReturn(folderWithSpecificName);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFolderNode(identityManager, identity, folderNode5, "", spaceService)).thenReturn(folderWithSpecificName1);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(identityManager, identity, fileNode, "", spaceService)).thenReturn(file);

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toNodesInRowOrder(eq(identityManager),
                                                                     eq(userSession),
                                                                     any(NodeIterator.class),
                                                                     eq(identity),
                                                                     eq(spaceService),
                                                                     eq(false),
                                                                     any()))
                      .thenCallRealMethod();



    List<AbstractNode> nodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 2);
    assertEquals(2, nodes.size());
    when(nodeIterator.hasNext()).thenReturn(true, false);
    when(nodeIterator.nextNode()).thenReturn(folderNode2);
    // the folder holds one child: a page starting past it is empty
    nodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 2, 4);
    assertEquals(0, nodes.size());

    // case of folderNodeId empty
    filter.setParentFolderId(null);
    when(identityManager.getIdentity(String.valueOf(filter.getOwnerId()))).thenReturn(ownerIdentity);
    NodeImpl parentNodeImp = mock(NodeImpl.class);
    when(parentNodeImp.getName()).thenReturn("documents");
    when(parentNodeImp.getNode(filter.getFolderPath())).thenReturn(parentNodeImp);
    when(parentNodeImp.getPath()).thenReturn("/documents/path");
    when(parentNodeImp.getIdentifier()).thenReturn("parentNodeIdentifier");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenReturn(parentNodeImp);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       ownerIdentity,
                                                                       userSession))
                      .thenReturn(parentNodeImp); 
    NodeIterator nodeIterator1 = mock(NodeIterator.class);
    when(queryResult.getNodes()).thenReturn(nodeIterator1);
    when(nodeIterator1.hasNext()).thenReturn(true, true, false);
    when(nodeIterator1.nextNode()).thenReturn(folderNode2, folderNode1);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toNodesInRowOrder(eq(identityManager),
                                                                     eq(userSession),
                                                                     any(NodeIterator.class),
                                                                     eq(identity),
                                                                     eq(spaceService),
                                                                     eq(false),
                                                                     any()))
                      .thenCallRealMethod();
    List<AbstractNode> nodes1 = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 2);
    assertEquals(2, nodes1.size());
    when(nodeIterator1.hasNext()).thenReturn(true, false);
    when(nodeIterator1.nextNode()).thenReturn(folderNode2);
    nodes1 = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 2, 4);
    assertEquals(0, nodes1.size());

    // case folder with specific name
    NodeIterator nodeIterator2 = mock(NodeIterator.class);
    when(queryResult.getNodes()).thenReturn(nodeIterator2);
    when(nodeIterator2.hasNext()).thenReturn(true, true, true,false);
    when(nodeIterator2.nextNode()).thenReturn(folderNode3, folderNode4, folderNode5);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toNodesInRowOrder(eq(identityManager),
                                                                     eq(userSession),
                                                                     any(NodeIterator.class),
                                                                     eq(identity),
                                                                     eq(spaceService),
                                                                     eq(false),
                                                                     any()))
                      .thenCallRealMethod();

    //assert NumberFormatException when try to parse specific folder name
    String folderName = folderWithSpecificName.getName();
    Assert.assertThrows(NumberFormatException.class, () -> Integer.parseInt(folderName));

    List<AbstractNode> nodes2 = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 3);

    //assert that the method return the correct result and dosen't throw any exception
    assertEquals(3, nodes2.size());
    assertEquals("15", nodes2.get(0).getName());
    assertEquals("15f", nodes2.get(1).getName());
    assertEquals("16L", nodes2.get(2).getName());

    // case filter with query
    filter.setQuery("docum");
    when(userSession.getWorkspace()).thenReturn(workspace);
    when(workspace.getName()).thenReturn("collaboration");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getSortField(filter, false)).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getSortDirection(filter)).thenCallRealMethod();
    jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 0);
    verify(documentSearchServiceConnector,
           times(1)).search(identity,
                            "collaboration",
                            List.of("/documents/path"),
                            List.of(),
                            filter,
                            0,
                            0,
                            "lastUpdatedDate",
                            "ASC");
    // the results are converted in one listing, which decides each space's access management once
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.toSearchedFileNodes(any(), any(), eq(identity), any(), any()));

  }

  @Test
  public void searchCoversTheFilesAndTheFoldersTheShortcutsUnderTheSearchedFolderPointTo() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    Session userSession = mock(Session.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(userSession);

    String sharedFolderPath = "/Users/b___/bob/Private/Documents/Shared";
    Node sharedFolder = mock(Node.class);
    when(sharedFolder.getPath()).thenReturn(sharedFolderPath);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, "sharedFolderId")).thenReturn(sharedFolder);

    Node sharedFile = mock(Node.class);
    when(sharedFile.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(sharedFile.getPath()).thenReturn("/Users/a___/alice/Private/Documents/TEST.docx");
    Node sharedSubFolder = mock(Node.class);
    when(sharedSubFolder.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(sharedSubFolder.getPath()).thenReturn("/Users/a___/alice/Private/Documents/Reports");
    Node otherTypeTarget = mock(Node.class);
    when(otherTypeTarget.getPath()).thenReturn("/Users/a___/alice/Private/Documents/other");
    NodeIterator symlinks = mock(NodeIterator.class);
    Node fileLink = mockSymlinkTo(userSession, "fileId", sharedFile);
    Node folderLink = mockSymlinkTo(userSession, "folderId", sharedSubFolder);
    Node unreadableLink = mockSymlinkTo(userSession, "unreadableId", null);
    Node otherTypeLink = mockSymlinkTo(userSession, "otherTypeId", otherTypeTarget);
    Node secondFileLink = mockSymlinkTo(userSession, "fileId", sharedFile);
    when(symlinks.hasNext()).thenReturn(true, true, true, true, true, false);
    when(symlinks.nextNode()).thenReturn(fileLink, folderLink, unreadableLink, otherTypeLink, secondFileLink);
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    QueryImpl symlinksQuery = mock(QueryImpl.class);
    QueryResult symlinksResult = mock(QueryResult.class);
    when(userSession.getWorkspace()).thenReturn(workspace);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    when(queryManager.createQuery("SELECT * FROM exo:symlink WHERE jcr:path LIKE '" + sharedFolderPath + "/%'",
                                  Query.SQL)).thenReturn(symlinksQuery);
    when(symlinksQuery.execute()).thenReturn(symlinksResult);
    when(symlinksResult.getNodes()).thenReturn(symlinks);

    DocumentTimelineFilter filter = new DocumentTimelineFilter();
    filter.setQuery("hello");
    filter.setParentFolderId("sharedFolderId");
    jcrDocumentFileStorage.search(filter, identity, 0, 10);

    verify(documentSearchServiceConnector).search(identity,
                                                  "collaboration",
                                                  List.of(sharedFolderPath, "/Users/a___/alice/Private/Documents/Reports"),
                                                  List.of("/Users/a___/alice/Private/Documents/TEST.docx"),
                                                  filter,
                                                  0,
                                                  10,
                                                  "_score",
                                                  "DESC");
  }

  @Test
  public void searchOfTheWholeRepositoryWalksNoShortcut() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    Session userSession = mock(Session.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(userSession);
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    when(userSession.getWorkspace()).thenReturn(workspace);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    // a walk, were one made, finds no shortcut: the test fails on the walk itself
    QueryImpl symlinksQuery = mock(QueryImpl.class);
    QueryResult noSymlinkResult = mock(QueryResult.class);
    when(queryManager.createQuery(anyString(), anyString())).thenReturn(symlinksQuery);
    when(symlinksQuery.execute()).thenReturn(noSymlinkResult);
    when(noSymlinkResult.getNodes()).thenReturn(mock(NodeIterator.class));

    DocumentTimelineFilter filter = new DocumentTimelineFilter();
    filter.setQuery("hello");
    jcrDocumentFileStorage.search(filter, identity, 0, 10);

    verify(queryManager, never()).createQuery(anyString(), anyString());
    verify(documentSearchServiceConnector).search(identity,
                                                  "collaboration",
                                                  List.of("/"),
                                                  List.of(),
                                                  filter,
                                                  0,
                                                  10,
                                                  "_score",
                                                  "DESC");
  }

  /**
   * The Documents app's timeline view searches the owner's drive when a query
   * is typed: the file a shortcut of that drive points to, which stays in its
   * owner's drive, is searched too.
   */
  @Test
  public void aTimelineSearchCoversTheFilesTheShortcutsOfTheOwnersDrivePointTo() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identity.getUserId()).thenReturn("bob");
    org.exoplatform.social.core.identity.model.Identity ownerIdentity =
                                                                    mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(sessionProvider);
    String drivePath = "/Users/b___/bob/Private";
    Node driveRoot = mock(Node.class);
    Session userSession = mock(Session.class);
    when(driveRoot.getPath()).thenReturn(drivePath);
    when(driveRoot.getSession()).thenReturn(userSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "bob",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenReturn(driveRoot);
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    when(userSession.getWorkspace()).thenReturn(workspace);
    when(workspace.getName()).thenReturn("collaboration");
    when(workspace.getQueryManager()).thenReturn(queryManager);

    Node sharedFile = mock(Node.class);
    when(sharedFile.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(sharedFile.getPath()).thenReturn("/Users/a___/alice/Private/Documents/TEST.docx");
    Node fileLink = mockSymlinkTo(userSession, "fileId", sharedFile);
    NodeIterator symlinks = mock(NodeIterator.class);
    when(symlinks.hasNext()).thenReturn(true, false);
    when(symlinks.nextNode()).thenReturn(fileLink);
    QueryImpl symlinksQuery = mock(QueryImpl.class);
    QueryResult symlinksResult = mock(QueryResult.class);
    when(queryManager.createQuery("SELECT * FROM exo:symlink WHERE jcr:path LIKE '" + drivePath + "/%'",
                                  Query.SQL)).thenReturn(symlinksQuery);
    when(symlinksQuery.execute()).thenReturn(symlinksResult);
    when(symlinksResult.getNodes()).thenReturn(symlinks);

    DocumentTimelineFilter filter = new DocumentTimelineFilter();
    filter.setOwnerId(1L);
    filter.setQuery("TEST");
    jcrDocumentFileStorage.getFilesTimeline(filter, identity, 0, 10);

    verify(documentSearchServiceConnector).search(eq(identity),
                                                  eq("collaboration"),
                                                  eq(List.of(drivePath)),
                                                  eq(List.of("/Users/a___/alice/Private/Documents/TEST.docx")),
                                                  eq(filter),
                                                  eq(0),
                                                  eq(10),
                                                  nullable(String.class),
                                                  nullable(String.class));
  }

  /**
   * The shortcut a drive holds to a file in the trash is not followed into the
   * trash by the timeline search, but for a platform administrator, who reads
   * the trash. Out of the trash, the file is searched again.
   */
  @Test
  public void aTimelineSearchDoesNotFollowAShortcutToATrashedFileForAnyoneButAnAdministrator() throws Exception {
    org.exoplatform.social.core.identity.model.Identity ownerIdentity =
                                                                    mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    String drivePath = "/Users/b___/bob/Private";
    String filePath = "/Users/a___/alice/Private/Documents/TEST.docx";
    Node driveRoot = mock(Node.class);
    Session userSession = mock(Session.class);
    when(driveRoot.getPath()).thenReturn(drivePath);
    when(driveRoot.getSession()).thenReturn(userSession);
    for (org.exoplatform.services.security.Identity user : List.of(SHAREE, ADMINISTRATOR)) {
      SessionProvider sessionProvider = mock(SessionProvider.class);
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, user)).thenReturn(sessionProvider);
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                         nodeHierarchyCreator,
                                                                         user.getUserId(),
                                                                         ownerIdentity,
                                                                         sessionProvider))
                        .thenReturn(driveRoot);
    }
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    when(userSession.getWorkspace()).thenReturn(workspace);
    when(workspace.getName()).thenReturn("collaboration");
    when(workspace.getQueryManager()).thenReturn(queryManager);

    Node sharedFile = mock(Node.class);
    when(sharedFile.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(sharedFile.getPath()).thenReturn(filePath);
    Node fileLink = mockSymlinkTo(userSession, "fileId", sharedFile);
    NodeIterator symlinks = mock(NodeIterator.class);
    when(symlinks.nextNode()).thenReturn(fileLink);
    QueryImpl symlinksQuery = mock(QueryImpl.class);
    QueryResult symlinksResult = mock(QueryResult.class);
    when(queryManager.createQuery("SELECT * FROM exo:symlink WHERE jcr:path LIKE '" + drivePath + "/%'",
                                  Query.SQL)).thenReturn(symlinksQuery);
    when(symlinksQuery.execute()).thenReturn(symlinksResult);
    when(symlinksResult.getNodes()).thenReturn(symlinks);
    DocumentTimelineFilter filter = new DocumentTimelineFilter();
    filter.setOwnerId(1L);
    filter.setQuery("TEST");

    when(trashStorage.isInTrash(sharedFile)).thenReturn(true);
    when(symlinks.hasNext()).thenReturn(true, false);
    jcrDocumentFileStorage.getFilesTimeline(filter, SHAREE, 0, 10);
    verify(documentSearchServiceConnector).search(eq(SHAREE),
                                                  eq("collaboration"),
                                                  eq(List.of(drivePath)),
                                                  eq(List.of()),
                                                  eq(filter),
                                                  eq(0),
                                                  eq(10),
                                                  nullable(String.class),
                                                  nullable(String.class));

    when(symlinks.hasNext()).thenReturn(true, false);
    jcrDocumentFileStorage.getFilesTimeline(filter, ADMINISTRATOR, 0, 10);
    verify(documentSearchServiceConnector).search(eq(ADMINISTRATOR),
                                                  eq("collaboration"),
                                                  eq(List.of(drivePath)),
                                                  eq(List.of(filePath)),
                                                  eq(filter),
                                                  eq(0),
                                                  eq(10),
                                                  nullable(String.class),
                                                  nullable(String.class));

    when(trashStorage.isInTrash(sharedFile)).thenReturn(false);
    when(symlinks.hasNext()).thenReturn(true, false);
    jcrDocumentFileStorage.getFilesTimeline(filter, SHAREE, 0, 10);
    verify(documentSearchServiceConnector).search(eq(SHAREE),
                                                  eq("collaboration"),
                                                  eq(List.of(drivePath)),
                                                  eq(List.of(filePath)),
                                                  eq(filter),
                                                  eq(0),
                                                  eq(10),
                                                  nullable(String.class),
                                                  nullable(String.class));
  }

  /**
   * Runs the statement through the repository's own SQL parser: a quote in the
   * searched folder's path that is not doubled ends the string literal, and the
   * parser refuses the whole statement.
   */
  @Test
  public void theShortcutStatementParsesWhateverQuoteTheSearchedFolderPathHolds() throws Exception {
    String statement = JCRDocumentFileStorage.getSymlinksUnderPathStatement("/Users/b___/bob/Private/Bob's docs");

    JCRSQLQueryBuilder.createQuery(statement, new LocationFactory(new NamespaceRegistryImpl()), new DefaultQueryNodeFactory());
    assertEquals("SELECT * FROM exo:symlink WHERE jcr:path LIKE '/Users/b___/bob/Private/Bob''s docs/%'", statement);
  }

  private Node mockSymlinkTo(Session session, String targetId, Node target) throws RepositoryException {
    Node symlink = mock(Node.class);
    Property targetIdProperty = mock(Property.class);
    when(targetIdProperty.getString()).thenReturn(targetId);
    when(symlink.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(targetIdProperty);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, targetId)).thenReturn(target);
    return symlink;
  }

  @Test
  public void createShortcut() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session userSession = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService,identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(userSession);
    // The destination must be a folder; the link's list is written through a system session
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any())).thenCallRealMethod();
    SessionProvider systemProvider = mock(SessionProvider.class);
    ExtendedSession systemSession = mock(ExtendedSession.class);
    ExtendedNode systemLink = mock(ExtendedNode.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemProvider);
    when(systemProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    when(systemSession.getNodeByIdentifier(any())).thenReturn(systemLink);
    when(systemLink.getSession()).thenReturn(systemSession);
    Throwable exception =
            assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.createShortcut(null, null, "user", null));
    assertEquals("Error while creating a shortcut for document's id " + null + " to destination path" + null, exception.getMessage());

    Node rootNode = mock(Node.class);
    ExtendedNode currentNode = Mockito.mock(ExtendedNode.class);
    ExtendedNode linkNode = mock(ExtendedNode.class);
    Property property = mock(Property.class);
    NodeType nodeType =  mock(NodeType.class);
    AccessControlList acl = new AccessControlList();
    acl.setOwner("test_root");

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, "11111111")).thenReturn(currentNode);
    when((Node) userSession.getItem("/Groups/spaces/test/Documents/test")).thenReturn(rootNode);
    withPrimaryType(rootNode, NodeTypeConstants.NT_FOLDER);

    when(currentNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(false);
    when(currentNode.getName()).thenReturn("test");
    when(rootNode.hasNode("test")).thenReturn(false);
    when(rootNode.addNode("test", NodeTypeConstants.EXO_SYMLINK)).thenReturn(linkNode);
    when(rootNode.getNode("test")).thenReturn(linkNode);
    when(linkNode.canAddMixin("exo:sortable")).thenReturn(true);
    when(currentNode.hasProperty("exo:title")).thenReturn(true);
    when(currentNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(property);
    when(property.getString()).thenReturn("test");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getMimeType(currentNode)).thenReturn("testMimeType");
    when(currentNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(currentNode.getACL()).thenReturn(acl);
    when(nodeType.getName()).thenReturn("nt:file");
    when(((ExtendedNode) currentNode).getIdentifier()).thenReturn("123");
    when(linkNode.canAddMixin(NodeTypeConstants.EXO_PRIVILEGEABLE)).thenReturn(true);
    when(linkNode.getIdentifier()).thenReturn("linkId");

    jcrDocumentFileStorage.createShortcut("11111111", "/Groups/spaces/test/Documents/test", "user", null);
    verify(sessionProvider, times(2)).close();
    when(rootNode.hasNode("test")).thenReturn(true);
    when(rootNode.addNode("test", NodeTypeConstants.EXO_SYMLINK)).thenReturn(currentNode);
    when(currentNode.getPath()).thenReturn("/Groups/spaces/test/Documents/test[1]");
    jcrDocumentFileStorage.createShortcut("11111111", "/Groups/spaces/test/Documents/test", "user", "keepBoth");
    verify(sessionProvider, times(3)).close();
  }

  @Test
  public void getFileVersions() throws RepositoryException {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService,identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    Node node = mock(Node.class);
    Version baseVersion = mock(Version.class);
    when(node.getBaseVersion()).thenReturn(baseVersion);
    when(baseVersion.getName()).thenReturn("2");
    when(node.getUUID()).thenReturn("123");
    when(session.getNodeByUUID("123")).thenReturn(node);
    VersionHistory versionHistory = mock(VersionHistory.class);
    when(node.getVersionHistory()).thenReturn(versionHistory);
    Version rootVersion = mock(Version.class);
    when(versionHistory.getRootVersion()).thenReturn(rootVersion);
    VersionIterator versionIterator = mock(VersionIterator.class);
    when(versionHistory.getAllVersions()).thenReturn(versionIterator);
    when(versionIterator.hasNext()).thenReturn(true,false);
    Version version = mock(Version.class);
    when(versionHistory.getVersionLabels(version)).thenReturn(new String[]{"1@label"});
    when(version.getName()).thenReturn("1");
    when(version.getUUID()).thenReturn("111");
    when(versionIterator.nextVersion()).thenReturn(version);
    when(rootVersion.getUUID()).thenReturn("333");
    when(version.getUUID()).thenReturn("222");
    Value titleValue = mock(Value.class);
    Value ownerValue = mock(Value.class);
    Property titleProperty = mock(Property.class);
    Property ownerProperty = mock(Property.class);

    when(node.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(titleProperty);
    when(titleProperty.getValue()).thenReturn(titleValue);
    when(titleValue.getString()).thenReturn("test.docx");

    Node frozenNode = mock(Node.class);

    when(frozenNode.getProperty(NodeTypeConstants.EXO_LAST_MODIFIER)).thenReturn(ownerProperty);
    when(ownerProperty.getValue()).thenReturn(ownerValue);
    when(ownerValue.getString()).thenReturn("user");

    Profile profile = new Profile();
    profile.setProperty("firstName", "user");
    profile.setProperty("lastName", "user");
    Identity identity1 = mock(Identity.class);
    when(identityManager.getOrCreateIdentity(OrganizationIdentityProvider.NAME, "user")).thenReturn(identity1);
    when(identity1.getProfile()).thenReturn(profile);

    when(version.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozenNode);
    when(frozenNode.getUUID()).thenReturn("666");
    when(version.getCreated()).thenReturn(Calendar.getInstance());

    List<FileVersion> versions = jcrDocumentFileStorage.getFileVersions("123", "user");
    assertNotNull(versions);
    assertEquals(1, versions.size());
  }

  @Test
  public void updateVersionSummary() throws RepositoryException {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService,identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);

    Node node = mock(Node.class);
    when(node.getUUID()).thenReturn("123");
    when(session.getNodeByUUID("123")).thenReturn(node);
    Version version = mock(Version.class);
    when(session.getNodeByUUID("333")).thenReturn(version);
    Node frozen = mock(Node.class);
    when(version.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozen);
    when(frozen.hasProperty("eoo:commentId")).thenReturn(true);
    Property property = mock(Property.class);
    when(frozen.getProperty("eoo:commentId")).thenReturn(property);
    when(property.getString()).thenReturn("comment1");

    ExoSocialActivity activity = mock(ExoSocialActivity.class);
    when(activityManager.getActivity("comment1")).thenReturn(activity);
    doNothing().when(activityManager).updateActivity(activity);

    String[] oldLabels = {"1@test", "1:test2"};
    when(version.getName()).thenReturn("1");
    VersionHistory versionHistory = mock(VersionHistory.class);
    when(node.getVersionHistory()).thenReturn(versionHistory);
    doNothing().when(versionHistory).removeVersionLabel(anyString());
    doNothing().when(versionHistory).addVersionLabel(anyString(),anyString(),anyBoolean());
    when(versionHistory.getVersionLabels(version)).thenReturn(oldLabels);
    jcrDocumentFileStorage.updateVersionSummary("123", "333", "summary", "user");
    verify(session, times(1)).save();
  }

  @Test
  public void restoreVersion() throws RepositoryException {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService,identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);

    Version version = mock(Version.class);
    Node frozen = mock(Node.class);
    Node node = mock(Node.class);
    when(session.getNodeByUUID("123")).thenReturn(version);
    when(version.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozen);
    when(frozen.hasProperty(NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn(true);
    when(Utils.getStringProperty(frozen, NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn("111");
    when(session.getNodeByUUID("111")).thenReturn(node);
    when(node.isCheckedOut()).thenReturn(false);
    doNothing().when(node).checkout();
    doNothing().when(node).restore(version, true);
    when(node.isNodeType(NodeTypeConstants.EXO_MODIFY)).thenReturn(true);
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    this.jcrDocumentFileStorage.restoreVersion("123", "user", false);
    verify(node, times(1)).restore(version, true);
    verify(node, times(1)).checkin();
    verify(guard, never()).getAccessList(any());
    verify(guard, never()).restoreAccessList(any(), any());
    // the user's session is not left open: mutant, the provider not closed
    verify(sessionProvider).close();
  }

  @Test
  public void getDocumentSpace() throws RepositoryException {
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = new RepositoryEntry();
    repositoryEntry.setName("repository");
    repositoryEntry.setDefaultWorkspaceName("collaboration");
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    SessionImpl systemSession = mock(SessionImpl.class);
    SessionProvider systemSessionProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionProvider);
    when(systemSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    Node node = mock(Node.class);
    when(systemSession.getNodeByIdentifier("123")).thenReturn(node);
    when(systemSession.getNodeByIdentifier("missing")).thenThrow(new ItemNotFoundException("missing"));
    Space space = new Space();
    space.setId(7L);
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    when(guard.getDocumentSpace(node)).thenReturn(space);

    assertSame(space, this.jcrDocumentFileStorage.getDocumentSpace("123"));
    assertNull(this.jcrDocumentFileStorage.getDocumentSpace("missing"));
    verify(systemSessionProvider, times(2)).close();

    // a version resolves through its frozen node, which the guard maps to its document
    Node version = mock(Node.class);
    Node frozenNode = mock(Node.class);
    when(systemSession.getNodeByIdentifier("version-id")).thenReturn(version);
    when(version.isNodeType(NodeTypeConstants.NT_VERSION)).thenReturn(true);
    when(version.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozenNode);
    when(guard.getDocumentSpace(frozenNode)).thenReturn(space);
    assertSame(space, this.jcrDocumentFileStorage.getDocumentSpace("version-id"));

    // a read that fails for another reason is no "no space": the caller fails closed
    when(systemSession.getNodeByIdentifier("unreadable")).thenThrow(new RepositoryException("unreadable"));
    assertThrows(IllegalStateException.class, () -> this.jcrDocumentFileStorage.getDocumentSpace("unreadable"));

    when(guard.getDocumentSpace(node)).thenThrow(new RepositoryException("unreadable"));
    assertThrows(IllegalStateException.class, () -> this.jcrDocumentFileStorage.getDocumentSpace("123"));
  }

  /**
   * With no user acting, the documents an activity names are decided through a
   * system session, by identifier and by path, as the guard decides a node's
   * space, each space's settings once per call; a node that does not exist, or
   * that no space keeping its documents inside holds, is left out, and a
   * repository failure, by identifier or by path, fails the call (eXip
   * 7.3.0.51, row #11). Mutants: a missing node failing the call, the paths
   * left out, a decision map per node, the reference's identifier instead of
   * the guard's, a path's failure answered as a missing path, an engine's or
   * the space store's runtime failure escaping the call's failure.
   */
  @Test
  @SuppressWarnings({ "unchecked", "rawtypes" })
  public void getKeptInsideDocuments() throws RepositoryException {
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = new RepositoryEntry();
    repositoryEntry.setName("repository");
    repositoryEntry.setDefaultWorkspaceName("collaboration");
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    SessionImpl systemSession = mock(SessionImpl.class);
    SessionProvider systemSessionProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionProvider);
    when(systemSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    Node shortcut = mock(Node.class);
    Node free = mock(Node.class);
    NodeImpl file = mock(NodeImpl.class);
    when(file.isNode()).thenReturn(true);
    when(systemSession.getNodeByIdentifier("shortcut")).thenReturn(shortcut);
    when(systemSession.getNodeByIdentifier("free")).thenReturn(free);
    when(systemSession.getNodeByIdentifier("missing")).thenThrow(new ItemNotFoundException("missing"));
    when(systemSession.getItem("/Groups/spaces/team/Documents/a.pdf")).thenReturn(file);
    when(systemSession.getItem("/Groups/spaces/team/Documents/gone.pdf")).thenThrow(new PathNotFoundException("gone"));
    Space space = new Space();
    space.setId(7L);
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    when(guard.getKeptInsideSpace(eq(shortcut), any())).thenReturn(space);
    when(guard.getKeptInsideSpace(eq(file), any())).thenReturn(space);
    when(guard.getDocumentIdentifier(shortcut)).thenReturn("target");
    when(guard.getDocumentIdentifier(file)).thenReturn("file-id");

    List<KeptInsideDocument> documents =
                                       this.jcrDocumentFileStorage.getKeptInsideDocuments(List.of("shortcut", "free", "missing"),
                                                                                          List.of("/Groups/spaces/team/Documents/a.pdf",
                                                                                                  "/Groups/spaces/team/Documents/gone.pdf"),
                                                                                          null);

    assertEquals(List.of(new KeptInsideDocument("shortcut", "target", 7L),
                         new KeptInsideDocument("/Groups/spaces/team/Documents/a.pdf", "file-id", 7L)),
                 documents);
    ArgumentCaptor<Map<Long, Boolean>> decided = (ArgumentCaptor) ArgumentCaptor.forClass(Map.class);
    verify(guard, times(3)).getKeptInsideSpace(any(), decided.capture());
    assertSame(decided.getAllValues().get(0), decided.getAllValues().get(1));
    assertSame(decided.getAllValues().get(0), decided.getAllValues().get(2));
    verify(systemSessionProvider).close();

    when(systemSession.getNodeByIdentifier("unreadable")).thenThrow(new RepositoryException("unreadable"));
    assertThrows(IllegalStateException.class,
                 () -> this.jcrDocumentFileStorage.getKeptInsideDocuments(List.of("unreadable"), List.of(), null));
    when(guard.getKeptInsideSpace(eq(file), any())).thenThrow(new RepositoryException("unreadable"));
    assertThrows(IllegalStateException.class,
                 () -> this.jcrDocumentFileStorage.getKeptInsideDocuments(List.of(),
                                                                          List.of("/Groups/spaces/team/Documents/a.pdf"),
                                                                          null));
    when(systemSession.getItem("/Groups/spaces/team/Documents/broken.pdf")).thenThrow(new RepositoryException("broken"));
    assertThrows(IllegalStateException.class,
                 () -> this.jcrDocumentFileStorage.getKeptInsideDocuments(List.of(),
                                                                          List.of("/Groups/spaces/team/Documents/broken.pdf"),
                                                                          null));
    // as the engine parses a same-name index, with Integer#parseInt
    when(systemSession.getItem("/Groups/spaces/team/Documents/a.pdf[x]")).thenThrow(new NumberFormatException("x"));
    assertThrows(IllegalStateException.class,
                 () -> this.jcrDocumentFileStorage.getKeptInsideDocuments(List.of(),
                                                                          List.of("/Groups/spaces/team/Documents/a.pdf[x]"),
                                                                          null));
    // the space store's failure, a runtime one
    when(guard.getKeptInsideSpace(eq(shortcut), any())).thenThrow(new IllegalArgumentException("store"));
    assertThrows(IllegalStateException.class,
                 () -> this.jcrDocumentFileStorage.getKeptInsideDocuments(List.of("shortcut"), List.of(), null));
    verify(systemSessionProvider, times(6)).close();
  }

  /**
   * A version named by its own identifier is decided on its document, through
   * its frozen node, as getDocumentSpace hands a version to the guard, and the
   * entry names the version as the activity does; a history's root version,
   * which versions no content, has no entry and fails nothing (eXip 7.3.0.51,
   * row #11). Mutants: the version node handed to the guard as is, a version
   * not read as its file.
   */
  @Test
  public void getKeptInsideDocumentsDecidesAVersionOnItsDocument() throws RepositoryException {
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = new RepositoryEntry();
    repositoryEntry.setName("repository");
    repositoryEntry.setDefaultWorkspaceName("collaboration");
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    SessionImpl systemSession = mock(SessionImpl.class);
    SessionProvider systemSessionProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionProvider);
    when(systemSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    Node version = mock(Node.class);
    Node frozen = mock(Node.class);
    when(version.isNode()).thenReturn(true);
    when(version.isNodeType(NodeTypeConstants.NT_VERSION)).thenReturn(true);
    when(version.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozen);
    when(frozen.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)).thenReturn(true);
    Property frozenUuid = mock(Property.class);
    when(frozenUuid.getString()).thenReturn("document");
    when(frozen.getProperty(NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn(frozenUuid);
    when(systemSession.getNodeByUUID("document")).thenReturn(mock(Node.class));
    when(systemSession.getNodeByIdentifier("version")).thenReturn(version);
    Node rootVersion = mock(Node.class);
    when(rootVersion.isNode()).thenReturn(true);
    when(rootVersion.isNodeType(NodeTypeConstants.NT_VERSION)).thenReturn(true);
    // as the engine answers a root version, which has no frozen node
    when(rootVersion.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenThrow(new PathNotFoundException("jcr:frozenNode"));
    when(systemSession.getNodeByIdentifier("root")).thenReturn(rootVersion);
    Space space = new Space();
    space.setId(7L);
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    when(guard.getKeptInsideSpace(eq(frozen), any())).thenReturn(space);
    when(guard.getDocumentIdentifier(version)).thenReturn("version");

    assertEquals(List.of(new KeptInsideDocument("version", "version", 7L)),
                 this.jcrDocumentFileStorage.getKeptInsideDocuments(List.of("version", "root"), List.of(), null));
  }

  /**
   * With a user acting, the documents an activity names are read through the
   * user's session: a node the user cannot read, by identifier or by path, is
   * left out as one that does not exist, so a refusal tells the user nothing
   * of it, and the space of a node the user reads, by identifier or by path,
   * is decided on the node the system session reads (eXip 7.3.0.51, row #11).
   * A version, which every session reads, is read when the user reads the file
   * it versions, and a path crossing a property, which the engine tells before
   * any read check, is answered as a missing one. Mutants: the system session
   * reading the nodes, by identifier or by path, a denied node failing the
   * call, the space decided on the user's node or item, a version read
   * whatever the user reads of its file, a path crossing a property failing
   * the call, the user's session left open.
   */
  @Test
  public void getKeptInsideDocumentsReadsTheNodesAsTheUser() throws RepositoryException {
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = new RepositoryEntry();
    repositoryEntry.setName("repository");
    repositoryEntry.setDefaultWorkspaceName("collaboration");
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    SessionImpl systemSession = mock(SessionImpl.class);
    SessionProvider systemSessionProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionProvider);
    when(systemSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionImpl userSession = mock(SessionImpl.class);
    SessionProvider userSessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(userSessionProvider);
    when(userSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(userSession);
    Node readByUser = mock(Node.class);
    Node read = mock(Node.class);
    Node hidden = mock(Node.class);
    NodeImpl hiddenFile = mock(NodeImpl.class);
    when(hiddenFile.isNode()).thenReturn(true);
    String hiddenPath = "/Groups/spaces/secret/Documents/a.pdf";
    String readPath = "/Groups/spaces/team/Documents/b.pdf";
    NodeImpl readFileByUser = mock(NodeImpl.class);
    NodeImpl readFile = mock(NodeImpl.class);
    when(readFile.isNode()).thenReturn(true);
    when(userSession.getItem(readPath)).thenReturn(readFileByUser);
    when(systemSession.getItem(readPath)).thenReturn(readFile);
    when(userSession.getNodeByIdentifier("read")).thenReturn(readByUser);
    when(systemSession.getNodeByIdentifier("read")).thenReturn(read);
    when(userSession.getNodeByIdentifier("hidden")).thenThrow(new AccessDeniedException("hidden"));
    when(systemSession.getNodeByIdentifier("hidden")).thenReturn(hidden);
    when(userSession.getItem(hiddenPath)).thenThrow(new AccessDeniedException("hidden"));
    String crossingPath = hiddenPath + "/jcr:primaryType/a";
    when(userSession.getItem(crossingPath)).thenThrow(new org.exoplatform.services.jcr.datamodel.IllegalPathException("crossing"));
    when(systemSession.getItem(hiddenPath)).thenReturn(hiddenFile);
    Node versionReadByUser = mock(Node.class);
    Node frozenReadByUser = mock(Node.class);
    when(versionReadByUser.isNode()).thenReturn(true);
    when(versionReadByUser.isNodeType(NodeTypeConstants.NT_VERSION)).thenReturn(true);
    when(versionReadByUser.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozenReadByUser);
    when(frozenReadByUser.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)).thenReturn(true);
    Property hiddenUuid = mock(Property.class);
    when(hiddenUuid.getString()).thenReturn("hidden-document");
    when(frozenReadByUser.getProperty(NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn(hiddenUuid);
    when(userSession.getNodeByIdentifier("hidden-version")).thenReturn(versionReadByUser);
    when(userSession.getNodeByUUID("hidden-document")).thenThrow(new AccessDeniedException("hidden-document"));
    Node hiddenVersion = mock(Node.class);
    when(systemSession.getNodeByIdentifier("hidden-version")).thenReturn(hiddenVersion);
    Space space = new Space();
    space.setId(7L);
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    when(guard.getKeptInsideSpace(eq(read), any())).thenReturn(space);
    when(guard.getKeptInsideSpace(eq(hidden), any())).thenReturn(space);
    when(guard.getKeptInsideSpace(eq(hiddenFile), any())).thenReturn(space);
    when(guard.getKeptInsideSpace(eq(readFile), any())).thenReturn(space);
    when(guard.getKeptInsideSpace(eq(hiddenVersion), any())).thenReturn(space);
    when(guard.getDocumentIdentifier(hiddenVersion)).thenReturn("hidden-version");
    when(guard.getDocumentIdentifier(readFile)).thenReturn("read-file");
    when(guard.getDocumentIdentifier(read)).thenReturn("read");
    when(guard.getDocumentIdentifier(hidden)).thenReturn("hidden");
    when(guard.getDocumentIdentifier(hiddenFile)).thenReturn("hidden-file");

    assertEquals(List.of(new KeptInsideDocument("read", "read", 7L), new KeptInsideDocument(readPath, "read-file", 7L)),
                 this.jcrDocumentFileStorage.getKeptInsideDocuments(List.of("read", "hidden", "hidden-version"),
                                                                    List.of(hiddenPath, crossingPath, readPath),
                                                                    aclIdentity));
    verify(userSessionProvider).close();
    verify(systemSessionProvider).close();
  }

  /**
   * A path the user's session does not find as written is resolved as ecms
   * resolves the paths an activity names when it shows or files their
   * documents, through the system session, a shortcut's target included,
   * never through the thread's session provider; the node found is decided as
   * the system session reads it by its identifier, once the user's session
   * reads it: one through a folder shortcut, escaped characters or an escaped
   * quote is refused like the document itself (eXip 7.3.0.51, row #11). A
   * path ecms does not resolve, one that resolves to a property, to a node
   * the user cannot read, to a version of a file the user cannot read, and a
   * path the user's session is denied, which is not resolved again, are
   * answered as missing. Mutants: the path left unresolved; resolved through
   * the user's session; a shortcut's target read through the thread's
   * session provider; a denied path resolved again; the node found decided
   * whatever the user reads of it; ecms' failure to resolve failing the call.
   */
  @Test
  public void getKeptInsideDocumentsResolvesAPathAsEcmsDoes() throws RepositoryException {
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = new RepositoryEntry();
    repositoryEntry.setName("repository");
    repositoryEntry.setDefaultWorkspaceName("collaboration");
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    SessionImpl systemSession = mock(SessionImpl.class);
    SessionProvider systemSessionProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionProvider);
    when(systemSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionImpl userSession = mock(SessionImpl.class);
    SessionProvider userSessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(userSessionProvider);
    when(userSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(userSession);
    String resolvedPath = "/Groups/spaces/team/Documents/Shortcut/a.pdf";
    String crossingPath = "/Groups/spaces/team/Documents/a.pdf/jcr:primaryType/b";
    String unresolvedPath = "/Groups/spaces/team/Documents/gone.pdf";
    String propertyPath = "/Groups/spaces/team/Documents/c.pdf/jcr:content/jcr:data";
    String hiddenPath = "/Groups/spaces/team/Documents/Shortcut/secret.pdf";
    String versionPath = "/jcr:system/jcr:versionStorage/x/1";
    String deniedPath = "/Groups/spaces/secret/Documents/d.pdf";
    for (String path : List.of(resolvedPath, unresolvedPath, propertyPath, hiddenPath, versionPath)) {
      when(userSession.getItem(path)).thenThrow(new PathNotFoundException(path));
    }
    when(userSession.getItem(crossingPath)).thenThrow(new org.exoplatform.services.jcr.datamodel.IllegalPathException("crossing"));
    when(userSession.getItem(deniedPath)).thenThrow(new AccessDeniedException("denied"));
    NodeImpl resolvedBySystem = mock(NodeImpl.class);
    when(resolvedBySystem.isNode()).thenReturn(true);
    when(resolvedBySystem.getIdentifier()).thenReturn("target");
    when(nodeFinder.getItemTarget(systemSession, resolvedPath, false, true)).thenReturn(resolvedBySystem);
    when(nodeFinder.getItemTarget(systemSession, crossingPath, false, true)).thenReturn(resolvedBySystem);
    when(nodeFinder.getItemTarget(systemSession, unresolvedPath, false, true)).thenThrow(new PathNotFoundException("unresolved"));
    when(nodeFinder.getItemTarget(systemSession, propertyPath, false, true)).thenReturn(mock(Property.class));
    NodeImpl hiddenBySystem = mock(NodeImpl.class);
    when(hiddenBySystem.isNode()).thenReturn(true);
    when(hiddenBySystem.getIdentifier()).thenReturn("hidden");
    when(nodeFinder.getItemTarget(systemSession, hiddenPath, false, true)).thenReturn(hiddenBySystem);
    when(userSession.getNodeByIdentifier("hidden")).thenThrow(new AccessDeniedException("hidden"));
    NodeImpl versionBySystem = mock(NodeImpl.class);
    when(versionBySystem.isNode()).thenReturn(true);
    when(versionBySystem.getIdentifier()).thenReturn("hidden-version");
    when(nodeFinder.getItemTarget(systemSession, versionPath, false, true)).thenReturn(versionBySystem);
    Node versionByUser = mock(Node.class);
    when(versionByUser.isNode()).thenReturn(true);
    when(versionByUser.isNodeType(NodeTypeConstants.NT_VERSION)).thenReturn(true);
    Node frozenByUser = mock(Node.class);
    when(versionByUser.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozenByUser);
    when(frozenByUser.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)).thenReturn(true);
    Property hiddenUuid = mock(Property.class);
    when(hiddenUuid.getString()).thenReturn("hidden-document");
    when(frozenByUser.getProperty(NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn(hiddenUuid);
    when(userSession.getNodeByIdentifier("hidden-version")).thenReturn(versionByUser);
    when(userSession.getNodeByUUID("hidden-document")).thenThrow(new AccessDeniedException("hidden-document"));
    Node targetByUser = mock(Node.class);
    when(userSession.getNodeByIdentifier("target")).thenReturn(targetByUser);
    NodeImpl target = mock(NodeImpl.class);
    when(target.isNode()).thenReturn(true);
    when(systemSession.getNodeByIdentifier("target")).thenReturn(target);
    NodeImpl hidden = mock(NodeImpl.class);
    when(hidden.isNode()).thenReturn(true);
    when(systemSession.getNodeByIdentifier("hidden")).thenReturn(hidden);
    Node hiddenVersion = mock(Node.class);
    when(hiddenVersion.isNode()).thenReturn(true);
    when(systemSession.getNodeByIdentifier("hidden-version")).thenReturn(hiddenVersion);
    Space space = new Space();
    space.setId(7L);
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    for (Node node : List.of(target, hidden, hiddenVersion)) {
      when(guard.getKeptInsideSpace(eq(node), any())).thenReturn(space);
    }
    when(guard.getDocumentIdentifier(target)).thenReturn("target");
    when(guard.getDocumentIdentifier(hidden)).thenReturn("hidden");
    when(guard.getDocumentIdentifier(hiddenVersion)).thenReturn("hidden-version");

    assertEquals(List.of(new KeptInsideDocument(resolvedPath, "target", 7L), new KeptInsideDocument(crossingPath, "target", 7L)),
                 this.jcrDocumentFileStorage.getKeptInsideDocuments(List.of(),
                                                                    List.of(resolvedPath,
                                                                            crossingPath,
                                                                            unresolvedPath,
                                                                            propertyPath,
                                                                            hiddenPath,
                                                                            versionPath,
                                                                            deniedPath),
                                                                    aclIdentity));
    verify(nodeFinder, never()).getItemTarget(any(Session.class), eq(deniedPath), anyBoolean(), anyBoolean());
    verify(nodeFinder, never()).getItem(any(Session.class), anyString());
    verify(userSessionProvider).close();
    verify(systemSessionProvider).close();
  }

  /**
   * Through ecms' own NodeFinderImpl and LinkManagerImpl, a path through a
   * folder shortcut is resolved with the shortcut's target read through the
   * thread's system session provider, whatever the thread's user session
   * provider holds: none (a thread no filter set it on) or another user's
   * provider that cannot reach the target. The node found is decided once the
   * user reads it (eXip 7.3.0.51, row #11). Mutant: the shortcut's target read
   * through the thread's user session provider (system flag false), which
   * fails the call with no provider and misses the target with another
   * user's.
   */
  @Test
  public void getKeptInsideDocumentsReadsAShortcutTargetThroughASystemSessionWhateverTheThreadHolds() throws Exception {
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = new RepositoryEntry();
    repositoryEntry.setName("repository");
    repositoryEntry.setDefaultWorkspaceName("collaboration");
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    SessionImpl systemSession = mock(SessionImpl.class);
    when(systemSession.getRepository()).thenReturn(manageableRepository);
    SessionProvider systemSessionProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionProvider);
    when(systemSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionImpl userSession = mock(SessionImpl.class);
    SessionProvider userSessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(userSessionProvider);
    when(userSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(userSession);
    String shortcutPath = "/Groups/spaces/team/Documents/Shortcut";
    String path = shortcutPath + "/a.pdf";
    String targetPath = "/Groups/spaces/secret/Documents/Folder";
    when(userSession.getItem(path)).thenThrow(new PathNotFoundException(path));
    // the shortcut, found through the system session
    NodeImpl shortcut = mock(NodeImpl.class);
    when(shortcut.isNodeType("exo:symlink")).thenReturn(true);
    when(shortcut.getSession()).thenReturn(systemSession);
    Property workspace = mock(Property.class);
    when(workspace.getString()).thenReturn("collaboration");
    when(shortcut.getProperty("exo:workspace")).thenReturn(workspace);
    Property uuid = mock(Property.class);
    when(uuid.getString()).thenReturn("folder-uuid");
    when(shortcut.getProperty("exo:uuid")).thenReturn(uuid);
    when(systemSession.itemExists(shortcutPath)).thenReturn(true);
    when(systemSession.getItem(shortcutPath)).thenReturn(shortcut);
    // its target, reached only through a system session
    SessionImpl linkSystemSession = mock(SessionImpl.class);
    NodeImpl folder = mock(NodeImpl.class);
    when(folder.getPath()).thenReturn(targetPath);
    when(folder.getSession()).thenReturn(linkSystemSession);
    when(linkSystemSession.getNodeByUUID("folder-uuid")).thenReturn(folder);
    NodeImpl file = mock(NodeImpl.class);
    when(file.isNode()).thenReturn(true);
    when(file.getIdentifier()).thenReturn("secret-file");
    when(linkSystemSession.itemExists(targetPath + "/a.pdf")).thenReturn(true);
    when(linkSystemSession.getItem(targetPath + "/a.pdf")).thenReturn(file);
    SessionProvider threadSystemProvider = mock(SessionProvider.class);
    when(threadSystemProvider.getSession("collaboration", manageableRepository)).thenReturn(linkSystemSession);
    SessionProviderService providerService = mock(SessionProviderService.class);
    when(providerService.getSystemSessionProvider(null)).thenReturn(threadSystemProvider);
    this.nodeFinder = new NodeFinderImpl(repositoryService, new LinkManagerImpl(providerService));
    // the user reads the node found
    when(userSession.getNodeByIdentifier("secret-file")).thenReturn(mock(Node.class));
    NodeImpl decided = mock(NodeImpl.class);
    when(decided.isNode()).thenReturn(true);
    when(systemSession.getNodeByIdentifier("secret-file")).thenReturn(decided);
    Space space = new Space();
    space.setId(7L);
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    when(guard.getKeptInsideSpace(eq(decided), any())).thenReturn(space);
    when(guard.getDocumentIdentifier(decided)).thenReturn("secret-file");
    // another user's provider, which reaches no target
    SessionImpl otherSession = mock(SessionImpl.class);
    when(otherSession.getNodeByUUID("folder-uuid")).thenThrow(new ItemNotFoundException("folder-uuid"));
    SessionProvider otherProvider = mock(SessionProvider.class);
    when(otherProvider.getSession("collaboration", manageableRepository)).thenReturn(otherSession);

    for (SessionProvider threadUserProvider : java.util.Arrays.asList(null, otherProvider)) {
      when(providerService.getSessionProvider(null)).thenReturn(threadUserProvider);
      assertEquals(String.valueOf(threadUserProvider),
                   List.of(new KeptInsideDocument(path, "secret-file", 7L)),
                   this.jcrDocumentFileStorage.getKeptInsideDocuments(List.of(), List.of(path), aclIdentity));
    }
  }

  /**
   * The access a change is decided on is read through a system session: the
   * access list the document reads, one identity per entry whatever its
   * permission types; what a save of the request writes, as
   * {@code updatePermissions} writes it, with no entry for the owner outside
   * the owner's own personal drive; and the identities of the space's drive
   * root.
   */
  @Test
  public void getAccessChange() throws RepositoryException {
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = new RepositoryEntry();
    repositoryEntry.setName("repository");
    repositoryEntry.setDefaultWorkspaceName("collaboration");
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    SessionImpl systemSession = mock(SessionImpl.class);
    SessionProvider systemSessionProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionProvider);
    when(systemSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    ExtendedNode node = mock(ExtendedNode.class);
    when(systemSession.getNodeByIdentifier("123")).thenReturn(node);
    when(node.getPath()).thenReturn("/Groups/spaces/team/Documents/report.pdf");
    AccessControlList storedAccessList = new AccessControlList("owner", new ArrayList<>());
    storedAccessList.addPermissions("*:/spaces/team", new String[] { PermissionType.READ, PermissionType.ADD_NODE });
    storedAccessList.addPermissions("*:/spaces/other", new String[] { PermissionType.READ });
    when(node.getACL()).thenReturn(storedAccessList);
    when(node.hasProperty(NodeTypeConstants.EXO_OWNER)).thenReturn(true);
    Property ownerProperty = mock(Property.class);
    when(ownerProperty.getString()).thenReturn("owner");
    when(node.getProperty(NodeTypeConstants.EXO_OWNER)).thenReturn(ownerProperty);
    Space space = new Space();
    space.setGroupId("/spaces/team");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getSpaceDriveRootPath(nodeHierarchyCreator, space))
                      .thenReturn("/Groups/spaces/team/Documents");
    org.exoplatform.services.jcr.impl.core.NodeImpl driveRoot = mock(org.exoplatform.services.jcr.impl.core.NodeImpl.class);
    when(systemSession.itemExists("/Groups/spaces/team/Documents")).thenReturn(true);
    doReturn(driveRoot).when(systemSession).getItem("/Groups/spaces/team/Documents");
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    when(guard.getAccessList(driveRoot)).thenReturn(Map.of("*:/spaces/team",
                                                           List.of(PermissionType.READ),
                                                           "*:/platform/administrators",
                                                           List.of(PermissionType.READ)));
    Space otherSpace = new Space();
    otherSpace.setGroupId("/spaces/other");
    when(spaceService.getSpaceByPrettyName("other")).thenReturn(otherSpace);
    NodePermission nodePermission = new NodePermission();
    nodePermission.setPublic(true);
    nodePermission.setPermissions(List.of(new PermissionEntry(new Identity("space", "other"),
                                                              "read",
                                                              PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name()),
                                          new PermissionEntry(new Identity("group", "/platform/users"), "edit", null),
                                          new PermissionEntry(new Identity("organization", "john"), "read", null)));

    ownerRuleOnTheRealPath();

    DocumentAccessChange accessChange = jcrDocumentFileStorage.getAccessChange("123", space, nodePermission, null);

    assertEquals(Set.of("*:/spaces/team", "*:/spaces/other"), accessChange.storedIdentities());
    assertEquals(Set.of("*:/platform/administrators",
                        "any",
                        "manager:/spaces/other",
                        "redactor:/spaces/other",
                        "publisher:/spaces/other",
                        "*:/platform/users",
                        "john"),
                 accessChange.requestedIdentities());
    assertEquals(Set.of("*:/spaces/team", "*:/platform/administrators"), accessChange.driveRootIdentities());
    verify(systemSessionProvider).close();

    // a member of the space who leaves themselves out of a limited list is written as a collaborator
    nodePermission.setPublic(false);
    accessChange = jcrDocumentFileStorage.getAccessChange("123", space, nodePermission, member("mary", "member"));
    assertTrue(accessChange.requestedIdentities().contains("mary"));

    // no request: nothing requested; a drive root with no access list of its own adds no identity
    when(guard.getAccessList(driveRoot)).thenReturn(null);
    accessChange = jcrDocumentFileStorage.getAccessChange("123", space, null, member("mary", "member"));
    assertEquals(Set.of(), accessChange.requestedIdentities());
    assertEquals(Set.of(), accessChange.driveRootIdentities());

    // a document the repository cannot read is no empty access list: the caller fails closed
    when(systemSession.getNodeByIdentifier("unreadable")).thenThrow(new RepositoryException("unreadable"));
    assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.getAccessChange("unreadable", space, null, null));
  }

  /**
   * In a personal drive, a save writes no entry for the platform
   * administrators, and writes its owner's in the owner's own one.
   */
  @Test
  public void getAccessChangeOfAPersonalDocument() throws RepositoryException {
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = new RepositoryEntry();
    repositoryEntry.setDefaultWorkspaceName("collaboration");
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    SessionImpl systemSession = mock(SessionImpl.class);
    SessionProvider systemSessionProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionProvider);
    when(systemSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    ExtendedNode node = mock(ExtendedNode.class);
    when(systemSession.getNodeByIdentifier("123")).thenReturn(node);
    when(node.getPath()).thenReturn("/Users/j___/jo___/joh___/john/Private/Documents/report.pdf");
    when(node.getACL()).thenReturn(new AccessControlList("john", new ArrayList<>()));
    Space space = new Space();
    space.setGroupId("/spaces/team");
    mockDocumentSpaceGuard();
    NodePermission nodePermission = new NodePermission();
    nodePermission.setPermissions(List.of());

    DocumentAccessChange accessChange = jcrDocumentFileStorage.getAccessChange("123", space, nodePermission, null);

    assertEquals(Set.of(), accessChange.requestedIdentities());

    ownerRuleOnTheRealPath();
    owned(node, "john");
    when(systemSession.getAccessManager()).thenReturn(new AccessManager(null, null) {
    });
    when(node.getSession()).thenReturn(systemSession);
    accessChange = jcrDocumentFileStorage.getAccessChange("123", space, nodePermission, member("mary", "member"));
    assertEquals(Set.of("john"), accessChange.requestedIdentities());
  }

  /**
   * A save of a document's permissions writes its owner's entry only in the
   * owner's own personal drive, as the repository's owner rule reads it:
   * nowhere else, in another user's drive, under a folder named after the
   * owner included. Elsewhere, an entry naming the owner is written only when
   * the request carries it, as an explicit share, and a stored one the request
   * does not carry is removed and unshared like any collaborator's.
   */
  @Test
  public void updatePermissionsWritesTheOwnersEntryOnlyInTheOwnersOwnPersonalDrive() throws RepositoryException {
    org.exoplatform.services.security.Identity saver = member("mary", "manager");
    ExtendedNode node = nodeToSave(saver);
    owned(node, "bob");
    ownerRuleOnTheRealPath();
    NodePermission nodePermission = new NodePermission();
    nodePermission.setPermissions(List.of(new PermissionEntry(new Identity("organization", "john"), "edit", null)));
    String bobFolder = "/Users/b___/bo___/bob";

    for (String path : List.of(bobFolder + "/Private", bobFolder + "/Private/Documents/a.pdf", bobFolder + "/Private/Public/a.pdf")) {
      when(node.getPath()).thenReturn(path);
      jcrDocumentFileStorage.updatePermissions("123", nodePermission, saver);
      verify(node).setPermissions(argThat((Map<String, String[]> map) -> Arrays.equals(map.get("bob"), PermissionType.ALL)));
      clearInvocations(node);
    }
    for (String path : List.of(bobFolder + "/PrivateX/a.pdf",
                               bobFolder + "/Public/a.pdf",
                               "/Groups/spaces/team/Documents/a.pdf",
                               "/Users/a___/al___/ali___/alice/Private/Shared/a.pdf",
                               "/Users/a___/al___/ali___/alice/Private/Public/bob/Private/a.pdf",
                               "/Users/b___/bo___/bob___/bobby/Private/a.pdf")) {
      when(node.getPath()).thenReturn(path);
      jcrDocumentFileStorage.updatePermissions("123", nodePermission, saver);
      verify(node).setPermissions(argThat((Map<String, String[]> map) -> !map.containsKey("bob") && map.containsKey("john")));
      clearInvocations(node);
    }

    // in a space's drive, a stored entry naming the owner is a collaborator's: kept when the request carries it...
    when(node.getPath()).thenReturn("/Groups/spaces/team/Documents/a.pdf");
    AccessControlList storedAccessList = new AccessControlList("bob", new ArrayList<>());
    storedAccessList.addPermissions("bob", PermissionType.ALL);
    when(node.getACL()).thenReturn(storedAccessList);
    Identity bobIdentity = new Identity("organization", "bob");
    bobIdentity.setId("8");
    when(identityManager.getOrCreateUserIdentity("bob")).thenReturn(bobIdentity);
    NodePermission keepingTheOwner = new NodePermission();
    keepingTheOwner.setPermissions(List.of(new PermissionEntry(bobIdentity, "edit", null)));
    jcrDocumentFileStorage.updatePermissions("123", keepingTheOwner, saver);
    verify(node).setPermissions(argThat((Map<String, String[]> map) -> Arrays.equals(map.get("bob"), PermissionType.ALL)));
    assertTrue(keepingTheOwner.getToUnShare().isEmpty());

    // ...removed and unshared when it does not
    jcrDocumentFileStorage.updatePermissions("123", nodePermission, saver);
    verify(node).setPermissions(argThat((Map<String, String[]> map) -> !map.containsKey("bob")));
    assertTrue(nodePermission.getToUnShare().containsKey(8L));
  }

  /**
   * A member of a space who limits a document of its drive to specific
   * collaborators without naming themselves stays one of them, with every
   * right, whether the request comes from the access drawer or from the
   * assistant's share, which sends the document's collaborators and its
   * recipient; a later save keeps that entry. Nobody else is added: the
   * space's managers, redactors and publishers, a member an entry already
   * matches (by name, by a membership they hold, or as everyone) in the list
   * as written, each requested membership in its stored form, a user who is
   * not a member, and a save outside a space's drive.
   */
  @Test
  public void updatePermissionsKeepsTheSavingMemberAmongTheCollaborators() throws RepositoryException {
    org.exoplatform.services.security.Identity mary = member("mary", "member");
    ExtendedNode node = nodeToSave(mary);
    when(node.getPath()).thenReturn("/Groups/spaces/team/Documents/a.pdf");
    owned(node, "carol");
    ownerRuleOnTheRealPath();
    Space team = new Space();
    team.setGroupId("/spaces/team");
    when(spaceService.getSpaceByPrettyName("team")).thenReturn(team);
    Identity teamIdentity = new Identity("space", "team");
    PermissionEntry managersEdit = new PermissionEntry(teamIdentity, "edit", PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name());
    PermissionEntry johnEdit = new PermissionEntry(new Identity("organization", "john"), "edit", null);
    PermissionEntry paulRead = new PermissionEntry(new Identity("organization", "paul"), "read", null);

    assertSaved(node, mary, List.of(managersEdit, johnEdit, paulRead), false, map -> Arrays.equals(map.get("mary"), PermissionType.ALL));
    // the drawer lists the entry, and a later save sends it back
    assertSaved(node,
                mary,
                List.of(managersEdit, johnEdit, new PermissionEntry(new Identity("organization", "mary"), "edit", null)),
                false,
                map -> Arrays.equals(map.get("mary"), PermissionType.ALL));

    // an entry naming the member is kept as it is
    assertSaved(node,
                mary,
                List.of(managersEdit, new PermissionEntry(new Identity("organization", "mary"), "read", null)),
                false,
                map -> Arrays.equals(map.get("mary"), new String[] { PermissionType.READ }));
    // a membership the member holds
    assertSaved(node,
                mary,
                List.of(managersEdit, new PermissionEntry(teamIdentity, "read", PermissionRole.ALL.name())),
                false,
                map -> !map.containsKey("mary"));
    // everyone
    assertSaved(node, mary, List.of(managersEdit, johnEdit), true, map -> !map.containsKey("mary"));
    // the space's managers, redactors and publishers, on a list none of whose entries matches them
    for (String writerType : List.of("manager", "redactor", "publisher")) {
      assertSaved(node, member("mary", "member", writerType), List.of(johnEdit), false, map -> !map.containsKey("mary"));
    }
    // the list as written, each requested membership in its stored form: a manager of a group the
    // request gives whole, whose stored form is its members, is left out of it
    org.exoplatform.services.security.Identity groupManager =
                                                          new org.exoplatform.services.security.Identity("mary",
                                                                                                         List.of(new MembershipEntry("/spaces/team", "member"),
                                                                                                                 new MembershipEntry("/platform/users", "manager")));
    PermissionEntry usersRead = new PermissionEntry(new Identity("group", "/platform/users"), "read", null);
    assertSaved(node, groupManager, List.of(managersEdit, usersRead), false, map -> !map.containsKey("mary"));
    assertSaved(node,
                groupManager,
                List.of(managersEdit, usersRead),
                false,
                Map.of("*:/platform/users", Set.of("member:/platform/users")),
                map -> Arrays.equals(map.get("mary"), PermissionType.ALL) && map.containsKey("member:/platform/users"));
    // a user who is not a member of the space
    assertSaved(node,
                new org.exoplatform.services.security.Identity("mary", List.of(new MembershipEntry("/spaces/other", "member"))),
                List.of(managersEdit, johnEdit),
                false,
                map -> !map.containsKey("mary"));
    // a document outside a space's drive
    when(node.getPath()).thenReturn("/Users/c___/ca___/car___/carol/Private/a.pdf");
    assertSaved(node, mary, List.of(managersEdit, johnEdit), false, map -> !map.containsKey("mary"));
  }

  private void assertSaved(ExtendedNode node,
                           org.exoplatform.services.security.Identity saver,
                           List<PermissionEntry> requested,
                           boolean isPublic,
                           java.util.function.Predicate<Map<String, String[]>> written) throws RepositoryException {
    assertSaved(node, saver, requested, isPublic, Map.of(), written);
  }

  private void assertSaved(ExtendedNode node,
                           org.exoplatform.services.security.Identity saver,
                           List<PermissionEntry> requested,
                           boolean isPublic,
                           Map<String, Set<String>> storedForms,
                           java.util.function.Predicate<Map<String, String[]>> written) throws RepositoryException {
    ManageableRepository manageableRepository = repositoryService.getCurrentRepository();
    Session session = node.getSession();
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, saver)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    NodePermission nodePermission = new NodePermission();
    nodePermission.setPublic(isPublic);
    nodePermission.setPermissions(requested);
    clearInvocations(node);
    jcrDocumentFileStorage.updatePermissions("123", nodePermission, saver, storedForms);
    verify(node).setPermissions(argThat(written::test));
  }

  /**
   * A node of a session with the default access manager, which
   * {@code updatePermissions} reads by id through the saver's session.
   */
  private ExtendedNode nodeToSave(org.exoplatform.services.security.Identity saver) throws RepositoryException {
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    SessionImpl session = mock(SessionImpl.class);
    when(session.getAccessManager()).thenReturn(new AccessManager(null, null) {
    });
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, saver)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    ExtendedNode node = mock(ExtendedNode.class);
    when(node.getSession()).thenReturn(session);
    when(node.getACL()).thenReturn(new AccessControlList("root", new ArrayList<>()));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    return node;
  }

  private static void owned(Node node, String owner) throws RepositoryException {
    Property ownerProperty = mock(Property.class);
    when(ownerProperty.getString()).thenReturn(owner);
    when(node.hasProperty(NodeTypeConstants.EXO_OWNER)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_OWNER)).thenReturn(ownerProperty);
  }

  /** The owner rule and the space's drive read from the node's real path */
  private void ownerRuleOnTheRealPath() {
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isInOwnPersonalDrive(any(), any())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getSpaceDriveGroupId(any(), any())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getGroupsPath(any())).thenReturn("/Groups");
  }

  /** A user holding these memberships of the group /spaces/team */
  private static org.exoplatform.services.security.Identity member(String userId, String... membershipTypes) {
    return new org.exoplatform.services.security.Identity(userId,
                                                          Arrays.stream(membershipTypes)
                                                                .map(type -> new MembershipEntry("/spaces/team", type))
                                                                .toList());
  }

  /**
   * @return the space guard the storage reads, the storage made a spy so that
   *         a test may stub its other collaborators
   */
  private DocumentSpaceGuard mockDocumentSpaceGuard() {
    if (!mockingDetails(this.jcrDocumentFileStorage).isSpy()) {
      this.jcrDocumentFileStorage = spy(this.jcrDocumentFileStorage);
    }
    return spaceGuard;
  }

  @Test
  public void restoreVersionCreatesNoVersionWhenTheAccessListCannotBeKept() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    Version version = mock(Version.class);
    Node frozen = mock(Node.class);
    Node node = mock(Node.class);
    when(session.getNodeByUUID("123")).thenReturn(version);
    when(version.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozen);
    when(Utils.getStringProperty(frozen, NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn("111");
    when(session.getNodeByUUID("111")).thenReturn(node);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.putBackOwnPermissions(any(), any(), nullable(String.class), any(), any()))
                      .thenThrow(new javax.jcr.RepositoryException("refused"));
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    Logger logger = (Logger) org.slf4j.LoggerFactory.getLogger(JCRDocumentFileStorage.class);
    appender.start();
    logger.addAppender(appender);
    try {
      assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.restoreVersion("123", "user"));
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
    verify(node, never()).checkin();
    List<ILoggingEvent> errors = appender.list.stream().filter(event -> event.getLevel() == Level.ERROR).toList();
    assertEquals(1, errors.size());
    assertEquals("the error is logged with it", "refused", errors.get(0).getThrowableProxy().getMessage());
  }

  /**
   * A version restore of a document of a space whose list cannot be put back
   * is recorded for the retry, with the drive read before the restore and the
   * list to put back. Mutants: the drive read after the restore, or not read;
   * the recording removed.
   */
  @Test
  public void restoreVersionRecordsAPutBackThatFailsOnADocumentOfASpace() throws Exception {
    Node node = mockRestoreWhosePutBackFails("111");
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    ArrivalFailureRecorder recorder = mock(ArrivalFailureRecorder.class);
    doReturn(recorder).when(jcrDocumentFileStorage).getArrivalFailureRecorder();
    when(guard.getStoredDriveRoot(node)).thenReturn("/Groups/spaces/team");
    Map<String, String[]> ownPermissions = Map.of("*:/spaces/team", new String[] { "read" });
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getOwnPermissions(node)).thenReturn(ownPermissions);

    assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.restoreVersion("123", "user", true));

    InOrder inOrder = inOrder(guard, node);
    inOrder.verify(guard).getStoredDriveRoot(node);
    inOrder.verify(node).restore(any(Version.class), eq(true));
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.recordFailedPutBack(recorder,
                                                                          guard,
                                                                          repositoryService,
                                                                          "collaboration",
                                                                          "111",
                                                                          "/Groups/spaces/team",
                                                                          ownPermissions));
    // the user's session is not left open when the restore fails either
    verify(restoreSessionProvider).close();
  }

  /**
   * A restored document that cannot be checked out again is recorded too: the
   * restore left it with the version's list. Mutant: the checkout run before
   * the put-back's failure handling.
   */
  @Test
  public void restoreVersionRecordsARestoredDocumentThatCannotBeCheckedOut() throws Exception {
    Node node = mockRestoreWhosePutBackFails("444");
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    ArrivalFailureRecorder recorder = mock(ArrivalFailureRecorder.class);
    doReturn(recorder).when(jcrDocumentFileStorage).getArrivalFailureRecorder();
    when(guard.getStoredDriveRoot(node)).thenReturn("/Groups/spaces/team");
    doThrow(new RepositoryException("checkout refused")).when(node).checkout();

    assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.restoreVersion("123", "user", true));

    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.putBackOwnPermissions(any(), any(), any(), any(), any()), never());
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.recordFailedPutBack(eq(recorder),
                                                                          eq(guard),
                                                                          eq(repositoryService),
                                                                          eq("collaboration"),
                                                                          eq("444"),
                                                                          eq("/Groups/spaces/team"),
                                                                          any()));
  }

  /**
   * A document the service does not tell to record, outside every space, is
   * not recorded. Mutant: recorded whatever the flag.
   */
  @Test
  public void restoreVersionDoesNotRecordAPutBackThatFailsOutsideEverySpace() throws Exception {
    Node node = mockRestoreWhosePutBackFails("222");
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    doReturn(mock(ArrivalFailureRecorder.class)).when(jcrDocumentFileStorage).getArrivalFailureRecorder();

    assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.restoreVersion("123", "user", false));

    verify(guard, never()).getStoredDriveRoot(node);
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.recordFailedPutBack(any(), any(), any(), any(), any(), any(), any()),
                              never());
  }

  /**
   * A document whose drive cannot be read is restored, and recorded with no
   * drive, which the retry clears. Mutant: an unreadable drive fails the
   * restore before it runs.
   */
  @Test
  public void restoreVersionRecordsAPutBackThatFailsWithNoDriveWhenItCannotBeRead() throws Exception {
    Node node = mockRestoreWhosePutBackFails("333");
    DocumentSpaceGuard guard = mockDocumentSpaceGuard();
    ArrivalFailureRecorder recorder = mock(ArrivalFailureRecorder.class);
    doReturn(recorder).when(jcrDocumentFileStorage).getArrivalFailureRecorder();
    when(guard.getStoredDriveRoot(node)).thenThrow(new RepositoryException("unreadable"));

    assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.restoreVersion("123", "user", true));

    verify(node).restore(any(Version.class), eq(true));
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.recordFailedPutBack(eq(recorder),
                                                                          eq(guard),
                                                                          eq(repositoryService),
                                                                          eq("collaboration"),
                                                                          eq("333"),
                                                                          isNull(),
                                                                          any()));
  }

  /**
   * @return the document a restore of version 123 brings back, whose put-back
   *         fails
   */
  private Node mockRestoreWhosePutBackFails(String nodeUuid) throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    restoreSessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity))
                      .thenReturn(restoreSessionProvider);
    when(restoreSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    Version version = mock(Version.class);
    Node frozen = mock(Node.class);
    Node node = mock(Node.class);
    when(session.getNodeByUUID("123")).thenReturn(version);
    when(version.getNode(NodeTypeConstants.JCR_FROZEN_NODE)).thenReturn(frozen);
    when(Utils.getStringProperty(frozen, NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn(nodeUuid);
    when(session.getNodeByUUID(nodeUuid)).thenReturn(node);
    when(node.getUUID()).thenReturn(nodeUuid);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.putBackOwnPermissions(any(), any(), nullable(String.class), any(), any()))
                      .thenThrow(new javax.jcr.RepositoryException("refused"));
    return node;
  }

  @Test
  public void renameDocument() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Throwable exception = assertThrows(IllegalArgumentException.class,
                                       () -> this.jcrDocumentFileStorage.renameDocument(1L, "123", "test:<*?", identity));
    assertEquals("document title is not valid", exception.getMessage());
    exception = assertThrows(IllegalArgumentException.class,
            () -> this.jcrDocumentFileStorage.renameDocument(1L, "123", "   ", identity));
    assertEquals("document title is not valid", exception.getMessage());
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService,identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    Node node = mock(Node.class);
    NodeType nodeType = mock(NodeType.class);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(getNodeByIdentifier(session, "123")).thenReturn(node);
    when(identity.getUserId()).thenReturn("user");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle(anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.cleanName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.cleanNameWithAccents(anyString(), anyString())).thenCallRealMethod();
    when(node.getName()).thenReturn("oldName");
    when(node.canAddMixin(NodeTypeConstants.EXO_MODIFY)).thenReturn(true);
    when(node.canAddMixin(NodeTypeConstants.EXO_SORTABLE)).thenReturn(true);
    when(node.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    Node parentNode = mock(Node.class);
    when(node.getParent()).thenReturn(parentNode);
    when(node.getPath()).thenReturn("nodePath");
    when(parentNode.getPath()).thenReturn("parentNodePath");
    when(node.getSession()).thenReturn(session);
    Workspace workspace = mock(Workspace.class);
    when(session.getWorkspace()).thenReturn(workspace);
    doNothing().when(workspace).move(anyString(), anyString());
    this.jcrDocumentFileStorage.renameDocument(1L, "123", "test.docx", identity);
    verify(node, times(2)).save();
    verify(sessionProvider, times(1)).close();
    Node parent = mock(Node.class);
    Node existNode = mock(Node.class);
    when(node.getParent()).thenReturn(parent);
    when(parent.hasNode("exist")).thenReturn(true);
    when(parent.getNode("exist")).thenReturn(existNode);
    when(nodeType.getName()).thenReturn("nt:file");
    when(existNode.getPrimaryNodeType()).thenReturn(nodeType);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
    assertThrows(ObjectAlreadyExistsException.class,
            () -> this.jcrDocumentFileStorage.renameDocument(1L, "123", "exist", identity));
  }
  @Test
  public void hideDocument() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Throwable exception = assertThrows(IllegalArgumentException.class,
                                       () -> this.jcrDocumentFileStorage.setDocumentVisibility(1L, "123", null, identity));
    assertEquals("Hidden value should not be null", exception.getMessage());
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService,identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    Node node = mock(Node.class);
    NodeType nodeType = mock(NodeType.class);
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
    when(nodeType.getName()).thenReturn(NodeTypeConstants.NT_FILE);
    when(getNodeByIdentifier(session, "123")).thenReturn(node);
    when(identity.getUserId()).thenReturn("user");
    when(node.canAddMixin(NodeTypeConstants.EXO_MODIFY)).thenReturn(true);
    when(node.canAddMixin(NodeTypeConstants.EXO_SORTABLE)).thenReturn(true);
    when(node.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    Node parentNode = mock(Node.class);
    when(node.getParent()).thenReturn(parentNode);
    when(node.getPath()).thenReturn("nodePath");
    when(parentNode.getPath()).thenReturn("parentNodePath");
    when(node.getSession()).thenReturn(session);
    Workspace workspace = mock(Workspace.class);
    when(session.getWorkspace()).thenReturn(workspace);
    when(node.isNodeType(NodeTypeConstants.EXO_HIDDENABLE)).thenReturn(true);
    this.jcrDocumentFileStorage.setDocumentVisibility(1L, "123", true, identity);
    verify(node, times(0)).save();
    when(node.isNodeType(NodeTypeConstants.EXO_HIDDENABLE)).thenReturn(false);
    this.jcrDocumentFileStorage.setDocumentVisibility(1L, "123", true, identity);
    verify(node, times(1)).save();
    verify(sessionProvider, times(2)).close();
  }

  @Test
  public void testGetFullTreeData() throws Exception {
    String userName = "Adham";
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identity.getUserId()).thenReturn(userName);

    long ownerId = 1L;
    Identity ownerIdentity = mock(Identity.class);
    String folderId = "uniqueFolderIdentifier";
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService,identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    when(identityManager.getIdentity(String.valueOf(ownerId))).thenReturn(ownerIdentity);



    List<FullTreeItem> fullTreeItemList = jcrDocumentFileStorage.getFullTreeData(ownerId, folderId, null, identity, true, true);
    assertTrue("When node is null, return empty list", fullTreeItemList.isEmpty());

    Node folderNode = mock(NodeImpl.class);
    when(folderNode.getName()).thenReturn("myFolder");
    when(folderNode.getPath()).thenReturn("/root/folder");

    NodeIterator nodeIterator = mock(NodeIterator.class);
    when(nodeIterator.hasNext()).thenReturn(false);
    when(folderNode.getNodes()).thenReturn(nodeIterator);

    when(getNodeByIdentifier(session, folderId)).thenReturn(folderNode);

    // return list with just the parent folder when the node has no child nodes
    fullTreeItemList = jcrDocumentFileStorage.getFullTreeData(ownerId, folderId, null, identity, true, true);
    assertEquals(1, fullTreeItemList.size());

    // when current folder is hidden
    Node hiddenFolder = mock(NodeImpl.class);
    when(hiddenFolder.isNodeType(NodeTypeConstants.EXO_HIDDENABLE)).thenReturn(true);
    NodeIterator nodeIteratorFolder = mock(NodeIterator.class);
    Node childFolder = mock(NodeImpl.class);
    when(nodeIteratorFolder.hasNext()).thenReturn(true, false);
    when(nodeIteratorFolder.nextNode()).thenReturn(childFolder);
    when(hiddenFolder.getNodes()).thenReturn(nodeIteratorFolder);

    when(nodeIterator.hasNext()).thenReturn(true, false);
    when(nodeIterator.nextNode()).thenReturn(hiddenFolder);
    when(folderNode.getNodes()).thenReturn(nodeIterator);


    // return list with just the parent folder when it contains just a hidden folder
    fullTreeItemList = jcrDocumentFileStorage.getFullTreeData(ownerId, folderId, null, identity, true, false);
    assertEquals(1, fullTreeItemList.size());

    Node folderNTFolder = mock(NodeImpl.class);
    when(folderNTFolder.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folderNTFolder.getName()).thenReturn("ntFolderName");
    when(folderNTFolder.getPath()).thenReturn("/root/folder/ntFolderName");
    when(((NodeImpl)folderNTFolder).getIdentifier()).thenReturn("ntFolderIdentifier");
    when(folderNTFolder.getNodes()).thenReturn(nodeIteratorFolder);

    Node folderNTUnstructured = mock(NodeImpl.class);
    when(folderNTUnstructured.isNodeType(NodeTypeConstants.NT_UNSTRUCTURED)).thenReturn(true);
    when(folderNTUnstructured.getName()).thenReturn("ntUnstructuredFolderName");
    when(folderNTUnstructured.getPath()).thenReturn("/root/folder/ntUnstructuredFolderName");
    when(((NodeImpl)folderNTUnstructured).getIdentifier()).thenReturn("ntUnstructuredFolderIdentifier");
    when(folderNTUnstructured.getNodes()).thenReturn(nodeIteratorFolder);

    Node symlinkFolder = mock(NodeImpl.class);
    when(symlinkFolder.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    when(symlinkFolder.getPath()).thenReturn("/root/folder/symlinkFolderName.lnk");
    when(symlinkFolder.getName()).thenReturn("symlinkFolderName.lnk");
    Node sourceFolder = mock(NodeImpl.class);
    when(sourceFolder.isNodeType(NodeTypeConstants.NT_UNSTRUCTURED)).thenReturn(true);
    when(sourceFolder.getName()).thenReturn("sourceFolderName");
    when(sourceFolder.getPath()).thenReturn("/root/anotherFolder/sourceFolderName");
    String sourceFolderIdentifier = "sourceFolderIdentifier";
    when(((NodeImpl)sourceFolder).getIdentifier()).thenReturn(sourceFolderIdentifier);
    when(sourceFolder.getNodes()).thenReturn(nodeIteratorFolder);
    Property symlinkUUID = mock(Property.class);
    when(symlinkUUID.getString()).thenReturn(sourceFolderIdentifier);
    when(symlinkFolder.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(symlinkUUID);
    when(getNodeByIdentifier(session, sourceFolderIdentifier)).thenReturn(sourceFolder);
    when(symlinkFolder.getNodes()).thenReturn(nodeIteratorFolder);

    when(nodeIterator.hasNext()).thenReturn(true, true, true, false);
    when(nodeIterator.nextNode()).thenReturn(folderNTFolder, folderNTUnstructured, symlinkFolder);
    when(folderNode.getNodes()).thenReturn(nodeIterator);

    fullTreeItemList = jcrDocumentFileStorage.getFullTreeData(ownerId, folderId, null, identity, true, false);
    assertEquals(1, fullTreeItemList.size());
    assertEquals(3, fullTreeItemList.get(0).getChildren().size());

    // withChildren is false, it should return list with just the parent folder children, sub folders should not have children
    fullTreeItemList = jcrDocumentFileStorage.getFullTreeData(ownerId, folderId, null, identity, false, false);
    assertEquals(1, fullTreeItemList.size());
    assertEquals(0, fullTreeItemList.get(0).getChildren().size());

    // Natural sorted items
    Node folder1 = mock(NodeImpl.class);
    when(folder1.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folder1.getName()).thenReturn("folder1");
    when(folder1.getPath()).thenReturn("/root/folder/folder1");
    when(((NodeImpl)folder1).getIdentifier()).thenReturn("folder1Identifiuer");
    when(folder1.getNodes()).thenReturn(nodeIteratorFolder);

    Node folder2 = mock(NodeImpl.class);
    when(folder2.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folder2.getName()).thenReturn("folder2");
    when(folder2.getPath()).thenReturn("/root/folder/folder2");
    when(((NodeImpl)folder2).getIdentifier()).thenReturn("folder2Identifiuer");
    when(folder2.getNodes()).thenReturn(nodeIteratorFolder);

    Node folder10 = mock(NodeImpl.class);
    when(folder10.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folder10.getName()).thenReturn("folder10");
    when(folder10.getPath()).thenReturn("/root/folder/folder10");
    when(((NodeImpl)folder10).getIdentifier()).thenReturn("folder10Identifiuer");
    when(folder10.getNodes()).thenReturn(nodeIteratorFolder);


    when(nodeIterator.hasNext()).thenReturn(true, true, true, false);
    when(nodeIterator.nextNode()).thenReturn(folder1, folder10, folder2);
    when(folderNode.getNodes()).thenReturn(nodeIterator);

    fullTreeItemList = jcrDocumentFileStorage.getFullTreeData(ownerId, folderId, null, identity, true, false);
    assertEquals(1, fullTreeItemList.size());
    assertEquals(3, fullTreeItemList.get(0).getChildren().size());
    //assert that the folder1 on the first position
    assertEquals("folder1", fullTreeItemList.get(0).getChildren().get(0).getName());
    //assert that the folder2 on the second position
    assertEquals("folder2", fullTreeItemList.get(0).getChildren().get(1).getName());
    //assert that the folder10 on the last position
    assertEquals("folder10", fullTreeItemList.get(0).getChildren().get(2).getName());

    // when folder ID is null, we return user Home folder
    Node userHome = mock(NodeImpl.class);
    when(((NodeImpl)userHome).getIdentifier()).thenReturn("userHomeFolderIdentifier");
    when(userHome.getPath()).thenReturn("/Users/adham");
    when(userHome.getName()).thenReturn("Home folder of Adham");
    when(nodeIterator.hasNext()).thenReturn(true, true, false);
    when(nodeIterator.nextNode()).thenReturn(folderNTFolder, folderNTUnstructured);
    when(userHome.getNodes()).thenReturn(nodeIterator);
    when(getIdentityRootNode(spaceService, nodeHierarchyCreator, userName, ownerIdentity, sessionProvider)).thenReturn(userHome);

    fullTreeItemList = jcrDocumentFileStorage.getFullTreeData(ownerId, null, "", identity, true, false);
    assertEquals(1, fullTreeItemList.size());
    Node destinationNode = mock(NodeImpl.class);
    when(userHome.hasNode("/root/folder/ntFolderName/testFolder")).thenReturn(true);
    when(userHome.getNode("/root/folder/ntFolderName/testFolder")).thenReturn(destinationNode);
    when(destinationNode.getPath()).thenReturn("/root/folder/ntFolderName/testFolder");
    when(nodeIterator.hasNext()).thenReturn(true, true, false);
    when(nodeIterator.nextNode()).thenReturn(folderNTFolder, folderNTUnstructured);
    when(userHome.getNodes()).thenReturn(nodeIterator);
    WorkspaceImpl workspace = mock(WorkspaceImpl.class);
    SessionImpl nodeSession = mock(SessionImpl.class);
    when(folderNTFolder.getSession()).thenReturn(nodeSession);
    when(folderNTUnstructured.getSession()).thenReturn(nodeSession);
    when(nodeSession.getWorkspace()).thenReturn(workspace);
    QueryManager queryManager = mock(QueryManager.class);
    QueryImpl jcrQuery = mock(QueryImpl.class);
    NodeIterator subItemsIterator = mock(NodeIterator.class);
    QueryResult queryResult = mock(QueryResult.class);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    when(queryManager.createQuery(anyString(), any())).thenReturn(jcrQuery);
    when(jcrQuery.execute()).thenReturn(queryResult);
    when(queryResult.getNodes()).thenReturn(subItemsIterator);
    when(subItemsIterator.getSize()).thenReturn(0L);
    fullTreeItemList = jcrDocumentFileStorage.getFullTreeData(ownerId, null, "/root/folder/ntFolderName/testFolder", identity, false, false);

    assertEquals(1, fullTreeItemList.size());
    assertEquals(2, fullTreeItemList.get(0).getChildren().size());


    // When symlink is a link of one of its parents, then we do not check its sub-folders
    when(symlinkUUID.getString()).thenReturn(folderId);
    when(symlinkFolder.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(symlinkUUID);
    when(nodeIterator.hasNext()).thenReturn(true, false);
    when(nodeIterator.nextNode()).thenReturn(symlinkFolder);
    when(folderNode.getNodes()).thenReturn(nodeIterator);


    fullTreeItemList = jcrDocumentFileStorage.getFullTreeData(ownerId, folderId, null, identity, true, false);
    assertEquals(1, fullTreeItemList.size());
    assertTrue(fullTreeItemList.get(0).getChildren().isEmpty());

  }

  @Test
  public void updateDocumentDescription() throws RepositoryException {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identity.getUserId()).thenReturn("user");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    lenient().when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity))
                      .thenReturn(sessionProvider);
    lenient().when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    ExtendedNode node = mock(ExtendedNode.class);
    Node contentNode = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    lenient().when(node.canAddMixin(NodeTypeConstants.EXO_MODIFY)).thenReturn(true);
    lenient().when(node.canAddMixin(NodeTypeConstants.DC_ELEMENT_SET)).thenReturn(true);
    lenient().when(node.hasProperty(NodeTypeConstants.DC_DESCRIPTION)).thenReturn(false);
    lenient().when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(true);
    lenient().when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(contentNode);
    lenient().when(node.getSession()).thenReturn(session);
    COMMONS_UTILS_UTIL.when(() -> CommonsUtils.getService(TagService.class)).thenReturn(tagService);
    Set<TagName> tagNames = new HashSet<>();
    tagNames.add(new TagName("test"));
    lenient().when(tagService.detectTagNames(anyString())).thenReturn(tagNames);
    lenient().when(node.getPath()).thenReturn("path");
    Identity audienceIdentity = mock(Identity.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getOwnerIdentityFromNodePath("path", identityManager, spaceService))
                      .thenReturn(audienceIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node))
            .thenReturn(true);
    lenient().when(audienceIdentity.getProviderId()).thenReturn("space");
    Space space = new Space();
    space.setId("1");
    lenient().when(audienceIdentity.getRemoteId()).thenReturn("testSpace");
    lenient().when(audienceIdentity.getId()).thenReturn("1");
    Identity userIdentity = mock(Identity.class);
    lenient().when(userIdentity.getId()).thenReturn("1");
    lenient().when(identityManager.getOrCreateUserIdentity("user")).thenReturn(userIdentity);
    lenient().when(spaceService.getSpaceByPrettyName("testSpace")).thenReturn(space);
    lenient().when(node.getIdentifier()).thenReturn("123");
    this.jcrDocumentFileStorage.updateDocumentDescription(1L, "123", "test description", identity);
    verify(session, times(1)).save();
    verify(sessionProvider, times(1)).close();
  }

  @Test
  public void testFoldersThenFilesLoading() throws RepositoryException, ObjectNotFoundException, IllegalAccessException {
    Node parentNode = mock(Node.class);
    Session userSession = mock(Session.class);
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identity.getUserId()).thenReturn("user");
    DocumentFolderFilter filter = new DocumentFolderFilter("12e2", "", 1L, "");

    // mock session
    SessionProvider sessionProvider = mock(SessionProvider.class);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity))
                      .thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(userSession);

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, filter.getParentFolderId()))
                      .thenReturn(parentNode);
    when(parentNode.getName()).thenReturn("documents");
    when(parentNode.getNode(filter.getFolderPath())).thenReturn(parentNode);
    filter.setSortField(DocumentSortField.MODIFIED_DATE);
    filter.setAscending(true);
    filter.setIncludeHiddenFiles(false);
    when(parentNode.getPath()).thenReturn("/documents/path");

    // mock the query creation and execution
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    QueryImpl jcrQuery = mock(QueryImpl.class);
    NodeIterator subItemsIterator = mock(NodeIterator.class);
    QueryResult queryResult = mock(QueryResult.class);
    when(userSession.getWorkspace()).thenReturn(workspace);

    // Explicitly spaced out timestamps (rather than successive
    // Calendar.getInstance() calls) so the created/modified date sort
    // assertions below don't depend on the clock resolution of the
    // machine running the test.
    Calendar folderAbcDate = Calendar.getInstance();
    Calendar folderXyzDate = (Calendar) folderAbcDate.clone();
    folderXyzDate.add(Calendar.MINUTE, 1);
    Calendar folderEfgDate = (Calendar) folderAbcDate.clone();
    folderEfgDate.add(Calendar.MINUTE, 2);

    Node folderAbc = createFolderMock("Abc", folderAbcDate, userSession);
    Node folderXyz = createFolderMock("Xyz", folderXyzDate, userSession);
    Node folderEfg = createFolderMock("Efg", folderEfgDate, userSession);
    Node file1 = createFileMock("file1", Calendar.getInstance(), userSession);
    Node file2 = createFileMock("file2", Calendar.getInstance(), userSession);
    Node symlinkFile2 = createSymlinkMock("file2FileIdentifier", "file2");

    Node symlinkFolderEfg = createSymlinkMock("EfgIdentifier", "Efg", folderEfgDate);

    when(subItemsIterator.hasNext()).thenReturn(true, true, true, true, true, false);
    when(subItemsIterator.nextNode()).thenReturn(file1, symlinkFile2, folderXyz, folderAbc, symlinkFolderEfg);

    when(queryResult.getNodes()).thenReturn(subItemsIterator);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    when(queryManager.createQuery(anyString(), anyString())).thenReturn(jcrQuery);
    when(jcrQuery.execute()).thenReturn(queryResult);

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toNodesInRowOrder(any(), any(), any(), any(), any(), anyBoolean(), any()))
                      .thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFolderNode(any(), any(), any(), any(), any())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getTitle(any()))
                      .thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.retrieveFileProperties(any(), any(), any(), any(), any()))
                      .thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(any(IdentityManager.class),
                                                              any(org.exoplatform.services.security.Identity.class),
                                                              any(Node.class),
                                                              anyString(),
                                                              any(SpaceService.class)))
                      .thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(any(IdentityManager.class),
                                                              any(org.exoplatform.services.security.Identity.class),
                                                              any(Node.class),
                                                              any(FileNode.class),
                                                              any(SpaceService.class)))
                      .thenCallRealMethod();

    // each sort: the rows come in the order the query serves them, and the
    // listing keeps it, with no sort of its own
    filter.setSortField(DocumentSortField.CREATED_DATE);
    filter.setAscending(true);
    List<AbstractNode> fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 5);
    assertEquals(List.of("Xyz", "Abc", "Efg.lnk"), fileNodes.stream().map(AbstractNode::getName).toList());

    Map<DocumentSortField, List<Node>> ascendingRows = Map.of(DocumentSortField.CREATED_DATE,
                                                              List.of(folderAbc, folderXyz, symlinkFolderEfg),
                                                              DocumentSortField.MODIFIED_DATE,
                                                              List.of(folderAbc, folderXyz, symlinkFolderEfg),
                                                              DocumentSortField.NAME,
                                                              List.of(folderAbc, symlinkFolderEfg, folderXyz));
    for (DocumentSortField sortField : List.of(DocumentSortField.CREATED_DATE,
                                               DocumentSortField.MODIFIED_DATE,
                                               DocumentSortField.NAME)) {
      for (boolean ascending : List.of(true, false)) {
        List<Node> rows = new ArrayList<>(ascendingRows.get(sortField));
        if (!ascending) {
          Collections.reverse(rows);
        }
        when(subItemsIterator.hasNext()).thenReturn(true, true, true, false);
        when(subItemsIterator.nextNode()).thenReturn(rows.get(0), rows.get(1), rows.get(2));
        filter.setSortField(sortField);
        filter.setAscending(ascending);

        fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 5);

        assertEquals(sortField + (ascending ? " ASC" : " DESC"),
                     rows.stream().map(row -> row == symlinkFolderEfg ? "Efg.lnk" : getNodeName(row)).toList(),
                     fileNodes.stream().map(AbstractNode::getName).toList());
      }
    }
    verify(jcrQuery, atLeastOnce()).setCaseInsensitiveOrder(true);
    verify(jcrQuery, never()).setCaseInsensitiveOrder(false);

    Node file3 = createFileMock("file3", Calendar.getInstance(), userSession);
    Node file4 = createFileMock("file4", Calendar.getInstance(), userSession);
    Node file5 = createFileMock("file5", Calendar.getInstance(), userSession);
    Node file6 = createFileMock("file6", Calendar.getInstance(), userSession);
    Node file7 = createFileMock("file7", Calendar.getInstance(), userSession);
    Node file8 = createFileMock("file8", Calendar.getInstance(), userSession);
    Node file9 = createFileMock("file9", Calendar.getInstance(), userSession);
    Node file10 = createFileMock("file10", Calendar.getInstance(), userSession);

    when(subItemsIterator.hasNext()).thenReturn(false, true, true, true, true, true, true, true, true, true, true, false);
    when(subItemsIterator.nextNode()).thenReturn(file1, file2, file3, file4, file5, file6, file7, file8, file9, file10);

    fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 4);
    assertNotNull(fileNodes);
    assertEquals(4, fileNodes.size());

    when(subItemsIterator.hasNext()).thenReturn(false, true, true, true, true, true, true, true, true, true, true, false);
    when(subItemsIterator.nextNode()).thenReturn(file1, file2, file3, file4, file5, file6, file7, file8, file9, file10);

    fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 8);
    assertNotNull(fileNodes);
    assertEquals(8, fileNodes.size());

    when(subItemsIterator.hasNext()).thenReturn(false, true, true, true, true, true, true, true, true, true, true, false);
    when(subItemsIterator.nextNode()).thenReturn(file1, file2, file3, file4, file5, file6, file7, file8, file9, file10);

    fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 12);
    assertNotNull(fileNodes);
    assertEquals(10, fileNodes.size());

  }

  /**
   * Reads a mocked node's name, wrapping the repository's checked exception.
   *
   * @param node the node
   * @return its name
   */
  private static String getNodeName(Node node) {
    try {
      return node.getName();
    } catch (RepositoryException e) {
      throw new IllegalStateException(e);
    }
  }

  private Node createFolderMock(String name, Calendar createdDate, Session session) throws RepositoryException {
    Node folderMock = mock(NodeImpl.class);
    Property namePropertyXyz = mock(Property.class);
    when(namePropertyXyz.getString()).thenReturn(name);
    when(folderMock.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(namePropertyXyz);
    when(folderMock.getName()).thenReturn(name);
    when(folderMock.isNodeType(NodeTypeConstants.NT_FOLDER)).thenReturn(true);
    when(folderMock.hasProperty("ecd:connected")).thenReturn(false);
    when(folderMock.getPath()).thenReturn("/path/to/" + name);
    when(((NodeImpl)folderMock).getIdentifier()).thenReturn(name + "Identifier");
    when(folderMock.hasProperty(NodeTypeConstants.EXO_DATE_CREATED)).thenReturn(true);
    Property createdDateProperty = mock(Property.class);
    when(createdDateProperty.getDate()).thenReturn(createdDate);
    when(folderMock.getProperty(NodeTypeConstants.EXO_DATE_CREATED)).thenReturn(createdDateProperty);
    when(folderMock.getName()).thenReturn(name);
    when(getNodeByIdentifier(session, name + "Identifier")).thenReturn(folderMock);
    when(getNodeByIdentifier(null, name + "Identifier")).thenReturn(folderMock);
    return folderMock;
  }

  private Node createFileMock(String name, Calendar createdDate, Session session) throws RepositoryException {
    Node fileMock = mock(NodeImpl.class);
    Property nameProperty = mock(Property.class);
    when(nameProperty.getString()).thenReturn(name);
    when(fileMock.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(nameProperty);
    when(fileMock.getName()).thenReturn(name);
    when(fileMock.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(fileMock.hasProperty("ecd:connected")).thenReturn(false);
    when(fileMock.getPath()).thenReturn("/path/to/" + name);
    when(((NodeImpl)fileMock).getIdentifier()).thenReturn(name + "FileIdentifier");
    when(fileMock.hasProperty(NodeTypeConstants.EXO_DATE_CREATED)).thenReturn(true);
    Property createdDateProperty = mock(Property.class);
    when(createdDateProperty.getDate()).thenReturn(createdDate);
    when(fileMock.getProperty(NodeTypeConstants.EXO_DATE_CREATED)).thenReturn(createdDateProperty);
    when(getNodeByIdentifier(session, name + "FileIdentifier")).thenReturn(fileMock);
    when(getNodeByIdentifier(null, name + "FileIdentifier")).thenReturn(fileMock);
    return fileMock;
  }

  private Node createSymlinkMock(String nodeIdentifier, String nodeName) throws RepositoryException {
    return createSymlinkMock(nodeIdentifier, nodeName, Calendar.getInstance());
  }

  private Node createSymlinkMock(String nodeIdentifier, String nodeName, Calendar createdDate) throws RepositoryException {
    Node symlink = mock(NodeImpl.class);
    when(symlink.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property symlinkUUIDProperty = mock(Property.class);
    when(symlinkUUIDProperty.getString()).thenReturn(nodeIdentifier);
    when(symlink.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(symlinkUUIDProperty);
    when(symlink.getName()).thenReturn(nodeName + ".lnk");
    when(symlink.getPath()).thenReturn("/path/to/" + nodeName);
    Property createdDateProperty = mock(Property.class);
    when(createdDateProperty.getDate()).thenReturn(createdDate);
    when(symlink.getProperty(NodeTypeConstants.EXO_DATE_CREATED)).thenReturn(createdDateProperty);
    when(symlink.hasProperty(NodeTypeConstants.EXO_DATE_CREATED)).thenReturn(true);
    when(((NodeImpl)symlink).getIdentifier()).thenReturn(nodeName + "LinkIdentifier");
    return symlink;
  }

  @After
  public void tearDown() throws Exception {
    JCR_DOCUMENTS_UTIL.reset();
  }

  @Test
  public void countNodeAccessListTest() throws RepositoryException {
    ExtendedNode extendedNode = mock(ExtendedNode.class);
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    lenient().when(aclIdentity.getUserId()).thenReturn("john");
    AccessControlEntry accessControlEntry = new AccessControlEntry("*:/spaces/testspace", PermissionType.READ);
    AccessControlList acl1 = new AccessControlList("admin", Arrays.asList(accessControlEntry));
    lenient().when(aclIdentity.isMemberOf(accessControlEntry.getMembershipEntry())).thenReturn(true);
    lenient().when(extendedNode.getACL()).thenReturn(acl1);
    //when
    Map<String, Boolean> accessList = jcrDocumentFileStorage.countNodeAccessList(extendedNode,aclIdentity);
    //then
    assertEquals(false, accessList.isEmpty());
    assertEquals(true, accessList.get("canAccess"));
    assertEquals(false, accessList.get("canEdit"));
    assertEquals(false, accessList.get("canDelete"));

    AccessControlEntry accessControlEntry1 = new AccessControlEntry("*:/spaces/testspace", PermissionType.SET_PROPERTY);
    AccessControlList acl2 = new AccessControlList("admin", Arrays.asList(accessControlEntry,accessControlEntry1));
    lenient().when(aclIdentity.isMemberOf(accessControlEntry1.getMembershipEntry())).thenReturn(true);
    lenient().when(extendedNode.getACL()).thenReturn(acl2);

    //when
    Map<String, Boolean> accessList1 = jcrDocumentFileStorage.countNodeAccessList(extendedNode,aclIdentity);

    //then
    assertEquals(false, accessList1.isEmpty());
    assertEquals(true, accessList1.get("canAccess"));
    assertEquals(true, accessList1.get("canEdit"));
  }
  
  @Test
  public void countNodeAccessListCountsAnAnyEntryForEveryUser() throws RepositoryException {
    ExtendedNode extendedNode = mock(ExtendedNode.class);
    AccessControlList acl =
                          new AccessControlList("john",
                                                Arrays.asList(new AccessControlEntry("any", PermissionType.READ),
                                                              new AccessControlEntry("any", PermissionType.ADD_NODE),
                                                              new AccessControlEntry("any", PermissionType.REMOVE)));
    when(extendedNode.getACL()).thenReturn(acl);

    Map<String, Boolean> accessList =
                                    jcrDocumentFileStorage.countNodeAccessList(extendedNode,
                                                                               new org.exoplatform.services.security.Identity("mary"));
    assertEquals(true, accessList.get("canAccess"));
    assertEquals(true, accessList.get("canEdit"));
    assertEquals(true, accessList.get("canDelete"));
  }

  @Test
  public void countNodeAccessListDoesNotGrantAccessFromAnAnyEntryWithoutRead() throws RepositoryException {
    ExtendedNode extendedNode = mock(ExtendedNode.class);
    // the JCR grants read only through an any:read entry
    when(extendedNode.getACL()).thenReturn(new AccessControlList("john",
                                                                 Arrays.asList(new AccessControlEntry("any",
                                                                                                      PermissionType.ADD_NODE))));

    Map<String, Boolean> accessList =
                                    jcrDocumentFileStorage.countNodeAccessList(extendedNode,
                                                                               new org.exoplatform.services.security.Identity("mary"));
    assertEquals(false, accessList.get("canAccess"));
    assertEquals(true, accessList.get("canEdit"));
  }

  @Test
  public void countNodeAccessListDoesNotGiveAShortcutItsCreatorTheOwnersRights() throws Exception {
    // in its creator's own personal folder, where the owner holds every right (D-33): the shortcut is owned by
    // its creator, its entries are copied from a read-only target
    NodeImpl symlink = ownedNode("/Users/b___/bo___/bob/Public/link", "bob", NodeTypeConstants.NT_FILE);
    when(symlink.getACL()).thenReturn(new AccessControlList("bob",
                                                            Arrays.asList(new AccessControlEntry("bob",
                                                                                                 PermissionType.READ))));
    when(symlink.isNodeType("exo:symlink")).thenReturn(true);

    Map<String, Boolean> accessList =
                                    jcrDocumentFileStorage.countNodeAccessList(symlink,
                                                                               new org.exoplatform.services.security.Identity("bob"));
    assertEquals(true, accessList.get("canAccess"));
    assertEquals(false, accessList.get("canEdit"));
    assertEquals(false, accessList.get("canDelete"));
  }

  @Test
  public void createFolderIsRefusedToANonOwnerWithOnlyAReadEntry() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("mary");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle("Reports")).thenReturn(true);
    ExtendedNode folderNode = mock(ExtendedNode.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(folderNode);
    when(folderNode.getACL()).thenReturn(new AccessControlList("john",
                                                               Arrays.asList(new AccessControlEntry("mary",
                                                                                                    PermissionType.READ))));

    assertThrows(IllegalAccessException.class,
                 () -> jcrDocumentFileStorage.createFolder(0L, "1", null, "Reports", aclIdentity));
    verify(folderNode, never()).addNode(anyString(), anyString());
  }

  @Test
  public void createNewVersion() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService,identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    Node node = mock(Node.class);
    Node contentNode = mock(Node.class);
    Version version = mock(Version.class);
    when(session.getNodeByUUID("123")).thenReturn(node);
    when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(true);
    when(node.isNodeType(NodeTypeConstants.MIX_VERSIONABLE)).thenReturn(true);
    when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(contentNode);
    when(contentNode.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(true);
    when(node.isNodeType(NodeTypeConstants.EXO_MODIFY)).thenReturn(true);
    when(node.isCheckedOut()).thenReturn(false);
    when(node.checkin()).thenReturn(version);
    when(node.getSession()).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileVersion(version, node, identityManager)).thenReturn(new FileVersion());
    jcrDocumentFileStorage.createNewVersion("123", "user", new ByteArrayInputStream("test".getBytes()));
    verify(node, times(1)).save();
    VERSION_HISTORY_UTILS.verify(() -> VersionHistoryUtils.createVersion(node), times(1));

  }

  @Test
  public void createNewVersionAddsVersionableMixinWhenMissing() throws Exception {
    // A file that isn't yet mix:versionable must be made versionable (and checked
    // out) before writing, otherwise the whole version write was silently skipped.
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    Node node = mock(Node.class);
    Node contentNode = mock(Node.class);
    when(session.getNodeByUUID("123")).thenReturn(node);
    when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(true);
    // Not versionable initially, then versionable after the mixin is added.
    when(node.isNodeType(NodeTypeConstants.MIX_VERSIONABLE)).thenReturn(false, true);
    when(node.canAddMixin(NodeTypeConstants.MIX_VERSIONABLE)).thenReturn(true);
    when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(contentNode);
    when(contentNode.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(true);
    when(node.isCheckedOut()).thenReturn(true);
    when(node.getSession()).thenReturn(session);

    jcrDocumentFileStorage.createNewVersion("123", "user", new ByteArrayInputStream("test".getBytes()));

    verify(node, times(1)).addMixin(NodeTypeConstants.MIX_VERSIONABLE);
    VERSION_HISTORY_UTILS.verify(() -> VersionHistoryUtils.createVersion(node), times(1));
  }

  @Test
  public void moveDocument() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService,identity)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);

    Node node = mock(Node.class);
    when(identity.getUserId()).thenReturn("user");
    Identity ownerIdentity = mock(Identity.class);
    when(identityManager.getIdentity(anyString())).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenReturn(node);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    when(node.canAddMixin(NodeTypeConstants.EXO_MODIFY)).thenReturn(true);
    when(node.getPath()).thenReturn("path");
    when(node.getName()).thenReturn("test.docx");
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn("nt:file");
    when(node.getPrimaryNodeType()).thenReturn(nodeType);
    when(session.itemExists(anyString())).thenReturn(false);
    when(node.getSession()).thenReturn(session);
    Workspace workspace = mock(Workspace.class);
    when(session.getWorkspace()).thenReturn(workspace);
    // A destination folder the user may add to (D-37)
    ExtendedNode destination = folderGranting("user", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    when(session.getItem("destPath")).thenReturn(destination);
    jcrDocumentFileStorage.moveDocument(1L, "123", "destPath", identity, null);
    verify(workspace, times(1)).move("path", "destPath/test.docx");
    verify(node, times(2)).save();

    clearInvocations(workspace);
    when(session.itemExists("destPath/test.docx")).thenReturn(true);
    Node destNode = mock(Node.class);
    when(session.getItem("destPath/test.docx")).thenReturn(destNode);
    when(destNode.isNodeType(NodeTypeConstants.MIX_VERSIONABLE)).thenReturn(true);
    assertThrows(ObjectAlreadyExistsException.class,
                 () -> jcrDocumentFileStorage.moveDocument(1L, "123", "destPath", identity, null));
    verify(workspace, times(0)).move(anyString(), anyString());

    when(session.itemExists("destPath/test.docx")).thenReturn(true);
    when(session.getItem("destPath/test(1).docx")).thenReturn(destNode);
    when(destNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    Property jcrProperty = mock(Property.class);
    when(destNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(jcrProperty);
    Value jcrValue = mock(Value.class);
    when(jcrProperty.getValue()).thenReturn(jcrValue);
    when(jcrValue.getString()).thenReturn("test.docx");
    when(destNode.getSession()).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.increaseNameIndex(anyString(), anyInt())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNewIndexedName(anyString(), anyString())).thenCallRealMethod();
    // the keep-both title is written through a system session once the move has committed: a node arriving in a
    // space's drive has lost its creator's entry, which would refuse the write to a mover who created it
    when(workspace.getName()).thenReturn("collaboration");
    SessionProvider systemSessionProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionProvider);
    Session systemSession = mock(Session.class);
    when(systemSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    Node systemDestNode = mock(Node.class);
    when(systemSession.getItem("destPath/test(1).docx")).thenReturn(systemDestNode);
    when(systemDestNode.hasProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(true);
    Property systemTitle = mock(Property.class);
    when(systemTitle.getString()).thenReturn("test.docx");
    when(systemDestNode.getProperty(NodeTypeConstants.EXO_TITLE)).thenReturn(systemTitle);
    jcrDocumentFileStorage.moveDocument(1L, "123", "destPath", identity, "keepBoth");
    verify(workspace, times(1)).move("path", "destPath/test(1).docx");
    InOrder keptBoth = inOrder(workspace, systemDestNode);
    keptBoth.verify(workspace).move("path", "destPath/test(1).docx");
    keptBoth.verify(systemDestNode).setProperty(NodeTypeConstants.EXO_TITLE, "test(1).docx");
    keptBoth.verify(systemDestNode).save();
    verify(destNode, never()).setProperty(eq(NodeTypeConstants.EXO_TITLE), anyString());
    verify(session, never()).save();
    verify(systemSessionProvider).close();

    Node srcNode = mock(Node.class);
    Node destContentNode = mock(Node.class);
    Node srcContentNode = mock(Node.class);
    when(session.getItem("destPath/test.docx")).thenReturn(destNode);
    when(session.getItem("path")).thenReturn(srcNode);
    when(destNode.isNodeType(NodeTypeConstants.MIX_VERSIONABLE)).thenReturn(true);
    when(destNode.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(destContentNode);
    when(srcNode.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(srcContentNode);
    when(srcContentNode.getProperty(NodeTypeConstants.JCR_DATA)).thenReturn(jcrProperty);
    when(jcrProperty.getValue()).thenReturn(jcrValue);
    when(jcrValue.getStream()).thenReturn(mock(InputStream.class));
    when(destNode.isNodeType(NodeTypeConstants.EXO_MODIFY)).thenReturn(true);
    when(destNode.isCheckedOut()).thenReturn(false);
    clearInvocations(session);
    jcrDocumentFileStorage.moveDocument(1L, "123", "destPath", identity, "createNewVersion");
    verify(destNode, times(1)).save();
    verify(srcNode, times(1)).remove();
    verify(destNode, times(1)).checkin();
    verify(destNode, times(2)).checkout();
    verify(session, times(1)).save();

    clearInvocations(workspace, session, systemDestNode);
    jcrDocumentFileStorage.moveDocument(session,1L, "123", "destPath", identity, "keepBoth");
    verify(workspace, times(1)).move("path", "destPath/test(1).docx");
    verify(systemDestNode).save();
    verify(session, never()).save();
  }

  @Test
  public void moveDocuments() throws RepositoryException {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);

    AbstractNode abstractNode = mock(AbstractNode.class);
    List<AbstractNode> documents = List.of(abstractNode);
    Map<String, Object> params = new HashMap<>();
    params.put("destPath", "destPath");
    params.put("ownerId", 1L);
    ActionData actionData = new ActionData();
    actionData.setActionType(ActionType.MOVE.name());
    actionData.setActionId("1");
    actionData.setIdentity(identity);
    actionData.setNumberOfItems(1);

    jcrDocumentFileStorage.moveDocuments(1, 1L, documents, "destPath", identity, 1L);
    verify(bulkStorageActionService, times(1)).executeBulkAction(repositoryService,
                                                                 jcrDocumentFileStorage,
                                                                 null,
                                                                 listenerService,
                                                                 null,
                                                                 documents,
                                                                 actionData,
                                                                 null,
                                                                 params,
                                                                 1L);


    Mockito.doThrow(new RuntimeException())
           .when(bulkStorageActionService)
           .executeBulkAction(repositoryService,
                              jcrDocumentFileStorage,
                              null,
                              listenerService,
                              null,
                              documents,
                              actionData,
                              null,
                              params,
                              1L);
    assertThrows(Exception.class, () -> jcrDocumentFileStorage.moveDocuments(1, 1L, documents, "destPath", identity, 1L));
  }

  /**
   * A download is started with the repository service, not with a session: the
   * action's thread opens the session it works with, and logs it out. The
   * session the storage opens to tell the documents the user reads is closed.
   */
  @Test
  public void downloadDocumentsLetsTheActionOpenItsOwnSession() throws Exception {
    SessionImpl session = mockUserSession(SHAREE);
    SessionProvider sessionProvider = JCRDocumentsUtil.getUserSessionProvider(repositoryService, SHAREE);
    ExtendedNode node = mock(ExtendedNode.class);
    when(node.getIdentifier()).thenReturn("doc");
    when(getNodeByIdentifier(session, "doc")).thenReturn(node);
    AbstractNode document = mock(AbstractNode.class);
    when(document.getId()).thenReturn("doc");
    List<AbstractNode> documents = List.of(document);
    ActionData actionData = new ActionData();
    actionData.setActionType(ActionType.DOWNLOAD.name());
    actionData.setActionId("5");
    actionData.setIdentity(SHAREE);
    actionData.setNumberOfItems(1);

    jcrDocumentFileStorage.downloadDocuments(5, documents, SHAREE, 1L);

    ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
    ArgumentCaptor<ActionData> started = ArgumentCaptor.forClass(ActionData.class);
    verify(bulkStorageActionService, times(1)).executeBulkAction(eq(repositoryService),
                                                                 eq(jcrDocumentFileStorage),
                                                                 isNull(),
                                                                 eq(listenerService),
                                                                 isNull(),
                                                                 eq(documents),
                                                                 started.capture(),
                                                                 isNull(),
                                                                 params.capture(),
                                                                 eq(1L));
    assertEquals(actionData, started.getValue());
    // the selection is recorded with its space, none for a personal document
    assertEquals(Map.of("doc", 0L), started.getValue().getReadSpaces());
    assertTrue(params.getValue().containsKey(ActionThread.DOWNLOAD_SKIP_TARGET));
    assertTrue(params.getValue().get(ActionThread.DOWNLOAD_SPACE_CHECK) instanceof DownloadSpaceCheck);
    verify(sessionProvider).close();
  }

  /**
   * A selected document whose space cannot be read fails the start closed: no
   * action is started, the caller is told, and the session that read the
   * selection is closed. Mutant: the failure swallowed, the start answered as
   * started.
   */
  @Test
  public void downloadDocumentsFailsClosedWhenASelectedDocumentsSpaceCannotBeRead() throws Exception {
    SessionImpl session = mockUserSession(SHAREE);
    SessionProvider sessionProvider = JCRDocumentsUtil.getUserSessionProvider(repositoryService, SHAREE);
    ExtendedNode node = mock(ExtendedNode.class);
    when(node.getIdentifier()).thenReturn("doc");
    when(getNodeByIdentifier(session, "doc")).thenReturn(node);
    when(spaceGuard.getDocumentSpace(node)).thenThrow(new RepositoryException("unreadable"));
    AbstractNode document = mock(AbstractNode.class);
    when(document.getId()).thenReturn("doc");
    List<AbstractNode> documents = List.of(document);

    IllegalStateException failure = assertThrows(IllegalStateException.class,
                                                 () -> jcrDocumentFileStorage.downloadDocuments(5, documents, SHAREE, 1L));

    assertTrue(failure.getCause() instanceof RepositoryException);
    verify(bulkStorageActionService, never()).executeBulkAction(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyLong());
    verify(sessionProvider).close();
  }

  /**
   * When no document of the download is left the user can read, the download is
   * refused as one of a missing document: no action is started, and the session
   * that told so is closed all the same.
   */
  @Test
  public void downloadDocumentsClosesItsSessionWhenNoDocumentIsReadable() throws Exception {
    SessionImpl session = mockUserSession(SHAREE);
    SessionProvider sessionProvider = JCRDocumentsUtil.getUserSessionProvider(repositoryService, SHAREE);
    when(getNodeByIdentifier(session, "doc")).thenReturn(null);
    AbstractNode document = mock(AbstractNode.class);
    when(document.getId()).thenReturn("doc");
    List<AbstractNode> documents = List.of(document);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.downloadDocuments(5, documents, SHAREE, 1L));

    verify(sessionProvider).close();
    verify(bulkStorageActionService, never()).executeBulkAction(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyLong());
  }

  @Test
  public void importDocuments() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    Identity ownerIdentity = mock(Identity.class);
    UploadResource uploadResource = mock(UploadResource.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity))
                      .thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);

    ActionData actionData = new ActionData();
    actionData.setActionType(ActionType.IMPORT_ZIP.name());
    actionData.setActionId("1");
    actionData.setIdentity(identity);
    actionData.setParentFolderName("documents");
    actionData.setTempFolderPath(System.getProperty("java.io.tmpdir") + File.separator + "temp_import1");
    when(JCRDocumentsUtil.getFolderLink(any(), any())).thenReturn(null);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    NodeImpl parentNodeImp = mock(NodeImpl.class);
    when(parentNodeImp.getName()).thenReturn("documents");
    when(parentNodeImp.getPath()).thenReturn("/documents/path");
    when(parentNodeImp.getIdentifier()).thenReturn("parent-id");
    when(parentNodeImp.getNode(any())).thenReturn(parentNodeImp);
    when(uploadService.getUploadResource(any())).thenReturn(uploadResource);
    when(uploadResource.getEstimatedSize()).thenReturn(123456D);
    actionData.setSize(123456D);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       null,
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenReturn(parentNodeImp);
    jcrDocumentFileStorage.importFiles("1", null, null, null, null, null, identity, "1", 1L);
    verify(bulkStorageActionService, times(1)).executeBulkAction(repositoryService,
                                                                 jcrDocumentFileStorage,
                                                                 null,
                                                                 listenerService,
                                                                 uploadService,
                                                                 null,
                                                                 actionData,
                                                                 "parent-id",
                                                                 null,
                                                                 1L);

  }

  /**
   * Sharing a shortcut follows it to its target, which is refused as a missing
   * node when it is in the trash, but for a platform administrator. Out of the
   * trash, the sharing goes on to the shortcut it adds to the destination.
   */
  @Test
  public void shareDocumentRefusesAShortcutToATrashedNodeToAnyoneButAnAdministrator() throws Exception {
    Session systemSession = mock(Session.class);
    Identity destination = mock(Identity.class);
    org.exoplatform.services.security.Identity user = mock(org.exoplatform.services.security.Identity.class);
    Node rootNode = mock(Node.class);
    Node sharedNode = mock(Node.class);
    Node shortcut = mock(Node.class);
    Node target = mock(Node.class);
    Property targetId = mock(Property.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    when(identityManager.getIdentity("1")).thenReturn(destination);
    when(destination.getProviderId()).thenReturn("USER");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "shortcutId")).thenReturn(shortcut);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "targetId")).thenReturn(target);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       destination,
                                                                       systemSession))
                      .thenReturn(rootNode);
    when(rootNode.getNode("Documents")).thenReturn(rootNode);
    when(rootNode.addNode("Shared")).thenReturn(sharedNode);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    when(shortcut.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(targetId);
    when(targetId.getString()).thenReturn("targetId");
    when(target.getName()).thenReturn("target");
    when(trashStorage.isInTrash(target)).thenReturn(true);

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> jcrDocumentFileStorage.shareDocument("shortcutId", 1L, user, false));
    assertTrue(refusal.getCause() instanceof ObjectNotFoundException);
    verify(sharedNode, never()).addNode(anyString(), anyString());

    assertNotRefusedAsMissing(() -> jcrDocumentFileStorage.shareDocument("shortcutId", 1L, ADMINISTRATOR, false));
    verify(sharedNode, times(1)).addNode("target", NodeTypeConstants.EXO_SYMLINK);

    when(trashStorage.isInTrash(target)).thenReturn(false);
    assertNotRefusedAsMissing(() -> jcrDocumentFileStorage.shareDocument("shortcutId", 1L, user, false));
    verify(sharedNode, times(2)).addNode("target", NodeTypeConstants.EXO_SYMLINK);
  }

  /**
   * The sharing goes on past the lookup, to collaborators the test does not
   * wire: it may fail there, but not as a node that is missing.
   */
  private static void assertNotRefusedAsMissing(Runnable action) {
    try {
      action.run();
    } catch (IllegalStateException e) {
      assertFalse(e.getCause() instanceof ObjectNotFoundException);
    }
  }

  /**
   * An import into a folder in the trash is answered as one into a missing
   * folder to everyone but a platform administrator, and no action is started.
   * The session that reads the folder is closed whatever the outcome: the import
   * opens a session of its own. Out of the trash, the folder takes the import.
   */
  @Test
  public void importFilesRefusesATrashedFolderToAnyoneButAnAdministrator() throws Exception {
    SessionImpl shareeSession = mockUserSession(SHAREE);
    SessionImpl adminSession = mockUserSession(ADMINISTRATOR);
    SessionProvider shareeProvider = JCRDocumentsUtil.getUserSessionProvider(repositoryService, SHAREE);
    SessionProvider adminProvider = JCRDocumentsUtil.getUserSessionProvider(repositoryService, ADMINISTRATOR);
    NodeImpl folder = mock(NodeImpl.class);
    when(folder.getIdentifier()).thenReturn("folderIdentifier");
    when(shareeSession.getNodeByIdentifier("folderIdentifier")).thenReturn(folder);
    when(adminSession.getNodeByIdentifier("folderIdentifier")).thenReturn(folder);
    when(uploadService.getUploadResource(any())).thenReturn(mock(UploadResource.class));
    when(trashStorage.isInTrash(folder)).thenReturn(true);

    assertTrue("a user who is not an administrator", importIsRefused(SHAREE));
    verify(shareeProvider).close();
    verify(bulkStorageActionService, never()).executeBulkAction(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyLong());

    assertFalse("a platform administrator", importIsRefused(ADMINISTRATOR));
    verify(adminProvider).close();
    verifyImportStartedFor(ADMINISTRATOR);

    when(trashStorage.isInTrash(folder)).thenReturn(false);
    assertFalse("the user, once the folder is restored", importIsRefused(SHAREE));
    verify(shareeProvider, times(2)).close();
    verifyImportStartedFor(SHAREE);
  }

  /** The import of the identity is started once, with the repository service and the folder's identifier. */
  private void verifyImportStartedFor(org.exoplatform.services.security.Identity user) {
    verify(bulkStorageActionService).executeBulkAction(eq(repositoryService),
                                                       any(),
                                                       any(),
                                                       any(),
                                                       any(),
                                                       any(),
                                                       argThat((ActionData data) -> data.getIdentity() == user),
                                                       eq("folderIdentifier"),
                                                       any(),
                                                       eq(1L));
  }

  private boolean importIsRefused(org.exoplatform.services.security.Identity user) throws Exception {
    try {
      jcrDocumentFileStorage.importFiles("1", null, null, "folderIdentifier", null, null, user, "1", 1L);
      return false;
    } catch (ObjectNotFoundException e) {
      return true;
    }
  }

  @Test
  public void TestUpdatePermission() throws RepositoryException {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    org.exoplatform.social.core.identity.model.Identity identity = mock(org.exoplatform.social.core.identity.model.Identity.class);
    org.exoplatform.social.core.identity.model.Identity identity1 = mock(org.exoplatform.social.core.identity.model.Identity.class);
    org.exoplatform.social.core.identity.model.Identity spaceIdentity = mock(org.exoplatform.social.core.identity.model.Identity.class);
    Space space = mock(Space.class);
    when(identity.getProviderId()).thenReturn("group");
    when(identity.getRemoteId()).thenReturn("/platform/users");
    when(identity1.getProviderId()).thenReturn("user");
    when(identity1.getRemoteId()).thenReturn("John");
    when(aclIdentity.getUserId()).thenReturn("user");
    when(spaceIdentity.getProviderId()).thenReturn("space");
    when(spaceIdentity.getRemoteId()).thenReturn("spaceTest");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    lenient().when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    lenient().when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    ExtendedNode node = mock(ExtendedNode.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    lenient().when(spaceService.getSpaceByPrettyName(spaceIdentity.getRemoteId())).thenReturn(space);
    lenient().when(spaceService.getSpaceByGroupId(anyString())).thenReturn(space);
    lenient().when(identityManager.getOrCreateUserIdentity(anyString())).thenReturn(identity1);
    lenient().when(identity1.getId()).thenReturn("1");
    lenient().when(space.getGroupId()).thenReturn("/spaces/spaceTest");
    lenient().when(space.getId()).thenReturn("2");
    lenient().when(node.canAddMixin(NodeTypeConstants.EXO_DATE_MODIFIED)).thenReturn(true);
    lenient().when(node.canAddMixin(NodeTypeConstants.EXO_LAST_MODIFIED_DATE)).thenReturn(true);
    lenient().when(node.canAddMixin(NodeTypeConstants.EXO_PRIVILEGEABLE)).thenReturn(true);
    lenient().when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(true);
    NodePermission nodePermission = new NodePermission();
    // permissionsList including group permission
    List<PermissionEntry> permissionsList = new ArrayList<>();
    permissionsList.add(new PermissionEntry(identity, "read", null));
    permissionsList.add(new PermissionEntry(identity1, "edit", null));
    // permissionsList including space manager and redactor permission
    permissionsList.add(new PermissionEntry(spaceIdentity, "edit", PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name()));
    nodePermission.setPermissions(permissionsList);
    when(node.getACL()).thenReturn(new AccessControlList("root", new ArrayList<>()));
    //When
    jcrDocumentFileStorage.updatePermissions("123",  nodePermission, aclIdentity);
    //Then
    verify(node).setPermissions(argThat((Map<String, String[]> map) -> map.containsKey("*:/platform/administrators") && Arrays.equals(map.get("*:/platform/administrators"),PermissionType.ALL)));
    verify(node).setPermissions(argThat((Map<String, String[]> map) -> map.containsKey("*:/platform/users") && Arrays.equals(map.get("*:/platform/users"),new String[]{"read"})));
    verify(node).setPermissions(argThat((Map<String, String[]> map) -> map.containsKey("John") && Arrays.equals(map.get("John"),PermissionType.ALL)));
    //
    verify(node).setPermissions(argThat((Map<String, String[]> map) -> map.containsKey("redactor:/spaces/spaceTest") && Arrays.equals(map.get("redactor:/spaces/spaceTest"),PermissionType.ALL)));
    verify(node).setPermissions(argThat((Map<String, String[]> map) -> map.containsKey("manager:/spaces/spaceTest") && Arrays.equals(map.get("redactor:/spaces/spaceTest"),PermissionType.ALL)));

    AccessControlList existingAccessList = new AccessControlList("root", new ArrayList<>());
    existingAccessList.addPermissions("removedUserCollaborator", new String[]{"read"});
    String spaceGroupId = "/spaces/removedSpaceCollaborator";
    existingAccessList.addPermissions("*:" + spaceGroupId, new String[]{"read"});
    when(node.getACL()).thenReturn(existingAccessList);
    when(spaceService.getSpaceByGroupId(spaceGroupId)).thenReturn(space);
    when(space.getPrettyName()).thenReturn("removedSpaceCollaborator");
    when(identityManager.getOrCreateSpaceIdentity(space.getPrettyName())).thenReturn(spaceIdentity);
    when(spaceIdentity.getId()).thenReturn("3");
    Identity userIdentity = mock(Identity.class);
    when(identityManager.getOrCreateUserIdentity("removedUserCollaborator")).thenReturn(userIdentity);
    when(userIdentity.getId()).thenReturn("4");
    //when
    jcrDocumentFileStorage.updatePermissions("123",  nodePermission, aclIdentity);
    //
    assertEquals(2, nodePermission.getToUnShare().size());
    assertTrue(nodePermission.getToUnShare().containsKey(3L));
    assertTrue(nodePermission.getToUnShare().containsKey(4L));

    // A requested membership that has a stored form is written as that form,
    // at the permission the request gives the membership; a stored form of a
    // membership the request does not write is not written
    clearInvocations(node);
    Set<String> managerForm = Set.of("manager:/spaces/spaceTest");
    jcrDocumentFileStorage.updatePermissions("123",
                                             nodePermission,
                                             aclIdentity,
                                             Map.of("*:/platform/users",
                                                    Set.of("member:/platform/users"),
                                                    "manager:/spaces/spaceTest",
                                                    managerForm,
                                                    "redactor:/spaces/spaceTest",
                                                    managerForm,
                                                    "publisher:/spaces/spaceTest",
                                                    managerForm,
                                                    "*:/spaces/notRequested",
                                                    Set.of("member:/spaces/notRequested")));
    verify(node).setPermissions(argThat((Map<String, String[]> map) -> Arrays.equals(map.get("manager:/spaces/spaceTest"),
                                                                                     PermissionType.ALL)
        && !map.containsKey("redactor:/spaces/spaceTest") && !map.containsKey("publisher:/spaces/spaceTest")
        && Arrays.equals(map.get("member:/platform/users"), new String[] { "read" })
        && !map.containsKey("*:/platform/users")
        && !map.containsKey("member:/spaces/notRequested")
        && Arrays.equals(map.get("John"), PermissionType.ALL)));
  }
  
  /**
   * A space stored as its whole group (view) and its managers (edit), saved
   * with both roles, keeps both and is not unshared; saved with its managers'
   * role only, its whole group goes and the space is unshared, its link in
   * the space's shared folder removed.
   */
  @Test
  public void TestUpdatePermissionKeepsBothRolesOfASpace() throws RepositoryException {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    org.exoplatform.social.core.identity.model.Identity spaceIdentity = mock(org.exoplatform.social.core.identity.model.Identity.class);
    Space space = mock(Space.class);
    when(spaceIdentity.getProviderId()).thenReturn("space");
    when(spaceIdentity.getRemoteId()).thenReturn("b");
    lenient().when(spaceIdentity.getId()).thenReturn("5");
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    lenient().when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    lenient().when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    ExtendedNode node = mock(ExtendedNode.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    lenient().when(spaceService.getSpaceByPrettyName("b")).thenReturn(space);
    lenient().when(spaceService.getSpaceByGroupId("/spaces/b")).thenReturn(space);
    lenient().when(space.getGroupId()).thenReturn("/spaces/b");
    lenient().when(space.getPrettyName()).thenReturn("b");
    lenient().when(identityManager.getOrCreateSpaceIdentity("b")).thenReturn(spaceIdentity);
    lenient().when(node.canAddMixin(NodeTypeConstants.EXO_PRIVILEGEABLE)).thenReturn(true);
    AccessControlList storedAccessList = new AccessControlList("root", new ArrayList<>());
    storedAccessList.addPermissions("*:/spaces/b", new String[] { PermissionType.READ });
    storedAccessList.addPermissions("manager:/spaces/b", PermissionType.ALL);
    when(node.getACL()).thenReturn(storedAccessList);
    NodePermission bothRoles = new NodePermission();
    bothRoles.setPermissions(List.of(new PermissionEntry(spaceIdentity, "edit", PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name()),
                                     new PermissionEntry(spaceIdentity, "read", PermissionRole.ALL.name())));

    jcrDocumentFileStorage.updatePermissions("123", bothRoles, aclIdentity);

    // A managers' role sent with no stored form is written as the space's managers, redactors and publishers
    verify(node).setPermissions(argThat((Map<String, String[]> map) -> Arrays.equals(map.get("*:/spaces/b"), new String[] { PermissionType.READ })
        && Arrays.equals(map.get("manager:/spaces/b"), PermissionType.ALL)
        && Arrays.equals(map.get("redactor:/spaces/b"), PermissionType.ALL)
        && Arrays.equals(map.get("publisher:/spaces/b"), PermissionType.ALL)));
    assertTrue(bothRoles.getToUnShare().isEmpty());

    NodePermission managersOnly = new NodePermission();
    managersOnly.setPermissions(List.of(new PermissionEntry(spaceIdentity, "edit", PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name())));
    jcrDocumentFileStorage.updatePermissions("123", managersOnly, aclIdentity);
    assertTrue(managersOnly.getToUnShare().containsKey(5L));
  }

  private Session getMockedSession(org.exoplatform.services.security.Identity identity) throws RepositoryException {
    SessionProvider systemSessionprovider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionprovider);

    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity))
                      .thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    when(systemSessionprovider.getSession("collaboration", manageableRepository)).thenReturn(session);
    return session;
  }

  @Test
  public void hasEditPermissions() throws RepositoryException {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    Session session = getMockedSession(identity);
    Node node = mock(Node.class);
    when(node.getPath()).thenReturn("path");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenReturn(true, false);
    assertTrue(jcrDocumentFileStorage.hasEditPermissions("123", identity));
    assertFalse(jcrDocumentFileStorage.hasEditPermissions("123", identity));
  }
  
  @Test
  public void getDocumentDownloadItem() throws RepositoryException {
    Session session = getMockedSession(null);
    NodeImpl node = mock(NodeImpl.class);
    Node contentNode = mock(Node.class);
    when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(true);
    when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(contentNode);
    when(contentNode.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(true);
    InputStream inputStream = new ByteArrayInputStream("test".getBytes());
    Property dataProperty = mock(Property.class);
    Value dataValue = mock(Value.class);
    when(dataProperty.getValue()).thenReturn(dataValue);
    Property mimeTypeProperty = mock(Property.class);
    Value mimeTypeValue = mock(Value.class);
    when(dataProperty.getValue()).thenReturn(dataValue);
    when(dataValue.getStream()).thenReturn(inputStream);
    when(dataProperty.getStream()).thenReturn(inputStream);
    when(mimeTypeProperty.getValue()).thenReturn(mimeTypeValue);
    when(mimeTypeValue.getString()).thenReturn("application/pdf");
    when(contentNode.getProperty(NodeTypeConstants.JCR_DATA)).thenReturn(dataProperty);
    when(contentNode.getProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(mimeTypeProperty);
    when(node.getIdentifier()).thenReturn("123");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toDownloadItem(node)).thenCallRealMethod();
    DownloadItem downloadItem = jcrDocumentFileStorage.getDocumentDownloadItem("123");
    assertNotNull(downloadItem);
  }

  @Test
  public void getDocumentDownloadInfoReadsNoContent() throws RepositoryException {
    SessionProvider systemSessionProvider = mockSystemSessionProvider();
    Session session = systemSessionProvider.getSession("collaboration", repositoryService.getCurrentRepository());
    NodeImpl node = mock(NodeImpl.class);
    Node contentNode = mock(Node.class);
    when(node.getIdentifier()).thenReturn("123");
    when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(true);
    when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(contentNode);
    when(contentNode.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(true);
    Property dataProperty = mock(Property.class);
    when(dataProperty.getStream()).thenReturn(new ByteArrayInputStream("content".getBytes()));
    when(contentNode.getProperty(NodeTypeConstants.JCR_DATA)).thenReturn(dataProperty);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getTitle(node)).thenReturn("document.pdf");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toDownloadInfo(node)).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toDownloadItem(node)).thenCallRealMethod();
    UTILS.when(() -> Utils.getStringProperty(contentNode, NodeTypeConstants.JCR_MIME_TYPE)).thenReturn("application/pdf");

    DownloadItem downloadInfo = jcrDocumentFileStorage.getDocumentDownloadInfo("123");

    assertEquals("123", downloadInfo.getItemId());
    assertEquals("document.pdf", downloadInfo.getItemName());
    assertEquals("application/pdf", downloadInfo.getMimeType());
    assertNull(downloadInfo.getItemContent());
    verify(contentNode, never()).hasProperty(NodeTypeConstants.JCR_DATA);
    verify(contentNode, never()).getProperty(NodeTypeConstants.JCR_DATA);
    verify(systemSessionProvider).close();
  }

  @Test
  public void aPublicLinkServesNoNodeInTheTrashAndServesItAgainOnceItIsRestored() throws RepositoryException {
    SessionProvider systemSessionProvider = mockSystemSessionProvider();
    Session session = systemSessionProvider.getSession("collaboration", repositoryService.getCurrentRepository());
    NodeImpl node = mock(NodeImpl.class);
    when(node.getIdentifier()).thenReturn("trashed-1");
    when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(false);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "trashed-1")).thenReturn(node);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getTitle(node)).thenReturn("report.pdf");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toDownloadInfo(node)).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toDownloadItem(node)).thenCallRealMethod();
    when(trashStorage.isInTrash(node)).thenReturn(true);

    // Answered as a missing node, whose endpoints answer 404, with nothing read
    assertNull(jcrDocumentFileStorage.getDocumentDownloadInfo("trashed-1"));
    assertNull(jcrDocumentFileStorage.getDocumentDownloadItem("trashed-1"));
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.toDownloadInfo(node), never());
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.toDownloadItem(node), never());

    // A restore keeps the node's id: the same link serves it again
    when(trashStorage.isInTrash(node)).thenReturn(false);
    assertEquals("report.pdf", jcrDocumentFileStorage.getDocumentDownloadInfo("trashed-1").getItemName());
    assertEquals("report.pdf", jcrDocumentFileStorage.getDocumentDownloadItem("trashed-1").getItemName());
  }

  @Test
  public void getDocumentDownloadInfoOfAFolder() throws RepositoryException {
    SessionProvider systemSessionProvider = mockSystemSessionProvider();
    Session session = systemSessionProvider.getSession("collaboration", repositoryService.getCurrentRepository());
    NodeImpl node = mock(NodeImpl.class);
    when(node.getIdentifier()).thenReturn("456");
    when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(false);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "456")).thenReturn(node);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getTitle(node)).thenReturn("folder");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toDownloadInfo(node)).thenCallRealMethod();

    DownloadItem downloadInfo = jcrDocumentFileStorage.getDocumentDownloadInfo("456");

    assertEquals("folder", downloadInfo.getItemName());
    assertNull(downloadInfo.getMimeType());
    assertNull(downloadInfo.getItemContent());
    assertNull(jcrDocumentFileStorage.getDocumentDownloadInfo("789"));
    verify(systemSessionProvider, times(2)).close();
  }

  /**
   * A public link's file is handed with its content open, read as it is sent,
   * and the system session it is read through is closed with it, once.
   */
  @Test
  public void openDocumentDownloadHandsTheContentOpenAndClosesTheSessionWithIt() throws Exception {
    SessionProvider systemSessionProvider = mockSystemSessionProvider();
    Session session = systemSessionProvider.getSession("collaboration", repositoryService.getCurrentRepository());
    NodeImpl node = mock(NodeImpl.class);
    Node contentNode = mock(Node.class);
    when(node.getIdentifier()).thenReturn("123");
    when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(true);
    when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(contentNode);
    when(contentNode.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(true);
    Property dataProperty = mock(Property.class);
    when(dataProperty.getStream()).thenReturn(new ByteArrayInputStream("content".getBytes()));
    when(dataProperty.getLength()).thenReturn(7L);
    when(contentNode.getProperty(NodeTypeConstants.JCR_DATA)).thenReturn(dataProperty);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getTitle(node)).thenReturn("report.pdf");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toDownloadInfo(node)).thenCallRealMethod();
    UTILS.when(() -> Utils.getStringProperty(contentNode, NodeTypeConstants.JCR_MIME_TYPE)).thenReturn("application/pdf");

    DownloadContent download = jcrDocumentFileStorage.openDocumentDownload("123");

    assertEquals("123", download.itemId());
    assertEquals("report.pdf", download.itemName());
    assertEquals("application/pdf", download.mimeType());
    assertEquals("the length is read from the stored content", 7, download.size());
    verify(systemSessionProvider, never()).close();
    assertEquals("content", new String(download.content().readAllBytes()));
    download.close();
    verify(systemSessionProvider, times(1)).close();
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.toDownloadItem(node), never());
  }

  /**
   * A folder is handed with no content, and a node in the trash, a missing
   * node or one that cannot be read as no document; the session is closed
   * each time.
   */
  @Test
  public void openDocumentDownloadOfAFolderOpensNothingAndOfATrashedNodeAnswersNone() throws Exception {
    SessionProvider systemSessionProvider = mockSystemSessionProvider();
    Session session = systemSessionProvider.getSession("collaboration", repositoryService.getCurrentRepository());
    NodeImpl folder = mock(NodeImpl.class);
    when(folder.getIdentifier()).thenReturn("456");
    when(folder.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(false);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "456")).thenReturn(folder);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getTitle(folder)).thenReturn("Folder");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toDownloadInfo(folder)).thenCallRealMethod();

    DownloadContent download = jcrDocumentFileStorage.openDocumentDownload("456");
    assertEquals("Folder", download.itemName());
    assertNull(download.mimeType());
    assertNull(download.content());
    assertEquals(-1, download.size());
    verify(systemSessionProvider, times(1)).close();

    when(trashStorage.isInTrash(folder)).thenReturn(true);
    assertNull(jcrDocumentFileStorage.openDocumentDownload("456"));
    verify(systemSessionProvider, times(2)).close();

    assertNull(jcrDocumentFileStorage.openDocumentDownload("789"));
    verify(systemSessionProvider, times(3)).close();

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "broken")).thenThrow(new IllegalStateException("broken"));
    assertNull(jcrDocumentFileStorage.openDocumentDownload("broken"));
    verify(systemSessionProvider, times(4)).close();

    // A version is told by the file it versions: a version of a trashed file
    // is answered as a missing node, and served once the file is restored
    NodeImpl version = mock(NodeImpl.class);
    Node versionedFile = mock(Node.class);
    org.exoplatform.services.jcr.impl.core.SessionImpl versionSession = mock(org.exoplatform.services.jcr.impl.core.SessionImpl.class);
    when(version.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)).thenReturn(true);
    Property frozenUuid = mock(Property.class);
    when(frozenUuid.getString()).thenReturn("file-id");
    when(version.getProperty(NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn(frozenUuid);
    when(version.getSession()).thenReturn(versionSession);
    when(versionSession.getNodeByUUID("file-id")).thenReturn(versionedFile);
    when(version.getIdentifier()).thenReturn("version-id");
    when(version.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(false);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "version-id")).thenReturn(version);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getTitle(version)).thenReturn("1");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toDownloadInfo(version)).thenCallRealMethod();
    when(trashStorage.isInTrash(versionedFile)).thenReturn(true);
    assertNull(jcrDocumentFileStorage.openDocumentDownload("version-id"));
    // The check of a download and the link page's information judge it alike
    assertNull(jcrDocumentFileStorage.getDocumentDownloadInfo("version-id"));
    when(trashStorage.isInTrash(versionedFile)).thenReturn(false);
    assertEquals("1", jcrDocumentFileStorage.openDocumentDownload("version-id").itemName());
    assertEquals("1", jcrDocumentFileStorage.getDocumentDownloadInfo("version-id").getItemName());
  }

  /**
   * A public link's archive leaves out every shortcut target outside the node
   * the link names, a sibling sharing its name's start and an ancestor
   * included, a target whose path cannot be read, and a target in the trash;
   * it keeps a target inside, the node itself included, whose second walk the
   * walk's own cycle stop ends.
   */
  @Test
  public void aPublicArchiveLeavesOutEveryShortcutTargetOutsideTheLinkedFolder() throws Exception {
    DownloadWalkFilter filter = jcrDocumentFileStorage.publicArchiveFilter("/space1/Shared");

    assertFalse(filter.test(nodeAt("/space1/Shared/Sub/inside.txt")));
    assertFalse(filter.test(nodeAt("/space1/Shared")));
    assertTrue(filter.test(nodeAt("/space1/Elsewhere/outside.txt")));
    assertTrue(filter.test(nodeAt("/space1/Shared2/sibling.txt")));
    assertTrue(filter.test(nodeAt("/space1/Shared[2]/same-name-sibling.txt")));
    assertTrue(filter.test(nodeAt("/space1")));
    assertTrue(filter.test(nodeAt("/space2/protected.txt")));

    Node unreadable = mock(Node.class);
    when(unreadable.getPath()).thenThrow(new RepositoryException("cannot read the path"));
    assertTrue(filter.test(unreadable));

    Node trashed = nodeAt("/space1/Shared/trashed.txt");
    when(trashStorage.isInTrash(trashed)).thenReturn(true);
    assertTrue(filter.test(trashed));
    Node untellable = nodeAt("/space1/Shared/untellable.txt");
    when(trashStorage.isInTrash(untellable)).thenThrow(new RepositoryException("cannot tell"));
    assertTrue(filter.test(untellable));
  }

  /**
   * The bound of a link that names a shortcut, which the REST accepts and no
   * screen creates, is the shortcut's target; one whose target is gone keeps
   * its own path, under which its walk finds nothing to archive.
   */
  @Test
  public void theLinkedPathOfAShortcutIsItsTarget() throws Exception {
    assertEquals("/space1/Shared", JCRDocumentFileStorage.linkedPath(nodeAt("/space1/Shared")));

    Session session = mock(Session.class);
    Node shortcut = nodeAt("/space2/link");
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    when(shortcut.getSession()).thenReturn(session);
    Property uuid = mock(Property.class);
    when(uuid.getString()).thenReturn("target-id");
    when(shortcut.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(uuid);
    Node target = nodeAt("/space1/Shared");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "target-id")).thenReturn(target, (Node) null);

    assertEquals("/space1/Shared", JCRDocumentFileStorage.linkedPath(shortcut));
    assertEquals("/space2/link", JCRDocumentFileStorage.linkedPath(shortcut));
  }

  /**
   * A version is in the trash while the file it versions is, as the reads of a
   * public link judge it, and so is a version whose file is gone: a link on it
   * is then reported as absent.
   */
  @Test
  public void aVersionIsInTheTrashWhileTheFileItVersionsIs() throws Exception {
    SessionProvider systemSessionProvider = mockSystemSessionProvider();
    org.exoplatform.services.jcr.core.ExtendedSession session = mock(org.exoplatform.services.jcr.core.ExtendedSession.class);
    when(systemSessionProvider.getSession("collaboration", repositoryService.getCurrentRepository())).thenReturn(session);
    NodeImpl version = mock(NodeImpl.class);
    Node versionedFile = mock(Node.class);
    org.exoplatform.services.jcr.impl.core.SessionImpl versionSession = mock(org.exoplatform.services.jcr.impl.core.SessionImpl.class);
    when(version.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)).thenReturn(true);
    Property frozenUuid = mock(Property.class);
    when(frozenUuid.getString()).thenReturn("file-id");
    when(version.getProperty(NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn(frozenUuid);
    when(version.getSession()).thenReturn(versionSession);
    when(versionSession.getNodeByUUID("file-id")).thenReturn(versionedFile);
    when(session.getNodeByIdentifier("version-id")).thenReturn(version);

    when(trashStorage.isInTrash(versionedFile)).thenReturn(true);
    assertTrue(jcrDocumentFileStorage.isDocumentInTrash("version-id"));
    when(trashStorage.isInTrash(versionedFile)).thenReturn(false);
    assertFalse(jcrDocumentFileStorage.isDocumentInTrash("version-id"));
    when(versionSession.getNodeByUUID("file-id")).thenThrow(new ItemNotFoundException("gone"));
    assertTrue(jcrDocumentFileStorage.isDocumentInTrash("version-id"));
  }

  private static Node nodeAt(String path) throws RepositoryException {
    Node node = mock(Node.class);
    when(node.getPath()).thenReturn(path);
    return node;
  }

  private SessionProvider mockSystemSessionProvider() throws RepositoryException {
    SessionProvider systemSessionProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemSessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(systemSessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    return systemSessionProvider;
  }

  @Test
  public void downloadFolder() throws Exception {
    org.exoplatform.services.security.Identity identity = new org.exoplatform.services.security.Identity("mary");
    Session session = mock(Session.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.openUserSession(repositoryService, identity)).thenReturn(session);
    Node node = mock(Node.class);
    when(node.getPath()).thenReturn("/space1/Shared");
    Node parentNode = mock(Node.class);
    when(parentNode.getPath()).thenReturn("parentPath");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    when(node.getParent()).thenReturn(parentNode);
    JCR_DOCUMENTS_UTIL.clearInvocations();
    String zipPath = jcrDocumentFileStorage.downloadFolder("123", identity);
    assertNotNull(zipPath);
    new File(zipPath).delete();
    // The walk is given the bound of the linked folder
    org.mockito.ArgumentCaptor<DownloadWalkFilter> filter = org.mockito.ArgumentCaptor.forClass(DownloadWalkFilter.class);
    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.createTempFilesAndFolders(eq(node),
                                                                              eq(""),
                                                                              eq(""),
                                                                              anyString(),
                                                                              nullable(String.class),
                                                                              filter.capture()));
    assertTrue("a target outside the linked folder is left out", filter.getValue().test(nodeAt("/space1/Elsewhere/doc.txt")));
    assertFalse("a target inside the linked folder is kept", filter.getValue().test(nodeAt("/space1/Shared/doc.txt")));
    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.downloadFolder("456", identity));
    verify(session, times(2)).logout();
    assertThrows(IllegalArgumentException.class, () -> jcrDocumentFileStorage.downloadFolder("123", null));
  }
  /**
   * A zip that cannot be built leaves nothing behind: the temp copy is cleaned
   * and the zip file deleted, whether the copy or the zipping fails.
   */
  @Test
  public void downloadFolderThatFailsLeavesNoTempCopyNorZip() throws Exception {
    org.exoplatform.services.security.Identity identity = new org.exoplatform.services.security.Identity("mary");
    Session session = mock(Session.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.openUserSession(repositoryService, identity)).thenReturn(session);
    Node node = mock(Node.class);
    when(node.getPath()).thenReturn("/space1/Failing");
    when(node.getParent()).thenReturn(mock(Node.class));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "failing")).thenReturn(node);
    String[] zipPath = new String[1];
    try {
      JCR_DOCUMENTS_UTIL.clearInvocations();
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.zipFiles(anyString(), anyString())).thenAnswer(invocation -> {
        zipPath[0] = invocation.getArgument(0);
        throw new IOException("no space left");
      });
      assertNull(jcrDocumentFileStorage.downloadFolder("failing", identity));
      assertNotNull(zipPath[0]);
      assertFalse("a zip that was not built is deleted", new File(zipPath[0]).exists());
      JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.cleanFiles(any(File.class)));

      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.zipFiles(anyString(), anyString())).thenAnswer(invocation -> null);
      JCR_DOCUMENTS_UTIL.clearInvocations();
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.createTempFilesAndFolders(eq(node), anyString(), anyString(), anyString(), nullable(String.class), any()))
                        .thenThrow(new RepositoryException("unreadable child"));
      assertNull(jcrDocumentFileStorage.downloadFolder("failing", identity));
      JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.zipFiles(anyString(), anyString()), never());
      JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.cleanFiles(any(File.class)));
    } finally {
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.zipFiles(anyString(), anyString())).thenAnswer(invocation -> null);
    }
  }

  @Test
  public void isDocumentSharedWithSamePermissionsTest() throws RepositoryException {
    ExtendedNode currentNode = mock(ExtendedNode.class);
    ExtendedNode linkNode = mock(ExtendedNode.class);
    Identity identity = mock(Identity.class);
    when(identity.getProviderId()).thenReturn("USER");
    AccessControlEntry accessControlEntry = new AccessControlEntry("john", "edit");
    AccessControlList acl = new AccessControlList("john", Arrays.asList(accessControlEntry));
    when(currentNode.getACL()).thenReturn(acl);
    when(linkNode.getACL()).thenReturn(acl);
    when(identity.getRemoteId()).thenReturn("john");
    //
    assertTrue(jcrDocumentFileStorage.isDocumentSharedWithSamePermissions(currentNode, linkNode, identity));

    when(identity.getProviderId()).thenReturn("space");
    when(identity.getRemoteId()).thenReturn("spaceTest");
    Space spaceTest = mock(Space.class);
    when(spaceService.getSpaceByPrettyName(identity.getRemoteId())).thenReturn(spaceTest);
    when(spaceTest.getGroupId()).thenReturn("/space/Test");
    AccessControlEntry accessControlEntry1 = new AccessControlEntry("*:/space/Test", "edit");
    AccessControlList acl1 = new AccessControlList("*:/space/Test", Arrays.asList(accessControlEntry1));
    when(currentNode.getACL()).thenReturn(acl1);
    when(linkNode.getACL()).thenReturn(acl1);
    //
    assertTrue(jcrDocumentFileStorage.isDocumentSharedWithSamePermissions(currentNode, linkNode, identity));

    AccessControlEntry accessControlEntry2 = new AccessControlEntry("*:/space/Test", "read");
    AccessControlList acl2 = new AccessControlList("*:/space/Test", Arrays.asList(accessControlEntry2));
    when(currentNode.getACL()).thenReturn(acl1);
    when(linkNode.getACL()).thenReturn(acl2);
    //
    assertFalse(jcrDocumentFileStorage.isDocumentSharedWithSamePermissions(currentNode, linkNode, identity));

  }

  @Test
  public void unShareDocumentDeletedDestinationDoesNothing() throws Exception {
    Session systemSession = mock(Session.class);
    Identity identity = mock(Identity.class);
    Node currentNode = Mockito.mock(ExtendedNode.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
                                    manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(currentNode);
    when(identity.isDeleted()).thenReturn(true);
    when(identityManager.getIdentity("1")).thenReturn(identity);

    jcrDocumentFileStorage.unShareDocument("1", 1L);

    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.getIdentityRootNode(any(), any(), any(), any(Session.class)), never());
    verify(nodeHierarchyCreator, never()).getUserNode(any(SessionProvider.class), anyString());
    verify(sessionProvider, atLeast(1)).close();
  }

  @Test
  public void shareDocumentDeletedDestinationDoesNothing() throws Exception {
    Session systemSession = mock(Session.class);
    Identity identity = mock(Identity.class);
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    Node currentNode = Mockito.mock(ExtendedNode.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
                                    manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(currentNode);
    when(identity.isDeleted()).thenReturn(true);
    when(identityManager.getIdentity("1")).thenReturn(identity);

    jcrDocumentFileStorage.shareDocument("1", 1L, aclIdentity, false);

    JCR_DOCUMENTS_UTIL.verify(() -> JCRDocumentsUtil.getIdentityRootNode(any(), any(), any(), any(Session.class)), never());
    verify(nodeHierarchyCreator, never()).getUserNode(any(SessionProvider.class), anyString());
    verify(sessionProvider, atLeast(1)).close();
  }

  @Test
  public void getBreadcrumbDeletedOwnerThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(aclIdentity.getUserId()).thenReturn("user");
    Identity ownerIdentity = mock(Identity.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(repositoryService.getCurrentRepository()).thenReturn(mock(ManageableRepository.class));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenThrow(new ObjectNotFoundException("not found"));

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getBreadcrumb(1L, null, null, aclIdentity));
  }

  @Test
  public void getFullTreeDataDeletedOwnerThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(aclIdentity.getUserId()).thenReturn("user");
    Identity ownerIdentity = mock(Identity.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(repositoryService.getCurrentRepository()).thenReturn(mock(ManageableRepository.class));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenThrow(new ObjectNotFoundException("not found"));

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getFullTreeData(1L, null, null, aclIdentity, false, false));
  }

  @Test
  public void getNewNameDeletedOwnerThrowsObjectNotFound() throws Exception {
    Session systemSession = mock(Session.class);
    Identity ownerIdentity = mock(Identity.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       ownerIdentity,
                                                                       systemSession))
                      .thenThrow(new ObjectNotFoundException("not found"));

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getNewName(1L, null, null, "title"));
  }

  @Test
  public void createFolderDeletedOwnerThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(aclIdentity.getUserId()).thenReturn("user");
    Identity ownerIdentity = mock(Identity.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(repositoryService.getCurrentRepository()).thenReturn(mock(ManageableRepository.class));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle("title")).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenThrow(new ObjectNotFoundException("not found"));

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.createFolder(1L, null, null, "title", aclIdentity));
  }

  @Test
  public void createFolderMissingFolderPathThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(aclIdentity.getUserId()).thenReturn("user");
    Identity ownerIdentity = mock(Identity.class);
    NodeImpl ownerRootNode = mock(NodeImpl.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(repositoryService.getCurrentRepository()).thenReturn(mock(ManageableRepository.class));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle("title")).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenReturn(ownerRootNode);
    when(ownerRootNode.getNode("missing")).thenThrow(new PathNotFoundException("missing"));

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.createFolder(1L, null, "missing", "title", aclIdentity));
    verify(sessionProvider).close();
  }

  @Test
  public void getNewNameMissingFolderPathThrowsObjectNotFound() throws Exception {
    Session systemSession = mock(Session.class);
    Identity ownerIdentity = mock(Identity.class);
    NodeImpl ownerRootNode = mock(NodeImpl.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(systemSession);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       ownerIdentity,
                                                                       systemSession))
                      .thenReturn(ownerRootNode);
    when(ownerRootNode.getNode("missing")).thenThrow(new PathNotFoundException("missing"));

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getNewName(1L, null, "missing", "title"));
    verify(sessionProvider).close();
  }

  @Test
  public void getBreadcrumbMissingFolderPathThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(aclIdentity.getUserId()).thenReturn("user");
    Identity ownerIdentity = mock(Identity.class);
    NodeImpl ownerRootNode = mock(NodeImpl.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(repositoryService.getCurrentRepository()).thenReturn(mock(ManageableRepository.class));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenReturn(ownerRootNode);
    when(ownerRootNode.getNode("missing")).thenThrow(new PathNotFoundException("missing"));
    when(ownerRootNode.getName()).thenReturn("root");

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getBreadcrumb(1L, null, "missing", aclIdentity));
    verify(sessionProvider).close();
  }

  @Test
  public void getBiggestDocumentsDeletedOwnerThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = stubDeletedOwnerRootNode();

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getBiggestDocuments(1L, aclIdentity, 0, 10));
  }

  @Test
  public void renameDocumentDeletedOwnerThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = stubDeletedOwnerRootNode();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle("title")).thenReturn(true);

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.renameDocument(1L, null, "title", aclIdentity));
  }

  @Test
  public void setDocumentVisibilityDeletedOwnerThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = stubDeletedOwnerRootNode();

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.setDocumentVisibility(1L, null, true, aclIdentity));
  }

  @Test
  public void duplicateDocumentDeletedOwnerThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = stubDeletedOwnerRootNode();

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.duplicateDocument(1L, null, "copy", aclIdentity));
  }

  @Test
  public void moveDocumentDeletedOwnerThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = stubDeletedOwnerRootNode();

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.moveDocument(1L, null, "/dest", aclIdentity, null));
  }

  private org.exoplatform.services.security.Identity stubDeletedOwnerRootNode() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(aclIdentity.getUserId()).thenReturn("user");
    Identity ownerIdentity = mock(Identity.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(repositoryService.getCurrentRepository()).thenReturn(mock(ManageableRepository.class));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenThrow(new ObjectNotFoundException("not found"));
    return aclIdentity;
  }

  @Test
  public void unShareDocumetTest() throws RepositoryException{
    Session systemSession = mock(Session.class);
    Identity identity = mock(Identity.class);
    Node rootNode = mock(Node.class);
    Node sharedNode = mock(Node.class);
    Node currentNode = Mockito.mock(ExtendedNode.class);
    ExtendedNode linkNode = mock(ExtendedNode.class);
    when(currentNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(false);
    when(linkNode.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    javax.jcr.Property linkTarget = mock(javax.jcr.Property.class);
    when(((ExtendedNode) currentNode).getIdentifier()).thenReturn("1-uuid");
    when(linkNode.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(true);
    when(linkNode.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(linkTarget);
    when(linkTarget.getString()).thenReturn("1-uuid");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    when(sessionProvider.getSession(manageableRepository.getConfiguration().getDefaultWorkspaceName(),
            manageableRepository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(currentNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService, nodeHierarchyCreator,identity, systemSession)).thenReturn(rootNode);
    when(identity.getProviderId()).thenReturn("USER");
    when(rootNode.getNode("Documents")).thenReturn(rootNode);
    when(identityManager.getIdentity("1")).thenReturn(null);

    assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.unShareDocument("1", 1L));

    when(identityManager.getIdentity("1")).thenReturn(identity);
    when(rootNode.hasNode("Shared")).thenReturn(false);

    verify(linkNode, times(0)).remove();
    verify(sessionProvider, times(1)).close();

    when(rootNode.hasNode("Shared")).thenReturn(true);
    when(rootNode.getNode("Shared")).thenReturn(sharedNode);
    when(currentNode.getName()).thenReturn("report.pdf");
    when(((ExtendedNode) currentNode).getIdentifier()).thenReturn("1");
    when(sharedNode.hasNode("report.pdf")).thenReturn(true);
    when(sharedNode.getNode("report.pdf")).thenReturn(linkNode);

    // the link of that name points to another document of the same name: it stays
    when(linkTarget.getString()).thenReturn("2");
    jcrDocumentFileStorage.unShareDocument("1", 1L);
    verify(linkNode, never()).remove();

    // the link of that name points to the document: it goes
    when(linkTarget.getString()).thenReturn("1");
    jcrDocumentFileStorage.unShareDocument("1", 1L);

    verify(linkNode, times(1)).remove();
    verify(systemSession, times(1)).save();
    verify(sessionProvider, atLeast(1)).close();
  }

  @Test
  public void getDocumentCategoryIdsReturnsEmptyListWhenIdentityNotFound() {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(identityManager.getIdentity(99L)).thenReturn(null);

    assertEquals(Collections.emptyList(), jcrDocumentFileStorage.getDocumentCategoryIds(99L, aclIdentity));
  }

  @Test
  public void getDocumentCategoryIdsCollectsDistinctIdsFromSpaceScopedQuery() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    Identity ownerIdentity = mock(Identity.class);
    when(identityManager.getIdentity(2L)).thenReturn(ownerIdentity);
    when(ownerIdentity.getRemoteId()).thenReturn("test_space");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    Node identityRootNode = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "test_space",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenReturn(identityRootNode);
    Session session = mock(Session.class);
    when(identityRootNode.getSession()).thenReturn(session);
    when(identityRootNode.getPath()).thenReturn("/Groups/spaces/test_space/Documents");
    Workspace workspace = mock(Workspace.class);
    when(session.getWorkspace()).thenReturn(workspace);
    QueryManager queryManager = mock(QueryManager.class);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    Query jcrQuery = mock(Query.class);
    when(queryManager.createQuery("SELECT exo:categoryIds FROM nt:base " +
        "WHERE 'mix:documentsCategory' IN jcr:mixinTypes " +
        "AND jcr:path LIKE '/Groups/spaces/test_space/Documents/%' " +
        "AND (jcr:primaryType = 'nt:file' OR jcr:primaryType = 'exo:symlink')",
                                  Query.SQL)).thenReturn(jcrQuery);
    QueryResult queryResult = mock(QueryResult.class);
    when(jcrQuery.execute()).thenReturn(queryResult);
    NodeIterator nodeIterator = mock(NodeIterator.class);
    when(queryResult.getNodes()).thenReturn(nodeIterator);
    when(nodeIterator.hasNext()).thenReturn(true, true, false);
    Node firstDocument = mock(Node.class);
    Node secondDocument = mock(Node.class);
    when(nodeIterator.nextNode()).thenReturn(firstDocument, secondDocument);
    when(firstDocument.hasProperty(NodeTypeConstants.DOCUMENT_CATEGORY_IDS)).thenReturn(true);
    when(secondDocument.hasProperty(NodeTypeConstants.DOCUMENT_CATEGORY_IDS)).thenReturn(true);
    Property firstProperty = mock(Property.class);
    Property secondProperty = mock(Property.class);
    when(firstDocument.getProperty(NodeTypeConstants.DOCUMENT_CATEGORY_IDS)).thenReturn(firstProperty);
    when(secondDocument.getProperty(NodeTypeConstants.DOCUMENT_CATEGORY_IDS)).thenReturn(secondProperty);
    Value[] firstValues = { categoryValue("3"), categoryValue("5"), categoryValue("not-a-number") };
    Value[] secondValues = { categoryValue("5") };
    when(firstProperty.getValues()).thenReturn(firstValues);
    when(secondProperty.getValues()).thenReturn(secondValues);

    List<Long> categoryIds = jcrDocumentFileStorage.getDocumentCategoryIds(2L, aclIdentity);

    assertEquals(2, categoryIds.size());
    assertTrue(categoryIds.containsAll(List.of(3L, 5L)));
    verify(sessionProvider, times(1)).close();
  }

  /**
   * The group id comes from the path of a node of a space's {@code Documents}
   * drive, the drive root included, and from nothing else: a personal drive,
   * another folder of the space, a name that only starts like the drive, a
   * same-name-sibling index, a nested space path and a null path give none.
   * Mutants: the {@code Documents} segment dropped from the pattern; the
   * pattern unanchored (a path that merely contains a drive).
   */
  @Test
  public void spaceGroupIdOfDrivePathAcceptsTheDriveOfASpaceOnly() {
    assertEquals("/spaces/team", JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Groups/spaces/team/Documents"));
    assertEquals("/spaces/team", JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Groups/spaces/team/Documents/a/b.txt"));
    assertNull(JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Groups/spaces/team"));
    assertNull(JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Groups/spaces/team/Pages/x"));
    assertNull(JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Groups/spaces/team/Documentsx"));
    assertNull(JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Groups/spaces/team/Documents[2]/a"));
    assertNull(JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Groups/spaces/team[2]/Documents/a"));
    assertNull(JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Groups/platform/administrators/Documents/a"));
    assertNull(JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Users/j___/jo___/john/Private/Documents/a"));
    assertNull(JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Trash/a/Groups/spaces/team/Documents/a"));
    assertNull(JCRDocumentFileStorage.spaceGroupIdOfDrivePath("/Groups/spaces//Documents/a"));
    assertNull(JCRDocumentFileStorage.spaceGroupIdOfDrivePath(null));
  }

  /**
   * A node of a space's drive tells its space, as the system. Mutant: the
   * path read from another node.
   */
  @Test
  public void documentSpaceGroupIdOfANodeOfASpaceDrive() throws Exception {
    Session session = systemSessionForSpaceGroupId();
    Node node = mock(Node.class);
    when(node.getPath()).thenReturn("/Groups/spaces/team/Documents/reports/q3.txt");
    JCR_DOCUMENTS_UTIL.when(() -> getNodeByIdentifier(session, "abc")).thenReturn(node);

    assertEquals("/spaces/team", jcrDocumentFileStorage.getDocumentSpaceGroupId("abc"));
  }

  /**
   * A shortcut or a share link inside a space's drive belongs to no space: it
   * stands for a node that may lie anywhere. Mutants: the {@code exo:symlink}
   * check removed; the {@code exo:taxonomyLink} check removed.
   */
  @Test
  public void documentSpaceGroupIdOfAShortcutIsNone() throws Exception {
    Session session = systemSessionForSpaceGroupId();
    Node shortcut = mock(Node.class);
    Node taxonomyLink = mock(Node.class);
    when(shortcut.getPath()).thenReturn("/Groups/spaces/team/Documents/Shared/q3.txt");
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    when(taxonomyLink.getPath()).thenReturn("/Groups/spaces/team/Documents/links/q3.txt");
    when(taxonomyLink.isNodeType(NodeTypeConstants.TAXONOMY_LINK)).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> getNodeByIdentifier(session, "shortcut")).thenReturn(shortcut);
    JCR_DOCUMENTS_UTIL.when(() -> getNodeByIdentifier(session, "taxonomy")).thenReturn(taxonomyLink);

    assertNull(jcrDocumentFileStorage.getDocumentSpaceGroupId("shortcut"));
    assertNull(jcrDocumentFileStorage.getDocumentSpaceGroupId("taxonomy"));
  }

  /**
   * A node of a personal drive, of the trash, outside any drive, a missing
   * node and a repository that fails give no space, and the session is closed
   * each time.
   */
  @Test
  public void documentSpaceGroupIdOfAnythingElseIsNone() throws Exception {
    Session session = systemSessionForSpaceGroupId();
    Node personal = mock(Node.class);
    Node trashed = mock(Node.class);
    Node failing = mock(Node.class);
    when(personal.getPath()).thenReturn("/Users/j___/jo___/john/Private/Documents/a");
    when(trashed.getPath()).thenReturn("/Trash/a");
    when(failing.getPath()).thenThrow(new RepositoryException("down"));
    JCR_DOCUMENTS_UTIL.when(() -> getNodeByIdentifier(session, "personal")).thenReturn(personal);
    JCR_DOCUMENTS_UTIL.when(() -> getNodeByIdentifier(session, "trashed")).thenReturn(trashed);
    JCR_DOCUMENTS_UTIL.when(() -> getNodeByIdentifier(session, "failing")).thenReturn(failing);
    JCR_DOCUMENTS_UTIL.when(() -> getNodeByIdentifier(session, "missing")).thenReturn(null);

    assertNull(jcrDocumentFileStorage.getDocumentSpaceGroupId("personal"));
    assertNull(jcrDocumentFileStorage.getDocumentSpaceGroupId("trashed"));
    assertNull(jcrDocumentFileStorage.getDocumentSpaceGroupId("failing"));
    assertNull(jcrDocumentFileStorage.getDocumentSpaceGroupId("missing"));
    verify(sessionProviderOfSpaceGroupId, times(4)).close();
  }

  private SessionProvider sessionProviderOfSpaceGroupId;

  /**
   * @return the system session the space group id is read with
   */
  private Session systemSessionForSpaceGroupId() throws Exception {
    Session session = mock(Session.class);
    sessionProviderOfSpaceGroupId = mock(SessionProvider.class);
    ManageableRepository repository = mock(ManageableRepository.class);
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProviderOfSpaceGroupId);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(sessionProviderOfSpaceGroupId.getSession("collaboration", repository)).thenReturn(session);
    return session;
  }

  private Value categoryValue(String value) throws Exception {
    Value jcrValue = mock(Value.class);
    when(jcrValue.getString()).thenReturn(value);
    return jcrValue;
  }

  @Test
  public void getDocumentPathInDriveRefusesMissingOwnerDocumentOrDriveAndFollowsSpaceShortcuts() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    Identity spaceIdentity = new Identity("space", "space_b");
    spaceIdentity.setId("2");

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentPathInDrive("docA", 2L, aclIdentity));

    when(identityManager.getIdentity(2L)).thenReturn(spaceIdentity);
    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentPathInDrive("docA", 2L, aclIdentity));

    ExtendedNode docNode = mock(ExtendedNode.class);
    when(docNode.getPath()).thenReturn("/Groups/spaces/space_b/Documents/docA");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "docA")).thenReturn(docNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                      nodeHierarchyCreator,
                                                                      "john",
                                                                      spaceIdentity,
                                                                      sessionProvider))
                      .thenThrow(new AccessDeniedException());
    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentPathInDrive("docA", 2L, aclIdentity));

    Node driveRootNode = mock(Node.class);
    when(driveRootNode.getPath()).thenReturn("/Groups/spaces/space_b/Documents");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                      nodeHierarchyCreator,
                                                                      "john",
                                                                      spaceIdentity,
                                                                      sessionProvider))
                      .thenReturn(driveRootNode);
    assertEquals("/Groups/spaces/space_b/Documents/docA", jcrDocumentFileStorage.getDocumentPathInDrive("docA", 2L, aclIdentity));
    verify(sessionProvider, times(3)).close();

    // A space drive follows a shortcut to any ancestor, here the grand parent
    ExtendedNode folderA = mock(ExtendedNode.class);
    when(folderA.getIdentifier()).thenReturn("folderAId");
    when(folderA.getPath()).thenReturn("/Groups/spaces/space_a/Documents/folderA");
    when(folderA.getDepth()).thenReturn(5);
    ExtendedNode subFolder = mock(ExtendedNode.class);
    when(subFolder.getIdentifier()).thenReturn("subId");
    when(subFolder.getPath()).thenReturn("/Groups/spaces/space_a/Documents/folderA/sub");
    when(subFolder.getDepth()).thenReturn(6);
    when(subFolder.getParent()).thenReturn(folderA);
    ExtendedNode nestedDoc = mock(ExtendedNode.class);
    when(nestedDoc.getIdentifier()).thenReturn("nestedDocId");
    when(nestedDoc.getPath()).thenReturn("/Groups/spaces/space_a/Documents/folderA/sub/docA");
    when(nestedDoc.getDepth()).thenReturn(7);
    when(nestedDoc.getParent()).thenReturn(subFolder);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "nestedDocId")).thenReturn(nestedDoc);
    Node symlink = mock(Node.class);
    Property symlinkTarget = mock(Property.class);
    when(symlinkTarget.getString()).thenReturn("folderAId");
    when(symlink.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(symlinkTarget);
    when(symlink.getPath()).thenReturn("/Groups/spaces/space_b/Documents/folderA");
    NodeIterator symlinks = mock(NodeIterator.class);
    when(symlinks.hasNext()).thenReturn(true, false);
    when(symlinks.nextNode()).thenReturn(symlink);
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    Query query = mock(Query.class);
    QueryResult queryResult = mock(QueryResult.class);
    when(session.getWorkspace()).thenReturn(workspace);
    when(workspace.getQueryManager()).thenReturn(queryManager);
    when(queryManager.createQuery(anyString(), eq(Query.SQL))).thenReturn(query);
    when(query.execute()).thenReturn(queryResult);
    when(queryResult.getNodes()).thenReturn(symlinks);
    assertEquals("/Groups/spaces/space_b/Documents/folderA/sub/docA",
                 jcrDocumentFileStorage.getDocumentPathInDrive("nestedDocId", 2L, aclIdentity));

    // A user drive ignores the same grand parent shortcut: its folder URL would not open
    Identity userIdentity = new Identity(OrganizationIdentityProvider.NAME, "john");
    userIdentity.setId("3");
    when(identityManager.getIdentity(3L)).thenReturn(userIdentity);
    Node privateNode = mock(Node.class);
    when(privateNode.getPath()).thenReturn("/Users/j___/jo___/joh___/john/Private");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                      nodeHierarchyCreator,
                                                                      "john",
                                                                      userIdentity,
                                                                      sessionProvider))
                      .thenReturn(privateNode);
    when(symlinks.hasNext()).thenReturn(true, false);
    when(symlink.getPath()).thenReturn("/Users/j___/jo___/joh___/john/Private/folderA");
    assertNull(jcrDocumentFileStorage.getDocumentPathInDrive("nestedDocId", 3L, aclIdentity));
  }

  /**
   * A document created from a template document is created under its final
   * name in one call, which broadcasts the creation event once (EXO-93681).
   */
  @Test
  public void createDocumentFromTemplateDocumentWithTheProposedNameRecordsOneCreation() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode destination = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    Node newNode = mock(Node.class);
    when(destination.addNode("modele-test.docx", "nt:file")).thenReturn(newNode);
    FileNode expected = new FileNode();
    expected.setId("new-1");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(identityManager, aclIdentity, newNode, "", spaceService))
                      .thenReturn(expected);

    // The drawer sends the title with the template's extension
    AbstractNode result = jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "modele-test.docx", aclIdentity);

    assertEquals("new-1", result.getId());
    // Both names the pitfall names: the node name and exo:title, from one string,
    // and the extension is not doubled
    verify(destination).addNode("modele-test.docx", "nt:file");
    verify(newNode).setProperty(NodeTypeConstants.EXO_TITLE, "modele-test.docx");
    // The creation is announced once the document is saved and versioned
    InOrder order = inOrder(destination, VersionHistoryUtils.class, listenerService);
    order.verify(destination).save();
    order.verify(VERSION_HISTORY_UTILS, () -> VersionHistoryUtils.createVersion(newNode));
    order.verify(listenerService).broadcast(JCRDocumentFileStorage.CREATE_DOCUMENT_EVENT, "john", newNode);
    verify(listenerService, times(1)).broadcast(anyString(), any(), any());
    verify(sessionProvider).close();
  }

  /**
   * A first version that cannot be created does not undo a saved document: it
   * is returned, and its creation is announced once.
   */
  @Test
  public void createDocumentFromTemplateDocumentRecordsTheCreationWhenTheFirstVersionFails() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode destination = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    Node newNode = mock(Node.class);
    when(destination.addNode("modele-test.docx", "nt:file")).thenReturn(newNode);
    VERSION_HISTORY_UTILS.when(() -> VersionHistoryUtils.createVersion(newNode)).thenThrow(new RepositoryException("no version"));
    FileNode expected = new FileNode();
    expected.setId("new-2");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(identityManager, aclIdentity, newNode, "", spaceService))
                      .thenReturn(expected);

    AbstractNode result = jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "modele-test.docx", aclIdentity);

    assertEquals("new-2", result.getId());
    verify(destination).save();
    verify(listenerService).broadcast(JCRDocumentFileStorage.CREATE_DOCUMENT_EVENT, "john", newNode);
    verify(listenerService, times(1)).broadcast(anyString(), any(), any());
  }

  @Test
  public void createDocumentFromTemplateDocumentWithAChangedNameRecordsOneCreationAndNoRename() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode destination = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    Node newNode = mock(Node.class);
    when(destination.addNode("rapport q3.docx", "nt:file")).thenReturn(newNode);

    jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "Rapport Q3.docx", aclIdentity);

    // The copy is created under its final name: the node name is lowercased, the title keeps the user's case
    verify(destination).addNode("rapport q3.docx", "nt:file");
    verify(newNode).setProperty(NodeTypeConstants.EXO_TITLE, "Rapport Q3.docx");
    verify(listenerService).broadcast(JCRDocumentFileStorage.CREATE_DOCUMENT_EVENT, "john", newNode);
    verify(listenerService, times(1)).broadcast(anyString(), any(), any());
  }

  /**
   * A title with a percent sign gets the node name renameDocument computes:
   * the JCR escaping runs twice (once in cleanNameWithAccents), and one URL
   * decoding brings it back to a single escaping, so a clash with a renamed
   * document of the same title is seen.
   */
  @Test
  public void createDocumentFromTemplateDocumentNamesAPercentAsRenameDoes() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode destination = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    Node newNode = mock(Node.class);
    when(destination.addNode("50%25 plan.docx", "nt:file")).thenReturn(newNode);

    jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "50% plan.docx", aclIdentity);

    verify(destination).hasNode("50%25 plan.docx");
    verify(destination).addNode("50%25 plan.docx", "nt:file");
    verify(newNode).setProperty(NodeTypeConstants.EXO_TITLE, "50% plan.docx");
  }

  /**
   * A plus sign and an accent get the node name renameDocument computes: the
   * URL decoding of the shared helper turns each plus into a space, and the
   * accents are removed from the node name; the title keeps what the user
   * typed. The existence probe runs on that same node name.
   */
  @Test
  public void createDocumentFromTemplateDocumentNamesAPlusAndAnAccentAsRenameDoes() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode destination = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    Node plusNode = mock(Node.class);
    when(destination.addNode("c   plan.docx", "nt:file")).thenReturn(plusNode);
    Node accentNode = mock(Node.class);
    when(destination.addNode("resume ete.docx", "nt:file")).thenReturn(accentNode);

    jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "C++ plan.docx", aclIdentity);

    verify(destination).hasNode("c   plan.docx");
    verify(destination).addNode("c   plan.docx", "nt:file");
    verify(plusNode).setProperty(NodeTypeConstants.EXO_TITLE, "C++ plan.docx");

    jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "R\u00e9sum\u00e9 \u00e9t\u00e9.docx", aclIdentity);

    verify(destination).hasNode("resume ete.docx");
    verify(destination).addNode("resume ete.docx", "nt:file");
    verify(accentNode).setProperty(NodeTypeConstants.EXO_TITLE, "R\u00e9sum\u00e9 \u00e9t\u00e9.docx");
  }

  @Test
  public void createDocumentFromTemplateDocumentRefusesANameAlreadyTaken() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode destination = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    // The existing node has the lowercased node name: the probe must run on that
    // name, never on the title the user typed
    when(destination.hasNode("rapport q3.docx")).thenReturn(true);

    assertThrows(ObjectAlreadyExistsException.class,
                 () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "Rapport Q3.docx", aclIdentity));

    verify(destination, never()).addNode(anyString(), anyString());
    verify(listenerService, never()).broadcast(anyString(), any(), any());
    verify(sessionProvider).close();
  }

  @Test
  public void createDocumentFromTemplateDocumentNeedsTheAddRightOnTheDestination() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode destination = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    doThrow(new AccessControlException("denied")).when(session).checkPermission(DESTINATION_PATH, PermissionType.ADD_NODE);

    assertThrows(IllegalAccessException.class,
                 () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "modele-test", aclIdentity));

    verify(destination, never()).addNode(anyString(), anyString());
    verify(listenerService, never()).broadcast(anyString(), any(), any());
    verify(sessionProvider).close();
  }

  /**
   * The right is the repository's own answer on the destination, which counts
   * the folder's owner: a folder whose entries grant its owner no write is
   * still writable by that owner, and the entries are not read to decide.
   */
  @Test
  public void createDocumentFromTemplateDocumentLetsTheOwnerOfTheDestinationCreate() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode destination = mockDestinationFolder();
    // Owned by john, with a read entry only
    AccessControlEntry entry = new AccessControlEntry("john", PermissionType.READ);
    when(destination.getACL()).thenReturn(new AccessControlList("john", Arrays.asList(entry)));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    Node newNode = mock(Node.class);
    when(destination.addNode("modele-test.docx", "nt:file")).thenReturn(newNode);

    jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "modele-test.docx", aclIdentity);

    verify(session).checkPermission(DESTINATION_PATH, PermissionType.ADD_NODE);
    verify(destination).addNode("modele-test.docx", "nt:file");
    verify(listenerService).broadcast(JCRDocumentFileStorage.CREATE_DOCUMENT_EVENT, "john", newNode);
  }

  /**
   * A file's id sent as the destination is refused before anything is added:
   * a document is created in a folder.
   */
  @Test
  public void createDocumentFromTemplateDocumentRefusesAFileAsTheDestination() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode file = mock(ExtendedNode.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(file)).thenReturn(false);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "file")).thenReturn(file);

    IllegalArgumentException refusal =
                                     assertThrows(IllegalArgumentException.class,
                                                  () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L,
                                                                                                                  "tpl",
                                                                                                                  "file",
                                                                                                                  "modele-test.docx",
                                                                                                                  aclIdentity));
    assertEquals("destination_is_not_a_folder", refusal.getMessage());

    verify(file, never()).addNode(anyString(), anyString());
    verify(session, never()).checkPermission(anyString(), anyString());
    verify(listenerService, never()).broadcast(anyString(), any(), any());
    verify(sessionProvider).close();
  }

  /**
   * A shortcut to a file sent as the destination is followed, then refused as
   * a file is: the folder test runs on the shortcut's target.
   */
  @Test
  public void createDocumentFromTemplateDocumentRefusesAShortcutToAFileAsTheDestination() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode shortcut = mock(ExtendedNode.class);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    // The shortcut itself would pass the folder test: only its target decides
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(shortcut)).thenReturn(true);
    Property uuid = mock(Property.class);
    when(uuid.getString()).thenReturn("target-file");
    when(shortcut.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(uuid);
    ExtendedNode targetFile = mock(ExtendedNode.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(targetFile)).thenReturn(false);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "link")).thenReturn(shortcut);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "target-file")).thenReturn(targetFile);

    IllegalArgumentException refusal =
                                     assertThrows(IllegalArgumentException.class,
                                                  () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L,
                                                                                                                  "tpl",
                                                                                                                  "link",
                                                                                                                  "modele-test.docx",
                                                                                                                  aclIdentity));
    assertEquals("destination_is_not_a_folder", refusal.getMessage());

    verify(shortcut, never()).addNode(anyString(), anyString());
    verify(targetFile, never()).addNode(anyString(), anyString());
    verify(session, never()).checkPermission(anyString(), anyString());
    verify(listenerService, never()).broadcast(anyString(), any(), any());
  }

  /**
   * A folder shortcut's id sent as the destination is followed: the right is
   * checked on the target folder and the document is added there, never under
   * the shortcut.
   */
  @Test
  public void createDocumentFromTemplateDocumentWritesInTheTargetOfAShortcutDestination() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    ExtendedNode shortcut = mock(ExtendedNode.class);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property uuid = mock(Property.class);
    when(uuid.getString()).thenReturn("target-folder");
    when(shortcut.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(uuid);
    ExtendedNode target = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "link")).thenReturn(shortcut);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "target-folder")).thenReturn(target);
    Node newNode = mock(Node.class);
    when(target.addNode("modele-test.docx", "nt:file")).thenReturn(newNode);

    jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "link", "modele-test.docx", aclIdentity);

    verify(session).checkPermission(DESTINATION_PATH, PermissionType.ADD_NODE);
    verify(target).addNode("modele-test.docx", "nt:file");
    verify(target).save();
    verify(shortcut, never()).addNode(anyString(), anyString());
    // decided on the folder the copy lands in, the shortcut's target
    verify(spaceGuard).getLeftKeptInsideSpace(template, target);
    verify(listenerService).broadcast(JCRDocumentFileStorage.CREATE_DOCUMENT_EVENT, "john", newNode);
  }

  @Test
  public void createDocumentFromTemplateDocumentReportsARepositoryRefusalAsAMissingRight() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    // eXo JCR checks add_node again at save time
    // (SessionDataManager.validateAccessPermissions): a right withdrawn after
    // the check is refused by save()
    ExtendedNode destination = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    when(destination.addNode("modele-test.docx", "nt:file")).thenReturn(mock(Node.class));
    doThrow(new AccessDeniedException("denied")).when(destination).save();

    assertThrows(IllegalAccessException.class,
                 () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "modele-test.docx", aclIdentity));

    verify(listenerService, never()).broadcast(anyString(), any(), any());
    verify(sessionProvider).close();
  }

  @Test
  public void createDocumentFromTemplateDocumentCopiesTheTargetOfAShortcutTemplate() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node shortcut = mock(Node.class);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property uuid = mock(Property.class);
    when(uuid.getString()).thenReturn("target");
    when(shortcut.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(uuid);
    Node target = mockTemplateFile("budget-model.xlsx");
    ExtendedNode destination = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "link")).thenReturn(shortcut);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "target")).thenReturn(target);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    Node newNode = mock(Node.class);
    when(destination.addNode("budget.xlsx", "nt:file")).thenReturn(newNode);

    jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "link", "dest", "Budget", aclIdentity);

    // The new document holds the target's content under the target's extension, not a link
    verify(destination).addNode("budget.xlsx", "nt:file");
    verify(newNode).setProperty(NodeTypeConstants.EXO_TITLE, "Budget.xlsx");
    verify(listenerService).broadcast(JCRDocumentFileStorage.CREATE_DOCUMENT_EVENT, "john", newNode);
  }

  @Test
  public void createDocumentFromTemplateDocumentReportsAMissingTemplateOrDestination() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    ExtendedNode destination = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "missing")).thenReturn(null);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "dest")).thenReturn(destination);
    // A template the user cannot read resolves to null, like a missing one
    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "missing", "dest", "Report.docx", aclIdentity));

    Node folderAsTemplate = mock(Node.class);
    when(folderAsTemplate.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(false);
    when(folderAsTemplate.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(false);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "folder")).thenReturn(folderAsTemplate);
    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "folder", "dest", "Report.docx", aclIdentity));

    Node template = mockTemplateFile("modele-test.docx");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "missing", "Report.docx", aclIdentity));

    verify(destination, never()).addNode(anyString(), anyString());
    verify(listenerService, never()).broadcast(anyString(), any(), any());
    verify(sessionProvider, times(3)).close();
  }

  @Test
  public void createDocumentFromTemplateDocumentWithNoDestinationUsesTheOwnerDriveRoot() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    Identity ownerIdentity = mock(Identity.class);
    when(identityManager.getIdentity("7")).thenReturn(ownerIdentity);
    ExtendedNode driveRoot = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService, nodeHierarchyCreator, "john", ownerIdentity, sessionProvider))
                      .thenReturn(driveRoot);
    Node newNode = mock(Node.class);
    when(driveRoot.addNode("modele-test.docx", "nt:file")).thenReturn(newNode);

    jcrDocumentFileStorage.createDocumentFromTemplateDocument(7L, "tpl", null, "modele-test.docx", aclIdentity);

    verify(driveRoot).addNode("modele-test.docx", "nt:file");
    verify(listenerService).broadcast(JCRDocumentFileStorage.CREATE_DOCUMENT_EVENT, "john", newNode);
    // decided on the owner's drive root, where the copy lands
    verify(spaceGuard).getLeftKeptInsideSpace(template, driveRoot);
  }

  /**
   * A protected template copied, with no destination folder, into the owner's
   * drive root outside its space is refused before the add right and before
   * anything is written (row #5, the template copy: the owner id pin).
   * Mutant: the check run only for a destination folder named by id.
   */
  @Test
  public void createDocumentFromTemplateDocumentIntoAnOwnersDriveOutsideTheTemplatesSpaceIsRefused() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    Session session = mockTemplateCopySession(aclIdentity, sessionProvider);
    Node template = mockTemplateFile("modele-test.docx");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "tpl")).thenReturn(template);
    Identity ownerIdentity = mock(Identity.class);
    when(identityManager.getIdentity("7")).thenReturn(ownerIdentity);
    ExtendedNode driveRoot = mockDestinationFolder();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService, nodeHierarchyCreator, "john", ownerIdentity, sessionProvider))
                      .thenReturn(driveRoot);
    Space space = new Space();
    space.setId("5");
    when(spaceGuard.getLeftKeptInsideSpace(template, driveRoot)).thenReturn(space);
    when(spaceGuard.getDocumentIdentifier(template)).thenReturn("tpl");

    DocumentSharingRefusedException refusal =
                                            assertThrows(DocumentSharingRefusedException.class,
                                                         () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(7L,
                                                                                                                          "tpl",
                                                                                                                          null,
                                                                                                                          "modele-test.docx",
                                                                                                                          aclIdentity));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT, refusal.getMessageCode());
    assertEquals(5L, refusal.getSpaceId());
    assertEquals("tpl", refusal.getDocumentId());
    assertEquals(DocumentSharingRefusedException.CREATE_FROM_TEMPLATE_ACTION, refusal.getAction());
    verify(session, never()).checkPermission(anyString(), anyString());
    verify(driveRoot, never()).addNode(anyString(), anyString());
    verify(listenerService, never()).broadcast(anyString(), any(), any());
  }

  @Test
  public void createDocumentFromTemplateDocumentRefusesAnInvalidTitle() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle(anyString())).thenCallRealMethod();

    // Each refusal carries the message code the resource answers as the 400's body
    assertEquals("title_is_not_valid",
                 assertThrows(IllegalArgumentException.class,
                              () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, "tpl", "dest", "a/b", aclIdentity))
                                                                                                                                     .getMessage());
    assertEquals("templateId_is_mandatory",
                 assertThrows(IllegalArgumentException.class,
                              () -> jcrDocumentFileStorage.createDocumentFromTemplateDocument(0L, " ", "dest", "Report", aclIdentity))
                                                                                                                                      .getMessage());

    verify(listenerService, never()).broadcast(anyString(), any(), any());
  }

  /**
   * The event is ecms's: its listener is registered on that name, so the two
   * constants must stay equal.
   */
  @Test
  public void createDocumentEventIsTheOneEcmsRecordsAsACreation() {
    assertEquals(DocumentServiceImpl.CREATE_DOC_NEW_APP, JCRDocumentFileStorage.CREATE_DOCUMENT_EVENT);
  }

  private static final String DESTINATION_PATH = "/Groups/spaces/space_one/Documents/Reports";

  private Session mockTemplateCopySession(org.exoplatform.services.security.Identity aclIdentity,
                                          SessionProvider sessionProvider) throws Exception {
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    // The name helpers run for real: this class mocks JCRDocumentsUtil statically,
    // and the name assertions would pass against any implementation otherwise
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle(anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.cleanName(anyString(), anyString())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.cleanNameWithAccents(anyString(), anyString())).thenCallRealMethod();
    return session;
  }

  private Node mockTemplateFile(String name) throws Exception {
    Node template = mock(Node.class);
    when(template.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(false);
    when(template.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(template.getName()).thenReturn(name);
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn("nt:file");
    when(template.getPrimaryNodeType()).thenReturn(nodeType);
    return template;
  }

  private ExtendedNode mockDestinationFolder() throws Exception {
    ExtendedNode destination = mock(ExtendedNode.class);
    when(destination.getPath()).thenReturn(DESTINATION_PATH);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(destination)).thenReturn(true);
    return destination;
  }

  /**
   * A search sorted by a field reaches the index sorted by it, the latest
   * changes first for a descending last-change sort; a search with no sort
   * keeps the relevance order.
   * Mutants: the filter's sort ignored, its direction ignored, the relevance
   * order dropped when no sort is set.
   *
   * @throws Exception never
   */
  @Test
  public void searchSortsByTheFiltersFieldOrByRelevance() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity)).thenReturn(sessionProvider);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getSortField(any(), anyBoolean())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getSortDirection(any())).thenCallRealMethod();
    ManageableRepository repository = mock(ManageableRepository.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration().getDefaultWorkspaceName()).thenReturn("collaboration");
    Session session = mock(Session.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node folder = mock(Node.class);
    when(folder.getPath()).thenReturn("/Groups/spaces/legal/Documents");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "folder")).thenReturn(folder);

    DocumentTimelineFilter latestFirst = new DocumentTimelineFilter();
    latestFirst.setParentFolderId("folder");
    latestFirst.setSortField(org.exoplatform.documents.constant.DocumentSortField.MODIFIED_DATE);
    latestFirst.setAscending(false);
    jcrDocumentFileStorage.search(latestFirst, aclIdentity, 0, 10);
    DocumentTimelineFilter oldestFirst = new DocumentTimelineFilter();
    oldestFirst.setParentFolderId("folder");
    oldestFirst.setSortField(org.exoplatform.documents.constant.DocumentSortField.MODIFIED_DATE);
    oldestFirst.setAscending(true);
    jcrDocumentFileStorage.search(oldestFirst, aclIdentity, 0, 10);
    DocumentTimelineFilter relevance = new DocumentTimelineFilter();
    relevance.setParentFolderId("folder");
    relevance.setQuery("contract");
    jcrDocumentFileStorage.search(relevance, aclIdentity, 0, 10);

    verify(documentSearchServiceConnector).search(eq(aclIdentity), eq("collaboration"), anyList(), anyList(), eq(latestFirst), eq(0), eq(10),
                                                  eq("lastUpdatedDate"), eq("DESC"));
    verify(documentSearchServiceConnector).search(eq(aclIdentity), eq("collaboration"), anyList(), anyList(), eq(oldestFirst), eq(0), eq(10),
                                                  eq("lastUpdatedDate"), eq("ASC"));
    verify(documentSearchServiceConnector).search(eq(aclIdentity), eq("collaboration"), anyList(), anyList(), eq(relevance), eq(0), eq(10),
                                                  eq("_score"), eq("DESC"));
  }

  /**
   * A shortcut whose target the user's session can't read, or that is gone,
   * is answered as a missing document, as any id the user can't read is,
   * instead of failing on the missing target. {@code isFile} and
   * {@code isFolder} run their real code, so a target read without the null
   * check fails here as it does on the platform.
   */
  @Test
  public void getDocumentByIdAnswersAShortcutToAnUnreadableTargetAsMissing() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    when(identityRegistry.getIdentity("john")).thenReturn(aclIdentity);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity)).thenReturn(sessionProvider);
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    SessionImpl session = mock(SessionImpl.class);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node shortcut = createSymlinkMock("unreadableTargetId", "report");
    when(shortcut.getSession()).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "shortcutId")).thenReturn(shortcut);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "unreadableTargetId")).thenReturn(null);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFile(any())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any())).thenCallRealMethod();

    assertThrows(ItemNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentById(session, "shortcutId", aclIdentity));
    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentById("shortcutId", "john"));
  }

  /**
   * A folder's children are paged over the listing, folders first, then files:
   * a shortcut to a file the folder query returns sorted among the folders is
   * listed with the files, and reading the listing page by page gives every
   * child once, in order. The queries serve their rows by the offset and the
   * limit they are given, as the repository does.
   */
  @Test
  public void getFolderChildNodesPagesOverTheListingWithAFileShortcutAmongTheFolders() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identity.getUserId()).thenReturn("user");
    SessionImpl session = mockFolderListingSession(identity);
    Node fileB = createFileMock("bTarget", Calendar.getInstance(), session);
    Node shortcutB = createSymlinkMock("bTargetFileIdentifier", "B");
    List<Node> folderRows = List.of(createFolderMock("A", Calendar.getInstance(), session),
                                    shortcutB,
                                    createFolderMock("C", Calendar.getInstance(), session),
                                    createFolderMock("D", Calendar.getInstance(), session),
                                    createFolderMock("E", Calendar.getInstance(), session),
                                    createFolderMock("F", Calendar.getInstance(), session));
    List<Node> fileRows = List.of(shortcutB, createFileMock("f1", Calendar.getInstance(), session));
    mockFolderListingQueries(session, folderRows, fileRows);
    assertNotNull(fileB);
    DocumentFolderFilter filter = new DocumentFolderFilter("12e2", "", 1L, "");
    filter.setSortField(DocumentSortField.NAME);
    filter.setAscending(true);

    List<String> listed = new ArrayList<>();
    for (int offset = 0; offset < 9; offset += 3) {
      jcrDocumentFileStorage.getFolderChildNodes(filter, identity, offset, 3).forEach(child -> listed.add(child.getName()));
    }

    assertEquals(List.of("A", "C", "D", "E", "F", "B.lnk", "f1"), listed);
    assertEquals(List.of("E", "F", "B.lnk"),
                 jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 3, 3).stream().map(AbstractNode::getName).toList());
  }

  /**
   * A page is filled up to its limit whenever the folder holds more children,
   * however many of the rows read first the listing leaves out (shortcuts to
   * files among the folders, a shortcut whose target is gone): the rows are
   * read again past the last one read. So a listing asked for one child more
   * than a bound gets it whenever the folder holds that many, and a shorter
   * listing means the folder holds no more.
   */
  @Test
  public void getFolderChildNodesFillsThePageWhenRowsAreLeftOut() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identity.getUserId()).thenReturn("user");
    SessionImpl session = mockFolderListingSession(identity);
    List<Node> folderRows = new ArrayList<>();
    createFileMock("target", Calendar.getInstance(), session);
    for (int i = 0; i < 4; i++) {
      folderRows.add(createSymlinkMock("targetFileIdentifier", "fileShortcut" + i));
    }
    folderRows.add(createSymlinkMock("goneIdentifier", "deadShortcut"));
    for (int i = 10; i < 32; i++) {
      folderRows.add(createFolderMock("folder" + i, Calendar.getInstance(), session));
    }
    mockFolderListingQueries(session, folderRows, List.of());
    DocumentFolderFilter filter = new DocumentFolderFilter("12e2", "", 1L, "");
    filter.setSortField(DocumentSortField.NAME);
    filter.setAscending(true);

    List<AbstractNode> page = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 21);
    assertEquals(21, page.size());
    assertEquals("folder10", page.get(0).getName());
    assertEquals("folder30", page.get(20).getName());

    assertEquals(22, jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 23).size());
    assertEquals(22, jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 0).size());
  }

  /**
   * A folder's children are listed in the order the query serves them, names
   * compared whatever their case by the query itself, and paged over that
   * order: reading the listing page by page gives the one-shot listing. The
   * rows come in the repository's case-insensitive order, which upper-cases
   * the names, so {@code _z} sorts after {@code B20}, where a lower-cased
   * comparison would put it first: a sort of the rows read, done again on
   * every longer read, would order a page otherwise than the one before it.
   * Mutants: the case-insensitive order not asked of the query, the rows read
   * sorted again.
   */
  @Test
  public void getFolderChildNodesPagesOverTheQuerysCaseInsensitiveOrder() throws Exception {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(identity.getUserId()).thenReturn("user");
    SessionImpl session = mockFolderListingSession(identity);
    List<String> names = new ArrayList<>();
    names.add("a");
    for (int i = 1; i <= 20; i++) {
      names.add("B%02d".formatted(i));
    }
    names.add("_z");
    List<Node> folderRows = new ArrayList<>();
    for (String name : names) {
      folderRows.add(createFolderMock(name, Calendar.getInstance(), session));
    }
    List<QueryImpl> queries = mockFolderListingQueries(session, folderRows, List.of());
    DocumentFolderFilter filter = new DocumentFolderFilter("12e2", "", 1L, "");
    filter.setSortField(DocumentSortField.NAME);
    filter.setAscending(true);

    List<String> oneShot = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 0)
                                                 .stream()
                                                 .map(AbstractNode::getName)
                                                 .toList();
    for (int limit : List.of(20, 5)) {
      List<String> paged = new ArrayList<>();
      for (int offset = 0; offset < names.size(); offset += limit) {
        jcrDocumentFileStorage.getFolderChildNodes(filter, identity, offset, limit).forEach(child -> paged.add(child.getName()));
      }
      assertEquals("pages of " + limit, oneShot, paged);
    }

    assertEquals(names, oneShot);
    assertFalse(queries.isEmpty());
    for (QueryImpl query : queries) {
      verify(query).setCaseInsensitiveOrder(true);
    }
  }

  /**
   * Opens the user's session on a parent folder whose children the listing
   * converts with the real conversion code.
   *
   * @param identity the user's identity
   * @return the user's session
   */
  private SessionImpl mockFolderListingSession(org.exoplatform.services.security.Identity identity) throws Exception {
    SessionProvider sessionProvider = mock(SessionProvider.class);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(sessionProvider);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    SessionImpl session = mock(SessionImpl.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    Node parentNode = mock(Node.class);
    when(parentNode.getPath()).thenReturn("/documents/path");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "12e2")).thenReturn(parentNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toNodesInRowOrder(any(), any(), any(), any(), any(), anyBoolean(), any()))
                      .thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toNodes(any(), any(), any(), any(), any(), anyBoolean(), any()))
                      .thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFolderNode(any(), any(), any(), any(), any())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getTitle(any())).thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.retrieveFileProperties(any(), any(), any(), any(), any()))
                      .thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(any(IdentityManager.class),
                                                              any(org.exoplatform.services.security.Identity.class),
                                                              any(Node.class),
                                                              anyString(),
                                                              any(SpaceService.class)))
                      .thenCallRealMethod();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(any(IdentityManager.class),
                                                              any(org.exoplatform.services.security.Identity.class),
                                                              any(Node.class),
                                                              any(FileNode.class),
                                                              any(SpaceService.class)))
                      .thenCallRealMethod();
    return session;
  }

  /**
   * Answers the folder query and the file query of a listing with the given
   * rows, served by the offset and the limit each query is given, no limit
   * serving every row past the offset.
   *
   * @param session the user's session
   * @param folderRows the rows of the folder query, in its order
   * @param fileRows the rows of the file query, in its order
   * @return the queries created, as they are created
   */
  private List<QueryImpl> mockFolderListingQueries(SessionImpl session, List<Node> folderRows, List<Node> fileRows) throws Exception {
    List<QueryImpl> queries = new ArrayList<>();
    WorkspaceImpl workspace = mock(WorkspaceImpl.class);
    QueryManager queryManager = mock(QueryManager.class);
    when(session.getWorkspace()).thenReturn(workspace);
    doReturn(queryManager).when(workspace).getQueryManager();
    when(queryManager.createQuery(anyString(), eq(Query.SQL))).thenAnswer(invocation -> {
      List<Node> rows = invocation.getArgument(0, String.class).contains("'nt:folder'") ? folderRows : fileRows;
      long[] offsetAndLimit = new long[2];
      QueryImpl query = mock(QueryImpl.class);
      queries.add(query);
      doAnswer(set -> offsetAndLimit[0] = set.getArgument(0, Long.class)).when(query).setOffset(anyLong());
      doAnswer(set -> offsetAndLimit[1] = set.getArgument(0, Long.class)).when(query).setLimit(anyLong());
      when(query.execute()).thenAnswer(execution -> {
        int from = (int) Math.min(offsetAndLimit[0], rows.size());
        int to = offsetAndLimit[1] <= 0 ? rows.size() : (int) Math.min(from + offsetAndLimit[1], rows.size());
        QueryResult result = mock(QueryResult.class);
        when(result.getNodes()).thenReturn(new org.exoplatform.services.jcr.impl.util.EntityCollection(new ArrayList<>(rows.subList(from,
                                                                                                                                          to))));
        return result;
      });
      return query;
    });
    return queries;
  }

  /** The user's session provider of the last upload folder mocked. */
  private SessionProvider                uploadSessionProvider;

  /**
   * Builds the handler's answer for a filed file: an XML document whose root
   * names the file's id, as {@code FileUploadHandler#getUploadedFile} writes
   * it.
   *
   * @param rootName the root element's name
   * @param uuid the id it carries, or null
   * @return the answer, with the status 200
   * @throws Exception never
   */
  private static javax.ws.rs.core.Response handlerAnswer(String rootName, String uuid) throws Exception {
    org.w3c.dom.Document document = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
    org.w3c.dom.Element root = document.createElement(rootName);
    if (uuid != null) {
      root.setAttribute("UUID", uuid);
    }
    document.appendChild(root);
    javax.ws.rs.core.Response response = mock(javax.ws.rs.core.Response.class);
    when(response.getStatus()).thenReturn(200);
    when(response.getEntity()).thenReturn(new javax.xml.transform.dom.DOMSource(document));
    return response;
  }

  /**
   * Mocks the user's session on a folder "1" the user can add documents to,
   * and stores an upload "up-1"; the user's session provider is kept in
   * {@link #uploadSessionProvider}.
   *
   * @param aclIdentity the user
   * @param folderNode the folder
   * @return the user's session
   * @throws Exception never
   */
  private Session uploadFolder(org.exoplatform.services.security.Identity aclIdentity, ExtendedNode folderNode) throws Exception {
    SessionProvider sessionProvider = mock(SessionProvider.class);
    uploadSessionProvider = sessionProvider;
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity)).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(folderNode);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(folderNode)).thenReturn(true);
    AccessControlEntry editEntry = new AccessControlEntry(aclIdentity.getUserId(), PermissionType.ADD_NODE);
    when(folderNode.getACL()).thenReturn(new AccessControlList(aclIdentity.getUserId(), Arrays.asList(editEntry)));
    when(uploadService.getUploadResource("up-1")).thenReturn(new org.exoplatform.upload.UploadResource("up-1"));
    return session;
  }

  /**
   * An upload is filed by the handler the Documents app files its uploads
   * through, under the user's own session, with the app's source and the
   * user's id, and the file it names is returned; the session is closed. As
   * the app does, the filing asks the handler to post no stream activity, and
   * the thread's document context is left as it was found, absent or set.
   * Mutants: another workspace, folder, upload, name, source, user or action
   * passed, the file read from another id, the session left open, the skip
   * not set, or not restored.
   *
   * @throws Exception never
   */
  @Test
  public void saveUploadedDocumentFilesThroughTheUploadHandler() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    ExtendedNode folderNode = mock(ExtendedNode.class);
    Session session = uploadFolder(aclIdentity, folderNode);
    org.exoplatform.wcm.connector.FileUploadHandler handler = mock(org.exoplatform.wcm.connector.FileUploadHandler.class);
    JCRDocumentFileStorage storage = spy(jcrDocumentFileStorage);
    doReturn(handler).when(storage).getFileUploadHandler();
    doReturn(List.of()).when(storage).getUploadFileValidators();
    javax.ws.rs.core.Response answer = handlerAnswer("file", "file-1");
    List<Object> skipDuringFiling = new ArrayList<>();
    when(handler.saveAsNTFile("collaboration", folderNode, "up-1", "Report.pdf", "en", "newApp", null, "john", "keepBoth")).thenAnswer(invocation -> {
      skipDuringFiling.add(org.exoplatform.services.context.DocumentContext.getCurrent()
                                                                         .getAttributes()
                                                                         .get(org.exoplatform.services.context.DocumentContext.IS_SKIP_RAISE_ACT));
      return answer;
    });
    Node fileNode = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "file-1")).thenReturn(fileNode);
    FileNode expected = new FileNode();
    expected.setId("file-1");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(identityManager, aclIdentity, fileNode, "", spaceService)).thenReturn(expected);

    java.util.Map<String, Object> documentAttributes = org.exoplatform.services.context.DocumentContext.getCurrent().getAttributes();
    documentAttributes.remove(org.exoplatform.services.context.DocumentContext.IS_SKIP_RAISE_ACT);

    FileNode result = storage.saveUploadedDocument("1", "up-1", "Report.pdf", null, aclIdentity);

    assertSame(expected, result);
    assertEquals(List.of(true), skipDuringFiling);
    assertFalse(documentAttributes.containsKey(org.exoplatform.services.context.DocumentContext.IS_SKIP_RAISE_ACT));

    documentAttributes.put(org.exoplatform.services.context.DocumentContext.IS_SKIP_RAISE_ACT, false);
    storage.saveUploadedDocument("1", "up-1", "Report.pdf", null, aclIdentity);
    assertEquals(List.of(true, true), skipDuringFiling);
    assertEquals(false, documentAttributes.remove(org.exoplatform.services.context.DocumentContext.IS_SKIP_RAISE_ACT));
    verify(handler, times(2)).saveAsNTFile("collaboration", folderNode, "up-1", "Report.pdf", "en", "newApp", null, "john", "keepBoth");
    verify(uploadSessionProvider, times(2)).close();
  }

  /**
   * An upload is refused before the handler runs when it isn't stored, its
   * folder isn't found, or the user can't add documents to the folder.
   * Mutants: any of the three checks dropped.
   *
   * @throws Exception never
   */
  @Test
  public void saveUploadedDocumentIsRefusedBeforeTheHandler() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    ExtendedNode folderNode = mock(ExtendedNode.class);
    Session session = uploadFolder(aclIdentity, folderNode);
    org.exoplatform.wcm.connector.FileUploadHandler handler = mock(org.exoplatform.wcm.connector.FileUploadHandler.class);
    JCRDocumentFileStorage storage = spy(jcrDocumentFileStorage);
    lenient().doReturn(handler).when(storage).getFileUploadHandler();
    lenient().doReturn(List.of()).when(storage).getUploadFileValidators();

    assertThrows(ObjectNotFoundException.class, () -> storage.saveUploadedDocument("1", "up-2", "a.pdf", null, aclIdentity));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "9")).thenReturn(null);
    assertThrows(ObjectNotFoundException.class, () -> storage.saveUploadedDocument("9", "up-1", "a.pdf", null, aclIdentity));
    // owned by another user: an ACL owner holds every right (EXO-93701)
    when(folderNode.getACL()).thenReturn(new AccessControlList("admin",
                                                               Arrays.asList(new AccessControlEntry("john", PermissionType.READ))));
    assertThrows(IllegalAccessException.class, () -> storage.saveUploadedDocument("1", "up-1", "a.pdf", null, aclIdentity));
    verifyNoInteractions(handler);
  }

  /**
   * An upload's name and conflict action are checked before its file is sent
   * as when it is filed: a folder of that name refuses a new version, keeping
   * both opens no session, and a missing folder is not found.
   * Mutants: the check not run, a session opened for keep_both, the folder
   * unchecked, the session left open.
   *
   * @throws Exception never
   */
  @Test
  public void checkUploadConflictChecksAsTheFilingDoes() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    ExtendedNode folderNode = mock(ExtendedNode.class);
    Session session = uploadFolder(aclIdentity, folderNode);
    Node existing = mock(Node.class);
    when(folderNode.hasNode("report.pdf")).thenReturn(true);
    doReturn(existing).when(folderNode).getNode("report.pdf");

    jcrDocumentFileStorage.checkUploadConflict("1", "Report.pdf", org.exoplatform.documents.constant.UploadConflictAction.KEEP_BOTH, aclIdentity);
    verify(uploadSessionProvider, never()).getSession(anyString(), any());

    assertThrows(IllegalArgumentException.class,
                 () -> jcrDocumentFileStorage.checkUploadConflict("1",
                                                                  "Report.pdf",
                                                                  org.exoplatform.documents.constant.UploadConflictAction.NEW_VERSION,
                                                                  aclIdentity));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "9")).thenReturn(null);
    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.checkUploadConflict("9",
                                                                  "Report.pdf",
                                                                  org.exoplatform.documents.constant.UploadConflictAction.NEW_VERSION,
                                                                  aclIdentity));
    verify(uploadSessionProvider, times(2)).close();
  }

  /**
   * The conflict action maps to the handler's, on the node name the handler
   * computes, lower-cased: a new version of a file that isn't there keeps
   * both, of a versioned file is passed on, and of a folder or of a file that
   * keeps no versions is refused, since the handler would overwrite it.
   * Mutants: the node name not lower-cased, the absence not checked, the
   * folder or the unversioned file not refused.
   *
   * @throws Exception never
   */
  @Test
  public void theConflictActionMapsToTheHandlersOnItsNodeName() throws Exception {
    Node folder = mock(Node.class);
    Node existing = mock(Node.class);
    org.exoplatform.documents.constant.UploadConflictAction newVersion =
                                                                       org.exoplatform.documents.constant.UploadConflictAction.NEW_VERSION;

    assertEquals("keepBoth", JCRDocumentFileStorage.toExistenceAction(folder, "Report.pdf", null));
    assertEquals("keepBoth",
                 JCRDocumentFileStorage.toExistenceAction(folder,
                                                          "Report.pdf",
                                                          org.exoplatform.documents.constant.UploadConflictAction.KEEP_BOTH));
    verifyNoInteractions(folder);
    when(folder.getNode(anyString())).thenThrow(new PathNotFoundException());
    assertEquals("keepBoth", JCRDocumentFileStorage.toExistenceAction(folder, "Report.pdf", newVersion));

    when(folder.hasNode("report.pdf")).thenReturn(true);
    doReturn(existing).when(folder).getNode("report.pdf");
    when(existing.isNodeType("nt:file")).thenReturn(true);
    assertThrows(IllegalArgumentException.class, () -> JCRDocumentFileStorage.toExistenceAction(folder, "Report.pdf", newVersion));
    when(existing.isNodeType("mix:versionable")).thenReturn(true);
    assertEquals("createVersion", JCRDocumentFileStorage.toExistenceAction(folder, "Report.pdf", newVersion));

    when(existing.isNodeType("nt:file")).thenReturn(false);
    assertThrows(IllegalArgumentException.class, () -> JCRDocumentFileStorage.toExistenceAction(folder, "Report.pdf", newVersion));
  }

  /**
   * The handler's answer gives the filed file's id; a message document is a
   * refusal, and a server error a failure whose message doesn't carry the
   * engine's text.
   * Mutants: the root element unchecked, the engine's text shown.
   *
   * @throws Exception never
   */
  @Test
  public void theHandlersAnswerGivesTheFiledFile() throws Exception {
    assertEquals("file-1", JCRDocumentFileStorage.getSavedFileId(handlerAnswer("file", "file-1"), "a.pdf"));
    assertThrows(IllegalAccessException.class,
                 () -> JCRDocumentFileStorage.getSavedFileId(handlerAnswer("Message", null), "a.pdf"));

    javax.ws.rs.core.Response failure = mock(javax.ws.rs.core.Response.class);
    when(failure.getStatus()).thenReturn(500);
    when(failure.getEntity()).thenReturn("javax.jcr.AccessDeniedException: /Users/j___/john/Private access denied for john");
    IllegalStateException e = assertThrows(IllegalStateException.class, () -> JCRDocumentFileStorage.getSavedFileId(failure, "a.pdf"));
    assertFalse(e.getMessage().contains("john"));
    assertTrue(e.getMessage().contains("a.pdf"));
  }

  /**
   * An upload is filed into the folder a shortcut targets, as the Documents
   * app shows a shortcut, and refused before the handler when its id names a
   * file, whose parent the handler would otherwise file into.
   * Mutants: the shortcut not resolved, a file accepted as the folder.
   *
   * @throws Exception never
   */
  @Test
  public void anUploadIsFiledIntoAFolderOnly() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    ExtendedNode folderNode = mock(ExtendedNode.class);
    Session session = uploadFolder(aclIdentity, folderNode);
    org.exoplatform.wcm.connector.FileUploadHandler handler = mock(org.exoplatform.wcm.connector.FileUploadHandler.class);
    JCRDocumentFileStorage storage = spy(jcrDocumentFileStorage);
    doReturn(handler).when(storage).getFileUploadHandler();
    doReturn(List.of()).when(storage).getUploadFileValidators();
    javax.ws.rs.core.Response answer = handlerAnswer("file", "file-1");
    when(handler.saveAsNTFile("collaboration", folderNode, "up-1", "a.pdf", "en", "newApp", null, "john", "keepBoth")).thenReturn(answer);
    Node fileNode = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "file-1")).thenReturn(fileNode);

    Node shortcut = mock(Node.class);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property target = mock(Property.class);
    when(target.getString()).thenReturn("1");
    when(shortcut.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(target);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "shortcut")).thenReturn(shortcut);
    storage.saveUploadedDocument("shortcut", "up-1", "a.pdf", null, aclIdentity);
    verify(handler).saveAsNTFile("collaboration", folderNode, "up-1", "a.pdf", "en", "newApp", null, "john", "keepBoth");

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(fileNode)).thenReturn(false);
    assertThrows(IllegalArgumentException.class, () -> storage.saveUploadedDocument("file-1", "up-1", "a.pdf", null, aclIdentity));
    assertThrows(IllegalArgumentException.class,
                 () -> storage.checkUploadConflict("file-1",
                                                   "a.pdf",
                                                   org.exoplatform.documents.constant.UploadConflictAction.NEW_VERSION,
                                                   aclIdentity));
    verify(handler, times(1)).saveAsNTFile(any(), any(), any(), any(), any(), any(), any(), any(), any());
  }

  /**
   * An upload is run through the platform's upload validators before it is
   * filed, as a browser upload is: a validator that supports the file reads
   * its bytes from a stream of its own, and its refusal stops the filing with
   * its message; a validator that doesn't support the file is not run.
   * Mutants: the validators not run, an unsupporting validator run, the
   * refusal swallowed.
   *
   * @throws Exception never
   */
  @Test
  public void anUploadIsValidatedBeforeItIsFiled() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    ExtendedNode folderNode = mock(ExtendedNode.class);
    uploadFolder(aclIdentity, folderNode);
    java.nio.file.Path stored = java.nio.file.Files.createTempFile("upload-", ".part");
    java.nio.file.Files.writeString(stored, "<svg onload='alert(1)'/>");
    org.exoplatform.upload.UploadResource resource = new org.exoplatform.upload.UploadResource("up-1");
    resource.setStoreLocation(stored.toString());
    resource.setMimeType("application/octet-stream");
    when(uploadService.getUploadResource("up-1")).thenReturn(resource);
    org.exoplatform.wcm.connector.FileUploadHandler handler = mock(org.exoplatform.wcm.connector.FileUploadHandler.class);
    org.exoplatform.upload.UploadFileValidator refusing = mock(org.exoplatform.upload.UploadFileValidator.class);
    org.exoplatform.upload.UploadFileValidator other = mock(org.exoplatform.upload.UploadFileValidator.class);
    when(refusing.supports("x.svg", "application/octet-stream")).thenReturn(true);
    List<String> read = new ArrayList<>();
    doAnswer(invocation -> {
      read.add(new String(((InputStream) invocation.getArgument(2)).readAllBytes()));
      throw new org.apache.commons.fileupload2.core.FileUploadException("Infected file detected. Uploading is forbidden");
    }).when(refusing).validate(eq("x.svg"), eq("application/octet-stream"), any(InputStream.class));
    JCRDocumentFileStorage storage = spy(jcrDocumentFileStorage);
    doReturn(handler).when(storage).getFileUploadHandler();
    doReturn(List.of(other, refusing)).when(storage).getUploadFileValidators();
    try {
      IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                      () -> storage.saveUploadedDocument("1", "up-1", "x.svg", null, aclIdentity));

      assertTrue(refusal.getMessage().contains("Infected file detected"));
      assertEquals(List.of("<svg onload='alert(1)'/>"), read);
      verify(other, never()).validate(any(), any(), any());
      verifyNoInteractions(handler);
    } finally {
      java.nio.file.Files.deleteIfExists(stored);
    }
  }

  /**
   * A file's content held in memory is checked by every validator that
   * supports it, each reading the whole content from its own stream, and a
   * refusal carries the validator's message.
   * Mutants: the content not validated, a validator handed a used stream,
   * the refusal swallowed.
   *
   * @throws Exception never
   */
  @Test
  public void aContentIsValidatedByEveryValidatorThatSupportsIt() throws Exception {
    org.exoplatform.upload.UploadFileValidator first = mock(org.exoplatform.upload.UploadFileValidator.class);
    org.exoplatform.upload.UploadFileValidator refusing = mock(org.exoplatform.upload.UploadFileValidator.class);
    when(first.supports("x.svg", "image/svg+xml")).thenReturn(true);
    when(refusing.supports("x.svg", "image/svg+xml")).thenReturn(true);
    List<String> read = new ArrayList<>();
    doAnswer(invocation -> read.add(new String(((InputStream) invocation.getArgument(2)).readAllBytes()))).when(first)
                                                                                                        .validate(any(), any(), any());
    doAnswer(invocation -> {
      read.add(new String(((InputStream) invocation.getArgument(2)).readAllBytes()));
      throw new org.apache.commons.fileupload2.core.FileUploadException("Infected file detected");
    }).when(refusing).validate(any(), any(), any());
    JCRDocumentFileStorage storage = spy(jcrDocumentFileStorage);
    doReturn(List.of(first, refusing)).when(storage).getUploadFileValidators();

    IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                    () -> storage.validateUploadedContent("x.svg", "image/svg+xml", "<svg/>".getBytes()));

    assertTrue(refusal.getMessage().contains("Infected file detected"));
    assertEquals(List.of("<svg/>", "<svg/>"), read);
  }

  /**
   * A file on disk is checked by every validator that supports it, under the
   * name and type given, each reading the whole file from its own stream
   * opened on the disk file, a validator that doesn't support it being
   * skipped; a refusal carries the validator's message, and a file that
   * can't be read is reported as not checked.
   * Mutants: the file not validated, a validator handed a used stream, the
   * name or type not passed on, an unsupporting validator called, the
   * refusal swallowed.
   *
   * @throws Exception never
   */
  @Test
  public void aFileOnDiskIsValidatedByEveryValidatorThatSupportsIt() throws Exception {
    org.exoplatform.upload.UploadFileValidator first = mock(org.exoplatform.upload.UploadFileValidator.class);
    org.exoplatform.upload.UploadFileValidator refusing = mock(org.exoplatform.upload.UploadFileValidator.class);
    org.exoplatform.upload.UploadFileValidator other = mock(org.exoplatform.upload.UploadFileValidator.class);
    when(first.supports("x.svg", "image/svg+xml")).thenReturn(true);
    when(refusing.supports("x.svg", "image/svg+xml")).thenReturn(true);
    List<String> read = new ArrayList<>();
    doAnswer(invocation -> read.add(new String(((InputStream) invocation.getArgument(2)).readAllBytes()))).when(first)
                                                                                                        .validate(eq("x.svg"),
                                                                                                                  eq("image/svg+xml"),
                                                                                                                  any());
    doAnswer(invocation -> {
      read.add(new String(((InputStream) invocation.getArgument(2)).readAllBytes()));
      throw new org.apache.commons.fileupload2.core.FileUploadException("Infected file detected");
    }).when(refusing).validate(eq("x.svg"), eq("image/svg+xml"), any());
    JCRDocumentFileStorage storage = spy(jcrDocumentFileStorage);
    doReturn(List.of(first, other, refusing)).when(storage).getUploadFileValidators();
    java.nio.file.Path file = java.nio.file.Files.createTempFile("upload", ".svg");
    try {
      java.nio.file.Files.writeString(file, "<svg/>");

      IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                      () -> storage.validateUploadedFile("x.svg", "image/svg+xml", file));

      assertTrue(refusal.getMessage().contains("Infected file detected"));
      assertEquals(List.of("<svg/>", "<svg/>"), read);
      verify(other, never()).validate(any(), any(), any());
    } finally {
      java.nio.file.Files.deleteIfExists(file);
    }
    assertThrows(IllegalStateException.class, () -> storage.validateUploadedFile("x.svg", "image/svg+xml", file));
  }

  @Test
  public void getTranscriptionStateReadsTheStoredStateWithTheViewersRights() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);
    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "PROCESSING");
    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_PROGRESS, "3/9");
    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_LANGUAGE, "en");
    Property duration = mock(Property.class);
    when(duration.getLong()).thenReturn(5400L);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_DURATION)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_DURATION)).thenReturn(duration);
    Calendar updated = Calendar.getInstance();
    Property updatedProperty = mock(Property.class);
    when(updatedProperty.getDate()).thenReturn(updated);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED)).thenReturn(updatedProperty);

    TranscriptionState state = jcrDocumentFileStorage.getTranscriptionState("1", viewer);

    assertEquals(TranscriptionStatus.PROCESSING, state.status());
    assertEquals("3/9", state.progress());
    assertEquals("en", state.language());
    assertEquals(Long.valueOf(5400L), state.durationSeconds());
    assertEquals(Long.valueOf(updated.getTimeInMillis()), state.updated());
    assertNull(state.error());
    assertFalse(state.hasSegments());
    assertTrue(state.media());
  }

  @Test
  public void getTranscriptionStateReadsAnOldTranscriptAsDoneAndAnEmptyPlaceholderAsNeverTranscribed() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "audio/ogg");
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION)).thenReturn(true);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION)).thenReturn(true);
    Property transcript = mock(Property.class);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION)).thenReturn(transcript);

    when(transcript.getLength()).thenReturn(42L);
    assertEquals(TranscriptionStatus.DONE, jcrDocumentFileStorage.getTranscriptionState("1", viewer).status());

    when(transcript.getLength()).thenReturn(0L);
    TranscriptionState placeholder = jcrDocumentFileStorage.getTranscriptionState("1", viewer);
    assertNull("Expected the empty placeholder of the former listener to read as never transcribed", placeholder.status());
    assertTrue(placeholder.media());
  }

  @Test
  public void getTranscriptionStateTellsAFileThatIsNoMedia() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "application/pdf");

    assertFalse(jcrDocumentFileStorage.getTranscriptionState("1", viewer).media());
    when(node.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(false);
    assertFalse(jcrDocumentFileStorage.getTranscriptionState("1", viewer).media());
  }

  @Test
  public void getTranscriptionStateOfAFileTheViewerCannotSeeIsNotFound() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(null);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getTranscriptionState("1", viewer));
  }

  @Test
  public void updateTranscriptionStateWritesEveryFieldAsTheSystem() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(false);
    Property duration = mock(Property.class);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_DURATION)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_DURATION)).thenReturn(duration);

    jcrDocumentFileStorage.updateTranscriptionState("1",
                                                    TranscriptionState.builder()
                                                                      .status(TranscriptionStatus.FAILED)
                                                                      .error("provider.timeout")
                                                                      .build());

    verify(node).addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_STATE);
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "FAILED");
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_ERROR, "provider.timeout");
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_PROGRESS, (String) null);
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_LANGUAGE, (String) null);
    verify(duration).remove();
    verify(node).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED), any(Calendar.class));
    verify(session).save();
  }

  @Test
  public void markTranscriptionQueuedWritesOnlyAFileWithNoStateYet() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);
    assertFalse(jcrDocumentFileStorage.markTranscriptionQueued("1"));
    verify(node, never()).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_STATUS), anyString());
    verify(session, never()).save();

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(false);
    assertTrue(jcrDocumentFileStorage.markTranscriptionQueued("1"));
    verify(node).addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_STATE);
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "QUEUED");
    verify(session).save();
  }

  @Test
  public void clearTranscriptionStateRemovesOnlyTheStateOfAFileNotTranscribedYet() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(false);
    assertFalse(jcrDocumentFileStorage.clearTranscriptionState("1"));

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);
    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "DONE");
    assertFalse(jcrDocumentFileStorage.clearTranscriptionState("1"));
    verify(node, never()).removeMixin(anyString());
    verify(session, never()).save();

    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "QUEUED");
    assertTrue(jcrDocumentFileStorage.clearTranscriptionState("1"));
    verify(node).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_STATE);
    verify(session).save();
  }

  @Test
  public void markTranscriptionQueuedOfAFileNotSavedYetIsNotFound() throws Exception {
    Session session = mockSystemSession();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(null);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.markTranscriptionQueued("1"));
  }

  @Test
  public void completeTranscriptionWritesTheTextTheSegmentsAndTheStateInOneSave() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");

    jcrDocumentFileStorage.completeTranscription("1",
                                                 "bonjour à tous",
                                                 "[{\"start\":0.0,\"end\":2.0,\"text\":\"bonjour\"}]",
                                                 TranscriptionState.builder()
                                                                   .status(TranscriptionStatus.DONE)
                                                                   .language("fr")
                                                                   .durationSeconds(5400L)
                                                                   .build());

    verify(node).addMixin(NodeTypeConstants.EXO_TRANSCRIPTION);
    verify(node).addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_STATE);
    ArgumentCaptor<InputStream> text = ArgumentCaptor.forClass(InputStream.class);
    verify(node).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION), text.capture());
    assertEquals("bonjour à tous", new String(text.getValue().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
    verify(node).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS), any(InputStream.class));
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "DONE");
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_LANGUAGE, "fr");
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_DURATION, 5400L);
    verify(session, times(1)).save();
  }

  @Test
  public void completeTranscriptionWithoutSegmentsRemovesThePreviousOnes() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");
    Property segments = mock(Property.class);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenReturn(segments);

    jcrDocumentFileStorage.completeTranscription("1",
                                                 "hello",
                                                 null,
                                                 TranscriptionState.builder().status(TranscriptionStatus.DONE).build());

    verify(segments).remove();
    verify(node, never()).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS), any(InputStream.class));
  }

  /**
   * A new transcript drops the chapters made from the previous one, so that the
   * transcript never shows under chapters that do not describe it (EXO-92122).
   */
  @Test
  public void completeTranscriptionRemovesTheChaptersOfThePreviousTranscript() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");
    TranscriptionState done = TranscriptionState.builder().status(TranscriptionStatus.DONE).build();

    jcrDocumentFileStorage.completeTranscription("1", "hello", null, done);
    verify(node, never()).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS);

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS)).thenReturn(true);
    jcrDocumentFileStorage.completeTranscription("1", "hello", null, done);
    verify(node).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS);
  }

  /**
   * Chapters are written only over the transcript they were made from: done,
   * and with the update time read before making them; a transcript redone or
   * queued again in between keeps no chapters (EXO-92122).
   */
  @Test
  public void saveTranscriptionChaptersWritesOnlyOverTheTranscriptTheyWereMadeFrom() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);
    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "DONE");
    Calendar updated = Calendar.getInstance();
    Property updatedProperty = mock(Property.class);
    when(updatedProperty.getDate()).thenReturn(updated);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED)).thenReturn(updatedProperty);
    String chapters = "[{\"start\":0.0,\"index\":0,\"title\":\"Welcome\",\"summary\":\"Hello.\"}]";

    assertFalse(jcrDocumentFileStorage.saveTranscriptionChapters("1", chapters, updated.getTimeInMillis() - 1));
    assertFalse(jcrDocumentFileStorage.saveTranscriptionChapters("1", chapters, updated.getTimeInMillis() + 1));
    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "QUEUED");
    assertFalse(jcrDocumentFileStorage.saveTranscriptionChapters("1", chapters, updated.getTimeInMillis()));
    verify(node, never()).addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS);
    verify(session, never()).save();

    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "DONE");
    assertTrue(jcrDocumentFileStorage.saveTranscriptionChapters("1", chapters, updated.getTimeInMillis()));
    verify(node).addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS);
    ArgumentCaptor<InputStream> written = ArgumentCaptor.forClass(InputStream.class);
    verify(node).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS), written.capture());
    assertEquals(chapters, new String(written.getValue().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
    verify(node, never()).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED), any(Calendar.class));
    verify(session).save();
  }

  /**
   * Chapters are written under the file's speaker lock, and the lock is
   * released after the save and after a refusal: the chapters mixin and the
   * speakers mixin are written with the file's whole mixin list, so a naming
   * and a chapters save never drop one another's (EXO-92123).
   */
  @Test
  public void saveTranscriptionChaptersWritesUnderTheSpeakerLock() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);
    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "DONE");
    Calendar updated = Calendar.getInstance();
    Property updatedProperty = mock(Property.class);
    when(updatedProperty.getDate()).thenReturn(updated);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED)).thenReturn(updatedProperty);
    List<Boolean> lockedWhileWriting = new ArrayList<>();
    doAnswer(invocation -> lockedWhileWriting.add(JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread())).when(node)
                                                                                                                 .addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS);

    assertTrue(jcrDocumentFileStorage.saveTranscriptionChapters("1", "[]", updated.getTimeInMillis()));
    assertEquals("Expected the chapters mixin added under the file's lock", List.of(true), lockedWhileWriting);
    assertFalse("Expected the lock released after the save", JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());

    assertFalse(jcrDocumentFileStorage.saveTranscriptionChapters("1", "[]", updated.getTimeInMillis() + 1));
    assertFalse("Expected the lock released after a refusal", JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());
  }

  /**
   * Blank chapters are refused rather than stored as an empty list.
   */
  @Test
  public void saveTranscriptionChaptersRefusesBlankChapters() {
    assertThrows(IllegalArgumentException.class, () -> jcrDocumentFileStorage.saveTranscriptionChapters("1", " ", 1L));
  }

  /**
   * The chapters are read with the viewer's rights, and only from the chapters
   * mixin; the state tells whether there are any (EXO-92122).
   */
  @Test
  public void getTranscriptionChaptersReadsThemWithTheViewersRights() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);
    Property chapters = mock(Property.class);
    when(chapters.getStream()).thenAnswer(invocation -> new ByteArrayInputStream("[{\"title\":\"Été\"}]".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS)).thenReturn(chapters);

    assertNull(jcrDocumentFileStorage.getTranscriptionChapters("1", viewer));
    assertFalse(jcrDocumentFileStorage.getTranscriptionState("1", viewer).hasChapters());

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS)).thenReturn(true);
    assertEquals("[{\"title\":\"Été\"}]", jcrDocumentFileStorage.getTranscriptionChapters("1", viewer));
    assertTrue(jcrDocumentFileStorage.getTranscriptionState("1", viewer).hasChapters());

    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_CHAPTERS)).thenThrow(new javax.jcr.AccessDeniedException("john"));
    assertThrows(IllegalAccessException.class, () -> jcrDocumentFileStorage.getTranscriptionChapters("1", viewer));
  }

  /**
   * The segments are read with the viewer's rights: the session logs in with
   * the viewer current, whoever the thread's user is, and the thread's state is
   * back afterwards, on a refusal too.
   */
  @Test
  public void getTranscriptionSegmentsReadsThemWithTheViewersRights() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    org.exoplatform.services.security.ConversationState threadState =
                                                                     new org.exoplatform.services.security.ConversationState(new org.exoplatform.services.security.Identity("mary"));
    org.exoplatform.services.security.ConversationState.setCurrent(threadState);
    try {
      SessionProvider sessionProvider = mock(SessionProvider.class);
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, viewer)).thenReturn(sessionProvider);
      ManageableRepository manageableRepository = mock(ManageableRepository.class);
      when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
      Session session = mock(Session.class);
      java.util.List<String> loggedInAs = new java.util.ArrayList<>();
      when(sessionProvider.getSession("collaboration", manageableRepository)).thenAnswer(invocation -> {
        loggedInAs.add(org.exoplatform.services.security.ConversationState.getCurrent().getIdentity().getUserId());
        return session;
      });
      Node node = mockMediaNode(session, "video/mp4");
      when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);
      Property segments = mock(Property.class);
      when(segments.getStream()).thenAnswer(invocation -> new ByteArrayInputStream("[{\"text\":\"Été\"}]".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
      when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenReturn(true);
      when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenReturn(segments);

      assertEquals("[{\"text\":\"Été\"}]", jcrDocumentFileStorage.getTranscriptionSegments("1", viewer));
      assertEquals(java.util.List.of("john"), loggedInAs);
      assertSame(threadState, org.exoplatform.services.security.ConversationState.getCurrent());

      when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenThrow(new javax.jcr.AccessDeniedException("john"));
      assertThrows(IllegalAccessException.class, () -> jcrDocumentFileStorage.getTranscriptionSegments("1", viewer));
      assertSame(threadState, org.exoplatform.services.security.ConversationState.getCurrent());
    } finally {
      org.exoplatform.services.security.ConversationState.setCurrent(null);
    }
  }

  /**
   * Every transcript read or write made with a user's rights opens its session
   * with that user current, whoever the thread's user is, and gives the thread
   * its state back, whether the call succeeds or fails: the state, the
   * chapters, the speakers, their naming, the speaker proposals and the text.
   * Mutant: any one of the swaps dropped.
   */
  @Test
  public void everyTranscriptCallWithAUsersRightsLogsInAsThatUser() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    org.exoplatform.services.security.ConversationState threadState =
                                                                     new org.exoplatform.services.security.ConversationState(new org.exoplatform.services.security.Identity("mary"));
    org.exoplatform.services.security.ConversationState.setCurrent(threadState);
    try {
      SessionProvider sessionProvider = mock(SessionProvider.class);
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, viewer)).thenReturn(sessionProvider);
      ManageableRepository manageableRepository = mock(ManageableRepository.class);
      when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
      Session session = mock(Session.class);
      java.util.List<String> loggedInAs = new java.util.ArrayList<>();
      when(sessionProvider.getSession("collaboration", manageableRepository)).thenAnswer(invocation -> {
        loggedInAs.add(org.exoplatform.services.security.ConversationState.getCurrent().getIdentity().getUserId());
        return session;
      });
      mockMediaNode(session, "video/mp4");
      java.util.List<java.util.concurrent.Callable<Object>> calls =
                                                                 java.util.List.of(() -> jcrDocumentFileStorage.getTranscriptionState("1", viewer),
                                                                                   () -> jcrDocumentFileStorage.getTranscriptionChapters("1", viewer),
                                                                                   () -> jcrDocumentFileStorage.getTranscriptionSpeakers("1", viewer),
                                                                                   () -> {
                                                                                     jcrDocumentFileStorage.setTranscriptionSpeaker("1", "0", "7", viewer);
                                                                                     return null;
                                                                                   },
                                                                                   () -> jcrDocumentFileStorage.getTranscriptionSpeakerSuggestions("1", viewer),
                                                                                   () -> {
                                                                                     jcrDocumentFileStorage.removeTranscriptionSpeakerSuggestion("1", "0", viewer);
                                                                                     return null;
                                                                                   },
                                                                                   () -> jcrDocumentFileStorage.applyTranscriptionSpeakerSuggestion("1",
                                                                                                                                                    new TranscriptionSpeakerSuggestion("0",
                                                                                                                                                                                       7L,
                                                                                                                                                                                       true,
                                                                                                                                                                                       false,
                                                                                                                                                                                       java.util.List.of()),
                                                                                                                                                    1L,
                                                                                                                                                    viewer),
                                                                                   () -> jcrDocumentFileStorage.getAudioTranscription("1", viewer),
                                                                                   () -> {
                                                                                     jcrDocumentFileStorage.updateAudioTranscription("1", "text", viewer);
                                                                                     return null;
                                                                                   });
      for (int i = 0; i < calls.size(); i++) {
        try {
          calls.get(i).call();
        } catch (Exception e) { // NOSONAR the outcome of a call on a bare node is not what this test checks
        }
        assertEquals("call " + i + " opened its session once", i + 1, loggedInAs.size());
        assertEquals("call " + i + " logged in as the viewer", "john", loggedInAs.get(i));
        assertSame("call " + i + " gave the thread its state back", threadState, org.exoplatform.services.security.ConversationState.getCurrent());
      }
    } finally {
      org.exoplatform.services.security.ConversationState.setCurrent(null);
    }
  }

  /**
   * The background work on a transcript reads its segments as the system.
   */
  @Test
  public void getTranscriptionSegmentsReadsThemAsTheSystem() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);

    assertNull(jcrDocumentFileStorage.getTranscriptionSegments("1"));

    Property segments = mock(Property.class);
    when(segments.getStream()).thenReturn(new ByteArrayInputStream("[]".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenReturn(segments);
    assertEquals("[]", jcrDocumentFileStorage.getTranscriptionSegments("1"));
  }

  /**
   * The named speakers are read with the viewer's rights, a malformed value
   * left out (EXO-92123).
   */
  @Test
  public void getTranscriptionSpeakersReadsTheNamedSpeakersWithTheViewersRights() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Node node = mockMediaNode(mockViewerSession(viewer), "video/mp4");
    mockSpeakers(node, "2=43", "1=42", "broken", "3=");

    assertEquals(Map.of("1", "42", "2", "43"), jcrDocumentFileStorage.getTranscriptionSpeakers("1", viewer));

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS)).thenReturn(false);
    assertEquals(Map.of(), jcrDocumentFileStorage.getTranscriptionSpeakers("1", viewer));
  }

  /**
   * Naming a speaker keeps the others, and adds the mixin the first time.
   */
  @Test
  public void setTranscriptionSpeakerKeepsTheOtherSpeakers_andAddsTheMixinTheFirstTime() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenReturn(true);
    mockSpeakers(node, "1=42");
    java.util.concurrent.atomic.AtomicBoolean lockedWhileWriting = new java.util.concurrent.atomic.AtomicBoolean();
    doAnswer(invocation -> {
      lockedWhileWriting.set(JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());
      return null;
    }).when(node).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER), any(String[].class));

    jcrDocumentFileStorage.setTranscriptionSpeaker("1", "2", "43", viewer);

    assertTrue("Expected the file's names rewritten under its lock, so that two saves never drop one", lockedWhileWriting.get());
    assertFalse("Expected the lock released after the save", JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());

    verify(node, never()).addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER, new String[] { "1=42", "2=43" });
    verify(session).save();

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS)).thenReturn(false);
    jcrDocumentFileStorage.setTranscriptionSpeaker("1", "1", "44", viewer);

    verify(node).addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER, new String[] { "1=44" });
  }

  /**
   * A guest's name is stored and read back as is beside a person's identity
   * id, an {@code =} or a non-ASCII character in the name included: only the
   * first {@code =} ends the speaker number (EXO-92123).
   */
  @Test
  public void aGuestNameIsStoredAndReadBackAsIs() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenReturn(true);
    mockSpeakers(node, "1=42", "2=name:Jean-Luc =Ö");

    assertEquals(Map.of("1", "42", "2", "name:Jean-Luc =Ö"), jcrDocumentFileStorage.getTranscriptionSpeakers("1", viewer));

    jcrDocumentFileStorage.setTranscriptionSpeaker("1", "3", "name:Zoé", viewer);

    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER, new String[] { "1=42", "2=name:Jean-Luc =Ö", "3=name:Zoé" });
  }

  /**
   * Unnaming the last named speaker removes the mixin, and any other one only
   * its value.
   */
  @Test
  public void unnamingASpeakerRemovesItsValue_andTheMixinWithTheLastOne() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenReturn(true);
    mockSpeakers(node, "1=42", "2=43");

    jcrDocumentFileStorage.setTranscriptionSpeaker("1", "1", null, viewer);
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER, new String[] { "2=43" });
    verify(node, never()).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);

    mockSpeakers(node, "2=43");
    jcrDocumentFileStorage.setTranscriptionSpeaker("1", "2", null, viewer);
    verify(node).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);
  }

  /**
   * A person who names, renames or unnames a speaker drops the proposal the
   * platform applied to it, in the same save: the « named from the call's
   * attendees » mark never shows on a name a person gave. A proposal still
   * waiting for a person is kept.
   */
  @Test
  public void aPersonNamingASpeakerDropsTheProposalThePlatformAppliedToIt() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenReturn(true);
    mockSpeakers(node, "1=42");
    mockSuggestions(node, "1=42|strong|auto|1|", "2=43|likely|manual|2|");

    jcrDocumentFileStorage.setTranscriptionSpeaker("1", "1", null, viewer);

    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION, new String[] { "2=43|likely|manual|2|" });
    verify(session).save();

    mockSuggestions(node, "2=43|likely|manual|2|");
    jcrDocumentFileStorage.setTranscriptionSpeaker("1", "2", "44", viewer);

    verify(node, times(1)).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION), any(String[].class));
  }

  /**
   * A user who cannot edit the file names no speaker.
   */
  @Test
  public void setTranscriptionSpeakerIsRefusedToAUserWhoCannotEditTheFile() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenReturn(false);

    assertThrows(IllegalAccessException.class, () -> jcrDocumentFileStorage.setTranscriptionSpeaker("1", "1", "42", viewer));
    assertFalse("Expected the lock released after a refusal", JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());

    verify(node, never()).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER), any(String[].class));
    verify(session, never()).save();
  }

  /**
   * A new transcript numbers its speakers anew, and a cleared state starts
   * over: both forget the people named before, and the people proposed.
   */
  @Test
  public void aNewTranscriptOrAClearedStateForgetsTheNamedSpeakers() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS)).thenReturn(true);
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS)).thenReturn(true);
    List<Boolean> lockedWhileForgetting = new ArrayList<>();
    doAnswer(invocation -> lockedWhileForgetting.add(JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread())).when(node)
                                                                                                                   .removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);

    jcrDocumentFileStorage.completeTranscription("1", "hello", null, TranscriptionState.builder().status(TranscriptionStatus.DONE).build());
    verify(node).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);
    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "FAILED");
    assertTrue(jcrDocumentFileStorage.clearTranscriptionState("1"));
    verify(node, times(2)).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);
    verify(node, times(2)).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS);
    assertEquals("Expected the names forgotten under the file's lock, so that a save naming a speaker never brings them back",
                 List.of(true, true),
                 lockedWhileForgetting);
    assertFalse(JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());
  }

  /**
   * A request naming a speaker waits a bounded time for a save of the same
   * file running on another thread, then gives up without writing.
   */
  @Test
  public void namingASpeakerGivesUpWhenAnotherSaveOfTheFileHoldsItsLock() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenReturn(true);
    java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
    Thread other = new Thread(() -> {
      JCRDocumentFileStorage.speakerLock("1").lock();
      try {
        held.countDown();
        release.await();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } finally {
        JCRDocumentFileStorage.speakerLock("1").unlock();
      }
    });
    long wait = JCRDocumentFileStorage.speakerLockWaitMillis;
    JCRDocumentFileStorage.speakerLockWaitMillis = 50;
    try {
      other.start();
      held.await();

      assertThrows(TranscriptionBusyException.class, () -> jcrDocumentFileStorage.setTranscriptionSpeaker("1", "1", "42", viewer));

      verify(node, never()).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER), any(String[].class));
    } finally {
      JCRDocumentFileStorage.speakerLockWaitMillis = wait;
      release.countDown();
      other.join();
    }
  }

  /**
   * A file whose speakers nobody named has no mixin to remove.
   */
  @Test
  public void aNewTranscriptOfAFileWithoutNamedSpeakersRemovesNoMixin() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");

    jcrDocumentFileStorage.completeTranscription("1", "hello", null, TranscriptionState.builder().status(TranscriptionStatus.DONE).build());

    verify(node, never()).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS);
  }

  /**
   * Proposals are written as the system, under the file's lock, one value per
   * speaker, a proposal made by elimination with its premise; saving none
   * removes their mixin; nothing is written over a transcript made since.
   */
  @Test
  public void speakerProposalsAreSavedAsTheSystem_andNoneRemovesThem() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");
    mockDoneTranscript(node, 1000L);
    java.util.concurrent.atomic.AtomicBoolean lockedWhileWriting = new java.util.concurrent.atomic.AtomicBoolean();
    doAnswer(invocation -> {
      lockedWhileWriting.set(JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());
      return null;
    }).when(node).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION), any(String[].class));

    assertTrue(jcrDocumentFileStorage.saveTranscriptionSpeakerSuggestions("1",
                                                                          List.of(new TranscriptionSpeakerSuggestion("1", 42, true, true, List.of(3, 7)),
                                                                                  new TranscriptionSpeakerSuggestion("2",
                                                                                                                     43,
                                                                                                                     false,
                                                                                                                     false,
                                                                                                                     List.of(),
                                                                                                                     "1",
                                                                                                                     42L)),
                                                                          1000L));

    verify(node).addMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS);
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION,
                             new String[] { "1=42|strong|auto|3,7|", "2=43|likely|manual||1=42" });
    verify(session).save();
    assertTrue("Expected the proposals written under the file's lock", lockedWhileWriting.get());

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS)).thenReturn(true);
    assertTrue(jcrDocumentFileStorage.saveTranscriptionSpeakerSuggestions("1", List.of(), 1000L));

    verify(node).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS);

    assertFalse("Expected nothing written over a transcript made since",
                jcrDocumentFileStorage.saveTranscriptionSpeakerSuggestions("1",
                                                                           List.of(new TranscriptionSpeakerSuggestion("1", 44, true, false, List.of())),
                                                                           999L));
    verify(session, times(2)).save();

    // a state that is no longer done refuses them even when written in the same millisecond
    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "QUEUED");
    assertFalse(jcrDocumentFileStorage.saveTranscriptionSpeakerSuggestions("1", List.of(), 1000L));
    verify(session, times(2)).save();
    assertFalse(JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());
  }

  /**
   * Proposals are read with the viewer's rights; a value that cannot be read is
   * skipped rather than failing the others.
   */
  @Test
  public void speakerProposalsAreReadWithTheViewersRights_andAnUnreadableValueIsSkipped() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    mockSuggestions(node,
                    "1=42|strong|auto|3,7|",
                    "broken",
                    "1=42|strong|auto|3,7",
                    "2=x|likely|manual||",
                    "3=44|likely|manual|1,a|",
                    "4=45|strong|manual||1=x",
                    "2=43|likely|manual||1=42");

    assertEquals(List.of(new TranscriptionSpeakerSuggestion("1", 42, true, true, List.of(3, 7)),
                         new TranscriptionSpeakerSuggestion("2", 43, false, false, List.of(), "1", 42L)),
                 jcrDocumentFileStorage.getTranscriptionSpeakerSuggestions("1", viewer));

    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS)).thenReturn(false);
    assertEquals(List.of(), jcrDocumentFileStorage.getTranscriptionSpeakerSuggestions("1", viewer));
  }

  /**
   * Dismissing a proposal and applying one wait a bounded time for a save of
   * the same file running on another thread, then give up as busy without
   * writing, as naming a speaker does.
   */
  @Test
  public void dismissingOrApplyingAProposalGivesUpAsBusyWhenAnotherSaveOfTheFileHoldsItsLock() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenReturn(true);
    mockSuggestions(node, "1=42|strong|manual|3|");
    java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
    Thread other = new Thread(() -> {
      JCRDocumentFileStorage.speakerLock("1").lock();
      try {
        held.countDown();
        release.await();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } finally {
        JCRDocumentFileStorage.speakerLock("1").unlock();
      }
    });
    long wait = JCRDocumentFileStorage.speakerLockWaitMillis;
    JCRDocumentFileStorage.speakerLockWaitMillis = 50;
    try {
      other.start();
      held.await();

      assertThrows(TranscriptionBusyException.class, () -> jcrDocumentFileStorage.removeTranscriptionSpeakerSuggestion("1", "1", viewer));
      assertThrows(TranscriptionBusyException.class,
                   () -> jcrDocumentFileStorage.applyTranscriptionSpeakerSuggestion("1",
                                                                                    new TranscriptionSpeakerSuggestion("1", 42, true, false, List.of(3)),
                                                                                    1000L,
                                                                                    viewer));

      verify(node, never()).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION), any(String[].class));
      verify(node, never()).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER), any(String[].class));
    } finally {
      JCRDocumentFileStorage.speakerLockWaitMillis = wait;
      release.countDown();
      other.join();
    }
  }

  /**
   * Dismissing a proposal keeps the others, removes the mixin with the last
   * one, and is refused to a user who cannot edit the file.
   */
  @Test
  public void dismissingASpeakerProposalKeepsTheOthers_andIsRefusedToANonEditor() throws Exception {
    org.exoplatform.services.security.Identity viewer = new org.exoplatform.services.security.Identity("john");
    Session session = mockViewerSession(viewer);
    Node node = mockMediaNode(session, "video/mp4");
    mockSuggestions(node, "1=42|strong|manual|3|", "2=43|likely|manual|5|");

    assertThrows(IllegalAccessException.class, () -> jcrDocumentFileStorage.removeTranscriptionSpeakerSuggestion("1", "1", viewer));
    verify(node, never()).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION), any(String[].class));

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenReturn(true);
    jcrDocumentFileStorage.removeTranscriptionSpeakerSuggestion("1", "1", viewer);

    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION, new String[] { "2=43|likely|manual|5|" });
    verify(session).save();

    mockSuggestions(node, "2=43|likely|manual|5|");
    jcrDocumentFileStorage.removeTranscriptionSpeakerSuggestion("1", "2", viewer);
    verify(node).removeMixin(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS);
    assertFalse(JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());
  }

  /**
   * A proposal names its speaker, as a user who can edit the file, only when
   * everything it depends on still holds when the name is written: the same
   * transcript, the proposal still stored (not dismissed), neither the speaker
   * nor the person named. One made by elimination is never applied, even while
   * its other voice is still named after the person it was taken to be. The
   * name and the proposal's applied mark are written in one save under the
   * file's lock.
   */
  @Test
  public void applyingAProposalRereadsEverythingItDependsOn() throws Exception {
    org.exoplatform.services.security.Identity owner = new org.exoplatform.services.security.Identity("mary");
    Session session = mockViewerSession(owner);
    Node node = mockMediaNode(session, "video/mp4");
    mockSpeakers(node, "1=42");
    mockDoneTranscript(node, 1000L);
    mockSuggestions(node, "2=43|strong|manual|1|", "3=44|strong|manual|2|", "4=42|strong|manual|2|", "1=44|strong|manual|2|", "6=46|strong|manual|1|1=42");
    TranscriptionSpeakerSuggestion strong = new TranscriptionSpeakerSuggestion("2", 43, true, false, List.of(1));
    java.util.concurrent.atomic.AtomicBoolean lockedWhileWriting = new java.util.concurrent.atomic.AtomicBoolean();
    doAnswer(invocation -> {
      lockedWhileWriting.set(JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());
      return null;
    }).when(node).setProperty(eq(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER), any(String[].class));

    assertThrows(IllegalAccessException.class, () -> jcrDocumentFileStorage.applyTranscriptionSpeakerSuggestion("1", strong, 1000L, owner));

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.hasEditPermission(session, node)).thenReturn(true);
    assertFalse("Expected no voice of a transcript made since named",
                jcrDocumentFileStorage.applyTranscriptionSpeakerSuggestion("1", strong, 999L, owner));
    assertFalse("Expected a dismissed proposal not applied",
                jcrDocumentFileStorage.applyTranscriptionSpeakerSuggestion("1",
                                                                           new TranscriptionSpeakerSuggestion("5", 45, true, false, List.of()),
                                                                           1000L,
                                                                           owner));
    assertFalse("Expected a proposal stored for another person not applied",
                jcrDocumentFileStorage.applyTranscriptionSpeakerSuggestion("1",
                                                                           new TranscriptionSpeakerSuggestion("3", 45, true, false, List.of(2)),
                                                                           1000L,
                                                                           owner));
    assertFalse("Expected a named speaker kept",
                jcrDocumentFileStorage.applyTranscriptionSpeakerSuggestion("1",
                                                                           new TranscriptionSpeakerSuggestion("1", 44, true, false, List.of()),
                                                                           1000L,
                                                                           owner));
    assertFalse("Expected a person already naming a speaker not given a second one",
                jcrDocumentFileStorage.applyTranscriptionSpeakerSuggestion("1",
                                                                           new TranscriptionSpeakerSuggestion("4", 42, true, false, List.of(2)),
                                                                           1000L,
                                                                           owner));
    assertFalse("Expected a proposal by elimination never applied, even while its premise holds",
                jcrDocumentFileStorage.applyTranscriptionSpeakerSuggestion("1",
                                                                           new TranscriptionSpeakerSuggestion("6", 46, true, false, List.of(1), "1", 42L),
                                                                           1000L,
                                                                           owner));
    verify(session, never()).save();

    assertTrue(jcrDocumentFileStorage.applyTranscriptionSpeakerSuggestion("1", strong, 1000L, owner));
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER, new String[] { "1=42", "2=43" });
    verify(node).setProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION,
                             new String[] { "2=43|strong|auto|1|", "3=44|strong|manual|2|", "4=42|strong|manual|2|", "1=44|strong|manual|2|", "6=46|strong|manual|1|1=42" });
    verify(session).save();
    assertTrue("Expected the name written under the file's lock", lockedWhileWriting.get());
    assertFalse(JCRDocumentFileStorage.speakerLock("1").isHeldByCurrentThread());
  }

  /**
   * A file is for its owner, the users it is shared with one by one (not the
   * groups, not everyone, not the system) and the space whose documents hold
   * it.
   */
  @Test
  public void theAudienceOfAFileIsItsOwnerItsUsersAndItsSpace() throws Exception {
    Session session = mockSystemSession();
    ExtendedNode node = mock(ExtendedNode.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(node);
    mockStringProperty(node, NodeTypeConstants.EXO_OWNER, "mary");
    when(node.getPath()).thenReturn("/Groups/spaces/team/Documents/recordings/call.mp4");
    AccessControlList acl = mock(AccessControlList.class);
    when(node.getACL()).thenReturn(acl);
    when(acl.getPermissionEntries()).thenReturn(List.of(new AccessControlEntry("mary", PermissionType.READ),
                                                        new AccessControlEntry("john", PermissionType.READ),
                                                        new AccessControlEntry("john", PermissionType.SET_PROPERTY),
                                                        new AccessControlEntry("*:/spaces/team", PermissionType.READ),
                                                        new AccessControlEntry("any", PermissionType.READ),
                                                        new AccessControlEntry("__system", PermissionType.READ)));

    assertEquals(new DocumentAudience("mary", List.of("mary", "john"), "/spaces/team"), jcrDocumentFileStorage.getDocumentAudience("1"));

    when(node.hasProperty(NodeTypeConstants.EXO_OWNER)).thenReturn(false);
    when(node.getPath()).thenReturn("/Users/m___/ma___/mar___/mary/Private/recordings/call.mp4");
    assertEquals(new DocumentAudience(null, List.of("mary", "john"), null), jcrDocumentFileStorage.getDocumentAudience("1"));

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "2")).thenReturn(null);
    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentAudience("2"));
  }

  /**
   * The platform's background work reads a transcript's segments as the
   * system; a file with no transcription state, or no segments, has none.
   */
  @Test
  public void theSegmentsAreReadAsTheSystem_andNoneWithoutAState() throws Exception {
    Session session = mockSystemSession();
    Node node = mockMediaNode(session, "video/mp4");
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenReturn(true);
    Property segments = mock(Property.class);
    when(segments.getStream()).thenAnswer(invocation -> new java.io.ByteArrayInputStream("[{\"text\":\"é\"}]".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenReturn(segments);

    assertEquals("[{\"text\":\"é\"}]", jcrDocumentFileStorage.getTranscriptionSegments("1"));

    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenReturn(false);
    assertNull(jcrDocumentFileStorage.getTranscriptionSegments("1"));
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SEGMENTS)).thenReturn(true);
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(false);
    assertNull(jcrDocumentFileStorage.getTranscriptionSegments("1"));
  }

  /** Gives the node a done transcript updated at the given time, in milliseconds. */
  private void mockDoneTranscript(Node node, long updated) throws Exception {
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_STATE)).thenReturn(true);
    mockStringProperty(node, NodeTypeConstants.EXO_TRANSCRIPTION_STATUS, "DONE");
    Property updatedProperty = mock(Property.class);
    Calendar date = Calendar.getInstance();
    date.setTimeInMillis(updated);
    when(updatedProperty.getDate()).thenReturn(date);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED)).thenReturn(true);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_UPDATED)).thenReturn(updatedProperty);
  }

  /** Stores the given speaker proposals, in their stored form, on the node. */
  private void mockSuggestions(Node node, String... values) throws Exception {
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS)).thenReturn(true);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION)).thenReturn(true);
    Property property = mock(Property.class);
    Value[] jcrValues = new Value[values.length];
    for (int i = 0; i < values.length; i++) {
      jcrValues[i] = mock(Value.class);
      when(jcrValues[i].getString()).thenReturn(values[i]);
    }
    when(property.getValues()).thenReturn(jcrValues);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER_SUGGESTION)).thenReturn(property);
  }

  private void mockSpeakers(Node node, String... values) throws Exception {
    when(node.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKERS)).thenReturn(true);
    when(node.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER)).thenReturn(true);
    Property property = mock(Property.class);
    Value[] jcrValues = new Value[values.length];
    for (int i = 0; i < values.length; i++) {
      jcrValues[i] = mock(Value.class);
      when(jcrValues[i].getString()).thenReturn(values[i]);
    }
    when(property.getValues()).thenReturn(jcrValues);
    when(node.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION_SPEAKER)).thenReturn(property);
  }

  private Session mockViewerSession(org.exoplatform.services.security.Identity viewer) throws Exception {
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, viewer)).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    return session;
  }

  private Session mockSystemSession() throws Exception {
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    return session;
  }

  private Node mockMediaNode(Session session, String mimeType) throws Exception {
    Node node = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(node);
    when(node.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(true);
    Node content = mock(Node.class);
    when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(content);
    when(content.hasProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(true);
    Property mimeTypeProperty = mock(Property.class);
    when(mimeTypeProperty.getString()).thenReturn(mimeType);
    when(content.getProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(mimeTypeProperty);
    return node;
  }

  private void mockStringProperty(Node node, String name, String value) throws Exception {
    Property property = mock(Property.class);
    when(property.getString()).thenReturn(value);
    when(node.hasProperty(name)).thenReturn(true);
    when(node.getProperty(name)).thenReturn(property);
  }

  /**
   * The content of a document carries the size of its binary, which the
   * content endpoint needs to serve a byte range of it.
   */
  @Test
  public void getDocumentContentCarriesTheSizeOfItsBinary() throws Exception {
    org.exoplatform.services.security.Identity identity = new org.exoplatform.services.security.Identity("john");
    when(identityRegistry.getIdentity("john")).thenReturn(identity);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    Node node = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "doc1")).thenReturn(node);
    Node content = mock(Node.class);
    when(node.getNode("jcr:content")).thenReturn(content);
    Property data = mock(Property.class);
    when(content.getProperty("jcr:data")).thenReturn(data);
    when(data.getLength()).thenReturn(22890488L);

    FileContent fileContent = jcrDocumentFileStorage.getDocumentContent("doc1", "john");

    assertTrue(fileContent instanceof DocumentFileContent);
    assertEquals(22890488L, ((DocumentFileContent) fileContent).getSize());
  }

  /** An ended download of the user, its archive at the path given. */
  private ActionData endedDownload(String actionId, String userName, String archivePath) {
    ActionData download = new ActionData();
    download.setActionId(actionId);
    download.setActionType(ActionType.DOWNLOAD.name());
    download.setStatus(ActionStatus.DONE_SUCCESSFULLY.name());
    download.setDownloadZipPath(archivePath);
    download.setEnded(true);
    when(bulkStorageActionService.getActionData(actionId, userName)).thenReturn(download);
    return download;
  }

  /**
   * The archive is handed to the user who started the download only, once,
   * and the download is then forgotten. Mutants: another user's archive
   * handed; the download kept.
   */
  @Test
  public void takeDownloadArchiveHandsOnlyTheCallersOwnArchive() throws Exception {
    File archive = File.createTempFile("downloadzip", ".zip");
    ActionData alicesDownload = endedDownload("7", "alice", archive.getPath());

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.takeDownloadArchive(7, "bob"));
    assertTrue(archive.exists());

    assertEquals(archive.toPath(), jcrDocumentFileStorage.takeDownloadArchive(7, "alice"));
    verify(bulkStorageActionService).removeActionData(alicesDownload);
    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.takeDownloadArchive(7, "alice"));
    java.nio.file.Files.deleteIfExists(archive.toPath());
  }

  /**
   * Only a download is fetched: another action of the user with the same
   * identifier is not found. Mutant: the type not checked.
   */
  @Test
  public void takeDownloadArchiveFindsOnlyADownload() throws Exception {
    File archive = File.createTempFile("downloadzip", ".zip");
    ActionData move = endedDownload("7", "alice", archive.getPath());
    move.setActionType(ActionType.MOVE.name());

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.takeDownloadArchive(7, "alice"));
    assertEquals(archive.getPath(), move.getDownloadZipPath());
    java.nio.file.Files.deleteIfExists(archive.toPath());
  }

  /**
   * A download whose thread has not ended is not fetched yet: answered as
   * such, kept, its archive untouched. Mutant: the end mark not read.
   */
  @Test
  public void takeDownloadArchiveWaitsForTheDownloadsEnd() throws Exception {
    ActionData running = endedDownload("7", "alice", null);
    running.setEnded(false);
    running.setStatus(ActionStatus.STARTED.name());

    assertThrows(DownloadArchiveNotReadyException.class, () -> jcrDocumentFileStorage.takeDownloadArchive(7, "alice"));
    verify(bulkStorageActionService, never()).removeActionData(any());
  }

  /**
   * An archive discarded before the fetch, by a replacing download, and one
   * whose file is gone answer as no archive. Mutant: a missing file handed.
   */
  @Test
  public void takeDownloadArchiveAnswersNoArchiveWhenItWasDiscardedBeforeTheFetch() throws Exception {
    File archive = File.createTempFile("downloadzip", ".zip");
    ActionData discarded = endedDownload("7", "alice", archive.getPath());
    // what a replacing request does: the path is taken, the file deleted
    assertEquals(archive.getPath(), discarded.takeDownloadZipPath());
    java.nio.file.Files.deleteIfExists(archive.toPath());

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.takeDownloadArchive(7, "alice"));

    // the path is still set but the file is gone
    ActionData deletedFile = endedDownload("8", "alice", archive.getPath());
    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.takeDownloadArchive(8, "alice"));
    verify(bulkStorageActionService).removeActionData(deletedFile);
  }

  /**
   * A download that ended refused answers its refusal, already logged by the
   * walk, and is forgotten; a cancelled one answers as no archive, its archive
   * deleted, and is forgotten. Mutants: the refused download served or kept;
   * the cancelled archive kept.
   */
  @Test
  public void takeDownloadArchiveForgetsARefusedOrCancelledDownload() throws Exception {
    ActionData refused = endedDownload("7", "alice", null);
    refused.setStatus(ActionStatus.REFUSED.name());

    assertThrows(DownloadEndedRefusedException.class, () -> jcrDocumentFileStorage.takeDownloadArchive(7, "alice"));
    verify(bulkStorageActionService).removeActionData(refused);

    File archive = File.createTempFile("downloadzip", ".zip");
    ActionData cancelled = endedDownload("8", "alice", archive.getPath());
    cancelled.setStatus(ActionStatus.CANCELED.name());
    doAnswer(invocation -> {
      ActionData actionData = invocation.getArgument(0);
      java.nio.file.Files.deleteIfExists(java.nio.file.Path.of(actionData.takeDownloadZipPath()));
      return null;
    }).when(bulkStorageActionService).discardDownloadArchive(cancelled);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.takeDownloadArchive(8, "alice"));
    assertFalse(archive.exists());
    verify(bulkStorageActionService).removeActionData(cancelled);
  }

  /**
   * A fetch whose re-check cannot read a document's space fails closed: the
   * failure is thrown, the archive deleted and the download forgotten, and the
   * system session the re-check opened is closed. Mutants: only the refusal
   * caught, the archive left on disk and the download listed; the provider
   * left open.
   */
  @Test
  public void takeDownloadArchiveFailsClosedWhenItsReCheckCannotReadASpace() throws Exception {
    mockUserSession(SHAREE);
    ManageableRepository repository = repositoryService.getCurrentRepository();
    SessionProvider systemProvider = mock(SessionProvider.class);
    ExtendedSession systemSession = mock(ExtendedSession.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemProvider);
    when(systemProvider.getSession("collaboration", repository)).thenReturn(systemSession);
    ExtendedNode read = mock(ExtendedNode.class);
    when(read.getIdentifier()).thenReturn("read-doc");
    when(systemSession.getNodeByIdentifier("read-doc")).thenReturn(read);
    when(spaceGuard.getDocumentSpace(read)).thenThrow(new RepositoryException("unreadable"));
    File archive = File.createTempFile("downloadzip", ".zip");
    ActionData download = endedDownload("7", "alice", archive.getPath());
    download.getReadSpaces().put("read-doc", 0L);

    assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.takeDownloadArchive(7, "alice"));

    assertFalse(archive.exists());
    verify(bulkStorageActionService).removeActionData(download);
    verify(systemProvider).close();
  }

  /**
   * A fetch whose re-check cannot read a recorded document fails closed, as
   * when it cannot read its space: a read failure is not taken for a document
   * deleted since, which only its recorded space would decide. A document
   * deleted since is decided by its recorded space, and passes when that space
   * lets its documents go. Mutant: every read failure taken for a deletion.
   */
  @Test
  public void takeDownloadArchiveFailsClosedWhenItsReCheckCannotReadADocument() throws Exception {
    mockUserSession(SHAREE);
    ManageableRepository repository = repositoryService.getCurrentRepository();
    SessionProvider systemProvider = mock(SessionProvider.class);
    ExtendedSession systemSession = mock(ExtendedSession.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemProvider);
    when(systemProvider.getSession("collaboration", repository)).thenReturn(systemSession);
    when(systemSession.getNodeByIdentifier("unreadable-doc")).thenThrow(new RepositoryException("unreadable"));
    when(systemSession.getNodeByIdentifier("gone-doc")).thenThrow(new ItemNotFoundException("gone"));
    File archive = File.createTempFile("downloadzip", ".zip");
    ActionData download = endedDownload("7", "alice", archive.getPath());
    download.getReadSpaces().put("unreadable-doc", 0L);

    assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.takeDownloadArchive(7, "alice"));
    assertFalse(archive.exists());
    verify(bulkStorageActionService).removeActionData(download);

    File served = File.createTempFile("downloadzip", ".zip");
    served.deleteOnExit();
    ActionData goneDownload = endedDownload("8", "alice", served.getPath());
    goneDownload.getReadSpaces().put("gone-doc", 5L);
    Space recordedSpace = mock(Space.class);
    when(recordedSpace.getSpaceId()).thenReturn(5L);
    when(spaceService.getSpaceById(5L)).thenReturn(recordedSpace);

    assertEquals(served.toPath(), jcrDocumentFileStorage.takeDownloadArchive(8, "alice"));
    verify(spaceGuard).isDocumentsKeptInside(recordedSpace);
  }

  /**
   * The decision on a content read closes the user's session provider it
   * opened, when it lets the read through and when the space cannot be read.
   * Mutant: the provider left open on either path.
   */
  @Test
  public void checkContentReadClosesItsSessionProvider() throws Exception {
    SessionImpl session = mockUserSession(SHAREE);
    SessionProvider sessionProvider = JCRDocumentsUtil.getUserSessionProvider(repositoryService, SHAREE);
    ExtendedNode node = mock(ExtendedNode.class);
    when(session.getNodeByIdentifier("doc")).thenReturn(node);

    assertFalse(jcrDocumentFileStorage.checkContentRead("doc", SHAREE.getUserId(), ContentReadKind.DOWNLOAD));
    verify(sessionProvider, times(1)).close();

    when(spaceGuard.getKeptInsideSpace(eq(node), any())).thenThrow(new RepositoryException("unreadable"));
    assertThrows(IllegalStateException.class,
                 () -> jcrDocumentFileStorage.checkContentRead("doc", SHAREE.getUserId(), ContentReadKind.DOWNLOAD));
    verify(sessionProvider, times(2)).close();
  }

  /**
   * The decision on a content read fails closed when the document, or whether
   * it is in the trash, cannot be read: a read failure is not taken for a
   * document the user does not read, which the content read, a moment later in
   * a session of its own, could read undecided. A missing document, one the
   * user may not read and one in the trash are not decided: their read answers
   * as such. Mutants: a lookup failure taken for "not read"; a trash test that
   * cannot be told taken for "in the trash".
   */
  @Test
  public void checkContentReadFailsClosedWhenItsDocumentCannotBeRead() throws Exception {
    SessionImpl session = mockUserSession(SHAREE);
    when(session.getNodeByIdentifier("unreadable")).thenThrow(new RepositoryException("down"));
    assertThrows(IllegalStateException.class,
                 () -> jcrDocumentFileStorage.checkContentRead("unreadable", SHAREE.getUserId(), ContentReadKind.DOWNLOAD));

    ExtendedNode untold = mock(ExtendedNode.class);
    when(session.getNodeByIdentifier("untold")).thenReturn(untold);
    when(trashStorage.isInTrash(untold)).thenThrow(new RepositoryException("down"));
    assertThrows(IllegalStateException.class,
                 () -> jcrDocumentFileStorage.checkContentRead("untold", SHAREE.getUserId(), ContentReadKind.DOWNLOAD));

    when(session.getNodeByIdentifier("gone")).thenThrow(new ItemNotFoundException("gone"));
    when(session.getNodeByIdentifier("denied")).thenThrow(new AccessDeniedException("denied"));
    ExtendedNode trashed = mock(ExtendedNode.class);
    when(session.getNodeByIdentifier("trashed")).thenReturn(trashed);
    when(trashStorage.isInTrash(trashed)).thenReturn(true);
    for (String documentId : List.of("gone", "denied", "trashed")) {
      assertFalse(jcrDocumentFileStorage.checkContentRead(documentId, SHAREE.getUserId(), ContentReadKind.DOWNLOAD));
    }
    verifyNoInteractions(spaceGuard);
  }

  /**
   * The decision resolves its document as the read does: a platform
   * administrator's read of a document in the trash is decided, since the read
   * serves it to them; a version is told by the file it versions: decided when
   * that file is out of the trash, answering as not read to anybody else when
   * it is in the trash, gone or not readable by the user. Mutants: the
   * administrators' early return dropped; a version told by itself; a version
   * never decided; a gone file, or one the user may not read, taken for a
   * failure.
   */
  @Test
  public void checkContentReadResolvesItsDocumentAsTheReadDoes() throws Exception {
    SessionImpl adminSession = mockUserSession(ADMINISTRATOR);
    ExtendedNode trashed = mock(ExtendedNode.class);
    when(adminSession.getNodeByIdentifier("trashed")).thenReturn(trashed);
    when(trashStorage.isInTrash(trashed)).thenReturn(true);
    Space space = mock(Space.class);
    when(space.getSpaceId()).thenReturn(5L);
    when(spaceGuard.getKeptInsideSpace(eq(trashed), any())).thenReturn(space);
    when(spaceGuard.getDocumentIdentifier(trashed)).thenReturn("trashed");

    DocumentSharingRefusedException refusal =
                                            assertThrows(DocumentSharingRefusedException.class,
                                                         () -> jcrDocumentFileStorage.checkContentRead("trashed",
                                                                                                       ADMINISTRATOR.getUserId(),
                                                                                                       ContentReadKind.DOWNLOAD));
    assertEquals(5L, refusal.getSpaceId());
    assertEquals("trashed", refusal.getDocumentId());

    SessionImpl session = mockUserSession(SHAREE);
    ExtendedNode version = mock(ExtendedNode.class);
    when(session.getNodeByIdentifier("version")).thenReturn(version);
    when(version.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)).thenReturn(true);
    Property frozenUuid = mock(Property.class);
    when(frozenUuid.getString()).thenReturn("versioned");
    when(version.getProperty(NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn(frozenUuid);
    when(version.getSession()).thenReturn(session);
    ExtendedNode versioned = mock(ExtendedNode.class);
    when(session.getNodeByUUID("versioned")).thenReturn(versioned);
    when(trashStorage.isInTrash(versioned)).thenReturn(true);

    assertFalse(jcrDocumentFileStorage.checkContentRead("version", SHAREE.getUserId(), ContentReadKind.DOWNLOAD));
    verify(spaceGuard, never()).getKeptInsideSpace(eq(version), any());

    // the file out of the trash: the version is decided, as the read serves it
    when(trashStorage.isInTrash(versioned)).thenReturn(false);
    when(spaceGuard.getKeptInsideSpace(eq(version), any())).thenReturn(space);
    assertThrows(DocumentSharingRefusedException.class,
                 () -> jcrDocumentFileStorage.checkContentRead("version", SHAREE.getUserId(), ContentReadKind.DOWNLOAD));

    // the file gone, or one the user may not read: the version answers as not
    // read, never as a failure
    when(session.getNodeByUUID("versioned")).thenThrow(new ItemNotFoundException("gone"));
    assertFalse(jcrDocumentFileStorage.checkContentRead("version", SHAREE.getUserId(), ContentReadKind.DOWNLOAD));
    doThrow(new AccessDeniedException("denied")).when(session).getNodeByUUID("versioned");
    assertFalse(jcrDocumentFileStorage.checkContentRead("version", SHAREE.getUserId(), ContentReadKind.DOWNLOAD));
  }

  /**
   * The deprecated read of the archive's bytes keeps its contract on top of
   * the archive's fetch: the bytes of the user's own archive, deleted after
   * its read; an empty array when there is none to serve, a running or refused
   * download included; an archive that cannot be read is deleted and its
   * failure thrown.
   */
  @Test
  @SuppressWarnings("removal")
  public void getDownloadZipBytesReadsTheArchiveItIsHanded() throws Exception {
    File archive = File.createTempFile("downloadzip", ".zip");
    java.nio.file.Files.writeString(archive.toPath(), "alice");
    endedDownload("7", "alice", archive.getPath());

    assertEquals(0, jcrDocumentFileStorage.getDownloadZipBytes(7, "bob").length);
    assertEquals("alice", new String(jcrDocumentFileStorage.getDownloadZipBytes(7, "alice")));
    assertFalse(archive.exists());

    ActionData refused = endedDownload("8", "alice", null);
    refused.setStatus(ActionStatus.REFUSED.name());
    assertEquals(0, jcrDocumentFileStorage.getDownloadZipBytes(8, "alice").length);

    // a directory cannot be read as an archive: an IOException other than a missing file
    java.nio.file.Path unreadable = java.nio.file.Files.createTempDirectory("downloadzip");
    endedDownload("9", "alice", unreadable.toString());
    assertThrows(IOException.class, () -> jcrDocumentFileStorage.getDownloadZipBytes(9, "alice"));
    assertFalse(java.nio.file.Files.exists(unreadable));
  }

  @Test
  public void cancelBulkActionCancelsOnlyTheCallersOwnAction() throws Exception {
    ActionData alicesDownload = new ActionData();
    alicesDownload.setActionId("7");
    alicesDownload.setStatus(ActionStatus.STARTED.name());
    when(bulkStorageActionService.getActionData("7", "alice")).thenReturn(alicesDownload);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.cancelBulkAction("7", "bob"));
    assertEquals(ActionStatus.STARTED.name(), alicesDownload.getStatus());

    jcrDocumentFileStorage.cancelBulkAction("7", "alice");
    assertEquals(ActionStatus.CANCELED.name(), alicesDownload.getStatus());
  }

  private static final org.exoplatform.services.security.Identity SHAREE        =
                                                                         new org.exoplatform.services.security.Identity("john");

  /** A platform administrator, whatever its membership type. */
  private static final org.exoplatform.services.security.Identity ADMINISTRATOR =
                                                                         new org.exoplatform.services.security.Identity("root",
                                                                                                                        List.of(new org.exoplatform.services.security.MembershipEntry("/platform/administrators",
                                                                                                                                                                                       "member")));

  /**
   * The user's session of a storage method that reads with the user's rights,
   * whose provider and identity registry answer for the given identity.
   */
  private SessionImpl mockUserSession(org.exoplatform.services.security.Identity identity) throws Exception {
    SessionProvider sessionProvider = mock(SessionProvider.class);
    if (repositoryService.getCurrentRepository() == null) {
      ManageableRepository repository = mock(ManageableRepository.class);
      org.exoplatform.services.jcr.config.RepositoryEntry repositoryEntry = mock(org.exoplatform.services.jcr.config.RepositoryEntry.class);
      when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
      when(repository.getConfiguration()).thenReturn(repositoryEntry);
      when(repositoryService.getCurrentRepository()).thenReturn(repository);
    }
    ManageableRepository repository = repositoryService.getCurrentRepository();
    when(identityRegistry.getIdentity(identity.getUserId())).thenReturn(identity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(sessionProvider);
    SessionImpl session = mock(SessionImpl.class);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    return session;
  }

  /**
   * A file in the trash is answered as a missing one to everyone but a platform
   * administrator. Out of the trash, it is read again.
   */
  @Test
  public void getDocumentByIdHidesATrashedFileFromAnyoneButAnAdministrator() throws Exception {
    SessionImpl shareeSession = mockUserSession(SHAREE);
    SessionImpl adminSession = mockUserSession(ADMINISTRATOR);
    Node file = createFileMock("trashed", Calendar.getInstance(), shareeSession);
    when(getNodeByIdentifier(adminSession, "trashedFileIdentifier")).thenReturn(file);
    FileNode fileNode = new FileNode();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFile(file)).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(any(IdentityManager.class),
                                                              any(org.exoplatform.services.security.Identity.class),
                                                              eq(file),
                                                              eq(""),
                                                              any(SpaceService.class)))
                      .thenReturn(fileNode);
    when(trashStorage.isInTrash(file)).thenReturn(true);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentById("trashedFileIdentifier", "john"));
    assertSame(fileNode, jcrDocumentFileStorage.getDocumentById("trashedFileIdentifier", "root"));

    when(trashStorage.isInTrash(file)).thenReturn(false);
    assertSame(fileNode, jcrDocumentFileStorage.getDocumentById("trashedFileIdentifier", "john"));
  }

  /**
   * A shortcut whose target is in the trash is answered as one whose target
   * can't be read, but for a platform administrator.
   */
  @Test
  public void getDocumentByIdHidesAShortcutToATrashedFileFromAnyoneButAnAdministrator() throws Exception {
    SessionImpl shareeSession = mockUserSession(SHAREE);
    SessionImpl adminSession = mockUserSession(ADMINISTRATOR);
    Node file = createFileMock("trashed", Calendar.getInstance(), shareeSession);
    when(getNodeByIdentifier(adminSession, "trashedFileIdentifier")).thenReturn(file);
    Node shortcut = createSymlinkMock("trashedFileIdentifier", "report");
    when(shortcut.getSession()).thenReturn(shareeSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(shareeSession, "shortcutId")).thenReturn(shortcut);
    FileNode fileNode = new FileNode();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFile(file)).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(any(IdentityManager.class),
                                                              any(org.exoplatform.services.security.Identity.class),
                                                              eq(file),
                                                              eq(""),
                                                              any(SpaceService.class)))
                      .thenReturn(fileNode);
    when(trashStorage.isInTrash(file)).thenReturn(true);

    assertThrows(ItemNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentById(shareeSession, "shortcutId", SHAREE));
    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentById("shortcutId", "john"));

    when(trashStorage.isInTrash(file)).thenReturn(false);
    assertSame(fileNode, jcrDocumentFileStorage.getDocumentById(shareeSession, "shortcutId", SHAREE));
  }

  /**
   * The answer of a read that must answer a node in the trash as a missing one:
   * that it throws instead is a failed assertion.
   */
  private static <T> T answered(Callable<T> read) {
    try {
      return read.call();
    } catch (Exception e) {
      throw new AssertionError("the read must answer, it threw " + e, e);
    }
  }

  /**
   * A version of a file is answered as the file it versions is: a platform
   * administrator only reads it while that file is in the trash.
   */
  @Test
  public void getDocumentByIdHidesAVersionOfATrashedFileFromAnyoneButAnAdministrator() throws Exception {
    SessionImpl shareeSession = mockUserSession(SHAREE);
    SessionImpl adminSession = mockUserSession(ADMINISTRATOR);
    Node file = createFileMock("trashed", Calendar.getInstance(), shareeSession);
    Node version = versionOf(file, shareeSession);
    when(getNodeByIdentifier(shareeSession, "versionIdentifier")).thenReturn(version);
    when(getNodeByIdentifier(adminSession, "versionIdentifier")).thenReturn(version);
    FileNode fileNode = readableAs(version);
    when(trashStorage.isInTrash(file)).thenReturn(true);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentById("versionIdentifier", "john"));
    assertSame(fileNode, jcrDocumentFileStorage.getDocumentById("versionIdentifier", "root"));

    when(trashStorage.isInTrash(file)).thenReturn(false);
    assertSame(fileNode, jcrDocumentFileStorage.getDocumentById("versionIdentifier", "john"));
  }

  /** A version whose file cannot be found is not given, but to a platform administrator. */
  @Test
  public void getDocumentByIdHidesAVersionWhoseFileCannotBeFoundFromAnyoneButAnAdministrator() throws Exception {
    SessionImpl shareeSession = mockUserSession(SHAREE);
    SessionImpl adminSession = mockUserSession(ADMINISTRATOR);
    Node file = createFileMock("trashed", Calendar.getInstance(), shareeSession);
    Node version = versionOf(file, shareeSession);
    when(shareeSession.getNodeByUUID("versionedFileId")).thenThrow(new ItemNotFoundException());
    when(getNodeByIdentifier(shareeSession, "versionIdentifier")).thenReturn(version);
    when(getNodeByIdentifier(adminSession, "versionIdentifier")).thenReturn(version);
    FileNode fileNode = readableAs(version);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentById("versionIdentifier", "john"));
    assertSame(fileNode, jcrDocumentFileStorage.getDocumentById("versionIdentifier", "root"));
  }

  /**
   * A version whose file the repository fails to look up is not given either,
   * but to a platform administrator.
   */
  @Test
  public void getDocumentByIdHidesAVersionWhoseFileFailsToBeLookedUpFromAnyoneButAnAdministrator() throws Exception {
    SessionImpl shareeSession = mockUserSession(SHAREE);
    SessionImpl adminSession = mockUserSession(ADMINISTRATOR);
    Node file = createFileMock("trashed", Calendar.getInstance(), shareeSession);
    Node version = versionOf(file, shareeSession);
    when(shareeSession.getNodeByUUID("versionedFileId")).thenThrow(new RepositoryException("lookup failure"));
    when(getNodeByIdentifier(shareeSession, "versionIdentifier")).thenReturn(version);
    when(getNodeByIdentifier(adminSession, "versionIdentifier")).thenReturn(version);
    FileNode fileNode = readableAs(version);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getDocumentById("versionIdentifier", "john"));
    assertSame(fileNode, jcrDocumentFileStorage.getDocumentById("versionIdentifier", "root"));
  }

  /** A version of the given file, read with the given session. */
  private Node versionOf(Node file, SessionImpl session) throws Exception {
    Node version = mock(NodeImpl.class);
    when(version.isNodeType(NodeTypeConstants.NT_FROZEN_NODE)).thenReturn(true);
    Property versionedId = mock(Property.class);
    when(versionedId.getString()).thenReturn("versionedFileId");
    when(version.getProperty(NodeTypeConstants.JCR_FROZEN_UUID)).thenReturn(versionedId);
    when(version.getSession()).thenReturn(session);
    when(session.getNodeByUUID("versionedFileId")).thenReturn(file);
    return version;
  }

  /** The file node a read of the given node gives. */
  private FileNode readableAs(Node node) {
    FileNode fileNode = new FileNode();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFile(node)).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(any(IdentityManager.class),
                                                              any(org.exoplatform.services.security.Identity.class),
                                                              eq(node),
                                                              eq(""),
                                                              any(SpaceService.class)))
                      .thenReturn(fileNode);
    return fileNode;
  }

  /** A folder in the trash, for the user's session of the folder reads. */
  private SessionImpl sessionWithATrashedFolder() throws Exception {
    SessionImpl session = mockUserSession(SHAREE);
    Node folder = createFolderMock("trashed", Calendar.getInstance(), session);
    when(trashStorage.isInTrash(folder)).thenReturn(true);
    when(identityManager.getIdentity("1")).thenReturn(mock(Identity.class));
    return session;
  }

  /**
   * The folder reads by identifier answer a folder in the trash as one the user
   * can't read: no listing query runs, and nothing of the folder is returned.
   */
  @Test
  public void getFolderChildNodesAnswersATrashedFolderAsMissing() throws Exception {
    SessionImpl session = sessionWithATrashedFolder();
    DocumentFolderFilter listing = new DocumentFolderFilter("trashedIdentifier", "", 1L, "");

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getFolderChildNodes(listing, SHAREE, 0, 10));

    verify(session, never()).getWorkspace();
  }

  @Test
  public void getBreadcrumbAnswersATrashedFolderAsMissing() throws Exception {
    sessionWithATrashedFolder();

    assertTrue(answered(() -> jcrDocumentFileStorage.getBreadcrumb(1L, "trashedIdentifier", null, SHAREE)).isEmpty());
  }

  @Test
  public void getFullTreeDataAnswersATrashedFolderAsMissing() throws Exception {
    sessionWithATrashedFolder();

    assertTrue(answered(() -> jcrDocumentFileStorage.getFullTreeData(1L, "trashedIdentifier", null, SHAREE, true, true)).isEmpty());
  }

  @Test
  public void getFilesTimelineAnswersATrashedFolderAsMissing() throws Exception {
    SessionImpl session = sessionWithATrashedFolder();
    DocumentTimelineFilter timeline = new DocumentTimelineFilter();
    timeline.setOwnerId(1L);
    timeline.setParentFolderId("trashedIdentifier");

    assertTrue(answered(() -> jcrDocumentFileStorage.getFilesTimeline(timeline, SHAREE, 0, 10)).isEmpty());

    verify(session, never()).getWorkspace();
  }

  @Test
  public void searchAnswersATrashedFolderAsMissing() throws Exception {
    sessionWithATrashedFolder();
    DocumentTimelineFilter timeline = new DocumentTimelineFilter();
    timeline.setOwnerId(1L);
    timeline.setParentFolderId("trashedIdentifier");

    assertTrue(answered(() -> jcrDocumentFileStorage.search(timeline, SHAREE, 0, 10)).isEmpty());

    verifyNoInteractions(documentSearchServiceConnector);
  }

  /** A shortcut, as the folder reads meet it, to the given target. */
  private Node shortcutTo(SessionImpl session, String targetId, String name) throws Exception {
    Node shortcut = createSymlinkMock(targetId, name);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, name + "LinkIdentifier")).thenReturn(shortcut);
    return shortcut;
  }

  /** A shortcut to a folder in the trash is answered as one whose target can't be read. */
  @Test
  public void getFolderChildNodesAnswersAShortcutToATrashedFolderAsMissing() throws Exception {
    SessionImpl session = sessionWithATrashedFolder();
    shortcutTo(session, "trashedIdentifier", "link");
    DocumentFolderFilter listing = new DocumentFolderFilter("linkLinkIdentifier", "", 1L, "");

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getFolderChildNodes(listing, SHAREE, 0, 10));

    verify(session, never()).getWorkspace();
  }

  /** The same through a shortcut to a shortcut, which the listing resolves a second time. */
  @Test
  public void getFolderChildNodesAnswersAShortcutToAShortcutToATrashedFolderAsMissing() throws Exception {
    SessionImpl session = sessionWithATrashedFolder();
    shortcutTo(session, "trashedIdentifier", "linkB");
    shortcutTo(session, "linkBLinkIdentifier", "linkA");
    DocumentFolderFilter listing = new DocumentFolderFilter("linkALinkIdentifier", "", 1L, "");

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getFolderChildNodes(listing, SHAREE, 0, 10));

    verify(session, never()).getWorkspace();
  }

  @Test
  public void getFilesTimelineAnswersAShortcutToATrashedFolderAsMissing() throws Exception {
    SessionImpl session = sessionWithATrashedFolder();
    shortcutTo(session, "trashedIdentifier", "link");
    DocumentTimelineFilter timeline = new DocumentTimelineFilter();
    timeline.setOwnerId(1L);
    timeline.setParentFolderId("linkLinkIdentifier");

    assertTrue(answered(() -> jcrDocumentFileStorage.getFilesTimeline(timeline, SHAREE, 0, 10)).isEmpty());

    verify(session, never()).getWorkspace();
  }

  @Test
  public void searchAnswersAShortcutToATrashedFolderAsMissing() throws Exception {
    SessionImpl session = sessionWithATrashedFolder();
    shortcutTo(session, "trashedIdentifier", "link");
    DocumentTimelineFilter timeline = new DocumentTimelineFilter();
    timeline.setOwnerId(1L);
    timeline.setParentFolderId("linkLinkIdentifier");

    assertTrue(answered(() -> jcrDocumentFileStorage.search(timeline, SHAREE, 0, 10)).isEmpty());

    verifyNoInteractions(documentSearchServiceConnector);
  }

  /** The content of a shortcut to a file in the trash is answered as the content of a file the user can't read. */
  @Test
  public void getDocumentContentAnswersAShortcutToATrashedFileAsMissing() throws Exception {
    SessionImpl session = mockUserSession(SHAREE);
    Node file = createFileMock("trashed", Calendar.getInstance(), session);
    shortcutTo(session, "trashedFileIdentifier", "link");
    when(trashStorage.isInTrash(file)).thenReturn(true);

    assertNull(answered(() -> jcrDocumentFileStorage.getDocumentContent("linkLinkIdentifier", "john")));
  }

  /**
   * The transcript of a file in the trash is read by no user who isn't a
   * platform administrator, whichever part of it is asked: the access is closed
   * where the file is resolved, before any of its content is read.
   */
  private Node aMediaFileInTheTrash() throws Exception {
    SessionImpl shareeSession = mockUserSession(SHAREE);
    SessionImpl adminSession = mockUserSession(ADMINISTRATOR);
    Node media = createFileMock("trashedMedia", Calendar.getInstance(), shareeSession);
    when(getNodeByIdentifier(adminSession, "trashedMediaFileIdentifier")).thenReturn(media);
    when(media.isNodeType(NodeTypeConstants.EXO_TRANSCRIPTION)).thenReturn(true);
    when(media.hasProperty(NodeTypeConstants.EXO_TRANSCRIPTION)).thenReturn(true);
    when(media.getProperty(NodeTypeConstants.EXO_TRANSCRIPTION)).thenAnswer(invocation -> {
      Property transcription = mock(Property.class);
      when(transcription.getStream()).thenReturn(new java.io.ByteArrayInputStream("the transcript".getBytes()));
      return transcription;
    });
    when(trashStorage.isInTrash(media)).thenReturn(true);
    return media;
  }

  @Test
  public void getTranscriptionStateAnswersATrashedFileAsMissing() throws Exception {
    aMediaFileInTheTrash();

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getTranscriptionState("trashedMediaFileIdentifier", SHAREE));
  }

  @Test
  public void getTranscriptionSegmentsAnswersATrashedFileAsMissing() throws Exception {
    aMediaFileInTheTrash();

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getTranscriptionSegments("trashedMediaFileIdentifier", SHAREE));
  }

  @Test
  public void getTranscriptionChaptersAnswersATrashedFileAsMissing() throws Exception {
    aMediaFileInTheTrash();

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getTranscriptionChapters("trashedMediaFileIdentifier", SHAREE));
  }

  @Test
  public void getTranscriptionSpeakersAnswersATrashedFileAsMissing() throws Exception {
    aMediaFileInTheTrash();

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getTranscriptionSpeakers("trashedMediaFileIdentifier", SHAREE));
  }

  @Test
  public void getTranscriptionSpeakerSuggestionsAnswersATrashedFileAsMissing() throws Exception {
    aMediaFileInTheTrash();

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getTranscriptionSpeakerSuggestions("trashedMediaFileIdentifier", SHAREE));
  }

  @Test
  public void getAudioTranscriptionReadsATrashedFileForAnAdministratorOnly() throws Exception {
    Node media = aMediaFileInTheTrash();

    assertThrows(IllegalStateException.class,
                 () -> jcrDocumentFileStorage.getAudioTranscription("trashedMediaFileIdentifier", SHAREE));
    assertEquals("the transcript", jcrDocumentFileStorage.getAudioTranscription("trashedMediaFileIdentifier", ADMINISTRATOR));

    when(trashStorage.isInTrash(media)).thenReturn(false);
    assertEquals("the transcript", jcrDocumentFileStorage.getAudioTranscription("trashedMediaFileIdentifier", SHAREE));
  }

  /** The system session of the default workspace, as the calls that carry no user open it. */
  private Session systemSessionOfTheDefaultWorkspace() throws Exception {
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(SessionProvider.createSystemProvider()).thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    RepositoryEntry repositoryEntry = mock(RepositoryEntry.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    when(manageableRepository.getConfiguration()).thenReturn(repositoryEntry);
    when(repositoryEntry.getDefaultWorkspaceName()).thenReturn("collaboration");
    Session session = mock(SessionImpl.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    return session;
  }

  /** Makes the session provider of another user open the given session, as the user's own does. */
  private void openTheSameSessionFor(org.exoplatform.services.security.Identity user, Session session) throws Exception {
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, user)).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repositoryService.getCurrentRepository())).thenReturn(session);
  }

  private static Throwable rootCauseOf(Throwable error) {
    Throwable cause = error;
    while (cause.getCause() != null && cause.getCause() != cause) {
      cause = cause.getCause();
    }
    return cause;
  }

  /**
   * The notification of a share names the document: a call that carries no user
   * is not a platform administrator, so a document in the trash is answered as a
   * missing one and nobody is told about it.
   */
  @Test
  public void notifyMemberAnswersATrashedDocumentAsMissing() throws Exception {
    Session systemSession = systemSessionOfTheDefaultWorkspace();
    Node document = createFileMock("trashed", Calendar.getInstance(), systemSession);
    Identity destination = mock(Identity.class);
    when(identityManager.getIdentity("1")).thenReturn(destination);
    when(trashStorage.isInTrash(document)).thenReturn(true);
    UTILS.clearInvocations();

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> jcrDocumentFileStorage.notifyMember("trashedFileIdentifier", 1L));
    assertTrue(rootCauseOf(refusal) instanceof ObjectNotFoundException);
    UTILS.verify(() -> Utils.broadcast(any(), anyString(), any(), any()), never());

    when(trashStorage.isInTrash(document)).thenReturn(false);
    jcrDocumentFileStorage.notifyMember("trashedFileIdentifier", 1L);
    UTILS.verify(() -> Utils.broadcast(listenerService, "share_document_event", destination, document), times(1));
  }

  /** The folder "Shared" of the drive of the identity 1, and the shortcut to the named document it holds. */
  private Node sharedShortcutOf(Session systemSession, String documentName) throws Exception {
    Identity destination = mock(Identity.class);
    when(destination.getProviderId()).thenReturn("USER");
    when(identityManager.getIdentity("1")).thenReturn(destination);
    Node rootNode = mock(Node.class);
    Node sharedNode = mock(Node.class);
    Node link = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       destination,
                                                                       systemSession))
                      .thenReturn(rootNode);
    when(rootNode.getNode("Documents")).thenReturn(rootNode);
    when(rootNode.hasNode("Shared")).thenReturn(true);
    when(rootNode.getNode("Shared")).thenReturn(sharedNode);
    when(sharedNode.hasNode(documentName)).thenReturn(true);
    when(sharedNode.getNode(documentName)).thenReturn(link);
    when(link.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    // the shortcut of the document: a shortcut of another one is left as it is
    Property target = mock(Property.class);
    when(target.getString()).thenReturn(documentName + "FileIdentifier");
    when(link.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(true);
    when(link.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(target);
    return link;
  }

  /**
   * Stopping the share of a document goes through a call that carries no user: a
   * document in the trash is answered as a missing one, and its share is left as
   * it is until the document is restored.
   */
  @Test
  public void unShareDocumentAnswersATrashedDocumentAsMissing() throws Exception {
    Session systemSession = systemSessionOfTheDefaultWorkspace();
    Node document = createFileMock("trashed", Calendar.getInstance(), systemSession);
    Node link = sharedShortcutOf(systemSession, "trashed");
    when(trashStorage.isInTrash(document)).thenReturn(true);

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> jcrDocumentFileStorage.unShareDocument("trashedFileIdentifier", 1L));
    assertTrue(rootCauseOf(refusal) instanceof ObjectNotFoundException);
    verify(link, never()).remove();

    when(trashStorage.isInTrash(document)).thenReturn(false);
    jcrDocumentFileStorage.unShareDocument("trashedFileIdentifier", 1L);
    verify(link, times(1)).remove();
  }

  /** The same through a shortcut to the document, which the call follows to its target. */
  @Test
  public void unShareDocumentAnswersAShortcutToATrashedDocumentAsMissing() throws Exception {
    Session systemSession = systemSessionOfTheDefaultWorkspace();
    Node document = createFileMock("trashed", Calendar.getInstance(), systemSession);
    Node shortcut = createSymlinkMock("trashedFileIdentifier", "reference");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "referenceLinkIdentifier")).thenReturn(shortcut);
    Node link = sharedShortcutOf(systemSession, "trashed");
    when(trashStorage.isInTrash(document)).thenReturn(true);

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> jcrDocumentFileStorage.unShareDocument("referenceLinkIdentifier", 1L));
    assertTrue(rootCauseOf(refusal) instanceof ObjectNotFoundException);
    verify(link, never()).remove();

    when(trashStorage.isInTrash(document)).thenReturn(false);
    jcrDocumentFileStorage.unShareDocument("referenceLinkIdentifier", 1L);
    verify(link, times(1)).remove();
  }

  /**
   * Stopping the share on behalf of a user: a document in the trash is answered
   * as a missing one, but for a platform administrator, who stops it as before.
   */
  @Test
  public void unShareDocumentOnBehalfOfAUserAnswersATrashedDocumentToAnAdministratorOnly() throws Exception {
    Session systemSession = systemSessionOfTheDefaultWorkspace();
    Node document = createFileMock("trashed", Calendar.getInstance(), systemSession);
    Node link = sharedShortcutOf(systemSession, "trashed");
    when(trashStorage.isInTrash(document)).thenReturn(true);

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> jcrDocumentFileStorage.unShareDocument("trashedFileIdentifier",
                                                                                              1L,
                                                                                              SHAREE));
    assertTrue(rootCauseOf(refusal) instanceof ObjectNotFoundException);
    verify(link, never()).remove();

    answered(() -> {
      jcrDocumentFileStorage.unShareDocument("trashedFileIdentifier", 1L, ADMINISTRATOR);
      return null;
    });
    verify(link, times(1)).remove();

    when(trashStorage.isInTrash(document)).thenReturn(false);
    answered(() -> {
      jcrDocumentFileStorage.unShareDocument("trashedFileIdentifier", 1L, SHAREE);
      return null;
    });
    verify(link, times(2)).remove();
  }

  /** The same through a shortcut to the document, whose target is judged by the same rule. */
  @Test
  public void unShareDocumentOnBehalfOfAUserAnswersAShortcutToATrashedDocumentToAnAdministratorOnly() throws Exception {
    Session systemSession = systemSessionOfTheDefaultWorkspace();
    Node document = createFileMock("trashed", Calendar.getInstance(), systemSession);
    Node shortcut = createSymlinkMock("trashedFileIdentifier", "reference");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "referenceLinkIdentifier")).thenReturn(shortcut);
    Node link = sharedShortcutOf(systemSession, "trashed");
    when(trashStorage.isInTrash(document)).thenReturn(true);

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> jcrDocumentFileStorage.unShareDocument("referenceLinkIdentifier",
                                                                                              1L,
                                                                                              SHAREE));
    assertTrue(rootCauseOf(refusal) instanceof ObjectNotFoundException);
    verify(link, never()).remove();

    answered(() -> {
      jcrDocumentFileStorage.unShareDocument("referenceLinkIdentifier", 1L, ADMINISTRATOR);
      return null;
    });
    verify(link, times(1)).remove();

    when(trashStorage.isInTrash(document)).thenReturn(false);
    answered(() -> {
      jcrDocumentFileStorage.unShareDocument("referenceLinkIdentifier", 1L, SHAREE);
      return null;
    });
    verify(link, times(2)).remove();
  }

  /**
   * The share of a document with a notification tells the member about the
   * document: the user who shares a document in the trash is refused as for a
   * missing one and nobody is told, but for a platform administrator, who shares
   * and notifies as before.
   */
  @Test
  public void shareDocumentWithANotificationAnswersATrashedDocumentToAnAdministratorOnly() throws Exception {
    Session systemSession = systemSessionOfTheDefaultWorkspace();
    Node document = createFileMock("trashed", Calendar.getInstance(), systemSession);
    Identity destination = mock(Identity.class);
    when(destination.getProviderId()).thenReturn("USER");
    when(destination.getRemoteId()).thenReturn("username");
    when(identityManager.getIdentity("1")).thenReturn(destination);
    Node rootNode = mock(Node.class);
    Node sharedNode = mock(Node.class);
    Node linkNode = mock(NodeImpl.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       destination,
                                                                       systemSession))
                      .thenReturn(rootNode);
    when(rootNode.getNode("Documents")).thenReturn(rootNode);
    when(rootNode.hasNode("Shared")).thenReturn(true);
    when(rootNode.getNode("Shared")).thenReturn(sharedNode);
    when(sharedNode.hasNode("trashed")).thenReturn(false);
    when(sharedNode.addNode("trashed", NodeTypeConstants.EXO_SYMLINK)).thenReturn(linkNode);
    NodeType nodeType = mock(NodeType.class);
    when(nodeType.getName()).thenReturn("nt:file");
    when(document.getPrimaryNodeType()).thenReturn(nodeType);
    when(((ExtendedNode) document).getACL()).thenReturn(new AccessControlList("username",
                                                                              Arrays.asList(new AccessControlEntry("username",
                                                                                                                   "read"))));
    when(trashStorage.isInTrash(document)).thenReturn(true);
    UTILS.clearInvocations();

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> jcrDocumentFileStorage.shareDocument("trashedFileIdentifier",
                                                                                            1L,
                                                                                            SHAREE,
                                                                                            true));
    assertTrue(rootCauseOf(refusal) instanceof ObjectNotFoundException);
    UTILS.verify(() -> Utils.broadcast(any(), anyString(), any(), any()), never());

    answered(() -> {
      jcrDocumentFileStorage.shareDocument("trashedFileIdentifier", 1L, ADMINISTRATOR, true);
      return null;
    });
    UTILS.verify(() -> Utils.broadcast(listenerService, "share_document_event", destination, document), times(1));

    when(trashStorage.isInTrash(document)).thenReturn(false);
    answered(() -> {
      jcrDocumentFileStorage.shareDocument("trashedFileIdentifier", 1L, SHAREE, true);
      return null;
    });
    UTILS.verify(() -> Utils.broadcast(listenerService, "share_document_event", destination, document), times(2));
  }

  /**
   * A call that carries no user answers a file in the trash as a missing one,
   * whoever asked: the platform administrators included, since nothing says who
   * is behind it. Out of the trash, the file is read again.
   */
  @Test
  public void getDocumentByIdWithoutUserHidesATrashedFile() throws Exception {
    Session systemSession = systemSessionOfTheDefaultWorkspace();
    Node file = createFileMock("trashed", Calendar.getInstance(), systemSession);
    FileNode fileNode = new FileNode();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFile(file)).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(any(IdentityManager.class),
                                                              nullable(org.exoplatform.services.security.Identity.class),
                                                              eq(file),
                                                              eq(""),
                                                              any(SpaceService.class)))
                      .thenReturn(fileNode);
    when(trashStorage.isInTrash(file)).thenReturn(true);

    assertNull(jcrDocumentFileStorage.getDocumentById("trashedFileIdentifier"));

    when(trashStorage.isInTrash(file)).thenReturn(false);
    assertSame(fileNode, jcrDocumentFileStorage.getDocumentById("trashedFileIdentifier"));
  }

  /** The same through a shortcut whose target is in the trash. */
  @Test
  public void getDocumentByIdWithoutUserHidesAShortcutToATrashedFile() throws Exception {
    Session systemSession = systemSessionOfTheDefaultWorkspace();
    Node file = createFileMock("trashed", Calendar.getInstance(), systemSession);
    Node shortcut = createSymlinkMock("trashedFileIdentifier", "report");
    when(shortcut.getSession()).thenReturn((SessionImpl) systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "shortcutId")).thenReturn(shortcut);
    FileNode fileNode = new FileNode();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFile(file)).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNode(any(IdentityManager.class),
                                                              nullable(org.exoplatform.services.security.Identity.class),
                                                              eq(file),
                                                              eq(""),
                                                              any(SpaceService.class)))
                      .thenReturn(fileNode);
    when(trashStorage.isInTrash(file)).thenReturn(true);

    assertNull(jcrDocumentFileStorage.getDocumentById("shortcutId"));

    when(trashStorage.isInTrash(file)).thenReturn(false);
    assertSame(fileNode, jcrDocumentFileStorage.getDocumentById("shortcutId"));
  }

  /**
   * The new name of a folder is proposed with the user's session: the root of a
   * drive the user can't read is answered as a missing folder, whether the
   * lookup finds nothing or fails to reach it, and the session is closed.
   */
  @Test
  public void getNewNameOfADriveTheUserCannotReadAnswersNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(aclIdentity.getUserId()).thenReturn("user");
    Identity ownerIdentity = mock(Identity.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(repositoryService.getCurrentRepository()).thenReturn(mock(ManageableRepository.class));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenReturn(null);

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getNewName(1L, null, null, "title", aclIdentity));
    verify(sessionProvider, times(1)).close();

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenThrow(new PathNotFoundException("not readable"));

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getNewName(1L, null, null, "title", aclIdentity));
    verify(sessionProvider, times(2)).close();
  }

  /** A folder path that leads nowhere under the folder is answered as a missing folder too. */
  @Test
  public void getNewNameMissingFolderPathOfAUserThrowsObjectNotFound() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = mock(org.exoplatform.services.security.Identity.class);
    when(aclIdentity.getUserId()).thenReturn("user");
    Identity ownerIdentity = mock(Identity.class);
    NodeImpl ownerRootNode = mock(NodeImpl.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    when(repositoryService.getCurrentRepository()).thenReturn(mock(ManageableRepository.class));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                       nodeHierarchyCreator,
                                                                       "user",
                                                                       ownerIdentity,
                                                                       sessionProvider))
                      .thenReturn(ownerRootNode);
    when(ownerRootNode.getNode("missing")).thenThrow(new PathNotFoundException("missing"));

    assertThrows(ObjectNotFoundException.class,
                 () -> jcrDocumentFileStorage.getNewName(1L, null, "missing", "title", aclIdentity));
    verify(sessionProvider, times(1)).close();
  }

  /**
   * A folder tree leaves out a shortcut to a folder in the trash, as it leaves
   * out one to a folder that is gone, but for a platform administrator.
   */
  @Test
  public void getFullTreeDataLeavesOutAShortcutToATrashedFolderForAnyoneButAnAdministrator() throws Exception {
    SessionImpl session = mockUserSession(SHAREE);
    openTheSameSessionFor(ADMINISTRATOR, session);
    Node root = createFolderMock("root", Calendar.getInstance(), session);
    Node target = createFolderMock("target", Calendar.getInstance(), session);
    when(target.getNodes()).thenAnswer(invocation -> nodeIteratorOf());
    Node shortcut = createSymlinkMock("targetIdentifier", "link");
    when(root.getNodes()).thenAnswer(invocation -> nodeIteratorOf(shortcut));
    when(identityManager.getIdentity("1")).thenReturn(mock(Identity.class));
    when(trashStorage.isInTrash(target)).thenReturn(true);

    assertEquals(0, answered(() -> jcrDocumentFileStorage.getFullTreeData(1L, "rootIdentifier", null, SHAREE, true, false))
                                                                                                                         .get(0)
                                                                                                                         .getChildren()
                                                                                                                         .size());
    assertEquals(1, answered(() -> jcrDocumentFileStorage.getFullTreeData(1L, "rootIdentifier", null, ADMINISTRATOR, true, false))
                                                                                                                                 .get(0)
                                                                                                                                 .getChildren()
                                                                                                                                 .size());

    when(trashStorage.isInTrash(target)).thenReturn(false);
    assertEquals(1, answered(() -> jcrDocumentFileStorage.getFullTreeData(1L, "rootIdentifier", null, SHAREE, true, false))
                                                                                                                       .get(0)
                                                                                                                       .getChildren()
                                                                                                                       .size());
  }

  private static NodeIterator nodeIteratorOf(Node... nodes) {
    Iterator<Node> iterator = Arrays.asList(nodes).iterator();
    NodeIterator nodeIterator = mock(NodeIterator.class);
    when(nodeIterator.hasNext()).thenAnswer(invocation -> iterator.hasNext());
    when(nodeIterator.nextNode()).thenAnswer(invocation -> iterator.next());
    return nodeIterator;
  }

  /**
   * A shortcut met in the middle of the folder path of a listing is followed to
   * its target, and a target in the trash is answered as a missing folder but
   * for a platform administrator.
   */
  @Test
  public void getFolderChildNodesDoesNotFollowAShortcutOfThePathIntoTheTrashForAnyoneButAnAdministrator() throws Exception {
    SessionImpl session = mockFolderListingSession(SHAREE);
    openTheSameSessionFor(ADMINISTRATOR, session);
    Node parent = createFolderMock("parent", Calendar.getInstance(), session);
    Node target = createFolderMock("target", Calendar.getInstance(), session);
    Node child = createFolderMock("child", Calendar.getInstance(), session);
    Node shortcut = createSymlinkMock("targetIdentifier", "link");
    when(shortcut.getSession()).thenReturn(session);
    when(parent.hasNode("link")).thenReturn(true);
    when(parent.getNode("link")).thenReturn(shortcut);
    when(target.hasNode("child")).thenReturn(true);
    when(target.getNode("child")).thenReturn(child);
    mockFolderListingQueries(session, List.of(), List.of());
    DocumentFolderFilter filter = new DocumentFolderFilter("parentIdentifier", "link/child", 1L, "");
    filter.setSortField(DocumentSortField.NAME);
    filter.setAscending(true);
    when(trashStorage.isInTrash(target)).thenReturn(true);

    assertThrows(ObjectNotFoundException.class, () -> jcrDocumentFileStorage.getFolderChildNodes(filter, SHAREE, 0, 10));
    assertTrue(answered(() -> jcrDocumentFileStorage.getFolderChildNodes(filter, ADMINISTRATOR, 0, 10)).isEmpty());

    when(trashStorage.isInTrash(target)).thenReturn(false);
    assertTrue(answered(() -> jcrDocumentFileStorage.getFolderChildNodes(filter, SHAREE, 0, 10)).isEmpty());
  }

  /**
   * The same path of a breadcrumb: a shortcut of the path to a folder in the
   * trash gives no breadcrumb, but to a platform administrator.
   */
  @Test
  public void getBreadcrumbDoesNotFollowAShortcutOfThePathIntoTheTrashForAnyoneButAnAdministrator() throws Exception {
    SessionImpl session = mockUserSession(SHAREE);
    openTheSameSessionFor(ADMINISTRATOR, session);
    Node parent = createFolderMock("parent", Calendar.getInstance(), session);
    Node target = createFolderMock("target", Calendar.getInstance(), session);
    Node child = createFolderMock("child", Calendar.getInstance(), session);
    when(((ExtendedNode) child).getACL()).thenReturn(new AccessControlList());
    Node shortcut = createSymlinkMock("targetIdentifier", "link");
    when(shortcut.getSession()).thenReturn(session);
    when(parent.hasNode("link")).thenReturn(true);
    when(parent.getNode("link")).thenReturn(shortcut);
    when(target.hasNode("child")).thenReturn(true);
    when(target.getNode("child")).thenReturn(child);
    when(identityManager.getIdentity("1")).thenReturn(mock(Identity.class));
    when(trashStorage.isInTrash(target)).thenReturn(true);

    assertTrue(answered(() -> jcrDocumentFileStorage.getBreadcrumb(1L, "parentIdentifier", "link/child", SHAREE)).isEmpty());
    assertEquals(1, answered(() -> jcrDocumentFileStorage.getBreadcrumb(1L, "parentIdentifier", "link/child", ADMINISTRATOR)).size());

    when(trashStorage.isInTrash(target)).thenReturn(false);
    assertEquals(1, answered(() -> jcrDocumentFileStorage.getBreadcrumb(1L, "parentIdentifier", "link/child", SHAREE)).size());
  }

  /**
   * The shortcut a listing is told to have been navigated through is sent by the
   * client, and the breadcrumb of the folder it leads to puts it in place of the
   * folder: one in the trash is not shown, but to a platform administrator.
   */
  @Test
  public void getBreadcrumbDoesNotShowTheShortcutOfTheNavigationHistoryInTheTrashForAnyoneButAnAdministrator() throws Exception {
    jcrDocumentFileStorage.clearSymlinksNavHistory();
    try {
      SessionImpl session = mockFolderListingSession(SHAREE);
      openTheSameSessionFor(ADMINISTRATOR, session);
      Node target = createFolderMock("target", Calendar.getInstance(), session);
      Node child = createFolderMock("child", Calendar.getInstance(), session);
      Node shortcut = createSymlinkMock("targetIdentifier", "link");
      when(getNodeByIdentifier(session, "linkLinkIdentifier")).thenReturn(shortcut);
      when(child.getParent()).thenReturn(target);
      for (Node node : List.of(target, child, shortcut)) {
        when(((ExtendedNode) node).getACL()).thenReturn(new AccessControlList());
      }
      when(identityManager.getIdentity("1")).thenReturn(mock(Identity.class));
      mockFolderListingQueries(session, List.of(), List.of());
      // the listing of the target, told to have been reached through the shortcut
      DocumentFolderFilter filter = new DocumentFolderFilter("targetIdentifier", "", 1L, "linkLinkIdentifier");
      filter.setSortField(DocumentSortField.NAME);
      filter.setAscending(true);
      answered(() -> jcrDocumentFileStorage.getFolderChildNodes(filter, SHAREE, 0, 10));
      when(trashStorage.isInTrash(shortcut)).thenReturn(true);

      assertEquals(List.of("childIdentifier", "targetIdentifier"),
                   answered(() -> jcrDocumentFileStorage.getBreadcrumb(1L, "childIdentifier", "", SHAREE)).stream()
                                                                                                         .map(item -> item.getId())
                                                                                                         .toList());
      assertEquals(List.of("childIdentifier", "linkLinkIdentifier"),
                   answered(() -> jcrDocumentFileStorage.getBreadcrumb(1L, "childIdentifier", "", ADMINISTRATOR)).stream()
                                                                                                                .map(item -> item.getId())
                                                                                                                .toList());

      when(trashStorage.isInTrash(shortcut)).thenReturn(false);
      assertEquals(List.of("childIdentifier", "linkLinkIdentifier"),
                   answered(() -> jcrDocumentFileStorage.getBreadcrumb(1L, "childIdentifier", "", SHAREE)).stream()
                                                                                                         .map(item -> item.getId())
                                                                                                         .toList());
    } finally {
      jcrDocumentFileStorage.clearSymlinksNavHistory();
    }
  }

  /**
   * A folder listing leaves out a shortcut to a file in the trash, as it leaves
   * out one to a file that is gone, but for a platform administrator.
   */
  @Test
  public void getFolderChildNodesLeavesOutAShortcutToATrashedFileForAnyoneButAnAdministrator() throws Exception {
    SessionImpl session = mockFolderListingSession(SHAREE);
    openTheSameSessionFor(ADMINISTRATOR, session);
    Node trashed = createFileMock("trashedTarget", Calendar.getInstance(), session);
    Node shortcut = createSymlinkMock("trashedTargetFileIdentifier", "S");
    mockFolderListingQueries(session, List.of(shortcut), List.of(shortcut));
    DocumentFolderFilter filter = new DocumentFolderFilter("12e2", "", 1L, "");
    filter.setSortField(DocumentSortField.NAME);
    filter.setAscending(true);
    when(trashStorage.isInTrash(trashed)).thenReturn(true);

    assertTrue(answered(() -> jcrDocumentFileStorage.getFolderChildNodes(filter, SHAREE, 0, 10)).isEmpty());
    assertEquals(List.of("S.lnk"),
                 answered(() -> jcrDocumentFileStorage.getFolderChildNodes(filter, ADMINISTRATOR, 0, 10)).stream()
                                                                                                          .map(AbstractNode::getName)
                                                                                                          .toList());

    when(trashStorage.isInTrash(trashed)).thenReturn(false);
    assertEquals(List.of("S.lnk"),
                 answered(() -> jcrDocumentFileStorage.getFolderChildNodes(filter, SHAREE, 0, 10)).stream()
                                                                                                    .map(AbstractNode::getName)
                                                                                                    .toList());
  }

  /**
   * The timeline of a folder reads the shortcuts it meets with a test that sends
   * a target in the trash away, but for a platform administrator.
   */
  @Test
  public void getFilesTimelineLeavesOutAShortcutToATrashedFileForAnyoneButAnAdministrator() throws Exception {
    SessionImpl session = mockUserSession(SHAREE);
    openTheSameSessionFor(ADMINISTRATOR, session);
    Node folder = createFolderMock("folder", Calendar.getInstance(), session);
    when(folder.getSession()).thenReturn(session);
    Node trashed = createFileMock("trashedTarget", Calendar.getInstance(), session);
    WorkspaceImpl workspace = mock(WorkspaceImpl.class);
    QueryManager queryManager = mock(QueryManager.class);
    QueryImpl query = mock(QueryImpl.class);
    QueryResult queryResult = mock(QueryResult.class);
    when(session.getWorkspace()).thenReturn(workspace);
    doReturn(queryManager).when(workspace).getQueryManager();
    when(queryManager.createQuery(any(), eq(Query.SQL))).thenReturn(query);
    when(query.execute()).thenReturn(queryResult);
    when(identityManager.getIdentity("1")).thenReturn(mock(Identity.class));
    List<java.util.function.Predicate<Node>> skippingTargets = new ArrayList<>();
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFileNodes(any(), any(), any(), any(), any(), anyBoolean(), any()))
                      .thenAnswer(invocation -> {
                        skippingTargets.add(invocation.getArgument(6));
                        return new ArrayList<FileNode>();
                      });
    DocumentTimelineFilter timeline = new DocumentTimelineFilter();
    timeline.setOwnerId(1L);
    timeline.setParentFolderId("folderIdentifier");
    when(trashStorage.isInTrash(trashed)).thenReturn(true);

    jcrDocumentFileStorage.getFilesTimeline(timeline, SHAREE, 0, 10);
    jcrDocumentFileStorage.getFilesTimeline(timeline, ADMINISTRATOR, 0, 10);
    when(trashStorage.isInTrash(trashed)).thenReturn(false);
    jcrDocumentFileStorage.getFilesTimeline(timeline, SHAREE, 0, 10);

    assertEquals(3, skippingTargets.size());
    assertNotNull(skippingTargets.get(0));
    assertNotNull(skippingTargets.get(1));
    assertNotNull(skippingTargets.get(2));
    when(trashStorage.isInTrash(trashed)).thenReturn(true);
    assertTrue("the target in the trash, for a user", skippingTargets.get(0).test(trashed));
    assertFalse("the target in the trash, for a platform administrator", skippingTargets.get(1).test(trashed));
    when(trashStorage.isInTrash(trashed)).thenReturn(false);
    assertFalse("the target out of the trash", skippingTargets.get(2).test(trashed));
  }

  /**
   * A shortcut met along the chain a shortcut leads through, one in the middle
   * of the chain included, stops the resolution of the targets a timeline
   * search follows as a missing one does, but for a platform administrator.
   */
  @Test
  public void aTimelineSearchStopsAtAShortcutOfTheChainInTheTrashForAnyoneButAnAdministrator() throws Exception {
    org.exoplatform.social.core.identity.model.Identity ownerIdentity =
                                                                    mock(org.exoplatform.social.core.identity.model.Identity.class);
    when(identityManager.getIdentity("1")).thenReturn(ownerIdentity);
    String drivePath = "/Users/b___/bob/Private";
    String filePath = "/Users/a___/alice/Private/Documents/TEST.docx";
    Node driveRoot = mock(Node.class);
    Session userSession = mock(Session.class);
    when(driveRoot.getPath()).thenReturn(drivePath);
    when(driveRoot.getSession()).thenReturn(userSession);
    for (org.exoplatform.services.security.Identity user : List.of(SHAREE, ADMINISTRATOR)) {
      SessionProvider sessionProvider = mock(SessionProvider.class);
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, user)).thenReturn(sessionProvider);
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getIdentityRootNode(spaceService,
                                                                         nodeHierarchyCreator,
                                                                         user.getUserId(),
                                                                         ownerIdentity,
                                                                         sessionProvider))
                        .thenReturn(driveRoot);
    }
    Workspace workspace = mock(Workspace.class);
    QueryManager queryManager = mock(QueryManager.class);
    when(userSession.getWorkspace()).thenReturn(workspace);
    when(workspace.getName()).thenReturn("collaboration");
    when(workspace.getQueryManager()).thenReturn(queryManager);

    Node file = mock(Node.class);
    when(file.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(file.getPath()).thenReturn(filePath);
    // two shortcuts lead to the file through a shortcut that is in the trash:
    // one meets it at once, the other after a shortcut that is not
    Node trashedLink = mockSymlinkTo(userSession, "fileId", file);
    when(trashedLink.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, "trashedLinkId")).thenReturn(trashedLink);
    Node liveLink = mockSymlinkTo(userSession, "trashedLinkId", trashedLink);
    when(liveLink.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, "liveLinkId")).thenReturn(liveLink);
    Node linkToTrashedLink = mockSymlinkTo(userSession, "trashedLinkId", trashedLink);
    Node linkToLiveLink = mockSymlinkTo(userSession, "liveLinkId", liveLink);
    QueryImpl symlinksQuery = mock(QueryImpl.class);
    QueryResult symlinksResult = mock(QueryResult.class);
    when(queryManager.createQuery("SELECT * FROM exo:symlink WHERE jcr:path LIKE '" + drivePath + "/%'",
                                  Query.SQL)).thenReturn(symlinksQuery);
    when(symlinksQuery.execute()).thenReturn(symlinksResult);
    when(symlinksResult.getNodes()).thenAnswer(invocation -> nodeIteratorOf(linkToTrashedLink, linkToLiveLink));
    DocumentTimelineFilter filter = new DocumentTimelineFilter();
    filter.setOwnerId(1L);
    filter.setQuery("TEST");

    when(trashStorage.isInTrash(trashedLink)).thenReturn(true);
    jcrDocumentFileStorage.getFilesTimeline(filter, SHAREE, 0, 10);
    verify(documentSearchServiceConnector).search(eq(SHAREE),
                                                  eq("collaboration"),
                                                  eq(List.of(drivePath)),
                                                  eq(List.of()),
                                                  eq(filter),
                                                  eq(0),
                                                  eq(10),
                                                  nullable(String.class),
                                                  nullable(String.class));

    jcrDocumentFileStorage.getFilesTimeline(filter, ADMINISTRATOR, 0, 10);
    verify(documentSearchServiceConnector).search(eq(ADMINISTRATOR),
                                                  eq("collaboration"),
                                                  eq(List.of(drivePath)),
                                                  eq(List.of(filePath)),
                                                  eq(filter),
                                                  eq(0),
                                                  eq(10),
                                                  nullable(String.class),
                                                  nullable(String.class));

    when(trashStorage.isInTrash(trashedLink)).thenReturn(false);
    jcrDocumentFileStorage.getFilesTimeline(filter, SHAREE, 0, 10);
    verify(documentSearchServiceConnector).search(eq(SHAREE),
                                                  eq("collaboration"),
                                                  eq(List.of(drivePath)),
                                                  eq(List.of(filePath)),
                                                  eq(filter),
                                                  eq(0),
                                                  eq(10),
                                                  nullable(String.class),
                                                  nullable(String.class));
  }

  /**
   * The add right from add_node and set_property, both from the one
   * membership the user holds (D-37); the edit right from either.
   */
  @Test
  public void countNodeAccessListGivesTheAddRightFromOneMembership() throws Exception {
    ExtendedNode folder = nodeGrantingEntries(NodeTypeConstants.NT_FOLDER,
                                              new AccessControlEntry("member:/spaces/x", PermissionType.ADD_NODE),
                                              new AccessControlEntry("member:/spaces/x", PermissionType.SET_PROPERTY));

    Map<String, Boolean> rights = jcrDocumentFileStorage.countNodeAccessList(folder, memberOf("john", "/spaces/x"));

    assertEquals(true, rights.get("canAdd"));
    assertEquals(true, rights.get("canEdit"));
  }

  /**
   * add_node and set_property from two memberships, one each, give the add
   * right, as the repository finds each permission on any entry.
   */
  @Test
  public void countNodeAccessListGivesTheAddRightFromTwoMemberships() throws Exception {
    ExtendedNode folder = nodeGrantingEntries(NodeTypeConstants.NT_FOLDER,
                                              new AccessControlEntry("member:/spaces/x", PermissionType.ADD_NODE),
                                              new AccessControlEntry("member:/spaces/y", PermissionType.SET_PROPERTY));

    Map<String, Boolean> rights = jcrDocumentFileStorage.countNodeAccessList(folder, memberOf("john", "/spaces/x", "/spaces/y"));

    assertEquals(true, rights.get("canAdd"));
    assertEquals(true, rights.get("canEdit"));
  }

  /**
   * add_node alone gives the edit right, and no add right. Mutant:
   * the canAdd key read from the edit right, or canAdd without its
   * set_property term.
   */
  @Test
  public void countNodeAccessListGivesNoAddRightFromAddNodeAlone() throws Exception {
    ExtendedNode folder = nodeGrantingEntries(NodeTypeConstants.NT_FOLDER,
                                              new AccessControlEntry("member:/spaces/x", PermissionType.READ),
                                              new AccessControlEntry("member:/spaces/x", PermissionType.ADD_NODE));

    Map<String, Boolean> rights = jcrDocumentFileStorage.countNodeAccessList(folder, memberOf("john", "/spaces/x"));

    assertEquals(false, rights.get("canAdd"));
    assertEquals(true, rights.get("canEdit"));
  }

  /**
   * set_property alone gives the edit right, and no add right.
   */
  @Test
  public void countNodeAccessListGivesNoAddRightFromSetPropertyAlone() throws Exception {
    ExtendedNode folder = nodeGrantingEntries(NodeTypeConstants.NT_FOLDER,
                                              new AccessControlEntry("member:/spaces/x", PermissionType.READ),
                                              new AccessControlEntry("member:/spaces/x", PermissionType.SET_PROPERTY));

    Map<String, Boolean> rights = jcrDocumentFileStorage.countNodeAccessList(folder, memberOf("john", "/spaces/x"));

    assertEquals(false, rights.get("canAdd"));
    assertEquals(true, rights.get("canEdit"));
  }

  /**
   * Neither add_node nor set_property gives neither right.
   */
  @Test
  public void countNodeAccessListGivesNoAddRightFromNeither() throws Exception {
    ExtendedNode folder = nodeGrantingEntries(NodeTypeConstants.NT_FOLDER,
                                              new AccessControlEntry("member:/spaces/x", PermissionType.READ));

    Map<String, Boolean> rights = jcrDocumentFileStorage.countNodeAccessList(folder, memberOf("john", "/spaces/x"));

    assertEquals(false, rights.get("canAdd"));
    assertEquals(false, rights.get("canEdit"));
    assertEquals(true, rights.get("canAccess"));
  }

  /**
   * The entry {@code any} grants every key it gives to every user, and only
   * those. Mutant: an entry matching a user only when the user's id is
   * {@code any}.
   */
  @Test
  public void countNodeAccessListMatchesTheAnyEntryForEveryKeyItGrants() throws Exception {
    ExtendedNode open = nodeGrantingEntries(NodeTypeConstants.NT_FOLDER,
                                            new AccessControlEntry(IdentityConstants.ANY, PermissionType.READ),
                                            new AccessControlEntry(IdentityConstants.ANY, PermissionType.ADD_NODE),
                                            new AccessControlEntry(IdentityConstants.ANY, PermissionType.SET_PROPERTY),
                                            new AccessControlEntry(IdentityConstants.ANY, PermissionType.REMOVE));
    ExtendedNode readable = nodeGrantingEntries(NodeTypeConstants.NT_FOLDER,
                                                new AccessControlEntry(IdentityConstants.ANY, PermissionType.READ));
    org.exoplatform.services.security.Identity mary = new org.exoplatform.services.security.Identity("mary");

    Map<String, Boolean> rights = jcrDocumentFileStorage.countNodeAccessList(open, mary);
    assertEquals(true, rights.get("canAccess"));
    assertEquals(true, rights.get("canEdit"));
    assertEquals(true, rights.get("canDelete"));
    assertEquals(true, rights.get("canAdd"));

    rights = jcrDocumentFileStorage.countNodeAccessList(readable, mary);
    assertEquals(true, rights.get("canAccess"));
    assertEquals(false, rights.get("canEdit"));
    assertEquals(false, rights.get("canDelete"));
    assertEquals(false, rights.get("canAdd"));
  }

  /**
   * The owner of a node of their own personal folder gets every key with no
   * entry naming them (D-33), but the add right on a node that is not a
   * folder; outside that folder, only what the entries give. Mutant: the
   * owner rule removed from countNodeAccessList.
   */
  @Test
  public void countNodeAccessListGivesTheOwnerEveryKeyInTheirOwnPersonalFolder() throws Exception {
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any())).thenCallRealMethod();
    org.exoplatform.services.security.Identity bob = new org.exoplatform.services.security.Identity("bob");
    NodeImpl ownFolder = ownedNode("/Users/b___/bo___/bob/Private/f", "bob", NodeTypeConstants.NT_FOLDER);
    NodeImpl ownFile = ownedNode("/Users/b___/bo___/bob/Private/f.docx", "bob", NodeTypeConstants.NT_FILE);
    NodeImpl spaceFolder = ownedNode("/Groups/spaces/x/Documents/f", "bob", NodeTypeConstants.NT_FOLDER);

    Map<String, Boolean> rights = jcrDocumentFileStorage.countNodeAccessList(ownFolder, bob);
    assertEquals(true, rights.get("canAccess"));
    assertEquals(true, rights.get("canEdit"));
    assertEquals(true, rights.get("canDelete"));
    assertEquals(true, rights.get("canAdd"));

    rights = jcrDocumentFileStorage.countNodeAccessList(ownFile, bob);
    assertEquals(true, rights.get("canAccess"));
    assertEquals(true, rights.get("canEdit"));
    assertEquals(true, rights.get("canDelete"));
    assertEquals(false, rights.get("canAdd"));

    rights = jcrDocumentFileStorage.countNodeAccessList(spaceFolder, bob);
    assertEquals(false, rights.get("canAccess"));
    assertEquals(false, rights.get("canEdit"));
    assertEquals(false, rights.get("canDelete"));
    assertEquals(false, rights.get("canAdd"));
  }

  /**
   * A new folder in a folder giving add_node without set_property is
   * refused before anything is added; a folder giving both takes it (D-37).
   * Mutant: createFolder reading the edit right.
   */
  @Test
  public void createFolderByIdNeedsTheAddRight() throws Exception {
    org.exoplatform.services.security.Identity john = new org.exoplatform.services.security.Identity("john");
    Session session = folderPathSession(john);
    ExtendedNode addOnly = folderGranting("john", PermissionType.ADD_NODE);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "addOnly")).thenReturn(addOnly);
    ExtendedNode writable = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "writable")).thenReturn(writable);
    when(writable.addNode("new", NodeTypeConstants.NT_FOLDER)).thenReturn(mock(Node.class));

    IllegalAccessException refusal = assertThrows(IllegalAccessException.class,
                                                  () -> jcrDocumentFileStorage.createFolder(0L, "addOnly", null, "New", john));
    assertEquals("Permission to add folder is missing", refusal.getMessage());
    verify(addOnly, never()).addNode(anyString(), anyString());
    verify(addOnly, never()).save();

    allowed(() -> jcrDocumentFileStorage.createFolder(0L, "writable", null, "New", john));
    verify(writable).addNode("new", NodeTypeConstants.NT_FOLDER);
    verify(writable).save();
  }

  /**
   * The same add right on the folder a path under the folder names.
   */
  @Test
  public void createFolderByPathNeedsTheAddRight() throws Exception {
    org.exoplatform.services.security.Identity john = new org.exoplatform.services.security.Identity("john");
    Session session = folderPathSession(john);
    ExtendedNode root = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(root);
    ExtendedNode addOnly = folderGranting("john", PermissionType.ADD_NODE);
    when(root.getNode("addOnly")).thenReturn(addOnly);
    ExtendedNode writable = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    when(root.getNode("writable")).thenReturn(writable);
    when(writable.addNode("new", NodeTypeConstants.NT_FOLDER)).thenReturn(mock(Node.class));

    assertThrows(IllegalAccessException.class, () -> jcrDocumentFileStorage.createFolder(0L, "1", "addOnly", "New", john));
    verify(addOnly, never()).addNode(anyString(), anyString());
    verify(root, never()).addNode(anyString(), anyString());

    allowed(() -> jcrDocumentFileStorage.createFolder(0L, "1", "writable", "New", john));
    verify(writable).addNode("new", NodeTypeConstants.NT_FOLDER);
  }

  /**
   * A path whose last node is a folder shortcut names its target, as the
   * listing by path reads it (the Documents app opened by a URL): the folder
   * is added there, on the target's add right; a target refusing the add
   * refuses it, and nothing is added under the link. Mutant: createFolder
   * without the shortcut's resolution.
   */
  @Test
  public void createFolderByPathThroughAFolderShortcutAddsInItsTarget() throws Exception {
    org.exoplatform.services.security.Identity john = new org.exoplatform.services.security.Identity("john");
    Session session = folderPathSession(john);
    ExtendedNode root = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(root);
    ExtendedNode link = folderShortcutTo("targetId");
    when(root.getNode("Public")).thenReturn(link);
    ExtendedNode target = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "targetId")).thenReturn(target);
    when(target.addNode("new", NodeTypeConstants.NT_FOLDER)).thenReturn(mock(Node.class));

    allowed(() -> jcrDocumentFileStorage.createFolder(0L, "1", "Public", "New", john));
    verify(target).addNode("new", NodeTypeConstants.NT_FOLDER);
    verify(link, never()).addNode(anyString(), anyString());

    ExtendedNode addOnlyTarget = folderGranting("john", PermissionType.ADD_NODE);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "targetId")).thenReturn(addOnlyTarget);

    assertThrows(IllegalAccessException.class, () -> jcrDocumentFileStorage.createFolder(0L, "1", "Public", "New", john));
    verify(addOnlyTarget, never()).addNode(anyString(), anyString());
    verify(link, never()).addNode(anyString(), anyString());
  }

  /**
   * The name probe of a new folder reads the folder a path names as
   * createFolder adds to it: a last folder shortcut's target, whose children
   * the name must not clash with. Mutant: getNewName without the shortcut's
   * resolution (the link, holding no child, is probed).
   */
  @Test
  public void getNewNameByPathThroughAFolderShortcutProbesItsTarget() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class, RETURNS_DEEP_STUBS);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    when(repository.getConfiguration().getDefaultWorkspaceName()).thenReturn("collaboration");
    SessionProvider systemProvider = mock(SessionProvider.class);
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(systemProvider);
    Session systemSession = mock(Session.class);
    when(systemProvider.getSession("collaboration", repository)).thenReturn(systemSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.cleanName(anyString(), anyString())).thenCallRealMethod();
    ExtendedNode root = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "1")).thenReturn(root);
    ExtendedNode link = folderShortcutTo("targetId");
    when(root.getNode("Public")).thenReturn(link);
    ExtendedNode target = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(systemSession, "targetId")).thenReturn(target);
    when(target.hasNode("new")).thenReturn(true);

    assertEquals("New (1)", jcrDocumentFileStorage.getNewName(0L, "1", "Public", "New"));
    verify(link, never()).hasNode(anyString());
  }

  /**
   * The user's name probe of a new folder, which the Documents app asks for,
   * reads the folder a path names as createFolder adds to it: a last folder
   * shortcut's target, read in the user's session. Mutant: getNewName without
   * the shortcut's resolution (the link, holding no child, is probed).
   */
  @Test
  public void getNewNameByPathForAUserThroughAFolderShortcutProbesItsTarget() throws Exception {
    org.exoplatform.services.security.Identity john = new org.exoplatform.services.security.Identity("john");
    Session session = folderPathSession(john);
    ExtendedNode root = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(root);
    ExtendedNode link = folderShortcutTo("targetId");
    when(root.getNode("Public")).thenReturn(link);
    ExtendedNode target = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "targetId")).thenReturn(target);
    when(target.hasNode("new")).thenReturn(true);

    assertEquals("New (1)", jcrDocumentFileStorage.getNewName(0L, "1", "Public", "New", john));
    verify(link, never()).hasNode(anyString());
  }

  /**
   * @param targetId the target's id
   * @return a folder shortcut to that target, its own list giving its user
   *         every write
   */
  private static ExtendedNode folderShortcutTo(String targetId) throws Exception {
    ExtendedNode link = nodeGranting(NodeTypeConstants.EXO_SYMLINK, "john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    when(link.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    when(link.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(true);
    Property targetIdProperty = mock(Property.class);
    when(targetIdProperty.getString()).thenReturn(targetId);
    when(link.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(targetIdProperty);
    return link;
  }

  /**
   * A destination that is not a folder is refused, nothing added, though its
   * list gives add_node and set_property: a file, a file carrying
   * exo:document, a file shortcut and a folder shortcut. Mutant: canAdd's
   * folder test removed.
   */
  @Test
  public void createFolderRefusesADestinationThatIsNotAFolder() throws Exception {
    org.exoplatform.services.security.Identity john = new org.exoplatform.services.security.Identity("john");
    Session session = folderPathSession(john);
    for (Map.Entry<String, ExtendedNode> destination : nonFolderDestinations("john").entrySet()) {
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, destination.getKey()))
                        .thenReturn(destination.getValue());

      assertThrows(destination.getKey(),
                   IllegalAccessException.class,
                   () -> jcrDocumentFileStorage.createFolder(0L, destination.getKey(), null, "New", john));
      verify(destination.getValue(), never()).addNode(anyString(), anyString());
      verify(destination.getValue(), never()).save();
    }
  }

  /**
   * createFolderPath's new folder needs the add right on its parent: refused
   * on add_node alone and on a destination that is not a folder, nothing
   * added; taken on both. Mutant: addFolder reading the edit right.
   */
  @Test
  public void createFolderPathNeedsTheAddRight() throws Exception {
    org.exoplatform.services.security.Identity john = new org.exoplatform.services.security.Identity("john");
    Session session = folderPathSession(john);
    Map<String, ExtendedNode> refused = new LinkedHashMap<>(nonFolderDestinations("john"));
    refused.put("addOnly", folderGranting("john", PermissionType.ADD_NODE));
    for (Map.Entry<String, ExtendedNode> destination : refused.entrySet()) {
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, destination.getKey()))
                        .thenReturn(destination.getValue());

      IllegalAccessException refusal = assertThrows(destination.getKey(),
                                                    IllegalAccessException.class,
                                                    () -> jcrDocumentFileStorage.createFolderPath(destination.getKey(),
                                                                                                  List.of("New"),
                                                                                                  john));
      assertEquals("Permission to add folder is missing", refusal.getMessage());
      verify(destination.getValue(), never()).addNode(anyString(), anyString());
    }

    ExtendedNode writable = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "writable")).thenReturn(writable);
    when(writable.addNode("new", NodeTypeConstants.NT_FOLDER)).thenReturn(mock(Node.class));
    allowed(() -> jcrDocumentFileStorage.createFolderPath("writable", List.of("New"), john));
    verify(writable).addNode("new", NodeTypeConstants.NT_FOLDER);
  }

  /**
   * A document from a template (the MCP's path 5) needs the add right on its
   * destination: refused on add_node alone and on a destination that is not a
   * folder, nothing created; created on both. Mutant: createDocumentFromTemplate
   * reading the edit right.
   */
  @Test
  public void createDocumentFromTemplateNeedsTheAddRight() throws Exception {
    org.exoplatform.services.security.Identity john = new org.exoplatform.services.security.Identity("john");
    Session session = templateSession(john);
    Map<String, ExtendedNode> refused = new LinkedHashMap<>(nonFolderDestinations("john"));
    refused.put("addOnly", folderGranting("john", PermissionType.ADD_NODE));
    for (Map.Entry<String, ExtendedNode> destination : refused.entrySet()) {
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, destination.getKey()))
                        .thenReturn(destination.getValue());

      IllegalAccessException refusal =
                                     assertThrows(destination.getKey(),
                                                  IllegalAccessException.class,
                                                  () -> jcrDocumentFileStorage.createDocumentFromTemplate(0L,
                                                                                                          destination.getKey(),
                                                                                                          null,
                                                                                                          "Q3.docx",
                                                                                                          "docx",
                                                                                                          john));
      assertEquals("Permission to add document is missing", refusal.getMessage());
    }
    verify(documentService, never()).createDocumentFromTemplate(any(), any(), any());

    ExtendedNode writable = folderGranting("john", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "writable")).thenReturn(writable);
    allowed(() -> jcrDocumentFileStorage.createDocumentFromTemplate(0L, "writable", null, "Q3.docx", "docx", john));
    verify(documentService).createDocumentFromTemplate(eq(writable), eq("Q3.docx"), any());
  }

  /**
   * A move into a folder giving add_node without set_property is refused
   * with cannot_add_to_folder before anything is written: no stamp on the
   * source, no move (D-37). Mutant: checkCanMoveInto removed, or moved after
   * the stamp.
   */
  @Test
  public void moveDocumentIntoAFolderGivingAddNodeAloneIsRefusedBeforeAnythingIsWritten() throws Exception {
    MoveFixture move = moveFixture(folderGranting("user", PermissionType.ADD_NODE));

    IllegalAccessException refusal = assertThrows(IllegalAccessException.class,
                                                  () -> jcrDocumentFileStorage.moveDocument(1L, "123", "/dest", move.identity(), null));

    assertEquals("cannot_add_to_folder", refusal.getMessage());
    assertNothingMoved(move);
  }

  /**
   * A move into a destination that is not a folder is refused the same way,
   * though its list gives add_node and set_property: a file, a file carrying
   * exo:document, a file shortcut and a folder shortcut. Mutant: canAdd's
   * folder test removed.
   */
  @Test
  public void moveDocumentIntoADestinationThatIsNotAFolderIsRefusedBeforeAnythingIsWritten() throws Exception {
    for (Map.Entry<String, ExtendedNode> destination : nonFolderDestinations("user").entrySet()) {
      MoveFixture move = moveFixture(destination.getValue());

      IllegalAccessException refusal = assertThrows(destination.getKey(),
                                                    IllegalAccessException.class,
                                                    () -> jcrDocumentFileStorage.moveDocument(1L,
                                                                                              "123",
                                                                                              "/dest",
                                                                                              move.identity(),
                                                                                              null));
      assertEquals(destination.getKey(), "cannot_add_to_folder", refusal.getMessage());
      assertNothingMoved(move);
    }
  }

  /**
   * A move into a folder giving add_node and set_property moves the source.
   */
  @Test
  public void moveDocumentIntoAFolderGivingTheAddRightMoves() throws Exception {
    MoveFixture move = moveFixture(folderGranting("user", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY));

    allowed(() -> jcrDocumentFileStorage.moveDocument(1L, "123", "/dest", move.identity(), null));

    verify(move.workspace()).move("/src/test.docx", "/dest/test.docx");
  }

  /**
   * A move is decided by the guard's move rule, given the user of the
   * operation's identity, which the service builds from the authenticated
   * user: through the single move and through the entry the bulk move calls
   * alike, so that a shortcut kept in that user's own documents may move
   * within them (D-13's reach). Mutants: the copy rule asked for the move;
   * the user left out.
   */
  @Test
  public void moveDocumentIsDecidedByTheGuardsMoveRuleForItsUser() throws Exception {
    ExtendedNode destination = folderGranting("user", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    MoveFixture move = moveFixture(destination);
    when(move.session().itemExists("/dest")).thenReturn(true);

    allowed(() -> jcrDocumentFileStorage.moveDocument(1L, "123", "/dest", move.identity(), null));
    allowed(() -> jcrDocumentFileStorage.moveDocument(move.session(), 1L, "123", "/dest", move.identity(), "keepBoth"));

    verify(spaceGuard, times(2)).getLeftKeptInsideSpaceOnMove(move.source(), destination, "user");
    verify(spaceGuard, never()).getLeftKeptInsideSpace(any(), any());
    verify(move.workspace(), times(2)).move("/src/test.docx", "/dest/test.docx");
  }

  /**
   * A move the guard's move rule refuses throws the space's refusal, naming
   * the space, the document decided and the move, before anything is
   * written. Mutant: the rule's answer ignored.
   */
  @Test
  public void moveDocumentRefusedByTheGuardsMoveRuleWritesNothing() throws Exception {
    ExtendedNode destination = folderGranting("user", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    MoveFixture move = moveFixture(destination);
    when(move.session().itemExists("/dest")).thenReturn(true);
    Space space = new Space();
    space.setId("7");
    when(spaceGuard.getLeftKeptInsideSpaceOnMove(move.source(), destination, "user")).thenReturn(space);
    when(spaceGuard.getDocumentIdentifier(move.source())).thenReturn("target-id");

    DocumentSharingRefusedException refusal =
                                            assertThrows(DocumentSharingRefusedException.class,
                                                         () -> jcrDocumentFileStorage.moveDocument(1L,
                                                                                                   "123",
                                                                                                   "/dest",
                                                                                                   move.identity(),
                                                                                                   null));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT, refusal.getMessageCode());
    assertEquals(7L, refusal.getSpaceId());
    assertEquals("target-id", refusal.getDocumentId());
    assertEquals(DocumentSharingRefusedException.MOVE_ACTION, refusal.getAction());
    assertNothingMoved(move);
  }

  /**
   * The refusal reaches the caller as the IllegalAccessException it is, for
   * the REST endpoint to answer 403 with its code, never wrapped. Mutant: the
   * five-argument moveDocument without its IllegalAccessException catch.
   */
  @Test
  public void moveDocumentRethrowsTheRefusalAsIs() throws Exception {
    MoveFixture move = moveFixture(folderGranting("user", PermissionType.ADD_NODE));

    Exception refusal = assertThrows(Exception.class,
                                     () -> jcrDocumentFileStorage.moveDocument(1L, "123", "/dest", move.identity(), null));

    assertEquals(IllegalAccessException.class, refusal.getClass());
    assertEquals("cannot_add_to_folder", refusal.getMessage());
    verify(move.sessionProvider()).close();
  }

  /**
   * A shortcut into a destination that is not a folder is refused with
   * destination_is_not_a_folder before anything is written: no
   * mix:referenceable on the source, no link, no save. Mutant: the isFolder
   * check removed, or moved after the source's mixin.
   */
  @Test
  public void createShortcutIntoADestinationThatIsNotAFolderIsRefusedBeforeAnythingIsWritten() throws Exception {
    for (Map.Entry<String, ExtendedNode> destination : nonFolderDestinations("user").entrySet()) {
      ShortcutFixture shortcut = shortcutFixture(destination.getValue());

      IllegalArgumentException refusal = assertThrows(destination.getKey(),
                                                      IllegalArgumentException.class,
                                                      () -> jcrDocumentFileStorage.createShortcut("sourceId",
                                                                                                  "/dest",
                                                                                                  "user",
                                                                                                  null));
      assertEquals(destination.getKey(), "destination_is_not_a_folder", refusal.getMessage());
      verify(shortcut.source(), never()).addMixin(NodeTypeConstants.MIX_REFERENCEABLE);
      verify(shortcut.source(), never()).save();
      verify(destination.getValue(), never()).addNode(anyString(), anyString());
      verify(destination.getValue(), never()).save();
      SESSION_PROVIDER.verify(SessionProvider::createSystemProvider, never());
    }
  }

  /**
   * A shortcut in a folder: the link is added in the user's session, then its
   * list, a copy of the source's entries, is set on the node the system
   * session reads by the link's id, never on the user's link, and saved.
   * Mutant: the list set on the user's link.
   */
  @Test
  public void createShortcutWritesTheLinksListThroughASystemSession() throws Exception {
    ExtendedNode destination = folderGranting("user", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    ShortcutFixture shortcut = shortcutFixture(destination);

    allowed(() -> jcrDocumentFileStorage.createShortcut("sourceId", "/dest", "user", null));

    verify(destination).addNode("report.docx", NodeTypeConstants.EXO_SYMLINK);
    verify(destination).save();
    verify(shortcut.link(), never()).setPermissions(any());
    verify(shortcut.systemLink()).addMixin(NodeTypeConstants.EXO_PRIVILEGEABLE);
    verify(shortcut.systemLink()).setPermissions(argThat(SOURCE_ENTRIES));
    verify(shortcut.writeSession()).save();
    verify(shortcut.removedLink(), never()).remove();
    verify(shortcut.writeProvider()).close();
  }

  /**
   * When the system write of the link's list fails, the link is removed
   * through a fresh system session and the request fails, so that no link is
   * left with its folder's list. Mutant: writeShortcutAccessList without its
   * removal.
   */
  @Test
  public void createShortcutRemovesTheLinkWhenItsListCannotBeWritten() throws Exception {
    ExtendedNode destination = folderGranting("user", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    ShortcutFixture shortcut = shortcutFixture(destination);
    doThrow(new javax.jcr.AccessDeniedException("link")).when(shortcut.systemLink()).setPermissions(any());

    assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.createShortcut("sourceId", "/dest", "user", null));

    verify(shortcut.writeSession(), never()).save();
    verify(shortcut.removedLink()).remove();
    verify(shortcut.removeSession()).save();
    verify(shortcut.writeProvider()).close();
    verify(shortcut.removeProvider()).close();
  }

  /**
   * When the removal fails too, the request fails and nothing else is
   * attempted: the removal is not saved, nor tried again.
   */
  @Test
  public void createShortcutFailsWhenTheLinkCannotBeRemovedEither() throws Exception {
    ExtendedNode destination = folderGranting("user", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    ShortcutFixture shortcut = shortcutFixture(destination);
    doThrow(new javax.jcr.AccessDeniedException("link")).when(shortcut.systemLink()).setPermissions(any());
    doThrow(new RepositoryException("locked")).when(shortcut.removedLink()).remove();

    assertThrows(IllegalStateException.class, () -> jcrDocumentFileStorage.createShortcut("sourceId", "/dest", "user", null));

    verify(shortcut.removedLink(), times(1)).remove();
    verify(shortcut.removeSession(), never()).save();
    verify(shortcut.writeSession(), never()).save();
    SESSION_PROVIDER.verify(SessionProvider::createSystemProvider, times(2));
    verify(shortcut.removeProvider()).close();
  }

  /**
   * An open folder shortcut's breadcrumb item carries its target's add right
   * and its target's id: the Documents app adds to it through its target, the
   * link holding no child. Mutants: the item's add right taken from the link
   * itself (false here); the target's add right ignored (always true); the
   * target's id left out.
   */
  @Test
  public void aFolderShortcutsBreadcrumbItemCarriesItsTargetsAddRight() throws Exception {
    org.exoplatform.services.security.Identity identity = new org.exoplatform.services.security.Identity("user");
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    SessionProvider userProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(userProvider);
    Session userSession = mock(Session.class);
    when(userProvider.getSession("collaboration", repository)).thenReturn(userSession);
    org.exoplatform.services.jcr.impl.core.NodeImpl link = mock(org.exoplatform.services.jcr.impl.core.NodeImpl.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, "linkId")).thenReturn(link);
    when(link.getIdentifier()).thenReturn("linkId");
    when(link.getName()).thenReturn("Public");
    when(link.getPath()).thenReturn("/Users/u___/us___/use___/user/Private/Public");
    when(link.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    when(link.hasProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(true);
    Property targetId = mock(Property.class);
    when(targetId.getString()).thenReturn("targetId");
    when(link.getProperty(NodeTypeConstants.EXO_SYMLINK_UUID)).thenReturn(targetId);
    when(link.getACL()).thenReturn(new AccessControlList("root", List.of(new AccessControlEntry("user", PermissionType.READ))));
    withPrimaryType(link, NodeTypeConstants.EXO_SYMLINK);
    ExtendedNode target = folderGranting("user", PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, "targetId")).thenReturn(target);

    List<org.exoplatform.documents.model.BreadCrumbItem> crumbs = jcrDocumentFileStorage.getBreadcrumb(0, "linkId", null, identity);

    assertEquals("linkId", crumbs.get(0).getId());
    assertEquals(Boolean.TRUE, crumbs.get(0).getAccessList().get("canAdd"));
    // the app opens the shortcut through its target, as from a listed shortcut
    assertEquals("targetId", crumbs.get(0).getSourceID());

    when(target.getACL()).thenReturn(new AccessControlList("root", List.of(new AccessControlEntry("user", PermissionType.ADD_NODE))));

    crumbs = jcrDocumentFileStorage.getBreadcrumb(0, "linkId", null, identity);

    assertEquals("linkId", crumbs.get(0).getId());
    assertEquals(Boolean.FALSE, crumbs.get(0).getAccessList().get("canAdd"));
  }

  /** The source's entries, as the link's list copies them: mary read and set_property, the space read */
  private static final org.mockito.ArgumentMatcher<Map<String, String[]>> SOURCE_ENTRIES =
                                                                                     map -> map != null && map.size() == 2
                                                                                         && Arrays.equals(new String[] {
                                                                                             PermissionType.READ,
                                                                                             PermissionType.SET_PROPERTY },
                                                                                                          map.get("mary"))
                                                                                         && Arrays.equals(new String[] {
                                                                                             PermissionType.READ },
                                                                                                          map.get("*:/spaces/x"));

  private record MoveFixture(org.exoplatform.services.security.Identity identity,
                             Session session,
                             SessionProvider sessionProvider,
                             Node source,
                             Workspace workspace) {
  }

  /**
   * @param destination the node at /dest
   * @return a move of the user's test.docx, at /src, to /dest
   */
  private MoveFixture moveFixture(Node destination) throws Exception {
    org.exoplatform.services.security.Identity identity = new org.exoplatform.services.security.Identity("user");
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(sessionProvider);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node source = mock(Node.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(source);
    when(source.canAddMixin(NodeTypeConstants.EXO_MODIFY)).thenReturn(true);
    when(source.getPath()).thenReturn("/src/test.docx");
    when(source.getName()).thenReturn("test.docx");
    withPrimaryType(source, NodeTypeConstants.NT_FILE);
    when(source.getSession()).thenReturn(session);
    Workspace workspace = mock(Workspace.class);
    when(session.getWorkspace()).thenReturn(workspace);
    when(session.getItem("/dest")).thenReturn(destination);
    return new MoveFixture(identity, session, sessionProvider, source, workspace);
  }

  private static void assertNothingMoved(MoveFixture move) throws Exception {
    verify(move.source(), never()).addMixin(anyString());
    verify(move.source(), never()).setProperty(anyString(), nullable(Calendar.class));
    verify(move.source(), never()).setProperty(anyString(), nullable(String.class));
    verify(move.source(), never()).save();
    verify(move.session(), never()).save();
    verify(move.workspace(), never()).move(anyString(), anyString());
  }

  private record ShortcutFixture(ExtendedNode source,
                                 ExtendedNode link,
                                 SessionProvider writeProvider,
                                 ExtendedSession writeSession,
                                 ExtendedNode systemLink,
                                 SessionProvider removeProvider,
                                 ExtendedSession removeSession,
                                 ExtendedNode removedLink) {
  }

  /**
   * @param destination the node at /dest
   * @return a shortcut of the source report.docx, readable by mary and the
   *         space x, to /dest, the link's list written then removed through two
   *         system providers
   */
  private ShortcutFixture shortcutFixture(Node destination) throws Exception {
    org.exoplatform.services.security.Identity identity = new org.exoplatform.services.security.Identity("user");
    when(identityRegistry.getIdentity("user")).thenReturn(identity);
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    SessionProvider userProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity)).thenReturn(userProvider);
    Session userSession = mock(Session.class);
    when(userProvider.getSession("collaboration", repository)).thenReturn(userSession);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any())).thenCallRealMethod();

    ExtendedNode source = mock(ExtendedNode.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(userSession, "sourceId")).thenReturn(source);
    when(userSession.getItem("/dest")).thenReturn(destination);
    when(source.getName()).thenReturn("report.docx");
    when(source.getIdentifier()).thenReturn("sourceId");
    when(source.canAddMixin(NodeTypeConstants.MIX_REFERENCEABLE)).thenReturn(true);
    withPrimaryType(source, NodeTypeConstants.NT_FILE);
    when(source.getACL()).thenReturn(new AccessControlList("mary",
                                                           List.of(new AccessControlEntry("mary", PermissionType.READ),
                                                                   new AccessControlEntry("mary", PermissionType.SET_PROPERTY),
                                                                   new AccessControlEntry("*:/spaces/x", PermissionType.READ))));
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getMimeType(source)).thenReturn("application/pdf");
    ExtendedNode link = mock(ExtendedNode.class);
    when(destination.addNode("report.docx", NodeTypeConstants.EXO_SYMLINK)).thenReturn(link);
    when(link.getIdentifier()).thenReturn("linkId");

    SessionProvider writeProvider = mock(SessionProvider.class);
    ExtendedSession writeSession = mock(ExtendedSession.class);
    ExtendedNode systemLink = mock(ExtendedNode.class);
    when(writeProvider.getSession("collaboration", repository)).thenReturn(writeSession);
    when(writeSession.getNodeByIdentifier("linkId")).thenReturn(systemLink);
    when(systemLink.getSession()).thenReturn(writeSession);
    when(systemLink.canAddMixin(NodeTypeConstants.EXO_PRIVILEGEABLE)).thenReturn(true);
    SessionProvider removeProvider = mock(SessionProvider.class);
    ExtendedSession removeSession = mock(ExtendedSession.class);
    ExtendedNode removedLink = mock(ExtendedNode.class);
    when(removeProvider.getSession("collaboration", repository)).thenReturn(removeSession);
    when(removeSession.getNodeByIdentifier("linkId")).thenReturn(removedLink);
    when(removedLink.getSession()).thenReturn(removeSession);
    SESSION_PROVIDER.clearInvocations();
    SESSION_PROVIDER.when(SessionProvider::createSystemProvider).thenReturn(writeProvider, removeProvider);
    return new ShortcutFixture(source, link, writeProvider, writeSession, systemLink, removeProvider, removeSession, removedLink);
  }

  /**
   * @param userId the user the entries name
   * @return the four destinations that are not a folder, each giving the user
   *         add_node and set_property: a file, a file carrying exo:document, a
   *         file shortcut and a folder shortcut
   */
  private static Map<String, ExtendedNode> nonFolderDestinations(String userId) throws Exception {
    Map<String, ExtendedNode> destinations = new LinkedHashMap<>();
    destinations.put("file", nodeGranting(NodeTypeConstants.NT_FILE, userId, PermissionType.ADD_NODE, PermissionType.SET_PROPERTY));
    ExtendedNode document = nodeGranting(NodeTypeConstants.NT_FILE, userId, PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    when(document.isNodeType("exo:document")).thenReturn(true);
    destinations.put("document", document);
    destinations.put("fileShortcut", shortcutGranting(NodeTypeConstants.NT_FILE, userId));
    destinations.put("folderShortcut", shortcutGranting(NodeTypeConstants.NT_FOLDER, userId));
    return destinations;
  }

  private static ExtendedNode shortcutGranting(String targetType, String userId) throws Exception {
    ExtendedNode shortcut = nodeGranting(NodeTypeConstants.EXO_SYMLINK, userId, PermissionType.ADD_NODE, PermissionType.SET_PROPERTY);
    when(shortcut.isNodeType(NodeTypeConstants.EXO_SYMLINK)).thenReturn(true);
    Property targetTypeProperty = mock(Property.class);
    when(targetTypeProperty.getString()).thenReturn(targetType);
    when(shortcut.getProperty(NodeTypeConstants.EXO_PRIMARY_TYPE)).thenReturn(targetTypeProperty);
    return shortcut;
  }

  /**
   * @param primaryType the node's primary type
   * @param entries its list
   * @return a node of that type carrying those entries, the real folder test
   *         stubbed
   */
  private static ExtendedNode nodeGrantingEntries(String primaryType, AccessControlEntry... entries) throws Exception {
    ExtendedNode node = mock(ExtendedNode.class);
    when(node.getACL()).thenReturn(new AccessControlList("root", new ArrayList<>(List.of(entries))));
    withPrimaryType(node, primaryType);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isFolder(any())).thenCallRealMethod();
    return node;
  }

  /**
   * @return a node of the given owner in the workspace's real access
   *         manager's session, its only entry naming mary
   */
  private static NodeImpl ownedNode(String path, String owner, String primaryType) throws Exception {
    SessionImpl session = mock(SessionImpl.class);
    when(session.getAccessManager()).thenReturn(new AccessManager(null, null) {
    });
    NodeImpl node = mock(NodeImpl.class);
    when(node.getSession()).thenReturn(session);
    when(node.getPath()).thenReturn(path);
    when(node.getACL()).thenReturn(new AccessControlList(owner,
                                                         new ArrayList<>(List.of(new AccessControlEntry("mary",
                                                                                                        PermissionType.READ)))));
    withPrimaryType(node, primaryType);
    return node;
  }

  /**
   * @return a user holding the membership member of each group
   */
  private static org.exoplatform.services.security.Identity memberOf(String userId, String... groups) {
    return new org.exoplatform.services.security.Identity(userId,
                                                          Arrays.stream(groups)
                                                                .map(group -> new MembershipEntry(group, "member"))
                                                                .toList());
  }

  /**
   * @param aclIdentity the user
   * @return the user's session, a docx template installed and every title
   *         valid
   */
  private Session templateSession(org.exoplatform.services.security.Identity aclIdentity) throws Exception {
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle(anyString())).thenReturn(true);
    NewDocumentTemplate template = mock(NewDocumentTemplate.class);
    when(template.getExtension()).thenReturn(".docx");
    NewDocumentTemplateProvider provider = mock(NewDocumentTemplateProvider.class);
    when(provider.getTemplates()).thenReturn(List.of(template));
    when(documentService.getNewDocumentTemplateProviders()).thenReturn(List.of(provider));
    when(documentService.createDocumentFromTemplate(any(), anyString(), any())).thenReturn(mock(Node.class));
    return session;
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
