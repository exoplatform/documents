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
package org.exoplatform.documents.rest.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Whom a document of a space is shared with outside the space, as the shared-outside list shows it. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SharedOutsideRecipientEntity {

  /** SPACE, USER, GROUP or EVERYONE */
  private String type;

  /** The user name of a user, the group id of a space or of a group, the everyone identity for everyone */
  private String id;

  /** The name shown: a user's full name, a space's name, a group's label; none for everyone */
  private String displayName;

  /** The avatar of a user or of a space, none for a group and for everyone */
  private String avatarUrl;

}
