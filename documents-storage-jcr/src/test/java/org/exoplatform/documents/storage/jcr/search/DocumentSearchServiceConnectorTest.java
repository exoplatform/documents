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
import java.util.List;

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
import org.exoplatform.social.core.manager.IdentityManager;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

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
    assertEquals("test* AND \\\\*escaped\\\\-query\\\\", escapedQueryWithAndOperator);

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
    assertEquals(sharedFilePath, filePaths.get(0).asText());

    documentSearchServiceConnector.search(userIdentity, WORKSPACE, List.of(drivePath), filter, 0, 10, "title", "ASC");

    verify(client, times(2)).sendRequest(query.capture(), eq(ES_INDEX));
    pathClauses = getPathFilterClauses(query.getValue());
    assertEquals("A search with no file matches its folders only", 1, pathClauses.size());
    assertEquals(drivePath + "/", getPrefixValue(pathClauses, 0));
  }

  /**
   * Parses the query with a strict parser, which refuses what the search
   * engine refuses, such as a trailing comma. The path filter is the last
   * clause of the query's filter, a should over one clause per folder and one
   * for the files.
   */
  private JsonNode getPathFilterClauses(String query) throws Exception {
    JsonNode root = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build().readTree(query);
    JsonNode musts = root.path("query").path("bool").path("filter").get(0).path("bool").path("must");
    return musts.get(musts.size() - 1).path("bool").path("should");
  }

  private String getPrefixValue(JsonNode pathClauses, int index) {
    return pathClauses.get(index).path("prefix").path("path").path("value").asText();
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
