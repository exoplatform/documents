/**
 * Copyright (C) 2025 eXo Platform SAS.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, see<http://www.gnu.org/licenses/>.
*/
package org.exoplatform.documents.webdav.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.http.HttpHeaders;
import org.apache.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.webdav.model.WebDavException;
import org.exoplatform.documents.webdav.plugin.WebDavHttpMethodPlugin;
import org.exoplatform.documents.webdav.plugin.impl.WebDavErrorHandler;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.SneakyThrows;

@Component
public class WebDavHttpMethodDispatcher {

  protected static final Log                  LOG = ExoLogger.getLogger(WebDavHttpMethodDispatcher.class);

  @Autowired
  private List<WebDavHttpMethodPlugin>        handlers;

  @Autowired
  private WebDavErrorHandler                  errorHandler;

  @Autowired
  private DocumentWebDavService               documentWebDavService;

  private Map<String, WebDavHttpMethodPlugin> handlersByMethod;

  @PostConstruct
  protected void init() {
    handlersByMethod = handlers.stream()
                               .collect(Collectors.toMap(WebDavHttpMethodPlugin::getMethod,
                                                         Function.identity()));
  }

  /**
   * Handles All WebDav Requests. A main operations which will dispatch the
   * request into the adequate {@link WebDavHttpMethodPlugin}
   * 
   * @param httpRequest {@link HttpServletRequest}
   * @param httpResponse {@link HttpServletResponse}
   */
  @SneakyThrows
  public void handle(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
    WebDavHttpMethodPlugin handler = handlersByMethod.getOrDefault(httpRequest.getMethod().toUpperCase(), errorHandler);
    try {
      if (handler != errorHandler) {
        // decided before any handler runs; a method no handler serves is
        // answered as such
        handler.checkKeptInside(httpRequest);
      }
      handler.handle(httpRequest, httpResponse);
    } catch (DocumentSharingRefusedException e) {
      e.audit(httpRequest.getRemoteUser(), DocumentSharingRefusedException.WEBDAV_CHANNEL);
      writeRefusal(httpResponse, e.getMessage());
    } catch (WebDavException e) {
      handleWebDavException(httpRequest, httpResponse, e);
    } catch (Exception e) {
      WebDavException webDavException = getWebDavException(e);
      if (webDavException == null) {
        LOG.warn("Unknown error while handling WebDav method '{}' and URI '{}'",
                 httpRequest.getMethod(),
                 httpRequest.getRequestURI(),
                 e);
        httpResponse.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache");
        httpResponse.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, e.getMessage());
      } else {
        handleWebDavException(httpRequest, httpResponse, webDavException);
      }
    }
  }

  /**
   * Answers a request its document's space refuses: 403, with the code naming
   * the rule as its body, which the client shows through its label.
   */
  private void writeRefusal(HttpServletResponse httpResponse, String messageCode) throws IOException {
    httpResponse.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache");
    httpResponse.setStatus(HttpServletResponse.SC_FORBIDDEN);
    httpResponse.setContentType("text/plain");
    httpResponse.setCharacterEncoding(StandardCharsets.UTF_8.name());
    httpResponse.getWriter().write(messageCode);
  }

  private void handleWebDavException(HttpServletRequest httpRequest,
                                     HttpServletResponse httpResponse,
                                     WebDavException e) throws IOException {
    if (e.getHttpError() != HttpStatus.SC_NOT_FOUND
        && e.getHttpError() != HttpStatus.SC_FORBIDDEN
        && e.getHttpError() != HttpStatus.SC_LOCKED) {
      LOG.warn("Bad Request sent to WebDav using method '{}' and URI '{}'",
               httpRequest.getMethod(),
               httpRequest.getRequestURI(),
               e);
    } else if (LOG.isDebugEnabled()) {
      // not an incident, but a refused request now leaves no other trace
      LOG.debug("WebDav method '{}' on URI '{}' refused with status {}",
                httpRequest.getMethod(),
                httpRequest.getRequestURI(),
                e.getHttpError(),
                e);
    }
    httpResponse.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache");
    httpResponse.sendError(e.getHttpError(), e.getMessage());
  }

  /**
   * Finds the HTTP status a failure should carry: a {@link WebDavException}
   * anywhere in the cause chain is a status the code chose deliberately and
   * wins, and otherwise the storage implementation is asked to translate its own
   * failure ({@link DocumentWebDavService#toWebDavException}).
   * <p>
   * Before that translation existed, a repository refusing an operation the user
   * has no right to fell through to the generic handler, and renaming a file one
   * may not write answered <b>500 plus a WARN</b> rather than 403 — telling the
   * client the server broke, and filing a normal refusal as an incident
   * (<code>backend-spring.md</code> §5). The translation itself lives in the
   * storage module, so this layer, which is transport, keeps no knowledge of the
   * storage's exception types.
   *
   * @param throwable the failure a handler raised
   * @return the exception to answer with, or null to fall back to a 500
   */
  private WebDavException getWebDavException(Throwable throwable) {
    for (Throwable e = throwable; e != null; e = e.getCause()) {
      if (e instanceof WebDavException webDavException) {
        return webDavException;
      }
    }
    return documentWebDavService.toWebDavException(throwable);
  }

}
