import AttachmentItem  from './components/attachments-upload-components/AttachmentItem.vue';
import Attachment from './components/Attachment.vue';
import AttachmentsListDrawer from './components/AttachmentsListDrawer.vue';
import ActivityAttachments from './components/activity/ActivityAttachments.vue';
import ActivityAttachment from './components/activity/ActivityAttachment.vue';
import ActivityComposerAttachments from './components/activity/ActivityComposerAttachments.vue';
import TaskAttachment from './components/task/TaskAttachment.vue';
import AnalyticsTableCellDocumentTitleValue from './components/analytics/AnalyticsTableCellDocumentTitleValue.vue';
import AnalyticsTableCellDocumentSizeValue from './components/analytics/AnalyticsTableCellDocumentSizeValue.vue';
import AnalyticsTableCellDocumentOriginValue from './components/analytics/AnalyticsTableCellDocumentOriginValue.vue';
import ContentAttachmentList from './components/content/ContentAttachmentList.vue';
import ContentAttachmentItem from './components/content/ContentAttachmentItem.vue';
import NotesAttachment from './components/notes/NotesAttachment.vue';
import NotesAttachmentCarousel from './components/notes/NotesAttachmentCarousel.vue';
import NotesAttachmentItem from './components/notes/NotesAttachmentItem.vue';
import NotesAttachmentButton from './components/notes/NotesAttachmentButton.vue';
import ActivityAttachmentIcon from './components/activity/ActivityAttachmentIcon.vue';

const components = {
  'attachment': Attachment,
  'attachment-item': AttachmentItem,
  'attachments-list-drawer': AttachmentsListDrawer,
  'activity-attachments': ActivityAttachments,
  'activity-attachment': ActivityAttachment,
  'activity-composer-attachments': ActivityComposerAttachments,
  'activity-attachment-icon': ActivityAttachmentIcon,
  'task-attachment': TaskAttachment,
  'analytics-table-cell-document-title-value': AnalyticsTableCellDocumentTitleValue,
  'analytics-table-cell-document-size-value': AnalyticsTableCellDocumentSizeValue,
  'analytics-table-cell-document-origin-value': AnalyticsTableCellDocumentOriginValue,
  'content-attachment-list': ContentAttachmentList,
  'content-attachment-item': ContentAttachmentItem,
  'notes-attachment': NotesAttachment,
  'notes-attachment-carousel': NotesAttachmentCarousel,
  'notes-attachment-item': NotesAttachmentItem,
  'notes-attachment-button': NotesAttachmentButton,
};

for (const key in components) {
  Vue.component(key, components[key]);
}

import * as attachmentService from '../../js/attachmentService.js';

if (!Vue.prototype.$attachmentService) {
  window.Object.defineProperty(Vue.prototype, '$attachmentService', {
    value: attachmentService,
  });
}

import * as documentFileService from '../../js/DocumentFileService.js';

if (!Vue.prototype.$documentFileService) {
  window.Object.defineProperty(Vue.prototype, '$documentFileService', {
    value: documentFileService,
  });
}

import * as transferRulesService from '../../js/transferRulesService.js';

if (!Vue.prototype.$transferRulesService) {
  window.Object.defineProperty(Vue.prototype, '$transferRulesService', {
    value: transferRulesService,
  });
}

// Required by the reused Documents-app leaf cards ($root.getImageUrl /
// $root.getDownloadUrl delegate to it to build thumbnail/download URLs).
import * as documentsUtils from '../../js/DocumentsUtils.js';

if (!Vue.prototype.$documentsUtils) {
  window.Object.defineProperty(Vue.prototype, '$documentsUtils', {
    value: documentsUtils,
  });
}
