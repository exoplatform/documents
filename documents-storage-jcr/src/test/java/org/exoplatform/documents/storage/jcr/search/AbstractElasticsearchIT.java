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
package org.exoplatform.documents.storage.jcr.search;

import java.time.Duration;

import org.apache.commons.lang3.StringUtils;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Provides the Elasticsearch the {@code *IT} classes of this module send the
 * hand-written search request to: what the engine answers to a request is
 * what a mocked {@code ElasticSearchingClient} cannot tell.
 * <p>
 * Off in a plain build: the {@code *IT} classes run under the parent's
 * {@code run-its} profile only ({@code mvn verify -Prun-its}). One container
 * is started for the whole fork and left to Ryuk to reap, on an engine of the
 * 9.4 line the platform configures. Setting {@code -Des.url} points the suite at
 * an already-running engine instead, and {@code -Des.testcontainer.image} at
 * another image. The search tests use their own index names
 * ({@code it_documents_*}), so an engine holding the indices of a platform
 * can be used: they never touch them. {@code WebDavMappingsMoverElasticsearchIT}
 * cannot: it uses the platform's {@code webdav_item_path_mappings} index, a
 * literal in the {@code @Document} of {@code WebDavPathMappingEntity}, so no
 * distinct name is possible; it deletes that index when it ends and refuses an
 * engine that already holds it.
 * <p>
 * Same shape as the harnesses of the {@code content}, {@code analytics} and
 * {@code ai-rag} addons, on the Testcontainers version the platform's
 * dependency management sets.
 */
public abstract class AbstractElasticsearchIT {

  private static final String           IMAGE = System.getProperty("es.testcontainer.image",
                                                                   "docker.elastic.co/elasticsearch/elasticsearch:9.4.5");

  private static ElasticsearchContainer container;

  private static String                 url;

  private static RuntimeException       unavailable;

  protected static synchronized String elasticsearchUrl() {
    if (unavailable != null) {
      // Memoised on purpose: a machine with no Docker pays Testcontainers'
      // discovery timeout once per build rather than once per test method.
      throw unavailable;
    }
    if (url == null) {
      String configured = System.getProperty("es.url");
      if (StringUtils.isNotBlank(configured)) {
        url = configured;
      } else {
        container = new ElasticsearchContainer(DockerImageName.parse(IMAGE))
                                                                            // No credentials, like the engine the
                                                                            // platform runs beside it.
                                                                            .withEnv("xpack.security.enabled", "false")
                                                                            .withEnv("discovery.type", "single-node")
                                                                            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
                                                                            .withStartupTimeout(Duration.ofMinutes(5));
        try {
          container.start();
        } catch (RuntimeException e) {
          IllegalStateException failure =
                                        new IllegalStateException("Could not start " + IMAGE
                                            + ". These tests send a hand-written request to Elasticsearch and cannot"
                                            + " be faked; install Docker, or point the build at a running engine with"
                                            + " -Des.url.", e);
          if (!DockerClientFactory.instance().isDockerAvailable()) {
            // Only the deterministic failure is memoised; a start that failed
            // with Docker present is usually transient and worth retrying.
            unavailable = failure;
          }
          container = null;
          throw failure;
        }
        url = "http://" + container.getHttpHostAddress();
      }
    }
    return url;
  }

}
