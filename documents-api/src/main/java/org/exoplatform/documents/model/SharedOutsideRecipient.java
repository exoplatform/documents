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

import org.exoplatform.documents.constant.SharedOutsideRecipientType;
import org.exoplatform.services.security.IdentityConstants;

/**
 * An identity outside a space that a document of the space is shared with, as
 * the shared-outside list shows it
 *
 * @param type what the identity is
 * @param id the user name of a user, the group id of a space or of a group,
 *          the everyone identity for everyone
 */
public record SharedOutsideRecipient(SharedOutsideRecipientType type, String id) {

  /** What the group id of every space starts with */
  public static final String SPACES_GROUP_PREFIX = "/spaces/";

  /**
   * @param identity an identity as an access list names it: a user name, a
   *          membership of a group ({@code type:groupId}) or the everyone
   *          identity
   * @return whom the identity stands for: every membership of a group is that
   *         group, a space when its id is a space's
   */
  public static SharedOutsideRecipient of(String identity) {
    if (IdentityConstants.ANY.equals(identity)) {
      return new SharedOutsideRecipient(SharedOutsideRecipientType.EVERYONE, identity);
    }
    int membershipSeparator = identity.indexOf(':');
    if (membershipSeparator <= 0) {
      return new SharedOutsideRecipient(SharedOutsideRecipientType.USER, identity);
    }
    String groupId = identity.substring(membershipSeparator + 1);
    return new SharedOutsideRecipient(groupId.startsWith(SPACES_GROUP_PREFIX) ? SharedOutsideRecipientType.SPACE
                                                                             : SharedOutsideRecipientType.GROUP,
                                      groupId);
  }

}
