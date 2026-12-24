<template>
  <div class="attachments-drawer">
    <exo-drawer
      ref="attachmentsAppDrawer"
      v-model="drawer"
      :confirm-close="newUploadedFilesInProgress"
      :confirm-close-labels="confirmAbortUploadLabels"
      class="attachmentsAppDrawer"
      right
      @closed="closeAttachmentsAppDrawer">
      <template slot="title">
        <div class="attachmentsDrawerHeader">
          <span>{{ $t('attachments.drawer.header') }}</span>
        </div>
      </template>
      <template slot="content">
        <div ref="drawerBody" class="attachmentsContent pt-5 pa-5">
          <div v-show="showSelectedAttachmentsFromOtherDriveInfo" class="alert alert-info attachmentsAlert">
            {{ $t('attachments.alert.sharing.attachedFrom') }}
            {{ selectedFromOtherDriveLabel }}
            <b v-show="fromAnotherSpacesAttachments">
              {{ fromAnotherSpacesAttachments }}
            </b>
            {{ $t('attachments.alert.sharing.availableFor') }} <b>{{ currentSpaceDisplayName }}</b> {{ $t('attachments.alert.sharing.members') }}
          </div>
          <!-- EMPTY: hero drop-zone + two secondary tiles. POPULATED: compact add bar. -->
          <div :class="hasUploadedFiles ? 'attachmentsAddBar' : 'attachmentsAddZone'">
            <attachments-upload-input
              :attachments="attachments"
              :has-attachments="hasUploadedFiles"
              :max-files-count="maxFilesCount"
              :max-files-size="maxFileSize"
              :current-drive="currentDrive"
              :path-destination-folder="pathDestinationFolder"
              :can-add="destinationCanAdd" />
            <attachments-select-from-drive
              v-if="(entityId && entityType) || !attachToEntity"
              :has-attachments="hasUploadedFiles" />
            <attachment-create-document-input
              v-if="(!entityType && !entityId) || !attachToEntity && displayCreateDocumentInput"
              :has-attachments="hasUploadedFiles"
              :can-add="destinationCanAdd" />
          </div>
          <attachments-uploaded-files
            :attachments="attachments"
            :new-uploaded-files="newUploadedFiles"
            :schema-folder="schemaFolder"
            :max-files-count="maxFilesCount"
            :current-space="currentSpace"
            :current-drive="currentDrive"
            :default-folder="defaultFolder"
            :display-uploaded-files="displayUploadedFiles"
            :entity-id="entityId"
            :entity-type="entityType"
            @keep-both="uploadManually($event, 'keep')"
            @create-version="uploadManually($event, 'createVersion')" />
          <!-- Self-contained level-1 full-drawer drag-over overlay. -->
          <div
            v-if="dragging"
            class="attachmentsDropOverlay d-flex flex-column align-center justify-center text-center">
            <v-icon size="60" color="primary">fa-file-upload</v-icon>
            <span class="mt-3 font-weight-bold">{{ $t('attachments.drawer.dropOverlay') }}</span>
          </div>
        </div>
        <attachments-drive-explorer-drawer
          ref="attachmentsDriveExplorerDrawer"
          :entity-id="entityId"
          :entity-type="entityType"
          :default-drive="defaultDrive"
          :extension-refs="$refs"
          :default-folder="defaultFolder"
          :space-id="spaceId"
          :create-entity-type-folder="createEntityTypeFolder"
          :attached-files="attachments" />
        <attachment-create-document-drawer
          ref="attachmentCreateDocumentDrawer"
          :attachments="attachments"
          :current-drive="currentDrive"
          :path-destination-folder="pathDestinationFolder"
          :max-files-count="maxFilesCount" />
        <div
          v-for="action in attachmentsComposerActions"
          :key="action.key"
          :class="`${action.appClass}Action`">
          <component
            :is="action.component.name"
            v-if="action.component"
            :ref="action.key"
            v-dynamic-events="action.component.events"
            v-bind="action.component.props ? action.component.props : {}" />
        </div>
      </template>
      <template slot="footer">
        <div class="d-flex">
          <v-spacer />
          <v-btn
            class="attachments-drawer-cancel btn me-3"
            @click="closeDrawer">
            {{ $t('attachments.drawer.cancel') }}
          </v-btn>
          <v-btn
            class="attachments-drawer-done btn btn-primary"
            @click="closeDrawer">
            {{ $t('attachments.drawer.done') }}
          </v-btn>
        </div>
      </template>
    </exo-drawer>
  </div>
</template>

<script>
import {getAttachmentsComposerExtensions} from '../../../js/extension';

export default {
  props: {
    spaceId: {
      type: String,
      default: ''
    },
    maxFilesCount: {
      type: Number,
      required: false,
      default: parseInt(`${eXo.env.portal.maxToUpload}`)
    },
    maxFileSize: {
      type: Number,
      required: false,
      default: parseInt(`${eXo.env.portal.maxFileSize}`)
    },
    showAttachmentsBackdrop: {
      type: Boolean,
      default: true
    },
    entityId: {
      type: String,
      default: ''
    },
    entityType: {
      type: String,
      default: ''
    },
    sourceApp: {
      type: String,
      default: ''
    },
    defaultDrive: {
      type: Object,
      default: () => null
    },
    defaultFolder: {
      type: String,
      default: ''
    },
    attachments: {
      type: Array,
      default: () => []
    },
    files: {
      type: Array,
      default: () => []
    },
    entityHasAttachments: {
      type: Boolean,
      default: false
    },
    attachToEntity: {
      type: Boolean,
      default: true
    },
    currentSpace: {
      type: {},
      default: () => null
    },
    displayUploadedFiles: {
      type: Boolean,
      default: false
    },
    createEntityTypeFolder: {
      type: Boolean,
      default: true
    },
    displayCreateDocumentInput: {
      type: Boolean,
      default: true
    }
  },
  data() {
    return {
      showDestinationFolder: false,
      message: '',
      uploadingCount: 0,
      maxProgress: 100,
      maxUploadInProgressCount: 2,
      uploadingFilesQueue: [],
      attachRefusedAt: 0,
      // social's Notifications opens an alert after 500 ms and shows it for 10 s
      ALERT_DISPLAY_TIME: 10500,
      MESSAGES_DISPLAY_TIME: 5000,
      pathDestinationFolder: '',
      showDestinationPath: false,
      schemaFolder: [],
      cloudDriveConnecting: false,
      connectedDrive: {},
      isActivityStream: true,
      drivesInProgress: {},
      attachmentInfo: false,
      defaultDestinationFolderPath: '',
      defaultSchemaFolder: [],
      workspace: 'collaboration',
      dragAndDropEventListenerInitialized: false,
      currentDrive: {},
      uploadedFiles: [],
      attachmentsChanged: false,
      newUploadedFiles: [],
      creationType: '',
      saveMode: 'keep',
      drawer: false,
      dragging: false,
      dragLeaveTimer: null,
      dragEl: null,
      // Whether the user may add to the destination folder (D-37); unknown allows, the server still refuses
      destinationCanAdd: true,
      destinationCheckId: 0,
    };
  },
  computed: {
    renderedAttachments() {
      // De-dupe by (id || uploadId) so the drawer's notion of "populated"
      // matches exactly the list rendered by attachments-uploaded-files.
      const seen = new Set();
      const files = [];
      (this.newUploadedFiles || []).forEach(file => {
        const key = file && (file.id || file.uploadId);
        if (key == null) {
          files.push(file);
        } else if (!seen.has(key)) {
          seen.add(key);
          files.push(file);
        }
      });
      return files;
    },
    hasUploadedFiles() {
      return this.renderedAttachments.length > 0;
    },
    uploadFinished() {
      return this.attachments.length > 0 && (this.attachments.every(file => !file.uploadId) || this.attachments.every(file => file.waitAction));
    },
    entityHasNewAttachments() {
      return this.uploadedFiles.length > 0;
    },
    newUploadedFilesAdded() {
      return this.newUploadedFiles && this.newUploadedFiles.some(file => file.uploadId);
    },
    uploadfilesFinished() {
      return this.attachments.length > 0 && !(this.attachments.some(file => file.waitAction) || this.newUploadedFilesInProgress) 
              || this.attachments.length === 0;
    },
    attachmentsCount(){
      return this.attachments.length;
    },
    filesUploadedSuccessLabel() {
      return this.entityType && this.entityId && this.$t('attachments.upload.success') || this.$t('documents.upload.success');
    },
    newUploadedFilesInProgress() {
      return this.newUploadedFiles && this.newUploadedFiles.some(file => file.uploadProgress < 100);
    },
    // The folder the uploads and the new documents land in: the drive and its drive-relative path
    destinationKey() {
      return `${this.currentDrive && this.currentDrive.name || ''}|${this.destinationPath()}`;
    },
    confirmAbortUploadLabels() {
      return {
        title: this.$t('attachment.cancel.upload'),
        message: this.$t('attachment.abort.upload'),
        ok: this.$t('attachments.yes'),
        cancel: this.$t('attachments.no'),
      };
    },
  },
  watch: {
    attachments: {
      deep: true,
      handler() {
        this.attachmentsChanged = true;
        this.displayMessageDestinationFolder = !this.attachments.some(val => val.uploadId != null && val.uploadId !== '');
        if (this.attachments.length === 0) {
          this.pathDestinationFolder = this.defaultDestinationFolderPath;
          this.schemaFolder = this.defaultSchemaFolder;
        }
      }
    },
    uploadFinished() {
      if (this.uploadFinished && this.uploadingCount === 0 && this.entityHasNewAttachments) {
        this.$root.$emit('entity-attachments-updated');
        document.dispatchEvent(new CustomEvent('entity-attachments-updated'));
        this.displaySuccessMessage();
        this.endLoading();
      }
    },
    attachmentsCount (){
      this.endLoading();
    },
    defaultDrive() {
      this.initDefaultDestinationFolderPath(this.defaultFolder);
    },
    // The default destination and the one the user picks both change the drive or the path
    destinationKey() {
      this.readDestinationCanAdd();
    },
  },
  created() {
    this.$root.$on('open-attachments-app-drawer', () => {
      this.attachmentsChanged = false;
      this.openAttachmentsAppDrawer();
    });
    this.$root.$on('attachments-default-folder-path-initialized', (defaultDestinationFolderPath, folderName) => {
      this.initDefaultDestinationFolderPath(defaultDestinationFolderPath, folderName);
    });
    this.$root.$on('remove-destination-for-file', (folderId) => {
      this.deleteDestinationPathForFile(folderId);
    });
    this.$root.$on('select-destination-path-for-all', (pathDestinationFolder, folderRelativePath, folderName, currentDrive) => {
      this.addDestinationFolderForAll(pathDestinationFolder, folderRelativePath, folderName, currentDrive);
    });
    this.$root.$on('link-new-added-attachments', () => {
      this.uploadAddedAttachments();
    });
    this.$root.$on('add-new-uploaded-file', file => {
      this.creationType = this.$t('attachments.uploaded.from.device');
      this.newUploadedFiles.push(file);
    });
    this.$root.$on('attachments-changed-from-drives', (selectedFromDrives, removedFilesFromDrive) => {
      this.manageFilesFromDrives(selectedFromDrives, removedFilesFromDrive);
    });

    this.$root.$on('add-destination-path-for-file', (movedFile, pathDestinationFolder, folder, currentDrive) => {
      this.moveFileToNewDestinationFile(movedFile, pathDestinationFolder, folder, currentDrive);
    });
    this.$root.$on('open-create-document-drawer', () => this.$refs.attachmentCreateDocumentDrawer.open());
    this.$root.$on('abort-uploading-new-file', this.abortUploadingNewFile);
    this.$root.$on('remove-attached-file', this.removeAttachedFile);
    this.$root.$on('start-loading-attachment-drawer', () => this.$refs.attachmentsAppDrawer.startLoading());
    this.$root.$on('end-loading-attachment-drawer', () => this.endLoading());
    this.$root.$on('add-new-created-document', (doc) =>{
      this.creationType = this.$t('attachments.added.by.platform');
      this.addNewCreatedDocument(doc);
      document.dispatchEvent(new CustomEvent('entity-attachments-updated'));
    });
    document.addEventListener('extension-AttachmentsComposer-attachments-composer-action-updated', () => this.attachmentsComposerActions = getAttachmentsComposerExtensions());
    this.attachmentsComposerActions = getAttachmentsComposerExtensions();
    this.$root.$on('continue-upload-to-destination-path', (file) => {
      this.uploadFileToDestinationPath(file);
      this.$root.$emit('entity-attachments-updated');
      document.dispatchEvent(new CustomEvent('entity-attachments-updated'));
    });
    document.addEventListener('end-loading-attachment-drawer', this.endLoading);
    document.addEventListener('start-loading-attachment-drawer', this.startLoading);
  },
  beforeDestroy() {
    this.detachDragListeners();
    window.clearTimeout(this.dragLeaveTimer);
  },
  methods: {
    attachDragListeners() {
      // Drag & drop is scoped to the drawer *body* (the actual dropped-files
      // target), NOT this component's $el: exo-drawer renders its panel in a
      // teleported DOM subtree that is not a descendant of `.attachments-drawer`,
      // so listeners on $el never fire when a file is dragged over the visible
      // drawer. We (re)bind on open, once the body is in the DOM, and unbind on
      // close/destroy. We drive the overlay off `dragover` + a short self-clearing
      // timer rather than a dragenter/dragleave counter: the counter approach
      // desyncs (dragenter bubbles from every child while the matching leave/drop
      // can land on a child or outside), leaving the overlay stuck on. `dragover`
      // fires continuously while a file is over the drawer, so re-arming a 150ms
      // timer on each tick hides the overlay ~150ms after the pointer leaves /
      // drops / the drag ends, and it can never get stuck when nothing is dragged.
      const el = this.$refs.drawerBody;
      if (!el || el === this.dragEl) {
        return;
      }
      this.detachDragListeners();
      el.addEventListener('dragenter', this.onDragEnter);
      el.addEventListener('dragover', this.onDragOver);
      el.addEventListener('drop', this.onDrop);
      el.addEventListener('dragend', this.stopDragging);
      this.dragEl = el;
    },
    detachDragListeners() {
      const el = this.dragEl;
      if (el) {
        el.removeEventListener('dragenter', this.onDragEnter);
        el.removeEventListener('dragover', this.onDragOver);
        el.removeEventListener('drop', this.onDrop);
        el.removeEventListener('dragend', this.stopDragging);
        this.dragEl = null;
      }
    },
    hasDraggedFiles(event) {
      return event && event.dataTransfer && Array.from(event.dataTransfer.types || []).includes('Files');
    },
    onDragEnter(event) {
      // preventDefault here (and on dragover) is what makes the drawer a valid
      // drop target; the actual show/hide is handled by onDragOver.
      if (this.hasDraggedFiles(event)) {
        event.preventDefault();
      }
    },
    onDragOver(event) {
      if (!this.hasDraggedFiles(event)) {
        return;
      }
      event.preventDefault();
      if (!this.destinationCanAdd) {
        // no drop overlay, and the browser refuses the drop
        event.dataTransfer.dropEffect = 'none';
        return;
      }
      event.dataTransfer.dropEffect = 'copy';
      this.dragging = true;
      window.clearTimeout(this.dragLeaveTimer);
      this.dragLeaveTimer = window.setTimeout(this.stopDragging, 150);
    },
    onDrop(event) {
      event.preventDefault();
      this.stopDragging();
      const files = event.dataTransfer && event.dataTransfer.files;
      if (files && files.length) {
        this.$root.$emit('handle-provided-files', files);
      }
    },
    stopDragging() {
      window.clearTimeout(this.dragLeaveTimer);
      this.dragLeaveTimer = null;
      this.dragging = false;
    },
    closeDrawer() {
      this.$refs.attachmentsAppDrawer.close();
    },
    startLoading() {
      this.$refs.attachmentsAppDrawer.startLoading();
    },
    endLoading() {
      if (this.uploadfilesFinished) {
        this.$refs.attachmentsAppDrawer.endLoading();
      }
    },
    handleProvidedFiles() {
      if (this.files && this.files.length>0){
        this.$root.$emit('handle-provided-files',this.files);
      }
    },
    openAttachmentsAppDrawer() {
      // Always start with the drag overlay hidden, so no stale state from a
      // previous session can leave it showing on open.
      this.stopDragging();
      document.addEventListener('paste', this.onPaste, false);
      this.$root.$on('open-select-from-drives', () => {
        this.creationType = this.$t('attachments.uploaded.from.cloud');
        this.openSelectFromDrivesDrawer();
      });
      this.$refs.attachmentsAppDrawer.open();
      // read again on each opening: the destination's rights may have changed since the last one
      this.readDestinationCanAdd();
      this.$root.$emit('attachments-app-drawer-opened');
      // Bind drag & drop once the drawer body is rendered in the DOM.
      this.$nextTick(() => this.attachDragListeners());
      window.setTimeout(() => this.attachDragListeners(), 400);
      window.setTimeout(() => this.handleProvidedFiles(), 400);
    },
    closeAttachmentsAppDrawer() {
      this.stopDragging();
      this.detachDragListeners();
      this.resetAttachmentsDrawer();
      this.$root.$emit('reset-attachments-upload-input');
      document.removeEventListener('paste', this.onPaste, false);
      this.$refs.attachmentsAppDrawer.close();
      document.dispatchEvent(new CustomEvent('attachments-app-drawer-closed'));
    },
    uploadAddedAttachments() {
      if (this.newUploadedFilesAdded) { //added new uploaded files
        this.$refs.attachmentsAppDrawer.startLoading();
        this.attachments.filter(file => file.uploadId && !file.waitAction).forEach(file => {
          this.queueUpload(file);
        });
      } else if (this.attachmentsChanged) { //updated from drives
        this.updateLinkedAttachmentsToEntity();
      }
    },
    queueUpload(file) {
      if (this.uploadingCount < this.maxUploadInProgressCount) {
        this.uploadFileToDestinationPath(file);
      } else {
        const index = this.uploadingFilesQueue.findIndex(f => f.uploadId === file.uploadId);
        if (index === -1) {
          this.uploadingFilesQueue.push(file);
        }
      }
    },
    processNextQueuedUpload: function () {
      if (this.uploadingFilesQueue.length > 0) {
        this.uploadFileToDestinationPath(this.uploadingFilesQueue.shift());
      }
    },
    uploadManually(file, mode) {
      this.saveMode = mode;
      file.waitAction = false;
      this.$root.$emit('attachment-continue-upload', file);
      file.actions = [];
    },
    uploadFileToDestinationPath: function (file) {
      if (file.uploadId && !file.waitAction) {
        this.uploadingCount++;
        this.$attachmentService.uploadAttachment(
          this.workspace,
          file.fileDrive.name,
          file.destinationFolder,
          eXo.env.portal.portalName,
          file.uploadId,
          encodeURIComponent(file.title),
          eXo.env.portal.language,
          this.saveMode,
          'save'
        ).then((uploadedFile) => {
          if (uploadedFile) {
            uploadedFile = this.$attachmentService.convertXmlToJson(uploadedFile);
            this.sendDocumentAnalytics(uploadedFile);
            this.addNewUploadedFileToAttachments(file, uploadedFile);
            if (this.entityType && this.entityId) {
              this.linkUploadedAttachmentToEntity(file);
            } else {
              file.uploadId = '';
              file.acl = uploadedFile.acl;
              this.uploadingCount--;
              document.dispatchEvent(new CustomEvent('attachment-added', {detail: {
                attachment: file,
                entityType: this.entityType,
                entityId: this.entityId,
              }}));
              this.processNextQueuedUpload();
            }
          }
          this.saveMode = 'keep';
          this.waitingActionUploads();
        }).catch(() => {
          this.uploadingCount--;
          this.processNextQueuedUpload();
          this.$emit('uploadingCountChanged', this.uploadingCount);
          const message = this.$t('attachments.upload.failed').replace('{0}', file.title);
          this.$root.$emit('alert-message', message, 'error');
        });
      }
    },
    waitingActionUploads() {
      const onlyWaiting = this.attachments.every(attachment => attachment.waitAction || attachment.uploadProgress === 100);
      if (onlyWaiting && !this.uploadFinished) {
        this.$root.$emit('entity-attachments-updated');
        document.dispatchEvent(new CustomEvent('entity-attachments-updated'));
        this.$root.$emit('refresh-uploaded-files-list');
        this.displaySuccessMessage();
      }
    },
    addDestinationFolderForAll(pathDestinationFolder, folderRelativePath, folder, currentDrive) {
      this.currentDrive = currentDrive;
      this.pathDestinationFolder = pathDestinationFolder;
      this.schemaFolder = folder.split('/');
      this.$root.$emit('add-destination-path-for-all', this.defaultDestinationFolderPath, folderRelativePath, currentDrive);
    },
    moveFileToNewDestinationFile(movedFile, pathDestinationFolder, folder, newDestinationPathDrive) {
      this.$attachmentService.moveAttachmentToNewPath(
        newDestinationPathDrive.name,
        pathDestinationFolder,
        movedFile.id,
        this.entityType,
        this.entityId).then((updatedMovedFile) => {
        this.$root.$emit('entity-attachments-updated');
        document.dispatchEvent(new CustomEvent('entity-attachments-updated'));

        const movedAttachmentIndex = this.newUploadedFiles.findIndex(file => file.id === movedFile.id);
        const movedAttachment = Object.assign({}, this.newUploadedFiles[movedAttachmentIndex]);
        movedAttachment.pathDestinationFolderForFile = folder;
        movedAttachment.fileDrive = newDestinationPathDrive;
        this.newUploadedFiles.splice(movedAttachmentIndex, 1, movedAttachment);

        const movedFileIndex = this.uploadedFiles.findIndex(file => file.id === movedFile.id);
        updatedMovedFile.drive = folder;
        updatedMovedFile.date = updatedMovedFile.created;
        this.uploadedFiles.splice(movedFileIndex, 1, updatedMovedFile);

      }).catch(e => this.showMoveRefusal(e));
    },
    // A move its space's settings refuse shows its rule's label: the file stays where it is
    showMoveRefusal(e) {
      if (e?.message === 'documents.space.keptInside.copyMoveShortcut') {
        this.$root.$emit('alert-message', this.$t(e.message), 'error');
      } else {
        console.error(e);
      }
    },
    deleteDestinationPathForFile(folderId) {
      this.$attachmentService.moveAttachmentToNewPath(
        this.currentDrive.name,
        this.pathDestinationFolder,
        folderId,
        this.entityType,
        this.entityId).then(() => {
        this.newUploadedFiles.filter(file => file.id === folderId).map(file => {
          file.pathDestinationFolderForFile = '';
          file.fileDrive = this.currentDrive;
        });
      }).catch(e => this.showMoveRefusal(e));
    },
    setCloudDriveProgress({progress}) {
      this.cloudDriveConnecting = progress ? true : false;
    },
    onPaste(event) {
      if (event.clipboardData && event.clipboardData.items) {
        const items = Array.from(event.clipboardData.items);
        const textItem = items.filter(item => ~item.type.indexOf('text'))[0] || null;
        const textItemType = textItem ? textItem.type : '';
        const imageItem = items.filter(item => ~item.type.indexOf('image'))[0] || null;
        if (imageItem) {
          const pastedFile = imageItem.getAsFile();
          this.getFilename(textItem, textItemType, name => {
            //needed to create a new file to be able to rename it.
            const myNewFile = new File([pastedFile], name, {type: pastedFile.type});
            this.$root.$emit('handle-pasted-files-from-clipboard',[myNewFile]);
          });
        }
      }
    },
    getFilename(textItem, textItemType, sendFileToServer) {
      let fileName;
      const thiss = this;
      if (textItem) {
        textItem.getAsString((htmlString) => {
          if (textItemType === 'text/plain') {
            fileName = decodeURI(htmlString).split('/').pop();
          } else if (textItemType === 'text/html') {
            const img = thiss.parseHTML(htmlString).querySelectorAll('img')[0];
            fileName = img.src.split('/').pop();
          }
          sendFileToServer(fileName);
        });
      } else {
        fileName = `image-${Date.now()}.png`;
        sendFileToServer(fileName);
      }
    },
    parseHTML(html) {
      const t = document.createElement('template');
      t.innerHTML = html;
      return t.content.cloneNode(true);
    },
    addCloudDrive(drive) {
      this.connectedDrive = drive;
    },
    changeCloudDriveProgress(drives) { // listen clouddrives 'updateDrivesInProgress' event
      this.drivesInProgress = drives; // update progress for connecting drive to display that drive is in connection
    },
    initDefaultDestinationFolderPath(defaultDestinationFolderPath, folderName) {
      this.defaultDestinationFolderPath = defaultDestinationFolderPath || '';
      if (folderName) {
        this.defaultSchemaFolder = [];
        const namesOfFolders = folderName.split('/');
        for (let i = 0; i < namesOfFolders.length; i++) {
          this.defaultSchemaFolder[i] = namesOfFolders[i];
        }
      }
      this.pathDestinationFolder = this.defaultDestinationFolderPath;
      this.schemaFolder = this.defaultSchemaFolder;
      this.currentDrive = this.defaultDrive;
    },
    resetAttachmentsDrawer() {
      this.abortUploadingFiles();
      this.newUploadedFiles = [];
      this.$refs.attachmentsAppDrawer.endLoading();

      //get the last 10 uploaded files to be sent within the custom event
      const lastUploadedFiles = this.uploadedFiles.sort((doc1, doc2) => doc2.date - doc1.date).slice(-10);
      document.dispatchEvent(new CustomEvent('attachments-upload-finished', {'detail': {'list': Object.values(lastUploadedFiles)}}));
      this.uploadedFiles = [];
      this.$root.$emit('hide-create-new-document-input');
      this.$root.$emit('attachments-app-drawer-closed');
    },
    linkUploadedAttachmentToEntity(file) {
      return this.$attachmentService.linkUploadedAttachmentToEntity(this.entityId, this.entityType, file.id).then((linkedAttachment) => {
        file.acl = linkedAttachment.acl;
        file.uploadId = '';
        this.uploadingCount--;
        document.dispatchEvent(new CustomEvent('attachment-added', {detail: {
          attachment: file,
          entityType: this.entityType,
          entityId: this.entityId,
        }}));
        this.processNextQueuedUpload();
      }).catch(e => {
        console.error(e);
        if (this.isAttachRefusal(e)) {
          this.attachRefusedAt = Date.now();
          // the uploaded document stays in its folder, not linked: it leaves the list its owner keeps and its row
          this.$root.$emit('remove-refused-uploaded-file', file);
          const row = this.newUploadedFiles.findIndex(f => f === file || (file.uploadId && f.uploadId === file.uploadId));
          if (row >= 0) {
            this.newUploadedFiles.splice(row, 1);
          }
          this.uploadingCount--;
          this.$emit('uploadingCountChanged', this.uploadingCount);
          this.processNextQueuedUpload();
        }
        this.$refs.attachmentsAppDrawer.endLoading();
        this.$root.$emit('alert-message', this.linkFailureLabel(e), 'error');
      });
    },
    // A link its space's settings refuse shows its rule's label, any other failure the generic one
    linkFailureLabel(e) {
      return this.isAttachRefusal(e) ? this.$t(e.message) : this.$t('attachments.link.failed');
    },
    isAttachRefusal(e) {
      return e?.message === 'documents.space.keptInside.attach';
    },
    updateLinkedAttachmentsToEntity() {
      const attachmentIds = this.attachments.filter(attachment => attachment.id).map(attachment => attachment.id);
      if (attachmentIds.length === 0) {
        return this.removeAllAttachmentsFromEntity(this.entityId, this.entityType);
      } else if (this.attachToEntity) {
        return this.$attachmentService.updateLinkedAttachmentsToEntity(this.entityId, this.entityType, attachmentIds)
          .then(() => {
            this.$root.$emit('entity-attachments-updated');
            document.dispatchEvent(new CustomEvent('entity-attachments-updated'));
            this.displaySuccessMessage();
          })
          .catch(e => {
            // a list its space's settings refuse is not stored at all: its label says why, the list left as it is
            console.error(e);
            if (this.isAttachRefusal(e)) {
              this.attachRefusedAt = Date.now();
            }
            this.$refs.attachmentsAppDrawer.endLoading();
            this.$root.$emit('alert-message', this.linkFailureLabel(e), 'error');
          });
      }
    },
    removeAllAttachmentsFromEntity(entityId, entityType) {
      return this.$attachmentService.removeAllAttachmentsFromEntity(entityId, entityType).then(() => {
        this.$root.$emit('entity-attachments-updated');
        document.dispatchEvent(new CustomEvent('entity-attachments-updated'));
        this.displaySuccessMessage();
      }).catch(e => {
        console.error(e);
        this.$refs.attachmentsAppDrawer.endLoading();
        this.$root.$emit('alert-message', this.$t('attachments.link.failed'), 'error');
      });
    },
    displaySuccessMessage() {
      // no success alert in the time a refusal's label is shown, which it would replace (an alert replaces the
      // one on screen): it is not shown, even when the user closed the label earlier
      if (Date.now() - this.attachRefusedAt < this.ALERT_DISPLAY_TIME) {
        return;
      }
      this.$root.$emit('alert-message', this.filesUploadedSuccessLabel, 'success');
    },
    openSelectFromDrivesDrawer() {
      this.$root.$emit('open-select-from-drives-drawer');
    },
    addNewUploadedFileToAttachments(file, uploadedFile) {
      file.drive = file.fileDrive.title;
      file.id = uploadedFile.UUID;
      uploadedFile.drive = file.fileDrive.title;
      uploadedFile.id = uploadedFile.UUID;
      uploadedFile.size = file.size;
      uploadedFile.previewBreadcrumb = JSON.parse(uploadedFile.previewBreadcrumb);
      uploadedFile.acl = JSON.parse(uploadedFile.acl);
      this.uploadedFiles.push(uploadedFile);
    },
    abortUploadingFiles() {
      if (this.newUploadedFilesInProgress) {
        this.$root.$emit('abort-attachments-new-upload', this.attachments.filter(attachment => !attachment.uploadId));
        this.newUploadedFiles.forEach(file => {
          if (file.uploadProgress < 100) {
            this.$uploadService.abortUpload(file.uploadId);
          } else {
            this.$uploadService.deleteUpload(file.uploadId);
          }
        });
      }
    },
    manageFilesFromDrives(selectedFromDrives, removedFilesFromDrive) {
      if (selectedFromDrives && selectedFromDrives.length || removedFilesFromDrive && removedFilesFromDrive.length) {
        this.attachmentsChanged = true;
        (selectedFromDrives || []).forEach(file => file.source = 'documents');
        this.newUploadedFiles.push(...selectedFromDrives);
        selectedFromDrives.forEach(file => document.dispatchEvent(new CustomEvent('attachment-added', {detail: {
          attachment: file,
          entityType: this.entityType,
          entityId: this.entityId,
        }})));
        this.uploadAddedAttachments();
      }
    },
    abortUploadingNewFile(file) {
      if (file && file.uploadId) {
        const fileIndex = this.newUploadedFiles.findIndex(f => f.uploadId === file.uploadId);
        this.newUploadedFiles.splice(fileIndex, 1);
      }
    },
    removeAttachedFile(file) {
      if (file && file.id) {
        const fileIndex = this.newUploadedFiles.findIndex(f => f.id === file.id);
        this.newUploadedFiles.splice(fileIndex, 1);
      }
    },
    addNewCreatedDocument(file) {
      if (file && file.id) {
        file.source = 'created';
        document.dispatchEvent(new CustomEvent('attachment-added', {detail: {
          attachment: file,
          entityType: this.entityType,
          entityId: this.entityId,
        }}));
        this.sendDocumentAnalytics(file);
        this.newUploadedFiles.push(file);
      }
    },
    sendDocumentAnalytics(file) {
      if (file && file.UUID || file.id) {
        const operationOrigin = this.sourceApp || this.entityType || eXo.env.portal.selectedNodeUri;
        const documentId = file.UUID || file.id;
        const fileExtension = file.title.split('.').pop();
        const fileAnalytics = {
          'module': 'Drive',
          'subModule': 'attachment-drawer',
          'parameters': {
            'documentId': documentId,
            'origin': operationOrigin.toLowerCase(),
            'documentSize': file.size,
            'documentName': file.title,
            'documentExtension': fileExtension,
            'creationType': this.creationType,
          },
          'userId': eXo.env.portal.userIdentityId,
          'spaceId': eXo.env.portal.spaceId,
          'userName': eXo.env.portal.userName,
          'operation': 'fileCreated',
          'timestamp': Date.now()
        };
        document.dispatchEvent(new CustomEvent('exo-statistic-message', {detail: fileAnalytics}));
      }
    },
    // The destination's path under the drive root ('' or '/' for the root)
    destinationPath() {
      let path = this.pathDestinationFolder;
      if (path && typeof path === 'object') {
        path = path.path;
      }
      return typeof path === 'string' ? path : '';
    },
    // Reads whether the user may add to the destination folder (D-37), from its breadcrumb, whose last item carries
    // accessList.canAdd. The upload creates a missing folder of the path in the existing folder above it
    // (ManageDocumentService#getNode in ecms), so for a folder that does not exist yet, the nearest existing one
    // above it decides. An owner this drawer cannot resolve, a failed request or an older server allows: the
    // server still refuses the add.
    readDestinationCanAdd() {
      const checkId = ++this.destinationCheckId;
      this.destinationCanAdd = true;
      const path = this.destinationPath();
      if (path.startsWith('DRIVE_ROOT_NODE')) {
        // stored above the space's Documents folder, which the breadcrumb does not reach
        return;
      }
      return this.getDestinationOwnerId()
        .then(ownerId => ownerId && this.readFolderCanAdd(ownerId, path.split('/').filter(name => name)))
        .then(canAdd => {
          if (checkId === this.destinationCheckId) {
            this.destinationCanAdd = canAdd !== false;
          }
        })
        .catch(() => {
          if (checkId === this.destinationCheckId) {
            this.destinationCanAdd = true;
          }
        });
    },
    // The breadcrumb of a folder that does not exist answers no item in a personal drive and an error in a space
    // drive (DocumentFileRest#getBreadcrumb, JCRDocumentFileStorage#getNodeByPath): its parent is read instead
    readFolderCanAdd(ownerId, folderNames) {
      return this.$documentFileService.getBreadCrumbs(null, ownerId, folderNames.join('/'))
        .then(crumbs => {
          const folder = crumbs && crumbs.length && crumbs[crumbs.length - 1];
          if (!folder) {
            throw new Error('Destination folder not found');
          }
          return folder.accessList && folder.accessList.canAdd;
        })
        .catch(() => (folderNames.length ? this.readFolderCanAdd(ownerId, folderNames.slice(0, -1)) : null));
    },
    // The identity owning the destination drive: the user for the personal drive, the space for a space drive
    // (its legacy name is .spaces.<group suffix>); null for another drive
    getDestinationOwnerId() {
      const driveName = this.currentDrive && this.currentDrive.name || '';
      if (driveName === 'Personal Documents') {
        return Promise.resolve(eXo.env.portal.userIdentityId);
      }
      if (driveName.startsWith('.spaces.')) {
        const groupSuffix = driveName.substring('.spaces.'.length);
        if (this.currentSpace && this.currentSpace.identityId && this.currentSpace.groupId === `/spaces/${groupSuffix}`) {
          return Promise.resolve(this.currentSpace.identityId);
        }
        return this.$spaceService.getSpaceByGroupSuffix(groupSuffix).then(space => space && space.identityId);
      }
      return Promise.resolve(null);
    },
    isDriveExplorerDrawerClosed() {
      return this.$refs.attachmentsDriveExplorerDrawer.isClosed();
    },
    closeAttachmentsDriveExplorerDrawer() {
      this.$refs.attachmentsDriveExplorerDrawer.closeAttachmentsDriveExplorerDrawer();
    }
  }
};
</script>