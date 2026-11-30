/*
 * Copyright 2012 The Netty Project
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
package io.netty.handler.codec.spdy;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelException;
import io.netty.channel.embedded.EmbeddedByteChannel;
import org.junit.Test;

import static org.junit.Assert.*;

public class SpdyFrameDecoderTest {

    private static ByteBuf newSettingsFrame(int numSettings) {
        int length = 8 * numSettings + 4;

        ByteBuf buf = Unpooled.buffer(SpdyCodecUtil.SPDY_HEADER_SIZE + length);
        buf.writeShort(0x8000 | SpdyConstants.SPDY_MAX_VERSION);
        buf.writeShort(SpdyCodecUtil.SPDY_SETTINGS_FRAME);
        buf.writeByte(0);
        buf.writeMedium(length);
        buf.writeInt(numSettings);
        for (int i = 0; i < numSettings; i ++) {
            buf.writeByte(0);
            buf.writeMedium(i + 1);
            buf.writeInt(i);
        }
        return buf;
    }

    @Test
    public void testSpdySettingsFrameContainTooManySettings() {
        EmbeddedByteChannel ch = new EmbeddedByteChannel(new SpdyFrameDecoder(SpdyConstants.SPDY_MAX_VERSION));
        try {
            ch.writeInbound(newSettingsFrame(SpdyFrameDecoder.DEFAULT_MAX_NUM_SETTINGS * 2));
            fail();
        } catch (ChannelException e) {
            assertTrue(e.getCause() instanceof SpdyProtocolException);
        }
        assertNull(ch.readInbound());
    }

    @Test
    public void testSpdySettingsFrameWithMaxNumSettingsIsDecoded() {
        EmbeddedByteChannel ch = new EmbeddedByteChannel(new SpdyFrameDecoder(SpdyConstants.SPDY_MAX_VERSION));
        assertTrue(ch.writeInbound(newSettingsFrame(SpdyFrameDecoder.DEFAULT_MAX_NUM_SETTINGS)));
        SpdySettingsFrame frame = (SpdySettingsFrame) ch.readInbound();
        assertNotNull(frame);
        assertEquals(SpdyFrameDecoder.DEFAULT_MAX_NUM_SETTINGS, frame.getIds().size());
        assertNull(ch.readInbound());
    }

    @Test
    public void testCustomMaxNumSettings() {
        EmbeddedByteChannel ch = new EmbeddedByteChannel(
                new SpdyFrameDecoder(SpdyConstants.SPDY_MAX_VERSION, 8192, 16384, 2));
        try {
            ch.writeInbound(newSettingsFrame(3));
            fail();
        } catch (ChannelException e) {
            assertTrue(e.getCause() instanceof SpdyProtocolException);
        }
        assertNull(ch.readInbound());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testMaxNumSettingsMustBePositive() {
        new SpdyFrameDecoder(SpdyConstants.SPDY_MAX_VERSION, 8192, 16384, 0);
    }
}
