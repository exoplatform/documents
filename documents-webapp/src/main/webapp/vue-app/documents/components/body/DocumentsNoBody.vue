<template>
  <div class="documents-body">
    <upload-overlay />
    <div class="ma-4 d-flex flex-column justify-center text-center text-color">
      <v-img
        :src="emptyDocs"
        class="mx-auto mb-4 overflow-visible"
        overflow="visible"
        :max-height="!isMobile ? 55 : 46"
        :max-width="!isMobile ? 61 : 51"
        contain
        eager>
        <v-icon :size="!isMobile ? 32 : 23" class="closeIcon white float-right">fas fa-times-circle</v-icon>
      </v-img>
      <div>
        <p v-if="!isMobile" class="text-light-color">
          <span v-sanitized-html="noContentLabel"></span>
        </p>
        <div v-if="isMobile" class="text-light-color">
          <p>
            {{ $t('documents.label.no-content').replace('{0}', '') }}
          </p>
          <p> <strong>{{ spaceDisplayName }}</strong></p>
        </div>

        <v-tooltip
          v-if="canAdd"
          :disabled="canAddToFolder"
          content-class="cannotAddToFolderTooltip"
          bottom>
          <template #activator="{ on, attrs }">
            <a
              v-bind="attrs"
              v-on="on"
              :class="!canAddToFolder && 'text-disabled-color'"
              class="text-decoration-underline"
              @click="canAddToFolder && openDrawer()">{{ $t('documents.label.addNewFile') }}</a>
          </template>
          <span>{{ $t('documents.tooltip.cannotAddToFolder') }}</span>
        </v-tooltip>
      </div>
    </div>
  </div>
</template>

<script>
export default {
  props: {
    isMobile: {
      type: Boolean,
      default: false
    },
    query: {
      type: String,
      default: null,
    },
    canAdd: {
      type: Boolean,
      default: false,
    },
    canAddToFolder: {
      type: Boolean,
      default: true,
    },
  },
  data: () => ({
    emptyDocs: '/documents-portlet/images/docs.png',
    spaceDisplayName: eXo.env.portal.spaceDisplayName,
  }),
  computed: {
    noContentLabel() {
      return this.$t && this.$t('documents.label.no-content', {
        '0': `<strong>${this.spaceDisplayName}</strong>`,
      });
    },
  },
  methods: {
    openDrawer() {
      this.$root.$emit('documents-open-attachments-drawer');
    },
  }
};
</script>