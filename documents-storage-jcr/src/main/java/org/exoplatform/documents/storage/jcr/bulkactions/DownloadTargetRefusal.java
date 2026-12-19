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
package org.exoplatform.documents.storage.jcr.bulkactions;

import org.exoplatform.documents.exception.DocumentSharingRefusedException;

/**
 * Ends a download's walk at a node of a space keeping its documents inside, a
 * shortcut target it follows or a node it enters: thrown from the walk
 * filter's test and enter, which cannot throw the checked refusal it carries.
 */
class DownloadTargetRefusal extends RuntimeException {

  private static final long                     serialVersionUID = -4730985912236150267L;

  private final transient DocumentSharingRefusedException refusal;

  DownloadTargetRefusal(DocumentSharingRefusedException refusal) {
    super(refusal.getMessage(), null, false, false);
    this.refusal = refusal;
  }

  DocumentSharingRefusedException getRefusal() {
    return refusal;
  }

}
