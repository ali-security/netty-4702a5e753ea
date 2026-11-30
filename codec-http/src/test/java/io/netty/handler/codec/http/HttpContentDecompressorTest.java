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
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundMessageHandlerAdapter;
import io.netty.channel.embedded.EmbeddedMessageChannel;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import org.junit.Test;

public class HttpContentDecompressorTest {

    @Test
    public void testZipBombGzip() throws Exception {
        testZipBomb("gzip");
    }

    @Test
    public void testZipBombDeflate() throws Exception {
        testZipBomb("deflate");
    }

    private static void testZipBomb(String encoding) throws Exception {
        int chunkSize = 1024 * 1024;
        int numberOfChunks = 64;

        // A decompression bomb: 64 MiB of zeros compressed into a single small HTTP chunk.
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        DeflaterOutputStream out = newCompressor(encoding, compressed);
        byte[] zeros = new byte[chunkSize];
        for (int i = 0; i < numberOfChunks; i++) {
            out.write(zeros);
        }
        out.close();

        IncomingHandler incomingHandler = new IncomingHandler();
        EmbeddedMessageChannel channel =
                new EmbeddedMessageChannel(new HttpContentDecompressor(), incomingHandler);

        HttpResponse response = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        response.setHeader(HttpHeaders.Names.CONTENT_ENCODING, encoding);
        response.setTransferEncoding(HttpTransferEncoding.CHUNKED);
        channel.writeInbound(response);
        channel.writeInbound(new DefaultHttpChunk(Unpooled.wrappedBuffer(compressed.toByteArray())));
        channel.writeInbound(HttpChunk.LAST_CHUNK);
        assertFalse(channel.finish());

        assertTrue(incomingHandler.messageReceived);
        assertTrue(incomingHandler.lastChunkReceived);
        assertFalse(incomingHandler.outOfOrder);
        // The decoded content must be forwarded in multiple chunks instead of as a whole.
        assertEquals((long) chunkSize * numberOfChunks, incomingHandler.total);
        assertTrue(incomingHandler.chunks > 1);
        assertTrue("largest chunk: " + incomingHandler.maxChunk, incomingHandler.maxChunk < chunkSize);
    }

    @Test
    public void testChunkedContentIsDecodedInOrder() throws Exception {
        byte[] data = new byte[1024 * 1024];
        for (int i = 0; i < data.length; i ++) {
            data[i] = (byte) (i % 251);
        }
        byte[] compressed = compress("gzip", data);

        IncomingHandler incomingHandler = new IncomingHandler();
        EmbeddedMessageChannel channel =
                new EmbeddedMessageChannel(new HttpContentDecompressor(), incomingHandler);

        HttpResponse response = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        response.setHeader(HttpHeaders.Names.CONTENT_ENCODING, "gzip");
        response.setTransferEncoding(HttpTransferEncoding.CHUNKED);
        channel.writeInbound(response);
        int chunkSize = compressed.length / 3 + 1;
        for (int offset = 0; offset < compressed.length; offset += chunkSize) {
            int length = Math.min(chunkSize, compressed.length - offset);
            channel.writeInbound(new DefaultHttpChunk(Unpooled.wrappedBuffer(compressed, offset, length)));
        }
        channel.writeInbound(HttpChunk.LAST_CHUNK);
        assertFalse(channel.finish());

        assertTrue(incomingHandler.messageReceived);
        assertTrue(incomingHandler.lastChunkReceived);
        assertFalse(incomingHandler.outOfOrder);
        assertEquals(HttpHeaders.Values.IDENTITY, response.getHeader(HttpHeaders.Names.CONTENT_ENCODING));
        assertTrue(incomingHandler.chunks > 1);
        byte[] decoded = new byte[incomingHandler.content.readableBytes()];
        incomingHandler.content.readBytes(decoded);
        assertArrayEquals(data, decoded);
    }

    @Test
    public void testSingleMessageContentIsDecoded() throws Exception {
        byte[] data = new byte[256 * 1024];
        for (int i = 0; i < data.length; i ++) {
            data[i] = (byte) (i % 251);
        }
        byte[] compressed = compress("deflate", data);

        IncomingHandler incomingHandler = new IncomingHandler();
        EmbeddedMessageChannel channel =
                new EmbeddedMessageChannel(new HttpContentDecompressor(), incomingHandler);

        HttpResponse response = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        response.setHeader(HttpHeaders.Names.CONTENT_ENCODING, "deflate");
        response.setHeader(HttpHeaders.Names.CONTENT_LENGTH, compressed.length);
        response.setContent(Unpooled.wrappedBuffer(compressed));
        channel.writeInbound(response);
        assertFalse(channel.finish());

        // A self-contained message still carries its whole decoded content.
        assertTrue(incomingHandler.messageReceived);
        assertEquals(0, incomingHandler.chunks);
        assertFalse(incomingHandler.lastChunkReceived);
        assertEquals(Integer.toString(data.length), response.getHeader(HttpHeaders.Names.CONTENT_LENGTH));
        ByteBuf content = response.getContent();
        byte[] decoded = new byte[content.readableBytes()];
        content.readBytes(decoded);
        assertArrayEquals(data, decoded);
    }

    @Test
    public void testCloseWhileForwardingDecodedContent() throws Exception {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        DeflaterOutputStream out = newCompressor("gzip", compressed);
        byte[] zeros = new byte[1024 * 1024];
        for (int i = 0; i < 16; i++) {
            out.write(zeros);
        }
        out.close();

        // Closes the channel as soon as the first decoded chunk is received.
        IncomingHandler incomingHandler = new IncomingHandler() {
            @Override
            public void messageReceived(ChannelHandlerContext ctx, Object msg) throws Exception {
                super.messageReceived(ctx, msg);
                if (msg instanceof HttpChunk) {
                    ctx.close();
                }
            }
        };
        EmbeddedMessageChannel channel =
                new EmbeddedMessageChannel(new HttpContentDecompressor(), incomingHandler);

        HttpResponse response = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        response.setHeader(HttpHeaders.Names.CONTENT_ENCODING, "gzip");
        response.setTransferEncoding(HttpTransferEncoding.CHUNKED);
        channel.writeInbound(response);
        channel.writeInbound(new DefaultHttpChunk(Unpooled.wrappedBuffer(compressed.toByteArray())));
        assertFalse(channel.isOpen());
        assertFalse(channel.finish());

        // Nothing is forwarded once the channel has been closed.
        assertTrue(incomingHandler.messageReceived);
        assertEquals(1, incomingHandler.chunks);
        assertFalse(incomingHandler.lastChunkReceived);
    }

    private static DeflaterOutputStream newCompressor(String encoding, ByteArrayOutputStream out)
            throws IOException {
        return "gzip".equals(encoding) ? new GZIPOutputStream(out) : new DeflaterOutputStream(out);
    }

    private static byte[] compress(String encoding, byte[] data) throws IOException {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        DeflaterOutputStream out = newCompressor(encoding, compressed);
        out.write(data);
        out.close();
        return compressed.toByteArray();
    }

    private static class IncomingHandler extends ChannelInboundMessageHandlerAdapter<Object> {
        final ByteBuf content = Unpooled.buffer();
        boolean messageReceived;
        boolean lastChunkReceived;
        boolean outOfOrder;
        long total;
        int chunks;
        int maxChunk;

        @Override
        public void messageReceived(ChannelHandlerContext ctx, Object msg) throws Exception {
            if (msg instanceof HttpMessage) {
                if (messageReceived) {
                    outOfOrder = true;
                }
                messageReceived = true;
            } else if (msg instanceof HttpChunk) {
                HttpChunk chunk = (HttpChunk) msg;
                if (!messageReceived || lastChunkReceived) {
                    outOfOrder = true;
                }
                if (chunk.isLast()) {
                    lastChunkReceived = true;
                } else {
                    int size = chunk.getContent().readableBytes();
                    total += size;
                    chunks++;
                    maxChunk = Math.max(maxChunk, size);
                    if (total <= 4 * 1024 * 1024) {
                        content.writeBytes(chunk.getContent());
                    }
                }
            }
        }
    }
}
