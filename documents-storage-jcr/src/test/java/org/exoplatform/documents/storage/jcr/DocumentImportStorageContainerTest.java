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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.jcr.AccessDeniedException;
import javax.jcr.Node;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.documents.constant.DocumentImportError;
import org.exoplatform.documents.service.DocumentImportConflictException;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.upload.UploadFileValidator;
import org.exoplatform.upload.UploadService;

/**
 * The import on a real repository that runs the JCR actions of the platform
 * (owner, dates, last modifier): what the document holds once imported, which
 * folder and which author it accepts, and the name conflicts, the three ways
 * a concurrent import overtakes another included.
 */
class DocumentImportStorageContainerTest {

  private static final String           DRIVE       = "/importDrive";

  private static final String           TRASH_HOME  = "/importTrash";

  private static final Identity         CALLER      = new Identity("root",
                                                                   List.of(new MembershipEntry("/platform/administrators", "*")));

  private static final Identity         AUTHOR      = new Identity("mary");

  private static final Identity         MODIFIER    = new Identity("james");

  private static final Identity         READER      = new Identity("john");

  private static final Calendar         CREATED     = calendar("2019-03-12T09:00:00Z");

  private static final Calendar         MODIFIED    = calendar("2021-06-02T08:30:00Z");

  private static final String           NODE_TYPES  = """
      <nodeTypes xmlns:nt="http://www.jcp.org/jcr/nt/1.0" xmlns:mix="http://www.jcp.org/jcr/mix/1.0"
                 xmlns:jcr="http://www.jcp.org/jcr/1.0">
        <nodeType name="exo:datetime" isMixin="true" hasOrderableChildNodes="false" primaryItemName="">
          <propertyDefinitions>
            <propertyDefinition name="exo:dateCreated" requiredType="Date" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
            <propertyDefinition name="exo:dateModified" requiredType="Date" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
          </propertyDefinitions>
        </nodeType>
        <nodeType name="exo:modify" isMixin="true" hasOrderableChildNodes="false" primaryItemName="">
          <propertyDefinitions>
            <propertyDefinition name="exo:lastModifiedDate" requiredType="Date" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
            <propertyDefinition name="exo:lastModifier" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
          </propertyDefinitions>
        </nodeType>
        <nodeType name="exo:hiddenable" isMixin="true" hasOrderableChildNodes="false" primaryItemName=""/>
        <nodeType name="exo:rss-enable" isMixin="true" hasOrderableChildNodes="false" primaryItemName="">
          <propertyDefinitions>
            <propertyDefinition name="exo:title" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
          </propertyDefinitions>
        </nodeType>
      </nodeTypes>
      """;

  private static ManageableRepository   repository;

  private static Session                systemSession;

  private static JCRDocumentFileStorage storage;

  private static Path                   file;

  /** Gives each node a test adds a name of its own: a new instance runs each test. */
  private static int                    folderCount;

  @BeforeAll
  static void setUpRepository() throws Exception {
    RepositoryService repositoryService = JcrAclTestContainer.start("/jcr-import/configuration.xml")
                                                             .getComponentInstanceOfType(RepositoryService.class);
    repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    systemSession = repository.getSystemSession(repository.getConfiguration().getDefaultWorkspaceName());
    ((ExtendedNodeTypeManager) systemSession.getWorkspace().getNodeTypeManager()).registerNodeTypes(new ByteArrayInputStream(NODE_TYPES.getBytes(StandardCharsets.UTF_8)),
                                                                                                    ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                                                                                    "text/xml");
    Node root = systemSession.getRootNode();
    // An nt:unstructured drive, as the repository's root: it takes both kinds of folder
    setPermissions(root.addNode(DRIVE.substring(1), "nt:unstructured"), Map.of("*:/platform/administrators", PermissionType.ALL));
    setPermissions(root.addNode(TRASH_HOME.substring(1), "nt:folder"), Map.of("*:/platform/administrators", PermissionType.ALL));
    systemSession.save();

    TrashStorage trashStorage = Mockito.mock(TrashStorage.class);
    Mockito.when(trashStorage.isInTrash(ArgumentMatchers.any(Node.class)))
           .thenAnswer(invocation -> ((Node) invocation.getArgument(0)).getPath().startsWith(TRASH_HOME + "/"));
    Mockito.when(trashStorage.getTrashHomeNode()).thenAnswer(invocation -> systemSession.getItem(TRASH_HOME));
    storage = Mockito.spy(new JCRDocumentFileStorage(null,
                                                     repositoryService,
                                                     null,
                                                     null,
                                                     null,
                                                     Mockito.mock(ListenerService.class),
                                                     Mockito.mock(UploadService.class),
                                                     Mockito.mock(IdentityRegistry.class),
                                                     null,
                                                     null,
                                                     null,
                                                     trashStorage));
    file = Files.createTempFile("import", ".txt");
    Files.writeString(file, "plain text content");
  }

  @AfterAll
  static void cleanUp() throws Exception {
    if (systemSession != null) {
      systemSession.refresh(false);
      for (String path : List.of(DRIVE, TRASH_HOME)) {
        if (systemSession.itemExists(path)) {
          systemSession.getItem(path).remove();
        }
      }
      systemSession.save();
      systemSession.logout();
    }
    Files.deleteIfExists(file);
  }

  @BeforeEach
  void setCaller() {
    ConversationState.setCurrent(new ConversationState(CALLER));
  }

  @AfterEach
  void resetContext() {
    Mockito.reset(storage);
    ConversationState.setCurrent(null);
    ExoContainerContext.setCurrentContainer(null);
  }

  @Test
  void theDocumentHoldsTheMetadataSentWhateverTheActionsWriteAndTheCallersStateIsBack() throws Exception {
    ConversationState callerState = ConversationState.getCurrent();
    Node folder = folder("Rapports", AUTHOR);

    String id = storage.importDocument(id(folder), "Résumé annuel.pdf", file, CREATED, MODIFIED, AUTHOR, MODIFIER);

    assertSame(callerState, ConversationState.getCurrent());
    Node document = node(id);
    assertEquals(folder.getPath(), document.getParent().getPath());
    assertEquals("Résumé annuel.pdf", document.getProperty("exo:title").getString());
    assertEquals(cleanedNodeName("Résumé annuel.pdf"), document.getName());
    assertEquals("mary", document.getProperty("exo:owner").getString());
    assertEquals("james", document.getProperty("exo:lastModifier").getString());
    assertEquals(CREATED.getTimeInMillis(), document.getProperty("exo:dateCreated").getDate().getTimeInMillis());
    assertEquals(MODIFIED.getTimeInMillis(), document.getProperty("exo:dateModified").getDate().getTimeInMillis());
    Node content = document.getNode("jcr:content");
    assertEquals(MODIFIED.getTimeInMillis(), content.getProperty("jcr:lastModified").getDate().getTimeInMillis());
    // The type of the name sent, not of the file's content
    assertEquals("application/pdf", content.getProperty("jcr:mimeType").getString());
    assertEquals("plain text content", content.getProperty("jcr:data").getString());
    // The import date, which no caller sets
    long now = System.currentTimeMillis();
    assertTrue(now - document.getProperty("jcr:created").getDate().getTimeInMillis() < 60_000);
    assertTrue(now - document.getProperty("exo:lastModifiedDate").getDate().getTimeInMillis() < 60_000);
    assertTrue(document.isNodeType("mix:versionable"));
    assertTrue(document.getVersionHistory().getAllVersions().getSize() > 1, "the first version is created");
    assertFalse(document.isNodeType("exo:hiddenable"));
  }

  @Test
  void aDateOfTheYearOneIsReadBackAsSent() throws Exception {
    Node folder = folder("Ancient", AUTHOR);
    Calendar yearOne = calendar("0001-01-01T00:00:00Z");

    String id = storage.importDocument(id(folder), "origins.pdf", file, yearOne, MODIFIED, AUTHOR, AUTHOR);

    assertEquals(yearOne.getTimeInMillis(), node(id).getProperty("exo:dateCreated").getDate().getTimeInMillis());
  }

  @Test
  void aNameIsCheckedAsARenameChecksItAndWrittenAsTheTitleSentNextToItsNodeName() throws Exception {
    for (String name : List.of("C++ guide.pdf", "100% sûr.pdf", "L'été.pdf", "a".repeat(251) + ".pdf")) {
      storage.checkImportName(name);
    }
    for (String name : List.of("notes.c++", "a".repeat(252) + ".pdf", "", "a/b.pdf")) {
      assertCode(DocumentImportError.NAME_INVALID, assertThrows(IllegalArgumentException.class, () -> storage.checkImportName(name)));
    }

    Node folder = folder("Signs", AUTHOR);
    for (String name : List.of("C++ guide.pdf", "100% sûr.pdf")) {
      Node document = node(storage.importDocument(id(folder), name, file, CREATED, MODIFIED, AUTHOR, AUTHOR));
      assertEquals(name, document.getProperty("exo:title").getString());
      assertEquals(cleanedNodeName(name), document.getName());
    }
  }

  @Test
  void aRefusalOfTheRepositoryAtTheSaveIsARefusalOfTheAuthorAndNothingIsCreated() throws Exception {
    Node folder = folder("Rights changed", AUTHOR);
    doThrow(new AccessDeniedException("denied")).when(storage).saveImportedNode(any());

    assertCode(DocumentImportError.AUTHOR_CANNOT_ADD,
               assertThrows(IllegalAccessException.class,
                            () -> storage.importDocument(id(folder), "a.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR)));

    systemSession.refresh(false);
    assertFalse(((Node) systemSession.getItem(folder.getPath())).getNodes().hasNext());
    assertSame(CALLER, ConversationState.getCurrent().getIdentity());
  }

  @Test
  void aTitleWhoseAccentedLettersDifferOnlyInCaseIsAConflictUnderAnotherNodeName() throws Exception {
    Node folder = folder("Accents", AUTHOR);
    Node existing = folder.addNode("summer-file", "nt:file");
    existing.addMixin("exo:rss-enable");
    existing.setProperty("exo:title", "Été 2020.pdf");
    Node content = existing.addNode("jcr:content", "nt:resource");
    content.setProperty("jcr:data", "summer");
    content.setProperty("jcr:mimeType", "application/pdf");
    content.setProperty("jcr:lastModified", Calendar.getInstance());
    systemSession.save();

    DocumentImportConflictException conflict = assertThrows(DocumentImportConflictException.class,
                                                            () -> storage.importDocument(id(folder),
                                                                                         "ÉTÉ 2020.PDF",
                                                                                         file,
                                                                                         CREATED,
                                                                                         MODIFIED,
                                                                                         AUTHOR,
                                                                                         AUTHOR));
    assertEquals(id(existing), conflict.getExistingId());
  }

  @Test
  void aFileIsCheckedByTheValidatorsOfTheNameSentAndItsTypeAndARefusalCreatesNothing() throws Exception {
    Node folder = folder("Checked", AUTHOR);
    UploadFileValidator validator = Mockito.mock(UploadFileValidator.class);
    Mockito.when(validator.supports("report.pdf", "application/pdf")).thenReturn(true);
    doThrow(new org.apache.commons.fileupload2.core.FileUploadException("refused")).when(validator)
                                                                                .validate(ArgumentMatchers.eq("report.pdf"),
                                                                                          ArgumentMatchers.eq("application/pdf"),
                                                                                          any());
    doReturn(List.of(validator)).when(storage).getUploadFileValidators();

    // The plain text file sent under a PDF name is judged as the PDF it claims to be
    assertCode(DocumentImportError.FILE_REFUSED,
               assertThrows(IllegalArgumentException.class,
                            () -> storage.importDocument(id(folder), "report.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR)));

    systemSession.refresh(false);
    assertFalse(((Node) systemSession.getItem(folder.getPath())).getNodes().hasNext());
    assertSame(CALLER, ConversationState.getCurrent().getIdentity());
  }

  @Test
  void aFileImportedIntoAHiddenFolderIsHiddenToo() throws Exception {
    Node folder = folder("Activity Stream Documents", AUTHOR);
    folder.addMixin("exo:hiddenable");
    systemSession.save();

    String id = storage.importDocument(id(folder), "photo.png", file, CREATED, MODIFIED, AUTHOR, AUTHOR);

    assertTrue(node(id).isNodeType("exo:hiddenable"));
  }

  @Test
  void aShortcutIsFollowedToItsFolder() throws Exception {
    Node folder = folder("Target", AUTHOR);
    Node shortcut = shortcut(folder);

    String id = storage.importDocument(id(shortcut), "report.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR);

    assertEquals(folder.getPath(), node(id).getParent().getPath());
  }

  @Test
  void aFolderOrAShortcutTargetInTheTrashIsNotFoundAndAFileIsNoFolder() throws Exception {
    Node trashed = trashedFolder();
    assertCode(DocumentImportError.FOLDER_NOT_FOUND,
               assertThrows(ObjectNotFoundException.class,
                            () -> storage.importDocument(id(trashed), "a.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR)));
    Node shortcut = shortcut(trashed);
    assertCode(DocumentImportError.FOLDER_NOT_FOUND,
               assertThrows(ObjectNotFoundException.class,
                            () -> storage.importDocument(id(shortcut), "a.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR)));
    assertCode(DocumentImportError.FOLDER_NOT_FOUND,
               assertThrows(ObjectNotFoundException.class,
                            () -> storage.importDocument("no-such-id", "a.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR)));

    String fileId = storage.importDocument(id(folder("Files", AUTHOR)), "a.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR);
    assertCode(DocumentImportError.NOT_A_FOLDER,
               assertThrows(IllegalArgumentException.class,
                            () -> storage.importDocument(fileId, "b.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR)));
  }

  @Test
  void anAuthorWhoCanReadButNotAddOrCannotReadIsRefusedAndNothingIsCreated() throws Exception {
    Node readOnly = folder("Read only", null);
    ((ExtendedNode) readOnly).setPermission("mary", new String[] { PermissionType.READ });
    systemSession.save();
    assertCode(DocumentImportError.AUTHOR_CANNOT_ADD,
               assertThrows(IllegalAccessException.class,
                            () -> storage.importDocument(id(readOnly), "a.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR)));
    Node hidden = folder("Not shared", READER);
    assertCode(DocumentImportError.AUTHOR_CANNOT_ADD,
               assertThrows(IllegalAccessException.class,
                            () -> storage.importDocument(id(hidden), "a.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR)));

    systemSession.refresh(false);
    assertFalse(readOnly.getNodes().hasNext());
    assertFalse(hidden.getNodes().hasNext());
  }

  @Test
  void aTitleUsedWhateverItsCaseIsAConflictThatNamesTheItemOnlyToAnAuthorWhoReadsIt() throws Exception {
    Node folder = folder("Dossier été", AUTHOR);
    String existing = storage.importDocument(id(folder), "L'été.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR);

    DocumentImportConflictException conflict = assertThrows(DocumentImportConflictException.class,
                                                            () -> storage.importDocument(id(folder),
                                                                                         "l'ÉTÉ.PDF",
                                                                                         file,
                                                                                         CREATED,
                                                                                         MODIFIED,
                                                                                         AUTHOR,
                                                                                         AUTHOR));
    assertEquals(DocumentImportError.NAME_EXISTS, conflict.getMessage());
    assertEquals(existing, conflict.getExistingId());
    assertEquals("L'été.pdf", conflict.getExistingTitle());

    // An item another user owns, which the author can't read
    Node other = folder.addNode("private-notes", "nt:file");
    other.addMixin("exo:rss-enable");
    other.setProperty("exo:title", "Notes.pdf");
    other.addNode("jcr:content", "nt:resource").setProperty("jcr:data", "secret");
    other.getNode("jcr:content").setProperty("jcr:mimeType", "application/pdf");
    other.getNode("jcr:content").setProperty("jcr:lastModified", Calendar.getInstance());
    setPermissions(other, Map.of("john", PermissionType.ALL));
    systemSession.save();
    conflict = assertThrows(DocumentImportConflictException.class,
                            () -> storage.importDocument(id(folder), "notes.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR));
    assertNull(conflict.getExistingId());
    assertNull(conflict.getExistingTitle());
  }

  @Test
  void aNodeNameUsedWithAnotherTitleIsAConflict() throws Exception {
    Node folder = folder("Names", AUTHOR);
    Node untitled = folder.addNode(cleanedNodeName("Résumé.pdf"), "nt:folder");
    systemSession.save();

    DocumentImportConflictException conflict = assertThrows(DocumentImportConflictException.class,
                                                            () -> storage.importDocument(id(folder),
                                                                                         "Resume.pdf",
                                                                                         file,
                                                                                         CREATED,
                                                                                         MODIFIED,
                                                                                         AUTHOR,
                                                                                         AUTHOR));
    assertEquals(id(untitled), conflict.getExistingId());
    assertEquals(untitled.getName(), conflict.getExistingTitle());
  }

  @Test
  void anImportSavedBetweenTheCheckAndTheAddOfAnotherIsAConflictInAnNtFolder() throws Exception {
    Node folder = folder("Race folder", AUTHOR);
    String concurrent = concurrentImportAfterCheck(folder);

    assertConflictWithNothingCreated(folder, concurrent);
  }

  @Test
  void anImportSavedBetweenTheCheckAndTheAddOfAnotherIsAConflictInAnNtUnstructuredFolder() throws Exception {
    Node folder = ((Node) systemSession.getItem(DRIVE)).addNode("unstructured" + folderCount++, "nt:unstructured");
    setPermissions(folder, permissions(AUTHOR));
    systemSession.save();
    String concurrent = concurrentImportAfterCheck(folder);

    assertConflictWithNothingCreated(folder, concurrent);
  }

  @Test
  void anImportSavedBetweenTheAddAndTheSaveOfAnotherIsRefusedByTheUniqueIndexAsAConflict() throws Exception {
    Node folder = folder("Race save", AUTHOR);
    AtomicBoolean done = new AtomicBoolean();
    String[] concurrent = new String[1];
    doAnswer(invocation -> {
      if (done.compareAndSet(false, true)) {
        concurrent[0] = addConcurrentFile(folder, "Resume.pdf");
      }
      return invocation.callRealMethod();
    }).when(storage).saveImportedNode(any());

    assertThrows(DocumentImportConflictException.class,
                 () -> storage.importDocument(id(folder), "Résumé.pdf", file, CREATED, MODIFIED, AUTHOR, AUTHOR));

    assertConflictWithNothingCreated(folder, concurrent[0]);
  }

  @Test
  void theRepositoryHoldsTheUniqueIndexOfAParentAndAName() throws Exception {
    try (Connection connection = DriverManager.getConnection("jdbc:hsqldb:mem:jcr-acl", "sa", "");
         ResultSet indexes = connection.getMetaData().getIndexInfo(null, null, "JCR_SITEM", true, false)) {
      boolean found = false;
      while (indexes.next()) {
        found |= String.valueOf(indexes.getString("INDEX_NAME")).startsWith("JCR_IDX_SITEM_PARENT");
      }
      assertTrue(found, "the unique index of a parent and a name");
    }
  }

  @Test
  void aNameWhoseNodeNameDecodesToASignAJcrNameCantHoldOrOutgrowsTheItemTableIsRefused() throws Exception {
    String fitting = "ab" + "%".repeat(168) + ".pdf";
    String tooLong = "abc" + "%".repeat(168) + ".pdf";
    String longChinese = "报".repeat(140) + ".pdf";
    assertEquals(510, cleanedNodeName(fitting).length());
    assertEquals(511, cleanedNodeName(tooLong).length());
    assertTrue(cleanedNodeName(longChinese).length() > 510);
    storage.checkImportName(fitting);
    // A pair of surrogates is one character
    storage.checkImportName("\ud83d\udcc4 report.pdf");
    for (String name : List.of("2024／01 report.pdf",
                               "．．／report.pdf",
                               "．．／public／report.pdf",
                               "报告：2020.pdf",
                               "报告［1］.pdf",
                               "a｜b.pdf",
                               "a＊b.pdf",
                               "．",
                               "．．",
                               "a\fb.pdf",
                               "r\udce9sum\u00e9.pdf",
                               "\ud83d.pdf",
                               tooLong,
                               longChinese)) {
      assertCode(DocumentImportError.NAME_INVALID,
                 assertThrows(IllegalArgumentException.class, () -> storage.checkImportName(name), name));
    }

    Node folder = folder("Long names", AUTHOR);
    Node document = node(storage.importDocument(id(folder), fitting, file, CREATED, MODIFIED, AUTHOR, AUTHOR));
    assertEquals(cleanedNodeName(fitting), document.getName());
    assertEquals(folder.getPath(), document.getParent().getPath());
  }

  @Test
  void aNodeNameThatIsARelativePathIsRefusedAndNothingIsCreatedOutsideTheFolder() throws Exception {
    Node parent = folder("Parent", AUTHOR);
    Node folder = parent.addNode("requested", "nt:folder");
    setPermissions(folder, permissions(AUTHOR));
    Node year = folder.addNode("2024", "nt:folder");
    setPermissions(year, permissions(AUTHOR));
    systemSession.save();

    for (String name : List.of("2024／01 report.pdf", "．．／report.pdf")) {
      assertTrue(cleanedNodeName(name).contains("/"), name);
      assertCode(DocumentImportError.NAME_INVALID,
                 assertThrows(IllegalArgumentException.class,
                              () -> storage.importDocument(id(folder), name, file, CREATED, MODIFIED, AUTHOR, AUTHOR),
                              name));
    }

    systemSession.refresh(false);
    assertEquals(List.of(folder.getPath()), childPaths(parent));
    assertEquals(List.of(year.getPath()), childPaths(folder));
    assertEquals(List.of(), childPaths(year));
    assertSame(CALLER, ConversationState.getCurrent().getIdentity());
  }

  @Test
  void theTrashsOwnFolderIsAMissingFolderEvenForAnAdministratorAuthor() throws Exception {
    Node trash = (Node) systemSession.getItem(TRASH_HOME);
    Node shortcut = shortcut(trash);

    for (String folderId : List.of(id(trash), id(shortcut))) {
      assertCode(DocumentImportError.FOLDER_NOT_FOUND,
                 assertThrows(ObjectNotFoundException.class,
                              () -> storage.importDocument(folderId, "binned.pdf", file, CREATED, MODIFIED, CALLER, CALLER)));
    }

    systemSession.refresh(false);
    assertFalse(((Node) systemSession.getItem(TRASH_HOME)).hasNode(cleanedNodeName("binned.pdf")));
  }

  @Test
  void anIdenticalTitleIsAConflictForTheLettersTheRepositoryLowersApart() throws Exception {
    Node folder = folder("Exact titles", AUTHOR);
    Map<String, String> existing = new HashMap<>();
    int index = 0;
    for (String title : List.of("10 µF.pdf", "10 Ÿ.pdf", "İstanbul.pdf", "ΟΔΟΣ 1.pdf", "Report 1.pdf")) {
      existing.put(title, addTitledFile(folder, "titled-" + index++, title));
    }

    for (Map.Entry<String, String> entry : existing.entrySet()) {
      DocumentImportConflictException conflict =
                                               assertThrows(DocumentImportConflictException.class,
                                                            () -> storage.importDocument(id(folder),
                                                                                         entry.getKey(),
                                                                                         file,
                                                                                         CREATED,
                                                                                         MODIFIED,
                                                                                         AUTHOR,
                                                                                         AUTHOR),
                                                            entry.getKey());
      assertEquals(entry.getValue(), conflict.getExistingId(), entry.getKey());
    }
    DocumentImportConflictException conflict = assertThrows(DocumentImportConflictException.class,
                                                            () -> storage.importDocument(id(folder),
                                                                                         "REPORT 1.PDF",
                                                                                         file,
                                                                                         CREATED,
                                                                                         MODIFIED,
                                                                                         AUTHOR,
                                                                                         AUTHOR));
    assertEquals(existing.get("Report 1.pdf"), conflict.getExistingId());
  }

  private String concurrentImportAfterCheck(Node folder) throws Exception {
    AtomicBoolean done = new AtomicBoolean();
    String[] concurrent = new String[1];
    doAnswer(invocation -> {
      Object result = invocation.callRealMethod();
      if (done.compareAndSet(false, true)) {
        concurrent[0] = addConcurrentFile(folder, "Resume.pdf");
      }
      return result;
    }).when(storage).findImportConflict(anyString(), anyString(), anyString());

    DocumentImportConflictException conflict = assertThrows(DocumentImportConflictException.class,
                                                            () -> storage.importDocument(id(folder),
                                                                                         "Résumé.pdf",
                                                                                         file,
                                                                                         CREATED,
                                                                                         MODIFIED,
                                                                                         AUTHOR,
                                                                                         AUTHOR));
    assertEquals(concurrent[0], conflict.getExistingId());
    return concurrent[0];
  }

  private void assertConflictWithNothingCreated(Node folder, String concurrent) throws Exception {
    systemSession.refresh(false);
    List<String> children = new java.util.ArrayList<>();
    for (javax.jcr.NodeIterator nodes = ((Node) systemSession.getItem(folder.getPath())).getNodes(); nodes.hasNext();) {
      children.add(((NodeImpl) nodes.nextNode()).getIdentifier());
    }
    assertEquals(List.of(concurrent), children);
    assertSame(CALLER, ConversationState.getCurrent().getIdentity());
  }

  /** A file of that title under a node name of its own, as WebDAV can add one. */
  private static String addTitledFile(Node folder, String nodeName, String title) throws Exception {
    Node titled = folder.addNode(nodeName, "nt:file");
    titled.addMixin("exo:rss-enable");
    titled.setProperty("exo:title", title);
    Node content = titled.addNode("jcr:content", "nt:resource");
    content.setProperty("jcr:data", "titled");
    content.setProperty("jcr:mimeType", "application/pdf");
    content.setProperty("jcr:lastModified", Calendar.getInstance());
    systemSession.save();
    return ((NodeImpl) titled).getIdentifier();
  }

  private static List<String> childPaths(Node node) throws Exception {
    List<String> paths = new java.util.ArrayList<>();
    for (javax.jcr.NodeIterator nodes = ((Node) systemSession.getItem(node.getPath())).getNodes(); nodes.hasNext();) {
      paths.add(nodes.nextNode().getPath());
    }
    return paths;
  }

  /** Another import of the same node name, saved in a session of its own. */
  private static String addConcurrentFile(Node folder, String title) throws Exception {
    Session other = repository.getSystemSession(repository.getConfiguration().getDefaultWorkspaceName());
    try {
      Node parent = (Node) other.getItem(folder.getPath());
      Node concurrent = parent.addNode(cleanedNodeName(title), "nt:file");
      concurrent.addMixin("exo:rss-enable");
      concurrent.setProperty("exo:title", title);
      Node content = concurrent.addNode("jcr:content", "nt:resource");
      content.setProperty("jcr:data", "concurrent");
      content.setProperty("jcr:mimeType", "application/pdf");
      content.setProperty("jcr:lastModified", Calendar.getInstance());
      other.save();
      return ((NodeImpl) concurrent).getIdentifier();
    } finally {
      other.logout();
    }
  }

  private Node folder(String name, Identity user) throws Exception {
    Node folder = ((Node) systemSession.getItem(DRIVE)).addNode(name.toLowerCase() + folderCount++, "nt:folder");
    setPermissions(folder, user == null ? Map.of("*:/platform/administrators", PermissionType.ALL) : permissions(user));
    systemSession.save();
    return folder;
  }

  private Node trashedFolder() throws Exception {
    Node folder = ((Node) systemSession.getItem(TRASH_HOME)).addNode("trashed" + folderCount++, "nt:folder");
    setPermissions(folder, permissions(AUTHOR));
    systemSession.save();
    return folder;
  }

  private Node shortcut(Node target) throws Exception {
    Node shortcut = ((Node) systemSession.getItem(DRIVE)).addNode("shortcut" + folderCount++, "exo:symlink");
    shortcut.setProperty("exo:workspace", systemSession.getWorkspace().getName());
    shortcut.setProperty("exo:uuid", id(target));
    setPermissions(shortcut, permissions(AUTHOR));
    systemSession.save();
    return shortcut;
  }

  private static Map<String, String[]> permissions(Identity user) {
    Map<String, String[]> permissions = new HashMap<>();
    permissions.put("*:/platform/administrators", PermissionType.ALL);
    permissions.put(user.getUserId(), PermissionType.ALL);
    return permissions;
  }

  private static void setPermissions(Node node, Map<String, String[]> permissions) throws Exception {
    if (!node.isNodeType("exo:privilegeable")) {
      node.addMixin("exo:privilegeable");
    }
    ((ExtendedNode) node).setPermissions(permissions);
  }

  private static Node node(String id) throws Exception {
    systemSession.refresh(false);
    return ((org.exoplatform.services.jcr.core.ExtendedSession) systemSession).getNodeByIdentifier(id);
  }

  private static String id(Node node) throws Exception {
    return ((NodeImpl) node).getIdentifier();
  }

  /** The node name the storage computes from a title, by the helper a rename uses. */
  private static String cleanedNodeName(String title) throws Exception {
    Method method = JCRDocumentFileStorage.class.getDeclaredMethod("cleanedNodeName", String.class, String.class);
    method.setAccessible(true);
    return (String) method.invoke(storage, title, "nt:file");
  }

  private static void assertCode(String code, Exception refusal) {
    assertEquals(code, refusal.getMessage());
  }

  private static Calendar calendar(String date) {
    Calendar calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
    calendar.setTimeInMillis(Instant.parse(date).toEpochMilli());
    return calendar;
  }

}
