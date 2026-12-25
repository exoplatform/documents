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

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.wiki.WikiException;
import org.exoplatform.wiki.model.DraftPage;
import org.exoplatform.wiki.model.WikiType;
import org.exoplatform.wiki.service.NoteService;

/**
 * The attachments of a note or article draft are changed by its author. The
 * draft of an existing note is also changed by whoever may edit that note,
 * unless the note is deleted. The draft of a new note or article is also changed
 * by the managers, the super managers, the redactors and the publishers of its
 * space, or, when it belongs to no space, by whoever may edit the draft.
 */
public class WikiDraftPageAttachmentACLPlugin extends NoteContentAttachmentACLPlugin {

  public static final String ENTITY_TYPE = "WIKI_DRAFT_PAGES";

  private final NoteService  noteService;

  private final SpaceService spaceService;

  public WikiDraftPageAttachmentACLPlugin(NoteService noteService,
                                          SpaceService spaceService,
                                          IdentityManager identityManager) {
    super(identityManager);
    this.noteService = noteService;
    this.spaceService = spaceService;
  }

  @Override
  public String getEntityType() {
    return ENTITY_TYPE;
  }

  @Override
  protected boolean canChangeAttachments(String username, long draftId) throws WikiException {
    DraftPage draft = noteService.getDraftNoteById(String.valueOf(draftId));
    if (draft == null) {
      return false;
    }
    if (StringUtils.equals(username, draft.getAuthor())) {
      return true;
    }
    if (StringUtils.isNotBlank(draft.getTargetPageId())) {
      return canEditExistingNote(noteService, noteService.getNoteById(draft.getTargetPageId()), username);
    }
    Space space = getSpace(draft);
    if (space == null) {
      return noteService.canEditNote(draft, username);
    }
    return spaceService.isManager(space, username)
        || spaceService.isSuperManager(space, username)
        || spaceService.isRedactor(space, username)
        || spaceService.canPublishOnSpace(space, username);
  }

  private Space getSpace(DraftPage draft) {
    boolean groupWiki = StringUtils.isBlank(draft.getWikiType())
        || StringUtils.equalsIgnoreCase(WikiType.GROUP.name(), draft.getWikiType());
    return groupWiki ? spaceService.getSpaceByGroupId(draft.getWikiOwner()) : null;
  }

}
