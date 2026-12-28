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
  <div class="d-flex align-center documents-shared-outside-recipients">
    <v-tooltip
      v-for="recipient in shown"
      :key="`${recipient.type}-${recipient.id}`"
      bottom>
      <template #activator="{ on }">
        <span
          class="d-flex ms-1 documents-shared-outside-recipient"
          v-on="on">
          <v-avatar
            v-if="recipient.avatarUrl && !failedAvatars.includes(recipient.avatarUrl)"
            size="24">
            <img
              :src="recipient.avatarUrl"
              :alt="nameOf(recipient)"
              @error="failedAvatars.push(recipient.avatarUrl)">
          </v-avatar>
          <template v-else>
            <v-icon size="20">
              {{ iconOf(recipient) }}
            </v-icon>
            <span class="d-sr-only">{{ nameOf(recipient) }}</span>
          </template>
        </span>
      </template>
      <span>{{ nameOf(recipient) }}</span>
    </v-tooltip>
    <v-tooltip
      v-if="hidden.length"
      bottom>
      <template #activator="{ on }">
        <span
          class="ms-1 text-subtitle documents-shared-outside-more"
          v-on="on">
          +{{ hidden.length }}
          <span class="d-sr-only">{{ hidden.map(nameOf).join(', ') }}</span>
        </span>
      </template>
      <span>{{ hidden.map(nameOf).join(', ') }}</span>
    </v-tooltip>
  </div>
</template>
<script>
const MAX_SHOWN = 4;

export default {
  props: {
    recipients: {
      type: Array,
      default: () => [],
    },
  },
  data: () => ({
    // the avatars that could not be loaded, a hidden space's among them:
    // their recipient shows its icon instead
    failedAvatars: [],
  }),
  computed: {
    shown() {
      return this.recipients.slice(0, MAX_SHOWN);
    },
    hidden() {
      return this.recipients.slice(MAX_SHOWN);
    },
  },
  methods: {
    nameOf(recipient) {
      return recipient.type === 'EVERYONE'
        ? this.$t('documents.spaceSettings.sharedOutside.everyone')
        : recipient.displayName || recipient.id;
    },
    // a user or a space with no avatar, a group and everyone show an icon
    iconOf(recipient) {
      switch (recipient.type) {
      case 'EVERYONE':
        return 'fa-globe';
      case 'USER':
        return 'fa-user';
      case 'SPACE':
        return 'fa-layer-group';
      default:
        return 'fa-users';
      }
    },
  },
};
</script>
