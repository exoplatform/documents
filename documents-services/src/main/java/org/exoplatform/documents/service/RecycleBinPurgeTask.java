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

import java.util.Set;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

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

  /** The property that sets the schedule of the daily run. */
  static final String             CRON_PROPERTY = "exo.documents.recycleBin.purge.cron";

  /** The macros of a daily schedule, which Spring and the scheduler of the cluster both read as 0 0 0 * * *. */
  private static final Set<String> DAILY_MACROS = Set.of("@daily", "@midnight");

  /** One value of a field of a schedule: no list, range, step or wildcard. */
  private static final Pattern     ONE_VALUE    = Pattern.compile("\\d{1,2}");

  private static final Log        LOG          = ExoLogger.getLogger(RecycleBinPurgeTask.class);

  private final RecycleBinService recycleBinService;

  public RecycleBinPurgeTask(RecycleBinService recycleBinService) {
    this.recycleBinService = recycleBinService;
  }

  /**
   * Starts the daily run, on the schedule {@link #recycleBinPurgeCron(Environment)}
   * reads.
   */
  @Scheduled(cron = "#{@recycleBinPurgeCron}", scheduler = ClusterTaskScheduler.NAME)
  public void run() {
    recycleBinService.purgeExpired();
  }

  /**
   * The schedule of the daily run, read once from the property
   * {@value #CRON_PROPERTY}. The value is read here, never set in an
   * expression, where a quote it held would end the expression. The method is
   * static: {@link #run()} reads the schedule while this class is still in
   * creation, and the platform refuses a bean that needs it then.
   */
  @Bean
  public static String recycleBinPurgeCron(Environment environment) {
    return readCron(environment.getProperty(CRON_PROPERTY, ""));
  }

  /**
   * @param configuredCron the value of the property, blank when it is not set
   * @return the schedule of the daily run: the one configured, or 02:00 when
   *         none is, or when the one configured does not start the run once
   *         a day, which a warning then names
   */
  private static String readCron(String configuredCron) {
    if (StringUtils.isBlank(configuredCron)) {
      return DEFAULT_CRON;
    }
    // Spring reads fields separated by spaces, and spaces only.
    String cron = String.join(" ", configuredCron.trim().split("\\s+"));
    if (!isDailySchedule(cron)) {
      LOG.warn("The property exo.documents.recycleBin.purge.cron, '{}', is not a schedule the daily run of the Recycle Bins takes"
          + " ('<seconds> <minutes> <hours> * * *', @daily or @midnight): it starts at '{}'",
               configuredCron,
               DEFAULT_CRON);
      return DEFAULT_CRON;
    }
    return cron;
  }

  /**
   * Whether a schedule starts the run once a day: @daily, @midnight, or one
   * second, one minute and one hour followed by * * *. Spring, which reads
   * the schedule of the run, and Quartz, which the scheduler of the cluster
   * translates it to (the same fields followed by * * ?) and which refuses
   * the run at the start of the platform otherwise, both take these.
   */
  private static boolean isDailySchedule(String cron) {
    if (DAILY_MACROS.contains(cron)) {
      return true;
    }
    String[] fields = cron.split("\\s+");
    return fields.length == 6 && isOneValue(fields[0], 59) && isOneValue(fields[1], 59) && isOneValue(fields[2], 23)
        && "*".equals(fields[3]) && "*".equals(fields[4]) && "*".equals(fields[5]);
  }

  /** Whether a field of a schedule is one value, from 0 to a maximum. */
  private static boolean isOneValue(String field, int max) {
    return ONE_VALUE.matcher(field).matches() && Integer.parseInt(field) <= max;
  }

}
