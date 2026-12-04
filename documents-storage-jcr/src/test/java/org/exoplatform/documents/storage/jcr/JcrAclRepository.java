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
package org.exoplatform.documents.storage.jcr;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

import javax.jcr.Session;

import org.exoplatform.container.StandaloneContainer;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;

/**
 * The real JCR repository of the {@code jcr-acl} harness, which applies the
 * nodes' lists: the kernel's and the JCR's own configurations only, with
 * ecms's node types the moves and the trash need. It has no query index.
 * Test code only.
 */
public final class JcrAclRepository {

  public static final String  WORKSPACE  = "collaboration";

  private static final String NODE_TYPES = "<nodeTypes xmlns:nt=\"http://www.jcp.org/jcr/nt/1.0\" "
      + "xmlns:mix=\"http://www.jcp.org/jcr/mix/1.0\" xmlns:jcr=\"http://www.jcp.org/jcr/1.0\">"
      + "<nodeType name=\"exo:restoreLocation\" isMixin=\"true\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<propertyDefinitions>" + property("exo:restorePath") + property("exo:restoreWorkspace") + property("exo:trashId")
      + "</propertyDefinitions></nodeType>"
      + "<nodeType name=\"exo:sortable\" isMixin=\"true\" hasOrderableChildNodes=\"false\" primaryItemName=\"\">"
      + "<propertyDefinitions>" + property("exo:title") + property("exo:name") + "</propertyDefinitions></nodeType>"
      + "</nodeTypes>";

  private JcrAclRepository() {
  }

  /**
   * @return the repository, started once per test run, the node types
   *         registered unless another test registered them first
   * @throws Exception when the container cannot start
   */
  public static ManageableRepository start() throws Exception {
    RepositoryService repositoryService = startContainer().getComponentInstanceOfType(RepositoryService.class);
    ManageableRepository repository = repositoryService.getDefaultRepository();
    repositoryService.setCurrentRepositoryName(repository.getConfiguration().getName());
    Session session = repository.getSystemSession(WORKSPACE);
    try {
      ((ExtendedNodeTypeManager) session.getWorkspace().getNodeTypeManager()).registerNodeTypes(new ByteArrayInputStream(NODE_TYPES.getBytes(StandardCharsets.UTF_8)),
                                                                                              ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                                                                              "text/xml");
    } finally {
      session.logout();
    }
    return repository;
  }

  /**
   * @return the repository service of the started container
   * @throws Exception when the container cannot start
   */
  public static RepositoryService repositoryService() throws Exception {
    return component(RepositoryService.class);
  }

  /**
   * @param type a component's type
   * @return that component of the started container
   * @throws Exception when the container cannot start
   */
  public static <T> T component(Class<T> type) throws Exception {
    return startContainer().getComponentInstanceOfType(type);
  }

  private static String property(String name) {
    return "<propertyDefinition name=\"" + name + "\" requiredType=\"String\" autoCreated=\"false\" mandatory=\"false\" "
        + "onParentVersion=\"COPY\" protected=\"false\" multiple=\"false\"><valueConstraints/></propertyDefinition>";
  }

  private static StandaloneContainer startContainer() throws Exception {
    StandaloneContainer.addConfigurationURL(JcrAclRepository.class.getResource("/jcr-acl/configuration.xml").toString());
    if (System.getProperty("java.security.auth.login.config") == null) {
      File login = File.createTempFile("login", ".conf");
      login.deleteOnExit();
      Files.writeString(login.toPath(), "exo-domain { org.exoplatform.services.security.jaas.DefaultLoginModule required; };");
      System.setProperty("java.security.auth.login.config", login.getAbsolutePath());
    }
    // Only the kernel's and the JCR's own configurations: the test classpath
    // carries other modules' ones, which need services these tests do not start
    ClassLoader parent = Thread.currentThread().getContextClassLoader();
    ClassLoader filtering = new ClassLoader(parent) {
      @Override
      public Enumeration<URL> getResources(String name) throws IOException {
        if ("conf/configuration.xml".equals(name) || "conf/portal/configuration.xml".equals(name)) {
          List<URL> kept = new ArrayList<>();
          for (URL url : Collections.list(super.getResources(name))) {
            if (url.toString().contains("exo.kernel.component.common") || url.toString().contains("exo.jcr.component.core")) {
              kept.add(url);
            }
          }
          return Collections.enumeration(kept);
        }
        return super.getResources(name);
      }
    };
    Thread.currentThread().setContextClassLoader(filtering);
    try {
      return StandaloneContainer.getInstance();
    } finally {
      Thread.currentThread().setContextClassLoader(parent);
    }
  }

}
