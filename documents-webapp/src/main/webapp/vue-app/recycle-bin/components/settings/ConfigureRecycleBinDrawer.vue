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
  <div>
    <exo-drawer
      id="configureRecycleBinDrawer"
      ref="drawer"
      v-model="drawer"
      :right="!$vuetify.rtl"
      :loading="saving">
      <template #title>{{ $t('recycleBin.configure.title') }}</template>
      <template v-if="drawer" #content>
        <div class="pa-4 text-start">
          <div class="text-header pb-3">{{ $t('recycleBin.configure.general') }}</div>
          <div class="pb-6">
            <div class="d-flex align-center">
              <div class="flex-grow-1 font-weight-bold text-start pe-2">{{ $t('recycleBin.configure.retention.label') }}</div>
              <number-input
                id="recycleBinRetentionDays"
                ref="retentionInput"
                :key="retentionInputKey"
                v-model="retentionDays"
                :min="minDays"
                :max="maxDays"
                :step="1"
                :label="$t('recycleBin.configure.retention.label')"
                :minus-title="$t('recycleBin.configure.retention.decrease')"
                :plus-title="$t('recycleBin.configure.retention.increase')"
                editable
                @input.native="checkTypedDays($event.target.value)"
                @valid="inRange = $event" />
              <div class="ps-2">{{ $t('recycleBin.configure.retention.unit') }}</div>
            </div>
            <div
              v-if="maxReached"
              id="recycleBinRetentionMaxWarning"
              class="text-caption warning--text text-end pt-1"
              role="status">
              {{ $t('recycleBin.configure.retention.max', {0: maxDays}) }}
            </div>
          </div>
          <div class="text-header pb-3">{{ $t('recycleBin.configure.overview') }}</div>
          <documents-recycle-bin-overview ref="overview" @open-drive="openDrive" />
        </div>
      </template>
      <template #footer>
        <div class="d-flex">
          <v-spacer />
          <v-btn
            id="configureRecycleBinCancel"
            :disabled="saving"
            class="btn me-2"
            @click="close">
            {{ $t('recycleBin.button.cancel') }}
          </v-btn>
          <v-btn
            id="configureRecycleBinApply"
            :disabled="!valid || saving"
            :loading="saving"
            class="btn btn-primary"
            @click="apply">
            {{ $t('recycleBin.button.apply') }}
          </v-btn>
        </div>
      </template>
    </exo-drawer>
    <documents-recycle-bin-drawer
      ref="driveDrawer"
      drawer-id="recycleBinDriveDrawer"
      @changed="refreshOverview" />
    <confirm-dialog
      ref="confirmShorten"
      :title="$t('recycleBin.confirm.shorten.title')"
      :message="$t('recycleBin.confirm.shorten.message', {0: retentionDays})"
      :ok-label="$t('recycleBin.button.confirm')"
      :cancel-label="$t('recycleBin.button.cancel')"
      content-class="recycleBinConfirmShorten"
      @ok="save" />
  </div>
</template>
<script>
import {PURGE_ACTION_ID, addActionEndListener, removeActionEndListener} from '../../js/RecycleBinNotifications.js';

export default {
  data: () => ({
    drawer: false,
    saving: false,
    inRange: false,
    retentionDays: null,
    savedDays: null,
    minDays: 1,
    maxDays: 365,
    // Whether a period typed above the maximum was brought back to it
    maxReached: false,
    retentionInputKey: 0,
  }),
  computed: {
    valid() {
      return this.inRange
          && Number.isInteger(this.retentionDays)
          && this.retentionDays >= this.minDays
          && this.retentionDays <= this.maxDays;
    },
  },
  watch: {
    retentionDays() {
      if (this.retentionDays !== this.maxDays) {
        this.maxReached = false;
      }
    },
  },
  created() {
    addActionEndListener(this.purgeEnded);
  },
  beforeDestroy() {
    removeActionEndListener(this.purgeEnded);
  },
  methods: {
    open() {
      return this.$recycleBinService.getSettings()
        .then(settings => {
          this.savedDays = settings?.retentionDays || null;
          this.retentionDays = this.savedDays;
          this.maxReached = false;
          this.$refs.drawer.open();
        })
        .catch(this.displayError);
    },
    close() {
      this.$refs.drawer.close();
    },
    // A period typed above the maximum is brought back to it, and the field
    // says why. The shared number-input saves the maximum but keeps showing
    // what was typed, in red: it is created again from the maximum, and the
    // focus goes back to its end so that the typing goes on.
    checkTypedDays(typed) {
      if (Number(typed) > this.maxDays) {
        this.retentionDays = this.maxDays;
        this.maxReached = true;
        this.retentionInputKey++;
        this.$nextTick(() => {
          const input = this.$refs.retentionInput?.$el?.querySelector?.('input');
          if (input) {
            input.focus();
            input.setSelectionRange(input.value.length, input.value.length);
          }
        });
      }
    },
    apply() {
      // The period shown is saved even when unchanged: it replaces a stored
      // value the server could not read, and which it shows as its default.
      if (this.retentionDays < this.savedDays) {
        this.$refs.confirmShorten.open();
      } else {
        this.save();
      }
    },
    save() {
      this.saving = true;
      return this.$recycleBinService.saveSettings(this.retentionDays)
        .then(() => {
          this.savedDays = this.retentionDays;
          this.$recycleBinService.displayAlert(this.$t('recycleBin.configure.saved'));
          this.close();
        })
        .catch(this.displayError)
        .finally(() => this.saving = false);
    },
    openDrive(drive) {
      this.$refs.driveDrawer.open(drive);
    },
    // A shorter period removes for good what stayed longer, then tells who set it.
    purgeEnded(action) {
      if (action.actionId === PURGE_ACTION_ID) {
        if (action.succeeded) {
          this.$recycleBinService.displayAlert(this.$t('recycleBin.purge.success', {0: action.numberOfItems}));
        } else {
          this.$recycleBinService.displayAlert(this.$t('recycleBin.purge.failed'), 'error');
        }
        this.refreshOverview();
      }
    },
    refreshOverview() {
      this.$refs.overview?.refresh?.();
    },
    displayError(error) {
      this.$recycleBinService.displayError(error, key => this.$t(key));
    },
  },
};
</script>
