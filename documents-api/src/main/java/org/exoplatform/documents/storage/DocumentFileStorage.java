/*
 * Copyright (C) 2021 eXo Platform SAS
 *  
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.constant.ContentReadKind;
import org.exoplatform.documents.constant.TranscriptionStatus;
import org.exoplatform.documents.constant.UploadConflictAction;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.exception.DownloadArchiveNotReadyException;
import org.exoplatform.documents.model.*;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.space.model.Space;

import io.meeds.portal.thumbnail.model.FileContent;

public interface DocumentFileStorage {

  /**
   * Retrieves the Root folder Path of a Space
   * 
   * @param spaceId {@link Space} technical identifier
   * @param aclIdentity user willing to access the space's root folder
   * @return the root {@link FolderNode} for the designated space
   * @throws ObjectNotFoundException when the space doesn't exist
   */
  FolderNode getSpaceRootFolder(long spaceId, Identity aclIdentity) throws ObjectNotFoundException;

  /**
   * Retrieves the Root folder Path of a user
   * 
   * @param aclIdentity user willing to access his/her own root folder
   * @return the root {@link FolderNode} for the designated user
   */
  FolderNode getPersonalRootFolder(Identity aclIdentity);

  /**
   * Return the root folder owner
   * {@link org.exoplatform.social.core.identity.model.Identity} id
   * 
   * @param documentId JCR Node Id by example
   * @return {@link org.exoplatform.social.core.identity.model.Identity} id
   */
  long getRootFolderOwnerId(String documentId);

  /**
   * Retrieves a list of accessible files, for a selected user, by applying the
   * designated filter. The returned results will be of type {@link FileNode}
   * only. The ownerId of filter object will be used to select the list of
   * accessible Nodes to retrieve switch a timeline.
   * 
   * @param filter {@link DocumentTimelineFilter} that contains filtering
   *          criteria
   * @param offset Offset of the result list
   * @param limit Limit of the result list
   * @param aclIdentity {@link Identity} of the user acessing files
   * @return {@link List} of {@link AbstractNode}
   * @throws ObjectNotFoundException when parentFolderId doesn't exisits
   */
  List<FileNode> getFilesTimeline(DocumentTimelineFilter filter,
                                  Identity aclIdentity,
                                  int offset,
                                  int limit) throws ObjectNotFoundException;

  /**
   * @param keyword Search term
   * @param identity User ACL {@link org.exoplatform.services.security.Identity}
   * @param offset search offset
   * @param limit search limit
   * @return {@link List} of found {@link FileNode} available for user
   */
  List<FileNode> search(String keyword, Identity identity, int offset, int limit);

  /**
   * @param filter {@link DocumentTimelineFilter} to restrict search results
   * @param identity User ACL {@link org.exoplatform.services.security.Identity}
   * @param offset search offset
   * @param limit search limit
   * @return {@link List} of found {@link FileNode} available for user
   */
  List<FileNode> search(DocumentTimelineFilter filter, Identity identity, int offset, int limit);

  /**
   * Retrieves a list of biggest accessible files, for a selected user.
   * The returned results will be of type {@link FileNode}
   * only. The ownerId of filter object will be used to select the list of
   * accessible Nodes to retrieve.
   *
   * @param offset Offset of the result list
   * @param limit Limit of the result list
   * @param aclIdentity {@link Identity} of the user acessing files
   * @param ownerId {@link Identity} of the identity in which search files
   * @return {@link List} of {@link AbstractNode}
   * @throws ObjectNotFoundException when parentFolderId doesn't exisits
   */
  List<AbstractNode> getBiggestDocuments(Long ownerId,
                                 Identity aclIdentity,
                                 int offset,
                                 int limit) throws ObjectNotFoundException;

  long calculateFilesSize(Long ownerId, Identity aclIdentity) throws ObjectNotFoundException;

  /**
   * Retrieves the number of existing files by group.
   *
   * @param filter {@link DocumentFolderFilter} that contains filtering criteria
   * @param aclIdentity {@link Identity} of the user acessing files
   * @return {@link DocumentGroupsSize}
   * @throws ObjectNotFoundException when parentFolderId doesn't exisits
   */

  DocumentGroupsSize getGroupDocumentsCount(DocumentTimelineFilter filter, Identity aclIdentity) throws ObjectNotFoundException;

  /**
   * Retrieves a list of accessible files, for a selected user, by applying the
   * designated filter. The parentForlderId of filter object will be used to
   * select the list of Nodes to retrieve. Without a search criterion, the
   * folder's children are listed folders first, then files, a shortcut with
   * its target's kind, and a shortcut whose target is gone or can't be read
   * left out; the offset and the limit page over that listing, so successive
   * pages neither skip nor repeat a child.
   * 
   * @param filter {@link DocumentFolderFilter} that contains filtering criteria
   * @param offset Offset of the result list
   * @param limit Limit of the result list; without a search criterion, none
   *          when zero or less
   * @param aclIdentity {@link Identity} of the user acessing files
   * @return {@link List} of {@link AbstractNode}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId
   * @throws ObjectNotFoundException when parentFolderId doesn't exisits
   */
  List<AbstractNode> getFolderChildNodes(DocumentFolderFilter filter,
                                         Identity aclIdentity,
                                         int offset,
                                         int limit) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * Retrieves breadcrumb of the given node.
   *
   * @param folderId Id of the given folder
   * @param aclIdentity {@link Identity} of the user acessing files
   * @return {@link List} of {@link AbstractNode}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId
   * @throws ObjectNotFoundException when folderId doesn't exisits
   */
  List<BreadCrumbItem> getBreadcrumb(long ownerId, String folderId, String folderPath, Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * Retrieves breadcrumb of the given node.
   *
   * @param folderId Id of the given folder
   * @param aclIdentity {@link Identity} of the user acessing files
   * @param withChildren get all children
   * @return {@link List} of {@link AbstractNode}
   */
  List<FullTreeItem> getFullTreeData(long ownerId, String folderId, String destinationFolderPath, Identity aclIdentity, boolean withChildren, boolean showHidden) throws IllegalAccessException, ObjectNotFoundException;


  /**
   * Set the document visibility.
   *
   * @param ownerId the owner Id
   * @param documentID theDocument Id
   * @param hidden the hidden value
   * @param aclIdentity user Identuty
   */
    void setDocumentVisibility(long ownerId, String documentID, Boolean hidden, Identity aclIdentity) throws ObjectAlreadyExistsException, ObjectNotFoundException;

    /**
   * Duplicate the given node.
   *
   * @param fileId Id of the given file
   * @param aclIdentity {@link Identity} of the user acessing files
   * @return  {@link AbstractNode}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId
   * @throws DocumentSharingRefusedException when the document's space keeps
   *           its documents inside and the node's folder lies outside it: a shortcut kept
   *           outside its target's space
   *           ({@link DocumentSharingRefusedException#KEPT_INSIDE_COPY_MOVE_SHORTCUT}),
   *           decided before anything is written
   * @throws ObjectNotFoundException when folderId doesn't exisits
   */
  AbstractNode duplicateDocument(long ownerId, String fileId, String prefixClone, Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * Copy the given node.
   *
   * @param nodeId           Id of the given file
   * @param destintionNodeId Id of the destination folder
   * @param aclIdentity      {@link Identity} of the user acessing files
   * @return {@link AbstractNode}
   * @throws DocumentSharingRefusedException when the document's space keeps
   *           its documents inside and the destination lies outside it
   *           ({@link DocumentSharingRefusedException#KEPT_INSIDE_COPY_MOVE_SHORTCUT}),
   *           decided before anything is written
   * @throws ObjectNotFoundException when folderId doesn't exisits
   */
  public AbstractNode copyDocument(String nodeId, String destintionNodeId, Identity aclIdentity) throws IllegalAccessException,
                                                                                                ObjectNotFoundException;

  /**
   * Decides, under "Keep documents inside the space", whether a document may
   * be copied into a folder, with the rule a copy applies, on the folder an
   * import writes into, without writing anything.
   * The document and the folder are read in the session of the current
   * thread's user ({@code getUserSessionProvider}): the identity given must be
   * the request's user. A folder shortcut is followed there to its folder,
   * not found when the user cannot read it, and decided even when that folder
   * is in the trash, where {@link #copyDocument} answers not found. The space
   * guard then decides each node's space: a shortcut as its target, which it
   * reads through a system session, even one the user cannot read, and a node
   * in the trash, read by its id too, by its restore path; whether the write
   * that follows may go into a trashed folder is that write's own rule.
   *
   * @param sourceId identifier of the document copied
   * @param destinationFolderId identifier of the folder the copy goes to
   * @param aclIdentity {@link Identity} of the user copying it
   * @param action the operation, reported when the refusal is logged
   * @throws DocumentSharingRefusedException when the document's space keeps
   *           its documents inside and the destination lies outside it
   *           ({@link DocumentSharingRefusedException#KEPT_INSIDE_COPY_MOVE_SHORTCUT}),
   *           decided before anything is written
   * @throws ObjectNotFoundException when the user cannot read the document
   *           or the folder
   * @throws IllegalArgumentException when the destination is not a folder
   */
  void checkCanCopyInto(String sourceId, String destinationFolderId, Identity aclIdentity, String action) throws IllegalAccessException,
                                                                                                          ObjectNotFoundException;

  /**
   * Creates a document from a template document: copies the template node, or
   * the target of a shortcut template, into the destination folder under the
   * given title, in one call, and broadcasts the document creation event the
   * blank-document paths broadcast, so Analytics records one document creation
   * whatever the name the user chose. The Documents app's Duplicate and
   * copy-paste keep {@link #copyDocument} and record nothing.
   *
   * @param ownerId owner identity id, used when destinationFolderId is blank
   * @param templateDocumentId identifier of the template document node
   * @param destinationFolderId identifier of the destination folder node
   * @param title title the user gave, with or without the template's extension
   * @param aclIdentity {@link Identity} of the user creating the document
   * @return the created {@link AbstractNode}, the copy itself
   * @throws IllegalAccessException when the user may not add a document to the
   *           destination folder
   * @throws DocumentSharingRefusedException when the template's space keeps
   *           its documents inside and the destination lies outside it
   *           ({@link DocumentSharingRefusedException#KEPT_INSIDE_COPY_MOVE_SHORTCUT}),
   *           decided before anything is written
   * @throws ObjectNotFoundException when the template document or the
   *           destination folder doesn't exist
   * @throws ObjectAlreadyExistsException when the destination folder already
   *           holds a node of the computed name
   */
  AbstractNode createDocumentFromTemplateDocument(long ownerId,
                                                  String templateDocumentId,
                                                  String destinationFolderId,
                                                  String title,
                                                  Identity aclIdentity) throws IllegalAccessException,
                                                                        ObjectNotFoundException,
                                                                        ObjectAlreadyExistsException;

  /**
   * Move the given node.
   *
   * @param session current jcr session
   * @param fileId Id of the given file
   * @param aclIdentity {@link Identity} of the user acessing files
   * @param conflictAction conflict action
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId, or may not add to
   *           the destination (D-37, its canAdd false: a folder whose entries
   *           do not give the user add_node and set_property and that the user
   *           does not own in their own personal folder, or a node that is not
   *           a folder); nothing is written then
   * @throws DocumentSharingRefusedException when the document's space keeps
   *           its documents inside and the destination lies outside it or
   *           cannot be read
   *           ({@link DocumentSharingRefusedException#KEPT_INSIDE_COPY_MOVE_SHORTCUT}),
   *           decided before anything is written; but for a shortcut lying in
   *           the moving user's own personal drive, moved to that drive or to
   *           a folder under it
   * @throws ObjectNotFoundException when folderId doesn't exisits
   * @throws ObjectAlreadyExistsException when file with same name already exists
   *           in the target path
   */
  void moveDocument(Session session,
                    long ownerId,
                    String fileId,
                    String destPath,
                    Identity aclIdentity,
                    String conflictAction) throws Exception;

  /**
   * Move the given node.
   *
   * @param fileId Id of the given file
   * @param aclIdentity {@link Identity} of the user acessing files
   * @param conflictAction conflict action
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId, or may not add to
   *           the destination (D-37, its canAdd false: a folder whose entries
   *           do not give the user add_node and set_property and that the user
   *           does not own in their own personal folder, or a node that is not
   *           a folder); nothing is written then
   * @throws ObjectNotFoundException when folderId doesn't exisits
   * @throws ObjectAlreadyExistsException when file with same name already exists
   *           in the target path
   */
  void moveDocument(long ownerId, String fileId, String destPath, Identity aclIdentity, String conflictAction) throws IllegalAccessException, ObjectNotFoundException, ObjectAlreadyExistsException;

  AbstractNode createFolder(long ownerId, String folderId, String folderPath, String title, Identity aclIdentity) throws IllegalAccessException,  ObjectAlreadyExistsException,
                                                                               ObjectNotFoundException;

  /**
   * Creates the last folder of a path of folder titles under a folder, each
   * folder of the path before it reused when its parent holds one of that
   * name, created otherwise. A folder is found by the node name its title
   * gives, as {@link #createFolder} names it, so it is found wherever it
   * sorts among its parent's children; a node of that name that is not a
   * plain folder (a file, a shortcut, a hidden folder) can't be reused.
   *
   * @param folderId the folder the path starts under
   * @param titles the folder titles, the first under that folder, each next
   *          one under the previous
   * @param aclIdentity the user creating the folders
   * @return the last folder of the path, created
   * @throws IllegalArgumentException when a title is not valid, or a node of
   *           a title's name can't be reused as a folder
   * @throws IllegalAccessException when the user can't add a folder where one
   *           is missing
   * @throws ObjectAlreadyExistsException when the last folder of the path
   *           exists already
   * @throws ObjectNotFoundException when the starting folder can't be found
   */
  AbstractNode createFolderPath(String folderId, List<String> titles, Identity aclIdentity) throws IllegalAccessException,
                                                                                              ObjectAlreadyExistsException,
                                                                                              ObjectNotFoundException;

  /**
   * Creates a new empty office document (Word/Excel/PowerPoint/ODF) from the
   * platform's blank template, by delegating to the ecms {@code DocumentService}.
   *
   * @param ownerId owner identity id (used when folderId is blank to resolve the
   *          identity root folder)
   * @param folderId identifier of the parent folder node
   * @param folderPath optional relative path under the parent folder
   * @param title document title (should already include the file extension)
   * @param documentType office document extension (e.g. docx, xlsx, pptx, odt,
   *          ods, odp) matched against the installed template providers
   * @param aclIdentity ACL identity of the user creating the document
   * @return the created {@link AbstractNode}
   * @throws IllegalAccessException when the user isn't allowed to edit the parent
   *           folder
   * @throws ObjectNotFoundException when the parent folder or a matching template
   *           doesn't exist
   * @throws ObjectAlreadyExistsException when a document with the same name
   *           already exists in the target folder
   */
  AbstractNode createDocumentFromTemplate(long ownerId, String folderId, String folderPath, String title, String documentType, Identity aclIdentity) throws IllegalAccessException,
                                                                               ObjectNotFoundException,
                                                                               ObjectAlreadyExistsException;

  /**
   * Checks a file's content with the platform's upload validators, as a new
   * file uploaded from a browser is checked.
   *
   * @param fileName the file name
   * @param mimeType the file's type
   * @param content the file's content
   * @throws IllegalArgumentException when a validator refuses the file, with
   *           its message
   */
  default void validateUploadedContent(String fileName, String mimeType, byte[] content) {
    throw new UnsupportedOperationException();
  }

  /**
   * Checks a file on disk with the platform's upload validators, as a new file
   * uploaded from a browser is checked, each validator reading it from a fresh
   * stream: the file is never read whole into memory.
   *
   * @param fileName the file name the validators check
   * @param mimeType the file's type
   * @param file the file's location on disk
   * @throws IllegalArgumentException when a validator refuses the file, with
   *           its message
   * @throws IllegalStateException when the file can't be read
   */
  default void validateUploadedFile(String fileName, String mimeType, Path file) {
    throw new UnsupportedOperationException();
  }

  /**
   * Checks an upload can be filed under a name in a folder with a conflict
   * action, as {@link #saveUploadedDocument} checks it when it files it.
   *
   * @param folderId the folder
   * @param name the file name, with its extension
   * @param conflictAction what to do when the folder holds a file of that name
   * @param aclIdentity the user
   * @throws IllegalArgumentException when the folder is not a folder, or a
   *           new version is asked of a document of that name that is not a
   *           file (a folder or a shortcut), or keeps no versions
   * @throws IllegalStateException when the folder can't be read
   * @throws ObjectNotFoundException when the folder doesn't exist
   */
  default void checkUploadConflict(String folderId,
                                   String name,
                                   UploadConflictAction conflictAction,
                                   Identity aclIdentity) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Files an uploaded file into a folder the way the Documents app files an
   * upload, as the user: under the user's own session, with the same activity,
   * events, hidden state and name handling.
   *
   * @param folderId the folder the file is filed into
   * @param uploadId the upload, registered in the platform's upload service;
   *          it is consumed once the file is filed
   * @param name the file name, with its extension
   * @param conflictAction what to do when the folder holds a file of that name
   * @param aclIdentity the user filing it
   * @return the filed document
   * @throws IllegalArgumentException when the name is blank, the folder is
   *           not a folder, or a new version is asked of a document of that
   *           name that is not a file (a folder or a shortcut), or keeps no versions
   * @throws IllegalStateException when the file couldn't be filed, or read
   *           back once filed
   * @throws IllegalAccessException when the user can't add documents to the
   *           folder
   * @throws ObjectNotFoundException when the folder or the upload doesn't exist
   */
  default FileNode saveUploadedDocument(String folderId,
                                        String uploadId,
                                        String name,
                                        UploadConflictAction conflictAction,
                                        Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Proposes the title of a new folder under a folder: the title, followed by
   * the first number that is free when the folder holds one of that name.
   *
   * @deprecated kept for binary compatibility only. It carries no user, so a
   *             folder in the trash is answered as a missing one, whoever asked.
   *             Use {@link #getNewName(long, String, String, String, Identity)},
   *             which resolves the folder with the caller's identity and read
   *             permission. Since 7.3.x; not scheduled for removal.
   */
  @Deprecated(since = "7.3.x")
  String getNewName(long ownerId,
                    String folderId,
                    String folderPath,
                    String title) throws IllegalAccessException,
                                                 ObjectAlreadyExistsException,
                                                 ObjectNotFoundException;

  /**
   * Proposes the title of a new folder under a folder: the title, followed by
   * the first number that is free when the folder holds one of that name. The
   * folder is resolved with the caller's identity and read permission.
   *
   * @param ownerId owner identity id (used when folderId is blank)
   * @param folderId identifier of the folder
   * @param folderPath optional relative path under the folder
   * @param title the title wanted
   * @param aclIdentity the identity of the user who asks
   * @throws ObjectNotFoundException when the folder, or the folder path, can't
   *           be found, when the user can't read the folder, or when it is in
   *           the trash and the user is not a platform administrator
   */
  String getNewName(long ownerId,
                    String folderId,
                    String folderPath,
                    String title,
                    Identity aclIdentity) throws IllegalAccessException,
                                          ObjectAlreadyExistsException,
                                          ObjectNotFoundException;

  void renameDocument(long ownerId, String documentID, String title, Identity aclIdentity) throws IllegalAccessException,  ObjectAlreadyExistsException,
                                                                               ObjectNotFoundException;
  default void updatePermissions(String documentID, NodePermission nodePermissionEntity, Identity aclIdentity) {
    updatePermissions(documentID, nodePermissionEntity, aclIdentity, Map.of());
  }

  /**
   * Writes the document's access list the request describes: each requested
   * entry; outside a personal drive, the platform administrators with every
   * right; the document's owner with every right only when the document lies
   * in the owner's own personal drive, a stored owner entry the request does
   * not carry being removed elsewhere like any collaborator's; and, in a
   * space's drive, the saving user with every right when they are a member of
   * the space, neither its manager, redactor nor publisher, and no entry of the
   * list matches them.
   *
   * @param aclIdentity the user who saves, whose memberships decide whether
   *          the save keeps them among the document's collaborators; the list
   *          is written in a session acting as the current thread's user
   * @param storedForms requested group memberships, such as
   *          {@code *:/spaces/team}, each mapped to the stored memberships
   *          written in its place, such as {@code member:/spaces/team}, at the
   *          permission the request gives it; a membership the request leaves
   *          out is removed
   */
  void updatePermissions(String documentID,
                         NodePermission nodePermissionEntity,
                         Identity aclIdentity,
                         Map<String, Set<String>> storedForms);

  /**
   * Starts the download of a list of documents, leaving out those the user
   * can't download. A document the user reads in a space that keeps its
   * documents inside, a shortcut decided as its target, refuses the whole
   * download before it starts, and so does a selected folder holding the
   * spaces' drives (the spaces root or a folder above it) when a drive the
   * user reads there is such a space's; each space's setting is read once. The
   * download's walk then refuses the same way the shortcut targets it follows
   * and the spaces' drives, deleted or quarantined items and versions it
   * enters, ending the download refused, with no archive.
   *
   * @throws ObjectNotFoundException when none of the documents is one the user
   *           can download, the download is then not started
   * @throws DocumentSharingRefusedException with
   *           {@link DocumentSharingRefusedException#KEPT_INSIDE_DOWNLOAD} when
   *           a document's space refuses the download, its setting failing
   *           closed
   * @throws IllegalStateException when the repository, or the space of a
   *           selected document, cannot be read: the download is then not
   *           started
   */
  void downloadDocuments(int actionId,
                         List<AbstractNode> documents,
                         Identity identity,
                         long authenticatedUserId) throws ObjectNotFoundException, DocumentSharingRefusedException;

  /**
   * Shares a document with given user or space
   *
   * @param documentId document id
   * @param destId target user or space identity id
   * @param aclIdentity current user Identity
   * @throws IllegalAccessException
   */
  void shareDocument(String documentId, long destId, Identity aclIdentity, boolean broadcast) throws IllegalAccessException;

  /**
   * Removes the link to the document from the Shared folder of the given user
   * or space: the link of the document's name that points to it. A link of
   * that name to another document stays. The call carries no user, so a
   * document in the trash, or a shortcut to one, is answered as a missing one,
   * whoever asked: use {@link #unShareDocument(String, long, Identity)} for a
   * user's action.
   *
   * @param documentId document id, a shortcut's being its target's
   * @param destId target user or space identity id
   */
  void unShareDocument(String documentId, long destId) throws RepositoryException;

  /**
   * Stops the share of a document with given user or space, on behalf of a user:
   * a document in the trash, or a shortcut to one, is answered as a missing one,
   * unless the user is a platform administrator.
   *
   * @param documentId document id
   * @param destId target user or space identity id
   * @param aclIdentity the identity of the user who stops the share
   */
  void unShareDocument(String documentId, long destId, Identity aclIdentity) throws RepositoryException;

  void notifyMember(String documentId, long destId) throws IllegalAccessException;

  boolean canAccess(String documentID, Identity aclIdentity);

  /**
   * Resolves the space a document belongs to from its stored path: a symlink
   * resolves to its target, a version to its versionable document, a trashed
   * document through its restore path.
   *
   * @param documentId the identifier of a document, or of one of its versions
   * @return the space whose drive holds the document, or null when the document
   *         lies in no space's drive or does not exist
   * @throws IllegalStateException when the document cannot be read: the caller
   *           fails closed
   */
  Space getDocumentSpace(String documentId);

  /**
   * Decides the space keeping its documents inside that holds each named node
   * the acting user reads, as the ecms DocumentSpaceGuard#getKeptInsideSpace
   * decides it, through a system session: a shortcut by its target, a version
   * by its document, a trashed node by its restore path. A reference the user
   * cannot read is answered as one that does not exist, so the answer tells
   * the user nothing of it: a version, which every session reads, is read when
   * the file it versions is, and a history's root version, which versions no
   * content, has none. A node whose stored data no longer matches its node
   * types, which the engine fails to build before its read check, fails the
   * call, as a repository failure does. A shortcut the user reads is decided
   * on its target, whether they read the target or not. A path the user's
   * session does not find as written is resolved as ecms resolves the paths
   * an activity names when it shows or files their documents (through a
   * folder shortcut, with escaped characters), and the node found is
   * decided once the user reads it. A space's settings are read once per
   * call.
   *
   * @param documentIds identifiers of documents, versions or folders
   * @param paths paths, in the default workspace, of documents or folders
   * @param aclIdentity the user acting in the thread, whose session reads the
   *          nodes: that session acts as the thread's user, whatever identity
   *          is given; null when no user acts, the nodes then read through the
   *          system session
   * @return one entry per named node, read, that a space keeping its documents
   *         inside holds; a node that does not exist, that the user cannot
   *         read, or that no such space holds, has none
   * @throws IllegalStateException when the repository or the space store fails
   *           to read a node or its space, or a path cannot be parsed: the
   *           caller fails closed
   */
  List<KeptInsideDocument> getKeptInsideDocuments(Collection<String> documentIds,
                                                  Collection<String> paths,
                                                  Identity aclIdentity);

  /**
   * Decides a user's read of a document's content on the committed settings of
   * its space, read once, before any content is opened. When the space keeps
   * its documents inside, the read is refused unless its kind serves the
   * document's stored media type: a {@link ContentReadKind#DOWNLOAD} never,
   * {@link ContentReadKind#DISPLAY} an image, a video or an audio,
   * {@link ContentReadKind#IMAGE} an image. A shortcut is decided as its
   * target. Nobody is exempt; a document the user does not read is not
   * decided, and its read answers as it does today.
   *
   * @param documentId the document's identifier
   * @param aclIdentity the user's name
   * @param readKind how the content is asked for
   * @return whether the document's space keeps its documents inside, for a
   *         read it lets through
   * @throws DocumentSharingRefusedException with
   *           {@link DocumentSharingRefusedException#KEPT_INSIDE_DOWNLOAD} and
   *           {@link DocumentSharingRefusedException#DOWNLOAD_ACTION}, naming
   *           the space and the document decided, when the space refuses the
   *           read; a space whose setting cannot be read refuses
   * @throws IllegalStateException when the document, its shortcut's target,
   *           whether it is in the trash, or its space cannot be read: the
   *           caller fails closed
   */
  boolean checkContentRead(String documentId,
                           String aclIdentity,
                           ContentReadKind readKind) throws DocumentSharingRefusedException;

  /**
   * Decides a user's read of a document's content as
   * {@link #checkContentRead(String, String, ContentReadKind)} does, for the
   * identity the read itself is then made with, so that the administrators'
   * reading of the trash is the same in the decision and in the read.
   *
   * @param documentId the document's identifier
   * @param identity the identity the content is then read with
   * @param readKind how the content is asked for
   * @return whether the document's space keeps its documents inside, for a
   *         read it lets through
   * @throws DocumentSharingRefusedException as
   *           {@link #checkContentRead(String, String, ContentReadKind)}
   * @throws IllegalStateException as
   *           {@link #checkContentRead(String, String, ContentReadKind)}
   */
  boolean checkContentRead(String documentId,
                           Identity identity,
                           ContentReadKind readKind) throws DocumentSharingRefusedException;

  /**
   * Reads, through a system session, what a change of a space document's
   * access is decided on: the access list the document reads, the identities a
   * save of the requested permissions by this user would write on it, as
   * {@link #updatePermissions(String, NodePermission, Identity, Map)} writes
   * them before the stored forms the caller derives from this read, which can
   * only add the saving member, and the access list of the space's drive root.
   * It reads whatever the caller's rights: the caller has checked that the user
   * may edit the document first.
   *
   * @param documentId the identifier of the document whose access changes; a
   *          symlink's own access list is the one read and written
   * @param space the space the document belongs to
   * @param permissions the permissions a save would write, null when none
   * @param aclIdentity the user who saves them, whose memberships decide
   *          whether the save keeps them among the document's collaborators
   * @return the document's stored and requested access
   * @throws IllegalStateException when the document or the drive root cannot
   *           be read: the caller fails closed
   */
  DocumentAccessChange getAccessChange(String documentId, Space space, NodePermission permissions, Identity aclIdentity);

  default void updateDocumentDescription(long ownerId,
                                         String documentID,
                                         String description,
                                         Identity aclIdentity) throws IllegalStateException, RepositoryException {
    throw new IllegalStateException("updateDocumentDescription not implemented in the target classs");
  }

  /**
   * Updates the Text transcription of a Document
   *
   * @param documentId Video or Audio UUID
   * @param transcription Media Audio Transcription Text
   * @param aclIdentity current user Identity
   * @throws IllegalAccessException when the current user can't edit the
   *           designated document
   */
  default void updateAudioTranscription(String documentId,
                                        String transcription,
                                        Identity aclIdentity) throws IllegalAccessException {
    throw new UnsupportedOperationException();
  }

  /**
   * Updates the Text transcription of a Document
   *
   * @param documentId Video or Audio UUID
   * @param transcription Media Audio Transcription Text
   */
  default void updateAudioTranscription(String documentId,
                                        String transcription) {
    throw new UnsupportedOperationException();
  }

  /**
   * A previously saved media Text transcription content
   *
   * @param documentId Video or Audio UUID
   * @param aclIdentity current user Identity
   * @return the transcription text
   * @throws IllegalAccessException when the current user can't access the
   *           designated document
   */
  default String getAudioTranscription(String documentId, Identity aclIdentity) throws IllegalAccessException {
    throw new UnsupportedOperationException();
  }

  /**
   * A previously saved media Text transcription content
   *
   * @param documentId Video or Audio UUID
   * @return the transcription text
   */
  default String getAudioTranscription(String documentId) {
    throw new UnsupportedOperationException();
  }

  /**
   * The transcription state of a media file, read with the rights of the given
   * user. A file transcribed before the state existed, which holds a transcript
   * but no state, reads as {@link TranscriptionStatus#DONE}; a file never sent
   * to transcription reads with a null status.
   *
   * @param documentId the file's UUID
   * @param aclIdentity the user reading it
   * @return the state, never null
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default TranscriptionState getTranscriptionState(String documentId,
                                                   Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * The transcription state of a media file, read as the system.
   *
   * @param documentId the file's UUID
   * @return the state, never null
   * @throws ObjectNotFoundException when the file does not exist
   */
  default TranscriptionState getTranscriptionState(String documentId) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Writes the transcription state of a media file as the system: every field
   * of the state is written, a null one removed, and the update time set to now.
   *
   * @param documentId the file's UUID
   * @param state the state to write
   * @throws ObjectNotFoundException when the file does not exist
   */
  default void updateTranscriptionState(String documentId, TranscriptionState state) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Marks a media file QUEUED as the system, only when it has no transcription
   * state yet: the read and the write are made in one session, so a run's state is
   * never written over.
   *
   * @param documentId the file's UUID
   * @return true when the state was written, false when the file had one
   * @throws ObjectNotFoundException when the file does not exist, or the session
   *           creating it is not saved yet
   */
  default boolean markTranscriptionQueued(String documentId) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Removes, as the system, the transcription state of a media file not
   * transcribed yet, so that the file reads as never transcribed and can be
   * queued again; a transcribed file, or one with no state, is left as it is.
   *
   * @param documentId the file's UUID
   * @return true when a state was removed
   * @throws ObjectNotFoundException when the file does not exist
   */
  default boolean clearTranscriptionState(String documentId) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Writes, as the system and in one save, the transcript of a media file, its
   * timed segments and its final state.
   *
   * @param documentId the file's UUID
   * @param transcription the transcript's text
   * @param segments the timed segments as a JSON list, or null when there are
   *          none
   * @param state the state to write, {@link TranscriptionStatus#DONE}
   * @throws ObjectNotFoundException when the file does not exist
   */
  default void completeTranscription(String documentId,
                                     String transcription,
                                     String segments,
                                     TranscriptionState state) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * The timed segments of a media file's transcript, read with the rights of
   * the given user.
   *
   * @param documentId the file's UUID
   * @param aclIdentity the user reading it
   * @return the segments as a JSON list, or null when there are none
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default String getTranscriptionSegments(String documentId,
                                          Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * The timed segments of a media file's transcript, read as the system, for
   * the platform's own background work on a transcript.
   *
   * @param documentId the file's UUID
   * @return the segments as a JSON list, or null when there are none
   * @throws ObjectNotFoundException when the file does not exist
   */
  default String getTranscriptionSegments(String documentId) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Writes, as the system, the chapters a media file's transcript is grouped
   * into (EXO-92122), only while the transcript they were made from is still
   * the stored one: done, and with the update time read before making them.
   *
   * @param documentId the file's UUID
   * @param chapters the chapters as a JSON list
   * @param transcriptUpdated the update time of the transcription state the
   *          chapters were made from, in milliseconds since the epoch
   * @return true when written, false when the transcript changed since, or is
   *         not done
   * @throws ObjectNotFoundException when the file does not exist
   */
  default boolean saveTranscriptionChapters(String documentId,
                                            String chapters,
                                            long transcriptUpdated) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * The chapters a media file's transcript is grouped into, read with the
   * rights of the given user.
   *
   * @param documentId the file's UUID
   * @param aclIdentity the user reading it
   * @return the chapters as a JSON list, or null when there are none
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default String getTranscriptionChapters(String documentId,
                                          Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * The person each named speaker of a media file's transcript is, read with
   * the rights of the given user (EXO-92123).
   *
   * @param documentId the file's UUID
   * @param aclIdentity the user reading it
   * @return who each named speaker is, by speaker number: an identity id, or a
   *         guest's name after {@link org.exoplatform.documents.model.TranscriptSpeakers#GUEST_PREFIX};
   *         empty when none is named
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default Map<String, String> getTranscriptionSpeakers(String documentId,
                                                       Identity aclIdentity) throws IllegalAccessException,
                                                                             ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Says which person a speaker of a media file's transcript is, or that it is
   * nobody named any more, as a user who can edit the file (EXO-92123). A
   * proposal the platform applied to that speaker is dropped in the same save
   * (EXO-92126): the name is a person's from then on.
   *
   * @param documentId the file's UUID
   * @param speaker the speaker's number in the transcript
   * @param identityId who the speaker is: the identity id of the person, or a
   *          guest's name after
   *          {@link org.exoplatform.documents.model.TranscriptSpeakers#GUEST_PREFIX};
   *          null to unname the speaker. The value is stored as given: a
   *          guest's name is validated by
   *          {@code DocumentTranscriptionService#setGuestSpeaker}, which callers
   *          go through
   * @param aclIdentity the user naming it
   * @throws IllegalAccessException when the user may not edit the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default void setTranscriptionSpeaker(String documentId,
                                       String speaker,
                                       String identityId,
                                       Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Who a file is for, read as the system: its owner, the users it is shared
   * with one by one, and the space whose documents hold it (EXO-92126).
   *
   * @param documentId the file's UUID
   * @return who the file is for
   * @throws ObjectNotFoundException when the file does not exist
   */
  default DocumentAudience getDocumentAudience(String documentId) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Replaces, as the system, the proposals of who the speakers of a media
   * file's transcript are (EXO-92126), only while the transcript they were made
   * from is still the stored one; none removes them.
   *
   * @param documentId the file's UUID
   * @param suggestions the proposals, one per speaker at most
   * @param transcriptUpdated the update time of the transcription state the
   *          proposals were made from, in milliseconds since the epoch
   * @return true when written, false when the transcript changed since, or is
   *         not done
   * @throws ObjectNotFoundException when the file does not exist
   */
  default boolean saveTranscriptionSpeakerSuggestions(String documentId,
                                                      List<TranscriptionSpeakerSuggestion> suggestions,
                                                      long transcriptUpdated) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * The proposals of who the speakers of a media file's transcript are, read
   * with the rights of the given user (EXO-92126).
   *
   * @param documentId the file's UUID
   * @param aclIdentity the user reading them
   * @return the proposals, in the order they were saved; empty when none
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default List<TranscriptionSpeakerSuggestion> getTranscriptionSpeakerSuggestions(String documentId,
                                                                                  Identity aclIdentity) throws IllegalAccessException,
                                                                                                         ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Removes the proposal for one speaker of a media file's transcript, as a
   * user who can edit the file (EXO-92126).
   *
   * @param documentId the file's UUID
   * @param speaker the speaker's number in the transcript
   * @param aclIdentity the user removing it
   * @throws IllegalAccessException when the user may not edit the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default void removeTranscriptionSpeakerSuggestion(String documentId,
                                                    String speaker,
                                                    Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Names a speaker of a media file's transcript after a proposal the platform
   * made, as a user who can edit the file, and marks that proposal applied, in
   * one save under the file's lock (EXO-92126). What the proposal rests on in
   * the file is read again at that moment: the transcript must still be the
   * one it was made from, the proposal must still be stored (not dismissed),
   * and neither the speaker nor the person may be named. A proposal made by
   * elimination is never applied: it is only ever suggested, since the voice
   * left over may be a guest's. A name applied this way never replaces one a
   * person gave, nor
   * names a voice of another transcript. Whether the person is still an
   * enabled user is not read here: the caller checks it just before, so a
   * person disabled in between is still named.
   *
   * @param documentId the file's UUID
   * @param suggestion the proposal
   * @param transcriptUpdated the update time of the transcription state the
   *          proposal was made from, in milliseconds since the epoch
   * @param aclIdentity the user naming it
   * @return true when the speaker was named; false when any of these no longer
   *         holds
   * @throws IllegalAccessException when the user may not edit the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default boolean applyTranscriptionSpeakerSuggestion(String documentId,
                                                      TranscriptionSpeakerSuggestion suggestion,
                                                      long transcriptUpdated,
                                                      Identity aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Creates a shortcut for a document
   *
   * @param documentId     document id
   * @param destPath       destination path
   * @param aclIdentity    user identity id
   * @param conflictAction conflict action
   * @throws IllegalAccessException
   * @throws DocumentSharingRefusedException when the document's space keeps
   *           its documents inside and the destination folder lies outside it
   *           ({@link DocumentSharingRefusedException#KEPT_INSIDE_COPY_MOVE_SHORTCUT}),
   *           decided before anything is written
   * @throws ObjectAlreadyExistsException
   * @throws IllegalArgumentException with the message code
   *           {@code destination_is_not_a_folder} when the destination is
   *           not a folder, such as a file, whatever its mixins, or a folder
   *           shortcut: nothing is written then
   */
  void createShortcut(String documentId, String destPath, String aclIdentity, String conflictAction) throws IllegalAccessException, ObjectAlreadyExistsException;

  /**
   * Retrieves versions of specific file
   *
   * @param fileNodeId target file node id
   * @param aclIdentity user identity id
   * @return {@link List} of {@link FileVersion}
   */
  List<FileVersion> getFileVersions(String fileNodeId, String aclIdentity);

  /**
   * Retrieves a document By Id
   *
   * @param documentId target file node id
   * @param aclIdentity user identity id
   * @return {@link AbstractNode}
   * @throws ObjectNotFoundException when document doesn't exists
   * @throws IllegalAccessException when user can't access document
   */
  AbstractNode getDocumentById(String documentId, String aclIdentity) throws ObjectNotFoundException, IllegalAccessException;

  /**
   * Retrieves a document by its identifier, for a call that carries no user. A
   * document in the trash, or a shortcut to one, is answered as a missing one,
   * whoever asked.
   *
   * @param documentId target file node id
   * @return {@link AbstractNode}, null when no node has the identifier, when it
   *         can't be read or when it is in the trash
   */
  AbstractNode getDocumentById(String documentId);

  /**
   * Retrieves the path of a document as reached from the drive of an owner:
   * the document's own path when it lies in that drive, otherwise the path
   * through a shortcut of that drive targeting the document or one of its
   * ancestors; in a user drive, only the document or its parent folder.
   *
   * @param documentId target document node id
   * @param ownerId identity id of the drive owner (space or user)
   * @param aclIdentity user identity
   * @return the path of the document from the owner's drive, null when no
   *         shortcut of that drive leads to it
   * @throws ObjectNotFoundException when the document or the owner's drive
   *           isn't found or isn't accessible to the user
   */
  default String getDocumentPathInDrive(String documentId, long ownerId, Identity aclIdentity) throws ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Tells which space drive holds a node itself, read as the system. A
   * shortcut or a share link ({@code exo:symlink}) isn't the node it points
   * to: it holds nothing of its own, so it belongs to no space here.
   *
   * @param documentId the node id
   * @return the group id ({@code /spaces/<name>}) of the space whose
   *         {@code Documents} drive holds the node, or null when the node is
   *         missing, is a shortcut or a share link, lies outside a space's
   *         {@code Documents} drive (a personal drive, the trash, any other
   *         place), or can't be read
   */
  String getDocumentSpaceGroupId(String documentId);

  /**
   * Retrieves a document content By its Id. The returned content's stream
   * holds repository resources: read it to its end or close it.
   *
   * @param documentId  target file node id
   * @param aclIdentity user identity id
   * @return {@link FileContent}
   */
  FileContent getDocumentContent(String documentId, String aclIdentity) throws ObjectNotFoundException;

  /**
   * update or add a version summary
   *
   * @param originFileId original file id
   * @param versionId version id
   * @param summary new summary to be saved
   * @param aclIdentity current user identity
   * @return {@link FileVersion}
   */
  FileVersion updateVersionSummary(String originFileId, String versionId, String summary, String aclIdentity);

  /**
   * restore document version
   *
   * @param versionId   version id
   * @param aclIdentity current user identity
   * @return {@link FileVersion}
   * @deprecated use {@link #restoreVersion(String, String, boolean)}, whose
   *             flag says whether a put-back that fails is recorded for the
   *             retry: this one records none; not for removal
   */
  @Deprecated(since = "7.3.0")
  default FileVersion restoreVersion(String versionId, String aclIdentity) {
    return restoreVersion(versionId, aclIdentity, false);
  }

  /**
   * Restores a document's version, as a new version of it. The document keeps
   * its current access list, and so do the nodes below it.
   *
   * @param versionId version id
   * @param aclIdentity current user identity
   * @param keepAccessList true for a document of a space, or whose space
   *          cannot be read: an access list that cannot be put back is then
   *          recorded for the retry
   * @return the version created
   * @throws IllegalStateException when the version cannot be restored, or when
   *           the access list kept cannot be put back once it is
   */
  FileVersion restoreVersion(String versionId, String aclIdentity, boolean keepAccessList);

  /**
   * Get the zip for download by action ID
   *
   * @param actionId action id
   * @param userName current user name
   * @return the archive's bytes, empty when there is none to serve, the
   *         download refused included
   * @deprecated use {@link #takeDownloadArchive(int, String)}, which hands the
   *             archive's file, read as a stream, instead of a whole array, and
   *             tells a download not ended and a refused one apart; since
   *             7.3.0, for removal
   */
  @Deprecated(since = "7.3.0", forRemoval = true)
  byte[] getDownloadZipBytes(int actionId, String userName) throws IOException;

  /**
   * Hands the archive of a bulk download to its caller, once. Only a download
   * of the user is found, and only once its thread has ended. A download that
   * ended refused is refused, and so is one that read a document of a space
   * keeping its documents inside now: the space of each node it recorded,
   * the selection at its start (a folder holding the spaces' drives by each of
   * those drives) and, at its walk, the shortcut targets followed and the
   * spaces' drives, deleted or quarantined items and versions entered, when
   * recorded and now,
   * each setting read once. A cancelled or refused download is
   * forgotten, its archive deleted. A recorded node, or its space, that cannot
   * be read fails the fetch, the archive deleted and the download forgotten. Two
   * windows are left: the decision is the hand-over's, so a setting turned on
   * while the caller streams the archive does not stop it; and it covers the
   * documents recorded, each folder walked being decided by its own drive, so
   * a document moved, between the walk and the fetch, out of a folder the
   * download walked into a space keeping its documents inside is handed with
   * the folder, its bytes copied while its space let them go.
   *
   * @param actionId the download's identifier
   * @param userName the user who started it
   * @return the archive's file, which the caller deletes once it is read
   * @throws ObjectNotFoundException when the user has no download with this
   *           identifier, it was cancelled, or its archive was already handed
   *           over or discarded
   * @throws DownloadArchiveNotReadyException when the download's thread has
   *           not ended
   * @throws DocumentSharingRefusedException with
   *           {@link DocumentSharingRefusedException#KEPT_INSIDE_DOWNLOAD} when
   *           the download ended refused, or when the space of a node it
   *           recorded keeps its documents inside, or was deleted since
   * @throws IllegalStateException when a node it recorded, or its space,
   *           cannot be read: the fetch fails closed
   */
  Path takeDownloadArchive(int actionId,
                           String userName) throws ObjectNotFoundException,
                                            DownloadArchiveNotReadyException,
                                            DocumentSharingRefusedException;

  /**
   * Cancel any bulk action by action ID
   *
   * @param actionId action id
   * @param userName current user name
   * @throws ObjectNotFoundException when the user has no action with this identifier
   */
  void cancelBulkAction(String actionId, String userName) throws ObjectNotFoundException;

  /**
   * Creates a new version from an input stream
   *
   * @param nodeId target node id
   * @param aclIdentity current user identity id
   * @param newContent the new content to be set in the new version
   * @return {@link FileVersion}
   */
  FileVersion createNewVersion(String nodeId, String aclIdentity, InputStream newContent);

  /**
   * Move list of documents in bulk
   *
   * @param actionId       action id
   * @param ownerId        owner id
   * @param documents      list of documents to move
   * @param destPath       destination path
   * @param userIdentityId current user acl identity id
   * @param identityId     current user identity id
   */
  void moveDocuments(int actionId, long ownerId, List<AbstractNode> documents, String destPath, Identity userIdentityId, long identityId);

  /**
   * Checks if user has edit permission on document
   *
   * @param nodeId document node id
   * @param aclUserIdentity user identity id
   * @return true if has edit permission or false
   */
  boolean hasEditPermissions(String nodeId, Identity aclUserIdentity);

  /**
   * Gets a download item of a given document
   *
   * @param documentId document id
   * @return {@link DownloadItem}, or null when no document has this id, it is
   *         in the trash or it cannot be read
   * @deprecated use {@link #openDocumentDownload(String)}, which reads the
   *             content as it is sent instead of whole into memory
   */
  @Deprecated(forRemoval = true, since = "7.3.0")
  DownloadItem getDocumentDownloadItem(String documentId);

  /**
   * Opens a given document for a download: its identifier, its name, its mime
   * type and, for a file, its content, read as it is sent. The document is read
   * whatever the caller's permissions: the caller checks access first, as
   * {@link org.exoplatform.documents.service.PublicDocumentAccessService#getLinkAccess(String, String)}
   * does with the public access link.
   *
   * @param documentId document id
   * @return the document, with the length of its content, whose content
   *         stays open until it is closed: the caller closes it; its content
   *         is null and its length -1 for a node with no content of its own, a
   *         folder. Null when no document has this id, it is in the trash, a
   *         version told by the file it versions, or it cannot be read
   */
  DownloadContent openDocumentDownload(String documentId);

  /**
   * Gets the identifier, the name and the mime type of a given document
   * without reading its content: the returned item's content is null. The
   * document is read whatever the caller's permissions: the caller checks
   * access first, as
   * {@link org.exoplatform.documents.service.PublicDocumentAccessService#getPublicDocumentInfo(String)}
   * does with the public access link.
   *
   * @param documentId document id
   * @return {@link DownloadItem} without content, or null when no document
   *         has this id, it is in the trash or it cannot be read
   */
  DownloadItem getDocumentDownloadInfo(String documentId);

  /**
   * Checks whether a given document is in the trash, whatever the caller's
   * permissions. A version of a file is told by the file it versions, and one
   * whose file cannot be found is reported as in the trash. A document whose
   * state cannot be determined is reported as in the trash, so that a caller
   * closing an access on trashed documents keeps it closed. It answers for any id: a caller serving a public link
   * checks that the link exists first, so that the answer does not tell
   * whether an arbitrary id is trashed.
   *
   * @param documentId document id
   * @return true when the document is in the trash, or when this cannot be
   *         determined; false when it is outside the trash or no document has
   *         this id
   */
  boolean isDocumentInTrash(String documentId);

  /**
   * Download a zipped folder, walked with the rights of the given user: the
   * children and the shortcut targets this user cannot read are left out of
   * the zip, and so is every shortcut target outside the folder, readable or
   * not, the zip being built for a public link, which gives what the folder
   * holds and nothing else
   *
   * @param folderId folder node id
   * @param aclIdentity the user whose rights the walk applies
   * @return downloaded zip path, or null when the zip cannot be built
   * @throws ObjectNotFoundException when the user cannot read the folder, it
   *           is in the trash or no node has this id
   * @throws org.exoplatform.documents.model.DownloadTooLargeException when the
   *           download passes the limits of the platform
   */
  String downloadFolder(String folderId, Identity aclIdentity) throws ObjectNotFoundException;

  /**
   * Checks that the given user can read a given folder, as
   * {@link #downloadFolder(String, Identity)} reads it, without walking or
   * zipping it
   *
   * @param folderId folder node id
   * @param aclIdentity the user whose rights apply
   * @throws ObjectNotFoundException when the user cannot read the folder, it
   *           is in the trash or no node has this id
   * @throws IllegalStateException when the folder cannot be read for another
   *           reason
   */
  void checkFolderReadable(String folderId, Identity aclIdentity) throws ObjectNotFoundException;

  /**
   * Returns a document file content as Text
   *
   * @param documentId Document identifier
   * @return the text representation of a file
   */
  default String getFileContentAsText(String documentId) {
    throw new UnsupportedOperationException();
  }

  /**
   * Returns the text of a document file, from the search index when it already
   * holds it, else extracted from the file itself, and when there is none, why.
   * No permission is checked here: the caller checks the user can access the
   * document first.
   *
   * @param documentId Document identifier
   * @return the text of the file and where it came from, or why there is none
   */
  default DocumentTextContent getFileTextContent(String documentId) {
    throw new UnsupportedOperationException();
  }

  /**
   * Returns a part of the text of a document file, with the length of the
   * whole text and the document's outline, so a document too large to be read
   * in one go is read part by part, or one section at a time. The whole text
   * is extracted from the file once per version of it and kept for the next
   * parts. No permission is checked here: the caller checks the user can
   * access the document first.
   *
   * @param documentId Document identifier
   * @param offset the first character to read
   * @param maxChars the most characters to read, 0 for the outline only
   * @return the part read, or why there is no text
   */
  default DocumentTextPage getFileTextPage(String documentId, long offset, int maxChars) {
    throw new UnsupportedOperationException();
  }

  /**
   * Returns a document file content as Text
   * 
   * @param documentId Document identifier
   * @param aclIdentity {@link Identity} of the user acessing file
   * @return the {@link InputStream} of the binary
   * @throws IllegalAccessException when user can't access document
   */
  default InputStream getFileContentAsStream(String documentId, Identity aclIdentity) throws IllegalAccessException {
    throw new UnsupportedOperationException();
  }

  /**
   * Import list of documents from an uploaded zip
   *
   * @param ownerId owner id
   * @param space space where to create documents
   * @param folderId folder id
   * @param folderPath folder path
   * @param importId import id
   * @param conflict conflict rule
   * @param identity current user identity
   * @param authenticatedUserId current user identity id
   */
  void importFiles(String importId,
                   Space space,
                   String userName,
                   String folderId,
                   String folderPath,
                   String conflict,
                   Identity identity,
                   String ownerId,
                   long authenticatedUserId) throws Exception;

  boolean canImport(Identity identity);

  List<String> getFavoriteFileIds(DocumentNodeFilter filter,
                                  Identity aclUserIdentity,
                                  int offset,
                                  int limit);

  /**
   * @param spaceIdentityId Space {@link org.exoplatform.social.core.identity.model.Identity} Identifier
   * @return {@link List} of Category Ids used in Documents
   */
  default List<Long> getDocumentCategoryIds(long spaceIdentityId, Identity aclIdentity) {
    throw new UnsupportedOperationException();
  }

  void clearSymlinksNavHistory();

}
