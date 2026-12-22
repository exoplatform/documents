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
package org.exoplatform.documents.dao;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import org.exoplatform.commons.persistence.impl.GenericDAOJPAImpl;
import org.exoplatform.documents.entity.PublicDocumentAccessEntity;

import jakarta.persistence.NoResultException;
import jakarta.persistence.TypedQuery;

public class PublicDocumentAccessDAO extends GenericDAOJPAImpl<PublicDocumentAccessEntity, Long> {

  /**
   * The ids one statement names at most: drivers limit the parameters of a
   * statement, and a listing without a limit holds a whole folder.
   */
  private static final int    MAX_ITEMS_PER_IN_CLAUSE     = 1000;

  private static final String NODE_IDS_WITH_PUBLIC_ACCESS =
                                                          "SELECT DISTINCT c.nodeId FROM PublicDocumentAccess c WHERE c.nodeId IN (:nodeIds)";

  /**
   * Gives the nodes of a set that have a public access link, with one query per
   * slice of {@value #MAX_ITEMS_PER_IN_CLAUSE} distinct ids.
   *
   * @param nodeIds the ids of the nodes to check
   * @return the ids among the given ones that have a link, empty without any
   *         query when no id is given
   */
  public List<String> findNodeIdsWithPublicAccess(Collection<String> nodeIds) {
    if (nodeIds == null || nodeIds.isEmpty()) {
      return Collections.emptyList();
    }
    List<String> distinctIds = nodeIds.stream().distinct().toList();
    List<String> linkedIds = new ArrayList<>();
    for (int start = 0; start < distinctIds.size(); start += MAX_ITEMS_PER_IN_CLAUSE) {
      int end = Math.min(start + MAX_ITEMS_PER_IN_CLAUSE, distinctIds.size());
      linkedIds.addAll(getEntityManager().createQuery(NODE_IDS_WITH_PUBLIC_ACCESS, String.class)
                                         .setParameter("nodeIds", distinctIds.subList(start, end))
                                         .getResultList());
    }
    return linkedIds;
  }

  public PublicDocumentAccessEntity getPublicDocumentAccessByNodeId(String nodeId) {
    TypedQuery<PublicDocumentAccessEntity> query = getEntityManager().createNamedQuery("PublicDocumentAccess.getPublicAccessByNodeId",
                                                                                PublicDocumentAccessEntity.class);
    query.setParameter("nodeId", nodeId);
    try {
      return query.getSingleResult();
    } catch (NoResultException e) {
      return null;
    }
  }
}
