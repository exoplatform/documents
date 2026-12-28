/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, see<http://www.gnu.org/licenses/>.
 */

import DocumentsSpaceSettings from './components/DocumentsSpaceSettings.vue';
import DocumentsKeepInsideConfirmDialog from './components/DocumentsKeepInsideConfirmDialog.vue';
import DocumentsPublicLinksDrawer from './components/DocumentsPublicLinksDrawer.vue';
import DocumentsSharedOutsideSetting from './components/DocumentsSharedOutsideSetting.vue';
import DocumentsSharedOutsideDrawer from './components/DocumentsSharedOutsideDrawer.vue';
import DocumentsSharedOutsideRecipients from './components/DocumentsSharedOutsideRecipients.vue';

const components = {
  'documents-space-settings': DocumentsSpaceSettings,
  'documents-keep-inside-confirm-dialog': DocumentsKeepInsideConfirmDialog,
  'documents-public-links-drawer': DocumentsPublicLinksDrawer,
  'documents-shared-outside-setting': DocumentsSharedOutsideSetting,
  'documents-shared-outside-drawer': DocumentsSharedOutsideDrawer,
  'documents-shared-outside-recipients': DocumentsSharedOutsideRecipients,
};

for (const key in components) {
  Vue.component(key, components[key]);
}
