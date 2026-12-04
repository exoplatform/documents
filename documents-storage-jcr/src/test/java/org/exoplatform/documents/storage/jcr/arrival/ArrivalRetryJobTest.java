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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Constructor;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

import org.exoplatform.documents.storage.jcr.constant.ArrivalRetryRunStatus;
import org.exoplatform.documents.storage.jcr.model.ArrivalRetryRun;

@ExtendWith(MockitoExtension.class)
class ArrivalRetryJobTest {

  @Mock
  private ArrivalRetryService  retryService;

  @Mock
  private ExecutorService      executor;

  /** The runs submitted to the executor, not run until a test runs them */
  private final List<Runnable> submitted = new ArrayList<>();

  @BeforeEach
  void setUp() {
    lenient().doAnswer(invocation -> submitted.add(invocation.getArgument(0))).when(executor).execute(any());
  }

  @Test
  void testTheDefaultAndAValidCronAreUsed() {
    assertEquals(ArrivalRetryJob.DEFAULT_EXPRESSION, job(ArrivalRetryJob.DEFAULT_EXPRESSION).getCronExpression());
    assertEquals("0 0/5 * ? * *", job("0 0/5 * ? * *").getCronExpression());
  }

  /**
   * The ERROR is the administrator's only sign that the cron was replaced by
   * the default: it names the property and the value. Kills its removal.
   */
  @Test
  void testACronSpringRefusesFallsBackToTheDefaultLoggingIt() throws Throwable {
    for (String refused : List.of("every quarter", "0 0/15 * * *")) {
      List<ILoggingEvent> errors = logged(ArrivalRetryJob.class,
                                          Level.ERROR,
                                          () -> assertEquals(ArrivalRetryJob.DEFAULT_EXPRESSION, job(refused).getCronExpression()));
      assertEquals(1, errors.size());
      assertTrue(errors.get(0).getFormattedMessage().contains(ArrivalRetryJob.EXPRESSION_PROPERTY));
      assertTrue(errors.get(0).getFormattedMessage().contains(refused));
    }
  }

  @Test
  void testACronThatNeverFiresFallsBackToTheDefaultLoggingIt() throws Throwable {
    // 30 February: valid for the parser, no next time
    List<ILoggingEvent> errors = logged(ArrivalRetryJob.class,
                                        Level.ERROR,
                                        () -> assertEquals(ArrivalRetryJob.DEFAULT_EXPRESSION,
                                                           job("0 0 0 30 2 ?").getCronExpression()));
    assertEquals(1, errors.size());
    assertTrue(errors.get(0).getFormattedMessage().contains(ArrivalRetryJob.EXPRESSION_PROPERTY));
    assertTrue(errors.get(0).getFormattedMessage().contains("0 0 0 30 2 ?"));
  }

  @Test
  void testTheJobRegistersOneCronTaskThatSubmitsTheRun() throws Exception {
    ArrivalRetryJob job = job("0 0/5 * ? * *");
    ScheduledTaskRegistrar registrar = new ScheduledTaskRegistrar();

    job.configureTasks(registrar);

    List<CronTask> tasks = registrar.getCronTaskList();
    assertEquals(1, tasks.size());
    assertEquals("0 0/5 * ? * *", tasks.get(0).getExpression());
    tasks.get(0).getRunnable().run();
    assertEquals(1, submitted.size());
  }

  @Test
  void testNoRunIsSubmittedWhileOneIsInProgress() throws Exception {
    ArrivalRetryJob job = job(ArrivalRetryJob.DEFAULT_EXPRESSION);

    job.submit();
    job.submit();
    assertEquals(1, submitted.size());

    submitted.get(0).run();
    job.submit();
    assertEquals(2, submitted.size());
  }

  @Test
  void testARejectedSubmissionLetsTheNextPeriodSubmit() {
    ArrivalRetryJob job = job(ArrivalRetryJob.DEFAULT_EXPRESSION);
    doThrow(new RejectedExecutionException("stopped")).doAnswer(invocation -> submitted.add(invocation.getArgument(0)))
                                                      .when(executor)
                                                      .execute(any());

    job.submit();
    job.submit();

    assertEquals(1, submitted.size());
  }

  @Test
  void testWithNothingRecordedTheRunBeginsNoRequest() throws Exception {
    ArrivalRetryJob job = spy(job(ArrivalRetryJob.DEFAULT_EXPRESSION));
    when(retryService.hasRecords()).thenReturn(false);

    job.run();

    verify(job, never()).runInRequest();
    verify(retryService, never()).retry();
  }

  @Test
  void testWithARecordTheRunRetriesInARequestAndAFailureLetsTheNextPeriodSubmit() throws Exception {
    ArrivalRetryJob job = spy(job(ArrivalRetryJob.DEFAULT_EXPRESSION));
    when(retryService.hasRecords()).thenReturn(true);
    doAnswer(invocation -> {
      job.retry();
      return null;
    }).when(job).runInRequest();
    when(retryService.retry()).thenThrow(new IllegalStateException("store down"))
                              .thenReturn(ArrivalRetryRun.of(ArrivalRetryRunStatus.LOCK_HELD));

    job.submit();
    submitted.get(0).run();
    job.submit();
    submitted.get(1).run();

    verify(job, times(2)).runInRequest();
    verify(retryService, times(2)).retry();
  }

  @Test
  void testTheExecutorStopsWithTheContext() {
    job(ArrivalRetryJob.DEFAULT_EXPRESSION).destroy();
    verify(executor).shutdownNow();
  }

  /**
   * The framework, not a test, registers the job: a test that calls
   * configureTasks by hand passes with the annotations removed. Kills the
   * {@code @Configuration}-removed and {@code @EnableScheduling}-removed
   * mutants, and a property name or default changed on the constructor.
   */
  @Test
  void testTheJobIsAConfigurationThatEnablesSchedulingAndReadsItsProperty() throws Exception {
    assertTrue(ArrivalRetryJob.class.isAnnotationPresent(Configuration.class));
    assertTrue(ArrivalRetryJob.class.isAnnotationPresent(EnableScheduling.class));
    Constructor<ArrivalRetryJob> constructor = ArrivalRetryJob.class.getConstructor(ArrivalRetryService.class, String.class);
    Parameter expression = constructor.getParameters()[1];
    assertEquals("${documents.ArrivalRetryJob.expression:0 0/15 * ? * *}", expression.getAnnotation(Value.class).value());
  }

  private ArrivalRetryJob job(String expression) {
    return new ArrivalRetryJob(retryService, expression, executor);
  }


  /**
   * @return the events logged at the level given by the class given while the
   *         action ran
   */
  private static List<ILoggingEvent> logged(Class<?> loggingClass, Level level, Executable action) throws Throwable {
    Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    root.addAppender(appender);
    try {
      action.execute();
    } finally {
      root.detachAppender(appender);
    }
    return appender.list.stream()
                        .filter(event -> event.getLevel() == level && event.getLoggerName().equals(loggingClass.getName()))
                        .toList();
  }

}
