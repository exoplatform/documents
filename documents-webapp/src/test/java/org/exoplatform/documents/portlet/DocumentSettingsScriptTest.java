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
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.exoplatform.documents.portlet;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;

import org.json.JSONObject;
import org.json.JSONParserConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Document;

/**
 * The settings of the Documents block, as the script of the page receives them:
 * the same values as the stored ones, whatever their text.
 */
class DocumentSettingsScriptTest {

  private static final String PORTLET_DESCRIPTOR = "src/main/webapp/WEB-INF/portlet.xml";

  private static final String SHIPPED_PATH       =
                                           "/portlet-app/portlet[portlet-name='Documents']/portlet-preferences/preference[name='settings']/value";

  @ParameterizedTest
  @MethodSource("storedSettings")
  void eachStoredValueReadsBackEqual(String stored) {
    String literal = DocumentPortlet.toScriptSettings(stored);

    assertTrue(new JSONObject(literal).similar(new JSONObject(stored)), literal + " differs from " + stored);
    assertFalse(literal.contains("<"), literal);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = { "", " ", "null", "abc", "[1]", "{\"defaultView\":" })
  void unreadableSettingsGiveTheShippedOnes(String stored) throws Exception {
    String literal = DocumentPortlet.toScriptSettings(stored);

    assertTrue(new JSONObject(literal).similar(new JSONObject(shippedSettings())), literal);
  }

  @Test
  void theShippedSettingsAreStrictJson() throws Exception {
    JSONObject shipped = new JSONObject(shippedSettings(), new JSONParserConfiguration().withStrictMode(true));

    assertTrue(new JSONObject(DocumentPortlet.toScriptSettings(null)).similar(shipped));
  }

  private static Stream<String> storedSettings() throws Exception {
    return Stream.of(shippedSettings(),
                     // as the settings drawer saves them
                     "{\"enabledViewList\":[\"timeline\",\"folder\"],\"defaultView\":\"folder\",\"expendedTreeView\":false,"
                         + "\"allowFilteringPerCategory\":true,\"categoryDepth\":0,\"categoryIds\":[3,\"12\"],"
                         + "\"excludeCategoryIds\":[]}",
                     "{\"categoryIds\":null,\"defaultView\":\"\"}",
                     // the text a stored block may still hold, ending with a comma
                     "{\n \"enabledViewList\":[],\n \"defaultView\":\"timeline\",\n \"categoryIds\": [],\n }",
                     "{\"defaultView\":\"a < b\",\"a<b\":\"L'équipe \\\"A\\\" & B\\\\\"}");
  }

  private static String shippedSettings() throws Exception {
    Document descriptor = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new File(PORTLET_DESCRIPTOR));
    return XPathFactory.newInstance().newXPath().evaluate(SHIPPED_PATH, descriptor);
  }

}
