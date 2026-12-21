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
package org.exoplatform.documents.rest.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ContentDispositionUtilsTest {

  /**
   * A name is percent-encoded within RFC 5987's attr-char set: a space, a
   * star, a quote and a letter outside ASCII are all encoded, in both forms.
   */
  @Test
  void anAttachmentNameIsEncodedWithinTheExtendedValueGrammar() {
    assertEquals("attachment; filename=\"a%2Ab%20c%27%C3%A9.pdf\"; filename*=UTF-8''a%2Ab%20c%27%C3%A9.pdf",
                 ContentDispositionUtils.attachment("a*b c'é.pdf"));
    assertEquals("attachment; filename=\"\"; filename*=UTF-8''", ContentDispositionUtils.attachment(null));
  }

}
