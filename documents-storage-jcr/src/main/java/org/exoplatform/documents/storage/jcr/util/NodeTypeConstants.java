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
package org.exoplatform.documents.storage.jcr.util;

public class NodeTypeConstants {

  private NodeTypeConstants() {
    // Utils class, no constructor is needed
  }

  public static final String NT_BASE                   = "nt:base";

  public static final String NT_HIERARCHY_NODE         = "nt:hierarchyNode";

  public static final String NT_FILE                   = "nt:file";

  public static final String NT_FOLDER                 = "nt:folder";

  public static final String NT_UNSTRUCTURED           = "nt:unstructured";

  public static final String CSS_FOLDER                = "exo:cssFolder";

  public static final String JS_FOLDER                 = "exo:jsFolder";

  public static final String LINK_FOLDER               = "exo:linkFolder";

  public static final String WEB_FOLDER                = "exo:webFolder";

  public static final String NT_RESOURCE               = "nt:resource";

  public static final String NT_VERSIONED_CHILD        = "nt:versionedChild";

  public static final String NT_FROZEN_NODE            = "nt:frozenNode";

  public static final String DC_ELEMENT_SET            = "dc:elementSet";

  public static final String DC_TITLE                  = "dc:title";

  public static final String DC_DESCRIPTION            = "dc:description";

  public static final String DC_CREATOR                = "dc:creator";

  public static final String DC_SOURCE                 = "dc:source";

  public static final String JCR_UUID                  = "jcr:uuid";

  /** The pseudo-property naming a query row's node path. */
  public static final String JCR_PATH                  = "jcr:path";

  public static final String JCR_FROZEN_UUID           = "jcr:frozenUuid";

  public static final String JCR_CONTENT               = "jcr:content";

  public static final String JCR_ENCODING              = "jcr:encoding";

  public static final String JCR_MIME_TYPE             = "jcr:mimeType";

  public static final String JCR_DATA                  = "jcr:data";

  public static final String JCR_CREATED_DATE          = "jcr:created";

  public static final String JCR_LAST_MODIFIED         = "jcr:lastModified";

  public static final String JCR_DATE_MODIFIED         = "jcr:dateModified";

  public static final String JCR_ROOT_VERSION          = "jcr:rootVersion";

  public static final String MIX_REFERENCEABLE         = "mix:referenceable";

  public static final String MIX_VERSIONABLE           = "mix:versionable";

  public static final String MIX_FILE_TYPE             = "mix:fileType";

  public static final String EXO_FILE_TYPE             = "exo:fileType";

  public static final String EXO_OWNER                 = "exo:owner";

  public static final String EXO_OWNEABLE              = "exo:owneable";

  public static final String EXO_MODIFY                = "exo:modify";

  public static final String EXO_SORTABLE              = "exo:sortable";

  public static final String EXO_RSS_ENABLE            = "exo:rss-enable";

  public static final String EXO_PRIVILEGEABLE         = "exo:privilegeable";

  public static final String EXO_TITLE                 = "exo:title";

  public static final String EXO_NAME                  = "exo:name";

  public static final String EXO_DATE_CREATED          = "exo:dateCreated";

  public static final String EXO_DATE_MODIFIED         = "exo:dateModified";

  public static final String EXO_LAST_MODIFIED_DATE    = "exo:lastModifiedDate";

  public static final String EXO_LAST_MODIFIER         = "exo:lastModifier";

  public static final String EXO_HIDDENABLE            = "exo:hiddenable";

  public static final String EXO_SYMLINK               = "exo:symlink";

  public static final String EXO_SYMLINK_UUID          = "exo:uuid";

  public static final String EXO_TARGET_DATA           = "exo:targetData";

  public static final String EXO_WORKSPACE             = "exo:workspace";

  public static final String MIX_I18N                  = "mix:i18n";

  public static final String MIX_VOTABLE               = "mix:votable";

  public static final String MIX_COMMENTABLE           = "mix:commentable";

  public static final String EXO_THUMBNAILS_FOLDER     = "exo:thumbnails";

  public static final String JCR_PRIMARY_TYPE          = "jcr:primaryType";

  public static final String EXO_RESTORE_LOCATION      = "exo:restoreLocation";

  public static final String RESTORE_PATH              = "exo:restorePath";

  public static final String TAXONOMY_LINK             = "exo:taxonomyLink";

  public static final String RESTORE_WORKSPACE         = "exo:restoreWorkspace";

  public static final String TRASH_ID                  = "exo:trashId";

  public static final String EXO_RECYCLE_BIN_ITEM      = "exo:recycleBinItem";

  public static final String EXO_RECYCLE_BIN_FOLDER    = "exo:recycleBinFolder";

  public static final String RECYCLE_BIN_OWNER         = "exo:recycleBinOwner";

  public static final String RESTORE_PARENT_ID         = "exo:restoreParentId";

  public static final String DELETED_BY                = "exo:deletedBy";

  public static final String DELETED_DATE              = "exo:deletedDate";

  public static final String RECYCLE_BIN_SIZE          = "exo:recycleBinSize";

  public static final String RECYCLE_BIN_NAME          = "exo:recycleBinName";

  public static final String RECYCLE_BIN_OF            = "exo:recycleBinOf";

  public static final String RECYCLE_BIN_PERMISSIONS   = "exo:recycleBinPermissions";

  public static final String EXO_PRIMARY_TYPE          = "exo:primaryType";

  public static final String MIX_LOCKABLE              = "mix:lockable";

  public static final String JCR_FROZEN_NODE           = "jcr:frozenNode";

  public static final String NT_VERSION                = "nt:version";

  public static final String DOCUMENTS_VIEW_MIXIN      = "mix:documentsView";

  public static final String DOCUMENT_VIEWS_PROPERTY   = "exo:documentViews";

  public static final String DOCUMENT_VIEWERS_PROPERTY = "exo:documentViewers";
  
  public static final String MIX_DOCUMENT_CATEGORY     = "mix:documentsCategory";

  public static final String DOCUMENT_CATEGORY_IDS     = "exo:categoryIds";

  public static final String EXO_TRANSCRIPTION         = "exo:transcription";

  public static final String EXO_TRANSCRIPTION_STATE           = "exo:transcriptionState";

  public static final String EXO_TRANSCRIPTION_STATUS          = "exo:transcriptionStatus";

  public static final String EXO_TRANSCRIPTION_PROGRESS        = "exo:transcriptionProgress";

  public static final String EXO_TRANSCRIPTION_ERROR           = "exo:transcriptionError";

  public static final String EXO_TRANSCRIPTION_LANGUAGE        = "exo:transcriptionLanguage";

  public static final String EXO_TRANSCRIPTION_DURATION        = "exo:transcriptionDuration";

  public static final String EXO_TRANSCRIPTION_UPDATED         = "exo:transcriptionUpdated";

  public static final String EXO_TRANSCRIPTION_SEGMENTS        = "exo:transcriptionSegments";

  /**
   * The mixin of a transcribed file whose speakers someone named (EXO-92123): a
   * mixin of its own, since the platform registers its node types only when they
   * do not exist yet, so a property added to an existing one would never reach
   * an instance that has it.
   */
  public static final String EXO_TRANSCRIPTION_SPEAKERS        = "exo:transcriptionSpeakers";

  /** The person each named speaker is, one {@code <speaker>=<identity id>} value per speaker. */
  public static final String EXO_TRANSCRIPTION_SPEAKER         = "exo:transcriptionSpeaker";

  /**
   * The mixin, and its one Binary property, holding the chapters of a
   * transcript as a JSON list (EXO-92122): a mixin of its own, since an
   * existing repository never takes a property added to a registered one.
   */
  public static final String EXO_TRANSCRIPTION_CHAPTERS        = "exo:transcriptionChapters";

  /**
   * The mixin of a transcribed file for whose speakers the platform proposed
   * people (EXO-92126), apart from the names people gave, which every reader
   * takes as confirmed.
   */
  public static final String EXO_TRANSCRIPTION_SPEAKER_SUGGESTIONS = "exo:transcriptionSpeakerSuggestions";

  /**
   * One proposal per speaker:
   * {@code <speaker>=<identity id>|strong|likely|auto|manual|<segment>,<segment>…|<premise speaker>=<premise identity id>}.
   */
  public static final String EXO_TRANSCRIPTION_SPEAKER_SUGGESTION  = "exo:transcriptionSpeakerSuggestion";

}
