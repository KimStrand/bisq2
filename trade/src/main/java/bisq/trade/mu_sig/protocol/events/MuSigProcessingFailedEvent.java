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

import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.ExceptionUtil;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

/**
 * Internal failure report; network error notifications use the existing trade message.
 * A failure which the peer cannot know about is not reported to the peer.
 */
@ToString(callSuper = true)
@Getter
@EqualsAndHashCode(callSuper = true)
public final class MuSigProcessingFailedEvent extends MuSigTradeEvent implements InternalEvent {
    private final TradeProtocolFailure tradeProtocolFailure;
    private final String errorMessage;
    private final String stackTrace;
    private final boolean reportedToPeer;

    public MuSigProcessingFailedEvent(TradeProtocolFailure tradeProtocolFailure,
                                      String errorMessage,
                                      String stackTrace,
                                      boolean reportedToPeer) {
        this.tradeProtocolFailure = tradeProtocolFailure;
        this.errorMessage = errorMessage;
        this.stackTrace = stackTrace;
        this.reportedToPeer = reportedToPeer;
    }

    public static MuSigProcessingFailedEvent fromException(MuSigProtocolException exception) {
        return new MuSigProcessingFailedEvent(exception.getTradeProtocolFailure(),
                ExceptionUtil.getRootCauseMessage(exception),
                ExceptionUtil.getSafeStackTraceAsString(exception),
                true);
    }

    /**
     * The peer never received the take-offer request, so it does not know the trade. The details do not name the
     * reason, because a banned taker is not told about the ban.
     */
    public static MuSigProcessingFailedEvent takeOfferRejected() {
        return new MuSigProcessingFailedEvent(TradeProtocolFailure.OFFER_NOT_AVAILABLE,
                "The offer is not available",
                "",
                false);
    }

    @Override
    public bisq.trade.protobuf.MuSigTradeEvent.Builder getBuilder(boolean serializeForHash) {
        return bisq.trade.protobuf.MuSigTradeEvent.newBuilder()
                .setProcessingFailed(bisq.trade.protobuf.MuSigProcessingFailedEvent.newBuilder()
                        .setTradeProtocolFailure(tradeProtocolFailure.toProtoEnum())
                        .setErrorMessage(errorMessage)
                        .setStackTrace(stackTrace)
                        .setReportedToPeer(reportedToPeer));
    }

    public static MuSigProcessingFailedEvent fromProto(bisq.trade.protobuf.MuSigProcessingFailedEvent proto) throws UnresolvableProtobufException {
        try {
            return new MuSigProcessingFailedEvent(TradeProtocolFailure.fromProto(proto.getTradeProtocolFailure()),
                    proto.getErrorMessage(),
                    proto.getStackTrace(),
                    proto.getReportedToPeer());
        } catch (RuntimeException exception) {
            throw new UnresolvableProtobufException(exception);
        }
    }
}
