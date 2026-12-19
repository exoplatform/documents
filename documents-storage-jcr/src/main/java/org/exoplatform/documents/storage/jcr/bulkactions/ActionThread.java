/*
 * Copyright (C) 2023 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */

package org.exoplatform.documents.storage.jcr.bulkactions;

import static org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil.cleanFiles;
import static org.exoplatform.documents.util.MacOsMetadataUtils.isMacOsMetadata;

import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;

import javax.jcr.Node;
import javax.jcr.PathNotFoundException;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;

import org.exoplatform.commons.utils.MimeTypeResolver;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.container.ExoContainer;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.documents.constant.RecycleBinError;
import org.exoplatform.documents.exception.DocumentSharingRefusedException;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.ActionData;
import org.exoplatform.documents.model.ActionStatus;
import org.exoplatform.documents.model.ActionType;
import org.exoplatform.documents.model.DownloadTooLargeException;
import org.exoplatform.documents.storage.DocumentFileStorage;
import org.exoplatform.documents.storage.JCRDeleteFileStorage;
import org.exoplatform.documents.storage.jcr.model.DownloadBudget;
import org.exoplatform.documents.storage.jcr.util.DownloadWalkFilter;
import org.exoplatform.documents.storage.jcr.util.JCRDocumentsUtil;
import org.exoplatform.documents.storage.jcr.util.NodeNameUtil;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.ext.utils.VersionHistoryUtils;
import org.exoplatform.services.jcr.util.Text;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.documents.storage.BulkItemAction;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.upload.UploadService;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.FileHeader;


public class ActionThread implements Runnable {

  private static final Log               log                 = ExoLogger.getLogger(ActionThread.class);

  private static final String            ZIP_EXTENSION       = ".zip";

  private static final String            ZIP_PREFIX          = "downloadzip";

  private static final String            TEMP_DIRECTORY_PATH = "java.io.tmpdir";

  private static final int               BUFFER_SIZE          = 8192;

  private static final int               UNIX_FILE_TYPE_MASK  = 0170000;

  private static final int               UNIX_SYMLINK_FLAG    = 0120000;

  public static final String             NT_FILE                = "nt:file";

  public static final String             NT_FOLDER              = "nt:folder";

  public static final String             JCR_CONTENT            = "jcr:content";

  public static final String             JCR_DATA               = "jcr:data";

  public static final String             MIX_REFERENCEABLE      = "mix:referenceable";

  public static final String             EXO_TITLE              = "exo:title";

  public static final String             JCR_LAST_MODIFIED      = "jcr:lastModified";

  public static final String             JCR_ENCODING           = "jcr:encoding";

  public static final String             JCR_MIME_TYPE          = "jcr:mimeType";

  public static final String             NT_RESOURCE            = "nt:resource";

  public static final String             EXO_RSS_ENABLE         = "exo:rss-enable";

  public static final String             EXO_NAME               = "exo:name";

  public static final String             EXO_DATE_CREATED       = "exo:dateCreated";

  public static final String             EXO_DATE_MODIFIED      = "exo:dateModified";

  public static final String             EXO_LAST_MODIFIED_DATE = "exo:lastModifiedDate";

  public static final String             EXO_LAST_MODIFIER      = "exo:lastModifier";

  public static final String             EXO_MODIFY             = "exo:modify";

  public static final String             EXO_SORTABLE           = "exo:sortable";

  public static final String             MIX_VERSIONABLE        = "mix:versionable";

  /**
   * Key, in the parameters of a download, of the {@code Predicate<Node>} that
   * tells the target of a shortcut the download leaves out.
   */
  public static final String             DOWNLOAD_SKIP_TARGET   = "skipTarget";

  /**
   * Key, in the parameters of a download, of the {@link DownloadSpaceCheck}
   * that decides each shortcut target the walk follows and each node it
   * enters in another space ({@link DownloadSpaceCheck#checkEntered}), and
   * records it.
   */
  public static final String             DOWNLOAD_SPACE_CHECK   = "spaceCheck";

  private static final List<Charset> CHARSETS = Arrays.asList(
          StandardCharsets.ISO_8859_1,
          Charset.forName("Windows-1252"),
          Charset.forName("CP437"),
          Charset.forName("Cp850"));

  private static final MimeTypeResolver  mimeTypes              = new MimeTypeResolver();

  private long                           startTime              = 0;

  private final List<AbstractNode>       items;

  private final JCRDeleteFileStorage     jCrDeleteFileStorage;

  private final DocumentFileStorage      documentFileStorage;

  private final BulkStorageActionService bulkStorageActionService;

  private final ListenerService          listenerService;

  private final UploadService            uploadService;

  private final Long                     identityId;

  private final RepositoryService        repositoryService;

  private final String                   parentId;

  private Session                        session;

  private ActionData                     actionData;

  private Node                           parentNode;

  private String                         tempFolderPath;

  private Map<String, Object>            params;

  private Node                           parent;

  /** The ids of the items of an action that applies one operation to each. */
  private List<String>                   itemIds;

  /** What such an action does to each item, null for the other actions. */
  private BulkItemAction                 itemAction;

  /** The container each item of an operation is treated in, in a request of its own. */
  private ExoContainer                   itemContainer;

  /**
   * An action that applies one operation to each item of a list of ids.
   */
  public ActionThread(BulkStorageActionService bulkStorageActionService,
                      ListenerService listenerService,
                      ActionData actionData,
                      List<String> itemIds,
                      BulkItemAction itemAction) {
    this(null, null, bulkStorageActionService, listenerService, null, actionData, (Node) null, null, null, null, null);
    this.itemIds = itemIds;
    this.itemAction = itemAction;
  }

  /**
   * Builds an action that works through the session and the folder node its
   * caller gives it. The caller owns that session: the thread never logs it
   * out.
   *
   * @param documentFileStorage the storage the action works through
   * @param jCrDeleteFileStorage the delete storage the action works through
   * @param bulkStorageActionService the bulk action service
   * @param listenerService the listener service
   * @param uploadService the upload service
   * @param actionData the action
   * @param parent the folder an import creates its documents in
   * @param params the action's parameters
   * @param session the session the action reads and writes through
   * @param items the items the action is applied to
   * @param identityId the identity id of the user who started the action
   */
  public ActionThread(DocumentFileStorage documentFileStorage,
                      JCRDeleteFileStorage jCrDeleteFileStorage,
                      BulkStorageActionService bulkStorageActionService,
                      ListenerService listenerService,
                      UploadService uploadService,
                      ActionData actionData,
                      Node parent,
                      Map<String, Object> params,
                      Session session,
                      List<AbstractNode> items,
                      Long identityId) {
    this.jCrDeleteFileStorage = jCrDeleteFileStorage;
    this.documentFileStorage = documentFileStorage;
    this.bulkStorageActionService = bulkStorageActionService;
    this.uploadService = uploadService;
    this.listenerService = listenerService;
    this.actionData = actionData;
    this.params = params;
    this.items = items;
    this.session = session;
    this.identityId = identityId;
    this.parent = parent;
    this.repositoryService = null;
    this.parentId = null;
  }

  /**
   * Builds an action that opens the session it works through when it runs, on
   * its own thread, and logs it out when it ends. The session applies the
   * rights of the action's identity, whatever the identity of the thread the
   * action is started from.
   *
   * @param documentFileStorage the storage the action works through
   * @param jCrDeleteFileStorage the delete storage the action works through
   * @param bulkStorageActionService the bulk action service
   * @param listenerService the listener service
   * @param uploadService the upload service
   * @param actionData the action, whose identity is the session's
   * @param parentId the identifier of the folder an import creates its
   *          documents in, read through the thread's own session; null for
   *          another action
   * @param params the action's parameters
   * @param repositoryService the repository service the session is opened
   *          with; null for an action that reads no session
   * @param items the items the action is applied to
   * @param identityId the identity id of the user who started the action
   */
  public ActionThread(DocumentFileStorage documentFileStorage,
                      JCRDeleteFileStorage jCrDeleteFileStorage,
                      BulkStorageActionService bulkStorageActionService,
                      ListenerService listenerService,
                      UploadService uploadService,
                      ActionData actionData,
                      String parentId,
                      Map<String, Object> params,
                      RepositoryService repositoryService,
                      List<AbstractNode> items,
                      Long identityId) {
    this.jCrDeleteFileStorage = jCrDeleteFileStorage;
    this.documentFileStorage = documentFileStorage;
    this.bulkStorageActionService = bulkStorageActionService;
    this.uploadService = uploadService;
    this.listenerService = listenerService;
    this.actionData = actionData;
    this.params = params;
    this.items = items;
    this.identityId = identityId;
    this.repositoryService = repositoryService;
    this.parentId = parentId;
  }

  /**
   * Runs the action, its user held in {@link BulkActionActor} for the moves it
   * saves through a system session, and cleared when it ends.
   */
  @Override
  public void run() {
    BulkActionActor.set(actionData.getIdentity() == null ? null : actionData.getIdentity().getUserId());
    if (itemAction != null) {
      try {
        runItemAction();
      } finally {
        BulkActionActor.clear();
      }
      return;
    }
    Session ownSession = null;
    try {
      PortalContainer container = PortalContainer.getInstance();
      RequestLifeCycle.begin(container);
      if (repositoryService != null) {
        ownSession = openSession();
        session = ownSession;
        if (parentId != null) {
          parent = ((ExtendedSession) ownSession).getNodeByIdentifier(parentId);
        }
      }
      processAction();
    } catch (Exception e) {
      log.error("Cannot execute Action {} operation", actionData.getActionType(), e);
      actionData.setStatus(ActionStatus.FAILED.name());
      if (ActionType.DOWNLOAD.name().equals(actionData.getActionType())) {
        // a download that could not open its session leaves nothing to fetch
        actionData.setEnded(true);
        if (bulkStorageActionService != null) {
          bulkStorageActionService.removeActionData(actionData);
        }
      }
      brodcastEvent();
      // an import that could not open its session or read its folder never starts:
      // it frees its upload and its place in the uploads limit
      releaseImport();
    } finally {
      try {
        try {
          if (ownSession != null) {
            ownSession.logout();
          }
        } finally {
          RequestLifeCycle.end();
        }
      } finally {
        BulkActionActor.clear();
      }
    }
  }

  /**
   * Opens the session the action works through, the one of its identity.
   * The thread logs it out.
   *
   * @return the session
   * @throws RepositoryException when the session cannot be opened
   */
  Session openSession() throws RepositoryException {
    return JCRDocumentsUtil.openUserSession(repositoryService, actionData.getIdentity());
  }

  private void releaseImport() {
    if (ActionType.IMPORT_ZIP.name().equals(actionData.getActionType())) {
      if (uploadService != null) {
        uploadService.removeUploadResource(actionData.getActionId());
      }
      if (bulkStorageActionService != null) {
        bulkStorageActionService.removeActionData(actionData);
      }
    }
  }

  /** An operation runs in no request of the whole action: each of its items has its own. */
  private void runItemAction() {
    try {
      PortalContainer container = PortalContainer.getInstance();
      // What the operation looks for is looked for in the portal container.
      ExoContainerContext.setCurrentContainer(container);
      itemContainer = container;
      applyItemAction();
    } catch (Exception e) {
      log.error("Cannot execute Action {} operation", actionData.getActionType(), e);
      actionData.setStatus(ActionStatus.FAILED.name());
      brodcastEvent();
    }
  }

  /** Opens the request an item is treated in, so that no item keeps what another one read. */
  void beginItem() {
    if (itemContainer != null) {
      RequestLifeCycle.begin(itemContainer);
    }
  }

  void endItem() {
    if (itemContainer != null) {
      RequestLifeCycle.end();
    }
  }

  public void processAction() throws RepositoryException {
    if (itemAction != null) {
      applyItemAction();
      return;
    }
    if (actionData.getActionType().equals(ActionType.DELETE.name())) {
      actionData.setStatus(ActionStatus.IN_PROGRESS.name());
      deleteItems();
    }
    if (actionData.getActionType().equals(ActionType.DOWNLOAD.name())) {
      downloadItems();
    }
    if (actionData.getActionType().equals(ActionType.MOVE.name())) {
      actionData.setStatus(ActionStatus.IN_PROGRESS.name());
      moveItems();
    }
    if (actionData.getActionType().equals(ActionType.IMPORT_ZIP.name())) {
      importFromZip();
    }
  }

  private void deleteItems() {
    ConversationState previousState = ConversationState.getCurrent();
    // The items are moved to the trash as the user deleting them: the
    // repository records that user as the last one to change each of them.
    ConversationState.setCurrent(actionData.getIdentity() == null ? null : new ConversationState(actionData.getIdentity()));
    try {
      int errors = 0;
      List<String> treatedItemsIds = new ArrayList<>();
      for (AbstractNode item : items) {
        if (checkCanceled()) {
          break;
        }
        try {
          jCrDeleteFileStorage.deleteDocument(session,
                                              item.getPath(),
                                              item.getId(),
                                              true,
                                              true,
                                              0,
                                              actionData.getIdentity(),
                                              identityId);
          actionData.setStatus(ActionStatus.IN_PROGRESS.name());
          treatedItemsIds.add(item.getId());
        } catch (PathNotFoundException path) {
          log.error("The document with this path is not found" + item.getPath(), path);
          errors++;
        } catch (Exception e) {
          log.error("Error when deleting the document" + item.getPath(), e);
          errors++;
        }
      }
      if (errors > 0) {
        actionData.setStatus(ActionStatus.DONE_WITH_ERRORS.name());
      } else {
        actionData.setStatus(ActionStatus.DONE_SUCCESSFULLY.name());
      }
      actionData.setTreatedItemsIds(treatedItemsIds);
      brodcastEvent();
    } finally {
      ConversationState.setCurrent(previousState);
    }
  }

  /**
   * Applies the operation of the action to each of its items, in the order
   * the operation asks for, as the user the action was started for. An item
   * that is no longer there is left out, one that fails is counted and the
   * others go on, and a cancellation leaves the items not yet reached.
   */
  private void applyItemAction() {
    ConversationState previousState = ConversationState.getCurrent();
    // Whatever reads the current user while an item is treated reads the one the action is for.
    ConversationState.setCurrent(actionData.getIdentity() == null ? null : new ConversationState(actionData.getIdentity()));
    try {
      actionData.setStatus(ActionStatus.IN_PROGRESS.name());
      int errors = 0;
      boolean canceled = false;
      List<String> treatedItemsIds = new ArrayList<>();
      for (String itemId : orderedItemIds()) {
        if (ActionStatus.CANCELED.name().equals(actionData.getStatus())) {
          canceled = true;
          break;
        }
        beginItem();
        try {
          if (itemAction.apply(itemId)) {
            treatedItemsIds.add(itemId);
          }
        } catch (Exception e) {
          if (isRefusal(e)) {
            log.debug("The action {} {} was refused on the item {}", actionData.getActionType(), actionData.getActionId(), itemId, e);
          } else {
            log.warn("The action {} {} could not be applied to the item {}", actionData.getActionType(), actionData.getActionId(), itemId, e);
          }
          errors++;
        } finally {
          endItem();
        }
      }
      if (!canceled) {
        actionData.setStatus(errors > 0 ? ActionStatus.DONE_WITH_ERRORS.name() : ActionStatus.DONE_SUCCESSFULLY.name());
      }
      actionData.setTreatedItemsIds(treatedItemsIds);
      brodcastEvent();
    } finally {
      ConversationState.setCurrent(previousState);
      bulkStorageActionService.releaseActionData(actionData);
    }
  }

  /** The items in the order the operation asks for, or as given when it cannot tell. */
  private List<String> orderedItemIds() {
    try {
      return itemAction.order(itemIds);
    } catch (RuntimeException e) {
      log.warn("The items of the action {} {} could not be ordered: they are acted on in the order given",
               actionData.getActionType(),
               actionData.getActionId(),
               e);
      return itemIds;
    }
  }

  /**
   * Whether what an item ended on is an answer to the user, told by the
   * status of the action, rather than a defect to report: a refusal, an item
   * that is not found, or an argument refused under a message code of the
   * Recycle Bin. Any other argument error is a defect.
   */
  static boolean isRefusal(Exception e) {
    return e instanceof IllegalAccessException || e instanceof ObjectNotFoundException
        || e instanceof IllegalArgumentException && StringUtils.startsWith(e.getMessage(), RecycleBinError.CODE_PREFIX);
  }

  public static void fixAndExtractZip(File zipFile, File outputDir) throws IOException {
    if (!outputDir.exists() && !outputDir.mkdirs()) {
      throw new IOException("Cannot create ZIP extraction directory: " + outputDir);
    }

    try (ZipFile zip = new ZipFile(zipFile)) {
      List<FileHeader> headers = zip.getFileHeaders();
      for (FileHeader header : headers) {
        byte[] rawBytes = header.getFileName().getBytes(StandardCharsets.ISO_8859_1);
        String fixedName = pickBestEncoding(rawBytes);
        extractZipEntry(zip, header, outputDir, fixedName);
      }
    }

    ensureNoSymlinks(outputDir);
  }

  private static void safeExtractZip(File zipFile, File outputDir, Charset charset) throws IOException {
    if (!outputDir.exists() && !outputDir.mkdirs()) {
      throw new IOException("Cannot create ZIP extraction directory: " + outputDir);
    }

    try (ZipFile zip = new ZipFile(zipFile)) {
      zip.setCharset(charset);
      List<FileHeader> headers = zip.getFileHeaders();
      for (FileHeader header : headers) {
        extractZipEntry(zip, header, outputDir, header.getFileName());
      }
    }

    ensureNoSymlinks(outputDir);
  }

  private static void extractZipEntry(ZipFile zip, FileHeader header, File outputDir, String entryName) throws IOException {
    if (isSymlink(header)) {
      throw new SecurityException("ZIP archive contains symbolic links: " + entryName);
    }

    File outFile = validateZipEntry(outputDir, entryName);
    if (isMacOsMetadata(entryName)) {
      return;
    }
    Path outPath = outFile.toPath();

    if (header.isDirectory()) {
      Files.createDirectories(outPath);
      ensureNoSymlinks(outFile);
      return;
    }

    File parent = outFile.getParentFile();
    if (parent != null) {
      Files.createDirectories(parent.toPath());
      ensureNoSymlinks(parent);
    }

    if (Files.exists(outPath, LinkOption.NOFOLLOW_LINKS)) {
      throw new SecurityException("Duplicate or unsafe ZIP entry: " + entryName);
    }

    try (InputStream is = zip.getInputStream(header);
         OutputStream os = Files.newOutputStream(outPath, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
      byte[] buffer = new byte[BUFFER_SIZE];
      int len;
      while ((len = is.read(buffer)) != -1) {
        os.write(buffer, 0, len);
      }
    }
  }

  private static File validateZipEntry(File destinationDir, String entryName) throws IOException {
    if (StringUtils.isBlank(entryName) || entryName.indexOf('\0') >= 0) {
      throw new SecurityException("ZIP entry has an invalid name");
    }

    String normalizedName = entryName.replace('\\', '/');
    if (normalizedName.startsWith("/") || normalizedName.startsWith("../") || normalizedName.contains("/../")) {
      throw new SecurityException("ZIP entry outside target directory: " + entryName);
    }

    Path destinationPath = destinationDir.toPath().toAbsolutePath().normalize();
    Path targetPath = destinationPath.resolve(normalizedName).normalize();
    if (!targetPath.startsWith(destinationPath)) {
      throw new SecurityException("ZIP entry outside target directory: " + entryName);
    }

    File targetFile = targetPath.toFile();
    String destDirPath = destinationDir.getCanonicalPath();
    String targetCanonicalPath = targetFile.getCanonicalPath();
    if (!targetCanonicalPath.equals(destDirPath) && !targetCanonicalPath.startsWith(destDirPath + File.separator)) {
      throw new SecurityException("ZIP entry outside target directory: " + entryName);
    }

    return targetFile;
  }

  private static boolean isSymlink(FileHeader header) {
    byte[] attributes = header.getExternalFileAttributes();
    if (attributes == null || attributes.length < 4) {
      return false;
    }

    int littleEndianAttributes = ((attributes[0] & 0xff))
        | ((attributes[1] & 0xff) << 8)
        | ((attributes[2] & 0xff) << 16)
        | ((attributes[3] & 0xff) << 24);
    int bigEndianAttributes = ((attributes[3] & 0xff))
        | ((attributes[2] & 0xff) << 8)
        | ((attributes[1] & 0xff) << 16)
        | ((attributes[0] & 0xff) << 24);

    return isUnixSymlink(littleEndianAttributes) || isUnixSymlink(bigEndianAttributes);
  }

  private static boolean isUnixSymlink(int externalAttributes) {
    int unixMode = (externalAttributes >>> 16) & 0xffff;
    return (unixMode & UNIX_FILE_TYPE_MASK) == UNIX_SYMLINK_FLAG;
  }

  private static void ensureNoSymlinks(File root) throws IOException {
    if (root == null || !root.exists()) {
      return;
    }

    Path rootPath = root.toPath();
    if (Files.isSymbolicLink(rootPath)) {
      throw new SecurityException("ZIP archive contains symbolic links");
    }

    File[] files = root.listFiles();
    if (files == null) {
      return;
    }

    for (File file : files) {
      ensureNoSymlinks(file);
    }
  }

  private void duplicateItems() {
    // TODO
  }

  private void moveItems() {
    int errors = 0;
    List<String> treatedItemsIds = new ArrayList<>();
    for (AbstractNode item : items) {
      if (checkCanceled()) {
        break;
      }
      try {
        actionData.setStatus(ActionStatus.IN_PROGRESS.name());
        documentFileStorage.moveDocument(session,
                                         (Long) params.get("ownerId"),
                                         item.getId(),
                                         (String) params.get("destPath"),
                                         actionData.getIdentity(),
                                         "keepBoth");
        treatedItemsIds.add(item.getId());
      } catch (DocumentSharingRefusedException e) {
        // The item's space keeps its documents inside: that item is not moved,
        // the action's other items are, and the refusal is logged with the
        // channel of the request that started the action
        e.audit(actionData.getIdentity() == null ? null : actionData.getIdentity().getUserId(),
                DocumentSharingRefusedException.REST_CHANNEL);
        log.debug("Document {} is kept inside its space: not moved to path {}", item.getId(), params.get("destPath"), e);
        errors++;
      } catch (Exception e) {
        log.error("Error while moving document {} to path {}", item.getName(), params.get("destPath"), e);
        errors++;
      }
    }
    actionData.setTreatedItemsIds(treatedItemsIds);
    if (errors > 0) {
      actionData.setStatus(ActionStatus.DONE_WITH_ERRORS.name());
    } else {
      actionData.setStatus(ActionStatus.DONE_SUCCESSFULLY.name());
    }
    brodcastEvent();
  }
  
  private boolean checkCanceled() {
    if (actionData.getStatus().equals(ActionStatus.CANCELED.name())) {
      brodcastEvent();
      return true;
    }
    return false;
  }
  
  private void deleteFile(File file) {
    try {
      Files.deleteIfExists(file.toPath());
    } catch (IOException e) {
      log.error("Error while deleting file", e);
    }
  }

  private static String pickBestEncoding(byte[] rawBytes) {
    String best = null;
    int bestScore = -1;
    for (Charset cs : CHARSETS) {
      String decoded = new String(rawBytes, cs);
      int score = readabilityScore(decoded);
      if (score > bestScore) {
        bestScore = score;
        best = decoded;
      }
    }
    return best;
  }

  private static int readabilityScore(String s) {
    int score = 0;
    for (char c : s.toCharArray()) {
      if (Character.isLetterOrDigit(c)) score++;
      else if (c >= 0x0600 && c <= 0x06FF) score += 2;
      else if (c == ' ' || c == '\'' || c == '-' || c == '_' || c == '.') score++;
      else if (c == '�') score -= 5;
    }
    return score;
  }

  private static void listFiles(File dir, List<String> files) {
    File[] dirFiles = dir.listFiles();
    if (dirFiles != null && dirFiles.length > 0) {
      for (File file : dirFiles) {
        if (file.isDirectory()) {
          listFiles(file, files);
        } else {
          files.add(file.getAbsolutePath());
        }
      }
    }
  }

  /** The test of the targets of shortcuts a download leaves out, null when it gives none. */
  @SuppressWarnings("unchecked")
  private Predicate<Node> downloadSkipTarget() {
    return params == null ? null : (Predicate<Node>) params.get(DOWNLOAD_SKIP_TARGET);
  }

  /** The check of the spaces of what a download's walk follows and enters, null when it gives none. */
  private DownloadSpaceCheck downloadSpaceCheck() {
    return params == null ? null : (DownloadSpaceCheck) params.get(DOWNLOAD_SPACE_CHECK);
  }

  /**
   * What the walk decides on the nodes it reads: a shortcut target the
   * download leaves out is not followed; a shortcut target, or a node the walk
   * enters that may lie in another space than the folder it was reached from
   * ({@link DownloadSpaceCheck#checkEntered}), ends the walk when its space
   * keeps its documents inside ({@link DownloadTargetRefusal}); any other is
   * walked, each one decided being recorded for the fetch.
   */
  private DownloadWalkFilter downloadWalkFilter() {
    Predicate<Node> skipTarget = downloadSkipTarget();
    DownloadSpaceCheck spaceCheck = downloadSpaceCheck();
    return new DownloadWalkFilter() {
      @Override
      public boolean test(Node target) {
        if (skipTarget != null && skipTarget.test(target)) {
          return true;
        }
        if (spaceCheck != null) {
          DocumentSharingRefusedException refusal;
          try {
            refusal = spaceCheck.check(target);
          } catch (RepositoryException e) {
            throw new IllegalStateException("The space of a shortcut's target could not be read", e);
          }
          if (refusal != null) {
            throw new DownloadTargetRefusal(refusal);
          }
        }
        return false;
      }

      @Override
      public void enter(Node node) throws RepositoryException {
        DocumentSharingRefusedException refusal = spaceCheck == null ? null : spaceCheck.checkEntered(node);
        if (refusal != null) {
          throw new DownloadTargetRefusal(refusal);
        }
      }
    };
  }

  private void downloadItems() {
    try {
      buildDownload();
    } finally {
      // whatever ended the download, an Error included, its fetch no longer waits for it
      actionData.setEnded(true);
    }
  }

  private void buildDownload() {
    List<javax.jcr.Node> nodes = items.stream()
                                      .map(document -> JCRDocumentsUtil.getNodeByIdentifier(session, document.getId()))
                                      .toList();

    DownloadWalkFilter walkFilter = downloadWalkFilter();
    try {
      tempFolderPath = Files.createTempDirectory(BulkStorageActionService.TEMP_DOWNLOAD_FOLDER_PREFIX).toString();
    } catch (IOException e) {
      log.error("Cannot create temp folder to download documents", e);
      actionData.setStatus(ActionStatus.FAILED.name());
      endDownload(true);
      return;
    }
    String zipPath = null;
    boolean archiveHandedOver = false;
    try {
      boolean hasFolders = items.stream().anyMatch(AbstractNode::isFolder);
      // the selected items share one budget: the download is bounded as a whole
      DownloadBudget budget = DownloadBudget.fromConfiguration();
      brodcastEvent();
      try {
        for (Node node : nodes) {
          if (isCanceled()) {
            break;
          }
          parentNode = node.getParent();
          if (hasFolders) {
            JCRDocumentsUtil.createTempFilesAndFolders(node, "", "", tempFolderPath, parentNode, walkFilter, budget);
          } else {
            JCRDocumentsUtil.createFile(node, "", "", tempFolderPath, parentNode, walkFilter, budget);
          }

        }
      } catch (DownloadTargetRefusal e) {
        // a refusal is the normal flow: written to the space security audit, never as a warning
        e.getRefusal()
         .audit(actionData.getIdentity() == null ? null : actionData.getIdentity().getUserId(),
                DocumentSharingRefusedException.REST_CHANNEL);
        actionData.setStatus(ActionStatus.REFUSED.name());
      } catch (DownloadTooLargeException e) {
        log.warn("Download of the selected items refused: {}", e.getMessage());
        actionData.setStatus(ActionStatus.FAILED.name());
      } catch (Exception e) {
        log.error("Error when creating temp files for download", e);
        actionData.setStatus(ActionStatus.FAILED.name());
      }

      // no archive is built from copies that failed, were refused or were cancelled: nothing would fetch it
      String copyStatus = actionData.getStatus();
      if (!ActionStatus.FAILED.name().equals(copyStatus) && !ActionStatus.CANCELED.name().equals(copyStatus)
          && !ActionStatus.REFUSED.name().equals(copyStatus)) {
        try {
          zipPath = Files.createTempFile(Path.of(System.getProperty(TEMP_DIRECTORY_PATH)), ZIP_PREFIX, ZIP_EXTENSION).toString();
          JCRDocumentsUtil.zipFiles(zipPath, tempFolderPath);
          File zipped = new File(zipPath);
          actionData.setDownloadZipPath(zipped.getPath());
          archiveHandedOver = true;
        } catch (Exception e) {
          log.error("Error when creating zip file", e);
          actionData.setStatus(ActionStatus.FAILED.name());
          if (zipPath != null) {
            deleteFile(new File(zipPath));
            zipPath = null;
          }
        }
      }
    } finally {
      // whatever ends the build, an Error included, the copies of the documents are removed
      // and so is an archive that was not handed over
      cleanFiles(new File(tempFolderPath));
      if (zipPath != null && !archiveHandedOver) {
        deleteFile(new File(zipPath));
      }
    }
    if (isCanceled()) {
      // the archive of a download cancelled after it was built is deleted as well
      bulkStorageActionService.discardDownloadArchive(actionData);
      endDownload(true);
      return;
    }
    if (!bulkStorageActionService.isListed(actionData)) {
      // a replaced download that was not cancelled and is replaced before this check ends
      // silently: its archive, when built, is deleted and it sends no event
      if (zipPath != null) {
        bulkStorageActionService.discardDownloadArchive(actionData);
      }
      return;
    }
    if (ActionStatus.FAILED.name().equals(actionData.getStatus())) {
      endDownload(true);
      return;
    }
    if (!ActionStatus.REFUSED.name().equals(actionData.getStatus())) {
      actionData.setStatus(ActionStatus.DONE_SUCCESSFULLY.name());
    }
    // a refused download is kept until its fetch, which answers the refusal
    endDownload(false);
  }

  private boolean isCanceled() {
    return ActionStatus.CANCELED.name().equals(actionData.getStatus());
  }

  /**
   * Ends a download before it is told: marked ended, and forgotten when it
   * leaves nothing to fetch, so that the pages it is told to find nothing.
   */
  private void endDownload(boolean forget) {
    actionData.setEnded(true);
    if (forget) {
      bulkStorageActionService.removeActionData(actionData);
    }
    brodcastEvent();
  }

  public void importFromZip() {
    String tempFolder = actionData.getTempFolderPath();
    String fixedTempFolder = "";
    try {
      startTime = System.currentTimeMillis();
      actionData.setStatus(ActionStatus.UNZIPPING.name());
      brodcastEvent();
      String zipFilePath = uploadService.getUploadResource(actionData.getActionId()).getStoreLocation();
      List<String> files = new ArrayList<>();
      safeExtractZip(new File(zipFilePath), new File(tempFolder), StandardCharsets.UTF_8);
      listFiles(new File(tempFolder), files);
      if (files.isEmpty() || files.stream().anyMatch(s -> s.indexOf('�') >= 0)) {
        fixedTempFolder = tempFolder + "_fixed";
        fixAndExtractZip(new File(zipFilePath), new File(fixedTempFolder));
        files = new ArrayList<>();
        listFiles(new File(fixedTempFolder), files);
      }
      actionData.setFiles(files);
      uploadService.removeUploadResource(actionData.getActionId());
      actionData.setStatus(ActionStatus.CREATING_DOCUMENTS.name());
      brodcastEvent();
      createItems(fixedTempFolder.isEmpty() ? tempFolder : fixedTempFolder);
    } catch (SecurityException e) {
      actionData.setStatus(ActionStatus.CANNOT_UNZIP_FILE.name());
      log.error("Security: malicious ZIP archive import attempt detected", e);
      brodcastEvent();
    } catch (Exception e) {
      actionData.setStatus(ActionStatus.CANNOT_UNZIP_FILE.name());
      log.error("Cannot unzip the zip file", e);
      brodcastEvent();
    } finally {
      if (StringUtils.isNotBlank(tempFolder)) {
        cleanFiles(new File(tempFolder));
      }
      if (StringUtils.isNotBlank(fixedTempFolder)) {
        cleanFiles(new File(fixedTempFolder));
      }
      bulkStorageActionService.removeActionData(actionData);
    }
  }

  public void createItems(String tempFolderPath) throws RepositoryException {
    Map<String, String> folderReplaced = new HashMap<>();
    Map<String, String> folderCreated = new HashMap<>();
    for (String filePath : actionData.getFiles()) {
      try {
        boolean ignored = false;
        File file = new File(filePath);
        filePath = filePath.replace("\\", "/");
        actionData.setDocumentInProgress(filePath.replace(tempFolderPath, ""));
        brodcastEvent();
        tempFolderPath = tempFolderPath.replace("\\", "/");
        String folderPath = filePath.substring(0, filePath.lastIndexOf("/"));
        folderPath = folderPath.replace(tempFolderPath, "");
        if (hasDotName(folderPath, file.getName())) {
          log.warn("Archive entry {} left out of the import: one of its folder or file titles is \".\" or \"..\"",
                   filePath.replace(tempFolderPath, ""));
          actionData.addIgnoredFile(filePath.replace(tempFolderPath, ""));
          actionData.incrementImportCount();
          brodcastEvent();
          continue;
        }
        Node folderNode = parent;
        if (StringUtils.isNotEmpty(folderPath)) {
          for (String folderName : folderPath.split("/")) {
            if (StringUtils.isNotEmpty(folderName)) {
              String name = Text.escapeIllegalJcrChars(JCRDocumentsUtil.cleanName(folderName));
              name = NodeNameUtil.appNodeName(URLDecoder.decode(name, StandardCharsets.UTF_8));
              if (folderNode.hasNode(name)) {
                String existingFolderId = folderNode.getNode(name).getUUID();
                if (actionData.getConflict().equals("duplicate")) {
                  if (folderCreated.containsKey(existingFolderId)) {
                    folderNode = folderNode.getNode(folderCreated.get(existingFolderId));
                  } else if (folderReplaced.containsKey(existingFolderId)) {
                    folderNode = folderNode.getNode(folderReplaced.get(existingFolderId));
                  } else {
                    int i = 1;
                    String newName = name + " (" + i + ")";
                    String newTitle = folderName + " (" + i + ")";
                    while (folderNode.hasNode(newName)) {
                      i++;
                      newName = name + " (" + i + ")";
                      newTitle = folderName + " (" + i + ")";
                    }
                    folderReplaced.put(existingFolderId, newName);
                    Node addedNode = folderNode.addNode(newName, NT_FOLDER);
                    addedNode.setProperty(EXO_TITLE, newTitle);
                    if (addedNode.canAddMixin(MIX_REFERENCEABLE)) {
                      addedNode.addMixin(MIX_REFERENCEABLE);
                    }
                    folderNode.save();
                    folderNode = folderNode.getNode(newName);
                    folderCreated.put(folderNode.getUUID(), newName);
                  }
                } else {
                  if (folderCreated.containsKey(existingFolderId)) {
                    folderNode = folderNode.getNode(folderCreated.get(existingFolderId));
                  } else {
                    actionData.addIgnoredFile(filePath.replace(tempFolderPath, ""));
                    ignored = true;
                  }
                }
              } else {
                Node addedNode = folderNode.addNode(name, NT_FOLDER);
                addedNode.setProperty(EXO_TITLE, folderName);
                if (addedNode.canAddMixin(MIX_REFERENCEABLE)) {
                  addedNode.addMixin(MIX_REFERENCEABLE);
                }
                folderNode.save();
                folderNode = folderNode.getNode(name);
                folderCreated.put(folderNode.getUUID(), name);
              }
            }
          }
        }
        if (ignored) {
          actionData.incrementImportCount();
          brodcastEvent();
          continue;
        }
        String title = file.getName();
        String name = Text.escapeIllegalJcrChars(JCRDocumentsUtil.cleanName(title.toLowerCase()));
        name = NodeNameUtil.appNodeName(URLDecoder.decode(name, StandardCharsets.UTF_8));
        if (!folderNode.hasNode(name)) {
          createFile(folderNode, file, name, title);
          actionData.addCreatedFile(filePath.replace(tempFolderPath, ""));
        } else {
          handleImportConflict(file, folderNode, name, title, filePath, tempFolderPath);
        }
      } catch (Exception e) {
        log.error("Cannot create file {}", filePath.replace(tempFolderPath, ""), e);
        actionData.addFailedFile(filePath.replace(tempFolderPath, ""));
      }
      actionData.incrementImportCount();
      brodcastEvent();
    }
    session.save();
    if (actionData.getFailedFiles().size() == actionData.getImportedFilesCount()) {
      actionData.setStatus(ActionStatus.FAILED.name());
    } else {
      actionData.setStatus(ActionStatus.DONE_SUCCESSFULLY.name());
    }
    actionData.setDuration(System.currentTimeMillis() - startTime);
    brodcastEvent();
  }

  private static boolean hasDotName(String folderPath, String fileName) {
    return Stream.concat(Arrays.stream(StringUtils.split(folderPath, '/')), Stream.of(fileName))
                 .map(StringUtils::strip)
                 .anyMatch(title -> ".".equals(title) || "..".equals(title));
  }

  public void handleImportConflict(File file,
                                   Node folderNode,
                                   String name,
                                   String title,
                                   String filePath,
                                   String tempFolderPath) throws Exception {
    if (actionData.getConflict().equals("updateAll")) {
      Node existingNode = folderNode.getNode(name);
      createNewVersion(existingNode, file);
      actionData.addUpdatedFile(filePath.replace(tempFolderPath, ""));
    } else if (actionData.getConflict().equals("duplicate")) {
      int i = 1;
      String extension = FilenameUtils.getExtension(name);
      String fileBaseName = FilenameUtils.getBaseName(name);
      String titleBase = FilenameUtils.getBaseName(title);
      String newFileName = fileBaseName + "(" + i + ")." + extension;
      String newFileTitle = titleBase + "(" + i + ")." + extension;
      while (folderNode.hasNode(newFileName)) {
        i++;
        newFileName = fileBaseName + "(" + i + ")." + extension;
        newFileTitle = titleBase + "(" + i + ")." + extension;
      }
      createFile(folderNode, file, newFileName, newFileTitle);
      actionData.addDuplicatedFile(filePath.replace(tempFolderPath, ""));
    } else {
      actionData.addIgnoredFile(filePath.replace(tempFolderPath, ""));
    }
  }

  public void createNewVersion(Node node, File file) throws RepositoryException, IOException {
    if (node.isNodeType(MIX_VERSIONABLE)) {
      try (FileInputStream fileInputStream = new FileInputStream(file)) {
        Node destContentNode = node.getNode(JCR_CONTENT);
        destContentNode.setProperty(JCR_DATA, fileInputStream);
        destContentNode.setProperty(JCR_LAST_MODIFIED, Calendar.getInstance());
        if (node.isNodeType(EXO_MODIFY)) {
          node.setProperty(EXO_DATE_MODIFIED, Calendar.getInstance());
          node.setProperty(EXO_LAST_MODIFIED_DATE, Calendar.getInstance());
        }
        node.save();
        if (!node.isCheckedOut()) {
          node.checkout();
        }
        node.checkin();
        node.checkout();
        node.getSession().save();
      }
    }
  }

  private void createFile(Node folderNode, File file, String name, String title) throws Exception {
    try (FileInputStream fileInputStream = new FileInputStream(file)) {
    Node fileNode = folderNode.addNode(name, NT_FILE);
    if (!fileNode.isNodeType(EXO_RSS_ENABLE) && fileNode.canAddMixin(EXO_RSS_ENABLE)) {
      fileNode.addMixin(EXO_RSS_ENABLE);
    }
    fileNode.setProperty(EXO_TITLE, title);
    fileNode.setProperty(EXO_NAME, name);
    if (fileNode.canAddMixin(EXO_MODIFY)) {
      fileNode.addMixin(EXO_MODIFY);
    }
    Calendar now = Calendar.getInstance();
    fileNode.setProperty(EXO_DATE_MODIFIED, now);
    fileNode.setProperty(EXO_LAST_MODIFIED_DATE, now);
    fileNode.setProperty(EXO_LAST_MODIFIER, actionData.getIdentity().getUserId());
    if (fileNode.canAddMixin(EXO_SORTABLE)) {
      fileNode.addMixin(EXO_SORTABLE);
    }
    if (fileNode.canAddMixin(MIX_VERSIONABLE)) {
      fileNode.addMixin(MIX_VERSIONABLE);
    }
    Node jcrContent = fileNode.addNode(JCR_CONTENT, NT_RESOURCE);
    jcrContent.setProperty(JCR_DATA, fileInputStream);
    jcrContent.setProperty(JCR_LAST_MODIFIED, java.util.Calendar.getInstance());
    jcrContent.setProperty(JCR_ENCODING, "UTF-8");
    String mimeType = mimeTypes.getMimeType(file.getName());
    jcrContent.setProperty(JCR_MIME_TYPE, mimeType);
    folderNode.save();
    VersionHistoryUtils.createVersion(fileNode);
  }
}

  private void brodcastEvent() {
    try {
      listenerService.broadcast("bulk_actions_document_event", actionData.getIdentity(), actionData);
    } catch (Exception e) {
      log.error("cannot broadcast bulk action event");
    }
  }

}
