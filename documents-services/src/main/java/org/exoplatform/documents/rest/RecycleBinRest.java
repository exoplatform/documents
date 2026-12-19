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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.RecycleBinError;
import org.exoplatform.documents.constant.RecycleBinScopeType;
import org.exoplatform.documents.constant.RecycleBinSortField;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.RecycleBinFilter;
import org.exoplatform.documents.model.RecycleBinScope;
import org.exoplatform.documents.rest.model.RecycleBinDriveEntity;
import org.exoplatform.documents.rest.model.RecycleBinItemEntity;
import org.exoplatform.documents.rest.model.RecycleBinSettingsEntity;
import org.exoplatform.documents.rest.util.RecycleBinEntityBuilder;
import org.exoplatform.documents.service.RecycleBinService;
import org.exoplatform.portal.rest.CollectionEntity;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.portal.thumbnail.model.FileContent;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;

/**
 * The entries of the Recycle Bins: each names a bin and the caller to the
 * service, which decides who may do what. What the service refuses is told by
 * the status of its kind, with the message code a screen has a label for and
 * nothing else; a failure of the server by a 500 with a fixed code. No answer
 * is kept by a cache.
 */
@RestController
@RequestMapping("/recycle-bin")
@Tag(name = "/documents-portlet/rest/recycle-bin", description = "The Recycle Bins of the drives")
public class RecycleBinRest {

  /** The page of a listing that names no size. */
  static final int                 PAGE_SIZE     = 20;

  /** The largest page of a listing, the largest the lists offer. */
  static final int                 MAX_PAGE_SIZE = 100;

  private static final Log         LOG           = ExoLogger.getLogger(RecycleBinRest.class);

  private final RecycleBinService  recycleBinService;

  private final IdentityManager    identityManager;

  private final SpaceService       spaceService;

  @Autowired
  public RecycleBinRest(RecycleBinService recycleBinService, IdentityManager identityManager, SpaceService spaceService) {
    this.recycleBinService = recycleBinService;
    this.identityManager = identityManager;
    this.spaceService = spaceService;
  }

  @GetMapping(path = "items", produces = MediaType.APPLICATION_JSON_VALUE)
  @Secured("users")
  @Operation(summary = "Lists the items of a Recycle Bin", method = "GET",
             description = "Lists a page of the items of the Recycle Bin of the user, of a space or, for an administrator, of a drive")
  @ApiResponses(value = { @ApiResponse(responseCode = "200", description = "Request fulfilled"),
      @ApiResponse(responseCode = "400", description = "Invalid query input"),
      @ApiResponse(responseCode = "403", description = "The user does not hold the bin"),
      @ApiResponse(responseCode = "404", description = "The drive does not exist"), })
  public ResponseEntity<Object> getItems(HttpServletRequest request,
                                         @Parameter(description = "The bin: USER, SPACE or DRIVE") @RequestParam(name = "scope", required = false) String scope,
                                         @Parameter(description = "Id of the space, for a SPACE bin") @RequestParam(name = "spaceId", required = false) Long spaceId,
                                         @Parameter(description = "Identity id of the owner of the drive, for a DRIVE bin") @RequestParam(name = "ownerIdentityId", required = false) Long ownerIdentityId,
                                         @Parameter(description = "Term the names contain") @RequestParam(name = "name", required = false) String name,
                                         @Parameter(description = "name, originalLocation, deletedDate, deletedBy or size") @RequestParam(name = "sortField", required = false) String sortField,
                                         @Parameter(description = "asc or desc") @RequestParam(name = "sortDirection", required = false) String sortDirection,
                                         @Parameter(description = "Offset of results to return") @RequestParam(name = "offset", defaultValue = "0") int offset,
                                         @Parameter(description = "Limit of results to return, 20 when 0, at most 100") @RequestParam(name = "limit", defaultValue = "0") int limit) {
    return answer(() -> {
      RecycleBinScope bin = toScope(scope, spaceId, ownerIdentityId);
      int pageSize = limit == 0 ? PAGE_SIZE : limit;
      RecycleBinFilter filter = new RecycleBinFilter(0, name, toSortField(sortField), "asc".equalsIgnoreCase(sortDirection), offset, pageSize);
      String username = request.getRemoteUser();
      // The bin is checked first, by the count (403, 404), then the page (400),
      // in the order the service checks them.
      int size = recycleBinService.countItems(bin, filter, username);
      checkPage(offset, limit);
      // The items of the bin of a drive an administrator acts on are not opened.
      boolean viewable = bin.getType() != RecycleBinScopeType.DRIVE;
      List<RecycleBinItemEntity> entities = recycleBinService.getItems(bin, filter, username)
                                                             .stream()
                                                             .map(item -> RecycleBinEntityBuilder.toItemEntity(item, viewable, identityManager))
                                                             .toList();
      return ResponseEntity.ok().cacheControl(noStore()).body(new CollectionEntity<>(entities, offset, pageSize, size));
    });
  }

  @PutMapping(path = "items/{id}/restore")
  @Secured("users")
  @Operation(summary = "Restores an item of a Recycle Bin", method = "PUT", description = "Restores an item of a Recycle Bin")
  @ApiResponses(value = { @ApiResponse(responseCode = "204", description = "Request fulfilled"),
      @ApiResponse(responseCode = "400", description = "The drive or the folder the item was deleted from no longer exists or is not known, the item has already been restored, or it is a shortcut whose document is in a Recycle Bin or no longer exists"),
      @ApiResponse(responseCode = "403", description = "The user does not hold the bin or can add content to no target"),
      @ApiResponse(responseCode = "404", description = "The item is no longer in the bin"), })
  public ResponseEntity<Object> restoreItem(HttpServletRequest request,
                                            @Parameter(description = "Id of the item in the bin", required = true) @PathVariable("id") String id,
                                            @RequestParam(name = "scope", required = false) String scope,
                                            @RequestParam(name = "spaceId", required = false) Long spaceId,
                                            @RequestParam(name = "ownerIdentityId", required = false) Long ownerIdentityId) {
    return answer(() -> {
      recycleBinService.restoreItem(id, toScope(scope, spaceId, ownerIdentityId), request.getRemoteUser());
      return noContent();
    });
  }

  @DeleteMapping(path = "items/{id}")
  @Secured("users")
  @Operation(summary = "Removes an item of a Recycle Bin for good", method = "DELETE", description = "Removes an item of a Recycle Bin for good")
  @ApiResponses(value = { @ApiResponse(responseCode = "204", description = "Request fulfilled"),
      @ApiResponse(responseCode = "403", description = "The user does not hold the bin"),
      @ApiResponse(responseCode = "404", description = "The item is no longer in the bin"), })
  public ResponseEntity<Object> deleteItem(HttpServletRequest request,
                                           @Parameter(description = "Id of the item in the bin", required = true) @PathVariable("id") String id,
                                           @RequestParam(name = "scope", required = false) String scope,
                                           @RequestParam(name = "spaceId", required = false) Long spaceId,
                                           @RequestParam(name = "ownerIdentityId", required = false) Long ownerIdentityId) {
    return answer(() -> {
      recycleBinService.deleteItem(id, toScope(scope, spaceId, ownerIdentityId), request.getRemoteUser());
      return noContent();
    });
  }

  @PutMapping(path = "bulk/restore/{actionId}")
  @Secured("users")
  @Operation(summary = "Restores several items of a Recycle Bin", method = "PUT",
             description = "Starts a bulk action that restores the items given, each checked again at its turn")
  @ApiResponses(value = { @ApiResponse(responseCode = "204", description = "Bulk action started"),
      @ApiResponse(responseCode = "400", description = "Invalid query input"),
      @ApiResponse(responseCode = "403", description = "The user does not hold the bin"),
      @ApiResponse(responseCode = "404", description = "The drive does not exist"), })
  public ResponseEntity<Object> restoreItems(HttpServletRequest request,
                                             @Parameter(description = "Id of the bulk action, a UUID", required = true) @PathVariable("actionId") String actionId,
                                             @RequestParam(name = "scope", required = false) String scope,
                                             @RequestParam(name = "spaceId", required = false) Long spaceId,
                                             @RequestParam(name = "ownerIdentityId", required = false) Long ownerIdentityId,
                                             @RequestBody(required = false) List<String> itemIds) {
    return answer(() -> {
      recycleBinService.restoreItems(actionId, itemIds, toScope(scope, spaceId, ownerIdentityId), request.getRemoteUser());
      return noContent();
    });
  }

  @DeleteMapping(path = "bulk/delete/{actionId}")
  @Secured("users")
  @Operation(summary = "Removes several items of a Recycle Bin for good", method = "DELETE",
             description = "Starts a bulk action that removes the items given for good, each checked again at its turn")
  @ApiResponses(value = { @ApiResponse(responseCode = "204", description = "Bulk action started"),
      @ApiResponse(responseCode = "400", description = "Invalid query input"),
      @ApiResponse(responseCode = "403", description = "The user does not hold the bin"),
      @ApiResponse(responseCode = "404", description = "The drive does not exist"), })
  public ResponseEntity<Object> deleteItems(HttpServletRequest request,
                                            @Parameter(description = "Id of the bulk action, a UUID", required = true) @PathVariable("actionId") String actionId,
                                            @RequestParam(name = "scope", required = false) String scope,
                                            @RequestParam(name = "spaceId", required = false) Long spaceId,
                                            @RequestParam(name = "ownerIdentityId", required = false) Long ownerIdentityId,
                                            @RequestBody(required = false) List<String> itemIds) {
    return answer(() -> {
      recycleBinService.deleteItems(actionId, itemIds, toScope(scope, spaceId, ownerIdentityId), request.getRemoteUser());
      return noContent();
    });
  }

  @DeleteMapping(path = "{actionId}")
  @Secured("users")
  @Operation(summary = "Empties a Recycle Bin", method = "DELETE", description = "Starts a bulk action that removes for good the items the bin holds")
  @ApiResponses(value = { @ApiResponse(responseCode = "204", description = "Bulk action started"),
      @ApiResponse(responseCode = "400", description = "Invalid query input"),
      @ApiResponse(responseCode = "403", description = "The user does not hold the bin"),
      @ApiResponse(responseCode = "404", description = "The drive does not exist"), })
  public ResponseEntity<Object> emptyBin(HttpServletRequest request,
                                         @Parameter(description = "Id of the bulk action, a UUID", required = true) @PathVariable("actionId") String actionId,
                                         @RequestParam(name = "scope", required = false) String scope,
                                         @RequestParam(name = "spaceId", required = false) Long spaceId,
                                         @RequestParam(name = "ownerIdentityId", required = false) Long ownerIdentityId) {
    return answer(() -> {
      recycleBinService.emptyBin(actionId, toScope(scope, spaceId, ownerIdentityId), request.getRemoteUser());
      return noContent();
    });
  }

  @GetMapping(path = "items/{id}/content")
  @Secured("users")
  @Operation(summary = "Reads the content of a deleted document", method = "GET",
             description = "Reads the content of an item of the Recycle Bin of the user or of a space they manage or publish in")
  @ApiResponses(value = { @ApiResponse(responseCode = "200", description = "Request fulfilled"),
      @ApiResponse(responseCode = "403", description = "The user does not hold the bin of the item, or the space the item was deleted from keeps its documents inside and the item is not an image, a video or an audio file"),
      @ApiResponse(responseCode = "404", description = "The item is no longer in the bin, or has no content"), })
  public ResponseEntity<Object> getItemContent(HttpServletRequest request,
                                               @Parameter(description = "Id of the item in the bin", required = true) @PathVariable("id") String id) {
    return answer(() -> {
      FileContent file;
      try {
        file = recycleBinService.getItemContent(id, request.getRemoteUser());
      } catch (DocumentSharingRefusedException e) {
        // The space the item was deleted from keeps its documents inside: the body is the rule's code
        e.audit(request.getRemoteUser(), DocumentSharingRefusedException.REST_CHANNEL);
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                             .cacheControl(noStore())
                             .contentType(MediaType.TEXT_PLAIN)
                             .body(e.getMessageCode());
      }
      String fileName = URLEncoder.encode(StringUtils.defaultString(file.getName()), StandardCharsets.UTF_8).replace("+", "%20");
      return ResponseEntity.ok()
                           .cacheControl(noStore())
                           .contentType(toMediaType(file.getMimeType()))
                           .header(HttpHeaders.CONTENT_DISPOSITION, "filename=\"" + fileName + "\"; filename*=UTF-8''" + fileName)
                           .header("X-Content-Type-Options", "nosniff")
                           .body(new InputStreamResource(file.getContent()));
    });
  }

  @GetMapping(path = "drives", produces = MediaType.APPLICATION_JSON_VALUE)
  @Secured("administrators")
  @Operation(summary = "Lists the drives whose Recycle Bin holds items", method = "GET",
             description = "Lists a page of the drives whose Recycle Bin holds items, largest first, and tells whether administrators may act on them")
  @ApiResponses(value = { @ApiResponse(responseCode = "200", description = "Request fulfilled"),
      @ApiResponse(responseCode = "400", description = "Invalid query input"),
      @ApiResponse(responseCode = "403", description = "The user is no administrator of the platform"), })
  public ResponseEntity<Object> getDrives(HttpServletRequest request,
                                          @Parameter(description = "Offset of results to return") @RequestParam(name = "offset", defaultValue = "0") int offset,
                                          @Parameter(description = "Limit of results to return, 20 when 0, at most 100") @RequestParam(name = "limit", defaultValue = "0") int limit) {
    return answer(() -> {
      checkPage(offset, limit);
      int pageSize = limit == 0 ? PAGE_SIZE : limit;
      String username = request.getRemoteUser();
      List<RecycleBinDriveEntity> entities = recycleBinService.getDrives(offset, pageSize, username)
                                                              .stream()
                                                              .map(drive -> RecycleBinEntityBuilder.toDriveEntity(drive, identityManager, spaceService))
                                                              .toList();
      CollectionEntity<RecycleBinDriveEntity> drives = new CollectionEntity<>(entities,
                                                                              offset,
                                                                              pageSize,
                                                                              (int) recycleBinService.countDrives(username));
      drives.put("administratorAccessEnabled", recycleBinService.isAdministratorAccessEnabled());
      return ResponseEntity.ok().cacheControl(noStore()).body(drives);
    });
  }

  @GetMapping(path = "settings", produces = MediaType.APPLICATION_JSON_VALUE)
  @Secured("users")
  @Operation(summary = "Reads the settings of the Recycle Bins", method = "GET", description = "Reads the retention period of the Recycle Bins")
  @ApiResponses(value = { @ApiResponse(responseCode = "200", description = "Request fulfilled"), })
  public ResponseEntity<Object> getSettings() {
    return answer(() -> ResponseEntity.ok().cacheControl(noStore()).body(new RecycleBinSettingsEntity(recycleBinService.getRetentionDays())));
  }

  @PutMapping(path = "settings")
  @Secured("administrators")
  @Operation(summary = "Changes the settings of the Recycle Bins", method = "PUT",
             description = "Changes the retention period of the Recycle Bins; a shorter period removes at once the items it makes due")
  @ApiResponses(value = { @ApiResponse(responseCode = "204", description = "Request fulfilled"),
      @ApiResponse(responseCode = "400", description = "The period is outside its bounds"),
      @ApiResponse(responseCode = "403", description = "The user is no administrator of the platform"), })
  public ResponseEntity<Object> updateSettings(HttpServletRequest request, @RequestBody(required = false) RecycleBinSettingsEntity settings) {
    return answer(() -> {
      if (settings == null || settings.getRetentionDays() == null) {
        throw new IllegalArgumentException(RecycleBinError.RETENTION_INVALID);
      }
      recycleBinService.setRetentionDays(settings.getRetentionDays(), request.getRemoteUser());
      return noContent();
    });
  }

  /**
   * Answers an entry: what the service refuses becomes the status of its
   * kind, with the message code a screen has a label for and nothing else;
   * anything else is a failure of the server, told by a fixed code.
   */
  private static ResponseEntity<Object> answer(RecycleBinAnswer answer) {
    try {
      return answer.get();
    } catch (ObjectNotFoundException e) {
      return refuse(HttpStatus.NOT_FOUND, e);
    } catch (IllegalAccessException e) {
      return refuse(HttpStatus.FORBIDDEN, e);
    } catch (IllegalArgumentException e) {
      return refuse(HttpStatus.BAD_REQUEST, e);
    } catch (Exception e) {
      // A RecycleBinUnavailableException when the repository could not answer:
      // the caller reads a code, not its text.
      LOG.warn("A request on a Recycle Bin failed", e);
      return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                           .cacheControl(noStore())
                           .contentType(MediaType.TEXT_PLAIN)
                           .body(RecycleBinError.UNEXPECTED);
    }
  }

  private static ResponseEntity<Object> refuse(HttpStatus status, Exception refusal) {
    LOG.debug("A request on a Recycle Bin is refused with the status {}", status, refusal);
    String message = refusal.getMessage();
    if (message != null && message.startsWith(RecycleBinError.CODE_PREFIX)) {
      return ResponseEntity.status(status).cacheControl(noStore()).contentType(MediaType.TEXT_PLAIN).body(message);
    }
    return ResponseEntity.status(status).cacheControl(noStore()).build();
  }

  private static ResponseEntity<Object> noContent() {
    return ResponseEntity.noContent().cacheControl(noStore()).build();
  }

  private static CacheControl noStore() {
    return CacheControl.noStore().cachePrivate();
  }

  private static MediaType toMediaType(String mimeType) {
    if (StringUtils.isBlank(mimeType)) {
      return MediaType.APPLICATION_OCTET_STREAM;
    }
    try {
      return MediaType.parseMediaType(mimeType);
    } catch (InvalidMediaTypeException e) {
      return MediaType.APPLICATION_OCTET_STREAM;
    }
  }

  private static RecycleBinScope toScope(String scope, Long spaceId, Long ownerIdentityId) {
    String type = StringUtils.isBlank(scope) ? "USER" : scope.trim().toUpperCase(Locale.ROOT);
    switch (type) {
    case "USER":
      return RecycleBinScope.user();
    case "SPACE":
      if (spaceId == null) {
        throw new IllegalArgumentException(RecycleBinError.SCOPE_INVALID);
      }
      return RecycleBinScope.space(spaceId);
    case "DRIVE":
      if (ownerIdentityId == null) {
        throw new IllegalArgumentException(RecycleBinError.SCOPE_INVALID);
      }
      return RecycleBinScope.drive(ownerIdentityId);
    default:
      throw new IllegalArgumentException(RecycleBinError.SCOPE_INVALID);
    }
  }

  private static RecycleBinSortField toSortField(String sortField) {
    if (StringUtils.isBlank(sortField)) {
      return RecycleBinSortField.DELETED_DATE;
    }
    return switch (sortField.trim()) {
    case "name" -> RecycleBinSortField.NAME;
    case "originalLocation" -> RecycleBinSortField.ORIGINAL_LOCATION;
    case "deletedBy" -> RecycleBinSortField.DELETED_BY;
    case "size" -> RecycleBinSortField.SIZE;
    default -> RecycleBinSortField.DELETED_DATE;
    };
  }

  private static void checkPage(int offset, int limit) {
    if (offset < 0 || limit < 0 || limit > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException(RecycleBinError.PAGE_INVALID);
    }
  }

}
