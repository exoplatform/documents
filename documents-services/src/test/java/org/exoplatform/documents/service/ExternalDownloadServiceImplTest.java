package org.exoplatform.documents.service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.PublicLinkAccess;
import org.exoplatform.documents.exception.PublicLinkRefusedException;
import org.exoplatform.documents.model.DownloadContent;
import org.exoplatform.documents.model.DownloadItem;
import org.exoplatform.documents.model.PublicDocumentAccess;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.PublicDocumentAccessStorage;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.*;

public class ExternalDownloadServiceImplTest {

  private static final String         FOLDER_ID  = "123";

  private static final long           CREATOR_ID = 5L;

  private DocumentFileStorage         documentFileStorage;

  private PublicDocumentAccessStorage publicDocumentAccessStorage;

  private DocumentFileService         documentFileService;

  private IdentityManager             identityManager;

  private PublicDocumentAccessService publicDocumentAccessService;

  private ExternalDownloadService     externalDownloadService;

  @Before
  public void setUp() throws Exception {
    documentFileStorage = mock(DocumentFileStorage.class);
    publicDocumentAccessStorage = mock(PublicDocumentAccessStorage.class);
    documentFileService = mock(DocumentFileService.class);
    identityManager = mock(IdentityManager.class);
    publicDocumentAccessService = mock(PublicDocumentAccessService.class);
    when(publicDocumentAccessService.getLinkAccess(anyString(), nullable(String.class))).thenReturn(PublicLinkAccess.GRANTED);
    externalDownloadService = new ExternalDownloadServiceImpl(documentFileStorage,
                                                              publicDocumentAccessStorage,
                                                              documentFileService,
                                                              identityManager,
                                                              publicDocumentAccessService);
  }

  @Test
  public void getDocumentDownloadItem() {
    Throwable exception = assertThrows(IllegalArgumentException.class,
                                       () -> this.externalDownloadService.getDocumentDownloadItem(null));
    assertEquals("document id is mandatory", exception.getMessage());
    externalDownloadService.getDocumentDownloadItem(FOLDER_ID);
    verify(documentFileStorage, times(1)).getDocumentDownloadItem(FOLDER_ID);
  }

  /**
   * The folder is walked with the rights of the link's creator, resolved when
   * the download runs (EXO-91530).
   */
  @Test
  public void downloadZippedFolderWalksWithTheCreatorRights() throws Exception {
    org.exoplatform.services.security.Identity creatorAclIdentity = mockLinkCreator(true, false);
    java.nio.file.Path zip = Files.createTempFile("test", "test.zip");
    Files.write(zip, new byte[] { 1, 2, 3 });
    when(documentFileStorage.downloadFolder(FOLDER_ID, creatorAclIdentity)).thenReturn(zip.toString());

    try (java.io.InputStream folderStream = externalDownloadService.downloadZippedFolder(FOLDER_ID)) {
      assertArrayEquals(new byte[] { 1, 2, 3 }, folderStream.readAllBytes());
      assertTrue("the zip is read from its file while it is sent", Files.exists(zip));
    }
    verify(documentFileStorage).downloadFolder(FOLDER_ID, creatorAclIdentity);
    assertFalse("the zip is deleted once its stream is closed", Files.exists(zip));
  }

  @Test
  public void downloadZippedFolderOfALinkWithoutCreatorIsNotFound() throws Exception {
    PublicDocumentAccess legacyLink = new PublicDocumentAccess(1L, FOLDER_ID, null, null, null);
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId(FOLDER_ID)).thenReturn(legacyLink);

    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.downloadZippedFolder(FOLDER_ID));
    verify(documentFileStorage, never()).downloadFolder(anyString(), nullable(org.exoplatform.services.security.Identity.class));
  }

  @Test
  public void downloadZippedFolderWithoutLinkIsNotFound() throws Exception {
    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.downloadZippedFolder(FOLDER_ID));
    verify(documentFileStorage, never()).downloadFolder(anyString(), nullable(org.exoplatform.services.security.Identity.class));
  }

  @Test
  public void downloadZippedFolderOfAnUnknownCreatorIsNotFound() throws Exception {
    mockLinkCreator(true, false);
    when(identityManager.getIdentity(String.valueOf(CREATOR_ID))).thenReturn(null);

    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.downloadZippedFolder(FOLDER_ID));
    verify(documentFileStorage, never()).downloadFolder(anyString(), nullable(org.exoplatform.services.security.Identity.class));
  }

  @Test
  public void downloadZippedFolderOfADisabledCreatorIsNotFound() throws Exception {
    mockLinkCreator(false, false);

    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.downloadZippedFolder(FOLDER_ID));
    verify(documentFileStorage, never()).downloadFolder(anyString(), nullable(org.exoplatform.services.security.Identity.class));
  }

  @Test
  public void downloadZippedFolderOfADeletedCreatorIsNotFound() throws Exception {
    mockLinkCreator(true, true);

    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.downloadZippedFolder(FOLDER_ID));
    verify(documentFileStorage, never()).downloadFolder(anyString(), nullable(org.exoplatform.services.security.Identity.class));
  }

  @Test
  public void downloadZippedFolderWhoseCreatorRightsCannotBeResolvedIsNotFound() throws Exception {
    mockLinkCreator(true, false);
    when(documentFileService.getAclUserIdentity("mary")).thenThrow(IllegalAccessException.class);

    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.downloadZippedFolder(FOLDER_ID));
    verify(documentFileStorage, never()).downloadFolder(anyString(), nullable(org.exoplatform.services.security.Identity.class));
  }

  @Test
  public void downloadZippedFolderUnreadableByTheCreatorIsNotFound() throws Exception {
    org.exoplatform.services.security.Identity creatorAclIdentity = mockLinkCreator(true, false);
    when(documentFileStorage.downloadFolder(FOLDER_ID, creatorAclIdentity)).thenThrow(ObjectNotFoundException.class);

    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.downloadZippedFolder(FOLDER_ID));
  }

  @Test
  public void downloadZippedFolderThatCannotBeBuiltIsAnIOError() throws Exception {
    mockLinkCreator(true, false);
    when(documentFileStorage.downloadFolder(any(), any())).thenReturn(null);

    assertThrows(IOException.class, () -> externalDownloadService.downloadZippedFolder(FOLDER_ID));
  }

  /**
   * The download check reads no content and builds no zip: a file needs only
   * to exist; a folder needs, like its zip, an active creator who can read it.
   */
  @Test
  public void checkDocumentDownloadOfAFileNeedsOnlyTheFile() throws Exception {
    when(documentFileStorage.getDocumentDownloadInfo("file")).thenReturn(new DownloadItem("file", "a.pdf", null, "application/pdf"));

    externalDownloadService.checkDocumentDownload("file");
    verify(publicDocumentAccessStorage, never()).getPublicDocumentAccessByNodeId(anyString());
    verify(documentFileStorage, never()).checkFolderReadable(anyString(), any());
    verify(documentFileStorage, never()).getDocumentDownloadItem(anyString());
  }

  @Test
  public void checkDocumentDownloadOfAMissingDocumentIsNotFound() {
    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.checkDocumentDownload("missing"));
  }

  @Test
  public void checkDocumentDownloadOfAFolderChecksItWithTheCreatorRights() throws Exception {
    when(documentFileStorage.getDocumentDownloadInfo(FOLDER_ID)).thenReturn(new DownloadItem(FOLDER_ID, "folder", null, null));
    org.exoplatform.services.security.Identity creatorAclIdentity = mockLinkCreator(true, false);

    externalDownloadService.checkDocumentDownload(FOLDER_ID);
    verify(documentFileStorage).checkFolderReadable(FOLDER_ID, creatorAclIdentity);
    verify(documentFileStorage, never()).downloadFolder(anyString(), any());

    doThrow(ObjectNotFoundException.class).when(documentFileStorage).checkFolderReadable(FOLDER_ID, creatorAclIdentity);
    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.checkDocumentDownload(FOLDER_ID));
  }

  @Test
  public void checkDocumentDownloadOfAFolderWhoseCreatorIsDisabledIsNotFound() throws Exception {
    when(documentFileStorage.getDocumentDownloadInfo(FOLDER_ID)).thenReturn(new DownloadItem(FOLDER_ID, "folder", null, null));
    mockLinkCreator(false, false);

    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.checkDocumentDownload(FOLDER_ID));
    verify(documentFileStorage, never()).checkFolderReadable(anyString(), any());
  }

  private org.exoplatform.services.security.Identity mockLinkCreator(boolean enabled, boolean deleted) throws Exception {
    PublicDocumentAccess link = new PublicDocumentAccess(1L, FOLDER_ID, null, null, null);
    link.setCreatorId(CREATOR_ID);
    when(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId(FOLDER_ID)).thenReturn(link);
    Identity creator = new Identity("organization", "mary");
    creator.setId(String.valueOf(CREATOR_ID));
    creator.setEnable(enabled);
    creator.setDeleted(deleted);
    when(identityManager.getIdentity(String.valueOf(CREATOR_ID))).thenReturn(creator);
    org.exoplatform.services.security.Identity creatorAclIdentity = new org.exoplatform.services.security.Identity("mary");
    when(documentFileService.getAclUserIdentity("mary")).thenReturn(creatorAclIdentity);
    return creatorAclIdentity;
  }

  @Test
  public void downloadOfADocumentInTheTrashIsNotFound() throws Exception {
    org.exoplatform.services.security.Identity creatorAclIdentity = mockLinkCreator(true, false);
    File zip = File.createTempFile("download", ".zip");
    zip.deleteOnExit();
    when(documentFileStorage.downloadFolder(FOLDER_ID, creatorAclIdentity)).thenReturn(zip.getAbsolutePath());
    when(documentFileStorage.isDocumentInTrash(FOLDER_ID)).thenReturn(true);

    assertNull(externalDownloadService.getDocumentDownloadItem(FOLDER_ID));
    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.checkDocumentDownload(FOLDER_ID));
    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.downloadZippedFolder(FOLDER_ID));
    verify(documentFileStorage, never()).getDocumentDownloadItem(anyString());
    verify(documentFileStorage, never()).getDocumentDownloadInfo(anyString());
    verify(documentFileStorage, never()).downloadFolder(anyString(), nullable(org.exoplatform.services.security.Identity.class));
  }

  /**
   * A file of a public link is handed as the storage opened it, read as it is
   * sent, with its length, and never asks for the link's creator; a folder is
   * handed as its zip, named after it, with the zip's length, built with the
   * creator's rights.
   */
  @Test
  public void openDocumentDownloadHandsAFileAsItIsReadAndAFolderAsItsZip() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> externalDownloadService.openDocumentDownload(null, null));

    DownloadContent file = new DownloadContent("789", "report.pdf", "application/pdf", 1, new java.io.ByteArrayInputStream(new byte[] { 7 }));
    when(documentFileStorage.openDocumentDownload("789")).thenReturn(file);
    assertSame(file, externalDownloadService.openDocumentDownload("789", "secret"));
    verify(publicDocumentAccessService).getLinkAccess("789", "secret");
    verify(publicDocumentAccessStorage, never()).getPublicDocumentAccessByNodeId(anyString());
    verify(documentFileStorage, never()).downloadFolder(anyString(), nullable(org.exoplatform.services.security.Identity.class));

    org.exoplatform.services.security.Identity creatorAclIdentity = mockLinkCreator(true, false);
    java.nio.file.Path zip = Files.createTempFile("test", "test.zip");
    Files.write(zip, new byte[] { 1, 2, 3 });
    when(documentFileStorage.openDocumentDownload(FOLDER_ID)).thenReturn(new DownloadContent(FOLDER_ID, "Folder", null, -1, null));
    when(documentFileStorage.downloadFolder(FOLDER_ID, creatorAclIdentity)).thenReturn(zip.toString());
    try (DownloadContent folder = externalDownloadService.openDocumentDownload(FOLDER_ID, null)) {
      assertEquals(FOLDER_ID, folder.itemId());
      assertEquals("Folder.zip", folder.itemName());
      assertEquals("application/zip", folder.mimeType());
      assertEquals(3, folder.size());
      assertArrayEquals(new byte[] { 1, 2, 3 }, folder.content().readAllBytes());
    }
    assertFalse("the zip is deleted once its content is closed", Files.exists(zip));
  }

  /**
   * A link that does not serve its document, a wrong password, an expired
   * link, no link or a protected document's link, refuses with what it
   * answered, before the document is opened (the link's own decision, which
   * reads the document's trash state and space, is mocked here).
   */
  @Test
  public void openDocumentDownloadOfALinkThatRefusesItReadsNothing() throws Exception {
    for (PublicLinkAccess refusal : new PublicLinkAccess[] { PublicLinkAccess.INVALID_PASSWORD, PublicLinkAccess.EXPIRED,
        PublicLinkAccess.NONE }) {
      when(publicDocumentAccessService.getLinkAccess(FOLDER_ID, "given")).thenReturn(refusal);
      PublicLinkRefusedException refused = assertThrows(PublicLinkRefusedException.class,
                                                        () -> externalDownloadService.openDocumentDownload(FOLDER_ID, "given"));
      assertEquals(refusal, refused.getAccess());
    }
    verifyNoInteractions(documentFileStorage, publicDocumentAccessStorage);
  }

  /**
   * A document no longer there, or sent to the trash after its link was
   * decided (the link is granted here), is not found: nothing of it is opened.
   * A document already in the trash is refused by the link's own decision.
   */
  @Test
  public void openDocumentDownloadOfAMissingOrTrashedDocumentIsNotFound() throws Exception {
    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.openDocumentDownload(FOLDER_ID, null));

    when(documentFileStorage.isDocumentInTrash(FOLDER_ID)).thenReturn(true);
    when(documentFileStorage.openDocumentDownload(FOLDER_ID)).thenReturn(new DownloadContent(FOLDER_ID, "Folder", null, -1, null));
    assertThrows(ObjectNotFoundException.class, () -> externalDownloadService.openDocumentDownload(FOLDER_ID, null));
    verify(documentFileStorage, times(1)).openDocumentDownload(FOLDER_ID);
    verify(documentFileStorage, never()).downloadFolder(anyString(), nullable(org.exoplatform.services.security.Identity.class));
  }

  @Test
  public void downloadOfADocumentOutsideTheTrashIsUnchanged() throws Exception {
    when(documentFileStorage.isDocumentInTrash(FOLDER_ID)).thenReturn(false);
    DownloadItem item = new DownloadItem(FOLDER_ID, "document.pdf", new ByteArrayOutputStream(), "application/pdf");
    when(documentFileStorage.getDocumentDownloadItem(FOLDER_ID)).thenReturn(item);
    when(documentFileStorage.getDocumentDownloadInfo(FOLDER_ID)).thenReturn(item);

    assertSame(item, externalDownloadService.getDocumentDownloadItem(FOLDER_ID));
    externalDownloadService.checkDocumentDownload(FOLDER_ID);
  }
}
