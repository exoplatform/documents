/*
 * Copyright (C) 2026 eXo Platform SAS.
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
 */
package org.exoplatform.documents.storage.jcr.upgrade;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.documents.storage.jcr.model.CreatorAccessUpgradeState;
import org.exoplatform.documents.storage.jcr.model.UpgradeUnitProgress;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * The upgrade step's progress record (55581, The upgrade step (TR-U4), R18-8):
 * settings of {@link Context#GLOBAL}, never of a context id, which the settings
 * cache key leaves out (portal ledger
 * a-global-settings-context-id-is-not-part-of-the-settings-cache-key), in a
 * scope of their own: one key per unit, holding whether its walk reached its
 * end, its failed node ids and whether its reindex was queued; a key telling
 * the units were listed; and, once a run completed every unit, the completion
 * marker alone. The scope is read in one read that throws when it fails, never
 * through {@link SettingService#get}, which answers a failed read as an
 * absence.
 */
@Component
public class CreatorAccessUpgradeProgress {

  public static final String  SCOPE_NAME    = "DocumentCreatorAccessUpgrade";

  public static final Scope   SCOPE         = Scope.APPLICATION.id(SCOPE_NAME);

  /** The key a run that completed every unit leaves alone in the scope */
  public static final String  COMPLETED_KEY = "completed";

  /** The key written once every listed unit's key is */
  public static final String  LISTED_KEY    = "listed";

  static final String         WALKED        = "walked=";

  static final String         REINDEXED     = "reindexed=";

  static final String         FAILED        = "failed=";

  static final String         SEPARATOR     = ";";

  static final String         ID_SEPARATOR  = ",";

  private static final Log    LOG           = ExoLogger.getLogger(CreatorAccessUpgradeProgress.class);

  private final SettingService settingService;

  public CreatorAccessUpgradeProgress(SettingService settingService) {
    this.settingService = settingService;
  }

  /**
   * Reads the whole scope at once.
   *
   * @return the progress as recorded, with the units in their keys' order
   * @throws RuntimeException when the settings store cannot be read, a failure
   *           never taken for an absent record
   */
  public CreatorAccessUpgradeState read() {
    @SuppressWarnings("rawtypes")
    Map<String, SettingValue> read = settingService.getSettingsByContextAndScope(Context.GLOBAL.getName(),
                                                                                  Context.GLOBAL.getId(),
                                                                                  SCOPE.getName(),
                                                                                  SCOPE.getId());
    @SuppressWarnings("rawtypes")
    Map<String, SettingValue> settings = read == null ? Map.of() : read;
    Map<String, UpgradeUnitProgress> units = new LinkedHashMap<>();
    new TreeSet<>(settings.keySet()).stream()
                                    .filter(key -> !COMPLETED_KEY.equals(key) && !LISTED_KEY.equals(key))
                                    .forEach(key -> units.put(key, parse(key, settings.get(key))));
    return new CreatorAccessUpgradeState(settings.containsKey(COMPLETED_KEY), settings.containsKey(LISTED_KEY), units);
  }

  /**
   * Records the units listed, none walked yet, then that they were listed: a
   * run stopped before the last write lists them again.
   *
   * @param units the units' keys
   */
  public void list(Collection<String> units) {
    units.forEach(unit -> save(unit, UpgradeUnitProgress.NOT_WALKED));
    settingService.set(Context.GLOBAL, SCOPE, LISTED_KEY, SettingValue.create(Boolean.TRUE.toString()));
  }

  /**
   * @param unit a unit's key
   * @param progress its progress
   */
  public void save(String unit, UpgradeUnitProgress progress) {
    settingService.set(Context.GLOBAL, SCOPE, unit, SettingValue.create(format(progress)));
  }

  /**
   * Writes the completion marker, then removes every other key: a later run
   * reads the marker alone, and a key whose removal fails is left beside it,
   * logged, read by no run.
   *
   * @param units the units' keys
   */
  public void complete(Collection<String> units) {
    settingService.set(Context.GLOBAL, SCOPE, COMPLETED_KEY, SettingValue.create(Boolean.TRUE.toString()));
    for (String key : units) {
      remove(key);
    }
    remove(LISTED_KEY);
  }

  static String format(UpgradeUnitProgress progress) {
    return WALKED + progress.walked() + SEPARATOR + REINDEXED + progress.reindexed() + SEPARATOR + FAILED
        + String.join(ID_SEPARATOR, new TreeSet<>(progress.failedIds()));
  }

  /**
   * @return the unit's progress, or a unit not walked for a value this class
   *         did not write, which the next walk handles in full
   */
  static UpgradeUnitProgress parse(String key, SettingValue<?> setting) {
    Object value = setting == null ? null : setting.getValue();
    String[] fields = value == null ? new String[0] : String.valueOf(value).split(SEPARATOR, -1);
    if (fields.length != 3 || !fields[0].startsWith(WALKED) || !fields[1].startsWith(REINDEXED)
        || !fields[2].startsWith(FAILED)) {
      LOG.warn("The progress of unit {} cannot be read ({}): the unit is walked in full", key, value);
      return UpgradeUnitProgress.NOT_WALKED;
    }
    String ids = fields[2].substring(FAILED.length());
    Set<String> failedIds = StringUtils.isEmpty(ids) ? Set.of()
                                                     : Arrays.stream(ids.split(ID_SEPARATOR)).collect(Collectors.toSet());
    return new UpgradeUnitProgress(Boolean.parseBoolean(fields[0].substring(WALKED.length())),
                                   failedIds,
                                   Boolean.parseBoolean(fields[1].substring(REINDEXED.length())));
  }

  private void remove(String key) {
    try {
      settingService.remove(Context.GLOBAL, SCOPE, key);
    } catch (RuntimeException e) {
      LOG.warn("The upgrade step's progress key {} could not be removed, the completion marker standing beside it", key, e);
    }
  }

}
