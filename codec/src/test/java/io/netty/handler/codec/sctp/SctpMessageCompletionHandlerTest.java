/*
 * Copyright 2018 The Netty Project
 *
 * The Netty Project licenses this file to you under the Apache License,
 * version 2.0 (the "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at:
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations
 * under the License.
 */
package io.netty.handler.codec.sctp;

import com.sun.nio.sctp.Association;
import com.sun.nio.sctp.MessageInfo;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedMessageChannel;
import io.netty.channel.socket.SctpMessage;
import io.netty.handler.codec.CodecException;
import org.junit.Test;

import java.lang.reflect.Field;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class SctpMessageCompletionHandlerTest {

    @Test
    public void testFragmentsReleased() throws Exception {
        SctpMessageCompletionHandler handler = new SctpMessageCompletionHandler();
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        ByteBuf buffer = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        ByteBuf buffer2 = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        SctpMessage message = new SctpMessage(new TestMessageInfo(false, 1), buffer);
        assertFalse(channel.writeInbound(message));
        SctpMessage message2 = new SctpMessage(new TestMessageInfo(false, 2), buffer2);
        assertFalse(channel.writeInbound(message2));
        assertEquals(2, incompleteSctpMessages(handler).size());
        assertFalse(channel.finish());
        // channelInactive drops all buffered fragments
        assertTrue(incompleteSctpMessages(handler).isEmpty());
    }

    @Test
    public void testFragmentsReleasedOnRemove() throws Exception {
        SctpMessageCompletionHandler handler = new SctpMessageCompletionHandler();
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        ByteBuf buffer = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1), buffer)));
        assertEquals(1, incompleteSctpMessages(handler).size());
        channel.pipeline().remove(handler);
        // afterRemove drops all buffered fragments
        assertTrue(incompleteSctpMessages(handler).isEmpty());
        assertFalse(channel.finish());
    }

    @Test
    public void testIncompleteMessagesLimited() throws Exception {
        SctpMessageCompletionHandler handler = new SctpMessageCompletionHandler(1, 2);
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        ByteBuf buffer = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        ByteBuf buffer2 = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        SctpMessage message = new SctpMessage(new TestMessageInfo(false, 1), buffer);
        assertFalse(channel.writeInbound(message));
        assertEquals(1, incompleteSctpMessages(handler).size());
        SctpMessage message2 = new SctpMessage(new TestMessageInfo(false, 2), buffer2);
        try {
            channel.writeInbound(message2);
            fail();
        } catch (CodecException e) {
            assertTrue(e.getMessage().contains("Too many incomplete sctp messages in flight"));
        }
        // exceptionCaught closes the channel, triggering channelInactive which drops all buffered fragments
        assertFalse(channel.isOpen());
        assertTrue(incompleteSctpMessages(handler).isEmpty());
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void testFragmentsLimited() throws Exception {
        SctpMessageCompletionHandler handler = new SctpMessageCompletionHandler(1, 2);
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        ByteBuf buffer = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        ByteBuf buffer2 = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        ByteBuf buffer3 = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });

        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1), buffer)));
        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1), buffer2)));
        assertEquals(2, incompleteSctpMessages(handler).get(1).size());

        try {
            channel.writeInbound(new SctpMessage(new TestMessageInfo(true, 1), buffer3));
            fail();
        } catch (CodecException e) {
            assertTrue(e.getMessage().contains("Too many fragments for sctp message"));
        }
        // Nothing was assembled and forwarded.
        assertNull(channel.readInbound());
        // exceptionCaught closes the channel, triggering channelInactive which drops all buffered fragments
        assertFalse(channel.isOpen());
        assertTrue(incompleteSctpMessages(handler).isEmpty());
        assertFalse(channel.finish());
    }

    @Test
    public void testIncompleteMessagesFloodBounded() throws Exception {
        // Even when exceptionCaught(...) is overridden to keep the channel open the number of
        // incomplete messages buffered must never exceed the configured limit.
        SctpMessageCompletionHandler handler = new NonClosingSctpMessageCompletionHandler(4, 4);
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        int rejected = 0;
        for (int stream = 0; stream < 1000; stream ++) {
            try {
                channel.writeInbound(new SctpMessage(new TestMessageInfo(false, stream),
                        Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 })));
            } catch (CodecException e) {
                rejected ++;
            }
            assertTrue(incompleteSctpMessages(handler).size() <= 4);
        }
        assertEquals(996, rejected);
        assertEquals(4, incompleteSctpMessages(handler).size());
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
        assertTrue(incompleteSctpMessages(handler).isEmpty());
    }

    @Test
    public void testFragmentsFloodBounded() throws Exception {
        // Even when exceptionCaught(...) is overridden to keep the channel open the number of
        // fragments buffered for a single message must never exceed the configured limit.
        SctpMessageCompletionHandler handler = new NonClosingSctpMessageCompletionHandler(4, 4);
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        int rejected = 0;
        for (int i = 0; i < 1000; i ++) {
            try {
                channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1),
                        Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 })));
            } catch (CodecException e) {
                rejected ++;
            }
            assertTrue(incompleteSctpMessages(handler).get(1).size() <= 4);
        }
        assertEquals(996, rejected);
        assertEquals(1, incompleteSctpMessages(handler).size());
        assertEquals(4, incompleteSctpMessages(handler).get(1).size());
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
        assertTrue(incompleteSctpMessages(handler).isEmpty());
    }

    @Test
    public void testBufferedBytesLimited() throws Exception {
        SctpMessageCompletionHandler handler = new SctpMessageCompletionHandler(2, 2, 8);
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        ByteBuf buffer = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        ByteBuf buffer2 = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        ByteBuf buffer3 = Unpooled.wrappedBuffer(new byte[] { 1 });

        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1), buffer)));
        assertEquals(4, bufferedBytes(handler));

        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 2), buffer2)));
        assertEquals(8, bufferedBytes(handler));

        try {
            channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1), buffer3));
            fail();
        } catch (CodecException e) {
            assertTrue(e.getMessage().contains("Too many buffered bytes for incomplete sctp messages"));
        }
        // Nothing was assembled and forwarded.
        assertNull(channel.readInbound());
        // exceptionCaught closes the channel, triggering channelInactive which drops all buffered fragments
        assertFalse(channel.isOpen());
        assertTrue(incompleteSctpMessages(handler).isEmpty());
        assertEquals(0, bufferedBytes(handler));

        assertFalse(channel.finish());
    }

    @Test
    public void testBufferedBytesReleasedAfterCompletion() throws Exception {
        SctpMessageCompletionHandler handler = new SctpMessageCompletionHandler(2, 2, 8);
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        ByteBuf buffer = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        ByteBuf buffer2 = Unpooled.wrappedBuffer(new byte[] { 5, 6, 7, 8 });
        ByteBuf buffer3 = Unpooled.wrappedBuffer(new byte[] { 9, 10, 11, 12, 13, 14, 15, 16 });

        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1), buffer)));
        assertTrue(channel.writeInbound(new SctpMessage(new TestMessageInfo(true, 1), buffer2)));
        SctpMessage read = (SctpMessage) channel.readInbound();
        assertEquals(8, read.getPayloadBuffer().readableBytes());
        assertEquals(0, bufferedBytes(handler));

        // The bytes of the completed message were released so a new fragment up to the limit is accepted.
        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 2), buffer3)));
        assertEquals(1, incompleteSctpMessages(handler).size());
        assertEquals(8, bufferedBytes(handler));

        assertFalse(channel.finish());
        assertTrue(incompleteSctpMessages(handler).isEmpty());
        assertEquals(0, bufferedBytes(handler));
    }

    @Test
    public void testBufferedBytesReleasedOnRemove() throws Exception {
        SctpMessageCompletionHandler handler = new SctpMessageCompletionHandler(2, 2, 8);
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1),
                Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 }))));
        assertEquals(4, bufferedBytes(handler));
        channel.pipeline().remove(handler);
        // afterRemove drops all buffered fragments
        assertTrue(incompleteSctpMessages(handler).isEmpty());
        assertEquals(0, bufferedBytes(handler));
        assertFalse(channel.finish());
    }

    @Test
    public void testDefaultBufferedBytesLimited() throws Exception {
        // With the default limits (128 incomplete messages x 128 fragments) an unbounded peer could make the
        // handler buffer gigabytes of fragments. The default buffered bytes limit is 16 MiB.
        SctpMessageCompletionHandler handler = new SctpMessageCompletionHandler();
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        byte[] chunk = new byte[1024 * 1024];
        for (int i = 0; i < 16; i ++) {
            assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1),
                    Unpooled.wrappedBuffer(chunk))));
        }
        assertEquals(16, incompleteSctpMessages(handler).get(1).size());
        assertEquals(16 * 1024 * 1024, bufferedBytes(handler));

        try {
            channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 2), Unpooled.wrappedBuffer(chunk)));
            fail();
        } catch (CodecException e) {
            assertTrue(e.getMessage().contains("Too many buffered bytes for incomplete sctp messages"));
        }
        assertNull(channel.readInbound());
        assertFalse(channel.isOpen());
        assertTrue(incompleteSctpMessages(handler).isEmpty());
        assertEquals(0, bufferedBytes(handler));
        assertFalse(channel.finish());
    }

    @Test
    public void testBufferedBytesFloodBounded() throws Exception {
        // Even when exceptionCaught(...) is overridden to keep the channel open the number of
        // bytes buffered for incomplete messages must never exceed the configured limit.
        SctpMessageCompletionHandler handler = new NonClosingSctpMessageCompletionHandler(128, 128, 16);
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);
        int rejected = 0;
        for (int i = 0; i < 1000; i ++) {
            try {
                channel.writeInbound(new SctpMessage(new TestMessageInfo(false, i % 2),
                        Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 })));
            } catch (CodecException e) {
                rejected ++;
            }
            assertTrue(bufferedBytes(handler) <= 16);
        }
        assertEquals(996, rejected);
        assertEquals(2, incompleteSctpMessages(handler).size());
        assertEquals(16, bufferedBytes(handler));
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
        assertTrue(incompleteSctpMessages(handler).isEmpty());
        assertEquals(0, bufferedBytes(handler));
    }

    @Test
    public void testNotFragmented() {
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(new SctpMessageCompletionHandler());
        ByteBuf buffer = Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4 });
        SctpMessage message = new SctpMessage(new TestMessageInfo(true, 1), buffer);
        assertTrue(channel.writeInbound(message));
        SctpMessage read = (SctpMessage) channel.readInbound();
        assertSame(message, read);
        assertFalse(channel.finish());
    }

    @Test
    public void testFragmentsAssembled() throws Exception {
        SctpMessageCompletionHandler handler = new SctpMessageCompletionHandler(1, 3);
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);

        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1),
                Unpooled.wrappedBuffer(new byte[] { 1, 2 }))));
        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1),
                Unpooled.wrappedBuffer(new byte[] { 3, 4 }))));
        assertTrue(channel.writeInbound(new SctpMessage(new TestMessageInfo(true, 1),
                Unpooled.wrappedBuffer(new byte[] { 5, 6 }))));
        assertTrue(incompleteSctpMessages(handler).isEmpty());

        SctpMessage read = (SctpMessage) channel.readInbound();
        assertTrue(read.isComplete());
        assertEquals(1, read.getStreamIdentifier());
        assertEquals(Unpooled.wrappedBuffer(new byte[] { 1, 2, 3, 4, 5, 6 }), read.getPayloadBuffer());
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void testCompletedMessageFreesIncompleteSlot() throws Exception {
        SctpMessageCompletionHandler handler = new SctpMessageCompletionHandler(2, 2);
        EmbeddedMessageChannel channel = new EmbeddedMessageChannel(handler);

        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 1),
                Unpooled.wrappedBuffer(new byte[] { 1 }))));
        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 2),
                Unpooled.wrappedBuffer(new byte[] { 2 }))));
        assertTrue(channel.writeInbound(new SctpMessage(new TestMessageInfo(true, 1),
                Unpooled.wrappedBuffer(new byte[] { 3 }))));
        SctpMessage read = (SctpMessage) channel.readInbound();
        assertEquals(1, read.getStreamIdentifier());
        assertEquals(Unpooled.wrappedBuffer(new byte[] { 1, 3 }), read.getPayloadBuffer());
        assertEquals(1, incompleteSctpMessages(handler).size());

        // The slot of stream 1 was freed so a new incomplete message is accepted.
        assertFalse(channel.writeInbound(new SctpMessage(new TestMessageInfo(false, 3),
                Unpooled.wrappedBuffer(new byte[] { 4 }))));
        assertTrue(channel.writeInbound(new SctpMessage(new TestMessageInfo(true, 2),
                Unpooled.wrappedBuffer(new byte[] { 5 }))));
        read = (SctpMessage) channel.readInbound();
        assertEquals(2, read.getStreamIdentifier());
        assertEquals(Unpooled.wrappedBuffer(new byte[] { 2, 5 }), read.getPayloadBuffer());
        assertTrue(channel.writeInbound(new SctpMessage(new TestMessageInfo(true, 3),
                Unpooled.wrappedBuffer(new byte[] { 6 }))));
        read = (SctpMessage) channel.readInbound();
        assertEquals(3, read.getStreamIdentifier());
        assertEquals(Unpooled.wrappedBuffer(new byte[] { 4, 6 }), read.getPayloadBuffer());
        assertTrue(incompleteSctpMessages(handler).isEmpty());
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testInvalidMaxIncompleteSctpMessages() {
        new SctpMessageCompletionHandler(0, 1);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testInvalidMaxFragments() {
        new SctpMessageCompletionHandler(1, 0);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testBufferedBytesLimitMustBePositive() {
        new SctpMessageCompletionHandler(1, 1, 0);
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, List<ByteBuf>> incompleteSctpMessages(SctpMessageCompletionHandler handler)
            throws Exception {
        Field field = SctpMessageCompletionHandler.class.getDeclaredField("incompleteSctpMessages");
        field.setAccessible(true);
        return (Map<Integer, List<ByteBuf>>) field.get(handler);
    }

    private static long bufferedBytes(SctpMessageCompletionHandler handler) throws Exception {
        Field field = SctpMessageCompletionHandler.class.getDeclaredField("bufferedBytes");
        field.setAccessible(true);
        return field.getLong(handler);
    }

    private static final class NonClosingSctpMessageCompletionHandler extends SctpMessageCompletionHandler {
        NonClosingSctpMessageCompletionHandler(int maxIncompleteSctpMessages, int maxFragments) {
            super(maxIncompleteSctpMessages, maxFragments);
        }

        NonClosingSctpMessageCompletionHandler(int maxIncompleteSctpMessages, int maxFragments,
                                               int maxBufferedBytes) {
            super(maxIncompleteSctpMessages, maxFragments, maxBufferedBytes);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
            // Forward the exception but do not close the channel.
            ctx.fireExceptionCaught(cause);
        }
    }

    private static final class TestMessageInfo extends MessageInfo {

        private final boolean complete;
        private final int streamNumber;

        TestMessageInfo(boolean complete, int streamNumber) {
            this.complete = complete;
            this.streamNumber = streamNumber;
        }

        @Override
        public SocketAddress address() {
            return null;
        }

        @Override
        public Association association() {
            return null;
        }

        @Override
        public int bytes() {
            return 0;
        }

        @Override
        public boolean isComplete() {
            return complete;
        }

        @Override
        public MessageInfo complete(boolean b) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isUnordered() {
            return false;
        }

        @Override
        public MessageInfo unordered(boolean b) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int payloadProtocolID() {
            return 0;
        }

        @Override
        public MessageInfo payloadProtocolID(int i) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int streamNumber() {
            return streamNumber;
        }

        @Override
        public MessageInfo streamNumber(int i) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long timeToLive() {
            return 0;
        }

        @Override
        public MessageInfo timeToLive(long l) {
            throw new UnsupportedOperationException();
        }
    }
}
