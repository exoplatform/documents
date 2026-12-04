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
package org.exoplatform.documents.storage.jcr.arrival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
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
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryRunStatus;
import org.exoplatform.documents.storage.jcr.model.ArrivalRetryRun;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;

@ExtendWith(MockitoExtension.class)
class ArrivalRetryUpgradePluginTest {

  private static final String CONFIGURATION = "src/main/resources/conf/portal/configuration.xml";

  @Mock
  private SettingService      settingService;

  @Mock
  private ArrivalRetryService retryService;

  private Map<String, String> params;

  private ArrivalRetryUpgradePlugin plugin;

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
    plugin = new ArrivalRetryUpgradePlugin(settingService, initParams) {
      @Override
      protected ArrivalRetryService getRetryService() {
        return retryService;
      }
    };
  }

  /**
   * The declaration the Kernel reads: asynchronous, not run once, so that
   * each startup asks the three-argument gate again.
   */
  @Test
  void testThePluginIsDeclaredAsynchronousAndNotRunOnce() {
    assertEquals("true", params.get("plugin.upgrade.async.execution"));
    assertEquals("false", params.get("plugin.upgrade.execute.once"));
    assertTrue(plugin.isAsyncUpgradeExecution());
    assertFalse(plugin.isExecuteOnlyOnce());
  }

  @Test
  void testThePluginRunsAtEachStartupWhileAFailureIsRecordedWhateverTheVersions() {
    when(settingService.getSettingsByContextAndScope(Context.GLOBAL.getName(),
                                                     Context.GLOBAL.getId(),
                                                     ArrivalFailureRecorder.SCOPE.getName(),
                                                     ArrivalFailureRecorder.SCOPE.getId())).thenReturn(new HashMap<>(Map.of("n1:ARRIVAL:1",
                                                                                                                            SettingValue.create("{}"))),
                                                                                                         new HashMap<>());

    assertTrue(plugin.shouldProceedToUpgrade("7.3.0", "7.3.0", null));
    assertFalse(plugin.shouldProceedToUpgrade("7.3.1", "7.3.0", null));
  }

  @Test
  void testAFailedReadLetsThePluginRunAndAskAgain() {
    when(settingService.getSettingsByContextAndScope(anyString(), anyString(), anyString(), anyString()))
                                                                                                          .thenThrow(new IllegalStateException("store down"));

    assertTrue(plugin.shouldProceedToUpgrade("7.3.0", "7.3.0", null));
  }

  @Test
  void testARunToItsEndOrWithNothingRecordedReturns() throws Exception {
    when(retryService.retry()).thenReturn(ArrivalRetryRun.of(ArrivalRetryRunStatus.COMPLETED), ArrivalRetryRun.of(ArrivalRetryRunStatus.NOTHING_RECORDED));

    plugin.processUpgrade("7.3.0", "7.3.0");
    plugin.processUpgrade("7.3.0", "7.3.0");
  }

  @Test
  void testARunThatFindsTheLockHeldOrLosesItThrows() throws Exception {
    when(retryService.retry()).thenReturn(ArrivalRetryRun.of(ArrivalRetryRunStatus.LOCK_HELD), ArrivalRetryRun.of(ArrivalRetryRunStatus.LOCK_LOST));

    assertThrows(IllegalStateException.class, () -> plugin.processUpgrade("7.3.0", "7.3.0"));
    assertThrows(IllegalStateException.class, () -> plugin.processUpgrade("7.3.0", "7.3.0"));
  }

  @Test
  void testALockThatCannotBeTakenThrows() throws Exception {
    when(retryService.retry()).thenThrow(new RepositoryException("lock node unreadable"));

    assertThrows(IllegalStateException.class, () -> plugin.processUpgrade("7.3.0", "7.3.0"));
  }

  private static Map<String, String> readDeclaredParams() throws Exception {
    Document configuration = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(Path.of(CONFIGURATION).toFile());
    NodeList plugins = configuration.getElementsByTagName("component-plugin");
    for (int i = 0; i < plugins.getLength(); i++) {
      Element declared = (Element) plugins.item(i);
      if (ArrivalRetryUpgradePlugin.class.getName().equals(text(declared, "type"))) {
        assertEquals("org.exoplatform.commons.upgrade.UpgradeProductService",
                     ((Element) declared.getParentNode()).getElementsByTagName("target-component").item(0).getTextContent().trim());
        Map<String, String> declaredParams = new HashMap<>();
        NodeList valueParams = declared.getElementsByTagName("value-param");
        for (int j = 0; j < valueParams.getLength(); j++) {
          Element param = (Element) valueParams.item(j);
          declaredParams.put(text(param, "name"), text(param, "value"));
        }
        return declaredParams;
      }
    }
    throw new AssertionError("ArrivalRetryUpgradePlugin is not declared in " + CONFIGURATION);
  }

  private static String text(Element element, String tag) {
    return element.getElementsByTagName(tag).item(0).getTextContent().trim();
  }

}
