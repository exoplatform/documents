/*
 * Copyright (C) 2026 eXo Platform SAS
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
package org.exoplatform.documents.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * The documents changelog run by Liquibase itself on HSQLDB: every changeset
 * applies to an empty database, the public link's creator column (EXO-91530)
 * applies, rolls back and applies again, and the document id of a public link
 * becomes unique, one row per document being kept, a failed index creation
 * being repaired by the next update (EXO-93191). HSQLDB only: the
 * MySQL, PostgreSQL and Oracle behaviour of these changesets is not checked
 * here.
 */
class DocumentsChangelogTest {

  private static final String CHANGELOG      = "db/changelog/documents-rdbms.db.changelog-master.xml";

  private static final String TABLE          = "DOCUMENTS_PUBLIC_ACCESS";

  private static final String CREATOR_COLUMN = "CREATOR_ID";

  private static final String NODE_ID_INDEX  = "IDX_DOCUMENTS_PUBLIC_ACCESS_01";

  /** The changesets HSQLDB applies before the one of EXO-93191. */
  private static final int    BEFORE_UNIQUE  = 4;

  @Test
  void theCreatorColumnAppliesRollsBackAndReapplies() throws Exception {
    try (Connection connection = DriverManager.getConnection("jdbc:hsqldb:mem:documents" + System.nanoTime(), "sa", "")) {
      Liquibase liquibase = new Liquibase(CHANGELOG,
                                          new ClassLoaderResourceAccessor(),
                                          DatabaseFactory.getInstance()
                                                         .findCorrectDatabaseImplementation(new JdbcConnection(connection)));
      liquibase.update(2, new Contexts(), new LabelExpression());
      liquibase.tag("before-creator");
      assertFalse(columnExists(connection, CREATOR_COLUMN), "the column is not there before its changeset");
      try (Statement statement = connection.createStatement()) {
        statement.executeUpdate("INSERT INTO " + TABLE + " (ID, NODE_ID) VALUES (1, 'legacy-link')");
      }

      liquibase.update("");
      assertTrue(columnExists(connection, CREATOR_COLUMN), "1.0.0-exo-91530-01 adds " + CREATOR_COLUMN);
      assertColumnIsANullableBigint(connection);
      try (Statement statement = connection.createStatement();
           ResultSet legacyLink = statement.executeQuery("SELECT " + CREATOR_COLUMN + " FROM " + TABLE + " WHERE ID = 1")) {
        assertTrue(legacyLink.next(), "an existing link survives the changeset");
        legacyLink.getLong(1);
        assertTrue(legacyLink.wasNull(), "an existing link records no creator");
      }

      liquibase.rollback("before-creator", "");
      assertNull(indexIsUnique(connection, NODE_ID_INDEX), "the rollback drops the index");
      assertFalse(columnExists(connection, CREATOR_COLUMN), "the rollback drops the column");
      assertTrue(columnExists(connection, "NODE_ID"), "and nothing else");

      liquibase.update("");
      assertTrue(columnExists(connection, CREATOR_COLUMN), "the changeset applies again after its rollback");
    }
  }

  @Test
  void theLatestLinkOfEachDocumentIsKeptAndTheDocumentIdBecomesUnique() throws Exception {
    try (Connection connection = DriverManager.getConnection("jdbc:hsqldb:mem:documents" + System.nanoTime(), "sa", "")) {
      Liquibase liquibase = new Liquibase(CHANGELOG,
                                          new ClassLoaderResourceAccessor(),
                                          DatabaseFactory.getInstance()
                                                         .findCorrectDatabaseImplementation(new JdbcConnection(connection)));
      liquibase.update(BEFORE_UNIQUE, new Contexts(), new LabelExpression());
      assertNull(indexIsUnique(connection, NODE_ID_INDEX), "the index is not there before its changeset");
      try (Statement statement = connection.createStatement()) {
        for (String row : List.of("1, 'twice'", "5, 'thrice'", "3, 'thrice'", "4, 'once'", "6, 'twice'", "2, 'thrice'")) {
          statement.executeUpdate("INSERT INTO " + TABLE + " (ID, NODE_ID) VALUES (" + row + ")");
        }
      }

      liquibase.update("");

      assertEquals(List.of("4:once", "5:thrice", "6:twice"), links(connection));
      assertEquals(Boolean.TRUE, indexIsUnique(connection, NODE_ID_INDEX), NODE_ID_INDEX + " is a unique index on NODE_ID");
      try (Statement statement = connection.createStatement()) {
        assertThrows(SQLIntegrityConstraintViolationException.class,
                     () -> statement.executeUpdate("INSERT INTO " + TABLE + " (ID, NODE_ID) VALUES (7, 'once')"));
      }
    }
  }

  /**
   * A link written between the removal of the duplicates and the creation of
   * the index, by a trigger here, fails the creation: the changeset is not
   * recorded, and the next update removes the duplicate and creates the index.
   */
  @Test
  void anIndexCreationThatFailedOnceIsRepairedByTheNextUpdate() throws Exception {
    try (Connection connection = DriverManager.getConnection("jdbc:hsqldb:mem:documents" + System.nanoTime(), "sa", "")) {
      Liquibase liquibase = new Liquibase(CHANGELOG,
                                          new ClassLoaderResourceAccessor(),
                                          DatabaseFactory.getInstance()
                                                         .findCorrectDatabaseImplementation(new JdbcConnection(connection)));
      liquibase.update(BEFORE_UNIQUE, new Contexts(), new LabelExpression());
      try (Statement statement = connection.createStatement()) {
        statement.executeUpdate("INSERT INTO " + TABLE + " (ID, NODE_ID) VALUES (1, 'once')");
        statement.executeUpdate("INSERT INTO " + TABLE + " (ID, NODE_ID) VALUES (2, 'once')");
        statement.execute("CREATE TRIGGER LATE_LINK AFTER DELETE ON " + TABLE + " INSERT INTO " + TABLE
            + " (ID, NODE_ID) VALUES (3, 'once')");
      }
      connection.commit();

      assertThrows(LiquibaseException.class, () -> liquibase.update(""));
      try (Statement statement = connection.createStatement()) {
        statement.execute("DROP TRIGGER LATE_LINK");
      }
      assertEquals(List.of("2:once", "3:once"), links(connection), "the document has two links");

      liquibase.update("");

      assertEquals(List.of("3:once"), links(connection));
      assertEquals(Boolean.TRUE, indexIsUnique(connection, NODE_ID_INDEX), NODE_ID_INDEX + " is a unique index on NODE_ID");
    }
  }

  @Test
  void theEntityMapsTheColumnTheChangesetCreates() throws Exception {
    Column column = PublicDocumentAccessEntity.class.getDeclaredField("creatorId").getAnnotation(Column.class);
    assertEquals(CREATOR_COLUMN, column.name());
    assertTrue(column.nullable(), "a legacy link has no creator");
    assertNull(new PublicDocumentAccessEntity().getCreatorId());
  }

  private static void assertColumnIsANullableBigint(Connection connection) throws SQLException {
    try (ResultSet columns = connection.getMetaData().getColumns(null, null, TABLE, CREATOR_COLUMN)) {
      assertTrue(columns.next());
      assertEquals(Types.BIGINT, columns.getInt("DATA_TYPE"));
      assertEquals(DatabaseMetaData.columnNullable, columns.getInt("NULLABLE"));
    }
  }

  private static List<String> links(Connection connection) throws SQLException {
    List<String> links = new ArrayList<>();
    try (Statement statement = connection.createStatement();
         ResultSet rows = statement.executeQuery("SELECT ID, NODE_ID FROM " + TABLE + " ORDER BY ID")) {
      while (rows.next()) {
        links.add(rows.getLong("ID") + ":" + rows.getString("NODE_ID"));
      }
    }
    return links;
  }

  /**
   * @return whether the index of that name on {@code NODE_ID} is unique, null
   *         when the table has no such index
   */
  private static Boolean indexIsUnique(Connection connection, String index) throws SQLException {
    try (ResultSet indexes = connection.getMetaData().getIndexInfo(null, null, TABLE, false, false)) {
      while (indexes.next()) {
        if (index.equals(indexes.getString("INDEX_NAME")) && "NODE_ID".equals(indexes.getString("COLUMN_NAME"))) {
          return !indexes.getBoolean("NON_UNIQUE");
        }
      }
    }
    return null;
  }

  private static boolean columnExists(Connection connection, String column) throws SQLException {
    try (ResultSet columns = connection.getMetaData().getColumns(null, null, TABLE, column)) {
      return columns.next();
    }
  }
}
