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

import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.priv.LeavePrivateChatManager;
import bisq.trade.mu_sig_v2.protocol.MuSigTradeState;
import bisq.trade.mu_sig_v2.protocol.MuSigV2Trade;

/**
 * Leaves the chat of an archived trade, as V1 does when the user closes a trade. Leaving removes the chat and sends
 * a leave message to the peer and the dispute agents. The rule only looks at the current trade, so it also catches
 * up after a restart, for example when the node stopped between the archive and the leave. The caller passes only
 * saved states, and the setup of an archived trade does not create its chat again. Best effort: the caller logs a
 * failure, and the trade is unaffected.
 */
final class MuSigArchivedTradeChatLeave {
    private final MuSigOpenTradeChannelService channelService;
    private final LeavePrivateChatManager leavePrivateChatManager;

    MuSigArchivedTradeChatLeave(MuSigOpenTradeChannelService channelService,
                                LeavePrivateChatManager leavePrivateChatManager) {
        this.channelService = channelService;
        this.leavePrivateChatManager = leavePrivateChatManager;
    }

    void onTradeUpdated(MuSigV2Trade<?> trade) {
        if (trade.getState() instanceof MuSigTradeState.Historical) {
            channelService.findChannelByTradeId(trade.getId()).ifPresent(leavePrivateChatManager::leaveChannel);
        }
    }
}
