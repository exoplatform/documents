<!--
 Copyright (C) 2025 eXo Platform SAS.

 This program is free software: you can redistribute it and/or modify
 it under the terms of the GNU Affero General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 This program is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU Affero General Public License for more details.

 You should have received a copy of the GNU Affero General Public License
 along with this program. If not, see <http://www.gnu.org/licenses/>.
-->
<template>
  <div class="row no-gutters">
    <component
      :is="isMobile ? 'folder-treeview-drawer' : 'folder-tree-view'"
      :tree-view-expended="treeViewExpended"
      :is-mobile="isMobile"
      :folder-path="folderPath" />
    <v-card
      flat
      :class="!isMobile && treeViewExpended ? 'col-9':'col-12'">
      <documents-breadcrumb
        :is-mobile="isMobile"
        :tree-view-expended="treeViewExpended" />
      <upload-overlay />
      <div :class="treeViewExpended && 'ms-2'" class="d-flex mb-5 align-center">
        <v-menu v-model="sortMenu" offset-y>
          <template #activator="{ on, attrs }">
            <v-btn
              id="documentSort"
              small
              elevation="0"
              class="px-0"
              v-bind="attrs"
              v-on="on">
              <div class="text-header">{{ selectedSort.label }}</div>
            </v-btn>
          </template>
          <v-list class="pa-0">
            <v-list-item
              v-for="item in sortFields"
              :key="item.value"
              @click="setSortField(item)">
              <div>{{ item.label }}</div>
            </v-list-item>
          </v-list>
        </v-menu>
        <v-btn
          :aria-label="$t('documents.sort.tooltip')"
          icon
          @click="updatedSortDirection">
          <v-icon class="ms-1" size="16">{{ sortDirectionIcon }}</v-icon>
        </v-btn>
      </div>
      <div id="cardsView">
        <v-card
          :aria-label="$t('documents.cards.folders.label', {0: folderToDisplay.length})"
          :class="treeViewExpended && 'ms-2'"
          class="d-flex flex-wrap border-box-sizing"
          role="list"
          flat>
          <div
            v-for="folder in folderToDisplay"
            :key="folder.id"
            draggable="true"
            :data-fileId="folder.id"
            data-isFolder="true"
            :data-canEdit="canEditFile(folder)? 'true': 'false'"
            :data-canAdd="canAddToFile(folder)? 'true': 'false'"
            :data-kept-inside-space="folder.acl && folder.acl.keptInsideSpace ? folder.acl.spacePrettyName || '' : null"
            :data-space-name="folder.acl && folder.acl.spacePrettyName || ''"
            :data-in-own-documents="$documentsUtils.isInOwnDocuments(folder.path) ? 'true' : null"
            class="card-item flex-shrink-0 mb-3 me-3 pa-0"
            role="listitem">
            <documents-folder-card
              :folder="folder"
              :files="folderToDisplay"
              current-view="folder"
              :select-all-checked="selectAll"
              :selected-documents="selectedDocuments"
              @document-selected="handleDocumentSelection"
              @document-unselected="handleDocumentSelection" />
          </div>
        </v-card>
        <v-card
          :aria-label="$t('documents.cards.label', {0: filesCount})"
          :class="treeViewExpended && 'ms-2'"
          class="d-flex flex-wrap border-box-sizing"
          role="list"
          flat>
          <div
            v-for="(file, index) in filesToDisplay"
            :key="file.id"
            :data-fileId="file.id"
            data-isFolder="false"
            :data-canEdit="canEditFile(file)? 'true': 'false'"
            :data-canAdd="canAddToFile(file)? 'true': 'false'"
            :data-kept-inside-space="file.acl && file.acl.keptInsideSpace ? file.acl.spacePrettyName || '' : null"
            :data-space-name="file.acl && file.acl.spacePrettyName || ''"
            :data-in-own-documents="$documentsUtils.isInOwnDocuments(file.path) ? 'true' : null"
            draggable="true"
            class="card-item flex-shrink-0 mb-3 me-3 pa-0"
            role="listitem">
            <documents-item-card            
              :index="index"
              :count="filesCount"
              :key="file.id"
              :file="file"
              :files="files"
              current-view="folder"
              :select-all-checked="selectAll"
              :selected-documents="selectedDocuments"
              @document-selected="handleDocumentSelection"
              @document-unselected="handleDocumentSelection"
              height="175px"
              max-height="175px"
              width="215px"
              show-details />
          </div>
        </v-card>
      </div>
      <v-col
        v-if="hasMore"
        cols="12"
        class="px-3">
        <v-btn
          :loading="loading"
          class="loadMoreButton btn"
          block
          @click="$root.$emit('document-load-more')">
          {{ $t('documents.loadMore') }}
        </v-btn>
      </v-col>
    </v-card>
  </div>
</template>

<script>
export default {
  props: {
    files: {
      type: Array,
      default: null,
    },
    hasMore: {
      type: Boolean,
      default: false,
    },
    loading: {
      type: Boolean,
      default: false,
    },
    isMobile: {
      type: Boolean,
      default: false
    },
    folderPath: {
      type: String,
      default: null
    },
    selectedDocuments: {
      type: Array,
      default: () => []
    },
  },
  data: () => ({
    treeViewExpended: true,
    sortMenu: false,
    sortField: 'lastUpdated',
    ascending: false,
    selectAll: false
  }),
  computed: {
    filesToDisplay() {
      const files = this.files ? this.files.filter(item => !item.folder && !item.drive) : [];
      return files.map(file => {
        const decodedName = this.$root.safeDecodeURIComponent(file.name);
        return {
          id: file.id,
          name: decodedName,
          filename: decodedName,
          modifiedDate: file?.modifiedDate,
          createdDate: file?.createdDate,
          mimeType: file?.mimeType,
          sourceID: file?.sourceID,
          acl: file?.acl,
          image: this.$root.getImageUrl(file),
          downloadUrl: this.$root.getDownloadUrl(file),
          icon: this.$root.getFileIcon(file),
          editable: this.$root.isFileEditable(file),
          readable: this.$root.isFileReadable(file),
          path: file?.path,
          source: 'documents',
          folder: file.folder,
          versionable: file?.versionable,
          cloudDriveFolder: file?.cloudDriveFolder,
          creatorUserName: file?.creatorUserName,
          canAdd: file?.canAdd,
        };
      });
    },
    filesCount() {
      return this.files && this.files.length || 0;
    },
    folderToDisplay() {
      return this.files ? this.files.filter(item => item.folder || item.drive) : [];
    },
    sortFields() {
      return [
        {value: 'lastUpdated', label: this.$t('documents.label.lastUpdated')},
        {value: 'name', label: this.$t('documents.label.name')},
        {value: 'size', label: this.$t('documents.label.size')}
      ];
    },
    selectedSort() {
      const item = this.sortFields.find(i => i.value === this.sortField);
      return item ? item : null;
    },
    sortDirectionIcon() {
      return this.ascending ? 'fa-arrow-down' : 'fa-arrow-up';
    }
  },
  mounted(){
    DocumentsDraggable.invoke('cardsView', 'breadcrumb-list-items');
  },
  created() {
    this.treeViewExpended =  localStorage.getItem('expendedTreeView')!=null ? localStorage.getItem('expendedTreeView') === 'true' : (this.$root.settings?.expendedTreeView !== null ? this.$root.settings.expendedTreeView : true);
    this.$root.$on('tree-view-expend', this.extendTreeView);
    this.$root.$on('reset-selections', () => this.selectAll = false);
  },
  methods: {
    extendTreeView(value) {
      this.treeViewExpended = value;
      localStorage.setItem('expendedTreeView', value);
    },
    setSortField(item) {
      this.sortField = item.value;
      this.ascending = false;
      this.$root.$emit('documents-sort', this.sortField, this.ascending);
      this.sortMenu = false;
    },
    updatedSortDirection() {
      this.ascending = !this.ascending;
      this.$root.$emit('documents-sort', this.sortField, this.ascending);
    },
    handleDocumentSelection() {
      this.selectAll = this.files.length === this.selectedDocuments.length;
    },
    selectAllDocuments() {
      this.$root.$emit('select-all-documents', this.selectAll);
    },
    canEditFile(item) {
      return item?.acl?.canEdit;
    },
    canAddToFile(item) {
      return item?.acl?.canAdd !== false;
    },
  }
};
</script>