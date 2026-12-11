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
 * The node name a new item is stored under. The sites that create an item from
 * a name they decoded themselves, an archive import, a copy and a WebDAV write,
 * store a name that is "%" alone as "%25", as folder creation does.
 */
public final class NodeNameUtil {

  private static final String PERCENT_SIGN         = "%";

  private static final String ESCAPED_PERCENT_SIGN = "%25";

  private NodeNameUtil() {
  }

  /**
   * The node name a new item is stored under, for the name a site computed for
   * it: that name, but for "%", which is stored as "%25", as folder creation
   * does.
   *
   * @param name the node name as computed, after any decoding
   * @return the node name to add the item under
   */
  public static String appNodeName(String name) {
    return PERCENT_SIGN.equals(name) ? ESCAPED_PERCENT_SIGN : name;
  }

}
