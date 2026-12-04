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
package org.exoplatform.documents.storage.jcr.arrival;

import javax.jcr.RepositoryException;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.upgrade.UpgradePluginExecutionContext;
import org.exoplatform.commons.upgrade.UpgradeProductPlugin;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryRunStatus;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * Runs the arrival retry at each startup while a failure is recorded (55581,
 * The retry of a failed arrival, R18-5), asynchronously and not run once. Its
 * three-argument {@link #shouldProceedToUpgrade} answers whether a failure is
 * recorded, which bypasses the version and run-once gates on purpose (commons
 * ledger three-arg-should-proceed-override-bypasses-every-base-gate): a
 * restart with an unchanged version retries too, and with nothing recorded the
 * plugin does not run. A run that finds the lock held, or loses it, throws, so
 * that the upgrade service logs it and the next startup tries again.
 */
public class ArrivalRetryUpgradePlugin extends UpgradeProductPlugin {

  private static final Log     LOG = ExoLogger.getLogger(ArrivalRetryUpgradePlugin.class);

  private final SettingService settingService;

  public ArrivalRetryUpgradePlugin(SettingService settingService, InitParams initParams) {
    super(settingService, initParams);
    this.settingService = settingService;
  }

  /**
   * @return true when a failure is recorded, and when the read fails, the run
   *         asking again
   */
  @Override
  public boolean shouldProceedToUpgrade(String newVersion,
                                        String previousGroupVersion,
                                        UpgradePluginExecutionContext previousUpgradePluginExecution) {
    try {
      return ArrivalRetryService.hasRecords(settingService);
    } catch (RuntimeException e) {
      LOG.error("Whether a failed arrival is recorded could not be read: the retry runs and asks again", e);
      return true;
    }
  }

  @Override
  public void processUpgrade(String oldVersion, String newVersion) {
    ArrivalRetryRunStatus status;
    try {
      status = getRetryService().retry().status();
    } catch (RepositoryException e) {
      throw new IllegalStateException("The lock of the retry of the failed arrivals could not be taken", e);
    }
    if (status == ArrivalRetryRunStatus.LOCK_HELD || status == ArrivalRetryRunStatus.LOCK_LOST) {
      throw new IllegalStateException("The retry of the failed arrivals did not run to its end (" + status
          + "): the next startup or the job tries again");
    }
  }

  protected ArrivalRetryService getRetryService() {
    return CommonsUtils.getService(ArrivalRetryService.class);
  }

}
