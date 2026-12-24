/**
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
package org.exoplatform.documents.plugin;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import org.exoplatform.container.PortalContainer;
import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.FolderNode;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.documents.service.ExternalDownloadService;
import org.exoplatform.documents.service.PublicDocumentAccessService;
import org.exoplatform.documents.utils.DocumentLinkReadersUtils;
import org.exoplatform.services.security.Identity;

import io.meeds.social.cms.model.ContentLinkExtension;
import io.meeds.social.cms.model.ContentLinkReaders;
import io.meeds.social.cms.model.ContentLinkSearchResult;
import io.meeds.social.cms.plugin.ContentLinkPlugin;
import io.meeds.social.cms.service.ContentLinkPluginService;

import jakarta.annotation.PostConstruct;
import lombok.SneakyThrows;

@Component
public class FolderContentLinkPlugin implements ContentLinkPlugin {

  public static final String                OBJECT_TYPE = FolderAclPlugin.OBJECT_TYPE;

  private static final String               TITLE_KEY   = "contentLink.folder";

  private static final String               ICON        = "far fa-folder";

  private static final String               COMMAND     = "folder";

  private static final ContentLinkExtension EXTENSION   = new ContentLinkExtension(OBJECT_TYPE,
                                                                                   TITLE_KEY,
                                                                                   ICON,
                                                                                   COMMAND,
                                                                                   false,
                                                                                   true);

  @Autowired
  private PortalContainer                   container;

  @Autowired
  private ExternalDownloadService           externalDownloadService;

  @Autowired
  private PublicDocumentAccessService       publicDocumentAccessService;

  @Autowired
  private DocumentFileService               documentFileService;

  @PostConstruct
  public void init() {
    container.getComponentInstanceOfType(ContentLinkPluginService.class).addPlugin(this);
  }

  @Override
  public ContentLinkExtension getExtension() {
    return EXTENSION;
  }

  @Override
  @SneakyThrows
  public List<ContentLinkSearchResult> search(String keyword, Identity identity, Locale locale, int offset, int limit) {
    return Collections.emptyList();
  }

  @Override
  public ContentLinkReaders getReaders(String objectId, Locale locale) {
    ContentLinkReaders readers = DocumentLinkReadersUtils.getReaders(objectId, getContentTitle(objectId, locale), documentFileService, publicDocumentAccessService);
    return readers.address() == null || isDownloadable(objectId) ? readers
                                                                 : new ContentLinkReaders(readers.allUsers(), readers.groups(), readers.title(), null);
  }

  /** A folder's public link also needs who made it to still read the folder: its page opens without, and its download is refused */
  private boolean isDownloadable(String folderId) {
    try {
      externalDownloadService.checkDocumentDownload(folderId);
      return true;
    } catch (ObjectNotFoundException e) {
      return false;
    }
  }

  @Override
  public String getContentTitle(String objectId, Locale locale) {
    AbstractNode document = documentFileService.getDocumentById(objectId);
    return document instanceof FolderNode ? document.getName() : null;
  }

  @Override
  public boolean isId(String keyword) {
    return StringUtils.isNotBlank(keyword) && keyword.matches("^[0-9a-fA-F]{32}$");
  }

}
