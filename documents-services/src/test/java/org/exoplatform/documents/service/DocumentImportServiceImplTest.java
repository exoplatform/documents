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
package org.exoplatform.documents.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.DocumentImportError;
import org.exoplatform.documents.model.DocumentImport;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.services.organization.User;
import org.exoplatform.services.organization.UserHandler;
import org.exoplatform.services.organization.UserStatus;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;

/**
 * The rules of an import the service holds: who may import, which fields and
 * dates are accepted and what they default to, which accounts are used and
 * under which names, and what is done with the upload. The creation itself is
 * the storage's.
 */
class DocumentImportServiceImplTest {

  private static final Instant      NOW    = Instant.parse("2026-12-22T12:00:00Z");

  private static final String       CALLER = "root";

  /** One identity per user name, so that the storage's arguments compare by instance. */
  private static final Map<String, org.exoplatform.services.security.Identity> IDENTITIES = new HashMap<>();

  private DocumentFileStorage       storage;

  private DocumentFileService       documentFileService;

  private UploadService             uploadService;

  private UserHandler               userHandler;

  private IdentityManager           identityManager;

  private UserACL                   userAcl;

  private DocumentImportServiceImpl service;

  @BeforeEach
  void setUp() throws Exception {
    storage = mock(DocumentFileStorage.class);
    documentFileService = mock(DocumentFileService.class);
    uploadService = mock(UploadService.class);
    OrganizationService organizationService = mock(OrganizationService.class);
    userHandler = mock(UserHandler.class);
    when(organizationService.getUserHandler()).thenReturn(userHandler);
    identityManager = mock(IdentityManager.class);
    userAcl = mock(UserACL.class);
    service = new DocumentImportServiceImpl(storage,
                                            documentFileService,
                                            uploadService,
                                            organizationService,
                                            identityManager,
                                            userAcl,
                                            Clock.fixed(NOW, ZoneOffset.UTC));
    administrator(CALLER);
    account(CALLER, CALLER, true, false);
    account("mary", "mary", true, false);
    account("james", "james", true, false);
    upload("u1", UploadResource.UPLOADED_STATUS);
    when(storage.importDocument(anyString(), anyString(), any(), any(), any(), any(), any())).thenReturn("doc-id");
  }

  @Test
  void aCallerWhoIsNoAdministratorIsRefusedBeforeAnythingOfTheRequestIsRead() {
    when(userAcl.getUserIdentity("john")).thenReturn(new org.exoplatform.services.security.Identity("john"));

    IllegalAccessException refusal = assertThrows(IllegalAccessException.class, () -> service.importDocument(full(), "john"));
    assertThrows(IllegalAccessException.class, () -> service.importDocument(full(), null));

    assertEquals(false, refusal.getMessage().startsWith(DocumentImportError.CODE_PREFIX));
    verifyNoInteractions(storage, uploadService, userHandler, identityManager, documentFileService);
  }

  @Test
  void theDocumentIsImportedWithTheDatesAndTheAccountsSent() throws Exception {
    assertEquals("doc-id", service.importDocument(full(), CALLER));

    ArgumentCaptor<Calendar> created = ArgumentCaptor.forClass(Calendar.class);
    ArgumentCaptor<Calendar> modified = ArgumentCaptor.forClass(Calendar.class);
    verify(storage).importDocument(eq("f1"),
                                   eq("Report.pdf"),
                                   eq(Path.of("/tmp/u1")),
                                   created.capture(),
                                   modified.capture(),
                                   eq(aclIdentity("mary")),
                                   eq(aclIdentity("james")));
    assertEquals(Instant.parse("2019-03-12T09:00:00Z").toEpochMilli(), created.getValue().getTimeInMillis());
    assertEquals(Instant.parse("2021-06-02T08:30:00Z").toEpochMilli(), modified.getValue().getTimeInMillis());
    verify(uploadService).getUploadResource("u1", CALLER);
    verify(uploadService).removeUploadResource("u1", CALLER);
  }

  @Test
  void withNoMetadataTheDocumentIsTheCallersAndDatedNow() throws Exception {
    service.importDocument(new DocumentImport("u1", "f1", "Report.pdf", null, null, null, null), CALLER);

    assertImported(NOW, NOW, CALLER, CALLER);
  }

  @Test
  void aModificationDateSentAloneIsTheCreationDateTooAndTheAuthorIsTheLastModifier() throws Exception {
    service.importDocument(new DocumentImport("u1", "f1", "Report.pdf", "mary", null, null, "1900-05-01T00:00:00Z"), CALLER);

    Instant date = Instant.parse("1900-05-01T00:00:00Z");
    assertImported(date, date, "mary", "mary");
  }

  @Test
  void eachMandatoryFieldIsCheckedBeforeTheUploadIsRead() {
    assertRefused(DocumentImportError.UPLOAD_ID_MANDATORY, new DocumentImport(" ", "f1", "Report.pdf", null, null, null, null));
    assertRefused(DocumentImportError.FOLDER_ID_MANDATORY, new DocumentImport("u1", null, "Report.pdf", null, null, null, null));
    assertRefused(DocumentImportError.NAME_MANDATORY, new DocumentImport("u1", "f1", "", null, null, null, null));
    assertRefused(DocumentImportError.UPLOAD_ID_MANDATORY, null);
    verifyNoInteractions(uploadService);
  }

  @Test
  void theNameIsCheckedByTheStorageBeforeTheUploadIsRead() {
    doThrow(new IllegalArgumentException(DocumentImportError.NAME_INVALID)).when(storage).checkImportName("a/b.pdf");

    assertRefused(DocumentImportError.NAME_INVALID, new DocumentImport("u1", "f1", "a/b.pdf", null, null, null, null));
    verifyNoInteractions(uploadService);
  }

  @Test
  void aDateMustCarryItsZoneAndLieBetweenTheYearOneAndNow() throws Exception {
    for (String date : List.of("2020-01-01T10:00:00", "2020-01-01", "yesterday", "0000-12-31T23:59:59Z", "2026-12-22T12:00:01Z",
                               "-2020-01-01T10:00:00Z")) {
      assertRefused(DocumentImportError.MODIFIED_DATE_INVALID, new DocumentImport("u1", "f1", "Report.pdf", null, null, null, date));
      assertRefused(DocumentImportError.CREATED_DATE_INVALID, new DocumentImport("u1", "f1", "Report.pdf", null, date, null, null));
    }
    verifyNoInteractions(uploadService);

    // Both bounds are included
    service.importDocument(new DocumentImport("u1", "f1", "Report.pdf", null, "0001-01-01T00:00:00Z", null, "2026-12-22T13:00:00+01:00"),
                           CALLER);
    assertImported(OffsetDateTime.of(1, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC).toInstant(), NOW, CALLER, CALLER);
  }

  @Test
  void aDateIsHandedToTheStorageInUtcSoThatTheYearOneInANegativeOffsetStaysTheYearOne() throws Exception {
    service.importDocument(new DocumentImport("u1", "f1", "Report.pdf", null, "0000-12-31T23:00:00-05:00", null, null), CALLER);

    ArgumentCaptor<Calendar> createdDate = ArgumentCaptor.forClass(Calendar.class);
    verify(storage).importDocument(eq("f1"), eq("Report.pdf"), any(), createdDate.capture(), any(), any(), any());
    Calendar created = createdDate.getValue();
    assertEquals(0, created.getTimeZone().getRawOffset());
    assertEquals(java.util.GregorianCalendar.AD, created.get(Calendar.ERA));
    assertEquals(1, created.get(Calendar.YEAR));
    assertEquals(OffsetDateTime.of(1, 1, 1, 4, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli(), created.getTimeInMillis());
  }

  @Test
  void aCreationLaterThanTheModificationIsRefused() {
    assertRefused(DocumentImportError.DATES_INCONSISTENT,
                  new DocumentImport("u1", "f1", "Report.pdf", null, "2021-06-02T08:30:01Z", null, "2021-06-02T08:30:00Z"));
  }

  @Test
  void anUploadThatIsNotTheCallersOrNotCompleteIsNotFound() {
    upload("u2", UploadResource.UPLOADING_STATUS);
    ObjectNotFoundException missing = assertThrows(ObjectNotFoundException.class,
                                                   () -> service.importDocument(new DocumentImport("other", "f1", "Report.pdf", null, null, null, null),
                                                                                CALLER));
    ObjectNotFoundException uploading = assertThrows(ObjectNotFoundException.class,
                                                     () -> service.importDocument(new DocumentImport("u2", "f1", "Report.pdf", null, null, null, null),
                                                                                  CALLER));

    assertEquals(DocumentImportError.UPLOAD_NOT_FOUND, missing.getMessage());
    assertEquals(DocumentImportError.UPLOAD_NOT_FOUND, uploading.getMessage());
    verifyNoInteractions(userHandler);
  }

  @Test
  void theAccountsAreUsedUnderTheirStoredNamesWhateverTheCaseSent() throws Exception {
    account("JDupont", "jdupont", true, false);
    account("JAMES", "james", true, false);

    service.importDocument(new DocumentImport("u1", "f1", "Report.pdf", "JDupont", null, "JAMES", null), CALLER);

    verify(identityManager, never()).getOrCreateUserIdentity("JDupont");
    verify(documentFileService, never()).getAclUserIdentity("JDupont");
    assertImported(NOW, NOW, "jdupont", "james");
  }

  @Test
  void anAuthorWhoIsUnknownDeletedOrDisabledIsRefused() throws Exception {
    account("gone", "gone", true, true);
    account("off", "off", false, false);

    assertRefused(DocumentImportError.AUTHOR_INVALID, new DocumentImport("u1", "f1", "Report.pdf", "nobody", null, null, null));
    assertRefused(DocumentImportError.AUTHOR_INVALID, new DocumentImport("u1", "f1", "Report.pdf", "gone", null, null, null));
    assertRefused(DocumentImportError.AUTHOR_INVALID, new DocumentImport("u1", "f1", "Report.pdf", "off", null, null, null));
    verify(storage, never()).importDocument(anyString(), anyString(), any(), any(), any(), any(), any());
  }

  @Test
  void aDisabledLastModifierIsAcceptedAndAnUnknownOrDeletedOneRefused() throws Exception {
    account("gone", "gone", true, true);
    account("off", "off", false, false);

    assertRefused(DocumentImportError.LAST_MODIFIER_INVALID, new DocumentImport("u1", "f1", "Report.pdf", null, null, "nobody", null));
    assertRefused(DocumentImportError.LAST_MODIFIER_INVALID, new DocumentImport("u1", "f1", "Report.pdf", null, null, "gone", null));

    service.importDocument(new DocumentImport("u1", "f1", "Report.pdf", "mary", null, "off", null), CALLER);
    assertImported(NOW, NOW, "mary", "off");
  }

  @Test
  void theUploadIsKeptWhenTheStorageRefusesAndTheDocumentKeptWhenTheUploadCannotBeDeleted() throws Exception {
    doThrow(new DocumentImportConflictException("old", "report.pdf")).when(storage)
                                                                       .importDocument(anyString(), anyString(), any(), any(), any(), any(), any());
    assertThrows(DocumentImportConflictException.class, () -> service.importDocument(full(), CALLER));
    verify(uploadService, never()).removeUploadResource(anyString(), anyString());

    doReturn("doc-id").when(storage).importDocument(anyString(), anyString(), any(), any(), any(), any(), any());
    doThrow(new IllegalStateException("disk")).when(uploadService).removeUploadResource("u1", CALLER);
    assertEquals("doc-id", service.importDocument(full(), CALLER));
  }

  @Test
  void theStepsRunInTheOrderOfTheSpecification() throws Exception {
    service.importDocument(full(), CALLER);

    InOrder order = inOrder(userAcl, storage, uploadService, userHandler, documentFileService);
    order.verify(userAcl).getUserIdentity(CALLER);
    order.verify(storage).checkImportName("Report.pdf");
    order.verify(uploadService).getUploadResource("u1", CALLER);
    order.verify(userHandler).findUserByName("mary", UserStatus.ANY);
    order.verify(documentFileService).getAclUserIdentity("mary");
    order.verify(storage).importDocument(anyString(), anyString(), any(), any(), any(), any(), any());
    order.verify(uploadService).removeUploadResource("u1", CALLER);
  }

  private static DocumentImport full() {
    return new DocumentImport("u1", "f1", "Report.pdf", "mary", "2019-03-12T10:00:00+01:00", "james", "2021-06-02T08:30:00Z");
  }

  private void assertImported(Instant created, Instant modified, String author, String modifier) throws Exception {
    ArgumentCaptor<Calendar> createdDate = ArgumentCaptor.forClass(Calendar.class);
    ArgumentCaptor<Calendar> modifiedDate = ArgumentCaptor.forClass(Calendar.class);
    verify(storage).importDocument(eq("f1"),
                                   eq("Report.pdf"),
                                   any(),
                                   createdDate.capture(),
                                   modifiedDate.capture(),
                                   eq(aclIdentity(author)),
                                   eq(aclIdentity(modifier)));
    assertEquals(created.toEpochMilli(), createdDate.getValue().getTimeInMillis());
    assertEquals(modified.toEpochMilli(), modifiedDate.getValue().getTimeInMillis());
  }

  private void assertRefused(String code, DocumentImport documentImport) {
    IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                    () -> service.importDocument(documentImport, CALLER));
    assertEquals(code, refusal.getMessage());
  }

  private void administrator(String username) {
    org.exoplatform.services.security.Identity identity = mock(org.exoplatform.services.security.Identity.class);
    when(userAcl.getAdminGroups()).thenReturn("/platform/administrators");
    when(identity.isMemberOf("/platform/administrators")).thenReturn(true);
    when(userAcl.getUserIdentity(username)).thenReturn(identity);
  }

  private void account(String sentName, String storedName, boolean enabled, boolean deleted) throws Exception {
    User user = mock(User.class);
    when(user.getUserName()).thenReturn(storedName);
    when(userHandler.findUserByName(sentName, UserStatus.ANY)).thenReturn(user);
    Identity identity = new Identity(storedName);
    identity.setRemoteId(storedName);
    identity.setEnable(enabled);
    identity.setDeleted(deleted);
    when(identityManager.getOrCreateUserIdentity(storedName)).thenReturn(identity);
    when(documentFileService.getAclUserIdentity(storedName)).thenReturn(aclIdentity(storedName));
  }

  private void upload(String uploadId, int status) {
    UploadResource upload = new UploadResource(uploadId);
    upload.setStatus(status);
    upload.setStoreLocation("/tmp/" + uploadId);
    when(uploadService.getUploadResource(uploadId, CALLER)).thenReturn(upload);
  }

  private static org.exoplatform.services.security.Identity aclIdentity(String username) {
    return IDENTITIES.computeIfAbsent(username, org.exoplatform.services.security.Identity::new);
  }

}
