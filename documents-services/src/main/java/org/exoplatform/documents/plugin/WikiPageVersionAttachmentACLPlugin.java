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

import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.wiki.model.PageVersion;
import org.exoplatform.wiki.service.NoteService;

/**
 * The attachments of a published note or article are changed by whoever may edit
 * the note the version belongs to, unless that note is deleted.
 */
public class WikiPageVersionAttachmentACLPlugin extends NoteContentAttachmentACLPlugin {

  public static final String ENTITY_TYPE = "WIKI_PAGE_VERSIONS";

  private final NoteService  noteService;

  public WikiPageVersionAttachmentACLPlugin(NoteService noteService, IdentityManager identityManager) {
    super(identityManager);
    this.noteService = noteService;
  }

  @Override
  public String getEntityType() {
    return ENTITY_TYPE;
  }

  @Override
  protected boolean canChangeAttachments(String username, long versionId) {
    PageVersion version = noteService.getPageVersionById(versionId);
    return version != null && canEditExistingNote(noteService, version.getParent(), username);
  }

}
