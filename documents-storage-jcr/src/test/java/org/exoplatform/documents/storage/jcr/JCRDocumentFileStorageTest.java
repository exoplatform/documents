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
import org.exoplatform.documents.constant.DocumentSortField;
import org.exoplatform.documents.model.*;
import org.exoplatform.documents.storage.jcr.bulkactions.BulkStorageActionService;
import org.exoplatform.documents.storage.jcr.search.DocumentSearchServiceConnector;
import org.exoplatform.documents.storage.jcr.search.DocumentTextExtractor;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.documents.storage.jcr.util.Utils;
import org.exoplatform.services.cms.documents.impl.DocumentServiceImpl;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.AccessControlEntry;
import org.exoplatform.services.jcr.access.AccessControlList;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.config.RepositoryEntry;
import org.exoplatform.services.jcr.core.ExtendedNode;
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
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.IdentityRegistry;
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


  private JCRDocumentFileStorage         jcrDocumentFileStorage;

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
                                                             documentService);
    // countNodeAccessList reads the owner rule from JCRDocumentsUtil, which this class mocks statically
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isAclOwner(any(), any(), any())).thenCallRealMethod();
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
   * @return a folder node the test user can add a folder to
   * @throws Exception never
   */
  private ExtendedNode editableFolder() throws Exception {
    ExtendedNode folder = mock(ExtendedNode.class);
    AccessControlEntry editEntry = new AccessControlEntry("john", PermissionType.ADD_NODE);
    lenient().when(folder.getACL()).thenReturn(new AccessControlList("john", Arrays.asList(editEntry)));
    return folder;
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
    // Grant the user edit access so countNodeAccessList reports canEdit=true.
    AccessControlEntry editEntry = new AccessControlEntry("john", PermissionType.ADD_NODE);
    when(folderNode.getACL()).thenReturn(new AccessControlList("john", Arrays.asList(editEntry)));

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
    when(parentNode.hasNode("2026.Q1 reports")).thenReturn(true);
    when(parentNode.hasNode("2026.Q1 reports (1)")).thenReturn(false);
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

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toNodes(identityManager,
                                                           userSession,
                                                           nodeIterator,
                                                           identity,
                                                           spaceService,
                                                           false,
                                                           filter))
                      .thenCallRealMethod();



    List<AbstractNode> nodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 2);
    assertEquals(2, nodes.size());
    when(nodeIterator.hasNext()).thenReturn(true, false);
    when(nodeIterator.nextNode()).thenReturn(folderNode2);
    nodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 2, 4);
    assertEquals(1, nodes.size());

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
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toNodes(
                                                           identityManager,
                                                           userSession,
                                                           nodeIterator1,
                                                           identity,
                                                           spaceService,
                                                           false, filter))
                      .thenCallRealMethod();
    List<AbstractNode> nodes1 = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 2);
    assertEquals(2, nodes1.size());
    when(nodeIterator1.hasNext()).thenReturn(true, false);
    when(nodeIterator1.nextNode()).thenReturn(folderNode2);
    nodes1 = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 2, 4);
    assertEquals(1, nodes1.size());

    // case folder with specific name
    NodeIterator nodeIterator2 = mock(NodeIterator.class);
    when(queryResult.getNodes()).thenReturn(nodeIterator2);
    when(nodeIterator2.hasNext()).thenReturn(true, true, true,false);
    when(nodeIterator2.nextNode()).thenReturn(folderNode3, folderNode4, folderNode5);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toNodes(
                                                           identityManager,
                                                           userSession,
                                                           nodeIterator2,
                                                           identity,
                                                           spaceService,
                                                           false, filter))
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
    this.jcrDocumentFileStorage.restoreVersion("123", "user");
    verify(node, times(1)).restore(version, true);
    verify(node, times(1)).checkin();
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

    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toNodes(any(), any(), any(), any(), any(), anyBoolean(), any()))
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

    // creation date
    filter.setSortField(DocumentSortField.CREATED_DATE);
    filter.setAscending(true);
    List<AbstractNode> fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 5);
    assertNotNull(fileNodes);
    assertEquals("Abc", fileNodes.get(0).getName());
    assertEquals("Xyz", fileNodes.get(1).getName());
    assertEquals("Efg.lnk", fileNodes.get(2).getName());

    filter.setAscending(false);
    when(subItemsIterator.hasNext()).thenReturn(true, true, true, false);
    when(subItemsIterator.nextNode()).thenReturn(folderXyz, folderAbc, symlinkFolderEfg);
    fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 5);
    assertEquals("Abc", fileNodes.get(2).getName());
    assertEquals("Xyz", fileNodes.get(1).getName());
    assertEquals("Efg.lnk", fileNodes.get(0).getName());

    // modified date
    when(subItemsIterator.hasNext()).thenReturn(true, true, true, false);
    when(subItemsIterator.nextNode()).thenReturn(folderXyz, folderAbc, symlinkFolderEfg);

    filter.setSortField(DocumentSortField.MODIFIED_DATE);
    filter.setAscending(true);

    fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 5);
    assertNotNull(fileNodes);
    assertEquals("Abc", fileNodes.get(0).getName());
    assertEquals("Xyz", fileNodes.get(1).getName());
    assertEquals("Efg.lnk", fileNodes.get(2).getName());

    when(subItemsIterator.hasNext()).thenReturn(true, true, true, false);
    when(subItemsIterator.nextNode()).thenReturn(folderXyz, folderAbc, symlinkFolderEfg);

    filter.setAscending(false);

    fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 5);
    assertEquals("Efg.lnk", fileNodes.get(2).getName());
    assertEquals("Abc", fileNodes.get(1).getName());
    assertEquals("Xyz", fileNodes.get(0).getName());

    when(subItemsIterator.hasNext()).thenReturn(true, true, true, false);
    when(subItemsIterator.nextNode()).thenReturn(folderXyz, folderAbc, symlinkFolderEfg);
    // name
    filter.setSortField(DocumentSortField.NAME);
    filter.setAscending(true);

    fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 5);
    assertNotNull(fileNodes);
    assertEquals("Abc", fileNodes.get(0).getName());
    assertEquals("Xyz", fileNodes.get(2).getName());
    assertEquals("Efg.lnk", fileNodes.get(1).getName());

    when(subItemsIterator.hasNext()).thenReturn(true, true, true, false);
    when(subItemsIterator.nextNode()).thenReturn(folderXyz, folderAbc, symlinkFolderEfg);

    filter.setAscending(false);
    when(subItemsIterator.hasNext()).thenReturn(true, true, true, false);
    when(subItemsIterator.nextNode()).thenReturn(folderXyz, folderAbc, symlinkFolderEfg);
    fileNodes = jcrDocumentFileStorage.getFolderChildNodes(filter, identity, 0, 5);
    assertEquals("Abc", fileNodes.get(2).getName());
    assertEquals("Xyz", fileNodes.get(0).getName());
    assertEquals("Efg.lnk", fileNodes.get(1).getName());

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
  public void countNodeAccessListGivesTheOwnerEveryRight() throws RepositoryException {
    ExtendedNode extendedNode = mock(ExtendedNode.class);
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    // the owner's entries grant nothing but a membership it does not hold
    AccessControlEntry other = new AccessControlEntry("mary", PermissionType.READ);
    when(extendedNode.getACL()).thenReturn(new AccessControlList("john", Arrays.asList(other)));

    Map<String, Boolean> owner = jcrDocumentFileStorage.countNodeAccessList(extendedNode, aclIdentity);
    assertEquals(true, owner.get("canAccess"));
    assertEquals(true, owner.get("canEdit"));
    assertEquals(true, owner.get("canDelete"));

    Map<String, Boolean> stranger =
                                  jcrDocumentFileStorage.countNodeAccessList(extendedNode,
                                                                             new org.exoplatform.services.security.Identity("bob"));
    assertEquals(false, stranger.get("canAccess"));
    assertEquals(false, stranger.get("canEdit"));
    assertEquals(false, stranger.get("canDelete"));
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
  public void countNodeAccessListDoesNotGiveAShortcutItsCreatorTheOwnersRights() throws RepositoryException {
    ExtendedNode symlink = mock(ExtendedNode.class);
    when(symlink.isNodeType("exo:symlink")).thenReturn(true);
    // the shortcut is owned by its creator, its entries are copied from a read-only target
    when(symlink.getACL()).thenReturn(new AccessControlList("john",
                                                            Arrays.asList(new AccessControlEntry("john",
                                                                                                 PermissionType.READ))));

    Map<String, Boolean> accessList =
                                    jcrDocumentFileStorage.countNodeAccessList(symlink,
                                                                               new org.exoplatform.services.security.Identity("john"));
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
  public void createFolderInAFolderTheUserOwnsWithoutAnEditEntry() throws Exception {
    org.exoplatform.services.security.Identity aclIdentity = new org.exoplatform.services.security.Identity("john");
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, aclIdentity))
                      .thenReturn(sessionProvider);
    ManageableRepository manageableRepository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(manageableRepository);
    Session session = mock(Session.class);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.isValidDocumentTitle("Reports")).thenReturn(true);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.cleanName(anyString(), anyString())).thenCallRealMethod();

    ExtendedNode folderNode = mock(ExtendedNode.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "1")).thenReturn(folderNode);
    // owned by john, whose only entry is a read one
    when(folderNode.getACL()).thenReturn(new AccessControlList("john",
                                                               Arrays.asList(new AccessControlEntry("john",
                                                                                                    PermissionType.READ))));
    Node addedNode = mock(Node.class);
    when(folderNode.addNode(anyString(), anyString())).thenReturn(addedNode);
    FolderNode expected = new FolderNode();
    expected.setId("folder-1");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.toFolderNode(identityManager, aclIdentity, addedNode, "", spaceService))
                      .thenReturn(expected);

    AbstractNode result = jcrDocumentFileStorage.createFolder(0L, "1", null, "Reports", aclIdentity);

    assertNotNull(result);
    assertEquals("folder-1", result.getId());
    verify(folderNode).addNode(anyString(), anyString());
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
    jcrDocumentFileStorage.moveDocument(1L, "123", "destPath", identity, "keepBoth");
    verify(workspace, times(1)).move("path", "destPath/test(1).docx");
    verify(session, times(1)).save();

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

    clearInvocations(workspace, session);
    jcrDocumentFileStorage.moveDocument(session,1L, "123", "destPath", identity, "keepBoth");
    verify(workspace, times(1)).move("path", "destPath/test(1).docx");
    verify(session, times(1)).save();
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
    Session session = mock(Session.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getUserSessionProvider(repositoryService, identity))
                      .thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", manageableRepository)).thenReturn(session);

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
    verify(bulkStorageActionService, times(1)).executeBulkAction(session,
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
           .executeBulkAction(session,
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
    verify(bulkStorageActionService, times(1)).executeBulkAction(session,
                                                                 jcrDocumentFileStorage,
                                                                 null,
                                                                 listenerService,
                                                                 uploadService,
                                                                 null,
                                                                 actionData,
                                                                 parentNodeImp,
                                                                 null,
                                                                 1L);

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
    Node parentNode = mock(Node.class);
    when(parentNode.getPath()).thenReturn("parentPath");
    JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.getNodeByIdentifier(session, "123")).thenReturn(node);
    when(node.getParent()).thenReturn(parentNode);
    String zipPath = jcrDocumentFileStorage.downloadFolder("123", identity);
    assertNotNull(zipPath);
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

      JCR_DOCUMENTS_UTIL.clearInvocations();
      JCR_DOCUMENTS_UTIL.when(() -> JCRDocumentsUtil.createTempFilesAndFolders(eq(node), anyString(), anyString(), anyString(), anyString()))
                        .thenThrow(new RepositoryException("unreadable child"));
      assertNull(jcrDocumentFileStorage.downloadFolder("failing", identity));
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
    when(sharedNode.hasNode(currentNode.getName())).thenReturn(true);
    when(sharedNode.getNode(currentNode.getName())).thenReturn(linkNode);

    jcrDocumentFileStorage.unShareDocument("1", 1L);

    verify(linkNode, times(1)).remove();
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

  @Test
  public void getDownloadZipBytesReadsOnlyTheCallersOwnArchive() throws Exception {
    File archive = File.createTempFile("downloadzip", ".zip");
    java.nio.file.Files.writeString(archive.toPath(), "alice");
    ActionData alicesDownload = new ActionData();
    alicesDownload.setActionId("7");
    alicesDownload.setStatus(ActionStatus.DONE_SUCCESSFULLY.name());
    alicesDownload.setDownloadZipPath(archive.getPath());
    when(bulkStorageActionService.getActionData("7", "alice")).thenReturn(alicesDownload);

    assertEquals(0, jcrDocumentFileStorage.getDownloadZipBytes(7, "bob").length);
    assertTrue(archive.exists());

    assertEquals("alice", new String(jcrDocumentFileStorage.getDownloadZipBytes(7, "alice")));
    assertFalse(archive.exists());
    verify(bulkStorageActionService).removeActionData(alicesDownload);
  }

  @Test
  public void getDownloadZipBytesAnswersNoArchiveWhenItWasDiscardedBeforeTheRead() throws Exception {
    File archive = File.createTempFile("downloadzip", ".zip");
    ActionData discarded = new ActionData();
    discarded.setActionId("7");
    discarded.setStatus(ActionStatus.DONE_SUCCESSFULLY.name());
    discarded.setDownloadZipPath(archive.getPath());
    when(bulkStorageActionService.getActionData("7", "alice")).thenReturn(discarded);
    // what a replacing request does: the path is taken, the file deleted
    assertEquals(archive.getPath(), discarded.takeDownloadZipPath());
    java.nio.file.Files.deleteIfExists(archive.toPath());

    assertEquals(0, jcrDocumentFileStorage.getDownloadZipBytes(7, "alice").length);

    // the path is still set but the download thread already deleted the file (a cancelled download)
    ActionData deletedFile = new ActionData();
    deletedFile.setActionId("8");
    deletedFile.setStatus(ActionStatus.DONE_SUCCESSFULLY.name());
    deletedFile.setDownloadZipPath(archive.getPath());
    when(bulkStorageActionService.getActionData("8", "alice")).thenReturn(deletedFile);

    assertEquals(0, jcrDocumentFileStorage.getDownloadZipBytes(8, "alice").length);
    verify(bulkStorageActionService, never()).removeActionData(any());
  }

  @Test
  public void getDownloadZipBytesDiscardsTheArchiveItCannotRead() throws Exception {
    // a directory cannot be read as an archive: an IOException other than a missing file
    java.nio.file.Path unreadable = java.nio.file.Files.createTempDirectory("downloadzip");
    ActionData download = new ActionData();
    download.setActionId("7");
    download.setStatus(ActionStatus.DONE_SUCCESSFULLY.name());
    download.setDownloadZipPath(unreadable.toString());
    when(bulkStorageActionService.getActionData("7", "alice")).thenReturn(download);

    assertThrows(IOException.class, () -> jcrDocumentFileStorage.getDownloadZipBytes(7, "alice"));

    assertFalse(java.nio.file.Files.exists(unreadable));
    assertEquals(0, jcrDocumentFileStorage.getDownloadZipBytes(7, "alice").length);
    verify(bulkStorageActionService, never()).removeActionData(any());
  }

  @Test
  public void getDownloadZipBytesAnswersNoArchiveWhileItIsBuilt() throws Exception {
    ActionData alicesDownload = new ActionData();
    alicesDownload.setActionId("7");
    alicesDownload.setStatus(ActionStatus.STARTED.name());
    when(bulkStorageActionService.getActionData("7", "alice")).thenReturn(alicesDownload);

    assertEquals(0, jcrDocumentFileStorage.getDownloadZipBytes(7, "alice").length);
    verify(bulkStorageActionService, never()).removeActionData(any());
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
}
