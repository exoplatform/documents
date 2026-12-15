/*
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

// Contributes the documents as a source of the page builder's Video application.
//
// The Video settings drawer requires, by name, every module whose name holds
// "ContentBlockVideoSourceExtension", then reads the 'content-block-video' /
// 'source' extensions. This one opens the shared Documents picker
// (SHARED/DocumentsFolderPickerApp) in its one-file mode and answers the path the
// chosen video is read from: the document content service, which serves it by
// byte ranges to those who may read the document.

const PICKER_APP_MODULE = 'SHARED/DocumentsFolderPickerApp';
const SELECTED_EVENT = 'documents-file-picker-selected';
const CANCELLED_EVENT = 'documents-file-picker-cancelled';

let registered = false;

/**
 * @param {string} id the id of a document
 * @returns {string} the path its content is read from
 */
export function getContentUrl(id) {
  return `${eXo.env.portal.context}/${eXo.env.portal.rest}/v1/documents/content/${encodeURIComponent(id)}`;
}

/**
 * Opens the Documents picker for one file.
 *
 * @param {Object} options {types?}: the MIME types of the files offered, all of them when none is given
 * @returns {Promise<Object>} resolved with the {url, name} of the chosen file, with null when the choice is
 *          abandoned; rejected when the picker cannot be loaded
 */
export function pick(options) {
  return new Promise((resolve, reject) => {
    const end = (result) => {
      document.removeEventListener(SELECTED_EVENT, onSelected);
      document.removeEventListener(CANCELLED_EVENT, onCancelled);
      resolve(result);
    };
    const onSelected = event => {
      const file = event && event.detail;
      end(file && file.id ? {url: getContentUrl(file.id), name: file.name || null} : null);
    };
    const onCancelled = () => end(null);
    document.addEventListener(SELECTED_EVENT, onSelected);
    document.addEventListener(CANCELLED_EVENT, onCancelled);
    window.require([PICKER_APP_MODULE], app => app.open({
      mode: 'file',
      fileTypes: options && options.types || null,
    }), error => {
      document.removeEventListener(SELECTED_EVENT, onSelected);
      document.removeEventListener(CANCELLED_EVENT, onCancelled);
      reject(error);
    });
  });
}

/**
 * Entry point of the platform's extension discovery. Idempotent.
 *
 * @returns {void}
 */
export function init() {
  // The registry is this module's dependency (gatein-resources.xml), not a property of the page
  if (registered || typeof extensionRegistry === 'undefined') {
    return;
  }
  registered = true;
  extensionRegistry.registerExtension('content-block-video', 'source', {
    id: 'documents',
    rank: 10,
    pick,
  });
}

init();
