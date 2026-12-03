<template>
  <div class="attachmentsUploadBlock" :class="hasAttachments ? 'compact' : 'hero'">
    <!-- Disabled with a tooltip where the destination folder refuses an add -->
    <v-tooltip
      :disabled="canAdd"
      content-class="cannotAddToFolderTooltip"
      bottom>
      <template #activator="{ on, attrs }">
        <div
          v-bind="attrs"
          v-on="on">
          <!-- EMPTY state: dominant hero drop-zone, the whole card is clickable and
               keyboard-focusable (role=button / tabindex / Enter-Space open the picker). -->
          <div
            v-if="!hasAttachments"
            ref="uploadHero"
            :class="!canAdd && 'not-allowed'"
            :aria-disabled="!canAdd ? 'true' : null"
            class="attachmentsUploadHero d-flex flex-column align-center justify-center text-center"
            role="button"
            tabindex="0"
            :aria-label="$t('attachments.drawer.hero.title')"
            @click="uploadFile"
            @keydown.enter.prevent="uploadFile"
            @keydown.space.prevent="uploadFile">
            <v-icon
              :color="canAdd ? 'primary' : null"
              :class="!canAdd && 'icon-disabled-color'"
              size="48">
              fa-cloud-upload-alt
            </v-icon>
            <span :class="!canAdd && 'text-disabled-color'" class="attachmentsUploadHeroTitle font-weight-bold mt-4">{{ $t('attachments.drawer.hero.title') }}</span>
            <span class="text-sub-title mt-1">{{ $t('attachments.drawer.hero.paste') }}</span>
            <span class="text-sub-title">({{ $t('attachments.drawer.maxFileSize').replace('{0}', maxFileSize) }})</span>
          </div>
          <!-- POPULATED state: compact "add" button that keeps the list room. -->
          <v-btn
            v-else
            :disabled="!canAdd"
            outlined
            class="attachmentsAddBarBtn"
            :aria-label="$t('attachments.upload')"
            @click="uploadFile">
            <v-icon size="18" class="me-1">fa-cloud-upload-alt</v-icon>
            <span>{{ $t('attachments.upload') }}</span>
          </v-btn>
        </div>
      </template>
      <span>{{ $t('documents.tooltip.cannotAddToFolder') }}</span>
    </v-tooltip>
    <div class="fileHidden d-none">
      <input
        ref="uploadInput"
        class="file"
        name="file"
        type="file"
        multiple="multiple"
        style="display:none"
        @change="handleFileUpload($refs.uploadInput.files)">
    </div>
  </div>
</template>

<script>

export default {
  props: {
    attachments: {
      type: Array,
      default: () => []
    },
    hasAttachments: {
      type: Boolean,
      default: false
    },
    maxFilesCount: {
      type: Number,
      default: parseInt(`${eXo.env.portal.maxToUpload}`)
    },
    maxFileSize: {
      type: Number,
      default: parseInt(`${eXo.env.portal.maxFileSize}`)
    },
    currentDrive: {
      type: Object,
      default: () => null
    },
    pathDestinationFolder: {
      type: Object,
      default: () => null
    },
    // false where the destination folder refuses an add (D-37): the upload is disabled
    canAdd: {
      type: Boolean,
      default: true
    },
  },
  data() {
    return {
      MESSAGES_DISPLAY_TIME: 5000,
      BYTES_IN_MB: 1048576,
      maxUploadInProgressCount: 2,
      uploadingFilesQueue: [],
      uploadingCount: 0,
      maxProgress: 100,
      newUploadedFiles: [],
      abortUploading: false,
      uploadedFilesCount: 0,
      pendingExistenceChecks: 0,
      resetCount: 0,
    };
  },
  computed: {
    maxFileCountErrorLabel: function () {
      return this.$t('attachments.drawer.maxFileCount.error').replace('{0}', `<b> ${this.maxFilesCount} </b>`);
    },
    maxFileSizeErrorLabel: function () {
      return this.$t('attachments.drawer.maxFileSize.error').replace('{0}', `<b> ${this.maxFileSize} </b>`);
    },
    isNewUploadedFilesEmpty() {
      return this.newUploadedFiles && this.newUploadedFiles.length === 0;
    },
    uploadFinished() {
      return !this.isNewUploadedFilesEmpty && this.newUploadedFiles.every(file => file.uploadProgress && file.uploadProgress === 100);
    },
  },
  watch: {
    uploadFinished() {
      if (this.uploadFinished && this.uploadingCount === 0) {
        this.$root.$emit('link-new-added-attachments');
        this.uploadedFilesCount += this.newUploadedFiles.length;
        this.newUploadedFiles = [];
      }
    }
  },
  created() {
    // Drag & drop is now handled by the parent drawer (scoped to the drawer
    // element and cleaned up on destroy), which forwards dropped files here via
    // the existing 'handle-provided-files' event.
    this.$root.$on('handle-pasted-files-from-clipboard', this.handleFileUpload);
    this.$root.$on('reset-attachments-upload-input', () => this.resetUploadInput());
    this.$root.$on('abort-attachments-new-upload', () => this.abortUploadingNewAttachments());
    this.$root.$on('abort-uploading-new-file', this.abortUploadingNewFile);
    this.$root.$on('handle-provided-files', files => this.handleFileUpload(files));
    this.$root.$on('retry-upload-file', this.retryUpload);
    this.$root.$on('attachment-continue-upload', (file) => {
      this.sendFileToServer(file, true);
    });
  },
  beforeDestroy() {
    this.$root.$off('handle-pasted-files-from-clipboard', this.handleFileUpload);
    this.$root.$off('reset-attachments-upload-input', this.resetUploadInput);
    this.$root.$off('abort-attachments-new-upload', this.abortUploadingNewAttachments);
    this.$root.$off('abort-uploading-new-file', this.abortUploadingNewFile);
    this.$root.$off('handle-provided-files', this.handleFileUpload);
    this.$root.$off('retry-upload-file', this.retryUpload);
  },
  methods: {
    uploadFile: function () {
      if (!this.canAdd) {
        return;
      }
      // Cleared when the picker opens rather than after a pick, and never by
      // this code while a picked file is still held (in its existence check,
      // queued, waiting for a conflict choice, uploading, or kept for Retry):
      // a picked file is read only once its upload starts, and on iOS Safari a
      // picked photo may not stay readable once its input is cleared
      // (inferred, not reproduced on a device).
      if (!this.holdsPickedFiles()) {
        this.$refs.uploadInput.value = null;
      }
      this.$refs.uploadInput.click();
    },
    holdsPickedFiles() {
      return this.pendingExistenceChecks > 0
        || [...(this.attachments || []), ...this.newUploadedFiles, ...this.uploadingFilesQueue]
          .some(file => file?.originalFileObject);
    },
    handleFileUpload: function (files) {
      // Dropped, pasted and provided files come here too
      if (!this.canAdd) {
        document.dispatchEvent(new CustomEvent('alert-message', {detail: {
          alertType: 'warning',
          alertMessage: this.$t('documents.tooltip.cannotAddToFolder'),
        }}));
        return;
      }
      if (this.$refs.uploadInput){
        this.abortUploading = false;
        const newFilesArray = Array.from(files);

        newFilesArray.sort(function (file1, file2) {
          return file1.size - file2.size;
        });

        this.newUploadedFiles = [];
        const newAttachedFiles = [];
        newFilesArray.forEach(file => {
          const controller = new AbortController();
          const signal = controller.signal;
          newAttachedFiles.push({
            originalFileObject: file,
            fileDrive: this.currentDrive,
            title: file.name,
            size: file.size,
            mimetype: file.type,
            acl: file.acl,
            uploadId: this.getNewUploadId(),
            uploadProgress: 0,
            destinationFolder: file.destinationFolder? `${this.pathDestinationFolder}/${file.destinationFolder}` :this.pathDestinationFolder,
            pathDestinationFolderForFile: '',
            isPublic: true,
            source: 'device',
            uploadFailed: false,
            signal: signal
          });
        });

        const existingAttachedFiles = newAttachedFiles.filter(file => this.attachments.some(f => f.title === file.title && f.destinationFolder === file.destinationFolder));
        if (existingAttachedFiles.length > 0) {
          const existingFiles = existingAttachedFiles.length === 1 ? existingAttachedFiles.map(file => file.title) : existingAttachedFiles.length;
          let sameFileErrorMessage = existingAttachedFiles.length === 1 ? this.$t('attachments.drawer.sameFile.error') : this.$t('attachments.drawer.sameFiles.error');
          sameFileErrorMessage = sameFileErrorMessage.replace('{0}', `<b> ${existingFiles} </b>`);
          document.dispatchEvent(new CustomEvent('alert-message', {detail: {
            useHtml: true,
            alertType: 'error',
            alertMessage: sameFileErrorMessage,
          }}));
        }

        newAttachedFiles.filter(file => !this.attachments.some(f => f.title === file.title)).every((newFile, index) => {
          if (index === this.maxFilesCount || this.maxFilesCount === 0 || this.uploadedFilesCount >= this.maxFilesCount) {
            document.dispatchEvent(new CustomEvent('alert-message', {detail: {
              useHtml: true,
              alertType: 'error',
              alertMessage: this.maxFileCountErrorLabel,
            }}));
            return false;
          } else {
            this.queueUpload(newFile);
            return true;
          }
        });
      }
    },
    queueUpload: function (file) {
      const fileSizeInMb = file.size / this.BYTES_IN_MB;
      if (fileSizeInMb > this.maxFileSize) {
        document.dispatchEvent(new CustomEvent('alert-message', {detail: {
          useHtml: true,
          alertType: 'error',
          alertMessage: this.maxFileSizeErrorLabel
        }}));
        return;
      }
      this.pendingExistenceChecks++;
      // A file still in its existence check when the drawer resets is
      // neither listed nor uploaded once the check answers.
      const resetCount = this.resetCount;
      this.checkExistenceActions(file).finally(() => this.pendingExistenceChecks--).then(actions => {
        if (resetCount !== this.resetCount) {
          return;
        }
        if (actions.length > 0) {
          file.actions = actions;
          file.waitAction = true;
          this.$root.$emit('alert-message', this.$root.$t('attachments.upload.conflict.message'), 'warning');
          this.$root.$emit('start-loading-attachment-drawer');
        }
        this.$root.$emit('add-new-uploaded-file', file);
        this.newUploadedFiles.push(file);

        if (this.uploadingCount < this.maxUploadInProgressCount) {
          this.sendFileToServer(file);
        } else {
          this.uploadingFilesQueue.push(file);
        }
      });
    },
    checkExistenceActions(file) {
      const actions = [];
      const pathDestinationFolder = file.destinationFolder? file.destinationFolder :this.pathDestinationFolder;
      return this.$attachmentService.checkExistence(this.currentDrive.name, 'collaboration', pathDestinationFolder, file.title).then((data) => {
        const exist = data && data.firstChild;
        const versioned = exist && exist.firstChild;
        if (exist && exist.tagName === 'Existed') {
          actions.push('keepBoth');
        }
        if (versioned && (versioned.tagName === 'Versioned' || versioned.tagName === 'CanVersioning')) {
          actions.push('createVersion');
        }
        return actions;
      });
    },
    sendFileToServer(file, continueAction) {
      if (!file.aborted && !file.waitAction) {
        this.uploadingCount++;
        // A retry starts a new attempt: an earlier attempt's request or poll
        // settling late neither fails it nor completes it.
        const attempt = file.uploadAttempt = (file.uploadAttempt || 0) + 1;
        file.uploadPending = true;
        file.uploadAnswered = false;
        Promise.resolve().then(() => this.$uploadService.upload(file.originalFileObject, file.uploadId, file.signal))
          .then(uploadId => {
            if (!uploadId) {
              throw new Error('Upload request failed');
            }
            if (file.uploadAttempt === attempt) {
              file.uploadAnswered = true;
            }
          })
          .catch(() => file.uploadAttempt === attempt && this.handleUploadFailure(file))
          .finally(() => {
            if (file.uploadAttempt === attempt) {
              file.uploadPending = false;
            }
          });
        this.controlUpload(file, continueAction, attempt);
      } else {
        this.processNextQueuedUpload();
      }
    },
    controlUpload(file, continueAction, attempt) {
      if (file.aborted) {
        this.uploadingCount--;
        this.processNextQueuedUpload();
      } else if (file.uploadId) {
        window.setTimeout(() => {
          if (this.isAttemptOver(file, attempt)) {
            return;
          } else if (file.aborted) {
            this.controlUpload(file, continueAction, attempt);
            return;
          }
          const sentWhileUploadPending = file.uploadPending;
          const sentAfterUploadAnswered = file.uploadAnswered;
          this.$uploadService.getUploadProgress(file.uploadId)
            .then(percent => {
              if (this.abortUploading || this.isAttemptOver(file, attempt)) {
                return;
              } else if (file.aborted) {
                this.controlUpload(file, continueAction, attempt);
                return;
              }
              // A poll reads 100 once the body has arrived, before the server
              // has written and validated the file: only a poll sent after the
              // upload request answered completes the upload and files it.
              file.uploadProgress = file.inProcess && 100
                || (sentAfterUploadAnswered ? Number(percent) : Math.min(Number(percent), 99));
              if (!file.uploadProgress || file.uploadProgress < 100) {
                this.controlUpload(file, continueAction, attempt);
              } else {
                this.uploadingCount--;
                this.processNextQueuedUpload();
              }
              if (file.uploadProgress === 100 && !file.inProcess) {
                file.inProcess = true;
                delete file.originalFileObject;
                this.$root.$emit('continue-upload-to-destination-path', file);
                const index = this.newUploadedFiles.findIndex(f => f.id === file.id);
                this.newUploadedFiles.splice(index, 1);
              }
            })
            .catch((err) => {
              if (this.isAttemptOver(file, attempt)) {
                return;
              } else if (file.aborted) {
                this.controlUpload(file, continueAction, attempt);
              } else if (sentWhileUploadPending && err?.message !== 'Upload error') {
                // The server knows an upload only once its request reaches it,
                // and a poll sent before then finds none; a late start (a slow
                // network, a browser preparing the body) is the inferred cause
                // of the iPhone uploads that stayed at 0%.
                this.controlUpload(file, continueAction, attempt);
              } else {
                this.handleUploadFailure(file);
              }
            });
        }, 200);
      }
    },
    isAttemptOver(file, attempt) {
      return file.uploadAttempt !== attempt || file.failedAttempt === attempt;
    },
    processNextQueuedUpload: function () {
      if (this.uploadingFilesQueue.length > 0) {
        this.sendFileToServer(this.uploadingFilesQueue.shift());
      }
    },
    getNewUploadId: function () {
      const maxUploadId = 100000;
      return Math.floor(Math.random() * maxUploadId);
    },
    removeAttachedFile(file) {
      this.$root.$emit('remove-attachment-item', file);
    },
    handleUploadFailure(file) {
      if (file.uploadFailed || file.aborted) {
        return;
      }
      this.$root.$emit('alert-message', this.$t('attachments.link.failed'), 'error');
      this.markUploadFailed(file);
    },
    markUploadFailed(file) {
      // Keep the failed item in the list (with an inline error + Retry) instead
      // of silently removing it.
      this.$set(file, 'uploadFailed', true);
      file.failedAttempt = file.uploadAttempt;
      this.$set(file, 'uploadProgress', 0);
      if (this.uploadingCount > 0) {
        this.uploadingCount--;
      }
      const queueIndex = this.uploadingFilesQueue.findIndex(f => f.uploadId === file.uploadId);
      if (queueIndex !== -1) {
        this.uploadingFilesQueue.splice(queueIndex, 1);
      }
      this.processNextQueuedUpload();
    },
    retryUpload(file) {
      if (!file || !file.uploadFailed) {
        return;
      }
      this.$set(file, 'uploadFailed', false);
      this.$set(file, 'uploadProgress', 0);
      file.aborted = false;
      delete file.inProcess;
      const controller = new AbortController();
      file.signal = controller.signal;
      if (this.newUploadedFiles.findIndex(f => f.uploadId === file.uploadId) === -1) {
        this.newUploadedFiles.push(file);
      }
      if (this.uploadingCount < this.maxUploadInProgressCount) {
        this.sendFileToServer(file);
      } else {
        this.uploadingFilesQueue.push(file);
      }
    },
    resetUploadInput() {
      this.resetCount++;
      this.newUploadedFiles = [];
      this.uploadingCount = 0;
      this.uploadedFilesCount = 0;
    },
    abortUploadingNewAttachments() {
      // Ends the attempt of every file uploading or queued: a request or a
      // poll settling after the drawer closed, or after a later pick, neither
      // files nor fails that file.
      [...this.newUploadedFiles, ...this.uploadingFilesQueue]
        .forEach(file => file.uploadAttempt = (file.uploadAttempt || 0) + 1);
      this.uploadingFilesQueue = [];
      this.resetUploadInput();
      this.abortUploading = true;
    },
    abortUploadingNewFile(file) {
      if (file && file.uploadId) {
        const fileIndex = this.newUploadedFiles.findIndex(f => f.uploadId === file.uploadId);
        this.newUploadedFiles.splice(fileIndex, 1);
      }
      file.aborted = true;
      this.$uploadService.abortUpload(file.uploadId);
    }
  }
};
</script>
