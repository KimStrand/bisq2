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

package bisq.trade.mu_sig.protocol.execution;

import bisq.common.proto.PersistableProto;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.statemachine.FlowSnapshot;
import static com.google.common.base.Preconditions.checkArgument;

/** The flow's current state and business data, persisted together. */
public record MuSigTradeExecution<S extends MuSigTradeExecutionState>(S state,
                                                                        MuSigTradeExecutionData data)
        implements FlowSnapshot<S, MuSigTradeExecutionData>, PersistableProto {
    public MuSigTradeExecution {
        // Every step which closes a trade saves the date. This also holds for a closing step which is added later.
        checkArgument(!state.isClosed() || data.getTradeCompletedDate().isPresent(),
                "A closed trade needs its completion date");
    }

    public static MuSigTradeExecution<MuSigTradeExecutionState.Init> initial() {
        return new MuSigTradeExecution<>(new MuSigTradeExecutionState.Init(),
                MuSigTradeExecutionData.builder().build());
    }

    public static <S extends MuSigTradeExecutionState> MuSigTradeExecution<S> from(
            FlowSnapshot<? extends S, MuSigTradeExecutionData> flow) {
        return new MuSigTradeExecution<>(flow.state(), flow.data());
    }

    @Override
    public bisq.trade.protobuf.MuSigTradeExecution.Builder getBuilder(boolean serializeForHash) {
        return bisq.trade.protobuf.MuSigTradeExecution.newBuilder()
                .setState(state.toProto(serializeForHash))
                .setData(data.toProto(serializeForHash));
    }

    @Override
    public bisq.trade.protobuf.MuSigTradeExecution toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static MuSigTradeExecution<MuSigTradeExecutionState> fromProto(bisq.trade.protobuf.MuSigTradeExecution proto) throws UnresolvableProtobufException {
        try {
            checkArgument(proto.hasState() && proto.hasData(), "Incomplete MuSigTradeExecution snapshot");
            return new MuSigTradeExecution<>(MuSigTradeExecutionState.fromProto(proto.getState()),
                    MuSigTradeExecutionData.fromProto(proto.getData()));
        } catch (RuntimeException exception) {
            throw new UnresolvableProtobufException(exception);
        }
    }
}
