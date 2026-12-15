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
import bisq.common.market.Market;
import bisq.common.observable.Observable;
import bisq.common.observable.ReadOnlyObservable;
import bisq.contract.mu_sig.MuSigContract;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.TradeRole;
import bisq.trade.mu_sig.protocol.MuSigFailureDetails;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import lombok.Getter;

import java.util.Optional;

/**
 * Observable local trade state maintained by {@link MuSigTradeReadModelStore} and exposed read-only through the service.
 * State updates do not acknowledge a disk write. Persistence and preparation errors are transient;
 * neither changes the trade's domain state. Preparation errors describe required setup failures and
 * are cleared when that setup succeeds. Both errors are updated through the lane's snapshot publication.
 */
public final class MuSigTradeReadModel {
    /**
     * Where a trade stands, for the screens. It hides the internal steps of the execution: for example, the steps
     * which set up the deposit transaction are one value.
     */
    public enum Progress {
        INIT,
        /** The traders exchange keys, nonces and signatures for the deposit transaction. */
        DEPOSIT_TX_SETUP,
        /** The taker published the deposit transaction and waits for the maker's account. A maker skips this value. */
        DEPOSIT_TX_PUBLISHED,
        /** The peer's account matched the contract. The trade waits for the confirmation of the deposit transaction. */
        ACCOUNT_PAYLOAD_RECEIVED,
        DEPOSIT_TX_CONFIRMED,
        /** The buyer started the payment. */
        PAYMENT_INITIATED,
        /** The seller learned that the buyer started the payment. */
        PAYMENT_INITIATED_MESSAGE_RECEIVED,
        /** The seller confirmed that the payment arrived. */
        PAYMENT_RECEIPT_CONFIRMED,
        /** The user signed a custom payout. The normal settlement is no longer available. */
        CUSTOM_PAYOUT_SIGNED,
        /** The trade was settled: by cooperative closure, by a custom payout or by the seller's forced closure. */
        CLOSED,
        /** A local step failed. */
        FAILED,
        /** The peer reported a failure. */
        FAILED_AT_PEER;

        /** A closed or failed trade does not change its progress any more. */
        public boolean isFinalState() {
            return this == CLOSED || this == FAILED || this == FAILED_AT_PEER;
        }

        /**
         * Whether the trade is in a step in which the trader can request mediation. Presentation only: the protocol
         * checks each request, and also whether mediation was already requested.
         */
        public boolean allowsMediationRequest() {
            return switch (this) {
                case DEPOSIT_TX_PUBLISHED,
                     ACCOUNT_PAYLOAD_RECEIVED,
                     DEPOSIT_TX_CONFIRMED,
                     PAYMENT_INITIATED,
                     PAYMENT_INITIATED_MESSAGE_RECEIVED,
                     PAYMENT_RECEIPT_CONFIRMED -> true;
                default -> false;
            };
        }

        /**
         * Whether the trade is in a step in which the trader can reject a mediation result. The protocol uses the
         * rule of a mediation request for a rejection. Presentation only: the protocol checks each rejection.
         */
        public boolean allowsMediationResultRejection() {
            return allowsMediationRequest();
        }

        /**
         * Whether the trade is in a step in which the trader can sign the payout of an accepted mediation result.
         * Presentation only: the protocol checks each acceptance.
         */
        public boolean allowsCustomPayoutSigning() {
            return this == DEPOSIT_TX_CONFIRMED ||
                    this == PAYMENT_INITIATED ||
                    this == PAYMENT_INITIATED_MESSAGE_RECEIVED;
        }
    }

    /**
     * The mediation of a trade, for the screens. It is one value, so that its parts always belong to the same update.
     * The result is the proposal of the mediator; each trader accepts or rejects it.
     */
    public record Mediation(Status status,
                            Optional<MuSigMediationResult> result,
                            Decision myDecision,
                            Decision peerDecision) {
        public enum Status {
            NOT_REQUESTED,
            REQUESTED,
            OPEN,
            /** The mediator closed the case with a result. */
            CLOSED,
            /** A step of the mediation failed. The trade itself continues. */
            FAILED
        }

        public enum Decision {
            NONE,
            /** The trader committed to the proposal. Signing the payout is a separate step and can still fail. */
            ACCEPTED,
            REJECTED,
            /** A step of the decision failed. The trader can no longer decide. */
            FAILED
        }

        /** Whether mediation was requested, also if it failed later. A trade has only one mediation. */
        public boolean isRequested() {
            return status != Status.NOT_REQUESTED;
        }

        /** Whether the user can still decide on the result. Presentation only: the protocol checks each decision. */
        public boolean isMyDecisionOpen() {
            return status == Status.CLOSED &&
                    myDecision == Decision.NONE &&
                    result.map(MuSigMediationResult::getMediationPayoutDistributionType)
                            .filter(type -> type != MediationPayoutDistributionType.NO_PAYOUT)
                            .isPresent();
        }

        /** Whether the peer's decision still lets the user accept the result. */
        public boolean peerAllowsAcceptance() {
            return peerDecision == Decision.NONE || peerDecision == Decision.ACCEPTED;
        }
    }

    @Getter
    private final String id;
    @Getter
    private final TradeRole myRole;
    @Getter
    private final MuSigContract contract;
    @Getter
    private final AccountPayload<?> myAccountPayload;
    private final Observable<MuSigTradeState> state;
    private final Observable<Progress> progress;
    private final Observable<Optional<Mediation>> mediation = new Observable<>(Optional.empty());
    private final Observable<Optional<MuSigFailureDetails>> myFailure = new Observable<>(Optional.empty());
    private final Observable<Optional<MuSigFailureDetails>> peerFailure = new Observable<>(Optional.empty());
    private final Observable<Optional<String>> depositTxId = new Observable<>(Optional.empty());
    private final Observable<Optional<AccountPayload<?>>> peerAccountPayload = new Observable<>(Optional.empty());
    private final Observable<Optional<Long>> tradeCompletedDate = new Observable<>(Optional.empty());
    private final Observable<Optional<String>> persistenceError = new Observable<>(Optional.empty());
    private final Observable<Optional<String>> preparationError = new Observable<>(Optional.empty());

    MuSigTradeReadModel(String id,
                        TradeRole myRole,
                        MuSigContract contract,
                        AccountPayload<?> myAccountPayload,
                        MuSigTradeState state,
                        Progress progress) {
        this.id = id;
        this.myRole = myRole;
        this.contract = contract;
        this.myAccountPayload = myAccountPayload;
        this.state = new Observable<>(state);
        this.progress = new Observable<>(progress);
    }

    public MuSigOffer getOffer() {
        return contract.getOffer();
    }

    public Market getMarket() {
        return getOffer().getMarket();
    }

    public long getTakeOfferDate() {
        return contract.getTakeOfferDate();
    }

    public boolean isBuyer() {
        return myRole.isBuyer();
    }

    public String getShortId() {
        return id.substring(0, 8);
    }

    /**
     * The direction of the user in this trade, as the screens show it. In a market whose base currency is not
     * Bitcoin, it is the mirror of the direction of the user's role. For a taker, it is the opposite of the
     * display direction of the offer.
     */
    public Direction getMyDisplayDirection() {
        Direction direction = isBuyer() ? Direction.BUY : Direction.SELL;
        return getMarket().isBaseCurrencyBitcoin() ? direction : direction.mirror();
    }

    public boolean isSellerInDisplayContext() {
        return getMyDisplayDirection().isSell();
    }

    /** An archived trade is history. It is no longer an open trade. */
    public boolean isArchived() {
        return getState() instanceof MuSigTradeState.Historical;
    }

    public MuSigTradeState getState() {
        return state.get();
    }

    void setState(MuSigTradeState state) {
        this.state.set(state);
    }

    public ReadOnlyObservable<MuSigTradeState> stateObservable() {
        return state;
    }

    public Progress getProgress() {
        return progress.get();
    }

    void setProgress(Progress progress) {
        this.progress.set(progress);
    }

    public ReadOnlyObservable<Progress> progressObservable() {
        return progress;
    }

    /** Empty if the contract has no mediator. */
    public Optional<Mediation> getMediation() {
        return mediation.get();
    }

    void setMediation(Optional<Mediation> mediation) {
        this.mediation.set(mediation);
    }

    public ReadOnlyObservable<Optional<Mediation>> mediationObservable() {
        return mediation;
    }

    public Optional<MuSigFailureDetails> getMyFailure() {
        return myFailure.get();
    }

    void setMyFailure(Optional<MuSigFailureDetails> myFailure) {
        this.myFailure.set(myFailure);
    }

    public ReadOnlyObservable<Optional<MuSigFailureDetails>> myFailureObservable() {
        return myFailure;
    }

    public Optional<MuSigFailureDetails> getPeerFailure() {
        return peerFailure.get();
    }

    void setPeerFailure(Optional<MuSigFailureDetails> peerFailure) {
        this.peerFailure.set(peerFailure);
    }

    public ReadOnlyObservable<Optional<MuSigFailureDetails>> peerFailureObservable() {
        return peerFailure;
    }

    /** A placeholder until the backend provides the ID, as in V1. */
    public Optional<String> getDepositTxId() {
        return depositTxId.get();
    }

    void setDepositTxId(Optional<String> depositTxId) {
        this.depositTxId.set(depositTxId);
    }

    /** The peer's account payload, which matched the contract. */
    public Optional<AccountPayload<?>> getPeerAccountPayload() {
        return peerAccountPayload.get();
    }

    void setPeerAccountPayload(Optional<AccountPayload<?>> peerAccountPayload) {
        this.peerAccountPayload.set(peerAccountPayload);
    }

    /** The time of the step which closed the trade. A failed trade has no completion date. */
    public Optional<Long> getTradeCompletedDate() {
        return tradeCompletedDate.get();
    }

    void setTradeCompletedDate(Optional<Long> tradeCompletedDate) {
        this.tradeCompletedDate.set(tradeCompletedDate);
    }

    public Optional<String> getPreparationError() {
        return preparationError.get();
    }

    void setPreparationError(Optional<String> preparationError) {
        this.preparationError.set(preparationError);
    }

    public ReadOnlyObservable<Optional<String>> preparationErrorObservable() {
        return preparationError;
    }

    public Optional<String> getPersistenceError() {
        return persistenceError.get();
    }

    void setPersistenceError(Optional<String> persistenceError) {
        this.persistenceError.set(persistenceError);
    }

    public ReadOnlyObservable<Optional<String>> persistenceErrorObservable() {
        return persistenceError;
    }
}
