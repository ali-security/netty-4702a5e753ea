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
package io.netty.handler.codec.compression;

import static org.junit.Assert.*;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundByteHandlerAdapter;
import io.netty.channel.embedded.EmbeddedByteChannel;
import io.netty.handler.codec.DecoderException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

import org.junit.Test;

public class JZlibTest extends ZlibTest {

    @Override
    protected ZlibDecoder createDecoder(ZlibWrapper wrapper, int maxAllocation) {
        return new JZlibDecoder(wrapper, maxAllocation);
    }

    @Test
    public void testZlibCodecFactoryMaxAllocation() throws Exception {
        // A gzip bomb, as it could be sent as a gzip-encoded HTTP body.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        GZIPOutputStream stream = new GZIPOutputStream(out);
        stream.write(new byte[1024 * 1024]);
        stream.close();
        byte[] bomb = out.toByteArray();

        int maxAllocation = 4096;
        ZlibDecoder decoder = ZlibCodecFactory.newZlibDecoder(ZlibWrapper.GZIP, maxAllocation);
        EmbeddedByteChannel ch = new EmbeddedByteChannel(decoder);
        try {
            ch.writeInbound(Unpooled.wrappedBuffer(bomb));
            fail("decompressed size > maxAllocation, so should have thrown exception");
        } catch (DecoderException e) {
            assertTrue(e.getCause() instanceof CompressionException);
            assertTrue(e.getCause().getMessage().startsWith("Decompression buffer has reached maximum size"));
        }
        assertNull(ch.readInbound());
        assertTrue(decoder.isClosed());
        assertFalse(ch.finish());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testZlibCodecFactoryNegativeMaxAllocation() {
        ZlibCodecFactory.newZlibDecoder(-1);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testDictionaryNegativeMaxAllocation() {
        new JZlibDecoder(new byte[] { 1, 2, 3 }, -1);
    }

    @Test
    public void testHugeDecompress() throws Exception {
        int chunkSize = 1024 * 1024;
        int numberOfChunks = 64;

        // A decompression bomb: 64 MiB of zeros compressed into a single small input.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DeflaterOutputStream stream = new DeflaterOutputStream(out);
        byte[] zeros = new byte[chunkSize];
        for (int i = 0; i < numberOfChunks; i++) {
            stream.write(zeros);
        }
        stream.close();
        byte[] compressed = out.toByteArray();

        HugeDecompressIncomingHandler endHandler = new HugeDecompressIncomingHandler();
        EmbeddedByteChannel channel = new EmbeddedByteChannel(new JZlibDecoder(0), endHandler);
        channel.writeInbound(Unpooled.wrappedBuffer(compressed));
        assertFalse(channel.finish());

        // The decompressed data must be forwarded in pieces instead of as a whole.
        assertEquals((long) chunkSize * numberOfChunks, endHandler.total);
        assertTrue(endHandler.pieces > 1);
        assertTrue("largest piece: " + endHandler.maxPiece, endHandler.maxPiece < chunkSize);
    }

    @Test
    public void testHighlyCompressibleRawStreamIsFullyDecoded() throws Exception {
        testHighlyCompressibleRawStreamIsFullyDecoded(65537, Integer.MAX_VALUE);
        testHighlyCompressibleRawStreamIsFullyDecoded(33333, 7);
    }

    private void testHighlyCompressibleRawStreamIsFullyDecoded(int size, int chunkSize) throws Exception {
        byte[] data = new byte[size];
        Arrays.fill(data, (byte) 'a');
        byte[] compressed = rawDeflate(data);

        // Verify the fixture independently before using it to judge JZlibDecoder.
        assertArrayEquals(data, jdkInflate(compressed));

        EmbeddedByteChannel channel = new EmbeddedByteChannel(createDecoder(ZlibWrapper.NONE));
        ByteArrayOutputStream decoded = new ByteArrayOutputStream();
        try {
            for (int offset = 0; offset < compressed.length; offset += chunkSize) {
                int length = Math.min(chunkSize, compressed.length - offset);
                channel.writeInbound(Unpooled.wrappedBuffer(compressed, offset, length).copy());
            }
            channel.finish();

            ByteBuf message;
            while ((message = (ByteBuf) channel.readInbound()) != null) {
                message.readBytes(decoded, message.readableBytes());
            }
            assertArrayEquals(data, decoded.toByteArray());
        } finally {
            decoded.close();
            channel.close();
        }
    }

    private static byte[] rawDeflate(byte[] data) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        deflater.setInput(data);
        deflater.finish();
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        while (!deflater.finished()) {
            compressed.write(buffer, 0, deflater.deflate(buffer));
        }
        deflater.end();
        return compressed.toByteArray();
    }

    private static byte[] jdkInflate(byte[] compressed) throws Exception {
        ByteArrayOutputStream decoded = new ByteArrayOutputStream();
        InputStream input = new InflaterInputStream(
                new ByteArrayInputStream(compressed), new Inflater(true));
        try {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = input.read(buffer)) != -1) {
                decoded.write(buffer, 0, length);
            }
        } finally {
            input.close();
        }
        return decoded.toByteArray();
    }

    private static final class HugeDecompressIncomingHandler extends ChannelInboundByteHandlerAdapter {
        long total;
        int pieces;
        int maxPiece;

        @Override
        public void inboundBufferUpdated(ChannelHandlerContext ctx, ByteBuf in) throws Exception {
            int size = in.readableBytes();
            if (size == 0) {
                return;
            }
            total += size;
            pieces++;
            maxPiece = Math.max(maxPiece, size);
            in.skipBytes(size);
        }
    }
}
