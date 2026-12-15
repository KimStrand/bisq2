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

package bisq.mu_sig;

import bisq.account.AccountService;
import bisq.account.accounts.Account;
import bisq.account.accounts.AccountPayload;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.bonded_roles.BondedRolesService;
import bisq.chat.ChatService;
import bisq.common.monetary.Monetary;
import bisq.common.timer.Clock;
import bisq.common.util.ExceptionUtil;
import bisq.contract.ContractService;
import bisq.contract.TradeId;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.notifications.NotificationService;
import bisq.offer.OfferService;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.persistence.PersistenceService;
import bisq.security.SecurityService;
import bisq.settings.SettingsService;
import bisq.support.SupportService;
import bisq.trade.TradeService;
import bisq.trade.mu_sig.arbitration.MuSigTraderArbitrationService;
import bisq.trade.mu_sig.mediation.MuSigTraderMediationService;
import bisq.trade.mu_sig_v2.InitializeTrade;
import bisq.trade.mu_sig_v2.MuSigTradeReadModel;
import bisq.trade.mu_sig_v2.MuSigTradeService;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.banned.UserProfileBannedException;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MuSigServiceTakeOfferTest {
    private static final long TAKE_OFFER_DATE = 1_750_000_000_000L;
    private static final long MARKET_PRICE = 100_000L;
    private static final String TRADE_ID = TradeId.create("offer", "taker-network-id", TAKE_OFFER_DATE);
    private final MuSigTradeService trades = mock(MuSigTradeService.class);
    private final UserProfileService profiles = mock(UserProfileService.class);
    private final BannedUserService bannedUsers = mock(BannedUserService.class);
    private final MuSigTraderMediationService mediation = mock(MuSigTraderMediationService.class);
    private final MuSigTraderArbitrationService arbitration = mock(MuSigTraderArbitrationService.class);
    private final Clock clock = mock(Clock.class);
    private MuSigService service;
    private final UserIdentity taker = mock(UserIdentity.class);
    private final Identity identity = mock(Identity.class);
    private final Account<?, ?> account = mock(Account.class);
    private final AccountPayload<?> accountPayload = mock(AccountPayload.class);
    private final MuSigOffer offer = mock(MuSigOffer.class);
    private final TakeOffer takeOffer = new TakeOffer(taker,
            offer,
            mock(Monetary.class),
            mock(Monetary.class),
            mock(PaymentMethodSpec.class),
            account,
            MARKET_PRICE);
    private final UserProfile maker = mock(UserProfile.class);
    private final UserProfile mediator = mock(UserProfile.class);
    private final UserProfile arbitrator = mock(UserProfile.class);
    private final CompletableFuture<Void> creation = new CompletableFuture<>();

    @BeforeEach
    void setUp() {
        when(trades.getMuSigTraderMediationService()).thenReturn(mediation);
        when(trades.getMuSigTraderArbitrationService()).thenReturn(arbitration);
        var tradeService = mock(TradeService.class);
        when(tradeService.getMuSigTradeService()).thenReturn(mock(bisq.trade.mu_sig.MuSigTradeService.class));
        when(tradeService.getMuSigV2TradeService()).thenReturn(trades);
        var userService = mock(UserService.class);
        when(userService.getUserProfileService()).thenReturn(profiles);
        when(userService.getBannedUserService()).thenReturn(bannedUsers);
        service = new MuSigService(mock(PersistenceService.class),
                mock(SecurityService.class),
                mock(NetworkService.class),
                mock(IdentityService.class),
                mock(BondedRolesService.class),
                mock(AccountService.class),
                mock(OfferService.class),
                mock(ContractService.class),
                userService,
                mock(ChatService.class),
                mock(SettingsService.class),
                mock(SupportService.class),
                mock(NotificationService.class),
                tradeService,
                clock);
        // The constructor reads the two selection services.
        clearInvocations(trades);
        when(clock.now()).thenReturn(TAKE_OFFER_DATE, TAKE_OFFER_DATE + 1);
        var networkId = mock(NetworkId.class);
        when(networkId.getId()).thenReturn("taker-network-id");
        when(identity.getNetworkId()).thenReturn(networkId);
        when(taker.getIdentity()).thenReturn(identity);
        when(taker.getId()).thenReturn("taker");
        when(offer.getId()).thenReturn("offer");
        when(offer.getMakersUserProfileId()).thenReturn("maker");
        doReturn(accountPayload).when(account).getAccountPayload();
        when(mediator.getId()).thenReturn("mediator");
        when(mediation.selectMediator("maker", "taker", "offer")).thenReturn(Optional.of(mediator));
        when(arbitration.selectArbitrator("maker", "taker", "offer", Optional.of("mediator")))
                .thenReturn(Optional.of(arbitrator));
        when(profiles.findUserProfile("maker")).thenReturn(Optional.of(maker));
        when(trades.initializeTrade(any(InitializeTrade.class))).thenReturn(creation);
    }

    @Test
    void submitsOneInitializerAndWaitsForItsFirstLocalStep() throws Exception {
        var readModel = mock(MuSigTradeReadModel.class);
        when(trades.getTradeReadModel(TRADE_ID)).thenReturn(readModel);
        var result = service.takeOffer(takeOffer);

        var command = ArgumentCaptor.forClass(InitializeTrade.class);
        verify(trades).initializeTrade(command.capture());
        assertEquals(TRADE_ID, command.getValue().getTradeId());
        assertEquals(TAKE_OFFER_DATE, command.getValue().getTakeOfferDate());
        // The contract gets the market price of the review step. The service does not read the price again.
        assertEquals(MARKET_PRICE, command.getValue().getMarketPrice());
        verify(clock).now();
        assertFalse(result.isDone());

        creation.complete(null);

        assertSame(readModel, result.get(10, TimeUnit.SECONDS));
    }

    @Test
    void theTradeServiceAnswersWhetherTheOfferWasTaken() {
        var takerNetworkId = identity.getNetworkId();
        when(trades.wasOfferAlreadyTaken(offer, takerNetworkId)).thenReturn(true);

        assertTrue(service.wasOfferAlreadyTaken(offer, takerNetworkId));
    }

    @Test
    void aMissingMakerProfilePreventsCreation() {
        when(profiles.findUserProfile("maker")).thenReturn(Optional.empty());
        assertInstanceOf(IllegalArgumentException.class, failureOf(service.takeOffer(takeOffer)));
        verify(trades, never()).initializeTrade(any(InitializeTrade.class));
    }

    @Test
    void aBannedMakerCompletesTheFutureExceptionallyWithoutCreatingATrade() {
        when(bannedUsers.isUserProfileBanned("maker")).thenReturn(true);

        assertInstanceOf(UserProfileBannedException.class, failureOf(service.takeOffer(takeOffer)));

        verifyNoInteractions(trades);
    }

    @Test
    void registrationFailureCompletesTheFutureExceptionallyWithoutAReadModel() {
        var failure = new RejectedExecutionException("Trade service is closed");
        when(trades.initializeTrade(any(InitializeTrade.class))).thenThrow(failure);

        assertSame(failure, failureOf(service.takeOffer(takeOffer)));
    }

    @Test
    void failedInitializationCompletesTheFutureExceptionally() {
        var failure = new IllegalStateException("Trade persistence failed");
        var result = service.takeOffer(takeOffer);
        creation.completeExceptionally(failure);

        assertSame(failure, failureOf(result));
    }

    @Test
    void cancellingTheResultDoesNotCancelStartup() {
        var result = service.takeOffer(takeOffer);
        assertTrue(result.cancel(false));
        assertFalse(creation.isDone());

        var failure = new IllegalStateException("Protocol startup failed");
        assertTrue(creation.completeExceptionally(failure));

        assertTrue(result.isCancelled());
        assertSame(failure, failureOf(creation));
    }

    private static Throwable failureOf(CompletableFuture<?> result) {
        var failure = assertThrows(ExecutionException.class, () -> result.get(10, TimeUnit.SECONDS));
        return ExceptionUtil.getRootCause(failure);
    }
}
