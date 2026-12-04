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
package org.exoplatform.services.jcr.impl.core;

import javax.jcr.RepositoryException;

import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;

/**
 * Opens, in a test, a session acting as a named user, whom the repository
 * makes the owner of the {@code exo:owneable} nodes it adds and whose
 * identity its access checks read: {@link SessionFactory#createSession} is
 * package-private, and a dynamic session acts as no user of its own. Test
 * code only.
 */
public final class UserSessions {

  private UserSessions() {
  }

  /**
   * @param repository the repository
   * @param workspace the workspace
   * @param identity the user's identity
   * @return a session of that user
   * @throws RepositoryException when the session cannot be opened
   */
  public static SessionImpl of(ManageableRepository repository, String workspace, Identity identity) throws RepositoryException {
    SessionFactory sessionFactory = (SessionFactory) repository.getWorkspaceContainer(workspace).getComponent(SessionFactory.class);
    return sessionFactory.createSession(new ConversationState(identity));
  }

}
