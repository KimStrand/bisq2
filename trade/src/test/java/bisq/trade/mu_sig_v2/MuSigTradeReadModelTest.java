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

import bisq.account.accounts.AccountPayload;
import bisq.contract.mu_sig.MuSigContract;
import bisq.offer.Direction;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.TradeRole;
import bisq.trade.mu_sig_v2.MuSigTradeReadModel.Mediation;
import bisq.trade.mu_sig_v2.MuSigTradeReadModel.Progress;
import bisq.trade.mu_sig_v2.protocol.MuSigTradeState;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigTradeReadModelTest {
    @Test
    void theOfferIsTheOfferOfTheContract() {
        MuSigTradeReadModel readModel = readModel(TradeRole.BUYER_AS_TAKER, true);
        assertSame(readModel.getContract().getOffer(), readModel.getOffer());
    }

    @Test
    void theMarketIsTheMarketOfTheOffer() {
        MuSigTradeReadModel readModel = readModel(TradeRole.BUYER_AS_TAKER, true);
        assertSame(readModel.getContract().getOffer().getMarket(), readModel.getMarket());
    }

    @Test
    void theTakeOfferDateIsTheDateOfTheContract() {
        MuSigTradeReadModel readModel = readModel(TradeRole.BUYER_AS_TAKER, true);
        when(readModel.getContract().getTakeOfferDate()).thenReturn(1_750_000_000_000L);
        assertEquals(1_750_000_000_000L, readModel.getTakeOfferDate());
    }

    @Test
    void onlyABuyerRoleIsTheBuyer() {
        assertTrue(readModel(TradeRole.BUYER_AS_TAKER, true).isBuyer());
        assertTrue(readModel(TradeRole.BUYER_AS_MAKER, true).isBuyer());
        assertFalse(readModel(TradeRole.SELLER_AS_TAKER, true).isBuyer());
        assertFalse(readModel(TradeRole.SELLER_AS_MAKER, true).isBuyer());
    }

    @Test
    void theShortIdIsTheStartOfTheTradeId() {
        assertEquals("01234567", readModel(TradeRole.BUYER_AS_TAKER, true).getShortId());
    }

    @Test
    void myDisplayDirectionIsMirroredWhenTheBaseCurrencyIsNotBitcoin() {
        assertEquals(Direction.BUY, readModel(TradeRole.BUYER_AS_TAKER, true).getMyDisplayDirection());
        assertEquals(Direction.SELL, readModel(TradeRole.SELLER_AS_MAKER, true).getMyDisplayDirection());
        assertEquals(Direction.SELL, readModel(TradeRole.BUYER_AS_MAKER, false).getMyDisplayDirection());
        assertEquals(Direction.BUY, readModel(TradeRole.SELLER_AS_TAKER, false).getMyDisplayDirection());
    }

    @Test
    void theUserIsTheSellerInDisplayContextWhenMyDisplayDirectionIsSell() {
        assertFalse(readModel(TradeRole.BUYER_AS_TAKER, true).isSellerInDisplayContext());
        assertTrue(readModel(TradeRole.SELLER_AS_MAKER, true).isSellerInDisplayContext());
        assertTrue(readModel(TradeRole.BUYER_AS_MAKER, false).isSellerInDisplayContext());
        assertFalse(readModel(TradeRole.SELLER_AS_TAKER, false).isSellerInDisplayContext());
    }

    @Test
    void theProgressIsObservable() {
        MuSigTradeReadModel readModel = readModel(TradeRole.BUYER_AS_TAKER, true);
        assertEquals(Progress.INIT, readModel.getProgress());

        readModel.setProgress(Progress.DEPOSIT_TX_CONFIRMED);
        assertEquals(Progress.DEPOSIT_TX_CONFIRMED, readModel.getProgress());
        assertEquals(Progress.DEPOSIT_TX_CONFIRMED, readModel.progressObservable().get());
    }

    @Test
    void onlyAClosedOrFailedTradeIsInAFinalState() {
        Set<Progress> finalStates = Set.of(Progress.CLOSED, Progress.FAILED, Progress.FAILED_AT_PEER);
        for (Progress progress : Progress.values()) {
            assertEquals(finalStates.contains(progress), progress.isFinalState(), progress.name());
        }
    }

    @Test
    void onlyAHistoricalTradeIsArchived() {
        MuSigTradeReadModel readModel = readModel(TradeRole.BUYER_AS_TAKER, true);
        assertFalse(readModel.isArchived());

        readModel.setState(new MuSigTradeState.Failed());
        assertFalse(readModel.isArchived());

        readModel.setState(new MuSigTradeState.Historical());
        assertTrue(readModel.isArchived());
    }

    @Test
    void aDecisionClosesMyDecision() {
        MuSigMediationResult result = mock(MuSigMediationResult.class);
        when(result.getMediationPayoutDistributionType()).thenReturn(MediationPayoutDistributionType.CUSTOM_PAYOUT);
        for (Mediation.Decision decision : Mediation.Decision.values()) {
            Mediation mediation = new Mediation(Mediation.Status.CLOSED,
                    Optional.of(result),
                    decision,
                    Mediation.Decision.NONE);
            assertEquals(decision == Mediation.Decision.NONE, mediation.isMyDecisionOpen(), decision.name());
        }
    }

    @Test
    void mediationIsRequestedInEachOtherStatus() {
        for (Mediation.Status status : Mediation.Status.values()) {
            Mediation mediation = new Mediation(status,
                    Optional.empty(),
                    Mediation.Decision.NONE,
                    Mediation.Decision.NONE);
            assertEquals(status != Mediation.Status.NOT_REQUESTED, mediation.isRequested(), status.name());
        }
    }

    private static MuSigTradeReadModel readModel(TradeRole myRole, boolean baseCurrencyIsBitcoin) {
        MuSigContract contract = mock(MuSigContract.class, RETURNS_DEEP_STUBS);
        when(contract.getOffer().getMarket().isBaseCurrencyBitcoin()).thenReturn(baseCurrencyIsBitcoin);
        return new MuSigTradeReadModel("0123456789abcdef",
                myRole,
                contract,
                mock(AccountPayload.class),
                new MuSigTradeState.Active(),
                Progress.INIT);
    }
}
