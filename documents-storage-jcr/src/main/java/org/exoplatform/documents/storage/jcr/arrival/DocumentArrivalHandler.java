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
package org.exoplatform.documents.storage.jcr.arrival;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.PathNotFoundException;
import javax.jcr.RepositoryException;
import javax.jcr.query.Query;

import org.springframework.stereotype.Component;

import org.exoplatform.documents.storage.TrashStorage;
import org.exoplatform.documents.storage.jcr.model.RestoredNode;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecord;
import org.exoplatform.services.cms.documents.security.ArrivalFailureRecorder;
import org.exoplatform.services.cms.documents.security.ArrivalOrigin;
import org.exoplatform.services.cms.documents.security.DocumentArrival;
import org.exoplatform.services.cms.documents.security.DocumentSpaceGuard;
import org.exoplatform.services.cms.documents.security.NodeArrivalOutcome;
import org.exoplatform.services.cms.documents.security.NodeArrivalRequest;
import org.exoplatform.services.cms.documents.security.NodeArrivalStatus;
import org.exoplatform.services.cms.documents.security.NodeArrivalStep;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.space.model.Space;

/**
 * Hands a document that reaches a space's drive from outside it the access the
 * space gives (US14, 55581 #28c), through ecms' {@link DocumentArrival}: a move
 * by any channel, which {@code DocumentMoveListener} reports with the user who
 * made it, each node taking the space's entries only when that user could read
 * it where it came from; and a restore from the trash or the quarantine
 * (D-41), for the user who restored it, a node the space does not keep taking
 * the space's entries only when that user could read it in the trash or the
 * quarantine. A restored node is decided on its list plus the access it keeps
 * for its restore, which the Recycle Bin's restore gives back once this
 * handling is done (EXO-95007), and nothing gives back on a give-back that
 * fails, a space share the share service cannot make, or any other way out
 * of the trash, the trash's own restores included (EXO-97850): such a node is
 * decided on access it does not get. A node a restore names as back in the
 * drive it was deleted from ({@link RestoreToOwnDrive}: for the trash's
 * restores and the quarantine's release, a node whose recorded drive holds
 * its restore path) does not arrive (481581, 481621): it keeps its own list,
 * its creator's entry handled by 480367's rule. The trash and the quarantine lie outside every drive; a rename
 * or a move inside a drive is left alone. A restore from a trash kept in
 * another workspace than the drive's copies the node back, which fires no move:
 * it is not handled here.
 */
@Component
public class DocumentArrivalHandler {

  /** How many times a node whose list changed since it was read is decided again */
  static final int               MAX_ATTEMPTS      = 3;

  private static final String    EXO_PRIVILEGEABLE = "exo:privilegeable";

  private static final Log       LOG               = ExoLogger.getLogger(DocumentArrivalHandler.class);

  private final TrashStorage      trashStorage;

  private final RepositoryService repositoryService;

  public DocumentArrivalHandler(TrashStorage trashStorage, RepositoryService repositoryService) {
    this.trashStorage = trashStorage;
    this.repositoryService = repositoryService;
  }

  /**
   * Handles a node moved from a path to another, once the move has committed:
   * a node that lands in a space's drive from outside it arrives there, or,
   * from the trash or the quarantine, is restored there under D-41. Compared
   * by path segments; nothing is read for a move whose destination lies in no
   * space's drive, or whose source lies in the same drive. Every failure is
   * logged, and recorded for the retry where the node is known: the move
   * itself is never failed.
   *
   * @param workspace the workspace of the move
   * @param sourcePath the node's path before the move
   * @param destinationPath the node's path after the move
   * @param mover the user who made the move, the restore included, whose
   *          reading of each node at its source decides whether it takes the
   *          space's entries; null for no identified user, every node carrying
   *          its own list then keeping it without its owner's entries, logged,
   *          but for a restored node the space keeps
   */
  public void handleMove(String workspace, String sourcePath, String destinationPath, Identity mover) {
    handleMove(workspace, sourcePath, destinationPath, mover, false);
  }

  /**
   * Handles a node moved from a path to another, as
   * {@link #handleMove(String, String, String, Identity)} does, but for a node
   * a restore brings back from the trash or the quarantine to the drive it was
   * deleted from, which does not arrive (481581, 481621): each node of it that
   * carries its own list keeps it, its creator's entry handled by 480367's
   * rule, whoever restored it.
   *
   * @param workspace the workspace of the move
   * @param sourcePath the node's path before the move
   * @param destinationPath the node's path after the move
   * @param mover the user who made the move, the restore included
   * @param ownDrive true for a node a restore names as back in the drive it was
   *          deleted from ({@link RestoreToOwnDrive}): for the Recycle Bin, an
   *          item of a drive, or any shortcut restored with an item, wherever
   *          its folder now lies; for the trash's restores and the quarantine's
   *          release, a node whose recorded drive holds its restore path
   */
  public void handleMove(String workspace, String sourcePath, String destinationPath, Identity mover, boolean ownDrive) {
    String drive = getDocumentSpaceGuard().getDriveRootOf(destinationPath);
    if (drive == null || isAtOrBelow(sourcePath, drive)) {
      return;
    }
    if (isAtOrBelow(sourcePath, trashStorage.getTrashHomePath()) || isAtOrBelow(sourcePath, TrashStorage.QUARANTINE_ROOT)) {
      restore(workspace, sourcePath, destinationPath, drive, mover, ownDrive);
    } else {
      arrive(workspace, sourcePath, destinationPath, drive, mover);
    }
  }

  /**
   * Runs the arrival on a node moved into a space's drive, for its mover, from
   * its source path. The arrival records its own failures; a node whose space
   * cannot be resolved is recorded here, with the same origin.
   */
  private void arrive(String workspace, String sourcePath, String destinationPath, String drive, Identity mover) {
    ArrivalOrigin origin = ArrivalOrigin.of(mover, workspace, sourcePath);
    String nodeId = null;
    String folderId = null;
    Space space;
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedSession session = (ExtendedSession) systemProvider.getSession(workspace, repositoryService.getCurrentRepository());
      Node node = (Node) session.getItem(destinationPath);
      nodeId = ((ExtendedNode) node).getIdentifier();
      Node folder = node.getParent();
      folderId = ((ExtendedNode) folder).getIdentifier();
      space = getDocumentArrival().getArrivalSpace(sourcePath, folder);
    } catch (PathNotFoundException e) {
      LOG.debug("Node moved to {} is gone before its arrival", destinationPath);
      return;
    } catch (Exception e) {
      LOG.error("Node {} moved to {}: whether it arrives in a space could not be read, it keeps its access lists",
                nodeId,
                destinationPath,
                e);
      if (nodeId != null) {
        getArrivalFailureRecorder().record(ArrivalFailureRecord.arrival(nodeId, workspace, drive, folderId, null, origin));
      }
      return;
    } finally {
      systemProvider.close();
    }
    if (space == null) {
      return;
    }
    if (mover == null) {
      LOG.warn("Node {} moved from {} to {} arrives in space {} for no identified user: "
          + "each node carrying its own access list keeps it, without its owner's entries",
               nodeId,
               sourcePath,
               destinationPath,
               space.getSpaceId());
    }
    getDocumentArrival().arrive(workspace, nodeId, space, origin);
  }

  /**
   * Restores a node brought back from the trash or the quarantine into a
   * space's drive, under D-41: the restored node and each node below it that
   * carries its own list, handled top-down, a folder before what it holds, each
   * read again at its turn by its id and decided from its list as read then.
   * A node the space keeps (its list gives the space's managers every right)
   * keeps its list, its creator's entry handled by 480367's rule, source
   * {@code restore}; any other arrives, source {@code arrival}, as a move
   * does: it takes the entries of its nearest ancestor in the restored subtree
   * that the space keeps, as that ancestor's handling left them, or else those
   * of the folder the restore lands in, only when its restorer could read it
   * at its path in the trash or the quarantine; otherwise it keeps its own
   * list without its creator's entries, the administrators' entry alone when
   * nothing else is left. The creator's verdict and that read count the access
   * the node keeps for its restore (the all-users read and the space shares
   * the Recycle Bin kept aside), as part of the list it holds once the
   * Recycle Bin's restore gives that access back, after this handling, but on
   * the paths the class's Javadoc names, where the node is decided on access
   * it does not get. That access is not written
   * here, and the space keeping a node is read on its own list. Its failure
   * records name that restorer and that path, for the retry to decide from.
   * A node is written only while its list is still the
   * one its verdict was decided from, and decided again when it changed. The
   * nodes are selected once, by the Listing's statement scoped to the restored
   * path, or by a walk when it fails; when that fails too, the restored node
   * alone is recorded, with the folder the restore landed in. Two windows
   * remain, as for any arrival: a change committed between a node's read by
   * the helper and its write, and a node moved elsewhere in the drive between
   * the selection and its turn, which is skipped and keeps its creator's
   * entry, unrecorded. A restore named as back to the node's own drive
   * ({@code ownDrive}) is no arrival (481581, 481621): every node keeps its
   * list, its creator's entry handled by 480367's rule, source
   * {@code restore}, whether the space keeps it or not, and takes no folder's
   * entries; its records say so, for the retry to decide the same.
   */
  void restore(String workspace, String sourcePath, String restoredPath, String drive, Identity restorer, boolean ownDrive) {
    ArrivalOrigin origin = ArrivalOrigin.of(restorer, workspace, sourcePath);
    String restoredId = null;
    String landingId = null;
    Space space;
    List<RestoredNode> nodes;
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedSession session = (ExtendedSession) systemProvider.getSession(workspace, repositoryService.getCurrentRepository());
      ExtendedNode restored = (ExtendedNode) session.getItem(restoredPath);
      restoredId = restored.getIdentifier();
      Node landing = restored.getParent();
      landingId = ((ExtendedNode) landing).getIdentifier();
      space = getDocumentSpaceGuard().getDocumentSpace(landing);
      if (space == null) {
        return;
      }
      nodes = selectTopDown(session, restored);
    } catch (PathNotFoundException e) {
      LOG.debug("Node restored to {} is gone before its handling", restoredPath);
      return;
    } catch (Exception e) {
      LOG.error("Node {} restored to {}: its handling could not start, it keeps its access lists", restoredId, restoredPath, e);
      if (restoredId != null) {
        getArrivalFailureRecorder().record(ArrivalFailureRecord.restore(restoredId, workspace, drive, null, landingId, null, origin, ownDrive));
      }
      return;
    } finally {
      systemProvider.close();
    }
    if (restorer == null && !ownDrive) {
      LOG.warn("Node {} restored from {} to {} in space {} for no identified user: "
          + "each node the space does not keep keeps its own access list, without its owner's entries",
               restoredId,
               sourcePath,
               restoredPath,
               space.getSpaceId());
    }
    for (int i = 0; i < nodes.size(); i++) {
      handleRestoredNode(workspace, restoredPath, drive, landingId, space, nodes.subList(0, i), nodes.get(i), origin, ownDrive);
    }
  }

  /**
   * @return the origin of a restored node: its restorer, coming from the
   *         node's own path in the trash or the quarantine
   */
  private static ArrivalOrigin getNodeOrigin(ArrivalOrigin origin, String restoredPath, RestoredNode node) {
    return origin.at(origin.path() + node.getPath().substring(restoredPath.length()));
  }

  private void handleRestoredNode(String workspace,
                                  String restoredPath,
                                  String drive,
                                  String landingId,
                                  Space space,
                                  List<RestoredNode> handledBefore,
                                  RestoredNode node,
                                  ArrivalOrigin origin,
                                  boolean ownDrive) {
    ArrivalOrigin nodeOrigin = getNodeOrigin(origin, restoredPath, node);
    List<RestoredNode> ancestors = handledBefore.stream()
                                                .filter(node::isBelow)
                                                .sorted(Comparator.comparingInt((RestoredNode ancestor) -> ancestor.getPath()
                                                                                                                   .length())
                                                                  .reversed())
                                                .toList();
    String keptAncestorId = ancestors.stream()
                                     .filter(ancestor -> Boolean.TRUE.equals(ancestor.getKept()))
                                     .map(RestoredNode::getId)
                                     .findFirst()
                                     .orElse(null);
    RestoredNode failedParent = ancestors.stream()
                                         .filter(ancestor -> node.isChildOf(ancestor) && ancestor.isReadFailed())
                                         .findFirst()
                                         .orElse(null);
    if (failedParent != null) {
      node.setWaiting(true);
      LOG.warn("Node {} restored in space {} waits on its folder {}, whose read failed: recorded for the retry",
               node.getId(),
               space.getSpaceId(),
               failedParent.getId());
      getArrivalFailureRecorder().record(ArrivalFailureRecord.restore(node.getId(),
                                                                      workspace,
                                                                      drive,
                                                                      null,
                                                                      landingId,
                                                                      keptAncestorId,
                                                                      nodeOrigin,
                                                                      ownDrive));
      return;
    }
    Map<String, List<String>> list;
    try {
      list = readAccessList(workspace, node.getId());
    } catch (ItemNotFoundException e) {
      LOG.debug("Node {} is gone before its turn", node.getId());
      node.setSkipped(true);
      return;
    } catch (Exception e) {
      LOG.error("Node {} restored in space {} could not be read, it is left as it is: recorded for the retry",
                node.getId(),
                space.getSpaceId(),
                e);
      node.setReadFailed(true);
      getArrivalFailureRecorder().record(ArrivalFailureRecord.restore(node.getId(),
                                                                      workspace,
                                                                      drive,
                                                                      null,
                                                                      landingId,
                                                                      keptAncestorId,
                                                                      nodeOrigin,
                                                                      ownDrive));
      return;
    }
    for (int attempt = 1;; attempt++) {
      if (list == null) {
        LOG.debug("Node {} carries no access list of its own and is skipped", node.getId());
        node.setSkipped(true);
        return;
      }
      boolean kept = getDocumentArrival().isKeptBySpace(list, space);
      node.setKept(kept);
      // Kept by its space, or its restore named as back to its own drive, a node takes no folder's entries: it
      // waits on no kept ancestor and no ancestor of unknown verdict, only a direct child of a node whose read
      // failed waiting above
      RestoredNode dependency = kept || ownDrive ? null : getDependency(ancestors);
      NodeArrivalStep step;
      if (kept || ownDrive) {
        step = NodeArrivalStep.memberKeep();
      } else if (dependency != null) {
        step = NodeArrivalStep.removal();
      } else {
        step = NodeArrivalStep.arrival(getMergedFolderId(ancestors, landingId), nodeOrigin);
      }
      NodeArrivalOutcome outcome = handleNode(workspace, restoredPath, space, node, step, kept || ownDrive, list);
      if (outcome.status() == NodeArrivalStatus.CHANGED && attempt < MAX_ATTEMPTS) {
        list = outcome.listRead();
        continue;
      }
      conclude(workspace,
               restoredPath,
               drive,
               landingId,
               space,
               node,
               kept,
               dependency,
               keptAncestorId,
               list,
               outcome,
               nodeOrigin,
               ownDrive);
      return;
    }
  }

  private void conclude(String workspace,
                        String restoredPath,
                        String drive,
                        String landingId,
                        Space space,
                        RestoredNode node,
                        boolean kept,
                        RestoredNode dependency,
                        String keptAncestorId,
                        Map<String, List<String>> list,
                        NodeArrivalOutcome outcome,
                        ArrivalOrigin origin,
                        boolean ownDrive) {
    switch (outcome.status()) {
    case WRITTEN, UNCHANGED:
      node.setHandled(true);
      if (dependency != null) {
        LOG.warn("Node {} restored in space {}: its creator's entry is handled, the entries it takes wait on node {}: recorded for the retry",
                 node.getId(),
                 space.getSpaceId(),
                 dependency.getId());
        getArrivalFailureRecorder().record(ArrivalFailureRecord.restore(node.getId(),
                                                                        workspace,
                                                                        drive,
                                                                        list,
                                                                        landingId,
                                                                        keptAncestorId,
                                                                        origin,
                                                                        ownDrive));
      }
      break;
    case GONE, MOVED_OUT, NO_LIST:
      node.setSkipped(true);
      break;
    case FOLDER_OUTSIDE:
      // the folder whose entries it takes is gone or left the drive: the creator's entry goes now, the merge waits
      handleNode(workspace, restoredPath, space, node, NodeArrivalStep.removal(), kept, list);
      LOG.warn("Node {} restored in space {}: the folder whose entries it takes left the drive: recorded for the retry",
               node.getId(),
               space.getSpaceId());
      getArrivalFailureRecorder().record(ArrivalFailureRecord.restore(node.getId(),
                                                                      workspace,
                                                                      drive,
                                                                      list,
                                                                      landingId,
                                                                      keptAncestorId,
                                                                      origin,
                                                                      ownDrive));
      break;
    case CHANGED:
      LOG.error("Node {} restored in space {}: its access list kept changing during its handling, it is left as it is: recorded for the retry",
                node.getId(),
                space.getSpaceId());
      getArrivalFailureRecorder().record(ArrivalFailureRecord.restore(node.getId(),
                                                                      workspace,
                                                                      drive,
                                                                      outcome.listRead(),
                                                                      landingId,
                                                                      keptAncestorId,
                                                                      origin,
                                                                      ownDrive));
      break;
    default:
      // FAILED, logged by the helper: a node whose read failed has no verdict, and its children wait
      node.setReadFailed(outcome.listRead() == null);
      getArrivalFailureRecorder().record(ArrivalFailureRecord.restore(node.getId(),
                                                                      workspace,
                                                                      drive,
                                                                      outcome.listRead(),
                                                                      landingId,
                                                                      keptAncestorId,
                                                                      origin,
                                                                      ownDrive));
    }
  }

  /**
   * @param restoreSource true for a node that keeps its list, the space keeping
   *          it or its restore named as back to its own drive, audited as
   *          {@code restore}; false for one that arrives,
   *          audited as {@code arrival}
   */
  private NodeArrivalOutcome handleNode(String workspace,
                                        String restoredPath,
                                        Space space,
                                        RestoredNode node,
                                        NodeArrivalStep step,
                                        boolean restoreSource,
                                        Map<String, List<String>> list) {
    return getDocumentArrival().handleNode(new NodeArrivalRequest(workspace,
                                                                  node.getId(),
                                                                  space,
                                                                  restoredPath,
                                                                  List.of(step),
                                                                  restoreSource ? DocumentArrival.SOURCE_RESTORE
                                                                       : DocumentArrival.SOURCE_ARRIVAL,
                                                                  null,
                                                                  true,
                                                                  list,
                                                                  true));
  }

  /**
   * @return the ancestor an arriving node's merge waits on: the nearest one
   *         the space keeps that was not handled, or one nearer whose verdict
   *         is not known, its read having failed; null when it waits on none
   */
  private static RestoredNode getDependency(List<RestoredNode> ancestors) {
    for (RestoredNode ancestor : ancestors) {
      if (ancestor.isVerdictUnknown()) {
        return ancestor;
      }
      if (Boolean.TRUE.equals(ancestor.getKept())) {
        return ancestor.isHandled() ? null : ancestor;
      }
    }
    return null;
  }

  /**
   * @return the id of the nearest ancestor the space keeps, or else the
   *         landing folder's
   */
  private static String getMergedFolderId(List<RestoredNode> ancestors, String landingId) {
    return ancestors.stream()
                    .filter(ancestor -> Boolean.TRUE.equals(ancestor.getKept()))
                    .map(RestoredNode::getId)
                    .findFirst()
                    .orElse(landingId);
  }

  /**
   * Selects, once, the restored node and the nodes below it that carry their
   * own list, ordered top-down, with the Listing's statement scoped to the
   * restored path, each quote of the path doubled; a node a segment reading as
   * a wildcard adds outside that path is left out. When the statement fails,
   * the subtree is walked.
   */
  List<RestoredNode> selectTopDown(ExtendedSession session, ExtendedNode restored) throws RepositoryException {
    String restoredPath = restored.getPath();
    List<RestoredNode> nodes = new ArrayList<>();
    if (restored.isNodeType(EXO_PRIVILEGEABLE)) {
      nodes.add(new RestoredNode(restored.getIdentifier(), restoredPath));
    }
    List<RestoredNode> below;
    try {
      below = select(session, restoredPath);
    } catch (RepositoryException | RuntimeException e) {
      LOG.warn("The selection below {} failed, its subtree is walked instead", restoredPath, e);
      below = new ArrayList<>();
      walk(restored, below);
    }
    below.stream()
         .filter(node -> node.getPath().startsWith(restoredPath + "/"))
         .sorted(Comparator.comparingLong((RestoredNode node) -> node.getPath().chars().filter(c -> c == '/').count())
                           .thenComparing(RestoredNode::getPath))
         .forEach(nodes::add);
    return nodes;
  }

  List<RestoredNode> select(ExtendedSession session, String restoredPath) throws RepositoryException {
    NodeIterator iterator = session.getWorkspace()
                                   .getQueryManager()
                                   .createQuery(getSelectionStatement(restoredPath), Query.SQL)
                                   .execute()
                                   .getNodes();
    List<RestoredNode> nodes = new ArrayList<>();
    while (iterator.hasNext()) {
      ExtendedNode node = (ExtendedNode) iterator.nextNode();
      nodes.add(new RestoredNode(node.getIdentifier(), node.getPath()));
    }
    return nodes;
  }

  /**
   * @param restoredPath the restored node's path
   * @return the Listing's statement selecting the nodes below it that carry
   *         their own list, each quote of the path doubled
   */
  static String getSelectionStatement(String restoredPath) {
    return "SELECT * FROM nt:base WHERE jcr:path LIKE '" + restoredPath.replace("'", "''") + "/%' AND jcr:mixinTypes = '"
        + EXO_PRIVILEGEABLE + "'";
  }

  private void walk(Node node, List<RestoredNode> nodes) throws RepositoryException {
    NodeIterator children = node.getNodes();
    while (children.hasNext()) {
      ExtendedNode child = (ExtendedNode) children.nextNode();
      if (child.isNodeType(EXO_PRIVILEGEABLE)) {
        nodes.add(new RestoredNode(child.getIdentifier(), child.getPath()));
      }
      walk(child, nodes);
    }
  }

  /**
   * @return the node's own list, read by its id through a fresh system
   *         session, null when it has none
   */
  private Map<String, List<String>> readAccessList(String workspace, String nodeId) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      ExtendedSession session = (ExtendedSession) systemProvider.getSession(workspace, repositoryService.getCurrentRepository());
      return getDocumentSpaceGuard().getAccessList(session.getNodeByIdentifier(nodeId));
    } finally {
      systemProvider.close();
    }
  }

  protected DocumentArrival getDocumentArrival() {
    return DocumentArrival.getInstance();
  }

  protected DocumentSpaceGuard getDocumentSpaceGuard() {
    return DocumentSpaceGuard.getInstance();
  }

  protected ArrivalFailureRecorder getArrivalFailureRecorder() {
    return ArrivalFailureRecorder.getInstance();
  }

  private static boolean isAtOrBelow(String path, String root) {
    return root != null && (path.equals(root) || path.startsWith(root + "/"));
  }

}
