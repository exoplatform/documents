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

/**
 * Writes a node path, a value Documents does not set itself, into the JCR SQL
 * statements it builds. The statements are text: the JCR SQL grammar has no
 * variable to bind, so a value reaches the engine only inside the statement.
 */
public final class JCRSQLUtil {

  private JCRSQLUtil() {
  }

  /**
   * Writes a node path inside the quotes of a statement, so that a quote in one
   * of its names stays part of the quoted text: a quote is written twice. Every
   * other character is left as the node name has it: escaping it would change
   * the name searched.
   *
   * @param path the path of the folder, or of the drive, the statement lists
   *          under
   * @return the path, for the inside of a string literal
   */
  public static String escapePath(String path) {
    return path.replace("'", "''");
  }

}
