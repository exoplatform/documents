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
package org.exoplatform.documents.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import javax.jcr.RepositoryException;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.file.model.FileItem;
import org.exoplatform.documents.constant.FileListingType;
import org.exoplatform.documents.constant.TranscriptionStatus;
import org.exoplatform.documents.constant.UploadConflictAction;
import org.exoplatform.documents.model.*;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.space.model.Space;

import io.meeds.portal.thumbnail.model.FileContent;

public interface DocumentFileService {

  /**
   * Retrieves a list of accessible folders and/or files, for a selected user,
   * by applying the designated filter.
   * 
   * @param listingType {@link FileListingType}
   * @param filter {@link DocumentNodeFilter} that contains filtering criteria
   * @param offset Offset of the result list
   * @param limit Limit of the result list
   * @param userIdentityId {@link Identity} technical identifier of the user
   *          acessing files
   * @return {@link List} of {@link AbstractNode}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId or ownerId
   * @throws ObjectNotFoundException when parentFolderId or ownerId doesn't
   *           exisits
   */
  List<? extends AbstractNode> getDocumentItems(FileListingType listingType,
                                                DocumentNodeFilter filter,
                                                int offset,
                                                int limit,
                                                long userIdentityId,
                                                boolean showHiddenFiles) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * @param keyword Search term
   * @param identity User ACL {@link org.exoplatform.services.security.Identity}
   *          which can be retrieved by {@link UserACL#getUserIdentity(String)}
   * @param offset search offset
   * @param limit search limit
   * @return {@link List} of found {@link FileNode} available for user
   */
  List<FileNode> search(String keyword, org.exoplatform.services.security.Identity identity, int offset, int limit);

  /**
   * @param filter {@link DocumentTimelineFilter} to restrict search results
   * @param identity User ACL {@link org.exoplatform.services.security.Identity}
   * @param offset search offset
   * @param limit search limit
   * @return {@link List} of found {@link FileNode} available for user
   */
  List<FileNode> search(DocumentTimelineFilter filter, org.exoplatform.services.security.Identity identity, int offset, int limit);

  /**
   * Retrieves a file by its identifier.
   *
   *  @param documentId Id of the given document
   *  @param aclIdentity user identity id
   *  @return {@link AbstractNode}
   * @throws ObjectNotFoundException when document doesn't exisits
   * @throws IllegalAccessException when document isn't accessible for user
   */
  AbstractNode getDocumentById(String documentId, String aclIdentity) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * Retrieves a file by its identifier, for a call that carries no user. A file
   * in the trash, or a shortcut to one, is answered as a missing one, whoever
   * asked.
   *
   *  @param documentId Id of the given document
   *  @return {@link AbstractNode}, null when no node has the identifier, when it
   *          can't be read or when it is in the trash
   */
  AbstractNode getDocumentById(String documentId);

  /**
   * Retrieves the path of a document as reached from the drive of an owner:
   * the document's own path when it lies in that drive, otherwise the path
   * through a shortcut of that drive targeting the document or one of its
   * ancestors; in a user drive, only the document or its parent folder.
   *
   * @param documentId Id of the given document
   * @param ownerId identity id of the drive owner (space or user)
   * @param authenticatedUserId current user identity id
   * @return the path of the document from the owner's drive, null when no
   *         shortcut of that drive leads to it
   * @throws ObjectNotFoundException when the document or the owner's drive
   *           isn't found or isn't accessible to the user
   * @throws IllegalAccessException when the user's identity can't be resolved
   */
  default String getDocumentPathInDrive(String documentId,
                                        long ownerId,
                                        long authenticatedUserId) throws ObjectNotFoundException, IllegalAccessException {
    throw new UnsupportedOperationException();
  }

  /**
   * Finds the files and the folders of a name, compared without case, in the
   * drives the user can read: their own drive and the spaces' drives, or the
   * drive of one owner. Only what the user can read is found.
   *
   * @param name the exact name, compared without case
   * @param ownerId the identity id of the one drive's owner (space or user) to
   *          search, null for every drive the user can read
   * @param authenticatedUserId current user identity id
   * @param limit the most matches, ordered by their path
   * @return the matches, in the order of their path
   * @throws ObjectNotFoundException when the owner doesn't exist
   * @throws IllegalAccessException when the user's identity can't be resolved
   * @throws IllegalArgumentException when the name is blank, too long or holds a control character
   */
  default List<DocumentNameMatch> findDocumentsByName(String name,
                                                      Long ownerId,
                                                      long authenticatedUserId,
                                                      int limit) throws ObjectNotFoundException, IllegalAccessException {
    throw new UnsupportedOperationException();
  }

  /**
   * Finds the files and the folders of a name as
   * {@link #findDocumentsByName(String, Long, long, int)} does, keeping only
   * the documents the caller accepts: a document it refuses takes no place in
   * the limit, so the limit counts the kept matches.
   *
   * @param name the exact name, compared without case
   * @param ownerId the identity id of the one drive's owner (space or user) to
   *          search, null for every drive the user can read
   * @param authenticatedUserId current user identity id
   * @param limit the most kept matches, ordered by their path
   * @param keepDocumentId tells, for the id of a match's document (a shortcut
   *          answered as its target's id), whether the match is kept
   * @return the kept matches, in the order of their path
   * @throws ObjectNotFoundException when the owner doesn't exist
   * @throws IllegalAccessException when the user's identity can't be resolved
   * @throws IllegalArgumentException when the name is blank, too long or holds a control character
   */
  default List<DocumentNameMatch> findDocumentsByName(String name,
                                                      Long ownerId,
                                                      long authenticatedUserId,
                                                      int limit,
                                                      Predicate<String> keepDocumentId) throws ObjectNotFoundException,
                                                                                         IllegalAccessException {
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
   * Tells which space drive a node of the trash was deleted from, read as the
   * system: the drive its original location lies in. Only a node moved to
   * the trash itself carries that location.
   *
   * @param documentId the node id
   * @return the group id ({@code /spaces/<name>}) of the space whose
   *         {@code Documents} drive the node was deleted from, or null when
   *         the node is missing, isn't a node moved to the trash, is a
   *         shortcut or a share link, was deleted from anywhere else, or
   *         can't be read
   */
  default String getTrashedDocumentSpaceGroupId(String documentId) {
    return null;
  }

  /**
   * Tells which file a version is a version of, read as the system.
   *
   * @param versionId the version's id
   * @return the id of the file the version belongs to, or null when no
   *         version has that id, or it can't be read
   */
  default String getVersionDocumentId(String versionId) {
    return null;
  }

  /**
   * Retrieves a file content by its identifier. The returned content's stream
   * holds repository resources: read it to its end or close it.
   *
   * @param documentId  Id of the given document
   * @param aclIdentity user identity id
   * @return {@link InputStream}
   */
  public FileContent getDocumentContent(String documentId, String aclIdentity) throws ObjectNotFoundException;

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
   * @param userIdentityId {@link Identity} technical identifier of the user
   *          acessing files
   * @return {@link List} of {@link AbstractNode}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated ownerId
   * @throws ObjectNotFoundException when ownerId doesn't exisits
   */
  List<FileNode> getFilesTimeline(DocumentTimelineFilter filter,
                                  int offset,
                                  int limit,
                                  long userIdentityId) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * @param filter {@link DocumentFavoriteFilter} that contains filtering criteria
   * @param offset Offset of the result list
   * @param limit Limit of the result list
   * @param userIdentityId {@link Identity} technical identifier of the user
   *          acessing files
   * @return {@link List} of {@link AbstractNode} identifiers
   * @throws IllegalAccessException when the user isn't found
   */
  List<String> getFavoriteFileIds(DocumentNodeFilter filter, int offset, int limit, long userIdentityId) throws IllegalAccessException;

  /**
   * Retrieves a list of accessible files, for a selected user, by applying the
   * designated filter. The returned results will be of type {@link FileNode}
   * only. The ownerId of filter object will be used to select the list of
   * accessible Nodes to retrieve switch a timeline.

   * @param offset Offset of the result list
   * @param limit Limit of the result list
   * @param userIdentity {@link Identity} technical identifier of the user
   *          acessing files
   * @param ownerId {@link Identity} technical identifier of the where search files
   * @return {@link List} of {@link FileNode}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated ownerId
   * @throws ObjectNotFoundException when ownerId doesn't exisits
   */
  List<AbstractNode> getBiggestDocuments(long ownerId,
                                     Identity userIdentity,
                                     int offset,
                                     int limit) throws IllegalAccessException, ObjectNotFoundException;
  /**
   * Retrieves the number of existing files by group.
   *
   * @param filter {@link DocumentTimelineFilter} that contains filtering
   *          criteria
   * @param userIdentityId {@link Identity} technical identifier of the user
   *          acessing files
   * @return {@link List} of {@link AbstractNode}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated ownerId
   * @throws ObjectNotFoundException when ownerId doesn't exisits
   */
  DocumentGroupsSize getGroupDocumentsCount(DocumentTimelineFilter filter,
                                            long userIdentityId) throws IllegalAccessException, ObjectNotFoundException;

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
   * @param userIdentityId {@link Identity} technical identifier of the user
   *          acessing files
   * @return {@link List} of {@link AbstractNode}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId
   * @throws ObjectNotFoundException when parentFolderId doesn't exisits
   */
  List<AbstractNode> getFolderChildNodes(DocumentFolderFilter filter,
                                         int offset,
                                         int limit,
                                         long userIdentityId) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * Retrieves breadcrumb of the given node.
   *
   * @param folderId Id of the given folder
   * @param authenticatedUserId of the user acessing files
   * @return {@link List} of {@link BreadCrumbItem}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId
   * @throws ObjectNotFoundException when folderId doesn't exisits
   */
  List<BreadCrumbItem> getBreadcrumb(long ownerId,String folderId, String folderPath, long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * Retrieves tree of the given node.
   *
   * @param folderId Id of the given folder
   * @param authenticatedUserId of the user acessing files
   * @param destinationFolderPath destination folder to add to the tree
   * @param withChildren get all children
   * @return {@link List} of {@link FullTreeItem}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId
   * @throws ObjectNotFoundException when folderId doesn't exisits
   */
  List<FullTreeItem> getFullTreeData(long ownerId, String folderId, String destinationFolderPath, long authenticatedUserId, boolean withChildren, boolean showHidden) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * Duplicate the given node.
   *
   * @param fileId Id of the given file
   * @param authenticatedUserId of the user acessing files
   * @return {@link AbstractNode}
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId
   * @throws ObjectNotFoundException when folderId doesn't exisits
   */
  AbstractNode duplicateDocument(long ownerId,String fileId,String prefixClone, long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * Copy the given node.
   *
   * @param nodeId              Id of the given file
   * @param destintionNodeId    Id of the destination folder
   * @param authenticatedUserId of the user acessing files
   * @return {@link AbstractNode}
   * @throws IllegalAccessException  when the user isn't allowed to access
   *                                 documents of the designated parentFolderId
   * @throws ObjectNotFoundException when folderId doesn't exisits
   */
  AbstractNode copyDocument(String nodeId, String destintionNodeId, long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * Creates a document from a template document, in one call: the copy is
   * created under the given title in the destination folder and one document
   * creation is recorded, whether the user kept the proposed name or changed
   * it. The Documents app's Duplicate and copy-paste keep
   * {@link #copyDocument} and record nothing.
   *
   * @param ownerId owner identity id, used when destinationFolderId is blank
   * @param templateDocumentId identifier of the template document node
   * @param destinationFolderId identifier of the destination folder node
   * @param title title the user gave, with or without the template's extension
   * @param authenticatedUserId identity id of the user creating the document
   * @return the created {@link AbstractNode}, the copy itself
   * @throws IllegalAccessException when the user may not add a document to the
   *           destination folder
   * @throws ObjectNotFoundException when the template document or the
   *           destination folder doesn't exist
   * @throws ObjectAlreadyExistsException when the destination folder already
   *           holds a node of the computed name
   */
  AbstractNode createDocumentFromTemplateDocument(long ownerId,
                                                  String templateDocumentId,
                                                  String destinationFolderId,
                                                  String title,
                                                  long authenticatedUserId) throws IllegalAccessException,
                                                                            ObjectNotFoundException,
                                                                            ObjectAlreadyExistsException;

  /**
   * Move the given node.
   *
   * @param fileId Id of the given file
   * @param authenticatedUserId of the user accessing files
   * @param conflictAction conflict action
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated parentFolderId
   * @throws ObjectNotFoundException when folderId doesn't exist
   * @throws ObjectAlreadyExistsException when file with same name already exists
   *           in the target path
   */
  void moveDocument(long ownerId, String fileId, String destPath, long authenticatedUserId, String conflictAction) throws IllegalAccessException, ObjectNotFoundException, ObjectAlreadyExistsException;


  /**
   * Delete a document.
   *
   * @param documentPath the path of document
   * @param documentId the Id of document
   * @param favorite Is favorite document
   * @param delay the delay to apply the delete atcion
   * @param authenticatedUserId of the user acessing files
   * @throws IllegalAccessException when the user isn't allowed to delete
   *           document
   */
  void deleteDocument(String documentPath, String documentId, boolean favorite, long delay, long authenticatedUserId) throws IllegalAccessException;

  /**
   * Undo delete a document (Cancel the delete action).
   *
   * @param documentId the Id of document
   * @param authenticatedUserId of the user acessing files
   */

  void undoDeleteDocument(String documentId, long authenticatedUserId);

  /**
   * Delete a list of documents.
   *
   * @param documents the list document
   * @param authenticatedUserId of the user acessing files
   */
  void deleteDocuments(int actionId, List<AbstractNode> documents, long authenticatedUserId) throws IllegalAccessException;

  /**
   * Download a list of documents.
   *
   * @param documents the list document
   * @param authenticatedUserId of the user accessing files
   * @throws ObjectNotFoundException when none of the documents is one the user
   *           can download, the download is then not started
   */
  void downloadDocuments(int actionId,
                         List<AbstractNode> documents,
                         long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException;

  void updatePermissions(String documentId,
                         NodePermission nodePermissionEntity,
                         long authenticatedUserId) throws IllegalAccessException;

  /**
   * Shares a document with given user or space
   *
   * @param documentId document id
   * @param destId target user or space identity id
   * @param authenticatedUserId current user Identity id
   * @throws IllegalAccessException
   */
  void shareDocument(String documentId, long destId, long authenticatedUserId, boolean broadcast) throws IllegalAccessException;

  void notifyMember(String documentId, long destId) throws IllegalAccessException;

  /**
   * Stops the share of a document with given user or space. The call carries no
   * user, so a document in the trash, or a shortcut to one, is answered as a
   * missing one, whoever asked.
   *
   * @param documentId document id
   * @param destId target user or space identity id
   */
  void unShareDocument(String documentId, long destId) throws IllegalStateException, RepositoryException;

  AbstractNode createFolder(long ownerId,String folderId, String folderPath, String name, long authenticatedUserId) throws IllegalAccessException, ObjectAlreadyExistsException, ObjectNotFoundException;

  /**
   * Creates the last folder of a path of folder titles under a folder, each
   * folder before it reused when it exists, created otherwise, as
   * {@link org.exoplatform.documents.storage.DocumentFileStorage#createFolderPath}
   * describes.
   *
   * @param folderId the folder the path starts under
   * @param titles the folder titles, the first under that folder
   * @param authenticatedUserId the identity id of the user creating them
   * @return the last folder of the path, created
   * @throws IllegalAccessException when the user can't add a missing folder
   * @throws ObjectAlreadyExistsException when the last folder exists already
   * @throws ObjectNotFoundException when the starting folder can't be found
   */
  AbstractNode createFolderPath(String folderId, List<String> titles, long authenticatedUserId) throws IllegalAccessException,
                                                                                                  ObjectAlreadyExistsException,
                                                                                                  ObjectNotFoundException;

  /**
   * Creates a new empty office document (Word/Excel/PowerPoint/ODF) from the
   * platform's blank template, delegating to the ecms {@code DocumentService}.
   *
   * @param ownerId owner identity id (used when folderId is blank)
   * @param folderId identifier of the parent folder node
   * @param folderPath optional relative path under the parent folder
   * @param title document title (should already include the file extension)
   * @param documentType office document extension (docx, xlsx, pptx, odt, ods, odp)
   * @param authenticatedUserId identity id of the user creating the document
   * @return the created {@link AbstractNode}
   */
  AbstractNode createDocumentFromTemplate(long ownerId, String folderId, String folderPath, String title, String documentType, long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException, ObjectAlreadyExistsException;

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
   * action, before its file is sent, as {@link #saveUploadedDocument} checks it
   * when it files it.
   *
   * @param folderId the folder
   * @param name the file name, with its extension
   * @param conflictAction what to do when the folder holds a file of that name
   * @param authenticatedUserId the identity id of the user
   * @throws IllegalArgumentException when the folder is not a folder, or a
   *           new version is asked of a document of that name that is not a
   *           file (a folder or a shortcut), or keeps no versions
   * @throws IllegalStateException when the folder can't be read
   * @throws IllegalAccessException when the user's identity can't be read
   * @throws ObjectNotFoundException when the folder doesn't exist
   */
  default void checkUploadConflict(String folderId,
                                   String name,
                                   UploadConflictAction conflictAction,
                                   long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Files an uploaded file into a folder the way the Documents app files an
   * upload, as the user: the same activity, events, hidden state and name
   * handling.
   *
   * @param folderId the folder the file is filed into
   * @param uploadId the upload, registered in the platform's upload service;
   *          it is consumed once the file is filed
   * @param name the file name, with its extension
   * @param conflictAction what to do when the folder holds a file of that name
   * @param authenticatedUserId the identity id of the user filing it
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
  default AbstractNode saveUploadedDocument(String folderId,
                                            String uploadId,
                                            String name,
                                            UploadConflictAction conflictAction,
                                            long authenticatedUserId) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Proposes the title of a new folder under a folder: the title, followed by
   * the first number that is free when the folder holds one of that name.
   *
   * @deprecated kept for binary compatibility only. It carries no user, so a
   *             folder in the trash is answered as a missing one, whoever asked.
   *             Use {@link #getNewName(long, String, String, String, long)},
   *             which resolves the folder with the caller's identity and read
   *             permission. Since 7.3.x; not scheduled for removal.
   */
  @Deprecated(since = "7.3.x")
  String getNewName(long ownerId, String folderId, String folderPath, String name) throws IllegalAccessException, ObjectAlreadyExistsException, ObjectNotFoundException;

  /**
   * Proposes the title of a new folder under a folder: the title, followed by
   * the first number that is free when the folder holds one of that name. The
   * folder is resolved with the caller's identity and read permission.
   *
   * @param ownerId owner identity id (used when folderId is blank)
   * @param folderId identifier of the folder
   * @param folderPath optional relative path under the folder
   * @param name the title wanted
   * @param authenticatedUserId current user Identity id
   * @throws ObjectNotFoundException when the folder, or the folder path, can't
   *           be found, when the user can't read the folder, or when it is in
   *           the trash and the user is not a platform administrator
   */
  String getNewName(long ownerId,
                    String folderId,
                    String folderPath,
                    String name,
                    long authenticatedUserId) throws IllegalAccessException,
                                              ObjectAlreadyExistsException,
                                              ObjectNotFoundException;

  void renameDocument(long ownerId, String documentID, String name, long authenticatedUserId) throws IllegalAccessException, ObjectAlreadyExistsException, ObjectNotFoundException;

  boolean canAccess(String documentID, org.exoplatform.services.security.Identity aclIdentity);

  /**
   * Tells, for several nodes at once, which files the request's user may read
   * and which he may edit, in one repository session. The session is opened
   * through the storage's user session provider, so it runs as the current
   * {@code ConversationState}, not as {@code aclIdentity}: a caller passes the
   * request's own identity, and a call made for another user, or from a thread
   * with no request user, reads the rights of whoever the thread runs as.
   *
   * @param ids node identifiers
   * @param aclIdentity the request's user, whose session the rights are read in
   * @return for each id naming a file the user may read, true when he may edit
   *         it and false when he may only read it; an id naming no node, a
   *         node he may not read or a node that is not a file is absent, and so
   *         is a node in the trash, itself or under a trashed folder, for every
   *         user but a platform administrator, even when the user's session
   *         reads it
   * @throws IllegalStateException when the repository fails reading a node,
   *           never read as a refusal; a failure of the edit check reads as
   *           read only, never as an edit
   */
  default Map<String, Boolean> getDocumentAccess(Collection<String> ids,
                                                 org.exoplatform.services.security.Identity aclIdentity) {
    throw new UnsupportedOperationException();
  }

  /**
   * Tells, for several nodes at once, which folders the request's user may
   * open and which he may edit, in one repository session: the folder twin of
   * {@link #getDocumentAccess(Collection, org.exoplatform.services.security.Identity)},
   * whose session runs as the current {@code ConversationState} in the same
   * way. A shortcut is not a folder here: a caller resolves it to its target
   * first, with {@link #describeNodes(Collection)}.
   *
   * @param ids node identifiers
   * @param aclIdentity the request's user, whose session the rights are read in
   * @return for each id naming a folder the user may open, true when he may
   *         edit it and false when he may only open it; an id naming no node, a
   *         node he may not read or a node that is not a folder is absent, and
   *         so is a folder in the trash, itself or under a trashed folder, for
   *         every user but a platform administrator, even when the user's
   *         session reads it
   * @throws IllegalStateException when the repository fails reading a node,
   *           never read as a refusal; a failure of the edit check reads as
   *           read only, never as an edit
   */
  default Map<String, Boolean> getFolderAccess(Collection<String> ids,
                                               org.exoplatform.services.security.Identity aclIdentity) {
    throw new UnsupportedOperationException();
  }

  /**
   * Describes several nodes at once, whoever may see them, in one system
   * session: what each is, what a shortcut leads to, which space library holds
   * it and its folders. A node in the trash is found too.
   *
   * @param ids node identifiers
   * @return the description of each id a node carries, by id, plus, for a
   *         shortcut, the description of its target under the target's id; an
   *         id no node carries is absent
   * @throws IllegalStateException when the repository fails, never read as a
   *           node that does not exist
   */
  default Map<String, DocumentNodeInfo> describeNodes(Collection<String> ids) {
    throw new UnsupportedOperationException();
  }

  /**
   * Describes one node, see {@link #describeNodes(Collection)}.
   *
   * @param id a node identifier
   * @return the node's description, or null when no node carries the id
   * @throws IllegalStateException when the repository fails
   */
  default DocumentNodeInfo describeNode(String id) {
    return id == null ? null : describeNodes(List.of(id)).get(id);
  }

  /**
   * Describes several files at once for a search index built outside
   * Documents, whoever may see them, in one system session: their metadata,
   * the Documents link opening them, the space library and folders holding
   * them, and the identities their access control list lets read them. Only
   * files are described: a folder or a shortcut is absent, so a file reached
   * through a shortcut is described once, under its own id.
   *
   * @param ids node identifiers
   * @return the description of each id naming a file, by id, in the order of
   *         the ids; an id no node carries, naming another kind of node, or
   *         naming a file in the trash (itself trashed, or under a trashed
   *         folder) is absent, as a deleted file is
   * @throws IllegalStateException when the repository fails, never read as a
   *           file that does not exist
   */
  default Map<String, DocumentIndexInfo> describeForIndex(Collection<String> ids) {
    throw new UnsupportedOperationException();
  }

  /**
   * Lists the files under a folder, whoever may see them, its sub-folders
   * included, in one system session per call: a page of identifiers in a
   * stable order, resumed after the last identifier of the previous page. A
   * shortcut is not listed, nor what it leads to.
   *
   * @param folderId the identifier of the folder, a space library's root
   *          included
   * @param afterId the last identifier of the previous page, null for the
   *          first page
   * @param limit the most identifiers returned, at least 1
   * @return up to {@code limit} file identifiers following {@code afterId};
   *         fewer only when no file follows them, empty when the folder holds
   *         no more file or when no folder carries {@code folderId}
   * @throws IllegalArgumentException when {@code folderId} is blank or
   *           {@code limit} is below 1
   * @throws IllegalStateException when the repository fails
   */
  default List<String> listFileIds(String folderId, String afterId, int limit) {
    throw new UnsupportedOperationException();
  }

  org.exoplatform.services.security.Identity getAclUserIdentity(String userName) throws IllegalAccessException;

  /**
   * Returns the entries of a node's access list that a caller may see: the
   * collaborators the node is shared with, as far as the caller is concerned.
   * The given {@link NodePermission} is the access computed for that caller,
   * and {@code NodePermission#getPermissions()} keeps holding every entry, for
   * the readers that need the whole list.
   * <ul>
   * <li>A caller who can edit the node ({@code NodePermission#isCanEdit()}) is
   * given every entry: it needs the whole list to manage the node's access.</li>
   * <li>Any other caller is given only the entries of their own access: the
   * entries of their own user, of the spaces they are a member of, whatever
   * their membership type, and of the groups they are a member of, whatever
   * their membership type. The entries of any other user, space or group are
   * left out.</li>
   * <li>The decision depends on the identity of the entry only, never on its
   * permission type or role: the entries a grant is stored as (one per
   * permission type) are all returned or all left out.</li>
   * <li>A caller who cannot edit the node and whose identity is unknown
   * ({@code aclIdentity} is {@code null}) is given no entry.</li>
   * </ul>
   * The given {@link NodePermission} and its list are left unchanged: the
   * result is a new list. A {@code null} {@code nodePermission} gives an empty
   * list.
   *
   * @param nodePermission the access of a node, computed for the caller
   * @param aclIdentity the caller's security identity, {@code null} when there
   *          is none
   * @return the {@link List} of {@link PermissionEntry} the caller may see
   */
  List<PermissionEntry> getCollaborators(NodePermission nodePermission,
                                         org.exoplatform.services.security.Identity aclIdentity);

  default void updateDocumentDescription(long ownerId,
                                         String documentID,
                                         String description,
                                         long aclIdentity) throws IllegalStateException, IllegalAccessException, RepositoryException {
    throw new IllegalStateException("updateDocumentDescription method not implemented in the target class");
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
                                        long aclIdentity) throws IllegalAccessException {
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
  default String getAudioTranscription(String documentId, long aclIdentity) throws IllegalAccessException {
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
   * @param aclIdentity the identity id of the user reading it
   * @return the state, never null
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default TranscriptionState getTranscriptionState(String documentId,
                                                   long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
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
   * @param aclIdentity the identity id of the user reading it
   * @return the segments as a JSON list, or null when there are none
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default String getTranscriptionSegments(String documentId,
                                          long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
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
   * @param aclIdentity the identity id of the user reading it
   * @return the chapters as a JSON list, or null when there are none
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default String getTranscriptionChapters(String documentId,
                                          long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * The person each named speaker of a media file's transcript is, read with
   * the rights of the given user (EXO-92123).
   *
   * @param documentId the file's UUID
   * @param aclIdentity the identity id of the user reading it
   * @return who each named speaker is, by speaker number: an identity id, or a
   *         guest's name after {@link org.exoplatform.documents.model.TranscriptSpeakers#GUEST_PREFIX};
   *         empty when none is named
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default Map<String, String> getTranscriptionSpeakers(String documentId,
                                                       long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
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
   * @param aclIdentity the identity id of the user naming it
   * @throws IllegalAccessException when the user may not edit the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default void setTranscriptionSpeaker(String documentId,
                                       String speaker,
                                       String identityId,
                                       long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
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
   * @param aclIdentity the identity id of the user reading them
   * @return the proposals, in the order they were saved; empty when none
   * @throws IllegalAccessException when the user may not read the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default List<TranscriptionSpeakerSuggestion> getTranscriptionSpeakerSuggestions(String documentId,
                                                                                  long aclIdentity) throws IllegalAccessException,
                                                                                                         ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Removes the proposal for one speaker of a media file's transcript, as a
   * user who can edit the file (EXO-92126).
   *
   * @param documentId the file's UUID
   * @param speaker the speaker's number in the transcript
   * @param aclIdentity the identity id of the user removing it
   * @throws IllegalAccessException when the user may not edit the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default void removeTranscriptionSpeakerSuggestion(String documentId,
                                                    String speaker,
                                                    long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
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
   * @param aclIdentity the identity id of the user naming it
   * @return true when the speaker was named; false when any of these no longer
   *         holds
   * @throws IllegalAccessException when the user may not edit the file
   * @throws ObjectNotFoundException when the file does not exist, or the user
   *           cannot see it
   */
  default boolean applyTranscriptionSpeakerSuggestion(String documentId,
                                                      TranscriptionSpeakerSuggestion suggestion,
                                                      long transcriptUpdated,
                                                      long aclIdentity) throws IllegalAccessException, ObjectNotFoundException {
    throw new UnsupportedOperationException();
  }

  /**
   * Creates a shortcut for a document
   *
   * @param documentId     document id
   * @param destPath       destination path
   * @param aclIdentity    user identity id
   * @param conflictAction conflictAction
   * @throws IllegalAccessException
   * @throws ObjectAlreadyExistsException
   */
  void createShortcut(String documentId, String destPath, String aclIdentity, String conflictAction) throws IllegalAccessException, ObjectAlreadyExistsException;

  /**
   * Retrieves versions of specific file
   *
   * @param fileNodeId  target file node id
   * @param aclIdentity user identity id
   * @return {@link List} of {@link FileVersion}
   */
  List<FileVersion> getFileVersions(String fileNodeId, String aclIdentity);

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
   */
  FileVersion restoreVersion(String versionId, String aclIdentity);

  /**
   * verify if current user can add document
   *
   * @param spaceId space id
   * @param currentUserName current user name
   */
  boolean canAddDocument(String spaceId, String currentUserName);

  /**
   * Get the zip for download by action ID
   *
   * @param actionId action id
   * @param userName current user name
   */
  byte[] getDownloadZipBytes(int actionId, String userName) throws IOException;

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
   * @param userIdentityId current user identity id
   */
  void moveDocuments(int actionId, long ownerId, List<AbstractNode>documents, String destPath, long userIdentityId) throws IllegalAccessException;


  /**
   * Check if the current user can import documents from zip
   *
   * @param identity Current user Identity
   */
  boolean canImport(org.exoplatform.services.security.Identity identity);

  /**
   * Get the total size of a space or user drive
   *
   * @param ownerId Id of the owner Identity
   * @return the document size object
   */
  DocumentsSize getDocumentsSizeStat(long ownerId, long userIdentityId) throws IllegalAccessException, ObjectNotFoundException;

  /**
   * Calculate total size of a space or user drive and store the result in new
   * analytics entry
   *
   * @param ownerId Id of the owner Identity
   * @param userIdentityId current user identity id
   * @return the document size object
   */
  DocumentsSize addDocumentsSizeStat(long ownerId, long userIdentityId) throws IllegalAccessException, ObjectNotFoundException;


  /**
   * Checks if user has edit permission on document
   *
   * @param nodeId document node id
   * @param userIdentityId user identity id
   * @return true if has edit permission or false
   * @throws IllegalAccessException
   */
  boolean hasEditPermissionOnDocument(String nodeId, long userIdentityId) throws IllegalAccessException;

  /**
   * @param nodeId {@link AbstractNode} technical identifier
   * @param aclIdentity User {@link org.exoplatform.services.security.Identity}
   * @return true if has edit permission, else false
   */
  boolean hasEditPermissionOnDocument(String nodeId,
                                      org.exoplatform.services.security.Identity aclIdentity);

  /**
   * Tells whether the given identity may edit a node, read with that
   * identity's own rights whoever the current thread's user is: for a check
   * made on behalf of a person other than the request's user, which
   * {@link #hasEditPermissionOnDocument(String, org.exoplatform.services.security.Identity)}
   * answers as the thread's user.
   *
   * @param nodeId the node id
   * @param aclIdentity the identity whose right is asked
   * @return true when that identity can read the node and edit it, false
   *         otherwise
   */
  default boolean hasEditPermissionOnDocumentAsIdentity(String nodeId,
                                                        org.exoplatform.services.security.Identity aclIdentity) {
    return false;
  }

  /**
   * Reads a document with the given identity's own rights, whoever the current
   * thread's user is: for a check made on behalf of a person other than the
   * request's user, or with no request at all. A shortcut is answered as its
   * target.
   *
   * @param documentId the node id
   * @param aclIdentity the identity whose rights apply
   * @return the document with that identity's rights on it, null when it can't
   *         read it or when it doesn't exist
   */
  default AbstractNode getDocumentByIdAsIdentity(String documentId,
                                                 org.exoplatform.services.security.Identity aclIdentity) {
    return null;
  }

  /**
   * Import list of documents from an uploaded zip
   *
   * @param ownerId owner id
   * @param folderId folder id
   * @param folderPath folder path
   * @param uploadId upload id
   * @param conflict conflict rule
   * @param identity current user identity
   * @param authenticatedUserId current user identity id
   */
  void importFiles(String ownerId,
                   String folderId,
                   String folderPath,
                   String uploadId,
                   String conflict,
                   org.exoplatform.services.security.Identity identity,
                   long authenticatedUserId) throws Exception;

  /**
   * Lists the items of the Recycle Bin of the current user's personal drive.
   * The user is the one of the current conversation state: a call with none,
   * or an anonymous one, is refused.
   *
   * @param trashElementNodeFilter the sort and the page
   * @return the items of that page
   * @throws javax.jcr.AccessDeniedException when no user is acting
   * @throws RepositoryException when the bin cannot be read
   * @deprecated use {@link RecycleBinService#getItems}, which names the bin
   *             and the caller
   */
  @Deprecated(since = "7.3.0", forRemoval = false)
  List<TrashElementNode> getDeletedDocuments(TrashElementNodeFilter trashElementNodeFilter) throws RepositoryException;

  /**
   * Counts the items of the Recycle Bin of the current user's personal
   * drive. The user is the one of the current conversation state.
   *
   * @return the number of items
   * @throws IllegalStateException when no user is acting or the bin cannot
   *           be read
   * @deprecated use {@link RecycleBinService#countItems}
   */
  @Deprecated(since = "7.3.0", forRemoval = false)
  int countDeletedDocuments();

  /**
   * Restores an item of a Recycle Bin the current user holds: their own, or
   * the one of a space they manage or publish in. The item goes where
   * {@link RecycleBinService#restoreItem} says, the user having to be able to
   * add content there. The bin of another drive is never reached this way,
   * whoever the user is.
   *
   * @param trashNodePath the path of the item in the trash
   * @throws javax.jcr.PathNotFoundException when the path is not the one of
   *           an item of a bin
   * @throws javax.jcr.AccessDeniedException when no user is acting, when the
   *           user does not hold the bin of the item or can add content to
   *           no target
   * @throws RepositoryException when the item cannot be restored: the
   *           repository cannot be read, or the restore is refused, the
   *           refusal, whose message is its code, being the cause
   * @deprecated use {@link RecycleBinService#restoreItem}
   */
  @Deprecated(since = "7.3.0", forRemoval = false)
  void restoreDocumentFromTrash(String trashNodePath) throws RepositoryException;

  /**
   * Restores a document from the trash, for a user, to the folder it was
   * deleted from.
   *
   * @param documentId technical identifier of the document in the trash
   * @param userIdentityId identity id of the request's user, who must be
   *          allowed to add to the folder the document returns to
   * @throws ObjectNotFoundException if no document with this identifier is a
   *           root of the trash
   * @throws IllegalAccessException if the user may not add to that folder, the
   *           document returns to another workspace, or the user is unknown
   * @throws RepositoryException if an error occurs during the restoration
   */
  void restoreDocumentFromTrash(String documentId, long userIdentityId) throws ObjectNotFoundException,
                                                                         IllegalAccessException,
                                                                         RepositoryException;

  /**
   * Removes for good an item of a Recycle Bin the current user holds: their
   * own, or the one of a space they manage or publish in.
   *
   * @param documentPath the path of the item in the trash
   * @throws ObjectNotFoundException when the path is not the one of an item
   *           of a bin
   * @throws javax.jcr.AccessDeniedException when no user is acting or the
   *           user does not hold the bin of the item
   * @throws RepositoryException when the item cannot be removed
   * @deprecated use {@link RecycleBinService#deleteItem}
   */
  @Deprecated(since = "7.3.0", forRemoval = false)
  void deleteDocumentPermanently(String documentPath) throws ObjectNotFoundException, RepositoryException;

  /**
   * Removes for good, as a bulk action, items of the Recycle Bins the user
   * holds: their own, or the one of a space they manage or publish in. Each
   * item is looked for at its turn: a path that is no longer the one of an
   * item is left out, and an item of a bin the user does not hold is a
   * failure of that item. The bin of another drive is never reached this
   * way, whoever the user is.
   *
   * @param actionId the id of the bulk action
   * @param trashElementNodes the items, each named by its path in the trash
   * @param userIdentityId the identity id of the user
   * @throws IllegalAccessException when the user is not found
   * @deprecated use {@link RecycleBinService#deleteItems}, which names the bin
   */
  @Deprecated(since = "7.3.0", forRemoval = false)
  void deleteDocumentsPermanently(int actionId, List<AbstractNode> trashElementNodes, long userIdentityId) throws IllegalAccessException;

  /**
   * Restores, as a bulk action, items of the Recycle Bins the user holds, as
   * {@link #deleteDocumentsPermanently(int, List, long)} removes them: each
   * goes where {@link RecycleBinService#restoreItem} says.
   *
   * @param actionId the id of the bulk action
   * @param trashElementNodes the items, each named by its path in the trash
   * @param userIdentityId the identity id of the user
   * @throws IllegalAccessException when the user is not found
   * @deprecated use {@link RecycleBinService#restoreItems}, which names the bin
   */
  @Deprecated(since = "7.3.0", forRemoval = false)
  void restoreDocuments(int actionId, List<AbstractNode> trashElementNodes, long userIdentityId) throws IllegalAccessException;


  /**
   * Get image thumbnail content, always at the one preview size the documents
   * clients display, whatever width and height are asked: this read stores no
   * thumbnail at any other size.
   *
   * @param fileType the file type
   * @param documentId the document Id
   * @param userName the user name
   * @param width the width asked, not used to size the thumbnail
   * @param height the height asked, not used to size the thumbnail
   */
  FileContent getImageThumbnailContent(String fileType, String documentId, String userName, int width, int height) throws Exception;

  /**
   * Create  thumbnail for given image, always at the one preview size
   * {@link #getImageThumbnailContent} reads, whatever width and height are
   * asked.
   *
   * @param fileType the file type
   * @param fileContent the FileContent object
   * @param userName the user name
   * @param width the width asked, not used to size the thumbnail
   * @param height the height asked, not used to size the thumbnail
   */
  FileItem createThumbnail(String fileType, FileContent fileContent, String userName, int width, int height) throws Exception;

  /**
   * Set the document visibility.
   *
   * @param ownerId the owner Id
   * @param documentID theDocument Id
   * @param hidden the hidden value
   * @param authenticatedUserId userId
   */
  void setDocumentVisibility(long ownerId, String documentID, Boolean hidden, long authenticatedUserId)  throws Exception;

  /**
   * @param documentId Document identifier
   * @return {@link List} of linked category identifiers
   */
  default List<Long> getDocumentCategoryIds(String documentId) {
    throw new UnsupportedOperationException();
  }

  /**
   * @param spaceIdentityId Space {@link org.exoplatform.social.core.identity.model.Identity} Identifier
   * @return {@link List} of Category Ids used in Documents
   */
  default List<Long> getDocumentCategoryIds(long spaceIdentityId, String userName) {
    throw new UnsupportedOperationException();
  }

  /**
   * Retrieves the Root folder Path of a Space
   * 
   * @param spaceId {@link Space} technical identifier
   * @param aclIdentity user willing to access the space's root folder
   * @return the root {@link FolderNode} for the designated space
   * @throws ObjectNotFoundException when the space doesn't exist
   * @throws IllegalAccessException when the user isn't allowed to access
   *           documents of the designated space
   */
  default FolderNode getSpaceRootFolder(long spaceId, org.exoplatform.services.security.Identity aclIdentity) throws ObjectNotFoundException, IllegalAccessException {
    throw new UnsupportedOperationException();
  }

  /**
   * Retrieves the Root folder Path of a user
   * 
   * @param aclIdentity user willing to access his/her own root folder
   * @return the root {@link FolderNode} for the designated user
   */
  default FolderNode getPersonalRootFolder(org.exoplatform.services.security.Identity aclIdentity) {
    throw new UnsupportedOperationException();
  }

  /**
   * Return the root folder owner
   * {@link org.exoplatform.social.core.identity.model.Identity} id
   * 
   * @param documentId JCR Node Id by example
   * @return {@link org.exoplatform.social.core.identity.model.Identity} id
   */
  default long getRootFolderOwnerId(String documentId) {
    throw new UnsupportedOperationException();
  }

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
   * Returns a document file content as Stream
   *
   * @param documentId Document identifier
   * @param userIdentityId User Identity identifier accessing the file binary
   * @return the file binary
   */
  default InputStream getFileContentAsStream(String documentId, long userIdentityId) {
    throw new UnsupportedOperationException();
  }

  /**
   * Synchronizes JCR node permissions for a space, automatically detecting
   * whether the space is in redactional mode based on
   * {@link Space}. Rewrites node ACLs from open
   * to redactional or vice versa when the space still has standard
   * (uncustomized) permissions.
   *
   * @param space Space
   */
  void synchronizeSpacePermissions(Space space);
}
