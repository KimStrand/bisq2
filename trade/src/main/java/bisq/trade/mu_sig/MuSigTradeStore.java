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

import bisq.common.proto.ProtoResolver;
import bisq.common.proto.ProtobufUtils;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.proto.UnresolvableProtobufMessageException;
import bisq.persistence.PersistableStore;
import com.google.protobuf.InvalidProtocolBufferException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.google.common.base.Preconditions.checkArgument;

final class MuSigTradeStore implements PersistableStore<MuSigTradeStore> {
    private final Map<String, MuSigTradeRecord> tradeById = new HashMap<>();

    MuSigTradeStore() {}

    private MuSigTradeStore(Map<String, MuSigTradeRecord> trades) {
        tradeById.putAll(trades);
    }

    synchronized void put(MuSigTradeRecord record) {
        tradeById.put(record.trade().getId(), record);
    }

    synchronized List<MuSigTradeRecord> getTrades() {
        return List.copyOf(tradeById.values());
    }

    @Override
    public synchronized MuSigTradeStore getClone() {
        return new MuSigTradeStore(Map.copyOf(tradeById));
    }

    @Override
    public synchronized void applyPersisted(MuSigTradeStore persisted) {
        tradeById.clear();
        persisted.getTrades().forEach(this::put);
    }

    @Override
    public synchronized bisq.trade.protobuf.MuSigTradeStore.Builder getBuilder(boolean serializeForHash) {
        bisq.trade.protobuf.MuSigTradeStore.Builder builder = bisq.trade.protobuf.MuSigTradeStore.newBuilder();
        tradeById.forEach((id, record) -> builder.putTradeById(id, record.toProto(serializeForHash)));
        return builder;
    }

    @Override
    public bisq.trade.protobuf.MuSigTradeStore toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    /**
     * A saved trade which cannot be read is skipped, so that it does not block the other trades. The persistence
     * layer keeps a copy of the file before the next write removes the skipped entry (see
     * docs/specifications/persistence/unreadable-store-files.md).
     */
    private static MuSigTradeStore fromProto(bisq.trade.protobuf.MuSigTradeStore proto) throws UnresolvableProtobufException {
        try {
            MuSigTradeStore store = new MuSigTradeStore();
            ProtobufUtils.fromProtoStreamSkippingInvalid(proto.getTradeByIdMap().entrySet(),
                            MuSigTradeStore::recordFromEntry)
                    .forEach(store::put);
            return store;
        } catch (RuntimeException exception) {
            throw new UnresolvableProtobufException(exception);
        }
    }

    // The store saves each trade under its trade ID. Only a damaged or changed file holds a trade under another key.
    // Such a trade would replace the trade which is saved under that ID, so the store treats it as unreadable.
    private static MuSigTradeRecord recordFromEntry(Map.Entry<String, bisq.trade.protobuf.MuSigTradeRecord> entry)
            throws UnresolvableProtobufException {
        MuSigTradeRecord record = MuSigTradeRecord.fromProto(entry.getValue());
        checkArgument(entry.getKey().equals(record.trade().getId()), "Persisted trade id does not match its store key");
        return record;
    }

    @Override
    public ProtoResolver<PersistableStore<?>> getResolver() {
        return any -> {
            try {
                return fromProto(any.unpack(bisq.trade.protobuf.MuSigTradeStore.class));
            } catch (InvalidProtocolBufferException exception) {
                throw new UnresolvableProtobufMessageException(exception);
            }
        };
    }
}
