<!--
 * Copyright (C) 2023 eXo Platform SAS.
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
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 *
-->
<template>
  <v-app class="mx-auto" style="max-width: 375px;">
    <v-progress-circular
      v-if="loading"
      :size="50"
      class="loader ma-auto"
      color="primary"
      indeterminate />
    <div v-else>
      <div
        v-if="isAccessGranted"
        :class="isMobile? 'mt-5': ''"
        class="center">
        <p>
          <v-icon
            class="mt-n1"
            size="20"
            :color="iconColor">
            {{ iconClass }}
          </v-icon>
          {{ decodeURIComponent(this.documentName) }}
        </p>
        <p v-if="isDownloading">
          {{ $t('document.public.access.download.inProgress.message') }}
        </p>
      </div>
      <p
        v-if="!isAccessGranted"
        class="red--text center text-body-1">
        <v-icon
          size="20"
          color="red">
          fas fa-times-circle
        </v-icon>
        {{ $t('download.public.link.not.active.message') }}
      </p>
      <v-form
        v-else-if="!isLinkExpired"
        ref="form">
        <div v-if="requirePassword">
          <v-label
            for="documentPassword">
            <span class="text-body-2">
              {{ $t('download.public.link.fill.password.message') }}
            </span>
          </v-label>
          <v-text-field
            v-if="requirePassword"
            v-model="password"
            :title="$t('portal.login.Password')"
            :placeholder="$t('portal.login.Password')"
            :type="passwordType"
            :append-icon="showPassword ? 'fas fa-eye-slash subtitle-1 mt-0' : 'fas fa-eye subtitle-1 mt-0'"
            :readonly="isDownloading"
            prepend-inner-icon="fas fa-lock ms-n2 grey--text text--lighten-1"
            class="pt-2 login-password border-box-sizing"
            name="documentPassword"
            :rules="[v => !!v || $t('documents.public.access.password.mandatory')]"
            required
            outlined
            dense
            @click:append="toggleShow" />
        </div>
        <div class="center">
          <v-btn
            :loading="isDownloading"
            :disabled="requirePassword && !password"
            class="btn btn-primary mt-4 primary"
            @click="downloadDocument">
            {{ $t('document.public.access.download.label') }}
          </v-btn>
        </div>
      </v-form>
      <p
        v-else
        class="red--text center text-body-1">
        <v-icon
          size="20"
          color="red">
          fas fa-times-circle
        </v-icon>
        {{ $t('download.public.link.expired.message') }}
      </p>
    </div>
  </v-app>
</template>

<script>
// The errors the server sends the page back with; a failure has no message.
// Kept out of the component's data, which Vue gives an own __ob__ member
const DOWNLOAD_ERROR_MESSAGES = {
  password: 'documents.public.access.password.wrong',
  expired: 'download.public.link.expired.message',
  inactive: 'download.public.link.notAvailable.message',
};

export default {
  data: () => ({
    isDownloading: false,
    iconColor: '#476A9C',
    iconClass: 'fas fa-file',
    password: null,
    showPassword: false,
    nodeId: null,
    isAccessLocked: true,
    isAccessExpired: true,
    documentName: null,
    documentType: null,
    hasPublicLink: false,
    loading: true,
    downloadProgressDelay: 5000,
  }),
  computed: {
    isMobile() {
      return this.$vuetify.breakpoint.width < 960;
    },
    passwordType(){
      return this.showPassword ? 'text' :'password';
    },
    requirePassword() {
      return this.isPublicAccessActive && this.isAccessLocked;
    },
    isLinkExpired() {
      return this.isAccessExpired;
    },
    isPublicAccessActive() {
      return this.hasPublicLink;
    },
    isAccessGranted() {
      return this.documentName && this.hasPublicLink;
    }
  },
  methods: {
    validatePassword() {
      return this.$refs.form.validate();
    },
    downloadDocument() {
      if (this.$refs.form && !this.validatePassword()) {
        return;
      }
      this.isDownloading = true;
      // The browser saves the answer itself: the page cannot tell when the
      // download ends, so the progress shows a while, against a second submit
      this.$documentFileService.submitPublicDocumentDownload(this.nodeId, this.password);
      window.setTimeout(() => {
        this.isDownloading = false;
        if (this.$refs.form) {
          this.$refs.form.reset();
          this.$refs.form.resetValidation();
        }
      }, this.downloadProgressDelay);
    },
    showDownloadError(error) {
      // The error comes from the address: only the page's own reasons are read
      const messageKey = Object.prototype.hasOwnProperty.call(DOWNLOAD_ERROR_MESSAGES, error) && DOWNLOAD_ERROR_MESSAGES[error];
      if (messageKey) {
        this.$root.$emit('alert-message', this.$t(messageKey), 'error');
      }
    },
    toggleShow() {
      this.showPassword = !this.showPassword;
    },
    getFileIcon(mimeType) {
      const extensions = this.$documentsIconsExtension;
      let extension;
      if (!mimeType) {
        extension = extensions[0].get('folder');
      } else {
        extension = extensions[0].get(mimeType);
        if (!extension) {
          extension = extensions[0].get('file');
        }
      }
      this.iconColor = extension.color;
      this.iconClass = extension.class;
    },
  },
  created() {
    this.loading = true;
    const url = new URL(window.location);
    const segments = url.pathname.split('/');
    this.nodeId = segments.pop() || segments.pop(); // Handle potential trailing slash
    // A download the server refused sends the page back here with its reason,
    // read once: a reload of the page does not tell it again
    const downloadError = url.searchParams.get('error');
    if (downloadError) {
      url.searchParams.delete('error');
      window.history.replaceState(window.history.state, '', url.toString());
    }
    if (this.nodeId) {
      this.$documentFileService.getPublicAccessLink(this.nodeId).then((resp) => {
        this.hasPublicLink=resp.hasPublicLink;
        this.isAccessLocked=resp.isAccessLocked;
        this.isAccessExpired=resp.isAccessExpired;
        this.documentName=resp.documentName;
        this.documentType=resp.documentType;
        this.getFileIcon(this.documentType);
        this.loading = false;
        if (downloadError) {
          // Not downloaded again on its own: a link that keeps failing would
          // send the page back here without end
          this.showDownloadError(downloadError);
        } else if (!this.requirePassword && !this.isLinkExpired) {
          this.downloadDocument();
        }
      }, () => {
        this.loading = false;
        this.showDownloadError(downloadError);
      });
    } else {
      this.loading = false;
      this.isAccessExpired = true;
    }
  }
};
</script>
