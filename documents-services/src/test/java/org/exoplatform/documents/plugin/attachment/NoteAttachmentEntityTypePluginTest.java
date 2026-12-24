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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Set;

import org.junit.jupiter.api.Test;

import org.exoplatform.services.security.IdentityConstants;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.wiki.WikiException;
import org.exoplatform.wiki.model.DraftPage;
import org.exoplatform.wiki.model.Page;
import org.exoplatform.wiki.model.PageVersion;
import org.exoplatform.wiki.service.NoteService;

import io.meeds.notes.service.NotePageViewService;
import io.meeds.social.cms.model.CMSSetting;
import io.meeds.social.cms.service.CMSService;

/**
 * A note version, a news article's included, and a note draft lie in the
 * space whose wiki holds their note, a wiki's Home note owned by nobody
 * included; a user's or a site's wiki, a space that is gone, a note that is
 * not found or cannot be read lie in none, and so does a site page's content
 * note, owned by the system or by nobody and named by a CMS setting, shown to
 * its page's audience (eXip 7.3.0.51, row #13). Mutants: every wiki owner
 * looked up as a space, a site page's content note placed in its wiki's
 * space, every ownerless note refused, a version decided on itself, a draft
 * decided on itself, the read failure rethrown.
 */
class NoteAttachmentEntityTypePluginTest {

  private final NoteService  noteService  = mock(NoteService.class);

  private final SpaceService spaceService = mock(SpaceService.class);

  private final CMSService   cmsService   = mock(CMSService.class);

  @Test
  void aNoteVersionLiesInTheSpaceOfItsNoteWiki() {
    mockTeamSpace();
    NotePageVersionAttachmentEntityTypePlugin plugin = new NotePageVersionAttachmentEntityTypePlugin(noteService, spaceService, cmsService);
    when(noteService.getPageVersionById(1L)).thenReturn(version(note("john", "/spaces/team", "content")));
    when(noteService.getPageVersionById(2L)).thenReturn(version(note("john", "john", "content")));
    when(noteService.getPageVersionById(3L)).thenReturn(version(note("john", "/spaces/gone", "content")));
    when(noteService.getPageVersionById(5L)).thenThrow(new IllegalStateException("unreadable"));
    when(noteService.getPageVersionById(6L)).thenReturn(version(note(IdentityConstants.SYSTEM, "/spaces/team", "content")));
    when(noteService.getPageVersionById(7L)).thenReturn(version(note(null, "/spaces/team", "content")));
    when(noteService.getPageVersionById(8L)).thenReturn(version(null));
    when(noteService.getPageVersionById(9L)).thenReturn(version(note(null, "/spaces/team", "WikiHome")));
    when(noteService.getPageVersionById(10L)).thenReturn(version(note(IdentityConstants.SYSTEM, "/spaces/team", "WikiHome")));
    when(cmsService.getSetting(NotePageViewService.CMS_CONTENT_TYPE, "content")).thenReturn(new CMSSetting());

    assertEquals("WIKI_PAGE_VERSIONS", plugin.getEntityType());
    assertEquals(Set.of(7L), plugin.getEntitySpaceIds(1));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(2));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(3));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(4));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(5));
    // a site page's content note, owned by the system or by nobody
    assertEquals(Set.of(), plugin.getEntitySpaceIds(6));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(7));
    // a version whose note is not read
    assertEquals(Set.of(), plugin.getEntitySpaceIds(8));
    // the space's Home note, owned by nobody or the system, named by no setting
    assertEquals(Set.of(7L), plugin.getEntitySpaceIds(9));
    assertEquals(Set.of(7L), plugin.getEntitySpaceIds(10));
  }

  @Test
  void aNoteDraftLiesInTheSpaceOfThePageItDrafts() throws Exception {
    mockTeamSpace();
    NoteDraftAttachmentEntityTypePlugin plugin = new NoteDraftAttachmentEntityTypePlugin(noteService, spaceService, cmsService);
    when(noteService.getDraftNoteById("1")).thenReturn(draft("john", "/spaces/team", null));
    when(noteService.getDraftNoteById("2")).thenReturn(draft("john", "intranet", null));
    when(noteService.getDraftNoteById("3")).thenReturn(draft("john", null, null));
    when(noteService.getDraftNoteById("5")).thenThrow(new IllegalStateException("unreadable"));
    when(noteService.getDraftNoteById("6")).thenReturn(draft("john", "/spaces/team", "60"));
    when(noteService.getNoteById("60")).thenReturn(note(IdentityConstants.SYSTEM, "/spaces/team", "content"));
    when(cmsService.getSetting(NotePageViewService.CMS_CONTENT_TYPE, "content")).thenReturn(new CMSSetting());
    when(noteService.getDraftNoteById("7")).thenReturn(draft("john", "/spaces/team", "70"));
    when(noteService.getNoteById("70")).thenReturn(note("mary", "/spaces/team", "content"));
    when(noteService.getDraftNoteById("8")).thenReturn(draft("john", "/spaces/team", "80"));
    when(noteService.getDraftNoteById("9")).thenReturn(draft("john", "/spaces/team", "90"));
    when(noteService.getNoteById("90")).thenThrow(new WikiException("unreadable"));

    assertEquals("WIKI_DRAFT_PAGES", plugin.getEntityType());
    // a new page's draft
    assertEquals(Set.of(7L), plugin.getEntitySpaceIds(1));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(2));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(3));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(4));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(5));
    // the draft of a site page's content note, of a space's note
    assertEquals(Set.of(), plugin.getEntitySpaceIds(6));
    assertEquals(Set.of(7L), plugin.getEntitySpaceIds(7));
    // the page it drafts is not found, or cannot be read
    assertEquals(Set.of(), plugin.getEntitySpaceIds(8));
    assertEquals(Set.of(), plugin.getEntitySpaceIds(9));
  }

  private void mockTeamSpace() {
    Space space = new Space();
    space.setId(7L);
    when(spaceService.getSpaceByGroupId("/spaces/team")).thenReturn(space);
    when(spaceService.getSpaceByGroupId("john")).thenReturn(space);
    when(spaceService.getSpaceByGroupId("intranet")).thenReturn(space);
  }

  private static Page note(String owner, String wikiOwner, String name) {
    Page note = new Page();
    note.setOwner(owner);
    note.setWikiOwner(wikiOwner);
    note.setName(name);
    return note;
  }

  private static PageVersion version(Page note) {
    PageVersion version = new PageVersion();
    // a version is owned by its author and keeps its note's wiki
    version.setOwner("john");
    version.setWikiOwner("/spaces/team");
    version.setParent(note);
    return version;
  }

  private static DraftPage draft(String owner, String wikiOwner, String targetPageId) {
    DraftPage draft = new DraftPage();
    draft.setOwner(owner);
    draft.setWikiOwner(wikiOwner);
    draft.setTargetPageId(targetPageId);
    return draft;
  }

}
