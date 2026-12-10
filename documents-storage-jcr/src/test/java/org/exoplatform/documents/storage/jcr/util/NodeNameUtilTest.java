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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class NodeNameUtilTest {

  @Test
  void theNodeNameIsTheOneFolderCreationGives() {
    assertEquals("%25", NodeNameUtil.appNodeName("%"));
  }

  @Test
  void anyOtherNameIsKeptAsItIs() {
    for (String name : new String[] { "", "100%", "%%", "%25", "% (1)", "a b", "Bob's docs", "report%5b2%5d" }) {
      assertEquals(name, NodeNameUtil.appNodeName(name));
    }
    assertNull(NodeNameUtil.appNodeName(null));
  }

}
