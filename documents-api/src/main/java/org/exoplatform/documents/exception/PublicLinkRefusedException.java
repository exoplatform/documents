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
package org.exoplatform.documents.exception;

import org.exoplatform.documents.constant.PublicLinkAccess;

/**
 * A public link refuses to serve its document: no link, the link of a document
 * in the trash or of a document whose space keeps its documents inside, an
 * expired link, or a password that is not the link's. The document is neither
 * opened nor its content read.
 */
public class PublicLinkRefusedException extends Exception {

  private static final long      serialVersionUID = 4217716245193342315L;

  private final PublicLinkAccess access;

  /**
   * @param documentId the id the link was asked for
   * @param access what the link answered, never
   *          {@link PublicLinkAccess#GRANTED}
   */
  public PublicLinkRefusedException(String documentId, PublicLinkAccess access) {
    super("The public link of document " + documentId + " refuses its download: " + access);
    this.access = access;
  }

  /**
   * @return what the link answered
   */
  public PublicLinkAccess getAccess() {
    return access;
  }

}
