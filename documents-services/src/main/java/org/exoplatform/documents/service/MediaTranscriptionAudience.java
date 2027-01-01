/*
 * Copyright (C) 2027 eXo Platform SAS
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
package org.exoplatform.documents.service;

/**
 * Whom a transcription engine makes transcripts for (EXO-98772). Documents
 * doesn't know this rule: the engine gives it when it registers itself in
 * {@link MediaTranscriptionCapabilityRegistry}.
 */
@FunctionalInterface
public interface MediaTranscriptionAudience {

  /**
   * Tells whether the engine would transcribe a file when a user asks for it.
   * The user's right to edit the file is checked apart.
   *
   * @param documentId the file's UUID
   * @param username the login of the user who asks
   * @return true when the file would be transcribed
   */
  boolean isServed(String documentId, String username);

}
