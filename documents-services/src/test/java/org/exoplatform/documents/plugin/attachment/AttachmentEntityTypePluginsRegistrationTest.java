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
 *
*/
package org.exoplatform.documents.plugin.attachment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * The Kernel registers each attachment entity type plugin on ecms'
 * AttachmentService from the module's configuration, which no unit test runs:
 * this reads it, so a plugin left out of it, or registered elsewhere, fails
 * here (eXip 7.3.0.51, row #13). Mutant: a plugin's registration removed.
 */
class AttachmentEntityTypePluginsRegistrationTest {

  private static final String ATTACHMENT_SERVICE = "org.exoplatform.services.attachments.service.AttachmentService";

  @Test
  void theEntityTypePluginsAreRegisteredOnTheAttachmentService() throws Exception {
    List<String> registered = new ArrayList<>();
    try (InputStream configuration = getClass().getResourceAsStream("/conf/portal/configuration.xml")) {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      Document document = factory.newDocumentBuilder().parse(configuration);
      NodeList externalPlugins = document.getElementsByTagName("external-component-plugins");
      for (int i = 0; i < externalPlugins.getLength(); i++) {
        Element externalPlugin = (Element) externalPlugins.item(i);
        if (!ATTACHMENT_SERVICE.equals(text(externalPlugin, "target-component"))) {
          continue;
        }
        NodeList plugins = externalPlugin.getElementsByTagName("component-plugin");
        for (int j = 0; j < plugins.getLength(); j++) {
          Element plugin = (Element) plugins.item(j);
          assertEquals("addAttachmentEntityTypePlugin", text(plugin, "set-method"));
          registered.add(text(plugin, "type"));
        }
      }
    }

    assertEquals(List.of(NotePageVersionAttachmentEntityTypePlugin.class.getName(),
                         NoteDraftAttachmentEntityTypePlugin.class.getName(),
                         ActivityAttachmentEntityTypePlugin.class.getName()),
                 registered);
    assertEquals(Map.of(NotePageVersionAttachmentEntityTypePlugin.ENTITY_TYPE,
                        new NotePageVersionAttachmentEntityTypePlugin().getEntityType(),
                        NoteDraftAttachmentEntityTypePlugin.ENTITY_TYPE,
                        new NoteDraftAttachmentEntityTypePlugin().getEntityType(),
                        ActivityAttachmentEntityTypePlugin.ENTITY_TYPE,
                        new ActivityAttachmentEntityTypePlugin().getEntityType()),
                 Map.of("WIKI_PAGE_VERSIONS", "WIKI_PAGE_VERSIONS", "WIKI_DRAFT_PAGES", "WIKI_DRAFT_PAGES", "activity", "activity"));
  }

  private static String text(Element element, String tagName) {
    return element.getElementsByTagName(tagName).item(0).getTextContent().trim();
  }

}
