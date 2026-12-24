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
package org.exoplatform.documents.plugin.attachment;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.wiki.model.DraftPage;
import org.exoplatform.wiki.model.Page;
import org.exoplatform.wiki.service.NoteService;

import io.meeds.social.cms.service.CMSService;

/**
 * Names the space a note draft lies in: the space whose wiki holds the page it
 * drafts, decided on that page, or, for a new page, on the draft and its
 * parent page's wiki.
 */
public class NoteDraftAttachmentEntityTypePlugin extends AbstractNoteAttachmentEntityTypePlugin {

  public static final String ENTITY_TYPE = "WIKI_DRAFT_PAGES";

  public NoteDraftAttachmentEntityTypePlugin() {
    super();
  }

  NoteDraftAttachmentEntityTypePlugin(NoteService noteService, SpaceService spaceService, CMSService cmsService) {
    super(noteService, spaceService, cmsService);
  }

  @Override
  public String getEntityType() {
    return ENTITY_TYPE;
  }

  @Override
  protected Page getNote(NoteService service, long entityId) {
    DraftPage draft = service.getDraftNoteById(String.valueOf(entityId));
    if (draft == null || StringUtils.isBlank(draft.getTargetPageId())) {
      return draft;
    }
    return service.getNoteById(draft.getTargetPageId());
  }

}
