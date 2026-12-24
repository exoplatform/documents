package org.exoplatform.documents.storage;

import org.exoplatform.documents.dao.PublicDocumentAccessDAO;
import org.exoplatform.documents.entity.PublicDocumentAccessEntity;
import org.exoplatform.documents.model.PublicDocumentAccess;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.junit.MockitoJUnitRunner;

import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

@RunWith(MockitoJUnitRunner.Silent.class)
public class PublicDocumentAccessStorageImplTest {

  private PublicDocumentAccessDAO publicDocumentAccessDAO;

  private IdentityManager      identityManager;

  private PublicDocumentAccessStorage publicDocumentAccessStorage;

  @Before
  public void setUp() throws Exception {
    publicDocumentAccessDAO = mock(PublicDocumentAccessDAO.class);
    identityManager = mock(IdentityManager.class);
    publicDocumentAccessStorage = new PublicDocumentAccessStorageImpl(publicDocumentAccessDAO, identityManager);
  }

  @Test
  public void getDocumentPublicAccessById() {
    PublicDocumentAccessEntity publicDocumentAccessEntity = new PublicDocumentAccessEntity();
    publicDocumentAccessEntity.setId(1L);
    publicDocumentAccessEntity.setNodeId("123");
    publicDocumentAccessEntity.setPasswordHashKey("hash");
    publicDocumentAccessEntity.setPasswordHashKey("100:test:test");
    publicDocumentAccessEntity.setExpirationDate(new Date());
    when(publicDocumentAccessDAO.getPublicDocumentAccessByNodeId("123")).thenReturn(publicDocumentAccessEntity);
    assertNotNull(publicDocumentAccessStorage.getPublicDocumentAccessByNodeId("123"));
  }

  @Test
  public void getNodeIdsWithPublicAccessReadsTheDaoOnce() {
    List<String> nodeIds = List.of("123", "456", "789");
    when(publicDocumentAccessDAO.findNodeIdsWithPublicAccess(nodeIds)).thenReturn(List.of("456"));

    assertEquals(Set.of("456"), publicDocumentAccessStorage.getNodeIdsWithPublicAccess(nodeIds));

    verify(publicDocumentAccessDAO, times(1)).findNodeIdsWithPublicAccess(nodeIds);
    verify(publicDocumentAccessDAO, never()).getPublicDocumentAccessByNodeId(anyString());
  }

  @Test
  public void removeDocumentPublicAccess() {
    PublicDocumentAccessEntity publicDocumentAccessEntity = new PublicDocumentAccessEntity();
    when(publicDocumentAccessDAO.getPublicDocumentAccessByNodeId("123")).thenReturn(publicDocumentAccessEntity);
    publicDocumentAccessStorage.removePublicDocumentAccess("123");
    verify(publicDocumentAccessDAO, times(1)).delete(publicDocumentAccessEntity);
  }

  @Test
  public void saveDocumentPublicAccess() {
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess();
    publicDocumentAccess.setId(0L);
    when(identityManager.getIdentity("1")).thenReturn(null, mock(Identity.class));
    Throwable exception = assertThrows(IllegalArgumentException.class, () -> publicDocumentAccessStorage.savePublicDocumentAccess(null, 1L));
    assertEquals("document access object argument is null", exception.getMessage());
    exception = assertThrows(IllegalArgumentException.class, () -> publicDocumentAccessStorage.savePublicDocumentAccess(publicDocumentAccess, 1L));
    assertEquals("identity is not exist", exception.getMessage());
    publicDocumentAccessStorage.savePublicDocumentAccess(publicDocumentAccess, 1L);
    verify(publicDocumentAccessDAO, times(1)).create(any());
    publicDocumentAccess.setId(1L);
    publicDocumentAccessStorage.savePublicDocumentAccess(publicDocumentAccess, 1L);
    verify(publicDocumentAccessDAO, times(1)).update(any());
  }

  /** The link's creator is stored and read back (EXO-91530). */
  @Test
  public void saveDocumentPublicAccessKeepsTheCreator() {
    when(identityManager.getIdentity("5")).thenReturn(mock(Identity.class));
    when(publicDocumentAccessDAO.update(any())).thenAnswer(invocation -> invocation.getArgument(0));
    PublicDocumentAccess publicDocumentAccess = new PublicDocumentAccess(1L, "123", null, null, null);
    publicDocumentAccess.setCreatorId(5L);

    PublicDocumentAccess saved = publicDocumentAccessStorage.savePublicDocumentAccess(publicDocumentAccess, 5L);

    verify(publicDocumentAccessDAO).update(argThat(entity -> Long.valueOf(5L).equals(entity.getCreatorId())));
    assertEquals(Long.valueOf(5L), saved.getCreatorId());
  }
}
