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

import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.priv.LeavePrivateChatManager;
import bisq.trade.mu_sig_v2.protocol.MuSigTradeState;
import bisq.trade.mu_sig_v2.protocol.MuSigV2Trade;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MuSigArchivedTradeChatLeaveTest {
    private static final String TRADE_ID = "trade";

    private final MuSigOpenTradeChannelService channelService = mock(MuSigOpenTradeChannelService.class);
    private final LeavePrivateChatManager leavePrivateChatManager = mock(LeavePrivateChatManager.class);
    private final MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class);
    private final MuSigArchivedTradeChatLeave chatLeave =
            new MuSigArchivedTradeChatLeave(channelService, leavePrivateChatManager);

    {
        when(channelService.findChannelByTradeId(TRADE_ID)).thenReturn(Optional.of(channel));
    }

    @Test
    void anArchivedTradeLeavesItsChat() {
        chatLeave.onTradeUpdated(trade(new MuSigTradeState.Historical()));

        verify(leavePrivateChatManager).leaveChannel(channel);
    }

    @Test
    void anActiveOrFailedTradeKeepsItsChat() {
        chatLeave.onTradeUpdated(trade(new MuSigTradeState.Active()));
        chatLeave.onTradeUpdated(trade(new MuSigTradeState.Failed()));

        verify(leavePrivateChatManager, never()).leaveChannel(any());
    }

    @Test
    void anArchivedTradeWithoutChatLeavesNothing() {
        when(channelService.findChannelByTradeId(TRADE_ID)).thenReturn(Optional.empty());

        chatLeave.onTradeUpdated(trade(new MuSigTradeState.Historical()));

        verify(leavePrivateChatManager, never()).leaveChannel(any());
    }

    private static MuSigV2Trade<?> trade(MuSigTradeState state) {
        MuSigV2Trade<?> trade = mock(MuSigV2Trade.class);
        when(trade.getId()).thenReturn(TRADE_ID);
        when(trade.getState()).thenReturn(state);
        return trade;
    }
}
