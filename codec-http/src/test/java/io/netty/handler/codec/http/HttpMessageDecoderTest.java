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
    public void testContentLengthHeaderAndChunked() {
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Connection: close\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";

        EmbeddedByteChannel channel = new EmbeddedByteChannel(new HttpRequestDecoder());
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertTrue(request.getDecoderResult().isSuccess());
        Assert.assertEquals(HttpHeaders.Values.CHUNKED, request.getHeader(HttpHeaders.Names.TRANSFER_ENCODING));
        Assert.assertFalse(request.containsHeader(HttpHeaders.Names.CONTENT_LENGTH));
        HttpChunk chunk = (HttpChunk) channel.readInbound();
        Assert.assertTrue(chunk.isLast());
        Assert.assertFalse(channel.finish());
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
                "Host: netty.io\n\r\n";
        testInvalidHeaders0(requestStr);
    }

    @Test
    public void testWhitespaceTab() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Transfer-Encoding\t: chunked\r\n" +
                "Host: netty.io\n\r\n";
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
                "Host: netty.io\n\r\n" +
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
}
