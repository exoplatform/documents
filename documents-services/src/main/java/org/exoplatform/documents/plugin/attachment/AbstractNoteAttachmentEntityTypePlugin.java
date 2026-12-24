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

import java.util.Set;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.services.attachments.service.AttachmentEntityTypePlugin;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.wiki.model.Page;
import org.exoplatform.wiki.service.NoteService;

import io.meeds.notes.service.NotePageViewService;
import io.meeds.social.cms.service.CMSService;

/**
 * Names the space a note's attachment lies in: the space whose wiki holds the
 * note, whose members and super managers alone see it
 * (NoteServiceImpl#canViewNote). A user's, a site's or a content's wiki lies
 * in no space, and so does a note that cannot be read (eXip 7.3.0.51, row
 * #13). A site page's content note (a CMS note) is shown to its page's
 * audience as well as its wiki's, and the page's may reach beyond the space:
 * it lies in no space either. It is told as owned by the system or by nobody
 * and named by a CMS setting, more broadly than NoteServiceImpl#isCmsNote,
 * which also matches the setting's notebook with the note's wiki: the
 * difference only refuses. A wiki's Home note, owned by nobody but named by
 * no setting, follows its wiki.
 */
public abstract class AbstractNoteAttachmentEntityTypePlugin extends AttachmentEntityTypePlugin {

  private static final Log    LOG                = ExoLogger.getLogger(AbstractNoteAttachmentEntityTypePlugin.class);

  private static final String SPACE_GROUP_PREFIX = "/spaces/";

  private NoteService         noteService;

  private SpaceService        spaceService;

  private CMSService          cmsService;

  protected AbstractNoteAttachmentEntityTypePlugin() {
  }

  protected AbstractNoteAttachmentEntityTypePlugin(NoteService noteService, SpaceService spaceService, CMSService cmsService) {
    this.noteService = noteService;
    this.spaceService = spaceService;
    this.cmsService = cmsService;
  }

  @Override
  public Set<Long> getEntitySpaceIds(long entityId) {
    try {
      Page note = getNote(getNoteService(), entityId);
      if (note == null || isSitePageContentNote(note)) {
        return Set.of();
      }
      String wikiOwner = note.getWikiOwner();
      Space space = StringUtils.startsWith(wikiOwner, SPACE_GROUP_PREFIX) ? getSpaceService().getSpaceByGroupId(wikiOwner)
                                                                           : null;
      return space == null ? Set.of() : Set.of(space.getSpaceId());
    } catch (RuntimeException e) {
      LOG.warn("The space of note {} of type {} could not be read: a document its space keeps inside is not attached to it",
               entityId,
               getEntityType(),
               e);
      return Set.of();
    }
  }

  /**
   * @param service the notes service
   * @param entityId the entity's identifier
   * @return the note whose owner and wiki decide, null when it is not found
   */
  protected abstract Page getNote(NoteService service, long entityId);

  private boolean isSitePageContentNote(Page note) {
    return (StringUtils.isBlank(note.getOwner()) || IdentityConstants.SYSTEM.equals(note.getOwner()))
           && getCmsService().getSetting(NotePageViewService.CMS_CONTENT_TYPE, note.getName()) != null;
  }

  private NoteService getNoteService() {
    if (noteService == null) {
      noteService = ExoContainerContext.getService(NoteService.class);
    }
    return noteService;
  }

  private CMSService getCmsService() {
    if (cmsService == null) {
      cmsService = ExoContainerContext.getService(CMSService.class);
    }
    return cmsService;
  }

  private SpaceService getSpaceService() {
    if (spaceService == null) {
      spaceService = ExoContainerContext.getService(SpaceService.class);
    }
    return spaceService;
  }

}
