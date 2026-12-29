/*
 * Copyright (C) 2026 eXo Platform SAS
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
package org.exoplatform.documents.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URL;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.MockedStatic;

import org.exoplatform.container.configuration.ConfigurationUnmarshaller;
import org.exoplatform.container.xml.Configuration;
import org.exoplatform.documents.model.DocumentsSize;
import org.exoplatform.documents.model.DocumentsSizeFigures;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.services.cache.CacheMode;
import org.exoplatform.services.cache.CacheService;
import org.exoplatform.services.cache.ExoCache;
import org.exoplatform.services.cache.ExoCacheConfig;
import org.exoplatform.services.cache.concurrent.ConcurrentFIFOExoCache;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Authenticator;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.thumbnail.ImageThumbnailService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.analytics.api.service.AnalyticsService;
import io.meeds.analytics.model.StatisticData;
import io.meeds.analytics.model.filter.AnalyticsFilter;
import io.meeds.analytics.model.filter.search.AnalyticsFieldFilter;
import io.meeds.analytics.utils.AnalyticsUtils;

/**
 * The size of a drive read today is kept: the statistics are asked for it once,
 * until a new figure is computed or the day changes.
 */
class DocumentFileServiceSizeTest {

  private static final long                        JOHN  = 2;

  private static final long                        SALES = 3;

  private static final long                        MARY  = 7;

  private final AnalyticsService                   analyticsService = mock(AnalyticsService.class);

  private final DocumentFileStorage                documentFileStorage = mock(DocumentFileStorage.class);

  private final ExoCache<Long, DocumentsSizeFigures> cache = spy(new ConcurrentFIFOExoCache<Long, DocumentsSizeFigures>(100));

  /** The figures the statistics hold, the newest first, per drive owner. */
  private final Map<String, List<StatisticData>>   statistics = new HashMap<>();

  private LocalDate                                today      = LocalDate.of(2026, 3, 12);

  private DocumentFileServiceImpl                  service;

  @BeforeEach
  void setUp() {
    IdentityManager identityManager = mock(IdentityManager.class);
    SpaceService spaceService = mock(SpaceService.class);
    Identity john = identity("organization", "john", JOHN);
    Identity sales = identity("space", "sales", SALES);
    Identity mary = identity("organization", "mary", MARY);
    when(identityManager.getIdentity(JOHN)).thenReturn(john);
    when(identityManager.getIdentity(SALES)).thenReturn(sales);
    when(identityManager.getIdentity(MARY)).thenReturn(mary);
    Space space = new Space();
    space.setId("5");
    space.setPrettyName("sales");
    when(spaceService.getSpaceByPrettyName("sales")).thenReturn(space);
    when(spaceService.hasAccessPermission(space, "john")).thenReturn(true);
    when(analyticsService.retrieveData(any(AnalyticsFilter.class))).thenAnswer(invocation -> {
      AnalyticsFilter filter = invocation.getArgument(0);
      String owner = filter.getFilters()
                           .stream()
                           .filter(f -> f.getField().equals("ownerId"))
                           .map(AnalyticsFieldFilter::getValueString)
                           .findFirst()
                           .orElseThrow();
      return statistics.getOrDefault(owner, List.of());
    });
    CacheService cacheService = mock(CacheService.class);
    doReturn(cache).when(cacheService).getCacheInstance(DocumentFileServiceImpl.DOCUMENTS_SIZE_CACHE_NAME);
    IdentityRegistry identityRegistry = mock(IdentityRegistry.class);
    when(identityRegistry.getIdentity("john")).thenReturn(new org.exoplatform.services.security.Identity("john"));
    service = new DocumentFileServiceImpl(documentFileStorage,
                                          mock(JCRDeleteFileStorage.class),
                                          mock(Authenticator.class),
                                          spaceService,
                                          identityManager,
                                          identityRegistry,
                                          mock(ListenerService.class),
                                          analyticsService,
                                          mock(ImageThumbnailService.class),
                                          mock(RepositoryService.class),
                                          mock(NodeHierarchyCreator.class),
                                          mock(SessionProviderService.class),
                                          cacheService) {
      @Override
      protected LocalDate getCurrentDate() {
        return today;
      }
    };
  }

  @Test
  void aSecondReadOfTheDayAsksTheStatisticsNothing() throws Exception {
    statistics.put("2", List.of(figure(today, 9, 300), figure(today.minusDays(10), 10, 100)));

    DocumentsSize first = service.getDocumentsSizeStat(JOHN, JOHN);
    DocumentsSize second = service.getDocumentsSizeStat(JOHN, JOHN);

    verify(analyticsService, times(1)).retrieveData(any(AnalyticsFilter.class));
    assertEquals(first, second);
    assertEquals(JOHN, second.getOwnerId());
    assertEquals(300, second.getToSize());
    assertEquals(millis(today, 9), second.getToSizeDate());
    assertEquals(100, second.getFromSize());
    assertEquals(millis(today.minusDays(10), 10), second.getFromSizeDate());
    assertEquals(10, second.getDiffDays());
    assertTrue(second.isTodaySize());
    // A read isn't a change: the other servers aren't told of it
    verify(cache, never()).put(any(), any());
  }

  @Test
  void anOwnerWithoutFigureIsReadEachTime() throws Exception {
    DocumentsSize first = service.getDocumentsSizeStat(JOHN, JOHN);
    DocumentsSize second = service.getDocumentsSizeStat(JOHN, JOHN);

    verify(analyticsService, times(2)).retrieveData(any(AnalyticsFilter.class));
    assertEquals(new DocumentsSize(), first);
    assertEquals(new DocumentsSize(), second);
    assertNull(cache.get(JOHN));
  }

  @Test
  void anOwnerWithAnOlderFigureIsReadEachTime() throws Exception {
    statistics.put("2", List.of(figure(today.minusDays(1), 23, 300)));

    service.getDocumentsSizeStat(JOHN, JOHN);
    DocumentsSize size = service.getDocumentsSizeStat(JOHN, JOHN);

    verify(analyticsService, times(2)).retrieveData(any(AnalyticsFilter.class));
    assertFalse(size.isTodaySize());
    assertEquals(300, size.getToSize());
    assertEquals(0, size.getFromSize());
    assertEquals(0, size.getFromSizeDate());
    assertEquals(0, size.getDiffDays());
    assertNull(cache.get(JOHN));
  }

  @Test
  void aSizeOfZeroIsReadEachTime() throws Exception {
    statistics.put("2", List.of(figure(today, 9, 0)));

    service.getDocumentsSizeStat(JOHN, JOHN);
    DocumentsSize empty = service.getDocumentsSizeStat(JOHN, JOHN);

    verify(analyticsService, times(2)).retrieveData(any(AnalyticsFilter.class));
    assertEquals(0, empty.getToSize());
    assertTrue(empty.isTodaySize());

    // Computed again since: the next read shows it
    statistics.put("2", List.of(figure(today, 11, 400), figure(today, 9, 0)));
    assertEquals(400, service.getDocumentsSizeStat(JOHN, JOHN).getToSize());
  }

  @Test
  void whenTheDayChangesTheFiguresAreReadAgain() throws Exception {
    statistics.put("2", List.of(figure(today, 9, 300), figure(today.minusDays(10), 10, 100)));
    service.getDocumentsSizeStat(JOHN, JOHN);

    today = today.plusDays(1);
    DocumentsSize nextDay = service.getDocumentsSizeStat(JOHN, JOHN);
    service.getDocumentsSizeStat(JOHN, JOHN);

    verify(analyticsService, times(3)).retrieveData(any(AnalyticsFilter.class));
    assertFalse(nextDay.isTodaySize());
    assertEquals(11, nextDay.getDiffDays());
  }

  @Test
  void aRefusedUserIsRefusedWithAValueKept() throws Exception {
    statistics.put("2", List.of(figure(today, 9, 300)));
    statistics.put("3", List.of(figure(today, 9, 800)));
    service.getDocumentsSizeStat(JOHN, JOHN);
    service.getDocumentsSizeStat(SALES, JOHN);

    assertThrows(IllegalAccessException.class, () -> service.getDocumentsSizeStat(JOHN, MARY));
    assertThrows(IllegalAccessException.class, () -> service.getDocumentsSizeStat(SALES, MARY));
    verify(analyticsService, times(2)).retrieveData(any(AnalyticsFilter.class));
  }

  @Test
  void addingAFigureMakesTheNextReadAskAgain() throws Exception {
    statistics.put("2", List.of(figure(today, 9, 300), figure(today.minusDays(10), 10, 100)));
    service.getDocumentsSizeStat(JOHN, JOHN);
    // What the statistics hold by the time the new calculation is answered
    statistics.put("2", List.of(figure(today, 9, 300), figure(today.minusDays(20), 10, 70)));
    when(documentFileStorage.calculateFilesSize(any(Long.class), any())).thenReturn(400L);

    AtomicBoolean keptWhenGiven = new AtomicBoolean();
    DocumentsSize added;
    try (MockedStatic<AnalyticsUtils> analyticsUtils = mockStatic(AnalyticsUtils.class, Answers.CALLS_REAL_METHODS)) {
      analyticsUtils.when(() -> AnalyticsUtils.addStatisticData(any())).then(invocation -> {
        keptWhenGiven.set(cache.get(JOHN) != null);
        return null;
      });
      added = service.addDocumentsSizeStat(JOHN, JOHN);
    }

    assertTrue(keptWhenGiven.get(), "The value kept is dropped once the new figure is given to the statistics");
    // Removed on every server, not on this one only
    verify(cache).remove(JOHN);
    verify(cache, never()).removeLocal(any());
    assertTrue(added.isTodaySize());
    assertEquals(400, added.getToSize());
    assertEquals(70, added.getFromSize(), "The answer comes from a read of its own, not from the value kept");
    assertEquals(20, added.getDiffDays());

    statistics.put("2", List.of(figure(today, 11, 400), figure(today.minusDays(20), 10, 70)));
    DocumentsSize next = service.getDocumentsSizeStat(JOHN, JOHN);
    assertEquals(400, next.getToSize());
    verify(analyticsService, times(3)).retrieveData(any(AnalyticsFilter.class));
  }

  @Test
  void oneOwnersValueIsNotAnothers() throws Exception {
    statistics.put("2", List.of(figure(today, 9, 300)));
    statistics.put("3", List.of(figure(today, 9, 800)));

    service.getDocumentsSizeStat(JOHN, JOHN);
    service.getDocumentsSizeStat(SALES, JOHN);
    DocumentsSize john = service.getDocumentsSizeStat(JOHN, JOHN);
    DocumentsSize sales = service.getDocumentsSizeStat(SALES, JOHN);

    assertEquals(300, john.getToSize());
    assertEquals(JOHN, john.getOwnerId());
    assertEquals(800, sales.getToSize());
    assertEquals(SALES, sales.getOwnerId());
    verify(analyticsService, times(2)).retrieveData(any(AnalyticsFilter.class));
  }

  @Test
  void aReaderCannotChangeTheValueKept() throws Exception {
    statistics.put("2", List.of(figure(today, 9, 300)));
    service.getDocumentsSizeStat(JOHN, JOHN).setToSize(1);

    DocumentsSize size = service.getDocumentsSizeStat(JOHN, JOHN);
    size.setToSize(2);

    assertEquals(300, service.getDocumentsSizeStat(JOHN, JOHN).getToSize());
  }

  @Test
  void theCacheOfTheSizesLivesTenMinutesAndTellsTheOtherServersItsRemovals() throws Exception {
    URL url = Path.of("src/main/resources/conf/portal/configuration.xml").toUri().toURL();
    Configuration configuration = new ConfigurationUnmarshaller(Set.of("cluster")).unmarshall(url);
    ExoCacheConfig cacheConfig = configuration.getExternalComponentPlugins(CacheService.class.getName())
                                              .getComponentPlugins()
                                              .stream()
                                              .map(plugin -> plugin.getInitParams()
                                                                   .getObjectParam(DocumentFileServiceImpl.DOCUMENTS_SIZE_CACHE_NAME))
                                              .map(parameter -> (ExoCacheConfig) parameter.getObject())
                                              .findFirst()
                                              .orElseThrow();

    assertEquals(DocumentFileServiceImpl.DOCUMENTS_SIZE_CACHE_NAME, cacheConfig.getName());
    assertEquals(600, cacheConfig.getLiveTime());
    assertEquals(CacheMode.ASYNCINVALIDATION, cacheConfig.getCacheMode());
  }

  private static Identity identity(String providerId, String remoteId, long id) {
    Identity identity = new Identity(providerId, remoteId);
    identity.setId(String.valueOf(id));
    return identity;
  }

  private static long millis(LocalDate date, int hour) {
    return date.atTime(LocalTime.of(hour, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
  }

  private static StatisticData figure(LocalDate date, int hour, long size) {
    StatisticData statisticData = new StatisticData();
    statisticData.setTimestamp(millis(date, hour));
    statisticData.addLong("size", size);
    return statisticData;
  }

}
