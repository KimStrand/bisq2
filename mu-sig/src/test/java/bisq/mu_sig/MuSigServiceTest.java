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
import bisq.bonded_roles.BondedRolesService;
import bisq.chat.ChatService;
import bisq.common.application.DevMode;
import bisq.common.observable.Observable;
import bisq.contract.ContractService;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.notifications.NotificationService;
import bisq.offer.OfferService;
import bisq.persistence.PersistenceService;
import bisq.security.SecurityService;
import bisq.settings.SettingsService;
import bisq.support.SupportService;
import bisq.trade.TradeService;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.user.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Isolated // DevMode is a static flag of the process
class MuSigServiceTest {
    private final Observable<Boolean> activated = new Observable<>(false);
    private final OfferService offers = mock(OfferService.class);
    private final TradeService trades = mock(TradeService.class);
    private boolean devModeBefore;
    private MuSigService service;

    @BeforeEach
    void setUp() {
        devModeBefore = DevMode.isDevMode();
        DevMode.setDevMode(true);
        when(offers.initializeMuSigOfferService()).thenReturn(CompletableFuture.completedFuture(true));
        when(offers.shutdownMuSigOfferService()).thenReturn(CompletableFuture.completedFuture(true));
        SettingsService settings = mock(SettingsService.class);
        when(settings.getMuSigActivated()).thenReturn(activated);
        when(trades.getMuSigTradeService()).thenReturn(mock(MuSigTradeService.class));
        when(trades.initializeMuSigTradeService()).thenReturn(CompletableFuture.completedFuture(true));
        when(trades.shutdownMuSigTradeService()).thenReturn(CompletableFuture.completedFuture(true));
        service = new MuSigService(mock(PersistenceService.class),
                mock(SecurityService.class),
                mock(NetworkService.class),
                mock(IdentityService.class),
                mock(BondedRolesService.class),
                mock(AccountService.class),
                offers,
                mock(ContractService.class),
                mock(UserService.class, RETURNS_DEEP_STUBS),
                mock(ChatService.class),
                settings,
                mock(SupportService.class),
                mock(NotificationService.class),
                trades);
        service.initialize();
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
        DevMode.setDevMode(devModeBefore);
    }

    @Test
    void activatingAndDeactivatingMuSigStartsAndStopsTheTradeService() {
        activated.set(true);
        verify(trades).initializeMuSigTradeService();
        assertTrue(service.isActivated());

        activated.set(false);
        verify(trades).shutdownMuSigTradeService();
        assertEquals(MuSigService.State.DEACTIVATED, service.getState());
    }

    @Test
    void activatingStartsTheOfferServiceOnlyAfterTheTradeServiceHasStarted() {
        CompletableFuture<Boolean> started = new CompletableFuture<>();
        when(trades.initializeMuSigTradeService()).thenReturn(started);

        activated.set(true);

        // The offer service publishes the user's offers when it starts.
        verify(offers, never()).initializeMuSigOfferService();
        started.complete(true);
        verify(offers).initializeMuSigOfferService();
        assertTrue(service.isActivated());
    }

    @Test
    void turningMuSigOnAgainDoesNotStartTheOfferServiceWhileTheTradeServiceRefusesToStart() {
        activated.set(true);
        activated.set(false);
        // The trade service starts once per run. After its shutdown it refuses another start.
        when(trades.initializeMuSigTradeService())
                .thenReturn(CompletableFuture.failedFuture(new RejectedExecutionException("Trade service is closed")));

        activated.set(true);

        // Only the first activation has started the offer service.
        verify(offers).initializeMuSigOfferService();
        assertEquals(MuSigService.State.ACTIVATING_FAILED, service.getState());
    }

    @Test
    void aTradeServiceWhichReportsNoStartKeepsTheOfferServiceStopped() {
        when(trades.initializeMuSigTradeService()).thenReturn(CompletableFuture.completedFuture(false));

        activated.set(true);

        verify(offers, never()).initializeMuSigOfferService();
        assertEquals(MuSigService.State.ACTIVATING_FAILED, service.getState());
    }

    @Test
    void shutdownWaitsUntilTheTradeServiceHasStopped() {
        CompletableFuture<Boolean> drained = new CompletableFuture<>();
        when(trades.shutdownMuSigTradeService()).thenReturn(drained);
        activated.set(true);

        CompletableFuture<Boolean> shutdown = service.shutdown();

        // Persistence and the network shut down after this service.
        assertFalse(shutdown.isDone());
        drained.complete(true);
        assertTrue(shutdown.join());
    }

    @Test
    void shutdownWaitsForADeactivationWhichStillRuns() {
        CompletableFuture<Boolean> drained = new CompletableFuture<>();
        when(trades.shutdownMuSigTradeService()).thenReturn(drained);
        activated.set(true);
        // The user turns MuSig off and quits while the trade service still saves its accepted work.
        activated.set(false);
        assertEquals(MuSigService.State.DEACTIVATING, service.getState());

        CompletableFuture<Boolean> shutdown = service.shutdown();

        assertFalse(shutdown.isDone());
        drained.complete(true);
        assertTrue(shutdown.join());
        verify(trades).shutdownMuSigTradeService();
    }

    @Test
    void shutdownWaitsForAnActivationWhichStillRunsAndThenStopsTheTradeService() {
        CompletableFuture<Boolean> started = new CompletableFuture<>();
        when(trades.initializeMuSigTradeService()).thenReturn(started);
        activated.set(true);
        assertEquals(MuSigService.State.ACTIVATING, service.getState());

        CompletableFuture<Boolean> shutdown = service.shutdown();

        assertFalse(shutdown.isDone());
        verify(trades, never()).shutdownMuSigTradeService();
        started.complete(true);
        assertTrue(shutdown.join());
        verify(trades).shutdownMuSigTradeService();
    }

    @Test
    void shutdownStopsTheTradeServiceAfterAnActivationWhichFailed() {
        CompletableFuture<Boolean> started = new CompletableFuture<>();
        when(trades.initializeMuSigTradeService()).thenReturn(started);
        activated.set(true);

        CompletableFuture<Boolean> shutdown = service.shutdown();
        // The trade service may have started a part of its work before it failed.
        started.completeExceptionally(new IllegalStateException("The MuSig backend client did not start"));

        assertTrue(shutdown.join());
        verify(trades).shutdownMuSigTradeService();
        assertEquals(MuSigService.State.DEACTIVATED, service.getState());
    }

    @Test
    void everyShutdownCallerWaitsUntilTheTradeServiceHasStopped() {
        CompletableFuture<Boolean> started = new CompletableFuture<>();
        CompletableFuture<Boolean> drained = new CompletableFuture<>();
        when(trades.initializeMuSigTradeService()).thenReturn(started);
        when(trades.shutdownMuSigTradeService()).thenReturn(drained);
        activated.set(true);

        CompletableFuture<Boolean> first = service.shutdown();
        CompletableFuture<Boolean> second = service.shutdown();
        started.complete(true);

        assertFalse(first.isDone());
        assertFalse(second.isDone());
        drained.complete(true);
        assertTrue(first.join());
        assertTrue(second.join());
        verify(trades).shutdownMuSigTradeService();
    }
}
