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
package org.exoplatform.documents.storage.jcr;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.PathNotFoundException;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.Value;
import javax.jcr.query.Query;

import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import org.exoplatform.commons.search.index.IndexingService;
import org.exoplatform.documents.model.ExposedDocument;
import org.exoplatform.documents.model.SharedOutsideDocument;
import org.exoplatform.documents.storage.SpaceDocumentsExposureStorage;
import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.upgrade.CreatorAccessUpgradeService;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.social.core.space.model.Space;

import io.meeds.social.space.security.util.SpaceAccessClassifier;

/**
 * Reads what a space's documents expose outside the space, and takes it off
 * them, through a system session: the caller checks, before it calls, that
 * the user may manage the space.
 */
@Component
public class JCRSpaceDocumentsExposureStorage implements SpaceDocumentsExposureStorage {

  /**
   * The documents and folders under a root that carry their own access list,
   * formatted with the root's path. The JCR-SQL grammar refuses two
   * {@code jcr:path} clauses joined by OR, so each root has a query of its own.
   */
  public static final String         ACCESS_LISTS_QUERY        =
                                                              "SELECT * FROM nt:base WHERE jcr:path LIKE '%s/%%' AND jcr:mixinTypes = 'exo:privilegeable'";

  /**
   * The nodes under the trash home that carry their own access list, keep
   * access for their restore, or keep the entries they inherited for a restore
   * to the root of their drive, formatted with the trash home's path
   */
  public static final String         TRASH_ACCESS_QUERY        =
                                                              "SELECT * FROM nt:base WHERE jcr:path LIKE '%s/%%' AND (jcr:mixinTypes = 'exo:privilegeable' OR jcr:mixinTypes = '"
                                                                  + TrashService.EXO_RESTORE_ACCESS + "' OR " + NodeTypeConstants.RECYCLE_BIN_PERMISSIONS
                                                                  + " IS NOT NULL)";

  /** The root of the documents the DLP quarantines */
  public static final String         QUARANTINE_ROOT           = TrashStorage.QUARANTINE_ROOT;

  /**
   * The platform administrators, whom the root of a space's drive names, and
   * the processes administrators: groups that name nobody of the space
   */
  private static final String        ADMINISTRATORS_ENTRY      = "*:/platform/administrators";

  private static final String        PROCESSES_ENTRY           = "*:/platform/processes";

  private static final Set<String>   PLATFORM_ENTRIES          = Set.of(ADMINISTRATORS_ENTRY, PROCESSES_ENTRY);

  /** The folders the processes application creates at the root of a drive, one per process, draft or request */
  private static final Pattern       PROCESSES_FOLDER          = Pattern.compile("/(workflow|workdraft|task)/\\d+(/.*)?");

  private static final Log           LOG                       = ExoLogger.getLogger(JCRSpaceDocumentsExposureStorage.class);

  private final RepositoryService    repositoryService;

  private final NodeHierarchyCreator nodeHierarchyCreator;

  private final TrashStorage         trashStorage;

  private final TrashService         trashService;

  private final IndexingService      indexingService;

  public JCRSpaceDocumentsExposureStorage(RepositoryService repositoryService,
                                          NodeHierarchyCreator nodeHierarchyCreator,
                                          TrashStorage trashStorage,
                                          TrashService trashService,
                                          IndexingService indexingService) {
    this.repositoryService = repositoryService;
    this.nodeHierarchyCreator = nodeHierarchyCreator;
    this.trashStorage = trashStorage;
    this.trashService = trashService;
    this.indexingService = indexingService;
  }

  @Override
  public List<ExposedDocument> getSpaceDocuments(Space space, Collection<String> documentIds) {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = getSystemSession(sessionProvider);
      List<ExposedDocument> documents = new ArrayList<>();
      for (String documentId : documentIds) {
        Node node = getNode(session, documentId);
        if (node != null && belongsToSpace(node, space)) {
          documents.add(toExposedDocument(node, documentId));
        }
      }
      return documents;
    } catch (RepositoryException e) {
      throw new IllegalStateException("The documents of space " + space.getId() + " could not be read", e);
    } finally {
      sessionProvider.close();
    }
  }

  @Override
  public List<SharedOutsideDocument> getOutsideAccess(Space space, Predicate<String> isMember, Set<String> everyoneIgnored) {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = getSystemSession(sessionProvider);
      String driveRootPath = getDriveRootPath(space);
      SpaceAccessClassifier classifier = newClassifier(session, space, isMember);

      Map<String, Node> linkedDocuments = getDocumentsHoldingEveryone(session, space, everyoneIgnored);
      List<SharedOutsideDocument> documents = new ArrayList<>();
      addSharedOutsideDocuments(session,
                                String.format(ACCESS_LISTS_QUERY, driveRootPath),
                                space,
                                false,
                                classifier,
                                everyoneIgnored,
                                linkedDocuments,
                                documents);
      Node trashHome = trashStorage.getTrashHomeNode();
      if (trashHome != null) {
        addSharedOutsideDocuments(session,
                                  String.format(TRASH_ACCESS_QUERY, trashHome.getPath()),
                                  space,
                                  true,
                                  classifier,
                                  everyoneIgnored,
                                  linkedDocuments,
                                  documents);
      }
      addSharedOutsideDocuments(session,
                                String.format(ACCESS_LISTS_QUERY, QUARANTINE_ROOT),
                                space,
                                true,
                                classifier,
                                everyoneIgnored,
                                linkedDocuments,
                                documents);
      return documents;
    } catch (RepositoryException e) {
      throw new IllegalStateException("The documents shared outside space " + space.getId() + " could not be read", e);
    } finally {
      sessionProvider.close();
    }
  }

  @Override
  public ExposedDocument prepareLinkRemoval(Space space, String documentId, boolean removeEveryone) {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = getSystemSession(sessionProvider);
      Node node = getNode(session, documentId);
      if (node == null || !belongsToSpace(node, space)) {
        return null;
      }
      // With no everyone entry of its own, it inherits everyone's access from
      // a folder that keeps it, and so do the items deleted from below it
      if (removeEveryone && removeEveryoneAccess(node)) {
        removeEveryoneFromEntriesKeptBelow(session, space, node);
      }
      return toExposedDocument(node, documentId);
    } catch (RepositoryException e) {
      throw new IllegalStateException("The public link of document " + documentId + " could not be prepared for its removal", e);
    } finally {
      sessionProvider.close();
    }
  }

  @Override
  public SharedOutsideDocument revokeOutsideAccess(Space space, String documentId, Predicate<String> isMember) {
    SessionProvider sessionProvider = SessionProvider.createSystemProvider();
    try {
      Session session = getSystemSession(sessionProvider);
      Node node = getNode(session, documentId);
      if (node == null || node.isNodeType(NodeTypeConstants.EXO_SYMLINK) || !belongsToSpace(node, space)) {
        return null;
      }
      boolean inTrash = trashStorage.isInTrash(node);
      // the list selects the drive, the trash and the quarantine: a node of the
      // space's group out of them is no document of its drive
      if (!inTrash && !isQuarantined(node) && !node.getPath().startsWith(getDriveRootPath(space) + "/")) {
        return null;
      }
      Predicate<String> isOutside = getOutsideTest(space, node, newClassifier(session, space, isMember));
      Set<String> removed = new TreeSet<>();
      try {
        removed.addAll(removeOutsideEntries(session, space, node, isOutside));
        if (inTrash) {
          removed.addAll(dropOutsideAccessKeptForRestore(session, space, node, isOutside));
        }
        if (!removed.isEmpty()) {
          node.save();
        }
      } finally {
        unindexIfQuarantined(node, documentId);
      }
      return new SharedOutsideDocument(toExposedDocument(node, documentId), List.copyOf(removed), inTrash || isQuarantined(node));
    } catch (RepositoryException e) {
      throw new IllegalStateException("The access outside space " + space.getId() + " of document " + documentId
          + " could not be removed", e);
    } finally {
      sessionProvider.close();
    }
  }

  /**
   * Queues the unindex of a quarantined document once its access list was
   * written, or its write failed. A change of a node's access list out of the trash queues
   * the reindex of its file (ecms FileIndexerAction) as it is written, before
   * the save, and the quarantine is out of the trash, while a quarantined
   * file is kept out of the index. Queued after that reindex, the unindex is
   * the one that stands: an indexing batch runs its deletes first and drops
   * its updates of the same file. A document the index does not hold loses
   * nothing by it. An unindex that could not be queued is logged, and
   * the outcome of the write stands.
   */
  private void unindexIfQuarantined(Node node, String documentId) {
    try {
      if (isQuarantined(node)) {
        indexingService.unindex(CreatorAccessUpgradeService.FILE_INDEXING_TYPE, ((ExtendedNode) node).getIdentifier());
      }
    } catch (RepositoryException | RuntimeException e) {
      LOG.warn("The unindex of document {} could not be queued after a change of its access: if it is quarantined, the index may serve it",
               documentId,
               e);
    }
  }

  protected DocumentSpaceGuard getDocumentSpaceGuard() {
    return DocumentSpaceGuard.getInstance();
  }

  protected Session getSystemSession(SessionProvider sessionProvider) throws RepositoryException {
    ManageableRepository repository = repositoryService.getCurrentRepository();
    return sessionProvider.getSession(repository.getConfiguration().getDefaultWorkspaceName(), repository);
  }

  /**
   * @param space the space whose documents are listed
   * @param checkSpace whether a listed node is kept only when it resolves to
   *          the space: the trash and the quarantine hold every space's
   *          documents
   * @param everyoneIgnored the documents whose own everyone entry is not
   *          counted
   * @param linkedDocuments those of them that hold the everyone entry on their
   *          own list or keep it for their restore, by the path each one is
   *          stored at: the everyone entry a document of the trash inherited
   *          from one of them is not counted (D-29), when no folder between
   *          the two carries a list of its own
   */
  private void addSharedOutsideDocuments(Session session,
                                         String statement,
                                         Space space,
                                         boolean checkSpace,
                                         SpaceAccessClassifier classifier,
                                         Set<String> everyoneIgnored,
                                         Map<String, Node> linkedDocuments,
                                         List<SharedOutsideDocument> documents) throws RepositoryException {
    Query query = session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL);
    NodeIterator nodes = query.execute().getNodes();
    Map<String, Map<String, List<String>>> itemsDeletedBelow = new HashMap<>();
    while (nodes.hasNext()) {
      Node node = nodes.nextNode();
      if (node.isNodeType(NodeTypeConstants.EXO_SYMLINK)
          || (checkSpace && !belongsToSpace(node, space))) {
        continue;
      }
      Map<String, List<String>> accessList = getDocumentSpaceGuard().getAccessList(node);
      Collection<String> identities = new HashSet<>(accessList == null ? Set.of() : accessList.keySet());
      if (trashStorage.isInTrash(node)) {
        identities.addAll(getAccessKeptForRestore(node));
      }
      String documentId = ((ExtendedNode) node).getIdentifier();
      if (everyoneIgnored.contains(documentId)) {
        identities = identities.stream().filter(identity -> !IdentityConstants.ANY.equals(identity)).toList();
      }
      if (trashStorage.isInTrash(node)) {
        // What it inherited is its own list once restored to its drive's root
        Set<String> inherited = getEntriesKeptForRestore(node).keySet();
        if (inherited.contains(IdentityConstants.ANY)
            && inheritsFromAny(session, getRestoreFolder(node), linkedDocuments, itemsDeletedBelow)) {
          inherited.remove(IdentityConstants.ANY);
        }
        identities = new HashSet<>(identities);
        identities.addAll(inherited);
      }
      Predicate<String> isOutside = getOutsideTest(space, node, classifier);
      List<String> outsideIdentities = identities.stream().filter(isOutside).distinct().sorted().toList();
      if (!outsideIdentities.isEmpty()) {
        // only the trash and the quarantine are listed for one space among others
        documents.add(new SharedOutsideDocument(toExposedDocument(node, documentId), outsideIdentities, checkSpace));
      }
    }
  }

  /**
   * @return what places an entry inside or outside the space: the space's own
   *         group, its members as isMember tells them, and the identities of
   *         the access list of its drive root
   */
  private SpaceAccessClassifier newClassifier(Session session, Space space, Predicate<String> isMember) throws RepositoryException {
    String driveRootPath = getDriveRootPath(space);
    Set<String> driveRootIdentities = new HashSet<>();
    if (session.itemExists(driveRootPath)) {
      Map<String, List<String>> driveRootAccessList = getDocumentSpaceGuard().getAccessList((Node) session.getItem(driveRootPath));
      if (driveRootAccessList != null) {
        driveRootIdentities.addAll(driveRootAccessList.keySet());
      }
    }
    return new SpaceAccessClassifier(space.getGroupId(), isMember, driveRootIdentities);
  }

  /**
   * @return tells whether an identity reaches outside the space on a node: as
   *         the classifier places it, but for the processes administrators on
   *         a folder the processes application created and what it holds, or
   *         held for a node of the trash or of the quarantine. They open those
   *         files to handle the requests, which is no share.
   */
  private Predicate<String> getOutsideTest(Space space, Node node, SpaceAccessClassifier classifier) {
    return identity -> classifier.isOutside(identity) && !(PROCESSES_ENTRY.equals(identity) && isProcessesFile(space, node));
  }

  /** Whether a node is, or was when it was deleted or quarantined, a folder processes created or lies in one */
  private boolean isProcessesFile(Space space, Node node) {
    try {
      String path = isQuarantined(node) && node.hasProperty(NodeTypeConstants.RESTORE_PATH) ? node.getProperty(NodeTypeConstants.RESTORE_PATH)
                                                                                                 .getString()
                                                                                            : getStoredPath(node);
      String driveRootPath = getDriveRootPath(space);
      return path != null && path.startsWith(driveRootPath + "/")
          && PROCESSES_FOLDER.matcher(path.substring(driveRootPath.length())).matches();
    } catch (RepositoryException e) {
      throw new IllegalStateException("The place of a document of space " + space.getId() + " could not be read", e);
    }
  }

  /** Whether one of the identities is of the space: the platform's own groups name nobody of it */
  private static boolean namesSomeoneInside(Collection<String> identities, Predicate<String> isOutside) {
    return identities.stream().anyMatch(identity -> !PLATFORM_ENTRIES.contains(identity) && !isOutside.test(identity));
  }

  /**
   * Takes the entries of the identities outside the space off the node's own
   * access list, through its permission API: every entry of such an identity
   * at once. A list left with nobody of the space, the platform's own groups
   * alone or no entry, would let no member read the node: the node then also
   * takes the entries {@link #getInsideEntries} gives, and keeps those left.
   * A node that carries no list of its own is left unwritten.
   *
   * @return the identities taken off, left unsaved
   */
  private List<String> removeOutsideEntries(Session session,
                                            Space space,
                                            Node node,
                                            Predicate<String> isOutside) throws RepositoryException {
    Map<String, List<String>> accessList = getDocumentSpaceGuard().getAccessList(node);
    if (accessList == null) {
      return List.of();
    }
    List<String> outsideIdentities = accessList.keySet().stream().filter(isOutside).toList();
    if (outsideIdentities.isEmpty()) {
      return outsideIdentities;
    }
    Map<String, String[]> insideEntries = new LinkedHashMap<>();
    if (!namesSomeoneInside(accessList.keySet(), isOutside)) {
      insideEntries.putAll(getInsideEntries(session, space, node, isOutside));
    }
    if (insideEntries.isEmpty()) {
      for (String identity : outsideIdentities) {
        ((ExtendedNode) node).removePermission(identity);
      }
    } else {
      accessList.forEach((identity, permissions) -> {
        if (!isOutside.test(identity)) {
          insideEntries.put(identity, permissions.toArray(new String[0]));
        }
      });
      // a list set replaces the node's own: its outside entries leave with it
      ((ExtendedNode) node).setPermissions(insideEntries);
    }
    return outsideIdentities;
  }

  /**
   * @return the entries a node takes when its list names nobody of the space:
   *         those of the list in effect on its folder that are inside the
   *         space or, when that folder names nobody of the space or is gone,
   *         those of the list of the space's drive root. The folder of a node
   *         of the trash or of the quarantine is the one it goes back to. No
   *         entry outside the space is among them.
   */
  private Map<String, String[]> getInsideEntries(Session session,
                                                 Space space,
                                                 Node node,
                                                 Predicate<String> isOutside) throws RepositoryException {
    Node folder = getFolder(session, node);
    Map<String, String[]> entries = folder == null ? Map.of()
                                                   : withoutOutsideEntries(JCRDocumentsUtil.toPermissions((ExtendedNode) folder), isOutside);
    String driveRootPath = getDriveRootPath(space);
    if (!namesSomeoneInside(entries.keySet(), isOutside) && session.itemExists(driveRootPath)) {
      entries = withoutOutsideEntries(JCRDocumentsUtil.toPermissions((ExtendedNode) session.getItem(driveRootPath)), isOutside);
    }
    return entries;
  }

  /**
   * @return the folder a node lies in or, for a node of the trash or of the
   *         quarantine, the folder it goes back to: for a node deleted with a
   *         folder above it, which goes back with it, the nearest of those
   *         folders that carries a list of its own, and when none does, or for
   *         a node deleted itself, the folder the deleted item is restored to.
   *         Null when that folder no longer exists or the node leads to no
   *         deleted item.
   */
  private Node getFolder(Session session, Node node) throws RepositoryException {
    if (isQuarantined(node)) {
      String restoreFolder = getRestoreFolder(node);
      return restoreFolder == null ? null : getNodeAt(session, restoreFolder);
    }
    if (!trashStorage.isInTrash(node)) {
      return node.getParent();
    }
    Node item = node;
    while (!isTrashItem(item)) {
      item = item.getParent();
      if (!trashStorage.isInTrash(item)) {
        return null;
      }
      if (item.isNodeType(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
        return item;
      }
    }
    String restoreFolder = getRestoreFolder(item);
    return restoreFolder == null ? null : getNodeAt(session, restoreFolder);
  }

  /** Whether a node of the trash is what was deleted, and not a node deleted with a folder above it */
  private static boolean isTrashItem(Node node) throws RepositoryException {
    return node.isNodeType(NodeTypeConstants.EXO_RESTORE_LOCATION) && !node.isNodeType(NodeTypeConstants.EXO_RECYCLE_BIN_FOLDER)
        && node.hasProperty(NodeTypeConstants.RESTORE_PATH);
  }

  private static Map<String, String[]> withoutOutsideEntries(Map<String, String[]> entries, Predicate<String> isOutside) {
    Map<String, String[]> insideEntries = new LinkedHashMap<>();
    entries.forEach((identity, permissions) -> {
      if (!isOutside.test(identity)) {
        insideEntries.put(identity, permissions);
      }
    });
    return insideEntries;
  }

  /**
   * Takes off a node of the trash what its restore would give back to an
   * identity outside the space: the readers and the spaces it keeps, and the
   * entries it inherited, which it takes as its own list when restored to the
   * root of its drive.
   *
   * @return the identities dropped, a kept space as the entry of all its
   *         members, left unsaved
   */
  private List<String> dropOutsideAccessKeptForRestore(Session session,
                                                       Space space,
                                                       Node node,
                                                       Predicate<String> isOutside) throws RepositoryException {
    List<String> dropped = new ArrayList<>();
    if (node.isNodeType(TrashService.EXO_RESTORE_ACCESS)) {
      for (String reader : readValues(node, TrashService.RESTORE_READERS)) {
        if (isOutside.test(reader)) {
          trashService.dropReadAccess(node, reader);
          dropped.add(reader);
        }
      }
      for (String groupId : readValues(node, TrashService.RESTORE_SPACES)) {
        String identity = "*:" + groupId;
        if (isOutside.test(identity)) {
          trashService.dropSpaceShare(node, groupId);
          dropped.add(identity);
        }
      }
    }
    List<String> entries = readValues(node, NodeTypeConstants.RECYCLE_BIN_PERMISSIONS);
    List<String> kept = new ArrayList<>();
    for (String entry : entries) {
      String identity = getEntryIdentity(entry);
      if (identity != null && isOutside.test(identity)) {
        dropped.add(identity);
      } else {
        kept.add(entry);
      }
    }
    if (kept.size() < entries.size()) {
      List<String> keptIdentities = kept.stream().map(entry -> getEntryIdentity(entry)).filter(Objects::nonNull).toList();
      if (!namesSomeoneInside(keptIdentities, isOutside)) {
        // restored to the root of its drive, it would take a list naming nobody of the space
        getInsideEntries(session, space, node, isOutside).forEach((identity, permissions) -> {
          if (!keptIdentities.contains(identity)) {
            Arrays.stream(permissions).forEach(permission -> kept.add(identity + " " + permission));
          }
        });
      }
      checkOut(node);
      node.setProperty(NodeTypeConstants.RECYCLE_BIN_PERMISSIONS, kept.toArray(new String[0]));
    }
    return dropped;
  }

  /** A checked-in node takes no change: it is checked out first, at once. */
  private static void checkOut(Node node) throws RepositoryException {
    if (!node.isCheckedOut()) {
      node.checkout();
    }
  }

  private static boolean isQuarantined(Node node) throws RepositoryException {
    return node.getPath().startsWith(QUARANTINE_ROOT + "/");
  }

  /**
   * Takes the everyone entry off the entries the items of the trash taken from
   * below a document keep for a restore to the root of their drive, when they
   * inherited it from that document, which has just lost its own (D-29): a
   * document that inherits everyone from a folder keeps it through that
   * folder, so an item is left as it is when a folder between the document
   * and the folder it was deleted from, that folder included, carries a list
   * of its own. Each item is written in a save of its own.
   *
   * @param linked a document whose own everyone entry, or the one it keeps for
   *          its restore, has just been taken off
   */
  private void removeEveryoneFromEntriesKeptBelow(Session session, Space space, Node linked) throws RepositoryException {
    Node trashHome = trashStorage.getTrashHomeNode();
    String storedPath = getStoredPath(linked);
    if (trashHome == null || storedPath == null) {
      return;
    }
    List<Node> items = getItemsDeletedBelow(session, trashHome.getPath(), storedPath);
    Map<String, List<String>> itemsByRestorePath = getItemPathsByRestorePath(trashHome.getPath(), items);
    for (Node item : items) {
      String restoreFolder = getRestoreFolder(item);
      if (!item.hasProperty(NodeTypeConstants.RECYCLE_BIN_PERMISSIONS) || !isBelowAny(restoreFolder, Set.of(storedPath))
          || !belongsToSpace(item, space)) {
        continue;
      }
      List<String> entries = readValues(item, NodeTypeConstants.RECYCLE_BIN_PERMISSIONS);
      List<String> kept = entries.stream().filter(entry -> !IdentityConstants.ANY.equals(getEntryIdentity(entry))).toList();
      if (kept.size() < entries.size() && inheritsFrom(session, linked, storedPath, restoreFolder, itemsByRestorePath)) {
        item.setProperty(NodeTypeConstants.RECYCLE_BIN_PERMISSIONS, kept.toArray(new String[0]));
        item.save();
      }
    }
  }

  /**
   * Whether an item of the trash deleted from a folder inherited its entries
   * from one of the documents given, stored at or above that folder: there is
   * one with no folder between the two that carries a list of its own.
   *
   * @param itemsDeletedBelow the items of the trash deleted from below each
   *          document, by the path they are restored to, read once for each
   *          document
   */
  private boolean inheritsFromAny(Session session,
                                  String restoreFolder,
                                  Map<String, Node> linkedDocuments,
                                  Map<String, Map<String, List<String>>> itemsDeletedBelow) throws RepositoryException {
    String trashHomePath = trashStorage.getTrashHomePath();
    for (Map.Entry<String, Node> linked : linkedDocuments.entrySet()) {
      String linkedPath = linked.getKey();
      if (!isBelowAny(restoreFolder, Set.of(linkedPath))) {
        continue;
      }
      Map<String, List<String>> itemsByRestorePath = itemsDeletedBelow.get(linkedPath);
      if (itemsByRestorePath == null) {
        itemsByRestorePath = trashHomePath == null ? Map.of()
                                                   : getItemPathsByRestorePath(trashHomePath,
                                                                               getItemsDeletedBelow(session, trashHomePath, linkedPath));
        itemsDeletedBelow.put(linkedPath, itemsByRestorePath);
      }
      if (inheritsFrom(session, linked.getValue(), linkedPath, restoreFolder, itemsByRestorePath)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether what an item of the trash inherited when it was deleted from a
   * folder at or below a document came from that document: no folder strictly
   * between the document's stored path and the item's folder, the item's
   * folder included, carries a list of its own, from which the item would
   * have inherited instead. A folder found nowhere, removed for good, is no
   * list of its own.
   *
   * @param linked the document
   * @param linkedPath the path the document is stored at
   * @param restoreFolder the folder the item was deleted from
   * @param itemsByRestorePath the items of the trash deleted from below the
   *          document, by the path they are restored to
   */
  private boolean inheritsFrom(Session session,
                               Node linked,
                               String linkedPath,
                               String restoreFolder,
                               Map<String, List<String>> itemsByRestorePath) throws RepositoryException {
    for (String folderPath = restoreFolder; folderPath.startsWith(linkedPath + "/"); folderPath = getParentPath(folderPath)) {
      Node folder = findFolder(session, linked, linkedPath, folderPath, itemsByRestorePath);
      if (folder != null && folder.isNodeType(NodeTypeConstants.EXO_PRIVILEGEABLE)) {
        return false;
      }
    }
    return true;
  }

  /**
   * A folder by the path it is stored at below a document: live at that path
   * in the workspace; else in the trash, below the document when it was
   * deleted with it, or as an item deleted from below the document, or below
   * one, that is restored to that path or to one of its folders below the
   * document.
   *
   * @return the folder, null when it is found nowhere
   */
  private static Node findFolder(Session session,
                                 Node linked,
                                 String linkedPath,
                                 String folderPath,
                                 Map<String, List<String>> itemsByRestorePath) throws RepositoryException {
    Node folder = getNodeAt(session, folderPath);
    if (folder == null && !linked.getPath().equals(linkedPath)) {
      folder = getNodeAt(session, linked.getPath() + folderPath.substring(linkedPath.length()));
    }
    for (String restorePath = folderPath;
         folder == null && restorePath.startsWith(linkedPath + "/");
         restorePath = getParentPath(restorePath)) {
      for (String itemPath : itemsByRestorePath.getOrDefault(restorePath, List.of())) {
        folder = getNodeAt(session, itemPath + folderPath.substring(restorePath.length()));
        if (folder != null) {
          break;
        }
      }
    }
    return folder;
  }

  /**
   * The nodes of the trash whose restore path lies below a path. The statement
   * only narrows them: a pattern reads the characters of the path its own way,
   * so each one is compared with it again where it is read.
   */
  private static List<Node> getItemsDeletedBelow(Session session, String trashHomePath, String storedPath) throws RepositoryException {
    String statement = TrashStorageImpl.getRestorePathStatement(trashHomePath, storedPath + "/");
    NodeIterator nodes = session.getWorkspace().getQueryManager().createQuery(statement, Query.SQL).execute().getNodes();
    List<Node> items = new ArrayList<>();
    while (nodes.hasNext()) {
      items.add(nodes.nextNode());
    }
    return items;
  }

  /**
   * @return the paths of the items of the trash among nodes, by the path each
   *         one is restored to: what restores a folder or holds it. A bin
   *         folder, and a node out of the trash home, are no item.
   */
  private static Map<String, List<String>> getItemPathsByRestorePath(String trashHomePath, List<Node> nodes) throws RepositoryException {
    Map<String, List<String>> items = new HashMap<>();
    for (Node node : nodes) {
      if (node.getPath().startsWith(trashHomePath + "/") && node.isNodeType(NodeTypeConstants.EXO_RESTORE_LOCATION)
          && !node.isNodeType(NodeTypeConstants.EXO_RECYCLE_BIN_FOLDER) && node.hasProperty(NodeTypeConstants.RESTORE_PATH)) {
        items.computeIfAbsent(node.getProperty(NodeTypeConstants.RESTORE_PATH).getString(), path -> new ArrayList<>())
             .add(node.getPath());
      }
    }
    return items;
  }

  /** The node at a path, null when there is none */
  private static Node getNodeAt(Session session, String path) throws RepositoryException {
    return session.itemExists(path) && session.getItem(path) instanceof Node node ? node : null;
  }

  private static String getParentPath(String path) {
    return path.substring(0, path.lastIndexOf('/'));
  }

  /**
   * @return the entries a node of the trash keeps for a restore to the root of
   *         its drive, by identity
   */
  private static Map<String, List<String>> getEntriesKeptForRestore(Node node) throws RepositoryException {
    Map<String, List<String>> entries = new LinkedHashMap<>();
    for (String entry : readValues(node, NodeTypeConstants.RECYCLE_BIN_PERMISSIONS)) {
      String identity = getEntryIdentity(entry);
      if (identity != null) {
        entries.computeIfAbsent(identity, key -> new ArrayList<>()).add(entry.substring(identity.length() + 1));
      }
    }
    return entries;
  }

  /** The identity of an entry the trash keeps, written "identity permission". */
  private static String getEntryIdentity(String entry) {
    int separator = entry.lastIndexOf(' ');
    return separator > 0 ? entry.substring(0, separator) : null;
  }

  /** The folder a node of the trash was deleted from, null when it records none. */
  private static String getRestoreFolder(Node node) throws RepositoryException {
    if (!node.hasProperty(NodeTypeConstants.RESTORE_PATH)) {
      return null;
    }
    String restorePath = node.getProperty(NodeTypeConstants.RESTORE_PATH).getString();
    int slash = restorePath.lastIndexOf('/');
    return slash <= 0 ? null : restorePath.substring(0, slash);
  }

  private static boolean isBelowAny(String path, Set<String> roots) {
    return path != null && roots.stream().anyMatch(root -> path.equals(root) || path.startsWith(root + "/"));
  }

  /**
   * @return the documents of the space, among those that still exist, from
   *         which the removal of their public link takes an everyone entry:
   *         on their own list or kept for their restore. By the path each one
   *         is stored at; one of the trash that leads to none is left out.
   */
  private Map<String, Node> getDocumentsHoldingEveryone(Session session, Space space, Set<String> documentIds) throws RepositoryException {
    Map<String, Node> documents = new HashMap<>();
    for (String documentId : documentIds) {
      Node node = getNode(session, documentId);
      if (node != null && belongsToSpace(node, space) && (listsEveryone(node) || keepsEveryone(node))) {
        String storedPath = getStoredPath(node);
        if (storedPath != null) {
          documents.put(storedPath, node);
        }
      }
    }
    return documents;
  }

  /**
   * The path a document is stored at: its own, or, in the trash, the path the
   * item it was deleted with is restored to followed by its own path below
   * that item. Null for a node of the trash that leads to none.
   */
  private String getStoredPath(Node node) throws RepositoryException {
    String path = node.getPath();
    if (!trashStorage.isInTrash(node)) {
      return path;
    }
    String trashHome = trashStorage.getTrashHomePath();
    Session session = node.getSession();
    String storedPath = null;
    for (String itemPath = path; itemPath.startsWith(trashHome + "/"); itemPath = itemPath.substring(0, itemPath.lastIndexOf('/'))) {
      Node item = (Node) session.getItem(itemPath);
      if (item.isNodeType(NodeTypeConstants.EXO_RESTORE_LOCATION) && !item.isNodeType(NodeTypeConstants.EXO_RECYCLE_BIN_FOLDER)
          && item.hasProperty(NodeTypeConstants.RESTORE_PATH)) {
        storedPath = item.getProperty(NodeTypeConstants.RESTORE_PATH).getString() + path.substring(itemPath.length());
      }
    }
    return storedPath;
  }

  /**
   * @return the identities a node of the trash gives read access to once it is
   *         restored: the readers it keeps, and the members of the spaces it
   *         keeps a share with
   */
  private static Set<String> getAccessKeptForRestore(Node node) throws RepositoryException {
    if (!node.isNodeType(TrashService.EXO_RESTORE_ACCESS)) {
      return Collections.emptySet();
    }
    Set<String> identities = new HashSet<>(readValues(node, TrashService.RESTORE_READERS));
    readValues(node, TrashService.RESTORE_SPACES).forEach(groupId -> identities.add("*:" + groupId));
    return identities;
  }

  private static List<String> readValues(Node node, String property) throws RepositoryException {
    List<String> values = new ArrayList<>();
    if (node.hasProperty(property)) {
      for (Value value : node.getProperty(property).getValues()) {
        values.add(value.getString());
      }
    }
    return values;
  }

  /**
   * Takes the everyone access off the node's own access list, through its
   * permission API, and off the access it keeps for its restore, which the
   * restore would give back; a node with neither is left unwritten: what
   * everyone reads of it, it inherits from a folder, which keeps it.
   *
   * @return whether an everyone entry was taken off
   */
  private boolean removeEveryoneAccess(Node node) throws RepositoryException {
    boolean listed = listsEveryone(node);
    boolean kept = keepsEveryone(node);
    if (!listed && !kept) {
      return false;
    }
    try {
      checkOut(node);
      if (listed) {
        ((ExtendedNode) node).removePermission(IdentityConstants.ANY);
      }
      if (kept) {
        trashService.dropReadAccess(node, IdentityConstants.ANY);
      }
      node.save();
    } finally {
      unindexIfQuarantined(node, ((ExtendedNode) node).getIdentifier());
    }
    return true;
  }

  /** Whether the node's own access list holds the everyone entry */
  private boolean listsEveryone(Node node) throws RepositoryException {
    Map<String, List<String>> accessList = getDocumentSpaceGuard().getAccessList(node);
    return accessList != null && accessList.containsKey(IdentityConstants.ANY);
  }

  /** Whether the node keeps the everyone access for its restore */
  private static boolean keepsEveryone(Node node) throws RepositoryException {
    return node.isNodeType(TrashService.EXO_RESTORE_ACCESS)
        && readValues(node, TrashService.RESTORE_READERS).contains(IdentityConstants.ANY);
  }

  /**
   * A node that exists but points to an item that no longer does (a
   * shortcut's target, a version's document) is placed by its own stored
   * path: it belongs to the space only when that path lies in the space's
   * drive. Any other read error is the caller's failure.
   */
  private boolean belongsToSpace(Node node, Space space) throws RepositoryException {
    Space documentSpace;
    try {
      documentSpace = getDocumentSpaceGuard().getDocumentSpace(node);
    } catch (ItemNotFoundException | PathNotFoundException e) {
      boolean inSpaceDrive = node.getPath().startsWith(getDriveRootPath(space) + "/");
      LOG.warn("Node {} points to an item that no longer exists: placed by its own path, {} space {}",
               ((ExtendedNode) node).getIdentifier(),
               inSpaceDrive ? "in" : "not in",
               space.getId());
      return inSpaceDrive;
    }
    return documentSpace != null && StringUtils.equals(documentSpace.getId(), space.getId());
  }

  private String getDriveRootPath(Space space) {
    return JCRDocumentsUtil.getSpaceDriveRootPath(nodeHierarchyCreator, space);
  }

  private ExposedDocument toExposedDocument(Node node, String documentId) throws RepositoryException {
    boolean folder = JCRDocumentsUtil.isFolder(node);
    return new ExposedDocument(documentId,
                               JCRDocumentsUtil.getTitle(node),
                               folder ? null : StringUtils.defaultIfBlank(JCRDocumentsUtil.getMimeType(node), null),
                               folder,
                               getOwner(node));
  }

  private static Node getNode(Session session, String documentId) throws RepositoryException {
    if (StringUtils.isBlank(documentId)) {
      return null;
    }
    try {
      return ((ExtendedSession) session).getNodeByIdentifier(documentId);
    } catch (ItemNotFoundException | PathNotFoundException e) {
      return null;
    }
  }

  private static String getOwner(Node node) throws RepositoryException {
    return node.hasProperty(NodeTypeConstants.EXO_OWNER) ? node.getProperty(NodeTypeConstants.EXO_OWNER).getString() : null;
  }

}
