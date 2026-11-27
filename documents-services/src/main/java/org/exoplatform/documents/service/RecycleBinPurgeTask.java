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
package org.exoplatform.documents.service;

import org.apache.commons.lang3.StringUtils;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import io.meeds.spring.kernel.ClusterTaskScheduler;

/**
 * Starts the daily run of the Recycle Bins when its hour comes, on one node of
 * the cluster. It decides nothing: what the run does is
 * {@link RecycleBinService#purgeExpired()}.
 * <p>
 * The run is a job of the cluster, named after {@link #run()}: a version that
 * renames or removes that method ships an upgrade plugin that removes the job
 * {@value #JOB_NAME}, as {@link ClusterTaskScheduler} describes.
 */
@Configuration
@EnableScheduling
public class RecycleBinPurgeTask {

  static final String             DEFAULT_CRON = "0 0 2 * * *";

  /** The name of the job of the cluster that starts the run. */
  static final String             JOB_NAME     = "org.exoplatform.documents.service.RecycleBinPurgeTask.run";

  private static final Log        LOG          = ExoLogger.getLogger(RecycleBinPurgeTask.class);

  private final RecycleBinService recycleBinService;

  public RecycleBinPurgeTask(RecycleBinService recycleBinService) {
    this.recycleBinService = recycleBinService;
  }

  /**
   * Starts the daily run. Its hour is read from the property
   * documents.recycleBin.purge.cron by {@link #readCron(String)}.
   */
  @Scheduled(cron = "#{T(org.exoplatform.documents.service.RecycleBinPurgeTask).readCron('${documents.recycleBin.purge.cron:}')}",
             scheduler = ClusterTaskScheduler.NAME)
  public void run() {
    recycleBinService.purgeExpired();
  }

  /**
   * @param configuredCron the value of the property, blank when it is not set
   * @return the schedule of the daily run: the one configured, or 02:00 when
   *         none is, or when the one configured is no schedule, which a
   *         warning then names
   */
  public static String readCron(String configuredCron) {
    if (StringUtils.isBlank(configuredCron)) {
      return DEFAULT_CRON;
    }
    if (!CronExpression.isValidExpression(configuredCron.trim())) {
      LOG.warn("The property documents.recycleBin.purge.cron, '{}', is not a schedule: the daily run of the Recycle Bins starts at '{}'",
               configuredCron,
               DEFAULT_CRON);
      return DEFAULT_CRON;
    }
    return configuredCron.trim();
  }

}
