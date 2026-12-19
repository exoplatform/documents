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

/**
 * A document's content refused to its caller by the document's space, carried
 * through a read whose signature cannot throw the checked refusal: its cause
 * is that {@link DocumentSharingRefusedException}, naming the code, the space
 * and the document.
 */
public class DocumentContentRefusedException extends RuntimeException {

  private static final long serialVersionUID = 6155832470614096523L;

  public DocumentContentRefusedException(DocumentSharingRefusedException refusal) {
    super(refusal.getMessage(), refusal);
  }

  /** @return the space's refusal this exception carries */
  public DocumentSharingRefusedException getRefusal() {
    return (DocumentSharingRefusedException) getCause();
  }

}
