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

package bisq.trade.mu_sig.protocol.execution.seller_as_taker;

import bisq.common.data.ByteArray;
import bisq.common.observable.map.HashMapObserver;
import bisq.common.processing.Effect;
import bisq.common.processing.EffectRefusedException;
import bisq.common.processing.PersistableEffect;
import bisq.common.processing.Processor;
import bisq.common.processing.SendMessage;
import bisq.common.statemachine.Event;
import bisq.common.statemachine.StateMachineSnapshot;
import bisq.common.util.ExceptionUtil;
import bisq.i18n.Res;
import bisq.network.SendMessageResult;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.persistence.Persistence;
import bisq.support.mediation.mu_sig.MuSigMediationOpenedMessage;
import bisq.trade.TradeRole;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.grpc.MusigGrpcClient;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.MuSigTradeReadModel;
import bisq.trade.mu_sig.MuSigTradeRecord;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.protocol.MuSigFailureCategory;
import bisq.trade.mu_sig.protocol.MuSigProtocol.Flow;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import bisq.trade.mu_sig.protocol.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeProcessor;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.mu_sig.protocol.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.AccountPayloadReceived;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.DepositTxConfirmed;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.Failed;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.Init;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.NonceSharesAndPartialSignaturesCreated;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.PaymentInitiatedMessageReceived;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.PaymentReceiptConfirmed;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.SellerForceClosedTrade;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.TradeClosed;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.TradeInitialized;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState;
import bisq.trade.mu_sig.protocol.execution.ObserveDepositTxConfirmation;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationState;
import bisq.trade.protobuf.PubKeySharesRequest;
import bisq.trade.protobuf.PubKeySharesResponse;
import bisq.trade.protobuf.SubscribeTxConfirmationStatusRequest;
import bisq.trade.protobuf.TxConfirmationStatus;
import bisq.user.banned.UserProfileBannedException;
import bisq.user.profile.UserProfile;
import io.grpc.Context;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import static bisq.trade.mu_sig.MuSigTradeServiceTestSupport.executionState;
import static bisq.trade.mu_sig.MuSigTradeServiceTestSupport.restoreTrade;
import static bisq.trade.mu_sig.MuSigTradeServiceTestSupport.runNextRetry;
import static bisq.trade.mu_sig.MuSigTradeServiceTestSupport.savedRecord;
import static bisq.trade.mu_sig.MuSigTradeServiceTestSupport.serviceWithCapturedTimers;
import static bisq.trade.mu_sig.MuSigTradeServiceTestSupport.serviceWithClock;
import static bisq.trade.mu_sig.MuSigTradeServiceTestSupport.submitMessage;
import static bisq.trade.mu_sig.MuSigTradeServiceTestSupport.takeNextRetry;
import static bisq.trade.mu_sig.MuSigTradeServiceTestSupport.whenExecutionState;
import static bisq.trade.mu_sig.MuSigTradeServiceTestSupport.whenReadModel;
import static bisq.trade.mu_sig.MuSigTradeTestFactory.initializeTrade;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MuSigTradeServiceTest extends MuSigSellerAsTakerFixture {
    private final ConcurrentLinkedQueue<Effect> serviceEffects = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<String> serviceLogs = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<String> effectThreads = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<String> logThreads = new ConcurrentLinkedQueue<>();
    private BiConsumer<String, Effect> onEffect = (tradeId, effect) -> {};
    private final List<Runnable> timers = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Runnable> retries = new LinkedBlockingQueue<>();
    private final MuSigTradeService service = serviceWithCapturedTimers(services, grpcClient, serviceClock, timers, retries);

    @BeforeEach
    void initialize() throws Exception {
        var networkService = services.getNetworkService();
        doAnswer(invocation -> {
            var effect = new SendMessage<>(invocation.getArgument(0), invocation.getArgument(1));
            serviceEffects.add(effect);
            effectThreads.add(Thread.currentThread().getName());
            onEffect.accept(TRADE_ID, effect);
            return CompletableFuture.completedFuture(new SendMessageResult());
        }).when(networkService).confidentialSend(any(), any(), any());
        var channels = services.getChatService().getMuSigOpenTradeChannelService();
        doAnswer(invocation -> {
            assertSame(channel, invocation.getArgument(1));
            serviceLogs.add(invocation.getArgument(0));
            logThreads.add(Thread.currentThread().getName());
            return CompletableFuture.completedFuture(null);
        }).when(channels).sendTradeLogMessage(anyString(), any());
        service.initialize().get(10, TimeUnit.SECONDS);
    }

    @AfterEach
    void shutdown() {
        service.shutdown().join();
    }

    @Test
    void initializationPublishesAReadModelAndRunsTheFirstStep() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(blockingStub().initTrade(any())).thenAnswer(invocation -> {
            entered.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            return PubKeySharesResponse.getDefaultInstance();
        });
        var command = initializeTrade(muSigContract, myIdentity, myAccountPayload);
        takeOfferDate.set(TAKE_OFFER_DATE + 1_000);
        var preparation = initializeTrade(service, command);
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            var readModel = await(whenReadModel(service, TRADE_ID));
            assertInstanceOf(Init.class, executionState(service, TRADE_ID));
            assertFalse(preparation.isDone());
            release.countDown();
            var created = await(preparation);
            assertEquals(TAKE_OFFER_DATE, created.getContract().getTakeOfferDate());
            assertEquals(TRADE_ID, created.getId());
            assertInstanceOf(TradeInitialized.class, created.getExecution().state());
            assertInstanceOf(TradeInitialized.class, executionState(service, TRADE_ID));
            assertSame(readModel, service.getTradeReadModel(TRADE_ID));
            assertSame(created, savedRecord(service, TRADE_ID).trade());
            verify(blockingStub(), times(1)).initTrade(any());
        } finally {
            release.countDown();
        }
    }

    @Test
    void readModelObserversCannotOvertakeTheInitialSave() throws Exception {
        var initialSave = new CompletableFuture<Void>();
        var saveStarted = new CountDownLatch(1);
        Persistence<?> persistence = service.getPersistence();
        when(persistence.persistAsync(any()))
                .thenAnswer(invocation -> {
                    saveStarted.countDown();
                    return initialSave;
                })
                .thenReturn(CompletableFuture.completedFuture(null));
        var models = new ConcurrentLinkedQueue<MuSigTradeReadModel>();
        var confirmation = new AtomicReference<CompletableFuture<Void>>();
        var pin = service.getTradeReadModels().addObserver(new HashMapObserver<>() {
            @Override
            public void put(String tradeId, MuSigTradeReadModel readModel) {
                models.add(readModel);
                confirmation.set(service.onDepositTxConfirmed(tradeId));
            }
        });
        try {
            var preparation = initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload));
            var readModel = await(whenReadModel(service, TRADE_ID));
            assertEquals(List.of(readModel), List.copyOf(models));
            assertTrue(saveStarted.await(10, TimeUnit.SECONDS));
            assertFalse(confirmation.get().isDone());
            verify(blockingStub(), never()).initTrade(any());

            initialSave.complete(null);
            await(confirmation.get());
            assertInstanceOf(TradeInitialized.class, executionState(service, TRADE_ID));
            assertEquals(List.of(readModel), List.copyOf(models));
            assertSame(readModel, service.getTradeReadModels().get(TRADE_ID));

            var existing = new ConcurrentLinkedQueue<MuSigTradeReadModel>();
            var latePin = service.getTradeReadModels().addObserver(new HashMapObserver<>() {
                @Override
                public void put(String tradeId, MuSigTradeReadModel model) {
                    existing.add(model);
                }
            });
            try {
                assertEquals(List.of(readModel), List.copyOf(existing));
            } finally {
                latePin.unbind();
            }
        } finally {
            initialSave.complete(null);
            pin.unbind();
        }
    }

    @Test
    void chatSetupFailureIsClearedAfterASuccessfulRetry() throws Exception {
        var channels = services.getChatService().getMuSigOpenTradeChannelService();
        var failure = new IllegalStateException("Chat write failed");
        when(channels.getPersistence().persistAsync(any()))
                .thenReturn(CompletableFuture.failedFuture(failure))
                .thenReturn(CompletableFuture.completedFuture(null));

        var preparation = initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload));
        var retry = takeNextRetry(retries);
        assertFalse(preparation.isDone());
        var readModel = service.getTradeReadModel(TRADE_ID);
        assertEquals(Optional.of("Chat write failed"), readModel.getPreparationError());
        assertTrue(readModel.getPersistenceError().isEmpty());
        assertInstanceOf(Init.class, executionState(service, TRADE_ID));
        verify(blockingStub(), never()).initTrade(any());

        var errorAtHandoff = preparation.thenApply(ignored -> readModel.getPreparationError());
        retry.run();
        assertEquals(Optional.empty(), await(errorAtHandoff));
        assertEquals(TRADE_ID, await(preparation).getId());

        assertInstanceOf(TradeInitialized.class, executionState(service, TRADE_ID));
        verify(blockingStub(), times(1)).initTrade(any());
    }

    @Test
    void initialCheckpointFailureIsReportedOnlyAsPersistenceError() throws Exception {
        var failure = new IllegalStateException("Trade write failed");
        Persistence<?> persistence = service.getPersistence();
        when(persistence.persistAsync(any()))
                .thenReturn(CompletableFuture.failedFuture(failure))
                .thenReturn(CompletableFuture.completedFuture(null));

        var preparation = initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload));
        var retry = takeNextRetry(retries);
        assertFalse(preparation.isDone());
        var readModel = service.getTradeReadModel(TRADE_ID);
        assertEquals(Optional.of("Trade write failed"), readModel.getPersistenceError());
        assertTrue(readModel.getPreparationError().isEmpty());
        verify(blockingStub(), never()).initTrade(any());

        var errorAtHandoff = preparation.thenApply(ignored -> readModel.getPersistenceError());
        retry.run();
        assertEquals(Optional.empty(), await(errorAtHandoff));
        assertEquals(TRADE_ID, await(preparation).getId());

        assertTrue(readModel.getPreparationError().isEmpty());
        assertInstanceOf(TradeInitialized.class, executionState(service, TRADE_ID));
    }

    @Test
    void initialSendingFailureDoesNotBecomeAPreparationError() throws Exception {
        var failure = new IllegalStateException("Send failed");
        onEffect = (tradeId, effect) -> {
            throw failure;
        };

        var preparation = initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload));
        var retry = takeNextRetry(retries);
        assertFalse(preparation.isDone());
        var readModel = service.getTradeReadModel(TRADE_ID);
        assertInstanceOf(TradeInitialized.class, executionState(service, TRADE_ID));
        assertTrue(readModel.getPreparationError().isEmpty());
        assertTrue(readModel.getPersistenceError().isEmpty());
        var pendingMessage = savedRecord(service, TRADE_ID).pendingEffects().getFirst();

        onEffect = (tradeId, effect) -> {};
        retry.run();
        assertEquals(TRADE_ID, await(preparation).getId());
        assertEquals(List.of(pendingMessage, pendingMessage), List.copyOf(serviceEffects));
        verify(blockingStub(), times(1)).initTrade(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aFailedSaveAfterTheHandlerKeepsTheOriginalTakeWaiting(boolean afterHandoff) throws Exception {
        var failNextSave = new AtomicBoolean();
        when(blockingStub().initTrade(any())).thenAnswer(invocation -> {
            failNextSave.set(!afterHandoff);
            return PubKeySharesResponse.getDefaultInstance();
        });
        if (afterHandoff) {
            onEffect = (tradeId, effect) -> failNextSave.set(true);
        }
        Persistence<?> persistence = service.getPersistence();
        when(persistence.persistAsync(any())).thenAnswer(invocation -> failNextSave.getAndSet(false)
                ? CompletableFuture.failedFuture(new IllegalStateException("Trade write failed"))
                : CompletableFuture.completedFuture(null));

        var preparation = initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload));
        var retry = takeNextRetry(retries);
        assertFalse(preparation.isDone());
        assertEquals(afterHandoff ? 1 : 0, serviceEffects.size());

        retry.run();
        assertEquals(TRADE_ID, await(preparation).getId());
        assertEquals(1, serviceEffects.size());
        var send = assertInstanceOf(SendMessage.class, serviceEffects.element());
        var request = assertInstanceOf(SetupTradeMessage_A.class, send.message());
        assertEquals(TRADE_ID, request.getTradeId());
        assertTrue(savedRecord(service, TRADE_ID).pendingEffects().isEmpty());
        verify(blockingStub(), times(1)).initTrade(any());
    }

    @Test
    void aFailedFirstStepIsReportedOnlyAfterItsFailureIsSaved() throws Exception {
        var failNextSave = new AtomicBoolean(true);
        var backendFailure = new IllegalStateException("Backend unavailable");
        when(blockingStub().initTrade(any())).thenAnswer(invocation -> {
            failNextSave.set(true);
            throw backendFailure;
        });
        Persistence<?> persistence = service.getPersistence();
        when(persistence.persistAsync(any())).thenAnswer(invocation -> failNextSave.getAndSet(false)
                ? CompletableFuture.failedFuture(new IllegalStateException("Trade write failed"))
                : CompletableFuture.completedFuture(null));

        var preparation = service.initializeTrade(initializeTrade(muSigContract, myIdentity, myAccountPayload));
        // Retry the initial save first. The handler then runs and the write of its failure also fails.
        runNextRetry(retries);
        var retry = takeNextRetry(retries);
        assertFalse(preparation.isDone());
        assertInstanceOf(Init.class, executionState(service, TRADE_ID));
        assertTrue(service.getTradeReadModel(TRADE_ID).getMyFailure().isPresent());

        retry.run();
        var thrown = assertThrows(ExecutionException.class, () -> await(preparation));
        assertInstanceOf(MuSigProtocolException.class, thrown.getCause());
        assertSame(backendFailure, ExceptionUtil.getRootCause(thrown));
        assertInstanceOf(Failed.class, executionState(service, TRADE_ID));
        verify(blockingStub(), times(1)).initTrade(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aBanOnTheFirstSendAttemptEndsTheTake(boolean rejectionWriteFails) throws Exception {
        var banned = new AtomicBoolean();
        var bans = services.getUserService().getBannedUserService();
        when(bans.isUserProfileBanned(peerNetworkId)).thenAnswer(invocation -> banned.get());
        // Write 1 saves the new trade, write 2 the prepared request, write 3 the rejection.
        var writes = new AtomicInteger();
        Persistence<?> persistence = service.getPersistence();
        when(persistence.persistAsync(any())).thenAnswer(invocation -> {
            int write = writes.incrementAndGet();
            if (write == 2) {
                // The maker gets banned while the prepared request is written.
                banned.set(true);
            }
            return write == 3 && rejectionWriteFails
                    ? CompletableFuture.failedFuture(new IllegalStateException("Trade write failed"))
                    : CompletableFuture.completedFuture(null);
        });

        var preparation = service.initializeTrade(initializeTrade(muSigContract, myIdentity, myAccountPayload));
        if (rejectionWriteFails) {
            var retry = takeNextRetry(retries);
            // The confirmation waits for the write: the saved trade still has the request.
            assertFalse(preparation.isDone());
            var unsaved = savedRecord(service, TRADE_ID);
            assertInstanceOf(TradeInitialized.class, unsaved.trade().getExecution().state());
            assertEquals(1, unsaved.pendingEffects().size());
            // Lifting the ban does not reopen the take: the retry repeats only the write.
            banned.set(false);
            retry.run();
        }

        var thrown = assertThrows(ExecutionException.class, () -> await(preparation));
        var ban = assertInstanceOf(UserProfileBannedException.class, thrown.getCause());
        assertEquals(peerNetworkId.getId(), ban.getUserProfileId());
        var saved = savedRecord(service, TRADE_ID);
        assertInstanceOf(MuSigTradeState.Failed.class, saved.trade().getState());
        assertInstanceOf(Failed.class, saved.trade().getExecution().state());
        assertTrue(saved.pendingEffects().isEmpty());
        assertEquals(1, service.getTradeReadModels().size());
        // Nothing reaches the maker: no request, no error report and no shared chat message.
        assertTrue(serviceEffects.isEmpty());
        assertTrue(serviceLogs.isEmpty());
        assertTrue(retries.isEmpty());
        verify(blockingStub(), times(1)).initTrade(any());
        // The saved failure is neutral, so a banned taker is not told about the ban.
        var myFailure = service.getTradeReadModel(TRADE_ID).getMyFailure().orElseThrow();
        assertEquals(TradeProtocolFailure.OFFER_NOT_AVAILABLE, myFailure.tradeProtocolFailure());
        assertEquals("The offer is not available", myFailure.errorMessage());
        assertEquals("", myFailure.errorStackTrace());
    }

    // Records a known gap ("New trade initialization" in docs/specifications/trade/mu-sig/input-processing.md):
    // after an ordinary send error the next attempt is a retry, and a ban on a retry only removes the request. Bisq
    // does not tell where the error occurred.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aBanOnARetryOnlyRemovesTheRequest(boolean networkCallThrows) throws Exception {
        var bans = services.getUserService().getBannedUserService();
        if (networkCallThrows) {
            onEffect = (tradeId, effect) -> {
                throw new IllegalStateException("Send failed");
            };
        } else {
            // The local profile check throws before the network call, then finds the ban on the retry.
            when(bans.isUserProfileBanned(peerNetworkId))
                    .thenThrow(new IllegalStateException("Lookup failed"))
                    .thenReturn(true);
        }
        var preparation = initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload));
        var retry = takeNextRetry(retries);
        assertFalse(preparation.isDone());
        if (networkCallThrows) {
            when(bans.isUserProfileBanned(peerNetworkId)).thenReturn(true);
        }

        retry.run();

        assertEquals(TRADE_ID, await(preparation).getId());
        var saved = savedRecord(service, TRADE_ID);
        assertInstanceOf(MuSigTradeState.Active.class, saved.trade().getState());
        assertInstanceOf(TradeInitialized.class, saved.trade().getExecution().state());
        assertTrue(saved.pendingEffects().isEmpty());
        // Network calls of the trade lane for the request, across both attempts.
        assertEquals(networkCallThrows ? 1 : 0, serviceEffects.size());
        // The take step's shared chat messages were posted after the first attempt, although no request went out.
        assertEquals(2, serviceLogs.size());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aBanOnARestoredRequestOnlyRemovesTheRequest(boolean makerReplyIsSaved) throws Exception {
        var queued = recordWithQueuedRequest();
        var restoredRecord = makerReplyIsSaved
                ? new MuSigTradeRecord(queued.trade(), queued.processedEventTypes(), List.of(setupMessage()),
                queued.scheduledEvents(), queued.pendingEffects())
                : queued;
        when(services.getUserService().getBannedUserService().isUserProfileBanned(peerNetworkId)).thenReturn(true);

        var restoredService = serviceWithClock(services, grpcClient, serviceClock);
        try {
            var restored = await(restoreTrade(restoredService, restoredRecord));
            assertInstanceOf(MuSigTradeState.Active.class, restored.getState());
            // A saved maker reply is still applied, as today.
            Class<? extends MuSigTradeExecutionState> expectedState = makerReplyIsSaved
                    ? NonceSharesAndPartialSignaturesCreated.class
                    : TradeInitialized.class;
            assertInstanceOf(expectedState, restored.getExecution().state());
            assertTrue(savedRecord(restoredService, TRADE_ID).pendingEffects().isEmpty());
            // No handoff by the trade lane.
            assertTrue(serviceEffects.isEmpty());
        } finally {
            await(restoredService.shutdown());
        }
    }

    @Test
    void aRestoredRequestIsSentWhenNoBanBlocksIt() throws Exception {
        // As after a crash before a rejection was saved: the request is still on disk, and the ban has lifted.
        var queued = recordWithQueuedRequest();

        var restoredService = serviceWithClock(services, grpcClient, serviceClock);
        try {
            var restored = await(restoreTrade(restoredService, queued));
            assertInstanceOf(TradeInitialized.class, restored.getExecution().state());
            assertTrue(savedRecord(restoredService, TRADE_ID).pendingEffects().isEmpty());
            var send = assertInstanceOf(SendMessage.class, serviceEffects.element());
            assertInstanceOf(SetupTradeMessage_A.class, send.message());
            assertEquals(1, serviceEffects.size());
        } finally {
            await(restoredService.shutdown());
        }
    }

    @Test
    void aBanOnTheFirstSendAttemptAfterARestartEndsTheTake() throws Exception {
        // The saved state before the take step ran: the trade exists, and no request is prepared yet.
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(blockingStub().initTrade(any())).thenAnswer(invocation -> {
            entered.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            return PubKeySharesResponse.getDefaultInstance();
        });
        var preparation = service.initializeTrade(initializeTrade(muSigContract, myIdentity, myAccountPayload));
        assertTrue(entered.await(10, TimeUnit.SECONDS));
        var beforeTakeStep = savedRecord(service, TRADE_ID);
        assertInstanceOf(Init.class, beforeTakeStep.trade().getExecution().state());
        assertTrue(beforeTakeStep.pendingEffects().isEmpty());
        release.countDown();
        await(preparation);
        await(service.shutdown());
        serviceEffects.clear();
        when(services.getUserService().getBannedUserService().isUserProfileBanned(peerNetworkId)).thenReturn(true);

        var restoredService = serviceWithClock(services, grpcClient, serviceClock);
        try {
            var restored = await(restoreTrade(restoredService, beforeTakeStep));
            assertInstanceOf(MuSigTradeState.Failed.class, restored.getState());
            assertInstanceOf(Failed.class, restored.getExecution().state());
            assertTrue(savedRecord(restoredService, TRADE_ID).pendingEffects().isEmpty());
            assertTrue(serviceEffects.isEmpty());
        } finally {
            await(restoredService.shutdown());
        }
    }

    @Test
    void aRefusedTakeOfferRequestIsOnlyDroppedOnceTheTradeHasAdvanced() throws Exception {
        await(service.initializeTrade(initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        PersistableEffect request = assertInstanceOf(SendMessage.class, serviceEffects.element());
        await(submitMessage(service, setupMessage()));
        var advanced = savedRecord(service, TRADE_ID);
        assertInstanceOf(NonceSharesAndPartialSignaturesCreated.class, advanced.trade().getExecution().state());
        @SuppressWarnings({"unchecked", "rawtypes"})
        Processor<StateMachineSnapshot<MuSigTrade<?>, Flow>, Event> processor =
                (Processor) MuSigTradeProcessor.create(services, grpcClient, advanced.trade(), serviceClock);

        var result = processor.handleRefusedEffect(
                new StateMachineSnapshot<>(advanced.trade(), advanced.processedEventTypes()),
                request,
                new EffectRefusedException("Refused", new UserProfileBannedException(peerNetworkId.getId())));

        assertTrue(result.isEmpty());
    }

    // The request was handed to the network, but the write of its removal failed: the last saved state still
    // contains the request. The service is shut down, as before a restart.
    private MuSigTradeRecord recordWithQueuedRequest() throws Exception {
        var failNextSave = new AtomicBoolean();
        onEffect = (tradeId, effect) -> failNextSave.set(true);
        Persistence<?> persistence = service.getPersistence();
        when(persistence.persistAsync(any())).thenAnswer(invocation -> failNextSave.getAndSet(false)
                ? CompletableFuture.failedFuture(new IllegalStateException("Trade write failed"))
                : CompletableFuture.completedFuture(null));
        service.initializeTrade(initializeTrade(muSigContract, myIdentity, myAccountPayload));
        takeNextRetry(retries);
        assertEquals(1, serviceEffects.size());
        var queued = savedRecord(service, TRADE_ID);
        assertEquals(1, queued.pendingEffects().size());
        await(service.shutdown());
        serviceEffects.clear();
        serviceLogs.clear();
        onEffect = (tradeId, effect) -> {};
        return queued;
    }

    @Test
    void shutdownReleasesTheWaitingCallerAndKeepsTheSavedRequest() throws Exception {
        onEffect = (tradeId, effect) -> {
            throw new IllegalStateException("Send failed");
        };
        var preparation = service.initializeTrade(initializeTrade(muSigContract, myIdentity, myAccountPayload));
        takeNextRetry(retries);
        assertFalse(preparation.isDone());
        var saved = savedRecord(service, TRADE_ID);
        assertEquals(1, saved.pendingEffects().size());

        await(service.shutdown());
        assertFailure(RejectedExecutionException.class, preparation);
        assertSame(saved, savedRecord(service, TRADE_ID));
    }

    @Test
    void aReadModelObserverFailureDoesNotFailTradePreparation() throws Exception {
        var pin = service.getTradeReadModels().addObserver(new HashMapObserver<>() {
            @Override
            public void put(String tradeId, MuSigTradeReadModel readModel) {
                throw new IllegalStateException("Observer failed");
            }
        });
        try {
            var preparation = initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload));
            var created = await(preparation);

            assertInstanceOf(TradeInitialized.class, created.getExecution().state());
            assertSame(service.getTradeReadModel(TRADE_ID), service.getTradeReadModels().get(created.getId()));
            assertTrue(service.getTradeReadModel(TRADE_ID).getPreparationError().isEmpty());
            assertSame(created, savedRecord(service, created.getId()).trade());
        } finally {
            pin.unbind();
        }
    }

    @ParameterizedTest
    @CsvSource({"BUY, BUYER_AS_TAKER", "SELL, SELLER_AS_TAKER"})
    void takerRoleComesFromTheOffer(Direction direction, TradeRole role) throws Exception {
        when(muSigContract.getOffer().getTakersDirection()).thenReturn(direction);
        var created = await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        assertEquals(role, created.getMyRole());

        var started = savedRecord(service, created.getId()).trade();
        assertEquals(role, started.getMyRole());
        assertInstanceOf(TradeInitialized.class, started.getExecution().state());
        verify(blockingStub()).initTrade(argThat(request -> request.getMyRole().name().equals(role.name())));
    }

    @Test
    void takingAnOfferCreatesAndStartsTheTradeOnTheWorkerPool() throws Exception {
        var trade = await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));

        assertEquals(TRADE_ID, trade.getId());
        assertEquals(TRADE_ID.substring(0, 8), trade.getShortId());
        assertInstanceOf(TradeInitialized.class, trade.getExecution().state());
        assertTrue(trade.getExecution().data().getMyContractSignature().isPresent());
        var send = assertInstanceOf(SendMessage.class, serviceEffects.element());
        assertInstanceOf(SetupTradeMessage_A.class, send.message());
        assertSame(peerNetworkId, send.receiver());
        assertEquals(List.of(Res.encode("muSig.trade.protocol.logMessage.takeOffer", "someone", "someone", "short"),
                "Taker (as seller) created his pubKeyShares.\nTaker (as seller) sent his pubKeyShares to maker."),
                List.copyOf(serviceLogs));
        verify(services.getChatService().getMuSigOpenTradeChannelService(), times(3)).findChannelByTradeId(TRADE_ID);
        assertTrue(effectThreads.stream().allMatch(name -> name.startsWith("MuSigTradeServiceV2")));
        assertSame(trade, savedRecord(service, TRADE_ID).trade());

        assertInstanceOf(IllegalArgumentException.class, assertThrows(ExecutionException.class,
                () -> await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)))).getCause());
        verify(blockingStub(), times(1)).initTrade(any());
    }

    @Test
    void aMissingChatChannelSkipsLogsWithoutFailingTheTrade() throws Exception {
        var channels = services.getChatService().getMuSigOpenTradeChannelService();
        when(channels.findChannelByTradeId(TRADE_ID)).thenReturn(Optional.of(channel), Optional.empty());
        var trade = await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        assertInstanceOf(TradeInitialized.class, trade.getExecution().state());
        verify(channels, never()).sendTradeLogMessage(anyString(), any());
    }

    @Test
    void aChatLogExceptionDoesNotFailTheTrade() throws Exception {
        var channels = services.getChatService().getMuSigOpenTradeChannelService();
        doThrow(new IllegalStateException("Chat unavailable"))
                .when(channels).sendTradeLogMessage(anyString(), eq(channel));

        var trade = await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));

        assertInstanceOf(TradeInitialized.class, trade.getExecution().state());
        assertTrue(trade.getExecution().data().getMyFailure().isEmpty());
        assertEquals(1, serviceEffects.size());
        verify(channels, times(2)).sendTradeLogMessage(anyString(), eq(channel));
    }

    @Test
    void chatDeliveryDoesNotHoldUpTradeProcessing() throws Exception {
        var delivery = new CompletableFuture<SendMessageResult>();
        var channels = services.getChatService().getMuSigOpenTradeChannelService();
        doReturn(delivery).when(channels).sendTradeLogMessage(anyString(), eq(channel));

        var trade = await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));

        assertInstanceOf(TradeInitialized.class, trade.getExecution().state());
        assertFalse(delivery.isDone());
        verify(channels, times(2)).sendTradeLogMessage(anyString(), eq(channel));
    }

    @Test
    void aSlowTradeDoesNotBlockItsCallerOrAnotherTrade() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(blockingStub().initTrade(any())).thenAnswer(invocation -> {
            PubKeySharesRequest request = invocation.getArgument(0);
            if (request.getTradeId().equals(TRADE_ID)) {
                entered.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS));
            }
            return PubKeySharesResponse.getDefaultInstance();
        });
        var slow = initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload));
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            var sameTradeMessage = submitMessage(service, setupMessage());
            assertFalse(slow.isDone());
            assertFalse(sameTradeMessage.isDone());

            var laterContract = muSigContract(peerAccountPayload);
            when(laterContract.getTakeOfferDate()).thenReturn(TAKE_OFFER_DATE + 1);
            takeOfferDate.set(TAKE_OFFER_DATE + 1);
            var other = initializeTrade(service, initializeTrade(laterContract, myIdentity, myAccountPayload));
            assertInstanceOf(TradeInitialized.class, await(other).getExecution().state());
            assertFalse(slow.isDone());

            release.countDown();
            assertInstanceOf(TradeInitialized.class, await(slow).getExecution().state());
            await(sameTradeMessage);
            assertInstanceOf(NonceSharesAndPartialSignaturesCreated.class,
                    executionState(service, TRADE_ID));
        } finally {
            release.countDown();
        }
    }

    @Test
    void anEarlyPaymentConfirmationFailsAndNeedsANewCommandAfterThePeerMessage() throws Exception {
        completeSetup();
        var before = savedRecord(service, TRADE_ID).trade();

        assertFailure(MuSigProtocolException.class, service.paymentReceiptConfirmed(TRADE_ID));

        assertSame(before, savedRecord(service, TRADE_ID).trade());
        await(submitMessage(service, paymentInitiatedMessage()));
        var paymentInitiated = savedRecord(service, TRADE_ID).trade();
        assertInstanceOf(PaymentInitiatedMessageReceived.class, paymentInitiated.getExecution().state());
        assertSame(paymentInitiated, savedRecord(service, TRADE_ID).trade());
        verify(blockingStub(), never()).signSwapTx(argThat(request -> request.getSellerReadyToRelease()));
        assertFalse(serviceEffects.stream().anyMatch(effect -> effect instanceof SendMessage<?, ?> send &&
                send.message() instanceof PaymentReceivedMessage_F));

        await(service.paymentReceiptConfirmed(TRADE_ID));
        assertInstanceOf(PaymentReceiptConfirmed.class,
                savedRecord(service, TRADE_ID).trade().getExecution().state());
        verify(blockingStub(), times(1)).signSwapTx(argThat(request -> request.getSellerReadyToRelease()));
    }

    @Test
    void earlyMessagesReleaseTheWorkerAndRetryWhenALaterMessageAdvancesTheTrade() throws Exception {
        var initialized = await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        await(service.onDepositTxConfirmed(TRADE_ID));
        assertSame(initialized, savedRecord(service, TRADE_ID).trade());
        await(submitMessage(service, accountPayloadMessage(peerAccountPayload)));
        assertSame(initialized, savedRecord(service, TRADE_ID).trade());
        await(submitMessage(service, depositSetupMessage()));
        assertSame(initialized, savedRecord(service, TRADE_ID).trade());

        await(submitMessage(service, setupMessage()));
        var confirmed = savedRecord(service, TRADE_ID).trade();
        assertInstanceOf(DepositTxConfirmed.class, confirmed.getExecution().state());
        await(submitMessage(service, setupMessage()));
        assertSame(confirmed, savedRecord(service, TRADE_ID).trade());
        verify(blockingStub(), times(1)).getNonceShares(any());
        verify(blockingStub(), times(1)).signDepositTx(any());
    }

    @Test
    void immediateBackendConfirmationIsQueuedAfterTheCommittedAccountPayloadStep() throws Exception {
        await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        await(submitMessage(service, setupMessage()));
        await(submitMessage(service, depositSetupMessage()));
        var stub = grpcClient.getAsyncStub();
        verify(stub, never()).subscribeTxConfirmationStatus(any(), any());
        var beforeConfirmation = new AtomicReference<MuSigTrade<?>>();
        var afterEnqueuingConfirmation = new AtomicReference<MuSigTrade<?>>();
        var afterConfirmation = new AtomicReference<CompletableFuture<MuSigTradeExecutionState>>();
        doAnswer(invocation -> {
            SubscribeTxConfirmationStatusRequest request = invocation.getArgument(0);
            StreamObserver<TxConfirmationStatus> responses = invocation.getArgument(1);
            assertEquals(TRADE_ID, request.getTradeId());
            beforeConfirmation.set(savedRecord(service, TRADE_ID).trade());
            responses.onNext(TxConfirmationStatus.newBuilder().setNumConfirmations(1).build());
            afterEnqueuingConfirmation.set(savedRecord(service, TRADE_ID).trade());
            afterConfirmation.set(whenExecutionState(service, TRADE_ID, DepositTxConfirmed.class));
            return null;
        }).when(stub).subscribeTxConfirmationStatus(any(), any());

        await(submitMessage(service, accountPayloadMessage(peerAccountPayload)));
        var accountReceived = beforeConfirmation.get();
        assertInstanceOf(AccountPayloadReceived.class, accountReceived.getExecution().state());
        assertSame(accountReceived, afterEnqueuingConfirmation.get());
        assertInstanceOf(DepositTxConfirmed.class, await(afterConfirmation.get()));
        var confirmed = savedRecord(service, TRADE_ID).trade();
        await(submitMessage(service, accountPayloadMessage(peerAccountPayload)));
        assertSame(confirmed, savedRecord(service, TRADE_ID).trade());
        verify(stub, times(1)).subscribeTxConfirmationStatus(any(), any());
    }

    @Test
    void aBackendThreadOnlyEnqueuesConfirmationAndTheTradeWorkerHandlesIt() throws Exception {
        var responses = new AtomicReference<StreamObserver<TxConfirmationStatus>>();
        var subscription = new AtomicReference<Context>();
        var stub = grpcClient.getAsyncStub();
        doAnswer(invocation -> {
            responses.set(invocation.getArgument(1));
            subscription.set(Context.current());
            return null;
        }).when(stub).subscribeTxConfirmationStatus(any(), any());
        await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        await(submitMessage(service, setupMessage()));
        await(submitMessage(service, depositSetupMessage()));
        await(submitMessage(service, accountPayloadMessage(peerAccountPayload)));
        int logsBeforeConfirmation = serviceLogs.size();

        // This thread stands in for gRPC's callback thread, outside the trade's worker pool.
        responses.get().onNext(TxConfirmationStatus.getDefaultInstance());
        assertInstanceOf(AccountPayloadReceived.class,
                await(whenExecutionState(service, TRADE_ID, AccountPayloadReceived.class)));
        responses.get().onNext(TxConfirmationStatus.newBuilder().setNumConfirmations(1).build());
        responses.get().onNext(TxConfirmationStatus.newBuilder().setNumConfirmations(2).build());

        assertInstanceOf(DepositTxConfirmed.class,

                await(whenExecutionState(service, TRADE_ID, DepositTxConfirmed.class)));
        assertEquals(logsBeforeConfirmation + 1, serviceLogs.size());
        assertTrue(logThreads.stream().allMatch(name -> name.startsWith("MuSigTradeServiceV2")));
        assertTrue(subscription.get().isCancelled());
    }

    @Test
    void subscriptionStartupFailureRetainsTheEffectAndPausesProcessingUntilRetrySucceeds() throws Exception {
        var stub = grpcClient.getAsyncStub();
        var failure = new IllegalStateException("backend unavailable");
        doThrow(failure).when(stub).subscribeTxConfirmationStatus(any(), any());
        await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        await(submitMessage(service, setupMessage()));
        await(submitMessage(service, depositSetupMessage()));

        assertSame(failure, assertThrows(ExecutionException.class,
                () -> await(submitMessage(service, accountPayloadMessage(peerAccountPayload)))).getCause());
        var saved = savedRecord(service, TRADE_ID);
        var accountReceived = saved.trade();
        assertInstanceOf(AccountPayloadReceived.class, accountReceived.getExecution().state());
        assertTrue(saved.pendingEffects().stream().anyMatch(ObserveDepositTxConfirmation.class::isInstance));

        assertSame(failure, assertThrows(ExecutionException.class,
                () -> await(service.requestMediation(TRADE_ID))).getCause());
        assertTrue(savedRecord(service, TRADE_ID).pendingInputs().isEmpty());
        assertSame(failure, assertThrows(ExecutionException.class,
                () -> await(service.onDepositTxConfirmed(TRADE_ID))).getCause());
        assertSame(accountReceived, savedRecord(service, TRADE_ID).trade());
        assertEquals(saved.processedEventTypes(), savedRecord(service, TRADE_ID).processedEventTypes());
        assertTrue(savedRecord(service, TRADE_ID).pendingInputs().stream()
                .anyMatch(input -> input instanceof DepositTxConfirmedEvent));

        doAnswer(invocation -> null).when(stub).subscribeTxConfirmationStatus(any(), any());

        runNextRetry(retries);
        await(whenExecutionState(service, TRADE_ID, DepositTxConfirmed.class));
        assertInstanceOf(DepositTxConfirmed.class, savedRecord(service, TRADE_ID).trade().getExecution().state());
        assertTrue(savedRecord(service, TRADE_ID).pendingInputs().isEmpty());
        assertTrue(savedRecord(service, TRADE_ID).pendingEffects().isEmpty());
        verify(blockingStub(), times(1)).signDepositTx(any());
    }

    @Test
    void automaticPeerRepliesAreQueuedAfterTheSendingStep() throws Exception {
        var deliveries = new ConcurrentLinkedQueue<CompletableFuture<Void>>();
        var paymentReady = new CompletableFuture<Void>();
        var closed = new CompletableFuture<Void>();
        onEffect = (tradeId, effect) -> {
            if (effect instanceof SendMessage<?, ?> send) {
                switch (send.message()) {
                    case SetupTradeMessage_A ignored -> deliveries.add(submitMessage(service, setupMessage()));
                    case SetupTradeMessage_C ignored -> deliveries.add(submitMessage(service, depositSetupMessage()));
                    case SendAccountPayloadAndDepositTxMessage ignored -> {
                        deliveries.add(submitMessage(service, accountPayloadMessage(peerAccountPayload)));
                        deliveries.add(service.onDepositTxConfirmed(tradeId));
                        var payment = submitMessage(service, paymentInitiatedMessage());
                        deliveries.add(payment);
                        payment.whenComplete((unused, failure) -> complete(paymentReady, failure));
                    }
                    case PaymentReceivedMessage_F ignored -> {
                        // The outgoing step must finish its logs before its immediate reply runs.
                        assertEquals(7, serviceLogs.size());
                        var closure = submitMessage(service, new CooperativeClosureMessage_G(uid(),
                                TRADE_ID,
                                "1.0.0",
                                peerNetworkId(),
                                myNetworkId(),
                                new ByteArray(new byte[]{3})));
                        deliveries.add(closure);
                        closure.whenComplete((unused, failure) -> complete(closed, failure));
                    }
                    default -> { }
                }
            }
        };

        await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        await(paymentReady);
        await(service.paymentReceiptConfirmed(TRADE_ID));
        await(closed);
        assertInstanceOf(TradeClosed.class, executionState(service, TRADE_ID));
        for (var delivery : deliveries) {
            await(delivery);
        }
        assertEquals(10, serviceLogs.size());
        verify(blockingStub(), times(1)).closeTrade(any());
    }

    @Test
    void anUnavailableCommandSubmittedByACallbackOnlyFailsItsOwnFuture() throws Exception {
        var confirmation = new AtomicReference<CompletableFuture<Void>>();
        onEffect = (tradeId, effect) -> {
            if (effect instanceof SendMessage<?, ?> send && send.message() instanceof SetupTradeMessage_A) {
                var submitted = service.paymentReceiptConfirmed(tradeId);
                confirmation.set(submitted);
                assertFalse(submitted.isDone());
            }
        };

        var initialized = await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));

        assertInstanceOf(TradeInitialized.class, initialized.getExecution().state());
        var rejection = assertInstanceOf(MuSigProtocolException.class,
                assertThrows(ExecutionException.class, () -> await(confirmation.get())).getCause());
        assertEquals(MuSigFailureCategory.INPUT_REJECTED, rejection.getCategory());
        assertSame(initialized, savedRecord(service, TRADE_ID).trade());
        verify(blockingStub(), times(1)).initTrade(any());
        verify(blockingStub(), never()).signSwapTx(argThat(request -> request.getSellerReadyToRelease()));

        await(submitMessage(service, setupMessage()));
        assertInstanceOf(NonceSharesAndPartialSignaturesCreated.class,
                savedRecord(service, TRADE_ID).trade().getExecution().state());
    }

    @Test
    void executionAndMediationUseTheSameQueue() throws Exception {
        NetworkId mediatorNetworkId = networkId("mediator-profile");
        UserProfile mediator = mock(UserProfile.class);
        when(mediator.getNetworkId()).thenReturn(mediatorNetworkId);
        when(mediator.toProto(anyBoolean())).thenReturn(bisq.user.protobuf.UserProfile.getDefaultInstance());
        when(muSigContract.getMediator()).thenReturn(Optional.of(mediator));
        await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        await(submitMessage(service, setupMessage()));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        onEffect = (tradeId, effect) -> {
            if (effect instanceof SendMessage<?, ?> send && send.message() instanceof SendAccountPayloadAndDepositTxMessage) {
                entered.countDown();
                try {
                    assertTrue(release.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
            }
        };
        var execution = submitMessage(service, depositSetupMessage())
                .thenApply(ignored -> savedRecord(service, TRADE_ID).trade());
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            var requested = service.requestMediation(TRADE_ID)
                    .thenApply(ignored -> savedRecord(service, TRADE_ID).trade());
            var opened = submitMessage(service, new MuSigMediationOpenedMessage(uid(),
                    TRADE_ID,
                    mediatorNetworkId))
                    .thenApply(ignored -> savedRecord(service, TRADE_ID).trade());
            assertFalse(requested.isDone());
            assertFalse(opened.isDone());
            release.countDown();

            assertInstanceOf(MuSigMediationState.Init.class, await(execution).getMediation().orElseThrow().state());
            assertInstanceOf(MuSigMediationState.Requested.class, await(requested).getMediation().orElseThrow().state());
            assertInstanceOf(MuSigMediationState.Open.class, await(opened).getMediation().orElseThrow().state());
            assertSame(await(execution).getExecution(), await(opened).getExecution());
        } finally {
            release.countDown();
        }
    }

    @Test
    void failedCommandsDoNotPoisonTheQueue() throws Exception {
        await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        assertFailure(MuSigProtocolException.class, service.requestMediation(TRADE_ID));
        assertFailure(MuSigProtocolException.class, service.acceptMediationResult(TRADE_ID));
        assertFailure(MuSigProtocolException.class, service.rejectMediationResult(TRADE_ID));
        await(submitMessage(service, setupMessage()));
        assertInstanceOf(NonceSharesAndPartialSignaturesCreated.class,
                savedRecord(service, TRADE_ID).trade().getExecution().state());
    }

    @Test
    void aFailedStartRemainsInspectableAndDoesNotAllowASecondOwner() throws Exception {
        when(blockingStub().initTrade(any())).thenThrow(new IllegalStateException("backend unavailable"));
        assertFailure(MuSigProtocolException.class,
                initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        assertInstanceOf(Failed.class,
                await(whenExecutionState(service, TRADE_ID, Failed.class)));
        assertInstanceOf(Failed.class, executionState(service, TRADE_ID));
        assertInstanceOf(IllegalArgumentException.class, assertThrows(ExecutionException.class,
                () -> await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)))).getCause());
    }

    @Test
    void theScheduledTimeoutRunsThroughTheQueue() throws Exception {
        completeSetup();
        await(submitMessage(service, paymentInitiatedMessage()));
        await(service.paymentReceiptConfirmed(TRADE_ID));
        assertEquals(1, timers.size());

        timers.getFirst().run();

        await(whenExecutionState(service, TRADE_ID, SellerForceClosedTrade.class));
        assertInstanceOf(SellerForceClosedTrade.class,
                savedRecord(service, TRADE_ID).trade().getExecution().state());
        assertTrue(savedRecord(service, TRADE_ID).scheduledEvents().isEmpty());
        verify(blockingStub(), times(1)).closeTrade(any());
    }

    @Test
    void shutdownDrainsQueuedWorkAndRejectsNewInputs() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(blockingStub().initTrade(any())).thenAnswer(invocation -> {
            entered.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            return PubKeySharesResponse.getDefaultInstance();
        });
        var started = initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload));
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            var queued = submitMessage(service, setupMessage());
            var stopped = service.shutdown();
            assertFalse(stopped.isDone());
            // Accepted work still runs and calls the backend.
            verify(grpcClient, never()).shutdown();
            assertFailure(RejectedExecutionException.class, service.onDepositTxConfirmed(TRADE_ID));
            assertInstanceOf(RejectedExecutionException.class, assertThrows(ExecutionException.class,
                () -> await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)))).getCause());

            release.countDown();
            await(started);
            await(queued);
            assertInstanceOf(NonceSharesAndPartialSignaturesCreated.class,
                    executionState(service, TRADE_ID));
            assertTrue(stopped.get(10, TimeUnit.SECONDS));
            verify(grpcClient).shutdown();
            assertTrue(service.shutdown().get(10, TimeUnit.SECONDS));
            assertFailure(RejectedExecutionException.class, service.initialize());
        } finally {
            release.countDown();
        }
    }

    @Test
    void shutdownCancelsObservationStartedByAlreadyAcceptedWork() throws Exception {
        await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        await(submitMessage(service, setupMessage()));
        var subscription = new AtomicReference<Context>();
        var stub = grpcClient.getAsyncStub();
        doAnswer(invocation -> {
            subscription.set(Context.current());
            return null;
        }).when(stub).subscribeTxConfirmationStatus(any(), any());
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        onEffect = (tradeId, effect) -> {
            if (effect instanceof SendMessage<?, ?> send &&
                    send.message() instanceof SendAccountPayloadAndDepositTxMessage) {
                entered.countDown();
                try {
                    assertTrue(release.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
            }
        };
        var deposit = submitMessage(service, depositSetupMessage());
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            var accountReceived = submitMessage(service, accountPayloadMessage(peerAccountPayload));
            var stopped = service.shutdown();
            assertFalse(stopped.isDone());
            release.countDown();

            await(deposit);
            await(accountReceived);
            assertInstanceOf(AccountPayloadReceived.class, executionState(service, TRADE_ID));
            assertTrue(stopped.get(10, TimeUnit.SECONDS));
            assertTrue(subscription.get().isCancelled());
        } finally {
            release.countDown();
        }
    }

    @Test
    void theServiceStartsItsBackendClientOnceAndStopsItOnce() throws Exception {
        assertTrue(service.initialize().get(10, TimeUnit.SECONDS));
        verify(grpcClient, times(1)).initialize();
        verify(grpcClient, never()).shutdown();

        assertTrue(service.shutdown().get(10, TimeUnit.SECONDS));
        assertTrue(service.shutdown().get(10, TimeUnit.SECONDS));

        verify(grpcClient, times(1)).shutdown();
    }

    @Test
    void aClientWhichDoesNotStartStopsTheStartBeforeAnyLaneOrListener() throws Exception {
        var failing = mock(MusigGrpcClient.class);
        when(failing.initialize()).thenThrow(new IllegalStateException("Cannot create backend channel"));
        when(failing.shutdown()).thenReturn(CompletableFuture.completedFuture(true));
        var notStarted = mock(MusigGrpcClient.class);
        when(notStarted.initialize()).thenReturn(CompletableFuture.completedFuture(false));
        when(notStarted.shutdown()).thenReturn(CompletableFuture.completedFuture(true));
        for (var client : List.of(failing, notStarted)) {
            var other = serviceWithClock(services, client, serviceClock);
            try {
                assertFailure(IllegalStateException.class, other.initialize());
                assertFailure(IllegalStateException.class, other.initialize());
                verify(client, times(1)).initialize();
                verify(services.getNetworkService(), never()).subscribeToConfidentialMessages(other);
            } finally {
                assertTrue(other.shutdown().get(10, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void commandsAndQueriesForMissingTradesAndUninitializedServicesFailExplicitly() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> service.getTradeReadModel(TRADE_ID));
        assertFailure(IllegalStateException.class, service.requestMediation(TRADE_ID));
        assertFailure(IllegalStateException.class, service.onDepositTxConfirmed(TRADE_ID));
        var uninitialized = serviceWithClock(services, grpcClient, serviceClock);
        try {
            assertFailure(IllegalStateException.class, submitMessage(uninitialized, setupMessage()));
            assertInstanceOf(IllegalStateException.class, assertThrows(ExecutionException.class,
                () -> await(initializeTrade(uninitialized, initializeTrade(muSigContract, myIdentity, myAccountPayload)))).getCause());
        } finally {
            uninitialized.shutdown().join();
        }
        assertInstanceOf(TradeInitialized.class,
                await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)))
                        .getExecution().state());
    }

    private void completeSetup() throws Exception {
        await(initializeTrade(service, initializeTrade(muSigContract, myIdentity, myAccountPayload)));
        await(submitMessage(service, setupMessage()));
        await(submitMessage(service, depositSetupMessage()));
        await(submitMessage(service, accountPayloadMessage(peerAccountPayload)));
        await(service.onDepositTxConfirmed(TRADE_ID));
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(10, TimeUnit.SECONDS);
    }

    private static void assertFailure(Class<? extends Throwable> type, CompletableFuture<?> future) {
        assertInstanceOf(type,
                assertThrows(ExecutionException.class, () -> future.get(10, TimeUnit.SECONDS)).getCause());
    }

    private static void complete(CompletableFuture<Void> future, Throwable failure) {
        if (failure == null) {
            future.complete(null);
        } else {
            future.completeExceptionally(failure);
        }
    }
}
