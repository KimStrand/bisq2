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

package bisq.trade.mu_sig;

import bisq.account.accounts.AccountPayload;
import bisq.common.data.ByteArray;
import bisq.common.statemachine.Event;
import bisq.common.statemachine.FlowSnapshot;
import bisq.common.statemachine.FlowView;
import bisq.common.statemachine.StateMachineSnapshot;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.TradeRole;
import bisq.trade.mu_sig.MuSigTradeReadModel.Mediation;
import bisq.trade.mu_sig.MuSigTradeReadModel.Progress;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigReadOnlyContext;
import bisq.trade.mu_sig.protocol.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeData;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.mu_sig.protocol.events.mediation.MediationRequestedEvent;
import bisq.trade.mu_sig.protocol.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.protocol.events.mediation.MediationResultRejectedEvent;
import bisq.trade.mu_sig.protocol.execution.MuSigBuyerAsMakerState;
import bisq.trade.mu_sig.protocol.execution.MuSigBuyerAsTakerState;
import bisq.trade.mu_sig.protocol.execution.MuSigExecutionProtocol;
import bisq.trade.mu_sig.protocol.execution.MuSigExecutionReadOnlyData;
import bisq.trade.mu_sig.protocol.execution.MuSigSellerAsMakerState;
import bisq.trade.mu_sig.protocol.execution.MuSigSellerAsTakerState;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecution;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionData;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState;
import bisq.trade.mu_sig.protocol.execution.buyer_as_maker.MuSigBuyerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.execution.buyer_as_taker.MuSigBuyerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.execution.seller_as_maker.MuSigSellerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.execution.seller_as_taker.MuSigSellerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediation;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationData;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationDecisionData;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationDecisionState;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationProtocol;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationState;
import bisq.trade.mu_sig.protocol.mediation.MuSigMyMediationDecisionProtocol;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigTradeReadModelStoreTest {
    @Test
    void exposesSaveFailureWithLocalStateAndClearsItWithoutADomainTransition() {
        var trade = new MuSigTrade<MuSigTradeExecutionState>("trade",
                new MuSigTradeState.Active(),
                new MuSigTradeData(mock(MuSigContract.class),
                        mock(Identity.class),
                        TradeRole.SELLER_AS_TAKER,
                        MuSigProtocol.VERSION,
                        mock(AccountPayload.class)),
                MuSigTradeExecution.initial(),
                Optional.empty());
        var store = new MuSigTradeReadModelStore();
        store.onTradeUpdated(new StateMachineSnapshot<>(trade, Map.of()), Optional.empty(), Optional.empty());
        var readModel = store.get(trade.getId());
        var failed = trade.withExecution(new MuSigTradeExecution<>(new MuSigTradeExecutionState.Failed(),
                trade.getExecution().data()));
        var seenOnStateChange = new AtomicReference<Optional<String>>();
        var errors = new ArrayList<Optional<String>>();
        var errorPin = readModel.persistenceErrorObservable().addObserver(errors::add);
        var statePin = readModel.progressObservable().addObserver(progress -> {
            if (progress == Progress.FAILED) {
                seenOnStateChange.set(readModel.getPersistenceError());
            }
        });
        try {
            store.onTradeUpdated(new StateMachineSnapshot<>(failed, Map.of()),
                    Optional.of(new IllegalStateException("Save failed", new IllegalStateException("Disk full"))),
                    Optional.empty());

            assertEquals(Optional.of("Disk full"), seenOnStateChange.get());
            assertEquals(Progress.FAILED, readModel.getProgress());

            store.onTradeUpdated(new StateMachineSnapshot<>(failed, Map.of()), Optional.empty(), Optional.empty());

            assertEquals(Progress.FAILED, readModel.getProgress());
            assertEquals(List.of(Optional.empty(), Optional.of("Disk full"), Optional.empty()), errors);
            assertSame(readModel, store.get(trade.getId()));
            var restored = new MuSigTradeReadModelStore();
            restored.onTradeUpdated(new StateMachineSnapshot<>(failed, Map.of()), Optional.empty(), Optional.empty());
            assertTrue(restored.get(trade.getId()).getPersistenceError().isEmpty());
        } finally {
            statePin.unbind();
            errorPin.unbind();
        }
    }

    @Test
    void theDataOfTheDepositStepIsAvailableWhenTheProgressChanges() {
        var myAccountPayload = mock(AccountPayload.class);
        var trade = new MuSigTrade<MuSigTradeExecutionState>("trade",
                new MuSigTradeState.Active(),
                new MuSigTradeData(mock(MuSigContract.class),
                        mock(Identity.class),
                        TradeRole.BUYER_AS_MAKER,
                        MuSigProtocol.VERSION,
                        myAccountPayload),
                MuSigTradeExecution.initial(),
                Optional.empty());
        var store = new MuSigTradeReadModelStore();
        store.onTradeUpdated(new StateMachineSnapshot<>(trade, Map.of()), Optional.empty(), Optional.empty());
        var readModel = store.get(trade.getId());
        assertSame(myAccountPayload, readModel.getMyAccountPayload());
        assertTrue(readModel.getDepositTxId().isEmpty());
        assertTrue(readModel.getPeerAccountPayload().isEmpty());
        AccountPayload<?> peerAccountPayload = mock(AccountPayload.class);
        var data = trade.getExecution().data().toBuilder()
                .depositTxId(Optional.of("deposit-tx-id"))
                .peerAccountPayload(Optional.of(peerAccountPayload))
                .build();
        var received = trade.withExecution(new MuSigTradeExecution<>(
                new MuSigTradeExecutionState.AccountPayloadReceived(), data));
        var seenDepositTxId = new AtomicReference<Optional<String>>();
        var seenPeerAccountPayload = new AtomicReference<Optional<AccountPayload<?>>>();
        var progressPin = readModel.progressObservable().addObserver(progress -> {
            if (progress == Progress.ACCOUNT_PAYLOAD_RECEIVED) {
                seenDepositTxId.set(readModel.getDepositTxId());
                seenPeerAccountPayload.set(readModel.getPeerAccountPayload());
            }
        });
        try {
            store.onTradeUpdated(new StateMachineSnapshot<>(received, Map.of()), Optional.empty(), Optional.empty());

            assertEquals(Optional.of("deposit-tx-id"), seenDepositTxId.get());
            assertSame(peerAccountPayload, seenPeerAccountPayload.get().orElseThrow());
        } finally {
            progressPin.unbind();
        }
    }

    @Test
    void theCompletionDateIsAvailableWhenTheTradeCloses() {
        var trade = new MuSigTrade<MuSigTradeExecutionState>("trade",
                new MuSigTradeState.Active(),
                new MuSigTradeData(mock(MuSigContract.class),
                        mock(Identity.class),
                        TradeRole.BUYER_AS_MAKER,
                        MuSigProtocol.VERSION,
                        mock(AccountPayload.class)),
                MuSigTradeExecution.initial(),
                Optional.empty());
        var store = new MuSigTradeReadModelStore();
        store.onTradeUpdated(new StateMachineSnapshot<>(trade, Map.of()), Optional.empty(), Optional.empty());
        var readModel = store.get(trade.getId());
        assertTrue(readModel.getTradeCompletedDate().isEmpty());
        var data = trade.getExecution().data().toBuilder().tradeCompletedDate(Optional.of(100L)).build();
        var closed = trade.withExecution(new MuSigTradeExecution<>(
                new MuSigTradeExecutionState.TradeClosed(), data));
        var seenOnProgressChange = new AtomicReference<Optional<Long>>();
        var progressPin = readModel.progressObservable().addObserver(progress -> {
            if (progress == Progress.CLOSED) {
                seenOnProgressChange.set(readModel.getTradeCompletedDate());
            }
        });
        try {
            store.onTradeUpdated(new StateMachineSnapshot<>(closed, Map.of()), Optional.empty(), Optional.empty());

            assertEquals(Optional.of(100L), seenOnProgressChange.get());
        } finally {
            progressPin.unbind();
        }
    }

    @Test
    void theMediationIsAvailableWhenTheProgressChanges() {
        var trade = new MuSigTrade<MuSigTradeExecutionState>("trade",
                new MuSigTradeState.Active(),
                new MuSigTradeData(mock(MuSigContract.class),
                        mock(Identity.class),
                        TradeRole.BUYER_AS_MAKER,
                        MuSigProtocol.VERSION,
                        mock(AccountPayload.class)),
                MuSigTradeExecution.initial(),
                Optional.of(MuSigMediation.initial()));
        var store = new MuSigTradeReadModelStore();
        store.onTradeUpdated(new StateMachineSnapshot<>(trade, Map.of()), Optional.empty(), Optional.empty());
        var readModel = store.get(trade.getId());
        var updated = trade.withMediation(FlowSnapshot.of(new MuSigMediationState.Open(),
                        MuSigMediationData.initial()))
                .withExecution(new MuSigTradeExecution<>(new MuSigTradeExecutionState.DepositTxConfirmed(),
                        trade.getExecution().data()));
        var seenOnProgressChange = new AtomicReference<Mediation.Status>();
        var progressPin = readModel.progressObservable().addObserver(progress -> {
            if (progress == Progress.DEPOSIT_TX_CONFIRMED) {
                seenOnProgressChange.set(readModel.getMediation().orElseThrow().status());
            }
        });
        try {
            store.onTradeUpdated(new StateMachineSnapshot<>(updated, Map.of()), Optional.empty(), Optional.empty());

            assertEquals(Mediation.Status.OPEN, seenOnProgressChange.get());
        } finally {
            progressPin.unbind();
        }
    }

    @Test
    void eachExecutionStateHasItsProgress() {
        assertProgress(Progress.INIT, new MuSigTradeExecutionState.Init());
        assertProgress(Progress.DEPOSIT_TX_SETUP, new MuSigTradeExecutionState.TradeInitialized());
        assertProgress(Progress.DEPOSIT_TX_SETUP, new MuSigTradeExecutionState.TradeInitializedAndNonceSharesCreated());
        assertProgress(Progress.DEPOSIT_TX_SETUP,
                new MuSigTradeExecutionState.NonceSharesAndPartialSignaturesCreated());
        assertProgress(Progress.DEPOSIT_TX_SETUP,
                new MuSigTradeExecutionState.PartialSignaturesCreatedAndDepositTxSigned());
        assertProgress(Progress.DEPOSIT_TX_PUBLISHED, new MuSigTradeExecutionState.DepositTxSignedAndPublished());
        assertProgress(Progress.ACCOUNT_PAYLOAD_RECEIVED, new MuSigTradeExecutionState.AccountPayloadReceived());
        assertProgress(Progress.DEPOSIT_TX_CONFIRMED, new MuSigTradeExecutionState.DepositTxConfirmed());
        assertProgress(Progress.PAYMENT_INITIATED, new MuSigTradeExecutionState.PaymentInitiated());
        assertProgress(Progress.PAYMENT_INITIATED_MESSAGE_RECEIVED,
                new MuSigTradeExecutionState.PaymentInitiatedMessageReceived());
        assertProgress(Progress.PAYMENT_RECEIPT_CONFIRMED, new MuSigTradeExecutionState.PaymentReceiptConfirmed());
        assertProgress(Progress.CUSTOM_PAYOUT_SIGNED, new MuSigTradeExecutionState.CustomPayoutSigned());
        assertProgress(Progress.CLOSED, new MuSigTradeExecutionState.CustomPayoutClosedTrade());
        assertProgress(Progress.CLOSED, new MuSigTradeExecutionState.SellerForceClosedTrade());
        assertProgress(Progress.CLOSED, new MuSigTradeExecutionState.TradeClosed());
        assertProgress(Progress.FAILED, new MuSigTradeExecutionState.Failed());
        assertProgress(Progress.FAILED_AT_PEER, new MuSigTradeExecutionState.FailedAtPeer());
    }

    @Test
    void theProgressAllowsAMediationRequestExactlyWhenTheProtocolDoes() throws Exception {
        var executionStates = executionStates();
        assertEquals(17, executionStates.size());
        for (MuSigTradeExecutionState executionState : executionStates) {
            assertEquals(protocolAllowsMediationRequest(executionState),
                    progressOf(executionState).allowsMediationRequest(),
                    executionState.getClass().getSimpleName());
        }
    }

    @Test
    void theProgressAllowsAMediationResultRejectionExactlyWhenTheProtocolDoes() throws Exception {
        var result = mock(MuSigMediationResult.class);
        when(result.getMediationPayoutDistributionType()).thenReturn(MediationPayoutDistributionType.CUSTOM_PAYOUT);
        var closedWithResult = MuSigMediation.initial()
                .withCase(FlowSnapshot.of(new MuSigMediationState.Closed(), MuSigMediationData.initial()
                        .withResult(new MuSigMediationData.SignedResult(result, new ByteArray(new byte[]{1})))));
        for (MuSigTradeExecutionState executionState : executionStates()) {
            assertEquals(protocolAllowsDecision(closedWithResult, new MediationResultRejectedEvent(), executionState),
                    progressOf(executionState).allowsMediationResultRejection(),
                    executionState.getClass().getSimpleName());
        }
    }

    @Test
    void theProgressAllowsCustomPayoutSigningExactlyWhenTheProtocolOfTheRoleDoes() throws Exception {
        for (MuSigTradeExecutionState executionState : executionStates()) {
            var expected = progressOf(executionState).allowsCustomPayoutSigning();
            var name = executionState.getClass().getSimpleName();
            if (executionState instanceof MuSigBuyerAsMakerState state) {
                assertEquals(canSignCustomPayout(new MuSigBuyerAsMakerProtocol(), state), expected, name);
            }
            if (executionState instanceof MuSigBuyerAsTakerState state) {
                assertEquals(canSignCustomPayout(new MuSigBuyerAsTakerProtocol(), state), expected, name);
            }
            if (executionState instanceof MuSigSellerAsMakerState state) {
                assertEquals(canSignCustomPayout(new MuSigSellerAsMakerProtocol(), state), expected, name);
            }
            if (executionState instanceof MuSigSellerAsTakerState state) {
                assertEquals(canSignCustomPayout(new MuSigSellerAsTakerProtocol(), state), expected, name);
            }
        }
    }

    @Test
    void theMediationAllowsADecisionExactlyWhenTheProtocolDoes() {
        for (MuSigMediationState state : mediationStates()) {
            for (MuSigMediationDecisionState peerState : decisionStates()) {
                for (MediationPayoutDistributionType type : MediationPayoutDistributionType.values()) {
                    for (boolean hasResult : List.of(true, false)) {
                        var result = mock(MuSigMediationResult.class);
                        when(result.getMediationPayoutDistributionType()).thenReturn(type);
                        var data = hasResult
                                ? MuSigMediationData.initial().withResult(
                                new MuSigMediationData.SignedResult(result, new ByteArray(new byte[]{1})))
                                : MuSigMediationData.initial();
                        var flow = MuSigMediation.initial()
                                .withCase(FlowSnapshot.of(state, data))
                                .withPeerDecision(FlowSnapshot.of(peerState, MuSigMediationDecisionData.initial()));
                        var mediation = readModelOf(Optional.of(flow)).getMediation().orElseThrow();
                        var description = state + " " + peerState + " " + type + " " + hasResult;

                        assertEquals(protocolAllowsDecision(flow, new MediationResultRejectedEvent()),
                                mediation.isMyDecisionOpen(),
                                description);
                        assertEquals(protocolAllowsDecision(flow, new MediationResultAcceptedEvent()),
                                mediation.isMyDecisionOpen() && mediation.peerAllowsAcceptance(),
                                description);
                    }
                }
            }
        }
    }

    @Test
    void aTradeWithoutAMediatorHasNoMediation() {
        assertTrue(readModelOf(Optional.empty()).getMediation().isEmpty());
    }

    @Test
    void theMediationStatusFollowsTheMediationCase() {
        assertStatus(Mediation.Status.NOT_REQUESTED, new MuSigMediationState.Init());
        assertStatus(Mediation.Status.REQUESTED, new MuSigMediationState.Requested());
        assertStatus(Mediation.Status.OPEN, new MuSigMediationState.Open());
        assertStatus(Mediation.Status.CLOSED, new MuSigMediationState.Closed());
        assertStatus(Mediation.Status.FAILED, new MuSigMediationState.Failed());
    }

    @Test
    void theDecisionsFollowTheDecisionOfEachTrader() {
        assertDecision(Mediation.Decision.NONE, new MuSigMediationDecisionState.Init());
        assertDecision(Mediation.Decision.ACCEPTED, new MuSigMediationDecisionState.Accepted());
        assertDecision(Mediation.Decision.REJECTED, new MuSigMediationDecisionState.Rejected());
        assertDecision(Mediation.Decision.FAILED, new MuSigMediationDecisionState.Failed());
    }

    @Test
    void aClosedMediationHasTheResultOfTheSameUpdate() {
        var trade = tradeWith(Optional.of(MuSigMediation.initial()));
        var store = new MuSigTradeReadModelStore();
        store.onTradeUpdated(new StateMachineSnapshot<>(trade, Map.of()), Optional.empty(), Optional.empty());
        var updates = new ArrayList<Mediation>();
        var pin = store.get(trade.getId()).mediationObservable()
                .addObserver(mediation -> updates.add(mediation.orElseThrow()));
        var result = mock(MuSigMediationResult.class);
        var data = MuSigMediationData.initial()
                .withResult(new MuSigMediationData.SignedResult(result, new ByteArray(new byte[]{1})));
        var closed = trade.withMediation(FlowSnapshot.of(new MuSigMediationState.Closed(), data));
        try {
            store.onTradeUpdated(new StateMachineSnapshot<>(closed, Map.of()), Optional.empty(), Optional.empty());

            assertEquals(2, updates.size());
            assertTrue(updates.getFirst().result().isEmpty());
            assertEquals(Mediation.Status.CLOSED, updates.getLast().status());
            assertSame(result, updates.getLast().result().orElseThrow());
        } finally {
            pin.unbind();
        }
    }

    private static <S extends MuSigTradeExecutionState> boolean canSignCustomPayout(
            MuSigExecutionProtocol<S> protocol,
            S state) {
        return protocol.readOnlyView(FlowSnapshot.of(state, MuSigTradeExecutionData.builder().build()))
                .data()
                .canSignCustomPayout();
    }

    private static List<MuSigMediationState> mediationStates() {
        return List.of(new MuSigMediationState.Init(),
                new MuSigMediationState.Requested(),
                new MuSigMediationState.Open(),
                new MuSigMediationState.Closed(),
                new MuSigMediationState.Failed());
    }

    private static List<MuSigMediationDecisionState> decisionStates() {
        return List.of(new MuSigMediationDecisionState.Init(),
                new MuSigMediationDecisionState.Accepted(),
                new MuSigMediationDecisionState.Rejected(),
                new MuSigMediationDecisionState.Failed());
    }

    /** The answer of the decision protocol in a step in which the trader can sign. */
    private static boolean protocolAllowsDecision(MuSigMediation<? extends MuSigMediationState> mediation,
                                                  Event decision) {
        return protocolAllowsDecision(mediation, decision, new MuSigTradeExecutionState.DepositTxConfirmed());
    }

    private static boolean protocolAllowsDecision(MuSigMediation<? extends MuSigMediationState> mediation,
                                                  Event decision,
                                                  MuSigTradeExecutionState executionState) {
        var executionData = mock(MuSigExecutionReadOnlyData.class);
        when(executionData.canSignCustomPayout()).thenReturn(true);
        var context = new MuSigReadOnlyContext(
                new FlowView<>(executionState, executionData),
                Optional.of(MuSigMediationProtocol.readOnlyView(mediation)));
        try {
            new MuSigMyMediationDecisionProtocol().admit(context, mediation.myDecision(), decision);
            return true;
        } catch (IllegalStateException exception) {
            return false;
        }
    }

    private static void assertProgress(Progress expected, MuSigTradeExecutionState executionState) {
        assertEquals(expected, progressOf(executionState), executionState.getClass().getSimpleName());
    }

    private static Progress progressOf(MuSigTradeExecutionState executionState) {
        var trade = tradeWith(Optional.empty(), roleOf(executionState));
        var data = trade.getExecution().data().toBuilder()
                .tradeCompletedDate(executionState.isClosed() ? Optional.of(100L) : Optional.empty())
                .build();
        var store = new MuSigTradeReadModelStore();
        store.onTradeUpdated(new StateMachineSnapshot<>(trade, Map.of()), Optional.empty(), Optional.empty());
        var updated = trade.withExecution(new MuSigTradeExecution<>(executionState, data));
        store.onTradeUpdated(new StateMachineSnapshot<>(updated, Map.of()), Optional.empty(), Optional.empty());
        return store.get(trade.getId()).getProgress();
    }

    private static List<MuSigTradeExecutionState> executionStates() throws Exception {
        var states = new ArrayList<MuSigTradeExecutionState>();
        for (Class<?> type : MuSigTradeExecutionState.class.getDeclaredClasses()) {
            if (MuSigTradeExecutionState.class.isAssignableFrom(type)) {
                states.add((MuSigTradeExecutionState) type.getDeclaredConstructor().newInstance());
            }
        }
        return states;
    }

    private static boolean protocolAllowsMediationRequest(MuSigTradeExecutionState executionState) {
        var context = new MuSigReadOnlyContext(
                new FlowView<>(executionState, mock(MuSigExecutionReadOnlyData.class)), Optional.empty());
        try {
            new MuSigMediationProtocol().admit(context,
                    FlowSnapshot.of(new MuSigMediationState.Init(), MuSigMediationData.initial()),
                    new MediationRequestedEvent());
            return true;
        } catch (IllegalStateException exception) {
            return false;
        }
    }

    private static void assertStatus(Mediation.Status expected, MuSigMediationState state) {
        var mediation = MuSigMediation.initial()
                .withCase(FlowSnapshot.of(state, MuSigMediationData.initial()));
        assertEquals(expected, readModelOf(Optional.of(mediation)).getMediation().orElseThrow().status());
    }

    private static void assertDecision(Mediation.Decision expected, MuSigMediationDecisionState state) {
        var decision = FlowSnapshot.of(state, MuSigMediationDecisionData.initial());

        var mine = readModelOf(Optional.of(MuSigMediation.initial().withMyDecision(decision)))
                .getMediation().orElseThrow();
        assertEquals(expected, mine.myDecision());
        assertEquals(Mediation.Decision.NONE, mine.peerDecision());

        var peers = readModelOf(Optional.of(MuSigMediation.initial().withPeerDecision(decision)))
                .getMediation().orElseThrow();
        assertEquals(Mediation.Decision.NONE, peers.myDecision());
        assertEquals(expected, peers.peerDecision());
    }

    private static MuSigTradeReadModel readModelOf(
            Optional<MuSigMediation<? extends MuSigMediationState>> mediation) {
        var store = new MuSigTradeReadModelStore();
        var trade = tradeWith(mediation);
        store.onTradeUpdated(new StateMachineSnapshot<>(trade, Map.of()), Optional.empty(), Optional.empty());
        return store.get(trade.getId());
    }

    private static TradeRole roleOf(MuSigTradeExecutionState executionState) {
        return switch (executionState) {
            case MuSigBuyerAsMakerState ignored -> TradeRole.BUYER_AS_MAKER;
            case MuSigBuyerAsTakerState ignored -> TradeRole.BUYER_AS_TAKER;
            case MuSigSellerAsMakerState ignored -> TradeRole.SELLER_AS_MAKER;
            case MuSigSellerAsTakerState ignored -> TradeRole.SELLER_AS_TAKER;
            default -> throw new IllegalArgumentException("No role for " + executionState);
        };
    }

    private static MuSigTrade<MuSigTradeExecutionState> tradeWith(
            Optional<MuSigMediation<? extends MuSigMediationState>> mediation) {
        return tradeWith(mediation, TradeRole.BUYER_AS_MAKER);
    }

    private static MuSigTrade<MuSigTradeExecutionState> tradeWith(
            Optional<MuSigMediation<? extends MuSigMediationState>> mediation,
            TradeRole myRole) {
        return new MuSigTrade<>("trade",
                new MuSigTradeState.Active(),
                new MuSigTradeData(mock(MuSigContract.class),
                        mock(Identity.class),
                        myRole,
                        MuSigProtocol.VERSION,
                        mock(AccountPayload.class)),
                MuSigTradeExecution.initial(),
                mediation);
    }
}
