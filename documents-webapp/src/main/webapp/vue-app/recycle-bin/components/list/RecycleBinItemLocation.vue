<!--

 Copyright (C) 2026 eXo Platform SAS.

 This program is free software: you can redistribute it and/or modify
 it under the terms of the GNU Affero General Public License
 as published by the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 This program is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 GNU Affero General Public License for more details.

 You should have received a copy of the GNU Affero General Public License
 along with this program. If not, see <gnu.org/licenses>.

-->
<template>
  <td class="recycle-bin-item-location text-start" style="max-width: 0; border-bottom: none">
    <div
      v-if="location"
      :title="location.path"
      class="d-flex align-center">
      <span class="d-sr-only">{{ location.path }}</span>
      <v-avatar
        v-if="drive && drive.avatarUrl"
        :tile="drive.space"
        class="flex-shrink-0"
        size="24">
        <img
          :src="drive.avatarUrl"
          :class="drive.space && 'rounded'"
          class="object-fit-cover"
          alt="">
      </v-avatar>
      <v-icon
        class="flex-shrink-0 icon-default-color mx-2"
        size="10"
        aria-hidden="true">
        {{ chevron }}
      </v-icon>
      <template v-if="location.nested">
        <span class="flex-shrink-0" aria-hidden="true">...</span>
        <v-icon
          class="flex-shrink-0 icon-default-color mx-2"
          size="10"
          aria-hidden="true">
          {{ chevron }}
        </v-icon>
      </template>
      <span class="primary--text font-weight-bold text-truncate" aria-hidden="true">{{ location.folder }}</span>
    </div>
  </td>
</template>
<script>
// The original location cell of a line of the Recycle Bin: the drive, then the
// folder the item was deleted from.
export default {
  props: {
    item: {
      type: Object,
      required: true,
    },
    // The drive of the bin: {avatarUrl, space, rootLabel}
    drive: {
      type: Object,
      default: null,
    },
  },
  computed: {
    chevron() {
      return this.$vuetify.rtl && 'fa-chevron-left' || 'fa-chevron-right';
    },
    // The folder the item was deleted from: its name, whether folders stand
    // between the root of the drive and it, and its whole path from that root.
    location() {
      const path = this.item.originalLocation?.path;
      if (!path) {
        return null;
      }
      const root = this.drive?.rootLabel || '';
      const folders = path.split('/').filter(folder => folder);
      return {
        folder: folders.length && folders[folders.length - 1] || root,
        nested: folders.length > 1,
        path: [root, ...folders].filter(folder => folder).join(' > '),
      };
    },
  },
};
</script>
