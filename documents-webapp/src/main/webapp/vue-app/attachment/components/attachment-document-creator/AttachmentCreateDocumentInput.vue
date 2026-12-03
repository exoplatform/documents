<template>
  <div class="attachmentsCreateDocument">
    <!-- Both states are plain buttons that open the level-2 "Add a document"
         drawer (relayed by AttachmentsDrawer to the nested drawer's open()).
         Empty state = a secondary tile; populated state = a compact button. -->
    <!-- Disabled with a tooltip where the destination folder refuses an add -->
    <v-tooltip
      :disabled="canAdd"
      content-class="cannotAddToFolderTooltip"
      bottom>
      <template #activator="{ on, attrs }">
        <div
          v-bind="attrs"
          v-on="on">
          <div
            v-if="!hasAttachments"
            :class="canAdd ? 'clickable' : 'not-allowed'"
            :aria-disabled="!canAdd ? 'true' : null"
            class="attachmentsSecondaryTile d-flex flex-column align-center justify-center"
            role="button"
            tabindex="0"
            :aria-label="$t('attachments.drawer.createDocument')"
            @click="openCreateDocumentDrawer()"
            @keyup.enter="openCreateDocumentDrawer()">
            <v-icon
              :color="canAdd ? 'primary' : null"
              :class="!canAdd && 'icon-disabled-color'"
              size="28">
              far fa-file-word
            </v-icon>
            <span :class="canAdd ? 'text-sub-title' : 'text-disabled-color'" class="mt-2 text-center">{{ $t('attachments.drawer.createDocument') }}</span>
          </div>
          <v-btn
            v-else
            :disabled="!canAdd"
            outlined
            class="attachmentsAddBarBtn"
            :aria-label="$t('attachments.drawer.createDocument')"
            @click="openCreateDocumentDrawer()">
            <v-icon size="18" class="me-1">far fa-file-word</v-icon>
            <span>{{ $t('attachments.new.document') }}</span>
          </v-btn>
        </div>
      </template>
      <span>{{ $t('documents.tooltip.cannotAddToFolder') }}</span>
    </v-tooltip>
  </div>
</template>

<script>
export default {
  props: {
    hasAttachments: {
      type: Boolean,
      default: false
    },
    // false where the destination folder refuses an add (D-37): the creation is disabled
    canAdd: {
      type: Boolean,
      default: true
    },
  },
  methods: {
    openCreateDocumentDrawer() {
      if (this.canAdd) {
        this.$root.$emit('open-create-document-drawer');
      }
    },
  }
};
</script>
