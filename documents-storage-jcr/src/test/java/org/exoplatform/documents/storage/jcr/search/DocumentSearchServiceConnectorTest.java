/*
 * Copyright (C) 2023 eXo Platform SAS.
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
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.exoplatform.documents.storage.jcr.search;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.classic.ParseException;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.FuzzyQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.RegexpQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.WildcardQuery;
import org.apache.lucene.util.automaton.CharacterRunAutomaton;
import org.apache.lucene.util.automaton.Operations;
import org.apache.lucene.util.automaton.RegExp;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnitRunner;

import org.exoplatform.commons.search.es.client.ElasticSearchingClient;
import org.exoplatform.commons.utils.IOUtil;
import org.exoplatform.container.configuration.ConfigurationManager;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.PropertiesParam;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.constant.DocumentSortField;
import org.exoplatform.documents.model.DocumentFolderFilter;
import org.exoplatform.documents.model.DocumentNodeFilter;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.manager.IdentityManager;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RunWith(MockitoJUnitRunner.class)
public class DocumentSearchServiceConnectorTest {

  public static final String   QUERY_TAG_TERM                    = "@term@";

  private static final String  ES_INDEX                          = "file_alias";

  private static final String  WORKSPACE                         = "collaboration";

  private static final String  SEARCH_QUERY_FILE_PATH_PARAM      = "query.file.path";

  public static String         SEARCH_QUERY_TERM                 = "\"must\":{" + "    \"query_string\":{"
      + "    \"fields\": [\"title.whitespace\"]," + "    \"query\": \"@term@\"" + "  }" + "},";

  private static String        SEARCH_QUERY;

  @Mock
  IdentityManager              identityManager;

  @Mock
  ElasticSearchingClient       client;

  private String               searchResult                      = null;

  private String               searchWithReservedCharacterResult = null;

  private ConfigurationManager configurationManager;

  @Before
  public void setUp() throws Exception {
    configurationManager = mock(ConfigurationManager.class);
    try {
      SEARCH_QUERY = IOUtil.getStreamContentAsString(getClass().getClassLoader()
                                                               .getResourceAsStream("documents-search-query.json"));
      searchResult = IOUtil.getStreamContentAsString(getClass().getClassLoader()
                                                               .getResourceAsStream("document-search-result.json"));
      searchWithReservedCharacterResult =
                                        IOUtil.getStreamContentAsString(getClass().getClassLoader()
                                                                                  .getResourceAsStream("document-search-reserved-character-result.json"));
      Mockito.reset(configurationManager);
      when(configurationManager.getInputStream("FILE_PATH")).thenReturn(new ByteArrayInputStream(SEARCH_QUERY.getBytes()));
    } catch (Exception e) {
      throw new IllegalStateException("Error retrieving ES Query content", e);
    }
  }

  private String getSizeAgg(boolean getTotalSize) {
    if (getTotalSize) {
      return "\"aggs\": {\n" + "      \"total_size\": { \"sum\": { \"field\": \"fileSize\" } }\n" + "    },";
    }
    return "";
  }

  public String getLimit(int limit) {
    if (limit > 0) {
      return "\"size\":" + limit + ",";
    } else
      return "";
  }

  @Test
  public void searchTest() {

    Identity userIdentity = mock(Identity.class);
    when(userIdentity.getUserId()).thenReturn("1");
    when(userIdentity.getMemberships()).thenReturn(new ArrayList<>());
    DocumentNodeFilter filter = new DocumentFolderFilter(null, null, 1L, null);
    filter.setExtendedSearch(false);
    filter.setFavorites(false);
    filter.setIncludeHiddenFiles(false);
    filter.setSortField(DocumentSortField.NAME);
    filter.setAscending(true);
    filter.setQuery("(test OR *test*)");
    int limit = 51;
    int offset = 0;
    String path = "/Groups/spaces/test/Documents/";
    String sort_field = "title";
    String sort_direction = "ASC";
    String pathFilter = "{\n" +
                        "  \"bool\": {\n" +
                        "    \"should\": [\n" +
                        "      {\n" +
                        "        \"prefix\": {\n" +
                        "          \"path\": {\n" +
                        "            \"value\": \"" + path + "\"\n" +
                        "          }\n" +
                        "        }\n" +
                        "      }\n" +
                        "    ],\n" +
                        "    \"minimum_should_match\": 1\n" +
                        "  }\n" +
                        "}";
    String expectedQuery = SEARCH_QUERY.replace("@term_query@", SEARCH_QUERY_TERM.replace(QUERY_TAG_TERM, filter.getQuery()))
                                       .replace("@favorite_query@", "")
                                       .replace("@category_query@", "")
                                       .replace("@permissions@", getPermissionQuery(userIdentity))
                                       .replace("@fileTypes_query@", "")
                                       .replace("@size_query@", "")
                                       .replace("@date_query@", "")
                                       .replace("@path_filter@", pathFilter)
                                       .replace("@workspace@", WORKSPACE)
                                       .replace("@size_agg@", getSizeAgg(false))
                                       .replace("@sort_field@", sort_field + ".raw")
                                       .replace("@sort_direction@", sort_direction)
                                       .replace("@offset@", String.valueOf(offset))
                                       .replace("@limit@", getLimit(limit));
    DocumentSearchServiceConnector documentSearchServiceConnector = new DocumentSearchServiceConnector(configurationManager,
                                                                                                       identityManager,
                                                                                                       client,
                                                                                                       getParams());
    // limit is negative
    assertThrows(IllegalArgumentException.class,
                 () -> documentSearchServiceConnector.search(userIdentity,
                                                             WORKSPACE,
                                                             path,
                                                             filter,
                                                             offset,
                                                             -limit,
                                                             sort_field,
                                                             sort_direction));
    // identity is null
    assertThrows(IllegalArgumentException.class,
                 () -> documentSearchServiceConnector.search(null,
                                                             WORKSPACE,
                                                             path,
                                                             filter,
                                                             offset,
                                                             limit,
                                                             sort_field,
                                                             sort_direction));
    // search term is mandatory
    filter.setQuery(null);
    assertThrows(IllegalArgumentException.class,
                 () -> documentSearchServiceConnector.search(userIdentity,
                                                             WORKSPACE,
                                                             path,
                                                             filter,
                                                             offset,
                                                             -limit,
                                                             sort_field,
                                                             sort_direction));

    // when
    filter.setQuery("test");
    when(client.sendRequest(expectedQuery, ES_INDEX)).thenReturn(searchResult);
    Collection<DocumentFileSearchResult> result = documentSearchServiceConnector.search(userIdentity,
                                                                                        WORKSPACE,
                                                                                        path,
                                                                                        filter,
                                                                                        offset,
                                                                                        limit,
                                                                                        sort_field,
                                                                                        sort_direction);

    // then
    // verify call with the expected query
    // assert search result
    verify(client, times(1)).sendRequest(expectedQuery, ES_INDEX);
    assertFalse(result.isEmpty());

    // when
    // search term contains ES reserved character
    filter.setQuery("term with reserved - character");
    String esquipedReservedCharactersTermQuery = "(term OR *term*) AND (with OR *with*) AND (reserved OR *reserved*) AND (\\\\- OR *\\\\-*) AND (character OR *character*)";
    String oldSearchedTermQuery = "(test OR *test*)";
    when(client.sendRequest(expectedQuery.replace(oldSearchedTermQuery, esquipedReservedCharactersTermQuery),
                            ES_INDEX)).thenReturn(searchWithReservedCharacterResult);
    result = documentSearchServiceConnector.search(userIdentity,
                                                   WORKSPACE,
                                                   path,
                                                   filter,
                                                   offset,
                                                   limit,
                                                   sort_field,
                                                   sort_direction);

    // verify expected search query
    // assert search result
    verify(client, times(1)).sendRequest(expectedQuery.replace(oldSearchedTermQuery, esquipedReservedCharactersTermQuery),
                                         ES_INDEX);
    assertFalse(result.isEmpty());
  }

  @Test
  public void buildEscapedQueryWithAndOperatorTest() {
    DocumentSearchServiceConnector documentSearchServiceConnector = new DocumentSearchServiceConnector(configurationManager,
                                                                                                       identityManager,
                                                                                                       client,
                                                                                                       getParams());
    // when
    String term = documentSearchServiceConnector.escapeReservedCharacters("termquery");
    String escapedQueryWithAndOperator = documentSearchServiceConnector.buildEscapedQueryWithAndOperator(term);
    // then
    assertEquals("termquery", escapedQueryWithAndOperator);

    //when
    String escapedReservedCharacters = documentSearchServiceConnector.escapeReservedCharacters("test escaped-query");
    escapedQueryWithAndOperator = documentSearchServiceConnector.buildEscapedQueryWithAndOperator(escapedReservedCharacters);
    //then
    assertEquals("test* AND \\*escaped\\-query\\", escapedQueryWithAndOperator);

  }

  /**
   * Checks the query's shape with a strict parser. No search engine runs here,
   * as no test harness of this repository starts one: how the clauses match on
   * a real index is checked on a running platform.
   */
  @Test
  public void searchWritesFoldersAsPrefixesAndFilesAsExactPathsInAValidQueryWhateverTheirNames() throws Exception {
    Identity userIdentity = mock(Identity.class);
    when(userIdentity.getUserId()).thenReturn("bob");
    when(userIdentity.getMemberships()).thenReturn(new ArrayList<>());
    DocumentNodeFilter filter = new DocumentFolderFilter(null, null, 1L, null);
    filter.setQuery("test");
    String drivePath = "/Users/b___/bob/Private";
    String sharedFolderPath = "/Users/a___/alice/Private/Documents/Re\"ports";
    String sharedFilePath = "/Users/a___/alice/Private/Documents/TEST \\ \"v2\".docx";
    when(client.sendRequest(anyString(), eq(ES_INDEX))).thenReturn(searchResult);
    DocumentSearchServiceConnector documentSearchServiceConnector = new DocumentSearchServiceConnector(configurationManager,
                                                                                                       identityManager,
                                                                                                       client,
                                                                                                       getParams());

    documentSearchServiceConnector.search(userIdentity,
                                          WORKSPACE,
                                          List.of(drivePath, sharedFolderPath),
                                          List.of(sharedFilePath),
                                          filter,
                                          0,
                                          10,
                                          "title",
                                          "ASC");

    ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
    verify(client).sendRequest(query.capture(), eq(ES_INDEX));
    JsonNode pathClauses = getPathFilterClauses(query.getValue());
    assertEquals(3, pathClauses.size());
    assertEquals(drivePath + "/", getPrefixValue(pathClauses, 0));
    assertEquals(sharedFolderPath + "/", getPrefixValue(pathClauses, 1));
    JsonNode filePaths = pathClauses.get(2).path("terms").path("path");
    assertEquals(1, filePaths.size());
    assertEquals(sharedFilePath, filePaths.get(0).asString());

    documentSearchServiceConnector.search(userIdentity, WORKSPACE, List.of(drivePath), filter, 0, 10, "title", "ASC");

    verify(client, times(2)).sendRequest(query.capture(), eq(ES_INDEX));
    pathClauses = getPathFilterClauses(query.getValue());
    assertEquals("A search with no file matches its folders only", 1, pathClauses.size());
    assertEquals(drivePath + "/", getPrefixValue(pathClauses, 0));
  }

  /**
   * The request is valid JSON and holds the query text built for the searched
   * term as its query string, whatever characters the term holds: a quote, a
   * backslash or a control character stays inside the string. Each row is a
   * term, the query text of the search, and the query text of the extended
   * search, whose two branches (a single word holding a character of the query
   * syntax, any other term) each get a row.
   */
  @Test
  public void searchWritesATermHoldingAQuoteABackslashOrAControlCharacterInsideItsQueryString() {
    String[][] cases = {
        { "a\"b", "(a\\\"b OR *a\\\"b*)", "\\*a\\\"b\\*" },
        { "say \"hi\"", "(say OR *say*) AND (\\\"hi\\\" OR *\\\"hi\\\"*)", "*say* AND \\*\\\"hi\\\"\\*" },
        { "\"hi\" say", "(\\\"hi\\\" OR *\\\"hi\\\"*) AND (say OR *say*)", "*\\\"hi\\\"\\* AND *say*" },
        { "end\\", "(end\\\\ OR *end\\\\*)", "\\*end\\\\\\*" },
        // the tilde is the fuzzy and proximity operator of the query syntax, alone or after a word
        { "a~b", "(a\\~b OR *a\\~b*)", "\\*a\\~b\\*" },
        { "~", "(\\~ OR *\\~*)", "\\*\\~\\*" },
        { "a\tb", "(a\tb OR *a\tb*)", "*a\tb*" },
        // two white space characters in a row at the start of a word: the second one is escaped
        { "\u2003\u2003x", "(\u2003\\\u2003x OR *\u2003\\\u2003x*)", "*\u2003\u2003x*" },
    };
    DocumentSearchServiceConnector connector = newConnector();
    for (String[] row : cases) {
      assertQueryString(connector, row[0], false, row[1]);
      assertQueryString(connector, row[0], true, row[2]);
    }
  }

  /**
   * A tilde in a term reaches the query string as text: Lucene's classic query
   * parser, whose grammar Elasticsearch's query string parser uses (its class
   * extends the classic parser and overrides the hooks that build a query, so
   * which hook the grammar calls for a piece of the text is Lucene's), asks
   * for a term or a wildcard query on the literal text, never for a fuzzy one.
   * The control is the text before the escape, which the grammar reads as the
   * fuzzy operator, and refuses when it stands alone.
   */
  @Test
  public void searchWritesATildeOfATermAsTextThatTheQueryStringGrammarDoesNotReadAsTheFuzzyOperator() throws Exception {
    DocumentSearchServiceConnector connector = newConnector();

    // the search: a term query on the text, and a wildcard query that holds it
    QueryStringGrammar grammar = new QueryStringGrammar();
    grammar.parse(queryStringOf(connector, "a~b", false));
    assertEquals(List.of("term a~b", "wildcard *a\\~b*"), grammar.hooks);
    assertEquals("a~b", ((TermQuery) grammar.queries.get(0)).getTerm().text());
    Term wildcardTerm = ((WildcardQuery) grammar.queries.get(1)).getTerm();
    CharacterRunAutomaton wildcard =
                                   new CharacterRunAutomaton(WildcardQuery.toAutomaton(wildcardTerm,
                                                                                       Operations.DEFAULT_DETERMINIZE_WORK_LIMIT));
    assertTrue(wildcard.run("xa~by"));
    assertFalse(wildcard.run("xaXby"));
    assertFalse(wildcard.run("xab"));
    grammar = new QueryStringGrammar();
    grammar.parse(queryStringOf(connector, "~", false));
    assertEquals(List.of("term ~", "wildcard *\\~*"), grammar.hooks);

    // the extended search: a term query on the text
    grammar = new QueryStringGrammar();
    grammar.parse(queryStringOf(connector, "a~b", true));
    assertEquals(List.of("term *a~b*"), grammar.hooks);
    grammar = new QueryStringGrammar();
    grammar.parse(queryStringOf(connector, "~", true));
    assertEquals(List.of("term *~*"), grammar.hooks);

    // the control: without the escape, the grammar reads the tilde as the fuzzy operator, and the text after it reaches no hook
    grammar = new QueryStringGrammar();
    grammar.parse("a~b");
    assertEquals(List.of("fuzzy a"), grammar.hooks);
    assertThrows(ParseException.class, () -> new QueryStringGrammar().parse("~"));
  }

  /**
   * Lucene's classic query parser, recording the hooks the grammar calls to
   * build a query for a piece of the text and the text it gives each of them.
   * No hook analyses the text, so the analyzer is never used.
   */
  private static class QueryStringGrammar extends QueryParser {

    private final List<String> hooks   = new ArrayList<>();

    private final List<Query>  queries = new ArrayList<>();

    QueryStringGrammar() {
      super("title", new StandardAnalyzer());
      setAllowLeadingWildcard(true);
    }

    @Override
    protected Query getFieldQuery(String field, String queryText, boolean quoted) {
      return record("term " + queryText, new TermQuery(new Term(field, queryText)));
    }

    @Override
    protected Query getFuzzyQuery(String field, String termStr, float minSimilarity) {
      return record("fuzzy " + termStr, new FuzzyQuery(new Term(field, termStr)));
    }

    @Override
    protected Query getWildcardQuery(String field, String termStr) {
      return record("wildcard " + termStr, new WildcardQuery(new Term(field, termStr)));
    }

    @Override
    protected Query getPrefixQuery(String field, String termStr) {
      return record("prefix " + termStr, new PrefixQuery(new Term(field, termStr)));
    }

    @Override
    protected Query getRegexpQuery(String field, String termStr) {
      return record("regexp " + termStr, new RegexpQuery(new Term(field, termStr)));
    }

    private Query record(String hook, Query query) {
      hooks.add(hook);
      queries.add(query);
      return query;
    }
  }

  /**
   * A term holding the name of a placeholder of the request template stays
   * text: no value is written into it, whatever the order the placeholders
   * are filled in.
   */
  @Test
  public void searchWritesATermHoldingAPlaceholderNameAsTyped() {
    String term = "@permissions@ x@limit@@offset@ @workspace@";
    DocumentSearchServiceConnector connector = newConnector();
    assertQueryString(connector,
                      term,
                      false,
                      "(@permissions@ OR *@permissions@*) AND (x@limit@@offset@ OR *x@limit@@offset@*)"
                                                                      + " AND (@workspace@ OR *@workspace@*)");
    assertQueryString(connector, term, true, "*@permissions@* AND *x@limit@@offset@* AND *@workspace@*");
  }

  /**
   * A searched folder, or the target of a shortcut under it, holding the name
   * of a placeholder of the request template stays as typed.
   */
  @Test
  public void searchWritesAFolderAndAShortcutTargetHoldingAPlaceholderNameAsTheyAre() {
    Identity userIdentity = mock(Identity.class);
    when(userIdentity.getUserId()).thenReturn("bob");
    when(userIdentity.getMemberships()).thenReturn(new ArrayList<>());
    DocumentNodeFilter filter = new DocumentFolderFilter(null, null, 1L, null);
    filter.setQuery("test");
    String drivePath = "/Users/b___/bob/Private";
    String sharedFolderPath = "/Users/a___/alice/Private/Documents/x@limit@";
    String sharedFilePath = "/Users/a___/alice/Private/Documents/y@workspace@@offset@.docx";
    when(client.sendRequest(anyString(), eq(ES_INDEX))).thenReturn(searchResult);
    DocumentSearchServiceConnector documentSearchServiceConnector = new DocumentSearchServiceConnector(configurationManager,
                                                                                                       identityManager,
                                                                                                       client,
                                                                                                       getParams());

    documentSearchServiceConnector.search(userIdentity,
                                          WORKSPACE,
                                          List.of(drivePath, sharedFolderPath),
                                          List.of(sharedFilePath),
                                          filter,
                                          0,
                                          10,
                                          "title",
                                          "ASC");

    ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
    verify(client).sendRequest(query.capture(), eq(ES_INDEX));
    JsonNode root = parseStrictly(query.getValue());
    assertRequestIsIntact(root);
    JsonNode pathClauses = getPathFilterClauses(query.getValue());
    assertEquals(3, pathClauses.size());
    assertEquals(drivePath + "/", getPrefixValue(pathClauses, 0));
    assertEquals(sharedFolderPath + "/", getPrefixValue(pathClauses, 1));
    JsonNode filePaths = pathClauses.get(2).path("terms").path("path");
    assertEquals(1, filePaths.size());
    assertEquals(sharedFilePath, filePaths.get(0).asString());
  }

  /**
   * An unknown name adds no mime type to the request: with no other file type,
   * the search is not restricted by type.
   */
  @Test
  public void searchIgnoresAFileTypeThatIsNoneOfTheFileTypes() {
    DocumentSearchServiceConnector connector = newConnector();
    for (String unknown : new String[] { "search_query_term", "log", "ASTERISK_STR", "index,client", "a\"b", "images2" }) {
      JsonNode root = sendSearch(connector, "bob", new ArrayList<>(), filter -> filter.setFileTypes(unknown));
      assertRequestIsIntact(root);
    }

    JsonNode root = sendSearch(connector,
                               "bob",
                               new ArrayList<>(),
                               filter -> filter.setFileTypes("log,images,search_query_term"));
    assertRequestIsIntact(root, "bob", 2, 6);
    assertEquals(List.of("image/bmp", "image/jpeg", "image/webp", "image/png", "image/gif", "image/avif", "image/tiff"),
                 getFileTypeMimeTypes(root));
  }

  /**
   * The names of the file types the clients send, in either case, restrict
   * the search to the mime types each stands for, in the order they are given.
   */
  @Test
  public void searchRestrictsToTheMimeTypesOfTheFileTypes() {
    DocumentSearchServiceConnector connector = newConnector();
    JsonNode root = sendSearch(connector, "bob", new ArrayList<>(), filter -> filter.setFileTypes("pdfs,ARCHIVES,videos"));
    assertRequestIsIntact(root, "bob", 2, 6);
    assertEquals(List.of("application/pdf",
                         "application/zip",
                         "application/vnd.rar",
                         "video/x-msvideo",
                         "video/mp4",
                         "video/mpeg",
                         "video/ogg",
                         "video/webm",
                         "video/3gpp"),
                 getFileTypeMimeTypes(root));

    root = sendSearch(connector, "bob", new ArrayList<>(), filter -> filter.setFileTypes("documents,sheets,presentations"));
    assertEquals(List.of("application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                         "application/msword",
                         "application/rtf",
                         "application/vnd.oasis.opendocument.text",
                         "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                         "application/vnd.oasis.opendocument.spreadsheet",
                         "officedocument.spreadsheetml.sheet",
                         "application/vnd.ms-excel",
                         "text/csv",
                         "application/vnd.ms-powerpoint",
                         "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                         "application/vnd.oasis.opendocument.presentation"),
                 getFileTypeMimeTypes(root));
  }

  /**
   * The names of the file types are read in either case, whatever the language
   * of the server.
   */
  @Test
  public void searchReadsTheNamesOfTheFileTypesWhateverTheLanguageOfTheServer() {
    Locale defaultLocale = Locale.getDefault();
    try {
      Locale.setDefault(Locale.forLanguageTag("tr"));
      JsonNode root = sendSearch(newConnector(), "bob", new ArrayList<>(), filter -> filter.setFileTypes("images"));
      assertRequestIsIntact(root, "bob", 2, 6);
      assertEquals(7, getFileTypeMimeTypes(root).size());
    } finally {
      Locale.setDefault(defaultLocale);
    }
  }

  /**
   * A mime type given to the filter itself is written as it is, whatever
   * characters it holds.
   */
  @Test
  public void searchWritesAMimeTypeHoldingAQuoteOrABackslashAsItIs() {
    DocumentSearchServiceConnector connector = newConnector();
    JsonNode root = sendSearch(connector,
                               "bob",
                               new ArrayList<>(),
                               filter -> filter.setMimeTypes(List.of("image/png", "x\"y\\z")));
    assertRequestIsIntact(root, "bob", 2, 6);
    assertEquals(List.of("image/png", "x\"y\\z"), getFileTypeMimeTypes(root));
  }

  /**
   * The viewer's name is written into the permission filter as it is, with or
   * without memberships, whatever characters it holds.
   */
  @Test
  public void searchWritesAViewerNameHoldingAQuoteOrABackslashAsItIs() {
    DocumentSearchServiceConnector connector = newConnector();
    String userId = "bo\"b\\";
    JsonNode root = sendSearch(connector, userId, new ArrayList<>(), filter -> {
    });
    assertRequestIsIntact(root, userId, 2, 5);

    root = sendSearch(connector, userId, List.of(new MembershipEntry("/platform/users", "member")), filter -> {
    });
    assertRequestIsIntact(root, userId, 3, 5);
  }

  /**
   * The request that reads the indexed text of a document is valid JSON and
   * holds the document id as given.
   */
  @Test
  public void readingTheIndexedTextWritesTheDocumentIdAsGiven() {
    DocumentSearchServiceConnector connector = newConnector();
    when(client.sendRequest(anyString(), eq(ES_INDEX))).thenReturn("{}");
    String[] ids = { "1234", "a\"b", "x\\", "a\\\"b", "a\tb" };
    ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
    for (int i = 0; i < ids.length; i++) {
      connector.getFileContentAsText(ids[i]);

      verify(client, times(i + 1)).sendRequest(query.capture(), eq(ES_INDEX));
      JsonNode root = parseStrictly(query.getValue());
      assertEquals("Id " + ids[i], Set.of("size", "_source", "query"), fieldNames(root));
      assertEquals(1, root.path("size").asInt());
      assertEquals(Set.of("match"), fieldNames(root.path("query")));
      assertEquals(Set.of("_id"), fieldNames(root.path("query").path("match")));
      assertEquals("Id " + ids[i], ids[i], root.path("query").path("match").path("_id").asString());
    }
  }

  /**
   * The group, and a membership type other than any, of each membership of the
   * viewer are written into the permission filter's regular expression as
   * literal values: what the regular expression would read as its own syntax
   * in them is escaped, and a name with none of those characters is written as
   * it is. A membership of any type stays a wildcard on the type. This test
   * reads the alternatives as written; the tests that follow run the whole
   * expression through Lucene's regular expression engine.
   */
  @Test
  public void searchWritesEachMembershipAsAnAlternativeThatMatchesItOnly() {
    DocumentSearchServiceConnector connector = newConnector();
    List<MembershipEntry> memberships = List.of(new MembershipEntry("/platform/users", "member"),
                                                new MembershipEntry("/platform/administrators", "*"),
                                                new MembershipEntry("/spaces/a.b|c(d)*", "member"),
                                                new MembershipEntry("/spaces/x\"y\\z", "*"),
                                                new MembershipEntry("/spaces/[e]{2}+?~<1>&@#", "manager"),
                                                new MembershipEntry("/spaces/z", "m|n"));

    JsonNode root = sendSearch(connector, "bob", memberships, filter -> {
    });

    assertRequestIsIntact(root, "bob", 3, 5);
    JsonNode permissions = root.path("query")
                               .path("bool")
                               .path("filter")
                               .get(0)
                               .path("bool")
                               .path("must")
                               .get(0)
                               .path("bool")
                               .path("should");
    assertEquals(Set.of("regexp"), fieldNames(permissions.get(2)));
    List<String> alternatives = splitAlternatives(permissions.get(2).path("regexp").path("permissions").asString());
    assertEquals(10, alternatives.size());
    assertEquals(Set.of("member:/platform/users",
                        "*:/platform/users",
                        ".*:/platform/administrators",
                        "member:/spaces/a\\.b\\|c\\(d\\)\\*",
                        "*:/spaces/a\\.b\\|c\\(d\\)\\*",
                        ".*:/spaces/x\\\"y\\\\z",
                        "manager:/spaces/\\[e\\]\\{2\\}\\+\\?\\~\\<1\\>\\&\\@\\#",
                        "*:/spaces/\\[e\\]\\{2\\}\\+\\?\\~\\<1\\>\\&\\@\\#",
                        "m\\|n:/spaces/z",
                        "*:/spaces/z"),
                 new HashSet<>(alternatives));
  }

  /**
   * The permission filter's regular expression is compiled by Lucene's
   * {@code RegExp} with the flags that the Elasticsearch regexp query has by
   * default (see {@link #compilePermissionRegexp}), which matches a permission
   * as a whole: the Lucene of the Elasticsearch server the platform ships is
   * 10.4.0 (the test dependency). Each membership of the viewer matches the permissions it grants, written
   * literally, and no other: the characters its group or its type hold that the
   * grammar reads as its own syntax (a dot, a bar, a repetition, a group, a
   * class, an interval, a complement) match themselves, and a membership of any
   * type keeps the wildcard on the type. The alternatives of the any-type
   * permissions of a group start with a star, which the grammar reads as a
   * character there, not as a repetition: they match the star and nothing else.
   */
  @Test
  public void searchWritesAPermissionRegexpThatLuceneMatchesToTheMembershipsOfTheViewerOnly() {
    List<MembershipEntry> memberships = List.of(new MembershipEntry("/platform/users", "member"),
                                                new MembershipEntry("/platform/administrators", "*"),
                                                new MembershipEntry("/spaces/a.b|c(d)*", "member"),
                                                new MembershipEntry("/spaces/x\"y\\z", "*"),
                                                new MembershipEntry("/spaces/[e]{2}+?~<1>&@#", "manager"),
                                                new MembershipEntry("/spaces/z", "m|n"));
    CharacterRunAutomaton regexp = compilePermissionRegexp(newConnector(), memberships);

    for (String permission : List.of("member:/platform/users",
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
                                     "*:/spaces/z")) {
      assertTrue("The permission " + permission + " is matched", regexp.run(permission));
    }
    for (String permission : List.of("admin:/platform/users",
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
                                     "*:/spaces/zz")) {
      assertFalse("The permission " + permission + " is not matched", regexp.run(permission));
    }
  }

  /**
   * Each character of a group that Lucene's grammar reads as its own syntax,
   * alone in the group, makes the viewer match the permissions that hold it as
   * a character, and no permission that the character would stand for in an
   * expression (any character, no character, a repeated character, an empty or
   * a complemented one).
   */
  @Test
  public void searchWritesEachCharacterOfAGroupThatTheRegexpGrammarReadsAsSyntaxAsAPlainCharacter() {
    DocumentSearchServiceConnector connector = newConnector();
    for (char c : ".?+*|{}[]()\"\\#@&<>~".toCharArray()) {
      String group = "/g/a" + c + "b";
      CharacterRunAutomaton regexp = compilePermissionRegexp(connector, List.of(new MembershipEntry(group, "member")));
      assertTrue("member:" + group, regexp.run("member:" + group));
      assertTrue("*:" + group, regexp.run("*:" + group));
      for (String other : List.of("/g/ab", "/g/aXb", "/g/aab", "/g/b", "/g/a", "/g/a" + c + c + "b")) {
        assertFalse("member:" + other + " for the group " + group, regexp.run("member:" + other));
        assertFalse("*:" + other + " for the group " + group, regexp.run("*:" + other));
      }
    }
  }

  /**
   * The same holds for the type of a membership.
   */
  @Test
  public void searchWritesEachCharacterOfAMembershipTypeThatTheRegexpGrammarReadsAsSyntaxAsAPlainCharacter() {
    DocumentSearchServiceConnector connector = newConnector();
    for (char c : ".?+*|{}[]()\"\\#@&<>~".toCharArray()) {
      String type = "a" + c + "b";
      CharacterRunAutomaton regexp = compilePermissionRegexp(connector, List.of(new MembershipEntry("/g", type)));
      assertTrue(type + ":/g", regexp.run(type + ":/g"));
      for (String other : List.of("ab", "aXb", "aab", "b", "a", "a" + c + c + "b")) {
        assertFalse(other + ":/g for the type " + type, regexp.run(other + ":/g"));
      }
    }
  }

  /**
   * Sends a search of the term and returns the query text of the request's
   * query string.
   */
  private String queryStringOf(DocumentSearchServiceConnector connector, String term, boolean extendedSearch) {
    JsonNode root = sendSearch(connector, "bob", new ArrayList<>(), filter -> {
      filter.setQuery(term);
      filter.setExtendedSearch(extendedSearch);
    });
    return root.path("query").path("bool").path("must").path("query_string").path("query").asString();
  }

  /**
   * Sends a search of a viewer with the given memberships through the
   * connector and compiles the regular expression of the permission filter the
   * way the search engine does: with the flags of Elasticsearch 9.4's regexp
   * query by default ({@code RegexpFlag.ALL}, 65791), which are Lucene's
   * {@code RegExp.ALL} and the complement operator that Lucene 10 keeps apart
   * as {@code DEPRECATED_COMPLEMENT}, and the 10000 states of determinization
   * it allows. A request Lucene refuses fails the test with the expression. A
   * connector reads its request template once, from a stream the test hands
   * over once: a test that searches several times keeps one connector.
   */
  @SuppressWarnings("deprecation")
  private CharacterRunAutomaton compilePermissionRegexp(DocumentSearchServiceConnector connector,
                                                        List<MembershipEntry> memberships) {
    JsonNode root = sendSearch(connector, "bob", memberships, filter -> {
    });
    JsonNode permissions = root.path("query")
                               .path("bool")
                               .path("filter")
                               .get(0)
                               .path("bool")
                               .path("must")
                               .get(0)
                               .path("bool")
                               .path("should");
    assertEquals(Set.of("regexp"), fieldNames(permissions.get(2)));
    String regexp = permissions.get(2).path("regexp").path("permissions").asString();
    try {
      return new CharacterRunAutomaton(Operations.determinize(new RegExp(regexp,
                                                                         RegExp.ALL | RegExp.DEPRECATED_COMPLEMENT).toAutomaton(),
                                                              Operations.DEFAULT_DETERMINIZE_WORK_LIMIT));
    } catch (RuntimeException e) {
      throw new AssertionError("Lucene refuses the permission regexp " + regexp, e);
    }
  }

  /**
   * Splits a regular expression on the bars that separate its alternatives,
   * not on a bar that is escaped.
   */
  private List<String> splitAlternatives(String regexp) {
    List<String> alternatives = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (int i = 0; i < regexp.length(); i++) {
      char c = regexp.charAt(i);
      if (c == '\\' && i + 1 < regexp.length()) {
        current.append(c).append(regexp.charAt(++i));
      } else if (c == '|') {
        alternatives.add(current.toString());
        current.setLength(0);
      } else {
        current.append(c);
      }
    }
    alternatives.add(current.toString());
    return alternatives;
  }

  private List<String> getFileTypeMimeTypes(JsonNode root) {
    JsonNode fileTypeClause = root.path("query").path("bool").path("filter").get(0).path("bool").path("must").get(1);
    List<String> mimeTypes = new ArrayList<>();
    fileTypeClause.path("bool").path("should").get(0).path("terms").path("fileType").forEach(type -> mimeTypes.add(type.asString()));
    return mimeTypes;
  }

  /**
   * Sends a search of the term and checks that the request holds the
   * permission filter, the workspace and the paging the search was given, and
   * the given query text as the term's query string.
   */
  private void assertQueryString(DocumentSearchServiceConnector connector,
                                 String term,
                                 boolean extendedSearch,
                                 String expectedQueryString) {
    JsonNode root = sendSearch(connector, "bob", new ArrayList<>(), filter -> {
      filter.setQuery(term);
      filter.setExtendedSearch(extendedSearch);
    });
    assertRequestIsIntact(root);
    JsonNode queryString = root.path("query").path("bool").path("must").path("query_string");
    assertEquals("Term " + term + (extendedSearch ? " (extended)" : ""),
                 expectedQueryString,
                 queryString.path("query").asString());
  }

  /**
   * Sends a search of the viewer, over the filter the given function sets up
   * from a filter of the term "test", and returns the request it built,
   * parsed.
   */
  private JsonNode sendSearch(DocumentSearchServiceConnector connector,
                              String userId,
                              List<MembershipEntry> memberships,
                              Consumer<DocumentNodeFilter> filterSetup) {
    Identity userIdentity = mock(Identity.class);
    when(userIdentity.getUserId()).thenReturn(userId);
    when(userIdentity.getMemberships()).thenReturn(memberships);
    DocumentNodeFilter filter = new DocumentFolderFilter(null, null, 1L, null);
    filter.setQuery("test");
    filterSetup.accept(filter);
    when(client.sendRequest(anyString(), eq(ES_INDEX))).thenReturn(searchResult);

    connector.search(userIdentity, WORKSPACE, "/Users/b___/bob/Private", filter, 0, 10, "title", "ASC");

    ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
    verify(client, atLeastOnce()).sendRequest(query.capture(), eq(ES_INDEX));
    return parseStrictly(query.getValue());
  }

  /**
   * Parses the request with a strict parser: a trailing comma, a control
   * character in a string and a key written twice in one object are refused.
   */
  private JsonNode parseStrictly(String request) {
    JsonNode root;
    try {
      root = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build().readTree(request);
    } catch (RuntimeException e) {
      throw new AssertionError("The search request is not a valid JSON document: " + request, e);
    }
    assertTrue("The search request is not a JSON object: " + request, root.isObject());
    return root;
  }

  /**
   * The request holds nothing but its own clauses, for a viewer named bob with
   * no membership and no file type: a term clause and a filter under the
   * query, the permission filter of the viewer, the workspace, the paging and
   * the sort the search was given.
   */
  private void assertRequestIsIntact(JsonNode root) {
    assertRequestIsIntact(root, "bob", 2, 5);
  }

  /**
   * The request holds nothing but its own clauses: the term clause, the
   * filter with the given number of clauses, the first of which is the
   * permission filter of the viewer, that has the given number of clauses, the
   * workspace, the paging and the sort the search was given.
   */
  private void assertRequestIsIntact(JsonNode root, String userId, int permissionClauses, int filterClauses) {
    assertEquals(0, root.path("from").asInt());
    assertEquals(10, root.path("size").asInt());
    assertEquals("ASC", root.path("sort").get(0).path("title.raw").path("order").asString());
    JsonNode bool = root.path("query").path("bool");
    assertEquals(Set.of("must", "filter"), fieldNames(bool));
    assertEquals(Set.of("query_string"), fieldNames(bool.path("must")));
    assertEquals(Set.of("fields", "query"), fieldNames(bool.path("must").path("query_string")));
    JsonNode filters = bool.path("filter");
    assertEquals(1, filters.size());
    JsonNode musts = filters.get(0).path("bool").path("must");
    assertEquals(filterClauses, musts.size());
    JsonNode permissions = musts.get(0).path("bool").path("should");
    assertEquals(permissionClauses, permissions.size());
    assertEquals(userId, permissions.get(0).path("term").path("permissions").asString());
    assertEquals(IdentityConstants.ANY, permissions.get(1).path("term").path("permissions").asString());
    assertEquals(WORKSPACE,
                 musts.get(musts.size() - 2).path("bool").path("should").get(0).path("term").path("workspace").asString());
  }

  private Set<String> fieldNames(JsonNode node) {
    Set<String> names = new HashSet<>();
    node.propertyNames().forEach(names::add);
    return names;
  }

  /**
   * Reads the path filter from the request, parsed with {@link #parseStrictly}.
   * The path filter is the last clause of the query's filter, a should over one
   * clause per folder and one for the files.
   */
  private JsonNode getPathFilterClauses(String query) {
    JsonNode root = parseStrictly(query);
    JsonNode musts = root.path("query").path("bool").path("filter").get(0).path("bool").path("must");
    return musts.get(musts.size() - 1).path("bool").path("should");
  }

  private String getPrefixValue(JsonNode pathClauses, int index) {
    return pathClauses.get(index).path("prefix").path("path").path("value").asString();
  }

  private DocumentSearchServiceConnector newConnector() {
    return new DocumentSearchServiceConnector(configurationManager, identityManager, client, getParams());
  }

  private InitParams getParams() {
    InitParams params = new InitParams();
    PropertiesParam propertiesParam = new PropertiesParam();
    propertiesParam.setName("constructor.params");
    propertiesParam.setProperty("index", ES_INDEX);

    ValueParam valueParam = new ValueParam();
    valueParam.setName(SEARCH_QUERY_FILE_PATH_PARAM);
    valueParam.setValue("FILE_PATH");

    params.addParameter(propertiesParam);
    params.addParameter(valueParam);
    return params;
  }

  private String getPermissionQuery(Identity userIdentity) {
    String permissionQuery = "{\n" + "  \"term\" : { \"permissions\" : \"" + userIdentity.getUserId() + "\" }\n" + "},\n" + "{\n"
        + "  \"term\" : { \"permissions\" : \"" + IdentityConstants.ANY + "\" }\n" + "}";
    return permissionQuery;
  }
}
