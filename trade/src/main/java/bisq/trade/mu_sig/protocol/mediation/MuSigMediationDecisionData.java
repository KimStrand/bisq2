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

package bisq.trade.mu_sig.protocol.mediation;

import bisq.common.proto.PersistableProto;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.trade.mu_sig.protocol.MuSigFailureDetails;

import java.util.Optional;

/** A decision keeps its own processing failure independently of the case and the other party's decision. */
public record MuSigMediationDecisionData(Optional<MuSigFailureDetails> failure) implements PersistableProto {
    public static MuSigMediationDecisionData initial() {
        return new MuSigMediationDecisionData(Optional.empty());
    }

    @Override
    public bisq.trade.protobuf.MuSigMediationDecisionData.Builder getBuilder(boolean serializeForHash) {
        bisq.trade.protobuf.MuSigMediationDecisionData.Builder builder =
                bisq.trade.protobuf.MuSigMediationDecisionData.newBuilder();
        failure.ifPresent(details -> builder.setFailure(details.toProto(serializeForHash)));
        return builder;
    }

    @Override
    public bisq.trade.protobuf.MuSigMediationDecisionData toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static MuSigMediationDecisionData fromProto(bisq.trade.protobuf.MuSigMediationDecisionData proto) throws UnresolvableProtobufException {
        try {
            return new MuSigMediationDecisionData(proto.hasFailure()
                    ? Optional.of(MuSigFailureDetails.fromProto(proto.getFailure())) : Optional.empty());
        } catch (RuntimeException exception) {
            throw new UnresolvableProtobufException(exception);
        }
    }

    public MuSigMediationDecisionData withFailure(MuSigFailureDetails details) {
        return new MuSigMediationDecisionData(Optional.of(details));
    }
}
