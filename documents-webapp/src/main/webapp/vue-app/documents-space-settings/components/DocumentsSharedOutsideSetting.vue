<!--

  Copyright (C) 2026 eXo Platform SAS.

  This program is free software; you can redistribute it and/or
  modify it under the terms of the GNU Affero General Public License
  as published by the Free Software Foundation; either version 3
  of the License, or (at your option) any later version.

  This program is distributed in the hope that it will be useful,
  but WITHOUT ANY WARRANTY; without even the implied warranty of
  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
  GNU General Public License for more details.

  You should have received a copy of the GNU General Public License
  along with this program; if not, see<http://www.gnu.org/licenses/>.

-->
<template>
  <v-list-item
    id="DocumentsSpaceSettingSharedOutside"
    class="pa-0">
    <v-list-item-content>
      <v-list-item-title class="py-1 text-wrap">
        {{ label }}
      </v-list-item-title>
    </v-list-item-content>
    <v-list-item-action>
      <v-btn
        id="DocumentsSpaceSettingSharedOutsideOpen"
        :aria-label="$t('documents.spaceSettings.sharedOutside.open')"
        :title="$t('documents.spaceSettings.sharedOutside.open')"
        icon
        @click="$refs.drawer.open()">
        <v-icon size="18">fa-eye</v-icon>
      </v-btn>
    </v-list-item-action>
    <documents-shared-outside-drawer
      ref="drawer"
      :space-id="spaceId"
      @size="size = $event" />
  </v-list-item>
</template>
<script>
export default {
  props: {
    spaceId: {
      type: [String, Number],
      default: null,
    },
  },
  data: () => ({
    // the count of documents shared outside the space, null until it is read
    size: null,
  }),
  computed: {
    label() {
      return this.size === null
        ? this.$t('documents.spaceSettings.sharedOutside.title')
        : this.$t('documents.spaceSettings.sharedOutside', {0: this.size});
    },
  },
  created() {
    // the smallest page: only the size of the list is read here
    this.$spaceDocumentsExposureService.getSharedOutsideDocuments(this.spaceId, 0, 1)
      .then(page => this.size = page?.size || 0)
      .catch(() => this.size = null);
  },
};
</script>
