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
 * The fetch of a bulk download whose walk was refused: its walk met a
 * document of a space keeping its documents inside, and logged that refusal
 * then. The fetch answers the refusal's code; it names no space nor document,
 * and is not logged a second time.
 */
public class DownloadEndedRefusedException extends DocumentSharingRefusedException {

  private static final long serialVersionUID = 6184921173208459121L;

  public DownloadEndedRefusedException() {
    super(KEPT_INSIDE_DOWNLOAD, 0, null, DOWNLOAD_ACTION);
  }

  /**
   * Logs nothing: the walk logged the refusal, with the space and the document
   * it met.
   */
  @Override
  public void audit(String actor, String channel) {
    // logged by the walk that refused the download
  }

}
