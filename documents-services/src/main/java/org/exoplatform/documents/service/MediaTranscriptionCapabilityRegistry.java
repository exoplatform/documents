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
package org.exoplatform.documents.service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * Where a transcription engine says it is installed (EXO-92097). Documents is
 * community code and the transcriber an enterprise one, booting after it: the
 * transcriber registers itself here when it starts, and the transcript
 * affordances (the state, the transcript tab, the retry) show only while one is
 * registered.
 */
@Service
public class MediaTranscriptionCapabilityRegistry {

  private static final Log                              LOG          = ExoLogger.getLogger(MediaTranscriptionCapabilityRegistry.class);

  private final Map<String, MediaTranscriptionAudience> transcribers = new ConcurrentHashMap<>();

  /**
   * Records that a transcription engine is installed, which serves everyone.
   *
   * @param transcriberId a name for the engine
   */
  public void register(String transcriberId) {
    register(transcriberId, (documentId, username) -> true);
  }

  /**
   * Records that a transcription engine is installed, and whom it serves
   * (EXO-98772).
   *
   * @param transcriberId a name for the engine
   * @param audience whom it makes transcripts for
   */
  public void register(String transcriberId, MediaTranscriptionAudience audience) {
    transcribers.put(transcriberId, audience);
  }

  /**
   * Records that a transcription engine is no longer installed.
   *
   * @param transcriberId the name it registered with
   */
  public void unregister(String transcriberId) {
    transcribers.remove(transcriberId);
  }

  /**
   * Tells whether media files can be transcribed on this server.
   *
   * @return true when a transcription engine is registered
   */
  public boolean isAvailable() {
    return !transcribers.isEmpty();
  }

  /**
   * Tells whether an installed engine would transcribe a file when a user asks
   * for it (EXO-98772). An engine that can't tell is taken for one that
   * wouldn't.
   *
   * @param documentId the file's UUID
   * @param username the login of the user who asks
   * @return true when at least one engine would
   */
  public boolean isServed(String documentId, String username) {
    return transcribers.entrySet().stream().anyMatch(transcriber -> isServed(transcriber, documentId, username));
  }

  /**
   * Asks one engine whether it would transcribe a file.
   *
   * @param transcriber the engine's name and audience
   * @param documentId the file's UUID
   * @param username the login of the user who asks
   * @return true when it would, false when it wouldn't or can't tell
   */
  private static boolean isServed(Map.Entry<String, MediaTranscriptionAudience> transcriber, String documentId, String username) {
    try {
      return transcriber.getValue().isServed(documentId, username);
    } catch (RuntimeException e) {
      LOG.warn("The transcription engine {} can't tell whether it would transcribe file {}", transcriber.getKey(), documentId, e);
      return false;
    }
  }

}
