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
import bisq.common.statemachine.FlowSnapshot;
import static com.google.common.base.Preconditions.checkArgument;

/** The flow's current state and business data, persisted together. */
public record MuSigMediationDecision<S extends MuSigMediationDecisionState>(S state,
                                                                              MuSigMediationDecisionData data)
        implements FlowSnapshot<S, MuSigMediationDecisionData>, PersistableProto {
    public static MuSigMediationDecision<MuSigMediationDecisionState.Init> initial() {
        return new MuSigMediationDecision<>(new MuSigMediationDecisionState.Init(),
                MuSigMediationDecisionData.initial());
    }

    public static <S extends MuSigMediationDecisionState> MuSigMediationDecision<S> from(
            FlowSnapshot<? extends S, MuSigMediationDecisionData> flow) {
        return new MuSigMediationDecision<>(flow.state(), flow.data());
    }

    @Override
    public bisq.trade.protobuf.MuSigMediationDecision.Builder getBuilder(boolean serializeForHash) {
        return bisq.trade.protobuf.MuSigMediationDecision.newBuilder()
                .setState(state.toProto(serializeForHash))
                .setData(data.toProto(serializeForHash));
    }

    @Override
    public bisq.trade.protobuf.MuSigMediationDecision toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static MuSigMediationDecision<MuSigMediationDecisionState> fromProto(bisq.trade.protobuf.MuSigMediationDecision proto) throws UnresolvableProtobufException {
        try {
            checkArgument(proto.hasState() && proto.hasData(), "Incomplete MuSigMediationDecision snapshot");
            return new MuSigMediationDecision<>(MuSigMediationDecisionState.fromProto(proto.getState()),
                    MuSigMediationDecisionData.fromProto(proto.getData()));
        } catch (RuntimeException exception) {
            throw new UnresolvableProtobufException(exception);
        }
    }
}
