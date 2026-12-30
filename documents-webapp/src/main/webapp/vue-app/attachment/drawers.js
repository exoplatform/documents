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

// The attachments drawer and what only it renders: SHARED/attachmentDrawers, which
// Attachment.vue requires at the first opening. The services stay in the attachment app.
import AttachmentsDrawer from './components/AttachmentsDrawer.vue';
import AttachmentsDriveExplorerDrawer from './components/attachments-drive-explorer/AttachmentsDriveExplorerDrawer.vue';
import AttachmentsSelectFromDrive from './components/attachments-drive-explorer/AttachmentsSelectFromDrive.vue';
import AttachmentsDriveExplorerFileItem from './components/attachments-drive-explorer/AttachmentsDriveExplorerFileItem.vue';
import AttachmentsFolderActionsMenu from './components/attachments-drive-explorer/AttachmentsFolderActionsMenu.vue';
import AttachmentsUploadedFiles from './components/attachments-upload-components/AttachmentsUploadedFiles.vue';
import AttachmentsUploadInput from './components/attachments-upload-components/AttachmentsUploadInput.vue';
import AttachmentCreateDocumentInput from './components/attachment-document-creator/AttachmentCreateDocumentInput.vue';
import AttachmentCreateDocumentDrawer from './components/attachment-document-creator/AttachmentCreateDocumentDrawer.vue';
// Documents components the drawers reuse, on pages without the Documents application
import FolderTreeViewDrawer from '../documents/components/body/views/FolderTreeViewDrawer.vue';
import TreeView from '../documents/components/body/views/TreeView.vue';
import DocumentsBreadcrumb from '../documents/components/body/views/DocumentsBreadcrumb.vue';
import DocumentItemCard from '../documents/components/body/views/DocumentItemCard.vue';
import DocumentsFileEditNameCell from '../documents/components/body/table/cells/DocumentsFileEditNameCell.vue';

const components = {
  'attachments-drawer': AttachmentsDrawer,
  'attachments-drive-explorer-drawer': AttachmentsDriveExplorerDrawer,
  'attachments-select-from-drive': AttachmentsSelectFromDrive,
  'attachments-drive-explorer-file-item': AttachmentsDriveExplorerFileItem,
  'attachments-folder-actions-menu': AttachmentsFolderActionsMenu,
  'attachments-uploaded-files': AttachmentsUploadedFiles,
  'attachments-upload-input': AttachmentsUploadInput,
  'attachment-create-document-input': AttachmentCreateDocumentInput,
  'attachment-create-document-drawer': AttachmentCreateDocumentDrawer,
  'folder-treeview-drawer': FolderTreeViewDrawer,
  'document-tree-view': TreeView,
  'documents-breadcrumb': DocumentsBreadcrumb,
  'documents-item-card': DocumentItemCard,
  'documents-file-edit-name-cell': DocumentsFileEditNameCell,
};

for (const key in components) {
  // The Documents application and the 'attachmentApp' component overrides register theirs first
  if (!Vue.options.components[key]) {
    Vue.component(key, components[key]);
  }
}
