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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

import java.io.InputStream;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import org.exoplatform.services.attachments.plugin.AttachmentACLPlugin;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.wiki.model.DraftPage;
import org.exoplatform.wiki.model.Page;
import org.exoplatform.wiki.model.PageVersion;
import org.exoplatform.wiki.service.NoteService;

/**
 * Who may attach a document to a note or article draft, or to a published
 * version, and detach one from it.
 */
@ExtendWith(MockitoExtension.class)
class NoteContentAttachmentACLPluginTest {

  private static final long    AUTHOR    = 1L;

  private static final long    MANAGER   = 2L;

  private static final long    REDACTOR  = 3L;

  private static final long    PUBLISHER = 4L;

  private static final long    MEMBER    = 5L;

  private static final long    STRANGER  = 6L;

  private static final long    SUPER     = 7L;

  private static final long    EDITOR    = 8L;

  private static final long    UNKNOWN   = 9L;

  private static final long    DRAFT     = 70L;

  private static final long    VERSION   = 80L;

  private static final String  GROUP_ID  = "/spaces/team";

  @Mock
  private NoteService          noteService;

  @Mock
  private SpaceService         spaceService;

  @Mock
  private IdentityManager      identityManager;

  private AttachmentACLPlugin  draftRule;

  private AttachmentACLPlugin  versionRule;

  private final Space          space     = new Space();

  @BeforeEach
  void setUp() {
    identity(AUTHOR, "author");
    identity(MANAGER, "manager");
    identity(REDACTOR, "redactor");
    identity(PUBLISHER, "publisher");
    identity(MEMBER, "member");
    identity(STRANGER, "stranger");
    identity(SUPER, "super");
    identity(EDITOR, "editor");
    space.setGroupId(GROUP_ID);
    lenient().when(spaceService.getSpaceByGroupId(GROUP_ID)).thenReturn(space);
    lenient().when(spaceService.isManager(space, "manager")).thenReturn(true);
    lenient().when(spaceService.isRedactor(space, "redactor")).thenReturn(true);
    lenient().when(spaceService.canPublishOnSpace(space, "publisher")).thenReturn(true);
    lenient().when(spaceService.isSuperManager(space, "super")).thenReturn(true);
    // A member of a space without redactors may redact in it
    lenient().when(spaceService.canRedactOnSpace(space, "member")).thenReturn(true);
    draftRule = new WikiDraftPageAttachmentACLPlugin(noteService, spaceService, identityManager);
    versionRule = new WikiPageVersionAttachmentACLPlugin(noteService, identityManager);
  }

  @Test
  void aNewDraftInASpaceIsChangedByItsAuthorAndTheSpaceEditorsOnly() throws Exception {
    DraftPage draft = draft("author", "group", GROUP_ID, null);
    lenient().when(noteService.canEditNote(draft, "member")).thenReturn(true);

    for (long user : new long[] { AUTHOR, MANAGER, REDACTOR, PUBLISHER, SUPER }) {
      assertChanges(draftRule, user, DRAFT, true);
    }
    for (long user : new long[] { MEMBER, STRANGER }) {
      assertChanges(draftRule, user, DRAFT, false);
    }
  }

  @Test
  void aDraftOfAnExistingNoteIsChangedByItsAuthorOrByWhoMayEditTheNote() throws Exception {
    draft("author", "group", GROUP_ID, "7");
    Page note = new Page();
    lenient().when(noteService.getNoteById("7")).thenReturn(note);
    lenient().when(noteService.canEditNote(note, "editor")).thenReturn(true);

    assertChanges(draftRule, AUTHOR, DRAFT, true);
    assertChanges(draftRule, EDITOR, DRAFT, true);
    assertChanges(draftRule, REDACTOR, DRAFT, false);
    assertChanges(draftRule, STRANGER, DRAFT, false);
  }

  @Test
  void aDraftOfANotebookOfNoSpaceIsChangedByItsAuthorOrByWhoMayEditIt() throws Exception {
    DraftPage draft = draft("author", "user", "author", null);
    lenient().when(noteService.canEditNote(draft, "editor")).thenReturn(true);

    assertChanges(draftRule, AUTHOR, DRAFT, true);
    assertChanges(draftRule, EDITOR, DRAFT, true);
    assertChanges(draftRule, MANAGER, DRAFT, false);
  }

  @Test
  void aVersionIsChangedByWhoMayEditItsNote() {
    Page note = new Page();
    PageVersion version = new PageVersion();
    version.setParent(note);
    lenient().when(noteService.getPageVersionById(VERSION)).thenReturn(version);
    lenient().when(noteService.canEditNote(note, "editor")).thenReturn(true);

    assertChanges(versionRule, EDITOR, VERSION, true);
    assertChanges(versionRule, STRANGER, VERSION, false);
    assertChanges(versionRule, AUTHOR, VERSION, false);
  }

  @Test
  void aDeletedNoteGivesNoRightButToTheAuthorOfADraft() {
    draft("author", "group", GROUP_ID, "7");
    Page note = new Page();
    note.setDeleted(true);
    lenient().when(noteService.getNoteById("7")).thenReturn(note);
    PageVersion version = new PageVersion();
    version.setParent(note);
    lenient().when(noteService.getPageVersionById(VERSION)).thenReturn(version);
    lenient().when(noteService.canEditNote(note, "editor")).thenReturn(true);

    assertChanges(draftRule, AUTHOR, DRAFT, true);
    assertChanges(draftRule, EDITOR, DRAFT, false);
    assertChanges(versionRule, EDITOR, VERSION, false);
  }

  @Test
  void aMissingContentAnUnknownUserOrAReadFailureGivesNothing() throws Exception {
    lenient().when(noteService.canEditNote(any(Page.class), anyString())).thenReturn(true);
    assertDoesNotThrow(() -> {
      assertChanges(draftRule, AUTHOR, DRAFT, false);
      assertChanges(versionRule, EDITOR, VERSION, false);
    });

    draft("author", "group", GROUP_ID, "7");
    assertChanges(draftRule, UNKNOWN, DRAFT, false);
    assertChanges(versionRule, UNKNOWN, VERSION, false);

    lenient().when(noteService.getNoteById("7")).thenThrow(new IllegalStateException("unreadable"));
    assertDoesNotThrow(() -> assertChanges(draftRule, EDITOR, DRAFT, false));
    lenient().when(noteService.getPageVersionById(VERSION)).thenThrow(new IllegalStateException("unreadable"));
    assertDoesNotThrow(() -> assertChanges(versionRule, EDITOR, VERSION, false));
  }

  @Test
  void theEntityTypesAreTheOnesTheClientSends() {
    assertEquals("WIKI_DRAFT_PAGES", draftRule.getEntityType());
    assertEquals("WIKI_PAGE_VERSIONS", versionRule.getEntityType());
  }

  @Test
  void theConfigurationRegistersTheRulesOnTheAttachmentService() throws Exception {
    Document configuration;
    try (InputStream stream = getClass().getClassLoader().getResourceAsStream("conf/portal/configuration.xml")) {
      configuration = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stream);
    }
    for (Class<?> rule : new Class<?>[] { WikiDraftPageAttachmentACLPlugin.class, WikiPageVersionAttachmentACLPlugin.class }) {
      NodeList plugins = (NodeList) XPathFactory.newInstance()
                                                .newXPath()
                                                .evaluate("//*[local-name()='external-component-plugins']"
                                                    + "[*[local-name()='target-component']='org.exoplatform.services.attachments.service.AttachmentService']"
                                                    + "/*[local-name()='component-plugin']"
                                                    + "[*[local-name()='set-method']='addACLPlugin']"
                                                    + "[*[local-name()='type']='" + rule.getName() + "']",
                                                    configuration,
                                                    XPathConstants.NODESET);
      assertEquals(1, plugins.getLength(), rule.getSimpleName());
    }
  }

  private void assertChanges(AttachmentACLPlugin rule, long user, long entity, boolean allowed) {
    String type = rule.getEntityType();
    String id = String.valueOf(entity);
    String message = type + " " + user;
    assertEquals(allowed, rule.canAttach(user, type, id), message);
    assertEquals(allowed, rule.canDetach(user, type, id), message);
    assertTrue(rule.canView(user, type, id), message);
    assertTrue(rule.canEdit(user, type, id), message);
  }

  private DraftPage draft(String author, String wikiType, String wikiOwner, String targetPageId) {
    DraftPage draft = new DraftPage();
    draft.setAuthor(author);
    draft.setWikiType(wikiType);
    draft.setWikiOwner(wikiOwner);
    draft.setTargetPageId(targetPageId);
    lenient().when(noteService.getDraftNoteById(String.valueOf(DRAFT))).thenReturn(draft);
    return draft;
  }

  private void identity(long id, String username) {
    Identity identity = new Identity(String.valueOf(id));
    identity.setRemoteId(username);
    lenient().when(identityManager.getIdentity(id)).thenReturn(identity);
  }

}
