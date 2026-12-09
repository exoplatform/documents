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
package org.exoplatform.documents.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import org.exoplatform.documents.notification.utils.NotificationUtils;

import groovy.text.SimpleTemplateEngine;
import io.meeds.portal.mail.util.EmailLayout;

/**
 * The message of the collaborator notification, filled in one pass: a name that
 * holds a placeholder ({@code {1}}) is written as it is and never replaced by
 * the document's name, in the helper the PWA title uses and in the push and
 * mail templates, which are rendered from their files.
 */
public class CollaboratorNotificationMessageTest {

  private static final String TEMPLATES     = "documents-webapp/src/main/webapp/WEB-INF/notification/templates/";

  private static final String BUNDLE        = "documents-webapp/src/main/resources/locale/notification/DocumentsNotification_en.properties";

  private static final String MESSAGE_KEY   = "Notification.documents.document.shared";

  private static final String NAME          = "Deleted {1} $1 \\ user";

  private static final String DOCUMENT_NAME = "report.pdf";

  /**
   * Each value is written as it is, whatever it holds: placeholders, regexp
   * group references and backslashes; a placeholder with no value stays.
   * Mutants: a chain of replace, the value not quoted, the index not read.
   */
  @Test
  public void fillMessageWritesEachValueAsItIs() {
    assertEquals("Deleted {1} $1 \\ user shared report.pdf",
                 NotificationUtils.fillMessage("{0} shared {1}", NAME, DOCUMENT_NAME));
    assertEquals("{0} and {1} has $1 and \\ for {1}",
                 NotificationUtils.fillMessage("{1} has $1 and \\ for {0}", "{1}", "{0} and {1}"));
    assertEquals("Jane $1 \\ Doe for a\\b$0", NotificationUtils.fillMessage("{0} for {1}", "Jane $1 \\ Doe", "a\\b$0"));
    assertEquals("a {2} b report.pdf", NotificationUtils.fillMessage("a {2} b {1}", "x", DOCUMENT_NAME));
    assertEquals("{0} for  {5}", NotificationUtils.fillMessage("{0} for {1} {5}", null, ""));
    assertNull(NotificationUtils.fillMessage(null, "x"));
  }

  /**
   * The language of a receiver keeps its region, and no language gives none.
   * Mutants: the region lost, the underscore kept.
   */
  @Test
  public void getLocaleKeepsTheRegionOfTheLanguage() {
    assertEquals(Locale.forLanguageTag("pt-BR"), NotificationUtils.getLocale("pt_BR"));
    assertEquals("BR", NotificationUtils.getLocale("pt_BR").getCountry());
    assertEquals(Locale.FRENCH, NotificationUtils.getLocale("fr"));
    assertNull(NotificationUtils.getLocale(null));
    assertNull(NotificationUtils.getLocale(" "));
  }

  /**
   * The push message shows a name that holds {@code {1}} as it is, and the
   * document's name where the message holds {@code {1}} itself.
   * Mutants: the template fills the message with the platform's chained
   * appRes.
   *
   * @throws IOException never
   */
  @Test
  public void thePushMessageKeepsAPlaceholderHeldByTheName() throws IOException {
    Map<String, Object> variables = new HashMap<>();
    variables.put("USER", NAME);
    variables.put("DOCUMENT_NAME", DOCUMENT_NAME);

    String rendered = render("push", variables);

    assertEquals("Deleted {1} $1 \\ user has assigned you as collaborator for report.pdf", rendered.trim());
  }

  /**
   * The mail message shows the link to the profile of a name that holds
   * {@code {1}} as it is, and the document's name where the message holds
   * {@code {1}} itself.
   * Mutants: the template fills the message with the platform's chained
   * appRes.
   *
   * @throws IOException never
   */
  @Test
  public void theMailMessageKeepsAPlaceholderHeldByTheName() throws IOException {
    Map<String, Object> variables = new HashMap<>();
    variables.put("USER", NAME);
    variables.put("PROFILE_URL", "http://domain/profile/gone");
    variables.put("AVATAR", "http://domain/avatar");
    variables.put("FIRST_NAME", "Rita");
    variables.put("DOCUMENT_NAME", DOCUMENT_NAME);
    variables.put("DOCUMENT_URL", "http://domain/documents");
    variables.put("FOOTER_LINK", "http://domain/settings");

    String rendered = render("mail", variables);

    String profileLink = "href=\"http://domain/profile/gone\">Deleted {1} $1 \\ user</a>";
    assertTrue(rendered.contains(profileLink + " has assigned you as collaborator for report.pdf"),
               "The name of the sender was rewritten: " + rendered);
  }

  private String render(String channel, Map<String, Object> variables) throws IOException {
    Path root = repositoryRoot();
    String template = Files.readString(root.resolve(TEMPLATES + channel + "/AddDocumentCollaboratorPlugin.gtmpl"),
                                       StandardCharsets.UTF_8);
    Properties bundle = new Properties();
    try (InputStream in = Files.newInputStream(root.resolve(BUNDLE))) {
      bundle.load(in);
    }
    Map<String, Object> binding = new HashMap<>(variables);
    binding.put("_ctx", new TemplateContextStub(bundle));
    binding.put("_templateContext", new HashMap<String, Object>());
    try (MockedStatic<EmailLayout> emailLayout = Mockito.mockStatic(EmailLayout.class)) {
      emailLayout.when(() -> EmailLayout.fontStack()).thenReturn("sans-serif");
      emailLayout.when(() -> EmailLayout.linkColor()).thenReturn("#000");
      emailLayout.when(() -> EmailLayout.dir(Mockito.any())).thenReturn("ltr");
      emailLayout.when(() -> EmailLayout.start(Mockito.any())).thenReturn("left");
      emailLayout.when(() -> EmailLayout.actionLink(Mockito.any(), Mockito.any(), Mockito.anyBoolean())).thenReturn("");
      emailLayout.when(() -> EmailLayout.linkStyled(Mockito.any())).thenReturn("");
      return new SimpleTemplateEngine().createTemplate(template).make(binding).toString();
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Path repositoryRoot() {
    Path root = Paths.get("").toAbsolutePath();
    while (root != null && !Files.exists(root.resolve(TEMPLATES))) {
      root = root.getParent();
    }
    if (root == null) {
      throw new IllegalStateException("The repository root, which holds " + TEMPLATES + ", is not a parent of the working directory");
    }
    return root;
  }

  /**
   * What a notification template reaches through {@code _ctx}, with the
   * message filled as the platform's {@code GroovyElement#appRes} does: one
   * {@code replace} per argument, the earlier values scanned again by the
   * later replacements.
   */
  public static class TemplateContextStub {

    private final Properties bundle;

    public TemplateContextStub(Properties bundle) {
      this.bundle = bundle;
    }

    public String appRes(String key, String... values) {
      String message = bundle.getProperty(key, key);
      for (int i = 0; i < values.length; i++) {
        message = StringUtils.replace(message, "{" + i + "}", values[i]);
      }
      return message;
    }

    public String escapeHTML(String text) {
      return text;
    }

    public void include(String template, Map<String, Object> context) {
      // No sub template is needed to read the message
    }

    public String getLanguage() {
      return "en";
    }

  }

}
