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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.documents.storage.jcr.webdav.dao.WebDavPathMappingDao;
import org.exoplatform.documents.storage.jcr.webdav.entity.WebDavPathMappingEntity;
import org.exoplatform.documents.storage.jcr.webdav.index.WebDavIndexInitializer;
import org.exoplatform.documents.storage.jcr.webdav.storage.WebDavPathMappingStorage;

/**
 * The WebDAV path mappings, kept in a map by identifier in place of the
 * Elasticsearch index. The real {@link WebDavPathMappingStorage} runs over it;
 * the finders match their field exactly, as a term query on a keyword does.
 * How Elasticsearch stores and matches the fields is not covered.
 */
class InMemoryWebDavMappings {

  private final Map<String, WebDavPathMappingEntity> rows = new LinkedHashMap<>();

  private final WebDavPathMappingStorage             storage;

  private boolean                                    failingSaves;

  InMemoryWebDavMappings() {
    WebDavPathMappingDao dao = mock(WebDavPathMappingDao.class);
    when(dao.save(any(WebDavPathMappingEntity.class))).thenAnswer(invocation -> {
      if (failingSaves) {
        throw new IllegalStateException("The index refuses the write");
      }
      WebDavPathMappingEntity entity = invocation.getArgument(0);
      rows.put(entity.getId(), copy(entity));
      return entity;
    });
    doAnswer(invocation -> {
      rows.remove(invocation.<String> getArgument(0));
      return null;
    }).when(dao).deleteById(anyString());
    when(dao.findByJcrPath(anyString())).thenAnswer(invocation -> rows.values()
                                                                      .stream()
                                                                      .filter(row -> invocation.getArgument(0).equals(row.getJcrPath()))
                                                                      .findFirst()
                                                                      .map(InMemoryWebDavMappings::copy));
    when(dao.findByParentJcrPath(anyString())).thenAnswer(invocation -> rows.values()
                                                                            .stream()
                                                                            .filter(row -> invocation.getArgument(0)
                                                                                                     .equals(row.getParentJcrPath()))
                                                                            .map(InMemoryWebDavMappings::copy)
                                                                            .toList());
    storage = new WebDavPathMappingStorage();
    ReflectionTestUtils.setField(storage, "webDavPathMappingDao", dao);
    ReflectionTestUtils.setField(storage, "indexInitializer", mock(WebDavIndexInitializer.class));
  }

  WebDavPathMappingStorage storage() {
    return storage;
  }

  /**
   * Makes every write fail, as an index that is down does
   */
  void failSaves() {
    failingSaves = true;
  }

  /**
   * Stores a mapping the way the WebDAV layer does for a node
   *
   * @param parentJcrPath the JCR path of the node's parent
   * @param visibleName the name the WebDAV client sees
   * @param jcrPath the JCR path of the node
   * @param technicalName the node name
   * @return the stored mapping
   */
  WebDavPathMappingEntity add(String parentJcrPath, String visibleName, String jcrPath, String technicalName) {
    String webDavPath = "/drive%20(1)/" + URLEncoder.encode(visibleName, StandardCharsets.UTF_8);
    WebDavPathMappingEntity entity = new WebDavPathMappingEntity("1",
                                                                 parentJcrPath,
                                                                 visibleName,
                                                                 webDavPath,
                                                                 "/drive%20(1)",
                                                                 jcrPath,
                                                                 "uuid-" + jcrPath,
                                                                 technicalName,
                                                                 false,
                                                                 false);
    rows.put(entity.getId(), copy(entity));
    return entity;
  }

  Optional<WebDavPathMappingEntity> byJcrPath(String jcrPath) {
    return rows.values().stream().filter(row -> jcrPath.equals(row.getJcrPath())).findFirst();
  }

  Optional<WebDavPathMappingEntity> byId(String id) {
    return Optional.ofNullable(rows.get(id));
  }

  List<WebDavPathMappingEntity> all() {
    return new ArrayList<>(rows.values());
  }

  int size() {
    return rows.size();
  }

  private static WebDavPathMappingEntity copy(WebDavPathMappingEntity entity) {
    WebDavPathMappingEntity copy = new WebDavPathMappingEntity();
    copy.setId(entity.getId());
    copy.setIdentityId(entity.getIdentityId());
    copy.setParentJcrPath(entity.getParentJcrPath());
    copy.setVisibleName(entity.getVisibleName());
    copy.setNormalizedVisibleName(entity.getNormalizedVisibleName());
    copy.setWebDavPath(entity.getWebDavPath());
    copy.setParentWebDavPath(entity.getParentWebDavPath());
    copy.setJcrPath(entity.getJcrPath());
    copy.setNodeIdentifier(entity.getNodeIdentifier());
    copy.setTechnicalName(entity.getTechnicalName());
    copy.setFallbackName(entity.isFallbackName());
    copy.setCollisionResolved(entity.isCollisionResolved());
    copy.setCreatedDate(entity.getCreatedDate());
    copy.setUpdatedDate(entity.getUpdatedDate());
    return copy;
  }

}
