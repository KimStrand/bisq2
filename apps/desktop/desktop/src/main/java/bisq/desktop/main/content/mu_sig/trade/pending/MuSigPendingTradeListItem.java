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

package bisq.desktop.main.content.mu_sig.trade.pending;

import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentRail;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.notifications.ChatNotification;
import bisq.chat.notifications.ChatNotificationService;
import bisq.common.observable.Pin;
import bisq.contract.mu_sig.MuSigContract;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.components.table.DateTableItem;
import bisq.presentation.formatters.AmountFormatter;
import bisq.presentation.formatters.DateFormatter;
import bisq.trade.mu_sig.MuSigTradeFormatter;
import bisq.trade.mu_sig.MuSigTradeUtils;
import bisq.trade.mu_sig_v2.MuSigTradeReadModel;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import bisq.user.reputation.ReputationScore;
import bisq.user.reputation.ReputationService;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

@ToString
@Getter
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
class MuSigPendingTradeListItem implements DateTableItem {
    @EqualsAndHashCode.Include
    private final MuSigOpenTradeChannel channel;
    @EqualsAndHashCode.Include
    private final MuSigTradeReadModel tradeReadModel;

    private final UserProfile myUserProfile, peersUserProfile;
    private final String offerId, tradeId, shortTradeId, myUserName, directionalTitle, peersUserName, dateString, timeString,
            market, priceString, btcAmountString, nonBtcAmountString, myRole, paymentMethodDisplayName;
    private final long date, price, btcAmount, nonBtcAmount;
    private final ChatNotificationService chatNotificationService;
    private final ReputationScore peersReputationScore;
    private final StringProperty peerNumNotificationsProperty = new SimpleStringProperty();
    private final StringProperty mediatorNumNotificationsProperty = new SimpleStringProperty();
    private final Pin changedChatNotificationPin, disputeAgentTypePin;
    private final PaymentRail basePaymentRail;
    private final PaymentRail quotePaymentRail;
    private final PaymentMethod<?> paymentMethod;

    private long peerNumNotifications, mediatorNumNotifications;
    private String mediatorUserName = "";
    private boolean isInMediation;

    public MuSigPendingTradeListItem(MuSigOpenTradeChannel channel,
                                     MuSigTradeReadModel tradeReadModel,
                                     ReputationService reputationService,
                                     ChatNotificationService chatNotificationService,
                                     UserProfileService userProfileService) {
        this.channel = channel;
        this.tradeReadModel = tradeReadModel;

        myUserProfile = userProfileService.getManagedUserProfile(channel.getMyUserIdentity().getUserProfile());
        peersUserProfile = userProfileService.getManagedUserProfile(channel.getPeer());
        this.chatNotificationService = chatNotificationService;
        peersUserName = peersUserProfile.getUserName();
        myUserName = channel.getMyUserIdentity().getUserName();
        directionalTitle = MuSigTradeFormatter.getDirectionalTitle(tradeReadModel.getMyDisplayDirection());
        MuSigContract contract = tradeReadModel.getContract();
        offerId = tradeReadModel.getOffer().getId();
        this.tradeId = tradeReadModel.getId();
        shortTradeId = tradeReadModel.getShortId();

        date = contract.getTakeOfferDate();
        dateString = DateFormatter.formatDate(date);
        timeString = DateFormatter.formatTime(date);
        market = tradeReadModel.getOffer().getMarket().toString();
        price = MuSigTradeUtils.getPriceQuote(contract).getValue();
        priceString = MuSigTradeFormatter.formatPriceWithCode(contract);
        btcAmount = contract.getBtcSideAmount();
        btcAmountString = MuSigTradeFormatter.formatBtcSideAmount(contract);
        nonBtcAmount = contract.getNonBtcSideAmount();
        nonBtcAmountString = AmountFormatter.formatAmountWithCode(MuSigTradeUtils.getNonBtcSideMonetary(contract), true);
        basePaymentRail = contract.getBaseSidePaymentMethodSpec().getPaymentMethod().getPaymentRail();
        quotePaymentRail = contract.getQuoteSidePaymentMethodSpec().getPaymentMethod().getPaymentRail();
        paymentMethodDisplayName = contract.getNonBtcSidePaymentMethodSpec().getShortDisplayString();
        paymentMethod = contract.getNonBtcSidePaymentMethodSpec().getPaymentMethod();

        myRole = MuSigTradeFormatter.getMakerTakerRole(tradeReadModel.getMyRole().isMaker());
        peersReputationScore = reputationService.getReputationScore(peersUserProfile);

        chatNotificationService.getNotConsumedNotifications().forEach(this::handleNotification);
        changedChatNotificationPin = chatNotificationService.getChangedNotification().addObserver(this::handleNotification);

        disputeAgentTypePin = channel.disputeAgentTypeObservable().addObserver(disputeAgentType -> {
            if (disputeAgentType == null) {
                return;
            }
            this.isInMediation = disputeAgentType == MuSigDisputeAgentType.MEDIATOR;
            if (this.isInMediation) {
                mediatorUserName = channel.getMediator().map(UserProfile::getUserName).orElse("");
            } else {
                mediatorUserName = "";
            }
        });
    }

    public void dispose() {
        changedChatNotificationPin.unbind();
        disputeAgentTypePin.unbind();
    }

    private void handleNotification(ChatNotification notification) {
        if (notification == null || !notification.getChatChannelId().equals(channel.getId())) {
            return;
        }

        UIThread.run(() -> {
            boolean isSenderMediator = notification.getSenderUserProfile().equals(channel.getMediator());
            boolean isNotificationFromMediator = notification.getMediator().equals(notification.getSenderUserProfile());
            long numNotifications = chatNotificationService.getNumNotifications(channel);
            if (isSenderMediator && isNotificationFromMediator) {
                mediatorNumNotifications = numNotifications - peerNumNotifications;
                String value = mediatorNumNotifications > 0 ? String.valueOf(mediatorNumNotifications) : "";
                mediatorNumNotificationsProperty.set(value);
            } else {
                peerNumNotifications = numNotifications - mediatorNumNotifications;
                String value = peerNumNotifications > 0 ? String.valueOf(peerNumNotifications) : "";
                peerNumNotificationsProperty.set(value);
            }
        });
    }
}
