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

package bisq.trade.mu_sig.protocol;

import bisq.common.processing.EffectRefusedException;
import bisq.common.processing.HandleResult;
import bisq.common.processing.PersistableEffect;
import bisq.common.processing.SendMessage;
import bisq.common.statemachine.Event;
import bisq.common.statemachine.FlowRegistration;
import bisq.common.statemachine.FlowSnapshot;
import bisq.common.statemachine.StateMachineProcessor;
import bisq.common.statemachine.StateMachineSnapshot;
import bisq.common.timer.Clock;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.grpc.MusigGrpcClient;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.protocol.MuSigProtocol.Flow;
import bisq.trade.mu_sig.protocol.events.MuSigProcessingFailedEvent;
import bisq.trade.mu_sig.protocol.execution.MuSigExecutionProtocol;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.TradeInitialized;
import bisq.trade.mu_sig.protocol.execution.buyer_as_maker.MuSigBuyerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.execution.buyer_as_taker.MuSigBuyerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.execution.seller_as_maker.MuSigSellerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.execution.seller_as_taker.MuSigSellerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediation;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationProtocol;
import bisq.trade.mu_sig.protocol.mediation.MuSigMyMediationDecisionProtocol;
import bisq.trade.mu_sig.protocol.mediation.MuSigPeerMediationDecisionProtocol;
import com.google.common.annotations.VisibleForTesting;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Optional;


/**
 * MuSig's synchronous state-machine processor. It binds the parent, execution and optional mediation flows,
 * validates external inputs and classifies failures. The caller supplies the current document and processing
 * history; this processor retains no live trade, queue or unfinished work and dispatches no outgoing effects.
 * Handlers still perform synchronous backend operations as part of a transition.
 */
@Slf4j
public final class MuSigTradeProcessor<S extends MuSigTradeExecutionState>
        extends StateMachineProcessor<MuSigTrade<S>, Event, Flow> {

    /**
     * Selects the execution definition by role; the document is used for configuration, not retained.
     */
    public static MuSigTradeProcessor<?> create(ServiceProvider serviceProvider, MusigGrpcClient musigGrpcClient,
                                                MuSigTrade<?> trade, Clock clock) {
        return switch (trade.getMyRole()) {
            case SELLER_AS_TAKER -> assemble(serviceProvider,
                    musigGrpcClient,
                    trade,
                    new MuSigSellerAsTakerProtocol(),
                    clock);
            case BUYER_AS_TAKER -> assemble(serviceProvider,
                    musigGrpcClient,
                    trade,
                    new MuSigBuyerAsTakerProtocol(),
                    clock);
            case BUYER_AS_MAKER -> assemble(serviceProvider,
                    musigGrpcClient,
                    trade,
                    new MuSigBuyerAsMakerProtocol(),
                    clock);
            case SELLER_AS_MAKER -> assemble(serviceProvider,
                    musigGrpcClient,
                    trade,
                    new MuSigSellerAsMakerProtocol(),
                    clock);
        };
    }

    @VisibleForTesting
    static <S extends MuSigTradeExecutionState> MuSigTradeProcessor<S> assemble(
            ServiceProvider serviceProvider,
            MusigGrpcClient musigGrpcClient,
            MuSigTrade<?> trade,
            MuSigExecutionProtocol<S> executionProtocol,
            Clock clock) {
        FlowRegistration.Builder<MuSigTrade<S>, Event, Flow, MuSigReadOnlyContext, MuSigProtocolContext> flows =
                FlowRegistration.<MuSigTrade<S>, Event, Flow, MuSigReadOnlyContext, MuSigProtocolContext>builder(
                                document -> MuSigReadOnlyContext.of(document, executionProtocol),
                                document -> new MuSigProtocolContext(serviceProvider,
                                        musigGrpcClient,
                                        document,
                                        executionProtocol,
                                        clock))
                        .add(new MuSigTradeProtocol(),
                                Flow.TRADE,
                                Optional.empty(),
                                document -> FlowSnapshot.of(document.getState(), document.getData()),
                                MuSigTrade::withTradeFlow)
                        .add(executionProtocol,
                                Flow.EXECUTION,
                                Optional.of(Flow.TRADE),
                                MuSigTrade::getExecution,
                                MuSigTrade::withExecution);
        if (trade.getMediation().isPresent()) {
            flows.add(new MuSigMediationProtocol(),
                            Flow.MEDIATION,
                            Optional.of(Flow.TRADE),
                            document -> {
                                MuSigMediation<?> mediation = document.getMediation().orElseThrow();
                                return FlowSnapshot.of(mediation.state(), mediation.data());
                            },
                            MuSigTrade::withMediation)
                    .add(new MuSigMyMediationDecisionProtocol(),
                            Flow.MY_MEDIATION_DECISION,
                            Optional.of(Flow.MEDIATION),
                            document -> document.getMediation().orElseThrow().myDecision(),
                            MuSigTrade::withMyMediationDecision)
                    .add(new MuSigPeerMediationDecisionProtocol(),
                            Flow.PEER_MEDIATION_DECISION,
                            Optional.of(Flow.MEDIATION),
                            document -> document.getMediation().orElseThrow().peerDecision(),
                            MuSigTrade::withPeerMediationDecision);
        }
        return new MuSigTradeProcessor<>(flows.build());
    }

    private MuSigTradeProcessor(List<FlowRegistration<MuSigTrade<S>, Event, Flow>> flowRegistrations) {
        super(flowRegistrations);
    }


    /* --------------------------------------------------------------------- */
    // Flow transitions and failure handling
    /* --------------------------------------------------------------------- */

    @Override
    protected RuntimeException classifyProcessingFailure(RuntimeException failure) {
        return MuSigProtocolException.processingFailure(failure);
    }

    @Override
    protected RuntimeException onInputRejected(RuntimeException failure) {
        return new MuSigProtocolException(MuSigFailureCategory.INPUT_REJECTED, failure.getMessage(), failure);
    }

    @Override
    protected Optional<Event> onProcessingFailure(
            MuSigTrade<S> document,
            Flow flowId,
            Event input,
            RuntimeException failure) {
        if (input instanceof MuSigProcessingFailedEvent) {
            return Optional.empty();
        }
        // The processor passes the exception which classifyProcessingFailure returned.
        MuSigProtocolException classified = (MuSigProtocolException) failure;
        log.warn("Trade {}: {} while handling {}",
                document.getId(),
                classified.getCategory(),
                input.getClass().getSimpleName(),
                classified);
        return Optional.of(MuSigProcessingFailedEvent.fromException(classified));
    }

    /**
     * A ban which refuses the first attempt to send the take-offer request ends the take: the maker has not received
     * the request, so it does not know the trade. The execution fails with neutral details and without a report to
     * the maker. Every other refused effect is only dropped.
     */
    @Override
    public Optional<HandleResult.Failed<StateMachineSnapshot<MuSigTrade<S>, Flow>, Event>> handleRefusedEffect(
            StateMachineSnapshot<MuSigTrade<S>, Flow> snapshot,
            PersistableEffect effect,
            EffectRefusedException refusal) {
        boolean isTakeOfferRequest = effect instanceof SendMessage<?, ?> send &&
                send.message() instanceof SetupTradeMessage_A;
        if (!isTakeOfferRequest || !(snapshot.document().getExecution().state() instanceof TradeInitialized)) {
            return Optional.empty();
        }
        // The lane logs the message of this cause after it has saved the failure. The message does not name the
        // ban; the waiting confirmation gets the reason of the refusal from the cause.
        EffectRefusedException rejection = new EffectRefusedException("Take offer rejected", refusal.getCause());
        return Optional.of(failFlow(snapshot,
                Flow.EXECUTION,
                MuSigProcessingFailedEvent.takeOfferRejected(),
                rejection));
    }
}
