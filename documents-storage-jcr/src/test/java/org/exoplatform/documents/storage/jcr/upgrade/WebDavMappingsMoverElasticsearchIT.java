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
package org.exoplatform.documents.storage.jcr.upgrade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.repository.config.EnableElasticsearchRepositories;
import org.springframework.test.util.ReflectionTestUtils;

import io.meeds.spring.kernel.KernelElasticsearchConfiguration;

import org.exoplatform.documents.storage.jcr.search.AbstractElasticsearchIT;
import org.exoplatform.documents.storage.jcr.webdav.dao.WebDavPathMappingDao;
import org.exoplatform.documents.storage.jcr.webdav.entity.WebDavPathMappingEntity;
import org.exoplatform.documents.storage.jcr.webdav.index.WebDavIndexInitializer;
import org.exoplatform.documents.storage.jcr.webdav.storage.WebDavPathMappingStorage;

/**
 * The WebDAV path mappings of a renamed folder, moved by
 * {@link WebDavMappingsMover} through the real {@link WebDavPathMappingDao}
 * and {@link WebDavPathMappingEntity}, on an Elasticsearch: how the index
 * stores and matches the {@code jcrPath} and {@code parentJcrPath} keywords,
 * for paths that hold {@code %25}, {@code % (1)} and {@code %}, is the
 * engine's answer, which the in-memory stand-in of the unit tests cannot give.
 * So are the mapping of the index {@link WebDavIndexInitializer} creates before
 * the first write, the refusal of a second creation, which it takes as done, and
 * the delete query it empties an index with.
 * The client is the platform's own ({@link KernelElasticsearchConfiguration}).
 * <p>
 * Opt-in: the default build runs no {@code *IT} class, so the unit suite never
 * depends on an engine. The engine is the one {@link AbstractElasticsearchIT}
 * provides: run it under the parent's {@code run-its} profile
 * ({@code mvn -pl documents-storage-jcr -Prun-its verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=WebDavMappingsMoverElasticsearchIT -Dfailsafe.failIfNoSpecifiedTests=false}),
 * on the Elasticsearch Testcontainers starts, or on a running one with
 * {@code -Des.url}. It creates the index the platform's mappings live in
 * and deletes it, so it refuses to run on an engine that already holds that
 * index.
 */
class WebDavMappingsMoverElasticsearchIT extends AbstractElasticsearchIT {

  private static final String                     INDEX     = "webdav_item_path_mappings";

  private static final AtomicInteger              COUNTER   = new AtomicInteger();

  private static AnnotationConfigApplicationContext context;

  private static WebDavPathMappingStorage         storage;

  private final List<String>                      created   = new ArrayList<>();

  private String                                  privatePath;

  private String                                  oldPath;

  private String                                  newPath;

  @BeforeAll
  static void startTheContext() throws Exception {
    String esUrl = elasticsearchUrl();
    HttpResponse<String> exists = HttpClient.newHttpClient()
                                            .send(HttpRequest.newBuilder(URI.create(esUrl + "/" + INDEX))
                                                             .method("HEAD", HttpRequest.BodyPublishers.noBody())
                                                             .build(),
                                                  HttpResponse.BodyHandlers.ofString());
    assertEquals(404,
                 exists.statusCode(),
                 "The engine at " + esUrl + " answered " + exists.statusCode() + " for the index " + INDEX
                     + ": this test creates that index and deletes it, so it runs on an Elasticsearch of its own");
    AnnotationConfigApplicationContext started = new AnnotationConfigApplicationContext();
    started.getEnvironment()
           .getPropertySources()
           .addFirst(new MapPropertySource("elasticsearchIT", Map.of("exo.es.search.server.url", esUrl)));
    started.register(ElasticsearchConfiguration.class);
    started.refresh();
    context = started;
    storage = context.getBean(WebDavPathMappingStorage.class);
  }

  @AfterAll
  static void deleteTheIndex() {
    if (context != null) {
      context.getBean(ElasticsearchOperations.class).indexOps(WebDavPathMappingEntity.class).delete();
      context.close();
    }
  }

  @BeforeEach
  void setUp() {
    String tag = "it" + COUNTER.incrementAndGet() + System.currentTimeMillis();
    privatePath = "/Users/" + tag + "/Private";
    oldPath = privatePath + "/%";
    newPath = privatePath + "/% (1)";
  }

  @AfterEach
  void deleteWhatTheTestSaved() {
    created.forEach(storage::deleteById);
  }

  @Test
  void aMappingIsFoundByItsJcrPathWhetherTheNameHoldsAPercentASuffixOrBoth() {
    WebDavPathMappingEntity percent = add(privatePath, "%", privatePath + "/%", "%");
    WebDavPathMappingEntity escaped = add(privatePath, "% (2)", privatePath + "/%25", "%25");
    WebDavPathMappingEntity suffixed = add(privatePath, "% (1)", privatePath + "/% (1)", "% (1)");
    WebDavPathMappingEntity prefixed = add(privatePath, "%abc", privatePath + "/%abc", "%abc");

    for (WebDavPathMappingEntity mapping : List.of(percent, escaped, suffixed, prefixed)) {
      WebDavPathMappingEntity found = mappingAt(mapping.getJcrPath());
      assertEquals(mapping.getId(), found.getId(), "found by " + mapping.getJcrPath());
      assertEquals(mapping.getJcrPath(), found.getJcrPath());
      assertEquals(mapping.getParentJcrPath(), found.getParentJcrPath());
      assertEquals(mapping.getTechnicalName(), found.getTechnicalName());
    }
    assertTrue(storage.findByJcrPath(privatePath + "/%2").isEmpty(), "a path that only starts like a mapping's finds nothing");
  }

  @Test
  void theMappingsOfAParentAreFoundByItsJcrPathWhetherItsNameHoldsAPercentASuffixOrBoth() {
    String escaped = privatePath + "/%25";
    String suffixed = privatePath + "/% (1)";
    add(privatePath, "%", oldPath, "%");
    WebDavPathMappingEntity inPercent = add(oldPath, "a.txt", oldPath + "/a.txt", "a.txt");
    WebDavPathMappingEntity inEscaped = add(escaped, "b.txt", escaped + "/b.txt", "b.txt");
    WebDavPathMappingEntity alsoInEscaped = add(escaped, "c.txt", escaped + "/c.txt", "c.txt");
    WebDavPathMappingEntity inSuffixed = add(suffixed, "d.txt", suffixed + "/d.txt", "d.txt");

    assertEquals(List.of(inPercent.getId()), ids(storage.findByParentJcrPath(oldPath)));
    assertEquals(sorted(inEscaped.getId(), alsoInEscaped.getId()), sorted(ids(storage.findByParentJcrPath(escaped))));
    assertEquals(List.of(inSuffixed.getId()), ids(storage.findByParentJcrPath(suffixed)));
    assertEquals(List.of(), storage.findByParentJcrPath(privatePath + "/%2"));
  }

  @Test
  void aSavedMappingIsReadBackWithEveryFieldAndADeletedOneIsGone() {
    WebDavPathMappingEntity saved = add(privatePath, "% (1)", newPath, "% (1)");

    WebDavPathMappingEntity found = mappingAt(newPath);
    assertEquals(saved.getId(), found.getId());
    assertEquals(saved.getVisibleName(), found.getVisibleName());
    assertEquals(saved.getWebDavPath(), found.getWebDavPath());
    assertEquals(saved.getParentWebDavPath(), found.getParentWebDavPath());
    assertEquals(saved.getNodeIdentifier(), found.getNodeIdentifier());
    assertEquals(saved.getCreatedDate(), found.getCreatedDate());

    storage.deleteById(saved.getId());

    assertTrue(storage.findByJcrPath(newPath).isEmpty());
    assertTrue(storage.findByParentJcrPath(privatePath).isEmpty());

    WebDavPathMappingEntity again = add(privatePath, "% (1)", newPath, "% (1)");
    storage.delete(again);
    assertTrue(storage.findByJcrPath(newPath).isEmpty());
  }

  @Test
  void theFolderAndWhatIsMappedBelowItFollowItsRenameToASuffixedNameAndTheOtherMappingsStay() {
    WebDavPathMappingEntity folder = add(privatePath, "%", oldPath, "%");
    add(oldPath, "Reports", oldPath + "/reports", "reports");
    WebDavPathMappingEntity file = add(oldPath + "/reports", "Q1.docx", oldPath + "/reports/q1.docx", "q1.docx");
    WebDavPathMappingEntity escaped = add(privatePath, "% (2)", privatePath + "/%25", "%25");
    WebDavPathMappingEntity escapedChild = add(privatePath + "/%25", "Kept.txt", privatePath + "/%25/kept.txt", "kept.txt");
    WebDavPathMappingEntity prefixed = add(privatePath, "%abc", privatePath + "/%abc", "%abc");
    WebDavPathMappingEntity prefixedChild = add(privatePath + "/%abc", "x", privatePath + "/%abc/x", "x");
    List<WebDavPathMappingEntity> untouched = List.of(escaped, escapedChild, prefixed, prefixedChild);

    int moved = new WebDavMappingsMover(storage, oldPath, newPath).move();

    assertEquals(3, moved);
    WebDavPathMappingEntity folderAfter = mappingAt(newPath);
    assertEquals("% (1)", folderAfter.getTechnicalName());
    assertEquals(privatePath, folderAfter.getParentJcrPath());
    assertEquals(folder.getWebDavPath(), folderAfter.getWebDavPath());
    WebDavPathMappingEntity childAfter = mappingAt(newPath + "/reports");
    assertEquals(newPath, childAfter.getParentJcrPath());
    assertEquals(WebDavPathMappingEntity.buildId(newPath, "Reports"), childAfter.getId());
    WebDavPathMappingEntity fileAfter = mappingAt(newPath + "/reports/q1.docx");
    assertEquals(newPath + "/reports", fileAfter.getParentJcrPath());
    assertEquals(file.getWebDavPath(), fileAfter.getWebDavPath());
    assertTrue(storage.findByJcrPath(oldPath).isEmpty());
    assertTrue(storage.findByJcrPath(oldPath + "/reports").isEmpty());
    assertTrue(storage.findByParentJcrPath(oldPath).isEmpty());
    assertTrue(storage.findByParentJcrPath(oldPath + "/reports").isEmpty());
    assertEquals(List.of(childAfter.getId()), ids(storage.findByParentJcrPath(newPath)));
    for (WebDavPathMappingEntity row : untouched) {
      WebDavPathMappingEntity after = mappingAt(row.getJcrPath());
      assertEquals(row.getId(), after.getId(), "the identifier of " + row.getJcrPath());
      assertEquals(row.getParentJcrPath(), after.getParentJcrPath(), "the parent of " + row.getJcrPath());
    }
    created.addAll(List.of(folderAfter.getId(), childAfter.getId(), fileAfter.getId()));
    assertEquals(0, new WebDavMappingsMover(storage, oldPath, newPath).move(), "a second run changes nothing");
  }

  @Test
  void theIndexTheFirstWriteFindsHoldsTheEntitysMapping() {
    add(privatePath, "%", oldPath, "%");

    Map<String, Object> mapping = context.getBean(ElasticsearchOperations.class)
                                         .indexOps(WebDavPathMappingEntity.class)
                                         .getMapping();

    Map<?, ?> properties = (Map<?, ?>) mapping.get("properties");
    assertEquals("keyword", ((Map<?, ?>) properties.get("jcrPath")).get("type"));
  }

  @Test
  void aCreationAnotherServerMadeFirstCountsAsDone() {
    context.getBean(WebDavIndexInitializer.class).ensureIndex(WebDavPathMappingEntity.class);
    IndexOperations index = context.getBean(ElasticsearchOperations.class).indexOps(WebDavPathMappingEntity.class);
    IndexOperations unaware = mock(IndexOperations.class, delegatesTo(index));
    doReturn(false).when(unaware).exists();
    ElasticsearchOperations anotherServer = mock(ElasticsearchOperations.class);
    when(anotherServer.indexOps(WebDavPathMappingEntity.class)).thenReturn(unaware);
    WebDavIndexInitializer initializer = new WebDavIndexInitializer();
    ReflectionTestUtils.setField(initializer, "elasticsearchOperations", anotherServer);

    initializer.ensureIndex(WebDavPathMappingEntity.class);

    verify(unaware).createWithMapping();
  }

  @Test
  void anEmptiedIndexHoldsNothingAtTheNextSearch() {
    add(privatePath, "%", oldPath, "%");

    context.getBean(WebDavIndexInitializer.class).emptyIndex(WebDavPathMappingEntity.class);

    assertTrue(storage.findByJcrPath(oldPath).isEmpty());
  }

  private WebDavPathMappingEntity mappingAt(String jcrPath) {
    Optional<WebDavPathMappingEntity> found = storage.findByJcrPath(jcrPath);
    assertTrue(found.isPresent(), "a mapping at " + jcrPath);
    return found.get();
  }

  private WebDavPathMappingEntity add(String parentJcrPath, String visibleName, String jcrPath, String technicalName) {
    WebDavPathMappingEntity entity = new WebDavPathMappingEntity("1",
                                                                 parentJcrPath,
                                                                 visibleName,
                                                                 "/drive%20(1)/" + URLEncoder.encode(visibleName,
                                                                                                    StandardCharsets.UTF_8),
                                                                 "/drive%20(1)",
                                                                 jcrPath,
                                                                 "uuid-" + jcrPath,
                                                                 technicalName,
                                                                 false,
                                                                 false);
    storage.save(entity);
    created.add(entity.getId());
    return entity;
  }

  private static List<String> ids(List<WebDavPathMappingEntity> mappings) {
    return mappings.stream().map(WebDavPathMappingEntity::getId).toList();
  }

  private static List<String> sorted(String... ids) {
    return sorted(List.of(ids));
  }

  private static List<String> sorted(List<String> ids) {
    return ids.stream().sorted().toList();
  }

  @Configuration
  @EnableElasticsearchRepositories(basePackageClasses = WebDavPathMappingDao.class,
                                   includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                                                                          classes = WebDavPathMappingDao.class))
  @Import({ KernelElasticsearchConfiguration.class, WebDavPathMappingStorage.class, WebDavIndexInitializer.class })
  static class ElasticsearchConfiguration {
  }

}
