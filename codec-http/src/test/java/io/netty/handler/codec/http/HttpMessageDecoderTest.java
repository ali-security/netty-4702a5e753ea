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

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedByteChannel;
import io.netty.handler.codec.DecoderResult;
import io.netty.util.CharsetUtil;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Assert;
import org.junit.Test;

public class HttpMessageDecoderTest {

    @Test
    public void testHeaderWithNoValueAndMissingColon() {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: 0\r\n" +
                "Host:\r\n" +
                "netty.io\r\n\r\n";

        channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII));

        // In Netty 4.0 the decoder catches header-parsing IllegalArgumentExceptions and
        // marks the message via DecoderResult instead of throwing CodecException.
        HttpRequest req = (HttpRequest) channel.readInbound();
        Assert.assertNotNull(req);
        DecoderResult dr = req.getDecoderResult();
        Assert.assertFalse(dr.isSuccess());
        Assert.assertTrue(dr.isPartialFailure());
        Assert.assertTrue(dr.cause() instanceof IllegalArgumentException);
    }

    @Test
    public void testMultipleContentLengthHeaders() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: 1\r\n" +
                "Content-Length: 0\r\n\r\n" +
                "b";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testMultipleContentLengthHeaders2() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: 1\r\n" +
                "Connection: close\r\n" +
                "Content-Length: 0\r\n\r\n" +
                "b";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testMultipleContentLengthHeadersHttp10() {
        String requestStr = "GET /some/path HTTP/1.0\r\n" +
                "Content-Length: 1\r\n" +
                "Content-Length: 0\r\n\r\n" +
                "b";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testMultipleContentLengthHeadersHttp09() {
        String requestStr = "GET /some/path HTTP/0.9\r\n" +
                "Content-Length: 1\r\n" +
                "Content-Length: 0\r\n\r\n" +
                "b";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testRequestLineRejectsFileSeparatorControlCharacters() {
        // 0x1c-0x1f count as whitespace for Character.isWhitespace but are not valid separators.
        for (char c = 0x1c; c <= 0x1f; c ++) {
            Throwable cause = testInvalidHeaders0(
                    "GET" + c + "/ HTTP/1.1\r\nHost: example.com\r\n\r\n");
            Assert.assertTrue(cause.getMessage(), cause.getMessage().startsWith("Invalid separator"));
        }
    }

    @Test
    public void testContentLengthHeaderWithCommaValue() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: 1,1\r\n\r\n" +
                "b";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testContentLengthHeaderWithFoldedValue() {
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: 1\r\n" +
                " 1\r\n\r\n" +
                "b";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testMultipleContentLengthHeadersWithFolding() {
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Connection: close\r\n" +
                "Content-Length: 5\r\n" +
                "Content-Length:\r\n" +
                "\t6\r\n\r\n" +
                "123456";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testContentLengthHeaderAndChunkedHttp11() {
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Connection: close\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        assertContentLengthNotAllowed(new HttpRequestDecoder(), requestStr);
    }

    @Test
    public void testContentLengthHeaderAndChunkedHttp11RFC7230() {
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";

        EmbeddedByteChannel channel = new EmbeddedByteChannel(newRfc7230Decoder(true));
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, request.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        Assert.assertFalse(request.containsHeader(HttpHeaders.Names.CONTENT_LENGTH));
        // The connection must be closed after responding to such a request.
        Assert.assertEquals(HttpHeaders.Values.CLOSE, request.getHeader(HttpHeaders.Names.CONNECTION));
        Assert.assertFalse(HttpHeaders.isKeepAlive(request));
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertTrue(chunk.isLast());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testContentLengthHeaderAndChunkedHttp10() {
        String requestStr = "POST / HTTP/1.0\r\n" +
                "Host: example.com\r\n" +
                "Connection: close\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        assertTransferEncodingNotAllowed(new HttpRequestDecoder(), requestStr);
    }

    @Test
    public void testResponseContentLengthHeaderAndChunkedHttp11() {
        String responseStr = "HTTP/1.1 200 OK\r\n" +
                "Connection: close\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        assertContentLengthNotAllowed(new HttpResponseDecoder(), responseStr);
    }

    @Test
    public void testResponseContentLengthHeaderAndChunkedHttp11RFC7230() {
        String responseStr = "HTTP/1.1 200 OK\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";

        EmbeddedByteChannel channel = new EmbeddedByteChannel(newRfc7230Decoder(false));
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(responseStr, CharsetUtil.US_ASCII)));
        HttpResponse response = (HttpResponse) channel.readInbound();
        Assert.assertTrue(response.getDecoderResult().isSuccess());
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, response.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        Assert.assertFalse(response.containsHeader(HttpHeaders.Names.CONTENT_LENGTH));
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertTrue(chunk.isLast());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testResponseContentLengthHeaderAndChunkedHttp10() {
        String responseStr = "HTTP/1.0 200 OK\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        assertTransferEncodingNotAllowed(new HttpResponseDecoder(), responseStr);
    }

    @Test
    public void testContentLengthHeaderAndChunkedHandledAsError() {
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Connection: close\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";

        Throwable cause = testInvalidHeaders0(new HttpRequestDecoder() {
            @Override
            protected void handleTransferEncodingChunkedWithContentLength(HttpMessage message) {
                throw new IllegalArgumentException(
                        "Both 'Content-Length: " + message.getHeader(HttpHeaders.Names.CONTENT_LENGTH) +
                        "' and 'Transfer-Encoding: chunked' found");
            }
        }, requestStr);
        Assert.assertEquals("Both 'Content-Length: 5' and 'Transfer-Encoding: chunked' found", cause.getMessage());
    }

    @Test
    public void testContentLengthHeaderWithPositiveSign() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: +1\r\n\r\n" +
                "b";
        Throwable cause = testInvalidHeaders0(requestStr);
        Assert.assertEquals("Content-Length value is not a number: +1", cause.getMessage());
    }

    @Test
    public void testContentLengthHeaderWithNegativeSign() {
        // A negative Content-Length must not be treated as "no body", otherwise the bytes that follow
        // would be decoded as a second (smuggled) request.
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: -1\r\n\r\n" +
                "GET /smuggled HTTP/1.1\r\n\r\n";
        Throwable cause = testInvalidHeaders0(requestStr);
        Assert.assertEquals("Content-Length value is not a number: -1", cause.getMessage());
    }

    @Test
    public void testContentLengthHeaderWithNegativeValue() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: -10\r\n\r\n" +
                "GET /smuggled HTTP/1.1\r\n\r\n";
        Throwable cause = testInvalidHeaders0(requestStr);
        Assert.assertEquals("Content-Length value is not a number: -10", cause.getMessage());
    }

    @Test
    public void testContentLengthHeaderWithNonNumericValue() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: abc\r\n\r\n" +
                "b";
        Throwable cause = testInvalidHeaders0(requestStr);
        Assert.assertEquals("Content-Length value is not a number: abc", cause.getMessage());
    }

    @Test
    public void testContentLengthHeaderWithTrailingNonNumericValue() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: 1a\r\n\r\n" +
                "b";
        Throwable cause = testInvalidHeaders0(requestStr);
        Assert.assertEquals("Content-Length value is not a number: 1a", cause.getMessage());
        Assert.assertTrue(cause.getCause() instanceof NumberFormatException);
    }

    @Test
    public void testContentLengthHeaderWithEmptyValue() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length:\r\n\r\n" +
                "b";
        Throwable cause = testInvalidHeaders0(requestStr);
        Assert.assertEquals("Content-Length value is not a number: ", cause.getMessage());
    }

    @Test
    public void testMultipleContentLengthHeadersSameValue() {
        // Duplicate Content-Length headers are rejected even when their values are identical.
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: 0\r\n" +
                "Content-Length: 0\r\n\r\n";
        Throwable cause = testInvalidHeaders0(requestStr);
        Assert.assertEquals("Multiple Content-Length values found: [0, 0]", cause.getMessage());
    }

    @Test
    public void testContentLengthHeaderWithSameValueCommaList() {
        // A comma separated list of identical values is rejected as well.
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Content-Length: 0, 0\r\n\r\n";
        Throwable cause = testInvalidHeaders0(requestStr);
        Assert.assertEquals("Multiple Content-Length values found: [0, 0]", cause.getMessage());
    }

    @Test
    public void testContentLengthHeaderWithNegativeValueAndChunked() {
        // The Content-Length is validated before the Transfer-Encoding: chunked handling kicks in.
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: -1\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        Throwable cause = testInvalidHeaders0(requestStr);
        Assert.assertEquals("Content-Length value is not a number: -1", cause.getMessage());
    }

    @Test
    public void testResponseContentLengthHeaderWithNegativeValue() {
        String responseStr = "HTTP/1.1 200 OK\r\n" +
                "Content-Length: -1\r\n\r\n" +
                "HTTP/1.1 200 OK\r\n\r\n";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpResponseDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(responseStr, CharsetUtil.US_ASCII)));
        HttpResponse response = (HttpResponse) channel.readInbound();
        Assert.assertNotNull(response);
        DecoderResult dr = response.getDecoderResult();
        Assert.assertTrue(dr.isFailure());
        Assert.assertTrue(dr.cause() instanceof IllegalArgumentException);
        Assert.assertEquals("Content-Length value is not a number: -1", dr.cause().getMessage());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testValidContentLengthHeaderIsNormalized() {
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: 01\r\n\r\n" +
                "b";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertEquals("1", request.getHeader(HttpHeaders.Names.CONTENT_LENGTH));
        Assert.assertEquals("b", request.getContent().toString(CharsetUtil.US_ASCII));
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testNormalizeAndGetContentLengthEmpty() {
        Assert.assertEquals(-1L, HttpCodecUtil.normalizeAndGetContentLength(
                Collections.<String>emptyList(), false, false));
    }

    @Test
    public void testNormalizeAndGetContentLengthAllowDuplicates() {
        Assert.assertEquals(42L, HttpCodecUtil.normalizeAndGetContentLength(
                Arrays.asList("42", "42"), false, true));
        Assert.assertEquals(42L, HttpCodecUtil.normalizeAndGetContentLength(
                Arrays.asList("42, 42"), false, true));
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeAndGetContentLengthAllowDuplicatesDifferentValues() {
        HttpCodecUtil.normalizeAndGetContentLength(Arrays.asList("42", "43"), false, true);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeAndGetContentLengthAllowDuplicatesNegativeValues() {
        HttpCodecUtil.normalizeAndGetContentLength(Arrays.asList("-1", "-1"), false, true);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeAndGetContentLengthRejectsDuplicates() {
        HttpCodecUtil.normalizeAndGetContentLength(Arrays.asList("42", "42"), false, false);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeAndGetContentLengthHttp10RejectsMultipleValues() {
        HttpCodecUtil.normalizeAndGetContentLength(Arrays.asList("1", "0"), true, false);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeAndGetContentLengthHttp10RejectsSign() {
        HttpCodecUtil.normalizeAndGetContentLength(Arrays.asList("+1"), true, false);
    }

    // ---------------------------------------------------------------------
    // GHSA-wx5j-54mm-rqqq: header names must be bracketed by OWS only.
    // The decoder used to silently strip every Character.isWhitespace char,
    // which let an attacker smuggle control characters around a header name.
    // The strict OWS check now rejects 0x0c (FF) and 0x1c-0x1f (FS/GS/RS/US)
    // both before the name and between the name and the colon.
    // ---------------------------------------------------------------------

    @Test
    public void testRequestHeaderNameStartsWithControlChar1c() {
        testRequestHeaderNameStartsWithControlChar(0x1c);
    }

    @Test
    public void testRequestHeaderNameStartsWithControlChar1d() {
        testRequestHeaderNameStartsWithControlChar(0x1d);
    }

    @Test
    public void testRequestHeaderNameStartsWithControlChar1e() {
        testRequestHeaderNameStartsWithControlChar(0x1e);
    }

    @Test
    public void testRequestHeaderNameStartsWithControlChar1f() {
        testRequestHeaderNameStartsWithControlChar(0x1f);
    }

    @Test
    public void testRequestHeaderNameStartsWithControlChar0c() {
        testRequestHeaderNameStartsWithControlChar(0x0c);
    }

    private static void testRequestHeaderNameStartsWithControlChar(int controlChar) {
        ByteBuf requestBuffer = Unpooled.buffer();
        requestBuffer.writeBytes(Unpooled.copiedBuffer("GET /some/path HTTP/1.1\r\n" +
                "Host: netty.io\r\n", CharsetUtil.US_ASCII));
        requestBuffer.writeByte(controlChar);
        requestBuffer.writeBytes(Unpooled.copiedBuffer("Transfer-Encoding: chunked\r\n\r\n", CharsetUtil.US_ASCII));
        testInvalidRequestHeaders0(requestBuffer);
    }

    @Test
    public void testRequestHeaderNameEndsWithControlChar1c() {
        testRequestHeaderNameEndsWithControlChar(0x1c);
    }

    @Test
    public void testRequestHeaderNameEndsWithControlChar1d() {
        testRequestHeaderNameEndsWithControlChar(0x1d);
    }

    @Test
    public void testRequestHeaderNameEndsWithControlChar1e() {
        testRequestHeaderNameEndsWithControlChar(0x1e);
    }

    @Test
    public void testRequestHeaderNameEndsWithControlChar1f() {
        testRequestHeaderNameEndsWithControlChar(0x1f);
    }

    @Test
    public void testRequestHeaderNameEndsWithControlChar0c() {
        testRequestHeaderNameEndsWithControlChar(0x0c);
    }

    private static void testRequestHeaderNameEndsWithControlChar(int controlChar) {
        ByteBuf requestBuffer = Unpooled.buffer();
        requestBuffer.writeBytes(Unpooled.copiedBuffer("GET /some/path HTTP/1.1\r\n" +
                "Host: netty.io\r\n", CharsetUtil.US_ASCII));
        requestBuffer.writeBytes(Unpooled.copiedBuffer("Transfer-Encoding", CharsetUtil.US_ASCII));
        requestBuffer.writeByte(controlChar);
        requestBuffer.writeBytes(Unpooled.copiedBuffer(": chunked\r\n\r\n", CharsetUtil.US_ASCII));
        testInvalidRequestHeaders0(requestBuffer);
    }

    @Test
    public void testRequestHeaderValueStartsWithControlChar() {
        for (int controlChar : new int[] { 0x0c, 0x1c, 0x1d, 0x1e, 0x1f }) {
            ByteBuf requestBuffer = Unpooled.buffer();
            requestBuffer.writeBytes(Unpooled.copiedBuffer("GET /some/path HTTP/1.1\r\n" +
                    "Host: netty.io\r\n", CharsetUtil.US_ASCII));
            requestBuffer.writeBytes(Unpooled.copiedBuffer("Transfer-Encoding:", CharsetUtil.US_ASCII));
            requestBuffer.writeByte(controlChar);
            requestBuffer.writeBytes(Unpooled.copiedBuffer("chunked\r\n\r\n", CharsetUtil.US_ASCII));
            testInvalidRequestHeaders0(requestBuffer);
        }
    }

    @Test
    public void testRequestHeaderWithOWSAroundValue() {
        // SP / HTAB (OWS) around the header value must still be accepted. OWS between the
        // header name and the colon is rejected for requests (RFC 7230 section 3.2.4).
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Host:\t netty.io \t\r\n" +
                "Content-Length: 1\r\n\r\n" +
                "b";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertEquals("netty.io", request.getHeader(HttpHeaders.Names.HOST));
        Assert.assertEquals("b", request.getContent().toString(CharsetUtil.US_ASCII));
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testResponseHeaderWithOWSAroundNameAndValue() {
        // SP / HTAB (OWS) around the header name and value is skipped for responses.
        String responseStr = "HTTP/1.1 200 OK\r\n" +
                "Host \t:\t netty.io\r\n" +
                "Content-Length: 1\r\n\r\n" +
                "b";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpResponseDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(responseStr, CharsetUtil.US_ASCII)));
        HttpResponse response = (HttpResponse) channel.readInbound();
        Assert.assertTrue(response.getDecoderResult().isSuccess());
        Assert.assertEquals("netty.io", response.getHeader(HttpHeaders.Names.HOST));
        Assert.assertEquals("b", response.getContent().toString(CharsetUtil.US_ASCII));
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testValidateHeaderNameRejectsControlChars() {
        for (char controlChar : new char[] { 0x1c, 0x1d, 0x1e, 0x1f }) {
            try {
                HttpCodecUtil.validateHeaderName("Transfer-Encoding" + controlChar);
                Assert.fail("Header name containing 0x" + Integer.toHexString(controlChar) + " must be rejected");
            } catch (IllegalArgumentException expected) {
                // expected
            }
        }
    }

    @Test
    public void testResponseHeaderNameStartsWithControlChar1c() {
        testResponseHeaderNameStartsWithControlChar(0x1c);
    }

    @Test
    public void testResponseHeaderNameStartsWithControlChar1d() {
        testResponseHeaderNameStartsWithControlChar(0x1d);
    }

    @Test
    public void testResponseHeaderNameStartsWithControlChar1e() {
        testResponseHeaderNameStartsWithControlChar(0x1e);
    }

    @Test
    public void testResponseHeaderNameStartsWithControlChar1f() {
        testResponseHeaderNameStartsWithControlChar(0x1f);
    }

    @Test
    public void testResponseHeaderNameStartsWithControlChar0c() {
        testResponseHeaderNameStartsWithControlChar(0x0c);
    }

    private static void testResponseHeaderNameStartsWithControlChar(int controlChar) {
        ByteBuf responseBuffer = Unpooled.buffer();
        responseBuffer.writeBytes(Unpooled.copiedBuffer("HTTP/1.1 200 OK\r\n" +
                "Host: netty.io\r\n", CharsetUtil.US_ASCII));
        responseBuffer.writeByte(controlChar);
        responseBuffer.writeBytes(Unpooled.copiedBuffer("Transfer-Encoding: chunked\r\n\r\n", CharsetUtil.US_ASCII));
        testInvalidResponseHeaders0(responseBuffer);
    }

    @Test
    public void testResponseHeaderNameEndsWithControlChar1c() {
        testResponseHeaderNameEndsWithControlChar(0x1c);
    }

    @Test
    public void testResponseHeaderNameEndsWithControlChar1d() {
        testResponseHeaderNameEndsWithControlChar(0x1d);
    }

    @Test
    public void testResponseHeaderNameEndsWithControlChar1e() {
        testResponseHeaderNameEndsWithControlChar(0x1e);
    }

    @Test
    public void testResponseHeaderNameEndsWithControlChar1f() {
        testResponseHeaderNameEndsWithControlChar(0x1f);
    }

    @Test
    public void testResponseHeaderNameEndsWithControlChar0c() {
        testResponseHeaderNameEndsWithControlChar(0x0c);
    }

    private static void testResponseHeaderNameEndsWithControlChar(int controlChar) {
        ByteBuf responseBuffer = Unpooled.buffer();
        responseBuffer.writeBytes(Unpooled.copiedBuffer("HTTP/1.1 200 OK\r\n" +
                "Host: netty.io\r\n", CharsetUtil.US_ASCII));
        responseBuffer.writeBytes(Unpooled.copiedBuffer("Transfer-Encoding", CharsetUtil.US_ASCII));
        responseBuffer.writeByte(controlChar);
        responseBuffer.writeBytes(Unpooled.copiedBuffer(": chunked\r\n\r\n", CharsetUtil.US_ASCII));
        testInvalidResponseHeaders0(responseBuffer);
    }

    @Test
    public void testWhitespace() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Transfer-Encoding : chunked\r\n" +
                "Host: netty.io\r\n\r\n";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testWhitespaceTab() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Transfer-Encoding\t: chunked\r\n" +
                "Host: netty.io\r\n\r\n";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testWhitespaceWithContentLength() {
        // A front-end that ignores "Transfer-Encoding : chunked" frames this request by its
        // Content-Length; the decoder must reject it rather than switch to chunked decoding.
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: netty.io\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding : chunked\r\n\r\n" +
                "0\r\n\r\n";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testResponseWhitespace() {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpResponseDecoder());
        String responseStr = "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding : chunked\r\n" +
                "Host: netty.io\r\n\r\n" +
                "0\r\n\r\n";

        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(responseStr, CharsetUtil.US_ASCII)));
        HttpResponse response = (HttpResponse) channel.readInbound();
        Assert.assertFalse(response.getDecoderResult().isFailure());
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, response.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        Assert.assertEquals("netty.io", response.getHeader(HttpHeaders.Names.HOST));
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertTrue(chunk.isLast());
        Assert.assertFalse(channel.finish());
    }

    private static Throwable testInvalidHeaders0(String requestStr) {
        return testInvalidHeaders0(new HttpRequestDecoder(), requestStr);
    }

    private static Throwable testInvalidHeaders0(HttpRequestDecoder decoder, String requestStr) {
        return testInvalidRequestHeaders0(decoder, Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII));
    }

    private static Throwable testInvalidRequestHeaders0(ByteBuf requestBuffer) {
        return testInvalidRequestHeaders0(new HttpRequestDecoder(), requestBuffer);
    }

    private static Throwable testInvalidRequestHeaders0(HttpRequestDecoder decoder, ByteBuf requestBuffer) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(requestBuffer));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertNotNull(request);
        DecoderResult dr = request.getDecoderResult();
        Assert.assertFalse(dr.isSuccess());
        Assert.assertTrue(dr.cause() instanceof IllegalArgumentException);
        Assert.assertFalse(channel.finish());
        return dr.cause();
    }

    private static Throwable testInvalidResponseHeaders0(ByteBuf responseBuffer) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpResponseDecoder());
        Assert.assertTrue(channel.writeInbound(responseBuffer));
        HttpResponse response = (HttpResponse) channel.readInbound();
        Assert.assertNotNull(response);
        DecoderResult dr = response.getDecoderResult();
        Assert.assertFalse(dr.isSuccess());
        Assert.assertTrue(dr.cause() instanceof IllegalArgumentException);
        Assert.assertFalse(channel.finish());
        return dr.cause();
    }

    // ---------------------------------------------------------------------
    // CVE-2025-58056: chunk-size lines and chunk delimiters must be terminated
    // by CR LF, and (unless strict line parsing is turned off) so must the
    // start-, header field- and trailer field-lines.
    // See https://w4ke.info/2025/06/18/funky-chunks.html
    // ---------------------------------------------------------------------

    private static final String STRICT_LINE_PARSING_PROPERTY =
            "io.netty.handler.codec.http.defaultStrictLineParsing";
    private static final String INVALID_LINE_SEPARATOR =
            "HTTP start- and header field-lines must be terminated by a CR LF octet pair";
    private static final String INVALID_CHUNK_EXTENSION =
            "HTTP chunk header lines must be terminated by a CR LF octet pair";
    private static final String INVALID_CHUNK_TERMINATION =
            "Chunk data sections must be terminated by a CR LF octet pair";

    private static final String CHUNKED_REQUEST_HEAD = "GET /one HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n\r\n";
    private static final String CHUNKED_RESPONSE_HEAD = "HTTP/1.1 200 OK\r\n" +
            "Transfer-Encoding: chunked\r\n\r\n";

    private static final int CONTENT_LENGTH = 8;
    private static final String CONTENT_CRLF_DELIMITERS = createContent("\r\n", "\r\n");
    private static final String CONTENT_LF_DELIMITERS = createContent("\n", "\n");
    private static final String CONTENT_MIXED_DELIMITERS = createContent("\r\n", "\n");

    private static String createContent(String lineDelimiter, String lineDelimiter2) {
        return "GET /some/path?foo=bar&wibble=eek HTTP/1.1" + "\r\n" +
                "Upgrade: WebSocket" + lineDelimiter2 +
                "Connection: Upgrade" + lineDelimiter +
                "Host: localhost" + lineDelimiter2 +
                "Origin: http://localhost:8080" + lineDelimiter +
                "Sec-WebSocket-Key1: 10  28 8V7 8 48     0" + lineDelimiter2 +
                "Sec-WebSocket-Key2: 8 Xt754O3Q3QW 0   _60" + lineDelimiter +
                "Content-Length: " + CONTENT_LENGTH + lineDelimiter2 +
                "\r\n" +
                "12345678";
    }

    @Test
    public void testDecodeWholeRequestAtOnceCRLFDelimiters() {
        testDecodeWholeRequestAtOnce(CONTENT_CRLF_DELIMITERS, true, false);
    }

    @Test
    public void testDecodeWholeRequestAtOnceLFDelimiters() {
        testDecodeWholeRequestAtOnce(CONTENT_LF_DELIMITERS, false, false);
    }

    @Test
    public void testDecodeWholeRequestAtOnceMixedDelimiters() {
        testDecodeWholeRequestAtOnce(CONTENT_MIXED_DELIMITERS, false, false);
    }

    @Test
    public void testDecodeWholeRequestAtOnceFailsWithLFDelimiters() {
        testDecodeWholeRequestAtOnce(CONTENT_LF_DELIMITERS, true, true);
    }

    @Test
    public void testDecodeWholeRequestAtOnceFailsWithMixedDelimiters() {
        testDecodeWholeRequestAtOnce(CONTENT_MIXED_DELIMITERS, true, true);
    }

    private static void testDecodeWholeRequestAtOnce(
            String content, boolean strictLineParsing, boolean expectFailure) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(newRequestDecoder(strictLineParsing));
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(content, CharsetUtil.US_ASCII)));
        HttpRequest req = (HttpRequest) channel.readInbound();
        Assert.assertNotNull(req);
        if (expectFailure) {
            assertLineSeparatorFailure(req.getDecoderResult());
        } else {
            Assert.assertTrue(req.getDecoderResult().isSuccess());
            checkHeaders(req);
            Assert.assertEquals("12345678", req.getContent().toString(CharsetUtil.US_ASCII));
        }
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testDecodeWholeRequestInMultipleStepsCRLFDelimiters() {
        testDecodeWholeRequestInMultipleSteps(CONTENT_CRLF_DELIMITERS, true, false);
    }

    @Test
    public void testDecodeWholeRequestInMultipleStepsLFDelimiters() {
        testDecodeWholeRequestInMultipleSteps(CONTENT_LF_DELIMITERS, false, false);
    }

    @Test
    public void testDecodeWholeRequestInMultipleStepsMixedDelimiters() {
        testDecodeWholeRequestInMultipleSteps(CONTENT_MIXED_DELIMITERS, false, false);
    }

    @Test
    public void testDecodeWholeRequestInMultipleStepsFailsWithLFDelimiters() {
        testDecodeWholeRequestInMultipleSteps(CONTENT_LF_DELIMITERS, true, true);
    }

    @Test
    public void testDecodeWholeRequestInMultipleStepsFailsWithMixedDelimiters() {
        testDecodeWholeRequestInMultipleSteps(CONTENT_MIXED_DELIMITERS, true, true);
    }

    private static void testDecodeWholeRequestInMultipleSteps(
            String content, boolean strictLineParsing, boolean expectFailure) {
        for (int i = 1; i < content.length(); i++) {
            testDecodeWholeRequestInMultipleSteps(content, i, strictLineParsing, expectFailure);
        }
    }

    private static void testDecodeWholeRequestInMultipleSteps(
            String content, int fragmentSize, boolean strictLineParsing, boolean expectFailure) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(newRequestDecoder(strictLineParsing));
        int headerLength = content.length() - CONTENT_LENGTH;

        // split up the header
        for (int a = 0; a < headerLength;) {
            int amount = fragmentSize;
            if (a + amount > headerLength) {
                amount = headerLength - a;
            }
            channel.writeInbound(Unpooled.copiedBuffer(content.substring(a, a + amount), CharsetUtil.US_ASCII));
            a += amount;
        }
        channel.writeInbound(Unpooled.copiedBuffer(content.substring(headerLength), CharsetUtil.US_ASCII));

        HttpRequest req = (HttpRequest) channel.readInbound();
        Assert.assertNotNull(req);
        if (expectFailure) {
            assertLineSeparatorFailure(req.getDecoderResult());
        } else {
            Assert.assertTrue(req.getDecoderResult().isSuccess());
            checkHeaders(req);
            Assert.assertEquals("12345678", req.getContent().toString(CharsetUtil.US_ASCII));
        }
        // No more messages will be produced.
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    private static void checkHeaders(HttpMessage message) {
        Assert.assertEquals(7, message.getHeaderNames().size());
        Assert.assertEquals("WebSocket", message.getHeader("Upgrade"));
        Assert.assertEquals("Upgrade", message.getHeader("Connection"));
        Assert.assertEquals("localhost", message.getHeader("Host"));
        Assert.assertEquals("http://localhost:8080", message.getHeader("Origin"));
        Assert.assertEquals("10  28 8V7 8 48     0", message.getHeader("Sec-WebSocket-Key1"));
        Assert.assertEquals("8 Xt754O3Q3QW 0   _60", message.getHeader("Sec-WebSocket-Key2"));
        Assert.assertEquals(String.valueOf(CONTENT_LENGTH), message.getHeader("Content-Length"));
    }

    @Test
    public void mustRejectImproperlyTerminatedChunkExtensionsRequest() {
        // Chunk size followed by illegal single newline (not preceded by carriage return). A front-end that treats
        // the LF as part of the chunk extension sees "xx\r\n45\r\n0\r\n\r\nGET /two ..." as a 0x45 byte chunk.
        assertChunkHeaderRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "2;\n" +
                "xx\r\n" +
                "45\r\n" +
                "0\r\n\r\n" +
                "GET /two HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n");
    }

    @Test
    public void mustRejectImproperlyTerminatedChunkExtensionsResponse() {
        assertChunkHeaderRejected(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "2;\n" +
                "xx\r\n" +
                "1D\r\n" +
                "0\r\n\r\n" +
                "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n");
    }

    @Test
    public void mustRejectImproperlyTerminatedChunkExtensionsWithoutStrictLineParsing() {
        // Turning strict line parsing off only relaxes the start- and header field-lines, never the chunk lines.
        assertChunkHeaderRejected(newRequestDecoder(false), CHUNKED_REQUEST_HEAD +
                "2;\n" +
                "xx\r\n" +
                "45\r\n" +
                "0\r\n\r\n" +
                "GET /two HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n");
    }

    @Test
    public void mustRejectChunkSizeTerminatedByLoneLineFeed() {
        assertChunkHeaderRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "2\n" +
                "xx\r\n" +
                "0\r\n\r\n");
    }

    @Test
    public void mustRejectChunkSizeLineWithBareCarriageReturn() {
        assertChunkHeaderRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "2;\rx\r\n" +
                "xx\r\n" +
                "0\r\n\r\n");
    }

    @Test
    public void mustRejectImproperlyTerminatedChunkBodiesRequest() {
        // Chunk body contains extra (XX) bytes, and no CRLF terminator.
        assertChunkDelimiterRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "5\r\n" +
                "AAAAAXX" +
                "45\r\n" +
                "0\r\n" +
                "GET /two HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n", "AAAAA");
    }

    @Test
    public void mustRejectImproperlyTerminatedChunkBodiesResponse() {
        // Chunk body contains extra (XX) bytes, and no CRLF terminator.
        assertChunkDelimiterRejected(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "5\r\n" +
                "AAAAXX" +
                "1D\r\n" +
                "0\r\n" +
                "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n", "AAAAX");
    }

    @Test
    public void mustRejectChunkBodiesTerminatedByLoneLineFeed() {
        assertChunkDelimiterRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "5\r\n" +
                "AAAAA\n" +
                "0\r\n\r\n", "AAAAA");
    }

    @Test
    public void testChunkDelimiterSplitAcrossBuffers() {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(CHUNKED_REQUEST_HEAD +
                "1\r\n" +
                "a", CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertTrue(chunk.getDecoderResult().isSuccess());
        Assert.assertEquals("a", chunk.getContent().toString(CharsetUtil.US_ASCII));
        for (String part : new String[] { "\r", "\n", "0\r", "\n\r" }) {
            channel.writeInbound(Unpooled.copiedBuffer(part, CharsetUtil.US_ASCII));
            Assert.assertNull(channel.readInbound());
        }
        channel.writeInbound(Unpooled.copiedBuffer("\n", CharsetUtil.US_ASCII));
        chunk = (HttpChunk) channel.readInbound();
        Assert.assertTrue(chunk.getDecoderResult().isSuccess());
        Assert.assertTrue(chunk.isLast());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void mustRejectLoneLineFeedInInitialLineRequest() {
        assertLineSeparatorRejected(new HttpRequestDecoder(), "GET /some/path HTTP/1.1\n" +
                "Host: localhost\r\n\r\n");
    }

    @Test
    public void mustRejectBareCarriageReturnInInitialLineRequest() {
        assertLineSeparatorRejected(new HttpRequestDecoder(), "GET /some/path\rX HTTP/1.1\r\n" +
                "Host: localhost\r\n\r\n");
    }

    @Test
    public void mustRejectLoneLineFeedInInitialLineResponse() {
        assertLineSeparatorRejected(new HttpResponseDecoder(), "HTTP/1.1 200 OK\n" +
                "Content-Length: 0\r\n\r\n");
    }

    @Test
    public void mustRejectLoneLineFeedInHeadersRequest() {
        // A front-end that does not treat the lone LF as a line terminator sees a single "X-Foo" header and
        // no Transfer-Encoding, so the chunked body below would otherwise be smuggled as a second request.
        assertLineSeparatorRejected(new HttpRequestDecoder(), "POST / HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "X-Foo: bar\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n" +
                "GET /smuggled HTTP/1.1\r\n" +
                "Host: localhost\r\n\r\n");
    }

    @Test
    public void mustRejectBareCarriageReturnInHeadersRequest() {
        assertLineSeparatorRejected(new HttpRequestDecoder(), "POST / HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunk\red\r\n\r\n" +
                "0\r\n\r\n");
    }

    @Test
    public void mustRejectLoneLineFeedInHeadersResponse() {
        assertLineSeparatorRejected(new HttpResponseDecoder(), "HTTP/1.1 200 OK\r\n" +
                "X-Foo: bar\n" +
                "Content-Length: 0\r\n\r\n");
    }

    @Test
    public void mustRejectLoneLineFeedTerminatingHeadersRequest() {
        assertLineSeparatorRejected(new HttpRequestDecoder(), "GET /some/path HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "\n");
    }

    @Test
    public void mustRejectLoneLineFeedInTrailersRequest() {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(CHUNKED_REQUEST_HEAD +
                "1\r\n" +
                "a\r\n" +
                "0\r\n" +
                "X-Trailer: foo\n" +
                "\r\n", CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertTrue(chunk.getDecoderResult().isSuccess());
        Assert.assertEquals("a", chunk.getContent().toString(CharsetUtil.US_ASCII));
        chunk = (HttpChunk) channel.readInbound();
        assertLineSeparatorFailure(chunk.getDecoderResult());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testLoneLineFeedAcceptedWithoutStrictLineParsing() {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(newRequestDecoder(false));
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer("GET /some/path HTTP/1.1\n" +
                "Host: localhost\n" +
                "Transfer-Encoding: chunked\n\n" +
                "1\r\n" +
                "a\r\n" +
                "0\r\n" +
                "X-Trailer: foo\n" +
                "\n", CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertEquals("/some/path", request.getUri());
        Assert.assertEquals("localhost", request.getHeader(HttpHeaders.Names.HOST));
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertTrue(chunk.getDecoderResult().isSuccess());
        Assert.assertEquals("a", chunk.getContent().toString(CharsetUtil.US_ASCII));
        HttpChunkTrailer trailer = (HttpChunkTrailer) channel.readInbound();
        Assert.assertTrue(trailer.getDecoderResult().isSuccess());
        Assert.assertEquals("foo", trailer.getHeader("X-Trailer"));
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    // ---------------------------------------------------------------------
    // CVE-2026-50020: only CR LF octets may precede the initial line (unless
    // strict line parsing is turned off). See RFC 9112 Section 2.2.
    // ---------------------------------------------------------------------

    @Test
    public void testNonCrlfControlBytesPrecedingStatusLineAreRejected() {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpResponseDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer("\r\n\u000b" +
                "HTTP/1.1 200 OK\r\n" +
                "Content-Length: 0\r\n\r\n", CharsetUtil.US_ASCII)));
        HttpResponse response = (HttpResponse) channel.readInbound();
        Assert.assertNotNull(response);
        DecoderResult dr = response.getDecoderResult();
        Assert.assertTrue(dr.isFailure());
        Assert.assertTrue(String.valueOf(dr.cause()), dr.cause() instanceof IllegalArgumentException);
        Assert.assertEquals("Only CR LF octets may precede the initial line, but received 0xb",
                dr.cause().getMessage());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testNonCrlfControlBytesPrecedingRequestLineAcceptedWithoutStrictLineParsing() {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(newRequestDecoder(false));
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer("\u0000\u0001\r\n\t " +
                "GET /some/path HTTP/1.1\r\n" +
                "Host: localhost\r\n\r\n", CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertEquals("/some/path", request.getUri());
        Assert.assertEquals("localhost", request.getHeader(HttpHeaders.Names.HOST));
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testLeadingSpacePrecedingRequestLineStillAccepted() {
        // A space is not an ISO control character: it is left for the initial line parser, as before.
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer("\r\n " +
                "GET /some/path HTTP/1.1\r\n" +
                "Host: localhost\r\n\r\n", CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertEquals(HttpMethod.GET, request.getMethod());
        Assert.assertEquals("/some/path", request.getUri());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    private static HttpRequestDecoder newRequestDecoder(boolean strictLineParsing) {
        String old = System.setProperty(STRICT_LINE_PARSING_PROPERTY, String.valueOf(strictLineParsing));
        try {
            return new HttpRequestDecoder();
        } finally {
            if (old == null) {
                System.clearProperty(STRICT_LINE_PARSING_PROPERTY);
            } else {
                System.setProperty(STRICT_LINE_PARSING_PROPERTY, old);
            }
        }
    }

    private static void assertLineSeparatorFailure(DecoderResult dr) {
        Assert.assertTrue(dr.isFailure());
        Assert.assertTrue(dr.cause() instanceof IllegalArgumentException);
        Assert.assertEquals(INVALID_LINE_SEPARATOR, dr.cause().getMessage());
    }

    private static void assertLineSeparatorRejected(HttpMessageDecoder decoder, String messageStr) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(messageStr, CharsetUtil.US_ASCII)));
        HttpMessage message = (HttpMessage) channel.readInbound();
        Assert.assertNotNull(message);
        assertLineSeparatorFailure(message.getDecoderResult());
        // Nothing that follows the malformed line is decoded.
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    private static void assertChunkHeaderRejected(HttpMessageDecoder decoder, String messageStr) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(messageStr, CharsetUtil.US_ASCII)));
        HttpMessage message = (HttpMessage) channel.readInbound();
        // We parse the headers just fine.
        Assert.assertTrue(message.getDecoderResult().isSuccess());
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, message.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        // But parsing the chunk must fail.
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        DecoderResult dr = chunk.getDecoderResult();
        Assert.assertTrue(dr.isFailure());
        Assert.assertTrue(dr.cause() instanceof IllegalArgumentException);
        Assert.assertEquals(INVALID_CHUNK_EXTENSION, dr.cause().getMessage());
        // And nothing is smuggled through.
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    private static void assertChunkDelimiterRejected(
            HttpMessageDecoder decoder, String messageStr, String expectedContent) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(messageStr, CharsetUtil.US_ASCII)));
        HttpMessage message = (HttpMessage) channel.readInbound();
        // We parse the headers just fine.
        Assert.assertTrue(message.getDecoderResult().isSuccess());
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, message.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        // We parse the content promised by the chunk length.
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertTrue(chunk.getDecoderResult().isSuccess());
        Assert.assertEquals(expectedContent, chunk.getContent().toString(CharsetUtil.US_ASCII));
        // But then parsing the chunk delimiter must fail.
        chunk = (HttpChunk) channel.readInbound();
        DecoderResult dr = chunk.getDecoderResult();
        Assert.assertTrue(dr.isFailure());
        Assert.assertTrue(dr.cause() instanceof IllegalArgumentException);
        Assert.assertEquals(INVALID_CHUNK_TERMINATION, dr.cause().getMessage());
        // And nothing is smuggled through.
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    // ---------------------------------------------------------------------
    // CVE-2026-33870 (GHSA-pwqr-wmgm-9rr8): chunk extensions must follow the
    // grammar of RFC 9112 section 7.1, so that line breaks (or other control
    // characters) hidden in a chunk extension, e.g. inside a quoted-string,
    // cannot be used to smuggle a request past a front-end proxy.
    // See https://w4ke.info/2025/10/29/funky-chunks-2.html
    // ---------------------------------------------------------------------

    @Test
    public void mustParseChunkExtensionsWithQuotedStringsRequest() {
        assertChunkLineAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;a=\" ;\t\"\r\n" + // chunk extension quote end
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustParseChunkExtensionsWithQuotedStringsResponse() {
        assertChunkLineAccepted(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;a=\" ;\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithLineBreaksInQuotedStringsRequest() {
        // A front-end that parses the quoted-string through to its closing quote sees a single request whose
        // body is "Y", while a lenient decoder would see a body of "X" followed by a smuggled "GET /two".
        assertChunkLineRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;a=\"\r\n" + // chunk extension quote start
                "X\r\n" +
                "0\r\n\r\n" +
                "GET /two HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "\"\r\n" + // chunk extension quote end
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithLineBreaksInQuotedStringsResponse() {
        assertChunkLineRejected(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;a=\"\r\n" + // chunk extension quote start
                "X\r\n" +
                "0\r\n\r\n" +
                "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "\"\r\n" + // chunk extension quote end
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithLineBreaksInQuotedStringsAdvisoryPoc() {
        // The proof of concept of GHSA-pwqr-wmgm-9rr8: the "GET /smuggled" request is hidden inside what an
        // RFC compliant parser sees as the value of the chunk extension.
        assertChunkLineRejected(new HttpRequestDecoder(), "POST / HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1;a=\"\r\n" +
                "X\r\n" +
                "0\r\n\r\n" +
                "GET /smuggled HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Content-Length: 11\r\n\r\n" +
                "\"\r\n" +
                "Y\r\n" +
                "0\r\n\r\n");
    }

    @Test
    public void mustParseChunkExtensionsWithQuotedStringsAndEscapesRequest() {
        assertChunkLineAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;a=\" \\\";\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustParseChunkExtensionsWithQuotedStringsAndEscapesResponse() {
        assertChunkLineAccepted(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;a=\" \\\";\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustParseMultipleChunkExtensionsWithTokenValuesRequest() {
        // ';' must end a token value and start a new extension, not be treated as a token character.
        assertChunkLineAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;name1=val1;name2=val2\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustParseMultipleChunkExtensionsWithTokenValuesResponse() {
        assertChunkLineAccepted(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;name1=val1;name2=val2\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithEscapedLineBreakInQuotedStringsRequest() {
        assertChunkLineRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;a=\" \\\n;\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithEscapedLineBreakInQuotedStringsResponse() {
        assertChunkLineRejected(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;a=\" \\\n;\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithEscapedCarriageReturnInQuotedStringsRequest() {
        assertChunkLineRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;a=\" \\\r;\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithEscapedCarriageReturnInQuotedStringsResponse() {
        assertChunkLineRejected(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;a=\" \\\r;\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithLineBreaksInQuotedStringsSplitAcrossBuffersRequest() {
        // The chunk line arrives one octet at a time, so it is re-read on every decode attempt and must still
        // be rejected once the CR LF pair inside the open quoted-string arrives.
        assertChunkLineRejectedByteByByte(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;a=\"\r\n" +
                "X\r\n" +
                "0\r\n\r\n" +
                "GET /two HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithEscapedCarriageReturnSplitAcrossBuffersResponse() {
        assertChunkLineRejectedByteByByte(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;a=\" \\\r;\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectControlCharacterInChunkExtensionsRequest() {
        assertChunkLineRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;\0a\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectControlCharacterInChunkExtensionsResponse() {
        assertChunkLineRejected(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;\0a\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectControlCharacterInQuotedChunkExtensionValue() {
        assertChunkLineRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;a=\"\0\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithoutValueRequest() {
        assertChunkLineRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;a=\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectChunkExtensionsWithoutValueResponse() {
        assertChunkLineRejected(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;a=\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustRejectUnterminatedQuotedStringInLastChunkExtensions() {
        assertChunkLineRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "0;a=\"\\\r\n" +
                "\r\n");
    }

    @Test
    public void mustParseChunkExtensionsWithObsTextInQuotedStringsRequest() {
        assertChunkLineAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;a=\"é\\ÿ\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustParseChunkExtensionsWithObsTextInQuotedStringsResponse() {
        assertChunkLineAccepted(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;a=\"é\\ÿ\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustParseChunkExtensionsWithoutValueRequest() {
        assertChunkLineAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1 ;ext;\r\n" +
                "Y\r\n" +
                "0;last\r\n" +
                "\r\n");
    }

    @Test
    public void mustParseChunkExtensionsWithoutValueResponse() {
        assertChunkLineAccepted(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1 ;ext;\r\n" +
                "Y\r\n" +
                "0;last\r\n" +
                "\r\n");
    }

    @Test
    public void mustParseChunkExtensionsWithQuotedStringsSplitAcrossBuffersRequest() {
        assertChunkLineAcceptedByteByByte(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1;a=\" \\\";\t\";b=c\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void mustParseChunkExtensionsWithQuotedStringsSplitAcrossBuffersResponse() {
        assertChunkLineAcceptedByteByByte(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1;a=\" \\\";\t\";b=c\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    @Test
    public void lineLengthRestrictionMustNotApplyToChunkContentsRequest() {
        lineLengthRestrictionMustNotApplyToChunkContents(new HttpRequestDecoder(), "POST /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n");
    }

    @Test
    public void lineLengthRestrictionMustNotApplyToChunkContentsResponse() {
        lineLengthRestrictionMustNotApplyToChunkContents(new HttpResponseDecoder(), "HTTP/1.1 200 OK\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n");
    }

    @Test
    public void mustRejectChunkSizeWithNonHexadecimalCharactersRequest() {
        assertChunkLineRejected(new HttpRequestDecoder(), "POST /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "\r\n" +
                "test\r\n\r\n" +
                "\r\n", NumberFormatException.class);
    }

    @Test
    public void mustRejectChunkSizeWithNonHexadecimalCharactersResponse() {
        assertChunkLineRejected(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "test\r\n\r\n" +
                "\r\n", NumberFormatException.class);
    }

    @Test
    public void mustRejectChunkSizeWithNonHexadecimalCharactersBeforeChunkExtensionsRequest() {
        assertChunkLineRejected(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1\0;a=b\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n", NumberFormatException.class);
    }

    @Test
    public void mustRejectChunkSizeWithNonHexadecimalCharactersBeforeChunkExtensionsResponse() {
        assertChunkLineRejected(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD +
                "1\0;a=b\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n", NumberFormatException.class);
    }

    private static void lineLengthRestrictionMustNotApplyToChunkContents(HttpMessageDecoder decoder, String head) {
        char[] chars = new char[10000];
        Arrays.fill(chars, 'a');
        String content = new String(chars);
        String messageStr = head +
                Integer.toHexString(chars.length) + "\r\n" +
                content + "\r\n" +
                "0\r\n\r\n";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(messageStr, CharsetUtil.US_ASCII)));
        HttpMessage message = (HttpMessage) channel.readInbound();
        Assert.assertTrue(message.getDecoderResult().isSuccess()); // We parse the headers just fine.
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, message.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        int contentLength = 0;
        for (;;) {
            HttpChunk chunk = (HttpChunk) channel.readInbound();
            Assert.assertNotNull(chunk);
            DecoderResult dr = chunk.getDecoderResult();
            if (dr.cause() != null) {
                throw new AssertionError(dr.cause());
            }
            Assert.assertTrue(dr.isSuccess()); // And we parse the chunk.
            if (chunk.isLast()) {
                break;
            }
            contentLength += chunk.getContent().readableBytes();
        }
        Assert.assertEquals(chars.length, contentLength);
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish()); // And there are no other chunks parsed.
    }

    private static void assertChunkLineAccepted(HttpMessageDecoder decoder, String messageStr) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(messageStr, CharsetUtil.ISO_8859_1)));
        assertChunkLineAccepted(channel);
    }

    private static void assertChunkLineAcceptedByteByByte(HttpMessageDecoder decoder, String messageStr) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        writeInboundByteByByte(channel, messageStr);
        assertChunkLineAccepted(channel);
    }

    private static void writeInboundByteByByte(EmbeddedByteChannel channel, String messageStr) {
        ByteBuf buffer = Unpooled.copiedBuffer(messageStr, CharsetUtil.ISO_8859_1);
        while (buffer.readable()) {
            channel.writeInbound(Unpooled.wrappedBuffer(new byte[] { buffer.readByte() }));
        }
    }

    private static void assertChunkLineAccepted(EmbeddedByteChannel channel) {
        HttpMessage message = (HttpMessage) channel.readInbound();
        Assert.assertTrue(message.getDecoderResult().isSuccess()); // We parse the headers just fine.
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, message.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        HttpChunk chunk = (HttpChunk) channel.readInbound(); // And we parse the chunk.
        DecoderResult dr = chunk.getDecoderResult();
        if (dr.cause() != null) {
            throw new AssertionError(dr.cause());
        }
        Assert.assertTrue(dr.isSuccess());
        Assert.assertEquals("Y", chunk.getContent().toString(CharsetUtil.US_ASCII));
        HttpChunk last = (HttpChunk) channel.readInbound();
        Assert.assertTrue(last instanceof HttpChunkTrailer);
        Assert.assertTrue(last.getDecoderResult().isSuccess());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish()); // And there are no other chunks parsed.
    }

    private static void assertChunkLineRejected(HttpMessageDecoder decoder, String messageStr) {
        assertChunkLineRejected(decoder, messageStr, IllegalArgumentException.class);
    }

    private static void assertChunkLineRejected(
            HttpMessageDecoder decoder, String messageStr, Class<? extends Exception> expectedCause) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(messageStr, CharsetUtil.ISO_8859_1)));
        assertOnlyMessageHeadDecoded(channel, expectedCause);
    }

    private static void assertChunkLineRejectedByteByByte(HttpMessageDecoder decoder, String messageStr) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        writeInboundByteByByte(channel, messageStr);
        assertOnlyMessageHeadDecoded(channel, IllegalArgumentException.class);
    }

    private static void assertOnlyMessageHeadDecoded(
            EmbeddedByteChannel channel, Class<? extends Exception> expectedCause) {
        HttpMessage message = (HttpMessage) channel.readInbound();
        Assert.assertTrue(message.getDecoderResult().isSuccess()); // We parse the headers just fine.
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, message.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        // But parsing the chunk line must fail.
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertNotNull(chunk);
        DecoderResult dr = chunk.getDecoderResult();
        Assert.assertTrue(dr.isFailure());
        Assert.assertEquals(expectedCause, dr.cause().getClass());
        // The invalid chunk line produced no chunk data, and nothing after it (e.g. a smuggled message) is decoded.
        Assert.assertEquals(0, chunk.getContent().readableBytes());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    // ---------------------------------------------------------------------
    // CVE-2026-93566 / CVE-2026-93574: the chunk size must be strictly
    // validated. Whitespace around the chunk size, extra tokens after it and
    // control characters inside it used to be silently truncated, so that
    // "5 c" was read as "5" and the remaining bytes could be smuggled as a
    // second request or response.
    // Backport of netty/netty@161f9ad.
    // ---------------------------------------------------------------------

    @Test
    public void mustRejectEmptyChunkSizeRequest() {
        assertChunkSizeRejectedRequest("");
    }

    @Test
    public void mustRejectChunkSizeWithTrailingWhitespaceRequest() {
        assertChunkSizeRejectedRequest("5 ");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingWhitespaceRequest() {
        assertChunkSizeRejectedRequest(" 5");
    }

    @Test
    public void mustRejectChunkSizeWithWhitespaceAndHexDigitRequest() {
        assertChunkSizeRejectedRequest("5 c");
    }

    @Test
    public void mustRejectChunkSizeWithWhitespaceAndTokenRequest() {
        assertChunkSizeRejectedRequest("5 x");
    }

    @Test
    public void mustRejectChunkSizeWithWhitespaceAndHexDigitBeforeChunkExtensionsRequest() {
        assertChunkSizeRejectedRequest("5 c;foo=bar");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingWhitespaceAndHexDigitRequest() {
        assertChunkSizeRejectedRequest("  5 c");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingWhitespaceAndTokenRequest() {
        assertChunkSizeRejectedRequest("  5 x");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingWhitespaceAndHexDigitBeforeChunkExtensionsRequest() {
        assertChunkSizeRejectedRequest("  5 c;foo=bar");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingWhitespaceBeforeChunkExtensionsRequest() {
        assertChunkSizeRejectedRequest(" 1 ;ext;");
    }

    @Test
    public void mustRejectEmptyChunkSizeResponse() {
        assertChunkSizeRejectedResponse("");
    }

    @Test
    public void mustRejectChunkSizeWithTrailingWhitespaceResponse() {
        assertChunkSizeRejectedResponse("5 ");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingWhitespaceResponse() {
        assertChunkSizeRejectedResponse(" 5");
    }

    @Test
    public void mustRejectChunkSizeWithWhitespaceAndHexDigitResponse() {
        assertChunkSizeRejectedResponse("5 c");
    }

    @Test
    public void mustRejectChunkSizeWithWhitespaceAndTokenResponse() {
        assertChunkSizeRejectedResponse("5 x");
    }

    @Test
    public void mustRejectChunkSizeWithWhitespaceAndHexDigitBeforeChunkExtensionsResponse() {
        assertChunkSizeRejectedResponse("5 c;foo=bar");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingWhitespaceAndHexDigitResponse() {
        assertChunkSizeRejectedResponse("  5 c");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingWhitespaceAndTokenResponse() {
        assertChunkSizeRejectedResponse("  5 x");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingWhitespaceAndHexDigitBeforeChunkExtensionsResponse() {
        assertChunkSizeRejectedResponse("  5 c;foo=bar");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingWhitespaceBeforeChunkExtensionsResponse() {
        assertChunkSizeRejectedResponse(" 1 ;ext;");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingTabRequest() {
        assertChunkSizeRejectedRequest("\t5");
    }

    @Test
    public void mustRejectChunkSizeWithTrailingTabRequest() {
        assertChunkSizeRejectedRequest("5\t");
    }

    @Test
    public void mustRejectChunkSizeWithNulRequest() {
        assertChunkSizeRejectedRequest("5\u0000");
    }

    @Test
    public void mustRejectChunkSizeWithNulAndTokenRequest() {
        assertChunkSizeRejectedRequest("5\u0000x");
    }

    @Test
    public void mustRejectChunkSizeWithLeadingControlCharacterRequest() {
        assertChunkSizeRejectedRequest("\u00015");
    }

    @Test
    public void mustRejectChunkSizeWithVerticalTabRequest() {
        assertChunkSizeRejectedRequest("5\u000b");
    }

    @Test
    public void mustRejectChunkSizeWithFormFeedBeforeChunkExtensionsRequest() {
        assertChunkSizeRejectedRequest("5\u000c;foo=bar");
    }

    @Test
    public void mustRejectChunkSizeWithUnitSeparatorRequest() {
        assertChunkSizeRejectedRequest("5\u001f");
    }

    @Test
    public void mustRejectChunkSizeWithDeleteCharacterRequest() {
        assertChunkSizeRejectedRequest("5\u007f");
    }

    @Test
    public void mustRejectChunkSizeWithEveryControlCharacterRequest() {
        // Every C0 control character (except CR and LF, which end the line) and DEL, before, after and inside
        // the chunk size, must be rejected instead of being trimmed or truncated.
        for (char c = 0; c <= 0x7f; c ++) {
            if (c == '\r' || c == '\n' || (c >= ' ' && c < 0x7f)) {
                continue;
            }
            assertChunkSizeRejectedRequest(c + "5");
            assertChunkSizeRejectedRequest("5" + c);
            assertChunkSizeRejectedRequest("5" + c + "c");
        }
    }

    @Test
    public void mustRejectChunkSizeWithEveryControlCharacterResponse() {
        for (char c = 0; c <= 0x7f; c ++) {
            if (c == '\r' || c == '\n' || (c >= ' ' && c < 0x7f)) {
                continue;
            }
            assertChunkSizeRejectedResponse(c + "5");
            assertChunkSizeRejectedResponse("5" + c);
            assertChunkSizeRejectedResponse("5" + c + "c");
        }
    }

    @Test
    public void mustRejectChunkSizeWithNonAsciiCharacterRequest() {
        assertChunkSizeRejectedRequest("5 ");
    }

    @Test
    public void mustRejectChunkSizeWithBareCarriageReturnRequest() {
        assertChunkSizeLineSeparatorRejectedRequest("5\rX");
    }

    @Test
    public void mustRejectChunkSizeWithTrailingBareCarriageReturnRequest() {
        assertChunkSizeLineSeparatorRejectedRequest("5\r");
    }

    @Test
    public void mustRejectLastChunkSizeWithBareCarriageReturnRequest() {
        assertChunkSizeLineSeparatorRejectedRequest("0\rX");
    }

    @Test
    public void mustRejectChunkSizeWithPlusSignRequest() {
        assertChunkSizeRejectedRequest("+5");
    }

    @Test
    public void mustRejectChunkSizeWithMinusSignRequest() {
        // "-0" must not be read as the last chunk.
        assertChunkSizeRejectedRequest("-0");
    }

    @Test
    public void mustRejectChunkSizeWithHexPrefixRequest() {
        assertChunkSizeRejectedRequest("0x5");
    }

    @Test
    public void mustRejectChunkSizeThatWouldCauseOverflowRequest() {
        assertChunkSizeRejected(new HttpRequestDecoder(), chunkSizeSmugglingRequest("80000000"),
                NumberFormatException.class, "Chunk size overflow");
    }

    @Test
    public void mustRejectBareCarriageReturnInLastChunkExtensionsRequest() {
        // The bare CR after the ';' must be rejected by the chunk start line reader, so that the smuggled request
        // is never decoded.
        assertChunkSizeLineSeparatorRejectedRequest("0;\rX");
    }

    @Test
    public void mustRejectChunkSizeWithNulResponse() {
        assertChunkSizeRejectedResponse("5\u0000");
    }

    @Test
    public void mustRejectChunkSizeWithMinusSignResponse() {
        assertChunkSizeRejectedResponse("-0");
    }

    @Test
    public void mustRejectChunkSizeWithBareCarriageReturnResponse() {
        assertChunkSizeLineSeparatorRejectedResponse("5\rX");
    }

    @Test
    public void mustRejectLastChunkSizeWithBareCarriageReturnResponse() {
        assertChunkSizeLineSeparatorRejectedResponse("0\rX");
    }

    @Test
    public void mustRejectBareCarriageReturnInLastChunkExtensionsResponse() {
        assertChunkSizeLineSeparatorRejectedResponse("0;\rX");
    }

    @Test
    public void mustRejectChunkSizeWithWhitespaceAndHexDigitSplitAcrossBuffersRequest() {
        // The chunk line arrives one octet at a time, so it is re-read on every decode attempt and must still
        // be rejected once the CR LF pair arrives.
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        writeInboundByteByByte(channel, chunkSizeSmugglingRequest("5 c"));
        assertChunkSizeRejected(channel, NumberFormatException.class, "chunk size");
    }

    @Test
    public void mustParseChunkSizeWithChunkExtensionsRequest() {
        assertChunkSizeAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD, "5;foo=bar", "hello");
    }

    @Test
    public void mustParseChunkSizeWithWhitespaceBeforeChunkExtensionsRequest() {
        assertChunkSizeAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD, "5 \t;foo=bar", "hello");
    }

    @Test
    public void mustParseChunkSizeWithWhitespaceBeforeChunkExtensionsResponse() {
        assertChunkSizeAccepted(new HttpResponseDecoder(), CHUNKED_RESPONSE_HEAD, "5\t ;foo=bar", "hello");
    }

    @Test
    public void mustParseChunkSizeWithLeadingZerosRequest() {
        assertChunkSizeAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD, "00005", "hello");
    }

    @Test
    public void mustParseChunkSizeWithLowerAndUpperCaseHexDigitsRequest() {
        assertChunkSizeAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD, "a", "0123456789");
        assertChunkSizeAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD, "A", "0123456789");
        assertChunkSizeAccepted(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD, "0F", "0123456789abcde");
    }

    @Test
    public void mustParseChunkSizeWithWhitespaceBeforeChunkExtensionsSplitAcrossBuffersRequest() {
        assertChunkLineAcceptedByteByByte(new HttpRequestDecoder(), CHUNKED_REQUEST_HEAD +
                "1 \t;foo=bar\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n");
    }

    private static String chunkSizeSmugglingRequest(String chunkSizeLine) {
        return "POST / HTTP/1.1\r\n" +
                "Host: example\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "\r\n" +
                chunkSizeLine + "\r\n" +
                "GPOST\r\n" +
                "0\r\n" +
                "\r\n" +
                "GET /smuggled HTTP/1.1\r\n" +
                "Host: example\r\n" +
                "\r\n";
    }

    private static String chunkSizeSmugglingResponse(String chunkSizeLine) {
        return "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "\r\n" +
                chunkSizeLine + "\r\n" + // malformed chunk size
                "GPOST\r\n" +
                "0\r\n" +
                "\r\n" +
                "HTTP/1.1 200 smuggled\r\n" +
                "Host: example\r\n" +
                "\r\n";
    }

    private static void assertChunkSizeRejectedRequest(String chunkSizeLine) {
        assertRejectedRequest(chunkSizeLine, NumberFormatException.class, "chunk size");
    }

    private static void assertChunkSizeRejectedResponse(String chunkSizeLine) {
        assertRejectedResponse(chunkSizeLine, NumberFormatException.class, "chunk size");
    }

    private static void assertChunkSizeLineSeparatorRejectedRequest(String chunkSizeLine) {
        // A bare CR is already rejected by the chunk start line reader, before the chunk size is parsed.
        assertRejectedRequest(chunkSizeLine, IllegalArgumentException.class, INVALID_CHUNK_EXTENSION);
    }

    private static void assertChunkSizeLineSeparatorRejectedResponse(String chunkSizeLine) {
        assertRejectedResponse(chunkSizeLine, IllegalArgumentException.class, INVALID_CHUNK_EXTENSION);
    }

    private static void assertRejectedRequest(
            String chunkSizeLine, Class<? extends Exception> expectedCause, String expectedMessage) {
        HttpRequest request = (HttpRequest) assertChunkSizeRejected(
                new HttpRequestDecoder(), chunkSizeSmugglingRequest(chunkSizeLine), expectedCause, expectedMessage);
        // The request headers parse fine.
        Assert.assertEquals(HttpVersion.HTTP_1_1, request.getProtocolVersion());
        Assert.assertEquals(HttpMethod.POST, request.getMethod());
    }

    private static void assertRejectedResponse(
            String chunkSizeLine, Class<? extends Exception> expectedCause, String expectedMessage) {
        HttpResponse response = (HttpResponse) assertChunkSizeRejected(
                new HttpResponseDecoder(), chunkSizeSmugglingResponse(chunkSizeLine), expectedCause, expectedMessage);
        // The response headers parse fine.
        Assert.assertEquals(HttpVersion.HTTP_1_1, response.getProtocolVersion());
        Assert.assertEquals(HttpResponseStatus.OK, response.getStatus());
    }

    private static HttpMessage assertChunkSizeRejected(HttpMessageDecoder decoder, String messageStr,
            Class<? extends Exception> expectedCause, String expectedMessage) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(messageStr, CharsetUtil.ISO_8859_1)));
        return assertChunkSizeRejected(channel, expectedCause, expectedMessage);
    }

    private static HttpMessage assertChunkSizeRejected(EmbeddedByteChannel channel,
            Class<? extends Exception> expectedCause, String expectedMessage) {
        HttpMessage message = (HttpMessage) channel.readInbound();
        Assert.assertNotNull(message);
        Assert.assertTrue(message.getDecoderResult().isSuccess()); // We parse the headers just fine.
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, message.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        // But the malformed chunk-size line must be rejected, not truncated at the whitespace.
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertNotNull(chunk);
        DecoderResult dr = chunk.getDecoderResult();
        Assert.assertTrue(dr.isFailure());
        Assert.assertEquals(String.valueOf(dr.cause()), expectedCause, dr.cause().getClass());
        Assert.assertTrue(dr.cause().getMessage(), dr.cause().getMessage().contains(expectedMessage));
        Assert.assertEquals(0, chunk.getContent().readableBytes());
        // Nothing after the failed chunk may be surfaced as a chunk or as a second, smuggled message.
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
        Assert.assertNull(channel.readInbound());
        return message;
    }

    private static void assertChunkSizeAccepted(
            HttpMessageDecoder decoder, String head, String chunkSizeLine, String data) {
        String messageStr = head + chunkSizeLine + "\r\n" + data + "\r\n" + "0\r\n\r\n";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(messageStr, CharsetUtil.ISO_8859_1)));
        HttpMessage message = (HttpMessage) channel.readInbound();
        Assert.assertTrue(message.getDecoderResult().isSuccess()); // We parse the headers just fine.
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, message.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        HttpChunk chunk = (HttpChunk) channel.readInbound(); // And we parse the chunk.
        DecoderResult dr = chunk.getDecoderResult();
        if (dr.cause() != null) {
            throw new AssertionError(dr.cause());
        }
        Assert.assertTrue(dr.isSuccess());
        Assert.assertEquals(data, chunk.getContent().toString(CharsetUtil.US_ASCII));
        HttpChunk last = (HttpChunk) channel.readInbound();
        Assert.assertTrue(last instanceof HttpChunkTrailer);
        Assert.assertTrue(last.getDecoderResult().isSuccess());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish()); // And there are no other chunks parsed.
    }

    // ---------------------------------------------------------------------
    // CVE-2026-42581 (GHSA-xxqh-mfjm-7mv9): RFC 9112 does not allow the
    // Transfer-Encoding header in messages older than HTTP/1.1, and an
    // HTTP/1.1 message carrying both Transfer-Encoding and Content-Length is
    // rejected instead of having its Content-Length silently removed, so that
    // Netty and a front-end proxy cannot disagree on where a message ends.
    // See https://www.rfc-editor.org/rfc/rfc9112.html#section-6.1
    // ---------------------------------------------------------------------

    private static final String RFC9112_TRANSFER_ENCODING_PROPERTY =
            "io.netty.handler.codec.http.rfc9112TransferEncoding";
    private static final String TRANSFER_ENCODING_NOT_ALLOWED =
            "The Transfer-Encoding header is only allowed in HTTP/1.1 or newer";
    private static final String CONTENT_LENGTH_NOT_ALLOWED =
            "Content-Length are not allowed in HTTP/1.1 messages that contains a Transfer-Encoding header.";

    @Test
    public void testContentLengthHeaderAndChunkedHttp11Smuggling() {
        // A front-end framing by the Content-Length sees one request, while the chunked framing ends right
        // before the smuggled one.
        String body = "0\r\n\r\n" +
                "GET /smuggled HTTP/1.1\r\n" +
                "Host: example.com\r\n\r\n";
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: " + body.length() + "\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                body;
        assertContentLengthNotAllowed(new HttpRequestDecoder(), requestStr);
    }

    @Test
    public void testContentLengthHeaderAndChunkedHttp11SmugglingSplitAcrossBuffers() {
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "Content-Length: 6\r\n\r\n" +
                "0\r\n\r\n" +
                "GET /smuggled HTTP/1.1\r\n" +
                "Host: example.com\r\n\r\n";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        writeInboundByteByByte(channel, requestStr);
        assertMessageRejected(channel, CONTENT_LENGTH_NOT_ALLOWED);
    }

    @Test
    public void testContentLengthHeaderAndChunkedHttp10Smuggling() {
        // Content-Length says there is no body, while the chunked body carries a second request.
        String smuggled = "GET /smuggled HTTP/1.0\r\n" +
                "Host: example.com\r\n\r\n";
        String requestStr = "POST / HTTP/1.0\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: 0\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                Integer.toHexString(smuggled.length()) + "\r\n" +
                smuggled + "\r\n" +
                "0\r\n\r\n";
        assertTransferEncodingNotAllowed(new HttpRequestDecoder(), requestStr);
    }

    @Test
    public void testTransferEncodingAndContentLengthHttp10DoesNotAllowRequestSmuggling() {
        // Content-Length says there is no body, while the chunked body carries "GPOST".
        String requestStr = "POST /api HTTP/1.0\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "Content-Length: 0\r\n\r\n" +
                "5\r\n" +
                "GPOST\r\n" +
                "0\r\n\r\n";
        assertTransferEncodingNotAllowed(new HttpRequestDecoder(), requestStr);
    }

    @Test
    public void testTransferEncodingHttp10() {
        // A front-end that ignores the Transfer-Encoding of an HTTP/1.0 request sees no body, and would treat
        // the chunked body as the next request.
        String requestStr = "POST / HTTP/1.0\r\n" +
                "Host: example.com\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        assertTransferEncodingNotAllowed(new HttpRequestDecoder(), requestStr);
    }

    @Test
    public void testTransferEncodingHttp10Response() {
        String responseStr = "HTTP/1.0 200 OK\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        assertTransferEncodingNotAllowed(new HttpResponseDecoder(), responseStr);
    }

    @Test
    public void testTransferEncodingWithoutChunkedHttp10Response() {
        String responseStr = "HTTP/1.0 200 OK\r\n" +
                "Transfer-Encoding: gzip\r\n\r\n" +
                "hello";
        assertTransferEncodingNotAllowed(new HttpResponseDecoder(), responseStr);
    }

    @Test
    public void testTransferEncodingHttp09() {
        String requestStr = "POST / HTTP/0.9\r\n" +
                "Host: example.com\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        assertTransferEncodingNotAllowed(new HttpRequestDecoder(), requestStr);
    }

    @Test
    public void testTransferEncodingHttp10RFC7230() {
        // The RFC 9112 checks can be turned off process-wide.
        String requestStr = "POST / HTTP/1.0\r\n" +
                "Host: example.com\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1\r\n" +
                "a\r\n" +
                "0\r\n\r\n";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(newRfc7230Decoder(true));
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertSame(HttpTransferEncoding.CHUNKED, request.getTransferEncoding());
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertEquals("a", chunk.getContent().toString(CharsetUtil.US_ASCII));
        Assert.assertTrue(((HttpChunk) channel.readInbound()).isLast());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testChunkedHttp11WithoutContentLength() {
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1\r\n" +
                "a\r\n" +
                "0\r\n\r\n";
        assertChunkedMessageAccepted(new HttpRequestDecoder(), requestStr);
    }

    @Test
    public void testChunkedHttp11WithoutContentLengthResponse() {
        String responseStr = "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1\r\n" +
                "a\r\n" +
                "0\r\n\r\n";
        assertChunkedMessageAccepted(new HttpResponseDecoder(), responseStr);
    }

    @Test
    public void testContentLengthHttp10WithoutTransferEncoding() {
        String requestStr = "POST / HTTP/1.0\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: 1\r\n\r\n" +
                "a";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertEquals("a", request.getContent().toString(CharsetUtil.US_ASCII));
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testContentLengthHeaderAndChunkedHttp11Rfc7230Override() {
        // The RFC 7230 behaviour can still be restored by overriding handleTransferEncodingChunkedWithContentLength.
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(newRfc7230RequestDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, request.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        Assert.assertFalse(request.containsHeader(HttpHeaders.Names.CONTENT_LENGTH));
        Assert.assertTrue(((HttpChunk) channel.readInbound()).isLast());
        Assert.assertFalse(channel.finish());
    }

    @Test
    public void testContentLengthHeaderAndChunkedHttp10Rfc7230Override() {
        // Overriding handleTransferEncodingChunkedWithContentLength never makes Transfer-Encoding legal
        // before HTTP/1.1.
        String requestStr = "POST / HTTP/1.0\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        assertTransferEncodingNotAllowed(newRfc7230RequestDecoder(), requestStr);
    }

    private static HttpRequestDecoder newRfc7230RequestDecoder() {
        return new HttpRequestDecoder() {
            @Override
            protected void handleTransferEncodingChunkedWithContentLength(HttpMessage message) {
                message.removeHeader(HttpHeaders.Names.CONTENT_LENGTH);
            }
        };
    }

    private static HttpMessageDecoder newRfc7230Decoder(boolean request) {
        String old = System.setProperty(RFC9112_TRANSFER_ENCODING_PROPERTY, "false");
        try {
            return request ? new HttpRequestDecoder() : new HttpResponseDecoder();
        } finally {
            if (old == null) {
                System.clearProperty(RFC9112_TRANSFER_ENCODING_PROPERTY);
            } else {
                System.setProperty(RFC9112_TRANSFER_ENCODING_PROPERTY, old);
            }
        }
    }

    private static void assertChunkedMessageAccepted(HttpMessageDecoder decoder, String messageStr) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(messageStr, CharsetUtil.US_ASCII)));
        HttpMessage message = (HttpMessage) channel.readInbound();
        Assert.assertTrue(message.getDecoderResult().isSuccess());
        Assert.assertSame(HttpTransferEncoding.CHUNKED, message.getTransferEncoding());
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, message.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertEquals("a", chunk.getContent().toString(CharsetUtil.US_ASCII));
        Assert.assertTrue(((HttpChunk) channel.readInbound()).isLast());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    private static void assertTransferEncodingNotAllowed(HttpMessageDecoder decoder, String messageStr) {
        assertMessageRejected(decoder, messageStr, TRANSFER_ENCODING_NOT_ALLOWED);
    }

    private static void assertContentLengthNotAllowed(HttpMessageDecoder decoder, String messageStr) {
        assertMessageRejected(decoder, messageStr, CONTENT_LENGTH_NOT_ALLOWED);
    }

    private static void assertMessageRejected(HttpMessageDecoder decoder, String messageStr, String expectedMessage) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(messageStr, CharsetUtil.US_ASCII)));
        assertMessageRejected(channel, expectedMessage);
    }

    private static void assertMessageRejected(EmbeddedByteChannel channel, String expectedMessage) {
        HttpMessage message = (HttpMessage) channel.readInbound();
        Assert.assertNotNull(message);
        DecoderResult dr = message.getDecoderResult();
        Assert.assertTrue(dr.isFailure());
        Assert.assertTrue(dr.cause() instanceof IllegalArgumentException);
        Assert.assertEquals(expectedMessage, dr.cause().getMessage());
        // Neither the body of the rejected message nor anything after it (e.g. a smuggled message) is decoded.
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    // ---------------------------------------------------------------------
    // CVE-2026-42585: Transfer-Encoding framing must follow RFC 9112. A
    // request whose final transfer coding is not 'chunked' must be rejected,
    // 'chunked' must be the last coding and must not be applied more than
    // once, and a 'chunked' coding inside a comma-separated list must be
    // honoured for framing.
    // See https://datatracker.ietf.org/doc/html/rfc9112#name-message-body-length
    // ---------------------------------------------------------------------

    private static final String FINAL_TRANSFER_CODING_NOT_CHUNKED =
            "The final transfer coding must be chunked for HTTP requests";
    private static final String CHUNKED_NOT_LAST =
            "chunked must be the last encoding present in the Transfer-Encoding header";
    private static final String CHUNKED_APPLIED_MORE_THAN_ONCE =
            "chunked transfer coding must not be applied more than once";

    @Test
    public void testInvalidTransferEncodingFramingChunkedIdentity() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: chunked, identity\r\nContent-Length: 1\r\n",
                CHUNKED_NOT_LAST);
    }

    @Test
    public void testInvalidTransferEncodingFramingChunkedThenGzipField() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: chunked\r\nTransfer-Encoding: gzip\r\n",
                CHUNKED_NOT_LAST);
    }

    @Test
    public void testInvalidTransferEncodingFramingChunkedGzipTrailingComma() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: chunked, gzip,\r\n", CHUNKED_NOT_LAST);
    }

    @Test
    public void testInvalidTransferEncodingFramingChunkedXchunked() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: chunked, xchunked\r\n", CHUNKED_NOT_LAST);
    }

    @Test
    public void testInvalidTransferEncodingFramingGzipOnly() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: gzip\r\n", FINAL_TRANSFER_CODING_NOT_CHUNKED);
    }

    @Test
    public void testInvalidTransferEncodingFramingSpaceSeparated() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: chunked gzip\r\nContent-Length: 1\r\n",
                FINAL_TRANSFER_CODING_NOT_CHUNKED);
    }

    @Test
    public void testInvalidTransferEncodingFramingChunkedTwice() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: chunked, chunked\r\n", CHUNKED_APPLIED_MORE_THAN_ONCE);
    }

    @Test
    public void testInvalidTransferEncodingFramingChunkedGzipChunked() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: chunked, gzip, chunked\r\n",
                CHUNKED_APPLIED_MORE_THAN_ONCE);
    }

    @Test
    public void testInvalidTransferEncodingFramingChunkedTwiceInSeparateFields() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: chunked\r\nTransfer-Encoding: chunked\r\n",
                CHUNKED_APPLIED_MORE_THAN_ONCE);
    }

    @Test
    public void testInvalidTransferEncodingFramingChunkedTwiceMixedCase() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: Chunked, , CHUNKED,\r\n",
                CHUNKED_APPLIED_MORE_THAN_ONCE);
    }

    @Test
    public void testInvalidTransferEncodingFramingChunkedWithParameter() {
        testInvalidTransferEncodingFraming("Transfer-Encoding: chunked;foo=bar\r\n",
                FINAL_TRANSFER_CODING_NOT_CHUNKED);
    }

    private static void testInvalidTransferEncodingFraming(String headers, String expectedMessage) {
        Throwable cause = testInvalidHeaders0("GET /some/path HTTP/1.1\r\n" + headers + "Host: netty.io\r\n\r\n");
        Assert.assertEquals(expectedMessage, cause.getMessage());
    }

    @Test
    public void testChunkedLastInMultiLineTransferEncoding() {
        testChunkedLastInMultiLineTransferEncoding(
                "Transfer-Encoding: gzip\r\nTransfer-Encoding: chunked\r\n");
    }

    @Test
    public void testChunkedLastInMultiLineTransferEncodingTrailingComma() {
        testChunkedLastInMultiLineTransferEncoding(
                "Transfer-Encoding: gzip\r\nTransfer-Encoding: chunked,\r\n");
    }

    @Test
    public void testChunkedLastInMultiLineTransferEncodingEmptyCodings() {
        testChunkedLastInMultiLineTransferEncoding(
                "Transfer-Encoding: chunked\r\nTransfer-Encoding: , \t,\r\n");
    }

    private static void testChunkedLastInMultiLineTransferEncoding(String transferEncodingHeaders) {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                transferEncodingHeaders +
                "Host: netty.io\r\n\r\n" +
                "0\r\n\r\n";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));

        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertSame(HttpTransferEncoding.CHUNKED, request.getTransferEncoding());
        Assert.assertEquals(2, request.getHeaders(HttpHeaders.Names.TRANSFER_ENCODING).size());
        Assert.assertTrue(((HttpChunk) channel.readInbound()).isLast());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    // A 'chunked' coding that is not the last one must never be used for framing, whatever the
    // protocol version: the check also applies to the HTTP/1.0 messages that are accepted with a
    // Transfer-Encoding header when the RFC 9112 checks are turned off process-wide.
    @Test
    public void testChunkedNotLastInTransferEncodingHttp10RFC7230() {
        String requestStr = "GET /some/path HTTP/1.0\r\n" +
                "Transfer-Encoding: chunked, identity\r\n" +
                "Content-Length: 1\r\n" +
                "Host: netty.io\r\n\r\n" +
                "a";
        Throwable cause = testInvalidHeaders0((HttpRequestDecoder) newRfc7230Decoder(true), requestStr);
        Assert.assertEquals(CHUNKED_NOT_LAST, cause.getMessage());
    }

    // Companion to the test above: confirms the fix isn't tied to identity being a no-op
    // by using a real trailing encoding (gzip) instead.
    @Test
    public void testChunkedNotLastInTransferEncodingHttp10RFC7230NonNoOpEncoding() {
        String requestStr = "GET /some/path HTTP/1.0\r\n" +
                "Transfer-Encoding: chunked, gzip\r\n" +
                "Content-Length: 1\r\n" +
                "Host: netty.io\r\n\r\n" +
                "a";
        Throwable cause = testInvalidHeaders0((HttpRequestDecoder) newRfc7230Decoder(true), requestStr);
        Assert.assertEquals(CHUNKED_NOT_LAST, cause.getMessage());
    }

    // Requests can never be delimited by closing the connection, whatever the protocol version.
    @Test
    public void testTransferEncodingWithoutChunkedHttp10RFC7230() {
        String requestStr = "POST / HTTP/1.0\r\n" +
                "Host: example.com\r\n" +
                "Transfer-Encoding: gzip\r\n\r\n" +
                "hello";
        assertMessageRejected(newRfc7230Decoder(true), requestStr, FINAL_TRANSFER_CODING_NOT_CHUNKED);
    }

    @Test
    public void testTransferEncodingWithoutChunkedSmuggling() {
        // A decoder that takes a request without a final chunked coding as having no body would decode
        // its body as a second, smuggled request.
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Transfer-Encoding: gzip\r\n\r\n" +
                "GET /smuggled HTTP/1.1\r\n" +
                "Host: example.com\r\n\r\n";
        assertMessageRejected(new HttpRequestDecoder(), requestStr, FINAL_TRANSFER_CODING_NOT_CHUNKED);
    }

    // A final 'chunked' coding inside a comma-separated list must frame the body as chunked.
    @Test
    public void testChunkedLastInCommaSeparatedTransferEncoding() {
        String requestStr = "POST /some/path HTTP/1.1\r\n" +
                "Transfer-Encoding: gzip, chunked\r\n" +
                "Host: netty.io\r\n\r\n" +
                "1\r\n" +
                "a\r\n" +
                "0\r\n\r\n";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));

        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertSame(HttpTransferEncoding.CHUNKED, request.getTransferEncoding());
        // The codings are kept as received, without a second 'chunked' coding appended.
        Assert.assertEquals(Collections.singletonList("gzip, chunked"),
                request.getHeaders(HttpHeaders.Names.TRANSFER_ENCODING));
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertEquals("a", chunk.getContent().toString(CharsetUtil.US_ASCII));
        Assert.assertTrue(((HttpChunk) channel.readInbound()).isLast());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    // ... and must never fall back to the Content-Length framing: since CVE-2026-42581 a
    // Content-Length next to the Transfer-Encoding header gets the message rejected.
    @Test
    public void testChunkedLastInCommaSeparatedTransferEncodingWithContentLength() {
        String requestStr = "POST /some/path HTTP/1.1\r\n" +
                "Transfer-Encoding: gzip, chunked\r\n" +
                "Content-Length: 5\r\n" +
                "Host: netty.io\r\n\r\n" +
                "0\r\n\r\n";
        assertContentLengthNotAllowed(new HttpRequestDecoder(), requestStr);
    }

    @Test
    public void testChunkedLastInCommaSeparatedTransferEncodingSmuggling() {
        // A front-end honouring the final chunked coding sees a single request, while Content-Length framing
        // ends right after the chunk-size line and decodes the chunk data as a second, smuggled request.
        String smuggled = "GET /smuggled HTTP/1.1\r\n" +
                "Host: example.com\r\n\r\n";
        String chunkSizeLine = Integer.toHexString(smuggled.length()) + "\r\n";
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: " + chunkSizeLine.length() + "\r\n" +
                "Transfer-Encoding: gzip, chunked\r\n\r\n" +
                chunkSizeLine +
                smuggled + "\r\n" +
                "0\r\n\r\n";
        assertContentLengthNotAllowed(new HttpRequestDecoder(), requestStr);
    }

    @Test
    public void testResponseChunkedNotLastInTransferEncoding() {
        String responseStr = "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding: chunked, gzip\r\n\r\n";
        Throwable cause = testInvalidResponseHeaders0(Unpooled.copiedBuffer(responseStr, CharsetUtil.US_ASCII));
        Assert.assertEquals(CHUNKED_NOT_LAST, cause.getMessage());
    }

    @Test
    public void testResponseChunkedLastInCommaSeparatedTransferEncoding() {
        String responseStr = "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding: gzip, chunked\r\n\r\n" +
                "0\r\n\r\n";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpResponseDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(responseStr, CharsetUtil.US_ASCII)));

        HttpResponse response = (HttpResponse) channel.readInbound();
        Assert.assertTrue(response.getDecoderResult().isSuccess());
        Assert.assertSame(HttpTransferEncoding.CHUNKED, response.getTransferEncoding());
        Assert.assertTrue(((HttpChunk) channel.readInbound()).isLast());
        Assert.assertNull(channel.readInbound());
        Assert.assertFalse(channel.finish());
    }

    // Unlike requests, responses may be delimited by closing the connection, so a
    // final transfer coding other than 'chunked' is not rejected for them.
    @Test
    public void testResponseTransferEncodingWithoutChunked() {
        String responseStr = "HTTP/1.1 200 OK\r\n" +
                "Connection: close\r\n" +
                "Transfer-Encoding: gzip\r\n\r\n" +
                "hello";
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpResponseDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(responseStr, CharsetUtil.US_ASCII)));

        HttpResponse response = (HttpResponse) channel.readInbound();
        Assert.assertTrue(response.getDecoderResult().isSuccess());
        Assert.assertEquals("gzip", response.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        Assert.assertFalse(response.containsHeader(HttpHeaders.Names.CONTENT_LENGTH));
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertEquals("hello", chunk.getContent().toString(CharsetUtil.US_ASCII));
        channel.finish();
    }
}
