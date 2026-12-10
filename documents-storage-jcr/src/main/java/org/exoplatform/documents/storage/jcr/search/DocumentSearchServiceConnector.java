/*
 * Copyright (C) 2021 eXo Platform SAS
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
package org.exoplatform.documents.storage.jcr.search;

import java.io.InputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

import org.exoplatform.commons.search.es.ElasticSearchException;
import org.exoplatform.commons.search.es.client.ElasticSearchingClient;
import org.exoplatform.commons.utils.IOUtil;
import org.exoplatform.commons.utils.PropertyManager;
import org.exoplatform.container.configuration.ConfigurationManager;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.PropertiesParam;
import org.exoplatform.documents.legacy.search.data.SearchResult;
import org.exoplatform.documents.model.DocumentNodeFilter;
import org.exoplatform.documents.model.DocumentTimelineFilter;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.storage.impl.StorageUtils;
import org.exoplatform.social.metadata.favorite.FavoriteService;

public class DocumentSearchServiceConnector {
  private static final Log             LOG                          = ExoLogger.getLogger(DocumentSearchServiceConnector.class);

  private static final String          SEARCH_QUERY_FILE_PATH_PARAM = "query.file.path";

  public static final String           SEARCH_DOCUMENT_BY_ID_PATTERN  = """
      {
        "size": 1,
        "_source": ["attachment.content"],
        "query": {
          "match": {
            "_id": "%s"
          }
        }
      }
      """;

  public static final String           SEARCH_QUERY_TERM            = "\"must\":{"
          + "    \"query_string\":{"
          + "    \"fields\": [\"title.whitespace\"],"
          + "    \"query\": \"@term@\""
          + "  }"
          + "},";

  public static final String           EXTENDED_SEARCH_QUERY_TERM   = "\"must\":{"
          + "    \"query_string\":{"
          + "    \"fields\": [\"title\",\"attachment.content\",\"dc:description\",\"transcription\"],"
          + "    \"query\": \"*@term@*\""
          + "  }" + "},";

  public static final String           QUERY_TAG_TERM           = "@term@";

  public static final String           CATEGORY_INCLUDE_EXCLUDE_QUERY = """
      {
        "bool": {
          "must": [
            {
              "terms": {
                "categoryId": [@categoryIds@]
              }
            }
          ],
          "must_not": [
            {
              "terms": {
                "categoryId": [@excludedCategoryIds@]
              }
            }
          ]
        }
      },
      """;

  public static final String           CATEGORY_IDS_QUERY            = """
      {
        "terms":{
          "categoryId": [@categoryIds@]
        }
      },
      """;

  public static final String           EXCLUDE_CATEGORY_IDS_QUERY     = """
      {
        "bool": {
          "must_not": [
            {
              "terms": {
                "categoryId": [@excludedCategoryIds@]
              }
            }
          ]
        }
      },
      """;

  public static final String ASTERISK_STR      = "*";

  /**
   * The file types a search is restricted to, by the name the clients send
   * (upper case), and the mime types each stands for.
   */
  private static final Map<String, List<String>> FILE_TYPE_MIME_TYPES =
                                                                      Map.of("IMAGES",
                                                                             List.of("image/bmp",
                                                                                     "image/jpeg",
                                                                                     "image/webp",
                                                                                     "image/png",
                                                                                     "image/gif",
                                                                                     "image/avif",
                                                                                     "image/tiff"),
                                                                             "SHEETS",
                                                                             List.of("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                                                                     "application/vnd.oasis.opendocument.spreadsheet",
                                                                                     "officedocument.spreadsheetml.sheet",
                                                                                     "application/vnd.ms-excel",
                                                                                     "text/csv"),
                                                                             "PRESENTATIONS",
                                                                             List.of("application/vnd.ms-powerpoint",
                                                                                     "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                                                                                     "application/vnd.oasis.opendocument.presentation"),
                                                                             "PDFS",
                                                                             List.of("application/pdf"),
                                                                             "ARCHIVES",
                                                                             List.of("application/zip", "application/vnd.rar"),
                                                                             "VIDEOS",
                                                                             List.of("video/x-msvideo",
                                                                                     "video/mp4",
                                                                                     "video/mpeg",
                                                                                     "video/ogg",
                                                                                     "video/webm",
                                                                                     "video/3gpp"),
                                                                             "DOCUMENTS",
                                                                             List.of("application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                                                                     "application/msword",
                                                                                     "application/rtf",
                                                                                     "application/vnd.oasis.opendocument.text"));

  /** The characters the search engine's regular expressions give a meaning to. */
  private static final Pattern                    REGEXP_METACHARACTERS = Pattern.compile("[.?+*|{}\\[\\]()\"\\\\#@&<>~]");

  private final ConfigurationManager   configurationManager;

  private final IdentityManager        identityManager;

  private final ElasticSearchingClient client;

  private final String                 index;

  private String                       searchQueryFilePath;

  private String                       searchQuery;

  public DocumentSearchServiceConnector(ConfigurationManager configurationManager,
                                        IdentityManager identityManager,
                                        ElasticSearchingClient client,
                                        InitParams initParams) {
    this.configurationManager = configurationManager;
    this.identityManager = identityManager;
    this.client = client;

    PropertiesParam param = initParams.getPropertiesParam("constructor.params");
    this.index = param.getProperty("index");
    if (initParams.containsKey(SEARCH_QUERY_FILE_PATH_PARAM)) {
      searchQueryFilePath = initParams.getValueParam(SEARCH_QUERY_FILE_PATH_PARAM).getValue();
      try {
        retrieveSearchQuery();
      } catch (Exception e) {
        LOG.error("Can't read elasticsearch search query from path {}", searchQueryFilePath, e);
      }
    }
  }

  public Collection<DocumentFileSearchResult> search(Identity userIdentity,
                                                     String workspace,
                                                     String path,
                                                     DocumentNodeFilter filter,
                                                     int offset,
                                                     int limit,
                                                     String sortField,
                                                     String sortDirection) {
    return search(userIdentity, workspace, List.of(path), filter, offset, limit, sortField, sortDirection);
  }

  public Collection<DocumentFileSearchResult> search(Identity userIdentity,
                                                     String workspace,
                                                     List<String> paths,
                                                     DocumentNodeFilter filter,
                                                     int offset,
                                                     int limit,
                                                     String sortField,
                                                     String sortDirection) {
    return search(userIdentity, workspace, paths, Collections.emptyList(), filter, offset, limit, sortField, sortDirection);
  }

  /**
   * Searches the files under the given folders and, in the same query, the
   * given files themselves.
   *
   * @param folderPaths JCR paths of the folders whose descendants are searched
   * @param filePaths JCR paths of files searched as such, matched on their
   *          exact path: the target of a shortcut to a file, which no folder
   *          path covers
   */
  public Collection<DocumentFileSearchResult> search(Identity userIdentity, // NOSONAR
                                                     String workspace,
                                                     List<String> folderPaths,
                                                     List<String> filePaths,
                                                     DocumentNodeFilter filter,
                                                     int offset,
                                                     int limit,
                                                     String sortField,
                                                     String sortDirection) {
    if (userIdentity == null) {
      throw new IllegalArgumentException("Viewer identity is mandatory");
    }
    if (offset < 0) {
      throw new IllegalArgumentException("Offset must be positive");
    }
    if (limit < 0) {
      throw new IllegalArgumentException("Limit must be positive");
    }
    if (StringUtils.isBlank(filter.getQuery()) && BooleanUtils.isFalse(filter.getFavorites())
        && StringUtils.isEmpty(filter.getFileTypes())
        && filter.getAfterDate() == null && filter.getBeforeDate() == null && filter.getMaxSize() == null
        && filter.getMinSize() == null) {
      throw new IllegalArgumentException("Filter term is mandatory");
    }
    switch (sortField) {
      case "lastUpdatedDate" :
        sortField = "lastUpdatedDate";
        break;
      case "title" :
        sortField = "title.raw";
        break;
      case "fileSizeWithVersions" :
        sortField = "fileSizeWithVersions";
        break;
      default:
        sortField = "_score";
    }

    String esQuery = buildQueryStatement(userIdentity,
                                         workspace,
                                         folderPaths,
                                         filePaths,
                                         filter,
                                         sortField,
                                         sortDirection,
                                         false,
                                         offset,
                                         limit);
    String jsonResponse = this.client.sendRequest(esQuery, this.index);
    return buildResult(jsonResponse);
  }

  @SuppressWarnings("rawtypes")
  public String getFileContentAsText(String documentId) { // NOSONAR
    String jsonResponse = this.client.sendRequest(SEARCH_DOCUMENT_BY_ID_PATTERN.formatted(StorageUtils.escapeJsonValue(documentId)), this.index);
    JSONParser parser = new JSONParser();
    Map json;
    try {
      json = (Map) parser.parse(jsonResponse);
      if (json.containsKey("hits")) {
        JSONObject jsonResult = (JSONObject) json.get("hits");
        if (jsonResult != null && jsonResult.containsKey("hits")) {
          JSONArray jsonHits = (JSONArray) jsonResult.get("hits");
          if (jsonHits != null && jsonHits.size() == 1) {
            JSONObject jsonObject = (JSONObject) jsonHits.getFirst();
            return getJsonString(jsonObject, 0, "_source", "attachment", "content");
          }
        }
      }
      return null;
    } catch (ParseException e) {
      throw new ElasticSearchException("Unable to parse JSON response for Document", e);
    }
  }

  private static String getJsonString(JSONObject jsonObject, int index, String ...paths) {
    String attrName = paths[index];
    if (jsonObject != null && jsonObject.containsKey(attrName)) {
      if (index == paths.length - 1) {
        return (String) jsonObject.get(attrName);
      } else {
        return getJsonString((JSONObject) jsonObject.get(attrName), index + 1, paths);
      }
    }
    return null;
  }

  public long getTotalSize(Identity userIdentity, String workspace, String path) {
    return getTotalSize(userIdentity, workspace, List.of(path));
  }

  public long getTotalSize(Identity userIdentity, String workspace, List<String> paths) {
    if (userIdentity == null) {
      throw new IllegalArgumentException("Viewer identity is mandatory");
    }
    String esQuery = buildQueryStatement(userIdentity,
                                         workspace,
                                         paths,
                                         Collections.emptyList(),
                                         new DocumentTimelineFilter(),
                                         "lastUpdatedDate",
                                         "ASC",
                                         true,
                                         0,
                                         0);
    String jsonResponse = this.client.sendRequest(esQuery, this.index);
    try {
      JSONParser parser = new JSONParser();
      Map json;
      try {
        json = (Map) parser.parse(jsonResponse);
      } catch (ParseException e) {
        throw new ElasticSearchException("Unable to parse JSON response", e);
      }
      JSONObject jsonResult = (JSONObject) json.get("aggregations");
      jsonResult = (JSONObject) jsonResult.get("total_size");
      return ((Double) jsonResult.get("value")).longValue();
    } catch (Exception e) {
      throw new ElasticSearchException("Unable to get documents size", e);
    }
  }

  public String getLimit(int limit) {
    if (limit > 0) {
      return "\"size\":" + limit + ",";
    } else
      return "";
  }

  private String buildQueryStatement(Identity userIdentity, // NOSONAR
                                     String workspace,
                                     List<String> folderPaths,
                                     List<String> filePaths,
                                     DocumentNodeFilter filter,
                                     String sortField,
                                     String sortDirection,
                                     boolean getTotalSize,
                                     int offset,
                                     int limit) {
    Map<String, List<String>> metadataFilters =
                                              buildMetadatasFilter(filter,
                                                                   identityManager.getOrCreateIdentity(OrganizationIdentityProvider.NAME,
                                                                                                       userIdentity.getUserId()));
    String termQuery = buildTermQueryStatement(filter.getQuery(), BooleanUtils.isTrue(filter.isExtendedSearch()));
    String favoriteQuery = buildFavoriteQueryStatement(metadataFilters.get(FavoriteService.METADATA_TYPE.getName()));
    String categoryQuery = buildCategoryIdQueryStatement(filter);
    // Filled in one pass, so that no inserted value is scanned for placeholders again.
    return StorageUtils.fillQueryTemplate(retrieveSearchQuery(),
                                          Map.ofEntries(Map.entry("term_query", termQuery),
                                                        Map.entry("favorite_query", favoriteQuery),
                                                        Map.entry("category_query", categoryQuery),
                                                        Map.entry("permissions", getPermissionFilter(userIdentity)),
                                                        Map.entry("fileTypes_query", getFileTypesQuery(filter)),
                                                        Map.entry("size_query", getSizeQuery(filter)),
                                                        Map.entry("date_query", getDatesQuery(filter)),
                                                        Map.entry("path_filter", buildPathFilter(folderPaths, filePaths)),
                                                        Map.entry("workspace", workspace),
                                                        Map.entry("size_agg", getSizeAgg(getTotalSize)),
                                                        Map.entry("sort_field", sortField),
                                                        Map.entry("sort_direction", sortDirection),
                                                        Map.entry("offset", String.valueOf(offset)),
                                                        Map.entry("limit", getLimit(limit))));
  }

  private String buildPathFilter(List<String> folderPaths, List<String> filePaths) {
    StringBuilder sb = new StringBuilder();
    sb.append("{\n");
    sb.append("  \"bool\": {\n");
    sb.append("    \"should\": [\n");
    for (int i = 0; i < folderPaths.size(); i++) {
      String path = folderPaths.get(i);
      if (StringUtils.isNotEmpty(path) && !path.endsWith("/")) {
        path += "/";
      }
      if (i > 0) {
        sb.append(",\n");
      }
      sb.append("      {\n");
      sb.append("        \"prefix\": {\n");
      sb.append("          \"path\": {\n");
      sb.append("            \"value\": ").append(toJsonString(path)).append("\n");
      sb.append("          }\n");
      sb.append("        }\n");
      sb.append("      }");
    }
    if (CollectionUtils.isNotEmpty(filePaths)) {
      if (!folderPaths.isEmpty()) {
        sb.append(",\n");
      }
      sb.append("      {\n");
      sb.append("        \"terms\": {\n");
      sb.append("          \"path\": [")
        .append(filePaths.stream().map(DocumentSearchServiceConnector::toJsonString).collect(Collectors.joining(",")))
        .append("]\n");
      sb.append("        }\n");
      sb.append("      }");
    }
    sb.append("\n");
    sb.append("    ],\n");
    sb.append("    \"minimum_should_match\": 1\n");
    sb.append("  }\n");
    sb.append("}");
    return sb.toString();
  }

  /**
   * A JCR name may hold a double quote or a backslash, which would end the
   * JSON string of a path written as is and make the whole query invalid.
   */
  private static String toJsonString(String value) {
    StringBuilder sb = new StringBuilder(value.length() + 2).append('"');
    for (char c : value.toCharArray()) {
      if (c == '"' || c == '\\') {
        sb.append('\\').append(c);
      } else if (c < 0x20) {
        sb.append(String.format("\\u%04x", (int) c));
      } else {
        sb.append(c);
      }
    }
    return sb.append('"').toString();
  }

  private String getFileTypesQuery(DocumentNodeFilter filter) {

    List<String> types = filter.getMimeTypes();
    if (CollectionUtils.isEmpty(types) && StringUtils.isNotEmpty(filter.getFileTypes())) {
      types = new ArrayList<>();
      for (String type : filter.getFileTypes().split(",")) {
        List<String> mimeTypes = FILE_TYPE_MIME_TYPES.get(type.toUpperCase(Locale.ROOT));
        if (mimeTypes == null) {
          // a name that is none of the file types adds no mime type: with no other, the search is not restricted by type
          LOG.debug("Ignoring the unknown file type {}", type);
        } else {
          types.addAll(mimeTypes);
        }
      }
    }
    if (CollectionUtils.isNotEmpty(types)) {
      return "{\n" +
          "   \"bool\":{\n" +
          "      \"should\":[\n" +
          "          {\n" +
          "           \"terms\":{\n" +
          "               \"fileType\":[\n" +
          types.stream().map(type -> "\"" + StorageUtils.escapeJsonValue(type) + "\"").collect(Collectors.joining(",")) +
          "]\n" +
          "            }\n" +
          "         }\n" +
          "      ]\n" +
          "   }\n" +
          "},\n";
    } else {
      return "";
    }
  }

  private String getSizeQuery(DocumentNodeFilter filter) {
    if (filter.getMinSize() != null || filter.getMaxSize() != null) {
      List<String> sizes = new ArrayList<>();
      if (filter.getMinSize() != null) {
        sizes.add("\"gte\": " + filter.getMinSize().longValue() * 1024 * 1024);
      }
      if (filter.getMaxSize() != null) {
        sizes.add("\"lte\": " + filter.getMaxSize().longValue() * 1024 * 1024);
      }
      return "{\n" +
              "   \"bool\":{\n" +
              "      \"should\":[\n" +
              "         {\n" +
              "           \"range\": {\n" +
              "             \"fileSize\": {\n" +
              sizes.stream().collect(Collectors.joining(",")) +
              "             }\n" +
              "        }\n" +
              "      }\n" +
              "    ]\n" +
              "  }\n" +
              "},\n";
    }
    return "";
  }

  private String getDatesQuery(DocumentNodeFilter filter) {
    if (filter.getAfterDate() != null || filter.getBeforeDate() != null) {
      List<String> dates = new ArrayList<>();
      if (filter.getAfterDate() != null) {
        dates.add("\"gte\": " + filter.getAfterDate());
      }
      if (filter.getBeforeDate() != null) {
        dates.add("\"lte\": " + filter.getBeforeDate());
      }
      return "{\n" +
              "   \"bool\":{\n" +
              "      \"should\":[\n" +
              "         {\n" +
              "           \"range\": {\n" +
              "             \"lastUpdatedDate\": {\n" +
              dates.stream().collect(Collectors.joining(",")) +
              "             }\n" +
              "        }\n" +
              "      }\n" +
              "    ]\n" +
              "  }\n" +
              "},\n";
    }
    return "";
  }

  private String getSizeAgg(boolean getTotalSize) {
    if (getTotalSize) {
      return "\"aggs\": {\n" + "      \"total_size\": { \"sum\": { \"field\": \"fileSizeWithVersions\" } }\n" + "    },";
    }
    return "";
  }
  private String getPermissionFilter(org.exoplatform.services.security.Identity userIdentity) {
    StringBuilder permissionSB = new StringBuilder();
    Set<String> membershipSet = getUserMemberships(userIdentity);
    String userId = StorageUtils.escapeJsonValue(userIdentity.getUserId());
    if (!membershipSet.isEmpty()) {
      String memberships = StorageUtils.escapeJsonValue(StringUtils.join(membershipSet.toArray(new String[membershipSet.size()]),
                                                                         "|"));
      permissionSB.append("{\n")
                  .append("  \"term\" : { \"permissions\" : \"")
                  .append(userId)
                  .append("\" }\n")
                  .append("},\n")
                  .append("{\n")
                  .append("  \"term\" : { \"permissions\" : \"")
                  .append(IdentityConstants.ANY)
                  .append("\" }\n")
                  .append("},\n")
                  .append("{\n")
                  .append("  \"regexp\" : { \"permissions\" : \"")
                  .append(memberships)
                  .append("\" }\n")
                  .append("}");
    } else {
      permissionSB.append("{\n")
                  .append("  \"term\" : { \"permissions\" : \"")
                  .append(userId)
                  .append("\" }\n")
                  .append("},\n")
                  .append("{\n")
                  .append("  \"term\" : { \"permissions\" : \"")
                  .append(IdentityConstants.ANY)
                  .append("\" }\n")
                  .append("}");
    }
    return permissionSB.toString();
  }

  private Set<String> getUserMemberships(org.exoplatform.services.security.Identity userIdentity) {

    if (userIdentity == null) {
      throw new IllegalStateException("No Identity found: ConversationState.getCurrent().getIdentity() is null");
    }
    if (userIdentity.getMemberships() == null) {
      throw new IllegalStateException("No Membership found: ConversationState.getCurrent().getIdentity().getMemberships() is null");
    }
    Set<String> entries = new HashSet<>();
    for (MembershipEntry entry : userIdentity.getMemberships()) {
      String group = quoteRegexp(entry.getGroup());
      if (entry.getMembershipType().equals(MembershipEntry.ANY_TYPE)) {
        entries.add(".*:" + group);
      } else {
        entries.add(quoteRegexp(entry.getMembershipType()) + ":" + group);
        entries.add("*:" + group);
      }
    }
    return entries;
  }

  /**
   * Escapes the characters of a membership type or of a group that a regular
   * expression would read as its own syntax, so that it matches itself only.
   */
  private static String quoteRegexp(String value) {
    return REGEXP_METACHARACTERS.matcher(value).replaceAll("\\\\$0");
  }

  protected Collection<DocumentFileSearchResult> buildResult(String jsonResponse) {

    LOG.debug("Search Query response from ES : {} ", jsonResponse);

    Collection<DocumentFileSearchResult> results = new ArrayList<>();
    JSONParser parser = new JSONParser();

    Map json;
    try {
      json = (Map) parser.parse(jsonResponse);
    } catch (ParseException e) {
      throw new ElasticSearchException("Unable to parse JSON response", e);
    }

    JSONObject jsonResult = (JSONObject) json.get("hits");
    if (jsonResult != null) {
      JSONArray jsonHits = (JSONArray) jsonResult.get("hits");

      if (jsonHits != null) {
        for (Object jsonHit : jsonHits) {
          results.add(buildHit((JSONObject) jsonHit));
        }
      }
    }
    return results;
  }

  protected DocumentFileSearchResult buildHit(JSONObject jsonHit) {
    JSONObject hitSource = (JSONObject) jsonHit.get("_source");
    String title = getTitleFromJsonResult(hitSource);
    String url = getUrlFromJsonResult(hitSource);
    Long lastUpdatedDate = getUpdatedDateFromResult(hitSource);
    if (lastUpdatedDate == null)
      lastUpdatedDate = new Date().getTime();
    Double score = (Double) jsonHit.get("_score");
    // Get the excerpt
    JSONObject hitHighlight = (JSONObject) jsonHit.get("highlight");
    Map<String, List<String>> excerpts = new HashMap<>();
    StringBuilder excerpt = new StringBuilder();
    if (hitHighlight != null) {
      Iterator<?> keys = hitHighlight.keySet().iterator();
      while (keys.hasNext()) {
        String key = (String) keys.next();
        JSONArray highlights = (JSONArray) hitHighlight.get(key);

        @SuppressWarnings({ "unchecked", "rawtypes" })
        List<String> excerptsList = (List<String>) ((ArrayList) highlights).stream() // NOSONAR
                                                                           .map(Object::toString)
                                                                           .collect(Collectors.toList());
        excerpts.put(key, excerptsList);
        excerpt.append("... ").append(StringUtils.join(excerptsList, "..."));
      }
    }

    LOG.debug("Excerpt extract from ES response : {}", excerpt.toString());

    SearchResult searchResult = new SearchResult(url,
                                                 title,
                                                 excerpts,
                                                 excerpt.toString(),
                                                 null,
                                                 null,
                                                 lastUpdatedDate,
                                                 score.longValue());
    String id = (String) jsonHit.get("_id");
    String workspace = (String) hitSource.get("workspace");
    String nodePath = (String) hitSource.get("path");
    return new DocumentFileSearchResult(searchResult, id, workspace, nodePath);
  }

  protected Long getUpdatedDateFromResult(JSONObject hitSource) {
    Object date = hitSource.get("lastUpdatedDate");
    if (date instanceof Long) {
      return (Long) date;
    } else if (date != null) {
      try {
        return Long.parseLong(date.toString());
      } catch (Exception ex) {
        LOG.error("Can not parse updatedDate field as Long {}", date);
      }
    }
    return null;
  }

  protected String getUrlFromJsonResult(JSONObject hitSource) {
    return (String) hitSource.get("url");
  }

  protected String getTitleFromJsonResult(JSONObject hitSource) {
    return (String) hitSource.get("title");
  }

  /**
   * Escapes the characters of the query syntax with one backslash each. The
   * result is query text, not JSON: it is written into the request through
   * {@link StorageUtils#escapeJsonValue(String)}.
   */
  protected String escapeReservedCharacters(String query) {
    return StringUtils.isNotEmpty(query) ? query.replaceAll("[" + Pattern.quote("+-=&|><!(){}\\[\\]^\"~*?:\\/") + "]",
                                                            Matcher.quoteReplacement("\\") + "$0")
                                         : query;
  }

  private String buildTermQueryStatement(String term, boolean extendedSearch) {
    if (StringUtils.isBlank(term)) {
      return "";
    }
    if (term.startsWith("#")) {
      term = term.substring(1);
    }
    String originalTerm = term;
    term = escapeReservedCharacters(term);
    String escapedQueryWithAndOperator = buildEscapedQueryWithAndOperator(term);
    boolean isEscapedReservedCharactersTerm = !originalTerm.equals(term);
    boolean isEscapedQueryWithAndOperator = !escapedQueryWithAndOperator.equals(term);
    if (!extendedSearch) {
      // If the reserved characters are escaped we will escape also the * character in the search query term.
      StringBuilder inputSplittedValue = new StringBuilder();
      String[] splittedValue = term.split(" ");
        for (int i = 0; i < splittedValue.length; i++) {
          if (StringUtils.isNotBlank(splittedValue[i])) {
            if (i!=0) {
              inputSplittedValue.append(" AND ");
            }
            inputSplittedValue.append("(");
            String replaceSpecialCharInputValue = replaceSpecialCharInputValue(splittedValue[i]);
            inputSplittedValue.append(replaceSpecialCharInputValue);
            String inputWithAsteriskStr = ASTERISK_STR.concat(replaceSpecialCharInputValue).concat(ASTERISK_STR);
            inputSplittedValue.append(" OR ").append(inputWithAsteriskStr);
            inputSplittedValue.append(")");
          }
        }
      return SEARCH_QUERY_TERM.replace(QUERY_TAG_TERM, StorageUtils.escapeJsonValue(inputSplittedValue.toString()));
    }
    if (isEscapedReservedCharactersTerm && !isEscapedQueryWithAndOperator) {
      // the template is JSON text: "\\*" is the escaped asterisk of the query
      return EXTENDED_SEARCH_QUERY_TERM.replace("*", "\\\\*").replace(QUERY_TAG_TERM, StorageUtils.escapeJsonValue(term));
    }
    return EXTENDED_SEARCH_QUERY_TERM.replace(QUERY_TAG_TERM, StorageUtils.escapeJsonValue(escapedQueryWithAndOperator));
  }

  private String retrieveSearchQuery() {
    if (StringUtils.isBlank(this.searchQuery) || PropertyManager.isDevelopping()) {
      try {
        InputStream queryFileIS = this.configurationManager.getInputStream(searchQueryFilePath);
        this.searchQuery = IOUtil.getStreamContentAsString(queryFileIS);
      } catch (Exception e) {
        throw new IllegalStateException("Error retrieving search query from file: " + searchQueryFilePath, e);
      }
    }
    return this.searchQuery;
  }

  private String buildFavoriteQueryStatement(List<String> values) {
    if (CollectionUtils.isEmpty(values)) {
      return "";
    }
    return new StringBuilder().append("{\"terms\":{")
                              .append("\"metadatas.favorites.metadataName.keyword\": [\"")
                              .append(StringUtils.join(values, "\",\""))
                              .append("\"]}},")
                              .toString();
  }

  private String buildCategoryIdQueryStatement(DocumentNodeFilter filter) {
    List<Long> include = new ArrayList<>(filter.getCategoryIds() != null
            ? new ArrayList<>(filter.getCategoryIds())
            : Collections.emptyList());

    List<Long> exclude = filter.getExcludedCategoryIds() != null
            ? new ArrayList<>(filter.getExcludedCategoryIds())
            : Collections.emptyList();

    // Remove excluded IDs from include list
    include.removeAll(exclude);
    boolean hasInclude = org.apache.commons.collections4.CollectionUtils.isNotEmpty(filter.getCategoryIds());
    boolean hasExclude = org.apache.commons.collections4.CollectionUtils.isNotEmpty(filter.getExcludedCategoryIds());

    if (!hasInclude && !hasExclude) {
      return StringUtils.EMPTY;
    }

    if (hasInclude && hasExclude) {
      return CATEGORY_INCLUDE_EXCLUDE_QUERY.replace("@categoryIds@", StringUtils.join(filter.getCategoryIds(), ","))
              .replace("@excludedCategoryIds@",
                      StringUtils.join(filter.getExcludedCategoryIds(), ","));
    }

    if (hasInclude) {
      return CATEGORY_IDS_QUERY.replace("@categoryIds@", StringUtils.join(filter.getCategoryIds(), ","));
    }

    return EXCLUDE_CATEGORY_IDS_QUERY.replace("@excludedCategoryIds@", StringUtils.join(filter.getExcludedCategoryIds(), ","));
  }

  private Map<String, List<String>> buildMetadatasFilter(DocumentNodeFilter filter,
                                                         org.exoplatform.social.core.identity.model.Identity userIdentity) {
    Map<String, List<String>> metadataFilters = new HashMap<>();
    if (BooleanUtils.isTrue(filter.getFavorites())) {
      metadataFilters.put(FavoriteService.METADATA_TYPE.getName(), Collections.singletonList(userIdentity.getId()));
    }
    return metadataFilters;
  }
  protected String buildEscapedQueryWithAndOperator(String term) {
    List<String> queryParts = Arrays.asList(term.split(" "));
    if (queryParts.size() > 1) {
      StringBuilder escapedQueryWithAndOperator = new StringBuilder();
      String pattern = "[-+=&|><!(){}\\[\\]^\"*?:\\\\/]";
      Pattern regex = Pattern.compile(pattern);
      for (int i = 0 , j = 1 ; i < queryParts.size() && j < queryParts.size() ; i++ , j++) {
        Matcher matcher = regex.matcher(queryParts.get(i));
        Matcher nextMatcher = regex.matcher(queryParts.get(j));
        escapedQueryWithAndOperator.append(queryParts.get(i));
        if (matcher.find()){
          escapedQueryWithAndOperator.append("\\* AND ");
        } else {
          escapedQueryWithAndOperator.append("* AND ");
        }
        if (nextMatcher.find()) {
          escapedQueryWithAndOperator.append("\\*");
        } else {
          escapedQueryWithAndOperator.append("*");
        }
        if (j == queryParts.size() - 1) {
          escapedQueryWithAndOperator.append(queryParts.get(j));
          if (nextMatcher.find()){
            escapedQueryWithAndOperator.append("\\");
          }
        }
      }
      return escapedQueryWithAndOperator.toString();
    }
    return term;
  }

  private String replaceSpecialCharInputValue (String inputValue) {
    StringBuilder result = new StringBuilder();
    int i = 0;
    int j = 0;
    int numberLetterOrDigit = 0;
    for (char c : inputValue.toCharArray()) {
      if (!(Character.isLetterOrDigit(c) || !Character.isWhitespace(c))) {
        if ( j!=0 ) {
          result.append("\\").append(c);
        } else if ( i==0 ) {
          result.append(c);
          j++;
        } else {
          result.append(c);
          j=0;
        }
      } else {
        result.append(c);
        numberLetterOrDigit++;
        j=0;
      }
      i++;
    }
    if (numberLetterOrDigit == 0) {
      return "*";
    }
    return result.toString();
  }

}
