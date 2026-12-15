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

import bisq.common.processing.HandleResult;
import bisq.common.processing.ProcessingOutput;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An initializer with a completion condition reports its result once a saved checkpoint satisfies the condition,
 * also when that takes several lane turns.
 */
class ProcessingLaneCompletionConditionTest extends ProcessingLaneCounterFixture {
    private static final Initialize START = new Initialize(new Action("start"));

    private static Fixture fixtureWhichSends(String messageId) {
        var fixture = new Fixture();
        // Finished once the first input and its outgoing message are no longer pending.
        fixture.completionCondition = Optional.of(checkpoint ->
                checkpoint.pendingInputs().isEmpty() && checkpoint.pendingEffects().isEmpty());
        fixture.handler = (snapshot, work) -> applied(snapshot, work.input() instanceof Action
                ? new ProcessingOutput<>(List.of(send(messageId)), List.of()) : emptyOutput());
        return fixture;
    }

    @Test
    void aConditionMetInTheFirstTurnCompletesTheInitializerAtOnce() throws Exception {
        var fixture = fixtureWhichSends("first");
        var initialized = fixture.lane.submit(START);
        fixture.executor.runAll();

        assertInstanceOf(ProcessingSummary.Applied.class, awaitProcessingSummary(initialized));
        assertEquals(List.of(send("first")), fixture.executed);
        assertTrue(fixture.retryTasks.isEmpty());
    }

    @Test
    void theInitializerWaitsAcrossTurnsUntilTheRetriedSendIsSaved() throws Exception {
        var fixture = fixtureWhichSends("first");
        fixture.onEffect = effect -> { throw new IllegalStateException("Send unavailable"); };
        var initialized = fixture.lane.submit(START);
        fixture.executor.runAll();

        assertFalse(initialized.isDone());
        assertEquals(List.of(send("first")), fixture.lastSaved().pendingEffects());

        // Another input's turn does not complete the initializer while the send is still pending.
        var other = fixture.lane.submit(new Message("other"));
        fixture.executor.runAll();
        assertInstanceOf(SubmissionResult.Pending.class, await(other));
        assertFalse(initialized.isDone());

        fixture.onEffect = effect -> {};
        fixture.retryTasks.getLast().task().run();
        fixture.executor.runAll();

        assertInstanceOf(ProcessingSummary.Applied.class, awaitProcessingSummary(initialized));
        assertEquals(List.of(send("first")), fixture.executed);
        assertTrue(fixture.lastSaved().pendingEffects().isEmpty());
    }

    @Test
    void aSendWhoseRemovalIsNotSavedKeepsTheInitializerWaiting() throws Exception {
        var fixture = fixtureWhichSends("first");
        var failNextSave = new AtomicBoolean();
        fixture.onEffect = effect -> failNextSave.set(true);
        fixture.onSave = checkpoint -> {
            if (failNextSave.getAndSet(false)) {
                throw new IllegalStateException("Disk unavailable");
            }
        };
        var initialized = fixture.lane.submit(START);
        fixture.executor.runAll();

        // The condition holds in memory, but the saved checkpoint still has the message.
        assertFalse(initialized.isDone());
        assertEquals(List.of(send("first")), fixture.lastSaved().pendingEffects());

        fixture.retryTasks.getLast().task().run();
        fixture.executor.runAll();

        assertInstanceOf(ProcessingSummary.Applied.class, awaitProcessingSummary(initialized));
        assertEquals(List.of(send("first")), fixture.executed);
    }

    @Test
    void aFailureOfTheFirstInputInALaterTurnFailsTheInitializer() throws Exception {
        var fixture = fixtureWhichSends("first");
        var processingFailure = new IllegalStateException("Operation failed");
        fixture.handler = (snapshot, work) -> new HandleResult.Failed<>(new Counter(1, true),
                emptyOutput(), processingFailure);
        var failInitialSave = new AtomicBoolean(true);
        fixture.onSave = checkpoint -> {
            if (failInitialSave.getAndSet(false)) {
                throw new IllegalStateException("Disk unavailable");
            }
        };
        var initialized = fixture.lane.submit(START);
        fixture.executor.runAll();

        assertFalse(initialized.isDone());
        assertTrue(fixture.attempted.isEmpty());

        fixture.retryTasks.getLast().task().run();
        fixture.executor.runAll();

        assertInstanceOf(ProcessingSummary.Failed.class, awaitProcessingSummary(initialized));
        assertSame(processingFailure, failure(initialized));
        assertEquals(new Counter(1, true), fixture.lastSaved().snapshot());
    }

    @Test
    void shutdownReleasesAWaitingInitializer() throws Exception {
        var fixture = fixtureWhichSends("first");
        fixture.onEffect = effect -> { throw new IllegalStateException("Send unavailable"); };
        var initialized = fixture.lane.submit(START);
        fixture.executor.runAll();
        assertFalse(initialized.isDone());

        var stopped = fixture.lane.shutdown();
        fixture.executor.runAll();
        await(stopped);

        assertInstanceOf(RejectedExecutionException.class, failure(initialized));
        assertEquals(List.of(send("first")), fixture.lastSaved().pendingEffects());
    }

    @Test
    void anAbortReleasesAWaitingInitializerWithTheAbortCause() throws Exception {
        var fixture = fixtureWhichSends("first");
        fixture.onEffect = effect -> { throw new IllegalStateException("Send unavailable"); };
        var initialized = fixture.lane.submit(START);
        fixture.executor.runAll();
        assertFalse(initialized.isDone());

        var error = new AssertionError("Handler failed");
        fixture.handler = (snapshot, work) -> { throw error; };
        var aborting = fixture.lane.submit(new Message("abort"));
        fixture.executor.runAll();

        assertSame(error, failure(aborting));
        assertTrue(fixture.lane.isClosed());
        assertSame(error, failure(initialized));
    }

    @Test
    void aConditionWhichThrowsFailsTheInitializerOnce() throws Exception {
        var fixture = fixtureWhichSends("first");
        var conditionFailure = new IllegalStateException("Condition failed");
        fixture.completionCondition = Optional.of(checkpoint -> { throw conditionFailure; });
        var initialized = fixture.lane.submit(START);
        fixture.executor.runAll();

        assertSame(conditionFailure, failure(initialized));
        // The entity continues. A later turn completes normally.
        var next = fixture.lane.submit(new Message("next"));
        fixture.executor.runAll();
        assertInstanceOf(SubmissionResult.Completed.class, await(next));
        assertFalse(fixture.lane.isClosed());
    }
}
