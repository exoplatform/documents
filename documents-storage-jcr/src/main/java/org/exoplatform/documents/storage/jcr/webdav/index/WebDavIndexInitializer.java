/**
 * Copyright (C) 2026 eXo Platform SAS
 *
 * This program is free software: you can redistribute it and/or modify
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
package org.exoplatform.documents.storage.jcr.webdav.index;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.elasticsearch.UncategorizedElasticsearchException;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.query.ByQueryResponse;
import org.springframework.data.elasticsearch.core.query.DeleteQuery;
import org.springframework.data.elasticsearch.core.query.Query;
import org.springframework.data.elasticsearch.core.query.types.ConflictsType;
import org.springframework.stereotype.Component;

/**
 * Creates the index of a WebDAV repository, with the mapping its entity
 * declares, before this server first reads or writes it. The entities keep
 * {@code createIndex = false}, so that no repository calls the search server
 * while the beans are created and the platform starts while the search server
 * doesn't answer. A save into a missing index would instead create it with
 * guessed field types. It also empties an index.
 */
@Component
public class WebDavIndexInitializer {

  /**
   * The search server's error type for the creation of an index that exists
   */
  private static final String     ALREADY_EXISTS = "resource_already_exists_exception";

  private final Set<Class<?>>     existingIndexes = ConcurrentHashMap.newKeySet();

  @Autowired
  private ElasticsearchOperations elasticsearchOperations;

  /**
   * Creates the index of an entity when it's missing. After a success, this
   * server doesn't ask the search server again for that entity. A failure isn't
   * remembered: the next call tries again. Concurrent callers don't wait for one
   * another, since a call to an unreachable search server lasts until it times
   * out. When several callers, or several servers, create the index at once, the
   * search server accepts one creation and refuses the others because the index
   * exists, which counts as created too.
   *
   * @param entityClass entity whose {@code @Document} names the index
   */
  public void ensureIndex(Class<?> entityClass) {
    if (existingIndexes.contains(entityClass)) {
      return;
    }
    IndexOperations indexOperations = elasticsearchOperations.indexOps(entityClass);
    if (!indexOperations.exists()) {
      try {
        indexOperations.createWithMapping();
      } catch (UncategorizedElasticsearchException e) {
        if (!StringUtils.contains(e.getResponseBody(), ALREADY_EXISTS)) {
          throw e;
        }
      }
    }
    existingIndexes.add(entityClass);
  }

  /**
   * Deletes every document of an index, visibly to the next search. It goes on
   * past a document that changes meanwhile, which stays, so that callers or
   * servers emptying the index at once don't fail one another. When it finds
   * documents, it deletes once more: a folder saved during the first deletion
   * would stay without the documents of its children.
   *
   * @param entityClass entity whose {@code @Document} names the index
   */
  public void emptyIndex(Class<?> entityClass) {
    if (deleteEveryDocument(entityClass).getTotal() > 0) {
      deleteEveryDocument(entityClass);
    }
  }

  private ByQueryResponse deleteEveryDocument(Class<?> entityClass) {
    return elasticsearchOperations.delete(DeleteQuery.builder(Query.findAll())
                                                     .withConflicts(ConflictsType.Proceed)
                                                     .withRefresh(true)
                                                     .build(),
                                          entityClass);
  }

}
