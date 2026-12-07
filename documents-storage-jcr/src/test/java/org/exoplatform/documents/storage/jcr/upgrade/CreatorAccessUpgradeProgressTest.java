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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.documents.storage.jcr.model.CreatorAccessUpgradeState;
import org.exoplatform.documents.storage.jcr.model.UpgradeUnitProgress;

@ExtendWith(MockitoExtension.class)
class CreatorAccessUpgradeProgressTest {

  @Mock
  private SettingService settingService;

  /**
   * A unit's progress reads back as it was written: walked, reindexed, and its
   * failed ids. Mutants: a field dropped or swapped in the format.
   */
  @Test
  void testAUnitsProgressReadsBackAsWritten() {
    UpgradeUnitProgress progress = new UpgradeUnitProgress(true, Set.of("a1", "b2"), false);

    assertEquals(progress, CreatorAccessUpgradeProgress.parse("drive:team",
                                                              SettingValue.create(CreatorAccessUpgradeProgress.format(progress))));
    assertEquals(UpgradeUnitProgress.DONE,
                 CreatorAccessUpgradeProgress.parse("drive:team",
                                                    SettingValue.create(CreatorAccessUpgradeProgress.format(UpgradeUnitProgress.DONE))));
    assertEquals(UpgradeUnitProgress.NOT_WALKED,
                 CreatorAccessUpgradeProgress.parse("drive:team",
                                                    SettingValue.create(CreatorAccessUpgradeProgress.format(UpgradeUnitProgress.NOT_WALKED))));
  }

  /** A value this class did not write is read as a unit to walk in full. */
  @Test
  void testAValueItCannotReadIsAUnitToWalkInFull() {
    assertEquals(UpgradeUnitProgress.NOT_WALKED, CreatorAccessUpgradeProgress.parse("drive:team", SettingValue.create("done")));
    assertEquals(UpgradeUnitProgress.NOT_WALKED, CreatorAccessUpgradeProgress.parse("drive:team", null));
  }

  /**
   * The scope is read in one read of Context.GLOBAL; the marker, the listed
   * key and each unit are told apart. Mutants: the marker or the listed key
   * read as a unit.
   */
  @Test
  void testTheScopeIsReadWhole() {
    Map<String, SettingValue> stored = new HashMap<>();
    stored.put(CreatorAccessUpgradeProgress.LISTED_KEY, SettingValue.create("true"));
    stored.put("trash", SettingValue.create(CreatorAccessUpgradeProgress.format(UpgradeUnitProgress.NOT_WALKED)));
    stored.put("drive:team", SettingValue.create(CreatorAccessUpgradeProgress.format(UpgradeUnitProgress.DONE)));
    when(settingService.getSettingsByContextAndScope(Context.GLOBAL.getName(),
                                                     Context.GLOBAL.getId(),
                                                     CreatorAccessUpgradeProgress.SCOPE.getName(),
                                                     CreatorAccessUpgradeProgress.SCOPE.getId())).thenReturn(stored);

    CreatorAccessUpgradeState state = new CreatorAccessUpgradeProgress(settingService).read();

    assertFalse(state.completed());
    assertTrue(state.listed());
    assertEquals(List.of("drive:team", "trash"), List.copyOf(state.units().keySet()));
    assertTrue(state.units().get("drive:team").isDone());
  }

  @Test
  void testAnEmptyScopeIsNoProgressAndTheMarkerIsCompleted() {
    when(settingService.getSettingsByContextAndScope(any(), any(), any(), any())).thenReturn(null,
                                                                                             Map.of(CreatorAccessUpgradeProgress.COMPLETED_KEY,
                                                                                                    SettingValue.create("true")));
    CreatorAccessUpgradeProgress progress = new CreatorAccessUpgradeProgress(settingService);

    CreatorAccessUpgradeState empty = progress.read();
    CreatorAccessUpgradeState completed = progress.read();

    assertFalse(empty.completed());
    assertFalse(empty.listed());
    assertTrue(empty.units().isEmpty());
    assertTrue(completed.completed());
    assertTrue(completed.units().isEmpty());
  }

  /** A failed read is never taken for an absent record: it throws. */
  @Test
  void testAFailedReadThrows() {
    IllegalStateException failure = new IllegalStateException("store down");
    when(settingService.getSettingsByContextAndScope(any(), any(), any(), any())).thenThrow(failure);

    assertSame(failure, assertThrows(IllegalStateException.class, () -> new CreatorAccessUpgradeProgress(settingService).read()));
  }

  /**
   * The units are written before the listed key, so that a listing stopped
   * half way is listed again. Mutant: the listed key written first.
   */
  @Test
  void testTheUnitsAreWrittenBeforeTheyAreMarkedListed() {
    new CreatorAccessUpgradeProgress(settingService).list(List.of("drive:team", "trash"));

    InOrder order = inOrder(settingService);
    order.verify(settingService).set(eq(Context.GLOBAL), eq(CreatorAccessUpgradeProgress.SCOPE), eq("drive:team"), any());
    order.verify(settingService).set(eq(Context.GLOBAL), eq(CreatorAccessUpgradeProgress.SCOPE), eq("trash"), any());
    order.verify(settingService)
         .set(eq(Context.GLOBAL), eq(CreatorAccessUpgradeProgress.SCOPE), eq(CreatorAccessUpgradeProgress.LISTED_KEY), any());
  }

  /**
   * The marker is written before every other key is removed, and a removal
   * that fails stops nothing. Mutants: the marker written last; a removal
   * failure thrown.
   */
  @Test
  void testCompletionWritesTheMarkerThenRemovesTheRest() {
    doThrow(new IllegalStateException("store down")).when(settingService)
                                                     .remove(Context.GLOBAL, CreatorAccessUpgradeProgress.SCOPE, "drive:team");

    new CreatorAccessUpgradeProgress(settingService).complete(List.of("drive:team", "trash"));

    InOrder order = inOrder(settingService);
    order.verify(settingService)
         .set(eq(Context.GLOBAL), eq(CreatorAccessUpgradeProgress.SCOPE), eq(CreatorAccessUpgradeProgress.COMPLETED_KEY), any());
    order.verify(settingService).remove(Context.GLOBAL, CreatorAccessUpgradeProgress.SCOPE, "drive:team");
    order.verify(settingService).remove(Context.GLOBAL, CreatorAccessUpgradeProgress.SCOPE, "trash");
    verify(settingService).remove(Context.GLOBAL, CreatorAccessUpgradeProgress.SCOPE, CreatorAccessUpgradeProgress.LISTED_KEY);
  }

}
