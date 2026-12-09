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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import org.exoplatform.commons.api.notification.NotificationContext;
import org.exoplatform.commons.api.notification.model.NotificationInfo;
import org.exoplatform.commons.api.notification.plugin.NotificationPluginUtils;
import org.exoplatform.commons.api.notification.service.template.TemplateContext;
import org.exoplatform.commons.notification.impl.NotificationContextImpl;
import org.exoplatform.commons.notification.template.TemplateUtils;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.commons.utils.HTMLEntityEncoder;
import org.exoplatform.commons.utils.TimeConvertUtils;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.notification.plugin.AddDocumentCollaboratorPlugin;
import org.exoplatform.documents.notification.provider.MailTemplateProvider;
import org.exoplatform.documents.notification.provider.PushTemplateProvider;
import org.exoplatform.documents.notification.pwa.AddDocumentCollaboratorPwaPlugin;
import org.exoplatform.documents.notification.utils.NotificationConstants;
import org.exoplatform.documents.notification.utils.NotificationUtils;
import org.exoplatform.portal.application.localization.LocalizationFilter;
import org.exoplatform.services.resources.LocaleConfig;
import org.exoplatform.services.resources.ResourceBundleService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.service.LinkProvider;
import org.exoplatform.social.notification.LinkProviderUtils;

import io.meeds.portal.security.service.SecuritySettingService;
import io.meeds.pwa.model.PwaNotificationMessage;

/**
 * What a document notification (push, mail and PWA) shows of the user who
 * shared the document once that user was deleted: the platform's rule for a
 * deleted user, the administrator's label in place of the name when the
 * anonymization of deleted accounts is enabled and the default avatar always;
 * any other user is shown with its own name and avatar.
 */
public class NotificationDeletedUserTest {

  private static final String                DELETED_LABEL = "Deleted user";

  private static final String                REAL_AVATAR   = "/portal/rest/v1/social/users/%s/avatar";

  private static final String                DOMAIN        = "http://domain";

  private IdentityManager                    identityManager;

  private SecuritySettingService             securitySettingService;

  private MockedStatic<ExoContainerContext>  containerContext;

  private MockedStatic<LocalizationFilter>   localizationFilter;

  private MockedStatic<CommonsUtils>         commonsUtils;

  private MockedStatic<NotificationPluginUtils> notificationPluginUtils;

  private MockedStatic<TemplateUtils>        templateUtils;

  private MockedStatic<LinkProviderUtils>    linkProviderUtils;

  private MockedStatic<TimeConvertUtils>     timeConvertUtils;

  private AtomicReference<TemplateContext>   templateContext;

  @BeforeEach
  public void setUp() {
    identityManager = mock(IdentityManager.class);
    securitySettingService = mock(SecuritySettingService.class);
    when(securitySettingService.getDeletedUserLabel(any())).thenReturn(DELETED_LABEL);
    containerContext = Mockito.mockStatic(ExoContainerContext.class);
    containerContext.when(() -> ExoContainerContext.getService(SecuritySettingService.class)).thenReturn(securitySettingService);
    localizationFilter = Mockito.mockStatic(LocalizationFilter.class);
    commonsUtils = Mockito.mockStatic(CommonsUtils.class);
    commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn(DOMAIN);
    notificationPluginUtils = Mockito.mockStatic(NotificationPluginUtils.class);
    notificationPluginUtils.when(() -> NotificationPluginUtils.getLanguage(any())).thenReturn("fr");
    linkProviderUtils = Mockito.mockStatic(LinkProviderUtils.class);
    timeConvertUtils = Mockito.mockStatic(TimeConvertUtils.class);
    templateContext = new AtomicReference<>();
    templateUtils = Mockito.mockStatic(TemplateUtils.class);
    templateUtils.when(() -> TemplateUtils.processGroovy(any())).thenAnswer(invocation -> {
      templateContext.set(invocation.getArgument(0));
      return "body";
    });
    templateUtils.when(() -> TemplateUtils.processSubject(any())).thenReturn("subject");
  }

  @AfterEach
  public void tearDown() {
    templateUtils.close();
    timeConvertUtils.close();
    linkProviderUtils.close();
    notificationPluginUtils.close();
    commonsUtils.close();
    localizationFilter.close();
    containerContext.close();
  }

  /**
   * The name and the avatar a notification shows for a user.
   * Mutants: the deleted flag not read, the label not applied or applied
   * whatever the option, the avatar kept, the domain missing from the full
   * avatar url, the default avatar missing when a live user has none.
   */
  @Test
  public void theNameAndTheAvatarOfADeletedUserFollowThePlatformRule() {
    Profile deleted = profile("gone", true);
    Profile live = profile("here", false);
    Profile liveWithoutAvatar = profile("noavatar", false);
    when(liveWithoutAvatar.getAvatarUrl()).thenReturn(null);

    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    assertEquals(DELETED_LABEL, NotificationUtils.getUserFullName(deleted, Locale.FRENCH));
    assertEquals("Jane here", NotificationUtils.getUserFullName(live, Locale.FRENCH));
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(false);
    assertEquals("Jane gone", NotificationUtils.getUserFullName(deleted, Locale.FRENCH));

    assertEquals(DOMAIN + LinkProvider.PROFILE_DEFAULT_AVATAR_URL, NotificationUtils.getUserAvatarFullUrl(deleted));
    assertEquals(DOMAIN + REAL_AVATAR.formatted("here"), NotificationUtils.getUserAvatarFullUrl(live));
    assertEquals(DOMAIN + LinkProvider.PROFILE_DEFAULT_AVATAR_URL, NotificationUtils.getUserAvatarFullUrl(liveWithoutAvatar));
  }

  /**
   * The push notification shows the label for a sender who was deleted since,
   * the real name otherwise.
   * Mutants: the name not going through the rule.
   */
  @Test
  public void thePushNotificationOfADeletedSenderShowsTheLabel() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    stubSender("gone", true);
    stubSender("here", false);

    build(new PushTemplateProvider(initParams("MOBILE_PUSH_CHANNEL"), identityManager), "gone");
    assertEquals(DELETED_LABEL, templateContext.get().get("USER"));
    Mockito.verify(securitySettingService).getDeletedUserLabel(Locale.forLanguageTag("fr"));

    build(new PushTemplateProvider(initParams("MOBILE_PUSH_CHANNEL"), identityManager), "here");
    assertEquals("Jane here", templateContext.get().get("USER"));
  }

  /**
   * The mail shows the label and the default avatar, with the domain, for a
   * sender who was deleted since, the sender's own name and avatar otherwise.
   * Mutants: the name or the avatar not going through the rule.
   */
  @Test
  public void theMailOfADeletedSenderShowsTheLabelAndTheDefaultAvatar() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    stubSender("gone", true);
    stubSender("here", false);
    stubReceiver();

    build(new MailTemplateProvider(initParams("MAIL_CHANNEL"), identityManager), "gone");
    assertEquals(DELETED_LABEL, templateContext.get().get("USER"));
    assertEquals(HTMLEntityEncoder.getInstance().encode(DOMAIN + LinkProvider.PROFILE_DEFAULT_AVATAR_URL),
                 templateContext.get().get("AVATAR"));
    Mockito.verify(securitySettingService).getDeletedUserLabel(Locale.forLanguageTag("fr"));

    build(new MailTemplateProvider(initParams("MAIL_CHANNEL"), identityManager), "here");
    assertEquals("Jane here", templateContext.get().get("USER"));
    assertEquals(HTMLEntityEncoder.getInstance().encode(DOMAIN + REAL_AVATAR.formatted("here")),
                 templateContext.get().get("AVATAR"));
  }

  /**
   * The same in the push notification.
   * Mutants: the language read as a language alone.
   */
  @Test
  public void thePushNotificationReadsTheLabelInTheLanguageWithItsRegion() {
    notificationPluginUtils.when(() -> NotificationPluginUtils.getLanguage(any())).thenReturn("pt_BR");
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    stubSender("gone", true);

    build(new PushTemplateProvider(initParams("MOBILE_PUSH_CHANNEL"), identityManager), "gone");

    Mockito.verify(securitySettingService).getDeletedUserLabel(Locale.forLanguageTag("pt-BR"));
  }

  /**
   * The same in the mail.
   * Mutants: the language read as a language alone.
   */
  @Test
  public void theMailReadsTheLabelInTheLanguageWithItsRegion() {
    notificationPluginUtils.when(() -> NotificationPluginUtils.getLanguage(any())).thenReturn("pt_BR");
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    stubSender("gone", true);
    stubReceiver();

    build(new MailTemplateProvider(initParams("MAIL_CHANNEL"), identityManager), "gone");

    Mockito.verify(securitySettingService).getDeletedUserLabel(Locale.forLanguageTag("pt-BR"));
  }

  /**
   * The PWA title keeps a label that holds {@code {1}} as it is and writes the
   * document's name only where the message holds it.
   * Mutants: the title filled by a chain of replace.
   */
  @Test
  public void thePwaTitleKeepsAPlaceholderHeldByTheLabel() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    when(securitySettingService.getDeletedUserLabel(Locale.GERMAN)).thenReturn("Deleted {1} user");
    Identity gone = stubSender("gone", true).getIdentity();
    when(identityManager.getOrCreateUserIdentity("gone")).thenReturn(gone);
    ResourceBundleService resourceBundleService = mock(ResourceBundleService.class);
    when(resourceBundleService.getSharedString(any(), any())).thenReturn("{0} shared {1}");
    AddDocumentCollaboratorPwaPlugin plugin = new AddDocumentCollaboratorPwaPlugin(resourceBundleService, identityManager);
    LocaleConfig localeConfig = mock(LocaleConfig.class);
    when(localeConfig.getLocale()).thenReturn(Locale.GERMAN);

    assertEquals("Deleted {1} user shared report.pdf", pwaTitle(plugin, localeConfig, "gone"));
  }

  /**
   * The PWA push title names the label, read in the language of the receiver,
   * for a sender who was deleted since, the real name otherwise, and nobody
   * for a sender no identity is found for.
   * Mutants: the name not going through the rule, the language of the
   * receiver not used.
   */
  @Test
  public void thePwaTitleOfADeletedSenderNamesTheLabel() {
    when(securitySettingService.isAccountDeletionAnonymizationEnabled()).thenReturn(true);
    Identity gone = stubSender("gone", true).getIdentity();
    Identity here = stubSender("here", false).getIdentity();
    when(identityManager.getOrCreateUserIdentity("gone")).thenReturn(gone);
    when(identityManager.getOrCreateUserIdentity("here")).thenReturn(here);
    ResourceBundleService resourceBundleService = mock(ResourceBundleService.class);
    when(resourceBundleService.getSharedString(any(), any())).thenReturn("{0} shared {1}");
    AddDocumentCollaboratorPwaPlugin plugin = new AddDocumentCollaboratorPwaPlugin(resourceBundleService, identityManager);
    LocaleConfig localeConfig = mock(LocaleConfig.class);
    when(localeConfig.getLocale()).thenReturn(Locale.GERMAN);

    assertEquals("Deleted user shared report.pdf", pwaTitle(plugin, localeConfig, "gone"));
    Mockito.verify(securitySettingService).getDeletedUserLabel(Locale.GERMAN);
    assertEquals("Jane here shared report.pdf", pwaTitle(plugin, localeConfig, "here"));
    assertEquals(" shared report.pdf", pwaTitle(plugin, localeConfig, "nobody"));
    Mockito.verify(securitySettingService, Mockito.times(1)).getDeletedUserLabel(any());
  }

  private String pwaTitle(AddDocumentCollaboratorPwaPlugin plugin, LocaleConfig localeConfig, String sender) {
    NotificationInfo notification = NotificationInfo.instance()
                                                    .with(NotificationConstants.FROM_USER.getKey(), sender)
                                                    .with(NotificationConstants.DOCUMENT_NAME.getKey(), "report.pdf")
                                                    .with(NotificationConstants.DOCUMENT_URL.getKey(), DOMAIN + "/documents?documentPreviewId=1");
    PwaNotificationMessage message = plugin.process(notification, localeConfig);
    assertNotNull(message);
    return message.getTitle();
  }

  private void build(org.exoplatform.commons.api.notification.channel.template.TemplateProvider provider, String sender) {
    NotificationInfo notificationInfo = NotificationInfo.instance()
                                                        .key(AddDocumentCollaboratorPlugin.ID)
                                                        .to("receiver")
                                                        .with(NotificationConstants.FROM_USER.getKey(), sender)
                                                        .with(NotificationConstants.DOCUMENT_NAME.getKey(), "report.pdf")
                                                        .with(NotificationConstants.DOCUMENT_URL.getKey(), DOMAIN + "/documents");
    NotificationContext ctx = NotificationContextImpl.cloneInstance().setNotificationInfo(notificationInfo);
    templateContext.set(null);
    provider.getTemplateBuilder().get(notificationInfo.getKey()).buildMessage(ctx);
    assertNull(ctx.getException(), () -> "The message was not built: " + ctx.getException());
    assertNotNull(templateContext.get());
  }

  private InitParams initParams(String channelId) {
    InitParams initParams = new InitParams();
    ValueParam channel = new ValueParam();
    channel.setName("channel-id");
    channel.setValue(channelId);
    initParams.addParameter(channel);
    return initParams;
  }

  private void stubReceiver() {
    Identity receiver = mock(Identity.class);
    Profile receiverProfile = mock(Profile.class);
    when(receiverProfile.getProperty(Profile.FIRST_NAME)).thenReturn("Rita");
    when(receiver.getProfile()).thenReturn(receiverProfile);
    when(identityManager.getOrCreateIdentity(OrganizationIdentityProvider.NAME, "receiver")).thenReturn(receiver);
  }

  private Profile stubSender(String login, boolean deleted) {
    Profile profile = profile(login, deleted);
    Identity identity = profile.getIdentity();
    when(identityManager.getOrCreateIdentity(OrganizationIdentityProvider.NAME, login)).thenReturn(identity);
    return profile;
  }

  private Profile profile(String login, boolean deleted) {
    Identity identity = new Identity(OrganizationIdentityProvider.NAME, login);
    identity.setDeleted(deleted);
    Profile profile = mock(Profile.class);
    when(profile.getIdentity()).thenReturn(identity);
    when(profile.getFullName()).thenReturn("Jane " + login);
    when(profile.getAvatarUrl()).thenReturn(REAL_AVATAR.formatted(login));
    when(profile.getUrl()).thenReturn(DOMAIN + "/profile/" + login);
    identity.setProfile(profile);
    return profile;
  }

}
