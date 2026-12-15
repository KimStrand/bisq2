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

/** The mediation case's state and business data, persisted together with both child decision snapshots. */
public record MuSigMediation<S extends MuSigMediationState>(
        S state,
        MuSigMediationData data,
        MuSigMediationDecision<? extends MuSigMediationDecisionState> myDecision,
        MuSigMediationDecision<? extends MuSigMediationDecisionState> peerDecision)
        implements PersistableProto {
    public static MuSigMediation<MuSigMediationState.Init> initial() {
        return new MuSigMediation<>(new MuSigMediationState.Init(),
                MuSigMediationData.initial(),
                MuSigMediationDecision.initial(),
                MuSigMediationDecision.initial());
    }

    /** Applies only case state and data; a parent transition cannot replace decision snapshots. */
    public <T extends MuSigMediationState> MuSigMediation<T> withCase(
            FlowSnapshot<? extends T, MuSigMediationData> next) {
        return new MuSigMediation<>(next.state(), next.data(), myDecision, peerDecision);
    }

    public MuSigMediation<S> withMyDecision(
            FlowSnapshot<? extends MuSigMediationDecisionState, MuSigMediationDecisionData> next) {
        return new MuSigMediation<>(state, data, MuSigMediationDecision.from(next), peerDecision);
    }

    public MuSigMediation<S> withPeerDecision(
            FlowSnapshot<? extends MuSigMediationDecisionState, MuSigMediationDecisionData> next) {
        return new MuSigMediation<>(state, data, myDecision, MuSigMediationDecision.from(next));
    }

    @Override
    public bisq.trade.protobuf.MuSigMediation.Builder getBuilder(boolean serializeForHash) {
        return bisq.trade.protobuf.MuSigMediation.newBuilder()
                .setState(state.toProto(serializeForHash))
                .setData(data.toProto(serializeForHash))
                .setMyDecision(myDecision.toProto(serializeForHash))
                .setPeerDecision(peerDecision.toProto(serializeForHash));
    }

    @Override
    public bisq.trade.protobuf.MuSigMediation toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static MuSigMediation<MuSigMediationState> fromProto(bisq.trade.protobuf.MuSigMediation proto) throws UnresolvableProtobufException {
        try {
            checkArgument(proto.hasState() && proto.hasData() && proto.hasMyDecision() && proto.hasPeerDecision(),
                    "Incomplete MuSigMediation snapshot");
            return new MuSigMediation<>(MuSigMediationState.fromProto(proto.getState()),
                    MuSigMediationData.fromProto(proto.getData()),
                    MuSigMediationDecision.fromProto(proto.getMyDecision()),
                    MuSigMediationDecision.fromProto(proto.getPeerDecision()));
        } catch (RuntimeException exception) {
            throw new UnresolvableProtobufException(exception);
        }
    }
}
