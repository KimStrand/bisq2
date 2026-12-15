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
import bisq.account.accounts.AccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.security_manager.alert.AlertService;
import bisq.chat.ChatService;
import bisq.common.application.DevMode;
import bisq.common.application.LifecycleService;
import bisq.common.market.Market;
import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.observable.collection.ReadOnlyObservableSet;
import bisq.common.timer.Clock;
import bisq.common.timer.SystemClock;
import bisq.common.util.CompletableFutureUtils;
import bisq.common.util.StringUtils;
import bisq.contract.ContractService;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.notifications.NotificationService;
import bisq.offer.Direction;
import bisq.offer.OfferService;
import bisq.offer.amount.spec.AmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferService;
import bisq.offer.options.OfferOption;
import bisq.offer.price.spec.PriceSpec;
import bisq.persistence.PersistenceService;
import bisq.security.SecurityService;
import bisq.settings.SettingsService;
import bisq.support.SupportService;
import bisq.support.arbitration.mu_sig.NoMuSigArbitratorAvailableException;
import bisq.support.mediation.mu_sig.NoMuSigMediatorAvailableException;
import bisq.trade.TradeRestrictedException;
import bisq.trade.TradeService;
import bisq.trade.mu_sig.arbitration.MuSigTraderArbitrationService;
import bisq.trade.mu_sig.mediation.MuSigTraderMediationService;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.InitializeTrade;
import bisq.trade.mu_sig.MuSigTradeReadModel;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.protocol.MuSigFailureCategory;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.banned.RateLimitExceededException;
import bisq.user.banned.UserProfileBannedException;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileIgnoredException;
import bisq.user.profile.UserProfileService;
import com.google.common.annotations.VisibleForTesting;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static bisq.common.util.CompletableFutureUtils.logOnFailure;
import static com.google.common.base.Preconditions.checkArgument;

@Slf4j
public class MuSigService extends LifecycleService {
    private final PersistenceService persistenceService;
    private final SecurityService securityService;
    private final NetworkService networkService;
    private final IdentityService identityService;
    private final BondedRolesService bondedRolesService;
    private final AccountService accountService;
    private final OfferService offerService;
    private final ContractService contractService;
    private final UserService userService;
    private final ChatService chatService;
    private final SettingsService settingsService;
    private final SupportService supportService;
    private final NotificationService notificationService;
    private final TradeService tradeService;
    private final UserIdentityService userIdentityService;
    private final AlertService alertService;
    private final MuSigOfferService muSigOfferService;
    private final BannedUserService bannedUserService;

    @Getter
    private final Observable<Boolean> muSigActivated = new Observable<>(false);
    @Getter
    private final Observable<MuSigOffer> selectedMuSigOffer = new Observable<>();
    private final MuSigTraderMediationService muSigTraderMediationService;
    private final MuSigTraderArbitrationService muSigTraderArbitrationService;
    private final UserProfileService userProfileService;
    private final MuSigTradeService muSigTradeService;
    private final Clock clock;
    private Pin muSigActivatedPin;
    // The activation or deactivation which this service started last. Guarded by this.
    private CompletableFuture<Boolean> lastTransition = CompletableFuture.completedFuture(true);

    public MuSigService(PersistenceService persistenceService,
                        SecurityService securityService,
                        NetworkService networkService,
                        IdentityService identityService,
                        BondedRolesService bondedRolesService,
                        AccountService accountService,
                        OfferService offerService,
                        ContractService contractService,
                        UserService userService,
                        ChatService chatService,
                        SettingsService settingsService,
                        SupportService supportService,
                        NotificationService notificationService,
                        TradeService tradeService) {
        this(persistenceService,
                securityService,
                networkService,
                identityService,
                bondedRolesService,
                accountService,
                offerService,
                contractService,
                userService,
                chatService,
                settingsService,
                supportService,
                notificationService,
                tradeService,
                new SystemClock());
    }

    @VisibleForTesting
    MuSigService(PersistenceService persistenceService,
                 SecurityService securityService,
                 NetworkService networkService,
                 IdentityService identityService,
                 BondedRolesService bondedRolesService,
                 AccountService accountService,
                 OfferService offerService,
                 ContractService contractService,
                 UserService userService,
                 ChatService chatService,
                 SettingsService settingsService,
                 SupportService supportService,
                 NotificationService notificationService,
                 TradeService tradeService,
                 Clock clock) {
        this.persistenceService = persistenceService;
        this.securityService = securityService;
        this.networkService = networkService;
        this.identityService = identityService;
        this.bondedRolesService = bondedRolesService;
        this.accountService = accountService;
        this.offerService = offerService;
        muSigOfferService = offerService.getMuSigOfferService();
        this.contractService = contractService;
        this.userService = userService;
        this.chatService = chatService;
        this.settingsService = settingsService;
        this.supportService = supportService;
        this.notificationService = notificationService;
        this.tradeService = tradeService;
        userProfileService = userService.getUserProfileService();
        userIdentityService = userService.getUserIdentityService();
        alertService = bondedRolesService.getAlertService();
        bannedUserService = userService.getBannedUserService();
        this.clock = clock;
        muSigTradeService = tradeService.getMuSigTradeService();
        muSigTraderMediationService = muSigTradeService.getMuSigTraderMediationService();
        muSigTraderArbitrationService = muSigTradeService.getMuSigTraderArbitrationService();
    }

    /* --------------------------------------------------------------------- */
    // Service
    /* --------------------------------------------------------------------- */

    public CompletableFuture<Boolean> initialize() {
        log.info("initialize");
        muSigActivatedPin = settingsService.getMuSigActivated().addObserver(activated -> {
            muSigActivated.set(DevMode.isDevMode() && activated);
            // The shutdown waits for this transition. It reads it under the same lock, so it cannot miss one which
            // has started.
            synchronized (this) {
                if (muSigActivated.get()) {
                    lastTransition = activate();
                } else if (getState() == State.ACTIVATED || getState() == State.ACTIVATING_FAILED) {
                    lastTransition = deactivate();
                }
            }
        });
        return CompletableFuture.completedFuture(true);
    }

    public CompletableFuture<Boolean> shutdown() {
        log.info("shutdown");
        if (muSigActivatedPin != null) {
            muSigActivatedPin.unbind();
            muSigActivatedPin = null;
        }
        // The application shuts down persistence and the network after this service. So it waits until the
        // trade service has finished its accepted work and saved it, at most for the deactivation timeout. This
        // includes an activation or a deactivation which the settings started and which still runs.
        return deactivateAfterRunningTransition();
    }

    private synchronized CompletableFuture<Boolean> deactivateAfterRunningTransition() {
        return lastTransition
                .handle((result, throwable) -> null)
                .thenCompose(ignored -> deactivateIfActive());
    }

    private synchronized CompletableFuture<Boolean> deactivateIfActive() {
        State settled = getState();
        if (settled == State.ACTIVATED || settled == State.ACTIVATING_FAILED) {
            lastTransition = deactivate();
            return lastTransition;
        }
        if (settled == State.DEACTIVATING) {
            // Another shutdown caller which waited for the same transition has started the deactivation.
            return lastTransition;
        }
        return CompletableFuture.completedFuture(settled == State.DEACTIVATED);
    }

    /* --------------------------------------------------------------------- */
    // LifecycleService
    /* --------------------------------------------------------------------- */

    @Override
    protected CompletableFuture<Boolean> doActivate() {
        // The offer service publishes the user's offers when it starts, and again every hour. The trade service
        // answers the take offer requests for these offers. So the offer service starts only after the trade
        // service has started.
        return logOnFailure(tradeService.initializeMuSigTradeService())
                .thenCompose(tradeServiceStarted -> Boolean.TRUE.equals(tradeServiceStarted)
                        ? logOnFailure(offerService.initializeMuSigOfferService())
                        : CompletableFuture.completedFuture(false));
    }

    @Override
    public CompletableFuture<Boolean> doDeactivate() {
        return CompletableFutureUtils.allOf(logOnFailure(offerService.shutdownMuSigOfferService()),
                        logOnFailure(tradeService.shutdownMuSigTradeService())
                )
                .thenApply(list -> list.stream().allMatch(result -> result));
    }

    /* --------------------------------------------------------------------- */
    // Offer API
    /* --------------------------------------------------------------------- */

    public MuSigOffer createAndGetMuSigOffer(String id,
                                             Direction direction,
                                             Market market,
                                             AmountSpec amountSpec,
                                             PriceSpec priceSpec,
                                             List<PaymentMethod<?>> paymentMethods,
                                             List<? extends OfferOption> offerOptions) {
        checkArgument(isActivated());
        NetworkId makerNetworkId = userIdentityService.getSelectedUserIdentity().getUserProfile().getNetworkId();
        return new MuSigOffer(id,
                makerNetworkId,
                direction,
                market,
                amountSpec,
                priceSpec,
                paymentMethods,
                offerOptions,
                MuSigProtocol.VERSION);
    }

    public CompletableFuture<BroadcastResult> publishOffer(MuSigOffer muSigOffer) throws UserProfileBannedException, RateLimitExceededException {
        checkArgument(isActivated());
        validateUserProfile(muSigOffer.getMakersUserProfileId());
        return muSigOfferService.publishAndAddOffer(muSigOffer);
    }

    public CompletableFuture<BroadcastResult> removeOffer(MuSigOffer muSigOffer) throws UserProfileBannedException, RateLimitExceededException {
        checkArgument(isActivated());
        validateUserProfile(muSigOffer.getMakersUserProfileId());
        return muSigOfferService.removeOffer(muSigOffer);
    }

    public void republishMyOffers() {
        checkArgument(isActivated());
        muSigOfferService.republishMyOffers();
    }

    /* --------------------------------------------------------------------- */
    // Trade API
    /* --------------------------------------------------------------------- */

    /** Whether this taker has a trade for the offer which is not archived. Taking it again needs a confirmation. */
    public boolean wasOfferAlreadyTaken(MuSigOffer muSigOffer, NetworkId takerNetworkId) {
        return muSigTradeService.wasOfferAlreadyTaken(muSigOffer, takerNetworkId);
    }

    /**
     * Completes with the trade's read model after the first request is handed to the network and the handoff is
     * saved. The future stays open while a retry or a trading restriction delays that step. A rejection or a
     * saved failure completes it exceptionally. Use the read model's observables for later changes and peer replies.
     * Cancelling the returned future does not cancel accepted preparation or startup work.
     */
    public CompletableFuture<MuSigTradeReadModel> takeOffer(TakeOffer takeOffer) {
        try {
            MuSigOffer offer = takeOffer.getOffer();
            UserIdentity takerIdentity = takeOffer.getTakerIdentity();
            String makerId = offer.getMakersUserProfileId();
            String takerId = takerIdentity.getId();
            validateUserProfile(makerId);
            validateUserProfile(takerId);
            if (userProfileService.isChatUserIgnored(makerId)) {
                throw new UserProfileIgnoredException(makerId);
            }
            userProfileService.findUserProfile(makerId)
                    .orElseThrow(() -> new IllegalArgumentException("Maker's user profile is not present"));

            Optional<UserProfile> mediator =
                    muSigTraderMediationService.selectMediator(makerId, takerId, offer.getId());
            if (!DevMode.isDevMode() && mediator.isEmpty()) {
                throw new NoMuSigMediatorAvailableException();
            }
            Optional<UserProfile> arbitrator = muSigTraderArbitrationService.selectArbitrator(makerId,
                    takerId,
                    offer.getId(),
                    mediator.map(UserProfile::getId));
            if (!DevMode.isDevMode() && arbitrator.isEmpty()) {
                throw new NoMuSigArbitratorAvailableException();
            }

            Identity identity = takerIdentity.getIdentity();
            long takeOfferDate = clock.now();
            InitializeTrade command = new InitializeTrade(takeOfferDate,
                    identity,
                    offer,
                    takeOffer.getBaseAmount(),
                    takeOffer.getQuoteAmount(),
                    takeOffer.getPaymentMethodSpec(),
                    takeOffer.getAccount().getAccountPayload(),
                    mediator,
                    arbitrator,
                    takeOffer.getMarketPrice());
            String tradeId = command.getTradeId();
            return muSigTradeService.initializeTrade(command)
                    .whenComplete((ignored, failure) -> {
                        if (failure == null) {
                            return;
                        }
                        Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
                        if (cause instanceof UserProfileBannedException) {
                            // The trade lane has logged the rejected take after it saved the rejection.
                            return;
                        }
                        if (cause instanceof TradeRestrictedException ||
                                cause instanceof MuSigProtocolException protocolException &&
                                        protocolException.getCategory() == MuSigFailureCategory.INPUT_REJECTED) {
                            log.warn("Taking offer rejected for trade {}: {}",
                                    StringUtils.sanitizeForLog(tradeId), StringUtils.sanitizeForLog(cause.getMessage()));
                        } else {
                            log.warn("Taking offer failed for trade {}", StringUtils.sanitizeForLog(tradeId), failure);
                        }
                    })
                    .thenApply(ignored -> muSigTradeService.getTradeReadModel(tradeId));
        } catch (Exception exception) {
            return CompletableFuture.failedFuture(exception);
        }
    }

    /* --------------------------------------------------------------------- */
    // Markets API
    /* --------------------------------------------------------------------- */

    // TODO: sort and store custom markets

    /* --------------------------------------------------------------------- */
    // Misc
    /* --------------------------------------------------------------------- */

    public Set<MuSigOffer> getOffers() {
        return muSigOfferService.getMuSigOfferbookService().getOffers();
    }

    public ReadOnlyObservableSet<MuSigOffer> getObservableOffers() {
        return muSigOfferService.getMuSigOfferbookService().getObservableOffers();
    }

    public void validateUserProfile(String userProfileId) throws UserProfileBannedException, RateLimitExceededException {
        if (bannedUserService.isUserProfileBanned(userProfileId)) {
            throw new UserProfileBannedException(userProfileId);
        }

        if (bannedUserService.isRateLimitExceeding(userProfileId)) {
            throw new RateLimitExceededException(userProfileId);
        }
    }

    public boolean isAccountDataBanned(AccountPayload<?> accountPayload) {
        // TODO: Implement account data validation logic to check against banned payment information
        return false;
    }
}
