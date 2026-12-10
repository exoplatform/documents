/*
 * Copyright (C) 2025 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program; if not, write to the Free Software Foundation,
 */

<template>
  <document-action-item
    icon="fas fa-copy"
    :label="$t('documents.label.copy')"
    @click="copy" />
</template>
<script>
export default {
  props: {
    file: {
      type: Object,
      default: null,
    }
  },

  methods: {
    copy() {
      const copyContent = {
        id: this.file.id,
        path: this.file.path,
        // a document its space keeps inside is pasted only in a folder of that space
        keptInsideSpace: !!this.file.acl?.keptInsideSpace,
        spacePrettyName: this.file.acl?.spacePrettyName || null,
      };
      localStorage.setItem('documentCopiedItem', JSON.stringify(copyContent));
      this.$root.$emit('copied-element');
      this.$root.$emit('show-alert', {type: 'success',message: this.$t('documents.alert.success.label.copied')});
    }
  },
};
</script>