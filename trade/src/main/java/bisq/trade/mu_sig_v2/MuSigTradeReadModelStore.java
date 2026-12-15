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

package bisq.trade.mu_sig_v2;

import bisq.common.observable.map.ObservableHashMap;
import bisq.common.observable.map.ReadOnlyObservableMap;
import bisq.common.statemachine.StateMachineSnapshot;
import bisq.common.util.ExceptionUtil;
import bisq.common.util.StringUtils;
import bisq.trade.mu_sig_v2.MuSigTradeReadModel.Mediation;
import bisq.trade.mu_sig_v2.MuSigTradeReadModel.Progress;
import bisq.trade.mu_sig_v2.protocol.MuSigProtocol.Flow;
import bisq.trade.mu_sig_v2.protocol.MuSigV2Trade;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.AccountPayloadReceived;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.CustomPayoutClosedTrade;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.CustomPayoutSigned;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.DepositTxConfirmed;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.DepositTxSignedAndPublished;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.Failed;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.FailedAtPeer;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.Init;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.NonceSharesAndPartialSignaturesCreated;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.PartialSignaturesCreatedAndDepositTxSigned;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.PaymentInitiated;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.PaymentInitiatedMessageReceived;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.PaymentReceiptConfirmed;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.SellerForceClosedTrade;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.TradeClosed;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.TradeInitialized;
import bisq.trade.mu_sig_v2.protocol.execution.MuSigTradeExecutionState.TradeInitializedAndNonceSharesCreated;
import bisq.trade.mu_sig_v2.protocol.mediation.MuSigMediationDecisionState;
import bisq.trade.mu_sig_v2.protocol.mediation.MuSigMediationState;
import bisq.trade.mu_sig_v2.protocol.mediation.MuSigV2Mediation;
import bisq.trade.mu_sig_v2.protocol.mediation.MuSigV2MediationData;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

/**
 * Keeps one observable read-model instance per trade in memory, rebuilt from saved trades at startup.
 * MuSigTradeUpdateListener passes each published trade: at startup the restored trades before recovery, later each
 * update on the trade's lane.
 * Different trade IDs may be updated concurrently. Callers observe the collection and each model read-only.
 */
@Slf4j
final class MuSigTradeReadModelStore {
    private final ObservableHashMap<String, MuSigTradeReadModel> readModelByTradeId = new ObservableHashMap<>();

    /** Updates an existing model or publishes a fully populated new model, notifying the map only on insertion. */
    void onTradeUpdated(StateMachineSnapshot<MuSigV2Trade<?>, Flow> snapshot,
                        Optional<RuntimeException> persistenceFailure,
                        Optional<RuntimeException> setupFailure) {
        MuSigV2Trade<?> trade = snapshot.document();
        MuSigTradeReadModel readModel = readModelByTradeId.get(trade.getId());
        boolean isNew = readModel == null;
        if (isNew) {
            readModel = new MuSigTradeReadModel(trade.getId(),
                    trade.getMyRole(),
                    trade.getContract(),
                    trade.getMyAccountPayload(),
                    trade.getState(),
                    toProgress(trade.getExecution().state()));
        }

        // Make failure details, the data of the trade steps and the mediation available before notifying state
        // observers.
        readModel.setPersistenceError(persistenceFailure.map(ExceptionUtil::getRootCauseMessage));
        readModel.setPreparationError(setupFailure.map(ExceptionUtil::getRootCauseMessage));
        readModel.setMyFailure(trade.getExecution().data().getMyFailure());
        readModel.setPeerFailure(trade.getExecution().data().getPeerFailure());
        readModel.setDepositTxId(trade.getExecution().data().getDepositTxId());
        readModel.setPeerAccountPayload(trade.getExecution().data().getPeerAccountPayload());
        readModel.setTradeCompletedDate(trade.getExecution().data().getTradeCompletedDate());
        readModel.setMediation(trade.getMediation().map(MuSigTradeReadModelStore::toMediation));
        readModel.setState(trade.getState());
        readModel.setProgress(toProgress(trade.getExecution().state()));

        if (isNew) {
            try {
                readModelByTradeId.put(trade.getId(), readModel);
            } catch (Throwable failure) {
                // The map already contains the model; observers must not fail initialization or recovery.
                log.warn("Read model observer failed for trade {}", StringUtils.sanitizeForLog(trade.getId()), failure);
            }
        }
    }

    MuSigTradeReadModel get(String tradeId) {
        return find(tradeId).orElseThrow(() -> new IllegalArgumentException("Unknown trade: " + tradeId));
    }

    Optional<MuSigTradeReadModel> find(String tradeId) {
        return Optional.ofNullable(readModelByTradeId.get(tradeId));
    }

    ReadOnlyObservableMap<String, MuSigTradeReadModel> getAll() {
        return readModelByTradeId;
    }

    private static Progress toProgress(MuSigTradeExecutionState executionState) {
        return switch (executionState) {
            case Init ignored -> Progress.INIT;
            case TradeInitialized ignored -> Progress.DEPOSIT_TX_SETUP;
            case TradeInitializedAndNonceSharesCreated ignored -> Progress.DEPOSIT_TX_SETUP;
            case NonceSharesAndPartialSignaturesCreated ignored -> Progress.DEPOSIT_TX_SETUP;
            case PartialSignaturesCreatedAndDepositTxSigned ignored -> Progress.DEPOSIT_TX_SETUP;
            case DepositTxSignedAndPublished ignored -> Progress.DEPOSIT_TX_PUBLISHED;
            case AccountPayloadReceived ignored -> Progress.ACCOUNT_PAYLOAD_RECEIVED;
            case DepositTxConfirmed ignored -> Progress.DEPOSIT_TX_CONFIRMED;
            case PaymentInitiated ignored -> Progress.PAYMENT_INITIATED;
            case PaymentInitiatedMessageReceived ignored -> Progress.PAYMENT_INITIATED_MESSAGE_RECEIVED;
            case PaymentReceiptConfirmed ignored -> Progress.PAYMENT_RECEIPT_CONFIRMED;
            case CustomPayoutSigned ignored -> Progress.CUSTOM_PAYOUT_SIGNED;
            case CustomPayoutClosedTrade ignored -> Progress.CLOSED;
            case SellerForceClosedTrade ignored -> Progress.CLOSED;
            case TradeClosed ignored -> Progress.CLOSED;
            case Failed ignored -> Progress.FAILED;
            case FailedAtPeer ignored -> Progress.FAILED_AT_PEER;
        };
    }

    private static Mediation toMediation(MuSigV2Mediation<? extends MuSigMediationState> mediation) {
        return new Mediation(toStatus(mediation.state()),
                mediation.data().signedResult().map(MuSigV2MediationData.SignedResult::result),
                toDecision(mediation.myDecision().state()),
                toDecision(mediation.peerDecision().state()));
    }

    private static Mediation.Status toStatus(MuSigMediationState state) {
        return switch (state) {
            case MuSigMediationState.Init ignored -> Mediation.Status.NOT_REQUESTED;
            case MuSigMediationState.Requested ignored -> Mediation.Status.REQUESTED;
            case MuSigMediationState.Open ignored -> Mediation.Status.OPEN;
            case MuSigMediationState.Closed ignored -> Mediation.Status.CLOSED;
            case MuSigMediationState.Failed ignored -> Mediation.Status.FAILED;
        };
    }

    private static Mediation.Decision toDecision(MuSigMediationDecisionState state) {
        return switch (state) {
            case MuSigMediationDecisionState.Init ignored -> Mediation.Decision.NONE;
            case MuSigMediationDecisionState.Accepted ignored -> Mediation.Decision.ACCEPTED;
            case MuSigMediationDecisionState.Rejected ignored -> Mediation.Decision.REJECTED;
            case MuSigMediationDecisionState.Failed ignored -> Mediation.Decision.FAILED;
        };
    }
}
