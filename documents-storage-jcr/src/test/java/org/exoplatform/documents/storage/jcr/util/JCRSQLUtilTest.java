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

import static org.exoplatform.documents.storage.jcr.util.JCRSQLTestSupport.parsedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import javax.jcr.query.InvalidQueryException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The statements are parsed by the repository's own JCR SQL grammar. How the
 * engine evaluates the path predicate and which index it uses are not covered
 * by this suite.
 */
class JCRSQLUtilTest {

  private static final String       DRIVE = "/Users/u___/us___/use___/user/Private";

  /** Names a folder can carry, as stored: quotes, a percent sign or an underscore inside a name, accents, spaces, encoded brackets. */
  private static final List<String> NAMES = List.of("it's",
                                                    "Bob's team's docs",
                                                    "a''b",
                                                    "'quoted'",
                                                    "100%_plan café",
                                                    "my_folder",
                                                    "report%5b2%5d",
                                                    "Q1 \"draft\" notes");

  @Test
  void escapePathWritesEachQuoteTwice() {
    assertEquals("a''b", JCRSQLUtil.escapePath("a'b"));
    assertEquals("a''''b", JCRSQLUtil.escapePath("a''b"));
    assertEquals("''x''", JCRSQLUtil.escapePath("'x'"));
  }

  @Test
  void escapePathLeavesEveryOtherCharacterAsTheNodeNameHasIt() {
    for (String path : List.of("/Groups/spaces/space_a/Documents",
                               "/Users/u___/us___/use___/user/Private/100%_plan café",
                               "/Users/u___/us___/use___/user/Private/report%5b2%5d",
                               "/Users/u___/us___/use___/user/Private/folder[2]/Q1 \"draft\" \\ notes")) {
      assertEquals(path, JCRSQLUtil.escapePath(path));
    }
  }

  @Test
  @DisplayName("A path with quotes in its names takes the engine's own reading of each name")
  void theEngineReadsEachNameOfTheEscapedPathAsItIs() throws Exception {
    for (String name : NAMES) {
      String path = DRIVE + "/" + name;
      String statement = "SELECT * FROM nt:base WHERE jcr:path LIKE '" + JCRSQLUtil.escapePath(path) + "/%'";

      assertEquals(path + "/%", parsedPath(statement), "statement: " + statement);
    }
  }

  @Test
  void aSiblingIndexOfTheNodePathIsKept() throws Exception {
    String path = DRIVE + "/folder[2]/Bob's docs";
    String statement = "SELECT * FROM nt:base WHERE jcr:path LIKE '" + JCRSQLUtil.escapePath(path) + "/%'";

    assertEquals(path + "/%", parsedPath(statement));
  }

  @Test
  @DisplayName("Control of the parsing above: a quote left as it is ends the literal and the engine refuses the statement")
  void aQuoteLeftAsItIsMakesTheEngineRefuseTheStatement() {
    String statement = "SELECT * FROM nt:base WHERE jcr:path LIKE '" + DRIVE + "/it's/%'";

    assertThrows(InvalidQueryException.class, () -> parsedPath(statement));
  }

}
