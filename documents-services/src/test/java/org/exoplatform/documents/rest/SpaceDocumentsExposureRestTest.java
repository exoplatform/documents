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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.annotation.Secured;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.model.ExposedDocument;
import org.exoplatform.documents.model.SharedOutsideDocument;
import org.exoplatform.documents.model.SharedOutsideDocumentPage;
import org.exoplatform.documents.service.SpaceDocumentsExposureService;
import org.exoplatform.documents.service.SpaceDocumentsExposureServiceImpl;
import org.exoplatform.services.organization.Group;
import org.exoplatform.services.organization.GroupHandler;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

/**
 * The entries of the documents of a space shared outside the space, as the
 * dispatcher serves them: which space and which caller each one names to the
 * service, what it answers, how a refusal of the service is told, and that no
 * answer is kept by a cache. Who may do what is the service's to decide and to
 * test.
 */
class SpaceDocumentsExposureRestTest {

  private static final String           BASE = "/space/7/exposure/sharedOutside";

  private SpaceDocumentsExposureService service;

  private IdentityManager               identityManager;

  private SpaceService                  spaceService;

  private OrganizationService           organizationService;

  private MockMvc                       mvc;

  @BeforeEach
  void setUp() {
    service = mock(SpaceDocumentsExposureService.class);
    identityManager = mock(IdentityManager.class);
    spaceService = mock(SpaceService.class);
    organizationService = mock(OrganizationService.class);
    mvc = MockMvcBuilders.standaloneSetup(new SpaceDocumentsExposureRest(service, identityManager, spaceService, organizationService))
                         .build();
  }

  @Test
  void theEntriesAreServedUnderTheSharedOutsidePathOfTheSpacesExposure() {
    assertEquals(List.of("/space/{spaceId}/exposure/sharedOutside"),
                 List.of(SpaceDocumentsExposureRest.class.getAnnotation(RequestMapping.class).value()));
  }

  /**
   * A page of the list: each document with its type, whether it lies in the
   * trash, and whom it is shared with, each recipient with the name and the
   * avatar a screen shows. A recipient that no longer exists keeps its
   * identifier as its name; everyone has none. Mutants: the identity strings
   * answered instead of the recipients; a folder's type left empty; the
   * list's size replaced by the page's.
   */
  @Test
  void aPageOfTheListNamesEachDocumentAndWhomItIsSharedWith() throws Exception {
    Identity mary = mock(Identity.class);
    Profile maryProfile = mock(Profile.class);
    when(mary.getProfile()).thenReturn(maryProfile);
    when(maryProfile.getFullName()).thenReturn("Mary Poppins");
    when(maryProfile.getAvatarUrl()).thenReturn("/avatar/mary");
    when(identityManager.getOrCreateUserIdentity("mary")).thenReturn(mary);
    Space other = new Space();
    other.setDisplayName("Other team");
    other.setAvatarUrl("/avatar/other");
    when(spaceService.getSpaceByGroupId("/spaces/other")).thenReturn(other);
    GroupHandler groupHandler = mock(GroupHandler.class);
    Group users = mock(Group.class);
    when(users.getLabel()).thenReturn("Users");
    when(organizationService.getGroupHandler()).thenReturn(groupHandler);
    when(groupHandler.findGroupById("/platform/users")).thenReturn(users);
    SharedOutsideDocument report = new SharedOutsideDocument(new ExposedDocument("report-id", "Report.pdf", "application/pdf", false, "john"),
                                                             List.of("*:/platform/users",
                                                                     "any",
                                                                     "ghost",
                                                                     "manager:/spaces/other",
                                                                     "mary",
                                                                     "redactor:/spaces/other"),
                                                             false);
    SharedOutsideDocument folder = new SharedOutsideDocument(new ExposedDocument("folder-id", "Plans", null, true, "john"),
                                                             List.of("*:/spaces/gone"),
                                                             true);
    when(service.getSharedOutsideDocuments(7L, 20, 10, "john")).thenReturn(new SharedOutsideDocumentPage(List.of(report, folder), 22));

    MockHttpServletResponse response = call(get(BASE + "?offset=20&limit=10"));

    assertEquals(200, response.getStatus());
    assertNotCached(response);
    String body = response.getContentAsString();
    assertTrue(body.contains("\"size\":22"), body);
    assertTrue(body.contains("\"offset\":20"), body);
    assertTrue(body.contains("\"limit\":10"), body);
    assertTrue(body.contains("\"id\":\"report-id\",\"name\":\"Report.pdf\",\"fileType\":\"application/pdf\",\"trashed\":false"), body);
    assertTrue(body.contains("{\"type\":\"GROUP\",\"id\":\"/platform/users\",\"displayName\":\"Users\",\"avatarUrl\":null}"), body);
    assertTrue(body.contains("{\"type\":\"EVERYONE\",\"id\":\"any\",\"displayName\":null,\"avatarUrl\":null}"), body);
    assertTrue(body.contains("{\"type\":\"USER\",\"id\":\"ghost\",\"displayName\":\"ghost\",\"avatarUrl\":null}"), body);
    assertTrue(body.contains("{\"type\":\"SPACE\",\"id\":\"/spaces/other\",\"displayName\":\"Other team\",\"avatarUrl\":\"/avatar/other\"}"),
               body);
    assertTrue(body.contains("{\"type\":\"USER\",\"id\":\"mary\",\"displayName\":\"Mary Poppins\",\"avatarUrl\":\"/avatar/mary\"}"), body);
    // one recipient for the two memberships of one space
    assertEquals(body.indexOf("\"id\":\"/spaces/other\""), body.lastIndexOf("\"id\":\"/spaces/other\""), body);
    assertTrue(body.contains("\"id\":\"folder-id\",\"name\":\"Plans\",\"fileType\":\"folder\",\"trashed\":true"), body);
    assertTrue(body.contains("{\"type\":\"SPACE\",\"id\":\"/spaces/gone\",\"displayName\":\"/spaces/gone\",\"avatarUrl\":null}"), body);
  }

  @Test
  void aPageHoldsTwentyDocumentsFromTheFirstWhenNothingElseIsAsked() throws Exception {
    when(service.getSharedOutsideDocuments(7L, 0, 20, "john")).thenReturn(new SharedOutsideDocumentPage(List.of(), 0));

    MockHttpServletResponse response = call(get(BASE));

    assertEquals(200, response.getStatus());
    verify(service).getSharedOutsideDocuments(7L, 0, 20, "john");
    assertTrue(response.getContentAsString().contains("\"documents\":[]"), response.getContentAsString());
  }

  /**
   * A revoke names the space, the document and the caller to the service and
   * answers no content. Mutants: the document or the caller not passed on.
   */
  @Test
  void aRevokeNamesTheSpaceTheDocumentAndTheCallerAndAnswersNoContent() throws Exception {
    MockHttpServletResponse response = call(delete(BASE + "/report-id"));

    assertEquals(204, response.getStatus());
    assertNotCached(response);
    verify(service).revokeOutsideShares(7L, "report-id", "john");
  }

  /**
   * What the service refuses is told by the status of its kind with its
   * message code; a document or a space that is not found, and a failure of
   * the server, by a fixed code: no other text of the server leaves it.
   * Mutants: a refusal answered as a failure; the exception's text answered.
   */
  @Test
  void aRefusalIsToldByItsStatusAndItsCodeAndNothingElse() throws Exception {
    when(service.getSharedOutsideDocuments(anyLong(), anyInt(), anyInt(), anyString()))
        .thenThrow(new IllegalAccessException(SpaceDocumentsExposureServiceImpl.NOT_ALLOWED_MESSAGE));
    assertRefused(call(get(BASE)), 403, SpaceDocumentsExposureServiceImpl.NOT_ALLOWED_MESSAGE);

    doThrow(new IllegalAccessException(SpaceDocumentsExposureServiceImpl.NOT_KEPT_INSIDE_MESSAGE)).when(service)
                                                                                                  .revokeOutsideShares(7L, "kept", "john");
    assertRefused(call(delete(BASE + "/kept")), 403, SpaceDocumentsExposureServiceImpl.NOT_KEPT_INSIDE_MESSAGE);

    doThrow(new IllegalAccessException("User john cannot edit /Groups/spaces/team/Documents/secret.txt")).when(service)
                                                                                                         .revokeOutsideShares(7L, "other", "john");
    assertRefused(call(delete(BASE + "/other")), 403, "");

    doThrow(new ObjectNotFoundException("Document secret-id is not a document of space 7")).when(service)
                                                                                           .revokeOutsideShares(7L, "secret-id", "john");
    assertRefused(call(delete(BASE + "/secret-id")), 404, SpaceDocumentsExposureRest.NOT_FOUND);

    doThrow(new IllegalStateException("The access outside space 7 of document /Groups/spaces/team/Documents/secret.txt could not be removed"))
        .when(service)
        .revokeOutsideShares(7L, "broken", "john");
    assertRefused(call(delete(BASE + "/broken")), 500, SpaceDocumentsExposureRest.UNEXPECTED);
  }

  @Test
  void anInvalidPageIsABadRequestWithItsCode() throws Exception {
    when(service.getSharedOutsideDocuments(7L, -1, 20, "john"))
        .thenThrow(new IllegalArgumentException(SpaceDocumentsExposureServiceImpl.INVALID_PAGE_MESSAGE));

    assertRefused(call(get(BASE + "?offset=-1")), 400, SpaceDocumentsExposureServiceImpl.INVALID_PAGE_MESSAGE);
  }

  @Test
  void aSpaceIdThatIsNoNumberIsABadRequestThatReachesNoService() throws Exception {
    assertEquals(400, call(get("/space/team/exposure/sharedOutside")).getStatus());
    assertEquals(400, call(delete("/space/team/exposure/sharedOutside/report-id")).getStatus());
    verifyNoInteractions(service);
  }

  /**
   * Both entries are open to the signed-in users, the service deciding who
   * manages the space; every mapped entry is secured. Mutant: the annotation
   * removed from an entry, which a call through the test dispatcher cannot
   * see.
   */
  @Test
  void bothEntriesAreOpenToTheUsersAndEveryMappedEntryIsSecured() {
    for (String name : List.of("getSharedOutsideDocuments", "revokeOutsideShares")) {
      Secured secured = Arrays.stream(SpaceDocumentsExposureRest.class.getDeclaredMethods())
                              .filter(method -> method.getName().equals(name))
                              .findFirst()
                              .orElseThrow()
                              .getAnnotation(Secured.class);
      assertNotNull(secured, name);
      assertEquals(List.of("users"), List.of(secured.value()), name);
    }
    long mapped = Arrays.stream(SpaceDocumentsExposureRest.class.getDeclaredMethods())
                        .filter(method -> method.isAnnotationPresent(GetMapping.class) || method.isAnnotationPresent(DeleteMapping.class))
                        .count();
    long secured = Arrays.stream(SpaceDocumentsExposureRest.class.getDeclaredMethods())
                         .filter(method -> method.isAnnotationPresent(GetMapping.class) || method.isAnnotationPresent(DeleteMapping.class))
                         .filter(method -> method.isAnnotationPresent(Secured.class))
                         .count();
    assertEquals(2, mapped);
    assertEquals(mapped, secured);
  }

  private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request.with(servletRequest -> {
      servletRequest.setRemoteUser("john");
      return servletRequest;
    })).andReturn().getResponse();
  }

  private static void assertRefused(MockHttpServletResponse response, int status, String code) throws Exception {
    assertEquals(status, response.getStatus());
    assertEquals(code, response.getContentAsString());
    assertNotCached(response);
  }

  private static void assertNotCached(MockHttpServletResponse response) {
    String cacheControl = response.getHeader("Cache-Control");
    assertNotNull(cacheControl);
    assertTrue(cacheControl.contains("no-store"), cacheControl);
    assertTrue(cacheControl.contains("private"), cacheControl);
    assertFalse(cacheControl.contains("public"), cacheControl);
  }

}
