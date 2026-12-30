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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Session;

import org.apache.commons.chain.Context;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.container.ExoContainer;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ObjectParameter;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.access.PermissionType;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.command.action.Action;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.jcr.impl.ext.action.ActionConfiguration;
import org.exoplatform.services.jcr.impl.ext.action.AddActionsPlugin;
import org.exoplatform.services.jcr.impl.ext.action.SessionActionCatalog;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.upload.UploadService;

/**
 * The node name a rename, a creation from a template and a copy compute, on a
 * real repository: it holds no character a JCR name can't hold, each being
 * {@code _}, and this rule doesn't change the title. A rename or a creation
 * from a template accepts neither . nor .., nor a title that leaves the node
 * name empty.
 */
class DocumentNodeNameContainerTest {

  private static final String           DRIVE       = "/nodeNameDrive";

  private static final String           TRASH_HOME  = "/nodeNameTrash";

  private static final Identity         AUTHOR      = new Identity("mary");

  /**
   * A file type that declares the title. A node created from a template or
   * copied takes its source's type, so the title is written without the
   * product's actions.
   */
  private static final String           TITLED_FILE = """
      <nodeTypes xmlns:nt="http://www.jcp.org/jcr/nt/1.0" xmlns:mix="http://www.jcp.org/jcr/mix/1.0"
                 xmlns:jcr="http://www.jcp.org/jcr/1.0">
        <nodeType name="exo:titledFile" isMixin="false" hasOrderableChildNodes="false" primaryItemName="jcr:content">
          <supertypes><supertype>nt:file</supertype></supertypes>
          <propertyDefinitions>
            <propertyDefinition name="exo:title" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
          </propertyDefinitions>
        </nodeType>
      </nodeTypes>
      """;

  private static Session                systemSession;

  private static JCRDocumentFileStorage storage;

  /** Gives each node a test adds a name of its own. */
  private static int                    nodeCount;

  @BeforeAll
  static void setUpRepository() throws Exception {
    ExoContainer container = JcrAclTestContainer.start("/jcr-import/configuration.xml");
    declareFolderTitles(container.getComponentInstanceOfType(SessionActionCatalog.class));
    RepositoryService repositoryService = container.getComponentInstanceOfType(RepositoryService.class);
    ManageableRepository repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    systemSession = repository.getSystemSession(repository.getConfiguration().getDefaultWorkspaceName());
    for (String nodeTypes : List.of(DocumentImportStorageContainerTest.NODE_TYPES, TITLED_FILE)) {
      ((ExtendedNodeTypeManager) systemSession.getWorkspace()
                                              .getNodeTypeManager()).registerNodeTypes(new ByteArrayInputStream(nodeTypes.getBytes(StandardCharsets.UTF_8)),
                                                                                       ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                                                                       "text/xml");
    }
    Node root = systemSession.getRootNode();
    setPermissions(root.addNode(DRIVE.substring(1), "nt:unstructured"), Map.of("*:/platform/administrators", PermissionType.ALL));
    setPermissions(root.addNode(TRASH_HOME.substring(1), "nt:folder"), Map.of("*:/platform/administrators", PermissionType.ALL));
    systemSession.save();

    TrashStorage trashStorage = Mockito.mock(TrashStorage.class);
    Mockito.when(trashStorage.isInTrash(ArgumentMatchers.any(Node.class)))
           .thenAnswer(invocation -> ((Node) invocation.getArgument(0)).getPath().startsWith(TRASH_HOME + "/"));
    Mockito.when(trashStorage.getTrashHomeNode()).thenAnswer(invocation -> systemSession.getItem(TRASH_HOME));
    storage = new JCRDocumentFileStorage(null,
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
                                         trashStorage);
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
  }

  @BeforeEach
  void setCaller() {
    ConversationState.setCurrent(new ConversationState(AUTHOR));
  }

  @AfterEach
  void resetContext() {
    ConversationState.setCurrent(null);
    ExoContainerContext.setCurrentContainer(null);
  }

  @Test
  void aRenamedNodeNameHoldsNoCharacterAJcrNameCantHoldAndTheTitleKeepsThem() throws Exception {
    // Full-width signs, as a Chinese or Japanese keyboard types them
    Map<String, List<String>> names = Map.of("报告：2020.pdf", List.of("bao gao_2020.pdf", "bao gao_2020_pdf"),
                                             "2024／01 report.pdf", List.of("2024_01 report.pdf", "2024_01 report_pdf"));
    for (Map.Entry<String, List<String>> expected : names.entrySet()) {
      String title = expected.getKey();

      Node parent = folder();
      String fileId = file(parent, "original.pdf", "original.pdf");
      storage.renameDocument(0, fileId, title, AUTHOR);
      assertNode(node(fileId), parent, expected.getValue().get(0), title);

      Node folderParent = folder();
      String folderId = id(subFolder(folderParent, "original"));
      storage.renameDocument(0, folderId, title, AUTHOR);
      assertNode(node(folderId), folderParent, expected.getValue().get(1), title);
    }
  }

  @Test
  void anExtensionTakenFromTheOldTitleHasEachSuchCharacterReplaced() throws Exception {
    for (char illegal : "/:[]*|\t\r\n\f".toCharArray()) {
      String extension = ".a" + illegal + "b";
      Node parent = folder();
      // A node name with no dot: the extension is read from the title
      String fileId = file(parent, "report", "report" + extension);

      storage.renameDocument(0, fileId, "Summary", AUTHOR);

      assertNode(node(fileId), parent, "summary.a_b", "Summary" + extension);
    }
  }

  @Test
  void aNodeCreatedFromATemplateHasANameThatHoldsNoCharacterAJcrNameCantHold() throws Exception {
    String templateId = template("template.docx");
    Map<String, String> names = Map.of("报告：2020.pdf", "bao gao_2020.pdf", "2024／01 report.pdf", "2024_01 report.pdf");

    for (Map.Entry<String, String> expected : names.entrySet()) {
      Node parent = folder();

      storage.createDocumentFromTemplateDocument(0, templateId, id(parent), expected.getKey(), AUTHOR);

      List<Node> children = children(parent);
      assertEquals(1, children.size(), expected.getKey());
      assertNode(children.get(0), parent, expected.getValue(), expected.getKey());
    }
  }

  @Test
  void aNodeNameOfOneOrTwoDotsIsRefusedAsAnInvalidTitle() throws Exception {
    String templateId = template("template");
    for (String title : List.of("．", "．．")) {
      Node parent = folder();
      String fileId = file(parent, "original.pdf", "original.pdf");
      Node child = subFolder(parent, "original");
      String folderId = id(child);

      for (String itemId : List.of(fileId, folderId)) {
        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                        () -> storage.renameDocument(0, itemId, title, AUTHOR),
                                                        title);
        assertEquals("document title is not valid", refusal.getMessage());
      }
      IllegalArgumentException refusal =
                                       assertThrows(IllegalArgumentException.class,
                                                    () -> storage.createDocumentFromTemplateDocument(0,
                                                                                                     templateId,
                                                                                                     id(parent),
                                                                                                     title,
                                                                                                     AUTHOR),
                                                    title);
      assertEquals("title_is_not_valid", refusal.getMessage());

      assertNode(node(fileId), parent, "original.pdf", "original.pdf");
      assertNode(node(folderId), parent, "original", "original");
      assertEquals(2, children(parent).size());
    }
  }

  @Test
  void aFolderRenamedToAPlusAloneIsRefused() throws Exception {
    Node parent = folder();
    String folderId = id(subFolder(parent, "original"));

    IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                    () -> storage.renameDocument(0, folderId, "+", AUTHOR));

    assertEquals("document title is not valid", refusal.getMessage());
    assertNode(node(folderId), parent, "original", "original");
  }

  @Test
  void aPlusAloneIsRefusedAsTheNameOfADocumentFromATemplateWithNoExtension() throws Exception {
    String templateId = template("template");
    Node parent = folder();

    IllegalArgumentException refusal =
                                     assertThrows(IllegalArgumentException.class,
                                                  () -> storage.createDocumentFromTemplateDocument(0,
                                                                                                   templateId,
                                                                                                   id(parent),
                                                                                                   "+",
                                                                                                   AUTHOR));

    assertEquals("title_is_not_valid", refusal.getMessage());
    assertEquals(0, children(parent).size());
  }

  @Test
  void aTitleWithASpaceAtAnEndIsAcceptedAndItsNodeNameHasNone() throws Exception {
    Map<String, List<String>> names = Map.of("Report ", List.of("report.pdf", "report", "Report .pdf"),
                                             " Report.pdf", List.of("report.pdf", "report_pdf", " Report.pdf"),
                                             "Report.pdf ", List.of("report.pdf", "report_pdf", "Report.pdf "));
    for (Map.Entry<String, List<String>> expected : names.entrySet()) {
      String title = expected.getKey();

      Node parent = folder();
      String fileId = file(parent, "original.pdf", "original.pdf");
      storage.renameDocument(0, fileId, title, AUTHOR);
      assertNode(node(fileId), parent, expected.getValue().get(0), expected.getValue().get(2));

      Node folderParent = folder();
      String folderId = id(subFolder(folderParent, "original"));
      storage.renameDocument(0, folderId, title, AUTHOR);
      assertNode(node(folderId), folderParent, expected.getValue().get(1), title);
    }
  }

  /**
   * A + of a title becomes a space of the node name, and so does a full-width
   * space
   */
  @Test
  void aTitleWithSuchASignAtAnEndIsAcceptedAndItsNodeNameHasNoSpaceThere() throws Exception {
    String templateId = template("template.docx");
    // the title, then the node name of a file, of a folder, of a file made from a template
    List<List<String>> names = List.of(List.of("C++", "c  .pdf", "c", "c  .docx"),
                                       List.of("Notes.c++", "notes.c", "notes_c", "notes.c"),
                                       List.of("+plan", "plan.pdf", "plan", "plan.docx"),
                                       List.of("\u3000Report.pdf", "report.pdf", "report_pdf", "report.pdf"));
    for (List<String> expected : names) {
      String title = expected.get(0);

      Node parent = folder();
      String fileId = file(parent, "original.pdf", "original.pdf");
      storage.renameDocument(0, fileId, title, AUTHOR);
      assertEquals(expected.get(1), node(fileId).getName(), title);

      Node folderParent = folder();
      String folderId = id(subFolder(folderParent, "original"));
      storage.renameDocument(0, folderId, title, AUTHOR);
      assertNode(node(folderId), folderParent, expected.get(2), title);

      Node templateParent = folder();
      storage.createDocumentFromTemplateDocument(0, templateId, id(templateParent), title, AUTHOR);
      assertEquals(expected.get(3), children(templateParent).get(0).getName(), title);
    }
  }

  @Test
  void aFileTitleThatDiffersByASpaceAtAnEndIsANameAlreadyTaken() throws Exception {
    Node parent = folder();
    file(parent, "report.pdf", "Report.pdf");
    String fileId = file(parent, "original.pdf", "original.pdf");

    assertThrows(ObjectAlreadyExistsException.class, () -> storage.renameDocument(0, fileId, "Report.pdf ", AUTHOR));

    assertNode(node(fileId), parent, "original.pdf", "original.pdf");
  }

  @Test
  void aFolderCopiedElsewhereHasNoSpaceAtAnEndAndIsNeverLeftEmptyNorNamedByDotsAlone() throws Exception {
    for (Map.Entry<String, String> expected : Map.of("c++", "c", "%2e", "_", "+", "_").entrySet()) {
      Node top = folder();
      Node copied = subFolder(subFolder(top, "source"), expected.getKey());

      Node copy = copy(id(copied), subFolder(top, "destination"), false, "");

      assertEquals(expected.getValue(), copy.getName(), expected.getKey());
    }
  }

  @Test
  void aTitleOfSpacesAloneIsRefused() throws Exception {
    Node parent = folder();
    String fileId = file(parent, "original.pdf", "original.pdf");

    assertThrows(IllegalArgumentException.class, () -> storage.renameDocument(0, fileId, "   ", AUTHOR));

    assertNode(node(fileId), parent, "original.pdf", "original.pdf");
  }

  @Test
  void anOrdinaryTitleKeepsItsNodeName() throws Exception {
    Map<String, List<String>> names = Map.ofEntries(ordinary("Report.pdf", "report.pdf", "report_pdf"),
                                                    ordinary("Quarterly Report 2024.docx",
                                                             "quarterly report 2024.docx",
                                                             "quarterly report 2024_docx"),
                                                    ordinary("Résumé annuel.pdf", "resume annuel.pdf", "resume annuel_pdf"),
                                                    ordinary("Été à Noël.docx", "ete a noel.docx", "ete a noel_docx"),
                                                    ordinary("Über Straße.odt", "uber straße.odt", "uber straße_odt"),
                                                    ordinary("Документ.pdf", "dokument.pdf", "dokument_pdf"),
                                                    ordinary("报告.pdf", "bao gao.pdf", "bao gao_pdf"),
                                                    ordinary("C++ guide.pdf", "c   guide.pdf", "c   guide_pdf"),
                                                    ordinary("a+b.txt", "a b.txt", "a b_txt"),
                                                    ordinary("100% sûr.pdf", "100%25 sur.pdf", "100%25 sur_pdf"),
                                                    ordinary("50%25 off.doc", "50%2525 off.doc", "50%2525 off_doc"),
                                                    ordinary("x%2Fy.pdf", "x%252fy.pdf", "x%252fy_pdf"),
                                                    ordinary("L'été.pdf", "l_ete.pdf", "l_ete_pdf"),
                                                    ordinary("file.tar.gz", "file_tar.gz", "file_tar_gz"),
                                                    ordinary("Meeting Notes", "meeting notes", "meeting notes"),
                                                    ordinary("dot.ted.name.v2.final.xlsx",
                                                             "dot_ted_name_v2_final.xlsx",
                                                             "dot_ted_name_v2_final_xlsx"),
                                                    ordinary("q&a #1 $5.pdf", "q_a _1 _5.pdf", "q_a _1 _5_pdf"),
                                                    ordinary("semi;colon {y} (z).pdf",
                                                             "semi_colon {y} (z).pdf",
                                                             "semi_colon {y} (z)_pdf"),
                                                    ordinary("Rapport n°5 – final.docx",
                                                             "rapport n°5 – final.docx",
                                                             "rapport n°5 – final_docx"),
                                                    ordinary("Ça coûte 3€.txt", "ca coute 3€.txt", "ca coute 3€_txt"),
                                                    ordinary("Plan B = A!.pptx", "plan b = a!.pptx", "plan b = a!_pptx"),
                                                    ordinary("2024-12-24 10h30, v1.csv",
                                                             "2024-12-24 10h30, v1.csv",
                                                             "2024-12-24 10h30, v1_csv"),
                                                    ordinary("a".repeat(200) + ".pdf",
                                                             "a".repeat(200) + ".pdf",
                                                             "a".repeat(200) + "_pdf"));

    for (Map.Entry<String, List<String>> expected : names.entrySet()) {
      assertEquals(expected.getValue().get(0), cleanedNodeName(expected.getKey(), "nt:file"), expected.getKey());
      assertEquals(expected.getValue().get(1), cleanedNodeName(expected.getKey(), "nt:folder"), expected.getKey());
    }
  }

  @Test
  void aCopyHasANameThatHoldsNoCharacterAJcrNameCantHold() throws Exception {
    // Stored names that hold a percent-escape
    Map<String, List<String>> names = Map.of("a%2fb.pdf", List.of("a_b (1).pdf", "a_b.pdf", "T (1)", "T"),
                                             "a%3ab.pdf", List.of("a_b (1).pdf", "a_b.pdf", "T (1)", "T"));
    for (Map.Entry<String, List<String>> expected : names.entrySet()) {
      assertCopies(expected.getKey(), "T", expected.getValue());
    }
  }

  @Test
  void anOrdinaryCopyKeepsItsName() throws Exception {
    // The last name holds a % that starts no escape
    Map<String, List<String>> names = Map.of("report.pdf", List.of("report (1).pdf", "report.pdf"),
                                             "été a b.pdf", List.of("été a b (1).pdf", "été a b.pdf"),
                                             "100%.pdf", List.of("100% (1).pdf", "100%.pdf"));
    for (Map.Entry<String, List<String>> expected : names.entrySet()) {
      String name = expected.getKey();
      String indexedTitle = expected.getValue().get(0);
      assertCopies(name, name, List.of(indexedTitle, name, indexedTitle, name));
    }
  }

  @Test
  void aCopiedFolderAndItsContentHaveSuchNames() throws Exception {
    Map<String, List<String>> names = Map.of("x%2fy", List.of("x_y (1)", "x_y", "x%2fy (1)", "x%2fy", "c%3ad.pdf", "c_d.pdf"),
                                             "notes", List.of("notes (1)", "notes", "notes (1)", "notes", "c d.pdf", "c d.pdf"));
    for (Map.Entry<String, List<String>> expected : names.entrySet()) {
      for (boolean inPlace : List.of(true, false)) {
        Node top = folder();
        Node source = subFolder(top, "source");
        Node copied = subFolder(source, expected.getKey());
        titledFile(copied, expected.getValue().get(4), "T");
        Node destination = inPlace ? source : subFolder(top, "destination");

        Node copy = copy(id(copied), destination, inPlace, "");

        assertNode(copy,
                   destination,
                   expected.getValue().get(inPlace ? 0 : 1),
                   expected.getValue().get(inPlace ? 2 : 3));
        assertNode(children(copy).get(0), copy, expected.getValue().get(5), "T");
      }
    }
  }

  @Test
  void aCopyPrefixHasSuchCharactersReplacedInTheNameOnly() throws Exception {
    Map<String, String> names = Map.of("a/b", "a_b report.pdf", "[x", "_x report.pdf", "a:b", "a_b report.pdf");
    for (Map.Entry<String, String> expected : names.entrySet()) {
      Node source = subFolder(folder(), "source");
      String fileId = titledFile(source, "report.pdf", "report.pdf");

      Node copy = copy(fileId, source, true, expected.getKey());

      assertNode(copy, source, expected.getValue(), expected.getKey() + " report.pdf");
    }
  }

  @Test
  void aPrefixedCopyOfAStoredNameWithAColonHasSuchACharacterReplaced() throws Exception {
    Node source = subFolder(folder(), "source");
    String fileId = titledFile(source, "exo:report.pdf", "T");
    String folderId = id(subFolder(source, "exo:report"));

    Node fileCopy = copy(fileId, source, true, "Copy of");
    Node folderCopy = copy(folderId, source, true, "Copy of");

    assertNode(fileCopy, source, "copy of exo_report.pdf", "Copy of T");
    assertNode(folderCopy, source, "copy of exo_report", "Copy of exo:report");
  }

  /**
   * Copies a file into its own folder and into another one, and checks the
   * copy's name and title.
   *
   * @param name the node name of the copied file
   * @param title its title
   * @param expected the name in place and in another folder, then the title in
   *          place and in another folder
   * @throws Exception if the repository fails
   */
  private static void assertCopies(String name, String title, List<String> expected) throws Exception {
    for (boolean inPlace : List.of(true, false)) {
      Node top = folder();
      Node source = subFolder(top, "source");
      Node destination = inPlace ? source : subFolder(top, "destination");
      String fileId = titledFile(source, name, title);

      Node copy = copy(fileId, destination, inPlace, "");

      assertNode(copy, destination, expected.get(inPlace ? 0 : 1), expected.get(inPlace ? 2 : 3));
    }
  }

  private static Node copy(String id, Node destination, boolean inPlace, String prefix) throws Exception {
    List<String> before = new ArrayList<>();
    for (Node child : children(destination)) {
      before.add(child.getName());
    }
    if (inPlace) {
      storage.duplicateDocument(0, id, prefix, AUTHOR);
    } else {
      storage.copyDocument(id, id(destination), AUTHOR);
    }
    List<Node> added = new ArrayList<>();
    for (Node child : children(destination)) {
      if (!before.contains(child.getName())) {
        added.add(child);
      }
    }
    assertEquals(1, added.size(), "one copy");
    return added.get(0);
  }

  /**
   * Adds the mixin declaring exo:title to each new folder, which the product's
   * repository does: a copied folder is written with its title.
   */
  private static void declareFolderTitles(SessionActionCatalog catalog) {
    ActionConfiguration action = new ActionConfiguration();
    action.setEventTypes("addNode");
    action.setNodeTypes("nt:folder");
    action.setWorkspace("collaboration");
    action.setAction(new FolderTitle());
    AddActionsPlugin.ActionsConfig actions = new AddActionsPlugin.ActionsConfig();
    actions.setActions(new ArrayList<>(List.of(action)));
    ObjectParameter parameter = new ObjectParameter();
    parameter.setName("actions");
    parameter.setObject(actions);
    InitParams params = new InitParams();
    params.addParameter(parameter);
    catalog.addPlugin(new AddActionsPlugin(params));
  }

  /** Gives a new folder the mixin that declares exo:title. */
  public static class FolderTitle implements Action {
    @Override
    public boolean execute(Context context) throws Exception {
      Node node = (Node) context.get("currentItem");
      if (node.canAddMixin("exo:rss-enable")) {
        node.addMixin("exo:rss-enable");
      }
      return false;
    }
  }

  private static Map.Entry<String, List<String>> ordinary(String title, String fileName, String folderName) {
    return Map.entry(title, List.of(fileName, folderName));
  }

  private static void assertNode(Node node, Node parent, String name, String title) throws Exception {
    assertEquals(parent.getPath(), node.getParent().getPath(), title);
    assertEquals(name, node.getName(), title);
    assertEquals(title, node.getProperty("exo:title").getString(), title);
  }

  private static String cleanedNodeName(String title, String nodeType) throws Exception {
    Method method = JCRDocumentFileStorage.class.getDeclaredMethod("cleanedNodeName", String.class, String.class);
    method.setAccessible(true);
    return (String) method.invoke(storage, title, nodeType);
  }

  private static Node folder() throws Exception {
    Node folder = ((Node) systemSession.getItem(DRIVE)).addNode("folder" + nodeCount++, "nt:folder");
    setPermissions(folder, Map.of("*:/platform/administrators", PermissionType.ALL, AUTHOR.getUserId(), PermissionType.ALL));
    systemSession.save();
    return folder;
  }

  private static Node subFolder(Node parent, String name) throws Exception {
    Node folder = parent.addNode(name, "nt:folder");
    if (folder.canAddMixin("exo:rss-enable")) {
      folder.addMixin("exo:rss-enable");
    }
    folder.setProperty("exo:title", name);
    systemSession.save();
    return folder;
  }

  private static String file(Node parent, String name, String title) throws Exception {
    Node file = parent.addNode(name, "nt:file");
    file.addMixin("exo:rss-enable");
    file.setProperty("exo:title", title);
    Node content = file.addNode("jcr:content", "nt:resource");
    content.setProperty("jcr:data", "content");
    content.setProperty("jcr:mimeType", "application/pdf");
    content.setProperty("jcr:lastModified", Calendar.getInstance());
    systemSession.save();
    return id(file);
  }

  private static String template(String name) throws Exception {
    return titledFile(folder(), name, name);
  }

  private static String titledFile(Node parent, String name, String title) throws Exception {
    Node file = parent.addNode(name, "exo:titledFile");
    file.setProperty("exo:title", title);
    Node content = file.addNode("jcr:content", "nt:resource");
    content.setProperty("jcr:data", "content");
    content.setProperty("jcr:mimeType", "application/pdf");
    content.setProperty("jcr:lastModified", Calendar.getInstance());
    systemSession.save();
    return id(file);
  }

  private static List<Node> children(Node parent) throws Exception {
    systemSession.refresh(false);
    List<Node> children = new ArrayList<>();
    for (NodeIterator nodes = ((Node) systemSession.getItem(parent.getPath())).getNodes(); nodes.hasNext();) {
      children.add(nodes.nextNode());
    }
    return children;
  }

  private static void setPermissions(Node node, Map<String, String[]> permissions) throws Exception {
    node.addMixin("exo:privilegeable");
    ((ExtendedNode) node).setPermissions(permissions);
  }

  private static Node node(String id) throws Exception {
    systemSession.refresh(false);
    return ((ExtendedSession) systemSession).getNodeByIdentifier(id);
  }

  private static String id(Node node) throws Exception {
    return ((NodeImpl) node).getIdentifier();
  }

}
