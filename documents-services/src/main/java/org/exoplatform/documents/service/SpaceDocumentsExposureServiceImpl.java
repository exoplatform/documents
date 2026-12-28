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

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.model.ExposedDocument;
import org.exoplatform.documents.model.ExposedDocumentPage;
import org.exoplatform.documents.model.PublicDocumentLink;
import org.exoplatform.documents.model.SharedOutsideDocument;
import org.exoplatform.documents.model.SharedOutsideDocumentPage;
import org.exoplatform.documents.model.SharedOutsideRecipient;
import org.exoplatform.documents.model.SpaceDocumentsExposure;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.PublicDocumentLinkStorage;
import org.exoplatform.documents.storage.SpaceDocumentsExposureStorage;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.social.space.security.SpaceSecurityAudit;
import io.meeds.social.space.security.service.SpaceSecurityService;

@Service
public class SpaceDocumentsExposureServiceImpl implements SpaceDocumentsExposureService {

  /** The count of public links the walk reads at a time */
  public static final int                         LINKS_PAGE_SIZE      = 100;

  public static final String                      NOT_ALLOWED_MESSAGE  = "documents.space.exposure.notAllowed";

  public static final String                      INVALID_PAGE_MESSAGE = "documents.space.exposure.invalidPage";

  /** The refusal of the shared-outside list and of a revoke while the space does not keep its documents inside */
  public static final String                      NOT_KEPT_INSIDE_MESSAGE = "documents.space.exposure.notKeptInside";

  /** The largest page of the shared-outside list */
  public static final int                         MAX_PAGE_SIZE        = 100;

  /** The source the log gives a share a manager revoked */
  public static final String                      REVOKE_SOURCE        = "revoke";

  private static final Log                        LOG                  =
                                                      ExoLogger.getLogger(SpaceDocumentsExposureServiceImpl.class);

  private static final Comparator<ExposedDocument> NAME_THEN_ID         =
                                                                       Comparator.comparing(ExposedDocument::name,
                                                                                            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                                                                                 .thenComparing(ExposedDocument::id);

  @Autowired
  private SpaceService                            spaceService;

  @Autowired
  private SpaceSecurityService                    spaceSecurityService;

  @Autowired
  private SpaceDocumentsExposureStorage           exposureStorage;

  @Autowired
  private PublicDocumentLinkStorage               publicDocumentLinkStorage;

  @Autowired
  private DocumentFileStorage                     documentFileStorage;

  @Autowired
  private IdentityManager                         identityManager;

  private int                                     linksPageSize        = LINKS_PAGE_SIZE;

  @Override
  public SpaceDocumentsExposure getExposure(long spaceId, String username) throws ObjectNotFoundException, IllegalAccessException {
    Space space = getManagedSpace(spaceId, username);
    List<ExposedDocument> publicLinkDocuments = getPublicLinkDocuments(space);
    // the turn-on takes the everyone entry off the own access list of each of
    // these documents with its link, so that entry no longer counts as a share
    // outside the space
    Set<String> everyoneTakenOff = publicLinkDocuments.stream().map(ExposedDocument::id).collect(Collectors.toSet());
    return new SpaceDocumentsExposure(publicLinkDocuments.size(),
                                      exposureStorage.getSharedOutsideDocuments(space,
                                                                                getListingMembership(space),
                                                                                everyoneTakenOff)
                                                     .size());
  }

  @Override
  public ExposedDocumentPage getPublicLinkDocuments(long spaceId,
                                                    int offset,
                                                    int limit,
                                                    String username) throws ObjectNotFoundException, IllegalAccessException {
    Space space = getManagedSpace(spaceId, username);
    if (offset < 0 || limit <= 0) {
      throw new IllegalArgumentException(INVALID_PAGE_MESSAGE);
    }
    List<ExposedDocument> documents = getPublicLinkDocuments(space);
    int from = Math.min(offset, documents.size());
    int to = (int) Math.min((long) from + limit, documents.size());
    return new ExposedDocumentPage(documents.subList(from, to), documents.size());
  }

  @Override
  public void removePublicLinks(Space space, boolean documentsKeptInside, String username) {
    long spaceId = Long.parseLong(space.getId());
    long lastId = 0;
    List<PublicDocumentLink> links;
    do {
      links = publicDocumentLinkStorage.getLinksAfter(lastId, linksPageSize);
      if (links.isEmpty()) {
        break;
      }
      lastId = links.get(links.size() - 1).id();
      Set<String> spaceDocumentIds = exposureStorage.getSpaceDocuments(space,
                                                                       links.stream().map(PublicDocumentLink::nodeId).toList())
                                                    .stream()
                                                    .map(ExposedDocument::id)
                                                    .collect(Collectors.toSet());
      for (PublicDocumentLink link : links) {
        if (spaceDocumentIds.contains(link.nodeId())) {
          removePublicLink(spaceId, space, link, documentsKeptInside, username);
        }
      }
    } while (links.size() == linksPageSize);
  }

  @Override
  public SharedOutsideDocumentPage getSharedOutsideDocuments(long spaceId,
                                                             int offset,
                                                             int limit,
                                                             String username) throws ObjectNotFoundException,
                                                                              IllegalAccessException {
    Space space = getManagedSpaceKeepingDocumentsInside(spaceId, username);
    if (offset < 0 || limit <= 0 || limit > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException(INVALID_PAGE_MESSAGE);
    }
    // with the setting on, no everyone entry is about to be taken off: each counts
    List<SharedOutsideDocument> documents = exposureStorage.getOutsideAccess(space, getListingMembership(space), Set.of())
                                                           .stream()
                                                           .sorted(Comparator.comparing(SharedOutsideDocument::document,
                                                                                        NAME_THEN_ID))
                                                           .toList();
    int from = Math.min(offset, documents.size());
    int to = (int) Math.min((long) from + limit, documents.size());
    return new SharedOutsideDocumentPage(documents.subList(from, to), documents.size());
  }

  @Override
  public void revokeOutsideShares(long spaceId, String documentId, String username) throws ObjectNotFoundException,
                                                                                    IllegalAccessException {
    Space space = getManagedSpaceKeepingDocumentsInside(spaceId, username);
    SharedOutsideDocument revoked = exposureStorage.revokeOutsideAccess(space, documentId, getCommittedMembership(spaceId));
    if (revoked == null) {
      throw new ObjectNotFoundException("Document " + documentId + " is not a document of space " + spaceId);
    }
    for (String identity : revoked.outsideIdentities()) {
      SpaceSecurityAudit.shareRevoked(spaceId, documentId, identity, username, REVOKE_SOURCE);
    }
    // the links to a document of the trash went to the trash with it; those
    // to a quarantined one stay in their Shared folders
    if (!revoked.outsideIdentities().isEmpty() && !documentFileStorage.isDocumentInTrash(documentId)) {
      revoked.recipients().forEach(recipient -> removeSharedLink(documentId, recipient));
    }
  }

  /**
   * @param linksPageSize the count of public links the walk reads at a time
   */
  void setLinksPageSize(int linksPageSize) {
    this.linksPageSize = linksPageSize;
  }

  /**
   * Checks the link still exists and reads the document again, takes the
   * everyone entry off its own access list on a turn-on, then deletes its
   * link: a link another actor removed first leaves its document as it is and
   * is not reported, a document gone or moved out of the space keeps its link
   * and its everyone access. The window that remains is that of one link: a
   * move or a removal committed between these checks and the deletion.
   */
  private void removePublicLink(long spaceId,
                                Space space,
                                PublicDocumentLink link,
                                boolean documentsKeptInside,
                                String username) {
    if (!publicDocumentLinkStorage.linkExists(link.id())) {
      return;
    }
    ExposedDocument document = exposureStorage.prepareLinkRemoval(space, link.nodeId(), documentsKeptInside);
    if (document != null && publicDocumentLinkStorage.deleteLink(link.id())) {
      SpaceSecurityAudit.publicLinkRemoved(spaceId, link.nodeId(), document.owner(), username);
    }
  }

  /**
   * @return the space's documents carrying a public link, one per document,
   *         sorted by name then identifier
   */
  private List<ExposedDocument> getPublicLinkDocuments(Space space) {
    Map<String, ExposedDocument> documents = new LinkedHashMap<>();
    long lastId = 0;
    List<PublicDocumentLink> links;
    do {
      links = publicDocumentLinkStorage.getLinksAfter(lastId, linksPageSize);
      if (links.isEmpty()) {
        break;
      }
      lastId = links.get(links.size() - 1).id();
      exposureStorage.getSpaceDocuments(space, links.stream().map(PublicDocumentLink::nodeId).toList())
                     .forEach(document -> documents.putIfAbsent(document.id(), document));
    } while (links.size() == linksPageSize);
    return documents.values().stream().sorted(NAME_THEN_ID).toList();
  }

  /**
   * A listing reads the space's members from the cached space (55210 §4.1),
   * not from the committed rows a refusal or a removal reads
   */
  private Predicate<String> getListingMembership(Space space) {
    Set<String> members = new HashSet<>();
    if (space.getMembers() != null) {
      members.addAll(Arrays.asList(space.getMembers()));
    }
    if (space.getManagers() != null) {
      members.addAll(Arrays.asList(space.getManagers()));
    }
    return members::contains;
  }

  /**
   * A removal reads each user's membership from the committed rows (55210
   * §4.1), once for each user: an entry taken off is taken off for good, so a
   * stale cache must not place a member outside the space
   */
  private Predicate<String> getCommittedMembership(long spaceId) {
    Map<String, Boolean> members = new HashMap<>();
    return username -> members.computeIfAbsent(username,
                                               name -> spaceSecurityService.getCommittedMembers(spaceId, List.of(name))
                                                                           .contains(name));
  }

  /**
   * Removes the link to a revoked document from the Shared folder of a user
   * or a space it was shared with; everyone and a group hold none. A link that
   * cannot be removed is logged: the access is revoked all the same, and a
   * link to a document its holder cannot read is not listed.
   */
  private void removeSharedLink(String documentId, SharedOutsideRecipient recipient) {
    try {
      Identity identity = switch (recipient.type()) {
      case USER -> identityManager.getOrCreateUserIdentity(recipient.id());
      case SPACE -> {
        Space recipientSpace = spaceService.getSpaceByGroupId(recipient.id());
        yield recipientSpace == null ? null : identityManager.getOrCreateSpaceIdentity(recipientSpace.getPrettyName());
      }
      default -> null;
      };
      if (identity != null) {
        documentFileStorage.unShareDocument(documentId, Long.parseLong(identity.getId()));
      }
    } catch (Exception e) {
      LOG.warn("The link to the revoked document {} could not be removed from the Shared folder of {}",
               documentId,
               recipient.id(),
               e);
    }
  }

  /**
   * @return the space the user manages, when it keeps its documents inside in
   *         its committed row: the right to take an access off a member's
   *         document comes with that setting
   */
  private Space getManagedSpaceKeepingDocumentsInside(long spaceId, String username) throws ObjectNotFoundException,
                                                                                     IllegalAccessException {
    Space space = getManagedSpace(spaceId, username);
    if (!spaceSecurityService.isDocumentsKeptInside(spaceSecurityService.getSettings(spaceId))) {
      throw new IllegalAccessException(NOT_KEPT_INSIDE_MESSAGE);
    }
    return space;
  }

  /**
   * Decides on the committed rows whether the user manages the space: a space
   * admin, a platform administrator or an administrator of the space's
   * template
   */
  private Space getManagedSpace(long spaceId, String username) throws ObjectNotFoundException, IllegalAccessException {
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw new ObjectNotFoundException("Space with id " + spaceId + " doesn't exist");
    }
    if (StringUtils.isBlank(username) || !spaceSecurityService.canManageSpace(space, username)) {
      throw new IllegalAccessException(NOT_ALLOWED_MESSAGE);
    }
    return space;
  }

}
