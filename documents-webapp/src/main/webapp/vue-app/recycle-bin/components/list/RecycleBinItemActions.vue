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
  <td class="recycle-bin-item-actions text-center text-no-wrap" style="border-bottom: none">
    <v-btn
      v-if="item.canView"
      :title="$t('recycleBin.action.view')"
      :aria-label="$t('recycleBin.action.view.item', {0: item.name})"
      class="recycle-bin-item-view"
      icon
      small
      @click="$emit('view', item)">
      <v-icon size="18" class="icon-default-color">fa-eye</v-icon>
    </v-btn>
    <v-btn
      :title="$t('recycleBin.action.restore')"
      :aria-label="$t('recycleBin.action.restore.item', {0: item.name})"
      :disabled="busy"
      class="recycle-bin-item-restore"
      icon
      small
      @click="$emit('restore', item)">
      <v-icon size="16" class="icon-default-color">fa-redo</v-icon>
    </v-btn>
    <v-btn
      :title="$t('recycleBin.action.delete')"
      :aria-label="$t('recycleBin.action.delete.item', {0: item.name})"
      :disabled="busy"
      class="recycle-bin-item-delete"
      icon
      small
      @click="$emit('delete', item)">
      <v-icon size="16" class="error--text">fa-trash</v-icon>
    </v-btn>
  </td>
</template>
<script>
// The actions cell of a line of the Recycle Bin: view, restore, remove for good.
export default {
  props: {
    item: {
      type: Object,
      required: true,
    },
    busy: {
      type: Boolean,
      default: false,
    },
  },
};
</script>
