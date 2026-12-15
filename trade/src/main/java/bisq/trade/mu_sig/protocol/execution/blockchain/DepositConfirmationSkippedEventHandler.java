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

package bisq.trade.mu_sig.protocol.execution.blockchain;

import bisq.common.processing.ProtocolLogMessage;
import bisq.common.statemachine.Event;
import bisq.common.statemachine.FlowSnapshot;
import bisq.common.statemachine.Transition;
import bisq.trade.mu_sig.protocol.MuSigProtocolContext;
import bisq.trade.mu_sig.protocol.MuSigTransitionHandler;
import bisq.trade.mu_sig.protocol.events.blockchain.DepositConfirmationSkippedEvent;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionData;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.AccountPayloadReceived;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.DepositTxConfirmed;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/** Development bypass admitted at the command boundary; backend notifications remain deferrable. */
@Slf4j
public final class DepositConfirmationSkippedEventHandler
        extends MuSigTransitionHandler<AccountPayloadReceived, DepositConfirmationSkippedEvent, DepositTxConfirmed,
        MuSigTradeExecutionData> {

    public DepositConfirmationSkippedEventHandler(MuSigProtocolContext context,
                                          FlowSnapshot<AccountPayloadReceived, MuSigTradeExecutionData> flow) {
        super(context, flow);
    }

    @Override
    protected Transition<DepositTxConfirmed, MuSigTradeExecutionData, Event> process(DepositConfirmationSkippedEvent event) {
        String role = context.myRole().isBuyer() ? "Buyer" : "Seller";
        return new Transition<>(flow.to(new DepositTxConfirmed(), data),
                List.of(new ProtocolLogMessage.Shared(
                        new ProtocolLogMessage.Text(role + " saw deposit transaction confirmed"))));
    }
}
