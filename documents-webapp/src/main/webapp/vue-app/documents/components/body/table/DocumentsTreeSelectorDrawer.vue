<template>
  <exo-drawer
    v-model="drawer"
    ref="documentsTreeSelectorDrawer"
    class="documentsTreeSelectorDrawer"
    @closed="cancel"
    right>
    <template slot="title">
      <span :title="drawerTitle" class="text-truncate">{{ drawerTitle }}</span>
    </template>
    <template v-if="file && drawer" slot="content">
      <v-layout column class="mt-2">
        <v-list-item>
          <div class="d-flex align-center flex-grow-1">
            <div class="d-flex flex-grow-1">
              <span class="d-flex align-center body font-weight-bold text-color text-no-wrap me-6">
                {{ $t('documents.move.drawer.space') }}
              </span>
              <div class="flex-grow-1">
                <documents-move-spaces
                  :space="space"
                  :kept-inside-spaces="keptInsideSpaces"
                  :is-mobile="isMobile" />
              </div>
            </div>
          </div>
        </v-list-item>
        <v-list-item v-if="showCurrentLocation">
          <div class="py-2 width-full">
            <span class="body font-weight-bold text-color text-no-wrap pb-2">{{
              $t('documents.move.drawer.currentPosition')
            }}</span>
            <documents-breadcrumb
              :show-icon="false"
              :documents-breadcrumb="documentsBreadcrumbSource"
              :disabled-icon-tree="true"
              :is-mobile="isMobile"
              move />
          </div>
        </v-list-item>
        <v-list-item>
          <div class="py-2  width-full">
            <span class="body font-weight-bold text-color text-no-wrap pb-2">{{
              $t('documents.move.drawer.destination')
            }}</span>
            <documents-breadcrumb
              :show-icon="false"
              :documents-breadcrumb="documentsBreadcrumbDestination"
              :disabled-icon-tree="true"
              :is-mobile="isMobile"
              move />
          </div>
        </v-list-item>
        <v-list-item class="position-title">
          <div class="py-2">
            <span class="body font-weight-bold text-no-wrap text-color">{{ $t('documents.move.drawer.position') }}</span>
          </div>
        </v-list-item>
      </v-layout>
      <template>
        <span class="text-color body text-no-wrap px-4">
          {{ $t('documents.move.drawer.folder') }}
        </span>
        <v-treeview
          :open.sync="openLevel"
          :load-children="fetchChildren"
          :items="items"
          :aria-label="$t('documents.tree.title')"
          class="treeView-item my-2"
          item-key="name"
          role="list"
          hoverable
          activatable
          transition>
          <template #label="{ item }">
            <div
              v-tree-node="$t('documents.tree.subFoldersOf', {0: item.name})"
              class="d-flex clickable"
              :aria-current="destinationFolderId && destinationFolderId === item.id ? 'true' : null"
              role="button"
              tabindex="0"
              @click="getDestination(item)"
              @keydown.enter.prevent="$event.currentTarget.click()"
              @keydown.space.prevent="$event.currentTarget.click()">
              <v-icon size="24" class="primary--text">
                {{ 'fas fa-folder' }}
              </v-icon>
              <v-list-item-title class="body mx-2 mt-1">
                {{ item.name }}
              </v-list-item-title>
            </div>
          </template>
        </v-treeview>
      </template>
    </template>
    <template slot="footer">
      <div class="d-flex">
        <v-spacer />
        <v-btn
          @click="cancel()"
          class="btn ml-2">
          {{ $t('documents.move.drawer.button.cancel') }}
        </v-btn>
        <v-tooltip
          :disabled="destinationCanAdd && !leavesKeptInsideSpace"
          :content-class="leavesKeptInsideSpace ? 'keptInsideSpaceTooltip' : 'cannotAddToFolderTooltip'"
          top>
          <template #activator="{ on, attrs }">
            <div
              v-bind="attrs"
              v-on="on"
              class="d-inline-block">
              <v-btn
                id="documentsTreeSelectorSubmit"
                :disabled="disableButton"
                @click="changeLocationDocument()"
                :loading="isLoading"
                class="btn btn-primary ml-2">
                {{ submitButton }}
              </v-btn>
            </div>
          </template>
          <span>{{ leavesKeptInsideSpace ? $t('documents.tooltip.keptInsideSpace.copyMoveShortcut') : $t('documents.tooltip.cannotAddToFolder') }}</span>
        </v-tooltip>
      </div>
    </template>
  </exo-drawer>
</template>
<script>

export default {
  props: {
    isMobile: {
      type: Boolean,
      default: false
    }
  },
  data: () => ({
    drawer: false,
    items: [],
    documentsBreadcrumbDestination: [],
    documentsBreadcrumbSource: [],
    destinationFolderPath: '',
    destinationFolderId: null,
    destinationAccessList: null,
    destinationIsShortcut: false,
    folder: null,
    currentFolderPath: '',
    spaceDisplayName: eXo.env.portal.spaceDisplayName,
    spaceName: eXo.env.portal.spaceName,
    userName: eXo.env.portal.userName,
    groupId: '',
    space: [],
    file: {},
    selectedDocuments: [],
    actionType: '',
    isLoading: false,
    isMultiSelection: false,
    showCurrentLocation: true
  }),
  computed: {
    openLevel() {
      return this.items && this.items.length && [this.items[0].name] || [];
    },
    disableButton() {
      return !this.space || !this.destinationCanAdd || this.leavesKeptInsideSpace || this.space.displayName === this.spaceDisplayName && this.destinationFolderPath && this.destinationFolderPath === this.currentFolderPath;
    },
    // The move and the shortcut write in the destination folder: refused where the user may not add
    destinationCanAdd() {
      // a move or a shortcut goes to the destination's path: a folder shortcut's is the link's, which holds no child
      return this.destinationAccessList?.canAdd !== false && !this.destinationIsShortcut;
    },
    movedDocuments() {
      return this.selectedDocuments.length ? this.selectedDocuments : [this.file];
    },
    // The spaces whose "Keep documents inside the space" keeps a moved
    // document, a shortcut's target's space for a shortcut: the destination
    // must lie in each of them, so another space or a personal drive is refused
    keptInsideSpaces() {
      return [...new Set(this.movedDocuments.filter(document => document?.acl?.keptInsideSpace).map(document => document.acl.spacePrettyName))];
    },
    leavesKeptInsideSpace() {
      const destinationSpaceName = this.space?.prettyName || null;
      return this.movedDocuments.some(document => document?.acl?.keptInsideSpace
        && document.acl.spacePrettyName !== destinationSpaceName
        && !this.movesWithinOwnDocuments(document));
    },
    drawerTitle() {
      return this.actionType === 'move' ? this.$t('documents.move.drawer.title', {0: this.file?.name}) : this.$t('documents.shortcut.drawer.title');
    },
    submitButton() {
      return this.actionType === 'move' ? this.$t('documents.move.drawer.button.move') : this.$t('documents.shortcut.drawer.button.create');
    }
  },
  created() {
    this.$root.$on('current-space', data => {
      const ownerId = data ? data.identity.id : null;
      this.items = [];
      this.space = data;
      this.groupId = data.groupId;
      this.destinationAccessList = null;
      this.destinationIsShortcut = false;
      this.documentsBreadcrumbDestination = [{
        name: 'Documents'
      }];
      this.retrieveDocumentTree(ownerId)
        .then(() => this.readRootAccessList(ownerId));
    });
    this.$root.$on('open-document-tree-selector-drawer', (file, actionType, isMultiSelection, showCurrentLocation, selectedDocuments) => {
      this.actionType = actionType;
      this.isMultiSelection = isMultiSelection;
      this.selectedDocuments = isMultiSelection && selectedDocuments?.length ? selectedDocuments.slice() : [];
      this.showCurrentLocation = showCurrentLocation;
      if (file) {
        this.open(file);
      }
    });
    this.$root.$on('document-moved', () => {
      this.close();
    });
    this.$root.$on('shortcut-created', () => {
      this.close();
    });
    // a refused or failed move or shortcut leaves the drawer open, usable again
    this.$root.$on('documents-tree-selector-action-failed', () => {
      this.isLoading = false;
    });
    this.$root.$on('cancel-action', () => {
      this.cancel();
    });
  },
  watch: {
    isLoading() {
      if (this.isLoading) {
        this.$refs.documentsTreeSelectorDrawer.startLoading();
      } else {
        this.$refs.documentsTreeSelectorDrawer.endLoading();
      }
    },
  },
  methods: {
    // A shortcut lying in the user's own documents to a document its space
    // keeps inside moves within those documents: of a space's documents, only a
    // shortcut lies there. The server decides it again, by the repository's paths
    movesWithinOwnDocuments(document) {
      return this.actionType === 'move'
        && !this.space?.prettyName
        && this.$documentsUtils.isInOwnDocuments(document?.path)
        && this.$documentsUtils.isInOwnDocuments(this.folder?.path);
    },
    fetchChildren (item) {
      this.$documentFileService
        .getFullTreeData(this.$root.ownerId,item.id).then(data => {
          if (data) {
            item.children.push(...data[0].children);
          }
        });
    },
    open(file) {
      this.file = file;
      // the destination's add right is read again for this opening
      this.destinationAccessList = null;
      this.destinationIsShortcut = false;
      this.retrieveDocumentTree();
      this.space = {
        // the drive the drawer opens on: the page's space, or the user's personal drive, in no space
        prettyName: this.spaceName || null,
        displayName: this.spaceDisplayName ? this.spaceDisplayName : this.userName,
        avatarUrl: this.spaceDisplayName ? `${eXo.env.portal.context}/${eXo.env.portal.rest}/v1/social/spaces/${this.spaceName}/avatar` :
          `${eXo.env.portal.context}/${eXo.env.portal.rest}/v1/social/users/${this.userName}/avatar`,
      };
      const lastFolderIndex = this.file?.path.lastIndexOf('/');
      this.currentFolderPath = this.file?.path.substring(0, lastFolderIndex);
      const parentDriveFolder = eXo.env.portal.spaceName && '/Documents/' || '/Private/';
      const startIndex = this.currentFolderPath.indexOf(parentDriveFolder);
      const nodePath = startIndex >= 0 ? this.currentFolderPath.substring(startIndex + parentDriveFolder.length) : '';
      this.getDestination(null, nodePath)
        .then(breadcrumb => this.documentsBreadcrumbSource = breadcrumb.slice());
      this.$refs.documentsTreeSelectorDrawer.open();
    },
    cancel() {
      this.close();
    },
    close() {
      this.isLoading = false;
      this.$refs.documentsTreeSelectorDrawer.close();
    },
    getDestination(folder, path) {
      this.folder = folder;
      this.destinationFolderId = folder?.id;
      return this.$documentFileService.getBreadCrumbs(this.destinationFolderId, this.$root.ownerId, !this.destinationFolderId && path || null)
        .then(breadCrumbs => {
          this.documentsBreadcrumbDestination = breadCrumbs;
          this.destinationFolderId = this.documentsBreadcrumbDestination[this.documentsBreadcrumbDestination.length - 1].id;
          this.destinationFolderPath = this.documentsBreadcrumbDestination[this.documentsBreadcrumbDestination.length - 1].path;
          const destination = this.documentsBreadcrumbDestination[this.documentsBreadcrumbDestination.length - 1];
          this.destinationAccessList = destination.accessList;
          this.destinationIsShortcut = !!destination.symlink;
          return breadCrumbs;
        })
        .catch(() => {
          // an unknown destination right allows: the server still refuses the move
          this.destinationAccessList = null;
          this.destinationIsShortcut = false;
          return [];
        });
    },
    retrieveDocumentTree(ownerId) {
      return this.$documentFileService
        .getFullTreeData(ownerId ? ownerId : this.$root.ownerId).then(data => {
          if (data) {
            this.items = [];
            this.items = data;
            if (this.items.length > 0) {
              this.folder = this.items[0];
            }
          }
        });
    },
    // Another space's drive root is the destination until a folder is clicked: its add right is read from its breadcrumb
    readRootAccessList(ownerId) {
      const root = this.folder;
      if (!root?.id) {
        return;
      }
      return this.$documentFileService.getBreadCrumbs(root.id, ownerId)
        .then(breadCrumbs => {
          if (this.folder === root && breadCrumbs?.length) {
            this.destinationAccessList = breadCrumbs[breadCrumbs.length - 1].accessList;
          }
        })
        .catch(() => this.destinationAccessList = null);
    },
    changeLocationDocument() {
      this.isLoading = true;
      const destinationPath = this.folder && this.folder.path ? this.folder.path : `/Groups${this.groupId}/Documents`;
      if (this.actionType === 'move') {
        if (this.isMultiSelection) {
          this.$root.$emit('documents-bulk-move', destinationPath, this.folder, this.space);
          this.close();
        } else {
          this.$root.$emit('documents-move', this.file, destinationPath, this.folder, this.space);
        }
      }
      if (this.actionType === 'shortcut') {
        this.$root.$emit('create-shortcut', this.file, destinationPath, this.folder, this.space);
      }
    },
  }
};
</script>
