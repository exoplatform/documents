<template>
  <v-app>
    <div
      :class="entityType && entityId && 'v-card__text pl-0'"
      class="attachments-application border-box-sizing transparent">
      <attachments-drawer
        v-if="drawersLoaded"
        ref="attachmentsAppDrawer"
        :attachments="attachments"
        :entity-has-attachments="entityHasAttachments"
        :entity-id="entityId"
        :entity-type="entityType"
        :space-id="spaceId"
        :default-drive="defaultDrive"
        :default-folder="defaultFolder"
        :current-space="currentSpace"
        :attach-to-entity="attachToEntity"
        :display-uploaded-files="displayUploadedFilesList"
        :source-app="sourceApp"
        :show-custom-drawer-overlay="showCustomDrawerOverlay"
        :display-create-document-input="displayCreateDocumentInput"
        :create-entity-type-folder="createEntityTypeFolder"
        :files="files" />
      <attachments-list-drawer
        ref="attachmentsListDrawer"
        :supported-documents="supportedDocuments"
        :attachments="attachments"
        :open-attachments-in-editor="openAttachmentsInEditor"
        :can-fill-attachments="canFillAttachments" />
    </div>
  </v-app>
</template>

<script>
const DRAWERS_MODULE = 'SHARED/attachmentDrawers';
// The drawer takes the files of an opening this long after it
const DRAWER_OPENING_DELAY = 400;

// RequireJS keeps a module it could not load until it is forgotten. It also calls the success
// callback of a failed request at the next success: resolve only, which a rejected promise ignores
function requireDrawers() {
  return new Promise((resolve, reject) => window.require([DRAWERS_MODULE], resolve, error => {
    window.require.undef(DRAWERS_MODULE);
    reject(error);
  }));
}

export default {
  data () {
    return {
      drawersLoaded: false,
      attachments: [],
      files: [],
      currentSpace: {},
      defaultDrive: null,
      defaultFolder: null,
      spaceId: null,
      entityType: null,
      entityId: null,
      sourceApp: null,
      drawerList: false,
      attachToEntity: true,
      supportedDocuments: null,
      openAttachmentsInEditor: true,
      displayUploadedFiles: false,
      createEntityTypeFolder: true,
      showCustomDrawerOverlay: false,
      displayCreateDocumentInput: true
    };
  },
  computed: {
    entityHasAttachments() {
      return this.attachments && this.attachments.length;
    },
    displayUploadedFilesList() {
      return this.displayUploadedFiles;
    }
  },
  created() {
    this.$root.$on('entity-attachments-updated', () => this.initEntityAttachmentsList());
    this.$root.$on('remove-attachment-item', attachment => {
      this.removeAttachedFile(attachment);
    });
    this.$root.$on('add-new-created-document', file => {
      this.attachments.push(file);
    });
    this.$root.$on('add-new-uploaded-file', file => {
      this.attachments.push(file);
    });
    this.$root.$on('attachments-changed-from-drives', (selectedFromDrives, removedFilesFromDrive) => {
      this.updateAttachmentsFromDrives(selectedFromDrives, removedFilesFromDrive);
    });
    this.$root.$on('add-destination-path-for-all', (defaultDestinationFolderPath, folderRelativePath, currentDrive) => {
      this.addDestinationFolderForAll(defaultDestinationFolderPath, folderRelativePath, currentDrive);
    });
    this.$root.$on('reset-attachment-list', () => {
      this.attachments = [];
    });
    // The openAttachmentsDrawer() of the module asks on the root, where the drawer may not be yet
    this.$root.$on('open-attachments-app-drawer', () => {
      if (!this.drawersReady) {
        this.withDrawers(this.openAttachmentsAppDrawer);
      }
    });
    document.addEventListener('open-attachments-app-drawer', (event) => {
      this.withDrawers(() => {
        this.drawerList = false;
        const driveRead = this.readConfiguration(event.detail);
        this.initAttachmentEnvironment();
        // The drawer takes the files soon after it opens: it opens once their drive is known
        return driveRead.then(this.openAttachmentsAppDrawer);
      });
    });
    document.addEventListener('open-attachments-list-drawer', (event) => {
      this.drawerList = true;
      this.readConfiguration(event.detail);
      this.initAttachmentEnvironment();
      this.openAttachmentsDrawerList();
    });
    document.addEventListener('documents-supported-document-types-updated', this.refreshSupportedDocumentExtensions);
    this.refreshSupportedDocumentExtensions();
    document.addEventListener('mark-attachment-as-viewed', this.markAttachmentAsViewed);
    document.addEventListener('create-video-thumbnail', this.createVideoThumbnail);
  },
  mounted() {
    this.$root.$applicationLoaded();
  },
  methods: {
    markAttachmentAsViewed(event) {
      const file = event.detail.file;
      const userName = eXo.env.portal.userName;
      if (file && !file.version) {
        return Vue.prototype.$attachmentService.markAttachmentAsViewed(file.id, userName).then(views => {
          document.dispatchEvent(new CustomEvent('document-views-updated', {detail: {file: file, views: views}}));
        });
      }
    },
    refreshSupportedDocumentExtensions () {
      this.supportedDocuments = extensionRegistry.loadExtensions('documents', 'supported-document-types');
    },
    openAttachmentsAppDrawer() {
      this.$root.$emit('open-attachments-app-drawer');
    },
    // Runs an opening once the drawers, downloaded at the first one, are mounted. The openings
    // run one after the drawer took the one before, whose files, drive and folder then stay
    // its own. An opening that waits before it opens the drawer returns a promise
    withDrawers(open) {
      if (!this.drawersPromise) {
        document.dispatchEvent(new CustomEvent('displayTopBarLoading'));
        this.drawersPromise = requireDrawers()
          .then(() => {
            this.drawersLoaded = true;
            return this.$nextTick().then(() => {
              this.drawersReady = true;
              return true;
            });
          }, error => {
            this.drawersPromise = null;
            this.showOpeningError(`Could not load ${DRAWERS_MODULE}`, error);
            return false;
          })
          .finally(() => document.dispatchEvent(new CustomEvent('hideTopBarLoading')));
      }
      const opening = Promise.all([this.drawersPromise, this.lastOpening])
        .then(([ready]) => {
          if (ready) {
            return Promise.resolve(open())
              .then(() => new Promise(resolve => window.setTimeout(resolve, DRAWER_OPENING_DELAY)));
          }
        })
        .catch(error => this.showOpeningError('Error while opening the attachments drawers', error))
        .then(() => {
          if (this.lastOpening === opening) {
            this.lastOpening = null;
          }
        });
      this.lastOpening = opening;
    },
    showOpeningError(message, error) {
      console.error(message, error);
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: 'error',
        alertMessage: this.$t('attachments.application.openError'),
      }}));
    },
    // Resolves once the drive of the space is read, or could not be: the opening goes on either way
    readConfiguration(config) {
      config = config || {};
      let driveRead = Promise.resolve();
      this.spaceId = this.getURLQueryParam('spaceId') || config.spaceId || eXo.env.portal.spaceId;
      this.defaultFolder = config.defaultFolder != null
        ? config.defaultFolder
        : (eXo.env.portal.spaceId && '/') || 'Public';
      if (this.spaceId) {
        driveRead = this.$spaceService.getSpaceById(this.spaceId)
          .then(space => {
            if (space) {
              this.currentSpace = space;
              const spaceGroupId = space.groupId.split('/spaces/')[1];
              this.defaultDrive = {
                name: `.spaces.${spaceGroupId}`,
                title: space.displayName,
                isSelected: true
              };
            }
          })
          .catch(error => console.error('Error while reading the drive of the space', error));
      } else {
        this.defaultDrive = config.defaultDrive || {
          isSelected: true,
          name: eXo.env.portal.spaceGroup && `.spaces.${eXo.env.portal.spaceGroup}` || 'Personal Documents',
          title: eXo.env.portal.spaceDisplayName || 'Personal Documents'
        };
      }
      this.sourceApp = config.sourceApp || null;
      this.files = config.files || null;
      this.attachments = config.attachments || [];
      if (typeof config.attachToEntity !== 'undefined') {
        this.attachToEntity = config.attachToEntity;
        this.attachments.forEach((attachment) => {
          if (attachment.acl) {
            attachment.acl.canDetach = true;
          }
        });
      }
      this.entityType = config.entityType;
      this.entityId = config.entityId;
      this.openAttachmentsInEditor = config.openAttachmentsInEditor || true;
      this.canFillAttachments = config.canFillAttachments;
      this.displayUploadedFiles = config.displayUploadedFiles;
      this.createEntityTypeFolder = config.createEntityTypeFolder;
      this.showCustomDrawerOverlay = config.showCustomDrawerOverlay;
      this.displayCreateDocumentInput = config.displayCreateDocumentInput;
      return driveRead;
    },
    startLoadingList() {
      if (this.drawerList && this.$refs.attachmentsListDrawer) {
        this.$refs.attachmentsListDrawer.startLoading();
      } else if (!this.drawerList && this.$refs.attachmentsAppDrawer) {
        this.$refs.attachmentsAppDrawer.startLoading();
      }
    },
    endLoadingList() {
      if (this.drawerList && this.$refs.attachmentsListDrawer) {
        this.$refs.attachmentsListDrawer.endLoading();
      } else if (!this.drawerList && this.$refs.attachmentsAppDrawer) {
        this.$refs.attachmentsAppDrawer.endLoading();
      }
    },
    initAttachmentEnvironment() {
      if (this.entityType && this.entityId && this.attachToEntity) {
        this.startLoadingList();
        this.initEntityAttachmentsList()
          .finally(() => this.endLoadingList());
      }
    },
    initEntityAttachmentsList() {
      if (this.entityType && this.entityId) {
        return this.$attachmentService.getEntityAttachments(this.entityType, this.entityId).then(attachments => {
          attachments.forEach(attachment => attachment.name = attachment.title);
          Object.assign(this.attachments, attachments);
        });
      }
    },
    openAttachmentsDrawerList() {
      this.$root.$emit('open-attachments-list-drawer');
    },
    removeAttachedFile: function (file) {
      if (!file.id) {
        const fileIndex = this.attachments.findIndex(attachedFile => attachedFile.uploadId === file.uploadId);
        this.attachments.splice(fileIndex, fileIndex >= 0 ? 1 : 0);
        if (file.uploadProgress !== this.maxProgress) {
          this.$root.$emit('abort-uploading-new-file', file);
        }
        if (this.attachments.length === 0) {
          this.$root.$emit('end-loading-attachment-drawer');
        }
      } else if (this.attachToEntity) {
        this.startLoadingList();
        this.$attachmentService.removeEntityAttachment(this.entityId, this.entityType, file.id)
          .then(() => {
            this.$root.$emit('remove-attached-file', file);
            const fileIndex = this.attachments.findIndex(attachedFile => attachedFile.id === file.id);
            this.attachments.splice(fileIndex, fileIndex >= 0 ? 1 : 0);
            this.$root.$emit('alert-message', this.$t('attachments.detach.success'), 'success');
            this.initEntityAttachmentsList();
            document.dispatchEvent(new CustomEvent('entity-attachments-updated'));
            document.dispatchEvent(new CustomEvent('attachment-removed', {detail: file}));
          })
          .catch(e => {
            console.error(e);
            const message = this.$t('attachments.delete.failed').replace('{0}', file.title);
            this.$root.$emit('alert-message', message, 'error');
          })
          .finally(() => this.endLoadingList());
      } else {
        document.dispatchEvent(new CustomEvent('attachment-removed', {detail: file}));
        this.$root.$emit('remove-attached-file', file);
        const fileIndex = this.attachments.findIndex(attachedFile => attachedFile.id === file.id);
        this.attachments.splice(fileIndex, fileIndex >= 0 ? 1 : 0);
      }
    },
    addDestinationFolderForAll(defaultDestinationFolderPath, folderRelativePath, currentDrive) {
      this.attachments.forEach(attachment => {
        if (attachment.id && (!attachment.destinationFolder || attachment.destinationFolder === defaultDestinationFolderPath)) {
          this.$attachmentService.moveAttachmentToNewPath(
            currentDrive.name,
            folderRelativePath,
            attachment.id,
            this.entityType,
            this.entityId
          ).then(() => {
            this.$root.$emit('entity-attachments-updated');
            document.dispatchEvent(new CustomEvent('entity-attachments-updated'));
          });
        }
      });
    },
    getURLQueryParam(paramName) {
      const urlParams = new URLSearchParams(window.location.search);
      if (urlParams.has(paramName)) {
        return urlParams.get(paramName);
      }
    },
    updateAttachmentsFromDrives(selectedFromDrives, removedFilesFromDrive) {
      if (selectedFromDrives.length) {
        this.attachments.push(...selectedFromDrives);
      }
      if (removedFilesFromDrive.length) {
        removedFilesFromDrive.forEach(attachment => {
          const attachmentIndex = this.attachments.findIndex(file => file.id === attachment.id);
          if (attachmentIndex !== -1) {
            this.attachments.splice(attachmentIndex, 1);
          }
        });
      }
    },
    createVideoThumbnail(event) {
      const file = event.detail;
      let video = document.getElementById('video');
      let canvas = document.getElementById('canvas');
      if (!video){
        video = document.createElement('video');
      } 
      if (!canvas){
        canvas = document.createElement('canvas');
      }
      video.src = `${eXo.env.portal.context}/${eXo.env.portal.rest}/v1/documents/content/${file.id}`;
      const context = canvas.getContext('2d');
      video.currentTime = 5;
      video.onseeked = function() {
        canvas.width = video.videoWidth;
        canvas.height = video.videoHeight;
        context.drawImage(video, 0, 0, canvas.width, canvas.height);
        const imageData = canvas.toDataURL('image/jpeg').split(',')[1];
        this.$attachmentService.createThumbnail('videoThumbnail',file.id, imageData).catch(() => {
          // a user who can't edit the video keeps its existing thumbnail
        });
      }.bind(this);
    }
  }
};
</script>