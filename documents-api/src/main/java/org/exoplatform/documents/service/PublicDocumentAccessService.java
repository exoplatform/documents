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

import java.util.Collection;
import java.util.Set;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.PublicLinkAccess;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.NodePermission;
import org.exoplatform.documents.model.PublicDocumentAccess;
import org.exoplatform.documents.model.PublicDocumentInfo;
import org.exoplatform.documents.model.PublicLinkChange;

public interface PublicDocumentAccessService {

  /**
   * Creates a public access for a document
   *
   * @param docOwnerId     document owner
   * @param nodeId         document node id
   * @param password       password of the public access
   * @param expirationDate public access expiration date
   * @param hasPassword document has already old password
   * @return {@link PublicDocumentAccess}, null when the link could not be saved
   * @throws ObjectAlreadyExistsException when another creation gave the document
   *           its link at the same time: a document has one link, and nothing of
   *           this call is saved
   * @deprecated use
   *             {@link #createDocumentPublicAccess(long, String, String, Long, boolean)},
   *             which applies the document's space settings to the user
   *             creating the link; a refusal is thrown here as an
   *             {@link IllegalStateException}
   */
  @Deprecated(forRemoval = true, since = "7.3.0")
  PublicDocumentAccess createPublicDocumentAccess(long docOwnerId,
                                                  String nodeId,
                                                  String password,
                                                  Long expirationDate,
                                                  boolean hasPassword) throws ObjectAlreadyExistsException;

  /**
   * Creates or updates a document public access on behalf of a user.
   *
   * @param userIdentityId social identity id of the user creating the link
   * @param documentId document node id
   * @param password password of the public access
   * @param expirationDate public access expiration date
   * @param hasPassword document has already old password
   * @return {@link PublicDocumentAccess}, null when it could not be saved
   * @throws DocumentSharingRefusedException when the document's space refuses
   *           the user to manage its access
   * @throws IllegalAccessException when the user is unknown
   * @throws ObjectAlreadyExistsException when another creation gave the document
   *           its link at the same time: a document has one link, and nothing of
   *           this call is saved
   */
  PublicDocumentAccess createDocumentPublicAccess(long userIdentityId,
                                                  String documentId,
                                                  String password,
                                                  Long expirationDate,
                                                  boolean hasPassword) throws IllegalAccessException,
                                                                       ObjectAlreadyExistsException;

  /**
   * Gets a document public access by its node id
   *
   * @param documentId node id
   * @return {@link PublicDocumentAccess}
   */
  PublicDocumentAccess getPublicDocumentAccess(String documentId);

  /**
   * Checks if public access expired. A document whose space keeps its
   * documents inside is answered as a document with no link: expired.
   *
   * @param documentId node id
   * @return true when the link has expired, when the document has no link, or
   *         when the document is in the trash (the link answers again once the
   *         document is restored); false otherwise
   */
  boolean isPublicDocumentAccessExpired(String documentId);

  /**
   * Checks the validity of a public access. A document whose space keeps its
   * documents inside is answered as a document with no link: not valid.
   * 
   * @param documentId node id
   * @param password password of the document public access
   * @return true if access is valid or false else
   */
  boolean isDocumentPublicAccessValid(String documentId, String password);

  /**
   * Whether the document's space keeps its documents inside, on the space's
   * committed settings: its public link, if it has one, then serves nothing.
   * A document whose space or settings cannot be read is protected.
   *
   * @param documentId document id
   * @return true when the document's public link must serve nothing
   */
  boolean isProtectedBySpace(String documentId);

  /**
   * Decides what the document's public link grants an anonymous visitor, on
   * one read of the link and, when it has one, of its space's committed
   * settings: a document whose space keeps its documents inside is answered
   * as a document with no link, before its expiry or its password is read.
   *
   * @param documentId document id
   * @param password the password the visitor gave, null when none
   * @return the link's answer
   */
  PublicLinkAccess getLinkAccess(String documentId, String password);

  /**
   * Checks if a document has public access
   *
   * @param documentId document id
   * @return true or false
   */
  boolean hasDocumentPublicAccess(String documentId);

  /**
   * Gives, in one read, the documents of a set that have a public access link:
   * the set form of {@link #hasDocumentPublicAccess(String)}
   *
   * @param documentIds the ids of the documents to check
   * @return the ids among the given ones that have a link
   */
  Set<String> getDocumentIdsWithPublicAccess(Collection<String> documentIds);

  /**
   * Gets what the public link page shows of a document that has a public
   * access link: whether the link asks for a password or has expired, and the
   * document's name and mime type, without reading its content. The link is
   * read once and its password is never decoded. Nothing of the document is
   * read when it has no public access link. A document whose space keeps its
   * documents inside is answered as a document with no link.
   *
   * @param documentId document id
   * @return {@link PublicDocumentInfo}
   * @throws ObjectNotFoundException when the document has no public access
   *           link, is in the trash, no longer exists or cannot be read
   */
  PublicDocumentInfo getPublicDocumentInfo(String documentId) throws ObjectNotFoundException;

  /**
   * Revokes a document public access, with no check of the caller.
   *
   * @param documentId document id
   * @deprecated use {@link #revokeDocumentPublicAccess(String, long)}, which
   *             applies the document's space settings to the user revoking
   */
  @Deprecated(forRemoval = true, since = "7.3.0")
  void revokeDocumentPublicAccess(String documentId);

  /**
   * Revokes a document public access on behalf of a user.
   *
   * @param documentId document id
   * @param userIdentityId social identity id of the user revoking the link
   * @throws DocumentSharingRefusedException when the document's space refuses
   *           the user to manage its access
   * @throws IllegalAccessException when the user is unknown
   */
  void revokeDocumentPublicAccess(String documentId, long userIdentityId) throws IllegalAccessException;

  /**
   * Saves a document's access list and, when given, its public link, as one
   * change of a user who can edit the document. Every refusal of the access
   * list and of the link's change is decided before anything is written, and
   * a change refused then writes nothing: an access list that takes the
   * user's own edit right away does not refuse the link's change that comes
   * with it. A link turned off is revoked before the access list is written:
   * a revoke that fails writes nothing. A link turned on is created or
   * updated after it, and an access list not saved creates no link; its
   * space's refusal, which reads no edit right, is decided once more just
   * before, so a space whose "Keep documents inside" setting was stored before
   * that check refuses the link, after the access list was saved.
   * <p>
   * Known limits: the access list and the link are kept in two stores with no
   * common transaction, so a link write that fails after the access list was
   * saved leaves the link as it was. The access save decides its refusals
   * again when it writes, on what it reads then: a change made in between (a
   * space setting, a role, the document's access saved by another user, a
   * member leaving the space) can refuse it after a link turned off was
   * revoked. The access save itself saves the access list, then makes and
   * removes the shares, each on its own: a failure partway leaves what it had
   * saved, a link turned off already revoked, and a link turned on not
   * written. A link written after the space's cleanup of its links, by a save
   * whose check read the "Keep documents inside" setting before it was
   * stored, stays, and serves nothing while the setting is on.
   *
   * @param documentId document id
   * @param permissions the access list, as
   *          {@link DocumentFileService#updatePermissions(String, NodePermission, long)}
   *          takes it
   * @param publicLink the state asked for the link, null to leave the link as
   *          it is
   * @param userIdentityId social identity id of the user saving the access
   * @throws IllegalAccessException when the user cannot edit the document, or
   *           is unknown
   * @throws DocumentSharingRefusedException when the document's space refuses
   *           the user to manage its access, or refuses the change
   */
  void updateDocumentAccess(String documentId,
                            NodePermission permissions,
                            PublicLinkChange publicLink,
                            long userIdentityId) throws IllegalAccessException;

}
