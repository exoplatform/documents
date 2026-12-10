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
package org.exoplatform.documents.storage.jcr.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.commons.search.es.client.ElasticSearchingClient;
import org.exoplatform.container.configuration.ConfigurationManager;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.PropertiesParam;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.model.DocumentFolderFilter;
import org.exoplatform.documents.model.DocumentNodeFilter;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.manager.IdentityManager;

import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * Sends the requests {@link DocumentSearchServiceConnector} builds, through
 * the real {@code documents-search-query.json}, to a real Elasticsearch whose
 * index carries the platform's analyzers ({@code es-default-index-settings.json},
 * commons) and the fields of the files' mapping that the request reads
 * ({@code FileindexingConnector#getMapping}, ecms). A search value stays a
 * value: every search below is answered by the engine with the documents that
 * hold the value as given, and a request the engine refuses fails the test
 * with its answer, where the connector, given the engine's error document by
 * its client, would return an empty result.
 * <p>
 * Run with {@code -Prun-its} ({@link AbstractElasticsearchIT}). Each test
 * indexes its own documents under a folder of its own, and searches that
 * folder.
 */
public class DocumentSearchServiceConnectorIT extends AbstractElasticsearchIT {

  private static final String                    INDEX                = "it_documents_"
      + UUID.randomUUID().toString().replace("-", "");

  private static final String                    WORKSPACE            = "collaboration";

  private static final String                    GROUP_VALUE_PREFIX   = "/g/a";

  /** The characters the tests below put in a group and in a membership type, one at a time. */
  private static final String                    VALUE_CHARACTERS     = ".?+*|{}[]()\"\\#@&<>~";

  private static final JsonMapper                JSON                 = JsonMapper.builder().build();

  private static final HttpClient                HTTP_CLIENT          = HttpClient.newHttpClient();

  private final IdentityManager                  identityManager      = mock(IdentityManager.class);

  private int                                    lastStatus;

  private DocumentSearchServiceConnector         connector;

  @BeforeAll
  static void createIndex() throws Exception {
    String settings = resource("es-default-index-settings.json").replace("shard.number", "1")
                                                                .replace("replica.number", "0")
                                                                .replace("max_regex.length", "65536");
    String mapping = """
        {"properties": {
          "workspace": {"type": "keyword"},
          "path": {"type": "keyword"},
          "permissions": {"type": "keyword"},
          "lastUpdatedDate": {"type": "date", "format": "epoch_millis"},
          "fileType": {"type": "keyword"},
          "fileSize": {"type": "long"},
          "fileSizeWithVersions": {"type": "long"},
          "name": {"type": "text", "analyzer": "letter_lowercase_asciifolding"},
          "title": {"type": "text",
                    "fields": {"raw": {"type": "keyword"},
                               "whitespace": {"type": "text", "analyzer": "whitespace_lowercase_asciifolding"}},
                    "index_options": "offsets"},
          "transcription": {"type": "text",
                            "fields": {"whitespace": {"type": "text", "analyzer": "whitespace_lowercase_asciifolding"}},
                            "index_options": "offsets"},
          "dc:description": {"type": "text"},
          "categoryId": {"type": "keyword"}
        }}
        """;
    send("PUT", "/" + INDEX, "{\"settings\":" + settings + ",\"mappings\":" + mapping + "}");
  }

  @AfterAll
  static void deleteIndex() throws Exception {
    send("DELETE", "/" + INDEX, null);
  }

  @BeforeEach
  void setUp() {
    ConfigurationManager configurationManager = mock(ConfigurationManager.class);
    try {
      when(configurationManager.getInputStream("FILE_PATH")).thenAnswer(invocation -> resourceStream("documents-search-query.json"));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    ElasticSearchingClient client = mock(ElasticSearchingClient.class);
    when(client.sendRequest(anyString(), eq(INDEX))).thenAnswer(invocation -> {
      HttpResponse<String> response = HTTP_CLIENT.send(request("POST", "/" + INDEX + "/_search", invocation.getArgument(0)),
                                                       BodyHandlers.ofString());
      lastStatus = response.statusCode();
      assertEquals(200, lastStatus, () -> "The engine refused the request: " + response.body());
      return response.body();
    });
    connector = new DocumentSearchServiceConnector(configurationManager, identityManager, client, initParams());
  }

  /**
   * The control: a search returns the documents of the searched folder that the
   * viewer may see and whose title holds the term, in both search forms.
   */
  @Test
  void aSearchReturnsTheDocumentsOfTheViewerWhoseTitleHoldsTheTerm() throws Exception {
    String folder = "/IT/control";
    index(document("quarterly report", folder + "/a.pdf", IdentityConstants.ANY).id("title"),
          document("notes", folder + "/b.pdf", IdentityConstants.ANY).field("attachment", Map.of("content", "the report text"))
                                                                     .id("content"),
          document("quarterly report", folder + "/c.pdf", "alice").id("hidden"),
          document("quarterly summary", folder + "/d.pdf", IdentityConstants.ANY).id("other"));

    assertEquals(Set.of("title"), search(viewer("bob"), folder, filter -> filter.setQuery("report")));
    assertEquals(Set.of("title", "content"), search(viewer("bob"), folder, filter -> {
      filter.setQuery("report");
      filter.setExtendedSearch(true);
    }));
    assertEquals(Set.of("title"), search(viewer("bob"), folder, filter -> {
      filter.setQuery("quarterly report");
      filter.setExtendedSearch(true);
    }));
  }

  /**
   * A term is searched as the text it is, whatever it holds: the documents
   * whose title holds it come back, and no other.
   */
  @Test
  void aTermIsSearchedAsTheTextItIs() throws Exception {
    String folder = "/IT/terms";
    index(document("a~b", folder + "/1", IdentityConstants.ANY).id("tilde"),
          document("a", folder + "/2", IdentityConstants.ANY).id("a"),
          document("ab", folder + "/3", IdentityConstants.ANY).id("ab"),
          document("axb", folder + "/4", IdentityConstants.ANY).id("axb"),
          document("bravo", folder + "/5", IdentityConstants.ANY).id("bravo"),
          document("a\"b", folder + "/6", IdentityConstants.ANY).id("quote"),
          document("say \"hi\"", folder + "/7", IdentityConstants.ANY).id("quoted"),
          document("end\\", folder + "/8", IdentityConstants.ANY).id("backslash"),
          document("~", folder + "/9", IdentityConstants.ANY).id("alone"));

    assertEquals(Set.of("tilde"), search(viewer("bob"), folder, filter -> filter.setQuery("a~b")));
    assertEquals(Set.of("tilde", "alone"), search(viewer("bob"), folder, filter -> filter.setQuery("~")));
    assertEquals(Set.of("quote"), search(viewer("bob"), folder, filter -> filter.setQuery("a\"b")));
    assertEquals(Set.of("quoted"), search(viewer("bob"), folder, filter -> filter.setQuery("say \"hi\"")));
    assertEquals(Set.of("backslash"), search(viewer("bob"), folder, filter -> filter.setQuery("end\\")));
  }

  /**
   * The same terms, in the extended search: the engine accepts the request, and
   * the documents it answers are those holding the words of the text.
   */
  @Test
  void aTermIsSearchedAsTheTextItIsInTheExtendedSearch() throws Exception {
    String folder = "/IT/extended";
    index(document("a~b", folder + "/1", IdentityConstants.ANY).id("tilde"),
          document("a", folder + "/2", IdentityConstants.ANY).id("a"),
          document("ab", folder + "/3", IdentityConstants.ANY).id("ab"),
          document("bravo", folder + "/4", IdentityConstants.ANY).id("bravo"),
          document("a\"b", folder + "/5", IdentityConstants.ANY).id("quote"),
          document("say \"hi\"", folder + "/6", IdentityConstants.ANY).id("quoted"),
          document("say hi", folder + "/7", IdentityConstants.ANY).id("sayhi"),
          document("end\\", folder + "/8", IdentityConstants.ANY).id("backslash"),
          document("end", folder + "/9", IdentityConstants.ANY).id("end"));

    assertEquals(Set.of("tilde", "a", "quote"), searchExtended(folder, "a~b"));
    assertEquals(Set.of(), searchExtended(folder, "~"));
    assertEquals(Set.of("tilde", "a", "quote"), searchExtended(folder, "a\"b"));
    assertEquals(Set.of("quoted", "sayhi"), searchExtended(folder, "say \"hi\""));
    assertEquals(Set.of("backslash", "end"), searchExtended(folder, "end\\"));
  }

  /**
   * A term holding the name of a placeholder of the request template is
   * searched as typed. The standard search finds the document whose title
   * holds it, and not the document that holds only the words of the
   * placeholder names. The request of the extended search is accepted by the
   * engine and keeps the term, so that it does not answer that other
   * document either.
   */
  @Test
  void aTermHoldingAPlaceholderNameIsSearchedAsTyped() throws Exception {
    String folder = "/IT/placeholders";
    String term = "@permissions@ x@limit@@offset@ @workspace@";
    index(document(term, folder + "/1", IdentityConstants.ANY).id("typed"),
          document("permissions workspace", folder + "/2", IdentityConstants.ANY).id("words"));

    assertEquals(Set.of("typed"), search(viewer("bob"), folder, filter -> filter.setQuery(term)));
    assertFalse(searchExtended(folder, term).contains("words"));
  }

  /**
   * A folder and a file whose path holds the name of a placeholder of the
   * request template are searched by the path they have.
   */
  @Test
  void aFolderAndAFileHoldingAPlaceholderNameAreSearchedAsTheyAre() throws Exception {
    String folder = "/IT/x@limit@";
    String file = "/IT/files/y@workspace@@offset@.docx";
    index(document("report", folder + "/1.docx", IdentityConstants.ANY).id("inFolder"),
          document("report", file, IdentityConstants.ANY).id("file"),
          document("report", "/IT/files/z.docx", IdentityConstants.ANY).id("other"));

    assertEquals(Set.of("inFolder", "file"),
                 search(viewer("bob"), List.of(folder), List.of(file), filter -> filter.setQuery("report")));
  }

  /**
   * A folder and a file are searched by the path they have, whatever their
   * names.
   */
  @Test
  void aFolderAndAFileAreSearchedByTheirPathWhateverTheirNames() throws Exception {
    String folder = "/IT/Re\"ports";
    String file = "/IT/files/TEST \\ \"v2\".docx";
    index(document("report", folder + "/1.docx", IdentityConstants.ANY).id("inFolder"),
          document("report", file, IdentityConstants.ANY).id("file"),
          document("report", "/IT/files/z.docx", IdentityConstants.ANY).id("other"));

    assertEquals(Set.of("inFolder", "file"),
                 search(viewer("bob"), List.of(folder), List.of(file), filter -> filter.setQuery("report")));
  }

  /**
   * A search restricted to the names of file types returns the documents of
   * their mime types, whatever the case of the names.
   */
  @Test
  void aSearchRestrictedToFileTypesReturnsTheDocumentsOfTheirMimeTypes() throws Exception {
    String folder = "/IT/fileTypes";
    indexDocumentsOfEachMimeType(folder);

    assertEquals(Set.of("png", "jpeg"), searchFileTypes(folder, "images"));
    assertEquals(Set.of("pdf", "zip", "mp4"), searchFileTypes(folder, "pdfs,ARCHIVES,videos"));
    assertEquals(Set.of("docx"), searchFileTypes(folder, "documents"));
  }

  /**
   * A name that is none of the file types adds no restriction: with no other
   * file type, the search returns every document, and with another, the
   * documents of that one.
   */
  @Test
  void aFileTypeThatIsNoneOfTheFileTypesDoesNotRestrictTheSearch() throws Exception {
    String folder = "/IT/unknownFileTypes";
    indexDocumentsOfEachMimeType(folder);
    Set<String> all = Set.of("png", "jpeg", "pdf", "zip", "mp4", "docx", "odd");

    for (String unknown : List.of("search_query_term", "log", "ASTERISK_STR", "index,client", "a\"b", "images2")) {
      assertEquals(all, searchFileTypes(folder, unknown), "File type " + unknown);
    }
    assertEquals(Set.of("png", "jpeg"), searchFileTypes(folder, "log,images,search_query_term"));
  }

  /**
   * The names of the file types are read in either case, whatever the language
   * of the server.
   */
  @Test
  void theNamesOfTheFileTypesAreReadWhateverTheLanguageOfTheServer() throws Exception {
    String folder = "/IT/fileTypesLanguage";
    indexDocumentsOfEachMimeType(folder);
    Locale defaultLocale = Locale.getDefault();
    try {
      Locale.setDefault(Locale.forLanguageTag("tr"));
      assertEquals(Set.of("png", "jpeg"), searchFileTypes(folder, "images"));
    } finally {
      Locale.setDefault(defaultLocale);
    }
  }

  /**
   * A mime type given to the filter itself is searched as the value it is.
   */
  @Test
  void aMimeTypeIsSearchedAsTheValueItIs() throws Exception {
    String folder = "/IT/mimeTypes";
    indexDocumentsOfEachMimeType(folder);

    assertEquals(Set.of("png", "odd"), search(viewer("bob"), folder, filter -> filter.setMimeTypes(List.of("image/png", "x\"y\\z"))));
  }

  /**
   * The name of the viewer is searched as the value it is, with or without
   * memberships: the viewer sees the documents given to that name and the
   * documents given to anyone, and no other.
   */
  @Test
  void aViewerNameIsSearchedAsTheValueItIs() throws Exception {
    String folder = "/IT/viewer";
    String name = "bo\"b\\";
    index(document("report", folder + "/1", name).id("owned"),
          document("report", folder + "/2", "alice").id("other"),
          document("report", folder + "/3", IdentityConstants.ANY).id("any"),
          document("report", folder + "/4", "member:/platform/users").id("member"));

    assertEquals(Set.of("owned", "any"), search(viewer(name), folder, filter -> filter.setQuery("report")));
    assertEquals(Set.of("owned", "any", "member"),
                 search(viewer(name, new MembershipEntry("/platform/users", "member")), folder, filter -> filter.setQuery("report")));
  }

  /**
   * Each membership of the viewer makes it see the documents given to that
   * membership, and a membership of a type gives the documents given to any
   * type of its group too. The group and the type are searched as the values
   * they are, and a membership of any type matches any type of its group.
   */
  @Test
  void theMembershipsOfTheViewerGiveItTheirPermissionsOnly() throws Exception {
    String folder = "/IT/memberships";
    List<String> granted = List.of("member:/platform/users",
                                   "*:/platform/users",
                                   "member:/platform/administrators",
                                   "manager:/platform/administrators",
                                   "*:/platform/administrators",
                                   "member:/spaces/a.b|c(d)*",
                                   "*:/spaces/a.b|c(d)*",
                                   "member:/spaces/x\"y\\z",
                                   "*:/spaces/x\"y\\z",
                                   "manager:/spaces/[e]{2}+?~<1>&@#",
                                   "*:/spaces/[e]{2}+?~<1>&@#",
                                   "m|n:/spaces/z",
                                   "*:/spaces/z");
    List<String> refused = List.of("admin:/platform/users",
                                   "member:/platform/user",
                                   "member:/platform/users/a",
                                   "xmember:/platform/users",
                                   "member:/spaces/aXb|c(d)*",
                                   "member:/spaces/a.b",
                                   "member:/spaces/a.b|c(d)",
                                   "member:/spaces/a.b|c(d)**",
                                   "member:/spaces/a.b|cd",
                                   "x:/spaces/a.b|c(d)*",
                                   ":/spaces/a.b|c(d)*",
                                   "x:/spaces/ee",
                                   "manager:/spaces/ee",
                                   "*:/spaces/ee",
                                   "x:/spaces/[e]{2}+?~<1>&@#",
                                   "m:/spaces/z",
                                   "n:/spaces/z",
                                   "member:/spaces/z",
                                   "*:/spaces/zz");
    indexPermissions(folder, granted, refused);

    Identity viewer = viewer("bob",
                             new MembershipEntry("/platform/users", "member"),
                             new MembershipEntry("/platform/administrators", "*"),
                             new MembershipEntry("/spaces/a.b|c(d)*", "member"),
                             new MembershipEntry("/spaces/x\"y\\z", "*"),
                             new MembershipEntry("/spaces/[e]{2}+?~<1>&@#", "manager"),
                             new MembershipEntry("/spaces/z", "m|n"));
    assertEquals(new TreeSet<>(granted), search(viewer, folder, filter -> filter.setQuery("report")));
  }

  /**
   * Each character of a group, alone in the group, makes the viewer see the
   * documents given to the group as written, and no other: neither the
   * documents of the group without the character, nor those of other groups.
   */
  @Test
  void eachCharacterOfAGroupIsSearchedAsTheCharacter() throws Exception {
    for (char c : VALUE_CHARACTERS.toCharArray()) {
      String folder = "/IT/group/" + (int) c;
      String group = GROUP_VALUE_PREFIX + c + "b";
      List<String> others = new ArrayList<>();
      for (String other : List.of("/g/ab", "/g/aXb", "/g/aab", "/g/b", "/g/a", GROUP_VALUE_PREFIX + c + c + "b")) {
        others.add("member:" + other);
        others.add("*:" + other);
      }
      indexPermissions(folder, List.of("member:" + group, "*:" + group), others);

      assertEquals(Set.of("member:" + group, "*:" + group),
                   search(viewer("bob", new MembershipEntry(group, "member")), folder, filter -> filter.setQuery("report")),
                   "Group " + group);
    }
  }

  /**
   * The same holds for the type of a membership.
   */
  @Test
  void eachCharacterOfAMembershipTypeIsSearchedAsTheCharacter() throws Exception {
    for (char c : VALUE_CHARACTERS.toCharArray()) {
      String folder = "/IT/type/" + (int) c;
      String type = "a" + c + "b";
      List<String> others = new ArrayList<>();
      for (String other : List.of("ab", "aXb", "aab", "b", "a", "a" + c + c + "b")) {
        others.add(other + ":/g");
      }
      indexPermissions(folder, List.of(type + ":/g"), others);

      assertEquals(Set.of(type + ":/g"),
                   search(viewer("bob", new MembershipEntry("/g", type)), folder, filter -> filter.setQuery("report")),
                   "Type " + type);
    }
  }

  /**
   * The indexed text of a document is read by its id, whatever characters the
   * id holds.
   */
  @Test
  void theIndexedTextOfADocumentIsReadByItsIdWhateverTheId() throws Exception {
    List<String> ids = List.of("1234", "a\"b", "x\\", "a\\\"b", "a\tb");
    List<IndexedDocument> documents = new ArrayList<>();
    for (String id : ids) {
      documents.add(document("text", "/IT/text/" + documents.size(), IdentityConstants.ANY).id(id)
                                                                                           .field("attachment",
                                                                                                  Map.of("content",
                                                                                                         "text of " + id)));
    }
    index(documents.toArray(new IndexedDocument[0]));

    for (String id : ids) {
      assertEquals("text of " + id, connector.getFileContentAsText(id), "Id " + id);
    }
  }

  private void indexDocumentsOfEachMimeType(String folder) throws Exception {
    index(document("image", folder + "/1", IdentityConstants.ANY).id("png").field("fileType", "image/png"),
          document("image", folder + "/2", IdentityConstants.ANY).id("jpeg").field("fileType", "image/jpeg"),
          document("sheet", folder + "/3", IdentityConstants.ANY).id("pdf").field("fileType", "application/pdf"),
          document("sheet", folder + "/4", IdentityConstants.ANY).id("zip").field("fileType", "application/zip"),
          document("sheet", folder + "/5", IdentityConstants.ANY).id("mp4").field("fileType", "video/mp4"),
          document("sheet", folder + "/6", IdentityConstants.ANY).id("docx")
                                                                 .field("fileType",
                                                                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
          document("sheet", folder + "/7", IdentityConstants.ANY).id("odd").field("fileType", "x\"y\\z"));
  }

  /**
   * Indexes a document of the folder for each permission, whose id is the
   * permission itself: indexing a permission again moves its document to the
   * folder of the test that does it.
   */
  private void indexPermissions(String folder, List<String> granted, List<String> refused) throws Exception {
    List<IndexedDocument> documents = new ArrayList<>();
    for (List<String> permissions : List.of(granted, refused)) {
      for (String permission : permissions) {
        documents.add(document("report", folder + "/" + documents.size(), permission).id(permission));
      }
    }
    index(documents.toArray(new IndexedDocument[0]));
  }

  private Set<String> searchFileTypes(String folder, String fileTypes) {
    return search(viewer("bob"), folder, filter -> filter.setFileTypes(fileTypes));
  }

  private Set<String> searchExtended(String folder, String term) {
    return search(viewer("bob"), folder, filter -> {
      filter.setQuery(term);
      filter.setExtendedSearch(true);
    });
  }

  private Set<String> search(Identity viewer, String folder, Consumer<DocumentNodeFilter> filterSetup) {
    return search(viewer, List.of(folder), List.of(), filterSetup);
  }

  private Set<String> search(Identity viewer,
                             List<String> folders,
                             List<String> files,
                             Consumer<DocumentNodeFilter> filterSetup) {
    DocumentNodeFilter filter = new DocumentFolderFilter(null, null, 1L, null);
    filterSetup.accept(filter);
    lastStatus = 0;
    Collection<DocumentFileSearchResult> results = connector.search(viewer, WORKSPACE, folders, files, filter, 0, 100, "title", "ASC");
    assertEquals(200, lastStatus);
    Set<String> ids = new TreeSet<>();
    results.forEach(result -> ids.add(result.getId()));
    return ids;
  }

  private static Identity viewer(String userId, MembershipEntry... memberships) {
    return new Identity(userId, List.of(memberships));
  }

  private static IndexedDocument document(String title, String path, String... permissions) {
    Map<String, Object> source = new LinkedHashMap<>();
    source.put("title", title);
    source.put("name", title);
    source.put("workspace", WORKSPACE);
    source.put("path", path);
    source.put("permissions", List.of(permissions));
    source.put("fileType", "application/pdf");
    source.put("fileSize", 1);
    source.put("fileSizeWithVersions", 1);
    source.put("lastUpdatedDate", 1);
    return new IndexedDocument(source);
  }

  private static void index(IndexedDocument... documents) throws Exception {
    StringBuilder bulk = new StringBuilder();
    for (IndexedDocument document : documents) {
      bulk.append(JSON.writeValueAsString(Map.of("index", Map.of("_index", INDEX, "_id", document.id))))
          .append('\n')
          .append(JSON.writeValueAsString(document.source))
          .append('\n');
    }
    HttpResponse<String> response = HTTP_CLIENT.send(request("POST", "/_bulk?refresh=true", bulk.toString()),
                                                     BodyHandlers.ofString());
    assertTrue(response.statusCode() < 300 && !JSON.readTree(response.body()).path("errors").asBoolean(),
               () -> "The documents were not indexed: " + response.body());
  }

  private static void send(String method, String path, String body) throws Exception {
    HttpResponse<String> response = HTTP_CLIENT.send(request(method, path, body), BodyHandlers.ofString());
    assertTrue(response.statusCode() < 300, () -> method + " " + path + " answered " + response.body());
  }

  private static HttpRequest request(String method, String path, String body) {
    return HttpRequest.newBuilder(URI.create(elasticsearchUrl() + path))
                      .header("Content-Type", "application/json")
                      .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body))
                      .build();
  }

  private static String resource(String name) throws Exception {
    try (InputStream inputStream = resourceStream(name)) {
      return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static InputStream resourceStream(String name) {
    return DocumentSearchServiceConnectorIT.class.getClassLoader().getResourceAsStream(name);
  }

  private static InitParams initParams() {
    InitParams params = new InitParams();
    PropertiesParam propertiesParam = new PropertiesParam();
    propertiesParam.setName("constructor.params");
    propertiesParam.setProperty("index", INDEX);
    ValueParam valueParam = new ValueParam();
    valueParam.setName("query.file.path");
    valueParam.setValue("FILE_PATH");
    params.addParameter(propertiesParam);
    params.addParameter(valueParam);
    return params;
  }

  /** A document to index, whose id is the one given or the path's. */
  private static final class IndexedDocument {

    private final Map<String, Object> source;

    private String                    id;

    private IndexedDocument(Map<String, Object> source) {
      this.source = source;
      this.id = String.valueOf(source.get("path"));
    }

    private IndexedDocument id(String id) {
      this.id = id;
      return this;
    }

    private IndexedDocument field(String name, Object value) {
      source.put(name, value);
      return this;
    }

  }

}
