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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.convert.MappingElasticsearchConverter;
import org.springframework.data.elasticsearch.core.mapping.SimpleElasticsearchMappingContext;
import org.springframework.data.elasticsearch.repository.ElasticsearchRepository;
import org.springframework.data.elasticsearch.repository.support.ElasticsearchRepositoryFactory;

import org.exoplatform.documents.storage.jcr.webdav.cache.elasticsearch.dao.WebDavItemDao;
import org.exoplatform.documents.storage.jcr.webdav.cache.elasticsearch.entity.WebDavItemEntity;
import org.exoplatform.documents.storage.jcr.webdav.dao.WebDavPathMappingDao;
import org.exoplatform.documents.storage.jcr.webdav.entity.WebDavPathMappingEntity;

/**
 * The WebDAV repositories are built here by Spring Data's own factory, the one
 * {@code @EnableElasticsearchRepositories} uses, over a search server that
 * doesn't answer: their creation must ask it nothing
 */
class WebDavRepositoryCreationTest {

  private IndexOperations         indexOperations;

  private ElasticsearchOperations operations;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    indexOperations = mock(IndexOperations.class, invocation -> {
      throw new DataAccessResourceFailureException("Connection refused");
    });
    operations = mock(ElasticsearchOperations.class);
    MappingElasticsearchConverter converter = new MappingElasticsearchConverter(new SimpleElasticsearchMappingContext());
    when(operations.getElasticsearchConverter()).thenReturn(converter);
    when(operations.indexOps(any(Class.class))).thenReturn(indexOperations);
  }

  @Test
  void creatingTheWebDavRepositoriesAsksTheSearchServerNothing() {
    ElasticsearchRepositoryFactory factory = new ElasticsearchRepositoryFactory(operations);

    factory.getRepository(WebDavItemDao.class);
    factory.getRepository(WebDavPathMappingDao.class);

    verifyNoInteractions(indexOperations);
  }

  /**
   * Shows that the harness above sees the call an entity that keeps
   * {@code createIndex} makes at its repository's creation
   */
  @Test
  void creatingARepositoryOfAnEntityThatKeepsTheDefaultAsksTheSearchServer() {
    ElasticsearchRepositoryFactory factory = new ElasticsearchRepositoryFactory(operations);

    assertThrows(RuntimeException.class, () -> factory.getRepository(DefaultDao.class));

    verify(indexOperations).exists();
  }

  @Test
  void neitherWebDavEntityAsksForItsIndexAtCreation() {
    assertFalse(WebDavItemEntity.class.getAnnotation(Document.class).createIndex());
    assertFalse(WebDavPathMappingEntity.class.getAnnotation(Document.class).createIndex());
  }

  @Document(indexName = "default_create_index")
  public static class DefaultEntity {
    @Id
    private String id;
  }

  public interface DefaultDao extends ElasticsearchRepository<DefaultEntity, String> {
  }

}
