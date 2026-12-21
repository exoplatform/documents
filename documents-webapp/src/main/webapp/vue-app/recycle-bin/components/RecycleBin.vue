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
  <div class="recycle-bin">
    <div id="recycleBinHeader" class="d-flex align-center">
      <v-btn
        id="recycleBinBack"
        :title="$t('recycleBin.back')"
        :aria-label="$t('recycleBin.back')"
        class="ms-n2 me-1"
        small
        icon
        @click="$emit('back')">
        <v-icon size="18" class="text-color">
          {{ $vuetify.rtl && 'fa-arrow-right' || 'fa-arrow-left' }}
        </v-icon>
      </v-btn>
      <div
        id="recycleBinTitle"
        :title="title"
        class="text-title text-truncate"
        role="heading"
        aria-level="2">
        {{ title }}
      </div>
    </div>
    <div id="recycleBinRetentionInfo" class="text-subtitle">
      <template v-if="retentionDays">{{ $t('recycleBin.retention.info', {0: retentionDays}) }}</template>
    </div>
    <documents-recycle-bin-toolbar
      :selection-length="selection.length"
      :can-empty="!!total || !!name"
      :busy="busy"
      @filter="name = $event"
      @empty="$refs.actions.confirmEmpty()"
      @restore-selection="$refs.actions.restore(selection)"
      @delete-selection="$refs.actions.confirmDelete(selection)" />
    <documents-recycle-bin-list
      ref="list"
      :bin="bin"
      :name="name"
      :drive="drive"
      :busy="busy"
      @selection="selection = $event"
      @total="total = $event"
      @error="displayError"
      @view="view"
      @restore="$refs.actions.restore([$event])"
      @delete="$refs.actions.confirmDelete([$event])" />
    <documents-recycle-bin-actions
      ref="actions"
      :bin="bin"
      :total="total"
      :refresh="refresh"
      @busy="busy = $event"
      @changed="$emit('changed')" />
  </div>
</template>
<script>
export default {
  props: {
    scope: {
      type: String,
      default: 'USER',
    },
    spaceId: {
      type: [String, Number],
      default: null,
    },
    ownerIdentityId: {
      type: [String, Number],
      default: null,
    },
    // The drive an administrator opened the bin of: {name, avatarUrl, type}
    openedDrive: {
      type: Object,
      default: null,
    },
  },
  data: () => ({
    space: null,
    retentionDays: null,
    name: null,
    selection: [],
    total: 0,
    // Whether the bin waits the end of a bulk action
    busy: false,
    // Whether the space of the bin keeps its documents inside: a user's own
    // bin never does, and an administrator's bin of a drive opens no item
    keptInside: false,
  }),
  computed: {
    bin() {
      return {
        scope: this.scope,
        spaceId: this.spaceId,
        ownerIdentityId: this.ownerIdentityId,
      };
    },
    title() {
      return this.openedDrive?.name
          && this.$t('recycleBin.title.drive', {0: this.openedDrive.name})
          || this.$t('recycleBin.title');
    },
    // The drive of the bin, as each line shows it before the folder an item was in
    drive() {
      const space = this.scope === 'SPACE' || this.openedDrive?.type === 'SPACE';
      let avatarUrl = this.openedDrive?.avatarUrl || this.space?.avatarUrl || null;
      if (this.scope === 'USER') {
        avatarUrl = `${eXo.env.portal.context}/${eXo.env.portal.rest}/v1/social/users/${eXo.env.portal.userName}/avatar`;
      }
      return {
        avatarUrl,
        space,
        rootLabel: this.$t(space && 'recycleBin.location.root.space' || 'recycleBin.location.root.user'),
      };
    },
  },
  created() {
    if (this.scope === 'SPACE' && this.spaceId) {
      this.$spaceService.getSpaceById(this.spaceId)
        .then(space => this.space = space)
        .catch(() => this.space = null);
      this.$recycleBinService.isKeepingDocumentsInside(this.spaceId)
        .then(keptInside => this.keptInside = keptInside);
    }
    this.$recycleBinService.getSettings()
      .then(settings => this.retentionDays = settings?.retentionDays || null)
      .catch(this.displayError);
  },
  methods: {
    view(item) {
      this.$recycleBinService.viewItem(item, this.keptInside);
    },
    // Reads the list again; resolved once it holds what the bin now has.
    refresh() {
      return this.$refs.list.refresh();
    },
    displayError(error) {
      this.$recycleBinService.displayError(error, key => this.$t(key));
    },
  },
};
</script>
