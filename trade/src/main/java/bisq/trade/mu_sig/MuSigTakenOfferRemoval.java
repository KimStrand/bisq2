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

import bisq.common.util.StringUtils;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferService;
import bisq.settings.SettingsService;
import bisq.trade.mu_sig.protocol.MuSigTrade;
import lombok.extern.slf4j.Slf4j;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Removes the maker's offer once the offer was taken, if the user chose to close offers when taken. The offer counts
 * as taken when the maker has received the peer's deposit transaction; that data stays in the trade in every later
 * state, including failure. The rule only looks at the current trade and at the maker's own offers, so it also
 * catches up after a restart. Removal is best effort: a failure is logged and never affects the trade.
 */
@Slf4j
final class MuSigTakenOfferRemoval {
    private final MuSigOfferService offerService;
    private final SettingsService settingsService;
    // Avoids repeated removal requests while an asynchronous removal is still running.
    private final Set<String> requestedOfferIds = ConcurrentHashMap.newKeySet();

    MuSigTakenOfferRemoval(MuSigOfferService offerService, SettingsService settingsService) {
        this.offerService = offerService;
        this.settingsService = settingsService;
    }

    void onTradeUpdated(MuSigTrade<?> trade) {
        if (!trade.getMyRole().isMaker() ||
                trade.getExecution().data().getPeerDepositTx().isEmpty() ||
                // Read only when needed, so the setting is current and only makers with a received deposit read it.
                !settingsService.getCloseMyOfferWhenTaken().get()) {
            return;
        }
        String offerId = trade.getContract().getOffer().getId();
        // The maker's own offers are loaded before any service starts. So the rule also finds the offer of a restored
        // trade, although the offer service starts after the trade service.
        offerService.getMyMuSigOffersService().findOffer(offerId)
                .filter(offer -> requestedOfferIds.add(offerId))
                .ifPresent(offer -> removeOffer(offer)
                        .whenComplete((result, failure) -> {
                            if (failure == null) {
                                log.info("Offer with ID {} removed", StringUtils.sanitizeForLog(offerId));
                            } else {
                                requestedOfferIds.remove(offerId);
                                log.warn("Removing taken offer {} failed. The trade is unaffected.",
                                        StringUtils.sanitizeForLog(offerId), failure);
                            }
                        }));
    }

    // The offer is deactivated first: the offer service does not publish a deactivated offer, and the maker accepts
    // no take offer request for it. It leaves the maker's own offers only when the removal from the network did not
    // fail. So after a failed removal the own offers still hold the offer, and a later update or the next start
    // tries again.
    // The offer service can fail before it returns its future. Such a failure ends the request like a failed future.
    private CompletableFuture<Void> removeOffer(MuSigOffer offer) {
        try {
            return offerService.deactivateOffer(offer)
                    .thenAccept(broadcastResult -> offerService.getMyMuSigOffersService().removeOffer(offer));
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }
}
