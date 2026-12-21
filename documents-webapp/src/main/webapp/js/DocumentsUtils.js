/*
 * Copyright (C) 2024 eXo Platform SAS.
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

import { getDocumentById, getDocumentPathInDrive } from './DocumentFileService.js';

export function injectSortTooltip(tooltipName, markerClass) {
    const elements = document.getElementsByClassName(markerClass);
    elements?.forEach?.(element => {
        element.getElementsByTagName('i').item(0);
        element.title = tooltipName;
    });
}

export function getSize(size) {
    if (size === 0) {
        return {value: 0, unit: 'B'};
    }
    const m = size > 0 ? 1 : -1;
    const k = Math.floor((Math.log2(Math.abs(size)) / 10));
    let rank = `B`;
    if (k !== 0) {
        rank = `${'KMGT'[k - 1]}B`;
    }
    const count = (Math.abs(size) / Math.pow(1024, k)).toFixed(2);
    return {value: Math.round(count * m), unit: rank};
}


export function getThumbnailUrl(file, size, lastUpdated) {
    const formData = new FormData();
    formData.append('size', size);
    if (lastUpdated && lastUpdated > 0) {
        formData.append('lastModified', lastUpdated);
    }
    const params = new URLSearchParams(formData).toString();
    const fileId = file.sourceID || file.id;
    if (file?.readable) {
        return `${eXo.env.portal.context}/${eXo.env.portal.rest}/v1/documents/officeThumbnail/${fileId}?${params}`;
    }
    if (file?.mimeType?.includes('image/') || file?.mimetype?.includes('image/')) {
        return `${eXo.env.portal.context}/${eXo.env.portal.rest}/v1/documents/imageThumbnail/${fileId}?${params}`;
    }
    if (file?.mimeType?.includes('video/') || file?.mimetype?.includes('video/')) {
        return `${eXo.env.portal.context}/${eXo.env.portal.rest}/v1/documents/videoThumbnail/${fileId}?${params}`;
    }
    return null;
}


// download: a Download control's request, answered as an attachment and
// refused for a document of a space keeping its documents inside; without
// it, the URL is the reading path of the preview and the players
export function getDownloadUrl(id, lastUpdated, download) {
  const formData = new FormData();
  if (lastUpdated && lastUpdated > 0) {
    formData.append('lastModified', lastUpdated);
  }
  if (download) {
    formData.append('download', 'true');
  }
  const params = new URLSearchParams(formData).toString();
  return `/${eXo.env.portal.rest}/v1/documents/content/${id}?${params}`;
}

// Resolved with true when the document's space keeps its documents inside,
// read from the document itself, for a caller that holds no such flag (a
// search result). A failed read is false: the control stays enabled, and the
// server refuses every type it does not serve for reading (D-18).
export function isKeptInsideSpace(documentId) {
  return getDocumentById(documentId)
    .then(file => !!file?.acl?.keptInsideSpace)
    .catch(() => false);
}

export function getParentFolderUrl(file) {
  if (file && file.id) {
    let folderPath = window.location.pathname;
    const pathParts = file.path.split('/');
    const spaceIndex = pathParts.indexOf('spaces');
    if (spaceIndex !== -1) {
      if (pathParts[spaceIndex + 2] === 'Documents') {
        pathParts[spaceIndex + 2] = 'documents';
      }
      folderPath = pathParts.slice(spaceIndex + 1, pathParts.length - 1).join('/');
      folderPath = `${eXo.env.portal.context}/g/:spaces:${folderPath}`;
    } else if (pathParts.indexOf('Users') !== -1) {
      const parentIndex = pathParts.indexOf('Private');
      if (parentIndex !== -1) {
        folderPath = pathParts.slice(parentIndex, pathParts.length - 1).join('/');
        folderPath = folderPath === 'Private' ? getPersonalDriveUrl() : `${getPersonalDriveUrl()}/${folderPath}`;
      }
    }
    return folderPath;
  }
}

// A document reached through a folder shortcut keeps its source path, in another drive:
// resolve its path as reached from the given owner's drive, through that shortcut
export function getFileInDrive(file, ownerId) {
  if (!file?.id || !file.path || !ownerId || isInPageDrive(file.path, ownerId)) {
    return Promise.resolve(file);
  }
  return getDocumentPathInDrive(file.id, ownerId)
    .then(path => (path && path !== file.path ? {...file, path} : file))
    .catch(() => file);
}

export function getEditorUrlInDrive(file, mode, ownerId) {
  return getFileInDrive(file, ownerId).then(fileInDrive => getEditorUrl(fileInDrive, mode));
}

function isInPageDrive(path, ownerId) {
  if (`${ownerId}` !== `${eXo.env.portal.spaceIdentityId || eXo.env.portal.userIdentityId}`) {
    return false;
  }
  if (eXo.env.portal.spaceGroup) {
    return path.startsWith(`/Groups/spaces/${eXo.env.portal.spaceGroup}/`);
  }
  return new RegExp(`${getOwnDocumentsPattern()}/`).test(path);
}

// Whether a path is the user's own documents or lies under them: the Private folder of the user's home,
// which the users' tree places under folders whose names end in '___'
export function isInOwnDocuments(path) {
  return !!path && new RegExp(`${getOwnDocumentsPattern()}(?:/|$)`).test(path);
}

function getOwnDocumentsPattern() {
  const userName = eXo.env.portal.userName.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return `^/Users/(?:[^/]+___/)*${userName}/Private`;
}

export function getPersonalDriveUrl() {
  const pathname = window.location.pathname;
  const privateIndex = pathname.indexOf('/Private');
  if (privateIndex !== -1) {
    return pathname.substring(0, privateIndex);
  }
  if (!eXo.env.portal.spaceName && document.querySelector('.documents-application')) {
    return pathname;
  }
  return `${eXo.env.portal.context}/${eXo.env.portal.metaPortalName}/documents`;
}

// The location the editor goes back to: the folder the user browses, or the
// document's folder when the list is not a folder's (recent, search, filters).
// A document found under a folder shortcut carries its source path, in a drive
// the user may not reach: it goes back to the page instead
export function getEditorBackTo(file, inFolderView, ownerId) {
  const toParentFolder = !inFolderView && file?.path && isInPageDrive(file.path, ownerId);
  if (!toParentFolder) {
    return encodeURIComponent(window.location.pathname);
  }
  return encodeURIComponent(getParentFolderUrlInPage(file) || (eXo.env.portal.spaceGroup ? window.location.pathname : getParentFolderUrl(file)));
}

// The document's folder in the space's Documents page being browsed, or null
// when the page is not one or the document is not in that page's drive. The
// URL built from the path alone
// (/g/:spaces:<group>/documents/...) is another page of the space than its
// Documents application, which lists nothing: keep the page's own URL up to
// its `documents` segment, the first one after the space's group and pretty
// name, and append the folder under the drive root. The URL always ends with
// that folder segment, the drive root's included (a trailing `/`), so the page
// opens on the folder view: a query parameter does not survive the editor,
// which sanitizes `backTo` and writes `=` as `&#61;`
function getParentFolderUrlInPage(file) {
  const spaceGroup = eXo.env.portal.spaceGroup;
  const driveRoot = `/Groups/spaces/${spaceGroup}/Documents/`;
  if (!spaceGroup || !file?.path?.startsWith(driveRoot)) {
    return null;
  }
  const pageParts = window.location.pathname.split('/');
  const appIndex = getSpaceDocumentsSegmentIndex(pageParts);
  if (appIndex === -1) {
    return null;
  }
  const pageUrl = pageParts.slice(0, appIndex + 1).join('/');
  const folderPath = file.path.substring(driveRoot.length).split('/').slice(0, -1).join('/');
  return `${pageUrl}/${folderPath}`;
}

// The index of a space Documents page's `documents` segment: the first one
// after the space's group (`:spaces:<group>`) and its pretty name, so a space
// whose pretty name is `documents` still resolves to the application's segment
function getSpaceDocumentsSegmentIndex(pathParts) {
  const spaceIndex = pathParts.findIndex(part => part.startsWith(':spaces:'));
  return spaceIndex === -1 ? -1 : pathParts.findIndex((part, index) => index > spaceIndex + 1 && part.toLowerCase() === 'documents');
}

// Whether a space Documents page URL names a folder: a segment after the
// application's one, an empty one included (`…/documents/`, the drive root)
export function isSpaceFolderUrl(path) {
  const pathParts = (path || '').split('/');
  const appIndex = getSpaceDocumentsSegmentIndex(pathParts);
  return appIndex !== -1 && appIndex < pathParts.length - 1;
}

export function getEditorUrl(file, mode) {
  const fileId = file.sourceID? file.sourceID: file.id;
  let url = `${eXo.env.portal.context}/${eXo.env.portal.portalName}/oeditor?docId=${fileId}`;   
  if (mode) {
    url += `&mode=${mode}`;
  }
  if (eXo.env.portal.userName) {
    // An anonymous visitor (public site viewer) has no document location to go
    // back to, and the parent-folder URL would expose the space and the
    // document's folder path in the browser URL
    url += `&backTo=${encodeURIComponent(getParentFolderUrlInPage(file) || getParentFolderUrl(file))}`;
  }
  return url;
}

export function openLink(url, target = '_blank') {
  if (target === '_self') {
    window.location.href = url;
    return;
  }
  const link = document.createElement('a');
  link.href = url;
  link.target = target;
  link.style.display = 'none';
  document.body.appendChild(link);
  link.click();
  link.remove();
}

export function getViewType(appId) {
    return localStorage.getItem(`documents-stored-view-type-${appId}`) || 'listView';
}

export function setViewType(viewType, appId) {
    localStorage.setItem(`documents-stored-view-type-${appId}`, viewType);
}

