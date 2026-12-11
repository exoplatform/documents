/**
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
package org.exoplatform.documents.webdav.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.webdav.model.WebDavException;
import org.exoplatform.documents.webdav.plugin.WebDavHttpMethodPlugin;
import org.exoplatform.documents.webdav.plugin.impl.WebDavErrorHandler;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * EXO-90128 — the repository refuses an operation the user has no right to with
 * a JCR AccessDeniedException, which carries no WebDavException in its chain. It
 * used to fall through to the generic handler, so renaming a file one may not
 * write answered 500 and filed a WARN, instead of answering 403 quietly.
 */
@ExtendWith(MockitoExtension.class)
public class WebDavHttpMethodDispatcherTest {

  @Mock
  private WebDavHttpMethodPlugin      moveHandler;

  @Mock
  private WebDavErrorHandler          errorHandler;

  @Mock
  private DocumentWebDavService       documentWebDavService;

  @Mock
  private HttpServletRequest          request;

  @Mock
  private HttpServletResponse         response;

  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

  private Logger                      logger;

  private WebDavHttpMethodDispatcher  dispatcher;

  @BeforeEach
  @SuppressWarnings("unchecked")
  public void setUp() throws Exception {
    logger = (Logger) LoggerFactory.getLogger(WebDavHttpMethodDispatcher.class);
    appender.start();
    logger.addAppender(appender);
    dispatcher = new WebDavHttpMethodDispatcher();
    setField("handlers", List.of(moveHandler));
    setField("errorHandler", errorHandler);
    setField("documentWebDavService", documentWebDavService);
    lenient().when(moveHandler.getMethod()).thenReturn("MOVE");
    dispatcher.init();
    lenient().when(request.getMethod()).thenReturn("MOVE");
    lenient().when(request.getRequestURI()).thenReturn("/webdav/drives/d/space%20%2825%29/sample.docx");
  }

  @AfterEach
  public void tearDown() {
    logger.detachAppender(appender);
    appender.stop();
  }

  /**
   * With no WebDavException in the chain, the storage implementation is asked
   * what its own failure means — this layer knows nothing of JCR.
   */
  @Test
  public void testStorageTranslationIsUsedWhenThereIsNoWebDavException() throws Exception {
    IllegalStateException failure = new IllegalStateException("denied");
    when(documentWebDavService.toWebDavException(failure)).thenReturn(new WebDavException(403, "denied"));
    whenHandlerThrows(failure);

    dispatcher.handle(request, response);

    verify(response).sendError(403, "denied");
  }

  /**
   * A status the code chose deliberately outranks whatever the storage would
   * infer from the failure carrying it, however far down it sits.
   */
  @Test
  public void testWebDavExceptionOutranksTheStorageTranslation() throws Exception {
    whenHandlerThrows(new RuntimeException("outer", new IllegalStateException("carrier", new WebDavException(404, "gone"))));
    lenient().when(documentWebDavService.toWebDavException(any())).thenReturn(new WebDavException(403, "denied"));

    dispatcher.handle(request, response);

    verify(response).sendError(404, "gone");
    verify(documentWebDavService, never()).toWebDavException(any());
  }

  /**
   * A failure the contract does not cover really is a 500 — the translation must
   * not swallow genuine faults into a tidy status.
   */
  @Test
  public void testUnmappedFailureStillAnswersServerError() throws Exception {
    whenHandlerThrows(new IllegalStateException("boom"));

    dispatcher.handle(request, response);

    verify(response).sendError(500, "boom");
  }

  /**
   * A WebDavException that arrives <b>wrapped</b> is the only way the chain walk's
   * WebDavException arm is ever reached: one thrown bare is caught a frame above,
   * by the dispatcher's own catch clause. Without this the arm was dead in the
   * suite while a pin appeared to cover it.
   */
  @Test
  public void testWrappedWebDavExceptionKeepsItsOwnStatus() throws Exception {
    whenHandlerThrows(new RuntimeException("wrapped", new WebDavException(404, "gone")));

    dispatcher.handle(request, response);

    verify(response).sendError(404, "gone");
  }

  @Test
  public void testWebDavExceptionKeepsItsOwnStatus() throws Exception {
    whenHandlerThrows(new WebDavException(409, "conflict"));

    dispatcher.handle(request, response);

    verify(response).sendError(409, "conflict");
  }

  /**
   * A request refused because another user holds the document's lock is an
   * expected refusal, answered 423 without a warning, as a 403 or a 404 is.
   */
  @Test
  public void testLockRefusalIsAnsweredWithoutAWarning() throws Exception {
    whenHandlerThrows(new WebDavException(423, "locked"));

    dispatcher.handle(request, response);

    verify(response).sendError(423, "locked");
    assertEquals(List.of(), warnings());
  }

  /**
   * Any other status the WebDAV code chose is reported, as a request the server
   * could not take.
   */
  @Test
  public void testConflictIsLoggedAsAWarning() throws Exception {
    whenHandlerThrows(new WebDavException(409, "conflict"));

    dispatcher.handle(request, response);

    verify(response).sendError(409, "conflict");
    assertEquals(1, warnings().size());
  }

  private List<String> warnings() {
    return appender.list.stream()
                        .filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN))
                        .map(ILoggingEvent::getFormattedMessage)
                        .toList();
  }

  /**
   * A request its document's space refuses is answered 403 with the code as
   * its body, logged on the WebDAV channel for the requesting user, and its
   * handler never runs. Mutants: the check not run; the refusal not logged;
   * the code not written.
   */
  @Test
  public void testKeptInsideRefusalAnswers403WithItsCodeAndIsLogged() throws Exception {
    DocumentSharingRefusedException refusal =
                                            spy(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT,
                                                                                    1L,
                                                                                    "doc",
                                                                                    "move"));
    doThrow(refusal).when(moveHandler).checkKeptInside(request);
    when(request.getRemoteUser()).thenReturn("john");
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    dispatcher.handle(request, response);

    verify(refusal).audit("john", DocumentSharingRefusedException.WEBDAV_CHANNEL);
    verify(response).setStatus(403);
    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_COPY_MOVE_SHORTCUT, body.toString());
    verify(moveHandler, never()).handle(request, response);
    verify(response, never()).sendError(anyInt(), anyString());
    assertEquals("WebDAV", DocumentSharingRefusedException.WEBDAV_CHANNEL);
  }

  /** The check runs before the handler. Mutant: the check moved after it. */
  @Test
  public void testKeptInsideCheckRunsBeforeTheHandler() throws Exception {
    dispatcher.handle(request, response);

    InOrder inOrder = inOrder(moveHandler);
    inOrder.verify(moveHandler).checkKeptInside(request);
    inOrder.verify(moveHandler).handle(request, response);
  }

  /**
   * A request whose check cannot be decided is answered 403 and its handler
   * never runs.
   */
  @Test
  public void testUndecidedKeptInsideCheckAnswers403() throws Exception {
    doThrow(new WebDavException(403, "undecided")).when(moveHandler).checkKeptInside(request);

    dispatcher.handle(request, response);

    verify(response).sendError(403, "undecided");
    verify(moveHandler, never()).handle(request, response);
  }

  /**
   * A method no handler serves is answered as such, never decided. Mutant:
   * the error handler checked.
   */
  @Test
  public void testAMethodNoHandlerServesIsNotChecked() throws Exception {
    when(request.getMethod()).thenReturn("PATCH");

    dispatcher.handle(request, response);

    verify(errorHandler, never()).checkKeptInside(any());
    verify(errorHandler).handle(request, response);
  }

  private void whenHandlerThrows(Throwable throwable) throws WebDavException {
    doAnswer(invocation -> {
      sneakyThrow(throwable);
      return null;
    }).when(moveHandler).handle(request, response);
  }

  /**
   * The verb handlers reach the dispatcher through Lombok's {@code @SneakyThrows},
   * so a checked repository exception really does escape a signature that does
   * not declare it. The test raises it the same way.
   */
  @SuppressWarnings("unchecked")
  private static <E extends Throwable> void sneakyThrow(Throwable throwable) throws E {
    throw (E) throwable;
  }

  private void setField(String name, Object value) throws Exception {
    Field field = WebDavHttpMethodDispatcher.class.getDeclaredField(name);
    field.setAccessible(true); // NOSONAR
    field.set(dispatcher, value); // NOSONAR
  }

}
