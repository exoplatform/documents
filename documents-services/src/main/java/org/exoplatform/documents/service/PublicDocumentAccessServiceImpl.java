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

import org.apache.commons.codec.binary.Hex;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.PublicLinkAccess;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.DownloadItem;
import org.exoplatform.documents.model.NodePermission;
import org.exoplatform.documents.model.PublicDocumentAccess;
import org.exoplatform.documents.model.PublicDocumentInfo;
import org.exoplatform.documents.model.PublicLinkChange;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.PublicDocumentAccessStorage;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.web.security.codec.AbstractCodec;
import org.exoplatform.web.security.codec.CodecInitializer;
import org.exoplatform.web.security.security.TokenServiceInitializationException;
import org.hibernate.exception.ConstraintViolationException;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.KeySpec;
import java.util.Collection;
import java.util.Date;
import java.util.Set;

public class PublicDocumentAccessServiceImpl implements PublicDocumentAccessService {

  private static final Log            LOG                      = ExoLogger.getLogger(PublicDocumentAccessServiceImpl.class);

  private PublicDocumentAccessStorage publicDocumentAccessStorage;

  private final DocumentFileStorage   documentFileStorage;

  private final AbstractCodec codec;

  private final DocumentFileService   documentFileService;

  private static final String         HASHING_ALGORITHM            = "PBKDF2WithHmacSHA512";

  private static final int            HASHING_ALGORITHM_ITERATIONS = 65536;

  private static final int            HASH_KEY_LENGTH              = 256;
  
  
  public PublicDocumentAccessServiceImpl(PublicDocumentAccessStorage publicDocumentAccessStorage,
                                         DocumentFileStorage documentFileStorage,
                                         DocumentFileService documentFileService,
                                         CodecInitializer codecInitializer)
      throws TokenServiceInitializationException {
    this.publicDocumentAccessStorage = publicDocumentAccessStorage;
    this.documentFileStorage = documentFileStorage;
    this.documentFileService = documentFileService;
    this.codec = codecInitializer.getCodec();
  }

  /**
   * {@inheritDoc}
   */
  @Override
  @Deprecated(forRemoval = true, since = "7.3.0")
  public PublicDocumentAccess createPublicDocumentAccess(long docOwnerId,
                                                         String nodeId,
                                                         String password,
                                                         Long expirationDate,
                                                         boolean hasPassword) throws ObjectAlreadyExistsException {
    try {
      return createDocumentPublicAccess(docOwnerId, nodeId, password, expirationDate, hasPassword);
    } catch (IllegalAccessException e) {
      throw new IllegalStateException("Public link of document " + nodeId + " refused", e);
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public PublicDocumentAccess createDocumentPublicAccess(long docOwnerId,
                                                         String nodeId,
                                                         String password,
                                                         Long expirationDate,
                                                         boolean hasPassword) throws IllegalAccessException,
                                                                              ObjectAlreadyExistsException {
    // Decided ahead of the catch-all below, so that a refusal reaches the caller
    documentFileService.checkCanCreatePublicLink(nodeId, docOwnerId);
    try {
      return saveDocumentPublicAccess(docOwnerId, nodeId, password, expirationDate, hasPassword);
    } catch (Exception e) {
      // The unique index on the document id refused a second link. The
      // violation is wrapped or not according to when the database makes the
      // insert, at once or at the commit
      if (ExceptionUtils.indexOfType(e, ConstraintViolationException.class) >= 0) {
        LOG.debug("The document {} already has a public link", nodeId, e);
        throw new ObjectAlreadyExistsException("The document %s already has a public link".formatted(nodeId));
      }
      LOG.error("Error while creating document public access for document: {}", nodeId, e);
    }
    return null;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void updateDocumentAccess(String documentId,
                                   NodePermission permissions,
                                   PublicLinkChange publicLink,
                                   long userIdentityId) throws IllegalAccessException {
    if (publicLink != null) {
      // Every refusal is decided here, before any write: the access list saved
      // below may take the user's own edit right away. The access save decides
      // its own again when it writes, and the space's refusal of a link turned
      // on, which reads no edit right, is decided again before the link is
      // written
      documentFileService.checkCanUpdatePermissions(documentId, permissions, userIdentityId);
      if (publicLink.isEnabled()) {
        documentFileService.checkCanCreatePublicLink(documentId, userIdentityId);
      }
    }
    if (publicLink != null && !publicLink.isEnabled()) {
      // Revoked before the access is written: a revoke that fails writes
      // nothing, while the user still holds the edit right to try again
      publicDocumentAccessStorage.removePublicDocumentAccess(documentId);
    }
    documentFileService.updatePermissions(documentId, permissions, userIdentityId);
    if (publicLink != null && publicLink.isEnabled()) {
      // Created after the access is written: an access refused or not saved
      // creates no link. The space's refusal of a link is decided again first,
      // so that a space whose "Keep documents inside" setting was stored before
      // this check gets no link
      documentFileService.checkCanCreatePublicLink(documentId, userIdentityId);
      try {
        saveDocumentPublicAccess(userIdentityId,
                                 documentId,
                                 publicLink.getPassword(),
                                 publicLink.getExpirationDate(),
                                 publicLink.isHasPassword());
      } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
        throw new IllegalStateException("The public link of document " + documentId + " could not be saved", e);
      }
    }
  }

  private String generatePasswordHash(String password) throws NoSuchAlgorithmException, InvalidKeySpecException {
    codec.encode(password);
    SecureRandom secureRandom = new SecureRandom();
    byte[] salt = new byte[16];
    secureRandom.nextBytes(salt);
    KeySpec keySpec = new PBEKeySpec(password.toCharArray(), salt, HASHING_ALGORITHM_ITERATIONS, HASH_KEY_LENGTH);
    SecretKeyFactory factory = SecretKeyFactory.getInstance(HASHING_ALGORITHM);
    byte[] hash = factory.generateSecret(keySpec).getEncoded();
    return HASHING_ALGORITHM_ITERATIONS + ":" + Hex.encodeHexString(salt) + ":" + Hex.encodeHexString(hash);
  }

  private static boolean validatePassword(String password, String hashKey) {
    try {
      String[] parts = hashKey.split(":");
      int iterations = Integer.parseInt(parts[0]);
      byte[] salt = Hex.decodeHex(parts[1].toCharArray());
      byte[] hash = Hex.decodeHex(parts[2].toCharArray());
      PBEKeySpec pbeKeySpec = new PBEKeySpec(password.toCharArray(), salt, iterations, hash.length * 8);
      SecretKeyFactory secretKeyFactory = SecretKeyFactory.getInstance(HASHING_ALGORITHM);
      byte[] checkHash = secretKeyFactory.generateSecret(pbeKeySpec).getEncoded();
      int diff = hash.length ^ checkHash.length;
      for (int i = 0; i < hash.length && i < checkHash.length; i++) {
        diff |= hash[i] ^ checkHash[i];
      }
      return diff == 0;
    } catch (Exception e) {
      LOG.error("Error while validating document public access password", e);
      return false;
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public PublicDocumentAccess getPublicDocumentAccess(String documentId) {
    PublicDocumentAccess publicDocumentAccess = publicDocumentAccessStorage.getPublicDocumentAccessByNodeId(documentId);
    if (publicDocumentAccess != null && publicDocumentAccess.getEncodedPassword() != null) {
      publicDocumentAccess.setDecodedPassword(codec.decode(publicDocumentAccess.getEncodedPassword()));
    }
    return publicDocumentAccess;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean isPublicDocumentAccessExpired(String documentId) {
    PublicDocumentAccess publicDocumentAccess = getServingLink(documentId);
    if (publicDocumentAccess == null) {
      return true;
    }
    return isExpired(publicDocumentAccess);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean isDocumentPublicAccessValid(String documentId, String password) {
    PublicDocumentAccess publicDocumentAccess = getServingLink(documentId);
    if (publicDocumentAccess == null) {
      return false;
    }
    if (publicDocumentAccess.getPasswordHashKey() == null) {
      return true;
    }
    return validatePassword(password, publicDocumentAccess.getPasswordHashKey());
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean hasDocumentPublicAccess(String documentId) {
    return publicDocumentAccessStorage.getPublicDocumentAccessByNodeId(documentId) != null;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public Set<String> getDocumentIdsWithPublicAccess(Collection<String> documentIds) {
    return publicDocumentAccessStorage.getNodeIdsWithPublicAccess(documentIds);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public PublicDocumentInfo getPublicDocumentInfo(String documentId) throws ObjectNotFoundException {
    if (documentId == null) {
      throw new IllegalArgumentException("document id is mandatory");
    }
    PublicDocumentAccess publicDocumentAccess = getServingLink(documentId);
    if (publicDocumentAccess == null) {
      throw new ObjectNotFoundException("Document has no public access link");
    }
    DownloadItem documentInfo = documentFileStorage.getDocumentDownloadInfo(documentId);
    if (documentInfo == null) {
      throw new ObjectNotFoundException("Document with a public access link not found");
    }
    return new PublicDocumentInfo(documentInfo.getItemName(),
                                  documentInfo.getMimeType(),
                                  publicDocumentAccess.getPasswordHashKey() != null,
                                  isExpired(publicDocumentAccess));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  @Deprecated(forRemoval = true, since = "7.3.0")
  public void revokeDocumentPublicAccess(String documentId) {
    publicDocumentAccessStorage.removePublicDocumentAccess(documentId);
  }

  /**
   * Gets the link of a document as the public pages read it: a link whose
   * document is in the trash is reported as absent, as a revoked link is, and
   * answers again once the document is restored.
   */
  private PublicDocumentAccess getActivePublicDocumentAccess(String documentId) {
    PublicDocumentAccess publicDocumentAccess = publicDocumentAccessStorage.getPublicDocumentAccessByNodeId(documentId);
    if (publicDocumentAccess != null && documentFileStorage.isDocumentInTrash(documentId)) {
      return null;
    }
    return publicDocumentAccess;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void revokeDocumentPublicAccess(String documentId, long userIdentityId) throws IllegalAccessException {
    documentFileService.checkCanManageAccess(documentId, userIdentityId, DocumentSharingRefusedException.REVOKE_PUBLIC_LINK_ACTION);
    publicDocumentAccessStorage.removePublicDocumentAccess(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public boolean isProtectedBySpace(String documentId) {
    return documentFileService.isKeptInsideSpace(documentId);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public PublicLinkAccess getLinkAccess(String documentId, String password) {
    PublicDocumentAccess publicDocumentAccess = getServingLink(documentId);
    if (publicDocumentAccess == null) {
      return PublicLinkAccess.NONE;
    } else if (isExpired(publicDocumentAccess)) {
      return PublicLinkAccess.EXPIRED;
    } else if (publicDocumentAccess.getPasswordHashKey() != null
        && (password == null || !validatePassword(password, publicDocumentAccess.getPasswordHashKey()))) {
      // A locked link asked without a password is refused as a wrong password, logging nothing
      return PublicLinkAccess.INVALID_PASSWORD;
    }
    return PublicLinkAccess.GRANTED;
  }

  /**
   * The document's public link, when it has one, its document is not in the
   * trash and its space lets it serve:
   * a link of a document whose space keeps its documents inside is answered
   * as no link, before its expiry or its password is read.
   */
  private PublicDocumentAccess getServingLink(String documentId) {
    PublicDocumentAccess publicDocumentAccess = getActivePublicDocumentAccess(documentId);
    return publicDocumentAccess == null || isProtectedBySpace(documentId) ? null : publicDocumentAccess;
  }

  private static boolean isExpired(PublicDocumentAccess publicDocumentAccess) {
    Date expiration = publicDocumentAccess.getExpirationDate();
    return expiration != null && expiration.before(new Date());
  }

  /**
   * Creates the document's public link, or updates the one it has, with no
   * check of the user saving it.
   */
  private PublicDocumentAccess saveDocumentPublicAccess(long userIdentityId,
                                                        String nodeId,
                                                        String password,
                                                        Long expirationDate,
                                                        boolean hasPassword) throws NoSuchAlgorithmException,
                                                                             InvalidKeySpecException {
    PublicDocumentAccess publicDocumentAccess = publicDocumentAccessStorage.getPublicDocumentAccessByNodeId(nodeId);
    Date expiration = expirationDate != 0L ? new Date(expirationDate) : null;
    long id = publicDocumentAccess != null ? publicDocumentAccess.getId() : 0L;
    String hashKey = null;
    String encodedPassword = null;
    if (password != null) {
      hashKey = generatePasswordHash(password);
      encodedPassword = codec.encode(password);
    } else if (hasPassword && publicDocumentAccess != null) {
      hashKey = publicDocumentAccess.getPasswordHashKey();
      encodedPassword = publicDocumentAccess.getEncodedPassword();
    }
    PublicDocumentAccess documentAccessToSave = new PublicDocumentAccess(id, nodeId, hashKey, encodedPassword, expiration);
    // The user who created the link: a folder link is archived with this
    // user's rights, and an editor who saves the link again changes neither.
    // A link that records no creator takes the user who saves it
    Long creatorId = publicDocumentAccess != null && publicDocumentAccess.getCreatorId() != null ? publicDocumentAccess.getCreatorId()
                                                                                                  : Long.valueOf(userIdentityId);
    documentAccessToSave.setCreatorId(creatorId);
    publicDocumentAccess = publicDocumentAccessStorage.savePublicDocumentAccess(documentAccessToSave, userIdentityId);
    publicDocumentAccess.setDecodedPassword(password);
    return publicDocumentAccess;
  }

}
