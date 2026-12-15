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

package bisq.desktop.common.utils;

import bisq.desktop.common.threading.UIThread;
import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;
import bisq.trade.TradeActionNotAppliedException;
import bisq.trade.TradeRestrictedException;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

public final class TradeExceptionHandler {
    private TradeExceptionHandler() {
    }

    public static boolean run(Runnable tradeAction) {
        try {
            tradeAction.run();
            return true;
        } catch (TradeRestrictedException e) {
            new Popup().warning(localizedMessage(e)).show();
            return false;
        } catch (TradeActionNotAppliedException e) {
            // The trade was closed or failed in the meantime. The caller must not send the data of the action.
            new Popup().warning(Res.get("trade.error.actionNotApplied")).show();
            return false;
        }
    }

    /**
     * The asynchronous form of {@link #run}: shows the same popups when the action fails, and any other failure as
     * an error. The returned future completes with whether the action succeeded. It never completes exceptionally.
     */
    public static CompletableFuture<Boolean> handle(CompletableFuture<?> tradeAction) {
        return tradeAction.handle((result, failure) -> {
            if (failure == null) {
                return true;
            }
            Throwable cause = failure instanceof CompletionException && failure.getCause() != null
                    ? failure.getCause()
                    : failure;
            UIThread.run(() -> {
                if (cause instanceof TradeRestrictedException restricted) {
                    new Popup().warning(localizedMessage(restricted)).show();
                } else if (cause instanceof TradeActionNotAppliedException) {
                    new Popup().warning(Res.get("trade.error.actionNotApplied")).show();
                } else {
                    new Popup().error(cause).show();
                }
            });
            return false;
        });
    }

    /**
     * The exception carries a stable English message for API clients; the desktop popup maps the
     * structured restriction back to the user's language instead of showing that raw text.
     */
    public static String localizedMessage(TradeRestrictedException e) {
        return switch (e.getRestriction()) {
            case HALT_TRADING -> Res.get("trade.error.tradingHalted");
            case MIN_VERSION_REQUIRED -> Res.get("trade.error.minVersionRequired", e.findMinRequiredVersion().orElse(""));
            case MAKER_VERSION_BELOW_MIN_REQUIRED -> Res.get("trade.error.makerVersionBelowMinRequired",
                    e.findMinRequiredVersion().orElse(""));
        };
    }
}
