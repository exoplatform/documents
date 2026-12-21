<template>
  <v-tooltip
    :disabled="!keptInside"
    content-class="keptInsideDownloadTooltip"
    bottom>
    <template #activator="{on}">
      <div class="downloadMenuAction" v-on="on">
        <document-action-item
          icon="fas fa-download"
          :icon-extra-class="keptInside ? 'icon-disabled-color' : null"
          :label="$t('documents.label.download')"
          :label-extra-class="keptInside ? 'text-disabled-color' : null"
          :is-mobile="isMobile"
          :disabled="keptInside"
          show-divider
          @click="download" />
      </div>
    </template>
    <span>{{ $t('documents.tooltip.keptInsideSpace.download') }}</span>
  </v-tooltip>
</template>
<script>
export default {
  props: {
    file: {
      type: Object,
      default: null,
    },
    isMobile: {
      type: Boolean,
      default: false
    },
    disabledExtension: {
      type: Boolean,
      default: false
    },
    isMultiSelection: {
      type: Boolean,
      default: false
    },
    selectedDocuments: {
      type: Array,
      default: null,
    },
  },
  computed: {
    spaceId() {
      return eXo.env.portal.spaceId;
    },
    // A document, a folder or a selection holding one, of a space that keeps its documents inside
    keptInside() {
      const files = this.isMultiSelection ? this.selectedDocuments || [] : [this.file];
      return files.some(file => file?.acl?.keptInsideSpace);
    },
  },
  methods: {
    download() {
      if (!this.isMultiSelection) {
        if (this.file?.folder) {
          this.$root.$emit('documents-folder-download', this.file);
          this.$root.$emit('close-file-action-menu');
          return;
        }
        const urlDownload = this.$documentsUtils.getDownloadUrl(this.file.id, this.file.lastModified, true);
        const fileName = this.file.name;
        const a = document.createElement('a');
        a.href = urlDownload;
        a.download = fileName.replace(/\[[0-9]*\]$/g, '');
        document.body.appendChild(a);
        a.click();
        a.remove();
        document.dispatchEvent(new CustomEvent('download-file', {
          detail: {
            'type': 'file',
            'id': this.file.id,
            'spaceId': this.spaceId,
          }
        }));
        if ( this.isMobile ) {
          this.$root.$emit('close-file-action-menu');
        }
      } else {
        this.$root.$emit('documents-bulk-download');
        this.$root.$emit('close-file-action-menu');
      }
    }
  },
};
</script>
