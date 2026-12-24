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

import org.exoplatform.container.StandaloneContainer;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.nodetype.ExtendedNodeTypeManager;
import org.exoplatform.services.jcr.core.nodetype.NodeTypeDataManager;

/**
 * Starts the kernel and the JCR alone, with the test access configuration
 * (`/jcr-acl/configuration.xml`), for the tests that run on a real repository.
 * The shortcut node types the tests create are registered here, once, so that
 * every test finds the same definition whichever of them starts the repository.
 * <p>
 * The container is the one top-level container of the test JVM: a class that
 * loads {@code PortalContainer} builds a {@code RootContainer} as the top-level
 * container when none exists, and this one then fails to start beside it. A test
 * that loads {@code PortalContainer} calls {@link #start()} first.
 */
public final class JcrAclTestContainer {

  /**
   * The node types of a shortcut and of the properties a share gives it: the
   * product's own definitions (ecms), but for the target's primary type, which
   * a test that builds a shortcut by hand does not give.
   */
  private static final String SHORTCUT_NODE_TYPES = """
      <nodeTypes xmlns:nt="http://www.jcp.org/jcr/nt/1.0" xmlns:mix="http://www.jcp.org/jcr/mix/1.0"
                 xmlns:jcr="http://www.jcp.org/jcr/1.0">
        <nodeType name="exo:symlink" isMixin="false" hasOrderableChildNodes="false" primaryItemName="">
          <supertypes><supertype>nt:hierarchyNode</supertype></supertypes>
          <propertyDefinitions>
            <propertyDefinition name="exo:workspace" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
            <propertyDefinition name="exo:uuid" requiredType="String" autoCreated="false" mandatory="true"
                                onParentVersion="COPY" protected="false" multiple="false"/>
            <propertyDefinition name="exo:primaryType" requiredType="Name" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
          </propertyDefinitions>
        </nodeType>
        <nodeType name="exo:sortable" isMixin="true" hasOrderableChildNodes="false" primaryItemName="">
          <propertyDefinitions>
            <propertyDefinition name="exo:name" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
            <propertyDefinition name="exo:title" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
          </propertyDefinitions>
        </nodeType>
        <nodeType name="mix:fileType" isMixin="true" hasOrderableChildNodes="false" primaryItemName="">
          <propertyDefinitions>
            <propertyDefinition name="exo:fileType" requiredType="String" autoCreated="false" mandatory="false"
                                onParentVersion="COPY" protected="false" multiple="false"/>
          </propertyDefinitions>
        </nodeType>
      </nodeTypes>
      """;

  private JcrAclTestContainer() {
  }

  public static StandaloneContainer start() throws Exception {
    return start("/jcr-acl/configuration.xml");
  }

  /**
   * Starts the repository with a configuration of the test classpath, which
   * may import {@code /jcr-acl/configuration.xml} and add components to it.
   *
   * @param configuration the configuration's path on the classpath
   * @return the container
   * @throws Exception when the container doesn't start
   */
  public static StandaloneContainer start(String configuration) throws Exception {
    StandaloneContainer.addConfigurationURL(JcrAclTestContainer.class.getResource(configuration).toString());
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
    StandaloneContainer container;
    try {
      container = StandaloneContainer.getInstance();
    } finally {
      Thread.currentThread().setContextClassLoader(parent);
    }
    container.getComponentInstanceOfType(RepositoryService.class)
             .getDefaultRepository()
             .getNodeTypeManager()
             .registerNodeTypes(new ByteArrayInputStream(SHORTCUT_NODE_TYPES.getBytes(StandardCharsets.UTF_8)),
                                ExtendedNodeTypeManager.IGNORE_IF_EXISTS,
                                NodeTypeDataManager.TEXT_XML);
    return container;
  }
}
