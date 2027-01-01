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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.annotation.Secured;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.DocumentImportError;
import org.exoplatform.documents.model.DocumentImport;
import org.exoplatform.documents.service.DocumentImportConflictException;
import org.exoplatform.documents.service.DocumentImportService;

/**
 * The import entry, as the dispatcher serves it: what it gives the service,
 * how each refusal of the service is told, and that no answer is kept by a
 * cache. The rules of the import are the service's to decide and to test.
 */
class DocumentImportRestTest {

  private static final String   BODY = "{\"uploadId\":\"u1\",\"folderId\":\"f1\",\"name\":\"Report.pdf\",\"author\":\"mary\","
      + "\"createdDate\":\"2019-03-12T10:00:00+01:00\",\"lastModifier\":\"james\",\"modifiedDate\":\"2021-06-02T08:30:00Z\"}";

  private DocumentImportService service;

  private MockMvc               mvc;

  @BeforeEach
  void setUp() {
    service = mock(DocumentImportService.class);
    mvc = MockMvcBuilders.standaloneSetup(new DocumentImportRest(service)).build();
  }

  @Test
  void theEntryIsServedToAdministratorsUnderTheDocumentImportsPath() throws Exception {
    assertEquals(List.of("/document-imports"), List.of(DocumentImportRest.class.getAnnotation(RequestMapping.class).value()));
    Secured secured = DocumentImportRest.class.getMethod("importDocument",
                                                         jakarta.servlet.http.HttpServletRequest.class,
                                                         org.exoplatform.documents.rest.model.DocumentImportEntity.class)
                                              .getAnnotation(Secured.class);
    assertEquals(List.of("administrators"), List.of(secured.value()));
  }

  @Test
  void theDocumentIsImportedWithEveryFieldSentAndItsIdIsAnsweredWith201() throws Exception {
    when(service.importDocument(any(), anyString())).thenReturn("doc-id");

    MockHttpServletResponse response = call(BODY);

    assertEquals(201, response.getStatus());
    assertNotCached(response);
    assertEquals("{\"id\":\"doc-id\"}", response.getContentAsString());
    verify(service).importDocument(new DocumentImport("u1",
                                                      "f1",
                                                      "Report.pdf",
                                                      "mary",
                                                      "2019-03-12T10:00:00+01:00",
                                                      "james",
                                                      "2021-06-02T08:30:00Z"),
                                   "root");
  }

  @Test
  void aRequestWithNoBodyReachesTheServiceAsARequestWithNoFieldAndIsRefusedWithItsCode() throws Exception {
    doThrow(new IllegalArgumentException(DocumentImportError.UPLOAD_ID_MANDATORY)).when(service).importDocument(any(), anyString());

    MockHttpServletResponse response = call("");

    assertEquals(400, response.getStatus());
    assertEquals(DocumentImportError.UPLOAD_ID_MANDATORY, response.getContentAsString());
    assertNotCached(response);
    verify(service).importDocument(new DocumentImport(), "root");
  }

  @Test
  void aFieldTheImportDoesntKnowIsRefusedWithItsCodeBeforeTheService() throws Exception {
    MockHttpServletResponse response = call("{\"uploadId\":\"u1\",\"folderId\":\"f1\",\"name\":\"Report.pdf\",\"auhtor\":\"mary\"}");

    assertEquals(400, response.getStatus());
    assertEquals(DocumentImportError.FIELD_UNKNOWN, response.getContentAsString());
    assertNotCached(response);
    verifyNoInteractions(service);
  }

  @Test
  void eachRefusalIsToldByTheStatusOfItsKindWithItsCode() throws Exception {
    assertAnswered(400, DocumentImportError.DATES_INCONSISTENT, new IllegalArgumentException(DocumentImportError.DATES_INCONSISTENT));
    assertAnswered(403, DocumentImportError.AUTHOR_CANNOT_ADD, new IllegalAccessException(DocumentImportError.AUTHOR_CANNOT_ADD));
    assertAnswered(404, DocumentImportError.UPLOAD_NOT_FOUND, new ObjectNotFoundException(DocumentImportError.UPLOAD_NOT_FOUND));
  }

  @Test
  void aCallerWhoIsNoAdministratorIsRefusedWithNoBody() throws Exception {
    assertAnswered(403, "", new IllegalAccessException("User root is no administrator of the platform"));
  }

  @Test
  void anExceptionThatIsNoRefusalOfTheImportIsAFailureOfTheServerWhoseTextIsNeverSent() throws Exception {
    assertAnswered(500, DocumentImportError.UNEXPECTED, new IllegalStateException("/Groups/spaces/secret could not be read"));
    assertAnswered(500, DocumentImportError.UNEXPECTED, new IllegalArgumentException("Unknown property /Groups/spaces/secret"));
    assertAnswered(500, DocumentImportError.UNEXPECTED, new ObjectNotFoundException("Node /Groups/spaces/secret"));
  }

  @Test
  void aConflictIsAnsweredWith409AndTheExistingItemOnlyWhenItIsGiven() throws Exception {
    doThrow(new DocumentImportConflictException("old-id", "report.PDF")).when(service).importDocument(any(), anyString());
    MockHttpServletResponse response = call(BODY);
    assertEquals(409, response.getStatus());
    assertNotCached(response);
    assertEquals("{\"code\":\"documents.import.nameExists\",\"existingId\":\"old-id\",\"existingTitle\":\"report.PDF\"}",
                 response.getContentAsString());

    doThrow(new DocumentImportConflictException(null, null)).when(service).importDocument(any(), anyString());
    response = call(BODY);
    assertEquals(409, response.getStatus());
    assertNotCached(response);
    assertEquals("{\"code\":\"documents.import.nameExists\"}", response.getContentAsString());
    assertFalse(response.getContentAsString().contains("existingId"));
  }

  private void assertAnswered(int status, String body, Exception refusal) throws Exception {
    doThrow(refusal).when(service).importDocument(any(), anyString());
    MockHttpServletResponse response = call(BODY);
    assertEquals(status, response.getStatus(), body);
    assertEquals(body, response.getContentAsString());
    assertNotCached(response);
  }

  private MockHttpServletResponse call(String body) throws Exception {
    return mvc.perform(post("/document-imports").contentType(MediaType.APPLICATION_JSON).content(body).with(request -> {
      request.setRemoteUser("root");
      return request;
    })).andReturn().getResponse();
  }

  private static void assertNotCached(MockHttpServletResponse response) {
    String cacheControl = response.getHeader("Cache-Control");
    assertTrue(cacheControl != null && cacheControl.contains("no-store") && cacheControl.contains("private"), cacheControl);
  }

}
