/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */


package bisq.common.processing.lane;

import bisq.common.processing.EffectRefusedException;
import bisq.common.processing.HandleResult;
import bisq.common.processing.ProcessingOutput;
import bisq.common.processing.ProtocolLogMessage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An effect which the executor refuses for good is not retried: the lane removes it. Only a refusal on the first
 * attempt after a handler produced the effect proves that the effect was not performed. The processor then decides
 * whether the refusal ends business work, and the lane saves that failure in the same checkpoint as the removal.
 */
class ProcessingLaneRefusedEffectTest extends ProcessingLaneCounterFixture {
    private static final RuntimeException REFUSAL_FAILURE = new IllegalStateException("The receiver is banned");

    // The action sends "request". The executor refuses every message whose id is in refusedIds.
    private static Fixture fixtureWhichRefuses(String... refusedIds) {
        var fixture = new Fixture();
        fixture.handler = (snapshot, work) -> applied(snapshot, work.input() instanceof Action
                ? new ProcessingOutput<>(List.of(send("request")), List.of()) : emptyOutput());
        List<String> refused = List.of(refusedIds);
        fixture.onEffect = effect -> {
            if (refused.stream().anyMatch(id -> effect.equals(send(id)))) {
                throw new EffectRefusedException("Refused", REFUSAL_FAILURE);
            }
        };
        return fixture;
    }

    // Fails the counter and sends "report" when "request" is refused; drops every other refused effect.
    private static void failOnRefusedRequest(Fixture fixture) {
        fixture.refusalHandler = (snapshot, effect) -> effect.equals(send("request"))
                ? Optional.of(new HandleResult.Failed<>(new Counter(snapshot.count(), true),
                new ProcessingOutput<>(List.of(send("report")), List.of()),
                REFUSAL_FAILURE))
                : Optional.empty();
    }

    @Test
    void aDroppedRefusalRemovesTheEffectWithoutARetry() throws Exception {
        var fixture = fixtureWhichRefuses("request");
        fixture.initialize();

        var submitted = fixture.lane.submit(new Action("take"));
        fixture.executor.runAll();

        assertInstanceOf(ProcessingSummary.Applied.class, awaitProcessingSummary(submitted));
        assertEquals(List.of(send("request")), fixture.refused);
        assertTrue(fixture.executed.isEmpty());
        assertTrue(fixture.lastSaved().pendingEffects().isEmpty());
        assertTrue(fixture.retryTasks.isEmpty());
    }

    @Test
    void theRemovalAndTheFailureAreSavedInOneWrite() throws Exception {
        var fixture = fixtureWhichRefuses("request");
        failOnRefusedRequest(fixture);
        fixture.initialize();

        fixture.lane.submit(new Action("take"));
        fixture.executor.runAll();

        // The first checkpoint without the request already has the failed counter and the report.
        var withoutRequest = fixture.saved.stream()
                .filter(checkpoint -> checkpoint.snapshot().count() == 1)
                .filter(checkpoint -> !checkpoint.pendingEffects().contains(send("request")))
                .findFirst()
                .orElseThrow();
        assertEquals(new Counter(1, true), withoutRequest.snapshot());
        assertEquals(List.of(send("report")), withoutRequest.pendingEffects());
        // The report from the failure is sent in the same turn.
        assertEquals(List.of(send("report")), fixture.executed);
        assertEquals(new Checkpoint<>(new Counter(1, true), List.of(), List.of(), List.of()), fixture.lastSaved());
    }

    @Test
    void aFailedSaveRetriesOnlyTheWrite() throws Exception {
        var fixture = fixtureWhichRefuses("request");
        failOnRefusedRequest(fixture);
        var requestAttempts = new ArrayList<Object>();
        var refuse = fixture.onEffect;
        fixture.onEffect = effect -> {
            if (effect.equals(send("request"))) {
                requestAttempts.add(effect);
            }
            refuse.accept(effect);
        };
        var failNextFailedSave = new AtomicBoolean(true);
        fixture.onSave = checkpoint -> {
            if (checkpoint.snapshot().failed() && failNextFailedSave.getAndSet(false)) {
                throw new IllegalStateException("Disk unavailable");
            }
        };
        fixture.initialize();

        var submitted = fixture.lane.submit(new Action("take"));
        fixture.executor.runAll();

        assertInstanceOf(SubmissionResult.Pending.class, await(submitted));
        assertTrue(fixture.lastSaved().pendingEffects().contains(send("request")));

        fixture.retryTasks.getLast().task().run();
        fixture.executor.runAll();

        // Neither the request nor the refusal decision is repeated; only the write is.
        assertEquals(1, requestAttempts.size());
        assertEquals(List.of(send("request")), fixture.refused);
        assertEquals(new Checkpoint<>(new Counter(1, true), List.of(), List.of(), List.of()), fixture.lastSaved());
        assertEquals(List.of(send("report")), fixture.executed);
    }

    @Test
    void aRefusalOfTheFailuresOwnOutputIsHandledInTheSameTurn() throws Exception {
        var fixture = fixtureWhichRefuses("request", "report");
        failOnRefusedRequest(fixture);
        fixture.initialize();

        fixture.lane.submit(new Action("take"));
        fixture.executor.runAll();

        assertEquals(List.of(send("request"), send("report")), fixture.refused);
        assertTrue(fixture.executed.isEmpty());
        assertEquals(new Checkpoint<>(new Counter(1, true), List.of(), List.of(), List.of()), fixture.lastSaved());
        assertTrue(fixture.retryTasks.isEmpty());
    }

    @Test
    void aWaitingInitializerFailsWithTheFailureOfARefusal() {
        var fixture = fixtureWhichRefuses("request");
        failOnRefusedRequest(fixture);
        fixture.completionCondition = Optional.of(checkpoint ->
                checkpoint.pendingInputs().isEmpty() && checkpoint.pendingEffects().isEmpty());

        var initialized = fixture.lane.submit(new Initialize(new Action("take")));
        fixture.executor.runAll();

        assertSame(REFUSAL_FAILURE, failure(initialized));
        assertEquals(new Counter(1, true), fixture.lastSaved().snapshot());
    }

    @Test
    void theLogsOfTheStepAreDroppedOnlyWhenTheRefusalEndsTheWork() {
        for (boolean refusalEndsTheWork : List.of(true, false)) {
            var fixture = fixtureWhichRefuses("request");
            if (refusalEndsTheWork) {
                failOnRefusedRequest(fixture);
            }
            var logs = new ArrayList<ProtocolLogMessage>();
            fixture.onLog = logs::add;
            var log = new ProtocolLogMessage.Shared(new ProtocolLogMessage.Text("Request sent"));
            fixture.handler = (snapshot, work) -> applied(snapshot, work.input() instanceof Action
                    ? new ProcessingOutput<>(List.of(send("request"), log), List.of()) : emptyOutput());
            fixture.initialize();

            fixture.lane.submit(new Action("take"));
            fixture.executor.runAll();

            assertEquals(refusalEndsTheWork ? List.of() : List.of(log), logs);
        }
    }

    @Test
    void theFailureGoesToTheSubmissionWhichProducedTheRefusedEffect() {
        var fixture = fixtureWhichRefuses("request");
        failOnRefusedRequest(fixture);
        fixture.completionCondition = Optional.of(checkpoint ->
                checkpoint.pendingInputs().isEmpty() && checkpoint.pendingEffects().isEmpty());
        // The initializer waits, because its first input is paused.
        var first = new Action("paused");
        fixture.pauseRule = first::equals;
        var initialized = fixture.lane.submit(new Initialize(first));
        fixture.executor.runAll();
        assertFalse(initialized.isDone());

        // Another command produces the request which the executor refuses.
        var command = fixture.lane.submit(new Action("other"));
        fixture.executor.runAll();

        assertSame(REFUSAL_FAILURE, failure(command));
        assertFalse(initialized.isDone());
    }

    @Test
    void theLogsOfTheFailureWaitForItsSave() {
        var fixture = fixtureWhichRefuses("request");
        var log = new ProtocolLogMessage.Shared(new ProtocolLogMessage.Text("Work ended"));
        fixture.refusalHandler = (snapshot, effect) -> Optional.of(new HandleResult.Failed<>(
                new Counter(snapshot.count(), true),
                new ProcessingOutput<>(List.of(log), List.of()),
                REFUSAL_FAILURE));
        var logs = new ArrayList<ProtocolLogMessage>();
        fixture.onLog = logs::add;
        var failNextFailedSave = new AtomicBoolean(true);
        fixture.onSave = checkpoint -> {
            if (checkpoint.snapshot().failed() && failNextFailedSave.getAndSet(false)) {
                throw new IllegalStateException("Disk unavailable");
            }
        };
        fixture.initialize();

        fixture.lane.submit(new Action("take"));
        fixture.executor.runAll();

        // The failure is not saved yet, so its log is not written.
        assertFalse(fixture.lastSaved().snapshot().failed());
        assertTrue(logs.isEmpty());

        fixture.retryTasks.getLast().task().run();
        fixture.executor.runAll();

        assertTrue(fixture.lastSaved().snapshot().failed());
        assertEquals(List.of(log), logs);
    }

    @Test
    void theTimerOfTheFailureStartsAfterItsSave() {
        var fixture = fixtureWhichRefuses("request");
        var timer = new Timer("deadline", NOW.plusSeconds(60), new Notification());
        fixture.refusalHandler = (snapshot, effect) -> effect.equals(send("request"))
                ? Optional.of(new HandleResult.Failed<>(new Counter(snapshot.count(), true),
                new ProcessingOutput<>(List.of(send("report")), List.of(), List.of(timer)),
                REFUSAL_FAILURE))
                : Optional.empty();
        var savedDeadlinesWhenTheTimerStarts = new ArrayList<Object>();
        fixture.onSchedule = () -> savedDeadlinesWhenTheTimerStarts.add(fixture.lastSaved().scheduledInputs());
        fixture.initialize();

        fixture.lane.submit(new Action("take"));
        fixture.executor.runAll();

        // In the same turn the lane has saved the deadline, then started its timer and sent the message.
        assertEquals(List.of(timer), fixture.lastSaved().scheduledInputs());
        assertEquals(List.of(List.of(timer)), savedDeadlinesWhenTheTimerStarts);
        assertEquals(1, fixture.timerTasks.size());
        assertEquals(List.of(send("report")), fixture.executed);
    }

    @Test
    void aRefusalAfterAFailedAttemptOnlyDropsTheEffect() throws Exception {
        var fixture = new Fixture();
        failOnRefusedRequest(fixture);
        fixture.handler = (snapshot, work) -> applied(snapshot, work.input() instanceof Action
                ? new ProcessingOutput<>(List.of(send("request")), List.of()) : emptyOutput());
        fixture.initialize();
        // The first attempt fails after the executor was called, so the request may have been performed.
        fixture.onEffect = effect -> { throw new IllegalStateException("Send unavailable"); };
        var submitted = fixture.lane.submit(new Action("take"));
        fixture.executor.runAll();
        assertInstanceOf(SubmissionResult.Pending.class, await(submitted));

        fixture.onEffect = effect -> { throw new EffectRefusedException("Refused", REFUSAL_FAILURE); };
        fixture.retryTasks.getLast().task().run();
        fixture.executor.runAll();

        // The processor is not asked, and the entity does not fail.
        assertTrue(fixture.refused.isEmpty());
        assertEquals(new Checkpoint<>(new Counter(1, false), List.of(), List.of(), List.of()), fixture.lastSaved());
    }

    @Test
    void aRefusalOfARestoredEffectOnlyDropsIt() throws Exception {
        var fixture = fixtureWhichRefuses("request");
        failOnRefusedRequest(fixture);
        var checkpoint = new Checkpoint<Counter, CounterInput>(new Counter(1, false),
                List.of(), List.of(send("request")), List.of());
        var lane = fixture.restoreLane(checkpoint, fixture.executor);

        var resumed = lane.resume();
        fixture.executor.runAll();

        // Before the restart, the request may have been performed.
        assertEquals(new Counter(1, false), await(resumed));
        assertTrue(fixture.refused.isEmpty());
        assertTrue(fixture.lastSaved().pendingEffects().isEmpty());
    }
}
