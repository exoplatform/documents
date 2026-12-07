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

import javax.jcr.RepositoryException;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.upgrade.UpgradeProductPlugin;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.documents.storage.jcr.constant.CreatorAccessUpgradeRunStatus;
import org.exoplatform.documents.storage.jcr.model.CreatorAccessUpgradeRun;

/**
 * Runs, once and asynchronously after startup, the upgrade step that removes
 * the creators' own access from the documents already in the spaces (55581,
 * The upgrade step (TR-U4)), through {@link CreatorAccessUpgradeService}. It
 * keeps the base gates: run once, on a version change. A run that does not
 * complete every unit, finds the lock held or loses it throws, so that the
 * upgrade service records no execution, logs the exception and runs the step
 * again at the next startup (commons ledger
 * an-upgrade-plugin-that-returns-over-swallowed-failures-is-recorded-as-done);
 * a startup whose version equals the one stored before the failed run does not
 * run it again (UpgradeProductPlugin's version gate). A run that finds the
 * completion marker an earlier run left returns normally and is recorded.
 */
public class CreatorAccessUpgradePlugin extends UpgradeProductPlugin {

  public CreatorAccessUpgradePlugin(SettingService settingService, InitParams initParams) {
    super(settingService, initParams);
  }

  @Override
  public void processUpgrade(String oldVersion, String newVersion) {
    CreatorAccessUpgradeRun run;
    try {
      run = getUpgradeService().runAsUpgrade();
    } catch (RepositoryException e) {
      throw new IllegalStateException("The upgrade step that removes the creators' own access could not take its lock "
          + "or read the repository (the spaces' drives or the trash's failed nodes): this run changed no document, and "
          + "the step runs again at the next startup", e);
    }
    CreatorAccessUpgradeRunStatus status = run.status();
    if (status != CreatorAccessUpgradeRunStatus.COMPLETED && status != CreatorAccessUpgradeRunStatus.ALREADY_COMPLETED) {
      throw new IllegalStateException("The upgrade step that removes the creators' own access did not complete (" + status
          + ", " + run.written() + " node(s) written, " + run.failed()
          + " failed, named in the log): it runs again at the next startup");
    }
  }

  protected CreatorAccessUpgradeService getUpgradeService() {
    return CommonsUtils.getService(CreatorAccessUpgradeService.class);
  }

}
