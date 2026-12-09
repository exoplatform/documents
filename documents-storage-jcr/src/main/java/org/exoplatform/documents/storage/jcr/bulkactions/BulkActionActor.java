/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.storage.jcr.bulkactions;

/**
 * The user a documents bulk action runs for, held for the bulk-action thread
 * that runs it: that pool thread carries no ConversationState, and a move it
 * saves through a system session, a bulk restore from the trash, reads its
 * user here. {@link ActionThread} sets it when an action starts and clears it
 * when the action ends, since the pool reuses its threads; nothing else on
 * the thread reads it.
 */
public final class BulkActionActor {

  private static final ThreadLocal<String> ACTOR = new ThreadLocal<>();

  private BulkActionActor() {
  }

  /**
   * @return the id of the user the bulk action running on this thread runs
   *         for, null outside a bulk action
   */
  public static String get() {
    return ACTOR.get();
  }

  /**
   * @param userId the id of the user the bulk action starting on this thread
   *          runs for
   */
  public static void set(String userId) {
    ACTOR.set(userId);
  }

  /**
   * Clears the user once the bulk action running on this thread ends.
   */
  public static void clear() {
    ACTOR.remove();
  }

}
