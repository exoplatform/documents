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
package org.exoplatform.documents.webdav.plugin;

import static org.exoplatform.documents.webdav.model.constant.PropertyConstants.DAV_ALLPROP_INCLUDE;
import static org.exoplatform.documents.webdav.model.constant.PropertyConstants.getStatusDescription;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;

import javax.xml.namespace.QName;
import javax.xml.stream.*;
import javax.xml.stream.events.Characters;
import javax.xml.stream.events.StartElement;
import javax.xml.stream.events.XMLEvent;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.springframework.beans.factory.annotation.Autowired;

import org.exoplatform.common.http.HTTPStatus;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.webdav.model.WebDavException;
import org.exoplatform.documents.webdav.model.WebDavItem;
import org.exoplatform.documents.webdav.model.WebDavItemProperty;
import org.exoplatform.documents.webdav.service.DocumentWebDavService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.rest.ExtHttpHeaders;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.SneakyThrows;
import lombok.ToString;

@Getter
public abstract class WebDavHttpMethodPlugin {

  public static final String      CONTEXT_PATH                   = "/webdav/drives";                                 // NOSONAR

  public static final String      CONTEXT_PATH_ROOT              = CONTEXT_PATH + "/";                               // NOSONAR

  public static final String      CONTEXT_PATH_SINGLE_DRIVE      = CONTEXT_PATH + "/d";

  public static final String      CONTEXT_PATH_SINGLE_DRIVE_ROOT = CONTEXT_PATH_SINGLE_DRIVE + "/";                  // NOSONAR

  public static final String      OPAQUE_LOCK_TOKEN              = "opaquelocktoken";

  public static final String      INFINITY_DEPTH                 = "Infinity";

  public static final String      IF_MODIFIED_SINCE_PATTERN      = "EEE, dd MMM yyyy HH:mm:ss z";

  /**
   * The methods {@link #checkKeptInside} leaves to their handler: what GET and
   * HEAD may serve from a space keeping its documents inside is their own rule.
   */
  public static final Set<String> KEPT_INSIDE_UNCHECKED_METHODS  = Set.of("GET", "HEAD");

  public static final String      DEFAULT_XML_ENCODING           = StandardCharsets.UTF_8.name();

  protected static final Log      LOG                            = ExoLogger.getLogger(WebDavHttpMethodPlugin.class);

  @Autowired
  @EqualsAndHashCode.Exclude
  @ToString.Exclude
  protected DocumentWebDavService documentWebDavService;

  private String                  method;

  protected WebDavHttpMethodPlugin(String method) {
    this.method = method;
  }

  /**
   * Handles the WebDav Request switch designated method
   * 
   * @param httpRequest {@link HttpServletRequest}
   * @param httpResponse {@link HttpServletResponse}
   * @throws WebDavException when an error happened while handling the operation
   */
  public abstract void handle(HttpServletRequest httpRequest, HttpServletResponse httpResponse) throws WebDavException;

  /**
   * Refuses, before the handler runs, a request on a path of a space that
   * keeps its documents inside, every method but GET and HEAD
   * ({@link #KEPT_INSIDE_UNCHECKED_METHODS}): the paths are read as the
   * handler reads them, a COPY's or a MOVE's Destination included
   * ({@link #getKeptInsideDestinationPath}), and decided by
   * {@link DocumentWebDavService#checkKeptInside}. A request with no user is
   * not decided: nothing is read in its name.
   *
   * @param httpRequest {@link HttpServletRequest}
   * @throws DocumentSharingRefusedException when the request is refused
   * @throws WebDavException with status 403 when it cannot be decided
   */
  public void checkKeptInside(HttpServletRequest httpRequest) throws DocumentSharingRefusedException, WebDavException {
    String username = httpRequest.getRemoteUser();
    String requestMethod = StringUtils.upperCase(httpRequest.getMethod(), Locale.ROOT);
    if (StringUtils.isBlank(username) || KEPT_INSIDE_UNCHECKED_METHODS.contains(requestMethod)) {
      return;
    }
    documentWebDavService.checkKeptInside(getResourcePath(httpRequest),
                                          getKeptInsideDestinationPath(httpRequest),
                                          StringUtils.lowerCase(requestMethod, Locale.ROOT),
                                          username);
  }

  /**
   * Creates the list of Lock tokens from Lock-Token and If headers.
   * 
   * @param httpRequest {@link HttpServletRequest}
   * @return the {@link List} of lock tokens hold by current WebDav Session sent
   *         in HTTP Request Headers
   */
  protected List<String> getLockTokens(HttpServletRequest httpRequest) {
    String lockTokenHeader = httpRequest.getHeader(ExtHttpHeaders.LOCKTOKEN);
    String ifHeader = httpRequest.getHeader(ExtHttpHeaders.IF);
    ArrayList<String> lockTokens = new ArrayList<>();
    if (lockTokenHeader != null) {
      if (lockTokenHeader.startsWith("<")) {
        lockTokenHeader = lockTokenHeader.substring(1, lockTokenHeader.length() - 1);
      }
      if (lockTokenHeader.contains(OPAQUE_LOCK_TOKEN)) {
        lockTokenHeader = lockTokenHeader.split(":")[1];
      }
      lockTokens.add(lockTokenHeader);
    }

    if (ifHeader != null) {
      String headerLockToken = ifHeader.substring(ifHeader.indexOf("("));
      headerLockToken = headerLockToken.substring(2, headerLockToken.length() - 2);
      if (headerLockToken.contains(OPAQUE_LOCK_TOKEN)) {
        headerLockToken = headerLockToken.split(":")[1];
      }
      lockTokens.add(headerLockToken);
    }
    return lockTokens;
  }

  protected String getResourcePath(HttpServletRequest httpRequest) {
    String resourcePath = Arrays.stream(httpRequest.getRequestURI().substring(getBaseUri(httpRequest).length()).split("/"))
                                .map(WebDavHttpMethodPlugin::decodePathSegment)
                                .collect(Collectors.joining("/"));
    return StringUtils.isBlank(resourcePath) ? "/" : resourcePath;
  }

  @SneakyThrows
  protected URI getResourceUri(HttpServletRequest httpRequest) {
    return new URI(getBaseUrl(httpRequest) + Arrays.stream(getResourcePath(httpRequest).split("/"))
                                                   .map(s -> URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"))
                                                   .collect(Collectors.joining("/")));
  }

  /**
   * Decodes a raw URI path segment. Unlike {@link URLDecoder#decode(String, java.nio.charset.Charset)},
   * which implements {@code application/x-www-form-urlencoded} semantics and wrongly turns a literal
   * '+' into a space, this only unescapes percent-encoded sequences and leaves literal '+' untouched,
   * since '+' has no special meaning in a URI path segment (RFC 3986).
   */
  protected static String decodePathSegment(String segment) {
    return URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8);
  }

  protected String getBaseUrl(HttpServletRequest httpRequest) {
    return CommonsUtils.getCurrentDomain() + getBaseUri(httpRequest);
  }

  /**
   * Tells the two mount modes apart: the drive list is served under
   * {@link #CONTEXT_PATH}, a single drive under
   * {@link #CONTEXT_PATH_SINGLE_DRIVE}.
   * <p>
   * The test is on the <b>path segment</b>, not on a substring: a drive-list
   * request carries the drive name in the very position the single-drive marker
   * occupies, and Space pretty names are lower-cased, so
   * <code>/webdav/drives/dev_team%20%2831%29</code> merely <i>contains</i>
   * <code>/webdav/drives/d</code>. Reading that as a single-drive request ate
   * the first character of the drive name and dropped the leading '/' of the
   * resource path, so every href emitted for such a drive was wrong.
   * <p>
   * The <code>equals</code> half is <b>defence in depth, unreachable today</b>:
   * {@code WebDavRest#handle} answers the bare <code>/webdav/drives/d</code> and
   * <code>/webdav/drives/d/</code> with a 302 to <code>/webdav/drives/</code>
   * before any plugin runs, so only the <code>startsWith</code> half fires in
   * production. It is kept because that gate lives in another class: were it
   * relaxed, the bare path must still resolve to the single-drive base rather
   * than to the resource <code>/d</code>, whose segment carries no
   * <code>(&lt;id&gt;)</code> and would 404.
   *
   * @param httpRequest {@link HttpServletRequest}
   * @return the base URI the resource path and the emitted hrefs are relative to
   */
  private String getBaseUri(HttpServletRequest httpRequest) {
    String requestUri = httpRequest.getRequestURI();
    if (StringUtils.equals(requestUri, CONTEXT_PATH_SINGLE_DRIVE)
        || StringUtils.startsWith(requestUri, CONTEXT_PATH_SINGLE_DRIVE_ROOT)) {
      return CONTEXT_PATH_SINGLE_DRIVE;
    } else {
      return CONTEXT_PATH;
    }
  }

  @SneakyThrows
  protected WebDavItemProperty parseRequestBodyAsWebDavItemProperty(HttpServletRequest httpRequest) {
    try (InputStream inputStream = httpRequest.getInputStream()) {
      if (inputStream.available() > 0) {
        return parseWebDavItemProperty(inputStream);
      }
    }
    return null;
  }

  protected String getDepth(HttpServletRequest httpRequest) {
    return httpRequest.getHeader(ExtHttpHeaders.DEPTH);
  }

  protected int getDepthInt(HttpServletRequest httpRequest) {
    String depth = getDepth(httpRequest);
    return StringUtils.isBlank(depth) || Strings.CI.equals(depth, INFINITY_DEPTH) ? -1 : Integer.parseInt(depth);
  }

  protected String getDestinationPath(HttpServletRequest httpRequest) {
    String resourcePath = Arrays.stream(Arrays.asList(httpRequest.getHeader(ExtHttpHeaders.DESTINATION)
                                                                 .split(getBaseUri(httpRequest)))
                                              .getLast()
                                              .split("/"))
                                .map(WebDavHttpMethodPlugin::decodePathSegment)
                                .collect(Collectors.joining("/"));
    return StringUtils.isBlank(resourcePath) ? "/" : resourcePath;
  }

  /**
   * @param httpRequest {@link HttpServletRequest}
   * @return the Destination {@link #checkKeptInside} decides as well, as the
   *         handler reads it: none but for a COPY or a MOVE
   */
  protected String getKeptInsideDestinationPath(HttpServletRequest httpRequest) {
    return null;
  }

  /**
   * @param httpRequest {@link HttpServletRequest}
   * @return the Destination as {@link #getDestinationPath} reads it, null when
   *         the request sends none: its handler then answers it
   */
  protected String getSentDestinationPath(HttpServletRequest httpRequest) {
    return StringUtils.isBlank(httpRequest.getHeader(ExtHttpHeaders.DESTINATION)) ? null : getDestinationPath(httpRequest);
  }

  /**
   * @return false only when the request says "Overwrite: F"; an absent header
   *         means "T" (RFC 4918, section 10.6)
   */
  protected boolean getOverwriteParameter(HttpServletRequest httpRequest) {
    return !Strings.CI.equals("f", httpRequest.getHeader(ExtHttpHeaders.OVERWRITE));
  }

  protected boolean getRemoveDestinationParameter(HttpServletRequest httpRequest) {
    return Strings.CI.equals("t", httpRequest.getHeader(ExtHttpHeaders.OVERWRITE));
  }

  @SneakyThrows
  protected boolean checkModified(HttpServletRequest httpRequest,
                                  String resourcePath,
                                  String version) {
    long lastModifiedDate = documentWebDavService.getLastModifiedDate(resourcePath, version, httpRequest.getRemoteUser());
    String ifNoneMatch = httpRequest.getHeader(ExtHttpHeaders.IF_NONE_MATCH); // NOSONAR
    if (ifNoneMatch != null) {
      if ("*".equals(ifNoneMatch)) {
        return true;
      } else if (lastModifiedDate > 0) {
        String resourceEntityTag = String.format("W/%s", lastModifiedDate);
        return Arrays.stream(ifNoneMatch.split(",")).noneMatch(resourceEntityTag::equalsIgnoreCase);
      }
    }
    String ifModifiedSince = httpRequest.getHeader(ExtHttpHeaders.IF_MODIFIED_SINCE); // NOSONAR
    if (ifModifiedSince != null && lastModifiedDate > 0) {
      Date modifiedDate = new Date(lastModifiedDate);
      DateFormat dateFormat = new SimpleDateFormat(IF_MODIFIED_SINCE_PATTERN, Locale.US);
      Date ifModifiedSinceDate = dateFormat.parse(ifModifiedSince);
      return modifiedDate.getTime() > ifModifiedSinceDate.getTime();
    }
    return true;
  }

  @SneakyThrows
  protected void writeResponse(HttpServletResponse httpResponse, int httpCode, String content) {
    httpResponse.setStatus(httpCode);
    PrintWriter writer = httpResponse.getWriter();
    writer.print(content);
    writer.close();
  }

  public final Map<String, Collection<WebDavItemProperty>> getRequestedPropertyStats(WebDavItem resource,
                                                                                     Set<QName> requestPropertyNames) {
    Map<String, Collection<WebDavItemProperty>> propStats = new HashMap<>();
    String statName = getStatusDescription(HTTPStatus.OK);
    if (requestPropertyNames == null) {
      propStats.put(statName, resource.getProperties(false));
    } else {
      if (requestPropertyNames.contains(DAV_ALLPROP_INCLUDE)) {
        propStats.put(statName, resource.getProperties(false));
        requestPropertyNames.remove(DAV_ALLPROP_INCLUDE);
      }
      for (QName propName : requestPropertyNames) {
        WebDavItemProperty prop = resource.getProperty(propName);
        propStats.getOrDefault(statName, new ArrayList<>())
                 .add(prop);
      }
    }
    return propStats;
  }

  protected Set<QName> getRequestPropertyNames(WebDavItemProperty body) {
    if (body == null) {
      return null; // NOSONAR must be null
    } else {
      HashSet<QName> names = new HashSet<>();
      WebDavItemProperty propBody = body.getChild(DAV_ALLPROP_INCLUDE);
      if (propBody != null) {
        names.add(DAV_ALLPROP_INCLUDE);
      } else {
        propBody = body.getChild(0);
      }
      List<WebDavItemProperty> properties = propBody.getChildren();
      Iterator<WebDavItemProperty> propIter = properties.iterator();
      while (propIter.hasNext()) {
        WebDavItemProperty property = propIter.next();
        names.add(property.getName());
      }
      return names;
    }
  }

  protected String getRequestPropertyType(WebDavItemProperty body) {
    if (body == null) {
      return "allprop";
    } else if (body.getChild(DAV_ALLPROP_INCLUDE) != null) {
      return "include";
    } else {
      QName name = body.getChild(0).getName();
      if (name.getNamespaceURI().equals("DAV:")) {
        return name.getLocalPart();
      } else {
        return null;
      }
    }
  }

  @SneakyThrows
  private WebDavItemProperty parseWebDavItemProperty(InputStream entityStream) { // NOSONAR
    WebDavItemProperty rootProperty = null;
    LinkedList<WebDavItemProperty> curProperty = new LinkedList<>();
    try {
      XMLInputFactory factory = XMLInputFactory.newInstance();
      factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
      factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
      factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);

      factory.setXMLResolver((publicID, systemID, baseURI, namespace) -> {
        throw new XMLStreamException("External entities disabled");
      });

      XMLEventReader reader = factory.createXMLEventReader(entityStream);
      XMLEventReader fReader = factory.createFilteredReader(reader,
                                                            event -> !(event.isCharacters()
                                                                       && ((Characters) event).isWhiteSpace()));
      while (fReader.hasNext()) {
        XMLEvent event = fReader.nextEvent();
        switch (event.getEventType()) {
        case XMLStreamConstants.START_ELEMENT:
          StartElement element = event.asStartElement();
          QName name = element.getName();
          WebDavItemProperty prop = new WebDavItemProperty(name);
          if (!curProperty.isEmpty())
            curProperty.getLast().addChild(prop);
          else
            rootProperty = prop;
          curProperty.addLast(prop);
          break;
        case XMLStreamConstants.END_ELEMENT:
          curProperty.removeLast();
          break;
        case XMLStreamConstants.CHARACTERS:
          String chars = event.asCharacters().getData();
          curProperty.getLast().setValue(chars);
          break;
        default:
          break;
        }
      }

      return rootProperty;
    } catch (FactoryConfigurationError e) {
      throw new IOException(e.getMessage(), e);
    } catch (XMLStreamException e) {
      if (LOG.isDebugEnabled()) {
        LOG.warn("An XMLStreamException occurs", e);
      }
      return null;
    } catch (RuntimeException e) {
      if ("com.ctc.wstx.exc.WstxLazyException".equals(e.getClass().getName())) { // NOSONAR
        if (LOG.isDebugEnabled()) {
          LOG.warn(e.getMessage(), e);
        }
        return null;
      } else {
        throw e;
      }
    }
  }

}
