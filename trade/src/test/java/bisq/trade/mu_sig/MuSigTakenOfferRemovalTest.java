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

import bisq.common.data.ByteArray;
import bisq.common.observable.Observable;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferService;
import bisq.offer.mu_sig.MyMuSigOffersService;
import bisq.persistence.PersistenceService;
import bisq.settings.SettingsService;
import bisq.trade.TradeRole;
import bisq.trade.mu_sig.protocol.MuSigTrade;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MuSigTakenOfferRemovalTest {
    private static final String OFFER_ID = "offer";

    private final NetworkService networkService = mock(NetworkService.class);
    // The offer service is the real one, only its network is replaced: the rule relies on what the maker's own offers
    // hold while a removal runs and after it failed. The offer service is not started, as when the trade service
    // restores its trades.
    private final MuSigOfferService offerService = offerService(networkService);
    private final MyMuSigOffersService myOffers = offerService.getMyMuSigOffersService();
    private final MuSigOffer offer = mock(MuSigOffer.class);
    private final SettingsService settingsService = mock(SettingsService.class);
    private final Observable<Boolean> closeMyOfferWhenTaken = new Observable<>(true);
    private final MuSigTakenOfferRemoval removal = new MuSigTakenOfferRemoval(offerService, settingsService);

    {
        when(settingsService.getCloseMyOfferWhenTaken()).thenReturn(closeMyOfferWhenTaken);
        when(offer.getId()).thenReturn(OFFER_ID);
        when(offer.getMakerNetworkId()).thenReturn(mock(NetworkId.class));
        myOffers.addOffer(offer);
    }

    @Test
    void aTakenOfferIsRemovedOnceWhileItsRemovalIsRunning() {
        when(networkService.removeAuthenticatedData(any(), any())).thenReturn(new CompletableFuture<>());
        var trade = trade(TradeRole.BUYER_AS_MAKER, true);

        removal.onTradeUpdated(trade);
        removal.onTradeUpdated(trade);

        verify(networkService, times(1)).removeAuthenticatedData(any(), any());
        // The maker accepts a take offer request only for an offer which it can claim.
        assertTrue(myOffers.claimActivatedOffer(OFFER_ID).isEmpty());
    }

    @Test
    void aTakenOfferLeavesTheOwnOffersAfterItsRemovalFromTheNetwork() {
        when(networkService.removeAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new BroadcastResult()));

        removal.onTradeUpdated(trade(TradeRole.SELLER_AS_MAKER, true));

        assertTrue(myOffers.findOffer(OFFER_ID).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aFailedRemovalIsRetriedAtTheNextUpdate(boolean failsAtOnce) {
        var failure = new IllegalStateException("offline");
        if (failsAtOnce) {
            // The network service fails before it returns its future.
            when(networkService.removeAuthenticatedData(any(), any())).thenThrow(failure);
        } else {
            when(networkService.removeAuthenticatedData(any(), any()))
                    .thenReturn(CompletableFuture.failedFuture(failure));
        }
        var trade = trade(TradeRole.SELLER_AS_MAKER, true);

        removal.onTradeUpdated(trade);
        removal.onTradeUpdated(trade);

        verify(networkService, times(2)).removeAuthenticatedData(any(), any());
        assertTrue(myOffers.findOffer(OFFER_ID).isPresent());
        assertTrue(myOffers.claimActivatedOffer(OFFER_ID).isEmpty());
    }

    @Test
    void aFailedRemovalIsRetriedAfterARestartBeforeTheOfferServiceStarts() {
        when(networkService.removeAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("offline")));
        var trade = trade(TradeRole.SELLER_AS_MAKER, true);
        removal.onTradeUpdated(trade);
        // After a restart the rule is a new one, and the maker's own offers are the saved ones. The trade service
        // restores the trade before the offer service starts, so the offerbook is still empty.
        MuSigTakenOfferRemoval removalAfterRestart = new MuSigTakenOfferRemoval(offerService, settingsService);
        doReturn(CompletableFuture.completedFuture(new BroadcastResult()))
                .when(networkService).removeAuthenticatedData(any(), any());

        removalAfterRestart.onTradeUpdated(trade);

        verify(networkService, times(2)).removeAuthenticatedData(any(), any());
        assertTrue(myOffers.findOffer(OFFER_ID).isEmpty());
    }

    @Test
    void aTakenOfferIsNotPublishedAgainWhenTheOfferServiceStartsAfterTheTradeService() {
        when(networkService.removeAuthenticatedData(any(), any())).thenReturn(new CompletableFuture<>());

        // At its start the trade service publishes each restored trade once. The offer service starts after it and
        // then publishes the maker's activated offers.
        removal.onTradeUpdated(trade(TradeRole.SELLER_AS_MAKER, true));
        offerService.initialize().join();
        try {
            verify(networkService, never()).publishAuthenticatedData(any(), any());
            verify(networkService).removeAuthenticatedData(any(), any());
        } finally {
            offerService.shutdown().join();
        }
    }

    @Test
    void nothingIsRemovedBeforeTheDepositArrivesForATakerWhenTheSettingIsOffOrWhenTheOfferIsGone() {
        removal.onTradeUpdated(trade(TradeRole.BUYER_AS_MAKER, false));
        removal.onTradeUpdated(trade(TradeRole.BUYER_AS_TAKER, true));
        closeMyOfferWhenTaken.set(false);
        removal.onTradeUpdated(trade(TradeRole.SELLER_AS_MAKER, true));
        closeMyOfferWhenTaken.set(true);
        assertTrue(myOffers.claimActivatedOffer(OFFER_ID).isPresent());
        myOffers.removeOffer(offer);
        removal.onTradeUpdated(trade(TradeRole.SELLER_AS_MAKER, true));

        verify(networkService, never()).removeAuthenticatedData(any(), any());
    }

    private static MuSigOfferService offerService(NetworkService networkService) {
        IdentityService identityService = mock(IdentityService.class);
        when(identityService.findActiveIdentity(any(NetworkId.class)))
                .thenReturn(Optional.of(mock(Identity.class, RETURNS_DEEP_STUBS)));
        return new MuSigOfferService(mock(PersistenceService.class, RETURNS_DEEP_STUBS),
                networkService,
                identityService);
    }

    private static MuSigTrade<?> trade(TradeRole role, boolean depositReceived) {
        MuSigTrade<?> trade = mock(MuSigTrade.class, RETURNS_DEEP_STUBS);
        when(trade.getMyRole()).thenReturn(role);
        when(trade.getContract().getOffer().getId()).thenReturn(OFFER_ID);
        when(trade.getExecution().data().getPeerDepositTx())
                .thenReturn(depositReceived ? Optional.of(new ByteArray(new byte[]{1})) : Optional.empty());
        return trade;
    }
}
