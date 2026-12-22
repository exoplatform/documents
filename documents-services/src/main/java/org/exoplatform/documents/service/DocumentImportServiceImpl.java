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
package org.exoplatform.documents.service;

import java.nio.file.Path;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Calendar;
import java.util.GregorianCalendar;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.DocumentImportError;
import org.exoplatform.documents.model.DocumentImport;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.services.organization.User;
import org.exoplatform.services.organization.UserStatus;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;

/**
 * Imports a document for a platform administrator: checks the caller, the
 * fields and the accounts, then has the storage file the caller's upload, and
 * deletes the upload once the document exists. Every step after the accounts
 * are resolved uses their stored user names, whatever the case sent.
 */
@Service
public class DocumentImportServiceImpl implements DocumentImportService {

  /** The earliest date accepted: the repository writes no era before it. */
  static final OffsetDateTime       MIN_DATE      = OffsetDateTime.of(1, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  private static final Log          LOG           = ExoLogger.getLogger(DocumentImportServiceImpl.class);

  private final DocumentFileStorage documentFileStorage;

  private final DocumentFileService documentFileService;

  private final UploadService       uploadService;

  private final OrganizationService organizationService;

  private final IdentityManager     identityManager;

  private final UserACL             userAcl;

  private final Clock               clock;

  @Autowired
  public DocumentImportServiceImpl(DocumentFileStorage documentFileStorage, // NOSONAR the collaborators of a service
                                   DocumentFileService documentFileService,
                                   UploadService uploadService,
                                   OrganizationService organizationService,
                                   IdentityManager identityManager,
                                   UserACL userAcl) {
    this(documentFileStorage, documentFileService, uploadService, organizationService, identityManager, userAcl, Clock.systemUTC());
  }

  DocumentImportServiceImpl(DocumentFileStorage documentFileStorage, // NOSONAR the collaborators of a service and its clock
                            DocumentFileService documentFileService,
                            UploadService uploadService,
                            OrganizationService organizationService,
                            IdentityManager identityManager,
                            UserACL userAcl,
                            Clock clock) {
    this.documentFileStorage = documentFileStorage;
    this.documentFileService = documentFileService;
    this.uploadService = uploadService;
    this.organizationService = organizationService;
    this.identityManager = identityManager;
    this.userAcl = userAcl;
    this.clock = clock;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String importDocument(DocumentImport documentImport, String username) throws IllegalAccessException,
                                                                              ObjectNotFoundException,
                                                                              DocumentImportConflictException {
    // The caller is checked before anything of the request is read
    checkPlatformAdministrator(username);
    checkMandatory(documentImport);
    documentFileStorage.checkImportName(documentImport.getName());
    // Now is read once, for both bounds and both defaults
    OffsetDateTime now = OffsetDateTime.now(clock);
    OffsetDateTime modifiedDate = documentImport.getModifiedDate() == null ? now
                                                                           : parseDate(documentImport.getModifiedDate(),
                                                                                       now,
                                                                                       DocumentImportError.MODIFIED_DATE_INVALID);
    OffsetDateTime createdDate = documentImport.getCreatedDate() == null ? modifiedDate
                                                                         : parseDate(documentImport.getCreatedDate(),
                                                                                     now,
                                                                                     DocumentImportError.CREATED_DATE_INVALID);
    if (createdDate.isAfter(modifiedDate)) {
      throw new IllegalArgumentException(DocumentImportError.DATES_INCONSISTENT);
    }
    UploadResource upload = uploadService.getUploadResource(documentImport.getUploadId(), username);
    if (upload == null || upload.getStatus() != UploadResource.UPLOADED_STATUS || StringUtils.isBlank(upload.getStoreLocation())) {
      throw new ObjectNotFoundException(DocumentImportError.UPLOAD_NOT_FOUND);
    }
    String author = resolveUserName(documentImport.getAuthor() == null ? username : documentImport.getAuthor(),
                                    true,
                                    DocumentImportError.AUTHOR_INVALID);
    String lastModifier = documentImport.getLastModifier() == null ? author
                                                                   : resolveUserName(documentImport.getLastModifier(),
                                                                                     false,
                                                                                     DocumentImportError.LAST_MODIFIER_INVALID);
    String documentId = documentFileStorage.importDocument(documentImport.getFolderId(),
                                                           documentImport.getName(),
                                                           Path.of(upload.getStoreLocation()),
                                                           toCalendar(createdDate),
                                                           toCalendar(modifiedDate),
                                                           getAclIdentity(author),
                                                           getAclIdentity(lastModifier));
    try {
      uploadService.removeUploadResource(documentImport.getUploadId(), username);
    } catch (Exception e) {
      // The document exists: the upload is left to the upload service's cleanup
      LOG.warn("The upload of the document {} imported by {} could not be deleted", documentId, username, e);
    }
    LOG.info("Document imported: caller={} author={} lastModifier={} createdDate={} modifiedDate={} documentId={} folderId={}",
             username,
             author,
             lastModifier,
             createdDate,
             modifiedDate,
             documentId,
             documentImport.getFolderId());
    return documentId;
  }

  private void checkPlatformAdministrator(String username) throws IllegalAccessException {
    org.exoplatform.services.security.Identity aclIdentity = StringUtils.isBlank(username) ? null
                                                                                           : userAcl.getUserIdentity(username);
    if (aclIdentity == null || !aclIdentity.isMemberOf(userAcl.getAdminGroups())) {
      throw new IllegalAccessException("User " + username + " is no administrator of the platform");
    }
  }

  private static void checkMandatory(DocumentImport documentImport) {
    if (documentImport == null || StringUtils.isBlank(documentImport.getUploadId())) {
      throw new IllegalArgumentException(DocumentImportError.UPLOAD_ID_MANDATORY);
    }
    if (StringUtils.isBlank(documentImport.getFolderId())) {
      throw new IllegalArgumentException(DocumentImportError.FOLDER_ID_MANDATORY);
    }
    if (StringUtils.isEmpty(documentImport.getName())) {
      throw new IllegalArgumentException(DocumentImportError.NAME_MANDATORY);
    }
  }

  /**
   * @param text an ISO 8601 date with its time zone
   * @param now the date of the call
   * @param invalidCode the code of a refused date
   * @return the date, from {@link #MIN_DATE} to now included
   */
  private static OffsetDateTime parseDate(String text, OffsetDateTime now, String invalidCode) {
    OffsetDateTime date;
    try {
      date = OffsetDateTime.parse(text);
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException(invalidCode);
    }
    if (date.isBefore(MIN_DATE) || date.isAfter(now)) {
      throw new IllegalArgumentException(invalidCode);
    }
    return date;
  }

  /**
   * Finds an account whatever the case of the name sent, then checks its
   * social identity: it exists and is not deleted, and, for an author, is
   * enabled.
   *
   * @param name the name sent
   * @param author true for the author, who must be enabled
   * @param invalidCode the code of a refused account
   * @return the account's stored user name
   */
  private String resolveUserName(String name, boolean author, String invalidCode) {
    User user;
    try {
      user = StringUtils.isBlank(name) ? null : organizationService.getUserHandler().findUserByName(name, UserStatus.ANY);
    } catch (Exception e) {
      throw new IllegalStateException("The account of the document import could not be read", e);
    }
    if (user == null) {
      throw new IllegalArgumentException(invalidCode);
    }
    String storedName = user.getUserName();
    Identity identity = identityManager.getOrCreateUserIdentity(storedName);
    if (identity == null || identity.isDeleted() || (author && !identity.isEnable())) {
      throw new IllegalArgumentException(invalidCode);
    }
    return storedName;
  }

  private org.exoplatform.services.security.Identity getAclIdentity(String username) {
    try {
      return documentFileService.getAclUserIdentity(username);
    } catch (IllegalAccessException e) {
      // The account exists: an identity that can't be built is a failure of the server
      throw new IllegalStateException("The identity of " + username + " could not be built", e);
    }
  }

  private static Calendar toCalendar(OffsetDateTime date) {
    // In UTC: the repository writes the local year without its era, so a
    // negative offset would turn the instant of the year one into the year zero
    return GregorianCalendar.from(date.atZoneSameInstant(ZoneOffset.UTC));
  }

}
