/*
 * Copyright 2012 The Netty Project
 *
 * The Netty Project licenses this file to you under the Apache License,
 * version 2.0 (the "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at:
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations
 * under the License.
 */

package io.netty.handler.codec.sctp;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundMessageHandlerAdapter;
import io.netty.channel.socket.SctpMessage;
import io.netty.handler.codec.CodecException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SctpMessageCompletionHandler extends ChannelInboundMessageHandlerAdapter<SctpMessage> {
    private static final int DEFAULT_MAX_BUFFERED_BYTES = 16 * 1024 * 1024;

    private final Map<Integer, List<ByteBuf>> incompleteSctpMessages = new HashMap<Integer, List<ByteBuf>>();
    private final int maxIncompleteSctpMessages;
    private final int maxFragments;
    private final int maxBufferedBytes;
    private long bufferedBytes;

    public SctpMessageCompletionHandler() {
        this(128, 128);
    }

    /**
     * Create a new instance.
     *
     * @param maxIncompleteSctpMessages the maximum number of incomplete sctp message inflight.
     * @param maxFragments              the maximum number of fragments per sctp message.
     */
    public SctpMessageCompletionHandler(int maxIncompleteSctpMessages, int maxFragments) {
        this(maxIncompleteSctpMessages, maxFragments, DEFAULT_MAX_BUFFERED_BYTES);
    }

    /**
     * Create a new instance.
     *
     * @param maxIncompleteSctpMessages the maximum number of incomplete sctp message inflight.
     * @param maxFragments              the maximum number of fragments per sctp message.
     * @param maxBufferedBytes          the maximum number of bytes buffered by incomplete sctp messages.
     */
    public SctpMessageCompletionHandler(int maxIncompleteSctpMessages, int maxFragments, int maxBufferedBytes) {
        if (maxIncompleteSctpMessages <= 0) {
            throw new IllegalArgumentException(
                    "maxIncompleteSctpMessages: " + maxIncompleteSctpMessages + " (expected: > 0)");
        }
        if (maxFragments <= 0) {
            throw new IllegalArgumentException(
                    "maxFragments: " + maxFragments + " (expected: > 0)");
        }
        if (maxBufferedBytes <= 0) {
            throw new IllegalArgumentException(
                    "maxBufferedBytes: " + maxBufferedBytes + " (expected: > 0)");
        }
        this.maxIncompleteSctpMessages = maxIncompleteSctpMessages;
        this.maxFragments = maxFragments;
        this.maxBufferedBytes = maxBufferedBytes;
    }

    @Override
    public void messageReceived(ChannelHandlerContext ctx, SctpMessage msg) throws Exception {

        final ByteBuf byteBuf = msg.getPayloadBuffer();
        final int protocolIdentifier = msg.getProtocolIdentifier();
        final int streamIdentifier = msg.getStreamIdentifier();
        final boolean isComplete = msg.isComplete();

        List<ByteBuf> frag = incompleteSctpMessages.get(streamIdentifier);
        if (frag == null) {
            // No previous fragments.
            if (isComplete) {
                //data chunk is not fragmented
                fireAssembledMessage(ctx, msg);
            } else {
                if (maxIncompleteSctpMessages <= incompleteSctpMessages.size()) {
                    throw new CodecException(
                            "Too many incomplete sctp messages in flight: " + maxIncompleteSctpMessages);
                }
                checkBufferedBytes(byteBuf);
                //first incomplete message
                frag = new ArrayList<ByteBuf>();
                frag.add(byteBuf);
                bufferedBytes += byteBuf.readableBytes();
                incompleteSctpMessages.put(streamIdentifier, frag);
            }
        } else {
            if (maxFragments <= frag.size()) {
                throw new CodecException("Too many fragments for sctp message: " + maxFragments);
            }
            checkBufferedBytes(byteBuf);
            frag.add(byteBuf);
            bufferedBytes += byteBuf.readableBytes();
            if (isComplete) {
                // Is complete so remove it.
                incompleteSctpMessages.remove(streamIdentifier);
                removeBufferedBytes(frag);
                //last message to complete
                SctpMessage assembledMsg = new SctpMessage(
                        protocolIdentifier,
                        streamIdentifier,
                        Unpooled.wrappedBuffer(frag.size(), frag.toArray(new ByteBuf[frag.size()])));
                fireAssembledMessage(ctx, assembledMsg);
            }
        }
    }

    private void checkBufferedBytes(ByteBuf byteBuf) {
        int readableBytes = byteBuf.readableBytes();
        if (readableBytes > maxBufferedBytes - bufferedBytes) {
            throw new CodecException("Too many buffered bytes for incomplete sctp messages: " + maxBufferedBytes);
        }
    }

    private void removeBufferedBytes(List<ByteBuf> buffers) {
        for (ByteBuf buffer: buffers) {
            bufferedBytes -= buffer.readableBytes();
        }
    }

    protected void fireAssembledMessage(ChannelHandlerContext ctx, SctpMessage assembledMsg) {
        ctx.nextInboundMessageBuffer().add(assembledMsg);
        ctx.fireInboundBufferUpdated();
    }

    @Override
    public void afterRemove(ChannelHandlerContext ctx) throws Exception {
        incompleteSctpMessages.clear();
        bufferedBytes = 0;
        super.afterRemove(ctx);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        incompleteSctpMessages.clear();
        bufferedBytes = 0;
        super.channelInactive(ctx);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
        super.exceptionCaught(ctx, cause);
        ctx.close();
    }
}
