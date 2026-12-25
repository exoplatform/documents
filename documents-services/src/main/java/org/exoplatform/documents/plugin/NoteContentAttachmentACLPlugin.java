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
package org.exoplatform.documents.plugin;

import org.exoplatform.services.attachments.plugin.AttachmentACLPlugin;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.wiki.model.Page;
import org.exoplatform.wiki.service.NoteService;

/**
 * Who may attach a document to a content of the notes application, or detach one
 * from it. The right to view and to edit an attached document is the document's
 * own, so those two answer true.
 */
abstract class NoteContentAttachmentACLPlugin extends AttachmentACLPlugin {

  private static final Log      LOG = ExoLogger.getLogger(NoteContentAttachmentACLPlugin.class);

  private final IdentityManager identityManager;

  protected NoteContentAttachmentACLPlugin(IdentityManager identityManager) {
    this.identityManager = identityManager;
  }

  @Override
  public boolean canView(long userIdentityId, String entityType, String entityId) {
    return true;
  }

  @Override
  public boolean canEdit(long userIdentityId, String entityType, String entityId) {
    return true;
  }

  @Override
  public boolean canAttach(long userIdentityId, String entityType, String entityId) {
    return canChangeAttachments(userIdentityId, entityId);
  }

  @Override
  public boolean canDetach(long userIdentityId, String entityType, String entityId) {
    return canChangeAttachments(userIdentityId, entityId);
  }

  /**
   * @param username the user who attaches or detaches
   * @param entityId the content's id
   * @return whether the user may change the attachments of that content
   * @throws Exception when the content can't be read
   */
  protected abstract boolean canChangeAttachments(String username, long entityId) throws Exception;

  /**
   * @return true when the note exists, is not deleted and the user may edit it
   */
  protected static boolean canEditExistingNote(NoteService noteService, Page note, String username) {
    return note != null && !note.isDeleted() && noteService.canEditNote(note, username);
  }

  private boolean canChangeAttachments(long userIdentityId, String entityId) {
    try {
      Identity identity = identityManager.getIdentity(userIdentityId);
      return identity != null && canChangeAttachments(identity.getRemoteId(), Long.parseLong(entityId));
    } catch (Exception e) {
      LOG.warn("Can't check whether the user with identity id {} may change the attachments of {} {}",
               userIdentityId,
               getEntityType(),
               entityId,
               e);
      return false;
    }
  }

}
