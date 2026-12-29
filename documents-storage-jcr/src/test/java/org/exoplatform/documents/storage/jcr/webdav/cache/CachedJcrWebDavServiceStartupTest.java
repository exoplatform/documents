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
package org.exoplatform.documents.storage.jcr.webdav.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.jcr.observation.ObservationManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.query.ByQueryResponse;
import org.springframework.data.elasticsearch.core.query.DeleteQuery;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.documents.storage.jcr.webdav.cache.elasticsearch.dao.WebDavItemDao;
import org.exoplatform.documents.storage.jcr.webdav.cache.elasticsearch.entity.WebDavItemEntity;
import org.exoplatform.documents.storage.jcr.webdav.cache.elasticsearch.entity.WebDavItemUserPropertiesEntity;
import org.exoplatform.documents.storage.jcr.webdav.cache.listener.WebDavCacheUpdaterAction;
import org.exoplatform.documents.storage.jcr.webdav.index.WebDavIndexInitializer;
import org.exoplatform.documents.storage.jcr.webdav.plugin.WebdavReadCommandHandler;
import org.exoplatform.documents.storage.jcr.webdav.plugin.WebdavWriteCommandHandler;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.jcr.impl.RepositoryServiceImpl;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The startup of {@link CachedJcrWebDavService} over the real
 * {@link WebDavIndexInitializer}: what it asks of the search server, at startup
 * and, when the server didn't answer then, at the next uses of the cache
 */
@ExtendWith(MockitoExtension.class)
class CachedJcrWebDavServiceStartupTest {

  private static final String         JCR_PATH  = "/Users/john/Private/Documents/report.docx";

  private static final String         USERNAME  = "john";

  private static final String         WORKSPACE = "collaboration";

  @Mock(answer = Answers.RETURNS_DEEP_STUBS)
  private RepositoryServiceImpl       repositoryService;

  @Mock
  private WebDavItemDao               webDavItemDao;

  @Mock
  private ElasticsearchOperations     elasticsearchOperations;

  @Mock
  private IndexOperations             indexOperations;

  private CachedJcrWebDavService      service;

  private Logger                      logger;

  private ListAppender<ILoggingEvent> logs;

  @BeforeEach
  void setUp() throws Exception {
    // the system session that registers the cache's listeners at startup
    lenient().when(repositoryService.getDefaultRepository().getConfiguration().getDefaultWorkspaceName()).thenReturn(WORKSPACE);
    lenient().when(elasticsearchOperations.indexOps(WebDavItemEntity.class)).thenReturn(indexOperations);
    lenient().when(elasticsearchOperations.delete(any(DeleteQuery.class), eq(WebDavItemEntity.class)))
             .thenReturn(ByQueryResponse.builder().build());
    WebDavIndexInitializer indexInitializer = new WebDavIndexInitializer();
    ReflectionTestUtils.setField(indexInitializer, "elasticsearchOperations", elasticsearchOperations);
    service = new CachedJcrWebDavService(mock(WebdavReadCommandHandler.class),
                                         mock(WebdavWriteCommandHandler.class),
                                         repositoryService,
                                         mock(UserACL.class),
                                         webDavItemDao,
                                         indexInitializer);
    logger = (Logger) LoggerFactory.getLogger(CachedJcrWebDavService.class);
    logs = new ListAppender<>();
    logs.start();
    logger.addAppender(logs);
  }

  @AfterEach
  void tearDown() {
    logger.detachAppender(logs);
  }

  @Test
  void theStartupGoesOnAndWarnsOnceWhenTheSearchServerDoesntAnswer() throws Exception {
    when(indexOperations.exists()).thenThrow(new DataAccessResourceFailureException("Connection refused"));

    service.init();

    assertEquals(1, warnings().size());
    verify(elasticsearchOperations, never()).delete(any(DeleteQuery.class), eq(WebDavItemEntity.class));
    ObservationManager observation = repositoryService.getDefaultRepository()
                                                      .getSystemSession(WORKSPACE)
                                                      .getWorkspace()
                                                      .getObservationManager();
    verify(observation, times(WebDavCacheUpdaterAction.SUPPORTED_PATHS.size())).addEventListener(any(),
                                                                                                anyInt(),
                                                                                                anyString(),
                                                                                                anyBoolean(),
                                                                                                any(),
                                                                                                any(),
                                                                                                anyBoolean());
  }

  @Test
  void theStartupCreatesTheIndexThenEmptiesTheCache() {
    service.init();

    InOrder inOrder = inOrder(indexOperations, elasticsearchOperations);
    inOrder.verify(indexOperations).createWithMapping();
    inOrder.verify(elasticsearchOperations).delete(any(DeleteQuery.class), eq(WebDavItemEntity.class));
    assertEquals(0, warnings().size());
  }

  @Test
  void theCacheIsEmptiedOnceBeforeItsFirstUseWhenItCouldNotBeAtStartup() {
    when(indexOperations.exists()).thenThrow(new DataAccessResourceFailureException("Connection refused"))
                                  .thenReturn(false);
    service.init();

    service.clearCache(JCR_PATH, false);

    InOrder inOrder = inOrder(indexOperations, elasticsearchOperations, webDavItemDao);
    inOrder.verify(indexOperations).createWithMapping();
    inOrder.verify(elasticsearchOperations).delete(any(DeleteQuery.class), eq(WebDavItemEntity.class));
    inOrder.verify(webDavItemDao).findAllByJcrPath(JCR_PATH);

    service.clearCache(JCR_PATH, false);
    verify(elasticsearchOperations, times(1)).delete(any(DeleteQuery.class), eq(WebDavItemEntity.class));
    verify(indexOperations, times(1)).createWithMapping();
  }

  @Test
  void aReadThatIsTheFirstUseOfTheCacheEmptiesItBeforeItReads() {
    when(indexOperations.exists()).thenThrow(new DataAccessResourceFailureException("Connection refused"))
                                  .thenReturn(false);
    WebDavItemEntity row = new WebDavItemEntity();
    row.setFile(true);
    row.setUserProperties(List.of(new WebDavItemUserPropertiesEntity(USERNAME, List.of())));
    when(webDavItemDao.findById(anyString())).thenReturn(Optional.of(row));
    service.init();

    assertTrue(service.isFile("/drive/report.docx", USERNAME));

    InOrder inOrder = inOrder(indexOperations, elasticsearchOperations, webDavItemDao);
    inOrder.verify(indexOperations).createWithMapping();
    inOrder.verify(elasticsearchOperations).delete(any(DeleteQuery.class), eq(WebDavItemEntity.class));
    inOrder.verify(webDavItemDao).findById(anyString());
  }

  @Test
  void aFailedEmptyingGoesUpAndIsTriedAgainAtTheNextUse() {
    DataAccessResourceFailureException failure = new DataAccessResourceFailureException("Read timed out");
    when(elasticsearchOperations.delete(any(DeleteQuery.class), eq(WebDavItemEntity.class))).thenThrow(failure)
                                                                                           .thenThrow(failure)
                                                                                           .thenReturn(ByQueryResponse.builder().build());
    service.init();
    assertEquals(1, warnings().size());

    assertThrows(DataAccessResourceFailureException.class, () -> service.clearCache(JCR_PATH, false));
    verify(webDavItemDao, never()).findAllByJcrPath(anyString());

    service.clearCache(JCR_PATH, false);
    service.clearCache(JCR_PATH, false);
    verify(elasticsearchOperations, times(3)).delete(any(DeleteQuery.class), eq(WebDavItemEntity.class));
  }

  @Test
  void aUseDoesntWaitForTheEmptyingAnotherOneHasStarted() throws Exception {
    CountDownLatch emptying = new CountDownLatch(1);
    CountDownLatch answer = new CountDownLatch(1);
    AtomicInteger calls = new AtomicInteger();
    when(elasticsearchOperations.delete(any(DeleteQuery.class), eq(WebDavItemEntity.class))).thenAnswer(invocation -> {
      int call = calls.incrementAndGet();
      if (call == 1) {
        throw new DataAccessResourceFailureException("Connection refused");
      } else if (call == 2) {
        emptying.countDown();
        answer.await(30, TimeUnit.SECONDS);
      }
      return ByQueryResponse.builder().build();
    });
    service.init();

    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      Future<?> slowUse = executor.submit(() -> service.clearCache(JCR_PATH, false));
      assertTrue(emptying.await(10, TimeUnit.SECONDS));

      executor.submit(() -> service.clearCache(JCR_PATH, false)).get(10, TimeUnit.SECONDS);

      verify(webDavItemDao).findAllByJcrPath(JCR_PATH);
      answer.countDown();
      slowUse.get(10, TimeUnit.SECONDS);
    } finally {
      answer.countDown();
      executor.shutdownNow();
    }
  }

  private List<ILoggingEvent> warnings() {
    return logs.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
  }

}
