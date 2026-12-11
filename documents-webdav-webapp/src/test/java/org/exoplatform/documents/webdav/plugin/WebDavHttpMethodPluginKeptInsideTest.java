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
package org.exoplatform.documents.webdav.plugin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.documents.webdav.plugin.impl.CopyWebDavHandler;
import org.exoplatform.documents.webdav.plugin.impl.MoveWebDavHandler;
import org.exoplatform.documents.webdav.service.DocumentWebDavService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * {@link WebDavHttpMethodPlugin#checkKeptInside}: which requests are decided,
 * and the paths they are decided on, read as each handler reads them.
 */
@ExtendWith(MockitoExtension.class)
class WebDavHttpMethodPluginKeptInsideTest {

  private static final String   PATH = "/team (1)/plan.txt";

  @Mock
  private HttpServletRequest    request;

  @Mock
  private DocumentWebDavService documentWebDavService;

  private TestPlugin            plugin;

  @BeforeEach
  void setUp() {
    plugin = new TestPlugin();
    plugin.documentWebDavService = documentWebDavService;
    lenient().when(request.getRequestURI()).thenReturn("/webdav/drives/team%20%281%29/plan.txt");
    lenient().when(request.getRemoteUser()).thenReturn("john");
  }

  /**
   * Every method but GET and HEAD is decided on the request's path, the
   * method lower-cased as the action. Mutant: a method exempted.
   */
  @Test
  void everyMethodButGetAndHeadIsDecided() throws Exception {
    for (String method : List.of("PROPFIND",
                                 "PUT",
                                 "DELETE",
                                 "MKCOL",
                                 "LOCK",
                                 "UNLOCK",
                                 "PROPPATCH",
                                 "ORDERPATCH",
                                 "SEARCH",
                                 "REPORT",
                                 "VERSION-CONTROL",
                                 "CHECKIN",
                                 "CHECKOUT",
                                 "UNCHECKOUT",
                                 "OPTIONS")) {
      when(request.getMethod()).thenReturn(method);

      plugin.checkKeptInside(request);

      verify(documentWebDavService).checkKeptInside(PATH, null, method.toLowerCase(), "john");
    }
  }

  /** A method sent in lower case is decided as in upper case. */
  @Test
  void aLowerCaseMethodIsDecided() throws Exception {
    when(request.getMethod()).thenReturn("delete");

    plugin.checkKeptInside(request);

    verify(documentWebDavService).checkKeptInside(PATH, null, "delete", "john");
  }

  /**
   * GET and HEAD are left to their handlers, whatever their case. Mutant: the
   * exemption removed.
   */
  @Test
  void getAndHeadAreNotDecided() throws Exception {
    for (String method : List.of("GET", "HEAD", "get", "head")) {
      when(request.getMethod()).thenReturn(method);

      plugin.checkKeptInside(request);
    }

    verify(documentWebDavService, never()).checkKeptInside(anyString(), nullable(String.class), anyString(), anyString());
  }

  /**
   * A request with no user, an OPTIONS sent before authenticating, is not
   * decided: nothing is read in its name. Mutant: the user test removed.
   */
  @Test
  void aRequestWithNoUserIsNotDecided() throws Exception {
    when(request.getRemoteUser()).thenReturn(null);
    when(request.getMethod()).thenReturn("OPTIONS");

    plugin.checkKeptInside(request);

    verify(documentWebDavService, never()).checkKeptInside(any(), any(), any(), any());
  }

  /**
   * A method other than COPY and MOVE is decided on its path alone, a
   * Destination it sends ignored.
   */
  @Test
  void anotherMethodIgnoresADestination() throws Exception {
    when(request.getMethod()).thenReturn("PROPFIND");
    lenient().when(request.getHeader("Destination")).thenReturn("http://localhost/webdav/drives/other%20%282%29/plan.txt");

    plugin.checkKeptInside(request);

    verify(documentWebDavService).checkKeptInside(PATH, null, "propfind", "john");
  }

  /**
   * A COPY is decided on its Destination as well, read as the handler reads
   * it from the drive list. Mutant: COPY passing no Destination.
   */
  @Test
  void aCopyIsDecidedOnItsDestination() throws Exception {
    CopyWebDavHandler copy = new CopyWebDavHandler();
    copy.documentWebDavService = documentWebDavService;
    when(request.getMethod()).thenReturn("COPY");
    when(request.getHeader("Destination")).thenReturn("http://localhost/webdav/drives/other%20%282%29/new%20plan.txt");

    copy.checkKeptInside(request);

    verify(documentWebDavService).checkKeptInside(PATH, "/other (2)/new plan.txt", "copy", "john");
  }

  /**
   * A MOVE is decided on its Destination as well, read as the handler reads
   * it on a single mounted drive. Mutant: MOVE passing no Destination.
   */
  @Test
  void aMoveIsDecidedOnItsDestination() throws Exception {
    MoveWebDavHandler move = new MoveWebDavHandler();
    move.documentWebDavService = documentWebDavService;
    when(request.getRequestURI()).thenReturn("/webdav/drives/d/john%20%285%29/report.txt");
    when(request.getMethod()).thenReturn("MOVE");
    when(request.getHeader("Destination")).thenReturn("http://localhost/webdav/drives/d/team%20%281%29/report.txt");

    move.checkKeptInside(request);

    verify(documentWebDavService).checkKeptInside("/john (5)/report.txt", "/team (1)/report.txt", "move", "john");
  }

  /**
   * A COPY that sends no Destination is decided on its path alone; its
   * handler then answers it.
   */
  @Test
  void aCopyWithNoDestinationIsDecidedOnItsPath() throws Exception {
    CopyWebDavHandler copy = new CopyWebDavHandler();
    copy.documentWebDavService = documentWebDavService;
    when(request.getMethod()).thenReturn("COPY");
    when(request.getHeader("Destination")).thenReturn(null);

    copy.checkKeptInside(request);

    verify(documentWebDavService).checkKeptInside(PATH, null, "copy", "john");
  }

  private static class TestPlugin extends WebDavHttpMethodPlugin {

    public TestPlugin() {
      super("PROPFIND");
    }

    @Override
    public void handle(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
      throw new UnsupportedOperationException();
    }

  }

}
