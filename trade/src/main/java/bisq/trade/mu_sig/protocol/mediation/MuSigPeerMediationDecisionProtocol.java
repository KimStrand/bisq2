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

package bisq.trade.mu_sig.protocol.mediation;

import bisq.common.statemachine.Event;
import bisq.common.statemachine.FlowSnapshot;
import bisq.common.statemachine.RuleTable;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.messages.network.MuSigMediationResultRejectionMessage;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigProtocolContext;
import bisq.trade.mu_sig.protocol.MuSigReadOnlyContext;
import bisq.trade.mu_sig.protocol.events.MuSigProcessingFailedEvent;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationDecisionState.Accepted;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationDecisionState.Failed;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationDecisionState.Init;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationDecisionState.Rejected;

/** The peer's decision about the mediation result, learned from the peer's messages after the case is closed. */
public final class MuSigPeerMediationDecisionProtocol
        extends MuSigProtocol<MuSigMediationDecisionState, MuSigMediationDecisionData> {
    private static final RuleTable<MuSigMediationDecisionState, MuSigMediationDecisionData, Event,
            MuSigProtocolContext> RULES =
            RuleTable.<MuSigMediationDecisionState, MuSigMediationDecisionData,
                            Event, MuSigProtocolContext>builder()
                    .rule(Init.class,
                            MuSigCustomPayoutPsbtMessage.class,
                            MuSigCustomPayoutPsbtMessageHandler::new,
                            Accepted.class)

                    .rule(Init.class,
                            MuSigMediationResultRejectionMessage.class,
                            MuSigMediationResultRejectionMessageHandler::new,
                            Rejected.class)

                    .fromAny(MuSigProcessingFailedEvent.class,
                            MediationDecisionProcessingFailedHandler::new,
                            Failed.class)
                    .build();

    @Override
    public boolean isFailed(MuSigMediationDecisionState state) {
        return state instanceof Failed;
    }

    @Override
    protected boolean isReady(MuSigReadOnlyContext context,
                              FlowSnapshot<? extends MuSigMediationDecisionState, MuSigMediationDecisionData> flow,
                              Event event) {
        return context.mediation().orElseThrow().state() instanceof MuSigMediationState.Closed;
    }

    @Override
    public RuleTable<MuSigMediationDecisionState, MuSigMediationDecisionData, Event,
            MuSigProtocolContext> rules() {
        return RULES;
    }
}
