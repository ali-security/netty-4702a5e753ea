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
package io.netty.handler.codec.rtsp;

import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedByteChannel;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.util.CharsetUtil;
import org.junit.Test;

import static org.junit.Assert.*;

public class RtspRequestDecoderTest {

    @Test
    public void testDecodePlayRequest() {
        HttpRequest req = decode("PLAY rtsp://172.20.184.218:554/stream RTSP/1.0\r\n" +
                "CSeq: 1\r\n\r\n");
        assertTrue(req.getDecoderResult().isSuccess());
        assertSame(RtspMethods.PLAY, req.getMethod());
        assertEquals("rtsp://172.20.184.218:554/stream", req.getUri());
    }

    @Test
    public void testRejectsTrailingNulInMethodName() {
        HttpRequest req = decode("PLAY\u0000 rtsp://172.20.184.218:554/stream RTSP/1.0\r\n" +
                "CSeq: 1\r\n\r\n");
        assertFalse(req.getDecoderResult().isSuccess());
        assertTrue(req.getDecoderResult().cause() instanceof IllegalArgumentException);
        assertNotSame(RtspMethods.PLAY, req.getMethod());
    }

    @Test
    public void testRejectsControlBytePaddedMethodName() {
        // Every US-ASCII control byte that the initial line parser keeps inside the method token
        // (i.e. everything except the whitespace separators) must be rejected. Octets >= 0x80 are
        // not decoded into ISO control characters by the initial line parser.
        for (char c = 0; c <= 0x7f; c ++) {
            if (!Character.isISOControl(c) || Character.isWhitespace(c)) {
                continue;
            }
            HttpRequest req = decode("TEARDOWN" + c + " rtsp://172.20.184.218:554/stream RTSP/1.0\r\n" +
                    "CSeq: 1\r\n\r\n");
            assertFalse("0x" + Integer.toHexString(c), req.getDecoderResult().isSuccess());
            assertNotSame("0x" + Integer.toHexString(c), RtspMethods.TEARDOWN, req.getMethod());
        }
    }

    private static HttpRequest decode(String requestStr) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new RtspRequestDecoder());
        channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.ISO_8859_1));
        HttpRequest req = (HttpRequest) channel.readInbound();
        assertNotNull(req);
        channel.finish();
        return req;
    }
}
