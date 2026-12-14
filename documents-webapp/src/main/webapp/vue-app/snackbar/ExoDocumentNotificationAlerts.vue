<template>
  <v-snackbar
    :value="displayAlerts"
    color="transparent"
    elevation="0"
    app
    bottom
    left>
    <exo-document-notification-alert
      v-for="alert in alerts"
      :key="alert.message"
      :alert="alert"
      :is-mobile="isMobile"
      @dismissed="deleteAlert(alert)" />
  </v-snackbar>
</template>

<script>

export default {
  props: {
    isMobile: {
      type: Boolean,
      default: false
    },
  },
  data: () => ({
    alerts: [],
  }),
  computed: {
    displayAlerts() {
      return this.alerts && this.alerts.length;
    },
  },
  created() {
    this.$root.$on('document-notification-alert', alert => this.alerts.push(alert));
    this.$root.$on('confirm-document-deletion', (file) => {
      if (file && file.id) {
        const clickMessage = this.$t('documents.label.undoDelete');
        // A document deleted from the user's own drive goes to the user's
        // Recycle Bin, which the message points to, with the drive test and
        // the limits of a bulk delete (DocumentsMain). One deleted in a space
        // drive, on the space's pages or opened from the user's documents
        // (the folder tree's space drives, a drive card), goes to the space's
        // Recycle Bin: the message says so, but its second line sends to the
        // administrator, as not every member opens it.
        const ownDrive = !eXo.env.portal.spaceId && String(this.$root.ownerId) === String(eXo.env.portal.userIdentityId);
        const spaceDrive = !!(eXo.env.portal.spaceId || this.$root.spaceId);
        const message = this.$t((ownDrive || spaceDrive) && 'documents.label.sentToRecycleBin' || 'documents.label.deleteSuccess', {'0': file.folder ? this.$t('documents.label.folder') : this.$t('documents.label.file') });
        const administratorMessage = this.isMobile ? '' : this.$t(ownDrive && 'documents.label.restoreFromRecycleBin' || 'documents.label.contact.administrator');
        this.$root.$emit('document-notification-alert', {
          message,
          administratorMessage,
          type: 'success',
          click: () => this.undoDeleteDocument(file.id, file.folder),
          clickMessage,
        });
      }
      document.addEventListener('document-alert-notification-dismissed', this.handleDocumentDeletionDismissal);
    });
  },
  methods: {
    addAlert(alert) {
      const time = 5000;
      if (alert) {
        this.alerts.push(alert);
        window.setTimeout(() => this.deleteAlert(alert), time);
      }
    },
    deleteAlert(alert) {
      const index = this.alerts.indexOf(alert);
      this.alerts.splice(index, 1);
      this.$forceUpdate();
    },
    undoDeleteDocument(documentId, isFolder) {
      this.$root.$emit('undo-delete-document', documentId);
      return this.$documentFileService.undoDeleteDocument(documentId)
        .then(() => {
          this.deleteAlert(alert);
          this.addAlert({
            message: this.$t('documents.label.deleteCanceled', {'0': isFolder ? this.$t('documents.label.folder') : this.$t('documents.label.file') }),
            type: 'success',
          });
        });
    },
    handleDocumentDeletionDismissal() {
      setTimeout(() => {
        localStorage.removeItem('deletedDocument');
        document.removeEventListener('document-alert-notification-dismissed', this.handleDocumentDeletionDismissal);
      }, 2000);
    }
  },
};
</script>