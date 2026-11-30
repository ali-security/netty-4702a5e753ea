/*
 * Copyright 2020 The Netty Project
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
package io.netty.handler.codec.http;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedByteChannel;
import io.netty.handler.codec.DecoderResult;
import io.netty.handler.codec.TooLongFrameException;
import io.netty.util.CharsetUtil;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Backport of the tests added in netty/netty#10112 that exercise the
 * {@code maxInitialLineLength} budget for leading control characters.
 *
 * <p>Without the fix, an attacker could keep the decoder busy indefinitely by sending an
 * unbounded run of CRLF or whitespace bytes before the initial line because
 * {@link HttpMessageDecoder} skipped control characters without enforcing any limit
 * (see https://github.com/netty/netty/issues/10111).</p>
 */
public class HttpRequestDecoderTest {

    @Test
    public void testTooLargeInitialLineWithWSOnly() {
        testTooLargeInitialLineWithControlCharsOnly("                    ");
    }

    @Test
    public void testTooLargeInitialLineWithCRLFOnly() {
        testTooLargeInitialLineWithControlCharsOnly("\r\n\r\n\r\n\r\n\r\n\r\n\r\n\r\n");
    }

    private static void testTooLargeInitialLineWithControlCharsOnly(String controlChars) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder(15, 1024, 1024));
        // The initial line itself fits in 15 bytes ("GET / HTTP/1.1") but together with the leading
        // control characters it must exceed the limit and be rejected.
        String requestStr = controlChars + "GET / HTTP/1.1\r\n" +
                "Host: localhost1\r\n\r\n";

        channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII));
        HttpRequest request = (HttpRequest) channel.readInbound();
        assertNotNull(request);
        DecoderResult dr = request.getDecoderResult();
        assertFalse(dr.isSuccess());
        assertTrue("expected TooLongFrameException but was: " + dr.cause(),
                dr.cause() instanceof TooLongFrameException);
        assertFalse(channel.finish());
    }

    @Test
    public void testInitialLineWithLeadingControlChars() {
        // A small amount of leading control characters that fits within the default
        // maxInitialLineLength must still parse cleanly: this guards against accidentally
        // rejecting valid (if oddly framed) requests after the DoS fix.
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        String crlf = "\r\n";
        String request = crlf + "GET /some/path HTTP/1.1" + crlf +
                "Host: localhost" + crlf + crlf;
        channel.writeInbound(Unpooled.copiedBuffer(request, CharsetUtil.US_ASCII));
        HttpRequest req = (HttpRequest) channel.readInbound();
        assertNotNull(req);
        assertTrue(req.getDecoderResult().isSuccess());
        assertEquals(HttpMethod.GET, req.getMethod());
        assertEquals("/some/path", req.getUri());
        assertEquals(HttpVersion.HTTP_1_1, req.getProtocolVersion());
        assertFalse(channel.finish());
    }

    @Test
    public void testNonCrlfControlBytesPrecedingRequestLineAreRejected() {
        // RFC 9112 Section 2.2: servers SHOULD ignore at least one empty line (CRLF) before the
        // request-line. Non-CRLF control bytes are not part of this robustness allowance
        // and must not be silently swallowed.
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());

        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(0x00);   // NUL  - not an empty CRLF line
        buf.writeByte(0x01);   // SOH  - not an empty CRLF line
        buf.writeBytes(Unpooled.copiedBuffer(
                "GET / HTTP/1.1\r\nHost: example.com\r\n\r\n", CharsetUtil.US_ASCII));

        channel.writeInbound(buf);
        HttpRequest req = (HttpRequest) channel.readInbound();
        assertNotNull(req);
        assertPrecedingControlCharFailure(req.getDecoderResult());
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void testEveryNonCrlfControlBytePrecedingRequestLineIsRejected() {
        for (int c = 0; c <= 0xFF; c++) {
            if (!Character.isISOControl(c) || c == HttpConstants.CR || c == HttpConstants.LF) {
                continue;
            }
            EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
            ByteBuf buf = Unpooled.buffer();
            buf.writeByte(c);
            buf.writeBytes(Unpooled.copiedBuffer(
                    "GET / HTTP/1.1\r\nHost: example.com\r\n\r\n", CharsetUtil.US_ASCII));

            channel.writeInbound(buf);
            HttpRequest req = (HttpRequest) channel.readInbound();
            assertNotNull("0x" + Integer.toHexString(c), req);
            assertPrecedingControlCharFailure(req.getDecoderResult());
            assertNull(channel.readInbound());
            assertFalse(channel.finish());
        }
    }

    @Test
    public void testNonCrlfControlBytesAfterEmptyLinesPrecedingRequestLineAreRejected() {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        // Empty lines before the request-line are still ignored...
        assertFalse(channel.writeInbound(Unpooled.copiedBuffer("\r\n\r\n", CharsetUtil.US_ASCII)));
        // ... but a control character that follows them must not be.
        channel.writeInbound(Unpooled.copiedBuffer(
                "\tGET / HTTP/1.1\r\nHost: example.com\r\n\r\n", CharsetUtil.US_ASCII));
        HttpRequest req = (HttpRequest) channel.readInbound();
        assertNotNull(req);
        assertPrecedingControlCharFailure(req.getDecoderResult());
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void testNonCrlfControlBytesPrecedingPipelinedRequestLineAreRejected() {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        String requestStr = "GET /first HTTP/1.1\r\n" +
                "Host: example.com\r\n\r\n" +
                (char) 0x0b + "GET /second HTTP/1.1\r\n" +
                "Host: example.com\r\n\r\n";
        channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII));

        HttpRequest first = (HttpRequest) channel.readInbound();
        assertNotNull(first);
        assertTrue(first.getDecoderResult().isSuccess());
        assertEquals("/first", first.getUri());

        HttpRequest second = (HttpRequest) channel.readInbound();
        assertNotNull(second);
        assertPrecedingControlCharFailure(second.getDecoderResult());
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    private static void assertPrecedingControlCharFailure(DecoderResult dr) {
        assertTrue("Non-CRLF control bytes before the request-line must not be silently skipped",
                dr.isFailure());
        assertTrue(String.valueOf(dr.cause()), dr.cause() instanceof IllegalArgumentException);
        assertTrue(dr.cause().getMessage(),
                dr.cause().getMessage().startsWith("Only CR LF octets may precede the initial line"));
    }
}
