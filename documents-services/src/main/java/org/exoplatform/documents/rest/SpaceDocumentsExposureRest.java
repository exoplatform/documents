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
 */
package org.exoplatform.documents.rest;

import java.util.List;
import java.util.concurrent.Callable;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.model.SharedOutsideDocumentPage;
import org.exoplatform.documents.rest.model.SharedOutsideDocumentEntity;
import org.exoplatform.documents.rest.model.SharedOutsideDocumentsEntity;
import org.exoplatform.documents.rest.util.SharedOutsideEntityBuilder;
import org.exoplatform.documents.service.SpaceDocumentsExposureService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;

/**
 * The documents of a space shared outside the space, for a manager of the
 * space: their list and the removal of the access outside the space one of
 * them holds. Each entry names the space and the caller to the service, which
 * decides who may do what. What the service refuses is told by the status of
 * its kind with a message code and nothing else; a failure of the server by a
 * 500 with a fixed code. No answer is kept by a cache.
 */
@RestController
@RequestMapping("/space/{spaceId}/exposure/sharedOutside")
@Tag(name = "/documents-portlet/rest/space/{spaceId}/exposure/sharedOutside",
     description = "The documents of a space shared outside the space")
public class SpaceDocumentsExposureRest {

  /** What the message codes of a refusal start with. */
  static final String                         CODE_PREFIX = "documents.space.exposure.";

  /** The space, or the document among the space's, does not exist. */
  static final String                         NOT_FOUND   = CODE_PREFIX + "notFound";

  /** The server failed. */
  static final String                         UNEXPECTED  = CODE_PREFIX + "unexpected";

  private static final Log                    LOG         = ExoLogger.getLogger(SpaceDocumentsExposureRest.class);

  private final SpaceDocumentsExposureService exposureService;

  private final IdentityManager               identityManager;

  private final SpaceService                  spaceService;

  private final OrganizationService           organizationService;

  @Autowired
  public SpaceDocumentsExposureRest(SpaceDocumentsExposureService exposureService,
                                    IdentityManager identityManager,
                                    SpaceService spaceService,
                                    OrganizationService organizationService) {
    this.exposureService = exposureService;
    this.identityManager = identityManager;
    this.spaceService = spaceService;
    this.organizationService = organizationService;
  }

  @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
  @Secured("users")
  @Operation(summary = "Lists the documents of a space shared outside the space", method = "GET",
             description = "Returns, for a manager of a space that keeps its documents inside, a page of its documents and folders shared outside the space, those of the trash included, each with whom it is shared, sorted by name then identifier, with the size of the whole list")
  @ApiResponses(value = { @ApiResponse(responseCode = "200", description = "Request fulfilled"),
      @ApiResponse(responseCode = "400", description = "Invalid offset or limit"),
      @ApiResponse(responseCode = "403", description = "The user does not manage the space, or the space does not keep its documents inside"),
      @ApiResponse(responseCode = "404", description = "Space not found"), })
  public ResponseEntity<Object> getSharedOutsideDocuments(HttpServletRequest request,
                                                          @Parameter(description = "Space technical identifier", required = true) @PathVariable("spaceId") long spaceId,
                                                          @Parameter(description = "Index of the first document of the page, from 0") @RequestParam(name = "offset", defaultValue = "0") int offset,
                                                          @Parameter(description = "Maximum count of documents of the page, at most 100") @RequestParam(name = "limit", defaultValue = "20") int limit) {
    return answer(() -> {
      SharedOutsideDocumentPage page = exposureService.getSharedOutsideDocuments(spaceId, offset, limit, request.getRemoteUser());
      List<SharedOutsideDocumentEntity> documents = page.documents()
                                                        .stream()
                                                        .map(document -> SharedOutsideEntityBuilder.toEntity(document,
                                                                                                             identityManager,
                                                                                                             spaceService,
                                                                                                             organizationService))
                                                        .toList();
      return ResponseEntity.ok().cacheControl(noStore()).body(new SharedOutsideDocumentsEntity(documents, page.size(), offset, limit));
    });
  }

  @DeleteMapping(path = "{documentId}")
  @Secured("users")
  @Operation(summary = "Revokes the shares outside the space of a document", method = "DELETE",
             description = "Removes, for a manager of a space that keeps its documents inside, every access outside the space of one of its documents or folders")
  @ApiResponses(value = { @ApiResponse(responseCode = "204", description = "Request fulfilled"),
      @ApiResponse(responseCode = "403", description = "The user does not manage the space, or the space does not keep its documents inside"),
      @ApiResponse(responseCode = "404", description = "Space not found, or no such document in the space"), })
  public ResponseEntity<Object> revokeOutsideShares(HttpServletRequest request,
                                                    @Parameter(description = "Space technical identifier", required = true) @PathVariable("spaceId") long spaceId,
                                                    @Parameter(description = "Identifier of the document or the folder", required = true) @PathVariable("documentId") String documentId) {
    return answer(() -> {
      exposureService.revokeOutsideShares(spaceId, documentId, request.getRemoteUser());
      return ResponseEntity.noContent().cacheControl(noStore()).build();
    });
  }

  /**
   * Answers an entry: what the service refuses becomes the status of its kind
   * with its message code, and anything else a failure of the server, told by
   * a fixed code.
   */
  private static ResponseEntity<Object> answer(Callable<ResponseEntity<Object>> answer) {
    try {
      return answer.call();
    } catch (ObjectNotFoundException e) {
      LOG.debug("A request on the documents shared outside a space names none", e);
      return refuse(HttpStatus.NOT_FOUND, NOT_FOUND);
    } catch (IllegalAccessException e) {
      return refuse(HttpStatus.FORBIDDEN, e);
    } catch (IllegalArgumentException e) {
      return refuse(HttpStatus.BAD_REQUEST, e);
    } catch (Exception e) {
      LOG.warn("A request on the documents shared outside a space failed", e);
      return refuse(HttpStatus.INTERNAL_SERVER_ERROR, UNEXPECTED);
    }
  }

  /** The service's own code is the answer's; any other text stays out of it. */
  private static ResponseEntity<Object> refuse(HttpStatus status, Exception refusal) {
    LOG.debug("A request on the documents shared outside a space is refused with the status {}", status, refusal);
    String message = refusal.getMessage();
    if (message != null && message.startsWith(CODE_PREFIX)) {
      return refuse(status, message);
    }
    return ResponseEntity.status(status).cacheControl(noStore()).build();
  }

  private static ResponseEntity<Object> refuse(HttpStatus status, String code) {
    return ResponseEntity.status(status).cacheControl(noStore()).contentType(MediaType.TEXT_PLAIN).body(code);
  }

  private static CacheControl noStore() {
    return CacheControl.noStore().cachePrivate();
  }

}
