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
package org.exoplatform.documents.rest.model;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * A document's access as the access drawer saves it: the node with its access
 * list and, when the save carries it, the state asked for its public link.
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class DocumentAccessEntity extends FileNodeEntity {

  /**
   * The state asked for the document's public link, saved with the access
   * list; null leaves the link as it is.
   */
  private PublicLinkChangeEntity publicLink;

}
