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
  <v-card
    v-if="canManageSettings"
    id="DocumentsSpaceSettings"
    flat>
    <div class="text-title py-1">
      {{ $t('documents.spaceSettings.title') }}
    </div>
    <v-list class="pa-0" dense>
      <v-list-item class="pa-0">
        <v-list-item-content>
          <v-list-item-title class="py-1">
            {{ $t('documents.spaceSettings.limitAccessManagement') }}
          </v-list-item-title>
          <v-list-item-subtitle class="pt-0 pb-1 text-wrap">
            {{ $t('documents.spaceSettings.limitAccessManagement.description') }}
          </v-list-item-subtitle>
        </v-list-item-content>
        <v-list-item-action>
          <v-switch
            id="DocumentsSpaceSettingLimitAccessManagement"
            v-model="limitAccessManagement"
            :aria-label="$t('documents.spaceSettings.limitAccessManagement')"
            class="ma-0"
            @change="saveSetting('limitAccessManagement', $event)" />
        </v-list-item-action>
      </v-list-item>
      <v-list-item class="pa-0">
        <v-list-item-content>
          <v-list-item-title class="py-1">
            {{ $t('documents.spaceSettings.keepDocumentsInside') }}
          </v-list-item-title>
          <v-list-item-subtitle class="pt-0 pb-1 text-wrap">
            {{ $t('documents.spaceSettings.keepDocumentsInside.description') }}
          </v-list-item-subtitle>
        </v-list-item-content>
        <v-list-item-action>
          <v-switch
            id="DocumentsSpaceSettingKeepDocumentsInside"
            v-model="keepDocumentsInside"
            :aria-label="$t('documents.spaceSettings.keepDocumentsInside')"
            class="ma-0"
            @change="changeKeepDocumentsInside" />
        </v-list-item-action>
      </v-list-item>
      <documents-shared-outside-setting
        v-if="documentsKeptInside"
        :space-id="spaceId" />
    </v-list>
    <documents-keep-inside-confirm-dialog
      ref="keepInsideConfirmDialog"
      :space-id="spaceId"
      @confirm="confirmKeepDocumentsInside"
      @cancel="cancelKeepDocumentsInside"
      @error="failKeepDocumentsInside"
      @see-documents="openPublicLinks" />
    <documents-public-links-drawer
      ref="publicLinksDrawer"
      :space-id="spaceId"
      @closed="$refs.keepInsideConfirmDialog.resume()" />
  </v-card>
</template>
<script>
export default {
  props: {
    spaceId: {
      type: [String, Number],
      default: null,
    },
  },
  data: () => ({
    canManageSettings: false,
    limitAccessManagement: false,
    keepDocumentsInside: false,
    // the stored value of the confirmed setting, whatever the toggle shows:
    // the documents shared outside the space are reviewed only while it is on
    documentsKeptInside: false,
  }),
  created() {
    // not reactive: the saves still to send, in click order, and those of the
    // confirmed setting not answered yet; the count of failed saves, each of
    // which drops the saves queued before it ended; the count of clicks, so
    // that a stored value never overwrites a later click; and the last stored
    // value of the confirmed setting
    this.saveQueue = Promise.resolve();
    this.keepSaves = [];
    this.failedSaves = 0;
    this.clicks = 0;
    this.storedKeepDocumentsInside = false;
    this.retrieveSettings();
  },
  methods: {
    // turning the setting on removes the space's public links: it is sent only
    // once the confirmation, which reads their count, is confirmed
    changeKeepDocumentsInside(value) {
      if (value) {
        // the click counts at once: a stored value answered while the
        // confirmation is open does not turn the toggle off under it
        this.clicks++;
        this.$refs.keepInsideConfirmDialog.open();
      } else {
        this.saveSetting('keepDocumentsInside', false);
      }
    },
    confirmKeepDocumentsInside() {
      return this.saveSetting('keepDocumentsInside', true);
    },
    // nothing was sent: the toggle shows the value of the last save of this
    // setting that will still be sent and is not answered yet, else the last
    // stored value; then the stored values once the queued saves have ended
    cancelKeepDocumentsInside() {
      const liveSaves = this.keepSaves.filter(save => save.failedSaves === this.failedSaves);
      this.keepDocumentsInside = liveSaves.length ? liveSaves[liveSaves.length - 1].value : this.storedKeepDocumentsInside;
      return this.readSettingsAfterSaves();
    },
    failKeepDocumentsInside() {
      this.$root.$emit('alert-message', this.$t('documents.spaceSettings.keepInside.error.countsNotRead'), 'error');
      return this.cancelKeepDocumentsInside();
    },
    readSettingsAfterSaves() {
      this.saveQueue = this.saveQueue.then(() => this.retrieveSettings());
      return this.saveQueue;
    },
    openPublicLinks(count) {
      this.$refs.keepInsideConfirmDialog.suspend();
      this.$refs.publicLinksDrawer.open(count);
    },
    retrieveSettings() {
      const clicks = this.clicks;
      return this.$spaceSecuritySettingsService.getSpaceSecuritySettings(this.spaceId)
        .then(settings => this.applySettings(settings, clicks))
        .catch(() => this.canManageSettings = false);
    },
    // field: the setting a toggle changes, sent alone, whichever toggle the
    // user clicked; both toggles share one queue
    saveSetting(field, value) {
      const failedSaves = this.failedSaves;
      const clicks = ++this.clicks;
      // a save of the confirmed setting is known until its request answers or
      // it is dropped; a failure since it was queued dooms it
      const keepSave = field === 'keepDocumentsInside' ? {failedSaves, value} : null;
      if (keepSave) {
        this.keepSaves.push(keepSave);
      }
      const settle = () => {
        if (keepSave) {
          this.keepSaves = this.keepSaves.filter(save => save !== keepSave);
        }
      };
      this.saveQueue = this.saveQueue.then(() => {
        if (failedSaves !== this.failedSaves) {
          settle();
          return;
        }
        return this.$spaceSecuritySettingsService.updateSpaceSecuritySettings(this.spaceId, {[field]: value})
          .finally(settle)
          .then(settings => {
            this.applySettings(settings, clicks);
            this.$root.$emit('alert-message', this.$t('documents.spaceSettings.saved'), 'success');
          })
          .catch(error => {
            // the toggles show the stored values again, unless clicked since
            this.failedSaves++;
            this.$root.$emit('alert-message', this.$t(this.errorLabelKey(error, value)), 'error');
            return this.retrieveSettings();
          });
      });
      return this.saveQueue;
    },
    // clicks: the count of clicks when the settings were read; a later click,
    // on either toggle, keeps both toggles as they are: every answer carries
    // both settings, so the later click's own answer sets them
    applySettings(settings, clicks) {
      this.canManageSettings = !!settings?.canManageSettings;
      this.storedKeepDocumentsInside = !!settings?.keepDocumentsInside;
      this.documentsKeptInside = this.canManageSettings && this.storedKeepDocumentsInside;
      if (clicks === this.clicks) {
        this.limitAccessManagement = !!settings?.limitAccessManagement;
        this.keepDocumentsInside = !!settings?.keepDocumentsInside;
      }
    },
    // value: the value the failed save sent. The change not applied is the
    // keep-inside one, refused when some public links could not be removed,
    // on a turn-on as on a turn-off: those removed before stay removed
    errorLabelKey(error, value) {
      switch (error?.code) {
      case 'space.security.notAllowed':
        return 'documents.spaceSettings.error.notAllowed';
      case 'space.concurrentUpdate':
        return 'documents.spaceSettings.error.concurrentUpdate';
      case 'space.security.changeNotApplied':
        return value
          ? 'documents.spaceSettings.keepInside.error.linksNotRemovedOn'
          : 'documents.spaceSettings.keepInside.error.linksNotRemovedOff';
      default:
        break;
      }
      switch (error?.status) {
      case 403:
        return 'documents.spaceSettings.error.notAllowed';
      case 409:
        return 'documents.spaceSettings.error.concurrentUpdate';
      default:
        return 'documents.spaceSettings.error.notSaved';
      }
    },
  },
};
</script>
