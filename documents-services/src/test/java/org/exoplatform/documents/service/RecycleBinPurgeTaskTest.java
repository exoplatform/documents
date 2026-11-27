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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.quartz.JobDataMap;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.scheduling.SchedulingAwareRunnable;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import org.exoplatform.services.scheduler.JobInfo;
import org.exoplatform.services.scheduler.JobSchedulerService;

import io.meeds.spring.kernel.ClusterTaskScheduler;

import jakarta.annotation.PreDestroy;

/**
 * When the daily run of the Recycle Bins starts, on which scheduler, and that
 * it does nothing else than start it. A Spring context reads the class as the
 * platform's does; the scheduler of the cluster is replaced by one that only
 * records what it is given.
 */
class RecycleBinPurgeTaskTest {

  private static final String     PROPERTY          = "documents.recycleBin.purge.cron";

  private final RecycleBinService recycleBinService = mock(RecycleBinService.class);

  private final TaskScheduler     clusterScheduler  = mock(TaskScheduler.class);

  @Test
  void thePlatformFindsTheServiceAndItsSettingAndStopsThePurgeWithIt() throws Exception {
    assertNotNull(RecycleBinServiceImpl.class.getAnnotation(Service.class));
    assertNotNull(RecycleBinRetentionSetting.class.getAnnotation(Component.class));
    assertNotNull(RecycleBinServiceImpl.class.getDeclaredMethod("stopPurge").getAnnotation(PreDestroy.class));
  }

  @Test
  void theDailyRunIsAJobOfTheClusterThatStartsThePurgeAndNothingElse() {
    try (AnnotationConfigApplicationContext context = start(null)) {
      ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
      verify(clusterScheduler).schedule(task.capture(), any(Trigger.class));

      // What the scheduler of the cluster takes: a method that names it, its
      // job named after the method, the same on every node.
      SchedulingAwareRunnable scheduled = assertInstanceOf(SchedulingAwareRunnable.class, task.getValue());
      assertEquals(ClusterTaskScheduler.NAME, scheduled.getQualifier());
      assertEquals(RecycleBinPurgeTask.JOB_NAME, scheduled.toString());

      verifyNoInteractions(recycleBinService);
      scheduled.run();
      verify(recycleBinService).purgeExpired();
    }
  }

  @Test
  void theSchedulerOfTheClusterRegistersTheDailyRunAsTheJobNamedAfterIt() throws Exception {
    JobSchedulerService jobSchedulerService = mock(JobSchedulerService.class);
    try (AnnotationConfigApplicationContext context = start(null, new ClusterTaskScheduler(() -> jobSchedulerService))) {
      ArgumentCaptor<JobInfo> job = ArgumentCaptor.forClass(JobInfo.class);
      ArgumentCaptor<String> quartzCron = ArgumentCaptor.forClass(String.class);
      verify(jobSchedulerService).addCronJob(job.capture(), quartzCron.capture(), any(JobDataMap.class));
      assertEquals(RecycleBinPurgeTask.JOB_NAME, job.getValue().getJobName());
      assertEquals(JobSchedulerService.RUNTIME_JOB_GROUP, job.getValue().getGroupName());
      assertEquals("0 0 2 * * ?", quartzCron.getValue());
    }
  }

  @Test
  void theDailyRunStartsAtTwoUnlessAScheduleIsConfigured() {
    assertEquals("0 0 2 * * *", scheduledCron(null));
    assertEquals("0 0 2 * * *", scheduledCron(" "));
    assertEquals("0 30 3 * * *", scheduledCron("0 30 3 * * *"));
    assertEquals("0 30 3 * * *", scheduledCron(" 0 30 3 * * * "));
  }

  @Test
  void aConfiguredScheduleThatIsNoneLeavesTheDailyRunAtTwoAndThePlatformStarts() {
    assertEquals("0 0 2 * * *", scheduledCron("every night"));
    assertEquals("0 0 2 * * *", scheduledCron("0 0 25 * * *"));
  }

  private String scheduledCron(String configuredCron) {
    org.mockito.Mockito.clearInvocations(clusterScheduler);
    try (AnnotationConfigApplicationContext context = start(configuredCron)) {
      ArgumentCaptor<Trigger> trigger = ArgumentCaptor.forClass(Trigger.class);
      verify(clusterScheduler).schedule(any(Runnable.class), trigger.capture());
      return assertInstanceOf(CronTrigger.class, trigger.getValue()).getExpression();
    }
  }

  private AnnotationConfigApplicationContext start(String configuredCron) {
    return start(configuredCron, clusterScheduler);
  }

  private AnnotationConfigApplicationContext start(String configuredCron, TaskScheduler scheduler) {
    AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    if (configuredCron != null) {
      context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(PROPERTY, configuredCron)));
    }
    context.registerBean(RecycleBinService.class, () -> recycleBinService);
    context.registerBean(ClusterTaskScheduler.NAME, TaskScheduler.class, () -> scheduler);
    context.register(RecycleBinPurgeTask.class);
    context.refresh();
    return context;
  }

}
