package org.exoplatform.documents.rest.util;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.FileNode;
import org.exoplatform.documents.model.FolderNode;
import org.exoplatform.documents.model.PermissionEntry;

import org.exoplatform.documents.model.PermissionRole;
import org.exoplatform.documents.service.PublicDocumentAccessService;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import org.exoplatform.documents.model.NodePermission;
import org.exoplatform.documents.rest.model.AbstractNodeEntity;
import org.exoplatform.documents.rest.model.IdentityEntity;
import org.exoplatform.documents.rest.model.NodePermissionEntity;
import org.exoplatform.documents.rest.model.PermissionEntryEntity;
import org.exoplatform.documents.rest.model.Visibility;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.DocumentFileServiceImpl;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.ext.app.SessionProviderService;
import org.exoplatform.services.jcr.ext.hierarchy.NodeHierarchyCreator;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.Authenticator;
import org.exoplatform.services.security.IdentityRegistry;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.services.thumbnail.ImageThumbnailService;
import org.exoplatform.social.metadata.MetadataService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.analytics.api.service.AnalyticsService;

@RunWith(MockitoJUnitRunner.Silent.class)
public class EntityBuilderTest {

    @Mock
    private DocumentFileService documentFileService;

    @Mock
    private SpaceService spaceService;

    @Mock
    private IdentityManager identityManager;

    @Mock
    private PublicDocumentAccessService publicDocumentAccessService;

    @Before
    public void setUp() throws Exception {
        // The service decides which collaborators a caller sees: the mock gives this test's
        // space service to the real implementation, so the entity is built from its answers.
        DocumentFileServiceImpl collaboratorsService = new DocumentFileServiceImpl(mock(DocumentFileStorage.class),
                                                                                  mock(JCRDeleteFileStorage.class),
                                                                                  mock(Authenticator.class),
                                                                                  spaceService,
                                                                                  identityManager,
                                                                                  mock(IdentityRegistry.class),
                                                                                  mock(ListenerService.class),
                                                                                  mock(AnalyticsService.class),
                                                                                  mock(ImageThumbnailService.class),
                                                                                  mock(RepositoryService.class),
                                                                                  mock(NodeHierarchyCreator.class),
                                                                                  mock(SessionProviderService.class));
        when(documentFileService.getCollaborators(any(), any())).thenAnswer(invocation -> collaboratorsService.getCollaborators(invocation.getArgument(0),
                                                                                                                              invocation.getArgument(1)));
    }

    @Test
    public void toNodePermission() {
        AbstractNodeEntity abstractNodeEntity = new AbstractNodeEntity(true);
        NodePermissionEntity nodePermissionEntity = new NodePermissionEntity();
        NodePermission nodePermission = EntityBuilder.toNodePermission(abstractNodeEntity,documentFileService, spaceService, identityManager);
        assertNull(nodePermission);
        abstractNodeEntity.setAcl(nodePermissionEntity);
        Identity identity = mock(Identity.class);
        when(identity.getId()).thenReturn("1");
        Space space = new Space();
        space.setPrettyName("testspace");
        when(spaceService.getSpaceByGroupId("/spaces/testspace")).thenReturn(space);
        when(identityManager.getOrCreateSpaceIdentity("testspace")).thenReturn(identity);
        abstractNodeEntity.setPath("path/spaces/testspace");
        NodePermission nodePermission1 = EntityBuilder.toNodePermission(abstractNodeEntity,documentFileService, spaceService, identityManager);
        assertNull(nodePermission1);
        abstractNodeEntity.setPath("/Groups/spaces/testspace");
        PermissionEntryEntity permissionEntryEntity = new PermissionEntryEntity();
        IdentityEntity identityEntity = new IdentityEntity();
        identityEntity.setId("1");
        identityEntity.setRemoteId("remoteId");
        identityEntity.setProviderId("space");
        permissionEntryEntity.setIdentity(identityEntity);
        permissionEntryEntity.setPermission("read");
        nodePermissionEntity.setVisibilityChoice(Visibility.ALL_MEMBERS.name());
        nodePermissionEntity.setAllMembersCanEdit(true);
        when(identityManager.getOrCreateSpaceIdentity("remoteId")).thenReturn(identity);
        nodePermissionEntity.setCollaborators(List.of(permissionEntryEntity));
        NodePermission nodePermission2 = EntityBuilder.toNodePermission(abstractNodeEntity,documentFileService, spaceService, identityManager);
        assertNotNull(nodePermission2);
        //
        nodePermissionEntity.setVisibilityChoice(Visibility.SPECIFIC_COLLABORATOR.name());
        nodePermissionEntity.setAllMembersCanEdit(false);
        NodePermission specificCollabotratorsNodePermission = EntityBuilder.toNodePermission(abstractNodeEntity,documentFileService, spaceService, identityManager);
        assertNotNull(specificCollabotratorsNodePermission);
        assertEquals(2, specificCollabotratorsNodePermission.getPermissions().size());
        // collaborator entry is processed first
        assertEquals(PermissionRole.ALL.name(), specificCollabotratorsNodePermission.getPermissions().get(0).getRole());
        // space-wide managers/redactors permission is appended after collaborators
        assertEquals(PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name(), specificCollabotratorsNodePermission.getPermissions().get(1).getRole());
        assertEquals(identity.getRemoteId(), specificCollabotratorsNodePermission.getPermissions().get(1).getIdentity().getRemoteId());
        assertEquals("edit", specificCollabotratorsNodePermission.getPermissions().get(1).getPermission());

        IdentityEntity useridentityEntity = new IdentityEntity();
        useridentityEntity.setId("1");
        useridentityEntity.setRemoteId("userRemoteId");
        useridentityEntity.setProviderId("user");
        permissionEntryEntity.setIdentity(useridentityEntity);
        permissionEntryEntity.setPermission("edit");
        Identity destinationIdentity = mock(Identity.class);
        when(destinationIdentity.getRemoteId()).thenReturn("userRemoteId");
        when(destinationIdentity.getId()).thenReturn(useridentityEntity.getId());
        when(identityManager.getOrCreateUserIdentity(destinationIdentity.getRemoteId())).thenReturn(destinationIdentity);
        when(identity.getId()).thenReturn("3");
        when(identity.isSpace()).thenReturn(true);
        when(identity.getRemoteId()).thenReturn("spaceTest");
        when(spaceService.getSpaceByPrettyName(identity.getRemoteId())).thenReturn(space);
        // Destination user isn't member of the space
        when(spaceService.isMember(space, "userRemoteId")).thenReturn(false);
        // When
        NodePermission nodePermission3 = EntityBuilder.toNodePermission(abstractNodeEntity,documentFileService, spaceService, identityManager);
        // assert to share with destination user
        assertNotNull(nodePermission3);
        assertEquals(Long.valueOf(useridentityEntity.getId()), nodePermission3.getToShare().keySet().toArray()[0]);

        // Destination user is member of the space
        when(spaceService.isMember(space, "userRemoteId")).thenReturn(true);
        // When
        NodePermission nodePermission4 = EntityBuilder.toNodePermission(abstractNodeEntity,documentFileService, spaceService, identityManager);
        // assert to notify destination user
        assertNotNull(nodePermission3);
        assertEquals(Long.valueOf(useridentityEntity.getId()), nodePermission4.getToNotify().keySet().toArray()[0]);
    }

    /**
     * The access answer carries the flags the UI disables its access actions on.
     */
    @Test
    public void toNodePermissionEntityCarriesTheSpaceFlags() throws Exception {
        FileNode node = new FileNode();
        node.setId("fileId");
        node.setPath("/Groups/spaces/testspace");
        when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(false);
        NodePermission acl = new NodePermission(true, true, false, false, List.of(), null, null, null);
        acl.setKeptInsideSpace(true);
        acl.setCanManageAccess(false);
        acl.setSpacePrettyName("projects");
        node.setAcl(acl);

        NodePermissionEntity result = invokeToNodePermissionEntity(node);

        assertTrue(result.isKeptInsideSpace());
        assertFalse(result.isCanManageAccess());
        assertEquals("projects", result.getSpacePrettyName());

        acl.setKeptInsideSpace(false);
        assertFalse(invokeToNodePermissionEntity(node).isKeptInsideSpace());
    }

    /**
     * A folder shortcut's breadcrumb item carries its target's id to the UI,
     * which opens the shortcut through it as through a listed shortcut's;
     * another item carries none. Mutant: EntityBuilder without the copy of
     * sourceID.
     */
    @Test
    public void aShortcutsBreadcrumbItemCarriesItsTargetsId() {
      java.util.Map<String, Boolean> accessList = java.util.Map.of("canEdit", true, "canAdd", true);
      List<org.exoplatform.documents.rest.model.BreadCrumbItemEntity> entities =
          EntityBuilder.toBreadCrumbItemEntities(List.of(new org.exoplatform.documents.model.BreadCrumbItem("linkId", "Public", "Public", "/Users/u/Private/Public", true, accessList, "targetId"),
                                                         new org.exoplatform.documents.model.BreadCrumbItem("folderId", "F", "F", "/Groups/spaces/x/Documents/F", false, accessList)));
      // the items come back root first
      assertEquals("folderId", entities.get(0).getId());
      assertNull(entities.get(0).getSourceID());
      assertEquals("linkId", entities.get(1).getId());
      assertEquals("targetId", entities.get(1).getSourceID());
    }

    /**
     * The access answer carries the add right on the node and on its parent,
     * which the UI disables its add controls and its Duplicate on (D-37), each
     * copied as it is, true and false. Mutant: EntityBuilder without the copy
     * of canAdd, of parentCanAdd.
     */
    @Test
    public void toNodePermissionEntityCarriesTheAddRights() throws Exception {
        FileNode node = new FileNode();
        node.setId("fileId");
        node.setPath("/Groups/spaces/testspace");
        when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(false);
        NodePermission acl = new NodePermission(true, true, false, false, List.of(), null, null, null);
        acl.setCanAdd(true);
        acl.setParentCanAdd(false);
        node.setAcl(acl);

        NodePermissionEntity result = invokeToNodePermissionEntity(node);
        assertTrue(result.isCanAdd());
        assertFalse(result.isParentCanAdd());

        acl.setCanAdd(false);
        acl.setParentCanAdd(true);
        result = invokeToNodePermissionEntity(node);
        assertFalse(result.isCanAdd());
        assertTrue(result.isParentCanAdd());
    }

    @Test
    public void toNodePermissionEntityShowsCreatorWhenExplicitlyAddedAsReadCollaborator() throws Exception {
        Space space = new Space();
        space.setPrettyName("testspace");
        when(spaceService.getSpaceByGroupId("/spaces/testspace")).thenReturn(space);

        Identity spaceIdentity = mock(Identity.class);
        when(spaceIdentity.getId()).thenReturn("999");
        when(spaceIdentity.isSpace()).thenReturn(true);
        when(identityManager.getOrCreateSpaceIdentity("testspace")).thenReturn(spaceIdentity);

        Identity creatorIdentity = mock(Identity.class);
        when(creatorIdentity.getId()).thenReturn("42");
        when(creatorIdentity.getRemoteId()).thenReturn("wilhelmine");
        when(creatorIdentity.isUser()).thenReturn(true);
        Profile profile = mock(Profile.class);
        when(profile.getFullName()).thenReturn("Wilhelmine Abden");
        when(creatorIdentity.getProfile()).thenReturn(profile);

        FileNode node = new FileNode();
        node.setId("fileId");
        node.setPath("/Groups/spaces/testspace");
        node.setCreatorId(42);
        when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(false);

        // Creator explicitly added as a read-only collaborator in their own personal drive: the
        // default owner grant there is always full access, so a read-only entry can only come
        // from an explicit choice and must show up in the collaborators list.
        PermissionEntry readEntry = new PermissionEntry(creatorIdentity, "read", PermissionRole.ALL.name());

        // An editor, whoever they are, gets the row: it is the one the Manage access drawer
        // shows and posts back.
        NodePermission readOnly = new NodePermission(true, true, false, false, List.of(readEntry), null, null, null);
        readOnly.setInCreatorPersonalDrive(true);
        node.setAcl(readOnly);
        NodePermissionEntity readResult = invokeToNodePermissionEntity(node);
        assertEquals(1, readResult.getCollaborators().size());
        assertEquals("wilhelmine", readResult.getCollaborators().get(0).getIdentity().getRemoteId());
        assertEquals("read", readResult.getCollaborators().get(0).getPermission());

        // The creator, who cannot edit, keeps their own row.
        NodePermission creatorReadOnly = new NodePermission(true, false, false, false, List.of(readEntry), null, null, null);
        creatorReadOnly.setInCreatorPersonalDrive(true);
        node.setAcl(creatorReadOnly);
        NodePermissionEntity creatorResult = invokeToNodePermissionEntity(node,
                                                                          new org.exoplatform.services.security.Identity("wilhelmine"));
        assertEquals(1, creatorResult.getCollaborators().size());
        assertEquals("wilhelmine", creatorResult.getCollaborators().get(0).getIdentity().getRemoteId());
        assertEquals("read", creatorResult.getCollaborators().get(0).getPermission());
    }

    /**
     * In its creator's own personal drive, the creator's default full access is stored by the
     * JCR as one entry per permission type ({@code NodeImpl#setPermissions}), {@code read}
     * included: none of these entries may list the creator as a collaborator, while another user
     * holding the same entries stays listed. Elsewhere no save writes that default: the same
     * entries are an explicit share, and the creator is listed with edit, so that a save keeps it.
     */
    @Test
    public void toNodePermissionEntityHidesCreatorFullAccessOnlyInTheCreatorsPersonalDrive() throws Exception {
        Space space = new Space();
        space.setPrettyName("testspace");
        when(spaceService.getSpaceByGroupId("/spaces/testspace")).thenReturn(space);

        Identity spaceIdentity = mock(Identity.class);
        when(spaceIdentity.getId()).thenReturn("999");
        when(spaceIdentity.isSpace()).thenReturn(true);
        when(identityManager.getOrCreateSpaceIdentity("testspace")).thenReturn(spaceIdentity);

        Identity creatorIdentity = mockUserIdentity("42", "wilhelmine", "Wilhelmine Abden");
        Identity collaboratorIdentity = mockUserIdentity("43", "raul", "Raul Collab");

        FileNode node = new FileNode();
        node.setId("fileId");
        node.setPath("/Groups/spaces/testspace");
        node.setCreatorId(42);
        when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(false);

        List<PermissionEntry> entries = new ArrayList<>();
        for (Identity userIdentity : List.of(creatorIdentity, collaboratorIdentity)) {
          for (String permissionType : List.of("read", "add_node", "set_property", "remove")) {
            entries.add(new PermissionEntry(userIdentity, permissionType, PermissionRole.ALL.name()));
          }
        }
        NodePermission inCreatorPersonalDrive = new NodePermission(true, true, false, false, entries, null, null, null);
        inCreatorPersonalDrive.setInCreatorPersonalDrive(true);
        node.setAcl(inCreatorPersonalDrive);

        NodePermissionEntity result = invokeToNodePermissionEntity(node);
        assertEquals(1, result.getCollaborators().size());
        assertEquals("raul", result.getCollaborators().get(0).getIdentity().getRemoteId());
        assertEquals("edit", result.getCollaborators().get(0).getPermission());

        node.setAcl(new NodePermission(true, true, false, false, entries, null, null, null));

        result = invokeToNodePermissionEntity(node);
        assertEquals(List.of("edit", "edit"),
                     result.getCollaborators().stream().map(PermissionEntryEntity::getPermission).toList());
        assertEquals(Set.of("wilhelmine", "raul"),
                     result.getCollaborators().stream().map(row -> row.getIdentity().getRemoteId()).collect(Collectors.toSet()));
    }

    /**
     * A space collaborator is read back with the role its entries give it, and
     * written back with the role it is sent with, the whole space when none or
     * an unknown one is sent: a drawer save writes a space's managers,
     * redactors and publishers back as them.
     */
    @Test
    public void spaceCollaboratorKeepsItsRoleFromReadToWrite() throws Exception {
        Space space = new Space();
        space.setPrettyName("testspace");
        when(spaceService.getSpaceByGroupId("/spaces/testspace")).thenReturn(space);
        Identity spaceIdentity = mock(Identity.class);
        when(spaceIdentity.getId()).thenReturn("999");
        when(spaceIdentity.isSpace()).thenReturn(true);
        when(identityManager.getOrCreateSpaceIdentity("testspace")).thenReturn(spaceIdentity);
        Identity outsideSpaceIdentity = mock(Identity.class);
        when(outsideSpaceIdentity.getId()).thenReturn("5");
        when(outsideSpaceIdentity.getProviderId()).thenReturn("space");
        when(outsideSpaceIdentity.getRemoteId()).thenReturn("outside");
        when(outsideSpaceIdentity.isSpace()).thenReturn(true);
        FileNode node = new FileNode();
        node.setId("fileId");
        node.setPath("/Groups/spaces/testspace");
        when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(false);
        node.setAcl(new NodePermission(true,
                                       true,
                                       false,
                                       false,
                                       List.of(new PermissionEntry(outsideSpaceIdentity,
                                                                   "set_property",
                                                                   PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name())),
                                       null,
                                       null,
                                       null));

        PermissionEntryEntity collaborator = invokeToNodePermissionEntity(node).getCollaborators().get(0);
        assertEquals("edit", collaborator.getPermission());
        assertEquals(PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name(), collaborator.getRole());

        when(identityManager.getOrCreateSpaceIdentity("outside")).thenReturn(outsideSpaceIdentity);
        AbstractNodeEntity nodeEntity = new AbstractNodeEntity(true);
        nodeEntity.setPath("/Groups/spaces/testspace");
        NodePermissionEntity acl = new NodePermissionEntity();
        acl.setVisibilityChoice(Visibility.SPECIFIC_COLLABORATOR.name());
        acl.setCollaborators(List.of(collaborator));
        nodeEntity.setAcl(acl);
        assertEquals(PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name(), writtenRole(nodeEntity));
        collaborator.setRole(null);
        assertEquals(PermissionRole.ALL.name(), writtenRole(nodeEntity));
        collaborator.setRole("unknown");
        assertEquals(PermissionRole.ALL.name(), writtenRole(nodeEntity));
    }

    /**
     * A space stored as its whole group and as its managers, redactors and
     * publishers at the same permission is read as its whole group, whatever
     * the order of its entries; one stored with its members viewing and its
     * managers editing is read as its managers, editing.
     */
    @Test
    public void spaceCollaboratorRowDoesNotDependOnTheStoredOrder() throws Exception {
        Space space = new Space();
        space.setPrettyName("testspace");
        when(spaceService.getSpaceByGroupId("/spaces/testspace")).thenReturn(space);
        Identity spaceIdentity = mock(Identity.class);
        when(spaceIdentity.getId()).thenReturn("999");
        when(identityManager.getOrCreateSpaceIdentity("testspace")).thenReturn(spaceIdentity);
        Identity outside = mock(Identity.class);
        when(outside.getId()).thenReturn("5");
        when(outside.getRemoteId()).thenReturn("outside");
        when(outside.isSpace()).thenReturn(true);
        FileNode node = new FileNode();
        node.setId("fileId");
        node.setPath("/Groups/spaces/testspace");
        when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(false);
        String managers = PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name();
        String whole = PermissionRole.ALL.name();

        assertRow(node, "read", whole, new PermissionEntry(outside, "read", managers), new PermissionEntry(outside, "read", whole));
        assertRow(node, "read", whole, new PermissionEntry(outside, "read", whole), new PermissionEntry(outside, "read", managers));
        assertRow(node, "edit", whole, new PermissionEntry(outside, "set_property", managers), new PermissionEntry(outside, "set_property", whole));
        assertRow(node, "edit", whole, new PermissionEntry(outside, "set_property", whole), new PermissionEntry(outside, "set_property", managers));
        assertRow(node, "edit", managers, new PermissionEntry(outside, "read", whole), new PermissionEntry(outside, "set_property", managers));
        assertRow(node, "edit", managers, new PermissionEntry(outside, "set_property", managers), new PermissionEntry(outside, "read", whole));
    }

    /**
     * A space stored with its members viewing and its managers, redactors and
     * publishers editing is read as one editing row that carries its other
     * role, and written back with both: an unchanged drawer save keeps the
     * stored list. A row's own role, an unknown role and an unknown
     * permission among the other roles are not written.
     */
    @Test
    public void spaceCollaboratorKeepsItsOtherRolesFromReadToWrite() throws Exception {
        Space space = new Space();
        space.setPrettyName("testspace");
        when(spaceService.getSpaceByGroupId("/spaces/testspace")).thenReturn(space);
        Identity spaceIdentity = mock(Identity.class);
        when(spaceIdentity.getId()).thenReturn("999");
        when(identityManager.getOrCreateSpaceIdentity("testspace")).thenReturn(spaceIdentity);
        Identity outside = mock(Identity.class);
        when(outside.getId()).thenReturn("5");
        when(outside.getProviderId()).thenReturn("space");
        when(outside.getRemoteId()).thenReturn("outside");
        when(outside.isSpace()).thenReturn(true);
        FileNode node = new FileNode();
        node.setId("fileId");
        node.setPath("/Groups/spaces/testspace");
        when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(false);
        String managers = PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name();
        String whole = PermissionRole.ALL.name();
        node.setAcl(new NodePermission(true,
                                       true,
                                       false,
                                       false,
                                       List.of(new PermissionEntry(outside, "read", whole),
                                               new PermissionEntry(outside, "read", managers),
                                               new PermissionEntry(outside, "set_property", managers)),
                                       null,
                                       null,
                                       null));

        PermissionEntryEntity row = invokeToNodePermissionEntity(node).getCollaborators().get(0);
        assertEquals("edit", row.getPermission());
        assertEquals(managers, row.getRole());
        assertEquals(java.util.Map.of(whole, "read"), row.getOtherRoles());

        when(identityManager.getOrCreateSpaceIdentity("outside")).thenReturn(outside);
        AbstractNodeEntity nodeEntity = new AbstractNodeEntity(true);
        nodeEntity.setPath("/Groups/spaces/testspace");
        NodePermissionEntity acl = new NodePermissionEntity();
        acl.setVisibilityChoice(Visibility.SPECIFIC_COLLABORATOR.name());
        acl.setCollaborators(List.of(row));
        nodeEntity.setAcl(acl);
        assertEquals(List.of("edit " + managers, "read " + whole), writtenEntries(nodeEntity));

        row.setOtherRoles(java.util.Map.of(managers, "read", "unknown", "read"));
        assertEquals(List.of("edit " + managers), writtenEntries(nodeEntity));
        row.setOtherRoles(java.util.Map.of(whole, "owner"));
        assertEquals(List.of("edit " + managers), writtenEntries(nodeEntity));

        node.setAcl(new NodePermission(true,
                                       true,
                                       false,
                                       false,
                                       List.of(new PermissionEntry(outside, "set_property", managers),
                                               new PermissionEntry(outside, "read", managers),
                                               new PermissionEntry(outside, "set_property", whole)),
                                       null,
                                       null,
                                       null));
        PermissionEntryEntity wholeRow = invokeToNodePermissionEntity(node).getCollaborators().get(0);
        assertEquals(whole, wholeRow.getRole());
        assertEquals(java.util.Map.of(managers, "edit"), wholeRow.getOtherRoles());

        node.setAcl(new NodePermission(true,
                                       true,
                                       false,
                                       false,
                                       List.of(new PermissionEntry(outside, "read", whole)),
                                       null,
                                       null,
                                       null));
        assertNull(invokeToNodePermissionEntity(node).getCollaborators().get(0).getOtherRoles());
    }

    /**
     * A user and a space may share a name: each gets its own row, and
     * neither carries the other's role. A space row set to view writes its
     * other roles at view too.
     */
    @Test
    public void spaceCollaboratorOtherRolesAreItsOwnAndFollowALoweredRow() throws Exception {
        Space space = new Space();
        space.setPrettyName("testspace");
        when(spaceService.getSpaceByGroupId("/spaces/testspace")).thenReturn(space);
        Identity spaceIdentity = mock(Identity.class);
        when(spaceIdentity.getId()).thenReturn("999");
        when(identityManager.getOrCreateSpaceIdentity("testspace")).thenReturn(spaceIdentity);
        Identity john = mockUserIdentity("42", "john", "John Doe");
        when(john.getProviderId()).thenReturn("organization");
        Identity johnSpace = mock(Identity.class);
        when(johnSpace.getId()).thenReturn("6");
        when(johnSpace.getProviderId()).thenReturn("space");
        when(johnSpace.getRemoteId()).thenReturn("john");
        when(johnSpace.isSpace()).thenReturn(true);
        when(identityManager.getOrCreateSpaceIdentity("john")).thenReturn(johnSpace);
        FileNode node = new FileNode();
        node.setId("fileId");
        node.setPath("/Groups/spaces/testspace");
        when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(false);
        String managers = PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name();
        String whole = PermissionRole.ALL.name();
        node.setAcl(new NodePermission(true,
                                       true,
                                       false,
                                       false,
                                       List.of(new PermissionEntry(john, "read", whole),
                                               new PermissionEntry(johnSpace, "set_property", managers)),
                                       null,
                                       null,
                                       null));

        List<PermissionEntryEntity> rows = invokeToNodePermissionEntity(node).getCollaborators();
        assertEquals(2, rows.size());
        PermissionEntryEntity spaceRow = rows.stream().filter(r -> "space".equals(r.getIdentity().getProviderId())).findFirst().orElseThrow();
        PermissionEntryEntity userRow = rows.stream().filter(r -> "organization".equals(r.getIdentity().getProviderId())).findFirst().orElseThrow();
        assertEquals("edit", spaceRow.getPermission());
        assertEquals(managers, spaceRow.getRole());
        assertNull(spaceRow.getOtherRoles());
        assertEquals("read", userRow.getPermission());
        assertNull(userRow.getOtherRoles());

        node.setAcl(new NodePermission(true,
                                       true,
                                       false,
                                       false,
                                       List.of(new PermissionEntry(john, "set_property", whole),
                                               new PermissionEntry(johnSpace, "read", managers)),
                                       null,
                                       null,
                                       null));
        rows = invokeToNodePermissionEntity(node).getCollaborators();
        assertEquals(2, rows.size());
        assertTrue(rows.stream().allMatch(r -> r.getOtherRoles() == null));
        assertEquals("read " + managers,
                     rows.stream().filter(r -> "space".equals(r.getIdentity().getProviderId())).map(r -> r.getPermission() + " " + r.getRole()).findFirst().orElseThrow());

        node.setAcl(new NodePermission(true,
                                       true,
                                       false,
                                       false,
                                       List.of(new PermissionEntry(johnSpace, "set_property", whole),
                                               new PermissionEntry(johnSpace, "set_property", managers)),
                                       null,
                                       null,
                                       null));
        PermissionEntryEntity row = invokeToNodePermissionEntity(node).getCollaborators().get(0);
        assertEquals(java.util.Map.of(managers, "edit"), row.getOtherRoles());
        AbstractNodeEntity nodeEntity = new AbstractNodeEntity(true);
        nodeEntity.setPath("/Groups/spaces/testspace");
        NodePermissionEntity acl = new NodePermissionEntity();
        acl.setVisibilityChoice(Visibility.SPECIFIC_COLLABORATOR.name());
        acl.setCollaborators(List.of(row));
        nodeEntity.setAcl(acl);
        assertEquals(List.of("edit " + whole, "edit " + managers), writtenEntries(nodeEntity));
        row.setPermission("read");
        assertEquals(List.of("read " + whole, "read " + managers), writtenEntries(nodeEntity));
    }

  /** @return the entries the node's one collaborator is written with, as "permission role" */
  private List<String> writtenEntries(AbstractNodeEntity nodeEntity) {
    List<PermissionEntry> entries = EntityBuilder.toNodePermission(nodeEntity, documentFileService, spaceService, identityManager)
                                                 .getPermissions();
    // The last entry is the document's own space, appended after the collaborators
    return entries.subList(0, entries.size() - 1).stream().map(entry -> entry.getPermission() + " " + entry.getRole()).toList();
  }

  private void assertRow(FileNode node, String permission, String role, PermissionEntry... entries) throws Exception {
    node.setAcl(new NodePermission(true, true, false, false, List.of(entries), null, null, null));
    PermissionEntryEntity row = invokeToNodePermissionEntity(node).getCollaborators().get(0);
    assertEquals(permission, row.getPermission());
    assertEquals(role, row.getRole());
  }

  /** @return the role the node's one collaborator is written with */
  private String writtenRole(AbstractNodeEntity nodeEntity) {
    return EntityBuilder.toNodePermission(nodeEntity, documentFileService, spaceService, identityManager)
                        .getPermissions()
                        .get(0)
                        .getRole();
  }

  private Identity mockUserIdentity(String id, String remoteId, String fullName) {
    Identity userIdentity = mock(Identity.class);
    when(userIdentity.getId()).thenReturn(id);
    when(userIdentity.getRemoteId()).thenReturn(remoteId);
    when(userIdentity.isUser()).thenReturn(true);
    Profile profile = mock(Profile.class);
    when(profile.getFullName()).thenReturn(fullName);
    when(userIdentity.getProfile()).thenReturn(profile);
    return userIdentity;
  }

  /**
   * The collaborators of a node the caller cannot edit are the entries of the caller's
   * own access: the caller, the spaces and the groups the caller belongs to, whatever
   * their permission types. Every other identity is left out, the ones holding a
   * {@code read} entry included.
   */
  @Test
  public void toNodePermissionEntityGivesAReaderOnlyTheEntriesOfTheirOwnAccess() throws Exception {
    NodePermissionEntity result = invokeToNodePermissionEntity(nodeSharedWithSeveralIdentities(false), readerAclIdentity());

    assertEquals(Map.of("reader", "read",
                        // the space's entries are read together: its managers hold the edit ones
                        "myspace", "edit",
                        "/platform/users", "read"),
                 collaboratorPermissions(result));
  }

  @Test
  public void toNodePermissionEntityGivesAnEditorEveryEntry() throws Exception {
    NodePermissionEntity result = invokeToNodePermissionEntity(nodeSharedWithSeveralIdentities(true), readerAclIdentity());

    assertEquals(Map.of("reader", "read",
                        "raul", "edit",
                        "myspace", "edit",
                        "otherspace", "edit",
                        "/platform/users", "read",
                        "/organization/finance", "edit"),
                 collaboratorPermissions(result));
  }

  @Test
  public void toNodePermissionEntityGivesAReaderMatchedByNoEntryAnEmptyList() throws Exception {
    NodePermissionEntity stranger = invokeToNodePermissionEntity(nodeSharedWithSeveralIdentities(false),
                                                                 new org.exoplatform.services.security.Identity("stranger"));
    assertTrue(stranger.getCollaborators().isEmpty());

    NodePermissionEntity withoutIdentity = invokeToNodePermissionEntity(nodeSharedWithSeveralIdentities(false), null);
    assertTrue(withoutIdentity.getCollaborators().isEmpty());
  }

  @Test
  public void toNodePermissionEntityGivesAReaderTheSpacesAndGroupsOfAnyMembershipType() throws Exception {
    org.exoplatform.services.security.Identity manager =
                                                       new org.exoplatform.services.security.Identity("stranger",
                                                                                                      List.of(new MembershipEntry("/spaces/otherspace",
                                                                                                                                  "manager"),
                                                                                                              new MembershipEntry("/organization/finance",
                                                                                                                                  "validator")));

    NodePermissionEntity result = invokeToNodePermissionEntity(nodeSharedWithSeveralIdentities(false), manager);

    assertEquals(Map.of("otherspace", "edit", "/organization/finance", "edit"), collaboratorPermissions(result));
  }

  /**
   * The access flags and the visibility name nobody: a reader and an editor of the same
   * entries get the same ones, only the collaborators differ.
   */
  @Test
  public void toNodePermissionEntityKeepsTheVisibilityWhateverTheCallerCanEdit() throws Exception {
    // the space's own entries, read for everyone and edit for everyone
    assertSameVisibility(false, false, true, true, Visibility.ALL_MEMBERS, true);
    // the space's own entries, read for everyone and edit for its managers
    assertSameVisibility(false, false, true, false, Visibility.ALL_MEMBERS, false);
    assertSameVisibility(false, false, false, false, Visibility.SPECIFIC_COLLABORATOR, false);
    assertSameVisibility(true, false, false, false, Visibility.ANYONE, false);
    assertSameVisibility(true, true, false, false, Visibility.COLLABORATORS_AND_PUBLIC_ACCESS, false);
  }

  /**
   * The collaborators are the entries the service gives the caller, whatever the node's
   * access holds: an entry the service leaves out is not listed, while the visibility is
   * still read from the whole list, the space's own entries the service does not give
   * included.
   */
  @Test
  public void toNodePermissionEntityBuildsTheCollaboratorsFromTheEntriesTheServiceGives() throws Exception {
    FileNode node = visibilityNode(false, false, false, true, true);
    NodePermission nodePermission = node.getAcl();
    org.exoplatform.services.security.Identity aclIdentity = readerAclIdentity();
    List<PermissionEntry> raulEntries = nodePermission.getPermissions()
                                                      .stream()
                                                      .filter(entry -> "raul".equals(entry.getIdentity().getRemoteId()))
                                                      .toList();
    assertEquals(4, raulEntries.size());
    when(documentFileService.getCollaborators(nodePermission, aclIdentity)).thenReturn(raulEntries);

    NodePermissionEntity result = invokeToNodePermissionEntity(node, aclIdentity);

    verify(documentFileService).getCollaborators(nodePermission, aclIdentity);
    assertEquals(Map.of("raul", "edit"), collaboratorPermissions(result));
    assertEquals(Visibility.ALL_MEMBERS.name(), result.getVisibilityChoice());
    assertTrue(result.isAllMembersCanEdit());
  }

  private void assertSameVisibility(boolean isPublic,
                                    boolean hasPublicLink,
                                    boolean withSpaceEntries,
                                    boolean spaceEntriesEditForEveryone,
                                    Visibility expectedVisibility,
                                    boolean expectedAllMembersCanEdit) throws Exception {
    NodePermissionEntity editor = invokeToNodePermissionEntity(visibilityNode(true,
                                                                              isPublic,
                                                                              hasPublicLink,
                                                                              withSpaceEntries,
                                                                              spaceEntriesEditForEveryone),
                                                               readerAclIdentity());
    NodePermissionEntity reader = invokeToNodePermissionEntity(visibilityNode(false,
                                                                              isPublic,
                                                                              hasPublicLink,
                                                                              withSpaceEntries,
                                                                              spaceEntriesEditForEveryone),
                                                               readerAclIdentity());

    assertEquals(expectedVisibility.name(), editor.getVisibilityChoice());
    assertEquals(expectedVisibility.name(), reader.getVisibilityChoice());
    assertEquals(expectedAllMembersCanEdit, editor.isAllMembersCanEdit());
    assertEquals(expectedAllMembersCanEdit, reader.isAllMembersCanEdit());
    assertTrue(reader.isCanAccess());
    assertTrue(editor.isCanEdit());
    assertFalse(reader.isCanEdit());
    assertTrue(editor.isCanDelete());
    assertFalse(reader.isCanDelete());
    assertEquals(Set.of("raul", "/organization/finance", "reader"),
                 editor.getCollaborators().stream().map(c -> c.getIdentity().getRemoteId()).collect(Collectors.toSet()));
    assertEquals(Set.of("reader"),
                 reader.getCollaborators().stream().map(c -> c.getIdentity().getRemoteId()).collect(Collectors.toSet()));
  }

  /**
   * A node of the space {@code testspace}'s drive whose access holds, when asked, the
   * space's own entries (the ones that set the visibility), one other user, one group
   * and the reader.
   */
  private FileNode visibilityNode(boolean canEdit,
                                  boolean isPublic,
                                  boolean hasPublicLink,
                                  boolean withSpaceEntries,
                                  boolean spaceEntriesEditForEveryone) {
    Identity ownerSpaceIdentity = mockOwnerSpace();
    Identity raul = mockUserIdentity("43", "raul", "Raul Collab");
    Identity reader = mockUserIdentity("50", "reader", "Reader One");
    Identity finance = mockGroupIdentity("/organization/finance");
    List<PermissionEntry> entries = new ArrayList<>();
    if (withSpaceEntries) {
      entries.add(new PermissionEntry(ownerSpaceIdentity, "read", PermissionRole.ALL.name()));
      String editRole = spaceEntriesEditForEveryone ? PermissionRole.ALL.name()
                                                    : PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name();
      for (String permissionType : List.of("add_node", "set_property", "remove")) {
        entries.add(new PermissionEntry(ownerSpaceIdentity, permissionType, editRole));
      }
    }
    addFullGrant(entries, raul);
    entries.add(new PermissionEntry(finance, "read", PermissionRole.ALL.name()));
    entries.add(new PermissionEntry(reader, "read", PermissionRole.ALL.name()));
    FileNode node = new FileNode();
    node.setId("fileId");
    node.setPath("/Groups/spaces/testspace");
    node.setCreatorId(42);
    when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(hasPublicLink);
    node.setAcl(new NodePermission(true, canEdit, canEdit, isPublic, entries, null, null, null));
    return node;
  }

  /**
   * A node of the space {@code testspace}'s drive shared with other users, spaces and
   * groups, the reader, the space {@code myspace} (read for its members, edit for its
   * managers) and the group {@code /platform/users} being the reader's own access.
   */
  private FileNode nodeSharedWithSeveralIdentities(boolean canEdit) {
    mockOwnerSpace();
    Identity raul = mockUserIdentity("43", "raul", "Raul Collab");
    Identity reader = mockUserIdentity("50", "reader", "Reader One");
    Identity mySpace = mockSpaceIdentity("60", "myspace", "/spaces/myspace");
    Identity otherSpace = mockSpaceIdentity("61", "otherspace", "/spaces/otherspace");
    Identity myGroup = mockGroupIdentity("/platform/users");
    Identity otherGroup = mockGroupIdentity("/organization/finance");

    List<PermissionEntry> entries = new ArrayList<>();
    addFullGrant(entries, raul);
    addFullGrant(entries, otherSpace);
    addFullGrant(entries, otherGroup);
    entries.add(new PermissionEntry(reader, "read", PermissionRole.ALL.name()));
    entries.add(new PermissionEntry(mySpace, "read", PermissionRole.ALL.name()));
    for (String permissionType : List.of("add_node", "set_property", "remove")) {
      entries.add(new PermissionEntry(mySpace, permissionType, PermissionRole.MANAGERS_REDACTORS_PUBLISHERS.name()));
    }
    entries.add(new PermissionEntry(myGroup, "read", PermissionRole.ALL.name()));

    FileNode node = new FileNode();
    node.setId("fileId");
    node.setPath("/Groups/spaces/testspace");
    node.setCreatorId(42);
    when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(false);
    node.setAcl(new NodePermission(true, canEdit, canEdit, false, entries, null, null, null));
    return node;
  }

  private Identity mockOwnerSpace() {
    Identity ownerSpaceIdentity = mockSpaceIdentity("999", "testspace", "/spaces/testspace");
    Space ownerSpace = spaceService.getSpaceByPrettyName("testspace");
    when(spaceService.getSpaceByGroupId("/spaces/testspace")).thenReturn(ownerSpace);
    when(identityManager.getOrCreateSpaceIdentity("testspace")).thenReturn(ownerSpaceIdentity);
    return ownerSpaceIdentity;
  }

  private void addFullGrant(List<PermissionEntry> entries, Identity identity) {
    for (String permissionType : List.of("read", "add_node", "set_property", "remove")) {
      entries.add(new PermissionEntry(identity, permissionType, PermissionRole.ALL.name()));
    }
  }

  private org.exoplatform.services.security.Identity readerAclIdentity() {
    return new org.exoplatform.services.security.Identity("reader",
                                                          List.of(new MembershipEntry("/spaces/myspace", "member"),
                                                                  new MembershipEntry("/platform/users", "member")));
  }

  private Map<String, String> collaboratorPermissions(NodePermissionEntity entity) {
    Map<String, String> permissions = new HashMap<>();
    for (PermissionEntryEntity collaborator : entity.getCollaborators()) {
      assertNull("One entry per identity", permissions.put(collaborator.getIdentity().getRemoteId(), collaborator.getPermission()));
    }
    return permissions;
  }

  private Identity mockSpaceIdentity(String id, String prettyName, String groupId) {
    Identity spaceIdentity = mock(Identity.class);
    when(spaceIdentity.getId()).thenReturn(id);
    when(spaceIdentity.getRemoteId()).thenReturn(prettyName);
    when(spaceIdentity.getProviderId()).thenReturn("space");
    when(spaceIdentity.isSpace()).thenReturn(true);
    Space space = new Space();
    space.setPrettyName(prettyName);
    space.setDisplayName(prettyName);
    space.setGroupId(groupId);
    when(spaceService.getSpaceByPrettyName(prettyName)).thenReturn(space);
    return spaceIdentity;
  }

  private Identity mockGroupIdentity(String groupId) {
    Identity groupIdentity = mock(Identity.class);
    when(groupIdentity.getId()).thenReturn("group:" + groupId);
    when(groupIdentity.getRemoteId()).thenReturn(groupId);
    when(groupIdentity.getProviderId()).thenReturn("group");
    Profile profile = mock(Profile.class);
    when(profile.getFullName()).thenReturn(groupId);
    when(groupIdentity.getProfile()).thenReturn(profile);
    return groupIdentity;
  }

  /** A page reads its public access links at once, whatever its size (EXO-97447). */
  @Test
  public void aListingReadsItsPublicLinksInOneCall() {
    mockOwnerSpace();
    List<AbstractNode> page = List.of(publicNode(new FileNode(), "linkedFile"),
                                      publicNode(new FileNode(), "file"),
                                      publicNode(new FolderNode(), "linkedFolder"),
                                      publicNode(new FolderNode(), "folder"));
    when(publicDocumentAccessService.getDocumentIdsWithPublicAccess(List.of("linkedFile", "file", "linkedFolder", "folder")))
        .thenReturn(Set.of("linkedFile", "linkedFolder"));

    List<AbstractNodeEntity> entities = toListing(page);

    verify(publicDocumentAccessService).getDocumentIdsWithPublicAccess(List.of("linkedFile", "file", "linkedFolder", "folder"));
    verify(publicDocumentAccessService, never()).hasDocumentPublicAccess(anyString());
    // Same items, in the same order, each with its own link state
    assertEquals(List.of("linkedFile", "file", "linkedFolder", "folder"),
                 entities.stream().map(AbstractNodeEntity::getId).toList());
    assertEquals(List.of(Visibility.COLLABORATORS_AND_PUBLIC_ACCESS.name(),
                         Visibility.ANYONE.name(),
                         Visibility.COLLABORATORS_AND_PUBLIC_ACCESS.name(),
                         Visibility.ANYONE.name()),
                 entities.stream().map(entity -> entity.getAcl().getVisibilityChoice()).toList());
  }

  /** A listing whose links cannot be read fails, rather than showing its items without their link (EXO-97447). */
  @Test
  public void aListingFailsWhenItsPublicLinksCannotBeRead() {
    mockOwnerSpace();
    List<AbstractNode> page = List.of(publicNode(new FileNode(), "linkedFile"));
    IllegalStateException failure = new IllegalStateException("links cannot be read");
    when(publicDocumentAccessService.getDocumentIdsWithPublicAccess(List.of("linkedFile"))).thenThrow(failure);

    assertSame(failure, assertThrows(IllegalStateException.class, () -> toListing(page)));
  }

  @Test
  public void aListingWithNoAccessListReadsNoPublicLink() {
    FileNode node = new FileNode();
    node.setId("fileId");
    node.setPath("/Groups/spaces/testspace");

    assertEquals(1, toListing(List.of(node)).size());
    assertEquals(0, toListing(List.of()).size());

    verify(publicDocumentAccessService, never()).getDocumentIdsWithPublicAccess(any());
    verify(publicDocumentAccessService, never()).hasDocumentPublicAccess(anyString());
  }

  @Test
  public void aSingleDocumentKeepsItsOwnPublicLinkRead() {
    mockOwnerSpace();
    when(publicDocumentAccessService.hasDocumentPublicAccess("fileId")).thenReturn(true);

    AbstractNodeEntity entity = EntityBuilder.toDocumentItemEntity(documentFileService,
                                                                   identityManager,
                                                                   spaceService,
                                                                   mock(MetadataService.class),
                                                                   publicDocumentAccessService,
                                                                   publicNode(new FileNode(), "fileId"),
                                                                   null,
                                                                   1L);

    assertEquals(Visibility.COLLABORATORS_AND_PUBLIC_ACCESS.name(), entity.getAcl().getVisibilityChoice());
    verify(publicDocumentAccessService, never()).getDocumentIdsWithPublicAccess(any());
  }

  private AbstractNode publicNode(AbstractNode node, String id) {
    node.setId(id);
    node.setPath("/Groups/spaces/testspace");
    node.setCreatorId(42);
    node.setAcl(new NodePermission(true, false, false, true, new ArrayList<>(), null, null, null));
    return node;
  }

  private List<AbstractNodeEntity> toListing(List<AbstractNode> page) {
    return EntityBuilder.toDocumentItemEntities(documentFileService,
                                                identityManager,
                                                spaceService,
                                                mock(MetadataService.class),
                                                publicDocumentAccessService,
                                                page,
                                                null,
                                                1L);
  }

  @Test
  public void encodeNamePreservesPlusSign() throws Exception {
    FileNode node = new FileNode();
    node.setName("ABD + DEF.docx");
    assertEquals("ABD + DEF.docx", invokeEncodeName(node));
  }

  private NodePermissionEntity invokeToNodePermissionEntity(FileNode node) throws Exception {
    return invokeToNodePermissionEntity(node, new org.exoplatform.services.security.Identity("caller"));
  }

  private NodePermissionEntity invokeToNodePermissionEntity(FileNode node,
                                                            org.exoplatform.services.security.Identity aclIdentity) throws Exception {
    Method method = EntityBuilder.class.getDeclaredMethod("toNodePermissionEntity",
                                                          DocumentFileService.class,
                                                          org.exoplatform.documents.model.AbstractNode.class,
                                                          IdentityManager.class,
                                                          SpaceService.class,
                                                          Predicate.class,
                                                          org.exoplatform.services.security.Identity.class);
    method.setAccessible(true);
    return (NodePermissionEntity) method.invoke(null,
                                                documentFileService,
                                                node,
                                                identityManager,
                                                spaceService,
                                                (Predicate<String>) publicDocumentAccessService::hasDocumentPublicAccess,
                                                aclIdentity);
  }

  private String invokeEncodeName(FileNode node) throws Exception {
    Method method = EntityBuilder.class.getDeclaredMethod("encodeName",
                                                          org.exoplatform.documents.model.AbstractNode.class);
    method.setAccessible(true);
    return (String) method.invoke(null, node);
  }
}
