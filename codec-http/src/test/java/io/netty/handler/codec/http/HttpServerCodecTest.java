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
import io.netty.util.CharsetUtil;

import org.junit.Assert;
import org.junit.Test;

public class HttpServerCodecTest {

    /**
     * Testcase for https://github.com/netty/netty/issues/433
     */
    @Test
    public void testUnfinishedChunkedHttpRequestIsLastFlag() throws Exception {

        int maxChunkSize = 2000;
        HttpServerCodec httpServerCodec = new HttpServerCodec(1000, 1000, maxChunkSize);
        EmbeddedByteChannel decoderEmbedder = new EmbeddedByteChannel(httpServerCodec);

        int totalContentLength = maxChunkSize * 5;
        decoderEmbedder.writeInbound(Unpooled.copiedBuffer("PUT /test HTTP/1.1\r\n" +
                "Content-Length: " + totalContentLength + "\r\n" +
                "\r\n", CharsetUtil.UTF_8));

        int offeredContentLength = (int) (maxChunkSize * 2.5);
        decoderEmbedder.writeInbound(prepareDataChunk(offeredContentLength));
        decoderEmbedder.finish();

        HttpMessage httpMessage = (HttpMessage) decoderEmbedder.readInbound();
        Assert.assertSame(HttpTransferEncoding.STREAMED, httpMessage.getTransferEncoding());

        boolean empty = true;
        int totalBytesPolled = 0;
        for (;;) {
            HttpChunk httpChunk = (HttpChunk) decoderEmbedder.readInbound();
            if (httpChunk == null) {
                break;
            }
            empty = false;
            totalBytesPolled += httpChunk.getContent().readableBytes();
            Assert.assertFalse(httpChunk.isLast());
        }
        Assert.assertFalse(empty);
        Assert.assertEquals(offeredContentLength, totalBytesPolled);
    }

    @Test
    public void testRequestWithBothTransferEncodingAndContentLengthRejected() {
        // We reject these requests by default (CVE-2026-42581).
        EmbeddedByteChannel ch = new EmbeddedByteChannel(new HttpServerCodec());

        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: 5\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";

        Assert.assertTrue(ch.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));

        HttpRequest request = (HttpRequest) ch.readInbound();
        Assert.assertTrue(request.getDecoderResult().isFailure());
        Assert.assertTrue(request.getDecoderResult().cause() instanceof IllegalArgumentException);
        Assert.assertNull(ch.readInbound());
        Assert.assertFalse(ch.finish());
    }

    @Test
    public void testHttp10RequestWithTransferEncodingRejected() {
        EmbeddedByteChannel ch = new EmbeddedByteChannel(new HttpServerCodec());

        String requestStr = "POST / HTTP/1.0\r\n" +
                "Host: example.com\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";

        Assert.assertTrue(ch.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));

        HttpRequest request = (HttpRequest) ch.readInbound();
        Assert.assertTrue(request.getDecoderResult().isFailure());
        Assert.assertTrue(request.getDecoderResult().cause() instanceof IllegalArgumentException);
        Assert.assertNull(ch.readInbound());
        Assert.assertFalse(ch.finish());
    }

    private static ByteBuf prepareDataChunk(int size) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < size; ++i) {
            sb.append('a');
        }
        return Unpooled.copiedBuffer(sb.toString(), CharsetUtil.UTF_8);
    }
}
