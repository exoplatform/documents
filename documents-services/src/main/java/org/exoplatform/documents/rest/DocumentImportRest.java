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

import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.DocumentImportError;
import org.exoplatform.documents.model.DocumentImport;
import org.exoplatform.documents.rest.model.DocumentImportConflictEntity;
import org.exoplatform.documents.rest.model.DocumentImportEntity;
import org.exoplatform.documents.service.DocumentImportConflictException;
import org.exoplatform.documents.service.DocumentImportService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;

/**
 * The import of a document with its original author, dates and last modifier,
 * for a platform administrator migrating data: the caller is given to the
 * service, which decides. What the service refuses is told by the status of
 * its kind, with its code and nothing else; a failure of the server by a 500
 * with a fixed code. No answer is kept by a cache.
 */
@RestController
@RequestMapping("/document-imports")
@Tag(name = "/documents-portlet/rest/document-imports", description = "Imports documents with their original metadata")
public class DocumentImportRest {

  private static final Log            LOG = ExoLogger.getLogger(DocumentImportRest.class);

  private final DocumentImportService documentImportService;

  @Autowired
  public DocumentImportRest(DocumentImportService documentImportService) {
    this.documentImportService = documentImportService;
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
  @Secured("administrators")
  @Operation(summary = "Imports a document with its original metadata", method = "POST",
             description = "Files an upload of the caller into a folder as a document owned by the author, with the creation date, the last modifier and the modification date given")
  @ApiResponses(value = { @ApiResponse(responseCode = "201", description = "Document created, its id in the body"),
      @ApiResponse(responseCode = "400", description = "A field is missing, unknown or invalid, an account can't be used, the folder id names no folder or the file is refused"),
      @ApiResponse(responseCode = "403", description = "The caller is no administrator, or the author can't add a document to the folder"),
      @ApiResponse(responseCode = "404", description = "The folder or the upload doesn't exist"),
      @ApiResponse(responseCode = "409", description = "The folder already holds an item of that title or name"), })
  public ResponseEntity<Object> importDocument(HttpServletRequest request,
                                               @RequestBody(required = false) DocumentImportEntity entity) {
    try {
      String id = documentImportService.importDocument(toDocumentImport(entity), request.getRemoteUser());
      return ResponseEntity.status(HttpStatus.CREATED).cacheControl(noStore()).body(Map.of("id", id));
    } catch (DocumentImportConflictException e) {
      return ResponseEntity.status(HttpStatus.CONFLICT)
                           .cacheControl(noStore())
                           .body(new DocumentImportConflictEntity(e.getMessage(), e.getExistingId(), e.getExistingTitle()));
    } catch (IllegalAccessException e) {
      return refuse(HttpStatus.FORBIDDEN, e);
    } catch (ObjectNotFoundException e) {
      return isImportCode(e) ? refuse(HttpStatus.NOT_FOUND, e) : unexpected(e);
    } catch (IllegalArgumentException e) {
      return isImportCode(e) ? refuse(HttpStatus.BAD_REQUEST, e) : unexpected(e);
    } catch (Exception e) {
      return unexpected(e);
    }
  }

  private static DocumentImport toDocumentImport(DocumentImportEntity entity) {
    if (entity != null && !entity.getUnknownFields().isEmpty()) {
      // A misspelled field would leave its value unset, the author included
      throw new IllegalArgumentException(DocumentImportError.FIELD_UNKNOWN);
    }
    // No body is a request with no field: the service names the first one missing
    return entity == null ? new DocumentImport()
                          : new DocumentImport(entity.getUploadId(),
                                               entity.getFolderId(),
                                               entity.getName(),
                                               entity.getAuthor(),
                                               entity.getCreatedDate(),
                                               entity.getLastModifier(),
                                               entity.getModifiedDate());
  }

  /**
   * Answers a refusal with its code, or with no body when its message is none
   * of the import's codes, as the refusal of a caller who is no administrator:
   * the text of another exception is never sent.
   */
  private static ResponseEntity<Object> refuse(HttpStatus status, Exception refusal) {
    LOG.debug("A document import is refused with the status {}", status, refusal);
    if (isImportCode(refusal)) {
      return ResponseEntity.status(status).cacheControl(noStore()).contentType(MediaType.TEXT_PLAIN).body(refusal.getMessage());
    }
    return ResponseEntity.status(status).cacheControl(noStore()).build();
  }

  /**
   * Answers a failure of the server, an exception that is no refusal of the
   * import included: its cause is logged, the caller reads a fixed code.
   */
  private static ResponseEntity<Object> unexpected(Exception failure) {
    LOG.warn("A document import failed", failure);
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                         .cacheControl(noStore())
                         .contentType(MediaType.TEXT_PLAIN)
                         .body(DocumentImportError.UNEXPECTED);
  }

  private static boolean isImportCode(Exception exception) {
    String message = exception.getMessage();
    return message != null && message.startsWith(DocumentImportError.CODE_PREFIX);
  }

  private static CacheControl noStore() {
    return CacheControl.noStore().cachePrivate();
  }

}
