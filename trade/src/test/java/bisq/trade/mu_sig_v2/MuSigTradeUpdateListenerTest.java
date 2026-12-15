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

import bisq.common.statemachine.StateMachineSnapshot;
import bisq.trade.mu_sig_v2.protocol.MuSigProtocol.Flow;
import bisq.trade.mu_sig_v2.protocol.MuSigV2Trade;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class MuSigTradeUpdateListenerTest {
    private final MuSigTradeReadModelStore readModelStore = mock(MuSigTradeReadModelStore.class);
    private final MuSigArchivedTradeChatLeave archivedTradeChatLeave = mock(MuSigArchivedTradeChatLeave.class);
    private final MuSigTradeUpdateListener listener = new MuSigTradeUpdateListener(readModelStore,
            mock(MuSigTakenOfferRemoval.class),
            mock(MuSigPeerContactAddition.class),
            archivedTradeChatLeave);
    private final MuSigV2Trade<?> trade = mock(MuSigV2Trade.class);
    private final StateMachineSnapshot<MuSigV2Trade<?>, Flow> snapshot = new StateMachineSnapshot<>(trade, Map.of());

    @Test
    void anUnsavedStateUpdatesTheReadModelButLeavesNoChatUntilItIsSaved() {
        Optional<RuntimeException> saveFailure = Optional.of(new IllegalStateException("Disk full"));

        listener.onSnapshot(snapshot, saveFailure, Optional.empty());

        verify(readModelStore).onTradeUpdated(snapshot, saveFailure, Optional.empty());
        verify(archivedTradeChatLeave, never()).onTradeUpdated(any());

        listener.onSnapshot(snapshot, Optional.empty(), Optional.empty());

        verify(archivedTradeChatLeave).onTradeUpdated(trade);
    }
}
