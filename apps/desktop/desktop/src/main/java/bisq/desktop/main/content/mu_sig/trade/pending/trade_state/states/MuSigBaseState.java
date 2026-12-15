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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states;

import bisq.account.AccountService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.market.Market;
import bisq.contract.mu_sig.MuSigContract;
import bisq.desktop.ServiceProvider;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.main.content.mu_sig.trade.components.MuSigWaitingAnimation;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.trade.mu_sig.MuSigTradeFormatter;
import bisq.trade.mu_sig_v2.MuSigTradeReadModel;
import bisq.trade.mu_sig_v2.MuSigTradeService;
import javafx.geometry.Pos;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public abstract class MuSigBaseState {
    protected static abstract class Controller<M extends Model, V extends View<?, ?>> implements bisq.desktop.common.view.Controller {
        protected final M model;
        @Getter
        protected final V view;
        protected final MuSigTradeService tradeService;
        protected final AccountService accountService;

        protected Controller(ServiceProvider serviceProvider,
                             MuSigTradeReadModel trade,
                             MuSigOpenTradeChannel channel) {
            tradeService = serviceProvider.getTradeService().getMuSigV2TradeService();
            accountService = serviceProvider.getAccountService();

            model = createModel(trade, channel);
            view = createView();
        }

        protected abstract V createView();

        protected abstract M createModel(MuSigTradeReadModel trade, MuSigOpenTradeChannel channel);

        @Override
        public void onActivate() {
            MuSigContract contract = model.getTrade().getContract();

            String baseSideAmount = MuSigTradeFormatter.formatBaseSideAmount(contract);
            String formatBaseSideAmount = MuSigTradeFormatter.formatBaseSideAmountWithCode(contract);
            String quoteSideAmount = MuSigTradeFormatter.formatQuoteSideAmount(contract);
            String formatQuoteSideAmount = MuSigTradeFormatter.formatQuoteSideAmountWithCode(contract);
            if (model.getMarket().isBaseCurrencyBitcoin()) {
                model.setBtcAmount(baseSideAmount);
                model.setFormattedBtcAmount(formatBaseSideAmount);
                model.setNonBtcAmount(quoteSideAmount);
                model.setFormattedNonBtcAmount(formatQuoteSideAmount);
            } else {
                model.setBtcAmount(quoteSideAmount);
                model.setFormattedBtcAmount(formatQuoteSideAmount);
                model.setNonBtcAmount(baseSideAmount);
                model.setFormattedNonBtcAmount(formatBaseSideAmount);
            }
        }

        @Override
        public void onDeactivate() {
        }
    }

    @Getter
    protected static class Model implements bisq.desktop.common.view.Model {
        protected final MuSigTradeReadModel trade;
        protected final MuSigOpenTradeChannel channel;
        protected final Market market;
        protected final String nonBtcCurrencyCode;
        @Setter
        protected String btcAmount;
        @Setter
        protected String formattedBtcAmount;
        @Setter
        protected String nonBtcAmount;
        @Setter
        protected String formattedNonBtcAmount;

        protected Model(MuSigTradeReadModel trade, MuSigOpenTradeChannel channel) {
            this.trade = trade;
            this.channel = channel;

            market = trade.getMarket();
            nonBtcCurrencyCode = market.getRelevantCurrencyCode();
        }

        protected MuSigOffer getMuSigOffer() {
            return trade.getOffer();
        }
    }

    public static class View<M extends Model, C extends Controller<?, ?>>
            extends bisq.desktop.common.view.View<VBox, M, C> {

        protected View(M model, C controller) {
            super(new VBox(10), model, controller);
        }

        @Override
        protected void onViewAttached() {
        }

        @Override
        protected void onViewDetached() {
        }

        protected HBox createWaitingInfo(MuSigWaitingAnimation animation, WrappingText headline, WrappingText info) {
            animation.setAlignment(Pos.CENTER);
            VBox text = new VBox(headline, info);
            text.setAlignment(Pos.CENTER_LEFT);
            text.setSpacing(10);
            return new HBox(20, animation, text);
        }
    }
}
