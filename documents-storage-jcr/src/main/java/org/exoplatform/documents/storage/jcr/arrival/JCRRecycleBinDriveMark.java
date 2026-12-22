/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.storage.jcr.arrival;

import java.util.List;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.springframework.stereotype.Service;

import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.services.cms.documents.security.RecycleBinDriveMark;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * The Recycle Bin's drive mark over the repository: the mark is the owner of
 * the drive a node was taken from (exo:recycleBinOwner, on the
 * exo:recycleBinItem mixin), resolved as the Recycle Bin's deletion resolves
 * it ({@link JCRDocumentsUtil#resolveRecycleBinOwner}). A move back is a
 * restore to the node's own drive when that owner is the owner of the drive
 * the destination lies in, the test the Recycle Bin's restore takes: the move
 * is then held for the move listener ({@link RestoreToOwnDrive}). The trash's
 * restores and the quarantine's release move through it (481621). A Spring
 * service, which the Kernel-Spring bridge exports to the portal container
 * under its class: ecms and dlp find it by the contract's type.
 */
@Service
public class JCRRecycleBinDriveMark implements RecycleBinDriveMark {

  private static final Log           LOG = ExoLogger.getLogger(JCRRecycleBinDriveMark.class);

  private final NodeHierarchyCreator nodeHierarchyCreator;

  private final IdentityManager      identityManager;

  private final SpaceService         spaceService;

  public JCRRecycleBinDriveMark(NodeHierarchyCreator nodeHierarchyCreator,
                                IdentityManager identityManager,
                                SpaceService spaceService) {
    this.nodeHierarchyCreator = nodeHierarchyCreator;
    this.identityManager = identityManager;
    this.spaceService = spaceService;
  }

  /**
   * {@inheritDoc} A path whose drive is not resolved, logged with the path,
   * leaves the node with no owner: a mark it already carries loses its owner.
   */
  @Override
  public void mark(Node node, String takenFromPath) throws RepositoryException {
    String ownerId = resolveOwner(takenFromPath);
    if (ownerId == null) {
      LOG.info("No drive resolved for {}: the node taken from it records none and arrives where it is put back", takenFromPath);
      if (node.hasProperty(NodeTypeConstants.RECYCLE_BIN_OWNER)) {
        checkOut(node);
        node.getProperty(NodeTypeConstants.RECYCLE_BIN_OWNER).remove();
      }
      return;
    }
    checkOut(node);
    if (!node.isNodeType(NodeTypeConstants.EXO_RECYCLE_BIN_ITEM)) {
      node.addMixin(NodeTypeConstants.EXO_RECYCLE_BIN_ITEM);
    }
    node.setProperty(NodeTypeConstants.RECYCLE_BIN_OWNER, ownerId);
  }

  @Override
  public void moveBack(Session session, String sourcePath, String restorePath) throws RepositoryException {
    Node node = (Node) session.getItem(sourcePath);
    if (isBackInItsDrive(node, restorePath)) {
      RestoreToOwnDrive.hold(List.of(restorePath));
      try {
        session.getWorkspace().move(sourcePath, restorePath);
      } finally {
        RestoreToOwnDrive.clear();
      }
    } else {
      session.getWorkspace().move(sourcePath, restorePath);
    }
  }

  @Override
  public void unmark(Node node) throws RepositoryException {
    if (node.isNodeType(NodeTypeConstants.EXO_RECYCLE_BIN_ITEM)) {
      checkOut(node);
      node.removeMixin(NodeTypeConstants.EXO_RECYCLE_BIN_ITEM);
    }
  }

  /**
   * @return true when the node records the owner of the drive the path lies
   *         in; false for a node that records none
   */
  boolean isBackInItsDrive(Node node, String restorePath) throws RepositoryException {
    if (!node.hasProperty(NodeTypeConstants.RECYCLE_BIN_OWNER)) {
      return false;
    }
    String ownerId = node.getProperty(NodeTypeConstants.RECYCLE_BIN_OWNER).getString();
    return ownerId.equals(resolveOwner(restorePath));
  }

  private String resolveOwner(String path) throws RepositoryException {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      return JCRDocumentsUtil.resolveRecycleBinOwner(path, nodeHierarchyCreator, identityManager, spaceService, systemProvider);
    } finally {
      systemProvider.close();
    }
  }

  /** A document kept checked in is checked out before its marks change, as the Recycle Bin's restore does. */
  private void checkOut(Node node) throws RepositoryException {
    if (node.isNodeType(NodeTypeConstants.MIX_VERSIONABLE) && !node.isCheckedOut()) {
      node.checkout();
    }
  }

}
