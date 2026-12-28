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
package org.exoplatform.documents.service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.model.ExposedDocumentPage;
import org.exoplatform.documents.model.SharedOutsideDocumentPage;
import org.exoplatform.documents.model.SpaceDocumentsExposure;
import org.exoplatform.social.core.space.model.Space;

/**
 * What a space's documents expose outside the space: their public links and
 * their access entries outside the space, read for the space's managers, the
 * removal of the public links when the space keeps its documents inside, and
 * the removal, by a manager, of the access outside the space its documents
 * still hold.
 */
public interface SpaceDocumentsExposureService {

  /**
   * @param spaceId a space's identifier
   * @param username the user asking
   * @return the counts of the space's documents carrying a public link and of
   *         those still shared outside the space once it keeps its documents
   *         inside, as {@link SpaceDocumentsExposure} states them
   * @throws ObjectNotFoundException when the space does not exist
   * @throws IllegalAccessException when the user may not manage the space
   */
  SpaceDocumentsExposure getExposure(long spaceId, String username) throws ObjectNotFoundException, IllegalAccessException;

  /**
   * @param spaceId a space's identifier
   * @param offset the index of the first document of the page, from 0
   * @param limit the maximum count of documents of the page, positive
   * @param username the user asking
   * @return a page of the space's documents carrying a public link, sorted by
   *         name then identifier, with the size of the whole list
   * @throws ObjectNotFoundException when the space does not exist
   * @throws IllegalAccessException when the user may not manage the space
   * @throws IllegalArgumentException when offset or limit is out of range
   */
  ExposedDocumentPage getPublicLinkDocuments(long spaceId,
                                             int offset,
                                             int limit,
                                             String username) throws ObjectNotFoundException, IllegalAccessException;

  /**
   * Removes the public links of the space's documents before the space's
   * "Keep documents inside the space" setting changes, the user's right to
   * change it being already checked. On a turn-on, a document whose link is
   * removed also loses the everyone entry of its own access list, the one a
   * trashed document keeps for its restore, and the one the documents of the
   * trash deleted from below it inherited from it, through no folder with a
   * list of its own: one it
   * inherits from its folder stays on that folder, and the children of a
   * folder that inherit its access list lose the folder's own entry with it. Each link is checked again, and
   * its document read again, just before its removal, and logged once
   * removed; a link removed before a failure stays removed. The window that
   * remains is that of one link: its document moved out of the space, or the
   * link removed by another actor, between that check and its deletion.
   *
   * @param space the space whose setting changes
   * @param documentsKeptInside the value about to be stored
   * @param username the user changing the setting
   * @throws IllegalStateException when a link's document cannot be read or
   *           written: the setting must not change
   */
  void removePublicLinks(Space space, boolean documentsKeptInside, String username);

  /**
   * @param spaceId a space's identifier
   * @param offset the index of the first document of the page, from 0
   * @param limit the maximum count of documents of the page, positive
   * @param username the user asking
   * @return a page of the space's documents and folders shared outside the
   *         space, those of the trash and of the quarantine included, each
   *         with the identities outside the space it names, sorted by name
   *         then identifier, with the size of the whole list. Every everyone
   *         entry a document carries on its own list counts, that of a
   *         document carrying a public link included.
   * @throws ObjectNotFoundException when the space does not exist
   * @throws IllegalAccessException when the user may not manage the space, or
   *           when the space does not keep its documents inside
   * @throws IllegalArgumentException when offset or limit is out of range
   */
  SharedOutsideDocumentPage getSharedOutsideDocuments(long spaceId,
                                                      int offset,
                                                      int limit,
                                                      String username) throws ObjectNotFoundException, IllegalAccessException;

  /**
   * Removes every access outside the space of one of its documents, whatever
   * the count of identities it names: the entries of its own access list that
   * name an identity outside the space, what a document of the trash keeps
   * for one until its restore, and, for a document out of the trash, a
   * quarantined one included, the link to it in the Shared folder of each
   * user and space it was shared with.
   * Each identity taken off is logged with the user who revoked it; nobody is
   * notified. A link that cannot be removed is logged and leaves the access
   * revoked.
   *
   * @param spaceId a space's identifier
   * @param documentId the identifier of a document or a folder of the space
   * @param username the user revoking
   * @throws ObjectNotFoundException when the space does not exist, or when
   *           the document does not exist, is a shortcut or is not the
   *           space's
   * @throws IllegalAccessException when the user may not manage the space, or
   *           when the space does not keep its documents inside
   * @throws IllegalStateException when the document cannot be read or written:
   *           nothing was changed
   */
  void revokeOutsideShares(long spaceId, String documentId, String username) throws ObjectNotFoundException, IllegalAccessException;

}
