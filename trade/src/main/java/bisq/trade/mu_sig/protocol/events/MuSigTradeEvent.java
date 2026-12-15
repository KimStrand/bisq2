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

package bisq.trade.mu_sig.protocol.events;

import bisq.common.proto.PersistableProto;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.statemachine.Event;
import bisq.trade.mu_sig.protocol.events.blockchain.DepositConfirmationSkippedEvent;
import bisq.trade.mu_sig.protocol.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.protocol.events.buyer.BuyersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.protocol.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.protocol.events.mediation.MediationRequestedEvent;
import bisq.trade.mu_sig.protocol.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.protocol.events.mediation.MediationResultByMyselfAcceptedEvent;
import bisq.trade.mu_sig.protocol.events.mediation.MediationResultByPeerAcceptedEvent;
import bisq.trade.mu_sig.protocol.events.mediation.MediationResultRejectedEvent;
import bisq.trade.mu_sig.protocol.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.protocol.events.seller.SellersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.protocol.events.taker.MuSigTakeOfferEvent;
import lombok.EqualsAndHashCode;

/** A local MuSig input, including caller requests, notifications and raised facts, and its saved form. */
@EqualsAndHashCode
public abstract class MuSigTradeEvent implements Event, PersistableProto {
    @Override
    public abstract bisq.trade.protobuf.MuSigTradeEvent.Builder getBuilder(boolean serializeForHash);

    @Override
    public final bisq.trade.protobuf.MuSigTradeEvent toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static MuSigTradeEvent fromProto(bisq.trade.protobuf.MuSigTradeEvent proto) throws UnresolvableProtobufException {
        try {
            return switch (proto.getEventCase()) {
                case TAKEOFFER -> new MuSigTakeOfferEvent();
                case DEPOSITTXCONFIRMED -> new DepositTxConfirmedEvent();
                case DEPOSITCONFIRMATIONSKIPPED -> new DepositConfirmationSkippedEvent();
                case PAYMENTINITIATED -> new PaymentInitiatedEvent();
                case PAYMENTRECEIPTCONFIRMED -> new PaymentReceiptConfirmedEvent();
                case SELLERSCLOSETRADETIMEOUT -> new SellersCloseTradeTimeoutEvent();
                case BUYERSCLOSETRADETIMEOUT -> new BuyersCloseTradeTimeoutEvent();
                case MEDIATIONRESULTACCEPTED -> new MediationResultAcceptedEvent();
                case MEDIATIONRESULTREJECTED -> new MediationResultRejectedEvent();
                case MEDIATIONREQUESTED -> new MediationRequestedEvent();
                case TRADEARCHIVED -> new TradeArchivedEvent();
                case EXECUTIONFAILED -> new ExecutionFailedEvent();
                case MEDIATIONRESULTBYMYSELFACCEPTED -> MediationResultByMyselfAcceptedEvent.fromProto(proto.getMediationResultByMyselfAccepted());
                case MEDIATIONRESULTBYPEERACCEPTED -> MediationResultByPeerAcceptedEvent.fromProto(proto.getMediationResultByPeerAccepted());
                case PROCESSINGFAILED -> MuSigProcessingFailedEvent.fromProto(proto.getProcessingFailed());
                case EVENT_NOT_SET -> throw new IllegalArgumentException("Missing or unknown persisted trade event");
            };
        } catch (RuntimeException exception) {
            throw new UnresolvableProtobufException(exception);
        }
    }
}
