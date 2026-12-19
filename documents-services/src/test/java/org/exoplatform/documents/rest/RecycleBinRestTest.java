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
 */
package org.exoplatform.documents.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import javax.jcr.RepositoryException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.annotation.Secured;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.RecycleBinSortField;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.RecycleBinDrive;
import org.exoplatform.documents.model.RecycleBinFilter;
import org.exoplatform.documents.model.RecycleBinItem;
import org.exoplatform.documents.model.RecycleBinScope;
import org.exoplatform.documents.service.RecycleBinService;
import org.exoplatform.documents.service.RecycleBinUnavailableException;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.portal.thumbnail.model.FileContent;
import io.meeds.social.space.security.SpaceSecurityAudit;

/**
 * The entries of the Recycle Bin, as the dispatcher serves them: which bin and
 * which caller each one names to the service, what it answers, how a refusal
 * of the service is told, and that no answer is kept by a cache. Who may do
 * what is the service's to decide and to test.
 */
class RecycleBinRestTest {

  private static final String ITEM_ID   = "11111111-1111-1111-1111-111111111111";

  private static final String ACTION_ID = "0f8fad5b-d9cb-469f-a165-70867728950e";

  private RecycleBinService   service;

  private MockMvc             mvc;

  @BeforeEach
  void setUp() {
    service = mock(RecycleBinService.class);
    mvc = MockMvcBuilders.standaloneSetup(new RecycleBinRest(service, mock(IdentityManager.class), mock(SpaceService.class))).build();
  }

  @Test
  void theEntriesAreServedUnderTheRecycleBinPathOfTheDocumentsRest() {
    assertEquals(List.of("/recycle-bin"), List.of(RecycleBinRest.class.getAnnotation(RequestMapping.class).value()));
  }

  @Test
  void aPageOfTheItemsOfTheUsersBinIsListedWithItsSize() throws Exception {
    RecycleBinItem item = new RecycleBinItem();
    item.setId(ITEM_ID);
    item.setDocumentId("document-id");
    item.setName("Report.docx");
    RecycleBinFilter filter = new RecycleBinFilter(0, "rep", RecycleBinSortField.SIZE, true, 40, 10);
    when(service.getItems(RecycleBinScope.user(), filter, "john")).thenReturn(List.of(item));
    when(service.countItems(RecycleBinScope.user(), filter, "john")).thenReturn(41);

    MockHttpServletResponse response = call(get("/recycle-bin/items?name=rep&sortField=size&sortDirection=ASC&offset=40&limit=10"));

    assertEquals(200, response.getStatus());
    assertNotCached(response);
    String body = response.getContentAsString();
    assertTrue(body.contains("\"size\":41"), body);
    assertTrue(body.contains("\"offset\":40"), body);
    assertTrue(body.contains("\"limit\":10"), body);
    assertTrue(body.contains("\"id\":\"" + ITEM_ID + "\""), body);
    // The user's own bin is one its items are opened from.
    assertTrue(body.contains("\"canView\":true"), body);
    assertTrue(body.contains("\"documentId\":\"document-id\""), body);
  }

  @Test
  void theNewestDeletionComesFirstAndAPageHoldsTwentyItemsWhenNothingElseIsAsked() throws Exception {
    call(get("/recycle-bin/items?scope= user "));
    verify(service).getItems(RecycleBinScope.user(), new RecycleBinFilter(0, null, RecycleBinSortField.DELETED_DATE, false, 0, 20), "john");

    String[] names = { "name", "originalLocation", "deletedBy", "size", "deletedDate", "unknown", " name " };
    RecycleBinSortField[] fields = { RecycleBinSortField.NAME, RecycleBinSortField.ORIGINAL_LOCATION, RecycleBinSortField.DELETED_BY,
        RecycleBinSortField.SIZE, RecycleBinSortField.DELETED_DATE, RecycleBinSortField.DELETED_DATE, RecycleBinSortField.NAME };
    for (int i = 0; i < names.length; i++) {
      ArgumentCaptor<RecycleBinFilter> filter = ArgumentCaptor.forClass(RecycleBinFilter.class);
      RecycleBinScope bin = RecycleBinScope.space(i + 100L);
      call(get("/recycle-bin/items").param("scope", "SPACE")
                                    .param("spaceId", String.valueOf(i + 100L))
                                    .param("sortField", names[i])
                                    .param("sortDirection", "desc")
                                    .param("limit", "5"));
      verify(service).getItems(eq(bin), filter.capture(), eq("john"));
      assertSame(fields[i], filter.getValue().getSortField(), names[i]);
      assertFalse(filter.getValue().isAscending());
    }
  }

  @Test
  void theItemsOfTheBinOfADriveAreListedWithoutWhatOpensThem() throws Exception {
    RecycleBinItem item = new RecycleBinItem();
    item.setId(ITEM_ID);
    item.setDocumentId("document-id");
    when(service.getItems(eq(RecycleBinScope.drive(7)), any(), eq("john"))).thenReturn(List.of(item));
    when(service.getItems(eq(RecycleBinScope.space(3)), any(), eq("john"))).thenReturn(List.of(item));

    String ofDrive = call(get("/recycle-bin/items?scope=drive&ownerIdentityId=7&limit=10")).getContentAsString();
    assertTrue(ofDrive.contains("\"canView\":false"), ofDrive);
    assertFalse(ofDrive.contains("document-id"), ofDrive);

    String ofSpace = call(get("/recycle-bin/items?scope=space&spaceId=3&limit=10")).getContentAsString();
    assertTrue(ofSpace.contains("\"canView\":true"), ofSpace);
  }

  @Test
  void aBinThatIsNotNamedInFullOrAPageOfDrivesThatIsNoneIsRefusedBeforeTheServiceIsAsked() throws Exception {
    String scope = "recycleBin.scope.invalid";
    String page = "recycleBin.page.invalid";
    assertRefused(scope, get("/recycle-bin/items?scope=SPACE&ownerIdentityId=7"));
    assertRefused(scope, get("/recycle-bin/items?scope=DRIVE&spaceId=3"));
    assertRefused(scope, get("/recycle-bin/items?scope=EVERYONE&spaceId=3&ownerIdentityId=7"));
    assertRefused(page, get("/recycle-bin/drives?offset=-1&limit=10"));
    assertRefused(page, get("/recycle-bin/drives?limit=-1"));
    // No page larger than the list offers: the drives are not read at once.
    assertRefused(page, get("/recycle-bin/drives?limit=101"));
    assertRefused(scope, put("/recycle-bin/items/" + ITEM_ID + "/restore?scope=SPACE"));
    assertRefused(scope, delete("/recycle-bin/items/" + ITEM_ID + "?scope=DRIVE"));
    assertRefused(scope, withItems(put("/recycle-bin/bulk/restore/" + ACTION_ID + "?scope=nowhere")));
    assertRefused(scope, withItems(delete("/recycle-bin/bulk/delete/" + ACTION_ID + "?scope=SPACE")));
    assertRefused(scope, delete("/recycle-bin/" + ACTION_ID + "?scope=DRIVE"));

    verifyNoInteractions(service);
  }

  /**
   * The bin a page is asked of is checked first: one the caller does not
   * hold, or that does not exist, is told so whatever the page, as the
   * service tells it; the page is then checked, and no larger than the lists
   * offer, so that a whole bin is not read at once.
   */
  @Test
  void aPageOfItemsIsCheckedOnceItsBinIsFoundAndHeld() throws Exception {
    String page = "recycleBin.page.invalid";
    doThrow(new IllegalAccessException("not the holder")).when(service).countItems(eq(RecycleBinScope.space(9)), any(), eq("john"));
    doThrow(new ObjectNotFoundException("no space")).when(service).countItems(eq(RecycleBinScope.space(8)), any(), eq("john"));

    assertEquals(403, call(get("/recycle-bin/items?scope=SPACE&spaceId=9&limit=101")).getStatus());
    assertEquals(404, call(get("/recycle-bin/items?scope=SPACE&spaceId=8&offset=-1")).getStatus());
    assertRefused(page, get("/recycle-bin/items?offset=-1&limit=10"));
    assertRefused(page, get("/recycle-bin/items?limit=-1"));
    assertRefused(page, get("/recycle-bin/items?limit=101"));

    verify(service, never()).getItems(any(), any(), anyString());
  }

  @Test
  void anItemIsRestoredAndRemovedInTheBinTheRequestNames() throws Exception {
    MockHttpServletResponse restored = call(put("/recycle-bin/items/" + ITEM_ID + "/restore?scope=SPACE&spaceId=3"));
    MockHttpServletResponse removed = call(delete("/recycle-bin/items/" + ITEM_ID + "?scope=DRIVE&ownerIdentityId=7"));

    assertEquals(204, restored.getStatus());
    assertEquals(204, removed.getStatus());
    assertNotCached(restored);
    assertNotCached(removed);
    verify(service).restoreItem(ITEM_ID, RecycleBinScope.space(3), "john");
    verify(service).deleteItem(ITEM_ID, RecycleBinScope.drive(7), "john");
  }

  @Test
  void theBulkActionsAndTheEmptyingAreStartedInTheBinTheRequestNames() throws Exception {
    List<String> ids = List.of(ITEM_ID, "other");

    assertEquals(204, call(withItems(put("/recycle-bin/bulk/restore/" + ACTION_ID))).getStatus());
    assertEquals(204, call(withItems(delete("/recycle-bin/bulk/delete/" + ACTION_ID + "?scope=SPACE&spaceId=3"))).getStatus());
    MockHttpServletResponse emptied = call(delete("/recycle-bin/" + ACTION_ID + "?scope=DRIVE&ownerIdentityId=7"));

    assertEquals(204, emptied.getStatus());
    assertNotCached(emptied);
    verify(service).restoreItems(ACTION_ID, ids, RecycleBinScope.user(), "john");
    verify(service).deleteItems(ACTION_ID, ids, RecycleBinScope.space(3), "john");
    verify(service).emptyBin(ACTION_ID, RecycleBinScope.drive(7), "john");
  }

  @Test
  void aBulkActionThatNamesNoItemIsToldByTheServicesCode() throws Exception {
    doThrow(new IllegalArgumentException("recycleBin.items.mandatory")).when(service).deleteItems(eq(ACTION_ID), isNull(), any(), eq("john"));

    assertRefused("recycleBin.items.mandatory", delete("/recycle-bin/bulk/delete/" + ACTION_ID));
  }

  @Test
  void whatTheServiceRefusesIsToldByItsStatusWithTheCodeAScreenHasALabelForAndNothingElse() throws Exception {
    doThrow(new ObjectNotFoundException("recycleBin.item.notFound"),
            new IllegalAccessException("recycleBin.restore.targetForbidden"),
            new IllegalArgumentException("recycleBin.restore.locationMissing"),
            new IllegalAccessException("User john neither manages nor publishes in the space 3"),
            new ObjectNotFoundException("Space with id 3 is not found"),
            new RecycleBinUnavailableException("The item /Trash/Users/john/a.txt cannot be restored", new RepositoryException()),
            new IllegalStateException("A lower layer failed")).when(service).restoreItem(anyString(), any(), anyString());

    int[] statuses = { 404, 403, 400, 403, 404, 500, 500 };
    // A failure of the server is told by a fixed code, never by its text.
    String[] bodies = { "recycleBin.item.notFound", "recycleBin.restore.targetForbidden", "recycleBin.restore.locationMissing", "", "",
        "recycleBin.error.unexpected", "recycleBin.error.unexpected" };
    for (int i = 0; i < statuses.length; i++) {
      MockHttpServletResponse response = call(put("/recycle-bin/items/" + ITEM_ID + "/restore"));
      assertEquals(statuses[i], response.getStatus());
      assertEquals(bodies[i], response.getContentAsString());
      assertNotCached(response);
    }
  }

  @Test
  void aRequestOfNoUserNamesNoCallerToTheService() throws Exception {
    doThrow(new IllegalAccessException("A Recycle Bin is opened by a user of the platform only")).when(service).deleteItem(any(), any(), isNull());

    assertEquals(403, mvc.perform(delete("/recycle-bin/items/" + ITEM_ID)).andReturn().getResponse().getStatus());

    verify(service).deleteItem(ITEM_ID, RecycleBinScope.user(), null);
  }

  @Test
  void theContentOfAnItemIsServedWithItsNameAndItsTypeAndIsNotKept() throws Exception {
    when(service.getItemContent(ITEM_ID, "john")).thenReturn(new FileContent("document-id",
                                                                             "Bilan 2026 é.docx",
                                                                             "application/msword",
                                                                             new ByteArrayInputStream(new byte[] { 1, 2, 3 }),
                                                                             null),
                                                             new FileContent("document-id", null, " ", new ByteArrayInputStream(new byte[0]), null),
                                                             new FileContent("document-id", "a", "not a type", new ByteArrayInputStream(new byte[0]), null));

    MockHttpServletResponse response = call(get("/recycle-bin/items/" + ITEM_ID + "/content"));

    assertEquals(200, response.getStatus());
    assertEquals(3, response.getContentAsByteArray().length);
    assertEquals("application/msword", response.getContentType());
    assertEquals("filename=\"Bilan%202026%20%C3%A9.docx\"; filename*=UTF-8''Bilan%202026%20%C3%A9.docx",
                 response.getHeader("Content-Disposition"));
    assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
    assertNotCached(response);
    // Neither a tag nor a date a browser would ask again with.
    assertNull(response.getHeader("ETag"));
    assertNull(response.getHeader("Last-Modified"));
    assertNull(response.getHeader("Expires"));

    MockHttpServletResponse untyped = call(get("/recycle-bin/items/" + ITEM_ID + "/content"));
    assertEquals("application/octet-stream", untyped.getContentType());
    assertEquals("filename=\"\"; filename*=UTF-8''", untyped.getHeader("Content-Disposition"));
    assertEquals("application/octet-stream", call(get("/recycle-bin/items/" + ITEM_ID + "/content")).getContentType());
  }

  @Test
  void aContentTheCallerMayNotReadOrThatIsGoneIsRefused() throws Exception {
    when(service.getItemContent(ITEM_ID, "john")).thenThrow(new IllegalAccessException("User john may not read the item"),
                                                             new ObjectNotFoundException("recycleBin.item.notFound"));

    MockHttpServletResponse forbidden = call(get("/recycle-bin/items/" + ITEM_ID + "/content"));
    assertEquals(403, forbidden.getStatus());
    assertEquals("", forbidden.getContentAsString());
    assertNotCached(forbidden);
    assertEquals(404, call(get("/recycle-bin/items/" + ITEM_ID + "/content")).getStatus());
  }

  @Test
  void aContentTheSpaceKeepsInsideIsRefusedWithItsCodeAndAudited() throws Exception {
    when(service.getItemContent(ITEM_ID, "john")).thenThrow(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD,
                                                                                                 7L,
                                                                                                 "document-id",
                                                                                                 DocumentSharingRefusedException.DOWNLOAD_ACTION));

    try (MockedStatic<SpaceSecurityAudit> audit = mockStatic(SpaceSecurityAudit.class)) {
      MockHttpServletResponse refused = call(get("/recycle-bin/items/" + ITEM_ID + "/content"));

      assertEquals(403, refused.getStatus());
      assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_DOWNLOAD, refused.getContentAsString());
      assertNotCached(refused);
      audit.verify(() -> SpaceSecurityAudit.actionRefused(7L,
                                                          "document-id",
                                                          DocumentSharingRefusedException.DOWNLOAD_ACTION,
                                                          "john",
                                                          DocumentSharingRefusedException.REST_CHANNEL));
      audit.verifyNoMoreInteractions();
    }
  }

  @Test
  void theDrivesAreListedByPageWithWhatThePlatformLetsItsAdministratorsDo() throws Exception {
    when(service.getDrives(20, 10, "john")).thenReturn(List.of(new RecycleBinDrive(7, 150, 3)));
    when(service.getDrives(0, 20, "john")).thenReturn(List.of());
    when(service.countDrives("john")).thenReturn(21L);
    when(service.isAdministratorAccessEnabled()).thenReturn(true, false);

    MockHttpServletResponse response = call(get("/recycle-bin/drives?offset=20&limit=10"));

    assertEquals(200, response.getStatus());
    assertNotCached(response);
    String page = response.getContentAsString();
    assertTrue(page.contains("\"size\":21"), page);
    assertTrue(page.contains("\"offset\":20"), page);
    assertTrue(page.contains("\"limit\":10"), page);
    assertTrue(page.contains("\"ownerIdentityId\":7"), page);
    assertTrue(page.contains("\"size\":150"), page);
    assertTrue(page.contains("\"administratorAccessEnabled\":true"), page);

    // A page of twenty drives when no size is asked.
    String first = call(get("/recycle-bin/drives")).getContentAsString();
    assertTrue(first.contains("\"limit\":20"), first);
    assertTrue(first.contains("\"administratorAccessEnabled\":false"), first);
    // The largest page the lists offer is served.
    assertEquals(200, call(get("/recycle-bin/drives?limit=100")).getStatus());
    verify(service).getDrives(0, 100, "john");

    when(service.getDrives(anyLong(), anyInt(), anyString())).thenThrow(new IllegalAccessException("User john is no administrator of the platform"));
    assertEquals(403, call(get("/recycle-bin/drives?limit=10")).getStatus());
  }

  @Test
  void theRetentionPeriodIsReadAndChanged() throws Exception {
    when(service.getRetentionDays()).thenReturn(45L);

    MockHttpServletResponse read = call(get("/recycle-bin/settings"));
    assertEquals(200, read.getStatus());
    assertNotCached(read);
    assertEquals("{\"retentionDays\":45}", read.getContentAsString());

    MockHttpServletResponse changed = call(put("/recycle-bin/settings").contentType(MediaType.APPLICATION_JSON).content("{\"retentionDays\":10}"));
    assertEquals(204, changed.getStatus());
    assertNotCached(changed);
    verify(service).setRetentionDays(10, "john");
  }

  @Test
  void aPeriodThatIsMissingOrRefusedIsToldWithItsCode() throws Exception {
    assertRefused("recycleBin.retention.invalid", put("/recycle-bin/settings"));
    assertRefused("recycleBin.retention.invalid", put("/recycle-bin/settings").contentType(MediaType.APPLICATION_JSON).content("{}"));
    verifyNoInteractions(service);

    doThrow(new IllegalArgumentException("recycleBin.retention.invalid"),
            new IllegalAccessException("User john is no administrator of the platform")).when(service).setRetentionDays(anyLong(), anyString());
    assertRefused("recycleBin.retention.invalid", put("/recycle-bin/settings").contentType(MediaType.APPLICATION_JSON).content("{\"retentionDays\":400}"));
    assertEquals(403, call(put("/recycle-bin/settings").contentType(MediaType.APPLICATION_JSON).content("{\"retentionDays\":10}")).getStatus());
  }

  @Test
  void theDrivesAndTheChangeOfTheSettingsAreOpenToTheAdministratorsAndTheRestToTheUsers() {
    assertRole("administrators", "getDrives");
    assertRole("administrators", "updateSettings");
    for (String method : List.of("getSettings", "getItems", "getItemContent", "restoreItem", "deleteItem", "restoreItems", "deleteItems", "emptyBin")) {
      assertRole("users", method);
    }
    // Every entry is mapped and secured.
    long entries = Arrays.stream(RecycleBinRest.class.getDeclaredMethods())
                         .filter(method -> method.isAnnotationPresent(GetMapping.class) || method.isAnnotationPresent(PutMapping.class)
                             || method.isAnnotationPresent(DeleteMapping.class))
                         .filter(method -> method.isAnnotationPresent(Secured.class))
                         .count();
    assertEquals(10, entries);
  }

  private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request.with(servletRequest -> {
      servletRequest.setRemoteUser("john");
      return servletRequest;
    })).andReturn().getResponse();
  }

  private static MockHttpServletRequestBuilder withItems(MockHttpServletRequestBuilder request) {
    return request.contentType(MediaType.APPLICATION_JSON).content("[\"" + ITEM_ID + "\",\"other\"]");
  }

  private static void assertRole(String role, String name) {
    Method method = Arrays.stream(RecycleBinRest.class.getDeclaredMethods())
                          .filter(candidate -> candidate.getName().equals(name))
                          .findFirst()
                          .orElseThrow();
    assertEquals(List.of(role), List.of(method.getAnnotation(Secured.class).value()), name);
  }

  private void assertRefused(String code, MockHttpServletRequestBuilder request) throws Exception {
    MockHttpServletResponse response = call(request);
    assertEquals(400, response.getStatus(), code);
    assertEquals(code, response.getContentAsString());
    assertNotCached(response);
  }

  private static void assertNotCached(MockHttpServletResponse response) {
    String cacheControl = response.getHeader("Cache-Control");
    assertTrue(cacheControl != null && cacheControl.contains("no-store") && cacheControl.contains("private"), cacheControl);
  }

}
