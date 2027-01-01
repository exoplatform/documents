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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MediaTranscriptionCapabilityRegistryTest {

  private static final String                        DOCUMENT_ID = "doc-uuid";

  private final MediaTranscriptionCapabilityRegistry registry    = new MediaTranscriptionCapabilityRegistry();

  @Test
  void withNoEngineNothingIsAvailableNorServed() {
    assertFalse(registry.isAvailable());
    assertFalse(registry.isServed(DOCUMENT_ID, "john"));
  }

  /** An engine registered as before EXO-98772 serves everyone. Mutant: it serves no one. */
  @Test
  void anEngineThatNamesNoAudienceServesEveryone() {
    registry.register("engine");

    assertTrue(registry.isAvailable());
    assertTrue(registry.isServed(DOCUMENT_ID, "john"));
  }

  /** Mutants: the audience ignored, the file and the user swapped. */
  @Test
  void anEngineServesTheFilesAndTheUsersItSays() {
    registry.register("engine", (documentId, username) -> DOCUMENT_ID.equals(documentId) && "john".equals(username));

    assertTrue(registry.isServed(DOCUMENT_ID, "john"));
    assertFalse(registry.isServed(DOCUMENT_ID, "mary"));
    assertFalse(registry.isServed("other", "john"));
    assertTrue(registry.isAvailable(), "Expected an engine that refuses a user to stay installed for the others");
  }

  /** Mutants: the failure thrown, or taken for a yes; the next engine not asked. */
  @Test
  void anEngineThatCannotTellServesNoOneAndLeavesTheOthersAsked() {
    MediaTranscriptionAudience failing = (documentId, username) -> {
      throw new IllegalStateException("no repository");
    };
    // one-letter names are asked in alphabetical order: one engine fails before the one that answers
    registry.register("a", failing);
    assertFalse(registry.isServed(DOCUMENT_ID, "john"));

    registry.register("b");
    assertTrue(registry.isServed(DOCUMENT_ID, "john"));
  }

  @Test
  void anEngineRemovedServesNoOne() {
    registry.register("engine");
    registry.unregister("engine");

    assertFalse(registry.isAvailable());
    assertFalse(registry.isServed(DOCUMENT_ID, "john"));
  }

}
