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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state;

import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.mu_sig.MuSigTradeReadModel;
import bisq.trade.mu_sig.MuSigTradeReadModel.Mediation;
import bisq.trade.mu_sig.MuSigTradeReadModel.Progress;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MuSigTradeStateControllerTest {
    private static final Optional<MuSigMediationResult> CUSTOM_PAYOUT =
            Optional.of(createResult(MediationPayoutDistributionType.CUSTOM_PAYOUT));

    @Test
    void acceptanceStartsUnavailable() {
        MuSigTradeStateModel model = new MuSigTradeStateModel();

        MuSigTradeStateController.updateMediationResultControls(model);

        assertThat(model.getMediationResultAcceptanceAvailable().get()).isFalse();
        assertThat(model.getMediationResultRejectionAvailable().get()).isFalse();
        assertThat(model.getShowMediationResultDecisionButtons().get()).isFalse();
    }

    @Test
    void acceptanceIsAvailableOnlyInTheDepositConfirmedSigningWindow() {
        MuSigTradeStateModel model = createEligibleModel();
        Set<Progress> signingStates = Set.of(Progress.DEPOSIT_TX_CONFIRMED,
                Progress.PAYMENT_INITIATED,
                Progress.PAYMENT_INITIATED_MESSAGE_RECEIVED);

        for (Progress progress : Progress.values()) {
            model.getProgress().set(progress);
            MuSigTradeStateController.updateMediationResultControls(model);

            assertThat(model.getMediationResultAcceptanceAvailable().get())
                    .as("Acceptance availability in %s", progress)
                    .isEqualTo(signingStates.contains(progress));
        }
    }

    @Test
    void rejectionIsAvailableOnlyWhileTheDepositTransactionIsPublishedOrReceived() {
        MuSigTradeStateModel model = createEligibleModel();
        Set<Progress> rejectionStates = Set.of(Progress.DEPOSIT_TX_PUBLISHED,
                Progress.ACCOUNT_PAYLOAD_RECEIVED,
                Progress.DEPOSIT_TX_CONFIRMED,
                Progress.PAYMENT_INITIATED,
                Progress.PAYMENT_INITIATED_MESSAGE_RECEIVED,
                Progress.PAYMENT_RECEIPT_CONFIRMED);

        for (Progress progress : Progress.values()) {
            model.getProgress().set(progress);
            MuSigTradeStateController.updateMediationResultControls(model);

            assertThat(model.getMediationResultRejectionAvailable().get())
                    .as("Rejection availability in %s", progress)
                    .isEqualTo(rejectionStates.contains(progress));
            // The step only disables a button. It does not hide the buttons.
            assertThat(model.getShowMediationResultDecisionButtons().get())
                    .as("Decision buttons in %s", progress)
                    .isTrue();
        }
    }

    @Test
    void decidingRequiresClosedMediation() {
        MuSigTradeStateModel model = createEligibleModel();

        for (Mediation.Status status : Mediation.Status.values()) {
            setMediation(model, status, CUSTOM_PAYOUT, Mediation.Decision.NONE, Mediation.Decision.NONE);

            assertDecision(model, status == Mediation.Status.CLOSED, status == Mediation.Status.CLOSED, status);
        }
    }

    @Test
    void decidingRequiresMediation() {
        MuSigTradeStateModel model = createEligibleModel();

        model.getMediation().set(Optional.empty());
        MuSigTradeStateController.updateMediationResultControls(model);

        assertDecision(model, false, false, "no mediation");
    }

    @Test
    void decidingRequiresAResultOtherThanNoPayout() {
        MuSigTradeStateModel model = createEligibleModel();

        setMediation(model, Mediation.Status.CLOSED,
                Optional.empty(),
                Mediation.Decision.NONE, Mediation.Decision.NONE);
        assertDecision(model, false, false, "no result");

        setMediation(model, Mediation.Status.CLOSED,
                Optional.of(createResult(MediationPayoutDistributionType.NO_PAYOUT)),
                Mediation.Decision.NONE, Mediation.Decision.NONE);
        assertDecision(model, false, false, "no payout");

        setMediation(model, Mediation.Status.CLOSED, CUSTOM_PAYOUT, Mediation.Decision.NONE, Mediation.Decision.NONE);
        assertDecision(model, true, true, "custom payout");
    }

    @Test
    void aLocalDecisionPreventsAnotherOne() {
        MuSigTradeStateModel model = createEligibleModel();

        for (Mediation.Decision decision : Mediation.Decision.values()) {
            setMediation(model, Mediation.Status.CLOSED, CUSTOM_PAYOUT, decision, Mediation.Decision.NONE);

            boolean undecided = decision == Mediation.Decision.NONE;
            assertDecision(model, undecided, undecided, decision);
        }
    }

    @Test
    void aRejectedOrFailedPeerDecisionPreventsOnlyAcceptance() {
        MuSigTradeStateModel model = createEligibleModel();

        for (Mediation.Decision decision : Mediation.Decision.values()) {
            setMediation(model, Mediation.Status.CLOSED, CUSTOM_PAYOUT, Mediation.Decision.NONE, decision);

            boolean acceptable = decision == Mediation.Decision.NONE || decision == Mediation.Decision.ACCEPTED;
            assertDecision(model, true, acceptable, decision);
        }
    }

    private static MuSigTradeStateModel createEligibleModel() {
        MuSigTradeStateModel model = new MuSigTradeStateModel();
        model.getTrade().set(mock(MuSigTradeReadModel.class));
        model.getProgress().set(Progress.DEPOSIT_TX_CONFIRMED);
        setMediation(model, Mediation.Status.CLOSED, CUSTOM_PAYOUT, Mediation.Decision.NONE, Mediation.Decision.NONE);
        assertDecision(model, true, true, "eligible");
        return model;
    }

    private static void setMediation(MuSigTradeStateModel model,
                                     Mediation.Status status,
                                     Optional<MuSigMediationResult> result,
                                     Mediation.Decision myDecision,
                                     Mediation.Decision peerDecision) {
        model.getMediation().set(Optional.of(new Mediation(status, result, myDecision, peerDecision)));
        MuSigTradeStateController.updateMediationResultControls(model);
    }

    private static void assertDecision(MuSigTradeStateModel model,
                                       boolean canDecide,
                                       boolean canAccept,
                                       Object description) {
        assertThat(model.getShowMediationResultDecisionButtons().get())
                .as("Decision buttons with %s", description)
                .isEqualTo(canDecide);
        assertThat(model.getMediationResultAcceptanceAvailable().get())
                .as("Acceptance availability with %s", description)
                .isEqualTo(canAccept);
        // The eligible model is in a step which allows a rejection.
        assertThat(model.getMediationResultRejectionAvailable().get())
                .as("Rejection availability with %s", description)
                .isEqualTo(canDecide);
    }

    private static MuSigMediationResult createResult(MediationPayoutDistributionType distributionType) {
        boolean noPayout = distributionType == MediationPayoutDistributionType.NO_PAYOUT;
        return new MuSigMediationResult(HexFormat.of().parseHex("ab".repeat(20)), MediationResultReason.OTHER,
                distributionType, noPayout ? Optional.empty() : Optional.of(90_000L),
                noPayout ? Optional.empty() : Optional.of(60_000L), Optional.empty(), Optional.empty());
    }
}
