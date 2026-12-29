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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.elasticsearch.UncategorizedElasticsearchException;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.query.ByQueryResponse;
import org.springframework.data.elasticsearch.core.query.DeleteQuery;
import org.springframework.data.elasticsearch.core.query.types.ConflictsType;

import org.exoplatform.documents.storage.jcr.webdav.cache.elasticsearch.entity.WebDavItemEntity;
import org.exoplatform.documents.storage.jcr.webdav.entity.WebDavPathMappingEntity;

/**
 * The refusal of the creation of an existing index is built here in the shape
 * Spring Data gives it; that the engine's own answer has that shape is checked
 * by {@code WebDavMappingsMoverElasticsearchIT}.
 */
@ExtendWith(MockitoExtension.class)
class WebDavIndexInitializerTest {

  private static final String     ALREADY_EXISTS_BODY = "{\"error\":{\"type\":\"resource_already_exists_exception\"},"
      + "\"status\":400}";

  private static final String     OTHER_REFUSAL_BODY  = "{\"error\":{\"type\":\"illegal_argument_exception\"},"
      + "\"status\":400}";

  @Mock
  private ElasticsearchOperations elasticsearchOperations;

  @Mock
  private IndexOperations         indexOperations;

  @InjectMocks
  private WebDavIndexInitializer  indexInitializer;

  @BeforeEach
  void setUp() {
    lenient().when(elasticsearchOperations.indexOps(WebDavItemEntity.class)).thenReturn(indexOperations);
  }

  @Test
  void aMissingIndexIsCreatedWithItsMappingOnce() {
    indexInitializer.ensureIndex(WebDavItemEntity.class);
    indexInitializer.ensureIndex(WebDavItemEntity.class);

    InOrder inOrder = inOrder(indexOperations);
    inOrder.verify(indexOperations).exists();
    inOrder.verify(indexOperations).createWithMapping();
    inOrder.verifyNoMoreInteractions();
  }

  @Test
  void anExistingIndexIsLeftAsItIsAndAskedForOnce() {
    when(indexOperations.exists()).thenReturn(true);

    indexInitializer.ensureIndex(WebDavItemEntity.class);
    indexInitializer.ensureIndex(WebDavItemEntity.class);

    verify(indexOperations, times(1)).exists();
    verify(indexOperations, never()).createWithMapping();
  }

  @Test
  void theIndexOfAnotherEntityIsEnsuredOnItsOwn() {
    IndexOperations mappingsIndex = mock(IndexOperations.class);
    when(elasticsearchOperations.indexOps(WebDavPathMappingEntity.class)).thenReturn(mappingsIndex);

    indexInitializer.ensureIndex(WebDavItemEntity.class);
    indexInitializer.ensureIndex(WebDavPathMappingEntity.class);

    verify(indexOperations).createWithMapping();
    verify(mappingsIndex).createWithMapping();
  }

  @Test
  void aSearchServerThatDoesntAnswerIsAskedAgainAtTheNextUse() {
    when(indexOperations.exists()).thenThrow(new DataAccessResourceFailureException("Connection refused"))
                                  .thenReturn(false);

    assertThrows(DataAccessResourceFailureException.class, () -> indexInitializer.ensureIndex(WebDavItemEntity.class));
    indexInitializer.ensureIndex(WebDavItemEntity.class);

    verify(indexOperations).createWithMapping();
  }

  @Test
  void aFailedCreationIsTriedAgainAtTheNextUse() {
    when(indexOperations.createWithMapping()).thenThrow(new DataAccessResourceFailureException("Connection reset"))
                                             .thenReturn(true);

    assertThrows(DataAccessResourceFailureException.class, () -> indexInitializer.ensureIndex(WebDavItemEntity.class));
    indexInitializer.ensureIndex(WebDavItemEntity.class);

    verify(indexOperations, times(2)).createWithMapping();
  }

  @Test
  void anIndexCreatedByAnotherServerInTheMeantimeCountsAsCreated() {
    when(indexOperations.createWithMapping()).thenThrow(new UncategorizedElasticsearchException("[es/indices.create] failed",
                                                                                                400,
                                                                                                ALREADY_EXISTS_BODY,
                                                                                                null));

    indexInitializer.ensureIndex(WebDavItemEntity.class);
    indexInitializer.ensureIndex(WebDavItemEntity.class);

    verify(indexOperations, times(1)).exists();
    verify(indexOperations, times(1)).createWithMapping();
  }

  @Test
  void anyOtherRefusalOfTheCreationGoesUpAndIsTriedAgain() {
    when(indexOperations.createWithMapping()).thenThrow(new UncategorizedElasticsearchException("[es/indices.create] failed",
                                                                                                400,
                                                                                                OTHER_REFUSAL_BODY,
                                                                                                null));

    assertThrows(UncategorizedElasticsearchException.class, () -> indexInitializer.ensureIndex(WebDavItemEntity.class));
    assertThrows(UncategorizedElasticsearchException.class, () -> indexInitializer.ensureIndex(WebDavItemEntity.class));

    verify(indexOperations, times(2)).createWithMapping();
  }

  @Test
  void anIndexIsEmptiedPastTheDocumentsThatChangeMeanwhileThenOnceMore() {
    when(elasticsearchOperations.delete(any(DeleteQuery.class), eq(WebDavItemEntity.class))).thenReturn(deleted(3), deleted(1));

    indexInitializer.emptyIndex(WebDavItemEntity.class);

    ArgumentCaptor<DeleteQuery> query = ArgumentCaptor.forClass(DeleteQuery.class);
    verify(elasticsearchOperations, times(2)).delete(query.capture(), eq(WebDavItemEntity.class));
    for (DeleteQuery deletion : query.getAllValues()) {
      assertEquals(ConflictsType.Proceed, deletion.getConflicts());
      assertEquals(Boolean.TRUE, deletion.getRefresh());
    }
  }

  @Test
  void anEmptyIndexIsAskedForOnce() {
    when(elasticsearchOperations.delete(any(DeleteQuery.class), eq(WebDavItemEntity.class))).thenReturn(deleted(0));

    indexInitializer.emptyIndex(WebDavItemEntity.class);

    verify(elasticsearchOperations, times(1)).delete(any(DeleteQuery.class), eq(WebDavItemEntity.class));
  }

  private static ByQueryResponse deleted(long total) {
    return ByQueryResponse.builder().withTotal(total).build();
  }

}
