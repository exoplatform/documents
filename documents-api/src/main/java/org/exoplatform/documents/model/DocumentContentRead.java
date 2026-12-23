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
package org.exoplatform.documents.model;

import io.meeds.portal.thumbnail.model.FileContent;

/**
 * The content of a document served to a user, with what its space decided
 * about it.
 *
 * @param content the content, whose stream the caller reads to its end or
 *          closes
 * @param keptInsideSpace whether the answer is never stored by a cache: the
 *          document's space keeps its documents inside, for a read decided on
 *          the space (its content, an image thumbnail); false for a read the
 *          space does not decide
 */
public record DocumentContentRead(FileContent content, boolean keptInsideSpace) {
}
