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
package org.exoplatform.documents.storage;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import org.exoplatform.documents.model.ExposedDocument;
import org.exoplatform.documents.model.SharedOutsideDocument;
import org.exoplatform.social.core.space.model.Space;

/**
 * Reads what a space's documents expose outside the space, and takes the
 * everyone entry, or every access outside the space, off a document. Every
 * method reads and writes through a system session, whatever the caller's
 * permissions: the caller checks, before it calls, that the user may manage
 * the space.
 */
public interface SpaceDocumentsExposureStorage {

  /**
   * Keeps, among documents, those that still exist and belong to the space:
   * stored in its drive, or trashed or quarantined from it. A document that
   * points to an item that no longer exists (a shortcut's target, a version's
   * document) belongs to the space when its own stored path lies in the
   * space's drive.
   *
   * @param space a space
   * @param documentIds document identifiers
   * @return the documents of the space, in the order of {@code documentIds}
   * @throws IllegalStateException when a document cannot be read or its space
   *           cannot be resolved
   */
  List<ExposedDocument> getSpaceDocuments(Space space, Collection<String> documentIds);

  /**
   * Lists the documents and folders of the space, in its drive or trashed or
   * quarantined from it, whose own access list holds at least one entry
   * outside the space, or, in the trash, which keep such an access for their
   * restore, or such an entry they inherited, which they take as their own
   * list when restored to the root of their drive. A folder's children that inherit its access list are
   * not listed; shortcuts are not listed. An entry's place is decided by
   * {@link io.meeds.social.space.security.util.SpaceAccessClassifier}, with the
   * identities of the access list of the space's drive root.
   *
   * @param space a space
   * @param isMember tells whether a user is a member of the space, from the
   *          source the caller's decision reads
   * @param everyoneIgnored identifiers of documents whose own everyone entry
   *          is not counted, the others of their access list still being:
   *          those the caller is about to take it off. Nor is the everyone
   *          entry a document of the trash inherited from one of them that
   *          holds it on its own list or keeps it for its restore, as
   *          {@link #prepareLinkRemoval} takes it off
   * @return the documents shared outside the space, each with the identities
   *         outside the space it names, in no particular order
   * @throws IllegalStateException when the documents cannot be read
   */
  List<SharedOutsideDocument> getOutsideAccess(Space space, Predicate<String> isMember, Set<String> everyoneIgnored);

  /**
   * @param space a space
   * @param isMember as {@link #getOutsideAccess} takes it
   * @param everyoneIgnored as {@link #getOutsideAccess} takes it
   * @return the documents {@link #getOutsideAccess} lists, without the
   *         identities they name
   * @throws IllegalStateException when the documents cannot be read
   */
  default List<ExposedDocument> getSharedOutsideDocuments(Space space, Predicate<String> isMember, Set<String> everyoneIgnored) {
    return getOutsideAccess(space, isMember, everyoneIgnored).stream().map(SharedOutsideDocument::document).toList();
  }

  /**
   * Reads a document again through a fresh system session and takes off it
   * every access outside the space: the entries of its own access list that
   * name an identity outside the space, through its permission API, and, in
   * the trash, the readers and the spaces it keeps for its restore and the
   * entries it inherited, which a restore would give back. The entries inside
   * the space stay; a list left with nobody of the space, the platform's own
   * groups not counted, also takes those of its folder's list that are inside the
   * space (the folder a document of the trash or of the quarantine goes back
   * to), or those of the drive root's when that folder names none or is gone:
   * the identities inside the space that this folder names then hold on the
   * document the rights the folder gives them, and nobody outside gains
   * anything. A shortcut is left as it is. The document is written in one
   * save; a quarantined file is kept out of the index, its unindex queued
   * after the write.
   *
   * @param space the space the document must still belong to
   * @param documentId the document's identifier
   * @param isMember tells whether a user is a member of the space, from the
   *          committed rows: an entry taken off is taken off for good
   * @return the document with the identities taken off it, none when it holds
   *         no access outside the space; null when it no longer exists, is a
   *         shortcut, no longer belongs to the space or lies out of its
   *         drive, of the trash and of the quarantine: then nothing was
   *         changed
   * @throws IllegalStateException when the document cannot be read or written
   */
  SharedOutsideDocument revokeOutsideAccess(Space space, String documentId, Predicate<String> isMember);

  /**
   * Reads a document again through a fresh system session before its public
   * link is removed and, when asked, takes the everyone entry off its own
   * access list through its permission API, and off the access a trashed
   * document keeps for its restore; a document with neither has none to take
   * off. When the link of a folder is removed, the folder loses its own
   * everyone access, and so do the documents inside that inherit it; a
   * document that inherits everyone's access from a folder keeps it through
   * that folder (D-29). So, once an everyone entry was taken off the
   * document, it is also taken off the entries the items of the trash deleted
   * from below it keep for a restore to the root of their drive, when they
   * inherited it from the document: when no folder between the document and
   * the folder an item was deleted from, that folder included, carries a list
   * of its own, whether it is in the drive or in the trash. A document with
   * no everyone entry to take off inherits everyone's access from a folder
   * that keeps it, and the items deleted from below it keep theirs.
   *
   * @param space the space the document must still belong to
   * @param documentId the document's identifier
   * @param removeEveryone whether to take the everyone entry off the
   *          document's own access list and off the access it keeps for its
   *          restore
   * @return the document, or null when it no longer exists or no longer
   *         belongs to the space: then nothing was changed. A move committed
   *         after this read is not seen by the caller's next step.
   * @throws IllegalStateException when the document cannot be read or written
   */
  ExposedDocument prepareLinkRemoval(Space space, String documentId, boolean removeEveryone);

}
