/*
 * Copyright (C) 2026 eXo Platform SAS
 *
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The state a save of a document's access asks for its public link: on, with
 * its options, or off.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PublicLinkChange {

  /**
   * Whether the link is on: created, or updated, with the options below; off,
   * the link is revoked.
   */
  private boolean enabled;

  private String  password;

  /**
   * The link's expiration date in milliseconds, 0 for no expiration.
   */
  private long    expirationDate;

  /**
   * Whether the link keeps the password it already has when no new one is
   * given.
   */
  private boolean hasPassword;

}
