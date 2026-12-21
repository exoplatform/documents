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

import java.net.URI;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.documents.exception.PublicLinkRefusedException;
import org.exoplatform.documents.model.DownloadContent;
import org.exoplatform.documents.model.DownloadTooLargeException;
import org.exoplatform.documents.rest.util.ContentDispositionUtils;
import org.exoplatform.documents.service.ExternalDownloadService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * The download of a public link's document from the link's page, which posts
 * the link's password in the request's body, never in its URL. The service
 * decides the link; the document is sent as an attachment, a folder as its
 * zip, read as it is sent, with its length. A refusal or a failure sends the
 * visitor back to the link's page, whose {@code error} parameter tells which. No answer is kept by a cache: each depends on a link
 * that changes at any time.
 */
@RestController
@RequestMapping("/public-downloads")
@Tag(name = "/documents-portlet/rest/public-downloads", description = "The download of the documents of public links")
public class PublicDocumentDownloadRest {

  /** The page's error for a password that is not the link's. */
  public static final String            ERROR_PASSWORD = "password";

  /** The page's error for a link past its expiration date. */
  public static final String            ERROR_EXPIRED  = "expired";

  /**
   * The page's error for a link that serves nothing: no link, the link of a
   * document whose space keeps its documents inside, a document no longer
   * there or in the trash, a folder its link's creator can no longer read.
   */
  public static final String            ERROR_INACTIVE = "inactive";

  /** The page's error for a download that failed to be built or sent. */
  public static final String            ERROR_FAILED   = "failed";

  /** The page of a public link, under the portal container's path. */
  static final String                   LINK_PAGE      = "download-document";

  private static final Log              LOG            = ExoLogger.getLogger(PublicDocumentDownloadRest.class);

  /** Every answer: each depends on a link that changes at any time. */
  private static final CacheControl     NO_STORE       = CacheControl.noStore().cachePrivate();

  private final ExternalDownloadService externalDownloadService;

  @Autowired
  public PublicDocumentDownloadRest(ExternalDownloadService externalDownloadService) {
    this.externalDownloadService = externalDownloadService;
  }

  @PostMapping(consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
  @Operation(summary = "Downloads the document of a public link", method = "POST",
             description = "Sends the document of a public link as an attachment, a folder as its zip, and sends the visitor back to the link's page when the link refuses it or the download fails")
  @ApiResponses(value = { @ApiResponse(responseCode = "200", description = "The document, as an attachment"),
      @ApiResponse(responseCode = "303", description = "Back to the link's page, whose error parameter is password, expired, inactive or failed"),
      @ApiResponse(responseCode = "400", description = "No node id: the body names the missing parameter"), })
  public ResponseEntity<Object> downloadDocument(@Parameter(description = "The id of the document the public link names", required = true)
                                                 @RequestParam(name = "nodeId", required = false)
                                                 String nodeId,
                                                 @Parameter(description = "The password of the public link, when it has one")
                                                 @RequestParam(name = "password", required = false)
                                                 String password) {
    if (StringUtils.isBlank(nodeId)) {
      return ResponseEntity.badRequest().cacheControl(NO_STORE).contentType(MediaType.TEXT_PLAIN).body("nodeId is mandatory");
    }
    DownloadContent download;
    try {
      download = externalDownloadService.openDocumentDownload(nodeId, password);
    } catch (PublicLinkRefusedException e) {
      return backToTheLinkPage(nodeId, switch (e.getAccess()) {
      case INVALID_PASSWORD -> ERROR_PASSWORD;
      case EXPIRED -> ERROR_EXPIRED;
      // No link, and a protected document's link, answer alike
      default -> ERROR_INACTIVE;
      });
    } catch (ObjectNotFoundException e) {
      LOG.debug("Public link of document {} cannot be downloaded", nodeId, e);
      return backToTheLinkPage(nodeId, ERROR_INACTIVE);
    } catch (DownloadTooLargeException e) {
      LOG.warn("Download of document {} refused: {}", nodeId, e.getMessage());
      return backToTheLinkPage(nodeId, ERROR_FAILED);
    } catch (Exception e) {
      LOG.error("Error while downloading document {}", nodeId, e);
      return backToTheLinkPage(nodeId, ERROR_FAILED);
    }
    // The converter closes the content once it is sent: a file's session or a
    // folder's zip, which closing deletes
    ResponseEntity.BodyBuilder answer = ResponseEntity.ok()
                                                      .cacheControl(NO_STORE)
                                                      .contentType(toMediaType(download.mimeType()))
                                                      .header(HttpHeaders.CONTENT_DISPOSITION,
                                                              ContentDispositionUtils.attachment(download.itemName()))
                                                      .header("X-Content-Type-Options", "nosniff");
    if (download.size() >= 0) {
      answer.contentLength(download.size());
    }
    return answer.body(new InputStreamResource(download.content()));
  }

  /**
   * @return a 303 to the link's page, its path built from the portal container
   *         and the node id as one encoded segment, never a host: the visitor
   *         can be sent nowhere else
   */
  private ResponseEntity<Object> backToTheLinkPage(String nodeId, String error) {
    URI linkPage = UriComponentsBuilder.newInstance()
                                       .pathSegment(PortalContainer.getCurrentPortalContainerName(), LINK_PAGE, nodeId)
                                       .queryParam("error", error)
                                       .build()
                                       .encode()
                                       .toUri();
    return ResponseEntity.status(HttpStatus.SEE_OTHER)
                         .cacheControl(NO_STORE)
                         .location(linkPage)
                         .build();
  }

  private static MediaType toMediaType(String mimeType) {
    try {
      return StringUtils.isBlank(mimeType) ? MediaType.APPLICATION_OCTET_STREAM : MediaType.parseMediaType(mimeType);
    } catch (InvalidMediaTypeException e) {
      return MediaType.APPLICATION_OCTET_STREAM;
    }
  }

}
