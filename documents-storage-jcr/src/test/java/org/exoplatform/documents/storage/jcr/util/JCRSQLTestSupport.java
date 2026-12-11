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
package org.exoplatform.documents.storage.jcr.util;

import java.util.ArrayList;
import java.util.List;

import javax.jcr.RepositoryException;

import org.exoplatform.services.jcr.impl.core.LocationFactory;
import org.exoplatform.services.jcr.impl.core.NamespaceRegistryImpl;
import org.exoplatform.services.jcr.impl.core.query.DefaultQueryNodeFactory;
import org.exoplatform.services.jcr.impl.core.query.LocationStepQueryNode;
import org.exoplatform.services.jcr.impl.core.query.NAryQueryNode;
import org.exoplatform.services.jcr.impl.core.query.QueryNode;
import org.exoplatform.services.jcr.impl.core.query.QueryRootNode;
import org.exoplatform.services.jcr.impl.core.query.RelationQueryNode;
import org.exoplatform.services.jcr.impl.core.query.sql.JCRSQLQueryBuilder;

/**
 * Reads a statement the way the repository does: through its own JCR SQL
 * parser, without executing it. How the engine evaluates the predicate and
 * which index it uses are not covered by what this reads.
 */
public final class JCRSQLTestSupport {

  /**
   * A folder name with the characters a statement builder must leave as they
   * are or write twice: quotes, a {@code %}, a {@code _}, an accent and spaces
   */
  public static final String RICH_NAME = "Bob's team's 100%_plan café";

  private JCRSQLTestSupport() {
  }

  /**
   * Parses the statement, which the engine refuses when a literal is left
   * open, and returns the path its {@code jcr:path} predicate selects under,
   * one name per segment.
   *
   * @param statement the JCR SQL statement
   * @return the path, a name per segment, as the engine resolved them
   * @throws RepositoryException when the engine refuses the statement
   */
  public static String parsedPath(String statement) throws RepositoryException {
    QueryRootNode root = parse(statement);
    List<String> segments = new ArrayList<>();
    for (LocationStepQueryNode step : root.getLocationNode().getPathSteps()) {
      StringBuilder segment = new StringBuilder(step.getNameTest() == null ? "%" : step.getNameTest().getName());
      if (step.getIndex() > 1) {
        segment.append('[').append(step.getIndex()).append(']');
      }
      segments.add(segment.toString());
    }
    return String.join("/", segments);
  }

  /**
   * Parses the statement, which the engine refuses when a literal is left
   * open, and returns the string literals its predicates compare a property
   * to, as the engine read them.
   *
   * @param statement the JCR SQL statement
   * @return the values, in the order of the predicates
   * @throws RepositoryException when the engine refuses the statement
   */
  public static List<String> parsedStringValues(String statement) throws RepositoryException {
    List<String> values = new ArrayList<>();
    for (LocationStepQueryNode step : parse(statement).getLocationNode().getPathSteps()) {
      collectStringValues(step.getPredicates(), values);
    }
    return values;
  }

  private static QueryRootNode parse(String statement) throws RepositoryException {
    return JCRSQLQueryBuilder.createQuery(statement, new LocationFactory(new NamespaceRegistryImpl()), new DefaultQueryNodeFactory());
  }

  private static void collectStringValues(QueryNode[] nodes, List<String> values) {
    for (QueryNode node : nodes) {
      if (node instanceof RelationQueryNode relation) {
        if (relation.getStringValue() != null) {
          values.add(relation.getStringValue());
        }
      } else if (node instanceof NAryQueryNode operands) {
        collectStringValues(operands.getOperands(), values);
      }
    }
  }

}
