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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import org.apache.commons.lang3.StringUtils;

/**
 * The {@code Content-Disposition} of the answers that send a document.
 */
public class ContentDispositionUtils {

  private ContentDispositionUtils() {
  }

  /**
   * @param fileName the name a download is saved under
   * @return the {@code Content-Disposition} of a download saved under that
   *         name, percent-encoded within RFC 5987's {@code attr-char} set,
   *         which holds neither the space {@link URLEncoder} writes as
   *         {@code +} nor the {@code *} it leaves as it is
   */
  public static String attachment(String fileName) {
    String encodedName = URLEncoder.encode(StringUtils.defaultString(fileName), StandardCharsets.UTF_8)
                                   .replace("+", "%20")
                                   .replace("*", "%2A");
    return "attachment; filename=\"" + encodedName + "\"; filename*=UTF-8''" + encodedName;
  }

}
