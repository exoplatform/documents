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

import java.time.ZonedDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.CronExpression;

import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryRunStatus;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * Runs the arrival retry between startups (55581, The retry of a failed
 * arrival, R19-2), on the cron {@value #EXPRESSION_PROPERTY}, read when Spring
 * has the job register its task: a value Spring's cron parser refuses, or one
 * that gives no next time (30 February), is logged at ERROR and the default
 * used, so that a typo never stops the documents context, as a refused
 * {@code @Scheduled} placeholder would. The task only submits the run to the
 * job's own single-thread executor, and none while a run is in progress
 * there: the context's scheduler thread, shared with the other jobs, never
 * waits on a retry. A run asks first whether a failure is recorded, and stops
 * there, taking no lock, when none is; otherwise it runs the retry inside a
 * request lifecycle it begins on the portal container, as the upgrade service
 * runs an asynchronous plugin.
 */
@Configuration
@EnableScheduling
public class ArrivalRetryJob implements SchedulingConfigurer, DisposableBean {

  public static final String         EXPRESSION_PROPERTY = "documents.ArrivalRetryJob.expression";

  public static final String         DEFAULT_EXPRESSION  = "0 0/15 * ? * *";

  private static final Log           LOG                 = ExoLogger.getLogger(ArrivalRetryJob.class);

  private final ArrivalRetryService  retryService;

  private final String               expression;

  private final ExecutorService      executor;

  private final AtomicBoolean        running             = new AtomicBoolean();

  @Autowired
  public ArrivalRetryJob(ArrivalRetryService retryService,
                         @Value("${" + EXPRESSION_PROPERTY + ":" + DEFAULT_EXPRESSION + "}") String expression) {
    this(retryService, expression, Executors.newSingleThreadExecutor(runnable -> {
      Thread thread = new Thread(runnable, "DocumentArrivalRetry");
      thread.setDaemon(true);
      return thread;
    }));
  }

  ArrivalRetryJob(ArrivalRetryService retryService, String expression, ExecutorService executor) {
    this.retryService = retryService;
    this.expression = expression;
    this.executor = executor;
  }

  @Override
  public void configureTasks(ScheduledTaskRegistrar registrar) {
    registrar.addCronTask(this::submit, getCronExpression());
  }

  @Override
  public void destroy() {
    executor.shutdownNow();
  }

  /**
   * @return the configured cron, or the default when Spring's parser refuses
   *         it or it gives no next time
   */
  String getCronExpression() {
    if (!CronExpression.isValidExpression(expression)) {
      LOG.error("The value '{}' of {} is not a cron expression: the default '{}' is used",
                expression,
                EXPRESSION_PROPERTY,
                DEFAULT_EXPRESSION);
      return DEFAULT_EXPRESSION;
    }
    if (CronExpression.parse(expression).next(ZonedDateTime.now()) == null) {
      LOG.error("The value '{}' of {} gives no next time: the default '{}' is used",
                expression,
                EXPRESSION_PROPERTY,
                DEFAULT_EXPRESSION);
      return DEFAULT_EXPRESSION;
    }
    return expression;
  }

  /**
   * Submits a run to the job's executor, none while one is in progress.
   */
  void submit() {
    if (!running.compareAndSet(false, true)) {
      LOG.debug("A retry of the failed arrivals is in progress, this period submits none");
      return;
    }
    try {
      executor.execute(this::run);
    } catch (RejectedExecutionException e) {
      running.set(false);
      LOG.debug("The retry of the failed arrivals was not submitted, its executor is stopped", e);
    }
  }

  void run() {
    try {
      if (!retryService.hasRecords()) {
        return;
      }
      runInRequest();
    } catch (Exception e) {
      LOG.error("The retry of the failed arrivals failed, the next period tries again", e);
    } finally {
      running.set(false);
    }
  }

  /**
   * Runs the retry inside a request lifecycle begun on the portal container.
   */
  void runInRequest() throws Exception { // NOSONAR the run logs whatever its retry throws
    PortalContainer container = PortalContainer.getInstance();
    ExoContainerContext.setCurrentContainer(container);
    RequestLifeCycle.begin(container);
    try {
      retry();
    } finally {
      RequestLifeCycle.end();
    }
  }

  void retry() throws Exception { // NOSONAR the run logs whatever its retry throws
    if (retryService.retry().status() == ArrivalRetryRunStatus.LOCK_HELD) {
      LOG.debug("Another run of the retry of the failed arrivals holds its lock, this period writes nothing");
    }
  }

}
