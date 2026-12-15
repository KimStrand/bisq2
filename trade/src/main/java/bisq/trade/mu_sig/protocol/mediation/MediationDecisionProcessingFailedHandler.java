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

import bisq.common.processing.ProtocolLogMessage;
import bisq.common.statemachine.Event;
import bisq.common.statemachine.FlowSnapshot;
import bisq.common.statemachine.Transition;
import bisq.trade.mu_sig.protocol.MuSigFailureDetails;
import bisq.trade.mu_sig.protocol.MuSigProtocolContext;
import bisq.trade.mu_sig.protocol.events.MuSigProcessingFailedEvent;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationDecisionState.Failed;

import java.util.List;

/** Records a terminal flow failure without sending the fatal trade error message. */
final class MediationDecisionProcessingFailedHandler
        extends MuSigMediationDecisionHandler<MuSigMediationDecisionState, MuSigProcessingFailedEvent, Failed> {
    MediationDecisionProcessingFailedHandler(MuSigProtocolContext context,
                                             FlowSnapshot<MuSigMediationDecisionState, MuSigMediationDecisionData> flow) {
        super(context, flow);
    }

    @Override
    protected Transition<Failed, MuSigMediationDecisionData, Event> process(MuSigProcessingFailedEvent event) {
        MuSigFailureDetails failure = new MuSigFailureDetails(event.getTradeProtocolFailure(),
                event.getErrorMessage(),
                event.getStackTrace());
        return new Transition<>(flow.to(new Failed(), data.withFailure(failure)),
                List.of(new ProtocolLogMessage.Shared(
                        new ProtocolLogMessage.Text("Mediation decision processing failed"))));
    }
}
