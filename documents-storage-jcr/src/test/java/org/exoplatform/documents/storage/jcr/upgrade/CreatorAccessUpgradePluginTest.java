/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.exoplatform.documents.storage.jcr.upgrade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import javax.jcr.RepositoryException;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.upgrade.UpgradePluginExecutionContext;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.storage.jcr.constant.CreatorAccessUpgradeRunStatus;
import org.exoplatform.documents.storage.jcr.model.CreatorAccessUpgradeRun;

@ExtendWith(MockitoExtension.class)
class CreatorAccessUpgradePluginTest {

  private static final String         CONFIGURATION = "src/main/resources/conf/portal/configuration.xml";

  @Mock
  private SettingService              settingService;

  @Mock
  private CreatorAccessUpgradeService upgradeService;

  private Map<String, String>         params;

  private CreatorAccessUpgradePlugin  plugin;

  @BeforeEach
  void setUp() throws Exception {
    params = readDeclaredParams();
    InitParams initParams = new InitParams();
    params.forEach((name, value) -> {
      ValueParam param = new ValueParam();
      param.setName(name);
      param.setValue(value);
      initParams.addParameter(param);
    });
    plugin = new CreatorAccessUpgradePlugin(settingService, initParams) {
      @Override
      protected CreatorAccessUpgradeService getUpgradeService() {
        return upgradeService;
      }
    };
  }

  /**
   * The declaration the Kernel reads: run once, asynchronously after startup,
   * on social's version line as D-28's step. Nothing in the step depends on
   * when it runs beside the retry: the upgrade service runs each asynchronous
   * plugin on a thread of its own, and the step reads the retry's records at
   * each node's turn. Mutants: either flag removed from the XML.
   */
  @Test
  void testThePluginIsDeclaredRunOnceAndAsynchronous() {
    assertEquals("true", params.get("plugin.upgrade.execute.once"));
    assertEquals("true", params.get("plugin.upgrade.async.execution"));
    assertEquals("org.exoplatform.social", params.get("product.group.id"));
    assertEquals("190", params.get("plugin.execution.order"));
    assertTrue(plugin.isExecuteOnlyOnce());
    assertTrue(plugin.isAsyncUpgradeExecution());
  }

  /**
   * The base gate is kept: a first run on a version change proceeds; a
   * recorded run never runs again; an unchanged version does not run it.
   */
  @Test
  void testTheBaseGateRunsTheStepOnceOnAVersionChange() {
    UpgradePluginExecutionContext recorded = new UpgradePluginExecutionContext("7.3.0", 1);
    UpgradePluginExecutionContext failedBefore = new UpgradePluginExecutionContext("7.3.0", 0);

    assertTrue(plugin.shouldProceedToUpgrade("7.3.1", "7.3.0", null));
    assertFalse(plugin.shouldProceedToUpgrade("7.3.2", "7.3.0", recorded));
    assertFalse(plugin.shouldProceedToUpgrade("7.3.0", "7.3.0", failedBefore));
    assertTrue(plugin.shouldProceedToUpgrade("7.3.1", "7.3.0", failedBefore));
  }

  @Test
  void testARunThatCompletesOrFindsTheMarkerReturns() throws Exception {
    when(upgradeService.runAsUpgrade()).thenReturn(CreatorAccessUpgradeRun.of(CreatorAccessUpgradeRunStatus.COMPLETED),
                                                   CreatorAccessUpgradeRun.of(CreatorAccessUpgradeRunStatus.ALREADY_COMPLETED));

    plugin.processUpgrade("7.3.0", "7.3.1");
    plugin.processUpgrade("7.3.0", "7.3.1");
  }

  /**
   * Every other end throws, so that the upgrade service records no execution
   * and the next startup runs the step again; the message names the figures.
   */
  @Test
  void testARunThatFailsFindsTheLockHeldOrLosesItThrows() throws Exception {
    when(upgradeService.runAsUpgrade()).thenReturn(new CreatorAccessUpgradeRun(CreatorAccessUpgradeRunStatus.FAILED, 3, 2, 0, 0),
                                                   CreatorAccessUpgradeRun.of(CreatorAccessUpgradeRunStatus.LOCK_HELD),
                                                   CreatorAccessUpgradeRun.of(CreatorAccessUpgradeRunStatus.LOCK_LOST));

    IllegalStateException failed = assertThrows(IllegalStateException.class, () -> plugin.processUpgrade("7.3.0", "7.3.1"));
    assertTrue(failed.getMessage().contains("FAILED, 3 node(s) written, 2 failed"), failed.getMessage());
    assertThrows(IllegalStateException.class, () -> plugin.processUpgrade("7.3.0", "7.3.1"));
    assertThrows(IllegalStateException.class, () -> plugin.processUpgrade("7.3.0", "7.3.1"));
  }

  @Test
  void testARepositoryReadThatFailsThrows() throws Exception {
    RepositoryException cause = new RepositoryException("spaces node unreadable");
    when(upgradeService.runAsUpgrade()).thenThrow(cause);

    assertSame(cause, assertThrows(IllegalStateException.class, () -> plugin.processUpgrade("7.3.0", "7.3.1")).getCause());
  }

  private static Map<String, String> readDeclaredParams() throws Exception {
    Document configuration = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(Path.of(CONFIGURATION).toFile());
    NodeList plugins = configuration.getElementsByTagName("component-plugin");
    for (int i = 0; i < plugins.getLength(); i++) {
      Element declared = (Element) plugins.item(i);
      if (CreatorAccessUpgradePlugin.class.getName().equals(text(declared, "type"))) {
        assertEquals("org.exoplatform.commons.upgrade.UpgradeProductService",
                     ((Element) declared.getParentNode()).getElementsByTagName("target-component").item(0).getTextContent().trim());
        assertEquals("addUpgradePlugin", text(declared, "set-method"));
        Map<String, String> declaredParams = new HashMap<>();
        NodeList valueParams = declared.getElementsByTagName("value-param");
        for (int j = 0; j < valueParams.getLength(); j++) {
          Element param = (Element) valueParams.item(j);
          declaredParams.put(text(param, "name"), text(param, "value"));
        }
        return declaredParams;
      }
    }
    throw new AssertionError("CreatorAccessUpgradePlugin is not declared in " + CONFIGURATION);
  }

  private static String text(Element element, String tag) {
    return element.getElementsByTagName(tag).item(0).getTextContent().trim();
  }

}
