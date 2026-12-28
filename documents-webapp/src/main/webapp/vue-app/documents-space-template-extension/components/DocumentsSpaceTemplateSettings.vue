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
  <div id="DocumentsSpaceTemplateSettings">
    <div class="d-flex">
      <div class="d-flex flex-column flex-grow-1">
        <span class="font-weight-bold mt-2">
          {{ $t('documents.spaceSettings.limitAccessManagement') }}
        </span>
        <span class="text-subtitle text-wrap mt-1">
          {{ $t('documents.spaceSettings.limitAccessManagement.description') }}
        </span>
      </div>
      <v-switch
        id="DocumentsSpaceTemplateLimitAccessManagement"
        v-model="limitAccessManagement"
        :aria-label="$t('documents.spaceSettings.limitAccessManagement')"
        :ripple="false"
        color="primary"
        class="mt-2 ms-4"
        hide-details
        @change="setProperty(limitAccessManagementKey, $event)" />
    </div>
    <div class="d-flex">
      <div class="d-flex flex-column flex-grow-1">
        <span class="font-weight-bold mt-2">
          {{ $t('documents.spaceSettings.keepDocumentsInside') }}
        </span>
        <span class="text-subtitle text-wrap mt-1">
          {{ $t('documents.spaceSettings.keepDocumentsInside.description') }}
        </span>
      </div>
      <v-switch
        id="DocumentsSpaceTemplateKeepDocumentsInside"
        v-model="keepDocumentsInside"
        :aria-label="$t('documents.spaceSettings.keepDocumentsInside')"
        :ripple="false"
        color="primary"
        class="mt-2 ms-4"
        hide-details
        @change="setProperty(keepDocumentsInsideKey, $event)" />
    </div>
  </div>
</template>
<script>
export default {
  props: {
    spaceTemplate: {
      type: Object,
      default: null,
    },
  },
  data: () => ({
    // The keys of social's SpaceSecuritySettings, which a space created from
    // the template copies; an absent key means off
    limitAccessManagementKey: 'meeds.documents.limitAccessManagement',
    keepDocumentsInsideKey: 'meeds.documents.keepInsideSpace',
    limitAccessManagement: false,
    keepDocumentsInside: false,
  }),
  watch: {
    limitAccessManagement() {
      this.syncNativeChecked('DocumentsSpaceTemplateLimitAccessManagement', this.limitAccessManagement);
    },
    keepDocumentsInside() {
      this.syncNativeChecked('DocumentsSpaceTemplateKeepDocumentsInside', this.keepDocumentsInside);
    },
  },
  created() {
    // Read as the space created from the template copies it: true in any case
    const extendedProperties = this.spaceTemplate?.extendedProperties || {};
    this.limitAccessManagement = String(extendedProperties[this.limitAccessManagementKey]).toLowerCase() === 'true';
    this.keepDocumentsInside = String(extendedProperties[this.keepDocumentsInsideKey]).toLowerCase() === 'true';
  },
  methods: {
    setProperty(key, value) {
      if (!this.spaceTemplate) {
        return;
      }
      if (!this.spaceTemplate.extendedProperties) {
        this.$set(this.spaceTemplate, 'extendedProperties', {});
      }
      this.$set(this.spaceTemplate.extendedProperties, key, String(!!value));
    },
    syncNativeChecked(id, checked) {
      // Vuetify cancels the click on the switch's input, after which the
      // browser restores the checked state the input had before the click:
      // a screen reader would announce the former state
      window.setTimeout(() => {
        const input = this.$el?.querySelector?.(`#${id}`);
        if (input) {
          input.checked = checked;
        }
      });
    },
  },
};
</script>
