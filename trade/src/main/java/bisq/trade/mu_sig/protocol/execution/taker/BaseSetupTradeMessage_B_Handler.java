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

package bisq.trade.mu_sig.protocol.execution.taker;

import bisq.common.processing.ProtocolLogMessage;
import bisq.common.processing.SendMessage;
import bisq.common.statemachine.Event;
import bisq.common.statemachine.FlowSnapshot;
import bisq.common.statemachine.Transition;
import bisq.common.util.StringUtils;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_B;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.protocol.MuSigProtocolContext;
import bisq.trade.mu_sig.protocol.MuSigTransitionHandler;
import bisq.trade.mu_sig.protocol.execution.MuSigContractVerifier;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionData;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.NonceSharesAndPartialSignaturesCreated;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.TradeInitialized;
import bisq.trade.mu_sig.protocol.execution.NonceSharesRequestUtil;
import bisq.trade.mu_sig.protocol.execution.PartialSignaturesRequestUtil;
import bisq.trade.protobuf.NonceSharesRequest;
import bisq.trade.protobuf.PartialSignaturesRequest;

import java.util.List;
import java.util.Optional;

public abstract class BaseSetupTradeMessage_B_Handler
        extends MuSigTransitionHandler<TradeInitialized, SetupTradeMessage_B, NonceSharesAndPartialSignaturesCreated,
        MuSigTradeExecutionData> {

    protected BaseSetupTradeMessage_B_Handler(MuSigProtocolContext context,
                                              FlowSnapshot<TradeInitialized, MuSigTradeExecutionData> flow) {
        super(context, flow);
    }

    @Override
    protected void verify(SetupTradeMessage_B message) {
        MuSigContractVerifier.verifyPeer(serviceProvider.getContractService(),
                contract,
                data.getMyContractSignature().orElseThrow(() ->
                        new IllegalStateException("Our contract signature is required to verify the peer's contract")),
                message.getContract(),
                message.getContractSignatureData());
    }

    @Override
    protected Transition<NonceSharesAndPartialSignaturesCreated, MuSigTradeExecutionData, Event> process(
            SetupTradeMessage_B message) {
        NonceSharesRequest nonceSharesRequest =
                NonceSharesRequestUtil.createRequest(tradeId, context.tradeAmount(), message.getPubKeyShares());
        NonceSharesMessage myNonceShares = callBackend("getNonceShares",
                () -> blockingStub.getNonceShares(nonceSharesRequest),
                NonceSharesMessage::fromProto);

        PartialSignaturesRequest partialSignaturesRequest = PartialSignaturesRequest.newBuilder()
                .setTradeId(tradeId)
                .setPeersNonceShares(NonceSharesMessage.from(message.getNonceShares()).toProto(true))
                .addAllRedirectionReceivers(PartialSignaturesRequestUtil
                        .getBurningMenDPTReceivers(myNonceShares.getRedirectionAmountMsat()))
                .build();
        PartialSignaturesMessage myPartialSignatures = callBackend("getPartialSignatures",
                () -> blockingStub.getPartialSignatures(partialSignaturesRequest),
                PartialSignaturesMessage::fromProto);

        SetupTradeMessage_C outgoing = new SetupTradeMessage_C(StringUtils.createUid(),
                tradeId,
                context.protocolVersion(),
                context.myNetworkId(),
                context.peerNetworkId(),
                NonceShares.from(myNonceShares),
                getPartialSignatures(myPartialSignatures));
        String role = context.myRole().isBuyer() ? "Taker (as buyer)" : "Taker (as seller)";
        String peerRole = context.myRole().isBuyer() ? "seller" : "buyer";
        return new Transition<>(flow.to(new NonceSharesAndPartialSignaturesCreated(), data.toBuilder()
                .peerContractSignature(Optional.of(message.getContractSignatureData()))
                .peerPubKeyShares(Optional.of(message.getPubKeyShares()))
                .peerNonceShares(Optional.of(message.getNonceShares()))
                .myNonceShares(Optional.of(myNonceShares))
                .myPartialSignatures(Optional.of(myPartialSignatures))
                .build()),
                List.of(new SendMessage<>(outgoing, context.peerNetworkId()),
                        new ProtocolLogMessage.Shared(
                                new ProtocolLogMessage.Text(role + " received peers pubKeyShares and nonceShares.\n"
                        + role + " created his nonceShares and partialSignatures.\n"
                        + role + " sent his nonceShares and his partialSignatures to " + peerRole + "."))));
    }

    protected abstract PartialSignatures getPartialSignatures(PartialSignaturesMessage myPartialSignatures);
}
