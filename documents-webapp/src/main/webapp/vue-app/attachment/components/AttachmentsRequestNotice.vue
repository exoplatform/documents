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
  <div role="status">
    <div v-if="displayed" class="attachments-request-notice d-flex align-start py-2">
      <v-icon
        size="16"
        color="primary"
        class="me-2 mt-1">
        fas fa-info-circle
      </v-icon>
      <span class="text-body">{{ $t('attachments.request.projectMembersOnly') }}</span>
    </div>
  </div>
</template>
<script>
export default {
  props: {
    /** The files attached, each with the access Documents lists it with */
    attachments: {
      type: Array,
      default: () => [],
    },
    /** The id of the space the content is posted in, none for a post to the user's network */
    spaceId: {
      type: String,
      default: null,
    },
  },
  data: () => ({
    spacePrettyName: null,
    resolvedSpaceId: null,
  }),
  computed: {
    requestFiles() {
      return this.attachments.filter(file => file?.acl?.accessRefusalCode === 'documents.request.projectMembersOnly');
    },
    spaceIdToResolve() {
      return this.requestFiles.length && this.spaceId || null;
    },
    /**
     * Tells whether a request's file is attached to a content of another space than the one that holds it.
     *
     * @returns {boolean} false too while the space of the content is being read
     */
    displayed() {
      return this.requestFiles.length > 0
        && (!this.spaceId || this.resolvedSpaceId === this.spaceId
          && this.requestFiles.some(file => !this.spacePrettyName || file.acl.spacePrettyName !== this.spacePrettyName));
    },
  },
  watch: {
    spaceIdToResolve: {
      immediate: true,
      handler(spaceId) {
        if (spaceId && spaceId !== this.resolvedSpaceId) {
          this.resolveSpace(spaceId);
        }
      },
    },
  },
  methods: {
    /**
     * Reads the name of the space the content is posted in. A space that can't be read shows the notice, which
     * holds whatever the space.
     *
     * @param {string} spaceId the space's id
     * @returns {Promise} resolved once the space is known, or known unreadable
     */
    resolveSpace(spaceId) {
      return this.$spaceService.getSpaceById(spaceId)
        .then(space => space?.prettyName)
        .catch(() => null)
        .then(prettyName => {
          if (spaceId === this.spaceId) {
            this.spacePrettyName = prettyName || null;
            this.resolvedSpaceId = spaceId;
          }
        });
    },
  },
};
</script>
