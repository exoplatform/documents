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
  <exo-drawer
    id="DocumentsSharedOutsideDrawer"
    ref="drawer"
    :loading="loading"
    right>
    <template #title>
      {{ $t('documents.spaceSettings.sharedOutside.title') }}
    </template>
    <template #content>
      <template v-if="documents.length">
        <div class="d-flex px-4 pt-4 pb-1 text-subtitle">
          <span class="flex-grow-1">{{ $t('documents.spaceSettings.sharedOutside.column.document') }}</span>
          <span class="me-12">{{ $t('documents.spaceSettings.sharedOutside.column.sharedWith') }}</span>
        </div>
        <v-list dense>
          <v-list-item
            v-for="document in documents"
            :key="document.id"
            class="documents-shared-outside-item">
            <v-list-item-icon class="me-3">
              <v-icon
                :color="iconOf(document).color"
                size="22">
                {{ iconOf(document).class }}
              </v-icon>
            </v-list-item-icon>
            <v-list-item-content>
              <v-list-item-title :title="document.name">
                <span v-if="document.trashed">{{ document.name }}</span>
                <a
                  v-else
                  :href="documentUrl(document)"
                  target="_blank"
                  rel="noopener noreferrer"
                  class="text-color">
                  {{ document.name }}
                </a>
              </v-list-item-title>
            </v-list-item-content>
            <documents-shared-outside-recipients :recipients="document.recipients" />
            <v-list-item-action class="ms-2">
              <v-btn
                :aria-label="`${$t('documents.spaceSettings.sharedOutside.revoke')} ${document.name}`"
                :title="$t('documents.spaceSettings.sharedOutside.revoke')"
                :loading="revoking === document.id"
                :disabled="!!revoking"
                class="documents-shared-outside-revoke"
                icon
                @click="confirmRevoke(document)">
                <v-icon size="18">fa-user-slash</v-icon>
              </v-btn>
            </v-list-item-action>
          </v-list-item>
        </v-list>
      </template>
      <div
        v-else-if="failed"
        class="pa-5 text-subtitle">
        {{ $t(errorKey) }}
      </div>
      <div
        v-else-if="!loading && !size"
        id="DocumentsSharedOutsideEmpty"
        class="pa-5 text-subtitle">
        {{ $t('documents.spaceSettings.sharedOutside.empty') }}
      </div>
      <exo-confirm-dialog
        ref="revokeDialog"
        :title="$t('documents.spaceSettings.sharedOutside.revoke.confirm.title')"
        :message="revokeMessage"
        :ok-label="$t('documents.spaceSettings.sharedOutside.confirm.ok')"
        :cancel-label="$t('documents.spaceSettings.sharedOutside.confirm.cancel')"
        @ok="revoke(documentToRevoke)" />
    </template>
    <template v-if="hasMore" #footer>
      <div class="d-flex justify-center">
        <v-btn
          id="DocumentsSharedOutsideLoadMore"
          :loading="loading"
          :disabled="!!revoking"
          class="btn"
          @click="loadMore">
          {{ $t('documents.spaceSettings.sharedOutside.loadMore') }}
        </v-btn>
      </div>
    </template>
  </exo-drawer>
</template>
<script>
const PAGE_SIZE = 20;

export default {
  props: {
    spaceId: {
      type: [String, Number],
      default: null,
    },
  },
  data: () => ({
    documents: [],
    size: 0,
    loading: false,
    failed: false,
    // the label of what made the list fail
    errorKey: 'documents.spaceSettings.sharedOutside.error',
    // the document the confirmation names, and the one being revoked
    documentToRevoke: null,
    revoking: null,
  }),
  computed: {
    hasMore() {
      return this.documents.length < this.size;
    },
    // the confirmation renders its message as HTML: the name is escaped
    revokeMessage() {
      return this.$t('documents.spaceSettings.sharedOutside.revoke.confirm.message', {
        0: this.escape(this.documentToRevoke?.name || ''),
      });
    },
  },
  methods: {
    open() {
      this.documents = [];
      this.failed = false;
      this.$refs.drawer.open();
      return this.loadPage(0);
    },
    loadMore() {
      return this.loadPage(this.documents.length);
    },
    loadPage(offset) {
      this.loading = true;
      return this.$spaceDocumentsExposureService.getSharedOutsideDocuments(this.spaceId, offset, PAGE_SIZE)
        .then(page => {
          // a document already listed moved between two pages: listed once
          const listed = new Set(this.documents.map(document => document.id));
          this.documents.push(...(page?.documents || []).filter(document => !listed.has(document.id)));
          this.updateSize(page?.size || 0);
          this.failed = false;
        })
        .catch(error => {
          this.failed = true;
          // a list that is not found names no document: its own label is kept
          this.errorKey = error?.status === 404 ? 'documents.spaceSettings.sharedOutside.error'
            : this.errorLabelKey(error, 'documents.spaceSettings.sharedOutside.error');
          this.$root.$emit('alert-message', this.$t(this.errorKey), 'error');
        })
        .finally(() => this.loading = false);
    },
    confirmRevoke(document) {
      this.documentToRevoke = document;
      this.$refs.revokeDialog.open();
    },
    // called by the confirmation's OK alone
    revoke(document) {
      if (!document || this.revoking) {
        return;
      }
      this.revoking = document.id;
      return this.$spaceDocumentsExposureService.revokeOutsideShares(this.spaceId, document.id)
        .then(() => this.removeRow(document))
        .catch(error => {
          // no longer a document of the space: it is no row of the list either
          if (error?.status === 404) {
            this.removeRow(document);
          }
          this.$root.$emit('alert-message', this.$t(this.errorLabelKey(error, 'documents.spaceSettings.sharedOutside.revoke.error')), 'error');
        })
        .finally(() => this.revoking = null);
    },
    // a document leaves the list; when it was the last row loaded and others
    // remain, the next ones are loaded in its place
    removeRow(document) {
      this.documents = this.documents.filter(listed => listed.id !== document.id);
      this.updateSize(Math.max(this.size - 1, 0));
      return !this.documents.length && this.size ? this.loadPage(0) : null;
    },
    // the label of the code a refusal answers, when it has one
    errorLabelKey(error, fallback) {
      return error?.code && this.$te(error.code) ? error.code : fallback;
    },
    updateSize(size) {
      this.size = size;
      this.$emit('size', size);
    },
    documentUrl(document) {
      const parameter = document.fileType === 'folder' ? 'folderId' : 'documentPreviewId';
      return `${eXo.env.portal.context}/s/${this.spaceId}/documents?${parameter}=${document.id}`;
    },
    // the icon the Documents app gives a file of this type, or a folder
    iconOf(document) {
      const icons = this.$documentsIconsExtension?.[0];
      return (document?.fileType === 'folder' ? icons?.get('folder') : icons?.get(document?.fileType))
        || icons?.get('file')
        || {class: 'fas fa-file', color: '#476A9C'};
    },
    escape(text) {
      return text.replace(/[&<>"']/g, character => `&#${character.charCodeAt(0)};`);
    },
  },
};
</script>
