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

import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedByteChannel;
import io.netty.handler.codec.DecoderResult;
import io.netty.util.CharsetUtil;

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

    private static void testInvalidHeaders0(String requestStr) {
        testInvalidHeaders0(new HttpRequestDecoder(), requestStr);
    }

    private static Throwable testInvalidHeaders0(HttpRequestDecoder decoder, String requestStr) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        Assert.assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = (HttpRequest) channel.readInbound();
        Assert.assertNotNull(request);
        DecoderResult dr = request.getDecoderResult();
        Assert.assertFalse(dr.isSuccess());
        Assert.assertTrue(dr.cause() instanceof IllegalArgumentException);
        Assert.assertFalse(channel.finish());
        return dr.cause();
    }
}
