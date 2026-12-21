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
import org.exoplatform.documents.exception.PublicLinkRefusedException;
import org.exoplatform.documents.model.DownloadContent;
import org.exoplatform.documents.model.DownloadItem;

import java.io.IOException;
import java.io.InputStream;

public interface ExternalDownloadService {

  /**
   * Gets a download item of a given document
   *
   * @param documentId document id
   * @return {@link DownloadItem}, or null when the document is in the trash
   *         (a public link of a trashed document is inactive until the document
   *         is restored)
   * @deprecated use {@link #openDocumentDownload(String, String)}, which reads a file
   *             as it is sent instead of whole into memory, and zips a folder
   */
  @Deprecated(forRemoval = true, since = "7.3.0")
  DownloadItem getDocumentDownloadItem(String documentId);

  /**
   * Opens the document of a public link for its download, once the link
   * serves it to the given password: a file's own content, read through a
   * system session as it is sent, or a folder's zip, built as
   * {@link #downloadZippedFolder(String)} builds it and named after the folder
   * with the {@code .zip} extension. The link is decided here, as
   * {@link PublicDocumentAccessService#getLinkAccess(String, String)} decides
   * it, before the document is opened or its content read: a caller needs no
   * check of its own.
   *
   * @param documentId the link's document id
   * @param password the password the visitor gave, null for none
   * @return the document to send, with its length when it is known, whose
   *         content the caller closes
   * @throws PublicLinkRefusedException when the link does not serve the
   *           document: no link, the link of a document in the trash or of a
   *           document whose space keeps its documents inside (each told as no
   *           link), an expired link, or a wrong password
   * @throws ObjectNotFoundException when no document has this id any more,
   *           when the document went to the trash after its link was decided,
   *           when it cannot be read, or, for a folder, as
   *           {@link #downloadZippedFolder(String)} throws it
   * @throws IOException when a folder's zip cannot be built or read
   * @throws org.exoplatform.documents.model.DownloadTooLargeException when a
   *           folder's download passes the limits of the platform
   */
  DownloadContent openDocumentDownload(String documentId, String password) throws PublicLinkRefusedException,
                                                                            IOException,
                                                                            ObjectNotFoundException;

  /**
   * Download a zipped folder shared by a public link, with the rights of the
   * user who created the link, evaluated when this method runs: what that user
   * cannot read, a sub-folder, a document or a shortcut target, is left out of
   * the zip, and so is every shortcut target outside the folder, readable or
   * not. The link itself is not decided here: a caller decides it first, as
   * {@link #openDocumentDownload(String, String)} does.
   *
   * @param folderId id of the folder holding the public link
   * @return the zipped folder, read from a file of its own that closing the
   *         stream deletes: the caller closes it
   * @throws ObjectNotFoundException when the folder has no public link, the
   *           folder is in the trash, the link records no creator, the creator
   *           is unknown, deleted or disabled, or the creator cannot read the
   *           folder
   * @throws IOException when the zip cannot be built or read
   * @throws org.exoplatform.documents.model.DownloadTooLargeException when the
   *           download passes the limits of the platform
   * @deprecated use {@link #openDocumentDownload(String, String)}, which
   *             decides the link before it builds a folder's zip
   */
  @Deprecated(forRemoval = true, since = "7.3.0")
  InputStream downloadZippedFolder(String folderId) throws IOException, ObjectNotFoundException;

  /**
   * Checks that the document of a public link can be downloaded as
   * {@link #openDocumentDownload(String, String)} would serve it once its link
   * does, without reading the
   * document or building a folder's zip.
   *
   * @param documentId the link's document id
   * @throws ObjectNotFoundException when no document has this id, when the
   *           document is in the trash, or, for a folder, when its link records
   *           no active creator or the creator cannot read it
   */
  void checkDocumentDownload(String documentId) throws ObjectNotFoundException;
}
