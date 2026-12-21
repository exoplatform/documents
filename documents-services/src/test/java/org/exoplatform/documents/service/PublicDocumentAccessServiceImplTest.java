package org.exoplatform.documents.service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.PublicLinkAccess;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.DownloadItem;
import org.exoplatform.documents.model.NodePermission;
import org.exoplatform.documents.model.PublicDocumentAccess;
import org.exoplatform.documents.model.PublicDocumentInfo;
import org.exoplatform.documents.model.PublicLinkChange;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.PublicDocumentAccessStorage;
import org.exoplatform.web.security.codec.AbstractCodec;
import org.exoplatform.web.security.codec.CodecInitializer;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.junit.MockitoJUnitRunner;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Date;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

@RunWith(MockitoJUnitRunner.Silent.class)
public class PublicDocumentAccessServiceImplTest {

  private PublicDocumentAccessStorage publicDocumentAccessStorage;

  private DocumentFileStorage         documentFileStorage;

  private PublicDocumentAccessService publicDocumentAccessService;

  private AbstractCodec               codec;

  private DocumentFileService         documentFileService;

  @Before
  public void setUp() throws Exception {
    publicDocumentAccessStorage = mock(PublicDocumentAccessStorage.class);
    documentFileStorage = mock(DocumentFileStorage.class);
    documentFileService = mock(DocumentFileService.class);
    codec = mock(AbstractCodec.class);
    CodecInitializer codecInitializer = mock(CodecInitializer.class);
    when(codecInitializer.getCodec()).thenReturn(codec);
    publicDocumentAccessService = new PublicDocumentAccessServiceImpl(publicDocumentAccessStorage,
                                                                      documentFileStorage,
                                                                      documentFileService,
                                                                      codecInitializer);
  }

  @Test
  public void createDocumentPublicAccess() throws Exception {
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    publicDocumentAccess.setId(1L);
    publicDocumentAccess.setNodeId("123");
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(publicDocumentAccess);
    when(publicDocumentAccessStorage.savePublicDocumentAccess(any(), anyLong())).thenReturn(publicDocumentAccess);
    publicDocumentAccessService.createDocumentPublicAccess(1L, "123", "12345678", new Date().getTime(), false);
    verify(documentFileService).checkCanCreatePublicLink("123", 1L);
    verify(publicDocumentAccessStorage).savePublicDocumentAccess(any(), anyLong());
  }

  /**
   * The link records the user who creates it, and another user who saves the
   * link again leaves its creator unchanged: a folder link is archived with the
   * creator's rights. A link that records no creator takes the user who saves
   * it.
   */
  @Test
  public void createDocumentPublicAccessKeepsTheFirstCreator() throws Exception {
    ArgumentCaptor<PublicDocumentAccess> saved = ArgumentCaptor.forClass(PublicDocumentAccess.class);
    when(publicDocumentAccessStorage.savePublicDocumentAccess(saved.capture(), anyLong())).thenAnswer(invocation -> invocation.getArgument(0));

    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(null);
    publicDocumentAccessService.createPublicDocumentAccess(5L, "123", null, 0L, false);
    assertEquals(Long.valueOf(0L), saved.getValue().getId());
    assertEquals(Long.valueOf(5L), saved.getValue().getCreatorId());

    PublicDocumentAccess existing = new PublicDocumentAccess(9L, "123", null, null, null);
    existing.setCreatorId(5L);
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(existing);
    publicDocumentAccessService.createPublicDocumentAccess(7L, "123", null, 0L, false);
    assertEquals(Long.valueOf(9L), saved.getValue().getId());
    assertEquals(Long.valueOf(5L), saved.getValue().getCreatorId());
    verify(publicDocumentAccessStorage).savePublicDocumentAccess(saved.getValue(), 7L);

    PublicDocumentAccess legacy = new PublicDocumentAccess(11L, "456", null, null, null);
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("456")).thenReturn(legacy);
    publicDocumentAccessService.createPublicDocumentAccess(7L, "456", null, 0L, false);
    assertEquals(Long.valueOf(11L), saved.getValue().getId());
    assertEquals(Long.valueOf(7L), saved.getValue().getCreatorId());
  }

  @Test
  public void getDocumentPublicAccess() {
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    publicDocumentAccess.setEncodedPassword("encoded");
    when(codec.decode("encoded")).thenReturn("decoded");
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(publicDocumentAccess);
    publicDocumentAccessService.getPublicDocumentAccess("123");
    verify(publicDocumentAccessStorage, times(1)).getPublicDocumentAccessByNodeId("123");
  }

  @Test
  public void isAccessExpired() {
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    Date expiration = new Date(new Date().getTime() + (1000 * 60 * 60 * 24));
    publicDocumentAccess.setExpirationDate(expiration);
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(null, publicDocumentAccess);
    assertTrue(publicDocumentAccessService.isPublicDocumentAccessExpired("123"));
    assertFalse(publicDocumentAccessService.isPublicDocumentAccessExpired("123"));
  }

  private String generatePasswordHash(String password) throws NoSuchMethodException,
                                                       InvocationTargetException,
                                                       IllegalAccessException {
    Method generatePasswordHash = publicDocumentAccessService.getClass().getDeclaredMethod("generatePasswordHash", String.class);
    generatePasswordHash.setAccessible(true);
    return (String) generatePasswordHash.invoke(publicDocumentAccessService, password);
  }

  @Test
  public void isPublicDocumentAccessValid() throws InvocationTargetException, NoSuchMethodException, IllegalAccessException {
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    publicDocumentAccess.setPasswordHashKey(generatePasswordHash("12345678"));
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(publicDocumentAccess);
    assertFalse(publicDocumentAccessService.isDocumentPublicAccessValid("123", "123456"));
    assertTrue(publicDocumentAccessService.isDocumentPublicAccessValid("123", "12345678"));
  }

  @Test
  public void hasPublicLink() {
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(null, new PublicDocumentAccess());
    assertFalse(publicDocumentAccessService.hasDocumentPublicAccess("123"));
    assertTrue(publicDocumentAccessService.hasDocumentPublicAccess("123"));
  }

  @Test
  public void getPublicDocumentInfoWithoutPublicLinkReadsNothingOfTheDocument() {
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(null);
    assertThrows(ObjectNotFoundException.class, () -> publicDocumentAccessService.getPublicDocumentInfo("123"));
    verifyNoInteractions(documentFileStorage);
  }

  @Test
  public void getPublicDocumentInfoWithLockedLinkReadsTheLinkOnceAndNoContent() throws ObjectNotFoundException {
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    publicDocumentAccess.setNodeId("123");
    publicDocumentAccess.setPasswordHashKey("100:salt:hash");
    publicDocumentAccess.setEncodedPassword("encoded");
    publicDocumentAccess.setExpirationDate(new Date(System.currentTimeMillis() + 86400000L));
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(publicDocumentAccess);
    when(documentFileStorage.getDocumentDownloadInfo("123")).thenReturn(new DownloadItem("123",
                                                                                         "document.pdf",
                                                                                         null,
                                                                                         "application/pdf"));

    PublicDocumentInfo publicDocumentInfo = publicDocumentAccessService.getPublicDocumentInfo("123");

    assertEquals("document.pdf", publicDocumentInfo.getDocumentName());
    assertEquals("application/pdf", publicDocumentInfo.getMimeType());
    assertTrue(publicDocumentInfo.isAccessLocked());
    assertFalse(publicDocumentInfo.isAccessExpired());
    verify(publicDocumentAccessStorage, times(1)).getPublicDocumentAccessByNodeId("123");
    verify(codec, never()).decode(anyString());
    verify(documentFileStorage, never()).getDocumentDownloadItem(anyString());
    verify(documentFileStorage, never()).openDocumentDownload(anyString());
  }

  @Test
  public void getPublicDocumentInfoWithExpiredLinkWithoutPassword() throws ObjectNotFoundException {
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    publicDocumentAccess.setNodeId("123");
    publicDocumentAccess.setExpirationDate(new Date(System.currentTimeMillis() - 86400000L));
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(publicDocumentAccess);
    when(documentFileStorage.getDocumentDownloadInfo("123")).thenReturn(new DownloadItem("123", "folder", null, null));

    PublicDocumentInfo publicDocumentInfo = publicDocumentAccessService.getPublicDocumentInfo("123");

    assertEquals("folder", publicDocumentInfo.getDocumentName());
    assertNull(publicDocumentInfo.getMimeType());
    assertFalse(publicDocumentInfo.isAccessLocked());
    assertTrue(publicDocumentInfo.isAccessExpired());
  }

  @Test
  public void getPublicDocumentInfoWithLinkWithoutExpirationDate() throws ObjectNotFoundException {
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    publicDocumentAccess.setNodeId("123");
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(publicDocumentAccess);
    when(documentFileStorage.getDocumentDownloadInfo("123")).thenReturn(new DownloadItem("123", "document.pdf", null, null));
    assertFalse(publicDocumentAccessService.getPublicDocumentInfo("123").isAccessExpired());
  }

  @Test
  public void getPublicDocumentInfoWithLinkOfAMissingDocument() {
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(new PublicDocumentAccess());
    when(documentFileStorage.getDocumentDownloadInfo("123")).thenReturn(null);
    assertThrows(ObjectNotFoundException.class, () -> publicDocumentAccessService.getPublicDocumentInfo("123"));
  }

  @Test
  public void getPublicDocumentInfoWithoutId() {
    assertThrows(IllegalArgumentException.class, () -> publicDocumentAccessService.getPublicDocumentInfo(null));
    verifyNoInteractions(publicDocumentAccessStorage, documentFileStorage);
  }

  @Test
  @SuppressWarnings("removal")
  public void revokePublicAccess() {
    publicDocumentAccessService.revokeDocumentPublicAccess("123");
    verify(publicDocumentAccessStorage, times(1)).removePublicDocumentAccess("123");
  }

  private void givenLinkWithoutPassword(String documentId) {
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    publicDocumentAccess.setNodeId(documentId);
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId(documentId)).thenReturn(publicDocumentAccess);
    when(documentFileStorage.getDocumentDownloadInfo(documentId)).thenReturn(new DownloadItem(documentId, "document.pdf", null, null));
  }

  @Test
  public void linkOfADocumentInTheTrashHasNoPublicDocumentInfo() {
    givenLinkWithoutPassword("123");
    when(documentFileStorage.isDocumentInTrash("123")).thenReturn(true);

    assertThrows(ObjectNotFoundException.class, () -> publicDocumentAccessService.getPublicDocumentInfo("123"));
    verify(documentFileStorage, never()).getDocumentDownloadInfo("123");
  }

  @Test
  public void linkOfADocumentInTheTrashIsReportedAsExpiredAndInvalid() {
    givenLinkWithoutPassword("123");
    when(documentFileStorage.isDocumentInTrash("123")).thenReturn(true);

    assertTrue(publicDocumentAccessService.isPublicDocumentAccessExpired("123"));
    assertFalse(publicDocumentAccessService.isDocumentPublicAccessValid("123", null));
  }

  @Test
  public void linkIsActiveAgainOnceItsDocumentIsRestored() throws ObjectNotFoundException {
    givenLinkWithoutPassword("123");
    when(documentFileStorage.isDocumentInTrash("123")).thenReturn(true, false);

    assertTrue(publicDocumentAccessService.isPublicDocumentAccessExpired("123"));
    assertFalse(publicDocumentAccessService.isPublicDocumentAccessExpired("123"));
    assertTrue(publicDocumentAccessService.isDocumentPublicAccessValid("123", null));
    assertEquals("document.pdf", publicDocumentAccessService.getPublicDocumentInfo("123").getDocumentName());
    verify(publicDocumentAccessStorage, never()).removePublicDocumentAccess(anyString());
  }

  @Test
  public void linkOfADocumentOutsideTheTrashIsUnchanged() throws ObjectNotFoundException {
    givenLinkWithoutPassword("123");
    when(documentFileStorage.isDocumentInTrash("123")).thenReturn(false);

    assertFalse(publicDocumentAccessService.isPublicDocumentAccessExpired("123"));
    assertTrue(publicDocumentAccessService.isDocumentPublicAccessValid("123", null));
    PublicDocumentInfo info = publicDocumentAccessService.getPublicDocumentInfo("123");
    assertEquals("document.pdf", info.getDocumentName());
    assertFalse(info.isAccessExpired());
  }

  @Test
  public void linkOwnerStillReadsTheLinkOfADocumentInTheTrash() {
    givenLinkWithoutPassword("123");
    when(documentFileStorage.isDocumentInTrash("123")).thenReturn(true);

    assertNotNull(publicDocumentAccessService.getPublicDocumentAccess("123"));
    assertTrue(publicDocumentAccessService.hasDocumentPublicAccess("123"));
  }

  @Test
  public void createPublicAccessRefusedWhenTheSpaceRefusesTheUser() throws IllegalAccessException {
    doThrow(refusal(DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION)).when(documentFileService)
                                                                              .checkCanCreatePublicLink("123", 1L);

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> publicDocumentAccessService.createDocumentPublicAccess(1L,
                                                                                                                        "123",
                                                                                                                        null,
                                                                                                                        0L,
                                                                                                                        false));

    assertEquals(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED, refusal.getMessageCode());
    verify(publicDocumentAccessStorage, never()).savePublicDocumentAccess(any(), anyLong());
  }

  /**
   * "Keep documents inside the space" refuses the link ahead of the method's
   * catch-all: the refusal reaches the caller with its code, instead of an
   * error logged and a null link.
   */
  @Test
  public void createPublicAccessRefusedWhenTheSpaceKeepsItsDocumentsInside() throws IllegalAccessException {
    doThrow(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_PUBLIC_LINK,
                                                7L,
                                                "123",
                                                DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION)).when(documentFileService)
                                                                                                           .checkCanCreatePublicLink("123",
                                                                                                                                     1L);

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> publicDocumentAccessService.createDocumentPublicAccess(1L,
                                                                                                                        "123",
                                                                                                                        null,
                                                                                                                        0L,
                                                                                                                        false));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_PUBLIC_LINK, refusal.getMessageCode());
    assertEquals(DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION, refusal.getAction());
    verify(publicDocumentAccessStorage, never()).getPublicDocumentAccessByNodeId(anyString());
    verify(publicDocumentAccessStorage, never()).savePublicDocumentAccess(any(), anyLong());
  }

  @Test
  @SuppressWarnings("removal")
  public void theDeprecatedCreationThrowsARefusalUnchecked() throws IllegalAccessException {
    doThrow(refusal(DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION)).when(documentFileService)
                                                                              .checkCanCreatePublicLink("123", 1L);

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> publicDocumentAccessService.createPublicDocumentAccess(1L,
                                                                                                              "123",
                                                                                                              null,
                                                                                                              0L,
                                                                                                              false));

    assertTrue(refusal.getCause() instanceof DocumentSharingRefusedException);
    verify(publicDocumentAccessStorage, never()).savePublicDocumentAccess(any(), anyLong());
  }

  @Test
  public void revokePublicAccessOnBehalfOfAnAllowedUser() throws IllegalAccessException {
    publicDocumentAccessService.revokeDocumentPublicAccess("123", 1L);

    verify(documentFileService).checkCanManageAccess("123", 1L, DocumentSharingRefusedException.REVOKE_PUBLIC_LINK_ACTION);
    verify(publicDocumentAccessStorage).removePublicDocumentAccess("123");
  }

  @Test
  public void revokePublicAccessRefusedWhenTheSpaceRefusesTheUser() throws IllegalAccessException {
    doThrow(refusal(DocumentSharingRefusedException.REVOKE_PUBLIC_LINK_ACTION)).when(documentFileService)
                                                                              .checkCanManageAccess("123",
                                                                                                    1L,
                                                                                                    DocumentSharingRefusedException.REVOKE_PUBLIC_LINK_ACTION);

    assertThrows(DocumentSharingRefusedException.class, () -> publicDocumentAccessService.revokeDocumentPublicAccess("123", 1L));

    verify(publicDocumentAccessStorage, never()).removePublicDocumentAccess(anyString());
  }

  /**
   * A member who saves an access that takes their own edit right away, and
   * turns the link off in the same save, has the link revoked: every refusal
   * is decided before anything is written, the link is revoked before
   * the access is written, and this method does not ask for the edit right
   * after its checks (a mocked edit check answers false).
   */
  @Test
  public void updateDocumentAccessRevokesTheLinkBeforeAnAccessThatTakesTheUsersEditRight() throws IllegalAccessException {
    NodePermission permissions = new NodePermission();

    publicDocumentAccessService.updateDocumentAccess("123", permissions, new PublicLinkChange(false, null, 0L, false), 1L);

    InOrder inOrder = inOrder(documentFileService, publicDocumentAccessStorage);
    inOrder.verify(documentFileService).checkCanUpdatePermissions("123", permissions, 1L);
    inOrder.verify(publicDocumentAccessStorage).removePublicDocumentAccess("123");
    inOrder.verify(documentFileService).updatePermissions("123", permissions, 1L);
    verify(publicDocumentAccessStorage, never()).savePublicDocumentAccess(any(), anyLong());
  }

  /**
   * A space that keeps its documents inside refuses a link, not its removal:
   * a link turned off is revoked there with the access, and the link's
   * refusal is never asked.
   */
  @Test
  public void updateDocumentAccessRevokesTheLinkOfASpaceThatRefusesLinks() throws IllegalAccessException {
    NodePermission permissions = new NodePermission();
    doThrow(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_PUBLIC_LINK,
                                                7L,
                                                "123",
                                                DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION)).when(documentFileService)
                                                                                                          .checkCanCreatePublicLink("123", 1L);

    publicDocumentAccessService.updateDocumentAccess("123", permissions, new PublicLinkChange(false, null, 0L, false), 1L);

    verify(publicDocumentAccessStorage).removePublicDocumentAccess("123");
    verify(documentFileService).updatePermissions("123", permissions, 1L);
    verify(documentFileService, never()).checkCanCreatePublicLink(anyString(), anyLong());
  }

  /**
   * The space's refusal of a link is decided again just before the link is
   * written: a space that starts keeping its documents inside while the access
   * is saved gets no link, the access staying saved.
   */
  @Test
  public void updateDocumentAccessDecidesTheLinkRefusalAgainBeforeWritingIt() throws IllegalAccessException {
    NodePermission permissions = new NodePermission();
    doNothing().doThrow(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_PUBLIC_LINK,
                                                            7L,
                                                            "123",
                                                            DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION))
               .when(documentFileService)
               .checkCanCreatePublicLink("123", 1L);

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> publicDocumentAccessService.updateDocumentAccess("123",
                                                                                                                  permissions,
                                                                                                                  new PublicLinkChange(true,
                                                                                                                                       null,
                                                                                                                                       0L,
                                                                                                                                       false),
                                                                                                                  1L));

    assertEquals(DocumentSharingRefusedException.KEPT_INSIDE_PUBLIC_LINK, refusal.getMessageCode());
    verify(documentFileService).updatePermissions("123", permissions, 1L);
    verify(publicDocumentAccessStorage, never()).savePublicDocumentAccess(any(), anyLong());
  }

  /**
   * A revoke that fails writes nothing: the access is not saved, and the user,
   * who still holds the edit right, can save again.
   */
  @Test
  public void updateDocumentAccessWritesNothingWhenTheRevokeFails() throws IllegalAccessException {
    doThrow(new IllegalStateException("not removed")).when(publicDocumentAccessStorage).removePublicDocumentAccess("123");

    assertThrows(IllegalStateException.class,
                 () -> publicDocumentAccessService.updateDocumentAccess("123",
                                                                        new NodePermission(),
                                                                        new PublicLinkChange(false, null, 0L, false),
                                                                        1L));

    verify(documentFileService, never()).updatePermissions(anyString(), any(), anyLong());
  }

  /**
   * The same save with the link on creates it, after the access, with the
   * options asked and the saving user as its creator.
   */
  @Test
  public void updateDocumentAccessCreatesTheLinkAfterAnAccessThatTakesTheUsersEditRight() throws IllegalAccessException {
    NodePermission permissions = new NodePermission();
    long expirationDate = new Date().getTime() + 86400000L;
    ArgumentCaptor<PublicDocumentAccess> saved = ArgumentCaptor.forClass(PublicDocumentAccess.class);
    when(publicDocumentAccessStorage.savePublicDocumentAccess(saved.capture(), anyLong())).thenAnswer(invocation -> invocation.getArgument(0));

    publicDocumentAccessService.updateDocumentAccess("123", permissions, new PublicLinkChange(true, null, expirationDate, false), 1L);

    InOrder inOrder = inOrder(documentFileService, publicDocumentAccessStorage);
    inOrder.verify(documentFileService).checkCanUpdatePermissions("123", permissions, 1L);
    inOrder.verify(documentFileService).checkCanCreatePublicLink("123", 1L);
    inOrder.verify(documentFileService).updatePermissions("123", permissions, 1L);
    inOrder.verify(documentFileService).checkCanCreatePublicLink("123", 1L);
    inOrder.verify(publicDocumentAccessStorage).savePublicDocumentAccess(any(), eq(1L));
    assertEquals("123", saved.getValue().getNodeId());
    assertEquals(new Date(expirationDate), saved.getValue().getExpirationDate());
    assertEquals(Long.valueOf(1L), saved.getValue().getCreatorId());
    assertNull(saved.getValue().getPasswordHashKey());
    verify(publicDocumentAccessStorage, never()).removePublicDocumentAccess(anyString());
  }

  @Test
  public void updateDocumentAccessWritesNothingForAUserWhoCannotEdit() throws IllegalAccessException {
    doThrow(new IllegalAccessException("cannot edit")).when(documentFileService).checkCanUpdatePermissions(eq("123"), any(), eq(1L));

    assertThrows(IllegalAccessException.class,
                 () -> publicDocumentAccessService.updateDocumentAccess("123",
                                                                        new NodePermission(),
                                                                        new PublicLinkChange(false, null, 0L, false),
                                                                        1L));

    verifyNothingWritten();
  }

  /**
   * An access the space refuses (here, a share outside a space that keeps its
   * documents inside, with the link turned off in the same save) is refused
   * before anything is written: the link is not revoked.
   */
  @Test
  public void updateDocumentAccessWritesNothingWhenTheAccessIsRefused() throws IllegalAccessException {
    doThrow(new DocumentSharingRefusedException(DocumentSharingRefusedException.KEPT_INSIDE_SHARE,
                                                7L,
                                                "123",
                                                DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION)).when(documentFileService)
                                                                                                           .checkCanUpdatePermissions(eq("123"),
                                                                                                                                      any(),
                                                                                                                                      eq(1L));

    DocumentSharingRefusedException refusal = assertThrows(DocumentSharingRefusedException.class,
                                                           () -> publicDocumentAccessService.updateDocumentAccess("123",
                                                                                                                  new NodePermission(),
                                                                                                                  new PublicLinkChange(false,
                                                                                                                                       null,
                                                                                                                                       0L,
                                                                                                                                       false),
                                                                                                                  1L));

    assertEquals(DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION, refusal.getAction());
    verifyNothingWritten();
  }

  @Test
  public void updateDocumentAccessWritesNothingWhenTheSpaceRefusesTheLink() throws IllegalAccessException {
    doThrow(refusal(DocumentSharingRefusedException.CREATE_PUBLIC_LINK_ACTION)).when(documentFileService)
                                                                              .checkCanCreatePublicLink("123", 1L);

    assertThrows(DocumentSharingRefusedException.class,
                 () -> publicDocumentAccessService.updateDocumentAccess("123",
                                                                        new NodePermission(),
                                                                        new PublicLinkChange(true, null, 0L, false),
                                                                        1L));

    verifyNothingWritten();
  }

  /**
   * An access the service refuses, or cannot save, creates no link.
   */
  @Test
  public void updateDocumentAccessCreatesNoLinkWhenTheAccessIsNotSaved() throws IllegalAccessException {
    NodePermission permissions = new NodePermission();
    doThrow(refusal(DocumentSharingRefusedException.CHANGE_PERMISSIONS_ACTION)).when(documentFileService)
                                                                              .updatePermissions("123", permissions, 1L);

    assertThrows(DocumentSharingRefusedException.class,
                 () -> publicDocumentAccessService.updateDocumentAccess("123",
                                                                        permissions,
                                                                        new PublicLinkChange(true, null, 0L, false),
                                                                        1L));
    doThrow(new IllegalStateException("not saved")).when(documentFileService).updatePermissions("123", permissions, 1L);
    assertThrows(IllegalStateException.class,
                 () -> publicDocumentAccessService.updateDocumentAccess("123",
                                                                        permissions,
                                                                        new PublicLinkChange(true, null, 0L, false),
                                                                        1L));

    verify(publicDocumentAccessStorage, never()).savePublicDocumentAccess(any(), anyLong());
    verify(publicDocumentAccessStorage, never()).removePublicDocumentAccess(anyString());
  }

  /**
   * A save that does not carry the link's state saves the access alone.
   */
  @Test
  public void updateDocumentAccessWithoutLinkStateLeavesTheLink() throws IllegalAccessException {
    NodePermission permissions = new NodePermission();

    publicDocumentAccessService.updateDocumentAccess("123", permissions, null, 1L);

    verify(documentFileService).updatePermissions("123", permissions, 1L);
    verify(documentFileService, never()).checkCanCreatePublicLink(anyString(), anyLong());
    verify(publicDocumentAccessStorage, never()).savePublicDocumentAccess(any(), anyLong());
    verify(publicDocumentAccessStorage, never()).removePublicDocumentAccess(anyString());
  }

  /**
   * A link that could not be written is reported to the caller, never
   * answered as saved.
   */
  @Test
  public void updateDocumentAccessReportsALinkThatCouldNotBeWritten() throws IllegalAccessException {
    when(publicDocumentAccessStorage.savePublicDocumentAccess(any(), anyLong())).thenThrow(new IllegalArgumentException("not saved"));

    assertThrows(IllegalArgumentException.class,
                 () -> publicDocumentAccessService.updateDocumentAccess("123",
                                                                        new NodePermission(),
                                                                        new PublicLinkChange(true, null, 0L, false),
                                                                        1L));
  }

  private void verifyNothingWritten() throws IllegalAccessException {
    verify(documentFileService, never()).updatePermissions(anyString(), any(), anyLong());
    verify(publicDocumentAccessStorage, never()).savePublicDocumentAccess(any(), anyLong());
    verify(publicDocumentAccessStorage, never()).removePublicDocumentAccess(anyString());
  }

  /**
   * While its space keeps its documents inside, a document's public link is
   * answered as no link, whatever the link's state: valid, expired or locked.
   * Nothing of the document is read for the public link page.
   */
  @Test
  public void aLinkOfADocumentKeptInsideItsSpaceServesNothing() throws ObjectNotFoundException {
    when(documentFileService.isKeptInsideSpace("123")).thenReturn(true);
    for (PublicDocumentAccess link : java.util.List.of(new PublicDocumentAccess(1L, "123", null, null, null),
                                                       new PublicDocumentAccess(2L, "123", null, null, new Date(0)),
                                                       new PublicDocumentAccess(3L, "123", "1000:00:00", "encoded", null))) {
      when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(link);

      assertTrue(publicDocumentAccessService.isPublicDocumentAccessExpired("123"));
      assertFalse(publicDocumentAccessService.isDocumentPublicAccessValid("123", "password"));
      assertThrows(ObjectNotFoundException.class, () -> publicDocumentAccessService.getPublicDocumentInfo("123"));
    }
    verify(documentFileStorage, never()).getDocumentDownloadInfo(anyString());
  }

  @Test
  public void aLinkOfADocumentWhoseSpaceLetsItServeIsServed() throws ObjectNotFoundException {
    when(documentFileService.isKeptInsideSpace("123")).thenReturn(false);
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(new PublicDocumentAccess(1L,
                                                                                                                 "123",
                                                                                                                 null,
                                                                                                                 null,
                                                                                                                 null));
    when(documentFileStorage.getDocumentDownloadInfo("123")).thenReturn(new DownloadItem("123", "document.pdf", null, null));

    assertFalse(publicDocumentAccessService.isPublicDocumentAccessExpired("123"));
    assertTrue(publicDocumentAccessService.isDocumentPublicAccessValid("123", null));
    assertEquals("document.pdf", publicDocumentAccessService.getPublicDocumentInfo("123").getDocumentName());
  }

  /**
   * An id with no link asks nothing of its space: nothing of its node is read.
   */
  @Test
  public void anIdWithNoLinkReadsNothingOfItsSpace() {
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(null);

    assertTrue(publicDocumentAccessService.isPublicDocumentAccessExpired("123"));
    assertFalse(publicDocumentAccessService.isDocumentPublicAccessValid("123", null));
    assertThrows(ObjectNotFoundException.class, () -> publicDocumentAccessService.getPublicDocumentInfo("123"));
    verify(documentFileService, never()).isKeptInsideSpace(anyString());
  }

  @Test
  public void isProtectedBySpace() {
    when(documentFileService.isKeptInsideSpace("123")).thenReturn(true);
    assertTrue(publicDocumentAccessService.isProtectedBySpace("123"));
    when(documentFileService.isKeptInsideSpace("123")).thenReturn(false);
    assertFalse(publicDocumentAccessService.isProtectedBySpace("123"));
  }

  /**
   * The link is read once and its space once per decision; a protected
   * document's link is answered as no link before its expiry or password is
   * read, and an id with no link asks nothing of its space.
   */
  @Test
  public void getLinkAccess() throws Exception {
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("none")).thenReturn(null);
    assertEquals(PublicLinkAccess.NONE, publicDocumentAccessService.getLinkAccess("none", null));
    verify(documentFileService, never()).isKeptInsideSpace("none");

    PublicDocumentAccess expired = new PublicDocumentAccess(1L, "123", null, null, new Date(0));
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(expired);
    when(documentFileService.isKeptInsideSpace("123")).thenReturn(true);
    assertEquals(PublicLinkAccess.NONE, publicDocumentAccessService.getLinkAccess("123", null));

    when(documentFileService.isKeptInsideSpace("123")).thenReturn(false);
    assertEquals(PublicLinkAccess.EXPIRED, publicDocumentAccessService.getLinkAccess("123", null));

    String hashKey = generatePasswordHash("Secret123456");
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(new PublicDocumentAccess(1L,
                                                                                                                 "123",
                                                                                                                 hashKey,
                                                                                                                 "encoded",
                                                                                                                 null));
    assertEquals(PublicLinkAccess.INVALID_PASSWORD, publicDocumentAccessService.getLinkAccess("123", "wrong"));
    // asked without a password, a locked link is refused before the password is checked: no error is logged
    assertEquals(PublicLinkAccess.INVALID_PASSWORD, publicDocumentAccessService.getLinkAccess("123", null));
    assertEquals(PublicLinkAccess.GRANTED, publicDocumentAccessService.getLinkAccess("123", "Secret123456"));

    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(new PublicDocumentAccess(1L,
                                                                                                                 "123",
                                                                                                                 null,
                                                                                                                 null,
                                                                                                                 null));
    assertEquals(PublicLinkAccess.GRANTED, publicDocumentAccessService.getLinkAccess("123", null));
    verify(publicDocumentAccessStorage, times(6)).getPublicDocumentAccessByNodeId("123");
    verify(documentFileService, times(6)).isKeptInsideSpace("123");
  }

  /**
   * A locked link asked without a password is a normal refusal: it is answered
   * as a wrong password and logs no error. Mutant: the null password handed to
   * the password check, whose failure is logged at ERROR.
   */
  @Test
  public void aLockedLinkAskedWithoutPasswordLogsNoError() throws Exception {
    when(documentFileService.isKeptInsideSpace("123")).thenReturn(false);
    String hashKey = generatePasswordHash("Secret123456");
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123")).thenReturn(new PublicDocumentAccess(1L,
                                                                                                                 "123",
                                                                                                                 hashKey,
                                                                                                                 "encoded",
                                                                                                                 null));
    ch.qos.logback.classic.Logger rootLogger =
                                             (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logged =
                                                                                          new ch.qos.logback.core.read.ListAppender<>();
    logged.start();
    rootLogger.addAppender(logged);
    try {
      assertEquals(PublicLinkAccess.INVALID_PASSWORD, publicDocumentAccessService.getLinkAccess("123", null));
    } finally {
      rootLogger.detachAppender(logged);
    }
    assertTrue(logged.list.stream()
                          .noneMatch(event -> event.getLevel() == ch.qos.logback.classic.Level.ERROR
                              && event.getLoggerName().contains(PublicDocumentAccessServiceImpl.class.getSimpleName())));
  }

  private static DocumentSharingRefusedException refusal(String action) {
    return new DocumentSharingRefusedException(DocumentSharingRefusedException.ACCESS_MANAGEMENT_LIMITED, 7L, "123", action);
  }
}
