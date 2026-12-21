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
package org.exoplatform.documents.rest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.annotation.Secured;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.PublicLinkAccess;
import org.exoplatform.documents.exception.PublicLinkRefusedException;
import org.exoplatform.documents.model.DownloadContent;
import org.exoplatform.documents.model.DownloadTooLargeException;
import org.exoplatform.documents.service.ExternalDownloadService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The download a public link's page posts, as the dispatcher serves it: what
 * the link decides is told by a return to the link's page, the document is
 * sent as an attachment as it is read and closed once sent, and no answer is
 * kept by a cache.
 */
class PublicDocumentDownloadRestTest {

  private static final String         NODE_ID = "11111111-1111-1111-1111-111111111111";

  private ExternalDownloadService     externalDownloadService;

  private MockMvc                     mvc;

  @BeforeEach
  void setUp() {
    externalDownloadService = mock(ExternalDownloadService.class);
    mvc = MockMvcBuilders.standaloneSetup(new PublicDocumentDownloadRest(externalDownloadService)).build();
  }

  /**
   * A form the page posts, the password in its body, reaches the download
   * with no user: nothing restricts it to a role.
   */
  @Test
  void theDownloadIsAFormPostedAnonymouslyUnderThePublicDownloadsPath() throws Exception {
    assertEquals(List.of("/public-downloads"), List.of(PublicDocumentDownloadRest.class.getAnnotation(RequestMapping.class).value()));
    Method download = PublicDocumentDownloadRest.class.getMethod("downloadDocument", String.class, String.class);
    assertEquals(List.of(MediaType.APPLICATION_FORM_URLENCODED_VALUE), List.of(download.getAnnotation(PostMapping.class).consumes()));
    assertNull(download.getAnnotation(Secured.class));
    assertNull(PublicDocumentDownloadRest.class.getAnnotation(Secured.class));
  }

  @Test
  void aPostThatNamesNoDocumentIsABadRequest() throws Exception {
    // Were the id handed on, the service would refuse it as the real one does
    when(externalDownloadService.openDocumentDownload(null, "secret")).thenThrow(new IllegalArgumentException("document id is mandatory"));

    MockHttpServletResponse response = call(form(null, "secret"));

    assertEquals(400, response.getStatus());
    assertEquals("nodeId is mandatory", response.getContentAsString(), "the answer names what is missing");
    assertNoStore(response);
    verifyNoInteractions(externalDownloadService);
  }

  /**
   * A wrong password, an expired link and a node with no link, or whose link a
   * protected space turns off, as the service refuses them, send the visitor
   * back to the link's page with the reason, the password left out of the
   * address.
   */
  @Test
  void aLinkThatRefusesTheDownloadSendsTheVisitorBackToItsPageWithTheReason() throws Exception {
    when(externalDownloadService.openDocumentDownload(NODE_ID, "wrong")).thenThrow(refused(PublicLinkAccess.INVALID_PASSWORD));
    when(externalDownloadService.openDocumentDownload(NODE_ID, "late")).thenThrow(refused(PublicLinkAccess.EXPIRED));
    when(externalDownloadService.openDocumentDownload(NODE_ID, "none")).thenThrow(refused(PublicLinkAccess.NONE));

    assertBackToTheLinkPage(call(form(NODE_ID, "wrong")), "password");
    assertBackToTheLinkPage(call(form(NODE_ID, "late")), "expired");
    assertBackToTheLinkPage(call(form(NODE_ID, "none")), "inactive");
  }

  /**
   * The link's password is read from the posted body and handed to the
   * service, which decides the link.
   */
  @Test
  void thePasswordIsReadFromThePostedForm() throws Exception {
    when(externalDownloadService.openDocumentDownload(NODE_ID, "s3cret & more")).thenThrow(new ObjectNotFoundException("gone"));

    call(post("/public-downloads").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                                  .content("nodeId=" + NODE_ID + "&password=s3cret+%26+more"));

    verify(externalDownloadService).openDocumentDownload(NODE_ID, "s3cret & more");
  }

  /**
   * A document no longer there, sent to the trash after its link was decided,
   * or a folder its link's creator can no longer archive, is told as a link
   * that serves nothing. A document already in the trash is refused by the
   * link itself, as no link.
   */
  @Test
  void aDocumentTheLinkCannotServeSendsTheVisitorBackAsAnInactiveLink() throws Exception {
    when(externalDownloadService.openDocumentDownload(NODE_ID, null)).thenThrow(new ObjectNotFoundException("gone"));

    assertBackToTheLinkPage(call(form(NODE_ID, null)), "inactive");
  }

  /**
   * A download past the platform's limits sends the visitor back with the
   * failed reason, logged by one warning naming the limit, with no stack
   * trace; any other failure by one error with its cause.
   */
  @Test
  void aDownloadThatFailsSendsTheVisitorBackAsAFailure() throws Exception {
    when(externalDownloadService.openDocumentDownload(NODE_ID, null)).thenThrow(new DownloadTooLargeException("The download visits more than 5 items"))
                                                               .thenThrow(new IOException("disk full"));

    List<ILoggingEvent> tooLarge = logged(() -> assertBackToTheLinkPage(call(form(NODE_ID, null)), "failed"));
    assertEquals(1, tooLarge.size(), tooLarge::toString);
    assertEquals(Level.WARN, tooLarge.get(0).getLevel());
    assertTrue(tooLarge.get(0).getFormattedMessage().contains("more than 5 items"));
    assertNull(tooLarge.get(0).getThrowableProxy(), "a refusal is logged without a stack trace");

    List<ILoggingEvent> failed = logged(() -> assertBackToTheLinkPage(call(form(NODE_ID, null)), "failed"));
    assertEquals(1, failed.size(), failed::toString);
    assertEquals(Level.ERROR, failed.get(0).getLevel());
    assertEquals("disk full", failed.get(0).getThrowableProxy().getMessage());
  }

  /**
   * A granted link sends its document as an attachment, under its name, type
   * and length, as it is read, and closes its content once sent: a file's
   * session, or a folder's zip, which closing deletes.
   */
  @Test
  void aGrantedLinkSendsItsDocumentAsAnAttachmentAndClosesItOnceSent() throws Exception {
    AtomicBoolean closed = new AtomicBoolean();
    when(externalDownloadService.openDocumentDownload(NODE_ID, "secret")).thenReturn(new DownloadContent(NODE_ID,
                                                                                               "Rapport final.zip",
                                                                                               "application/zip",
                                                                                               3,
                                                                                               new ByteArrayInputStream(new byte[] { 1, 2, 3 }) {
                                                                                                 @Override
                                                                                                 public void close() throws IOException {
                                                                                                   closed.set(true);
                                                                                                   super.close();
                                                                                                 }
                                                                                               }));

    MockHttpServletResponse response = call(form(NODE_ID, "secret"));

    assertEquals(200, response.getStatus());
    assertEquals("application/zip", response.getContentType());
    assertEquals("attachment; filename=\"Rapport%20final.zip\"; filename*=UTF-8''Rapport%20final.zip",
                 response.getHeader("Content-Disposition"));
    assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
    assertEquals("3", response.getHeader("Content-Length"), "the browser shows the download's size");
    assertNoStore(response);
    assertArrayEquals(new byte[] { 1, 2, 3 }, response.getContentAsByteArray());
    assertTrue(closed.get(), "the content is closed once sent");
  }

  /**
   * A document with no type, or a type that is none, is sent as bytes; one
   * whose length is not known is sent with no length rather than a wrong one.
   */
  @Test
  void aDocumentWithNoTypeIsSentAsBytesAndOneWithNoKnownLengthWithoutLength() throws Exception {
    when(externalDownloadService.openDocumentDownload(NODE_ID, null)).thenReturn(new DownloadContent(NODE_ID,
                                                                                                     "notes",
                                                                                                     null,
                                                                                                     -1,
                                                                                                     new ByteArrayInputStream(new byte[] { 1 })),
                                                                     new DownloadContent(NODE_ID,
                                                                                         "notes",
                                                                                         "not a type",
                                                                                         1,
                                                                                         new ByteArrayInputStream(new byte[] { 1 })));

    MockHttpServletResponse unknownLength = call(form(NODE_ID, null));
    assertEquals("application/octet-stream", unknownLength.getContentType());
    assertNull(unknownLength.getHeader("Content-Length"));
    assertEquals("application/octet-stream", call(form(NODE_ID, null)).getContentType());
  }

  /**
   * The page the visitor is sent back to is the link's own, its node id one
   * encoded path segment: whatever the posted id holds, the address stays on
   * this server, under the link's page.
   */
  @Test
  void theLinkPageAddressHoldsThePostedIdAsOneEncodedSegment() throws Exception {
    String postedId = "a/../b c?error=x#y";
    when(externalDownloadService.openDocumentDownload(postedId, null)).thenThrow(refused(PublicLinkAccess.NONE));

    MockHttpServletResponse response = call(form(postedId, null));

    assertEquals(303, response.getStatus());
    assertEquals("/portal/download-document/a%2F..%2Fb%20c%3Ferror=x%23y?error=inactive", response.getHeader("Location"));
  }

  private void assertBackToTheLinkPage(MockHttpServletResponse response, String error) {
    assertEquals(303, response.getStatus());
    assertEquals("/portal/download-document/" + NODE_ID + "?error=" + error, response.getHeader("Location"));
    assertFalse(response.getHeader("Location").contains("password="), "the password never leaves the request's body");
    assertNoStore(response);
    assertEquals(0, response.getContentAsByteArray().length);
  }

  private static void assertNoStore(MockHttpServletResponse response) {
    String cacheControl = response.getHeader("Cache-Control");
    assertTrue(cacheControl != null && cacheControl.contains("no-store") && cacheControl.contains("private"),
               "no answer is kept by a cache: " + cacheControl);
  }

  private static PublicLinkRefusedException refused(PublicLinkAccess access) {
    return new PublicLinkRefusedException(NODE_ID, access);
  }

  private static MockHttpServletRequestBuilder form(String nodeId, String password) {
    MockHttpServletRequestBuilder request = post("/public-downloads").contentType(MediaType.APPLICATION_FORM_URLENCODED);
    if (nodeId != null) {
      request.param("nodeId", nodeId);
    }
    if (password != null) {
      request.param("password", password);
    }
    return request;
  }

  private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request).andReturn().getResponse();
  }

  /** The warnings and errors the controller logs while {@code call} runs. */
  private static List<ILoggingEvent> logged(ThrowingRunnable call) throws Exception {
    Logger logger = (Logger) org.slf4j.LoggerFactory.getLogger(PublicDocumentDownloadRest.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      call.run();
    } finally {
      logger.detachAppender(appender);
    }
    return appender.list.stream().filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN)).toList();
  }

  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws Exception;
  }

}
