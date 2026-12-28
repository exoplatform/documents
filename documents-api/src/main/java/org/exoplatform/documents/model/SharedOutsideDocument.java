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
 */
package org.exoplatform.documents.model;

import java.util.List;

/**
 * A document or a folder of a space that is shared outside the space
 *
 * @param document the document, as the exposure lists show it
 * @param outsideIdentities the identities outside the space that its own
 *          access list names or, in the trash, that it keeps an access for
 *          once restored, each as that list names it, sorted
 * @param trashed whether it lies in the trash or in the quarantine
 */
public record SharedOutsideDocument(ExposedDocument document, List<String> outsideIdentities, boolean trashed) {

  public SharedOutsideDocument {
    outsideIdentities = outsideIdentities == null ? List.of() : List.copyOf(outsideIdentities);
  }

  /**
   * @return whom the document is shared with outside the space, in the order
   *         of its identities: one recipient for all the memberships of one
   *         group
   */
  public List<SharedOutsideRecipient> recipients() {
    return outsideIdentities.stream().map(SharedOutsideRecipient::of).distinct().toList();
  }

}
