<!--

  Copyright (C) 2025 eXo Platform SAS

  This program is free software: you can redistribute it and/or modify
  it under the terms of the GNU Affero General Public License as published by
  the Free Software Foundation, either version 3 of the License, or
  (at your option) any later version.

  This program is distributed in the hope that it will be useful,
  but WITHOUT ANY WARRANTY; without even the implied warranty of
  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
  GNU General Public License for more details.

  You should have received a copy of the GNU Affero General Public License
  along with this program.  If not, see <gnu.org/licenses>.

-->
<template>
  <v-tooltip
    :disabled="!keptInside"
    content-class="keptInsideDownloadTooltip"
    bottom>
    <template #activator="{on}">
      <div class="openInDesktopMenuAction" v-on="on">
        <document-action-item
          :icon="icon"
          :icon-extra-class="keptInside ? 'icon-disabled-color' : null"
          :label="$t('documents.label.openInDesktop')"
          :label-extra-class="keptInside ? 'text-disabled-color' : null"
          :disabled="keptInside"
          @click="openDialog" />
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
  },
  computed: {
    iconExtension() {
      return this.$documentsIconsExtension?.[0]?.get?.(this.file?.mimeType);
    },
    protocol() {
      return this.iconExtension.protocol;
    },
    icon() {
      return this.iconExtension.class;
    },
    // The desktop client reads the document through WebDAV, which a space keeping its documents inside refuses
    keptInside() {
      return !!this.file?.acl?.keptInsideSpace;
    },
  },
  methods: {
    openDialog() {
      this.$root.$emit('open-in-desktop-dialog', this.protocol, this.file.path);
    },
  },
};
</script>