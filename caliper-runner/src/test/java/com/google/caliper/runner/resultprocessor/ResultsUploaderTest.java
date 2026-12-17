/*
 * Copyright (C) 2026 Google Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.caliper.runner.resultprocessor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.caliper.model.Trial;
import com.google.caliper.runner.config.ResultProcessorConfig;
import com.google.common.base.Optional;
import com.google.gson.Gson;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/** Unit tests for {@link ResultsUploader}. */
@RunWith(JUnit4.class)
public final class ResultsUploaderTest {

  private static ResultProcessorConfig newConfig() {
    return new ResultProcessorConfig.Builder()
        .className(ResultsUploader.class.getName())
        .addOption("url", "https://caliper.googleplex.com/")
        .build();
  }

  @Test
  public void processTrial_succeedsFirstAttempt_doesNotSleep() {
    StringWriter out = new StringWriter();
    List<Long> sleepMillis = new ArrayList<>();
    RecordingUploadHandler handler = new RecordingUploadHandler(true);

    try (ResultsUploader uploader =
        new TestResultsUploader(new PrintWriter(out), handler, sleepMillis::add)) {
      uploader.processTrial(Trial.DEFAULT);
    }

    assertEquals(1, handler.attempts);
    assertEquals(Collections.emptyList(), sleepMillis);
    assertTrue(
        out.toString().contains("https://caliper.googleplex.com/runs/" + Trial.DEFAULT.run().id()));
    assertFalse(out.toString().contains("failed to upload"));
  }

  @Test
  public void processTrial_transientFailures_retriesWithExponentialBackoff() {
    StringWriter out = new StringWriter();
    List<Long> sleepMillis = new ArrayList<>();
    RecordingUploadHandler handler = new RecordingUploadHandler(false, false, true);

    try (ResultsUploader uploader =
        new TestResultsUploader(new PrintWriter(out), handler, sleepMillis::add)) {
      uploader.processTrial(Trial.DEFAULT);
    }

    assertEquals(3, handler.attempts);
    assertEquals(Arrays.asList(1000L, 2000L), sleepMillis);
    assertTrue(
        out.toString().contains("https://caliper.googleplex.com/runs/" + Trial.DEFAULT.run().id()));
    assertFalse(out.toString().contains("failed to upload"));
  }

  @Test
  public void processTrial_allAttemptsFail_exhaustsRetriesAndReportsFailure() {
    StringWriter out = new StringWriter();
    List<Long> sleepMillis = new ArrayList<>();
    RecordingUploadHandler handler = new RecordingUploadHandler(false, false, false, false, true);

    try (ResultsUploader uploader =
        new TestResultsUploader(new PrintWriter(out), handler, sleepMillis::add)) {
      uploader.processTrial(Trial.DEFAULT);
    }

    assertEquals(4, handler.attempts);
    assertEquals(Arrays.asList(1000L, 2000L, 4000L), sleepMillis);
    assertFalse(out.toString().contains("/runs/"));
    assertTrue(out.toString().contains("Some trials failed to upload."));
  }

  @Test
  public void processTrial_interruptedDuringBackoff_stopsRetryingAndPreservesInterrupt() {
    StringWriter out = new StringWriter();
    RecordingUploadHandler handler = new RecordingUploadHandler(false, true);

    try (ResultsUploader uploader =
        new TestResultsUploader(
            new PrintWriter(out),
            handler,
            millis -> {
              throw new InterruptedException("stop");
            })) {
      uploader.processTrial(Trial.DEFAULT);
    } finally {
      assertTrue(Thread.interrupted());
    }

    assertEquals(1, handler.attempts);
    assertTrue(out.toString().contains("Some trials failed to upload."));
  }

  private static final class TestResultsUploader extends ResultsUploader {
    TestResultsUploader(PrintWriter stdout, UploadHandler handler, Sleeper sleeper) {
      super(stdout, new Gson(), handler, newConfig(), sleeper);
    }
  }

  private static final class RecordingUploadHandler implements ResultsUploader.UploadHandler {
    private final boolean[] outcomes;
    private int attempts;

    RecordingUploadHandler(boolean... outcomes) {
      this.outcomes = outcomes;
    }

    @Override
    public boolean upload(
        URI uri, String content, String mediaType, Optional<UUID> apiKey, Trial trial) {
      boolean outcome = attempts < outcomes.length && outcomes[attempts];
      attempts++;
      return outcome;
    }
  }
}
