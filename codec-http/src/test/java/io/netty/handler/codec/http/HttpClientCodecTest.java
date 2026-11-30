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
package io.netty.handler.codec.http;

import static org.junit.Assert.*;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedByteChannel;
import io.netty.handler.codec.CodecException;
import io.netty.handler.codec.PrematureChannelClosureException;
import io.netty.util.CharsetUtil;

import org.junit.Test;

public class HttpClientCodecTest {

    private static final String RESPONSE = "HTTP/1.0 200 OK\r\n" + "Date: Fri, 31 Dec 1999 23:59:59 GMT\r\n" + "Content-Type: text/html\r\n" + "Content-Length: 28\r\n" + "\r\n"
            + "<html><body></body></html>\r\n";
    private static final String INCOMPLETE_CHUNKED_RESPONSE = "HTTP/1.1 200 OK\r\n" + "Content-Type: text/plain\r\n" + "Transfer-Encoding: chunked\r\n" + "\r\n"
            +"5\r\n" + "first\r\n" + "6\r\n" + "second\r\n" + "0\r\n";
    private static final String CHUNKED_RESPONSE = INCOMPLETE_CHUNKED_RESPONSE + "\r\n";


    @Test
    public void testFailsNotOnRequestResponse() {
        HttpClientCodec codec = new HttpClientCodec(4096, 8192, 8192, true);
        EmbeddedByteChannel ch = new EmbeddedByteChannel(codec);

        ch.writeOutbound(new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "http://localhost/"));
        ch.writeInbound(Unpooled.copiedBuffer(RESPONSE, CharsetUtil.ISO_8859_1));
        ch.finish();
    }

    @Test
    public void testFailsNotOnRequestResponseChunked() {
        HttpClientCodec codec = new HttpClientCodec(4096, 8192, 8192, true);
        EmbeddedByteChannel ch = new EmbeddedByteChannel(codec);

        ch.writeOutbound(new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "http://localhost/"));
        ch.writeInbound(Unpooled.copiedBuffer(CHUNKED_RESPONSE, CharsetUtil.ISO_8859_1));
        ch.finish();
    }

    @Test
    public void testFailsOnMissingResponse() {
        HttpClientCodec codec = new HttpClientCodec(4096, 8192, 8192, true);
        EmbeddedByteChannel ch = new EmbeddedByteChannel(codec);

        assertTrue(ch.writeOutbound(new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "http://localhost/")));
        assertNotNull(ch.readOutbound());

        try {
            ch.finish();
            fail();
        } catch (CodecException e) {
            assertTrue(e instanceof PrematureChannelClosureException);
        }

    }

    @Test
    public void testFailsOnIncompleteChunkedResponse() {
        HttpClientCodec codec = new HttpClientCodec(4096, 8192, 8192, true);
        EmbeddedByteChannel ch = new EmbeddedByteChannel(codec);

        ch.writeOutbound(new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "http://localhost/"));
        ch.writeInbound(Unpooled.copiedBuffer(INCOMPLETE_CHUNKED_RESPONSE, CharsetUtil.ISO_8859_1));

        try {
            ch.finish();
            fail();
        } catch (CodecException e) {
            assertTrue(e instanceof PrematureChannelClosureException);
        }

    }

    @Test
    public void testInformationalResponseKeepsPairsInSync() {
        String data = "HTTP/1.1 102 Processing\r\n" +
                "Status-URI: Status-URI:http://status.com; 404\r\n" +
                "\r\n" +
                "HTTP/1.1 200 OK\r\n" +
                "Content-Length: 5\r\n" +
                "\r\n"; // No contents; we're responding to a HEAD request.
        String data2 = "HTTP/1.1 200 OK\r\n" +
                "Content-Length: 8\r\n" +
                "\r\n" +
                "12345678";
        EmbeddedByteChannel ch = new EmbeddedByteChannel(new HttpClientCodec());
        assertTrue(ch.writeOutbound(new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.HEAD, "/")));
        assertNotNull(ch.readOutbound());
        assertNull(ch.readOutbound());
        assertTrue(ch.writeInbound(Unpooled.copiedBuffer(data, CharsetUtil.ISO_8859_1)));
        HttpResponse res = (HttpResponse) ch.readInbound();
        assertTrue(res.getDecoderResult().isSuccess());
        assertSame(HttpVersion.HTTP_1_1, res.getProtocolVersion());
        assertEquals(HttpResponseStatus.PROCESSING, res.getStatus());
        assertFalse(res.getContent().readable());

        res = (HttpResponse) ch.readInbound();
        assertTrue(res.getDecoderResult().isSuccess());
        assertSame(HttpVersion.HTTP_1_1, res.getProtocolVersion());
        assertEquals(HttpResponseStatus.OK, res.getStatus());
        // If it had not been a HEAD request, server *would* have sent 5 bytes of contents...
        assertEquals("5", res.getHeader(HttpHeaders.Names.CONTENT_LENGTH));
        // ... but it is a HEAD request, so we get zero bytes.
        assertFalse(res.getContent().readable());
        assertNull(ch.readInbound());

        assertTrue(ch.writeOutbound(new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/")));
        assertNotNull(ch.readOutbound());
        assertNull(ch.readOutbound());
        assertTrue(ch.writeInbound(Unpooled.copiedBuffer(data2, CharsetUtil.ISO_8859_1)));

        res = (HttpResponse) ch.readInbound();
        assertTrue(res.getDecoderResult().isSuccess());
        assertSame(HttpVersion.HTTP_1_1, res.getProtocolVersion());
        assertEquals(HttpResponseStatus.OK, res.getStatus());
        assertEquals("8", res.getHeader(HttpHeaders.Names.CONTENT_LENGTH));
        assertEquals("12345678", res.getContent().toString(CharsetUtil.ISO_8859_1));
        assertNull(ch.readInbound());

        assertFalse(ch.finish());
    }

    @Test
    public void testInformationalFollowedByResponse() {
        EmbeddedByteChannel ch = new EmbeddedByteChannel(new HttpClientCodec());

        assertTrue(ch.writeOutbound(new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/1")));
        assertNotNull(ch.readOutbound());
        assertNull(ch.readOutbound());

        assertTrue(ch.writeOutbound(new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.HEAD, "/2")));
        assertNotNull(ch.readOutbound());
        assertNull(ch.readOutbound());

        String responseStr =
                "HTTP/1.1 103 Early Hints\r\n\r\n" + // Early response to first GET request
                "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello" + // Actual response to first GET request
                "HTTP/1.1 200 OK\r\n\r\n"; // Body-less response to second HEAD request
        assertTrue(ch.writeInbound(Unpooled.copiedBuffer(responseStr, CharsetUtil.US_ASCII)));

        // Response 1: Early hints to first GET request.
        HttpResponse res = (HttpResponse) ch.readInbound();
        assertTrue(res.getDecoderResult().isSuccess());
        assertEquals(103, res.getStatus().getCode());
        assertFalse(res.getContent().readable());

        // Response 2: Actual response, with contents, to first GET request.
        res = (HttpResponse) ch.readInbound();
        assertTrue(res.getDecoderResult().isSuccess());
        assertEquals(HttpResponseStatus.OK, res.getStatus());
        assertEquals("5", res.getHeader(HttpHeaders.Names.CONTENT_LENGTH));
        assertEquals("hello", res.getContent().toString(CharsetUtil.US_ASCII));

        // Response 3: Actual response, with no contents, to second HEAD request.
        res = (HttpResponse) ch.readInbound();
        assertTrue(res.getDecoderResult().isSuccess());
        assertEquals(HttpResponseStatus.OK, res.getStatus());
        assertFalse(res.getContent().readable());
        assertNull(ch.readInbound());

        assertFalse(ch.finish());
    }
}