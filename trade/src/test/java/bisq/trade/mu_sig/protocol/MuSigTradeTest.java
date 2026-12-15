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

package bisq.trade.mu_sig.protocol;

import bisq.account.accounts.AccountPayload;
import bisq.common.statemachine.FlowSnapshot;
import bisq.contract.Party;
import bisq.contract.Role;
import bisq.contract.TradeId;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.network.identity.NetworkId;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.trade.TradeRole;
import bisq.trade.mu_sig.MuSigTradeRecord;
import bisq.trade.mu_sig.MuSigTradeTestFactory;
import bisq.trade.mu_sig.protocol.events.mediation.MediationRequestedEvent;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState.Init;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionState;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecution;
import bisq.trade.mu_sig.protocol.execution.MuSigTradeExecutionData;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationDecisionState;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationState;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationData;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationDecision;
import bisq.trade.mu_sig.protocol.mediation.MuSigMediationDecisionData;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigTradeTest {
    @ParameterizedTest
    @EnumSource(TradeRole.class)
    void creationInitializesEveryConfiguredFlow(TradeRole role) {
        var fixedData = tradeFor(role, "local");
        var contract = fixedData.getContract();
        when(contract.getMediator()).thenReturn(Optional.of(mock(UserProfile.class)));

        var trade = MuSigTrade.create(contract,
                fixedData.getMyIdentity(),
                role,
                fixedData.getMyAccountPayload());

        assertEquals(MuSigProtocol.VERSION, trade.getProtocolVersion());
        assertInstanceOf(MuSigTradeExecutionState.Init.class, trade.getExecution().state());
        var mediation = trade.getMediation().orElseThrow();
        assertInstanceOf(MuSigMediationState.Init.class, mediation.state());
        assertInstanceOf(MuSigMediationDecisionState.Init.class, mediation.myDecision().state());
        assertInstanceOf(MuSigMediationDecisionState.Init.class, mediation.peerDecision().state());
        assertEquals(new MuSigTradeState.Active(), trade.getState());

        when(contract.getMediator()).thenReturn(Optional.empty());
        var withoutMediator = MuSigTrade.create(contract,
                fixedData.getMyIdentity(),
                role,
                fixedData.getMyAccountPayload());
        assertTrue(withoutMediator.getMediation().isEmpty());
    }

    @Test
    void theMediationFlowsExistOnlyWithAMediationCase() {
        var mediated = tradeFor(TradeRole.SELLER_AS_TAKER, "taker");

        assertEquals(Set.of(MuSigProtocol.Flow.values()), mediated.getFlows());
        assertEquals(Set.of(MuSigProtocol.Flow.TRADE, MuSigProtocol.Flow.EXECUTION),
                withoutMediation(mediated).getFlows());
    }

    @Test
    void aRecordRejectsProcessingHistoryOfAFlowWhichTheTradeDoesNotHave() {
        var mediated = tradeFor(TradeRole.SELLER_AS_TAKER, "taker");
        var withoutMediation = withoutMediation(mediated);
        Map<MuSigProtocol.Flow, Set<Class<?>>> history =
                Map.of(MuSigProtocol.Flow.MEDIATION, Set.of(MediationRequestedEvent.class));

        assertDoesNotThrow(() -> new MuSigTradeRecord(mediated, history, List.of(), List.of(), List.of()));
        var failure = assertThrows(IllegalArgumentException.class,
                () -> new MuSigTradeRecord(withoutMediation, history, List.of(), List.of(), List.of()));
        assertEquals("Processing history contains a flow that is absent from the trade", failure.getMessage());
    }

    @Test
    void aClosedExecutionNeedsItsCompletionDate() {
        var withoutDate = MuSigTradeExecutionData.builder().build();
        var withDate = withoutDate.toBuilder().tradeCompletedDate(Optional.of(100L)).build();

        for (MuSigTradeExecutionState closed : List.of(new MuSigTradeExecutionState.TradeClosed(),
                new MuSigTradeExecutionState.CustomPayoutClosedTrade(),
                new MuSigTradeExecutionState.SellerForceClosedTrade())) {
            assertThrows(IllegalArgumentException.class, () -> new MuSigTradeExecution<>(closed, withoutDate));
            assertDoesNotThrow(() -> new MuSigTradeExecution<>(closed, withDate));
        }
        // A failed trade is not completed, so it needs no date.
        assertDoesNotThrow(() -> new MuSigTradeExecution<>(new MuSigTradeExecutionState.Failed(), withoutDate));
        assertDoesNotThrow(() -> new MuSigTradeExecution<>(new MuSigTradeExecutionState.FailedAtPeer(), withoutDate));
    }

    @Test
    void bothPartiesDeriveTheIdFromTheAgreedTaker() {
        var taker = tradeFor(TradeRole.SELLER_AS_TAKER, "taker");
        var maker = tradeFor(TradeRole.BUYER_AS_MAKER, "maker");

        assertEquals(TradeId.create("offer", "taker", 100L), taker.getId());
        assertEquals(taker.getId(), maker.getId());
    }

    @Test
    void updatesPreserveTheSuppliedIdTradeStateAndFixedDataAcrossBothFlows() {
        var initial = tradeFor(TradeRole.SELLER_AS_TAKER, "taker");
        String suppliedId = TradeId.create("earlier-offer", "taker", 99L);
        MuSigTrade<Init> trade = new MuSigTrade<>(suppliedId,
                new MuSigTradeState.Historical(),
                new MuSigTradeData(initial.getContract(),
                        initial.getMyIdentity(),
                        initial.getMyRole(),
                        initial.getProtocolVersion(),
                        initial.getMyAccountPayload()),
                initial.getExecution(),
                initial.getMediation());
        assertNotEquals(initial.getId(), trade.getId());

        var afterExecution = trade.withExecution(trade.getExecution().to(new Init(),
                MuSigTradeExecutionData.builder().build()));
        var afterMediation = afterExecution.withMediation(
                FlowSnapshot.of(new MuSigMediationState.Init(), MuSigMediationData.initial()));

        assertEquals(suppliedId, afterExecution.getId());
        assertEquals(suppliedId, afterMediation.getId());
        assertEquals(suppliedId.substring(0, 8), afterMediation.getShortId());
        assertEquals(new MuSigTradeState.Historical(), afterExecution.getState());
        assertEquals(new MuSigTradeState.Historical(), afterMediation.getState());
        assertFixedDataUnchanged(trade, afterExecution);
        assertFixedDataUnchanged(trade, afterMediation);
    }

    @Test
    void parentTransitionsPreserveBothFlowsAndLeaveThePreviousSnapshotUnchanged() {
        var initial = tradeFor(TradeRole.SELLER_AS_TAKER, "taker")
                .withMediation(FlowSnapshot.of(new MuSigMediationState.Init(), MuSigMediationData.initial()));

        var historical = initial.withTradeFlow(FlowSnapshot.of(new MuSigTradeState.Historical(), initial.getData()));

        assertEquals(new MuSigTradeState.Active(), initial.getState());
        assertEquals(new MuSigTradeState.Historical(), historical.getState());
        assertSame(initial.getData(), historical.getData());
        assertEquals(initial.getId(), historical.getId());
        assertFixedDataUnchanged(initial, historical);
        assertSame(initial.getExecution(), historical.getExecution());
        assertSame(initial.getMediation().orElseThrow(), historical.getMediation().orElseThrow());
    }

    @Test
    void aCaseTransitionKeepsBothDecisions() {
        var trade = tradeFor(TradeRole.SELLER_AS_TAKER, "taker");
        var before = trade.getMediation().orElseThrow();

        var updated = trade.withMediation(FlowSnapshot.of(new MuSigMediationState.Closed(), before.data()));
        var after = updated.getMediation().orElseThrow();

        assertEquals(new MuSigMediationState.Closed(), after.state());
        assertSame(before.data(), after.data());
        assertSame(before.myDecision(), after.myDecision());
        assertSame(before.peerDecision(), after.peerDecision());
        assertSame(trade.getData(), updated.getData());
        assertSame(trade.getState(), updated.getState());
        assertSame(trade.getExecution(), updated.getExecution());
    }

    @Test
    void decisionWritersPreserveTheirParentAndTheOtherDecision() {
        var trade = tradeFor(TradeRole.SELLER_AS_TAKER, "taker");
        var before = trade.getMediation().orElseThrow();
        var accepted = new MuSigMediationDecision<>(new MuSigMediationDecisionState.Accepted(),
                MuSigMediationDecisionData.initial());
        var afterMine = trade.withMyMediationDecision(accepted);
        var afterPeer = afterMine.withPeerMediationDecision(accepted);

        assertEquals(accepted, afterMine.getMediation().orElseThrow().myDecision());
        assertSame(before.peerDecision(), afterMine.getMediation().orElseThrow().peerDecision());
        assertSame(afterMine.getMediation().orElseThrow().myDecision(),
                afterPeer.getMediation().orElseThrow().myDecision());
        assertEquals(accepted, afterPeer.getMediation().orElseThrow().peerDecision());
        for (var updated : List.of(afterMine, afterPeer)) {
            var mediation = updated.getMediation().orElseThrow();
            assertSame(before.state(), mediation.state());
            assertSame(before.data(), mediation.data());
            assertSame(trade.getState(), updated.getState());
            assertSame(trade.getData(), updated.getData());
            assertSame(trade.getExecution(), updated.getExecution());
        }
    }

    private void assertFixedDataUnchanged(MuSigTrade<?> before, MuSigTrade<?> after) {
        assertSame(before.getContract(), after.getContract());
        assertSame(before.getMyIdentity(), after.getMyIdentity());
        assertEquals(before.getMyRole(), after.getMyRole());
        assertEquals(before.getProtocolVersion(), after.getProtocolVersion());
        assertSame(before.getMyAccountPayload(), after.getMyAccountPayload());
    }

    private static MuSigTrade<Init> withoutMediation(MuSigTrade<Init> trade) {
        return new MuSigTrade<>(trade.getId(),
                trade.getState(),
                trade.getData(),
                trade.getExecution(),
                Optional.empty());
    }

    private MuSigTrade<Init> tradeFor(TradeRole role, String localId) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn("offer");
        NetworkId takerNetworkId = mock(NetworkId.class);
        when(takerNetworkId.getId()).thenReturn("taker");
        MuSigContract contract = mock(MuSigContract.class);
        when(contract.getOffer()).thenReturn(offer);
        when(contract.getMediator()).thenReturn(Optional.of(mock(UserProfile.class)));
        when(contract.getTaker()).thenReturn(new Party(Role.TAKER, takerNetworkId));
        when(contract.getTakeOfferDate()).thenReturn(100L);
        NetworkId localNetworkId = mock(NetworkId.class);
        when(localNetworkId.getId()).thenReturn(localId);
        Identity identity = mock(Identity.class);
        when(identity.getNetworkId()).thenReturn(localNetworkId);
        return MuSigTradeTestFactory.tradeAt(contract,
                identity,
                role,
                "1.0.0",
                mock(AccountPayload.class),
                new Init());
    }
}
