/*
 * Copyright (C) 2023 eXo Platform SAS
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
package org.exoplatform.documents.service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.PublicLinkAccess;
import org.exoplatform.documents.exception.PublicLinkRefusedException;
import org.exoplatform.documents.model.DownloadContent;
import org.exoplatform.documents.model.DownloadItem;
import org.exoplatform.documents.model.PublicDocumentAccess;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.PublicDocumentAccessStorage;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

public class ExternalDownloadServiceImpl implements ExternalDownloadService {

  private static final String               ZIP_EXTENSION = ".zip";

  private static final String               ZIP_MIME_TYPE = "application/zip";

  private final DocumentFileStorage         documentFileStorage;

  private final PublicDocumentAccessStorage publicDocumentAccessStorage;

  private final DocumentFileService         documentFileService;

  private final IdentityManager             identityManager;

  private final PublicDocumentAccessService publicDocumentAccessService;

  public ExternalDownloadServiceImpl(DocumentFileStorage documentFileStorage,
                                     PublicDocumentAccessStorage publicDocumentAccessStorage,
                                     DocumentFileService documentFileService,
                                     IdentityManager identityManager,
                                     PublicDocumentAccessService publicDocumentAccessService) {
    this.documentFileStorage = documentFileStorage;
    this.publicDocumentAccessStorage = publicDocumentAccessStorage;
    this.documentFileService = documentFileService;
    this.identityManager = identityManager;
    this.publicDocumentAccessService = publicDocumentAccessService;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  @Deprecated(forRemoval = true, since = "7.3.0")
  public DownloadItem getDocumentDownloadItem(String documentId) {
    if (documentId == null) {
      throw new IllegalArgumentException("document id is mandatory");
    }
    if (documentFileStorage.isDocumentInTrash(documentId)) {
      return null;
    }
    return documentFileStorage.getDocumentDownloadItem(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public DownloadContent openDocumentDownload(String documentId, String password) throws PublicLinkRefusedException,
                                                                                   IOException,
                                                                                   ObjectNotFoundException {
    if (documentId == null) {
      throw new IllegalArgumentException("document id is mandatory");
    }
    PublicLinkAccess linkAccess = publicDocumentAccessService.getLinkAccess(documentId, password);
    if (linkAccess != PublicLinkAccess.GRANTED) {
      throw new PublicLinkRefusedException(documentId, linkAccess);
    }
    if (documentFileStorage.isDocumentInTrash(documentId)) {
      throw new ObjectNotFoundException("No document has id " + documentId);
    }
    DownloadContent download = documentFileStorage.openDocumentDownload(documentId);
    if (download == null) {
      throw new ObjectNotFoundException("No document has id " + documentId);
    }
    if (download.content() != null) {
      return download;
    }
    Path zip = buildZip(download.itemId());
    long size;
    try {
      size = Files.size(zip);
    } catch (IOException e) {
      Files.deleteIfExists(zip);
      throw e;
    }
    return new DownloadContent(download.itemId(), download.itemName() + ZIP_EXTENSION, ZIP_MIME_TYPE, size, deletingStream(zip));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  @Deprecated(forRemoval = true, since = "7.3.0")
  public InputStream downloadZippedFolder(String folderId) throws IOException, ObjectNotFoundException {
    return deletingStream(buildZip(folderId));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void checkDocumentDownload(String documentId) throws ObjectNotFoundException {
    if (documentId == null) {
      throw new IllegalArgumentException("document id is mandatory");
    }
    if (documentFileStorage.isDocumentInTrash(documentId)) {
      throw new ObjectNotFoundException("No document has id " + documentId);
    }
    DownloadItem downloadInfo = documentFileStorage.getDocumentDownloadInfo(documentId);
    if (downloadInfo == null) {
      throw new ObjectNotFoundException("No document has id " + documentId);
    }
    if (downloadInfo.getMimeType() == null) {
      documentFileStorage.checkFolderReadable(documentId, getLinkCreatorAclIdentity(documentId));
    }
  }

  /**
   * Builds the zip of a folder with the rights of its link's creator.
   *
   * @return the zip's path, for the caller to delete once it is sent
   */
  private Path buildZip(String folderId) throws IOException, ObjectNotFoundException {
    if (folderId == null) {
      throw new IllegalArgumentException("folder id is mandatory");
    }
    if (documentFileStorage.isDocumentInTrash(folderId)) {
      throw new ObjectNotFoundException("No document has id " + folderId);
    }
    org.exoplatform.services.security.Identity creatorAclIdentity = getLinkCreatorAclIdentity(folderId);
    String downloadPath = documentFileStorage.downloadFolder(folderId, creatorAclIdentity);
    if (downloadPath == null) {
      throw new IOException("The zip of folder " + folderId + " could not be built");
    }
    return Path.of(downloadPath);
  }

  /**
   * @return a stream of the zip that deletes it once it is closed; the zip is
   *         deleted at once when it cannot be opened
   */
  private static InputStream deletingStream(Path zip) throws IOException {
    try {
      return new FilterInputStream(Files.newInputStream(zip)) {
        @Override
        public void close() throws IOException {
          try {
            super.close();
          } finally {
            Files.deleteIfExists(zip);
          }
        }
      };
    } catch (IOException e) {
      Files.deleteIfExists(zip);
      throw e;
    }
  }

  /**
   * The rights a folder link is archived with are those of the user who created
   * the link, read now: a link that records no such user, or
   * whose user is gone or disabled, archives nothing.
   */
  private org.exoplatform.services.security.Identity getLinkCreatorAclIdentity(String folderId) throws ObjectNotFoundException {
    PublicDocumentAccess publicDocumentAccess = publicDocumentAccessStorage.getPublicDocumentAccessByNodeId(folderId);
    if (publicDocumentAccess == null || publicDocumentAccess.getCreatorId() == null) {
      throw new ObjectNotFoundException("The public link of folder " + folderId + " records no creator");
    }
    Identity creatorIdentity = identityManager.getIdentity(String.valueOf(publicDocumentAccess.getCreatorId()));
    if (creatorIdentity == null || creatorIdentity.isDeleted() || !creatorIdentity.isEnable()) {
      throw new ObjectNotFoundException("The creator of the public link of folder " + folderId + " is not an active user");
    }
    try {
      return documentFileService.getAclUserIdentity(creatorIdentity.getRemoteId());
    } catch (IllegalAccessException e) {
      throw new ObjectNotFoundException("The rights of the creator of the public link of folder " + folderId
          + " cannot be resolved");
    }
  }
}
