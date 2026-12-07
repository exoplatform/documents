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
package org.exoplatform.documents.storage.jcr.model;

import java.util.Map;

/**
 * The upgrade step's progress as one read of its settings scope gives it.
 *
 * @param completed whether a run completed every unit, which leaves nothing
 *          else in the scope
 * @param listed whether the units were listed, which a run does once
 * @param units the progress of each listed unit, by its key
 */
public record CreatorAccessUpgradeState(boolean completed, boolean listed, Map<String, UpgradeUnitProgress> units) {
}
